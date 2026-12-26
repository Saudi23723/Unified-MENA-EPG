package com.saudi.privatevault

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import android.os.Process

/**
 * The words inside the PDFs on the tablet, page by page, so that they can be looked for in all books at once and
 * without the internet. Each book is read once, out of the way; a book interrupted goes on where it stopped.
 */
object BookWords {
    class Hit(val page: Int, val line: String, val lit: List<IntRange>, val find: String, val score: Double)
    /** A book with the words in it: its best pages, best first, and on how many pages they are. */
    class Found(val item: VaultItem, val hits: List<Hit>, val pages: Int)
    /** How far the reading has come: books read, books there are, and those with no words in them (scanned pictures). */
    class State(val read: Int, val all: Int, val blank: Int) { val done get() = read >= all }

    private class Db(ctx: Context) : SQLiteOpenHelper(ctx, "book_words.db", null, 1) {
        override fun onCreate(d: SQLiteDatabase) {
            d.execSQL("CREATE TABLE books(id TEXT PRIMARY KEY, size INTEGER, pages INTEGER, done INTEGER, letters INTEGER)")
            d.execSQL("CREATE VIRTUAL TABLE words USING fts4(book, page, body, notindexed=book, notindexed=page, tokenize=unicode61)")
        }
        override fun onUpgrade(d: SQLiteDatabase, a: Int, b: Int) {}
    }
    private var db: Db? = null
    @Synchronized private fun base(ctx: Context) = (db ?: Db(ctx.applicationContext).also { db = it }).writableDatabase

    /** Set while a screen needs the tablet for itself (the map in flight, a video): the reading waits. */
    @Volatile var hold = false
    @Volatile private var hurry = false
    @Volatile private var going = false
    private val main = Handler(Looper.getMainLooper())
    /** Told on the main thread when another book has been read. */
    var onRead: (() -> Unit)? = null

    private fun books() = VaultStore.items.filter { it.kind == Kind.PDF && !it.isLink }

    fun state(ctx: Context): State = try {
        val now = books().associate { it.id to it.size }; var read = 0; var blank = 0
        base(ctx).rawQuery("SELECT id, size, letters FROM books WHERE done >= pages", null).use { c -> while (c.moveToNext()) if (now[c.getString(0)] == c.getLong(1)) { read++; if (c.getLong(2) < 40) blank++ } }
        State(read, now.size, blank)
    } catch (e: Exception) { State(0, 0, 0) }

    /** Reads what is not read yet; [now]: somebody is waiting for it. From the main thread. */
    fun start(ctx: Context, now: Boolean = false) {
        if (now) hurry = true
        if (going) return
        going = true; var changed = false; val app = ctx.applicationContext; val list = books().sortedBy { it.size }
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            try {
                // The first screen comes up before anything else is done.
                for (i in 0 until 40) { if (hurry) break; Thread.sleep(500) }
                val d = base(app); val there = list.associateBy { it.id }
                val gone = ArrayList<String>(); val was = HashMap<String, IntArray>()
                d.rawQuery("SELECT id, size, pages, done FROM books", null).use { c -> while (c.moveToNext()) if (there[c.getString(0)]?.size != c.getLong(1)) gone.add(c.getString(0)) else was[c.getString(0)] = intArrayOf(c.getInt(2), c.getInt(3)) }
                for (id in gone) { d.delete("words", "book = ?", arrayOf(id)); d.delete("books", "id = ?", arrayOf(id)) }
                for (item in list) { val w = was[item.id]; if (w != null && w[1] >= w[0]) continue; read(app, d, item, w?.get(1) ?: 0); changed = true; main.post { onRead?.invoke() } }
            } catch (e: Throwable) { android.util.Log.w("BookWords", "stopped: ${e.message}") }
            main.post { going = false; hurry = false; if (changed) onRead?.invoke()
                // What came in meanwhile.
                if (books().any { b -> list.none { it.id == b.id } }) start(app, true) }
        }, "book words").apply { isDaemon = true }.start()
    }

    private fun read(ctx: Context, d: SQLiteDatabase, item: VaultItem, from: Int) {
        val file = VaultStore.fileOf(item); var p = from; var letters = 0L; var pages = 0
        if (from > 0) d.rawQuery("SELECT letters FROM books WHERE id = ?", arrayOf(item.id)).use { if (it.moveToFirst()) letters = it.getLong(0) }
        fun put(n: Int, done: Int) = d.insertWithOnConflict("books", null, ContentValues().apply { put("id", item.id); put("size", item.size); put("pages", n); put("done", done); put("letters", letters) }, SQLiteDatabase.CONFLICT_REPLACE)
        do {
            // Opened anew every so often: what the PDF reader has kept of the pages before is let go.
            val l = PdfLinks.open(ctx, file) ?: run { put(0, 0); return }
            try {
                pages = l.pageCount; val end = minOf(pages, p + 120)
                while (p < end) {
                    val part = ArrayList<Pair<Int, String>>()
                    while (p < end && part.size < 10) { while (hold) Thread.sleep(400); part.add(p to try { BookSearch.tidy(l.textOf(p)) } catch (e: Throwable) { "" }); p++ }
                    d.beginTransaction()
                    try {
                        for ((n, t) in part) { letters += t.length; if (t.length > 2) d.insert("words", null, ContentValues().apply { put("book", item.id); put("page", n); put("body", t) }) }
                        put(pages, p); d.setTransactionSuccessful()
                    } finally { d.endTransaction() }
                }
                if (pages == 0) put(0, 0)
            } finally { l.close() }
        } while (p < pages)
    }

    /** The books with [q] in them, the best answer first. Not on the main thread. */
    fun find(ctx: Context, q: String, most: Int = 40): List<Found> {
        val m = BookSearch.match(q); val ask = BookSearch.Ask(q); if (m.length < 3) return emptyList()
        val all = HashMap<String, ArrayList<Hit>>(); val n = HashMap<String, Int>()
        try {
            base(ctx).rawQuery("SELECT book, page, body FROM words WHERE body MATCH ? LIMIT 4000", arrayOf(m)).use { c ->
                while (c.moveToNext()) { val t = c.getString(2); val s = ask.score(t); if (s <= 0) continue
                    val id = c.getString(0); n[id] = (n[id] ?: 0) + 1; val l = all.getOrPut(id) { ArrayList() }
                    // The words of a page are laid out only for the pages that will be shown.
                    if (l.size >= most) { val low = l.minBy { it.score }; if (low.score >= s) continue; l.remove(low) }
                    val (line, lit) = ask.line(t); l.add(Hit(c.getInt(1), line, lit, ask.lit(t), s)) }
            }
        } catch (e: Exception) { android.util.Log.w("BookWords", "search: ${e.message}") }
        val seen = HashSet<String>()
        return all.mapNotNull { (id, l) -> VaultStore.item(id)?.let { Found(it, l.sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.page }), n[id] ?: l.size) } }
            .sortedWith(compareByDescending<Found> { it.hits[0].score }.thenBy { it.item.name })
            // A second copy of a book says the same on the same page.
            .filter { f -> seen.add("${f.pages}|${f.hits[0].page}|${f.hits[0].line}") }
    }
}
