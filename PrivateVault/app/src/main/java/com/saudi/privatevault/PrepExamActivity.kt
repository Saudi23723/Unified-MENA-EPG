package com.saudi.privatevault

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A test out of the study book, a question to a page. In a real test nothing is told until the end and the clock
 * runs down; in practice each answer is told at once, with its reason. The pens' whole palette is written with over
 * the question, and a figure opens in the chart kit with every instrument; what is written stays with the question
 * for as long as the test lasts, and never touches the book. A test left in the middle goes on where it was.
 */
class PrepExamActivity : BaseActivity() {
    override val quickTools = false
    private fun dp(v: Int) = EfbUi.dp(this, v)

    private lateinit var root: LinearLayout
    private lateinit var stage: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var col: LinearLayout
    private lateinit var count: TextView
    private lateinit var clock: TextView
    private lateinit var flag: TextView
    private lateinit var back: TextView
    private lateinit var next: TextView
    private lateinit var fill: View
    private lateinit var fillRest: View

    private lateinit var book: PrepStore.Book
    private lateinit var run: JSONObject
    private var qs = listOf<PrepBank.Q?>()
    private var pos = 0
    /** An ended test being looked through: nothing is changed by it. */
    private var look = false
    private val real get() = !look && run.optString("kind") == "real"
    private val ans get() = PrepStoreObj("ans")
    private val flags get() = PrepStoreObj("flag")
    private fun PrepStoreObj(k: String) = run.optJSONObject(k) ?: JSONObject().also { run.put(k, it) }
    private var figureKeep: (() -> Unit)? = null
    private var ready = false
    private var shown = 0L
    private val hand = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = EfbUi.BAR; window.navigationBarColor = EfbUi.BAR
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply { isAppearanceLightStatusBars = EfbUi.light; isAppearanceLightNavigationBars = EfbUi.light }
        frame()
        val lookAt = intent.getLongExtra(EXTRA_LOOK, 0L)
        PrepStore.load(this) { bk ->
            if (isFinishing || isDestroyed) return@load
            book = bk
            if (lookAt > 0) {
                val e = PrepStore.exams(this).firstOrNull { it.optLong("at") == lookAt } ?: run { finish(); return@load }
                look = true; val only = intent.getBooleanExtra(EXTRA_MISSED, false)
                val list = e.optJSONArray("qs") ?: JSONArray(); val a = JSONObject(); val keys = JSONArray()
                for (i in 0 until list.length()) { val o = list.getJSONObject(i); if (only && o.optBoolean("ok")) continue; a.put("${keys.length()}", o.optString("a")); keys.put(o.optString("k")) }
                run = JSONObject().put("kind", "look").put("title", e.optString("title")).put("keys", keys).put("ans", a).put("pos", intent.getIntExtra(EXTRA_POS, 0))
            } else run = PrepStore.running(this) ?: run { finish(); return@load }
            val keys = run.optJSONArray("keys") ?: JSONArray()
            qs = (0 until keys.length()).map { book.byKey[keys.optString(it)] }
            if (qs.none { it != null }) { if (!look) PrepStore.drop(this); finish(); return@load }
            pos = run.optInt("pos").coerceIn(0, qs.size - 1); ready = true
            shown = System.currentTimeMillis()
            paint(); tick()
        }
    }

    // ---------------------------------------------------------------- the frame

    private fun tool(label: String, what: String, go: () -> Unit) = TextView(this).apply {
        text = label; textSize = 18f; gravity = Gravity.CENTER; setTextColor(EfbUi.TEXT); contentDescription = what
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(EfbUi.BAND) }
        setOnClickListener { go() }
    }

    private fun frame() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(EfbUi.BAR); layoutDirection = View.LAYOUT_DIRECTION_LTR }
        val bar = PrepUi.line(this).apply { setPadding(dp(12), dp(8), dp(12), dp(8)) }
        val at = LinearLayout.LayoutParams(dp(44), dp(44))
        bar.addView(tool("✕", "Close") { leave() }, at)
        val mid = PrepUi.rows(this)
        count = EfbUi.text(this, "", 16.5f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        clock = EfbUi.text(this, "", 13f, EfbUi.DIM).apply { maxLines = 1 }
        mid.addView(count); mid.addView(clock)
        bar.addView(mid, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12); marginEnd = dp(8) })
        flag = tool("⚑", "Mark for review") { if (ready && !look) { if (flags.has("$pos")) flags.remove("$pos") else flags.put("$pos", 1); marked(); PrepStore.save(this) } }
        bar.addView(flag, LinearLayout.LayoutParams(at))
        bar.addView(tool("▦", "All questions") { if (ready) all() }, LinearLayout.LayoutParams(at).apply { marginStart = dp(8) })
        bar.addView(tool("✎", "Pens and instruments") { if (ready) pens() }.apply { setTextColor(0xFFFFFFFF.toInt()); background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(EfbUi.ACCENT) } },
            LinearLayout.LayoutParams(at).apply { marginStart = dp(8) })
        root.addView(bar)
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(EfbUi.BAND) }
        fill = View(this).apply { setBackgroundColor(EfbUi.ACCENT) }; fillRest = View(this)
        strip.addView(fill, LinearLayout.LayoutParams(0, -1, 0f)); strip.addView(fillRest, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(strip, LinearLayout.LayoutParams(-1, dp(4)))
        stage = FrameLayout(this).apply { setBackgroundColor(EfbUi.BG) }
        col = PrepUi.rows(this)
        scroll = ScrollView(this).apply { isFillViewport = true; addView(col); setOnScrollChangeListener { _, _, y, _, _ -> InkSheet.sheetIn(stage)?.translationY = -y.toFloat() } }
        stage.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        // What is written lies on the page: as tall as it, and moving with it.
        col.addOnLayoutChangeListener { _, _, t, _, bt, _, t0, _, b0 -> if (bt - t != b0 - t0) stage.post { sizeInk() } }
        // Turned: the writing is laid again once the page has its new width.
        stage.addOnLayoutChangeListener { _, l, _, r, _, l0, _, r0, _ -> if (r0 > l0 && r - l != r0 - l0) stage.post { if (ready) showInk() } }
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        val foot = PrepUi.line(this).apply { setPadding(dp(12), dp(9), dp(12), dp(9)) }
        back = PrepUi.button(this, "‹  Back", EfbUi.ACCENT, false) { go(pos - 1) }
        next = PrepUi.button(this, "Next  ›") { if (pos == qs.size - 1) { if (look) finish() else end() } else go(pos + 1) }
        foot.addView(back, LinearLayout.LayoutParams(0, -2, 1f)); foot.addView(next, LinearLayout.LayoutParams(0, -2, 2f).apply { marginStart = dp(10) })
        root.addView(foot)
        setContentView(root)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, ins ->
            val bars = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); ins
        }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) { override fun handleOnBackPressed() {
            if (InkSheet.barShown(stage)) InkSheet.showBar(stage, false) else leave() } })
    }

    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        super.onConfigurationChanged(c)
        if (ready) { keepInk(); root.post { if (!isFinishing) paint() } }
    }

    // ---------------------------------------------------------------- the pens

    private fun pens() { InkSheet.toggle(this, stage); stage.post { sizeInk() } }

    private fun sizeInk() {
        val s = InkSheet.sheetIn(stage) ?: return
        val h = maxOf(stage.height, col.height)
        if (s.layoutParams.height != h) { s.layoutParams.height = h; s.requestLayout() }
        s.translationY = -scroll.scrollY.toFloat()
    }

    /** The words fall differently on an upright page and a wide one, so each has its own writing, and turning back brings it back. */
    private fun leaf(w: Int) = "$pos" + if (w >= dp(840)) "w" else ""

    /** The writing kept with its question, measured against the width of the page so that a turned tablet finds it again. */
    private fun keepInk() {
        if (!ready || look) return
        val s = InkSheet.sheetIn(stage) ?: return
        if (s.width == 0) return
        val o = s.exportMarks(Matrix().apply { setScale(1000f / s.width, 1000f / s.width) })
        val all = PrepStoreObj("ink")
        if ((o.optJSONArray("m")?.length() ?: 0) > 0) all.put(leaf(s.width), o) else all.remove(leaf(s.width))
    }

    private fun showInk() {
        val o = if (look) null else run.optJSONObject("ink")?.optJSONObject(leaf(stage.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels))
        if (InkSheet.sheetIn(stage) == null) { if (o == null) return; InkSheet.toggle(this, stage); InkSheet.showBar(stage, false) }
        // At once where the page has its width, so that a quick second step never takes one question's writing for the next one's.
        fun put() { val w = stage.width; if (w > 0) InkSheet.sheetIn(stage)?.importMarks(o, Matrix().apply { setScale(w / 1000f, w / 1000f) }) }
        if (stage.width > 0) put() else stage.post { put() }
        stage.post { sizeInk() }
    }

    private fun figure(name: String) {
        val f = File(File(filesDir, "studybook"), name); val at = "$pos"
        val all = PrepStoreObj("kink"); val mine = all.optJSONObject(at) ?: JSONObject()
        figureKeep = FigureKit.open(this, f, mine.optJSONObject(name), { figureKeep = null }) { o ->
            if (FigureKit.written(o)) mine.put(name, o) else mine.remove(name)
            if (mine.length() > 0) all.put(at, mine) else all.remove(at)
            if (!look) PrepStore.save(this)
        }
    }

    // ---------------------------------------------------------------- the question

    private fun go(to: Int) { if (!ready || to !in qs.indices) return; keepInk(); pos = to; run.put("pos", pos); if (!look) PrepStore.save(this); paint(); scroll.scrollTo(0, 0) }

    private fun told(i: Int) = look || (!real && ans.optString("$i").isNotEmpty())

    private fun marked() {
        val on = flags.has("$pos"); flag.visibility = if (look) View.GONE else View.VISIBLE
        flag.setTextColor(if (on) 0xFFFFFFFF.toInt() else EfbUi.TEXT); (flag.background as GradientDrawable).setColor(if (on) 0xFFFF9F0A.toInt() else EfbUi.BAND)
    }

    private fun paint() {
        val q = qs[pos]
        count.text = "Question ${pos + 1} of ${qs.size}"
        val done = qs.indices.count { ans.optString("$it").isNotEmpty() }.toFloat() / qs.size
        val f = if (look) (pos + 1f) / qs.size else done
        fill.layoutParams = LinearLayout.LayoutParams(0, -1, f); fillRest.layoutParams = LinearLayout.LayoutParams(0, -1, 1 - f)
        marked(); time()
        back.alpha = if (pos == 0) 0.35f else 1f
        next.text = if (pos == qs.size - 1) (if (look) "Done" else "Finish") else "Next  ›"
        col.removeAllViews()
        val wide = resources.configuration.screenWidthDp >= 840
        val side = if (wide) dp(28) else dp(16)
        col.setPadding(side, dp(16), side, dp(120))
        if (q == null) { col.addView(EfbUi.text(this, "This question is no longer in the study book.", 16f, EfbUi.DIM)); showInk(); return }
        val figs = q.figures.map { File(File(filesDir, "studybook"), it) }.filter { it.exists() }
        var into = col
        if (wide && figs.isNotEmpty()) {
            // The figure beside the question, both in sight.
            val two = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            into = PrepUi.rows(this); val right = PrepUi.rows(this)
            two.addView(into, LinearLayout.LayoutParams(0, -2, 1.05f)); two.addView(right, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(24) })
            col.addView(two); question(into, q); for (x in figs) picture(right, x)
        } else question(into, q) { for (x in figs) picture(into, x) }
        showInk()
    }

    private fun question(into: LinearLayout, q: PrepBank.Q, between: () -> Unit = {}) {
        val tags = PrepUi.Flow(this, dp(6))
        fun tag(t: String, c: Int) = tags.addView(EfbUi.text(this, t, 12f, c, bold = true).apply { setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply { cornerRadius = dp(9).toFloat(); setColor((c and 0xFFFFFF) or 0x26000000) } })
        tag(PrepUi.topic(q.topic), EfbUi.ACCENT); if (q.n.isNotEmpty()) tag("No. ${q.n}", EfbUi.DIM)
        // The code names what is being asked after: only once it is answered.
        if (told(pos) && q.acs.isNotEmpty()) tag("ACS ${q.acs}", EfbUi.pick(0xFFB08CFF.toInt(), 0xFF7A3FF2.toInt()))
        into.addView(tags)
        val art = q.p.optJSONArray("inl")
        into.addView(PrepUi.rows(this).apply { setPadding(0, dp(14), 0, dp(6)); StudyView.exact(this@PrepExamActivity, this, q.text, 19f, EfbUi.TEXT, 0, art, bold = true) })
        between()
        val mine = ans.optString("$pos"); val told = told(pos)
        for (c in q.choices) {
            val l = c.optString("l"); val right = l == q.right; val chosen = l == mine
            val edge = if (told && right) EfbUi.GOOD else if (told && chosen) EfbUi.BAD else if (chosen) EfbUi.ACCENT else 0
            val card = PrepUi.rows(this).apply {
                setPadding(dp(14), dp(14), dp(14), dp(14)); minimumHeight = dp(60); contentDescription = "choice $l"
                background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(if (edge != 0) blend(EfbUi.CARD, edge, 0.14f) else EfbUi.CARD); if (edge != 0) setStroke(dp(2), edge) }
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(EfbUi.text(this, if (told && right) "✓" else if (told && chosen) "✕" else l, 15f, if (edge != 0) 0xFFFFFFFF.toInt() else EfbUi.TEXT, bold = true).apply {
                gravity = Gravity.CENTER; background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (edge != 0) edge else EfbUi.BAND) } }, LinearLayout.LayoutParams(dp(32), dp(32)))
            val words = PrepUi.rows(this).apply { setPadding(dp(14), dp(4), 0, 0) }
            StudyView.exact(this, words, (if (told) "$l.  " else "") + StudyParse.choiceOnly(c.optString("t")), 17f, EfbUi.TEXT, 0, art)
            row.addView(words, LinearLayout.LayoutParams(0, -2, 1f)); card.addView(row)
            val why = c.optString("why").ifEmpty { if (right && q.choices.none { it.optString("why").isNotEmpty() }) q.p.optString("why") else "" }
            if (told && why.isNotEmpty()) {
                val tone = EfbUi.pick(0xFFC9D1DB.toInt(), 0xFF3C4450.toInt())
                card.addView(View(this).apply { setBackgroundColor(EfbUi.CARD_LINE) }, LinearLayout.LayoutParams(-1, 1).apply { setMargins(dp(46), dp(10), 0, dp(8)) })
                if (c.optInt("wx") == 1 || why.any { InlineArt.has(it) }) StudyView.exact(this, card, why, 14.5f, tone, dp(46), art) else StudyView.rich(this, card, why, 14.5f, tone, dp(46))
            }
            if (!told) card.setOnClickListener { choose(q, l) }
            into.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        if (told) {
            val r = PrepUi.Flow(this, dp(8))
            r.addView(PrepUi.chip(this, "📖  Open in the study book", false) { StudyBookReaderActivity.openPage(this, q.at) })
            if (look && mine.isEmpty()) into.addView(EfbUi.text(this, "Left unanswered", 14f, EfbUi.WARN, bold = true).apply { setPadding(0, dp(14), 0, 0) })
            PrepStore.stat(this, q.key)?.let { s -> if (s.has("due")) into.addView(EfbUi.text(this, "Comes back " + whenDue(s.optLong("due")), 13.5f, EfbUi.DIM).apply { setPadding(dp(2), dp(14), 0, 0) }) }
            into.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        }
    }

    private fun whenDue(t: Long): String { val d = Math.round((t - PrepBank.day(System.currentTimeMillis(), 0)) / 86400000.0).toInt(); return if (d <= 0) "today" else if (d == 1) "tomorrow" else "in $d days" }
    private fun blend(a: Int, b: Int, k: Float) = androidx.core.graphics.ColorUtils.blendARGB(a, b, k)

    private fun picture(into: LinearLayout, f: File) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) return
        o.inJustDecodeBounds = false; o.inSampleSize = Math.max(1, o.outWidth / resources.displayMetrics.widthPixels)
        val bmp = BitmapFactory.decodeFile(f.path, o) ?: return
        val box = PrepUi.rows(this).apply { background = EfbUi.cardBg(this@PrepExamActivity, 0xFFFFFFFF.toInt(), 14); clipToOutline = true; contentDescription = "figure"; setOnClickListener { figure(f.name) } }
        box.addView(ImageView(this).apply { setImageBitmap(bmp); adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER; maxHeight = dp(520); setPadding(dp(6), dp(6), dp(6), dp(6)) }, LinearLayout.LayoutParams(-1, -2))
        box.addView(EfbUi.text(this, "✎  Open with the pens and instruments", 14f, 0xFFFFFFFF.toInt(), bold = true).apply { gravity = Gravity.CENTER; setBackgroundColor(EfbUi.ACCENT); setPadding(0, dp(11), 0, dp(11)) }, LinearLayout.LayoutParams(-1, -2))
        into.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(8) })
    }

    private fun choose(q: PrepBank.Q, l: String) {
        if (told(pos)) return
        keepInk()
        ans.put("$pos", l)
        if (!real) { PrepStore.answer(this, q.key, l == q.right); stage.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP) }
        PrepStore.save(this)
        val y = scroll.scrollY; paint(); scroll.post { scroll.scrollTo(0, y) }
    }

    // ---------------------------------------------------------------- all of them, the clock, the end

    private fun all() {
        val cols = if (resources.configuration.screenWidthDp >= 600) 10 else 6
        val g = GridLayout(this).apply { columnCount = cols; layoutDirection = View.LAYOUT_DIRECTION_LTR; setPadding(dp(14), dp(12), dp(14), dp(8)) }
        lateinit var dlg: androidx.appcompat.app.AlertDialog
        for (i in qs.indices) {
            val a = ans.optString("$i")
            val c = if (a.isEmpty()) EfbUi.BAND else if (told(i)) (if (a == qs[i]?.right) EfbUi.GOOD else EfbUi.BAD) else EfbUi.ACCENT
            g.addView(EfbUi.text(this, "${i + 1}", 14f, if (a.isEmpty()) EfbUi.TEXT else 0xFFFFFFFF.toInt(), bold = true).apply {
                gravity = Gravity.CENTER; background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(c); if (flags.has("$i")) setStroke(dp(3), 0xFFFF9F0A.toInt()) else if (i == pos) setStroke(dp(2), EfbUi.TEXT) }
                setOnClickListener { dlg.dismiss(); go(i) }
            }, GridLayout.LayoutParams().apply { width = dp(42); height = dp(42); setMargins(dp(3), dp(3), dp(3), dp(3)) })
        }
        val left = qs.indices.count { ans.optString("$it").isEmpty() }
        dlg = MaterialAlertDialogBuilder(this).setTitle(if (look) "All questions" else if (left == 0) "All answered" else "$left not answered yet")
            .setView(ScrollView(this).apply { addView(FrameLayout(this@PrepExamActivity).apply { addView(g, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL)) }) })
            .setPositiveButton("Close", null).also { if (!look) it.setNegativeButton("Finish the test") { _, _ -> end() } }.show()
    }

    /** Seconds since last counted go into the test's own time; it stands still while the test is put away. */
    private fun tick() {
        hand.removeCallbacksAndMessages(null)
        if (!ready || look) return
        val now = System.currentTimeMillis()
        if (now - shown >= 1000) { val s = ((now - shown) / 1000).toInt(); shown += s * 1000L; run.put("used", run.optInt("used") + s) }
        time()
        if (real && run.optInt("used") >= run.optInt("limit")) { over(true); return }
        hand.postDelayed({ tick() }, 1000 - (System.currentTimeMillis() - shown).coerceIn(0, 999))
    }

    private fun time() {
        if (look) { clock.text = run.optString("title"); return }
        val left = run.optInt("limit") - run.optInt("used")
        clock.text = if (real) "${PrepUi.clock(maxOf(0, left))} left" else "${run.optString("title")}  ·  ${PrepUi.clock(run.optInt("used"))}"
        clock.setTextColor(if (real && left < 600) EfbUi.BAD else EfbUi.DIM)
    }

    private fun end() {
        val left = qs.indices.count { qs[it] != null && ans.optString("$it").isEmpty() }; val f = flags.length()
        if (left == 0 && f == 0) { over(false); return }
        MaterialAlertDialogBuilder(this).setTitle("Finish the test?")
            .setMessage(listOfNotNull(if (left > 0) PrepUi.s(left, "question") + " not answered" + (if (real) ", counted as wrong." else ".") else null, if (f > 0) PrepUi.s(f, "question") + " marked for review." else null).joinToString("\n"))
            .setPositiveButton("Finish") { _, _ -> over(false) }.setNegativeButton("Keep going", null).show()
    }

    private fun over(byClock: Boolean) {
        hand.removeCallbacksAndMessages(null)
        ready = false
        val e = PrepStore.finish(this, book)
        if (byClock) android.widget.Toast.makeText(this, "Time is up", android.widget.Toast.LENGTH_LONG).show()
        if (e != null) PrepActivity.open(this, "result", e.optLong("at"))
        finish()
    }

    private fun leave() { if (ready && !look) { keepInk(); PrepStore.save(this); android.widget.Toast.makeText(this, "Kept — go on whenever you like", android.widget.Toast.LENGTH_SHORT).show() }; finish() }

    override fun onResume() { super.onResume(); shown = System.currentTimeMillis(); tick() }
    override fun onPause() { super.onPause(); hand.removeCallbacksAndMessages(null); figureKeep?.invoke(); if (ready && !look) { keepInk(); PrepStore.save(this) } }

    companion object {
        private const val EXTRA_LOOK = "look"; private const val EXTRA_POS = "pos"; private const val EXTRA_MISSED = "missed"
        fun resume(ctx: Context) = ctx.startActivity(Intent(ctx, PrepExamActivity::class.java))
        fun start(ctx: Context, kind: String, title: String, qs: List<PrepBank.Q>, seconds: Int = 0) { PrepStore.begin(ctx, kind, title, qs, seconds); resume(ctx) }
        fun look(ctx: Context, exam: Long, missed: Boolean, pos: Int = 0) = ctx.startActivity(Intent(ctx, PrepExamActivity::class.java).putExtra(EXTRA_LOOK, exam).putExtra(EXTRA_MISSED, missed).putExtra(EXTRA_POS, pos))
    }
}
