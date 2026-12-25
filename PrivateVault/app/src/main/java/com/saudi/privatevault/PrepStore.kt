package com.saudi.privatevault

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * What the pilot has done with the questions and the maneuvers: every question's record, the tests taken, the one
 * under way, the instructor's notes, chair flying and graded maneuvers. One file on the tablet, prep.json; the
 * questions themselves stay in the study book.
 */
object PrepStore {
    private const val KEY = "study_book_pages"
    private var root: JSONObject? = null
    private val disk = Executors.newSingleThreadExecutor()
    private fun file(ctx: Context) = File(ctx.filesDir, "prep.json")

    @Synchronized fun get(ctx: Context): JSONObject = root ?: (try { JSONObject(file(ctx).readText()) } catch (e: Exception) { JSONObject() }).also { root = it }

    /** Written aside and then put in its place, so that a file is never left half written. */
    @Synchronized fun save(ctx: Context) {
        val text = get(ctx).toString(); val f = file(ctx.applicationContext)
        disk.execute { try { val t = File(f.path + ".new"); t.writeText(text); if (!t.renameTo(f)) { f.writeText(text); t.delete() } } catch (e: Exception) { } }
    }

    /** Read again from the disk (the tests start clean). */
    @Synchronized fun forget() { disk.submit { }.get(); root = null; book = null; raw = null }

    fun obj(ctx: Context, k: String): JSONObject = get(ctx).let { r -> r.optJSONObject(k) ?: JSONObject().also { r.put(k, it) } }
    fun arr(ctx: Context, k: String): JSONArray = get(ctx).let { r -> r.optJSONArray(k) ?: JSONArray().also { r.put(k, it) } }

    // ---- the book as a bank

    class Book(val pages: JSONArray, val saved: List<PrepBank.Q>, val qs: List<PrepBank.Q>, val twice: Int, val unknown: Int) {
        val byKey = qs.associateBy { it.key }
    }
    private var book: Book? = null
    private var raw: String? = null

    /** The bank as the book stands now; read again only when the book has changed. Not on the main thread: the book can be large. */
    fun bank(ctx: Context): Book {
        val now = VaultLock.prefs(ctx).getString(KEY, "[]") ?: "[]"
        synchronized(this) { book?.let { if (raw == now) return it } }
        val pages = try { JSONArray(now) } catch (e: Exception) { JSONArray() }
        val saved = PrepBank.saved(pages); val qs = saved.filter { it.askable }
        val b = Book(pages, saved, qs, PrepBank.copies(pages).sumOf { it.size - 1 }, saved.size - qs.size)
        synchronized(this) { book = b; raw = now }
        return b
    }

    fun load(ctx: Context, done: (Book) -> Unit) {
        val app = ctx.applicationContext
        Thread { val b = bank(app); Handler(Looper.getMainLooper()).post { done(b) } }.start()
    }

    // ---- the book against the bank's own list

    fun listing(ctx: Context) = PrepGaps.listing(get(ctx).optJSONObject("list"))
    fun gaps(ctx: Context, b: Book) = PrepGaps.find(b.saved, listing(ctx), obj(ctx, "codes"))
    /** A list just read off the site: kept if it is the one to count by. Not on the main thread. */
    fun listed(ctx: Context, now: PrepGaps.Listing) {
        val b = bank(ctx); val old = listing(ctx)
        if (!PrepGaps.better(old, now, b.saved)) return
        synchronized(this) {
            // What the old list knew of the saved questions is put down before its order is gone.
            var codes = JSONObject(obj(ctx, "codes").toString())
            if (old != null) codes = PrepGaps.codes(b.saved, old, codes)
            get(ctx).put("codes", PrepGaps.codes(b.saved, now, codes)).put("list", now.json())
        }
        save(ctx)
    }
    /** The total told by hand, for a site whose list cannot be read; 0 takes it back. */
    fun total(ctx: Context, n: Int) { if (n < 2) get(ctx).remove("list") else get(ctx).put("list", PrepGaps.Listing(n, emptyList(), PrepGaps.HAND).json()); save(ctx) }

    // ---- each question's record

    fun stat(ctx: Context, key: String): JSONObject? = obj(ctx, "q").optJSONObject(key)
    fun asked(ctx: Context, q: PrepBank.Q) = stat(ctx, q.key)?.optInt("n") ?: 0
    /** Right the last time it was asked. */
    fun knows(ctx: Context, q: PrepBank.Q) = stat(ctx, q.key)?.optInt("last") == 1
    fun answer(ctx: Context, key: String, ok: Boolean, now: Long = System.currentTimeMillis()) {
        val all = obj(ctx, "q"); all.put(key, PrepBank.answer(all.optJSONObject(key) ?: JSONObject(), ok, now))
    }
    fun due(ctx: Context, b: Book, now: Long = System.currentTimeMillis()) =
        b.qs.filter { q -> stat(ctx, q.key)?.let { it.has("due") && it.optLong("due") <= now } == true }.sortedBy { stat(ctx, it.key)!!.optLong("due") }
    /** Missed and not yet fixed, whether or not it is time for them. */
    fun open(ctx: Context, b: Book) = b.qs.filter { stat(ctx, it.key)?.has("due") == true }

    class Mark(val name: String, val qs: List<PrepBank.Q>, val asked: Int, val right: Int) { val pct get() = PrepBank.percent(right, asked) }
    fun marks(ctx: Context, b: Book, by: (PrepBank.Q) -> String): List<Mark> = b.qs.groupBy(by).map { (t, l) ->
        val a = l.filter { asked(ctx, it) > 0 }; Mark(t, l, a.size, a.count { knows(ctx, it) }) }

    /** A question captured again: what is known of it stays with it. */
    fun rename(ctx: Context, from: String, to: String) {
        if (from == to) return
        val all = obj(ctx, "q"); val o = all.optJSONObject(from) ?: return
        if (!all.has(to)) all.put(to, o); all.remove(from); save(ctx)
    }

    // ---- tests

    fun running(ctx: Context): JSONObject? = get(ctx).optJSONObject("run")
    fun begin(ctx: Context, kind: String, title: String, qs: List<PrepBank.Q>, seconds: Int) {
        get(ctx).put("run", JSONObject().put("kind", kind).put("title", title).put("keys", JSONArray(qs.map { it.key })).put("pos", 0)
            .put("ans", JSONObject()).put("flag", JSONObject()).put("limit", seconds).put("used", 0).put("at", System.currentTimeMillis()))
        save(ctx)
    }
    fun drop(ctx: Context) { get(ctx).remove("run"); save(ctx) }

    /** The test under way ended: marked, put with the others, and its place cleared. */
    fun finish(ctx: Context, b: Book): JSONObject? {
        val r = get(ctx).optJSONObject("run") ?: return null
        val keys = r.optJSONArray("keys") ?: JSONArray(); val ans = r.optJSONObject("ans") ?: JSONObject()
        val real = r.optString("kind") == "real"
        val list = JSONArray(); var right = 0; var total = 0
        for (i in 0 until keys.length()) {
            val q = b.byKey[keys.optString(i)] ?: continue
            val a = ans.optString("$i")
            // Practice is marked on what was answered; a test on every question in it.
            if (!real && a.isEmpty()) continue
            val ok = a == q.right; total++; if (ok) right++
            if (real && a.isNotEmpty()) answer(ctx, q.key, ok)
            list.put(JSONObject().put("k", q.key).put("a", a).put("ok", ok).put("t", q.topic).put("c", q.acs).put("n", q.n))
        }
        val e = JSONObject().put("at", System.currentTimeMillis()).put("kind", r.optString("kind")).put("title", r.optString("title"))
            .put("total", total).put("right", right).put("secs", r.optInt("used")).put("qs", list)
        get(ctx).remove("run")
        if (total > 0) {
            val all = arr(ctx, "exams"); all.put(e)
            while (all.length() > 80) all.remove(0)
        }
        save(ctx)
        return if (total > 0) e else null
    }
    fun exams(ctx: Context): List<JSONObject> = arr(ctx, "exams").let { a -> (a.length() - 1 downTo 0).mapNotNull { a.optJSONObject(it) } }

    // ---- the instructor's notes: "m" the maneuver's number in the book, 0 for the lesson as a whole

    fun notes(ctx: Context, m: Int? = null, openOnly: Boolean = false): List<JSONObject> = arr(ctx, "notes").let { a ->
        (a.length() - 1 downTo 0).mapNotNull { a.optJSONObject(it) }.filter { (m == null || it.optInt("m") == m) && (!openOnly || !it.optBoolean("done")) } }
    fun addNote(ctx: Context, m: Int, text: String) {
        arr(ctx, "notes").put(JSONObject().put("id", System.currentTimeMillis()).put("m", m).put("t", text.trim()).put("at", System.currentTimeMillis())); save(ctx) }
    fun dropNote(ctx: Context, id: Long) { val a = arr(ctx, "notes"); (0 until a.length()).firstOrNull { a.optJSONObject(it)?.optLong("id") == id }?.let { a.remove(it) }; save(ctx) }

    // ---- flown in the chair, and graded in the air

    fun chair(ctx: Context, id: String): JSONObject? = obj(ctx, "chair").optJSONObject(id)
    fun flewChair(ctx: Context, id: String) { val o = obj(ctx, "chair").optJSONObject(id) ?: JSONObject()
        obj(ctx, "chair").put(id, o.put("n", o.optInt("n") + 1).put("at", System.currentTimeMillis())); save(ctx) }
    fun grades(ctx: Context): List<JSONObject> = arr(ctx, "grades").let { a -> (a.length() - 1 downTo 0).mapNotNull { a.optJSONObject(it) } }

    fun title(m: Int) = if (m == 0) "The whole lesson" else ManeuverBook.entry(m)?.title ?: "Maneuver $m"
}
