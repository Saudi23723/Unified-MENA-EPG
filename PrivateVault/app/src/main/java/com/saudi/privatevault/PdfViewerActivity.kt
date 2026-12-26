package com.saudi.privatevault

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.text.InputType
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.saudi.privatevault.databinding.ActivityPdfBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PdfViewerActivity : BaseActivity(), NeonHost {

    private lateinit var b: ActivityPdfBinding
    private var renderer: PdfRenderer? = null
    private var links: PdfLinks? = null

    // The printed contents joined to page footers, once read (kept on disk per book).
    private var printed: PdfLinks.Printed? = null
    private var pageIndex = 0
    private var itemId = ""

    // Width in pixels of the bitmap now shown, to turn a tap into page points.
    private var shownWidth = 0
    private var shownIndex = -1

    // Pages left by following a link or the contents, so Back returns to them.
    private val history = ArrayList<Int>()

    // What is written on the pages, and each page's undo and redo.
    private lateinit var marks: DocumentMarks
    private val undo = HashMap<Int, ArrayDeque<AnnotatedPageView.Edit>>()
    private val redo = HashMap<Int, ArrayDeque<AnnotatedPageView.Edit>>()
    private var writing = false
    private var chromeShown = true
    private var penColor = MarkPainter.INK[0]
    private var markerColor = MarkPainter.MARKER[0]
    private val deck by lazy { FlightDeck(this) }
    /** The pens beside the page while writing. */
    private var tray: PenTray? = null
    private var pickedBar: LinearLayout? = null
    /** The pages go on under the pens: back, where one is, onward. */
    private var turner: LinearLayout? = null
    private var turnerPage: TextView? = null
    private var pickedCount: TextView? = null
    private var pickedSize: View? = null
    /** The keys at the top, by what they do; the rest are in [menu], behind the last one. */
    private val keys = HashMap<Int, ImageButton>()
    private lateinit var more: androidx.appcompat.widget.PopupMenu
    private val menu get() = more.menu
    private var docTitle = ""
    /** Said beside the page number while the contents are being read. */
    private var preparing: String? = null

    // PdfRenderer allows one page at a time, so every render goes through one thread.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val pdfThread = Dispatchers.IO.limitedParallelism(1)

    // The contents and links come from a second reader with its own thread.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val linkThread = Dispatchers.IO.limitedParallelism(1)

    // ---- the open book: two pages side by side that are turned with the finger ----

    private var book: BookView? = null
    /** The pilot's choice for this document. [desk]: the open pages are on the writing view for a while, to choose words on them. */
    private var asBook = false
    private var desk = false
    private fun booking() = book != null && asBook && !desk && !writing
    /** The same open pages, on the view that is written on. */
    private fun spreading() = book != null && asBook && !booking()
    private fun openPages(): IntRange { val v = book?.takeIf { asBook } ?: return pageIndex..pageIndex; return v.first..minOf((renderer?.pageCount ?: 1) - 1, v.first + v.per - 1) }

    private val backToBook = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { if (writing) stopWriting() else leaveDesk() }
    }

    private fun setUpBook(count: Int, notes: Boolean) {
        if (count < 2 || tvHint != null) return
        val v = BookView(this); v.count = count
        // Study notes are read as a book; any other document once the pilot asks for it.
        asBook = VaultLock.prefs(this).let { if (it.contains("book_view")) it.getBoolean("book_view", false) else notes }
        b.desk.addView(v, FrameLayout.LayoutParams(-1, -1)); v.visibility = View.GONE
        v.paint = { first, per, w, h, done -> lifecycleScope.launch { done(withContext(pdfThread) { spread(first, per, w, h) }) } }
        v.marksOn = { marks.on(it) }
        v.ribbonOn = { p -> bookmarks.firstOrNull { it.page == p }?.let { BookmarkGroups.color(this, it.group) } }
        v.onTurned = { pageIndex = it; labels() }
        v.onLaid = { if (asBook) openBook() }
        v.onPicture = { _, _ -> if (spreading()) laySheet(); settleDesk() }
        v.onSwipe = { v.turn(it) }
        v.onTapAt = { x, y -> v.pageAt(x, y)?.let { (p, fx, fy) -> tapped(p, fx, fy) } ?: toggleChrome() }
        v.onLongPress = { x, y -> pickWords(x, y) }
        b.page.marksAt = { marks.on(v.first + it) }
        b.page.ribbonAt = { i -> v.ribbonOn(v.first + i) }
        b.page.onSide = { writeOn(v.first + it) }
        book = v; applyMode(ReadingMode.current(this))
        fitKeys()
        onBackPressedDispatcher.addCallback(this, backToBook)
    }

    /** Pages side by side in one picture; a page the document has not is left empty. */
    private fun spread(first: Int, per: Int, w: Int, h: Int): Bitmap? {
        val r = renderer ?: return null; var k = 1f
        while (k > 0.3f) try {
            val pw = (w * k).toInt().coerceAtLeast(1); val ph = (h * k).toInt().coerceAtLeast(1)
            val out = Bitmap.createBitmap(pw * per, ph, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
            val white = android.graphics.Paint().apply { color = Color.WHITE }
            for (i in 0 until per) { if (first + i >= r.pageCount) break
                c.drawRect(i * pw.toFloat(), 0f, (i + 1) * pw.toFloat(), ph.toFloat(), white)
                r.openPage(first + i).use { p -> val f = minOf(pw / p.width.toFloat(), ph / p.height.toFloat())
                    val m = android.graphics.Matrix().apply { setScale(f, f); postTranslate(i * pw + (pw - p.width * f) / 2f, (ph - p.height * f) / 2f) }
                    p.render(out, android.graphics.Rect(i * pw, 0, (i + 1) * pw, ph), m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } }
            return out
        } catch (e: OutOfMemoryError) { System.gc(); k /= 1.6f } catch (e: Exception) { return null }
        return null
    }

    /** The book at [pageIndex], or the same pages on the writing view. */
    private fun openBook() {
        val v = book ?: return
        // The shape of the first page is the shape of the book.
        if (!shaped) { lifecycleScope.launch {
            withContext(pdfThread) { try { renderer?.openPage(0)?.use { it.height.toFloat() / it.width } } catch (e: Exception) { null } }?.let { v.shape = it; b.strip.shape = it }
            shaped = true; if (asBook) openBook() }; return }
        if (v.width == 0) return
        if (v.picture(v.first) == null || pageIndex !in v.first until v.first + v.per) v.show(pageIndex)
        if (spreading()) { laySheet(); writeOn(pageIndex) }
        labels()
    }

    private var laid = -1
    /** Puts the picture of the open pages on the writing view; the same pages drawn sharper do not move. */
    private fun laySheet() {
        val v = book ?: return; val open = openPages(); val bm = v.picture(v.first)
        b.page.lay(v.per, open.count(), pageIndex - v.first)
        val now = v.first * 2 + v.per - 1
        if (bm == null) { if (laid != now) { b.page.setImageDrawable(null); laid = -1 } }
        else if (laid == now && b.page.drawable != null) { if ((b.page.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap !== bm) b.page.sharpen(bm) }
        else { b.page.setImageBitmap(bm); laid = now }
    }

    /** One of the open pages is the one written on and chosen from. */
    private fun writeOn(page: Int) {
        val open = openPages(); pageIndex = page.coerceIn(open.first, open.last); shownIndex = pageIndex
        b.page.lay(book!!.per, open.count(), pageIndex - open.first)
        b.page.ownship = null; b.page.marks = marks.on(pageIndex)
        refreshUndo(); refreshBookmark(); refreshBubbles(); loadLetters(pageIndex)
    }

    /** From the book to the writing view in the same place and as close, so nothing is seen to change. */
    private fun toSheet() { val v = book ?: return; laid = -1; show(); if (v.drawable != null && b.page.drawable != null) b.page.placeAs(v) }
    private fun toBook() { val v = book ?: return; val same = laid == v.first * 2 + v.per - 1; show(); if (same && v.drawable != null && b.page.drawable != null) v.placeAs(b.page) }

    /** A long press on the open pages chooses words, right where they are. */
    private fun pickWords(x: Float, y: Float) {
        val v = book ?: return; val hit = v.pageOnScreen(x, y) ?: return
        pageIndex = hit.first; desk = true; backToBook.isEnabled = true; toSheet(); v.hand = b.page
        loadLetters(pageIndex) { if (desk && !b.page.choose(x, y, v.hand != null)) leaveDesk() }
    }
    private fun leaveDesk() {
        if (!desk) return
        b.page.clearSelection(); book?.hand = null; desk = false; backToBook.isEnabled = writing
        if (!writing) toBook()
    }

    private fun toggleBook() {
        asBook = !asBook; desk = false
        backToBook.isEnabled = false
        VaultLock.prefs(this).edit().putBoolean("book_view", asBook).apply()
        show()
    }

    /** Onward or back by what lies open: one page or two. */
    private fun step(dir: Int) {
        val v = book
        if (booking()) v!!.turn(dir) else if (spreading()) (v!!.first + dir * v.per).let { if (it in 0 until v.count) go(it) } else go(pageIndex + dir)
    }

    /** The page numbers and the strip of pages, for one page or two. */
    private fun labels() {
        val count = renderer?.pageCount ?: return; val open = openPages()
        b.pageNumber.text = (if (open.first < open.last) getString(R.string.pages_of, open.first + 1, open.last + 1, count) else getString(R.string.page_of, open.first + 1, count)) + (preparing?.let { " · $it" } ?: "")
        turnerPage?.text = if (open.first < open.last) "${open.first + 1}–${open.last + 1}" else "${open.first + 1}"
        b.strip.show(open.first, open.last)
        val name = if (asBook) R.string.book_single else R.string.book_view
        menu.findItem(R.id.v_book)?.setTitle(name); keys[R.id.v_book]?.let { it.contentDescription = getString(name); it.tooltipText = getString(name); it.imageTintList = tint(if (asBook) Glass.ACCENT else Glass.ink) }
        if (booking()) book?.pins = bubbleList().let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.groupBy({ it.optInt("p") }) { floatArrayOf(it.optDouble("x").toFloat(), it.optDouble("y").toFloat()) } }
        refreshBookmark(); settleDesk()
    }
    private fun tint(c: Int) = android.content.res.ColorStateList.valueOf(c)

    private val backToLink = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            val prev = history.removeAt(history.size - 1)
            isEnabled = history.isNotEmpty()
            go(prev)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityPdfBinding.inflate(layoutInflater)
        setContentView(b.root)
        val item = VaultStore.item(intent.getStringExtra(Viewers.EXTRA_ID)) ?: return finish()
        itemId = item.id
        // The page always fills the screen; the bars float over it and slide away.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            b.topBar.setPadding(bars.left + dp(12), bars.top + dp(8), bars.right + dp(12), dp(8))
            (b.strip.layoutParams as FrameLayout.LayoutParams).let { if (it.bottomMargin != bars.bottom + dp(10)) { it.bottomMargin = bars.bottom + dp(10); b.strip.layoutParams = it } }
            b.root.post { settleDesk() }
            insets
        }
        marks = DocumentMarks.forItem(this, itemId)
        loadBookmarks()
        pullNotes()
        setUpBars(item)
        setUpPen()
        b.page.onSelection = { _, text -> onTextSelected(text) }
        applyMode(ReadingMode.current(this))
        // Reading should not be cut off by the screen going dark.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        renderer = try {
            PdfRenderer(ParcelFileDescriptor.open(VaultStore.fileOf(item), ParcelFileDescriptor.MODE_READ_ONLY))
        } catch (e: Exception) {
            null
        }
        val count = renderer?.pageCount ?: 0
        if (count == 0) {
            // Protected or unusual PDFs: let another app try.
            Toast.makeText(this, R.string.open_failed, Toast.LENGTH_SHORT).show()
            Viewers.openWith(this, item)
            return finish()
        }
        // Reopening a document goes back to the page it was left on.
        pageIndex = savedInstanceState?.getInt("page")
            ?: intent.getIntExtra("start_page", -1).takeIf { it >= 0 }
            ?: VaultLock.prefs(this).getInt("pdf_$itemId", 0)
        savedInstanceState?.getIntegerArrayList("history")?.let { history.addAll(it) }
        backToLink.isEnabled = history.isNotEmpty()
        onBackPressedDispatcher.addCallback(this, backToLink)

        // The book last opened, for "Continue reading" on the TV's home.
        VaultLock.prefs(this).edit().putString("last_book", itemId).apply()
        if (Tv.isTv(this)) setUpTv()
        b.pageNumber.setOnClickListener { askPage() }
        b.page.onSwipe = { dir -> step(dir) }
        b.page.onTapAt = { x, y -> if (!spreading()) tapped(x, y) else if (!writing) leaveDesk() }
        setUpStrip(count)
        setUpBook(count, item.name.contains("study notes", true))
        // The bare desk round the page belongs to the page as well.
        b.root.setOnTouchListener { _, e ->
            val v: View = if (booking()) book!! else b.page; val inv = android.graphics.Matrix(); val copy = android.view.MotionEvent.obtain(e)
            if (b.desk.matrix.invert(inv)) copy.transform(inv); v.dispatchTouchEvent(copy); copy.recycle(); true
        }
        b.root.addOnLayoutChangeListener { _, l, t, r, bt, ol, ot, or, ob -> if (r - l != or - ol || bt - t != ob - ot) b.root.post { if (writing) dockTray(); settleDesk() } }
        b.page.post { show() }
        // A moment to see where things are, then the page alone.
        b.root.postDelayed({ if (!writing) setChrome(false) }, 2500)

        val file = VaultStore.fileOf(item)
        lifecycleScope.launch {
            val l = withContext(linkThread) { PdfLinks.open(this@PdfViewerActivity, file)?.also { it.chapters } }
            if (l == null) return@launch
            if (isDestroyed) {
                CoroutineScope(linkThread).launch { l.close() }
                return@launch
            }
            links = l
            if (shownIndex == pageIndex) { loadLetters(pageIndex); checkGeo(pageIndex) }
            readPrinted(l, file)
        }
    }

    /** The bars that float over the page: the way back, the title and page, and the keys. */
    private fun setUpBars(item: VaultItem) {
        docTitle = item.name
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).let { it.isAppearanceLightStatusBars = Glass.light; it.isAppearanceLightNavigationBars = Glass.light }
        b.titlePill.background = Glass.pill(this, 24); b.keys.background = Glass.pill(this, 24)
        b.titlePill.addView(Glass.button(this, R.drawable.ic_back, R.string.back) { finish() }, 0, LinearLayout.LayoutParams(dp(44), dp(44)))
        b.title.text = item.name.replace(Regex("\\.pdf$", RegexOption.IGNORE_CASE), ""); b.title.setTextColor(Glass.ink); b.title.typeface = EfbUi.MEDIUM; b.pageNumber.setTextColor(Glass.dim)
        fun key(id: Int, icon: Int, label: Int, go: (View) -> Unit) = Glass.button(this, icon, label, go = go).also { keys[id] = it; b.keys.addView(it, LinearLayout.LayoutParams(dp(44), dp(44))) }
        val tv = Tv.isTv(this)
        if (!tv) { key(R.id.v_contents, R.drawable.ic_contents, R.string.contents_title) { showContents() }; key(R.id.v_search, R.drawable.ic_search, R.string.find_title) { searchBook() } }
        if (!tv) key(R.id.v_bookmark, R.drawable.ic_bookmark, R.string.bm_toggle) { toggleBookmark() }
        if (!tv) { key(R.id.v_book, R.drawable.ic_book_open, R.string.book_view) { toggleBook() }; key(R.id.v_read_mode, R.drawable.ic_moon, R.string.read_mode) { ReadingMode.choose(this) { applyMode(it) } } }
        val last = Glass.button(this, R.drawable.ic_more, R.string.pen_more) { more.show() }; b.keys.addView(last, LinearLayout.LayoutParams(dp(44), dp(44)))
        more = androidx.appcompat.widget.PopupMenu(this, last, Gravity.END); more.menuInflater.inflate(R.menu.reader_menu, more.menu)
        fitKeys()
        if (!tv) {
            // Writing is the one thing with a colour of its own.
            b.topBar.addView(Glass.button(this, R.drawable.ic_tool_pen, R.string.pen_write, 48, 12) { startWriting() }.apply { background = Glass.round(Glass.ACCENT); imageTintList = tint(-1); elevation = dp(6).toFloat() }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(10) })
            menu.findItem(R.id.v_write)?.isVisible = false
        }
        more.setOnMenuItemClickListener { mi ->
            when (mi.itemId) {
                R.id.v_read_mode -> ReadingMode.choose(this) { applyMode(it) }
                R.id.v_contents -> showContents()
                R.id.v_goto -> askPage()
                R.id.v_write -> startWriting()
                R.id.v_book -> toggleBook()
                R.id.v_bookmark -> toggleBookmark()
                R.id.v_bookmarks -> showBookmarks()
                R.id.v_ai -> askAssistant(null)
                R.id.v_search -> searchBook()
                R.id.v_later -> showLater()
                R.id.v_note -> if (NotePad.isOpen()) NotePad.close(this) else Notebooks.choose(this, null)
                R.id.v_neon -> NeonLayer.start(this, fade = true)
                R.id.v_ink -> InkSheet.toggle(this)
                R.id.v_finger -> setFinger(!b.page.fingerDraws)
                else -> Viewers.openWith(this, item)
            }
            true
        }
    }

    /** All the keys where there is room for them; on a narrow screen most wait in the menu. */
    private fun fitKeys() {
        val wide = resources.configuration.screenWidthDp >= 700
        for ((id, k) in keys) { val can = id != R.id.v_book || book != null; val out = wide || id == R.id.v_bookmark
            k.visibility = if (can && out) View.VISIBLE else View.GONE; menu.findItem(id)?.isVisible = can && !out }
    }

    /** Turned round, or the system's own bars gone: the same reader goes on, with what is open and what is being written. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!this::more.isInitialized) return
        fitKeys(); Glass.closePop(b.root)
        if (!asBook || book == null) b.page.post { b.page.fit(); settleDesk() }
    }

    private fun setFinger(on: Boolean) {
        b.page.fingerDraws = on; menu.findItem(R.id.v_finger)?.isChecked = on
        VaultLock.prefs(this).edit().putBoolean("finger_draws", on).apply()
    }

    private fun setUpStrip(count: Int) {
        val s = b.strip; s.count = count
        if (count < 2 || tvHint != null) { s.visibility = View.GONE; return }
        s.onPick = { jump(it) }
        s.ask = { page, w, done -> lifecycleScope.launch { done(withContext(pdfThread) {
            try { renderer?.openPage(page)?.use { p -> Bitmap.createBitmap(w, (w.toFloat() * p.height / p.width).toInt().coerceIn(1, 900), Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } } } catch (e: Throwable) { null }
        }) } }
    }

    private fun applyMode(mode: ReadingMode) {
        b.page.colorFilter = mode.pageFilter()
        b.root.setBackgroundColor(if (mode == ReadingMode.NORMAL) Glass.desk else if (mode == ReadingMode.NIGHT) 0xFF000000.toInt() else 0xFFDDD3BC.toInt())
        b.strip.filter = mode.pageFilter()
        book?.let { it.colorFilter = mode.pageFilter(); it.invalidate() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", pageIndex)
        outState.putIntegerArrayList("history", history)
    }

    override fun onPause() {
        super.onPause()
        b.root.removeCallbacks(pushSoon)
        pushNotes()
        if (itemId.isNotEmpty()) VaultLock.prefs(this).edit().putInt("pdf_$itemId", pageIndex).apply()
    }

    override fun onDestroy() {
        stopGps()
        tts?.shutdown()
        super.onDestroy()
        val r = renderer
        renderer = null
        // lifecycleScope is already cancelled here, so close on a scope of its own.
        if (r != null) CoroutineScope(pdfThread).launch { r.close() }
        val l = links
        links = null
        if (l != null) CoroutineScope(linkThread).launch { l.close() }
    }

    private fun go(i: Int) {
        val count = renderer?.pageCount ?: return
        if (i < 0 || i >= count) return
        pageIndex = i
        show()
    }

    /** A far move (contents, link, slider, typed number): Back returns to where it started. */
    private fun jump(i: Int) {
        val count = renderer?.pageCount ?: return
        if (i < 0 || i >= count || i == pageIndex) {
            show()
            return
        }
        history.add(pageIndex)
        if (history.size > 50) history.removeAt(0)
        backToLink.isEnabled = true
        go(i)
    }

    /** One page drawn before it is asked for, so turning the page is instant on a slow machine. */
    private val ahead = HashMap<Int, Bitmap>()

    private fun prefetch(index: Int, width: Int) {
        val r = renderer ?: return
        if (index < 0 || index >= r.pageCount || ahead.containsKey(index)) return
        lifecycleScope.launch {
            val bmp = withContext(pdfThread) {
                try {
                    if (renderer == null) return@withContext null
                    val page = r.openPage(index)
                    try {
                        val h = (width.toFloat() * page.height / page.width).toInt().coerceIn(1, 6000)
                        Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888).also {
                            it.eraseColor(Color.WHITE)
                            page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    } catch (e: Throwable) { null } finally { page.close() }
                } catch (e: Exception) { null }
            }
            if (bmp != null) {
                ahead.keys.toList().filter { it != index }.forEach { ahead.remove(it)?.recycle() }
                ahead[index] = bmp
            }
        }
    }

    private var shaped = false

    private fun show() {
        val r = renderer ?: return
        val count = r.pageCount
        pageIndex = pageIndex.coerceIn(0, count - 1)
        val index = pageIndex
        val open = booking()
        // Kept in its place while it is written on: its pages are the ones on the writing view.
        book?.visibility = if (open) View.VISIBLE else if (asBook) View.INVISIBLE else View.GONE; b.page.visibility = if (open) View.INVISIBLE else View.VISIBLE
        if (book != null && asBook) { shownIndex = -1; stopGps(); openBook(); return }
        laid = -1; b.page.lay(1, 1, 0)
        labels()
        // Render at twice the screen width so text stays sharp when zoomed in.
        // A TV (little memory, seen from afar) gets a page one and a half times its width; a phone twice.
        val tv = tvHint != null
        // A television has a slow processor: a page the size of its own screen turns in a moment
        // instead of a second and a half. A phone keeps the sharper, double-size page.
        val width = if (tv) resources.displayMetrics.widthPixels.coerceAtMost(1920)
            else (maxOf(b.page.width, resources.displayMetrics.widthPixels) * 2).coerceAtMost(3000)
        lifecycleScope.launch {
            // The next page is drawn while this one is being read, so turning is instant.
            ahead.remove(index)?.let { ready ->
                if (asBook) return@launch
                if (!ready.isRecycled) {
                    shownWidth = ready.width; shownIndex = index
                    b.page.marks = marks.on(index)
                    b.page.setImageBitmap(ready)
                    refreshUndo(); refreshBookmark(); refreshBubbles(); settleDesk()
                    prefetch(index + 1, width)
                    return@launch
                }
            }
            val bmp = withContext(pdfThread) {
                try {
                    if (renderer == null) return@withContext null
                    val page = r.openPage(index)
                    try {
                        // Short of memory: the page again at half the size, rather than the app closing.
                        var w = width
                        var out: Bitmap? = null
                        while (out == null && w >= 600) {
                            val h = (w.toFloat() * page.height / page.width).toInt().coerceIn(1, 6000)
                            out = try {
                                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                                    it.eraseColor(Color.WHITE)
                                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                }
                            } catch (e: OutOfMemoryError) {
                                System.gc(); w /= 2; null
                            }
                        }
                        out
                    } finally {
                        page.close()
                    }
                } catch (e: Exception) {
                    null
                }
            }
            if (bmp != null && index == pageIndex && !(asBook && book != null)) {
                prefetch(index + 1, width)
                shownWidth = bmp.width
                shownIndex = index
                b.page.marks = marks.on(index)
                b.page.setImageBitmap(bmp)
                refreshUndo()
                refreshBookmark()
                refreshBubbles()
                settleDesk()
                checkGeo(index)
                // Letters are for selecting words with a finger; a TV has none to spare memory on.
                if (tvHint == null) loadLetters(index)
                // On a TV every page opens whole and fitted to the screen, unless a closer zoom was chosen.
                else if (tvZoom == 0) b.page.post { b.page.fit() }
            }
        }
    }

    // ---- links and contents ----

    private fun printedCache(): java.io.File =
        java.io.File(filesDir, "pdfindex/" + itemId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

    /** Reads every page's printed number once, a page at a time so taps are not held up. */
    private suspend fun readPrinted(l: PdfLinks, file: java.io.File) {
        val cache = printedCache()
        val stamp = "${file.length()}:${file.lastModified()}"
        withContext(Dispatchers.IO) {
            try {
                val o = org.json.JSONObject(cache.readText())
                if (o.optString("stamp") == stamp) PdfLinks.Printed.fromJson(o.getString("index")) else null
            } catch (e: Exception) {
                null
            }
        }?.let {
            printed = it
            return
        }
        val n = withContext(linkThread) { l.pageCount }
        for (i in 0 until n) {
            if (links !== l) return
            withContext(linkThread) { l.readPage(i) }
            if (i % 10 == 0) { preparing = "${(i + 1) * 100 / n}%"; labels() }
        }
        val p = withContext(linkThread) { l.printed() }
        printed = p
        preparing = null; labels()
        withContext(Dispatchers.IO) {
            try {
                cache.parentFile?.mkdirs()
                cache.writeText(org.json.JSONObject().put("stamp", stamp).put("index", p.toJson()).toString())
            } catch (e: Exception) {
                // Read again next time.
            }
        }
    }

    private fun tapped(x: Float, y: Float) {
        if (shownIndex != pageIndex || shownWidth <= 0) toggleChrome() else tapped(shownIndex, x / shownWidth, y / (shownWidth * b.page.aspect()))
    }

    /** A tap on a page, as parts of its width and height. */
    private fun tapped(index: Int, fx: Float, fy: Float) {
        val l = links
        if (l == null) {
            toggleChrome()
            return
        }
        lifecycleScope.launch {
            val pageLinks = withContext(linkThread) { l.linksOn(index) } ?: return@launch
            val px = fx * pageLinks.width
            val py = fy * pageLinks.width * (if (asBook && book != null) book!!.shape else b.page.aspect())
            // A little slack around each link, as fingers are wider than the text.
            val slack = 6f
            val hit = pageLinks.links.firstOrNull {
                px >= it.area.left - slack && px <= it.area.right + slack &&
                    py >= it.area.top - slack && py <= it.area.bottom + slack
            }
            if (hit != null) {
                if (hit.page >= 0) jump(hit.page) else hit.uri?.let { openUri(it) }
                return@launch
            }
            // No real link: a line of the printed contents goes to the page with that number.
            val target = printed?.hit(index, px, py, pageLinks.width) ?: -1
            if (target >= 0) jump(target) else toggleChrome()
        }
    }

    // ---- reading on a television, with the remote ----

    private var tvHint: TextView? = null

    /**
     * On a TV the page fills the screen; nothing to write or type. The remote:
     * right / left turn the page (or move a zoomed one to its edge first),
     * up zooms in, down zooms out, OK shows or hides the bars.
     */
    private fun setUpTv() {
        for (id in listOf(R.id.v_write, R.id.v_ai, R.id.v_finger, R.id.v_search, R.id.v_open_with)) menu.findItem(id)?.isVisible = false
        b.page.fingerDraws = false
        b.page.onFitted = { if (tvZoom > 0 || tvFoot) b.page.post { applyTvZoom() } }
        tvHint = TextView(this).apply {
            textSize = 16f; setTextColor(0xFFFFFFFF.toInt()); typeface = EfbUi.MEDIUM
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(0xCC000000.toInt()) }
            setPadding(dp(18), dp(8), dp(18), dp(8)); alpha = 0f
        }
        (b.root as? FrameLayout)?.addView(tvHint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(28) })
        setChrome(false)
        b.root.postDelayed({ if (!chromeShown) { setChrome(false); b.page.fit() } }, 400)
        flashTv(getString(R.string.tv_keys))
        pageMap = PageMap(this).also {
            it.alpha = 0f
            (b.root as? FrameLayout)?.addView(it, FrameLayout.LayoutParams(dp(120), dp(160), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(24), dp(24), 0) })
        }
        b.page.onMoved = { showPageMap() }
    }

    /** A short note at the bottom of the screen: the page, the zoom. */
    private fun flashTv(text: String) {
        val h = tvHint ?: return
        h.text = text
        h.animate().cancel()
        h.alpha = 1f
        h.animate().alpha(0f).setStartDelay(1800).setDuration(500).start()
    }

    // The zoom on a TV: an index into the levels (whole page, page width, and closer), kept from page to page.
    private var tvZoom = 0
    private var tvFoot = false

    /** The zoom levels of this page, as multiples of the whole page: whole, its width, then 1.5× and 2× the width. */
    private fun tvLevels(): List<Float> {
        val w = b.page.widthFactor().coerceAtLeast(1f)
        val out = arrayListOf(1f)
        for (f in listOf(w, w * 1.5f, w * 2f, 3f)) if (f > out.last() * 1.15f) out.add(f)
        return out.take(4)
    }

    private fun tvZoomLabel(): String {
        val levels = tvLevels()
        val i = tvZoom.coerceIn(0, levels.size - 1)
        val w = b.page.widthFactor()
        return when {
            i == 0 -> getString(R.string.tv_zoom_page)
            Math.abs(levels[i] - w) < 0.02f && w > 1.15f -> getString(R.string.tv_zoom_width)
            else -> "🔍 %d%%".format(Math.round(levels[i] * 100))
        }
    }

    private fun applyTvZoom() {
        val levels = tvLevels()
        tvZoom = tvZoom.coerceIn(0, levels.size - 1)
        b.page.zoomTo(levels[tvZoom], atFoot = tvFoot)
        tvFoot = false
    }

    // A press at a page's edge asks for a second one before the page turns.
    private var edgeKey = -1
    private var edgeAt = 0L
    private var okLong = false

    /** At the edge: the first press says so, a second one (within 3 s) turns the page. */
    private fun atEdge(keyCode: Int, dir: Int, hint: Int): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if (edgeKey == keyCode && now - edgeAt < 3000) {
            edgeKey = -1
            if (dir < 0 && keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) tvFoot = true
            turnTv(dir)
            return true
        }
        edgeKey = keyCode; edgeAt = now
        flashTv(getString(hint))
        return true
    }

    private fun turnTv(dir: Int) {
        val count = renderer?.pageCount ?: return
        if (pageIndex + dir !in 0 until count) { flashTv(getString(if (dir > 0) R.string.tv_last_page else R.string.tv_first_page)); return }
        turn(dir)
        flashTv("${pageIndex + dir + 1} / $count")
    }

    // With the bars hidden the arrows belong to the page, not to whatever button had the focus.
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        // The volume keys turn the pages, as e-readers do: down the next page, up the previous
        // (on a TV always; on a phone or tablet when chosen in Settings).
        val vol = event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP
        if (vol && (tvHint != null || VaultLock.prefs(this).getBoolean("volume_pages", false)) && !writing) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                val dir = if (event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) 1 else -1
                if (tvHint != null) turnTv(dir) else step(dir)
            }
            return true
        }
        if (tvHint != null && !chromeShown) {
            val ok = event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == android.view.KeyEvent.KEYCODE_ENTER
            if (ok) {
                // OK steps the zoom; a long press opens the menu. There is no pointer on the
                // television: a reading screen across the room has no use for one.
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) okLong = false
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount >= 2 && !okLong) { okLong = true; b.root.removeCallbacks(okSingle); setChrome(true); more.show() }
                if (event.action == android.view.KeyEvent.ACTION_UP && !okLong) stepZoom()
                return true
            }
            if (event.action == android.view.KeyEvent.ACTION_DOWN && tvKey(event.keyCode)) return true
            if (event.action == android.view.KeyEvent.ACTION_UP && event.keyCode != android.view.KeyEvent.KEYCODE_BACK) return true
        }
        // Bars shown: Back hides them first.
        if (tvHint != null && chromeShown && event.keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            if (event.action == android.view.KeyEvent.ACTION_UP) setChrome(false)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private var okUpAt = 0L
    private val okSingle = Runnable { stepZoom() }

    private fun stepZoom() {
        val levels = tvLevels()
        val zoomed = b.page.zoomed()
        tvZoom = (tvZoom + 1) % levels.size
        when {
            tvZoom == 0 -> b.page.fit()
            !zoomed -> b.page.zoomTo(levels[tvZoom])
            else -> b.page.zoomKeep(levels[tvZoom])
        }
        flashTv(tvZoomLabel() + if (tvZoom == 1) "   ·   " + getString(R.string.tv_zoom_move) else "")
    }

    /**
     * The remote (a Chromecast's has only the arrows, OK and Back):
     * whole page: left / right turn the page, up / down too;
     * zoomed: the arrows only move about the page; at an edge a second press
     * of the same arrow opens the next (or previous) page at the same zoom;
     * OK steps the zoom, a long OK opens the menu; Back gives the whole page, then leaves.
     */
    private fun tvKey(keyCode: Int): Boolean {
        val sx = b.page.width * 0.4f
        val sy = b.page.height * 0.55f
        val zoomed = b.page.zoomed()
        if (keyCode != edgeKey) edgeKey = -1
        when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> when {
                !zoomed -> turnTv(1)
                b.page.atRight() -> atEdge(keyCode, 1, R.string.tv_edge_next)
                else -> b.page.panSmooth(-sx, 0f)
            }
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> when {
                !zoomed -> turnTv(-1)
                b.page.atLeft() -> atEdge(keyCode, -1, R.string.tv_edge_prev)
                else -> b.page.panSmooth(sx, 0f)
            }
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> when {
                !zoomed -> turnTv(1)
                b.page.atFoot() -> atEdge(keyCode, 1, R.string.tv_edge_next)
                else -> b.page.panSmooth(0f, -sy)
            }
            android.view.KeyEvent.KEYCODE_DPAD_UP -> when {
                !zoomed -> turnTv(-1)
                b.page.atTop() -> atEdge(keyCode, -1, R.string.tv_edge_prev)
                else -> b.page.panSmooth(0f, sy)
            }
            android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, android.view.KeyEvent.KEYCODE_PAGE_DOWN, android.view.KeyEvent.KEYCODE_CHANNEL_DOWN,
            android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> turnTv(1)
            android.view.KeyEvent.KEYCODE_MEDIA_REWIND, android.view.KeyEvent.KEYCODE_PAGE_UP, android.view.KeyEvent.KEYCODE_CHANNEL_UP,
            android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> turnTv(-1)
            android.view.KeyEvent.KEYCODE_BACK -> {
                if (zoomed || tvZoom != 0) { tvZoom = 0; b.page.fit(); flashTv(getString(R.string.tv_zoom_page)) } else finish()
            }
            android.view.KeyEvent.KEYCODE_MENU, android.view.KeyEvent.KEYCODE_INFO -> { setChrome(true); more.show() }
            else -> return false
        }
        return true
    }

    // ---- where you are on a zoomed page: the page small in the corner, the screen's part on it ----

    private inner class PageMap(ctx: android.content.Context) : View(ctx) {
        private val page = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFFFFF.toInt() }
        private val edge = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = dp(1).toFloat(); color = 0xFF000000.toInt() }
        private val view = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x662E9BFF }
        private val viewEdge = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = dp(2).toFloat(); color = 0xFF2E9BFF.toInt() }
        override fun onDraw(c: android.graphics.Canvas) {
            val v = b.page.viewport() ?: return
            val w = width.toFloat(); val h = height.toFloat()
            c.drawRoundRect(0f, 0f, w, h, dp(4).toFloat(), dp(4).toFloat(), page)
            c.drawRoundRect(0f, 0f, w, h, dp(4).toFloat(), dp(4).toFloat(), edge)
            val r = android.graphics.RectF(v.left * w, v.top * h, v.right * w, v.bottom * h)
            c.drawRect(r, view); c.drawRect(r, viewEdge)
        }
    }

    private var pageMap: PageMap? = null

    private fun showPageMap() {
        val map = pageMap ?: return
        if (!b.page.zoomed()) { map.animate().alpha(0f).setDuration(200).start(); return }
        val w = dp(120)
        val h = (w * b.page.aspect()).toInt().coerceIn(dp(60), dp(200))
        if (map.layoutParams.height != h) map.layoutParams = (map.layoutParams as FrameLayout.LayoutParams).apply { height = h }
        map.invalidate()
        map.animate().cancel()
        map.alpha = 1f
        map.animate().alpha(0.35f).setStartDelay(2500).setDuration(600).start()
    }

    /** A page turned with a short slide, the way a book turns. */
    private fun turn(dir: Int) {
        val count = renderer?.pageCount ?: return
        val next = pageIndex + dir
        if (next < 0 || next >= count) return
        b.page.animate().translationX(-dir * b.page.width * 0.12f).alpha(0.3f).setDuration(110).withEndAction {
            go(next)
            b.page.translationX = dir * b.page.width * 0.12f
            b.page.animate().translationX(0f).alpha(1f).setDuration(160).start()
        }.start()
    }

    // ---- reading full screen ----

    private fun toggleChrome() {
        if (!writing) setChrome(!chromeShown)
    }

    /** The bars and the phone's own bars come and go together; the page never moves. */
    private fun setChrome(shown: Boolean) {
        chromeShown = shown
        // On a TV the bars simply go, whatever their height yet; the page has the whole screen.
        if (tvHint != null) { b.topBar.visibility = if (shown) View.VISIBLE else View.GONE; b.strip.visibility = View.GONE }
        else {
            b.topBar.animate().translationY(if (shown) 0f else -b.topBar.height.toFloat() - dp(12)).alpha(if (shown) 1f else 0f).setDuration(220).start()
            b.strip.animate().translationY(if (shown) 0f else dp(120).toFloat()).alpha(if (shown) 1f else 0f).setDuration(220).start()
            b.strip.isEnabled = shown; b.strip.removeCallbacks(wake); if (shown) b.strip.postDelayed(wake, 400) else b.strip.awake = false
        }
        settleDesk()
        val ctl = WindowCompat.getInsetsController(window, window.decorView)
        ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (shown) ctl.show(WindowInsetsCompat.Type.systemBars()) else ctl.hide(WindowInsetsCompat.Type.systemBars())
    }

    private val wake = Runnable { b.strip.awake = chromeShown }

    /** The pages draw together to lie clear of the bars or the pens, and have the whole screen when those are gone. */
    private fun settleDesk() {
        val w = b.root.width.toFloat(); val h = b.root.height.toFloat(); if (tvHint != null || w == 0f || h == 0f) return
        val v: ZoomImageView = if (booking()) book!! else b.page
        val shape = v.paperRect()?.takeIf { it.width() > 0 }?.let { it.height() / it.width() } ?: 1.414f
        var l = 0f; var t = 0f; var r = w; var f = h
        val edge = tray?.takeIf { writing }?.edge
        if (edge != null) { val d = tray!!.depth.toFloat(); when (edge) { PenTray.Edge.LEFT -> l = d; PenTray.Edge.RIGHT -> r = w - d; PenTray.Edge.TOP -> t = d; PenTray.Edge.BOTTOM -> f = h - d } }
        else if (chromeShown) { t = b.topBar.height.toFloat(); f = h - (if (b.strip.visibility == View.VISIBLE) dp(Filmstrip.PILL + 10) else 0) - (b.strip.layoutParams as FrameLayout.LayoutParams).bottomMargin }
        val pw = minOf(w, h / shape); val k = minOf(1f, (r - l) / pw, (f - t) / (pw * shape))
        val x = (l + r) / 2 - w / 2; val y = (t + f) / 2 - h / 2
        // No further to the side than it must.
        val tx = if (pw * k / 2 + kotlin.math.abs(x) * 2 <= w / 2 && k == 1f) 0f else x
        for (z in listOf(b.page, book)) z?.slack = kotlin.math.max(kotlin.math.abs(tx), kotlin.math.abs(y)) / k
        if (deskAt.contentEquals(floatArrayOf(k, tx, y))) return
        deskAt = floatArrayOf(k, tx, y); b.desk.animate().scaleX(k).scaleY(k).translationX(tx).translationY(y).setDuration(220).start()
    }
    private var deskAt = floatArrayOf(1f, 0f, 0f)

    // ---- writing on the page ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun setUpPen() {
        val p = b.page
        p.fingerDraws = pref.getBoolean("finger_draws", true)
        p.onStylusSeen = {
            if (!VaultLock.prefs(this).contains("finger_draws")) {
                Toast.makeText(this, R.string.pen_stylus_found, Toast.LENGTH_LONG).show()
            } else {
                p.fingerDraws = VaultLock.prefs(this).getBoolean("finger_draws", false)
            }
            setFinger(p.fingerDraws)
        }
        p.onEdit = { e ->
            marks.touch(pageIndex)
            undo.getOrPut(pageIndex) { ArrayDeque() }.addLast(e)
            redo[pageIndex]?.clear()
            saveMarks()
        }
        p.onTextAt = { x, y -> askText(x, y) }

        menu.findItem(R.id.v_finger)?.isChecked = p.fingerDraws
        p.straightMarker = pref.getBoolean("straight_marker", true)
        p.straighten = pref.getBoolean("pen_straighten", false)
        p.roundMarker = pref.getBoolean("round_marker", true)
        p.textSize = pref.getFloat("size_text", 0.028f)
        penColor = pref.getInt("pen_color", penColor)
        markerColor = pref.getInt("marker_color", markerColor)
        p.onGroup = { showPicked() }
        p.onSelected = { showPicked() }
        kind = PenTray.Kind.values().getOrElse(pref.getInt("tray_kind", 0)) { PenTray.Kind.PEN }
        p.tool = Tool.HAND
    }
    private val pref get() = VaultLock.prefs(this)

    /** The pen in hand; [form] instead of it while a shape is drawn or text is put down. */
    private var kind = PenTray.Kind.PEN
    private var form: Tool? = null
    private fun inkOf(k: PenTray.Kind) = when (k) {
        PenTray.Kind.MARKER -> markerColor
        PenTray.Kind.PENCIL -> pref.getInt("pencil_color", 0xFF424242.toInt())
        PenTray.Kind.FELT -> pref.getInt("felt_color", 0xFFE53935.toInt())
        else -> penColor
    }
    /** Whose colour and thickness are being chosen: shapes and text share the pen's. */
    private fun inked() = if (form != null || kind == PenTray.Kind.ERASER || kind == PenTray.Kind.LASSO) PenTray.Kind.PEN else kind
    private fun styleOf(k: PenTray.Kind) = when (k) {
        PenTray.Kind.PENCIL -> PenStyle.PENCIL.ordinal
        PenTray.Kind.FELT -> PenStyle.MARKER.ordinal
        // The pencil and the felt pen lie on the tray themselves.
        else -> pref.getInt("pen_style", 0).let { if (it == PenStyle.PENCIL.ordinal || it == PenStyle.MARKER.ordinal) 0 else it }
    }

    private fun trayKey() = if (b.root.width > b.root.height) "tray_wide" else "tray_tall"
    /** The pens on the edge they were last put: beside two open pages there is room at the side, else at the foot. */
    private fun dockTray() {
        val t = tray ?: PenTray(this).also { t -> tray = t; b.root.addView(t)
            t.colorOf = { inkOf(it) }; t.wells = { wells() }
            t.onKind = { k, again, v -> if (again && (kind == k && form == null)) penOptions(k, v) else { use(k); if (again) penOptions(k, v) } }
            t.onColor = { c -> applyColor(if (paintsMarker()) (markerColor and 0xFF000000.toInt()) or (c and 0xFFFFFF) else c, paintsMarker(), b.page.selected) }
            t.onWheel = { chooseColor(it) }
            t.onShapes = { v -> Glass.pop(b.root, v, 236) { col, close -> val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
                for ((tool, icon, label) in listOf(Triple(Tool.LINE, R.drawable.ic_tool_line, R.string.pen_line), Triple(Tool.ARROW, R.drawable.ic_tool_arrow, R.string.pen_arrow), Triple(Tool.RECT, R.drawable.ic_tool_rect, R.string.pen_rect), Triple(Tool.OVAL, R.drawable.ic_tool_oval, R.string.pen_oval)))
                    row.addView(Glass.button(this, icon, label) { close(); useForm(tool) }.apply { background = Glass.ripple(dp(12).toFloat(), form == tool) }, LinearLayout.LayoutParams(dp(48), dp(48)))
                col.addView(row) } }
            t.onText = { useForm(Tool.TEXT) }
            t.onUndo = { undoLast() }; t.onRedo = { redoLast() }; t.onDone = { stopWriting() }; t.onMore = { trayMore(it) }
            t.onDock = { e -> pref.edit().putInt(trayKey(), e.ordinal).apply(); placeTurner(); showPicked() }
        }
        val usual = if (b.root.width > b.root.height && asBook && book != null) PenTray.Edge.LEFT else PenTray.Edge.BOTTOM
        t.dock(PenTray.Edge.values().getOrElse(pref.getInt(trayKey(), -1)) { usual }); refreshTray(); placeTurner()
    }

    /** In the corner away from the pens. */
    private fun placeTurner() {
        val count = renderer?.pageCount ?: 0; if (count < 2) return
        val l = turner ?: LinearLayout(this).also { l -> turner = l
            l.gravity = Gravity.CENTER_VERTICAL; l.background = Glass.pill(this, 20); l.elevation = dp(8).toFloat(); l.layoutDirection = View.LAYOUT_DIRECTION_LTR
            l.addView(Glass.button(this, R.drawable.ic_back, R.string.prev_page, 40, 11) { step(-1) }, LinearLayout.LayoutParams(dp(40), dp(40)))
            turnerPage = Glass.text(this, "", 13f).apply { gravity = Gravity.CENTER; minWidth = dp(40); setOnClickListener { askPage() } }; l.addView(turnerPage, LinearLayout.LayoutParams(-2, dp(40)))
            l.addView(Glass.button(this, R.drawable.ic_back, R.string.next_page, 40, 11) { step(1) }.apply { rotation = 180f }, LinearLayout.LayoutParams(dp(40), dp(40)))
            b.root.addView(l)
        }
        val e = tray?.edge; val m = dp(12)
        l.layoutParams = FrameLayout.LayoutParams(-2, dp(40), (if (e == PenTray.Edge.TOP) Gravity.BOTTOM else Gravity.TOP) or (if (e == PenTray.Edge.RIGHT) Gravity.LEFT else Gravity.RIGHT)).apply { setMargins(m, m, m, m) }
        l.visibility = if (writing) View.VISIBLE else View.GONE; labels()
    }

    private fun paintsMarker() = b.page.selected?.let { it.tool == Tool.HIGHLIGHT || it.tool == Tool.TEXTMARK } ?: (inked() == PenTray.Kind.MARKER)
    private fun wells(): List<Int> {
        val base = if (paintsMarker()) listOf(0xFFFFEB3B, 0xFFFFC46B, 0xFFF8A5C2, 0xFFD7A8F0, 0xFF8FD3FF, 0xFF9BE7A8, 0xFFFF9E80) else listOf(0xFF000000, 0xFF1E6BFF, 0xFFE53935, 0xFF2E9E4F, 0xFFFF9500, 0xFFAF52DE, 0xFF8E8E93)
        val now = (b.page.selected?.color ?: inkOf(inked())) or 0xFF000000.toInt(); val list = base.map { it.toInt() }
        // The colour in use is always there; one of the pilot's own takes the last place.
        return if (now in list) list else list.dropLast(1) + now
    }
    private fun refreshTray() {
        val t = tray ?: return; t.kind = if (form == null) kind else null; t.shape = form
        t.neon = styleOf(PenTray.Kind.PEN) == PenStyle.NEON.ordinal; t.color = (b.page.selected?.color ?: inkOf(inked())) or 0xFF000000.toInt(); t.paint(); refreshUndo()
    }

    private fun use(k: PenTray.Kind) {
        kind = k; form = null; val p = b.page; p.neonFade = false; p.tool = k.tool
        if (k.tool == Tool.PEN) p.penStyle = styleOf(k)
        if (k != PenTray.Kind.LASSO) { p.selected = null; p.clearGroup() }
        p.color = inkOf(inked()); p.size = pref.getFloat(sizeKey(), usualSize())
        pref.edit().putInt("tray_kind", k.ordinal).apply(); showPicked()
    }
    private fun useForm(t: Tool) { form = t; val p = b.page; p.neonFade = false; p.tool = t; p.selected = null; p.clearGroup(); p.color = penColor; p.size = pref.getFloat("size_pen", MarkPainter.widths(Tool.PEN)[1]); showPicked() }

    /** What can be done with what is picked: its thickness, and away with it. */
    private fun showPicked() {
        val m = b.page.selected; val any = writing && (m != null || b.page.hasGroup())
        val bar = pickedBar ?: LinearLayout(this).also { l -> pickedBar = l
            l.gravity = Gravity.CENTER_VERTICAL; l.background = Glass.pill(this, 22); l.elevation = dp(10).toFloat(); l.setPadding(dp(6), 0, dp(6), 0); l.layoutDirection = View.LAYOUT_DIRECTION_LTR
            pickedCount = Glass.text(this, "", 14f).apply { setPadding(dp(10), 0, dp(4), 0) }; l.addView(pickedCount)
            pickedSize = Glass.button(this, R.drawable.ic_tool_line, R.string.pen_size) { v -> Glass.pop(b.root, v, 280) { col, _ -> sizeRow(col) } }.also { l.addView(it, LinearLayout.LayoutParams(dp(44), dp(44))) }
            l.addView(Glass.button(this, R.drawable.ic_delete, R.string.pen_delete) { b.page.deleteSelected(); b.page.deleteGroup(); showPicked() }.apply { imageTintList = tint(EfbUi.BAD) }, LinearLayout.LayoutParams(dp(44), dp(44)))
            b.root.addView(l, FrameLayout.LayoutParams(-2, dp(46), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(14) })
        }
        bar.visibility = if (any) View.VISIBLE else View.GONE; (bar.layoutParams as FrameLayout.LayoutParams).let { it.topMargin = if (tray?.edge == PenTray.Edge.TOP) tray!!.depth else dp(14); bar.layoutParams = it }
        pickedCount?.visibility = if (b.page.hasGroup()) View.VISIBLE else View.GONE; pickedCount?.text = "${b.page.groupSize}"
        pickedSize?.visibility = if (m != null && m.tool != Tool.TEXTMARK) View.VISIBLE else View.GONE
        refreshTray()
    }

    private fun toggleRow(col: LinearLayout, label: Int, on: Boolean, change: (Boolean) -> Unit) = col.addView(com.google.android.material.materialswitch.MaterialSwitch(this).apply {
        text = getString(label); isChecked = on; textSize = 15f; setTextColor(Glass.ink); setOnCheckedChangeListener { _, v -> change(v) } }, LinearLayout.LayoutParams(-1, dp(46)))

    /** The pen's own card: how thick, how clear, and how it behaves. */
    private fun penOptions(k: PenTray.Kind, at: View) {
        if (k == PenTray.Kind.ERASER || k == PenTray.Kind.LASSO) return
        val p = b.page
        Glass.pop(b.root, at, 290) { col, close ->
            col.addView(Glass.text(this, getString(k.label), 16f)); sizeRow(col)
            if (k == PenTray.Kind.PEN) {
                val row = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(4)) }
                for (st in listOf(PenStyle.BALLPOINT, PenStyle.DASHED, PenStyle.NEON)) row.addView(Glass.text(this, st.label.substringAfter(' '), 13f).apply { gravity = Gravity.CENTER; background = Glass.ripple(dp(12).toFloat(), styleOf(k) == st.ordinal)
                    setOnClickListener { pref.edit().putInt("pen_style", st.ordinal).apply(); close(); use(k) } }, LinearLayout.LayoutParams(0, dp(40), 1f))
                col.addView(row)
            }
            if (k == PenTray.Kind.MARKER) {
                col.addView(Glass.text(this, getString(R.string.pen_opacity), 13f, Glass.dim).apply { setPadding(0, dp(8), 0, 0) })
                col.addView(Slider(this).apply { valueFrom = 15f; valueTo = 90f; stepSize = 5f; value = (((markerColor ushr 24) and 0xFF) * 100f / 255f).let { Math.round(it / 5f) * 5f }.coerceIn(15f, 90f); setLabelFormatter { "${it.toInt()}%" }
                    addOnChangeListener { _, v, _ -> applyColor(((v / 100f * 255).toInt() shl 24) or (markerColor and 0xFFFFFF), true, null) } })
                toggleRow(col, R.string.pen_marker_straight_opt, p.straightMarker) { p.straightMarker = it; pref.edit().putBoolean("straight_marker", it).apply() }
                toggleRow(col, R.string.pen_marker_round_opt, p.roundMarker) { p.roundMarker = it; pref.edit().putBoolean("round_marker", it).apply() }
            } else toggleRow(col, R.string.pen_straighten, p.straighten) { p.straighten = it; pref.edit().putBoolean("pen_straighten", it).apply() }
        }
    }

    /** Five thicknesses to tap, and a slider for any between them; for what is picked, else for the pen in hand. */
    private fun sizeRow(col: LinearLayout) {
        val p = b.page; val picked = p.selected?.takeIf { it.tool != Tool.TEXTMARK }; val tool = picked?.tool ?: p.tool
        val (lo, hi) = MarkPainter.sizeRange(tool); fun at(k: Float) = (lo * Math.pow((hi / lo).toDouble(), k.toDouble())).toFloat()
        val now = (picked?.width ?: if (tool == Tool.TEXT) p.textSize else p.size).coerceIn(lo, hi); var k = (Math.log((now / lo).toDouble()) / Math.log((hi / lo).toDouble())).toFloat().coerceIn(0f, 1f)
        fun set(v: Float, keep: Boolean) { k = v; val size = at(v)
            if (picked != null) p.resizeSelected(size, record = keep) else { if (tool == Tool.TEXT) p.textSize = size else p.size = size; if (keep) pref.edit().putFloat(sizeKey(), size).apply() } }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }; val steps = floatArrayOf(.12f, .35f, .55f, .75f, .95f); val cells = ArrayList<View>()
        lateinit var slider: Slider
        fun paint() = cells.forEachIndexed { i, c -> c.background = Glass.ripple(dp(12).toFloat(), kotlin.math.abs(steps[i] - k) < 0.09f) }
        for ((i, st) in steps.withIndex()) { val c = object : View(this) { val q = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND }
            override fun onDraw(c: android.graphics.Canvas) { q.color = Glass.ink; q.strokeWidth = Glass.dp(context, 1.5f + i * 2.6f).toFloat(); val m = width * .32f; c.drawLine(m, height - m, width - m, m, q) } }
            c.contentDescription = getString(R.string.pen_size) + " ${i + 1}"; c.setOnClickListener { set(st, true); slider.value = st * 100; paint() }; cells += c; row.addView(c, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(2), 0, dp(2), 0) }) }
        paint(); col.addView(row)
        slider = Slider(this).apply { valueFrom = 0f; valueTo = 100f; value = k * 100; setLabelFormatter { "${it.toInt()}" }
            addOnChangeListener { _, v, user -> if (user) { set(v / 100, false); paint() } }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener { override fun onStartTrackingTouch(slider: Slider) {}; override fun onStopTrackingTouch(slider: Slider) = set(slider.value / 100, true) }) }
        col.addView(slider)
    }

    private fun trayMore(at: View) = Glass.pop(b.root, at, 300) { col, close ->
        toggleRow(col, R.string.pen_finger, b.page.fingerDraws) { setFinger(it) }
        for ((label, go) in listOf<Pair<Int, () -> Unit>>(R.string.e6b_title to { deck.toggle(findViewById(android.R.id.content)) }, R.string.pen_instruments to { stopWriting(); InkSheet.toggle(this) }, R.string.qt_neon_t to { neonFade() }))
            col.addView(Glass.text(this, getString(label)).apply { background = Glass.ripple(dp(12).toFloat()); setPadding(dp(4), 0, dp(4), 0); setOnClickListener { close(); go() } }, LinearLayout.LayoutParams(-1, dp(46)))
    }

    /** Neon that fades after four seconds: the neon pen, with nothing kept; the pen bar stays in reach. */
    override fun neonFade() {
        neonPen()
        b.page.neonFade = true
        Toast.makeText(this, R.string.neon_fade_on, Toast.LENGTH_LONG).show()
    }

    /** Neon that stays: the neon pen on the page. */
    override fun neonPen() {
        if (!writing) startWriting()
        pref.edit().putInt("pen_style", PenStyle.NEON.ordinal).apply()
        use(PenTray.Kind.PEN)
    }

    /** The pens come out over the page, or over both open pages: whichever is touched is written on. */
    private fun startWriting() {
        if (writing) return
        val was = booking(); if (was) pageIndex = book!!.touched.let { if (it in openPages()) it else book!!.first }
        writing = true; desk = false; backToBook.isEnabled = true
        if (was) toSheet()
        dockTray(); val t = tray!!; t.visibility = View.VISIBLE; t.alpha = 0f; t.animate().alpha(1f).setDuration(200).start()
        setChrome(false)
        if (form != null) useForm(form!!) else use(kind)
    }

    private fun stopWriting() {
        if (!writing) return
        b.page.selected = null; b.page.clearGroup(); Glass.closePop(b.root)
        writing = false; backToBook.isEnabled = false
        b.page.tool = Tool.HAND; b.page.neonFade = false
        tray?.visibility = View.GONE; turner?.visibility = View.GONE; showPicked()
        if (booking()) toBook()
        setChrome(true)
    }

    // ---- sizes ----

    private fun sizeKey() = when { b.page.tool == Tool.TEXT -> "size_text"; inked() == PenTray.Kind.MARKER -> "size_marker"; else -> "size_" + inked().key }
    private fun usualSize() = when (inked()) { PenTray.Kind.MARKER -> MarkPainter.widths(Tool.HIGHLIGHT)[1]; PenTray.Kind.FELT -> 0.0075f; else -> MarkPainter.widths(Tool.PEN)[1] }

    // ---- colours ----

    private fun customColors(): List<Int> =
        VaultLock.prefs(this).getString("custom_colors", "")!!.split(',').mapNotNull { it.toIntOrNull() }

    private fun rememberColor(c: Int) {
        val list = (listOf(c) + customColors().filter { it != c }).take(12)
        VaultLock.prefs(this).edit().putString("custom_colors", list.joinToString(",")).apply()
    }

    private fun applyColor(c: Int, marker: Boolean, picked: Mark?) {
        val p = b.page
        if (picked != null) {
            p.recolorSelected(c)
        } else {
            // With the eraser or the lasso in hand, a colour means to write with it.
            if (form == null && (kind == PenTray.Kind.ERASER || kind == PenTray.Kind.LASSO)) use(PenTray.Kind.PEN)
            if (marker) markerColor = c else if (inked() == PenTray.Kind.PEN) penColor = c
            pref.edit().putInt(if (marker) "marker_color" else inked().key + "_color", c).apply()
            p.color = c
        }
        refreshTray()
    }

    /** Any colour: the spectrum, fine sliders for hue, saturation and brightness, and the hex code. */
    private fun customColor(marker: Boolean, picked: Mark?, start: Int) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(start, hsv)
        val preview = View(this)
        val hex = EditText(this).apply {
            setSingleLine(); textSize = 15f; typeface = android.graphics.Typeface.MONOSPACE
            layoutDirection = View.LAYOUT_DIRECTION_LTR; textDirection = View.TEXT_DIRECTION_LTR
            filters = arrayOf(android.text.InputFilter.LengthFilter(7))
        }
        val sliders = ArrayList<com.google.android.material.slider.Slider>()
        var quiet = false
        fun paint(fromHex: Boolean = false) {
            val c = android.graphics.Color.HSVToColor(hsv)
            preview.background = GradientDrawable().apply { setColor(c); cornerRadius = dp(12).toFloat() }
            if (!fromHex) { quiet = true; hex.setText("#%06X".format(c and 0xFFFFFF)); quiet = false }
        }
        fun syncSliders() {
            quiet = true
            sliders.getOrNull(0)?.value = hsv[0].coerceIn(0f, 359f)
            sliders.getOrNull(1)?.value = (hsv[1] * 100).coerceIn(0f, 100f)
            sliders.getOrNull(2)?.value = (hsv[2] * 100).coerceIn(0f, 100f)
            quiet = false
        }
        fun slider(label: String, max: Float, value: Float, onChange: (Float) -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@PdfViewerActivity).apply { text = label; textSize = 12f; minWidth = dp(22) })
            val sl = com.google.android.material.slider.Slider(this@PdfViewerActivity).apply {
                valueFrom = 0f; valueTo = max; this.value = value.coerceIn(0f, max)
                addOnChangeListener { _, v, fromUser -> if (fromUser && !quiet) { onChange(v); paint() } }
            }
            sliders.add(sl)
            addView(sl, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val spectrum = SpectrumView(this).apply {
            onPick = { c -> android.graphics.Color.colorToHSV(c, hsv); syncSliders(); paint() }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(preview, LinearLayout.LayoutParams(dp(56), dp(40)).apply { marginEnd = dp(12) })
        top.addView(hex, LinearLayout.LayoutParams(0, -2, 1f))
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
            addView(spectrum, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            addView(top)
            addView(slider("H", 359f, hsv[0]) { hsv[0] = it })
            addView(slider("S", 100f, hsv[1] * 100) { hsv[1] = it / 100f })
            addView(slider("B", 100f, hsv[2] * 100) { hsv[2] = it / 100f })
        }
        hex.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                if (quiet) return
                val t = e.toString().trim().removePrefix("#")
                if (t.length == 6) t.toIntOrNull(16)?.let { android.graphics.Color.colorToHSV(0xFF000000.toInt() or it, hsv); syncSliders(); paint(fromHex = true) }
            }
        })
        paint()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pen_custom_color)
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.ok) { _, _ ->
                val c = android.graphics.Color.HSVToColor(hsv)
                rememberColor(c)
                applyColor(c, marker, picked)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** A grid of colours; with a mark picked, it recolours that mark. */
    private fun forgetColor(c: Int) =
        VaultLock.prefs(this).edit().putString("custom_colors", customColors().filter { it != c }.joinToString(",")).apply()

    /** All the colours, and the pilot's own. */
    private fun chooseColor(at: View) {
        val p = b.page
        val picked = p.selected
        val marker = if (picked != null) picked.tool == Tool.HIGHLIGHT || picked.tool == Tool.TEXTMARK else p.tool == Tool.HIGHLIGHT
        val current = picked?.color ?: p.color
        Glass.pop(b.root, at, 344) { col, close ->
        fun grid() = android.widget.GridLayout(this).apply { columnCount = 6; layoutDirection = View.LAYOUT_DIRECTION_LTR }
        fun swatch(g: android.widget.GridLayout, c: Int, mine: Boolean) {
            val cell = FrameLayout(this)
            cell.addView(View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(dp(if (c == current) 4 else 1), if (c == current) 0xFF1E88E5.toInt() else 0x44000000)
                }
                setOnClickListener { close(); applyColor(c, marker, picked) }
            }, FrameLayout.LayoutParams(dp(40), dp(40)).apply { gravity = Gravity.CENTER })
            if (mine) {
                // Your own colours can go: the ✕ on each.
                cell.addView(TextView(this).apply {
                    text = "✕"; textSize = 10f; gravity = Gravity.CENTER; setTextColor(0xFFFFFFFF.toInt())
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFE53935.toInt()) }
                    setOnClickListener { forgetColor(c); g.removeView(cell) }
                }, FrameLayout.LayoutParams(dp(18), dp(18)).apply { gravity = Gravity.TOP or Gravity.END })
            }
            g.addView(cell, android.widget.GridLayout.LayoutParams().apply { width = dp(48); height = dp(48); setMargins(dp(2), dp(2), dp(2), dp(2)) })
        }
        val base = grid()
        for (c in (if (marker) MarkPainter.MARKER else MarkPainter.INK).toList()) swatch(base, c, false)
        col.addView(base)
        val mine = customColors().filter { it !in MarkPainter.MARKER && it !in MarkPainter.INK }
        if (mine.isNotEmpty()) {
            col.addView(TextView(this).apply { text = getString(R.string.pen_my_colors); textSize = 13f; setPadding(dp(4), dp(12), dp(4), dp(4)) })
            val g = grid()
            for (c in mine) swatch(g, c, true)
            col.addView(g)
        }
        col.addView(Glass.text(this, getString(R.string.pen_custom_color)).apply { gravity = Gravity.CENTER; background = Glass.ripple(dp(12).toFloat(), true); setOnClickListener { close(); customColor(marker, picked, current) } }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        }
    }

    private fun askText(x: Float, y: Float) {
        val input = EditText(this).apply {
            hint = getString(R.string.pen_text_hint)
            minLines = 2
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pen_text)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                val t = input.text.toString().trimEnd()
                if (t.isNotBlank()) b.page.addText(x, y, t)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
        input.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    private fun undoLast() {
        openPages().filter { !undo[it].isNullOrEmpty() }.maxByOrNull { undo[it]!!.last().at }?.let { if (it != pageIndex) writeOn(it) }
        val e = undo[pageIndex]?.removeLastOrNull() ?: return
        e.at = System.nanoTime()
        val list = marks.on(pageIndex)
        when (e) {
            is AnnotatedPageView.Edit.Added -> list.remove(e.mark)
            is AnnotatedPageView.Edit.Removed -> for ((i, m) in e.removed.asReversed()) list.add(i.coerceAtMost(list.size), m)
            is AnnotatedPageView.Edit.Moved -> for (m in e.marks) { var i = 0; while (i + 1 < m.points.size) { m.points[i] -= e.dx; m.points[i + 1] -= e.dy; i += 2 } }
            is AnnotatedPageView.Edit.Changed -> {
                e.before.copyInto(e.mark.points)
                e.mark.color = e.colorBefore
                if (!e.widthBefore.isNaN()) e.mark.width = e.widthBefore
            }
        }
        b.page.selected = null
        redo.getOrPut(pageIndex) { ArrayDeque() }.addLast(e)
        marks.touch(pageIndex)
        b.page.invalidate()
        saveMarks()
    }

    private fun redoLast() {
        openPages().filter { !redo[it].isNullOrEmpty() }.maxByOrNull { redo[it]!!.last().at }?.let { if (it != pageIndex) writeOn(it) }
        val e = redo[pageIndex]?.removeLastOrNull() ?: return
        e.at = System.nanoTime()
        val list = marks.on(pageIndex)
        when (e) {
            is AnnotatedPageView.Edit.Added -> list.add(e.mark)
            is AnnotatedPageView.Edit.Removed -> for ((_, m) in e.removed) list.remove(m)
            is AnnotatedPageView.Edit.Moved -> for (m in e.marks) { var i = 0; while (i + 1 < m.points.size) { m.points[i] += e.dx; m.points[i + 1] += e.dy; i += 2 } }
            is AnnotatedPageView.Edit.Changed -> {
                e.after.copyInto(e.mark.points)
                e.mark.color = e.colorAfter
                if (!e.widthAfter.isNaN()) e.mark.width = e.widthAfter
            }
        }
        b.page.selected = null
        undo.getOrPut(pageIndex) { ArrayDeque() }.addLast(e)
        marks.touch(pageIndex)
        b.page.invalidate()
        saveMarks()
    }

    private fun refreshUndo() {
        tray?.canUndo(openPages().any { !undo[it].isNullOrEmpty() }, openPages().any { !redo[it].isNullOrEmpty() })
    }

    /** Written right away, so nothing is lost if the app is closed; shared a moment later. */
    private fun saveMarks() {
        refreshUndo()
        val text = marks.snapshot()
        CoroutineScope(Dispatchers.IO).launch { marks.write(text) }
        b.root.removeCallbacks(pushSoon)
        b.root.postDelayed(pushSoon, 2500)
    }

    // ---- sharing notes with the vault, so other devices see them ----

    /** How the vault knows this document: its own file, or a phone file that was sent to it. */
    private fun notesQuery(): String? {
        if (!LaptopClient.isLinked(this)) return null
        return if (itemId.startsWith("laptop:")) "item=" + Uri.encode(itemId.removePrefix("laptop:"))
        else "src=" + Uri.encode("phone:$itemId")
    }

    private val pushSoon = Runnable { pushNotes() }

    private fun pullNotes() {
        val q = notesQuery() ?: return
        lifecycleScope.launch {
            val remote = withContext(Dispatchers.IO) { LaptopClient.syncNotes(this@PdfViewerActivity, q, null) } ?: return@launch
            applyRemote(remote)
            // Anything only this device had goes up too.
            pushNotes()
        }
    }

    private fun pushNotes() {
        val q = notesQuery() ?: return
        val text = marks.snapshot()
        CoroutineScope(Dispatchers.IO).launch {
            val merged = LaptopClient.syncNotes(this@PdfViewerActivity, q, text) ?: return@launch
            runOnUiThread { if (!isDestroyed) applyRemote(merged) }
        }
    }

    /** Takes in the pages another device changed later, and shows them if on screen. */
    private fun applyRemote(remote: org.json.JSONObject) {
        val changed = marks.merge(remote)
        if (changed.isEmpty()) return
        for (p in changed) {
            undo.remove(p)
            redo.remove(p)
        }
        if (openPages().any { it in changed }) { b.page.invalidate(); book?.invalidate() }
        refreshBookmark()
        refreshUndo()
        val text = marks.snapshot()
        CoroutineScope(Dispatchers.IO).launch { marks.write(text) }
    }

    private fun openUri(uri: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pdf_open_link)
            .setMessage(uri)
            .setPositiveButton(R.string.ok) { _, _ ->
                try {
                    VaultLock.keepUnlockedOnce = true
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
                } catch (e: ActivityNotFoundException) {
                    VaultLock.keepUnlockedOnce = false
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** The page's letters, so a long press can select words (read in the background). */
    private fun loadLetters(index: Int, then: () -> Unit = {}) {
        b.page.letters = null
        val l = links ?: return then()
        lifecycleScope.launch {
            val ls = withContext(linkThread) { l.lettersOn(index) }
            if (index == pageIndex && shownIndex == index) { b.page.letters = ls; then() }
        }
    }

    // ---- bookmarks ----

    private val bookmarks get() = marks.bookmarks

    /** Bookmarks were kept apart before notes were synced; bring them into the document's file. */
    private fun loadBookmarks() {
        val old = VaultLock.prefs(this).getString("bm_$itemId", null) ?: return
        try {
            val a = org.json.JSONArray(old)
            for (k in 0 until a.length()) {
                val o = a.getJSONObject(k)
                if (bookmarks.none { it.page == o.getInt("p") }) {
                    bookmarks.add(Bookmark(o.getInt("p"), o.optString("t"), BookmarkGroups.all(this)[0].name))
                }
            }
            marks.touchBookmarks()
            saveMarks()
        } catch (e: Exception) {
            // Nothing usable.
        }
        VaultLock.prefs(this).edit().remove("bm_$itemId").apply()
    }

    private fun saveBookmarks() {
        marks.touchBookmarks()
        saveMarks()
        refreshBookmark()
    }

    // ---- the aircraft on a georeferenced chart (FAA airport diagrams print their lat/long scale) ----

    private val geo = HashMap<Int, PdfLinks.Geo?>()
    private var geoNow: PdfLinks.Geo? = null
    private var lm: android.location.LocationManager? = null
    private val gps = android.location.LocationListener { l -> placeShip(l) }

    private fun checkGeo(index: Int) {
        val l = links ?: run { b.page.ownship = null; return }
        if (geo.containsKey(index)) { useGeo(geo[index]); return }
        lifecycleScope.launch {
            val g = withContext(linkThread) {
                l.georef(index) ?: run {
                    // An approach plate: placed from its fixes' true positions in the FAA's coded data.
                    val apt = docTitle.trim().substringBefore(' ').uppercase()
                    if (apt.length in 3..4 && itemId.startsWith("plate:") && Cifp.ready(this@PdfViewerActivity)) {
                        val fx = Cifp.fixesFor(this@PdfViewerActivity, apt)
                        if (fx.size >= 3) l.plateGeo(index, fx) else null
                    } else null
                }
            }
            geo[index] = g
            if (index == pageIndex) useGeo(g)
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun useGeo(g: PdfLinks.Geo?) {
        geoNow = g
        if (g == null) { b.page.ownship = null; stopGps(); return }
        watchTraffic(g)
        val ok = androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!ok) return
        if (lm == null) {
            lm = getSystemService(android.location.LocationManager::class.java)
            try { lm?.requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER, 1000L, 0f, gps, mainLooper) } catch (e: Exception) {}
            try { lm?.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)?.let { placeShip(it) } } catch (e: Exception) {}
            Toast.makeText(this, R.string.geo_on, Toast.LENGTH_SHORT).show()
        }
    }

    private fun placeShip(l: android.location.Location) {
        val g = geoNow ?: return
        val p = g.at(l.latitude, l.longitude)
        b.page.ownship = floatArrayOf(p[0], p[1], if (l.hasBearing() && l.speed > 1.5f) l.bearing + g.turn else Float.NaN)
    }

    private fun stopGps() {
        try { lm?.removeUpdates(gps) } catch (e: Exception) {}
        lm = null
        trafficJob?.cancel(); trafficJob = null
        b.page.traffic = emptyList()
    }

    private var trafficJob: kotlinx.coroutines.Job? = null

    /** Everyone around a georeferenced chart (ADS-B), every few seconds while it is shown. */
    private fun watchTraffic(g: PdfLinks.Geo) {
        trafficJob?.cancel()
        trafficJob = lifecycleScope.launch {
            val c = g.ground(0.5, 0.5)
            while (true) {
                withContext(Dispatchers.IO) { Traffic.prune(); Traffic.fetch(c[0], c[1], 12) }
                if (geoNow !== g) break
                b.page.traffic = Traffic.targets.values.map { t ->
                    val p = g.at(t.lat, t.lon)
                    val alt = t.altFt?.let { if (it <= 0) "GND" else "%,d ft".format(it) } ?: ""
                    floatArrayOf(p[0], p[1], t.track.toFloat() + g.turn) to listOf(t.call.ifEmpty { t.id.uppercase() } + if (t.type.isNotEmpty()) " ${t.type}" else "", alt).filter { it.isNotBlank() }.joinToString("\n")
                }
                kotlinx.coroutines.delay(6000)
            }
        }
    }

    // ---- 💭 notes pinned to words: a number on the page, the note behind it (typed, or written and drawn) ----

    private fun bubbleFile() = java.io.File(java.io.File(filesDir, "bubbles").apply { mkdirs() }, itemId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

    private fun bubbleList(): org.json.JSONArray = try { org.json.JSONArray(bubbleFile().readText()) } catch (e: Exception) { org.json.JSONArray() }

    private fun saveBubbles(a: org.json.JSONArray) { bubbleFile().writeText(a.toString()); refreshBubbles() }

    /** This page's bubbles, in reading order, on the page view. */
    private fun pageBubbles(): List<Pair<Int, org.json.JSONObject>> {
        val a = bubbleList()
        return (0 until a.length()).map { it to a.getJSONObject(it) }.filter { it.second.optInt("p") == pageIndex }
            .sortedWith(compareBy({ it.second.optDouble("y") }, { it.second.optDouble("x") }))
    }

    private fun refreshBubbles() {
        val list = pageBubbles()
        b.page.bubbles = list.map { floatArrayOf(it.second.optDouble("x").toFloat(), it.second.optDouble("y").toFloat()) }
        b.page.onBubble = { i -> list.getOrNull(i)?.let { editBubble(it.first) } }
    }

    private fun addBubble(x: Float, y: Float, words: String) {
        val a = bubbleList()
        a.put(org.json.JSONObject().put("p", pageIndex).put("x", x.toDouble()).put("y", y.toDouble()).put("w", words.take(200)).put("t", "").put("n", ""))
        saveBubbles(a)
        editBubble(a.length() - 1)
    }

    private fun editBubble(index: Int) {
        val a = bubbleList()
        val o = a.optJSONObject(index) ?: return
        val num = pageBubbles().indexOfFirst { it.first == index } + 1
        val input = EditText(this).apply {
            setText(o.optString("t")); minLines = 4; gravity = Gravity.TOP or Gravity.START
            hint = getString(R.string.bubble_hint); textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(4), dp(20), 0) }
        col.addView(TextView(this).apply { text = "“" + o.optString("w").replace('\n', ' ').take(140) + "”"; textSize = 13f; setTextColor(EfbUi.DIM); setPadding(0, 0, 0, dp(8)) })
        col.addView(input)
        lateinit var dlg: androidx.appcompat.app.AlertDialog
        col.addView(com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(if (o.optString("n").isEmpty()) R.string.bubble_draw else R.string.bubble_draw_open); isAllCaps = false
            setOnClickListener {
                o.put("t", input.text.toString()); saveBubbles(a)
                val book = o.optString("n").takeIf { it.isNotEmpty() }?.let { NoteBook.load(java.io.File(it)) }
                    ?: NoteBook.create(this@PdfViewerActivity, NoteBook.Style.BLANK, "💭 " + docTitle + " p." + (pageIndex + 1) + " #" + num).also {
                        o.put("n", it.file.path); saveBubbles(a)
                    }
                dlg.dismiss()
                NotePad.show(this@PdfViewerActivity, book, false)
            }
        })
        dlg = MaterialAlertDialogBuilder(this)
            .setTitle("💭 $num")
            .setView(android.widget.ScrollView(this).apply { addView(col) })
            .setPositiveButton(R.string.ok) { _, _ -> o.put("t", input.text.toString()); saveBubbles(a) }
            .setNeutralButton(R.string.delete) { _, _ ->
                val keep = org.json.JSONArray(); for (k in 0 until a.length()) if (k != index) keep.put(a.get(k))
                saveBubbles(keep)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun refreshBookmark() {
        val here = bookmarks.firstOrNull { it.page == pageIndex }
        b.page.bookmarked = here != null; book?.invalidate()
        if (here != null) b.page.ribbonColor = BookmarkGroups.color(this, here.group)
        keys[R.id.v_bookmark]?.let { it.setImageResource(if (openPages().any { p -> bookmarks.any { b -> b.page == p } }) R.drawable.ic_bookmark_on else R.drawable.ic_bookmark); it.imageTintList = tint(if (openPages().any { p -> bookmarks.any { b -> b.page == p } }) EfbUi.BAD else Glass.ink) }
        b.strip.bookmarks(bookmarks.map { it.page to BookmarkGroups.color(this, it.group) })
    }

    private fun chapterTitle(page: Int): String {
        val chapter = (links?.chapters.orEmpty().filter { it.page in 0..page } +
            printed?.chapters.orEmpty().filter { it.page in 0..page }).maxByOrNull { it.page }
        return chapter?.title?.substringBefore("  (") ?: ""
    }

    /** The bookmark button: a new page asks which group; a marked page offers its choices. */
    private fun toggleBookmark() {
        val existing = bookmarks.firstOrNull { it.page == pageIndex }
        if (existing != null) {
            editBookmark(existing)
            return
        }
        chooseGroup(getString(R.string.bm_add_to)) { group ->
            bookmarks.add(Bookmark(pageIndex, chapterTitle(pageIndex), group))
            saveBookmarks()
            Toast.makeText(this, getString(R.string.bm_added_group, pageIndex + 1, group), Toast.LENGTH_SHORT).show()
        }
    }

    private fun chooseGroup(title: String, done: (String) -> Unit) {
        val groups = BookmarkGroups.all(this)
        val labels = groups.map { g ->
            android.text.SpannableString("●  " + g.name).apply {
                setSpan(android.text.style.ForegroundColorSpan(g.color), 0, 1, 0)
            }
        } + listOf<CharSequence>(getString(R.string.bm_new_group))
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < groups.size) done(groups[which].name) else askText(getString(R.string.bm_new_group), "") { name ->
                    done(BookmarkGroups.add(this, name).name)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun editBookmark(bm: Bookmark) {
        val items = arrayOf(getString(R.string.bm_rename), getString(R.string.bm_move_group), getString(R.string.bm_delete))
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.pdf_page_short, bm.page + 1) + if (bm.title.isNotEmpty()) "  ·  ${bm.title}" else "")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> askText(getString(R.string.bm_name), bm.title) { bm.title = it; saveBookmarks() }
                    1 -> chooseGroup(getString(R.string.bm_move_group)) { bm.group = it; saveBookmarks() }
                    else -> {
                        bookmarks.remove(bm)
                        saveBookmarks()
                        Toast.makeText(this, R.string.bm_removed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun askText(title: String, value: String, done: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(value)
            setSingleLine()
            setSelection(text.length)
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(done) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** The bookmarks on their own, by group, with page numbers. */
    private fun showBookmarks() {
        if (bookmarks.isEmpty()) {
            Toast.makeText(this, R.string.bm_none, Toast.LENGTH_LONG).show()
            return
        }
        val labels = ArrayList<CharSequence>()
        val targets = ArrayList<Bookmark?>()
        for (g in BookmarkGroups.all(this) + bookmarks.map { it.group }.distinct()
            .filter { n -> BookmarkGroups.all(this).none { it.name == n } }.map { BookmarkGroups.Group(it, BookmarkGroups.color(this, it)) }) {
            val inGroup = bookmarks.filter { it.group == g.name }.sortedBy { it.page }
            if (inGroup.isEmpty()) continue
            labels.add(android.text.SpannableString("●  " + g.name).apply {
                setSpan(android.text.style.ForegroundColorSpan(g.color), 0, 1, 0)
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length, 0)
            })
            targets.add(null)
            for (bm in inGroup) {
                labels.add("      " + getString(R.string.pdf_page_short, bm.page + 1) + if (bm.title.isNotEmpty()) "  ·  ${bm.title}" else "")
                targets.add(bm)
            }
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.bm_list)
            .setItems(labels.toTypedArray()) { _, which -> targets[which]?.let { jump(it.page) } }
            .setNegativeButton(R.string.cancel, null)
            .show()
        dialog.listView?.setOnItemLongClickListener { _, _, position, _ ->
            val bm = targets.getOrNull(position) ?: return@setOnItemLongClickListener false
            dialog.dismiss()
            editBookmark(bm)
            true
        }
    }

    // ---- selected text ----

    private fun onTextSelected(text: String) {
        val items = arrayOf(getString(R.string.sel_highlight), getString(R.string.sel_copy),
            getString(R.string.ai_explain_sel), getString(R.string.ai_ask_sel), getString(R.string.sel_speak), getString(R.string.sel_later), getString(R.string.sel_translate), getString(R.string.sel_bubble))
        MaterialAlertDialogBuilder(this)
            .setTitle(text.replace('\n', ' ').take(80) + if (text.length > 80) "…" else "")
            .setItems(items) { _, which ->
                if (which == 7) {
                    val at = b.page.selectionAnchor()
                    b.page.clearSelection()
                    if (at != null) addBubble(at[0], at[1], text)
                } else if (which == 6) {
                    b.page.clearSelection()
                    Translate.show(this, text)
                } else if (which == 5) {
                    addLater(text)
                    b.page.clearSelection()
                } else if (which == 4) {
                    b.page.clearSelection()
                    speak(text)
                } else if (which == 2 || which == 3) {
                    b.page.clearSelection()
                    if (which == 2) askAssistant(text, getString(R.string.ai_p_explain_sel)) else askAssistant(text)
                } else if (which == 0) {
                    b.page.highlightSelection(markerColor)
                } else {
                    val cm = getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("text", text))
                    Toast.makeText(this, R.string.sel_copied, Toast.LENGTH_SHORT).show()
                    b.page.clearSelection()
                }
            }
            .setOnCancelListener { b.page.clearSelection() }
            .setNegativeButton(R.string.cancel) { _, _ -> b.page.clearSelection() }
            .setOnDismissListener { leaveDesk() }
            .show()
    }

    // ---- searching the book ----

    private var lastFind = ""

    /** Every page the words are on, with the line around them; tap one to go there. */
    private fun searchBook() {
        val input = EditText(this).apply { hint = getString(R.string.find_hint); setSingleLine(); setText(lastFind); selectAll() }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.find_title)
            .setView(box)
            .setPositiveButton(R.string.find_go) { _, _ -> runSearch(input.text.toString().trim()) }
            .setNegativeButton(R.string.cancel, null)
            .apply { if (b.page.find != null) setNeutralButton(R.string.find_clear) { _, _ -> b.page.find = null } }
            .show()
        input.setOnEditorActionListener { _, _, _ -> dialog.dismiss(); runSearch(input.text.toString().trim()); true }
        input.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    private fun runSearch(q: String) {
        if (q.length < 2) return
        lastFind = q
        val l = links ?: run { Toast.makeText(this, R.string.find_wait, Toast.LENGTH_SHORT).show(); return }
        val count = renderer?.pageCount ?: return
        val hits = ArrayList<Pair<Int, String>>()
        val status = TextView(this).apply { setPadding(dp(22), dp(10), dp(22), dp(4)); textSize = 13f }
        val list = android.widget.ListView(this)
        val adapter = android.widget.ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, ArrayList())
        list.adapter = adapter
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(status); addView(list, LinearLayout.LayoutParams(-1, dp(420))) }
        var job: kotlinx.coroutines.Job? = null
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("🔎 $q")
            .setView(col)
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { job?.cancel() }
            .show()
        list.setOnItemClickListener { _, _, pos, _ ->
            val page = hits.getOrNull(pos)?.first ?: return@setOnItemClickListener
            dialog.dismiss()
            b.page.find = q
            // The words found are lit on the page by itself.
            if (booking()) { desk = true; backToBook.isEnabled = true }
            jump(page)
        }
        val needle = q.lowercase()
        job = lifecycleScope.launch {
            for (i in 0 until count) {
                val text = withContext(linkThread) { l.textOf(i) }
                val low = text.lowercase()
                var at = low.indexOf(needle)
                var n = 0
                while (at >= 0 && n < 3) {
                    val from = maxOf(0, at - 40)
                    val to = minOf(text.length, at + needle.length + 60)
                    val line = (if (from > 0) "…" else "") + text.substring(from, to).replace(Regex("\\s+"), " ") + if (to < text.length) "…" else ""
                    hits.add(i to line)
                    adapter.add(getString(R.string.find_hit, i + 1, line))
                    n++
                    at = low.indexOf(needle, at + needle.length)
                }
                status.text = getString(R.string.find_progress, i + 1, count, hits.size)
            }
            status.text = getString(R.string.find_done, hits.size)
        }
    }

    // ---- read later: a paragraph marked, to come back to ----

    private fun laterKey() = "later_$itemId"

    private fun later(): org.json.JSONArray = try { org.json.JSONArray(VaultLock.prefs(this).getString(laterKey(), "[]")) } catch (e: Exception) { org.json.JSONArray() }

    private fun addLater(text: String) {
        val a = later()
        a.put(org.json.JSONObject().put("p", pageIndex).put("y", b.page.selectionTop().toDouble())
            .put("t", text.replace(Regex("\\s+"), " ").trim().take(160)).put("d", System.currentTimeMillis()))
        VaultLock.prefs(this).edit().putString(laterKey(), a.toString()).apply()
        Toast.makeText(this, R.string.later_saved, Toast.LENGTH_SHORT).show()
    }

    /** The paragraphs kept to read later, and where you stopped last time. */
    private fun showLater() {
        val a = later()
        val rows = ArrayList<String>()
        val pages = ArrayList<Int>()
        val last = VaultLock.prefs(this).getInt("pdf_$itemId", -1)
        if (last >= 0) { rows.add(getString(R.string.later_where, last + 1)); pages.add(last) }
        for (i in a.length() - 1 downTo 0) {
            val o = a.getJSONObject(i)
            rows.add("📍 p. ${o.optInt("p") + 1} · ${o.optString("t")}")
            pages.add(o.optInt("p"))
        }
        if (rows.isEmpty()) { Toast.makeText(this, R.string.later_none, Toast.LENGTH_LONG).show(); return }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.later_title)
            .setItems(rows.toTypedArray()) { _, w -> jump(pages[w]) }
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            // Long press one to take it off the list.
            dialog.listView?.setOnItemLongClickListener { _, _, pos, _ ->
                val k = pos - (if (last >= 0) 1 else 0)
                if (k < 0) return@setOnItemLongClickListener false
                val idx = a.length() - 1 - k
                val keep = org.json.JSONArray()
                for (i in 0 until a.length()) if (i != idx) keep.put(a.get(i))
                VaultLock.prefs(this).edit().putString(laterKey(), keep.toString()).apply()
                dialog.dismiss()
                Toast.makeText(this, R.string.later_removed, Toast.LENGTH_SHORT).show()
                true
            }
        }
        dialog.show()
    }

    // ---- reading aloud ----

    private var tts: android.speech.tts.TextToSpeech? = null

    /** The chosen words read out, in English (or Arabic when they are Arabic). */
    private fun speak(text: String) {
        val clean = text.replace(Regex("-\\n"), "").replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return
        val arabic = clean.any { it in '\u0600'..'\u06FF' }
        val go = { t: android.speech.tts.TextToSpeech ->
            t.language = if (arabic) java.util.Locale("ar") else java.util.Locale.US
            t.setSpeechRate(1.0f)
            // Long passages in pieces the engine accepts.
            clean.chunked(3500).forEachIndexed { i, part ->
                t.speak(part, if (i == 0) android.speech.tts.TextToSpeech.QUEUE_FLUSH else android.speech.tts.TextToSpeech.QUEUE_ADD, null, "s$i")
            }
            Unit
        }
        tts?.let { go(it); return }
        var t: android.speech.tts.TextToSpeech? = null
        t = android.speech.tts.TextToSpeech(this) { ok ->
            if (ok == android.speech.tts.TextToSpeech.SUCCESS) t?.let { tts = it; go(it) }
        }
        Toast.makeText(this, R.string.sel_speaking, Toast.LENGTH_SHORT).show()
    }

    // ---- the study assistant ----

    /** From the menu: about the whole page; from a selection: about the chosen words. */
    /** Gemini about this page: the page as a picture (figures and tables too), and any selected words. */
    private fun askAssistant(selected: String?, start: String? = null) {
        val bmp = (b.page.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
        val jpeg = bmp?.let {
            // About 1000 px wide: the text stays readable to Gemini, and the picture is light to send.
            val w = minOf(1000, it.width)
            val small = if (it.width > w) Bitmap.createScaledBitmap(it, w, (it.height.toFloat() * w / it.width).toInt(), true) else it
            java.io.ByteArrayOutputStream().also { o -> small.compress(Bitmap.CompressFormat.JPEG, 72, o) }.toByteArray()
        }
        AiChatActivity.open(this, jpeg, selected, docTitle.removeSuffix(".pdf"), pageIndex + 1, start)
    }

    /**
     * The contents as a reader expects: a sheet with the book's chapters (sections fold under their
     * chapter, the one being read lit and in view), a search over the titles, then bookmarks and
     * pages with notes. A long press on a bookmark renames or removes it.
     */
    private fun showContents() {
        val total = renderer?.pageCount ?: 0
        val chapters = (links?.chapters.orEmpty().filter { it.page in 0 until maxOf(total, 1) })
            .ifEmpty { printed?.chapters.orEmpty() }
            // No outline and no printed contents: the book's own headings still make one.
            .ifEmpty { printed?.fromHeadings.orEmpty().filter { it.page in 0 until maxOf(total, 1) } }
        val noted = marks.pages.filterValues { it.isNotEmpty() }.keys.sorted()
        if (chapters.isEmpty() && bookmarks.isEmpty() && noted.isEmpty()) {
            val msg = if (printed == null && links != null) R.string.pdf_preparing_wait else R.string.contents_empty
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            return
        }
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)); setBackgroundColor(EfbUi.BG) }
        val tabs = com.google.android.material.tabs.TabLayout(this).apply {
            setBackgroundColor(EfbUi.BG); setTabTextColors(EfbUi.DIM, EfbUi.ACCENT); setSelectedTabIndicatorColor(EfbUi.ACCENT)
            tabMode = com.google.android.material.tabs.TabLayout.MODE_SCROLLABLE
        }
        val names = listOf(getString(R.string.pdf_contents) + " · ${chapters.size}", getString(R.string.bm_header) + " · ${bookmarks.size}", getString(R.string.notes_header) + " · ${noted.size}")
        for (n in names) tabs.addTab(tabs.newTab().setText(n))
        root.addView(tabs)
        val search = EditText(this).apply { hint = getString(R.string.find_hint); setSingleLine(); textSize = 15f }
        root.addView(search)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = android.widget.ScrollView(this).apply { addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.72).toInt()))
        // The chapter being read: the last one starting at or before this page.
        val here = chapters.indices.lastOrNull { chapters[it].page <= pageIndex } ?: -1
        val open = HashSet<Int>()   // top-level chapters unfolded
        chapters.indices.lastOrNull { it <= here && chapters[it].level == 0 }?.let { open.add(it) }
        fun row(title: CharSequence, page: Int, level: Int, lit: Boolean, fold: String?, onFold: (() -> Unit)?, onLong: (() -> Unit)? = null): View {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8 + level * 16), dp(11), dp(8), dp(11))
                background = if (lit) EfbUi.cardBg(this@PdfViewerActivity, EfbUi.pick(0xFF1E3358.toInt(), 0xFFDCE9FF.toInt()), 10) else null
                setOnClickListener { sheet.dismiss(); jump(page) }
                onLong?.let { f -> setOnLongClickListener { sheet.dismiss(); f(); true } }
            }
            r.addView(TextView(this).apply {
                text = fold ?: ""; textSize = 14f; setTextColor(EfbUi.DIM); gravity = Gravity.CENTER
                if (onFold != null) setOnClickListener { onFold() }
            }, LinearLayout.LayoutParams(dp(26), -2))
            r.addView(TextView(this).apply {
                text = title; textSize = if (level == 0) 15.5f else 14.5f; setTextColor(if (lit) EfbUi.ACCENT else EfbUi.TEXT)
                if (level == 0) typeface = EfbUi.MEDIUM
                maxLines = 3
            }, LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(TextView(this).apply {
                text = (printed?.labels?.getOrNull(page) ?: (page + 1).toString()); textSize = 13f; setTextColor(EfbUi.DIM)
                typeface = android.graphics.Typeface.MONOSPACE; setPadding(dp(10), 0, 0, 0)
            })
            return r
        }
        var litView: View? = null
        fun fill() {
            list.removeAllViews(); litView = null
            val q = search.text.toString().trim()
            when (tabs.selectedTabPosition) {
                0 -> {
                    if (chapters.isEmpty()) list.addView(EfbUi.text(this, getString(R.string.contents_empty), 14f, EfbUi.DIM))
                    var i = 0
                    while (i < chapters.size) {
                        val c = chapters[i]
                        // Its sections: everything after it with a deeper level.
                        var end = i + 1
                        while (end < chapters.size && chapters[end].level > c.level) end++
                        val hasKids = end > i + 1 && c.level == 0
                        if (q.isNotEmpty()) {
                            if (c.title.contains(q, true)) list.addView(row(c.title, c.page, c.level, i == here, null, null))
                            i++; continue
                        }
                        val unfolded = !hasKids || i in open
                        val idx = i
                        val v = row(c.title, c.page, c.level, i == here, if (hasKids) (if (unfolded) "▾" else "▸") else null,
                            if (hasKids) ({ if (!open.add(idx)) open.remove(idx); fill() }) else null)
                        list.addView(v)
                        if (i == here) litView = v
                        if (c.level == 0 && hasKids && !unfolded) { i = end; continue }
                        i++
                    }
                }
                1 -> {
                    if (bookmarks.isEmpty()) list.addView(EfbUi.text(this, getString(R.string.bm_none), 14f, EfbUi.DIM))
                    for (bm in bookmarks.sortedBy { it.page }) {
                        val t = "🔖  " + bm.group + if (bm.title.isNotEmpty()) "  ·  ${bm.title}" else ""
                        if (q.isEmpty() || t.contains(q, true)) list.addView(row(t, bm.page, 0, bm.page == pageIndex, null, null) { editBookmark(bm) })
                    }
                }
                else -> {
                    if (noted.isEmpty()) list.addView(EfbUi.text(this, getString(R.string.contents_empty), 14f, EfbUi.DIM))
                    for (pg in noted) list.addView(row("✏️  " + getString(R.string.notes_count, marks.on(pg).size), pg, 0, pg == pageIndex, null, null))
                }
            }
            litView?.let { v -> scroll.post { scroll.scrollTo(0, (v.top - dp(80)).coerceAtLeast(0)) } }
        }
        tabs.addOnTabSelectedListener(object : com.google.android.material.tabs.TabLayout.OnTabSelectedListener {
            override fun onTabSelected(t: com.google.android.material.tabs.TabLayout.Tab) = fill()
            override fun onTabUnselected(t: com.google.android.material.tabs.TabLayout.Tab) {}
            override fun onTabReselected(t: com.google.android.material.tabs.TabLayout.Tab) {}
        })
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) = fill()
        })
        if (chapters.isEmpty()) tabs.getTabAt(if (bookmarks.isNotEmpty()) 1 else 2)?.select()
        fill()
        sheet.setContentView(root)
        sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        sheet.show()
    }

    private fun askPage() {
        val count = renderer?.pageCount ?: return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.pdf_goto_hint, count)
            setSingleLine()
        }
        val pad = (resources.displayMetrics.density * 20).toInt()
        val box = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pdf_goto)
            .setView(box)
            .setPositiveButton(R.string.pdf_go) { _, _ ->
                val n = input.text.toString().toIntOrNull() ?: return@setPositiveButton
                jump(n.coerceIn(1, count) - 1)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
        input.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }
}
