package com.saudi.privatevault

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject

/**
 * The book itself: the pages kept from study, read one at a time the way a book is read.
 *
 * A page carries the question, the explanation written in the pilot's own words, and anything
 * drawn over it — a diagram sketched out, an arrow to the part that matters, a circle round the
 * figure to remember — in whatever colour it was drawn in. The ink belongs to the page and comes
 * back with it.
 *
 * The contents list every page by subject, as a book's contents do, and a page can be moved
 * forward or back so the book ends up in the order its owner wants to read it in.
 */
class StudyBookReaderActivity : BaseActivity(), PenHost {
    override val alwaysDark = true

    private val prefs by lazy { VaultLock.prefs(this) }
    private lateinit var pages: JSONArray
    private var at = 0
    /** Keeps what is written on the figure that is open, should the app be left and closed from there. */
    private var figureKeep: (() -> Unit)? = null
    /** The flight computer over the page. */
    private val deck by lazy { FlightDeck(this) }
    /** Where the page is scrolled to, kept while the same page is drawn again (the pen put out or away). */
    private var pageScroll = 0
    private var pageScrollAt = -1
    private fun dp(v: Int) = EfbUi.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = SbUi.BACK
        window.navigationBarColor = SbUi.BACK
        pages = try { JSONArray(prefs.getString(KEY, "[]")) } catch (e: Exception) { JSONArray() }
        mendAll()
        if (pages.length() == 0) { finish(); return }
        if (prefs.getBoolean(KEY_AUTO, true)) autoSort()
        at = intent.getIntExtra(EXTRA_AT, prefs.getInt(KEY_AT, 0)).coerceIn(0, pages.length() - 1)
        // Sent here for one page, wherever the book's order has put it.
        intent.getLongExtra(EXTRA_STAMP, 0L).let { st -> if (st > 0) (0 until pages.length()).firstOrNull { pages.optJSONObject(it)?.optLong("at") == st }?.let { at = it; if (at !in visible()) tab = "all" } }
        visible().let { v -> if (v.isEmpty()) tab = "all" else if (at !in v) at = v.first() }
        build()
        paint()
        // A page studied in the background while the book is open: kept in this copy too, so saving does not lose it.
        CardPrep.onField = { stamp, k, v ->
            for (i in 0 until pages.length()) pages.optJSONObject(i)?.let { if (it.optLong("at") == stamp) it.put(k, v) }
        }
        // What the laptop holds that this phone has not got yet: taken, and the book shown again.
        StudyBookSync.soon(this) { n ->
            if (n > 0 && !isFinishing) {
                // What was written since the book was last put away goes on with its page.
                ink.write(); val now = page(); val stamp = now.optLong("at"); val pen = now.optJSONObject("pen")
                pages = try { JSONArray(prefs.getString(KEY, "[]")) } catch (e: Exception) { pages }
                mendAll()
                if (stamp != 0L) (0 until pages.length()).firstOrNull { pages.optJSONObject(it)?.optLong("at") == stamp }?.let { at = it; if (pen != null) pages.optJSONObject(it)?.put("pen", pen) }
                if (pages.length() > 0) { at = at.coerceIn(0, pages.length() - 1); paint() }
            }
        }
    }

    /** Questions kept with a choice swallowed by the reason above it are put right as the book opens. */
    private fun mendAll() { for (i in 0 until pages.length()) try { pages.optJSONObject(i)?.let { StudyParse.mend(it) } } catch (e: Exception) { } }

    override fun onDestroy() { super.onDestroy(); CardPrep.onField = null }

    /** The tablet turned: the page is laid out again in place, and a figure open over it stays open. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::stage.isInitialized) return
        save()
        stage.post { if (!isFinishing) { paint(); if (pens.active) stage.post { pens.dock() } } }
    }

    override fun onPause() { super.onPause(); hoverPop?.dismiss(); hoverWait.removeCallbacksAndMessages(null); figureKeep?.invoke(); save(); StudyBookSync.soon(this) }

    private fun save() {
        if (::ink.isInitialized) ink.write()
        prefs.edit().putString(KEY, pages.toString()).putInt(KEY_AT, at).apply()
    }

    private fun page(): JSONObject = pages.optJSONObject(at) ?: JSONObject()

    // ---- the order the book puts itself in ----

    private val RE_UNIT_NO = Regex("""Unit\s*(\d+)""")
    private val RE_SUB_NO = Regex("""Subunit\s*(\d+)""")
    private val RE_HEAD_NO = Regex("""^(\d+)\.(\d+)""")

    /**
     * Where a page belongs in the book.
     *
     * A question bank is already a book with an order of its own — unit, then subunit, then the
     * number of the question — and that is the order it is meant to be studied in. A passage of
     * the book is numbered the same way, 3.10 being the tenth section of unit three, and it comes
     * before the questions on it. Anything the page does not say falls to the back, kept together
     * by subject and then by when it was taken.
     */
    private fun orderOf(p: JSONObject): IntArray {
        val head = p.optString("head")
        RE_HEAD_NO.find(head)?.let {
            return intArrayOf(it.groupValues[1].toInt(), it.groupValues[2].toInt(), 0)
        }
        val u = RE_UNIT_NO.find(p.optString("unit"))?.groupValues?.get(1)?.toIntOrNull() ?: 9999
        val sb = RE_SUB_NO.find(p.optString("sub"))?.groupValues?.get(1)?.toIntOrNull() ?: 9999
        val q = p.optString("n").toIntOrNull() ?: 9998
        return intArrayOf(u, sb, q)
    }

    /** The chapter a page sits under, for the contents. */
    private fun chapterOf(p: JSONObject): String {
        val head = p.optString("head")
        RE_HEAD_NO.find(head)?.let { return "Unit ${it.groupValues[1]}" }
        val u = p.optString("unit")
        if (u.isNotEmpty()) return u
        return p.optString("t", "GENERAL")
    }

    /** The book sorts itself into that order, keeping the page being read under the finger. */
    private fun autoSort() {
        val here = pages.optJSONObject(at)
        val list = (0 until pages.length()).mapNotNull { pages.optJSONObject(it) }
        val sorted = list.sortedWith(compareBy(
            { orderOf(it)[0] }, { orderOf(it)[1] }, { orderOf(it)[2] },
            { it.optString("t") }, { it.optLong("at") },
        ))
        val out = JSONArray()
        for (o in sorted) out.put(o)
        pages = out
        if (here != null) {
            val i = sorted.indexOfFirst { it === here }
            if (i >= 0) at = i
        }
    }

    private fun chip(label: String, colour: Int, go: () -> Unit) = TextView(this).apply {
        text = label; textSize = 12.5f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
        typeface = EfbUi.MEDIUM
        background = EfbUi.cardBg(this@StudyBookReaderActivity, colour, 9)
        setPadding(dp(11), dp(8), dp(11), dp(8))
        setOnClickListener { go() }
    }

    /** Which book is open: the questions, the lessons, or both together. */
    private var tab: String
        get() = prefs.getString("study_tab", "all") ?: "all"
        set(v) { prefs.edit().putString("study_tab", v).apply() }

    private fun inTab(p: JSONObject?) = when (tab) {
        "qa" -> p?.optString("kind") == "qa"
        "note" -> p != null && p.optString("kind") != "qa"
        else -> true
    }

    /** The pages of the open book, in the book's order. */
    private fun visible(): List<Int> = (0 until pages.length()).filter { inTab(pages.optJSONObject(it)) }

    private fun switchTab(t: String) {
        save()
        tab = t
        val v = visible()
        if (v.isNotEmpty() && at !in v) at = v.first()
        paint()
    }

    private fun go(to: Int) {
        save()
        at = to.coerceIn(0, pages.length() - 1)
        paint()
    }

    // ---- the screen ----

    private lateinit var stage: android.widget.FrameLayout
    private lateinit var head: LinearLayout
    private lateinit var scroller: ScrollView
    private lateinit var cols: LinearLayout
    private lateinit var ink: BookInk
    private lateinit var pens: PenCase
    private lateinit var dock: LinearLayout
    private var side: View? = null
    private fun wide() = resources.configuration.let { it.screenWidthDp >= 840 && it.screenWidthDp > it.screenHeightDp }

    private fun build() {
        stage = android.widget.FrameLayout(this).apply { setBackgroundColor(SbUi.BACK); layoutDirection = View.LAYOUT_DIRECTION_LTR }
        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        head = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(7), dp(12), dp(7)) }; main.addView(head)
        cols = LinearLayout(this)
        val sheet = AnnotatedPageView(this).apply { flat = true; contentDescription = "The page to write on" }
        val paper = BookInk.Paper(this).apply { addView(cols, android.widget.FrameLayout.LayoutParams(-1, -2)); addView(sheet, android.widget.FrameLayout.LayoutParams(-1, -1)) }
        scroller = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; addView(paper, android.widget.FrameLayout.LayoutParams(-1, -2)) }
        scroller.setOnScrollChangeListener { _, _, y, _, _ -> pageScroll = y }
        main.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f)); stage.addView(main, android.widget.FrameLayout.LayoutParams(-1, -1))
        ink = BookInk(paper, sheet); paper.onLaid = { ink.settle() }
        // While the pen writes, a tap of the finger still presses what is under the sheet.
        sheet.passFinger = { e -> MotionEvent.obtain(e).let { cols.dispatchTouchEvent(it); it.recycle() } }
        dock = LinearLayout(this).apply { gravity = Gravity.CENTER; background = SbUi.rounded(context, 0xF522262E.toInt(), 31, 0x24FFFFFF); elevation = dp(10).toFloat(); setPadding(dp(6), dp(6), dp(6), dp(6)); isClickable = true }
        stage.addView(dock, android.widget.FrameLayout.LayoutParams(-2, dp(62), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(14) })
        pens = PenCase(this, stage, sheet, "book_").apply {
            night = 0xFFFFFFFF.toInt(); under = main
            clear = { android.graphics.Rect(0, head.height, 0, 0) }
            onDone = { penning(false) }
            keep { written() }
        }
        ink.onMoved = { pens.forget() }
        val outer = android.widget.FrameLayout(this).apply { setBackgroundColor(SbUi.BACK); addView(stage, android.widget.FrameLayout.LayoutParams(-1, -1)) }
        setContentView(outer)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(outer) { _, ins ->
            val bars = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()); val keys = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
            outer.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keys)); ins
        }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) { override fun handleOnBackPressed() { if (side != null) shut() else if (pens.active) penning(false) else finish() } })
    }

    private var noteRoom: LinearLayout? = null
    /** Something was written, moved or rubbed out. */
    private fun written() {
        ink.write()
        // The note always has room left under its last line.
        noteRoom?.let { n -> val high = maxOf(dp(150), (ink.low("note") * n.width).toInt() + dp(70)); if (n.minimumHeight < high) { n.minimumHeight = high; n.requestLayout() } }
    }

    private fun penning(on: Boolean) {
        if (on) pens.open() else { pens.close(); ink.write() }
        QuickTools.show(this, !on); dock.visibility = if (on) View.GONE else View.VISIBLE
    }
    override fun pens(): Boolean { if (pens.active) pens.tray?.fold(false) else penning(true); return true }

    private fun card(pad: Int = 18) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = SbUi.rounded(context, SbUi.CARD, 20, SbUi.EDGE); setPadding(dp(pad), dp(pad), dp(pad), dp(pad)) }
    private fun gap() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }

    private fun paint() {
        val p = page(); placed.clear(); hoverPop?.dismiss(); noteRoom = null; aiSee = null
        val keep = if (pageScrollAt == at) pageScroll else 0; pageScrollAt = at
        header(p); docked()
        cols.removeAllViews(); ink.start(p); pens.forget()
        if ((p.optJSONArray("ink")?.length() ?: 0) > 0) whole(p)
        else {
            cols.setPadding(dp(12), 0, dp(12), dp(110))
            fun column(weight: Float) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { cols.addView(it, LinearLayout.LayoutParams(0, -2, weight)) }
            val left = column(1f)
            val right = if (wide()) { (left.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(12); column(1.02f) } else left
            val words = BookInk.Frozen(this).apply { addView(card().also { if (p.optString("kind") == "qa") asked(it, p) else lesson(it, p) }) }
            left.addView(words, gap()); ink.part("q", words)
            figures(right, p); aiCard(right, p); noteCard(right, p)
            p.optString("u").takeIf { it.isNotEmpty() }?.let { left.addView(EfbUi.text(this, it, 10.5f, 0xFF5D6873.toInt()).apply { maxLines = 2; setPadding(dp(6), 0, dp(6), dp(8)) }) }
        }
        if (prefs.getBoolean("sb_translate", false)) wordTranslate(cols, cols)
        pageScroll = keep; scroller.scrollTo(0, 0); if (keep > 0) scroller.post { scroller.scrollTo(0, keep) }
    }

    /** A page written on before the page had parts: laid out as it was then, for the ink to stay on its words. */
    private fun whole(p: JSONObject) {
        cols.setPadding(0, 0, 0, 0)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }
        if (p.optString("kind") == "qa") qaTemplate(col, p) else noteTemplate(col, p)
        figure(col, p); aiBlock(col, p); myNote(col, p)
        p.optString("u").takeIf { it.isNotEmpty() }?.let { col.addView(EfbUi.text(this, it, 10.5f, 0xFF5D6873.toInt()).apply { maxLines = 2; setPadding(0, dp(16), 0, 0) }) }
        col.addView(View(this), LinearLayout.LayoutParams(-1, dp(360)))
        cols.addView(col, LinearLayout.LayoutParams(-1, -2)); ink.part(BookInk.WHOLE, col)
    }

    private fun header(p: JSONObject) {
        head.removeAllViews()
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }; head.addView(row)
        fun key(icon: Int, what: String, on: Boolean = false, go: () -> Unit) = row.addView(SbUi.key(this, icon, what, if (on) SbUi.GREEN else SbUi.CHIP, 21, 11) { go() }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(8) })
        key(R.drawable.ic_back, "Leave the book") { finish() }
        key(R.drawable.ic_contents, "Contents") { contents() }
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), 0, dp(10), 0); contentDescription = "Titles"; setOnClickListener { titles() } }
        fun line(t: String, size: Float, c: Int, b: Boolean) = names.addView(EfbUi.text(this, t, size, c, bold = b).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        line(SbUi.subject(p.optString("t", "GENERAL")), 17f, -1, true)
        listOf(p.optString("src"), p.optString("unit"), p.optString("head")).firstOrNull { it.isNotEmpty() }?.let { line(it, 12.5f, SbUi.DIM, false) }
        row.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        // The two books: the questions, and the lessons from the course, each on its own.
        val seg = LinearLayout(this).apply { background = SbUi.rounded(context, SbUi.CHIP, 21); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        val nQ = (0 until pages.length()).count { pages.optJSONObject(it)?.optString("kind") == "qa" }
        val narrow = resources.configuration.screenWidthDp < 700
        for ((k, t, n) in listOf(Triple("qa", "Questions", nQ), Triple("note", "Lessons", pages.length() - nQ), Triple("all", "All", 0))) {
            val on = tab == k
            seg.addView(EfbUi.text(this, android.text.SpannableStringBuilder(t).apply { if (n > 0) { append("  $n"); setSpan(android.text.style.ForegroundColorSpan(if (on) 0xFFCFE2FF.toInt() else 0xFF6E7886.toInt()), t.length, length, 0) } },
                14f, if (on) -1 else 0xFFA9B2BF.toInt(), bold = true).apply { gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0); background = SbUi.pressable(context, if (on) SbUi.BLUE else 0, 17); contentDescription = t; setOnClickListener { switchTab(k) } },
                LinearLayout.LayoutParams(if (narrow) 0 else -2, dp(34), if (narrow) 1f else 0f))
        }
        if (narrow) head.addView(seg, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(7) }) else row.addView(seg, LinearLayout.LayoutParams(-2, dp(42)).apply { marginEnd = dp(12) })
        // Translation on the page: off until it is wanted, so the text reads and selects as normal.
        val tr = prefs.getBoolean("sb_translate", false)
        key(R.drawable.ic_translate, "Arabic of the word under the pen", tr) {
            prefs.edit().putBoolean("sb_translate", !tr).apply()
            Toast.makeText(this, if (!tr) "Arabic on: rest the pen on a word, or select text" else "Arabic off", Toast.LENGTH_SHORT).show()
            save(); paint()
        }
        key(R.drawable.ic_home_pdf, "The book as a PDF") { exportPdf() }
    }

    /** The way through the book, the pens, the note and the rest. */
    private fun docked() {
        dock.removeAllViews(); val vis = visible(); val pos = vis.indexOf(at)
        fun key(icon: Int, what: String, colour: Int = 0, on: Boolean = true, go: (View) -> Unit) = dock.addView(SbUi.key(this, icon, what, colour, 25, 13) { go(it) }.apply { isEnabled = on; alpha = if (on) 1f else 0.3f }, LinearLayout.LayoutParams(dp(50), dp(50)).apply { marginStart = dp(2) })
        key(R.drawable.ic_chev_left, "The page before", on = pos > 0) { go(vis[pos - 1]) }
        val n = "${(if (pos >= 0) pos else at) + 1}"; val of = " / ${if (pos >= 0) vis.size else pages.length()}"
        dock.addView(EfbUi.text(this, android.text.SpannableString(n + of).apply { setSpan(android.text.style.ForegroundColorSpan(SbUi.DIM), n.length, length, 0) }, 15.5f, -1, bold = true).apply {
            gravity = Gravity.CENTER; background = SbUi.pressable(context, 0, 25); setPadding(dp(8), 0, dp(8), 0); contentDescription = "Page $n$of"; setOnClickListener { contents() } }, LinearLayout.LayoutParams(-2, dp(50)).apply { marginStart = dp(2) })
        key(R.drawable.ic_chev_right, "The next page", on = pos >= 0 && pos < vis.size - 1) { go(vis[pos + 1]) }
        dock.addView(View(this).apply { setBackgroundColor(0x24FFFFFF) }, LinearLayout.LayoutParams(maxOf(1, dp(1)), dp(28)).apply { setMargins(dp(8), 0, dp(6), 0) })
        key(R.drawable.ic_fab_pencil, "Write on the page", SbUi.BLUE) { penning(true) }
        key(R.drawable.ic_oral_keys, "Type a note") { editPage() }
        key(R.drawable.ic_more, "More") { more(it) }
    }

    // ---- the parts of a page ----

    /** A question: where it comes from, what is asked and given, and its choices with the right one marked. */
    private fun asked(col: LinearLayout, p: JSONObject) {
        val chips = SbUi.Flow(this, dp(8))
        chips.addView(SbUi.chip(this, "Question" + p.optString("n").let { if (it.isEmpty()) "" else " $it" }, 0xFF17334F.toInt(), 0xFF8CC4FF.toInt()))
        p.optString("sub").ifEmpty { p.optString("unit") }.replace(Regex("^(Study )?(Sub)?[Uu]nit\\s*[\\d.]+\\s*[:·]?\\s*"), "").takeIf { it.isNotEmpty() }?.let { chips.addView(SbUi.chip(this, it)) }
        p.optString("acs").takeIf { it.isNotEmpty() }?.let { chips.addView(SbUi.chip(this, it)) }
        col.addView(chips, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        art = p.optJSONArray("inl")
        given(col, p.optString("q"))
        val ans = p.optString("ans"); val ch = p.optJSONArray("ch")
        for (i in 0 until (ch?.length() ?: 0)) {
            val o = ch!!.optJSONObject(i) ?: continue; val letter = o.optString("l")
            val judged = o.has("ok") || ans.isNotEmpty(); val right = judged && if (o.has("ok")) o.optBoolean("ok") else letter.equals(ans, true)
            val box = LinearLayout(this).apply { background = if (right) SbUi.rounded(context, 0xFF12301E.toInt(), 16, 0xFF1F7A41.toInt()) else SbUi.rounded(context, 0xFF1C222B.toInt(), 16); setPadding(dp(14), dp(13), dp(14), dp(13)) }
            box.addView(EfbUi.text(this, letter, 14.5f, if (right) 0xFF0C1F13.toInt() else 0xFFB4BDC9.toInt(), bold = true).apply { gravity = Gravity.CENTER; background = SbUi.rounded(context, if (right) 0xFF35C26B.toInt() else 0xFF2C343F.toInt(), 15)
                contentDescription = "$letter, " + if (!judged) "" else if (right) "the right answer" else "wrong" }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(13) })
            val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            exact(words, StudyParse.choiceOnly(o.optString("t")), 16f, if (right) -1 else 0xFFE3E7EC.toInt(), 0, bold = true)
            val why = o.optString("why")
            if (why.isNotEmpty()) { words.addView(View(this), LinearLayout.LayoutParams(-1, dp(5))); if (o.optInt("wx") == 1) exact(words, why, 14f, if (right) 0xFFB7D9C2.toInt() else 0xFFA3ADBA.toInt(), 0) else rich(words, why, 14f, if (right) 0xFFB7D9C2.toInt() else 0xFFA3ADBA.toInt(), 0) }
            box.addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = dp(4) })
            if (o.optString("vid").isNotEmpty()) box.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER; background = SbUi.pressable(context, 0xFF2C343F.toInt(), 16); setPadding(dp(11), 0, dp(14), 0); contentDescription = "Video of $letter"
                addView(android.widget.ImageView(context).apply { setImageResource(R.drawable.ic_play) }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) })
                addView(EfbUi.text(context, "Video", 13f, -1, bold = true)); setOnClickListener { videos(it, o) }
            }, LinearLayout.LayoutParams(-2, dp(32)).apply { gravity = Gravity.CENTER_VERTICAL; marginStart = dp(12) })
            col.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        val why = p.optString("why")
        if (why.isNotEmpty() && (0 until (ch?.length() ?: 0)).none { ch?.optJSONObject(it)?.optString("why")?.isNotEmpty() == true }) {
            col.addView(EfbUi.text(this, "Why" + if (ans.isEmpty()) "" else " $ans", 13f, 0xFF4ADE80.toInt(), bold = true).apply { setPadding(0, dp(16), 0, dp(6)) })
            if (p.optInt("wx") == 1) exact(col, why, 14.5f, 0xFFB7D9C2.toInt(), 0) else rich(col, why, 14.5f, 0xFFB7D9C2.toInt(), 0)
        }
    }

    /** What is asked. What it gives, a name and its value on each line, stands in boxes of its own. */
    private fun given(col: LinearLayout, q: String) {
        val blocks = if (q.contains('\t')) StudyText.exact(q) else emptyList()
        fun plain(g: StudyText.Grid) = g.cols == 2 && g.rows.size in 2..8 && g.rows.indices.all { g.cell(it, 0).length in 2..30 && g.cell(it, 1).length in 1..20 && (g.cell(it, 0) + g.cell(it, 1)).none { c -> InlineArt.has(c) } } &&
            (!g.figures(1) || g.cell(0, 1).any { c -> c.isDigit() })
        if (blocks.none { it is StudyText.Grid && plain(it) }) { exact(col, q, 18.5f, -1, 0, bold = true); return }
        for (b in blocks) {
            if (b is StudyText.Lines) { if (b.text.isNotBlank()) exact(col, b.text.trim('\n'), 18.5f, -1, 0, bold = true); continue }
            val g = b as StudyText.Grid
            if (!plain(g)) { exact(col, g.rows.joinToString("\n") { it.joinToString("\t") }, 16f, -1, 0); continue }
            val flow = SbUi.Flow(this, dp(8))
            for (r in g.rows.indices) flow.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = SbUi.rounded(context, SbUi.CELL, 13); setPadding(dp(13), dp(8), dp(14), dp(9))
                addView(EfbUi.text(context, g.cell(r, 0).trimEnd('.', ' ', ':', '…'), 12.5f, SbUi.DIM)); addView(EfbUi.text(context, g.cell(r, 1), 15.5f, -1, bold = true)) })
            col.addView(flow, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(10), 0, dp(8)) })
        }
    }

    /** The videos of a choice: the one kept on the tablet, the one on its own page, or to keep it. */
    private fun videos(at: View, o: JSONObject) {
        val here = VaultStore.items.any { it.name == o.optString("vidName") }
        Glass.pop(stage, at, 250) { col, close ->
            fun row(t: String, go: () -> Unit) = menuRow(col, t) { close(); go() }
            if (here) row("Play the saved video") { playVideo(o, offline = true) }
            row("Watch online") { playVideo(o, offline = false) }
            if (!here && o.optString("vid").startsWith("http")) row("Save it for offline") {
                startActivity(Intent(this, StudyBookActivity::class.java).putExtra(StudyBookActivity.EXTRA_GRAB_URL, o.optString("vid")).putExtra(StudyBookActivity.EXTRA_GRAB_NAME, o.optString("vidName"))) }
        }
    }
    private fun menuRow(col: LinearLayout, t: String, tint: Int = Glass.ink, go: () -> Unit) = col.addView(Glass.text(this, t, 15f, tint).apply { background = Glass.ripple(dp(12).toFloat()); setPadding(dp(8), 0, dp(8), 0); setOnClickListener { go() } }, LinearLayout.LayoutParams(-1, dp(46)))

    private fun lesson(col: LinearLayout, p: JSONObject) {
        val chips = SbUi.Flow(this, dp(8)); chips.addView(SbUi.chip(this, "Lesson", 0xFF3D3413.toInt(), 0xFFFFDC5E.toInt()))
        p.optString("sub").ifEmpty { p.optString("unit") }.takeIf { it.isNotEmpty() }?.let { chips.addView(SbUi.chip(this, it)) }
        col.addView(chips, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        lessonWords(col, p)
    }

    private fun picture(name: String): SbUi.Pic? {
        val f = java.io.File(java.io.File(filesDir, "studybook"), name)
        val b = (if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.path) else null) ?: return null
        return SbUi.Pic(this, b, dp(620)).apply { contentDescription = "Figure"; setOnClickListener { zoomFigure(f) } }
    }

    private fun figures(col: LinearLayout, p: JSONObject) {
        val names = LinkedHashSet<String>()
        p.optJSONArray("imgs")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotEmpty() }?.let(names::add) }
        p.optString("img").takeIf { it.isNotEmpty() && it != "null" }?.let(names::add)
        // Those already shown in their places in the reading are not shown again here.
        names.removeAll(placed)
        for (n in names) pictureCard(col, n, null)
        for (n in PrepBank.handOf(p)) if (n.startsWith("ink_")) pictureCard(col, n, "What I drew on it")
    }

    private fun pictureCard(col: LinearLayout, name: String, title: String?) {
        val pic = picture(name) ?: return; val c = card(12)
        title?.let { c.addView(EfbUi.text(this, it, 13f, SbUi.DIM, bold = true).apply { setPadding(dp(6), 0, 0, dp(9)) }) }
        // White all round a drawing that has none of its own.
        val white = android.widget.FrameLayout(this).apply { background = SbUi.rounded(context, -1, 13); setPadding(dp(7), dp(7), dp(7), dp(7)) }
        white.addView(pic, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL))
        white.addView(SbUi.key(this, R.drawable.ic_expand, "Open the figure", 0xCC2A313B.toInt(), 15, 5) { pic.performClick() }, android.widget.FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.END))
        c.addView(white, LinearLayout.LayoutParams(-1, -2)); col.addView(c, gap()); ink.part("f:$name", pic)
    }

    // ---- the explanations ----

    /** Which explanation is open on each page, and what is being written now. */
    private val aiOpen = HashMap<Long, String>()
    private val writing = HashMap<String, String>()
    /** Shows words in the explanation, when that page and that explanation are the ones on the screen. */
    private var aiSee: ((Long, String, CharSequence, Boolean) -> Unit)? = null

    private fun keptWords(p: JSONObject, k: String) = when (k) {
        "ai" -> if (p.optInt("aiv") >= AI_V) p.optString("ai") else ""
        "deep" -> if (p.optInt("deepv") >= AI_V) p.optString("deep") else ""
        else -> p.optString("solve")
    }

    /** The page's explanations behind one row of names, one open at a time; each is asked for the first time it is opened, and kept. */
    private fun aiCard(col: LinearLayout, p: JSONObject) {
        val c = card(14); val stamp = p.optLong("at"); val en = Gemini.english(this)
        val seg = LinearLayout(this).apply { background = SbUi.rounded(context, 0xFF10141A.toInt(), 16); setPadding(dp(4), dp(4), dp(4), dp(4)) }; c.addView(seg, LinearLayout.LayoutParams(-1, dp(44)))
        val out = EfbUi.text(this, "", 15f, 0xFFDDE2E9.toInt()).apply { setPadding(dp(6), dp(14), dp(6), dp(4)); setLineSpacing(0f, 1.12f); textDirection = if (en) View.TEXT_DIRECTION_FIRST_STRONG else View.TEXT_DIRECTION_ANY_RTL; setTextIsSelectable(true) }
        val hold = BookInk.Frozen(this).apply { addView(out); visibility = View.GONE }; c.addView(hold, LinearLayout.LayoutParams(-1, -2))
        val foot = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, 0) }; c.addView(foot)
        val hint = EfbUi.text(this, "Pick one and it is written for you, then kept with the page", 12.5f, 0xFF6E7886.toInt()); foot.addView(hint, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        val tabs = LinkedHashMap<String, TextView>(); var open = ""
        fun colours() { for ((k, v) in tabs) { val on = k == open; v.background = SbUi.pressable(this, if (on) SbUi.VIOLET else 0, 12); v.setTextColor(if (on) -1 else 0xFF98A2B0.toInt()) } }
        fun show(k: String) {
            if (open.isNotEmpty()) { ink.drop(open); pens.forget() }
            open = k; if (stamp != 0L) aiOpen[stamp] = k; colours()
            hold.visibility = if (k.isEmpty()) View.GONE else View.VISIBLE; hint.visibility = if (k.isEmpty()) View.VISIBLE else View.INVISIBLE; foot.getChildAt(1).visibility = if (k.isEmpty()) View.GONE else View.VISIBLE
            if (k.isEmpty()) return
            val now = writing["$stamp|$k"]; out.text = ar(now?.ifEmpty { null } ?: keptWords(p, k).ifEmpty { "…" }); ink.part(k, hold)
        }
        aiSee = { st, k, t, _ -> if (st == stamp && k == open) out.text = t }
        fun again() { val k = open; if (k.isEmpty()) return
            if (!ink.has(k)) { study(p, k); return }
            MaterialAlertDialogBuilder(this).setMessage("Write this explanation again? What you wrote on it is rubbed out with it.").setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok) { _, _ -> ink.wipe(k); pens.forget(); hold.at = 0; ink.part(k, hold); hold.requestLayout(); study(p, k) }.show() }
        fun tab(k: String, t: String, go: () -> Unit) = EfbUi.text(this, t, 13.5f, 0xFF98A2B0.toInt(), bold = true).apply { gravity = Gravity.CENTER; maxLines = 1; contentDescription = t; setOnClickListener { go() } }.also { tabs[k] = it; seg.addView(it, LinearLayout.LayoutParams(0, -1, if (t.length > 9) 1.35f else 1f)) }
        for ((k, t) in listOf("ai" to "Simple", "solve" to "Step by step", "deep" to "Thorough")) tab(k, t) {
            // The open one is folded away by its own name.
            if (k == open) show("") else { show(k); if (p.optBoolean("deepbg") && k == "deep") p.remove("deepbg"); if (keptWords(p, k).isEmpty()) study(p, k) }
        }
        // Held: drawn again from scratch.
        tab("cards", "Cards") { cardsReady(p)?.let { openCards(p, it) } ?: makeCards(p) }.setOnLongClickListener { makeCards(p, force = true); true }
        tab("ask", "Ask") { AiChatActivity.open(this, null, pageText(p), p.optString("t", "Study Book"), 0) }
        fun small(t: String, what: String, go: () -> Unit) = foot.addView(EfbUi.text(this, t, 12.5f, 0xFFB4BDC9.toInt(), bold = true).apply { gravity = Gravity.CENTER; background = SbUi.pressable(context, SbUi.CELL, 15); setPadding(dp(13), 0, dp(13), 0); contentDescription = what; setOnClickListener { go() } }, LinearLayout.LayoutParams(-2, dp(30)).apply { marginStart = dp(8) })
        small("Write it again", "Write it again") { again() }
        small(if (en) "العربية" else "English", "The language of the explanations") { Gemini.setEnglish(this, !en); save(); paint() }
        col.addView(c, gap())
        show(aiOpen[stamp] ?: listOf("ai", "solve", "deep").firstOrNull { keptWords(p, it).isNotEmpty() && !(it == "deep" && p.optBoolean("deepbg")) }.orEmpty())
    }

    /** One explanation asked for; shown as it comes, and kept with its page wherever the book has been turned to meanwhile. */
    private fun study(p: JSONObject, k: String) {
        val stamp = p.optLong("at"); val job = "$stamp|$k"; if (job in writing) return
        if (!Gemini.hasKey(this)) { AiKey.ask(this); return }
        val en = Gemini.english(this); val main = android.os.Handler(mainLooper); writing[job] = ""
        aiSee?.invoke(stamp, k, when { k == "solve" -> if (en) "Working it out…" else "عم يحلّها…"; k == "deep" -> if (en) "Studying it in detail…" else "عم يدرسها بالتفصيل…"; else -> if (en) "Thinking…" else "عم يفكّر…" }, false)
        val qa = p.optString("kind") == "qa"
        val prompt = when (k) { "solve" -> solvePrompt(p); "deep" -> CardPrep.thoroughPrompt(qa, pageText(p)); else -> simplePrompt(qa, p) }
        Thread {
            val ans = try { Gemini.chat(this, listOf(Gemini.Turn(true, prompt)), deep = k != "ai", system = Gemini.system(this) + "\n" + AvKnow.PRIMER) { t -> main.post { writing[job] = t; if (!isDestroyed) aiSee?.invoke(stamp, k, ar(t), false) } } } catch (e: Exception) { null }
            main.post {
                writing.remove(job); val t = ans?.text; if (isDestroyed) return@post
                if (t.isNullOrBlank()) { aiSee?.invoke(stamp, k, (if (en) "The assistant did not answer: " else "ما ردّ المساعد: ") + (ans?.problem ?: "no connection"), true); return@post }
                val pg = if (stamp == 0L) p else (0 until pages.length()).firstNotNullOfOrNull { i -> pages.optJSONObject(i)?.takeIf { it.optLong("at") == stamp } } ?: p
                when (k) { "ai" -> pg.put("ai", t).put("aiv", AI_V); "deep" -> { pg.put("deep", t).put("deepv", AI_V); pg.remove("deepbg") }; else -> pg.put("solve", t) }
                aiSee?.invoke(stamp, k, ar(t), true); save()
            }
        }.start()
    }

    // ---- the pilot's own ----

    private fun noteCard(col: LinearLayout, p: JSONObject) {
        val inner = card(16).apply { minimumHeight = dp(150) }; noteRoom = inner
        inner.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL
            addView(EfbUi.text(context, "My note", 13f, SbUi.DIM, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(SbUi.key(context, R.drawable.ic_oral_keys, "Type my note", SbUi.CELL, 16, 7) { editPage() }, LinearLayout.LayoutParams(dp(32), dp(32))) })
        val t = p.optString("e"); if (t.isNotBlank()) inner.addView(EfbUi.text(this, t, 15f, 0xFFA5D6A7.toInt()).apply { setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.1f) })
        for (n in PrepBank.handOf(p)) if (!n.startsWith("ink_")) picture(n)?.let { inner.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }) }
        if (t.isBlank() && inner.childCount == 1 && !ink.has("note")) inner.addView(EfbUi.text(this, "Write here with the pen, or type", 13.5f, 0xFF5D6773.toInt()).apply { setPadding(0, dp(8), 0, 0) })
        val hold = BookInk.Frozen(this).apply { addView(inner) }; col.addView(hold, gap()); ink.part("note", hold)
        // Room for what is already written there, as wide as it was written.
        val w = ink.widthOf("note"); if (w > 0) inner.minimumHeight = maxOf(dp(150), (ink.low("note") * w).toInt() + dp(70))
    }

    // ---- the contents ----

    private fun shut() { val s = side ?: return; side = null; (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(stage.windowToken, 0)
        s.animate().alpha(0f).setDuration(140).withEndAction { stage.removeView(s) }.start() }

    /** The subjects of the open book down the side, the one being read open, and a search over all of it. */
    private fun contents() {
        save(); if (side != null) return
        val shade = android.widget.FrameLayout(this).apply { setBackgroundColor(0x99000000.toInt()); elevation = dp(20).toFloat(); isClickable = true; setOnClickListener { shut() } }; side = shade
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = SbUi.rounded(context, SbUi.CARD, 20, SbUi.EDGE); setPadding(dp(14), dp(12), dp(14), dp(6)); isClickable = true }
        box.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; addView(EfbUi.text(context, "Contents", 19f, -1, bold = true).apply { setPadding(dp(6), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(SbUi.key(context, R.drawable.ic_close, "Close the contents", 0xFF262D37.toInt(), 20, 11) { shut() }, LinearLayout.LayoutParams(dp(40), dp(40))) })
        val find = EditText(this).apply { hint = "Number or word"; textSize = 15f; setTextColor(-1); setHintTextColor(0xFF7A8492.toInt()); setSingleLine(); background = SbUi.rounded(context, 0xFF10141A.toInt(), 21); setPadding(dp(16), 0, dp(16), 0); compoundDrawablePadding = dp(10)
            setCompoundDrawablesRelativeWithIntrinsicBounds(getDrawable(R.drawable.ic_search)?.mutate()?.apply { setTint(0xFF7A8492.toInt()) }, null, null, null); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        box.addView(find, LinearLayout.LayoutParams(-1, dp(42)).apply { setMargins(0, dp(12), 0, dp(8)) })
        val rows = ArrayList<Any>(); val vis = visible(); val groups = LinkedHashMap<String, MutableList<Int>>()
        for (i in vis) pages.optJSONObject(i)?.let { groups.getOrPut(chapterOf(it)) { ArrayList() }.add(i) }
        var open = groups.entries.firstOrNull { at in it.value }?.key
        fun words(p: JSONObject) = InlineArt.plain(p.optString("head").ifEmpty { p.optString("q") }, p.optJSONArray("inl")).replace(Regex("\\s+"), " ").trim()
        val list = androidx.recyclerview.widget.RecyclerView(this).apply { layoutManager = androidx.recyclerview.widget.LinearLayoutManager(context); itemAnimator = null; clipToPadding = false; setPadding(0, 0, 0, dp(10)) }
        val dots = intArrayOf(0xFF4DB2FF.toInt(), 0xFFFFB340.toInt(), 0xFFB18CFF.toInt(), 0xFF5FE39B.toInt(), 0xFFFF7A90.toInt(), 0xFF5BD8E0.toInt())
        class Row(val v: LinearLayout) : androidx.recyclerview.widget.RecyclerView.ViewHolder(v)
        lateinit var fill: () -> Unit
        list.adapter = object : androidx.recyclerview.widget.RecyclerView.Adapter<Row>() {
            override fun getItemCount() = rows.size
            override fun getItemViewType(position: Int) = if (rows[position] is Int) 1 else 0
            override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int) = Row(LinearLayout(this@StudyBookReaderActivity).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(10), 0); layoutParams = androidx.recyclerview.widget.RecyclerView.LayoutParams(-1, dp(if (viewType == 1) 42 else 46)) })
            override fun onBindViewHolder(holder: Row, position: Int) {
                val l = holder.v; l.removeAllViews(); val r = rows[position]
                fun text(t: String, size: Float, c: Int, b: Boolean) = EfbUi.text(this@StudyBookReaderActivity, t, size, c, bold = b).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
                fun icon(id: Int, c: Int, size: Int) = l.addView(android.widget.ImageView(this@StudyBookReaderActivity).apply { setImageResource(id); imageTintList = android.content.res.ColorStateList.valueOf(c) }, LinearLayout.LayoutParams(dp(size), dp(size)).apply { marginStart = dp(8) })
                if (r is Int) {
                    val p = pages.optJSONObject(r) ?: return; val on = r == at
                    l.background = SbUi.pressable(this@StudyBookReaderActivity, if (on) 0xFF17334F.toInt() else 0, 12)
                    l.addView(text(p.optString("n").ifEmpty { "${vis.indexOf(r) + 1}" }, 13f, if (on) 0xFF8CC4FF.toInt() else 0xFF7A8492.toInt(), true), LinearLayout.LayoutParams(dp(42), -2))
                    l.addView(text(words(p), 14f, if (on) -1 else SbUi.WORDS, on), LinearLayout.LayoutParams(0, -2, 1f))
                    if ((p.optJSONObject("pen")?.length() ?: 0) > 0 || (p.optJSONArray("ink")?.length() ?: 0) > 0 || PrepBank.handOf(p).isNotEmpty()) icon(R.drawable.ic_fab_pencil, 0xFFFFD60A.toInt(), 15)
                    if (p.optString("img").let { it.isNotEmpty() && it != "null" } || (p.optJSONArray("imgs")?.length() ?: 0) > 0) icon(R.drawable.ic_home_images, 0xFF7A8492.toInt(), 15)
                    l.setOnClickListener { shut(); go(r) }
                } else {
                    val g = r as String; val n = groups.keys.indexOf(g); l.background = SbUi.pressable(this@StudyBookReaderActivity, 0, 12)
                    l.addView(View(this@StudyBookReaderActivity).apply { background = SbUi.rounded(context, dots[(n.coerceAtLeast(0)) % dots.size], 5) }, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(12) })
                    l.addView(text(SbUi.subject(g.replace(Regex("^Study Unit"), "Unit")), 15.5f, -1, true), LinearLayout.LayoutParams(0, -2, 1f)); l.addView(text("${groups[g]?.size ?: 0}", 13f, 0xFF7A8492.toInt(), true).apply { setPadding(dp(8), 0, 0, 0) })
                    icon(if (g == open) R.drawable.ic_chev_down else R.drawable.ic_chev_right, 0xFF7A8492.toInt(), 20)
                    l.setOnClickListener { open = if (g == open) null else g; fill() }
                }
            }
        }
        fill = {
            rows.clear(); val f = find.text.toString().trim()
            if (f.isEmpty()) for ((g, l) in groups) { rows.add(g); if (g == open) rows.addAll(l) }
            else { val hit = vis.filter { pages.optJSONObject(it)?.optString("n") == f }; rows.addAll(hit); if (f.length > 1) rows.addAll(vis.filter { it !in hit && (pages.optJSONObject(it)?.let { p -> words(p).contains(f, true) || p.optString("n").startsWith(f) } == true) }.take(200)) }
            list.adapter!!.notifyDataSetChanged()
        }
        find.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(e: android.text.Editable?) = fill() })
        fill(); rows.indexOf(at as Any).let { if (it > 4) (list.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).scrollToPositionWithOffset(it, dp(150)) }
        box.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        shade.addView(box, android.widget.FrameLayout.LayoutParams(minOf(dp(440), resources.displayMetrics.widthPixels - dp(24)), -1).apply { setMargins(dp(12), dp(10), dp(12), dp(12)) })
        stage.addView(shade, android.widget.FrameLayout.LayoutParams(-1, -1)); shade.alpha = 0f; shade.animate().alpha(1f).setDuration(140).start(); box.translationX = -dp(60).toFloat(); box.animate().translationX(0f).setDuration(180).start()
    }

    // ---- editing, ordering, removing ----

    private fun more(at: View) {
        save(); val auto = prefs.getBoolean(KEY_AUTO, true)
        Glass.pop(stage, at, 330) { col, close ->
            fun row(t: String, tint: Int = Glass.ink, go: () -> Unit) = menuRow(col, t, tint) { close(); go() }
            row("Find a question") { PrepActivity.open(this, "search") }
            row("Titles: subject and heading") { titles() }
            row("Move to another subject") { retopic() }
            row(if (auto) "✓  Automatic order: unit, subunit, question" else "Automatic order: unit, subunit, question") {
                prefs.edit().putBoolean(KEY_AUTO, !auto).apply()
                if (!auto) { autoSort(); save(); paint(); Toast.makeText(this, "The book has put itself in order", Toast.LENGTH_SHORT).show() }
                else Toast.makeText(this, "Order is yours now, move pages as you like", Toast.LENGTH_SHORT).show()
            }
            row("Move this page earlier") { move(-1) }
            row("Move this page later") { move(1) }
            row("My saved cards") { SketchCards.showSaved(this) }
            Maneuvers.byId(StudyBookActivity.maneuverFor(page().optString("t")))?.let { m -> row(m.title) { ManeuversActivity.open(this, m.id) } }
            row("Flight computer") { deck.toggle(stage, 1) }
            row(getString(R.string.qt_note_t)) { if (NotePad.isOpen()) NotePad.close(this) else Notebooks.choose(this, null) }
            row(getString(R.string.qt_neon_t)) { NeonLayer.start(this, fade = true) }
            row("Library") { startActivity(Intent(this, LibraryActivity::class.java)) }
            row("Take this page out of the book", EfbUi.BAD) { takeOut() }
        }
    }

    private fun takeOut() {
        MaterialAlertDialogBuilder(this).setMessage("Take this page out of the book?")
            .setPositiveButton(R.string.delete) { _, _ ->
                // Taken out on purpose: the laptop's copy is taken out too at the next sync.
                val gone = StudyBookSync.idOf(page())
                pages.remove(at)
                prefs.edit().putString(KEY, pages.toString())
                    .putStringSet("sb_deleted", (prefs.getStringSet("sb_deleted", emptySet())!! + gone)).apply()
                if (pages.length() == 0) finish() else go(at.coerceAtMost(pages.length() - 1))
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /** A small label above a block, the way a printed book names its parts. */
    private fun label(col: LinearLayout, t: String, colour: Int) {
        col.addView(EfbUi.text(this, t, 10.5f, colour, bold = true).apply {
            letterSpacing = 0.14f; setPadding(0, dp(16), 0, dp(6))
        })
    }

    /**
     * A question as a question bank sets one out: where it comes from, the question, its lettered
     * choices with the right one marked, and why it is the right one. Never one block of prose.
     */
    /** What this page is, said plainly at the top of it. */
    private fun kindBadge(col: LinearLayout, t: String, colour: Int) {
        col.addView(EfbUi.text(this, t, 10.5f, 0xFF0F141A.toInt(), bold = true).apply {
            letterSpacing = 0.16f
            background = EfbUi.cardBg(this@StudyBookReaderActivity, colour, 6)
            setPadding(dp(9), dp(3), dp(9), dp(4))
        }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(10) })
    }

    private fun qaTemplate(col: LinearLayout, p: org.json.JSONObject) {
        kindBadge(col, "QUESTION", 0xFF64D2FF.toInt())
        val where = listOf(p.optString("unit"), p.optString("sub")).filter { it.isNotEmpty() }
        if (where.isNotEmpty()) col.addView(EfbUi.text(this, where.joinToString("  ·  "), 11f, 0xFF8E9BA8.toInt()))
        val tags = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        for ((t, c) in listOf(p.optString("acs") to 0xFF8E5CF7.toInt(), p.optString("src") to 0xFF2D7FF9.toInt())) {
            if (t.isEmpty()) continue
            tags.addView(EfbUi.text(this, t, 11.5f, 0xFFFFFFFF.toInt(), bold = true).apply {
                background = EfbUi.cardBg(this@StudyBookReaderActivity, c, 7)
                setPadding(dp(9), dp(4), dp(9), dp(4))
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        if (tags.childCount > 0) col.addView(tags)

        label(col, "QUESTION" + p.optString("n").let { if (it.isEmpty()) "" else "  $it" }, 0xFF64D2FF.toInt())
        art = p.optJSONArray("inl")
        exact(col, p.optString("q"), 16f, 0xFFFFFFFF.toInt(), 0, bold = true)

        val ans = p.optString("ans")
        val ch = p.optJSONArray("ch")
        if (ch != null && ch.length() > 0) {
            label(col, "CHOICES", 0xFF8E9BA8.toInt())
            for (i in 0 until ch.length()) {
                val o = ch.optJSONObject(i) ?: continue
                val letter = o.optString("l")
                // Right, wrong, or simply not said — the bank marks it, and the page says which.
                val right = if (o.has("ok")) o.optBoolean("ok") else letter.equals(ans, true)
                val judged = o.has("ok") || ans.isNotEmpty()
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = EfbUi.cardBg(this@StudyBookReaderActivity,
                        if (!judged) 0xFF161D25.toInt() else if (right) 0xFF13301F.toInt() else 0xFF2A161A.toInt(), 9)
                    setPadding(dp(11), dp(10), dp(11), dp(10))
                }
                val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                line.addView(EfbUi.text(this, letter + if (!judged) "" else if (right) "  ✓" else "  ✗", 14f,
                    if (!judged) 0xFF8E9BA8.toInt() else if (right) 0xFF30D158.toInt() else 0xFFFF6B6B.toInt(), bold = true),
                    LinearLayout.LayoutParams(dp(42), -2))
                val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                exact(words, StudyParse.choiceOnly(o.optString("t")), 14.5f, if (right && judged) 0xFFE8F5EC.toInt() else 0xFFC2CBD6.toInt(), 0, bold = right && judged)
                line.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(line)
                val reason = o.optString("why")
                if (reason.isNotEmpty()) {
                    card.addView(EfbUi.text(this, (if (right) "WHY IT IS RIGHT" else "WHY IT IS WRONG"), 9.5f,
                        if (right) 0xFF5BBF7A.toInt() else 0xFFC9757E.toInt(), bold = true).apply {
                        letterSpacing = 0.12f; setPadding(dp(42), dp(8), 0, dp(3))
                    })
                    val tint = if (right) 0xFFB7D9C2.toInt() else 0xFFD9B7BC.toInt()
                    if (o.optInt("wx") == 1) exact(card, reason, 13f, tint, dp(42)) else rich(card, reason, 13f, tint, dp(42))
                }
                // Its video explanation, when the bank gave one: played from the phone once fetched.
                // Both ways to watch it: on the phone, once it was saved, and online on its own page.
                if (o.optString("vid").isNotEmpty()) {
                    val vr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    if (VaultStore.items.any { it.name == o.optString("vidName") })
                        vr.addView(chip("📥  Play saved video", 0xFF1E8E5A.toInt()) { playVideo(o, offline = true) },
                            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
                    vr.addView(chip("▶  Watch online", 0xFF8E5CF7.toInt()) { playVideo(o, offline = false) },
                        LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
                    // Saved on the phone, to watch without the internet.
                    if (o.optString("vid").startsWith("http") && VaultStore.items.none { it.name == o.optString("vidName") })
                        vr.addView(chip("📥  Save for offline", 0xFF2A3B4D.toInt()) {
                            startActivity(Intent(this, StudyBookActivity::class.java)
                                .putExtra(StudyBookActivity.EXTRA_GRAB_URL, o.optString("vid"))
                                .putExtra(StudyBookActivity.EXTRA_GRAB_NAME, o.optString("vidName")))
                        })
                    card.addView(vr, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(42), dp(8), 0, 0) })
                }
                col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
            }
        }
        val why = p.optString("why")
        val carried = (0 until (ch?.length() ?: 0)).any { ch?.optJSONObject(it)?.optString("why")?.isNotEmpty() == true }
        if (why.isNotEmpty() && !carried) {
            label(col, "WHY" + (if (ans.isNotEmpty()) "  ·  ($ans) IS CORRECT" else ""), 0xFF30D158.toInt())
            if (p.optInt("wx") == 1) exact(col, why, 14.5f, 0xFFB7D9C2.toInt(), 0) else rich(col, why, 14.5f, 0xFFB7D9C2.toInt(), 0)
        }
    }

    /** The little pictures that stand among the words of the page being shown. */
    private var art: org.json.JSONArray? = null

    private fun exact(into: LinearLayout, text: String, size: Float, colour: Int, left: Int, bold: Boolean = false) = StudyView.exact(this, into, text, size, colour, left, art, bold)
    private fun rich(into: LinearLayout, raw: String, size: Float, colour: Int, left: Int) = StudyView.rich(this, into, raw, size, colour, left)

    /**
     * A passage of the book: its numbered heading, and the points under it kept as points rather
     * than run together into a wall of text.
     */
    private fun noteTemplate(col: LinearLayout, p: org.json.JSONObject) {
        kindBadge(col, "LESSON", 0xFFFFD60A.toInt())
        lessonWords(col, p)
    }

    private fun lessonWords(col: LinearLayout, p: org.json.JSONObject) {
        val head = p.optString("head")
        if (head.isNotEmpty()) col.addView(EfbUi.text(this, head, 16.5f, 0xFFFFD60A.toInt(), bold = true))

        // The points as the book sets them out: the marker in its own column, the words beside it,
        // and each level stepped in from the one above, so the shape of the lesson can be read.
        val plist = p.optJSONArray("plist")
        if (plist != null && plist.length() > 0) {
            for (i in 0 until plist.length()) {
                val o = plist.optJSONObject(i) ?: continue
                if (o.has("f")) {
                    // A figure where the page had it, between the words around it.
                    val k = o.optInt("f")
                    val figk = p.optJSONObject("figk")
                    figk?.keys()?.asSequence()?.firstOrNull { figk.optInt(it, -1) == k }?.let { nm ->
                        if (placed.add(nm)) figureView(col, nm)
                    }
                    continue
                }
                if (o.has("tb")) { o.optJSONArray("tb")?.let { tableView(col, it) }; continue }
                val d = o.optInt("d").coerceIn(0, 4)
                val m = o.optString("m")
                val t = o.optString("t")
                if (t.isBlank()) continue
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(d * 15), dp(if (i == 0) 10 else 9), 0, 0)
                }
                if (m.isNotEmpty()) row.addView(
                    EfbUi.text(this, m, 13.5f, when (d) {
                        0 -> 0xFFFFD60A.toInt(); 1 -> 0xFF64D2FF.toInt(); else -> 0xFF8E9BA8.toInt()
                    }, bold = d == 0),
                    LinearLayout.LayoutParams(dp(if (d == 0) 24 else 26), -2))
                row.addView(EfbUi.text(this, t, if (d == 0) 15f else 14f,
                    if (d == 0) 0xFFFFFFFF.toInt() else 0xFFD3DAE2.toInt(), bold = d == 0),
                    LinearLayout.LayoutParams(0, -2, 1f))
                col.addView(row)
            }
            return
        }
        val pts = p.optJSONArray("pts")
        if (pts != null && pts.length() > 0) {
            for (i in 0 until pts.length()) {
                col.addView(EfbUi.text(this, pts.optString(i), 14.5f, 0xFFE2E8EF.toInt()).apply {
                    setPadding(0, dp(if (i == 0 && head.isEmpty()) 0 else 10), 0, 0)
                })
            }
        } else {
            col.addView(EfbUi.text(this, p.optString("q"), 15f, 0xFFFFFFFF.toInt(), bold = head.isEmpty())
                .apply { setPadding(0, dp(if (head.isEmpty()) 0 else 10), 0, 0) })
        }
    }

    /**
     * A table from the page, set as a table: its rows and columns in words, sharp at any size,
     * numbers lined up on the right as the book prints them, and the rule under a figure kept.
     */
    private fun tableView(col: LinearLayout, rows: org.json.JSONArray) {
        if (rows.length() == 0) return
        // Columns with nothing in any row (the page's spacing cells) are left out.
        var cols = 0
        for (r in 0 until rows.length()) cols = maxOf(cols, rows.optJSONArray(r)?.length() ?: 0)
        val used = BooleanArray(cols); val numeric = BooleanArray(cols) { true }
        for (r in 0 until rows.length()) { val a = rows.optJSONArray(r) ?: continue
            for (c in 0 until a.length()) { val t = a.optJSONObject(c)?.optString("t").orEmpty()
                if (t.isNotEmpty()) { used[c] = true
                    if (r > 0 && !Regex("^[-−+?\$%.,()\\d\\s×x=]+\$").matches(t)) numeric[c] = false } } }
        val table = android.widget.TableLayout(this).apply { setPadding(dp(10), dp(8), dp(10), dp(8)) }
        for (r in 0 until rows.length()) { val a = rows.optJSONArray(r) ?: continue
            val tr = android.widget.TableRow(this)
            for (c in 0 until a.length()) { if (c >= cols || !used[c]) continue
                val cell = a.optJSONObject(c) ?: continue
                val head = r == 0 || cell.optInt("b") == 1
                val tv = EfbUi.text(this, cell.optString("t"), 14f,
                    if (r == 0) 0xFF64D2FF.toInt() else 0xFFE2E8EF.toInt(), bold = head).apply {
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                    gravity = if (numeric[c] && c > 0) Gravity.END else Gravity.START
                    if (cell.optInt("u") == 1) paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                }
                tr.addView(tv)
            }
            table.addView(tr)
        }
        val box = android.widget.HorizontalScrollView(this).apply {
            addView(table)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF161D25.toInt()); cornerRadius = dp(8).toFloat(); setStroke(dp(1), 0xFF2A3B4D.toInt()) }
        }
        col.addView(box, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(24), dp(10), 0, dp(4)) })
    }

    /** Figures already set into the reading of the page being shown. */
    private val placed = HashSet<String>()

    /** One figure, inline, at the width of the page; a tap opens it to zoom. */
    private fun figureView(col: LinearLayout, name: String) {
        val f = java.io.File(java.io.File(filesDir, "studybook"), name)
        val bmp = (if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.path) else null) ?: return
        col.addView(android.widget.ImageView(this).apply {
            setImageBitmap(bmp); adjustViewBounds = true
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            background = EfbUi.cardBg(this@StudyBookReaderActivity, 0xFFFFFFFF.toInt(), 8)
            setPadding(dp(4), dp(4), dp(4), dp(4)); maxHeight = dp(420)
            setOnClickListener { zoomFigure(f) }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(4) })
    }

    /** The figure or table framed off the page, at the width of the book's page, on white. */
    private fun figure(col: LinearLayout, p: org.json.JSONObject) {
        val names = ArrayList<String>()
        p.optJSONArray("imgs")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotEmpty() }?.let(names::add) }
        p.optString("img").takeIf { it.isNotEmpty() && it != "null" && !names.contains(it) }?.let(names::add)
        // Those already shown in their places in the reading are not shown again here.
        names.removeAll(placed)
        var first = true
        for (name in names) {
            val f = java.io.File(java.io.File(filesDir, "studybook"), name)
            if (!f.exists()) continue
            val bmp = android.graphics.BitmapFactory.decodeFile(f.path) ?: continue
            if (first) { label(col, if (names.size > 1) "FIGURES" else "FIGURE", 0xFFFF9F0A.toInt()); first = false }
            col.addView(android.widget.ImageView(this).apply {
                setImageBitmap(bmp)
                adjustViewBounds = true
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                background = EfbUi.cardBg(this@StudyBookReaderActivity, 0xFFFFFFFF.toInt(), 8)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                // A figure never swallows the page: tall ones are held to a readable height.
                maxHeight = dp(420)
                // A tap opens it on its own, full screen, to pinch and zoom into.
                setOnClickListener { zoomFigure(f) }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
    }

    /**
     * A figure full screen with the pens and the instruments. The writing belongs to the figure and is kept
     * with the page ("kink"); writing from the earlier palette ("fink") is read in and replaced once the
     * figure is saved again.
     */
    private fun zoomFigure(f: java.io.File) {
        val pg0 = page()
        // The page's own mark, to find it again: the book can be read in afresh (a sync) while the figure is open.
        val stamp = pg0.optLong("at")
        val saved = pg0.optJSONObject("kink")?.optJSONObject(f.name) ?: pg0.optJSONObject("fink")?.optJSONObject(f.name)
        figureKeep = FigureKit.open(this, f, saved, { figureKeep = null }) { o ->
            val pg = if (stamp == 0L) pg0 else (0 until pages.length()).firstNotNullOfOrNull { i -> pages.optJSONObject(i)?.takeIf { it.optLong("at") == stamp } } ?: pg0
            val all = pg.optJSONObject("kink") ?: JSONObject()
            if (FigureKit.written(o)) all.put(f.name, o) else all.remove(f.name)
            if (all.length() > 0) pg.put("kink", all) else pg.remove("kink")
            // The earlier palette's writing now lives in the new form.
            pg.optJSONObject("fink")?.let { old -> old.remove(f.name); if (old.length() == 0) pg.remove("fink") }
            save()
        }
    }

    private var printWeb: android.webkit.WebView? = null

    /**
     * The whole book as a PDF: every page in the book's order, its unit and question, the choices with
     * the right one marked and why, the lesson points, the figures, and the pilot's own note — laid out
     * for paper and handed to the phone's printer, where "Save as PDF" keeps it.
     */
    private fun exportPdf() {
        val names = arrayOf("📘 Lessons only", "❓ Questions only", "📚 All together")
        MaterialAlertDialogBuilder(this).setTitle("PDF — what to put in it")
            .setItems(names) { _, w -> exportPdf(w) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /** [which]: 0 lessons only, 1 questions only, 2 everything. */
    private fun exportPdf(which: Int) {
        save()
        fun wanted(p: org.json.JSONObject) = when (which) { 0 -> p.optString("kind") != "qa"; 1 -> p.optString("kind") == "qa"; else -> true }
        val count = (0 until pages.length()).count { pages.optJSONObject(it)?.let(::wanted) == true }
        if (count == 0) { Toast.makeText(this, "Nothing of that kind in the book yet", Toast.LENGTH_SHORT).show(); return }
        val title = when (which) { 0 -> "Study book — lessons"; 1 -> "Study book — questions"; else -> "Study book" }
        fun e(x: String) = x.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>")
        /** The same, with its columns as a table. */
        fun y(t: String) = if (!t.contains('\t')) e(t) else StudyText.exact(t).joinToString("") { b ->
            if (b is StudyText.Grid) b.rows.indices.joinToString("", "<table class='as'>", "</table>") { r ->
                (0 until b.cols).joinToString("", "<tr>", "</tr>") { c -> "<td${if (b.figures(c)) " align='right'" else ""}>${e(b.cell(r, c))}</td>" } }
            else "<div>${e((b as StudyText.Lines).text)}</div>"
        }
        var pics: org.json.JSONArray? = null
        fun x(t: String) = InlineArt.html(y(t), pics)
        val dir = java.io.File(filesDir, "studybook")
        val sb = StringBuilder()
        sb.append("<html><head><meta charset='utf-8'><style>body{font-family:sans-serif;font-size:11pt;color:#111;margin:18px}" +
            "h1{font-size:20pt;margin:0 0 4px}.pg{page-break-inside:avoid;border-top:1px solid #ccc;padding:10px 0}" +
            ".meta{color:#666;font-size:9pt}.q{font-weight:bold;margin:6px 0}.ch{margin:3px 0;padding:4px 8px;border-radius:6px;background:#f3f3f5}" +
            ".ok{background:#e3f4e8;font-weight:bold}.why{color:#2e6b40;font-size:10pt;margin-left:22px}.note{background:#fff7d6;padding:6px 8px;border-radius:6px;margin-top:6px}" +
            "img{max-width:100%;max-height:420px;display:block;margin:6px 0;border:1px solid #ddd}li{margin:2px 0}table.tb{border-collapse:collapse;margin:6px 0 6px 28px}table.tb td{padding:2px 10px}table.as{border-collapse:collapse;margin:6px 0;font:inherit}table.as td{padding:2px 28px 2px 0;vertical-align:top}</style></head><body>")
        sb.append("<h1>${e(title)}</h1><div class='meta'>$count pages</div>")
        for (i in 0 until pages.length()) {
            val p = pages.optJSONObject(i) ?: continue
            if (!wanted(p)) continue
            val inlined = HashSet<String>(); pics = p.optJSONArray("inl")
            sb.append("<div class='pg'><div class='meta'>${e(listOf(p.optString("unit"), p.optString("sub"), p.optString("t")).filter { it.isNotEmpty() }.joinToString(" · "))}</div>")
            val head = p.optString("head")
            if (head.isNotEmpty()) sb.append("<div class='q'>${e(head)}</div>")
            if (p.optString("kind") == "qa") {
                val n = p.optString("n")
                sb.append("<div class='q'>${if (n.isNotEmpty()) "Q$n. " else ""}${x(p.optString("q"))}</div>")
                val ans = p.optString("ans")
                p.optJSONArray("ch")?.let { ch -> for (k in 0 until ch.length()) {
                    val o = ch.optJSONObject(k) ?: continue
                    val right = if (o.has("ok")) o.optBoolean("ok") else o.optString("l").equals(ans, true)
                    sb.append("<div class='ch${if (right) " ok" else ""}'>${e(o.optString("l"))}${if (right) " ✓" else ""} &nbsp; ${x(StudyParse.choiceOnly(o.optString("t")))}</div>")
                    if (o.optString("why").isNotEmpty()) sb.append("<div class='why'>${if (right) "" else "✗ "}${x(o.optString("why"))}</div>")
                } }
                if (p.optString("why").isNotEmpty()) sb.append("<div class='why'>${x(p.optString("why"))}</div>")
            } else {
                val pl = p.optJSONArray("plist")
                if (pl != null && pl.length() > 0) {
                    sb.append("<ul>")
                    val fk = p.optJSONObject("figk")
                    for (k in 0 until pl.length()) pl.optJSONObject(k)?.let { o ->
                        if (o.has("f")) {
                            val nm = fk?.keys()?.asSequence()?.firstOrNull { fk.optInt(it, -1) == o.optInt("f") }
                            if (nm != null && java.io.File(dir, nm).exists()) { sb.append("</ul><img src='$nm'><ul>"); inlined.add(nm) }
                        } else if (o.has("tb")) {
                            sb.append("</ul><table class='tb'>")
                            val rs = o.optJSONArray("tb")
                            if (rs != null) for (r in 0 until rs.length()) { val a = rs.optJSONArray(r) ?: continue
                                sb.append("<tr>")
                                for (c in 0 until a.length()) { val cl = a.optJSONObject(c) ?: continue
                                    val st = (if (cl.optInt("u") == 1) "text-decoration:underline;" else "") + (if (r == 0 || cl.optInt("b") == 1) "font-weight:bold;" else "")
                                    sb.append("<td colspan='${cl.optInt("s", 1)}' style='$st'>${e(cl.optString("t"))}</td>") }
                                sb.append("</tr>") }
                            sb.append("</table><ul>")
                        } else sb.append("<li style='margin-left:${o.optInt("d") * 16}px'>${e(o.optString("m"))} ${e(o.optString("t"))}</li>")
                    }
                    sb.append("</ul>")
                } else p.optJSONArray("pts")?.let { a -> for (k in 0 until a.length()) sb.append("<p>${e(a.optString(k))}</p>") }
                    ?: sb.append("<p>${e(p.optString("q"))}</p>")
            }
            val names = ArrayList<String>()
            p.optJSONArray("imgs")?.let { a -> for (k in 0 until a.length()) a.optString(k).takeIf { it.isNotEmpty() }?.let(names::add) }
            p.optString("img").takeIf { it.isNotEmpty() && it != "null" && !names.contains(it) }?.let(names::add)
            for (nm in names) if (nm !in inlined && java.io.File(dir, nm).exists()) sb.append("<img src='$nm'>")
            for (nm in PrepBank.handOf(p)) if (java.io.File(dir, nm).exists()) sb.append("<img src='$nm'>")
            if (p.optString("e").isNotBlank()) sb.append("<div class='note'><b>My note:</b> ${e(p.optString("e"))}</div>")
            sb.append("</div>")
        }
        sb.append("</body></html>")
        val web = android.webkit.WebView(this)
        web.settings.allowFileAccess = true
        web.webViewClient = object : android.webkit.WebViewClient() {
            override fun onPageFinished(v: android.webkit.WebView, url: String) {
                getSystemService(android.print.PrintManager::class.java).print(title,
                    v.createPrintDocumentAdapter(title),
                    android.print.PrintAttributes.Builder().setMediaSize(android.print.PrintAttributes.MediaSize.ISO_A4).build())
            }
        }
        web.loadDataWithBaseURL("file://" + dir.absolutePath + "/", sb.toString(), "text/html", "utf-8", null)
        printWeb = web
    }

    /** What the pilot wrote for themselves, which is the part worth the book. */
    /** The video for a choice: from the vault when it was fetched, else its page, signed in, in a window over the book. */
    private fun playVideo(o: org.json.JSONObject, offline: Boolean) {
        val item = VaultStore.items.firstOrNull { it.name == o.optString("vidName") }
        if (offline && item != null) {
            startActivity(Intent(this, VideoPlayerActivity::class.java).putExtra(Viewers.EXTRA_ID, item.id))
            return
        }
        val url = o.optString("vid")
        if (!url.startsWith("http")) { Toast.makeText(this, "This video opens only on the Gleim page", Toast.LENGTH_LONG).show(); return }
        val dlg = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val box = android.widget.FrameLayout(this)
        val web = android.webkit.WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            webChromeClient = android.webkit.WebChromeClient()
            webViewClient = android.webkit.WebViewClient()
            loadUrl(url)
        }
        box.addView(web, android.widget.FrameLayout.LayoutParams(-1, -1))
        box.addView(TextView(this).apply {
            text = "✕"; textSize = 22f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            background = EfbUi.cardBg(this@StudyBookReaderActivity, 0x99000000.toInt(), 24)
            setOnClickListener { dlg.dismiss() }
        }, android.widget.FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(28), dp(16), 0) })
        // The pen palette over the video, to write on it while it plays.
        box.addView(TextView(this).apply {
            text = "✏"; textSize = 20f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            background = EfbUi.cardBg(this@StudyBookReaderActivity, 0xCC2D7FF9.toInt(), 24)
            setOnClickListener { InkSheet.toggle(this@StudyBookReaderActivity, box); bringToFront() }
        }, android.widget.FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(28), dp(76), 0) })
        dlg.setOnDismissListener { web.destroy() }
        dlg.setContentView(box)
        dlg.show()
    }

    private val animMaking = HashSet<Long>()

    /** No animation yet, or one made the older, plainer way. */
    private fun animOld(p: org.json.JSONObject) = (p.optJSONObject("anim")?.optInt("v", 1) ?: 0) < ExplainAnim.VERSION

    /** Makes the page's animation once, keeps it with the page, and hands it on. */
    private fun makeAnim(p: org.json.JSONObject, done: ((org.json.JSONObject?) -> Unit)? = null) {
        val key = p.optLong("at")
        if (!animMaking.add(key)) return
        ExplainAnim.make(this, pageText(p)) { st ->
            animMaking.remove(key)
            if (st != null) { p.put("anim", st); save(); if (page() === p) paint() }
            done?.invoke(st)
        }
    }

    /** What the page says, as plain text for the assistant: the question, its choices and verdicts, or the lesson's points. */
    private fun pageText(p: org.json.JSONObject): String = CardPrep.pageText(p)

    /**
     * The assistant's plain explanation of the page, under it: for a question, what it is really
     * asking, why the right answer is right in simple words, why each other choice is wrong, and a
     * line to remember it by; for a lesson, the idea in simple words with an example. Kept with the
     * page once written, so it is there the next time without asking again.
     */
    /** Which pages have had their explanations folded away by "Close all", until a button opens one again. */
    private val aiShut = HashSet<Int>()

    /**
     * An explanation as it is shown: the markdown rendered, and in Arabic each English run (a term, a
     * reference such as (PHAK ch. 4), a formula) set apart left-to-right, so its brackets and full stop
     * stay where they belong instead of being thrown to the other end of the line.
     */
    private fun ar(t: String): CharSequence {
        val r = MdText.render(t)
        if (Gemini.english(this)) return r
        val sb = r as? android.text.SpannableStringBuilder ?: android.text.SpannableStringBuilder(r)
        return Bidi.spans(sb)
    }

    /** The word under the pen, waiting to be translated once the pen rests on it. */
    private var hoverWord: Triple<TextView, Int, Int>? = null
    private var hoverPop: android.widget.PopupWindow? = null
    private val hoverWait = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Translation on the page, as on a Samsung tablet: rest the pen over an English word and its Arabic
     * shows beside it, with the whole line or sentence a tap away; or select any text and choose
     * "Translate" or "Translate sentence". Plain text only: buttons and choices keep their own taps.
     */
    private fun wordTranslate(v: View, root: View) {
        if (v is android.view.ViewGroup) { for (i in 0 until v.childCount) wordTranslate(v.getChildAt(i), root); return }
        val tv = v as? TextView ?: return
        if (tv is EditText || tv.text.length < 2) return
        var up: View? = tv
        while (up != null) { if (up.hasOnClickListeners()) return; if (up === root) break; up = up.parent as? View }
        if (!tv.isTextSelectable) tv.setTextIsSelectable(true)
        tv.customSelectionActionModeCallback = object : android.view.ActionMode.Callback {
            override fun onCreateActionMode(m: android.view.ActionMode, menu: android.view.Menu): Boolean {
                menu.add(0, 0x7A01, 0, "🌐 Translate"); menu.add(0, 0x7A02, 1, "🌐 Translate sentence"); return true
            }
            override fun onPrepareActionMode(m: android.view.ActionMode, menu: android.view.Menu) = false
            override fun onActionItemClicked(m: android.view.ActionMode, item: android.view.MenuItem): Boolean {
                val s0 = minOf(tv.selectionStart, tv.selectionEnd).coerceAtLeast(0)
                val e0 = maxOf(tv.selectionStart, tv.selectionEnd).coerceAtLeast(0)
                val t = when (item.itemId) {
                    0x7A01 -> tv.text.subSequence(s0, e0).toString()
                    0x7A02 -> sentenceAt(tv.text, s0, e0)
                    else -> return false
                }
                m.finish()
                if (t.isNotBlank()) Translate.show(this@StudyBookReaderActivity, t)
                return true
            }
            override fun onDestroyActionMode(m: android.view.ActionMode) {}
        }
        tv.setOnHoverListener { _, e ->
            if (e.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS) return@setOnHoverListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> penOver(tv, e.x, e.y, e.rawX, e.rawY)
                MotionEvent.ACTION_HOVER_EXIT -> { hoverWait.removeCallbacksAndMessages(null); hoverWord = null }
            }
            false
        }
    }

    /** The sentence around a place in the text: back to the last full stop, on to the next one. */
    private fun sentenceAt(t: CharSequence, s0: Int, e0: Int): String {
        var a = s0; var b = e0
        while (a > 0 && t[a - 1] !in ".!?\n") a--
        while (b < t.length && t[b] !in ".!?\n") b++
        if (b < t.length && t[b] != '\n') b++
        return t.subSequence(a, b).toString().trim()
    }

    private fun penOver(tv: TextView, x: Float, y: Float, rx: Float, ry: Float) {
        val txt = tv.text
        val at = tv.getOffsetForPosition(x, y)
        if (at < 0 || at >= txt.length || !txt[at].isLetter()) { hoverWait.removeCallbacksAndMessages(null); hoverWord = null; return }
        var a = at; var b = at
        while (a > 0 && (txt[a - 1].isLetter() || txt[a - 1] == '-' || txt[a - 1] == '\'')) a--
        while (b < txt.length && (txt[b].isLetter() || txt[b] == '-' || txt[b] == '\'')) b++
        val word = txt.subSequence(a, b).toString().trim('-', '\'')
        if (word.length < 2 || !word.any { it in 'A'..'Z' || it in 'a'..'z' }) return
        val h = hoverWord
        if (h != null && h.first === tv && h.second == a) return
        hoverWord = Triple(tv, a, b)
        hoverWait.removeCallbacksAndMessages(null)
        hoverWait.postDelayed({ if (hoverWord?.second == a) showWord(tv, word, a, b, rx, ry) }, 550)
    }

    /** The small bubble over the word: its Arabic, and the line or the sentence to translate in full. */
    private fun showWord(tv: TextView, word: String, a: Int, b: Int, rx: Float, ry: Float) {
        hoverPop?.dismiss()
        hoverPop = WordPop.show(this, tv, word, sentenceAt(tv.text, a, b), listOf(
            "Line" to { tv.layout?.let { l -> val n = l.getLineForOffset(a); tv.text.subSequence(l.getLineStart(n), l.getLineEnd(n)).toString() } },
            "Sentence" to { sentenceAt(tv.text, a, b) }), rx, ry)
    }

    private fun simplePrompt(qa: Boolean, p: JSONObject): String = (if (qa) "Explain this knowledge-test question clearly and concisely, in the style of a professional " +
                    "ground-school textbook, in five sections. Each section starts with a heading line that is ONLY the heading's name, " +
                    "as given here, and never the guidance after the colon: " +
                    "'## The answer': the correct choice and the reason for it, precisely, citing the source (PHAK, AFH, AIM, 14 CFR) where one applies; " +
                    "'## The other choices': one short bullet each stating why it is incorrect; " +
                    "'## In the aircraft': one or two sentences on what it means in practice; " +
                    "'## Key point': one sentence to retain for the test; " +
                    "'## Terms': 3 to 5 bullets, each an English term, a dash, then its Arabic aviation term. " +
                    "If it relies on a figure, state what to read on it. Base everything on the book's explanation below and never contradict it." + CardPrep.WRITING + "\n\n"
                else "Explain this lesson section clearly and concisely, in the style of a professional ground-school textbook. " +
                    "Five sections; each starts with a heading line that is ONLY the heading's name, never the guidance after the colon: " +
                    "'## Summary': the main idea in two or three sentences; " +
                    "'## Explanation': the principle, step by step, keeping the book's numbers and terms exactly; " +
                    "'## In the aircraft': one or two sentences on the practical meaning; " +
                    "'## Key point': one sentence to retain for the test; " +
                    "'## Terms': 3 to 5 bullets, each an English term, a dash, then its Arabic aviation term." + CardPrep.WRITING + "\n\n") + pageText(p)

    private fun solvePrompt(p: JSONObject): String = "Show me how to solve this, step by step, exactly as I would on the test. Number every step. " +
                "For each step say what to do and why, which chart, table or formula to use and how to read it, and write the " +
                "arithmetic out with the real numbers and units. If it needs a figure, say exactly where on the figure to look and " +
                "what value to read; if a value must be interpolated, show the interpolation. End with the result and check it " +
                "against the choices and the book's explanation below; never contradict the book's answer." + CardPrep.WRITING + "\n\n" + pageText(p)

    private fun cardsReady(p: JSONObject) = p.optJSONObject("cards")?.takeIf { it.optInt("v") >= SketchCards.V }
    private fun openCards(p: JSONObject, deck: JSONObject) {
        SketchCards.show(this, deck, p.optString("head").ifEmpty { p.optString("t", "Study book") }, pageText = pageText(p),
            deep = if (p.optInt("deepv") >= AI_V) p.optString("deep") else "") { save() }
    }
    // Drawn from the page and its thorough lesson (studied first when there is none yet), in the background.
    private fun makeCards(p: JSONObject, force: Boolean = false) {
        if (!Gemini.hasKey(this)) { AiKey.ask(this); return }
        val stamp = p.optLong("at")
        val landed: (JSONObject?) -> Unit = { deck ->
            if (!isFinishing) {
                if (deck == null) Toast.makeText(this, "Could not draw them: ${SketchCards.lastProblem.ifEmpty { "try again" }}", Toast.LENGTH_LONG).show()
                else { p.put("cards", deck); save(); openCards(p, deck) }
            }
        }
        if (stamp == 0L) {
            Toast.makeText(this, "✏ Drawing the cards… (about 30 s)", Toast.LENGTH_LONG).show()
            SketchCards.make(this, pageText(p), if (p.optInt("deepv") >= AI_V) p.optString("deep") else "") { landed(it) }
            return
        }
        if (CardPrep.isBusy(stamp)) {
            Toast.makeText(this, "✏ Already drawing these cards — they open the moment they are ready", Toast.LENGTH_LONG).show()
        } else {
            val studied = p.optInt("deepv") >= AI_V && p.optString("deep").isNotBlank()
            Toast.makeText(this, if (studied) "✏ Drawing the cards… (about 30 s)" else "✏ Studying the page, then drawing the cards… (about a minute)", Toast.LENGTH_LONG).show()
            save()
            CardPrep.queue(this, stamp, force)
        }
        CardPrep.whenDone(stamp, landed)
    }

    /** The explanations of a page laid out as it was before the page had parts. */
    private fun aiBlock(col: LinearLayout, p: org.json.JSONObject) {
        val qa = p.optString("kind") == "qa"
        label(col, "EXPLANATION  ·  AI", 0xFFBF5AF2.toInt())
        val out = EfbUi.text(this, "", 14.5f, 0xFFE5DAF5.toInt()).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = EfbUi.cardBg(this@StudyBookReaderActivity, 0xFF1E1830.toInt(), 10)
            setTextIsSelectable(true)
            textDirection = if (Gemini.english(this@StudyBookReaderActivity)) View.TEXT_DIRECTION_FIRST_STRONG else View.TEXT_DIRECTION_ANY_RTL
        }
        // Kept only when written the current, professional way; older ones are simply asked again.
        val kept = if (p.optInt("aiv") >= AI_V) p.optString("ai") else ""
        val shut = aiShut.contains(System.identityHashCode(p))
        if (kept.isNotEmpty()) { out.text = ar(kept); if (!shut) col.addView(out) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        val rowBox = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        var busy = false
        fun ask() {
            if (busy) return
            if (!Gemini.hasKey(this)) { AiKey.ask(this); return }
            busy = true
            aiShut.remove(System.identityHashCode(p))
            if (out.parent == null) col.addView(out, col.indexOfChild(rowBox))
            out.text = if (Gemini.english(this)) "Thinking…" else "عم يفكّر…"
            val prompt = simplePrompt(qa, p)
            val main = android.os.Handler(mainLooper)
            Thread {
                val ans = try {
                    Gemini.chat(this, listOf(Gemini.Turn(true, prompt)), system = Gemini.system(this) + "\n" + AvKnow.PRIMER) { t -> main.post { out.text = ar(t) } }
                } catch (e: Exception) { null }
                main.post {
                    busy = false
                    val t = ans?.text
                    if (t.isNullOrBlank()) {
                        out.text = (if (Gemini.english(this)) "The assistant did not answer: " else "ما ردّ المساعد: ") + (ans?.problem ?: "no connection")
                    } else {
                        out.text = ar(t)
                        p.put("ai", t); p.put("aiv", AI_V); save()
                    }
                }
            }.start()
        }
        row.addView(chip(if (kept.isEmpty()) "✨ Explain simply" else "↻ Explain again", 0xFF8E5CF7.toInt()) {
            if (kept.isNotEmpty() && out.parent == null && out.text.isNotEmpty()) { col.addView(out, col.indexOfChild(rowBox)); aiShut.remove(System.identityHashCode(p)) } else ask()
        },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        // How to work it out: every step in order, with the numbers, the way it is done on the test.
        val solved = EfbUi.text(this, "", 14.5f, 0xFFDDF5E5.toInt()).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = EfbUi.cardBg(this@StudyBookReaderActivity, 0xFF15291F.toInt(), 10)
            setTextIsSelectable(true)
            textDirection = out.textDirection
        }
        val keptSolve = p.optString("solve")
        if (keptSolve.isNotEmpty()) { solved.text = ar(keptSolve); if (!shut) col.addView(solved) }
        var solving = false
        fun solve() {
            if (solving) return
            if (!Gemini.hasKey(this)) { AiKey.ask(this); return }
            solving = true
            aiShut.remove(System.identityHashCode(p))
            if (solved.parent == null) col.addView(solved, col.indexOfChild(rowBox))
            solved.text = if (Gemini.english(this)) "Working it out…" else "عم يحلّها…"
            val prompt = solvePrompt(p)
            val main = android.os.Handler(mainLooper)
            Thread {
                val ans = try {
                    Gemini.chat(this, listOf(Gemini.Turn(true, prompt)), deep = true, system = Gemini.system(this) + "\n" + AvKnow.PRIMER) { t -> main.post { solved.text = ar(t) } }
                } catch (e: Exception) { null }
                main.post {
                    solving = false
                    val t = ans?.text
                    if (t.isNullOrBlank()) solved.text = (if (Gemini.english(this)) "The assistant did not answer: " else "ما ردّ المساعد: ") + (ans?.problem ?: "no connection")
                    else { solved.text = ar(t); p.put("solve", t); save() }
                }
            }.start()
        }
        row.addView(chip(if (keptSolve.isEmpty()) "🧮 Solve step by step" else "🧮 Solve again", 0xFF1E8E5A.toInt()) {
            if (keptSolve.isNotEmpty() && solved.parent == null && solved.text.isNotEmpty()) { col.addView(solved, col.indexOfChild(rowBox)); aiShut.remove(System.identityHashCode(p)) } else solve()
        },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        // The long way: the whole subject behind the page, taught properly, for real understanding.
        val deepOut = EfbUi.text(this, "", 14.5f, 0xFFDCE8FA.toInt()).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = EfbUi.cardBg(this@StudyBookReaderActivity, 0xFF15213A.toInt(), 10)
            setTextIsSelectable(true)
            textDirection = out.textDirection
        }
        val keptDeep = if (p.optInt("deepv") >= AI_V) p.optString("deep") else ""
        // One studied in the background waits folded away until its button is pressed.
        if (keptDeep.isNotEmpty()) { deepOut.text = ar(keptDeep); if (!shut && !p.optBoolean("deepbg")) col.addView(deepOut) }
        var deepBusy = false
        fun thorough() {
            if (deepBusy) return
            if (!Gemini.hasKey(this)) { AiKey.ask(this); return }
            deepBusy = true
            aiShut.remove(System.identityHashCode(p))
            if (deepOut.parent == null) col.addView(deepOut, col.indexOfChild(rowBox))
            deepOut.text = if (Gemini.english(this)) "Studying it in detail…" else "عم يدرسها بالتفصيل…"
            val prompt = CardPrep.thoroughPrompt(qa, pageText(p))
            val main = android.os.Handler(mainLooper)
            Thread {
                val ans = try {
                    Gemini.chat(this, listOf(Gemini.Turn(true, prompt)), deep = true, system = Gemini.system(this) + "\n" + AvKnow.PRIMER) { t -> main.post { deepOut.text = ar(t) } }
                } catch (e: Exception) { null }
                main.post {
                    deepBusy = false
                    val t = ans?.text
                    if (t.isNullOrBlank()) deepOut.text = (if (Gemini.english(this)) "The assistant did not answer: " else "ما ردّ المساعد: ") + (ans?.problem ?: "no connection")
                    else { deepOut.text = ar(t); p.put("deep", t); p.put("deepv", AI_V); p.remove("deepbg"); save() }
                }
            }.start()
        }
        row.addView(chip(if (keptDeep.isEmpty() || p.optBoolean("deepbg")) "📖 Thorough explanation" else "📖 Explain thoroughly again", 0xFF2D5FB8.toInt()) {
            if (keptDeep.isNotEmpty() && deepOut.parent == null && deepOut.text.isNotEmpty()) {
                col.addView(deepOut, col.indexOfChild(rowBox)); aiShut.remove(System.identityHashCode(p))
                if (p.optBoolean("deepbg")) { p.remove("deepbg"); save() }
            } else thorough()
        },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        // The page told as sketch cards: drawn in ink on a notebook page, one big idea a card, kept with the page.
        row.addView(chip(if (cardsReady(p) != null) "✏ Sketch cards" else "✏ Draw it as cards", 0xFFE0662B.toInt()) {
            val deck = cardsReady(p)
            if (deck != null) openCards(p, deck) else makeCards(p)
        }.apply {
            // Held: draw them again from scratch.
            setOnLongClickListener { makeCards(p, force = true); true }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        // Folds every open explanation away; each is kept, and comes back by its own button.
        row.addView(chip("✕ Close all", 0xFF3A2A2A.toInt()) {
            val open = listOf(out, solved, deepOut).filter { it.parent === col }
            if (open.isEmpty()) { Toast.makeText(this, "Nothing open", Toast.LENGTH_SHORT).show(); return@chip }
            open.forEach { col.removeView(it) }
            aiShut.add(System.identityHashCode(p))
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        row.addView(chip("💬 Ask more", 0xFF2A3B4D.toInt()) {
            AiChatActivity.open(this, null, pageText(p), p.optString("t", "Study Book"), 0)
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        row.addView(chip(if (Gemini.english(this)) "EN" else "ع", 0xFF2A3B4D.toInt()) {
            Gemini.setEnglish(this, !Gemini.english(this)); paint()
        })
        col.addView(rowBox)
    }

    private fun myNote(col: LinearLayout, p: org.json.JSONObject) {
        val mineTx = p.optString("e")
        val hand = PrepBank.handOf(p); val drawn = hand.filter { it.startsWith("ink_") }; val notes = hand - drawn.toSet()
        if (drawn.isNotEmpty()) { label(col, "WHAT I DREW ON IT", 0xFFFF9F0A.toInt()); for (n in drawn) figureView(col, n) }
        label(col, "MY NOTE", 0xFFA5D6A7.toInt())
        for (n in notes) figureView(col, n)
        if (mineTx.isNotBlank() || notes.isEmpty()) col.addView(EfbUi.text(this, if (mineTx.isBlank()) "— nothing written yet —" else mineTx,
            14.5f, if (mineTx.isBlank()) 0xFF6E7681.toInt() else 0xFFA5D6A7.toInt()))
    }

    private fun move(by: Int) {
        // Moving a page by hand is the pilot saying the order is theirs, so the book stops sorting.
        if (prefs.getBoolean(KEY_AUTO, true)) {
            prefs.edit().putBoolean(KEY_AUTO, false).apply()
            Toast.makeText(this, "Automatic order off — the order is yours now", Toast.LENGTH_SHORT).show()
        }
        val to = at + by
        if (to < 0 || to >= pages.length()) { Toast.makeText(this, "Already at the end", Toast.LENGTH_SHORT).show(); return }
        val a = pages.optJSONObject(at); val b2 = pages.optJSONObject(to)
        pages.put(at, b2); pages.put(to, a)
        at = to
        save(); paint()
        Toast.makeText(this, "Now page ${at + 1}", Toast.LENGTH_SHORT).show()
    }

    /** Every subject the book has: the standard ones and any the pilot named. */
    private fun allTopics(): List<String> {
        val own = (0 until pages.length()).mapNotNull { pages.optJSONObject(it)?.optString("t")?.takeIf { t -> t.isNotBlank() } }
        return (TOPICS.toList() + own).distinct()
    }

    private fun retopic() {
        val all = allTopics() + "＋ New subject…"
        MaterialAlertDialogBuilder(this).setTitle("File this page under")
            .setItems(all.toTypedArray()) { _, i ->
                if (i == all.size - 1) askText("New subject", "") { t -> page().put("t", t.uppercase()); save(); paint() }
                else { page().put("t", all[i]); save(); paint() }
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun askText(title: String, now: String, done: (String) -> Unit) {
        val e = EditText(this).apply {
            setText(now); setSelectAllOnFocus(true); setSingleLine()
            setPadding(dp(20), dp(12), dp(20), dp(12))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        MaterialAlertDialogBuilder(this).setTitle(title).setView(e)
            .setPositiveButton(R.string.ok) { _, _ -> e.text.toString().trim().takeIf { it.isNotEmpty() }?.let(done) }
            .setNegativeButton(R.string.cancel, null).show()
    }

    /**
     * The titles: the subject at the top of the page (moved to another, or renamed for every page
     * under it) and the page's own heading.
     */
    private fun titles() {
        save()
        val p = page()
        val subject = p.optString("t", "GENERAL")
        val items = arrayOf(
            "✏  Rename the subject \"$subject\" (all its pages)",
            "🏷  Move this page to another subject",
            "✏  Edit this page's heading" + (p.optString("head").takeIf { it.isNotEmpty() }?.let { ": $it" } ?: ""),
        )
        MaterialAlertDialogBuilder(this).setTitle("Titles")
            .setItems(items) { _, w ->
                when (w) {
                    0 -> askText("Rename \"$subject\"", subject) { nt ->
                        val up = nt.uppercase()
                        for (k in 0 until pages.length()) pages.optJSONObject(k)?.let { if (it.optString("t", "GENERAL") == subject) it.put("t", up) }
                        save(); paint()
                    }
                    1 -> retopic()
                    else -> askText("Page heading", p.optString("head")) { h -> p.put("head", h); save(); paint() }
                }
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun editPage() {
        save()
        val p = page()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        fun box(hint: String, ink2: Int, text: String) = EditText(this).apply {
            this.hint = hint; textSize = 13.5f; setText(InlineArt.dress(this@StudyBookReaderActivity, text, p.optJSONArray("inl"), textSize))
            setTextColor(ink2); setHintTextColor(0xFF6E7681.toInt())
            background = EfbUi.cardBg(this@StudyBookReaderActivity, 0xFF1E242C.toInt(), 9)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            gravity = Gravity.TOP or Gravity.START
            minLines = 3
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val q = box("The question", 0xFFFFFFFF.toInt(), p.optString("q"))
        val e = box("Your explanation", 0xFFA5D6A7.toInt(), p.optString("e"))
        col.addView(q); col.addView(e, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        MaterialAlertDialogBuilder(this).setView(ScrollView(this).apply { addView(col) })
            .setPositiveButton(R.string.ok) { _, _ ->
                p.put("q", q.text.toString().trim()).put("e", e.text.toString().trim())
                save(); paint()
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    companion object {
        /** The way explanations are written now; ones kept from before are asked again. */
        const val AI_V = 3
        private const val KEY = "study_book_pages"
        private const val KEY_AT = "study_book_at"
        private const val KEY_AUTO = "study_book_auto"
        const val EXTRA_AT = "at"
        private const val EXTRA_STAMP = "stamp"
        /** The book opened at the page kept at [stamp]. */
        fun openPage(ctx: Context, stamp: Long) = ctx.startActivity(Intent(ctx, StudyBookReaderActivity::class.java).putExtra(EXTRA_STAMP, stamp))

        val COLOURS = intArrayOf(
            0xFFFF375F.toInt(), 0xFFFF6B6B.toInt(), 0xFFFFB3A7.toInt(), 0xFFFF9F0A.toInt(), 0xFFFFC46B.toInt(), 0xFFFFD60A.toInt(), 0xFFFFF27A.toInt(), 0xFFB4F000.toInt(),
            0xFF30D158.toInt(), 0xFF7CF29C.toInt(), 0xFF00C7BE.toInt(), 0xFF6EF0E6.toInt(), 0xFF64D2FF.toInt(), 0xFFA8E4FF.toInt(), 0xFF2D7FF9.toInt(), 0xFF7AA8FF.toInt(),
            0xFF5E5CE6.toInt(), 0xFF9E9CFF.toInt(), 0xFFBF5AF2.toInt(), 0xFFE0A6FF.toInt(), 0xFFFF6FD8.toInt(), 0xFFFFA8E8.toInt(), 0xFFA2845E.toInt(), 0xFFD9B98C.toInt(),
            0xFFFFFFFF.toInt(), 0xFFE5E5EA.toInt(), 0xFFC7C7CC.toInt(), 0xFF8E8E93.toInt(), 0xFF636366.toInt(), 0xFF3A3A3C.toInt(), 0xFF1C1C1E.toInt(), 0xFF000000.toInt(),
        )

        val TOPICS = arrayOf(
            "STALLS", "CROSSWIND", "TAKEOFF & LANDING", "PATTERN & RADIO", "AIRSPACE", "WEATHER",
            "NAVIGATION", "WEIGHT & BALANCE", "PERFORMANCE", "SYSTEMS", "REGULATIONS",
            "EMERGENCIES", "AEROMEDICAL", "AERODYNAMICS", "GENERAL",
        )

        fun open(ctx: Context, at: Int = -1) = ctx.startActivity(
            Intent(ctx, StudyBookReaderActivity::class.java).apply { if (at >= 0) putExtra(EXTRA_AT, at) })
    }
}
