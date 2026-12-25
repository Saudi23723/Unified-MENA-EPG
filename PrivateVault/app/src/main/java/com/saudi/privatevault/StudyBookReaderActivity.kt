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
class StudyBookReaderActivity : BaseActivity() {
    override val alwaysDark = true

    private val prefs by lazy { VaultLock.prefs(this) }
    private lateinit var pages: JSONArray
    private var at = 0
    private lateinit var body: LinearLayout
    private var sketch: SketchView? = null
    /** The page's sheet, the pen palette on it, and the bar of actions under it: changed in place, not rebuilt. */
    /** Keeps what is written on the figure that is open, should the app be left and closed from there. */
    private var figureKeep: (() -> Unit)? = null
    private var curSheet: android.widget.FrameLayout? = null
    private var palView: View? = null
    private var actsBar: LinearLayout? = null
    /** A shape being drawn: 0 none, 1 circle, 2 square. */
    private var shapeTool = 0
    /** Only the pen draws; a finger scrolls the page as if the ink were not there. */
    private var penOnly = false
    private var drawing = false
    private var ink = 0xFFFF375F.toInt()
    private var nib = 3.5f
    private var marker = false
    /** The hand: take hold of a stroke to move it, or make it thicker or thinner. */
    private var picking = false
    /** The pen draws freehand instead of its usual straight line. */
    private var freePen = false
    /** The eraser in use, and the double line (two straight lines side by side) with its second colour (0 the same). */
    private var eraserTool = false
    private var doubleTool = false
    /** The flight computer over the page. */
    private val deck by lazy { FlightDeck(this) }
    private var ink2 = 0
    /** Where the page is scrolled to, kept while the same page is drawn again (the pen put out or away). */
    private var pageScroll = 0
    private var pageScrollAt = -1
    private fun dp(v: Int) = EfbUi.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = 0xFF0F141A.toInt()
        window.navigationBarColor = 0xFF0F141A.toInt()
        pages = try { JSONArray(prefs.getString(KEY, "[]")) } catch (e: Exception) { JSONArray() }
        mendAll()
        if (pages.length() == 0) { finish(); return }
        if (prefs.getBoolean(KEY_AUTO, true)) autoSort()
        at = intent.getIntExtra(EXTRA_AT, prefs.getInt(KEY_AT, 0)).coerceIn(0, pages.length() - 1)
        visible().let { v -> if (v.isEmpty()) tab = "all" else if (at !in v) at = v.first() }
        ink = prefs.getInt("study_ink", ink)
        nib = prefs.getFloat("study_nib", nib)
        ink2 = prefs.getInt("study_ink2", 0)
        penOnly = prefs.getBoolean("sb_pen_only", false)
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF0F141A.toInt())
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        setContentView(body)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(body) { _, ins ->
            val bars = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            body.setPadding(0, bars.top, 0, bars.bottom); ins
        }
        paint()
        // A page studied in the background while the book is open: kept in this copy too, so saving does not lose it.
        CardPrep.onField = { stamp, k, v ->
            for (i in 0 until pages.length()) pages.optJSONObject(i)?.let { if (it.optLong("at") == stamp) it.put(k, v) }
        }
        // What the laptop holds that this phone has not got yet: taken, and the book shown again.
        StudyBookSync.soon(this) { n ->
            if (n > 0 && !isFinishing) {
                pages = try { JSONArray(prefs.getString(KEY, "[]")) } catch (e: Exception) { pages }
                mendAll()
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
        if (!::body.isInitialized) return
        save()
        body.post { if (!isFinishing) paint() }
    }

    override fun onPause() { super.onPause(); hoverPop?.dismiss(); hoverWait.removeCallbacksAndMessages(null); figureKeep?.invoke(); save(); StudyBookSync.soon(this) }

    private fun save() {
        sketch?.commit()
        prefs.edit().putString(KEY, pages.toString()).putInt(KEY_AT, at)
            .putInt("study_ink", ink).putFloat("study_nib", nib).apply()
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
        drawing = false
        paint()
    }

    private fun go(to: Int) {
        save()
        at = to.coerceIn(0, pages.length() - 1)
        drawing = false
        paint()
    }

    private fun paint() {
        placed.clear()
        body.removeAllViews()
        val p = page()
        // Every question gets its animation without being asked, the first time it is opened.
        // (Animations are no longer made by themselves: the sketch cards are made when asked for.)

        // ---- the head: where we are in the book, and the way through it ----
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF1B222C.toInt()); setPadding(dp(6), dp(7), dp(8), dp(7))
        }
        val vis = visible()
        val pos = vis.indexOf(at)
        head.addView(chip("‹", 0xFF2A3B4D.toInt()) { if (pos > 0) go(vis[pos - 1]) else finish() },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        mid.addView(EfbUi.text(this, p.optString("t", "GENERAL") + " ✎", 13f, 0xFFFFD60A.toInt(), bold = true).apply { gravity = Gravity.CENTER })
        mid.setOnClickListener { titles() }
        mid.addView(EfbUi.text(this, if (pos >= 0) "page ${pos + 1} of ${vis.size}" else "page ${at + 1} of ${pages.length()}", 11f, 0xFFA9B6C3.toInt()).apply { gravity = Gravity.CENTER })
        head.addView(mid, LinearLayout.LayoutParams(0, -2, 1f))
        // Translation on the page: off until it is wanted, so the text reads and selects as normal.
        val tr = prefs.getBoolean("sb_translate", false)
        head.addView(chip("🌐", if (tr) 0xFF30A46C.toInt() else 0xFF2A3B4D.toInt()) {
            prefs.edit().putBoolean("sb_translate", !tr).apply()
            Toast.makeText(this, if (!tr) "🌐 Translate on — rest the pen on a word, or select text" else "Translate off", Toast.LENGTH_SHORT).show()
            paint()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        head.addView(chip("📑", 0xFF8E5CF7.toInt()) { contents() },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        head.addView(chip("PDF", 0xFF2D7FF9.toInt()) { exportPdf() },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        head.addView(chip("›", 0xFF2A3B4D.toInt()) { if (pos >= 0 && pos < vis.size - 1) go(vis[pos + 1]) })
        body.addView(head)
        // The two books: the questions, and the lessons from the course, each on its own.
        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(0xFF161D25.toInt()); setPadding(dp(8), dp(5), dp(8), dp(5))
        }
        val nQ = (0 until pages.length()).count { pages.optJSONObject(it)?.optString("kind") == "qa" }
        for ((key, label) in listOf("qa" to "❓  Questions  $nQ", "note" to "📘  Lessons  ${pages.length() - nQ}", "all" to "All")) {
            tabs.addView(chip(label, if (tab == key) 0xFF2D7FF9.toInt() else 0xFF2A3B4D.toInt()) { switchTab(key) },
                LinearLayout.LayoutParams(if (key == "all") -2 else 0, -2, if (key == "all") 0f else 1f).apply { marginEnd = dp(6) })
        }
        body.addView(tabs)

        // ---- the page: the words, and the ink over them ----
        val sheet = android.widget.FrameLayout(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(24)) }
        when (p.optString("kind")) {
            "qa" -> qaTemplate(col, p)
            else -> noteTemplate(col, p)
        }
        figure(col, p)
        aiBlock(col, p)
        myNote(col, p)
        if (prefs.getBoolean("sb_translate", false)) wordTranslate(col, col)
        val src = p.optString("u")
        if (src.isNotEmpty()) col.addView(EfbUi.text(this, src, 10.5f, 0xFF5D6873.toInt()).apply {
            maxLines = 2; setPadding(0, dp(16), 0, 0)
        })
        col.addView(View(this), LinearLayout.LayoutParams(-1, dp(360)))
        val sk = SketchView(this).also { sketch = it }
        // The highlights lie under the words, as a marker does on paper, so the letters stay crisp
        // on top of the colour; the pen's ink lies over them.
        val scroller = ScrollView(this).apply { addView(col); isFillViewport = true }
        // The ink is fixed to the words: it scrolls with them.
        scroller.setOnScrollChangeListener { _, _, sy, _, _ -> sk.off = sy.toFloat(); pageScroll = sy; sk.invalidate() }
        sheet.addView(scroller, android.widget.FrameLayout.LayoutParams(-1, -1))
        val keep = if (pageScrollAt == at) pageScroll else 0
        pageScrollAt = at; pageScroll = keep
        sk.off = keep.toFloat()
        if (keep > 0) scroller.post { scroller.scrollTo(0, keep) }
        sk.load(p.optJSONArray("ink"))
        sk.live = drawing
        sk.marker = marker
        sk.freePen = freePen
        sk.shape = shapeTool
        sk.penOnly = penOnly
        sk.erasing = eraserTool
        sk.double = doubleTool
        sk.colour2 = ink2
        curSheet = sheet
        sheet.addView(sk, android.widget.FrameLayout.LayoutParams(-1, -1))
        // The flight computer stays out, as it was left, when the page is drawn again or turned.
        deck.carry(sheet, 2)
        body.addView(sheet, LinearLayout.LayoutParams(-1, 0, 1f))

        // ---- the pen tray, when the pen is out ----
        palView = null; trayView = null
        if (drawing) palette(sheet)

        // ---- what can be done with this page ----
        val acts = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(0xFF161D25.toInt())
            setPadding(dp(8), dp(7), dp(8), dp(7))
        }
        actsBar = acts
        acts.addView(drawButton(), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        acts.addView(chip("✏ Write", 0xFF2A3B4D.toInt()) { editPage() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        acts.addView(chip("⋯", 0xFF2A3B4D.toInt()) { more() })
        body.addView(acts)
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
    private fun dressed(t: String, size: Float) = InlineArt.dress(this, t, art, size * resources.displayMetrics.scaledDensity)

    /** Text with the lines, blank lines and columns its page gave it, each thing beside its figure. */
    private fun exact(into: LinearLayout, text: String, size: Float, colour: Int, left: Int, bold: Boolean = false) {
        if (!text.contains('\t')) { into.addView(EfbUi.text(this, dressed(text, size), size, colour, bold = bold).apply { if (left > 0) setPadding(left, dp(2), 0, dp(2)) }); return }
        for (b in StudyText.exact(text)) {
            if (b is StudyText.Lines) {
                into.addView(EfbUi.text(this, dressed(b.text, size), size, colour, bold = bold).apply { setPadding(left, dp(2), 0, dp(2)) })
                continue
            }
            val g = b as StudyText.Grid
            val table = android.widget.TableLayout(this)
            // Only a column of words gives way when the row is wider than the page: the figures stay whole.
            var gives = false
            for (c in 0 until g.cols) if (g.rows.indices.any { g.cell(it, c).length > 24 }) { table.setColumnShrinkable(c, true); gives = true }
            for (r in g.rows.indices) table.addView(android.widget.TableRow(this).apply {
                for (c in 0 until g.cols) addView(EfbUi.text(this@StudyBookReaderActivity, dressed(g.cell(r, c), size), size, colour, bold = bold).apply {
                    setPadding(0, dp(3), if (c < g.cols - 1) dp(32) else 0, dp(3))
                    gravity = if (g.figures(c)) Gravity.END else Gravity.START
                })
            })
            val lp = LinearLayout.LayoutParams(-1, -2).apply { setMargins(left, dp(8), 0, dp(8)) }
            if (gives) into.addView(table, lp)
            else into.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(table) }, lp)
        }
    }

    /**
     * An explanation as the book prints it. The page's text breaks a line wherever a link or a
     * number sits in a sentence ("…empty weight in" / "Fig. 67" / "is given as…"); those pieces
     * are put back into their sentence. And the schedule worked out under it — a label and its
     * figures, row after row — is set as a table with its numbers lined up, as on the page,
     * instead of running down the left as loose lines.
     */
    private fun rich(into: LinearLayout, raw: String, size: Float, colour: Int, left: Int) {
        val text = raw.replace(Regex("\\s*Click here to watch a video explanation\\.?", RegexOption.IGNORE_CASE), "")
        for (b in StudyText.blocks(text)) {
            if (b is StudyText.Para) {
                into.addView(EfbUi.text(this, b.text, size, colour).apply { setPadding(left, dp(2), 0, dp(2)) })
                continue
            }
            val t = b as StudyText.Table
            val table = android.widget.TableLayout(this).apply {
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setColumnStretchable(0, true)
            }
            val cols = t.cols
            if (t.head.isNotEmpty()) {
                val tr = android.widget.TableRow(this)
                tr.addView(EfbUi.text(this, "", size, colour))
                val h = t.head.takeLast(cols)
                for (k in 0 until cols) tr.addView(EfbUi.text(this, h.getOrElse(k - (cols - h.size)) { "" }, size - 1f, colour, bold = true).apply {
                    gravity = Gravity.END; setPadding(dp(14), 0, 0, dp(3))
                    paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG })
                table.addView(tr)
            }
            for ((ri, r) in t.rows.withIndex()) {
                val tr = android.widget.TableRow(this)
                val total = r.label.isEmpty() && ri == t.rows.size - 1
                tr.addView(EfbUi.text(this, if (total) "Total" else r.label, size, colour, bold = total))
                val nums = r.nums
                for (k in 0 until cols) {
                    val v = nums.getOrElse(k - (cols - nums.size)) { "" }
                    tr.addView(EfbUi.text(this, v, size, colour, bold = total).apply {
                        gravity = Gravity.END; setPadding(dp(14), if (total) dp(4) else 0, 0, 0)
                        typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, if (total) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                    })
                }
                if (total) table.addView(android.view.View(this).apply { setBackgroundColor(colour and 0x00FFFFFF or 0x66000000) },
                    android.widget.TableLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(3) })
                table.addView(tr)
            }
            val box = android.widget.HorizontalScrollView(this).apply {
                isFillViewport = true
                addView(table)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0x22000000); cornerRadius = dp(8).toFloat(); setStroke(dp(1), colour and 0x00FFFFFF or 0x44000000) }
            }
            into.addView(box, LinearLayout.LayoutParams(-1, -2).apply { setMargins(left, dp(6), 0, dp(6)) })
        }
    }

    /**
     * A passage of the book: its numbered heading, and the points under it kept as points rather
     * than run together into a wall of text.
     */
    private fun noteTemplate(col: LinearLayout, p: org.json.JSONObject) {
        kindBadge(col, "LESSON", 0xFFFFD60A.toInt())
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
     * A figure full screen in the chart kit (assets/chartkit.html): pinch and pan, pens, shapes, points,
     * a route with each leg's length and course, the ruler to draw along, protractor, dividers, compass,
     * plotter, the wind triangle and the wind side of the flight computer, the E6B and a calculator.
     * The writing belongs to the figure and is kept with the page ("kink"); writing from the earlier
     * palette ("fink") is read in by the kit and replaced once the figure is saved again.
     */
    private fun zoomFigure(f: java.io.File) {
        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return
        val pg0 = page()
        // The page's own mark, to find it again: the book can be read in afresh (a sync) while the figure is open.
        val stamp = pg0.optLong("at")
        val saved = pg0.optJSONObject("kink")?.optJSONObject(f.name) ?: pg0.optJSONObject("fink")?.optJSONObject(f.name)
        val latest = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val dlg = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val box = android.widget.FrameLayout(this).apply { setBackgroundColor(0xFF0B0E13.toInt()) }
        val figureDeck = FlightDeck(this)
        val rubbing = java.util.concurrent.atomic.AtomicBoolean(false)
        val web = android.webkit.WebView(this).apply {
            setBackgroundColor(0xFF0B0E13.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            webViewClient = object : android.webkit.WebViewClient() {
                // The page's process ended by the system (memory): what was drawn is kept and the figure closes, not the app.
                override fun onRenderProcessGone(v: android.webkit.WebView, d: android.webkit.RenderProcessGoneDetail): Boolean {
                    dlg.dismiss(); return true
                }
            }
            addJavascriptInterface(object {
                @android.webkit.JavascriptInterface
                fun init(): String = JSONObject().put("src", android.net.Uri.fromFile(f).toString())
                    .put("w", opts.outWidth).put("h", opts.outHeight).put("saved", saved ?: JSONObject()).toString()
                @android.webkit.JavascriptInterface
                fun save(state: String) { latest.set(state) }
                // The page cannot tell the pen's eraser end from its point: it asks.
                @android.webkit.JavascriptInterface
                fun rubbing(): Boolean = rubbing.get()
                // The flight computer, over the figure and under the ✕.
                @android.webkit.JavascriptInterface
                fun computer() { runOnUiThread { if (dlg.isShowing) figureDeck.toggle(box, 1) } }
            }, "Kit")
            // Noted before the page hears of the touch.
            setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) rubbing.set(Stylus.erasing(e)); false }
            loadUrl("file:///android_asset/chartkit.html")
        }
        box.addView(web, android.widget.FrameLayout.LayoutParams(-1, -1))
        fun keep(state: String?) {
            val o = try { JSONObject(state ?: return) } catch (e: Exception) { return }
            val pg = if (stamp == 0L) pg0 else (0 until pages.length()).firstNotNullOfOrNull { i -> pages.optJSONObject(i)?.takeIf { it.optLong("at") == stamp } } ?: pg0
            val all = pg.optJSONObject("kink") ?: JSONObject()
            if ((o.optJSONArray("strokes")?.length() ?: 0) > 0 || o.optDouble("pxPerNM", 0.0) > 0) all.put(f.name, o) else all.remove(f.name)
            if (all.length() > 0) pg.put("kink", all) else pg.remove("kink")
            // The earlier palette's writing now lives in the new form.
            pg.optJSONObject("fink")?.let { old -> old.remove(f.name); if (old.length() == 0) pg.remove("fink") }
            save()
        }
        var closing = false
        fun close() {
            if (closing) return
            closing = true
            var done = false
            fun end(state: String?) { if (done) return; done = true; keep(state); if (dlg.isShowing) dlg.dismiss() }
            // The last strokes, even ones drawn since the kit last handed its state over; and closed anyway if it does not answer.
            web.evaluateJavascript("window.kitState?kitState():null") { r ->
                end((try { org.json.JSONTokener(r).nextValue() as? String } catch (e: Exception) { null }) ?: latest.get())
            }
            web.postDelayed({ end(latest.get()) }, 900)
        }
        box.addView(android.widget.TextView(this).apply {
            text = "✕"; textSize = 20f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            background = EfbUi.cardBg(this@StudyBookReaderActivity, 0xCC151A22.toInt(), 22)
            setOnClickListener { close() }
        }, android.widget.FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(20), dp(14), 0) })
        dlg.setOnKeyListener { _, code, ev ->
            if (code == android.view.KeyEvent.KEYCODE_BACK && ev.action == android.view.KeyEvent.ACTION_UP) { close(); true }
            else code == android.view.KeyEvent.KEYCODE_BACK
        }
        figureKeep = { keep(latest.get()) }
        dlg.setOnDismissListener { figureKeep = null; if (!closing) keep(latest.get()); box.removeView(web); web.destroy() }
        dlg.setContentView(box)
        // Clear of the gesture bar, and above the keyboard while a number is typed.
        dlg.window?.let { w ->
            w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, false)
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(box) { _, ins ->
            val nav = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            val ime = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
            box.setPadding(nav.left, 0, nav.right, maxOf(nav.bottom, ime))
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
        dlg.show()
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
    private val wordAr = HashMap<String, String>()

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
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = EfbUi.cardBg(this@StudyBookReaderActivity, 0xFF1E2630.toInt(), 12)
            setPadding(dp(12), dp(8), dp(12), dp(8)); elevation = dp(10).toFloat()
        }
        box.addView(EfbUi.text(this, word, 13f, 0xFF9FB3C8.toInt()))
        val ar = EfbUi.text(this, "…", 18f, 0xFFFFFFFF.toInt()).apply { textDirection = View.TEXT_DIRECTION_RTL; maxWidth = dp(280) }
        box.addView(ar)
        val more = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
        val pop = android.widget.PopupWindow(box, -2, -2, false).apply { isOutsideTouchable = true }
        more.addView(chip("Line", 0xFF2A3B4D.toInt()) {
            pop.dismiss()
            val l = tv.layout ?: return@chip
            val ln = l.getLineForOffset(a)
            Translate.show(this, tv.text.subSequence(l.getLineStart(ln), l.getLineEnd(ln)).toString())
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        more.addView(chip("Sentence", 0xFF2D5FB8.toInt()) { pop.dismiss(); Translate.show(this, sentenceAt(tv.text, a, b)) })
        box.addView(more)
        hoverPop = pop
        pop.showAtLocation(tv, Gravity.NO_GRAVITY, (rx - dp(70)).toInt().coerceAtLeast(dp(8)), (ry - dp(130)).toInt().coerceAtLeast(dp(8)))
        val key = word.lowercase()
        wordAr[key]?.let { ar.text = it; return }
        if (!Gemini.hasKey(this)) { ar.text = "Needs the Gemini key"; return }
        val sent = sentenceAt(tv.text, a, b).take(300)
        Thread {
            val r = try {
                Gemini.chat(this, listOf(Gemini.Turn(true, "Word: $word\nSentence: $sent")),
                    system = "Give the Arabic meaning of the English word as it is used in this aviation sentence. " +
                        "Output one short line only: the standard Arabic aviation term (one to five words); if it is an " +
                        "abbreviation, the Arabic of what it stands for. No English, no explanation, no punctuation at the end.") { }
            } catch (e: Exception) { null }
            runOnUiThread {
                val t = r?.text?.trim()?.lines()?.firstOrNull()?.trim()
                if (!t.isNullOrEmpty()) { wordAr[key] = t; ar.text = t } else ar.text = "⚠ " + (r?.problem ?: "no connection")
            }
        }.start()
    }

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
            val prompt = (if (qa) "Explain this knowledge-test question clearly and concisely, in the style of a professional " +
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
            val prompt = "Show me how to solve this, step by step, exactly as I would on the test. Number every step. " +
                "For each step say what to do and why, which chart, table or formula to use and how to read it, and write the " +
                "arithmetic out with the real numbers and units. If it needs a figure, say exactly where on the figure to look and " +
                "what value to read; if a value must be interpolated, show the interpolation. End with the result and check it " +
                "against the choices and the book's explanation below; never contradict the book's answer." + CardPrep.WRITING + "\n\n" + pageText(p)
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
        fun cardsReady() = p.optJSONObject("cards")?.takeIf { it.optInt("v") >= SketchCards.V }
        fun openCards(deck: JSONObject) {
            SketchCards.show(this, deck, p.optString("head").ifEmpty { p.optString("t", "Study book") }, pageText = pageText(p),
                deep = if (p.optInt("deepv") >= AI_V) p.optString("deep") else "") { save() }
        }
        // Drawn from the page and its thorough lesson (studied first when there is none yet), in the background.
        fun makeCards(force: Boolean = false) {
            if (!Gemini.hasKey(this)) { AiKey.ask(this); return }
            val stamp = p.optLong("at")
            val landed: (JSONObject?) -> Unit = { deck ->
                if (!isFinishing) {
                    if (deck == null) Toast.makeText(this, "Could not draw them: ${SketchCards.lastProblem.ifEmpty { "try again" }}", Toast.LENGTH_LONG).show()
                    else { p.put("cards", deck); save(); openCards(deck) }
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
        row.addView(chip(if (cardsReady() != null) "✏ Sketch cards" else "✏ Draw it as cards", 0xFFE0662B.toInt()) {
            val deck = cardsReady()
            if (deck != null) openCards(deck) else makeCards()
        }.apply {
            // Held: draw them again from scratch.
            setOnLongClickListener { makeCards(force = true); true }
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
        label(col, "MY NOTE", 0xFFA5D6A7.toInt())
        col.addView(EfbUi.text(this, if (mineTx.isBlank()) "— nothing written yet —" else mineTx,
            14.5f, if (mineTx.isBlank()) 0xFF6E7681.toInt() else 0xFFA5D6A7.toInt()))
    }

    /**
     * The pen palette, as on an iPad: a light, floating bar over the page with the three pens standing
     * in it (the one in use raised), undo, clear, and the colour. Dragged anywhere by its grip; a tap
     * on the grip folds it into a small round button that remembers where it was put.
     */
    private fun drawButton(): View = chip(if (drawing) "✓ Done drawing" else "✎ Draw",
        if (drawing) 0xFF30D158.toInt() else 0xFF2D7FF9.toInt()) { toggleDraw() }

    /**
     * The pen out or put away, in place: the page, its scroll and its explanations stay exactly as
     * they are; only the ink layer wakes or sleeps, the palette comes or goes, and the button changes.
     */
    private fun toggleDraw() {
        val sk = sketch; val sheet = curSheet; val acts = actsBar
        if (sk == null || sheet == null || acts == null) { sketch?.commit(); drawing = !drawing; paint(); return }
        sk.commit()
        drawing = !drawing
        sk.live = drawing
        if (!drawing) { sk.picked = -1; sk.invalidate() }
        palView?.let { sheet.removeView(it) }; palView = null
        trayView?.let { sheet.removeView(it) }; trayView = null
        if (drawing) palette(sheet)
        val lp = acts.getChildAt(0).layoutParams
        acts.removeViewAt(0)
        acts.addView(drawButton(), 0, lp)
    }

    /** The palette redrawn after a choice, and the ink layer told of it, without touching the page. */
    private fun refreshPalette() {
        sketch?.apply { marker = this@StudyBookReaderActivity.marker; freePen = this@StudyBookReaderActivity.freePen; shape = shapeTool; colour = ink; nibDp = nib; penOnly = this@StudyBookReaderActivity.penOnly
            erasing = eraserTool; double = doubleTool; colour2 = ink2 }
        prefs.edit().putInt("study_ink2", ink2).apply()
        save()
        val sheet = curSheet ?: return paint()
        palView?.let { sheet.removeView(it) }; palView = null
        trayView?.let { sheet.removeView(it) }; trayView = null
        if (drawing) palette(sheet)
    }

    private fun palette(sheet: android.widget.FrameLayout) {
        val folded = prefs.getBoolean("sb_pal_min", false)
        val panel: View = if (folded) paletteDot() else paletteBar()
        sheet.addView(panel, android.widget.FrameLayout.LayoutParams(-2, -2))
        palView = panel
        // Where it was left, kept as a share of the page so it lands in the same place on any screen.
        // Placed once it has its real size, and kept on the page whatever was saved.
        // Placed again whenever the page takes another size (a taskbar coming in, the window made smaller):
        // otherwise the bar is left partly under what is below the page.
        panel.visibility = View.INVISIBLE
        var forW = 0; var forH = 0
        panel.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                if (v.width == 0 || sheet.width == 0 || (sheet.width == forW && sheet.height == forH)) return
                forW = sheet.width; forH = sheet.height
                val fx = prefs.getFloat("sb_pal_x", 0.5f); val fy = prefs.getFloat("sb_pal_y", 0.92f)
                val maxX = (sheet.width - v.width).coerceAtLeast(0); val maxY = (sheet.height - v.height).coerceAtLeast(0)
                v.x = (fx * sheet.width - v.width / 2f).coerceIn(0f, maxX.toFloat())
                v.y = (fy * sheet.height - v.height / 2f).coerceIn(0f, maxY.toFloat())
                v.visibility = View.VISIBLE
            }
        })
    }

    /** Moves [panel] with the finger; a touch that does not travel counts as a tap and runs [tap]. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun dragger(handle: View, panel: View, tap: () -> Unit) {
        var dx = 0f; var dy = 0f; var sx = 0f; var sy = 0f; var moved = false
        val slop = dp(6)
        handle.setOnTouchListener { _, e ->
            val host = panel.parent as? View ?: return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = panel.x - e.rawX; dy = panel.y - e.rawY; sx = e.rawX; sy = e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && (kotlin.math.abs(e.rawX - sx) > slop || kotlin.math.abs(e.rawY - sy) > slop)) moved = true
                    if (moved) {
                        // The open tray belongs beside the bar: it closes as the bar is carried off.
                        trayView?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; trayView = null
                        panel.x = (e.rawX + dx).coerceIn(0f, (host.width - panel.width).coerceAtLeast(0).toFloat())
                        panel.y = (e.rawY + dy).coerceIn(0f, (host.height - panel.height).coerceAtLeast(0).toFloat())
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) prefs.edit()
                        .putFloat("sb_pal_x", (panel.x + panel.width / 2f) / host.width.coerceAtLeast(1))
                        .putFloat("sb_pal_y", (panel.y + panel.height / 2f) / host.height.coerceAtLeast(1)).apply()
                    else tap()
                }
            }
            true
        }
    }

    private fun paletteBg(radius: Int) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat(); setColor(0xF2151A22.toInt()); setStroke(dp(1), 0x24FFFFFF)
    }

    private fun roundBg(colour: Int, radius: Int, stroke: Int = 0) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat(); setColor(colour); if (stroke != 0) setStroke(dp(2), stroke)
    }

    /** Folded: a small dark round button showing the pen in use, ringed in its colour. */
    private fun paletteDot(): View {
        val dot = android.widget.FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0xF2151A22.toInt()); setStroke(dp(3), ink)
            }
            elevation = dp(8).toFloat()
            minimumWidth = dp(54); minimumHeight = dp(54)
        }
        dot.addView(toolIcon(currentTool()).apply { isClickable = false }, android.widget.FrameLayout.LayoutParams(dp(30), dp(34), Gravity.CENTER))
        dragger(dot, dot) { prefs.edit().putBoolean("sb_pal_min", false).apply(); refreshPalette() }
        return dot
    }

    private fun currentTool() = when { eraserTool -> 5; doubleTool -> 6; shapeTool == 1 -> 3; shapeTool == 2 -> 4; shapeTool == 3 -> 8; shapeTool == 4 -> 9; marker -> 2; freePen -> 1; else -> 0 }

    /** The picture of a tool: the pens drawn, the shapes and the double line as glyphs, the eraser. */
    private fun toolIcon(k: Int): View = when (k) {
        6 -> TextView(this).apply { text = "═"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(0xFFE8EDF5.toInt()) }
        // The same line icons as the map's palette, each its own shape at this size.
        else -> android.widget.ImageView(this).apply {
            setImageResource(when (k) { 0 -> R.drawable.ic_tool_line; 1 -> R.drawable.ic_tool_pen; 2 -> R.drawable.ic_tool_highlight; 3 -> R.drawable.ic_tool_oval
                4 -> R.drawable.ic_tool_rect; 5 -> R.drawable.ic_tool_eraser
                8 -> R.drawable.ic_tool_corner; 9 -> R.drawable.ic_tool_poly; 10 -> R.drawable.ic_tool_disc; else -> R.drawable.ic_delete })
            setColorFilter(0xFFE8EDF5.toInt()); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }
    }

    private val trayInks = intArrayOf(0xFFFFFFFF.toInt(), 0xFFFF375F.toInt(), 0xFF64D2FF.toInt(), 0xFF30D158.toInt(), 0xFFFFD60A.toInt())
    private val trayNibs = floatArrayOf(2f, 3.5f, 6f, 9f)
    private var trayView: View? = null

    /**
     * The palette as the figures' chart kit has it: a dark capsule with the grip, the tool in use
     * (tap it, or the colour, for every tool, colour and size), and undo. Dragged anywhere by the grip;
     * a tap on the grip folds it into a small round button.
     */
    private fun paletteBar(): View {
        val vert = prefs.getBoolean("sb_pal_vert", false)
        val bar = LinearLayout(this).apply {
            orientation = if (vert) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = paletteBg(22); elevation = dp(10).toFloat()
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        fun lp(s: Int) = LinearLayout.LayoutParams(dp(s), dp(s)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
        val grip = TextView(this).apply { text = "⠿"; textSize = 18f; gravity = Gravity.CENTER; setTextColor(0x99FFFFFF.toInt()) }
        bar.addView(grip, lp(34))
        dragger(grip, bar) { prefs.edit().putBoolean("sb_pal_min", true).apply(); refreshPalette() }
        val cur = android.widget.FrameLayout(this).apply {
            background = roundBg(0xFF2D7FF9.toInt(), 14)
            addView(toolIcon(currentTool()).apply { isClickable = false }, android.widget.FrameLayout.LayoutParams(dp(28), dp(34), Gravity.CENTER))
            contentDescription = "Tools"
            setOnClickListener { toggleTray(bar) }
        }
        bar.addView(cur, lp(48))
        bar.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_undo); setColorFilter(0xFFE8EDF5.toInt()); setPadding(dp(10), dp(10), dp(10), dp(10)); contentDescription = "Undo"
            setOnClickListener { sketch?.undo() }
        }, lp(44))
        bar.addView(View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(ink); setStroke(dp(3), 0xFF151A22.toInt())
            }
            contentDescription = "Colour and size"
            setOnClickListener { toggleTray(bar) }
        }, lp(32))
        return bar
    }

    /** The tray beside the capsule: every tool, the colours, the sizes and the switches. */
    private fun toggleTray(bar: View) {
        val sheet = curSheet ?: return
        trayView?.let { sheet.removeView(it); trayView = null; return }
        val tray = paletteTray()
        sheet.addView(tray, android.widget.FrameLayout.LayoutParams(dp(300), -2))
        trayView = tray
        tray.visibility = View.INVISIBLE
        tray.post {
            val vert = prefs.getBoolean("sb_pal_vert", false)
            val maxX = (sheet.width - tray.width).coerceAtLeast(0).toFloat(); val maxY = (sheet.height - tray.height).coerceAtLeast(0).toFloat()
            if (vert) {
                val left = bar.x + bar.width / 2f > sheet.width / 2f
                tray.x = (if (left) bar.x - tray.width - dp(8) else bar.x + bar.width + dp(8)).coerceIn(0f, maxX)
                tray.y = (bar.y + bar.height / 2f - tray.height / 2f).coerceIn(0f, maxY)
            } else {
                tray.x = (bar.x + bar.width / 2f - tray.width / 2f).coerceIn(0f, maxX)
                val above = bar.y - tray.height - dp(8)
                tray.y = (if (above >= 0) above else bar.y + bar.height + dp(8)).coerceIn(0f, maxY)
            }
            tray.visibility = View.VISIBLE
        }
    }

    private fun paletteTray(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = paletteBg(20); elevation = dp(12).toFloat()
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        fun close() { (box.parent as? android.view.ViewGroup)?.removeView(box); trayView = null }
        // The tools, four to a row, each with its name.
        val tools = listOf(0 to "Straight", 1 to "Free", 2 to "Marker", 9 to "Connect", 8 to "90°", 3 to "Circle", 4 to "Square", 6 to "Double",
            5 to "Eraser", 7 to "Clear", 10 to "Computer")
        var row: LinearLayout? = null
        for ((i, t) in tools.withIndex()) {
            if (i % 4 == 0) row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }.also { box.addView(it) }
            val (k, name) = t
            val on = if (k == 10) deck.open else k == currentTool()
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = if (on) roundBg(0x332D7FF9, 14, 0xFF2D7FF9.toInt()) else roundBg(0xFF1C2330.toInt(), 14)
                setPadding(0, dp(6), 0, dp(4))
                addView(toolIcon(k).apply { isClickable = false }, LinearLayout.LayoutParams(dp(26), dp(28)).apply { gravity = Gravity.CENTER })
                addView(TextView(this@StudyBookReaderActivity).apply {
                    text = name; textSize = 10f; gravity = Gravity.CENTER; setTextColor(if (on) 0xFF4DA3FF.toInt() else 0xFF8A96A8.toInt())
                })
                setOnClickListener {
                    if (k == 7) {
                        MaterialAlertDialogBuilder(this@StudyBookReaderActivity).setMessage("Take all the ink off this page?")
                            .setPositiveButton(R.string.delete) { _, _ -> sketch?.clearAll() }
                            .setNegativeButton(R.string.cancel, null).show()
                        return@setOnClickListener
                    }
                    if (k == 10) { curSheet?.let { deck.toggle(it, 2) }; close(); return@setOnClickListener }
                    if (k == 9) Toast.makeText(this@StudyBookReaderActivity, "Tap each point · tap the last one again to finish", Toast.LENGTH_SHORT).show()
                    if (k == 8 || k == 9) marker = false
                    eraserTool = k == 5; doubleTool = k == 6; shapeTool = when (k) { 3 -> 1; 4 -> 2; 8 -> 3; 9 -> 4; else -> 0 }
                    when (k) { 0 -> { marker = false; freePen = false }; 1 -> { marker = false; freePen = true }; 2 -> marker = true; 6 -> marker = false }
                    close(); refreshPalette()
                }
            }
            row!!.addView(tile, LinearLayout.LayoutParams(0, dp(58), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        }
        // The last row is not full: its tiles keep the size of the others.
        repeat((4 - tools.size % 4) % 4) { row?.addView(View(this), LinearLayout.LayoutParams(0, dp(58), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }) }
        fun dots(label: String?, now: Int, set: (Int) -> Unit, same: (() -> Unit)? = null) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(3), dp(10), dp(3), 0) }
            if (label != null) r.addView(TextView(this).apply { text = label; textSize = 11f; setTextColor(0xFF8A96A8.toInt()) }, LinearLayout.LayoutParams(dp(46), -2))
            // Each colour a true circle in the middle of its share of the row; the whole share is the button.
            for (c in trayInks) r.addView(android.widget.FrameLayout(this).apply {
                addView(View(this@StudyBookReaderActivity).apply { background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(c)
                    if (c == now) setStroke(dp(3), 0xFF4DA3FF.toInt()) else setStroke(dp(1), 0x33FFFFFF)
                } }, android.widget.FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
                setOnClickListener { set(c); close(); refreshPalette() }
            }, LinearLayout.LayoutParams(0, dp(34), 1f))
            if (same != null) r.addView(TextView(this).apply {
                text = "Same"; textSize = 11f; setTextColor(if (now == 0) 0xFF4DA3FF.toInt() else 0xFF8A96A8.toInt())
                setOnClickListener { same(); close(); refreshPalette() }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
            box.addView(r)
        }
        dots(if (doubleTool) "Line 1" else null, ink, { ink = it })
        if (doubleTool) dots("Line 2", ink2, { ink2 = it }, { ink2 = 0 })
        // The sizes, as dots of the size they draw.
        val nibs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(3), dp(10), dp(3), 0) }
        for (w in trayNibs) nibs.addView(android.widget.FrameLayout(this).apply {
            background = if (nib == w) roundBg(0x332D7FF9, 10, 0xFF2D7FF9.toInt()) else roundBg(0xFF1C2330.toInt(), 10)
            addView(View(this@StudyBookReaderActivity).apply {
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0xFFE8EDF5.toInt()) }
            }, android.widget.FrameLayout.LayoutParams(dp((w * 1.9f + 3).toInt()), dp((w * 1.9f + 3).toInt()), Gravity.CENTER))
            setOnClickListener { nib = w; close(); refreshPalette() }
        }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        box.addView(nibs)
        // The switches.
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(3), dp(10), dp(3), 0) }
        fun chip(t: String, on: Boolean, go: () -> Unit) = chips.addView(TextView(this).apply {
            text = t; textSize = 12f; setTextColor(if (on) 0xFF4DA3FF.toInt() else 0xFF8A96A8.toInt())
            background = roundBg(if (on) 0x264DA3FF else 0xFF1C2330.toInt(), 99); setPadding(dp(11), dp(7), dp(11), dp(7))
            setOnClickListener { go() }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        chip("✒ Stylus only", penOnly) {
            penOnly = !penOnly; prefs.edit().putBoolean("sb_pen_only", penOnly).apply()
            Toast.makeText(this, if (penOnly) "✏ Pen only — your finger scrolls the page" else "✍ Pen and finger both draw", Toast.LENGTH_SHORT).show()
            close(); refreshPalette()
        }
        val vert = prefs.getBoolean("sb_pal_vert", false)
        chip(if (vert) "⇆ Along the bottom" else "⇅ Along the side", false) { prefs.edit().putBoolean("sb_pal_vert", !vert).apply(); close(); refreshPalette() }
        box.addView(chips)
        return box
    }

    /**
     * The palette's small switches, drawn as clean line icons: the palette laid along or stood up
     * (a small bar turning a quarter round), and pen-only (a stylus; filled blue while it is on).
     */
    private inner class BarIcon(val kind: Int) : View(this@StudyBookReaderActivity) {
        var on = false
        private val pp = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val u = dp(1).toFloat()
            val ink = 0xFF3A3A3C.toInt()
            when (kind) {
                ICON_LAY, ICON_STAND -> {
                    // The bar it will become, with its pens as three dots, and a quarter-turn arrow round it.
                    val long = 18 * u; val short = 7 * u
                    val hw = if (kind == ICON_LAY) long / 2 else short / 2
                    val hh = if (kind == ICON_LAY) short / 2 else long / 2
                    pp.style = Paint.Style.FILL; pp.color = 0x1F000000
                    c.drawRoundRect(cx - hw, cy - hh, cx + hw, cy + hh, short / 2, short / 2, pp)
                    pp.style = Paint.Style.STROKE; pp.strokeWidth = 1.6f * u; pp.color = ink
                    c.drawRoundRect(cx - hw, cy - hh, cx + hw, cy + hh, short / 2, short / 2, pp)
                    pp.style = Paint.Style.FILL
                    for (k in -1..1) {
                        if (kind == ICON_LAY) c.drawCircle(cx + k * 5 * u, cy, 1.3f * u, pp) else c.drawCircle(cx, cy + k * 5 * u, 1.3f * u, pp)
                    }
                    pp.style = Paint.Style.STROKE; pp.strokeWidth = 1.5f * u; pp.color = 0xFF2D7FF9.toInt()
                    val rr = 13 * u
                    val arc = android.graphics.RectF(cx - rr, cy - rr, cx + rr, cy + rr)
                    c.drawArc(arc, -70f, 50f, false, pp)
                    // The arrowhead at the end of the turn.
                    val a = Math.toRadians(-20.0)
                    val ex = cx + rr * Math.cos(a).toFloat(); val ey = cy + rr * Math.sin(a).toFloat()
                    c.drawLine(ex, ey, ex - 3.5f * u, ey - 2.5f * u, pp)
                    c.drawLine(ex, ey, ex + 1f * u, ey - 4f * u, pp)
                }
                ICON_PEN_ONLY -> {
                    if (on) { pp.style = Paint.Style.FILL; pp.color = 0xFF2D7FF9.toInt(); c.drawCircle(cx, cy, 15 * u, pp) }
                    val col = if (on) 0xFFFFFFFF.toInt() else ink
                    // A stylus lying at an angle: its barrel, and its point.
                    c.save(); c.rotate(-45f, cx, cy)
                    pp.style = Paint.Style.STROKE; pp.strokeWidth = 1.6f * u; pp.color = col
                    c.drawRoundRect(cx - 9 * u, cy - 2.6f * u, cx + 5 * u, cy + 2.6f * u, 1.5f * u, 1.5f * u, pp)
                    val tip = Path().apply { moveTo(cx + 5 * u, cy - 2.6f * u); lineTo(cx + 10 * u, cy); lineTo(cx + 5 * u, cy + 2.6f * u) }
                    c.drawPath(tip, pp)
                    c.restore()
                    if (!on) {
                        // A small fingertip beside it: the finger draws too.
                        pp.style = Paint.Style.STROKE; pp.strokeWidth = 1.4f * u; pp.color = ink
                        c.drawArc(android.graphics.RectF(cx + 3 * u, cy + 4 * u, cx + 11 * u, cy + 13 * u), 180f, 180f, false, pp)
                        c.drawLine(cx + 3 * u, cy + 8.5f * u, cx + 3 * u, cy + 14 * u, pp)
                        c.drawLine(cx + 11 * u, cy + 8.5f * u, cx + 11 * u, cy + 14 * u, pp)
                    }
                }
            }
        }
    }

    /** A pen drawn as it stands in the palette: 0 the straight pen (a ruler on it), 1 the pen, 2 the highlighter. */
    private inner class PenIcon(val kind: Int) : View(this@StudyBookReaderActivity) {
        var on = false
        var tint = 0xFF000000.toInt()
        /** Lying on its side, pointing into the page, for the palette stood up the side. */
        var sideways = false
        private val pp = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            if (sideways) { c.save(); c.translate(0f, height.toFloat()); c.rotate(-90f) }
            val w = (if (sideways) height else width).toFloat(); val h = (if (sideways) width else height).toFloat(); val cx = w / 2
            val bw = w * 0.62f
            val top = h * 0.40f + if (on) 0f else h * 0.16f
            val tipH = if (kind == 2) h * 0.20f else h * 0.28f
            val r = dp(3).toFloat()
            // The body, white with a soft edge, running down out of the bar.
            pp.style = Paint.Style.FILL; pp.color = 0xFFFFFFFF.toInt()
            c.drawRoundRect(cx - bw / 2, top, cx + bw / 2, h + r * 2, r, r, pp)
            pp.style = Paint.Style.STROKE; pp.strokeWidth = dp(1).toFloat(); pp.color = 0x33000000
            c.drawRoundRect(cx - bw / 2, top, cx + bw / 2, h + r * 2, r, r, pp)
            // The tip.
            val tip = Path()
            if (kind == 2) { // a chisel
                tip.moveTo(cx - bw / 2, top); tip.lineTo(cx - bw * 0.32f, top - tipH * 0.6f)
                tip.lineTo(cx + bw * 0.32f, top - tipH); tip.lineTo(cx + bw / 2, top); tip.close()
                pp.style = Paint.Style.FILL; pp.color = (tint and 0x00FFFFFF) or 0xDD000000.toInt(); c.drawPath(tip, pp)
            } else {
                tip.moveTo(cx - bw / 2, top); tip.lineTo(cx, top - tipH); tip.lineTo(cx + bw / 2, top); tip.close()
                pp.style = Paint.Style.FILL; pp.color = if (kind == 1) 0xFFE8D9BC.toInt() else 0xFFD9DCE1.toInt(); c.drawPath(tip, pp)
                // The coloured point.
                val pt = Path(); val f = 0.38f
                pt.moveTo(cx - bw / 2 * f, top - tipH * (1 - f)); pt.lineTo(cx, top - tipH); pt.lineTo(cx + bw / 2 * f, top - tipH * (1 - f)); pt.close()
                pp.color = tint; c.drawPath(pt, pp)
            }
            pp.style = Paint.Style.STROKE; pp.color = 0x33000000; c.drawPath(tip, pp)
            // A band of the colour round the body.
            pp.style = Paint.Style.FILL; pp.color = tint
            c.drawRect(cx - bw / 2, top + h * 0.10f, cx + bw / 2, top + h * 0.15f, pp)
            // The straight pen carries a ruler's marks.
            if (kind == 0) {
                pp.color = 0xFF8E8E93.toInt(); pp.strokeWidth = dp(1).toFloat()
                var y = top + h * 0.22f
                var i = 0
                while (y < h) { c.drawLine(cx - bw / 2, y, cx - bw / 2 + if (i % 2 == 0) bw * 0.45f else bw * 0.25f, y, pp); y += h * 0.06f; i++ }
            }
            if (sideways) c.restore()
        }
    }

    // ---- the contents ----

    /** Every page by subject, the way a book's contents are set out. */
    private fun contents() {
        save()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(EfbUi.BG) }
        val dlg = MaterialAlertDialogBuilder(this).setView(ScrollView(this).apply { addView(box) }).create()
        box.addView(EfbUi.text(this, "CONTENTS  ·  ${pages.length()} pages", 12f, 0xFF8E9BA8.toInt(), bold = true)
            .apply { letterSpacing = 0.1f; setPadding(dp(16), dp(16), dp(16), dp(10)) })
        // The chapters in the order the book is in, so the contents read the way the pages do.
        val byChapter = LinkedHashMap<String, MutableList<Int>>()
        for (i in visible()) {
            val p = pages.optJSONObject(i) ?: continue
            byChapter.getOrPut(chapterOf(p)) { ArrayList() }.add(i)
        }
        for ((topic, list) in byChapter) {
            box.addView(EfbUi.text(this, "$topic   ·   ${list.size}", 12.5f, 0xFFFFD60A.toInt(), bold = true)
                .apply { setBackgroundColor(0xFF1A222B.toInt()); setPadding(dp(16), dp(8), dp(16), dp(8)) })
            for (i in list) {
                val p = pages.optJSONObject(i) ?: continue
                val mark = if ((p.optJSONArray("ink")?.length() ?: 0) > 0) "  ✎" else ""
                val figure = if (p.optString("img").let { it.isNotEmpty() && it != "null" } ||
                    (p.optJSONArray("imgs")?.length() ?: 0) > 0) "  🖼" else ""
                val sub = p.optString("sub").let { s2 -> RE_SUB_NO.find(s2)?.let { "§${it.groupValues[1]}  " } ?: "" }
                val kind = if (p.optString("kind") == "qa") "❓ " else "📖 "
                box.addView(EfbUi.text(this, "${i + 1}.  $kind$sub${InlineArt.plain(p.optString("q"), p.optJSONArray("inl")).replace(Regex("\\s+"), " ").take(60)}$mark$figure",
                    13.5f, if (i == at) 0xFFFFFFFF.toInt() else 0xFFC2CBD6.toInt(), bold = i == at).apply {
                    setPadding(dp(20), dp(10), dp(16), dp(10))
                    setOnClickListener { dlg.dismiss(); go(i) }
                })
            }
        }
        dlg.show()
    }

    // ---- editing, ordering, removing ----

    private fun more() {
        save()
        val items = ArrayList<Pair<String, () -> Unit>>()
        val auto = prefs.getBoolean(KEY_AUTO, true)
        items.add((if (auto) "✓  Automatic order — unit, subunit, question" else "    Automatic order — unit, subunit, question") to {
            prefs.edit().putBoolean(KEY_AUTO, !auto).apply()
            if (!auto) { autoSort(); save(); paint(); Toast.makeText(this, "The book has put itself in order", Toast.LENGTH_SHORT).show() }
            else Toast.makeText(this, "Order is yours now — move pages as you like", Toast.LENGTH_SHORT).show()
        })
        items.add("↑  Move this page earlier" to { move(-1) })
        items.add("↓  Move this page later" to { move(1) })
        items.add("🏷  Change the subject" to { retopic() })
        items.add("⭐  My saved cards" to { SketchCards.showSaved(this) })
        items.add("✏  Titles: rename the subject or the heading" to { titles() })
        Maneuvers.byId(StudyBookActivity.maneuverFor(page().optString("t")))?.let { m ->
            items.add("▶  ${m.title}" to { ManeuversActivity.open(this, m.id) })
        }
        items.add("🧮  Flight computer" to { curSheet?.let { deck.toggle(it, 2) } })
        items.add("📚  Library" to { startActivity(Intent(this, LibraryActivity::class.java)) })
        items.add("✕  Take this page out of the book" to {
            MaterialAlertDialogBuilder(this).setMessage("Take page ${at + 1} out of the book?")
                .setPositiveButton(R.string.delete) { _, _ ->
                    // Taken out on purpose: the laptop's copy is taken out too at the next sync.
                    val gone = StudyBookSync.idOf(page())
                    pages.remove(at)
                    prefs.edit().putString(KEY, pages.toString())
                        .putStringSet("sb_deleted", (prefs.getStringSet("sb_deleted", emptySet())!! + gone)).apply()
                    if (pages.length() == 0) finish() else go(at.coerceAtMost(pages.length() - 1))
                }
                .setNegativeButton(R.string.cancel, null).show()
        })
        MaterialAlertDialogBuilder(this).setTitle("Page ${at + 1}")
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setNegativeButton(R.string.cancel, null).show()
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

    // ---- the ink ----

    /**
     * The ink on a page. Strokes are kept as fractions of the page's width, so a page drawn on one
     * screen comes back the same shape on another. While the pen is away the layer takes no touch
     * at all, and the page scrolls and reads as if it were not there.
     */
    /** One stroke of ink: colour, width, points; [twin] set, a double line whose second line has that colour. */
    private data class Ink(val first: Int, val second: Float, val third: ArrayList<Float>, val twin: Int = 0,
        /** 1: points joined by straight lines, each point shown; 2: two lines at a right angle. */
        val kind: Int = 0)

    inner class SketchView(ctx: Context) : View(ctx) {
        /** The eraser tool in use; the double line, and its second line's colour (0 the same as the first). */
        var erasing = false
        var double = false
        var colour2 = 0
        var live = false
        var colour = ink
        var nibDp = nib
        /** The highlighter: a wide see-through band with round ends, drawn under the pen's ink. */
        var marker = false
        private val hold = android.os.Handler(android.os.Looper.getMainLooper())
        private var downX = 0f; private var downY = 0f
        /**
         * The pen draws straight lines (its usual way) or freehand; the highlighter always straight.
         * A straight line or a highlight pressed and held is taken hold of: dragged to move it, its
         * end pulled to make it longer or shorter. A tap anywhere else lets it go.
         */
        var freePen = false
        /** 1 a circle, 2 a square: dragged out from where the pen came down to where it is. */
        var shape = 0
            set(v) { if (v != field && chain != null) { endChain(); commit() }; field = v }
        /** Only a pen (or its eraser end) draws; a finger goes through to the page and scrolls it. */
        var penOnly = false
        private var sx0 = 0f; private var sy0 = 0f
        /** Highlights laid over the page as light is: the colour shows on the dark page, and the words stay white. */
        private val glow = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SCREEN)
        private var free = false
        private var moved = false
        /** This touch only put a held stroke down or closed the tray: a tap for that leaves no dot. */
        private var letGo = false
        /** The right angle being drawn goes up or down first. The first of the points to be joined is under the finger. */
        private var upright = false
        private var firstPoint = false
        /** True while the finger is moving a stroke that was taken hold of, not drawing. */
        private var handling = false
        private var candidate = -1
        private val takeHold = Runnable {
            val cur = current ?: return@Runnable
            if (moved || candidate !in strokes.indices) return@Runnable
            strokes.removeAll { it.third === cur }
            current = null; chain = null
            picked = strokes.indexOfFirst { it.third === candidateStroke } 
            handling = picked >= 0; grab = -1
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            invalidate()
        }
        private var candidateStroke: ArrayList<Float>? = null
        /** Kept for the tray: true when a stroke is held. */
        var picking = false
        var picked = -1
        private var lastX = 0f; private var lastY = 0f
        private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF64D2FF.toInt(); style = Paint.Style.STROKE; strokeWidth = 5f }
        private val pickBox = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = 0xFF64D2FF.toInt(); strokeWidth = 2f
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(12f, 8f), 0f)
        }

        /** Thicker or thinner: the picked stroke, by a step. True when there was one to change. */
        fun resizePicked(by: Float): Boolean {
            val st = strokes.getOrNull(picked) ?: return false
            strokes[picked] = st.copy(second = (st.second * by).coerceIn(1f, 60f))
            commit(); invalidate(); return true
        }

        fun deletePicked(): Boolean {
            if (picked !in strokes.indices) return false
            strokes.removeAt(picked); picked = -1; commit(); invalidate(); return true
        }

        private fun nearest(x: Float, y: Float, r: Float): Int {
            var best = -1; var bd = r.toDouble()
            for ((i, st) in strokes.withIndex()) {
                val pts = st.third
                var k = 0
                while (k + 3 < pts.size) {
                    // Distance to each piece of the stroke, not only its points: a straight line has two.
                    val ax = pts[k]; val ay = pts[k + 1]; val bx = pts[k + 2]; val by = pts[k + 3]
                    val dx = bx - ax; val dy = by - ay
                    val len2 = dx * dx + dy * dy
                    val u = if (len2 <= 0f) 0f else (((x - ax) * dx + (y - ay) * dy) / len2).coerceIn(0f, 1f)
                    val dd = Math.hypot((ax + u * dx - x).toDouble(), (ay + u * dy - y).toDouble())
                    if (dd < bd) { bd = dd; best = i }
                    k += 2
                }
            }
            return best
        }
        private val strokes = ArrayList<Ink>()
        private var current: ArrayList<Float>? = null
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        fun load(a: JSONArray?) {
            strokes.clear()
            if (a == null) return
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val pts = ArrayList<Float>()
                o.optJSONArray("p")?.let { for (k in 0 until it.length()) pts.add(it.optDouble(k).toFloat()) }
                if (pts.size >= 4) strokes.add(Ink(o.optInt("c"), o.optDouble("w", 3.5).toFloat(), pts, o.optInt("d2", 0), o.optInt("k", 0)))
            }
        }

        fun commit() {
            val a = JSONArray()
            for (st in strokes) {
                val o = JSONObject().put("c", st.first).put("w", st.second.toDouble())
                    .put("p", JSONArray().apply { for (v in st.third) put(v.toDouble()) })
                if (st.twin != 0) o.put("d2", st.twin)
                if (st.kind != 0) o.put("k", st.kind)
                a.put(o)
            }
            if (a.length() > 0) page().put("ink", a) else page().remove("ink")
        }

        /** The points being joined, while the last one is still open to another. */
        private var chain: ArrayList<Float>? = null
        private fun lone(p: List<Float>) = p.size == 4 && p[0] == p[2] && p[1] == p[3]
        /** The points are done with: one that was joined to nothing is taken away. */
        private fun endChain() { chain?.let { ch -> if (lone(ch)) strokes.removeAll { it.third === ch } }; chain = null }

        fun undo() {
            // While points are being joined, one point back.
            chain?.let { ch ->
                picked = -1
                if (lone(ch)) { endChain() } else if (ch.size > 4) { ch.removeAt(ch.size - 1); ch.removeAt(ch.size - 1) } else { ch[2] = ch[0]; ch[3] = ch[1] }
                commit(); invalidate(); return
            }
            if (strokes.isNotEmpty()) { strokes.removeAt(strokes.size - 1); commit(); invalidate() }
        }
        fun clearAll() { chain = null; strokes.clear(); commit(); invalidate() }

        // The pen's hover goes on to the words beneath, for translating them.
        override fun onHoverEvent(e: MotionEvent) = false

        override fun onTouchEvent(e: MotionEvent): Boolean {
            // The pen turned over rubs out even when Draw is not open.
            if (!live && !(Stylus.turnedOver(e) && strokes.isNotEmpty())) return false
            if (penOnly && e.actionMasked == MotionEvent.ACTION_DOWN && e.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS &&
                e.getToolType(0) != MotionEvent.TOOL_TYPE_ERASER) return false
            val w = pxWidth().toFloat()
            val x = e.x / w; val y = (e.y + off) / w
            // The pen's side button rubs out what it passes over.
            if (Stylus.erasing(e) || erasing) {
                if (current != null) { strokes.removeAll { it.third === current }; current = null }
                endChain()
                hold.removeCallbacks(takeHold)
                picked = -1
                val r = 16 * resources.displayMetrics.density / w
                val before = strokes.size
                // Anywhere along a stroke, not only at its points: a straight line has only two.
                Stylus.along(e) { ex, ey ->
                    strokes.removeAll { st ->
                        val reach = r + (if (st.twin != 0) st.second * resources.displayMetrics.density * 1.2f / w else 0f)
                        Stylus.away(st.third, ex / w, (ey + off) / w) < reach
                    }
                }
                if (strokes.size != before) commit()
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            val d = resources.displayMetrics.density
            val r = 24 * d / w
            // Two fingers resting on the page are not a pen's dot.
            if (e.pointerCount > 1) letGo = true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Writing begins: the open tray gets out of the way.
                    letGo = trayView?.parent != null || picked in strokes.indices
                    trayView?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; trayView = null
                    parent?.requestDisallowInterceptTouchEvent(true)
                    handling = false; grab = -1
                    lastX = x; lastY = y
                    // A stroke already held: its end (or corner) resizes it, the stroke itself moves it.
                    strokes.getOrNull(picked)?.let { st ->
                        val pts = st.third
                        // A dot has no ends to pull: it is only moved.
                        if (InkDot.has(FloatArray(pts.size) { pts[it] * w }, InkDot.tremble(st.second * d))) {}
                        // Joined points and right angles are held by any of their points.
                        else if (st.kind != 0) (0 until pts.size / 2).minByOrNull { Math.hypot((pts[2 * it] - x).toDouble(), (pts[2 * it + 1] - y).toDouble()) }
                            ?.let { k -> if (Math.hypot((pts[2 * k] - x).toDouble(), (pts[2 * k + 1] - y).toDouble()) < r) grab = 100 + k }
                        else if (pts.size == 4) {
                            if (Math.hypot((pts[0] - x).toDouble(), (pts[1] - y).toDouble()) < r) grab = 0
                            else if (Math.hypot((pts[2] - x).toDouble(), (pts[3] - y).toDouble()) < r) grab = 2
                        } else {
                            val bb = bounds(pts)
                            // Any of the four corners, as drawn just outside the shape.
                            val pad = (st.second * d / 2 + 8 * d) / w
                            val corners = listOf(9 to (bb[2] + pad to bb[3] + pad), 10 to (bb[0] - pad to bb[3] + pad),
                                11 to (bb[2] + pad to bb[1] - pad), 12 to (bb[0] - pad to bb[1] - pad))
                            corners.minByOrNull { (_, p) -> Math.hypot((p.first - x).toDouble(), (p.second - y).toDouble()) }?.let { (g, p) ->
                                if (Math.hypot((p.first - x).toDouble(), (p.second - y).toDouble()) < r * 1.5f) grab = g
                            }
                        }
                        if (grab >= 0 || nearest(x, y, 20 * d / w) == picked) handling = true
                    }
                    if (handling) { invalidate(); return true }
                    // A tap away from it lets it go, and the pen carries on as usual.
                    picked = -1
                    free = false; moved = false; sx0 = x; sy0 = y; downX = e.x; downY = e.y
                    if (shape == 4) {
                        // A tap that only put something down, or closed the tray, places no point.
                        if (letGo) { current = null; return true }
                        chain?.let { ch ->
                            if (Math.hypot((ch[ch.size - 2] - x).toDouble(), (ch[ch.size - 1] - y).toDouble()) < 20 * d / w) {
                                // The last point again: the line is finished.
                                endChain(); current = null; commit(); performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); invalidate(); return true
                            }
                            if (lone(ch)) { ch[2] = x; ch[3] = y } else { ch.add(x); ch.add(y) }
                            firstPoint = false; current = ch; invalidate(); return true
                        }
                    }
                    // Pressed and held on a straight line or a highlight: take hold of it.
                    candidate = -1; candidateStroke = null
                    val near = nearest(x, y, 18 * d / w)
                    strokes.getOrNull(near)?.let {
                        candidate = near; candidateStroke = it.third
                        hold.removeCallbacks(takeHold); hold.postDelayed(takeHold, 450)
                    }
                    current = ArrayList<Float>().apply { add(x); add(y); add(x); add(y) }
                    if (shape == 4) chain = current
                    firstPoint = shape == 4; upright = false
                    free = freePen && !marker && shape == 0 && !double; moved = false
                    sx0 = x; sy0 = y
                    // The highlighter keeps its colour see-through and its band wide.
                    val c = if (marker) (colour and 0x00FFFFFF) or 0x66000000 else colour
                    strokes.add(Ink(c, if (marker) maxOf(nibDp * 4f, 12f) else nibDp, current!!,
                        if (double && !marker && shape == 0) (if (colour2 != 0) colour2 else colour) else 0,
                        when (shape) { 4 -> 1; 3 -> 2; else -> 0 }))
                    downX = e.x; downY = e.y
                }
                MotionEvent.ACTION_MOVE -> {
                    if (handling) {
                        strokes.getOrNull(picked)?.let { st ->
                            val pts = st.third
                            when (grab) {
                                0, 2 -> {
                                    // Pulled longer or shorter, a level line stays level and an upright one upright.
                                    val ox = pts[2 - grab]; val oy = pts[3 - grab]
                                    var ex = x; var ey = y
                                    val ang = Math.toDegrees(Math.atan2(Math.abs((y - oy).toDouble()), Math.abs((x - ox).toDouble())))
                                    if (ang < 12) ey = oy else if (ang > 78) ex = ox
                                    pts[grab] = ex; pts[grab + 1] = ey
                                }
                                9, 10, 11, 12 -> {
                                    // A corner pulled, the opposite corner held still. A circle or a square
                                    // (a closed shape) stretches freely: wider, taller, an oval, an oblong.
                                    // Handwriting keeps its proportions.
                                    val bb = bounds(pts)
                                    val ax = if (grab == 9 || grab == 11) bb[0] else bb[2]
                                    val ay = if (grab == 9 || grab == 10) bb[1] else bb[3]
                                    val gx = if (grab == 9 || grab == 11) bb[2] else bb[0]
                                    val gy = if (grab == 9 || grab == 10) bb[3] else bb[1]
                                    val minW = 12 * d / w
                                    val ow = gx - ax; val oh = gy - ay
                                    var fx = if (Math.abs(ow) > 1e-5f) (x - ax) / ow else 1f
                                    var fy = if (Math.abs(oh) > 1e-5f) (y - ay) / oh else 1f
                                    fx = fx.coerceAtLeast(minW / Math.abs(ow).coerceAtLeast(1e-5f)).coerceAtMost(8f)
                                    fy = fy.coerceAtLeast(minW / Math.abs(oh).coerceAtLeast(1e-5f)).coerceAtMost(8f)
                                    val closed = pts.size >= 8 && Math.hypot((pts[0] - pts[pts.size - 2]).toDouble(), (pts[1] - pts[pts.size - 1]).toDouble()) < 1e-3
                                    if (!closed) { val f = maxOf(fx, fy); fx = f; fy = f }
                                    for (k in 0 until pts.size / 2) {
                                        pts[2 * k] = ax + (pts[2 * k] - ax) * fx
                                        pts[2 * k + 1] = ay + (pts[2 * k + 1] - ay) * fy
                                    }
                                }
                                in 100..Int.MAX_VALUE -> {
                                    val k = grab - 100
                                    if (st.kind == 2 && pts.size == 6) {
                                        // The angle stays a right one: the corner follows the ends, or takes them along.
                                        val along = pts[1] == pts[3]
                                        pts[2 * k] = x; pts[2 * k + 1] = y
                                        if (k == 1) { if (along) { pts[1] = y; pts[4] = x } else { pts[0] = x; pts[5] = y } }
                                        else if (along) { pts[2] = pts[4]; pts[3] = pts[1] } else { pts[2] = pts[0]; pts[3] = pts[5] }
                                    } else { pts[2 * k] = x; pts[2 * k + 1] = y }
                                }
                                else -> {
                                    val dx = x - lastX; val dy = y - lastY
                                    for (k in 0 until pts.size / 2) { pts[2 * k] += dx; pts[2 * k + 1] += dy }
                                }
                            }
                        }
                        lastX = x; lastY = y
                    } else current?.apply {
                        if (!moved && Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) > 8 * d) {
                            moved = true; hold.removeCallbacks(takeHold)
                        }
                        if (free) { add(x); add(y) }
                        else if (shape == 4) {
                            // The point goes with the finger until it lifts.
                            if (this.size == 4 && strokes.lastOrNull()?.third === this && firstPoint) { set(0, x); set(1, y) }
                            set(this.size - 2, x); set(this.size - 1, y)
                        } else if (shape == 3) {
                            // Along and then down, or down and then along: the way the finger sets off.
                            if (Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) < 24 * d) upright = Math.abs(e.y - downY) > Math.abs(e.x - downX)
                            clear(); add(sx0); add(sy0)
                            if (upright) { add(sx0); add(y) } else { add(x); add(sy0) }
                            add(x); add(y)
                        } else if (shape != 0) {
                            clear()
                            if (shape == 2) {
                                for ((px, py) in listOf(sx0 to sy0, x to sy0, x to y, sx0 to y, sx0 to sy0)) { add(px); add(py) }
                            } else {
                                val cx = (sx0 + x) / 2; val cy = (sy0 + y) / 2
                                val rx = Math.abs(x - sx0) / 2; val ry = Math.abs(y - sy0) / 2
                                for (k in 0..48) {
                                    val t = k * Math.PI * 2 / 48
                                    add(cx + (rx * Math.cos(t)).toFloat()); add(cy + (ry * Math.sin(t)).toFloat())
                                }
                            }
                        } else {
                            // Near level or near upright, it is laid exactly level or upright: a line
                            // under the words runs true along them, not a hair off.
                            var ex = x; var ey = y
                            val dx = x - get(0); val dy = y - get(1)
                            val ang = Math.toDegrees(Math.atan2(Math.abs(dy).toDouble(), Math.abs(dx).toDouble()))
                            if (ang < 12) ey = get(1) else if (ang > 78) ex = get(0)
                            set(size - 2, ex); set(size - 1, ey)
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    hold.removeCallbacks(takeHold)
                    current?.let { cur ->
                        // A tap of the writing pen is a dot, over an i or under a ب; of a line, a shape or the highlighter it is no stroke.
                        val bb = bounds(cur)
                        val dot = free && !letGo && e.actionMasked == MotionEvent.ACTION_UP
                        if (cur !== chain && !dot && Math.max(bb[2] - bb[0], bb[3] - bb[1]) * w < 4 * d) strokes.removeAll { it.third === cur }
                    }
                    current = null
                    free = false
                    handling = false
                    commit()
                }
            }
            invalidate()
            return true
        }

        var onPick: ((Boolean) -> Unit)? = null
        /** What the finger holds of the picked stroke: an end (0, 2), the corner (9), or the whole of it (-1). */
        private var grab = -1
        private var scaleFrom: FloatArray? = null

        /** left, top, right, bottom of a stroke, as fractions of the page width. */
        private fun bounds(pts: List<Float>): FloatArray {
            var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
            for (k in 0 until pts.size / 2) {
                l = minOf(l, pts[2 * k]); r = maxOf(r, pts[2 * k]); t = minOf(t, pts[2 * k + 1]); b = maxOf(b, pts[2 * k + 1])
            }
            return floatArrayOf(l, t, r, b)
        }

        private fun pxWidth() = if (getWidth() > 0) getWidth() else resources.displayMetrics.widthPixels

        /** How far the page is scrolled, in pixels: the ink moves up with the words. */
        var off = 0f
        /** The view under the words that the highlights are drawn in. */
        var under: View? = null

        override fun invalidate() { super.invalidate(); under?.invalidate() }

        /** The highlights (under the words) or the pen's ink (over them). */
        fun drawInk(c: Canvas, highlights: Boolean) {
            val w = pxWidth().toFloat()
            val d = resources.displayMetrics.density
            c.save(); c.translate(0f, -off)
            for (st in strokes) {
                val (col2, wid, pts) = st
                if (pts.size < 4) continue
                val isMark = (col2 ushr 24) < 0xFF
                if (isMark != highlights) continue
                // A highlight: the colour itself, strong enough to read as that colour on the dark page.
                brush.color = if (isMark) (col2 and 0x00FFFFFF) or (0xB3 shl 24) else col2
                brush.xfermode = if (isMark) glow else null
                brush.strokeWidth = wid * d
                if (st.twin != 0) {
                    // A double line: two straight lines side by side, the first above (or left of) the second.
                    val x1 = pts[0] * w; val y1 = pts[1] * w; val x2 = pts[pts.size - 2] * w; val y2 = pts[pts.size - 1] * w
                    val len = Math.hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()).toFloat().coerceAtLeast(1f)
                    var nx = -(y2 - y1) / len; var ny = (x2 - x1) / len
                    if (ny > 0 || (ny == 0f && nx > 0)) { nx = -nx; ny = -ny }
                    val g = wid * d * 1.1f + 1.5f * d
                    c.drawLine(x1 + nx * g, y1 + ny * g, x2 + nx * g, y2 + ny * g, brush)
                    brush.color = st.twin
                    c.drawLine(x1 - nx * g, y1 - ny * g, x2 - nx * g, y2 - ny * g, brush)
                    continue
                }
                path.reset()
                path.moveTo(pts[0] * w, pts[1] * w)
                var i = 2
                while (i + 1 < pts.size) { path.lineTo(pts[i] * w, pts[i + 1] * w); i += 2 }
                if (InkDot.has(FloatArray(pts.size) { pts[it] * w }, InkDot.tremble(wid * d))) {
                    InkDot.into(path, pts[0] * w, pts[1] * w); if (!isMark) brush.strokeWidth = wid * d * InkDot.FULL
                }
                c.drawPath(path, brush)
                // Joined points: each of them a ring on the line.
                if (st.kind == 1) for (k in 0 until pts.size / 2) {
                    val q = maxOf(4.5f * d, wid * d * 1.25f)
                    knot.color = col2; c.drawCircle(pts[2 * k] * w, pts[2 * k + 1] * w, q, knot)
                    knot.color = 0xFFFFFFFF.toInt(); c.drawCircle(pts[2 * k] * w, pts[2 * k + 1] * w, q * 0.5f, knot)
                }
            }
            c.restore()
        }
        private val knot = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(c: Canvas) {
            val w = pxWidth().toFloat()
            val d = resources.displayMetrics.density
            drawInk(c, highlights = true)
            drawInk(c, highlights = false)
            brush.xfermode = null
            c.save(); c.translate(0f, -off)
            strokes.getOrNull(picked)?.let { st ->
                val pts = st.third
                if (st.kind != 0) for (k in 0 until pts.size / 2) c.drawCircle(pts[2 * k] * w, pts[2 * k + 1] * w, 7 * d, handle)
                else if (pts.size == 4) {
                    // A line: a small ring on each end, to pull it longer or shorter, that hides no words.
                    c.drawCircle(pts[0] * w, pts[1] * w, 5 * d, handle); c.drawCircle(pts[2] * w, pts[3] * w, 5 * d, handle)
                } else {
                    val bb = bounds(pts)
                    val pad = st.second * d / 2 + 8 * d
                    c.drawRect(bb[0] * w - pad, bb[1] * w - pad, bb[2] * w + pad, bb[3] * w + pad, pickBox)
                    for ((hx, hy) in listOf(bb[2] * w + pad to bb[3] * w + pad, bb[0] * w - pad to bb[3] * w + pad,
                            bb[2] * w + pad to bb[1] * w - pad, bb[0] * w - pad to bb[1] * w - pad)) c.drawCircle(hx, hy, 5 * d, handle)
                }
            }
            c.restore()
        }
    }

    companion object {
        /** The way explanations are written now; ones kept from before are asked again. */
        const val AI_V = 3
        private const val ICON_LAY = 0
        private const val ICON_STAND = 1
        private const val ICON_PEN_ONLY = 2
        private const val KEY = "study_book_pages"
        private const val KEY_AT = "study_book_at"
        private const val KEY_AUTO = "study_book_auto"
        const val EXTRA_AT = "at"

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
