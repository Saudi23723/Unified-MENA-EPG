package com.saudi.privatevault

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A page explained as a short story of sketch cards: each card one big idea, drawn line by line in
 * blue ink on a ruled notebook page the way a teacher sketches it, with a few plain lines under the
 * drawing and the idea said simply. No voice, no film: a drawing and its explanation, accurate and
 * easy to keep. Cards can be starred into the pilot's own deck.
 */
object SketchCards {
    /** The way cards are made now; older ones are made again. */
    const val V = 2
    private const val SAVED = "sb_cards_saved"

    private const val INK = 0xFF1F3AA8.toInt()
    private const val RED = 0xFFC8283C.toInt()
    private const val GREEN = 0xFF1E7B45.toInt()
    private const val BLACK = 0xFF23262B.toInt()
    private const val PAPER = 0xFFFBFAF4.toInt()
    private const val RULE = 0xFFB9CBE6.toInt()
    private const val MARGIN = 0xFFE7A1A8.toInt()
    private const val HIGHLIGHT = 0x77FFE14D

    @Volatile var lastProblem = ""

    private fun prompt(pageText: String, arabic: Boolean): String {
        return """Explain this study page as a short story of SKETCH CARDS — exactly how a good flight instructor explains it on a
notebook page with a blue ballpoint pen: THE DRAWING IS THE EXPLANATION. Each card is a full, accurate sketch with short
labels and callouts written ON the drawing, so a student understands the idea just by looking at it. Text under it is minimal.

THE STORY: 3 to 6 cards, in order, together covering everything on the page:
 card 1 — the big picture, drawn; middle cards — one idea per card, drawn step by step (a calculation worked with the page's own
 numbers, written on the sketch); last card — a summary sketch of what to remember.

EACH CARD (all text in clear, simple English with correct FAA terms):
 "title": 2 to 5 words;
 "big": the big idea in ONE short sentence;
 "ar": the same big idea in one short Arabic sentence, terms kept in English;
 "notes": 0 to 2 very short lines, only if the drawing truly needs them;
 "simple": one line "in plain words" — an everyday comparison;
 "remember": optional short memory aid (only a real, correct one);
 "sketch": THE DRAWING — 10 to 24 items. It must show the whole idea by itself, with 3 to 6 "note" callouts explaining the parts.

THE SKETCH lives in a box: x from 0 (left) to 1 (right), y from 0 (top) to 1 (bottom); the box is about 5 wide by 3 high.
ALL coordinates and sizes are fractions 0..1 of the box. Keep labels short (1 to 5 words), spread out, never on top of each other
or of a line; leave room between labels (at least 0.07 apart vertically). List items in the order a teacher draws them.
Items:
 {"k":"line","p":[x1,y1,x2,y2,…]}  {"k":"curve","p":[x1,y1,x2,y2,x3,y3,…]}  {"k":"dashed","p":[x1,y1,x2,y2,…]}
 {"k":"arrow","p":[x1,y1,x2,y2]}  {"k":"rect","p":[x1,y1,x2,y2]}  {"k":"circle","x":…,"y":…,"r":0.08}
 {"k":"dim","p":[x,y1,y2],"t":"label"}   a measured height between y1 and y2 at x, arrows both ends, label beside it
 {"k":"text","x":…,"y":…,"t":"label","s":1}   s: 0.8 small, 1 normal, 1.4 big (titles inside the drawing)
 {"k":"note","x":…,"y":…,"t":"short explanation","to":[x,y]}   a callout: the words at x,y with a pen arrow to the spot "to"
 {"k":"plane","x":…,"y":…,"s":1,"r":0,"view":"side"}   view "side" or "top"; r = nose-up degrees (side) or heading (top)
 {"k":"cloud","x":…,"y":…,"s":1}  {"k":"sun","x":…,"y":…}  {"k":"mountain","p":[x1,x2],"h":0.4,"y":0.85}
 {"k":"ground","y":0.85}  {"k":"sea","y":0.95}  {"k":"runway","p":[x1,y,x2]}  {"k":"check","x":…,"y":…}  {"k":"cross","x":…,"y":…}
 {"k":"altimeter","x":…,"y":…,"r":0.3,"alt":3500,"set":"29.92"}   a real three-pointer altimeter (long hand 100s, short 1,000s,
    thin 10,000s) set to the EXACT altitude — always use it to show an altimeter reading
 {"k":"gauge","x":…,"y":…,"r":0.3,"min":0,"max":200,"v":65,"t":"KIAS"}   any other dial
Any item may add "c":"red" (the key point / a warning), "c":"green" (correct, safe) or "c":"black". Any text or note may add "hl":true.

EXAMPLE of one good card's sketch (types of altitude):
[{"k":"sea","y":0.94},{"k":"mountain","p":[0.45,0.95],"h":0.45,"y":0.94},{"k":"plane","x":0.68,"y":0.18,"s":1},
 {"k":"dim","p":[0.6,0.2,0.94],"t":"True alt (MSL)","c":"red"},{"k":"dim","p":[0.76,0.2,0.56],"t":"Absolute (AGL)","c":"green"},
 {"k":"dashed","p":[0.02,0.06,0.98,0.06]},{"k":"text","x":0.03,"y":0.05,"t":"29.92 standard datum"},
 {"k":"note","x":0.03,"y":0.4,"t":"MSL: from sea level","to":[0.58,0.6]},{"k":"note","x":0.03,"y":0.7,"t":"AGL: from the ground below","to":[0.74,0.45]}]

ACCURACY FIRST: every fact, number, unit and term must match the page and FAA sources (PHAK, AFH, AIM, 14 CFR); use the page's
own numbers; never invent aircraft figures. If the page shows a figure, draw what it teaches, correctly.

Reply with ONLY this JSON, no prose, no code fences:
{"title":"…","cards":[{"title":"…","big":"…","ar":"…","notes":["…"],"simple":"…","remember":"…","sketch":[…]}]}

THE PAGE:
$pageText"""
    }

    private fun parse(raw: String?): JSONObject? {
        if (raw.isNullOrBlank()) return null
        val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try {
            JSONObject(raw.substring(a, b + 1)).takeIf { (it.optJSONArray("cards")?.length() ?: 0) > 0 }
        } catch (e: Exception) { null }
    }

    /** Makes the cards for a page in the background; [done] gets them (or null) on the main thread. */
    fun make(ctx: Context, pageText: String, done: (JSONObject?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        if (!Gemini.hasKey(ctx)) { done(null); return }
        val arabic = !Gemini.english(ctx)
        Thread {
            var deck: JSONObject? = null
            for (attempt in 0..1) {
                val ans = try {
                    Gemini.chat(ctx, listOf(Gemini.Turn(true, prompt(pageText, arabic))), deep = attempt == 1,
                        system = "You are a precise flight instructor (CFI) who explains with simple sketches. Reply with JSON only.\n" + AvKnow.PRIMER) { }
                } catch (e: Exception) { null }
                deck = parse(ans?.text)
                if (deck != null) break
                lastProblem = ans?.problem ?: "the reply could not be read"
            }
            deck?.put("v", V)?.put("ar", false)
            main.post { done(deck) }
        }.start()
    }

    // ---------------------------------------------------------------- the saved deck

    private fun key(card: JSONObject) = card.optString("title") + "|" + card.optString("big")

    fun saved(ctx: Context): JSONArray = try { JSONArray(VaultLock.prefs(ctx).getString(SAVED, "[]")) } catch (e: Exception) { JSONArray() }

    private fun isSaved(ctx: Context, card: JSONObject): Boolean {
        val k = key(card); val a = saved(ctx)
        return (0 until a.length()).any { a.optJSONObject(it)?.optJSONObject("card")?.let(::key) == k }
    }

    private fun setSaved(ctx: Context, card: JSONObject, from: String, on: Boolean, ar: Boolean) {
        val k = key(card); val a = saved(ctx); val out = JSONArray()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { if (it.optJSONObject("card")?.let(::key) != k) out.put(it) }
        if (on) out.put(JSONObject().put("card", card).put("from", from).put("ar", ar).put("at", System.currentTimeMillis()))
        VaultLock.prefs(ctx).edit().putString(SAVED, out.toString()).apply()
    }

    /** The pilot's own deck: every card starred, newest last. */
    fun showSaved(act: Activity) {
        val a = saved(act)
        if (a.length() == 0) { Toast.makeText(act, "No saved cards yet — tap ☆ on a card to keep it", Toast.LENGTH_LONG).show(); return }
        val cards = JSONArray(); val froms = ArrayList<String>(); val ars = ArrayList<Boolean>()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { cards.put(it.optJSONObject("card")); froms.add(it.optString("from")); ars.add(it.optBoolean("ar")) }
        show(act, JSONObject().put("title", "My cards").put("cards", cards), "My cards", froms, ars)
    }

    // ---------------------------------------------------------------- the viewer

    /** The cards, one at a time on a notebook page: swipe or ‹ › to turn, ☆ to keep, ↻ to draw it again. */
    fun show(act: Activity, deck: JSONObject, from: String, froms: List<String>? = null, ars: List<Boolean>? = null) {
        val cards = deck.optJSONArray("cards") ?: return
        if (cards.length() == 0) return
        val d = act.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val hand = Typeface.create("casual", Typeface.NORMAL)
        val handBold = Typeface.create("casual", Typeface.BOLD)
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF2E3238.toInt()) }
        root.setOnApplyWindowInsetsListener { v, ins ->
            @Suppress("DEPRECATION") v.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
            ins
        }
        // The top: what it is, where we are, keep, close.
        val top = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14f), dp(8f), dp(8f), dp(6f)) }
        val head = TextView(act).apply { setTextColor(0xFFFFD60A.toInt()); textSize = 15f; typeface = handBold; maxLines = 1 }
        val count = TextView(act).apply { setTextColor(0xFFB8C0CA.toInt()); textSize = 13f; setPadding(dp(8f), 0, dp(8f), 0) }
        fun topBtn(t: String, go: () -> Unit) = TextView(act).apply {
            text = t; textSize = 17f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            background = EfbUi.cardBg(act, 0x33FFFFFF, 18); setOnClickListener { go() }
        }
        top.addView(head, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(count)
        val star = topBtn("☆") {}
        val redraw = topBtn("↻") {}
        top.addView(redraw, LinearLayout.LayoutParams(dp(42f), dp(38f)).apply { marginEnd = dp(6f) })
        top.addView(star, LinearLayout.LayoutParams(dp(42f), dp(38f)).apply { marginEnd = dp(6f) })
        val saveAll = topBtn("★ All") {}
        if (froms == null) top.addView(saveAll, LinearLayout.LayoutParams(-2, dp(38f)).apply { marginEnd = dp(6f) })
        saveAll.setPadding(dp(10f), 0, dp(10f), 0)
        top.addView(topBtn("✕") { dlg.dismiss() }, LinearLayout.LayoutParams(dp(42f), dp(38f)))
        root.addView(top)

        // The page.
        val paper = Paper(act)
        val scroll = ScrollView(act).apply { isFillViewport = true; addView(paper) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(dp(10f), dp(2f), dp(10f), dp(6f)) })

        // The bottom: back, the dots, on.
        val nav = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10f), dp(4f), dp(10f), dp(10f)) }
        val prev = topBtn("‹") {}
        val next = topBtn("›") {}
        val dots = TextView(act).apply { setTextColor(0xFFDDE3EA.toInt()); textSize = 14f; gravity = Gravity.CENTER; letterSpacing = 0.2f }
        nav.addView(prev, LinearLayout.LayoutParams(dp(64f), dp(44f)))
        nav.addView(dots, LinearLayout.LayoutParams(0, -2, 1f))
        nav.addView(next, LinearLayout.LayoutParams(dp(64f), dp(44f)))
        root.addView(nav)

        var at = 0
        var sketch: SketchBoard? = null
        fun arOf(i: Int) = ars?.getOrNull(i) ?: deck.optBoolean("ar", false)
        fun fromOf(i: Int) = froms?.getOrNull(i) ?: from
        fun paintStar() { cards.optJSONObject(at)?.let { star.text = if (isSaved(act, it)) "★" else "☆" } }

        fun render(i: Int) {
            at = i
            val card = cards.optJSONObject(i) ?: return
            val ar = arOf(i)
            head.text = fromOf(i).ifEmpty { deck.optString("title") }
            count.text = "${i + 1} / ${cards.length()}"
            dots.text = (0 until cards.length()).joinToString(" ") { if (it == i) "●" else "○" }
            prev.alpha = if (i > 0) 1f else 0.35f; next.alpha = if (i < cards.length() - 1) 1f else 0.35f
            paintStar()
            paper.removeAllViews()
            fun ink(t: CharSequence, size: Float, colour: Int = INK, bold: Boolean = false, rtl: Boolean = false) = TextView(act).apply {
                text = t; textSize = size; setTextColor(colour); typeface = if (bold) handBold else hand
                setLineSpacing(dp(4f).toFloat(), 1f)
                textDirection = if (rtl) View.TEXT_DIRECTION_ANY_RTL else View.TEXT_DIRECTION_FIRST_STRONG
            }
            paper.addView(ink(card.optString("title"), 28f, INK, bold = true), LinearLayout.LayoutParams(-1, -2))
            paper.addView(Squiggle(act), LinearLayout.LayoutParams(dp(150f), dp(10f)).apply { bottomMargin = dp(8f) })
            card.optString("big").takeIf { it.isNotBlank() }?.let {
                paper.addView(ink(bidi(it, ar), 22f, BLACK, bold = true, rtl = ar), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4f) })
            }
            card.optString("ar").takeIf { it.isNotBlank() && !ar }?.let {
                paper.addView(ink(bidi(it, true), 17f, 0xFF5A6270.toInt(), rtl = true), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10f) })
            }
            val sb = SketchBoard(act, card.optJSONArray("sketch") ?: JSONArray(), hand)
            sketch = sb
            paper.addView(sb, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12f) })
            card.optJSONArray("notes")?.let { n ->
                for (k in 0 until n.length()) n.optString(k).takeIf { it.isNotBlank() }?.let {
                    paper.addView(ink(bidi("•  $it", ar), 20f, INK, rtl = ar), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6f) })
                }
            }
            card.optString("simple").takeIf { it.isNotBlank() }?.let {
                val lead = if (ar) "ببساطة: " else "Simply: "
                val s = SpannableString(bidi(lead + it, ar))
                s.setSpan(BackgroundColorSpan(HIGHLIGHT), 0, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                paper.addView(ink(s, 20f, BLACK, bold = true, rtl = ar), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f); bottomMargin = dp(6f) })
            }
            card.optString("remember").takeIf { it.isNotBlank() }?.let {
                val lead = if (ar) "✎ تذكّر: " else "✎ Remember: "
                paper.addView(ink(bidi(lead + it, ar), 19f, RED, rtl = ar), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
            }
            scroll.scrollTo(0, 0)
            paper.alpha = 0f; paper.animate().alpha(1f).setDuration(260).start()
        }

        fun go(to: Int) { if (to in 0 until cards.length() && to != at) render(to) }
        prev.setOnClickListener { go(at - 1) }
        next.setOnClickListener { go(at + 1) }
        redraw.setOnClickListener { sketch?.replay() }
        star.setOnClickListener {
            val c = cards.optJSONObject(at) ?: return@setOnClickListener
            val on = !isSaved(act, c)
            setSaved(act, c, fromOf(at), on, arOf(at))
            paintStar()
            Toast.makeText(act, if (on) "★ Kept in My cards" else "Removed from My cards", Toast.LENGTH_SHORT).show()
        }
        saveAll.setOnClickListener {
            for (i in 0 until cards.length()) cards.optJSONObject(i)?.let { setSaved(act, it, fromOf(i), true, arOf(i)) }
            paintStar()
            Toast.makeText(act, "★ All ${cards.length()} cards kept in My cards", Toast.LENGTH_SHORT).show()
        }
        // A sideways swipe turns the card; up and down still scrolls it.
        val swipe = GestureDetector(act, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val s = e1 ?: return false
                val dx = e2.x - s.x; val dy = e2.y - s.y
                if (abs(dx) > dp(70f) && abs(dx) > abs(dy) * 1.5f) {
                    // Pages turn the way the reading goes.
                    val forward = if (arOf(at)) dx > 0 else dx < 0
                    go(if (forward) at + 1 else at - 1); return true
                }
                return false
            }
        })
        scroll.setOnTouchListener { _, e -> swipe.onTouchEvent(e); false }

        dlg.setContentView(root)
        dlg.show()
        render(0)
    }

    /** English runs set apart in Arabic text, so brackets and full stops stay in place. */
    private fun bidi(t: String, ar: Boolean): String {
        if (!ar) return t
        return Regex("\\(?[A-Za-z][^\\u0600-\\u06FF\\n]*").replace(t) { m ->
            val v = m.value; var end = v.length
            while (end > 0 && v[end - 1] in " .,،:;؛!?") end--
            if (end == 0) v else "⁦" + v.substring(0, end) + "⁩" + v.substring(end)
        }
    }

    /** The notebook page: ruled blue lines, a red margin, a little shadow of paper on the desk. */
    private class Paper(ctx: Context) : LinearLayout(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val rule = Paint().apply { color = RULE; strokeWidth = 1f * d }
        private val margin = Paint().apply { color = MARGIN; strokeWidth = 1.2f * d }
        init {
            orientation = VERTICAL
            setWillNotDraw(false)
            background = EfbUi.cardBg(ctx, PAPER, 6)
            setPadding((34 * d).toInt(), (22 * d).toInt(), (16 * d).toInt(), (28 * d).toInt())
        }
        override fun onDraw(c: Canvas) {
            val step = 30 * d
            var y = 52 * d
            while (y < height - 6 * d) { c.drawLine(6 * d, y, width - 6 * d, y, rule); y += step }
            c.drawLine(24 * d, 0f, 24 * d, height.toFloat(), margin)
            super.onDraw(c)
        }
    }

    /** A pen's quick underline under the card's title. */
    private class Squiggle(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = RED; style = Paint.Style.STROKE; strokeWidth = 2.4f * ctx.resources.displayMetrics.density; strokeCap = Paint.Cap.ROUND }
        override fun onDraw(c: Canvas) {
            val path = Path(); val h = height / 2f
            path.moveTo(2f, h)
            var x = 2f; var up = true
            while (x < width - 2) { path.quadTo(x + 9f, if (up) h - 4f else h + 4f, x + 18f, h); x += 18f; up = !up }
            c.drawPath(path, p)
        }
    }

    /**
     * The drawing, made line by line as a hand would make it: each item is turned into slightly
     * uneven pen strokes, and the strokes are drawn out over time, then words written in.
     */
    private class SketchBoard(ctx: Context, val items: JSONArray, val hand: Typeface) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = hand }
        private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = HIGHLIGHT; style = Paint.Style.FILL }

        /** One stroke of the pen, or one word written. */
        private class Op(val path: Path?, val colour: Int, val width: Float, val dashed: Boolean = false,
                         val text: String? = null, val tx: Float = 0f, val ty: Float = 0f, val size: Float = 0f, val hl: Boolean = false,
                         val filled: Boolean = false) {
            val len: Float = path?.let { PathMeasure(it, false).let { m -> var l = 0f; do { l += m.length } while (m.nextContour()); l } } ?: 0f
            var start = 0L; var dur = 0L
        }
        private var ops: List<Op> = emptyList()
        private var builtFor = 0
        private var t0 = 0L

        fun replay() { t0 = SystemClock.uptimeMillis(); invalidate() }

        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            val screenH = resources.displayMetrics.heightPixels
            setMeasuredDimension(width, minOf((width * 0.6f).toInt(), (screenH * 0.58f).toInt()).coerceAtLeast((200 * d).toInt()))
        }

        private fun colourOf(o: JSONObject) = when (o.optString("c")) { "red" -> RED; "green" -> GREEN; "black" -> BLACK; else -> INK }

        /** A little unevenness, the same every time for the same drawing. */
        private val rnd = java.util.Random(items.toString().hashCode().toLong())
        private fun j(a: Float) = (rnd.nextFloat() - 0.5f) * 2f * a

        private fun shaky(pts: List<Pair<Float, Float>>, closed: Boolean = false): Path {
            val p = Path()
            if (pts.isEmpty()) return p
            val wob = 0.9f * d
            var first = true
            for (k in 0 until pts.size - 1) {
                val (x1, y1) = pts[k]; val (x2, y2) = pts[k + 1]
                val n = (hypot(x2 - x1, y2 - y1) / (14 * d)).toInt().coerceAtLeast(1)
                val nx = -(y2 - y1); val ny = x2 - x1; val nl = hypot(nx, ny).coerceAtLeast(1f)
                for (s in 0..n) {
                    if (s == 0 && !first) continue
                    val f = s / n.toFloat()
                    val o = if (s == 0 || s == n) 0f else j(wob)
                    val x = x1 + (x2 - x1) * f + nx / nl * o; val y = y1 + (y2 - y1) * f + ny / nl * o
                    if (first) { p.moveTo(x, y); first = false } else p.lineTo(x, y)
                }
            }
            if (closed) p.close()
            return p
        }

        private fun smooth(pts: List<Pair<Float, Float>>): Path {
            val p = Path()
            if (pts.size < 2) return p
            p.moveTo(pts[0].first, pts[0].second)
            for (k in 0 until pts.size - 1) {
                val p0 = pts[maxOf(0, k - 1)]; val p1 = pts[k]; val p2 = pts[k + 1]; val p3 = pts[minOf(pts.size - 1, k + 2)]
                p.cubicTo(p1.first + (p2.first - p0.first) / 6f, p1.second + (p2.second - p0.second) / 6f,
                    p2.first - (p3.first - p1.first) / 6f, p2.second - (p3.second - p1.second) / 6f, p2.first, p2.second)
            }
            return p
        }

        private fun ring(cx: Float, cy: Float, rx: Float, ry: Float = rx, overshoot: Boolean = true): Path {
            val p = Path()
            val a0 = rnd.nextFloat() * 6.28f
            val sweep = if (overshoot) 6.28f * 1.06f else 6.28f
            val n = 44
            for (k in 0..n) {
                val a = a0 + sweep * k / n
                val r = 1f + j(0.025f)
                val x = cx + rx * r * cos(a); val y = cy + ry * r * sin(a)
                if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            return p
        }

        private fun arrowHead(p: Path, x1: Float, y1: Float, x2: Float, y2: Float, size: Float) {
            val a = Math.atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
            for (s in listOf(2.6, -2.6)) {
                p.moveTo(x2, y2)
                p.lineTo((x2 + size * cos(a + s)).toFloat(), (y2 + size * sin(a + s)).toFloat())
            }
        }

        /** How the assistant's numbers map to the box: fractions as asked, or percent / pixels when it slipped. */
        private fun scaleOf(): Double {
            var mx = 0.0
            fun see(v: Double) { if (!v.isNaN()) mx = maxOf(mx, abs(v)) }
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                for (k in listOf("x", "y")) if (o.has(k)) see(o.optDouble(k))
                o.optJSONArray("p")?.let { a -> for (n in 0 until a.length()) see(a.optDouble(n)) }
                o.optJSONArray("to")?.let { a -> for (n in 0 until a.length()) see(a.optDouble(n)) }
            }
            return when { mx <= 1.6 -> 1.0; mx <= 100.0 -> 100.0; else -> mx / 0.98 }
        }

        private fun build() {
            val W = width.toFloat(); val H = height.toFloat()
            if (W <= 0f) return
            val pad = 10 * d
            val k = scaleOf()
            fun X(v: Double) = (pad + (v / k).coerceIn(-0.02, 1.02) * (W - 2 * pad)).toFloat()
            fun Y(v: Double) = (pad + (v / k).coerceIn(-0.02, 1.02) * (H - 2 * pad)).toFloat()
            // A size (a radius): a share of the box's smaller side, so a dial is round and fits.
            fun S(v: Double) = ((if (v > 1.6) v / k else v).coerceIn(0.01, 0.6) * minOf(W, H) * 1.0).toFloat()
            val base = 2.6f * d
            val taken = ArrayList<RectF>()
            val out = ArrayList<Op>()
            fun pts(a: JSONArray?): List<Pair<Float, Float>> {
                val l = ArrayList<Pair<Float, Float>>()
                if (a != null) { var i = 0; while (i + 1 < a.length()) { l.add(X(a.optDouble(i)) to Y(a.optDouble(i + 1))); i += 2 } }
                return l
            }
            // Words never written over other words: moved down (then up) until they sit clear, and kept in the box.
            fun label(t: String, x0: Float, y0: Float, col: Int, size: Float = 18f, hl: Boolean = false): RectF? {
                if (t.isBlank()) return null
                txt.textSize = size * d
                val w = txt.measureText(t)
                var x = x0.coerceIn(pad, (W - pad - w).coerceAtLeast(pad))
                var y = y0.coerceIn(pad + size * d, H - pad)
                fun box() = RectF(x - 2 * d, y - size * d * 0.95f, x + w + 2 * d, y + size * d * 0.3f)
                var r = box(); var tries = 0
                while (taken.any { RectF.intersects(it, r) } && tries < 16) {
                    val step = size * d * 1.15f
                    y = y0 + step * ((tries / 2) + 1) * (if (tries % 2 == 0) 1 else -1)
                    y = y.coerceIn(pad + size * d, H - pad); x = x.coerceIn(pad, (W - pad - w).coerceAtLeast(pad))
                    r = box(); tries++
                }
                taken.add(r)
                out.add(Op(null, col, 0f, text = t, tx = x, ty = y, size = size * d, hl = hl))
                return r
            }
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                val col = colourOf(o)
                when (o.optString("k").lowercase()) {
                    "line" -> out.add(Op(shaky(pts(o.optJSONArray("p"))), col, base))
                    "dashed" -> out.add(Op(shaky(pts(o.optJSONArray("p"))), col, base, dashed = true))
                    "curve" -> out.add(Op(smooth(pts(o.optJSONArray("p"))), col, base))
                    "arrow" -> {
                        val l = pts(o.optJSONArray("p")); if (l.size < 2) continue
                        val p = shaky(l)
                        arrowHead(p, l[l.size - 2].first, l[l.size - 2].second, l.last().first, l.last().second, 10 * d)
                        out.add(Op(p, col, base))
                    }
                    "dim" -> {
                        val a = o.optJSONArray("p") ?: continue
                        val x = X(a.optDouble(0)); val y1 = Y(a.optDouble(1)); val y2 = Y(a.optDouble(2))
                        val p = shaky(listOf(x to y1, x to y2))
                        arrowHead(p, x, y2, x, y1, 8 * d); arrowHead(p, x, y1, x, y2, 8 * d)
                        p.moveTo(x - 7 * d, y1); p.lineTo(x + 7 * d, y1); p.moveTo(x - 7 * d, y2); p.lineTo(x + 7 * d, y2)
                        out.add(Op(p, col, base))
                        label(o.optString("t"), x + 9 * d, (y1 + y2) / 2 + 6 * d, col, 17f, o.optBoolean("hl"))
                    }
                    "rect" -> {
                        val a = o.optJSONArray("p") ?: continue
                        val x1 = X(a.optDouble(0)); val y1 = Y(a.optDouble(1)); val x2 = X(a.optDouble(2)); val y2 = Y(a.optDouble(3))
                        out.add(Op(shaky(listOf(x1 to y1, x2 to y1, x2 to y2, x1 to y2, x1 to y1)), col, base))
                    }
                    "circle" -> out.add(Op(ring(X(o.optDouble("x")), Y(o.optDouble("y")), S(o.optDouble("r", 0.08)) * 0.8f), col, base))
                    "text" -> label(o.optString("t"), X(o.optDouble("x")), Y(o.optDouble("y")), col, (18.0 * o.optDouble("s", 1.0)).toFloat().coerceIn(13f, 30f), o.optBoolean("hl"))
                    "note" -> {
                        // A callout: the words, and a pen arrow from them to what they explain.
                        val r = label(o.optString("t"), X(o.optDouble("x")), Y(o.optDouble("y")), if (o.has("c")) col else BLACK, 17f, o.optBoolean("hl")) ?: continue
                        val to = o.optJSONArray("to")
                        if (to != null && to.length() >= 2) {
                            val tx = X(to.optDouble(0)); val ty = Y(to.optDouble(1))
                            val sx = if (tx > r.centerX()) r.right + 3 * d else r.left - 3 * d
                            val sy = r.centerY()
                            if (hypot(tx - sx, ty - sy) > 14 * d) {
                                val p = smooth(listOf(sx to sy, (sx + tx) / 2 to (sy + ty) / 2 - 10 * d, tx to ty))
                                val mx = (sx + tx) / 2; val my = (sy + ty) / 2 - 10 * d
                                arrowHead(p, mx, my, tx, ty, 9 * d)
                                out.add(Op(p, col, 1.8f * d))
                            }
                        }
                    }
                    "check" -> { val x = X(o.optDouble("x")); val y = Y(o.optDouble("y"))
                        out.add(Op(shaky(listOf(x - 10 * d to y, x - 3 * d to y + 8 * d, x + 12 * d to y - 10 * d)), if (o.has("c")) col else GREEN, base * 1.3f)) }
                    "cross" -> { val x = X(o.optDouble("x")); val y = Y(o.optDouble("y"))
                        val p = shaky(listOf(x - 9 * d to y - 9 * d, x + 9 * d to y + 9 * d)); p.addPath(shaky(listOf(x + 9 * d to y - 9 * d, x - 9 * d to y + 9 * d)))
                        out.add(Op(p, if (o.has("c")) col else RED, base * 1.3f)) }
                    "ground" -> {
                        val y = Y(o.optDouble("y", 0.9 * k))
                        val p = shaky(listOf(X(0.0) to y, X(1.0) to y))
                        var x = X(0.02)
                        while (x < X(1.0)) { p.moveTo(x, y); p.lineTo(x - 7 * d, y + 8 * d); x += 16 * d }
                        out.add(Op(p, col, base))
                    }
                    "sea" -> {
                        val y = Y(o.optDouble("y", 0.94 * k))
                        val p = Path(); p.moveTo(X(0.0), y)
                        var x = X(0.0); var up = true
                        while (x < X(1.0)) { p.quadTo(x + 7 * d, if (up) y - 4 * d else y + 4 * d, x + 14 * d, y); x += 14 * d; up = !up }
                        out.add(Op(p, col, base))
                        label("Sea level (MSL)", X(0.01), y - 8 * d, col, 15f)
                    }
                    "runway" -> {
                        val a = o.optJSONArray("p") ?: continue
                        val x1 = X(a.optDouble(0)); val y = Y(a.optDouble(1)); val x2 = X(a.optDouble(2))
                        val p = shaky(listOf(x1 to y, x2 to y)); p.addPath(shaky(listOf(x1 to y + 6 * d, x2 to y + 6 * d)))
                        var x = x1 + 10 * d
                        while (x < x2 - 10 * d) { p.moveTo(x, y + 3 * d); p.lineTo(x + 8 * d, y + 3 * d); x += 18 * d }
                        out.add(Op(p, col, base))
                    }
                    "mountain" -> {
                        val a = o.optJSONArray("p") ?: continue
                        val x1 = X(a.optDouble(0)); val x2 = X(a.optDouble(1))
                        val gy = Y(o.optDouble("y", 0.9 * k)); val h = S(o.optDouble("h", 0.35))
                        val m = (x1 + x2) / 2
                        out.add(Op(shaky(listOf(x1 to gy, m - (x2 - x1) * 0.12f to gy - h * 0.7f, m to gy - h, m + (x2 - x1) * 0.18f to gy - h * 0.6f, x2 to gy)), col, base))
                    }
                    "cloud" -> {
                        val cx = X(o.optDouble("x")); val cy = Y(o.optDouble("y")); val s = (o.optDouble("s", 1.0) * 14 * d).toFloat()
                        val p = Path()
                        p.addPath(ring(cx - s, cy, s * 0.9f, overshoot = false)); p.addPath(ring(cx, cy - s * 0.5f, s * 1.1f, overshoot = false))
                        p.addPath(ring(cx + s * 1.1f, cy, s * 0.85f, overshoot = false))
                        out.add(Op(p, col, base * 0.9f))
                    }
                    "sun" -> {
                        val cx = X(o.optDouble("x")); val cy = Y(o.optDouble("y")); val r = 12 * d
                        val p = ring(cx, cy, r)
                        for (k in 0 until 8) { val a = k * Math.PI / 4; p.moveTo((cx + 1.5f * r * cos(a)).toFloat(), (cy + 1.5f * r * sin(a)).toFloat()); p.lineTo((cx + 2.1f * r * cos(a)).toFloat(), (cy + 2.1f * r * sin(a)).toFloat()) }
                        out.add(Op(p, if (o.has("c")) col else 0xFFD08A00.toInt(), base))
                    }
                    "plane" -> out.add(Op(plane(X(o.optDouble("x")), Y(o.optDouble("y")), (o.optDouble("s", 1.0).coerceIn(0.4, 3.0) * minOf(W, H) * 0.16).toFloat(),
                        o.optDouble("r", 0.0).toFloat(), o.optString("view", "side") == "top"), col, base))
                    "altimeter" -> altimeter(out, X(o.optDouble("x", 0.5 * k)), Y(o.optDouble("y", 0.5 * k)), S(o.optDouble("r", 0.3)),
                        o.optDouble("alt", 0.0), o.optString("set", "29.92"), col)
                    "gauge" -> gauge(out, X(o.optDouble("x", 0.5 * k)), Y(o.optDouble("y", 0.5 * k)), S(o.optDouble("r", 0.3)),
                        o.optDouble("min", 0.0), o.optDouble("max", 100.0), o.optDouble("v", 0.0), o.optString("t"), col)
                }
            }
            // Timing: a stroke takes time by its length, a word a moment; the whole drawing about 4–9 s.
            var at = 0L
            for (op in out) {
                op.start = at
                op.dur = if (op.text != null) (op.text.length * 14L).coerceIn(120L, 380L) else (op.len / d * 1.3f).toLong().coerceIn(90L, 420L)
                at += op.dur + 15L
            }
            ops = out
            builtFor = width
        }

        private fun plane(x: Float, y: Float, s: Float, r: Float, top: Boolean): Path {
            val p = Path()
            val m = android.graphics.Matrix()
            if (top) {
                // From above: fuselage, wings, tailplane.
                p.addPath(shaky(listOf(x to y - s * 0.55f, x to y + s * 0.6f)))
                p.addPath(shaky(listOf(x - s * 0.75f to y - s * 0.12f, x + s * 0.75f to y - s * 0.12f)))
                p.addPath(shaky(listOf(x - s * 0.28f to y + s * 0.52f, x + s * 0.28f to y + s * 0.52f)))
                m.setRotate(r, x, y)
            } else {
                // From the side, nose to the right: body, wing, tail fin, tailplane, propeller, wheels.
                val body = Path()
                body.moveTo(x + s * 0.62f, y)
                body.quadTo(x + s * 0.55f, y - s * 0.17f, x + s * 0.2f, y - s * 0.2f)
                body.lineTo(x - s * 0.15f, y - s * 0.18f)
                body.lineTo(x - s * 0.62f, y - s * 0.08f)
                body.lineTo(x - s * 0.66f, y - s * 0.36f)
                body.lineTo(x - s * 0.52f, y - s * 0.36f)
                body.lineTo(x - s * 0.38f, y - s * 0.1f)
                body.moveTo(x - s * 0.62f, y - s * 0.08f)
                body.lineTo(x - s * 0.6f, y + s * 0.02f)
                body.lineTo(x + s * 0.55f, y + s * 0.07f)
                body.quadTo(x + s * 0.66f, y + s * 0.05f, x + s * 0.62f, y)
                p.addPath(body)
                p.addPath(shaky(listOf(x - s * 0.2f to y - s * 0.02f, x + s * 0.28f to y - s * 0.04f)))
                p.addPath(shaky(listOf(x - s * 0.72f to y - s * 0.06f, x - s * 0.46f to y - s * 0.06f)))
                p.addPath(shaky(listOf(x + s * 0.66f to y - s * 0.2f, x + s * 0.66f to y + s * 0.2f)))
                p.addPath(shaky(listOf(x + s * 0.1f to y + s * 0.07f, x + s * 0.08f to y + s * 0.22f)))
                p.addCircle(x + s * 0.08f, y + s * 0.25f, s * 0.04f, Path.Direction.CW)
                m.setRotate(-r, x, y)
            }
            p.transform(m)
            return p
        }

        /** A true three-pointer: long hand the hundreds, short hand the thousands, thin hand the ten thousands. */
        private fun altimeter(out: ArrayList<Op>, cx: Float, cy: Float, r: Float, alt: Double, set: String, col: Int) {
            val p = ring(cx, cy, r)
            for (k in 0 until 50) {
                val a = Math.toRadians(k * 7.2 - 90)
                val l = if (k % 5 == 0) 0.84f else 0.91f
                p.moveTo((cx + r * l * cos(a)).toFloat(), (cy + r * l * sin(a)).toFloat()); p.lineTo((cx + r * 0.98f * cos(a)).toFloat(), (cy + r * 0.98f * sin(a)).toFloat())
            }
            out.add(Op(p, BLACK, 1.8f * d))
            for (n in 0..9) {
                val a = Math.toRadians(n * 36.0 - 90)
                out.add(Op(null, BLACK, 0f, text = "$n", tx = (cx + r * 0.7f * cos(a)).toFloat() - r * 0.06f, ty = (cy + r * 0.7f * sin(a)).toFloat() + r * 0.07f, size = r * 0.2f))
            }
            out.add(Op(null, BLACK, 0f, text = set, tx = cx + r * 0.25f, ty = cy + r * 0.08f, size = r * 0.13f))
            fun hand(fr: Double, len: Float, w: Float, tri: Boolean) {
                val a = Math.toRadians(fr * 360 - 90)
                val ex = (cx + len * r * cos(a)).toFloat(); val ey = (cy + len * r * sin(a)).toFloat()
                val h = Path(); h.moveTo(cx, cy); h.lineTo(ex, ey)
                if (tri) { val px = (-sin(a)).toFloat() * r * 0.07f; val py = cos(a).toFloat() * r * 0.07f
                    h.moveTo(ex + px, ey + py); h.lineTo(ex + (cos(a)).toFloat() * r * 0.1f, ey + (sin(a)).toFloat() * r * 0.1f); h.lineTo(ex - px, ey - py) }
                out.add(Op(h, col, w))
            }
            val a = alt.coerceIn(0.0, 99999.0)
            hand((a % 100000) / 100000.0, 0.9f, 1.2f * d, true)
            hand((a % 10000) / 10000.0, 0.5f, 4.2f * d, false)
            hand((a % 1000) / 1000.0, 0.82f, 2.2f * d, false)
            out.add(Op(Path().apply { addCircle(cx, cy, r * 0.05f, Path.Direction.CW) }, col, 2f * d))
            out.add(Op(null, col, 0f, text = String.format("%,d ft", a.toLong()), tx = cx - r * 0.45f, ty = cy + r * 1.32f, size = r * 0.2f, hl = true))
        }

        private fun gauge(out: ArrayList<Op>, cx: Float, cy: Float, r: Float, mn: Double, mx: Double, v: Double, t: String, col: Int) {
            val span = (mx - mn).takeIf { it > 0 } ?: 1.0
            val p = Path()
            p.addArc(RectF(cx - r, cy - r, cx + r, cy + r), 135f, 270f)
            for (k in 0..10) {
                val a = Math.toRadians(135.0 + k * 27)
                p.moveTo((cx + r * 0.86f * cos(a)).toFloat(), (cy + r * 0.86f * sin(a)).toFloat()); p.lineTo((cx + r * cos(a)).toFloat(), (cy + r * sin(a)).toFloat())
            }
            out.add(Op(p, BLACK, 1.8f * d))
            for (k in 0..10 step 5) {
                val a = Math.toRadians(135.0 + k * 27)
                val n = mn + span * k / 10
                out.add(Op(null, BLACK, 0f, text = if (n % 1.0 == 0.0) "${n.toLong()}" else String.format("%.1f", n),
                    tx = (cx + r * 0.62f * cos(a)).toFloat() - r * 0.15f, ty = (cy + r * 0.62f * sin(a)).toFloat() + r * 0.06f, size = r * 0.17f))
            }
            val a = Math.toRadians(135.0 + ((v - mn) / span).coerceIn(0.0, 1.0) * 270)
            out.add(Op(Path().apply { moveTo(cx, cy); lineTo((cx + r * 0.8f * cos(a)).toFloat(), (cy + r * 0.8f * sin(a)).toFloat()) }, col, 2.6f * d))
            out.add(Op(null, col, 0f, text = (if (v % 1.0 == 0.0) "${v.toLong()}" else "$v") + if (t.isNotEmpty()) " $t" else "",
                tx = cx - r * 0.4f, ty = cy + r * 0.55f, size = r * 0.2f, hl = true))
        }

        override fun onDraw(c: Canvas) {
            if (builtFor != width) { build(); t0 = SystemClock.uptimeMillis() }
            val now = SystemClock.uptimeMillis() - t0
            var busy = false
            val seg = Path()
            for (op in ops) {
                if (now < op.start) { busy = true; break }
                val f = ((now - op.start).toFloat() / op.dur).coerceIn(0f, 1f)
                if (f < 1f) busy = true
                if (op.text != null) {
                    txt.textSize = op.size; txt.color = op.colour
                    val shown = op.text.substring(0, (op.text.length * f).toInt().coerceAtLeast(if (f > 0f) 1 else 0))
                    if (op.hl && shown.isNotEmpty()) {
                        val w = txt.measureText(op.text)
                        c.drawRoundRect(op.tx - 3 * d, op.ty - op.size * 0.85f, op.tx + w * f + 3 * d, op.ty + op.size * 0.25f, 4 * d, 4 * d, mark)
                    }
                    c.drawText(shown, op.tx, op.ty, txt)
                    continue
                }
                val path = op.path ?: continue
                pen.color = op.colour; pen.strokeWidth = op.width
                pen.pathEffect = if (op.dashed) DashPathEffect(floatArrayOf(9 * d, 7 * d), 0f) else null
                if (f >= 1f) { c.drawPath(path, pen); continue }
                // Part way: only as much of the stroke as the pen has travelled.
                seg.reset()
                val m = PathMeasure(path, false)
                var left = op.len * f
                do {
                    val l = m.length
                    if (left <= 0f) break
                    m.getSegment(0f, minOf(l, left), seg, true)
                    left -= l
                } while (m.nextContour())
                c.drawPath(seg, pen)
            }
            if (busy) postInvalidateOnAnimation()
        }
    }
}
