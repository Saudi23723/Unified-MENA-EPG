package com.saudi.privatevault

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * The pens laid out on a floating tray, as on an iPad: each drawn as the thing it is, with its own colour at the tip, and
 * the one in use standing higher. The tray is dragged by its grip to any edge of the screen and stays there.
 */
@SuppressLint("ViewConstructor")
class PenTray(ctx: Context) : FrameLayout(ctx) {
    enum class Edge { BOTTOM, LEFT, RIGHT, TOP; val upright get() = this == LEFT || this == RIGHT }
    enum class Kind(val tool: Tool, val label: Int, val key: String) {
        PEN(Tool.PEN, R.string.pen_pen, "pen"), PENCIL(Tool.PEN, R.string.pen_pencil, "pencil"), FELT(Tool.PEN, R.string.pen_felt, "felt"),
        MARKER(Tool.HIGHLIGHT, R.string.pen_highlight, "marker"), ERASER(Tool.ERASER, R.string.pen_eraser, ""), LASSO(Tool.SELECT, R.string.pen_select, "")
    }

    var edge = Edge.BOTTOM; private set
    /** The tool in use; null while a shape or the text tool is. */
    var kind: Kind? = Kind.PEN
    var shape: Tool? = null
    var neon = false
    var colorOf: (Kind) -> Int = { Color.BLACK }
    /** The colours beside the pens, and the one in use. */
    var wells: () -> List<Int> = { emptyList() }
    var color = Color.BLACK

    var onKind: (Kind, again: Boolean, View) -> Unit = { _, _, _ -> }
    var onShapes: (View) -> Unit = {}
    var onText: () -> Unit = {}
    /** Straight lines only, on and off; and the card of instruments. */
    var onStraight: () -> Unit = {}
    var onTools: (View) -> Unit = {}
    var straight = false
    var tools = false
    /** What of the screen's edges is taken by bars. */
    var clear = android.graphics.Rect()
    /** Folded away: only the pen in hand is left, a small disc that lies wherever it was dragged and opens the tray again. */
    var small = false; private set
    var onFold: () -> Unit = {}
    /** Where the disc lies, in parts of the screen. */
    var spot: FloatArray? = null
    var onSpot: (FloatArray) -> Unit = {}
    fun fold(on: Boolean) { if (on == small) return; small = on; dock(edge); alpha = 0f; scaleX = 0.9f; scaleY = 0.9f; animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start(); onFold() }
    var onColor: (Int) -> Unit = {}
    var onWheel: (View) -> Unit = {}
    var onUndo: () -> Unit = {}
    var onRedo: () -> Unit = {}
    var onMore: (View) -> Unit = {}
    var onDone: () -> Unit = {}
    /** Dragged to another edge. */
    var onDock: (Edge) -> Unit = {}

    private val pens = HashMap<Kind, Instrument>(); private val dots = ArrayList<Well>()
    private var undo: ImageButton? = null; private var redo: ImageButton? = null; private var shapes: ImageButton? = null; private var letter: ImageButton? = null; private var level: ImageButton? = null; private var kit: ImageButton? = null
    private fun dp(v: Number) = Glass.dp(context, v)

    init { layoutDirection = LAYOUT_DIRECTION_LTR; elevation = dp(10).toFloat(); isClickable = true; clipToOutline = true }

    /** Lays the tray out for an edge. */
    fun dock(to: Edge) {
        edge = to; removeAllViews(); pens.clear(); dots.clear(); face = null; undo = null; redo = null; shapes = null; letter = null; level = null; kit = null
        if (small) { disc(); return }
        background = Glass.pill(context, 26)
        val up = to.upright; val thick = dp(72)
        val row = LinearLayout(context).apply { orientation = if (up) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            if (up) setPadding(0, dp(10), 0, dp(10)) else setPadding(dp(10), 0, dp(10), 0) }
        fun put(v: View, long: Int) = row.addView(v, if (up) LinearLayout.LayoutParams(thick, dp(long)) else LinearLayout.LayoutParams(dp(long), thick))
        fun line() = row.addView(View(context).apply { setBackgroundColor(Glass.edge) }, (if (up) LinearLayout.LayoutParams(dp(36), dp(1)) else LinearLayout.LayoutParams(dp(1), dp(36))).apply { if (up) setMargins(0, dp(8), 0, dp(8)) else setMargins(dp(8), 0, dp(8), 0) })
        // Two small keys share the tray's thickness.
        fun pair(a: View, b: View) { val g = LinearLayout(context).apply { orientation = if (up) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; gravity = Gravity.CENTER }
            for (v in listOf(a, b)) g.addView(v, LinearLayout.LayoutParams(dp(34), dp(34))); put(g, 38) }
        fun key(icon: Int, label: Int, go: (View) -> Unit) = Glass.button(context, icon, label, 34, 7, go)
        undo = key(R.drawable.ic_undo, R.string.pen_undo) { onUndo() }; redo = key(R.drawable.ic_redo, R.string.pen_redo) { onRedo() }; pair(undo!!, redo!!); line()
        for (k in Kind.values()) put(Instrument(context, k).also { pens[k] = it; it.setOnClickListener { v -> onKind(k, kind == k, v) }; it.setOnLongClickListener { v -> onKind(k, true, v); true } }, 44)
        line()
        // The colours in two rows, the wheel of all colours last.
        val grid = LinearLayout(context).apply { orientation = if (up) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        for (i in 0 until 4) { val two = LinearLayout(context).apply { orientation = if (up) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
            for (j in 0 until 2) { val n = i * 2 + j; two.addView(Well(context).also { w -> dots += w; w.wheel = n == 7; w.contentDescription = context.getString(R.string.pen_color); w.setOnClickListener { v -> if (w.wheel) onWheel(v) else onColor(w.color) } }, LinearLayout.LayoutParams(dp(32), dp(32))) }
            grid.addView(two) }
        put(grid, 132); line()
        shapes = key(R.drawable.ic_tool_shapes, R.string.pen_shapes) { onShapes(it) }; letter = key(R.drawable.ic_tool_text, R.string.pen_text) { onText() }; pair(shapes!!, letter!!)
        level = key(R.drawable.ic_tool_straight, R.string.pen_straight) { onStraight() }; kit = key(R.drawable.ic_ruler, R.string.pen_tools) { onTools(it) }; pair(level!!, kit!!)
        val done = key(R.drawable.ic_check, R.string.pen_done) { onDone() }.apply { background = Glass.round(Glass.ACCENT); imageTintList = android.content.res.ColorStateList.valueOf(-1); setPadding(dp(6), dp(6), dp(6), dp(6)) }
        pair(key(R.drawable.ic_more, R.string.pen_more) { onMore(it) }, key(R.drawable.ic_pen_fold, R.string.pen_fold) { fold(true) })
        put(FrameLayout(context).apply { addView(done, LayoutParams(dp(30), dp(30), Gravity.CENTER)) }, 40)
        val roll: FrameLayout = if (up) ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(row) } else HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        // The grip lies on the side towards the page.
        val grip = object : View(context) { override fun onDraw(c: Canvas) { val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Glass.dim; alpha = 130 }
            val a = dp(18).toFloat(); val b = dp(2).toFloat(); val x = width / 2f; val y = height / 2f; if (up) c.drawRoundRect(x - b, y - a, x + b, y + a, b, b, p) else c.drawRoundRect(x - a, y - b, x + a, y + b, b, b, p) } }
        grip.contentDescription = context.getString(R.string.pen_move); grip.setOnTouchListener(Drag())
        val g = dp(16)
        if (up) { addView(roll, LayoutParams(thick, -2).apply { if (to == Edge.LEFT) rightMargin = g else leftMargin = g; gravity = Gravity.CENTER_VERTICAL }); addView(grip, LayoutParams(g, dp(120), (if (to == Edge.LEFT) Gravity.RIGHT else Gravity.LEFT) or Gravity.CENTER_VERTICAL)) }
        else { addView(roll, LayoutParams(-2, thick).apply { if (to == Edge.TOP) bottomMargin = g else topMargin = g; gravity = Gravity.CENTER_HORIZONTAL }); addView(grip, LayoutParams(dp(120), g, (if (to == Edge.TOP) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL)) }
        val m = dp(8)
        layoutParams = LayoutParams(-2, -2, when (to) { Edge.BOTTOM -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; Edge.TOP -> Gravity.TOP or Gravity.CENTER_HORIZONTAL; Edge.LEFT -> Gravity.LEFT or Gravity.CENTER_VERTICAL; Edge.RIGHT -> Gravity.RIGHT or Gravity.CENTER_VERTICAL }).apply { setMargins(m + clear.left, m + clear.top, m + clear.right, m + clear.bottom) }
        // In the middle of what is left free: a layout moves what it centres by the whole of a margin, not by half.
        homeX = if (up) 0f else (clear.right - clear.left) / 2f; homeY = if (up) (clear.bottom - clear.top) / 2f else 0f
        translationX = homeX; translationY = homeY; paint()
    }
    /** Where the tray rests, off the place its layout gives it. */
    private var homeX = 0f
    private var homeY = 0f

    /** How much of its edge the tray takes. */
    val depth get() = if (small) 0 else dp(72 + 16 + 14)

    private var face: FrameLayout? = null
    /** The tray folded: the pen in hand on a disc. A tap brings the tray back; dragged, it lies where it is let go. */
    @SuppressLint("ClickableViewAccessibility") private fun disc() {
        val s = dp(60); background = Glass.pill(context, 30)
        face = FrameLayout(context).also { addView(it, LayoutParams(s, s)) }
        contentDescription = context.getString(R.string.pen_unfold)
        layoutParams = LayoutParams(s, s, Gravity.TOP or Gravity.LEFT); translationX = 0f; translationY = 0f
        val at = spot ?: when (edge) { Edge.BOTTOM -> floatArrayOf(0f, 1f); Edge.TOP -> floatArrayOf(0f, 0f); Edge.LEFT -> floatArrayOf(0f, 0.8f); Edge.RIGHT -> floatArrayOf(1f, 0.8f) }
        fun room(): FloatArray { val p = parent as? View ?: return floatArrayOf(0f, 0f, 1f, 1f); val m = dp(8); return floatArrayOf((clear.left + m).toFloat(), (clear.top + m).toFloat(), (p.width - clear.right - m - s).toFloat(), (p.height - clear.bottom - m - s).toFloat()) }
        fun lay() { val r = room(); x = r[0] + at[0] * (r[2] - r[0]); y = r[1] + at[1] * (r[3] - r[1]) }
        lay(); post { if (small) lay() }
        val slop = dp(8); var sx = 0f; var sy = 0f; var ox = 0f; var oy = 0f; var moved = false
        face!!.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = x; oy = y; moved = false; parent.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_MOVE -> { if (Math.hypot((e.rawX - sx).toDouble(), (e.rawY - sy).toDouble()) > slop) moved = true
                    if (moved) { val r = room(); x = (ox + e.rawX - sx).coerceIn(r[0], maxOf(r[0], r[2])); y = (oy + e.rawY - sy).coerceIn(r[1], maxOf(r[1], r[3])) } }
                MotionEvent.ACTION_UP -> if (moved) { val r = room(); spot = floatArrayOf(((x - r[0]) / (r[2] - r[0])).coerceIn(0f, 1f), ((y - r[1]) / (r[3] - r[1])).coerceIn(0f, 1f)).also { onSpot(it) } } else fold(false)
            }
            true
        }
        paint()
    }

    fun canUndo(u: Boolean, r: Boolean) { undo?.alpha = if (u) 1f else 0.3f; redo?.alpha = if (r) 1f else 0.3f }

    /** Shows what is in use now. */
    fun paint() {
        face?.let { f -> f.removeAllViews(); val k = kind
            if (k != null) f.addView(Instrument(context, k).also { it.set(true, colorOf(k), neon && k == Kind.PEN) }, LayoutParams(-1, -1))
            else f.addView(android.widget.ImageView(context).apply { setImageResource(icon(shape)); imageTintList = android.content.res.ColorStateList.valueOf(color or 0xFF000000.toInt()); setPadding(dp(17), dp(17), dp(17), dp(17)) }, LayoutParams(-1, -1))
            return }
        for ((k, v) in pens) v.set(k == kind, colorOf(k), neon && k == Kind.PEN)
        val list = wells(); dots.forEachIndexed { i, w -> if (!w.wheel) { val c = list.getOrNull(i); w.visibility = if (c == null) INVISIBLE else VISIBLE; if (c != null) { w.color = c; w.on = c == color } } else w.on = color !in list; w.invalidate() }
        shapes?.let { it.background = Glass.ripple(dp(17).toFloat(), shape != null && shape != Tool.TEXT); it.setImageResource(if (shape == null || shape == Tool.TEXT) R.drawable.ic_tool_shapes else icon(shape)) }
        letter?.background = Glass.ripple(dp(17).toFloat(), shape == Tool.TEXT)
        fun lit(b: ImageButton?, on: Boolean) = b?.let { it.background = Glass.ripple(dp(17).toFloat(), on); it.isSelected = on; it.imageTintList = android.content.res.ColorStateList.valueOf(if (on) Glass.ACCENT else Glass.ink) }
        lit(level, straight); lit(kit, tools)
    }
    private fun icon(s: Tool?) = when (s) { Tool.LINE -> R.drawable.ic_tool_line; Tool.ARROW -> R.drawable.ic_tool_arrow; Tool.RECT -> R.drawable.ic_tool_rect; Tool.OVAL -> R.drawable.ic_tool_oval; Tool.TEXT -> R.drawable.ic_tool_text; Tool.CORNER -> R.drawable.ic_tool_corner; Tool.POLY -> R.drawable.ic_tool_poly; else -> R.drawable.ic_tool_plane }

    private inner class Drag : OnTouchListener {
        var x = 0f; var y = 0f
        @SuppressLint("ClickableViewAccessibility") override fun onTouch(v: View, e: MotionEvent): Boolean {
            val p = parent as? View ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x = e.rawX; y = e.rawY; parent.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_MOVE -> { translationX = homeX + e.rawX - x; translationY = homeY + e.rawY - y }
                MotionEvent.ACTION_UP -> { val o = IntArray(2); p.getLocationOnScreen(o); val fx = (e.rawX - o[0]) / p.width; val fy = (e.rawY - o[1]) / p.height
                    val to = listOf(Edge.LEFT to fx, Edge.RIGHT to 1 - fx, Edge.TOP to fy, Edge.BOTTOM to 1 - fy).minByOrNull { it.second }!!.first
                    if (to == edge) animate().translationX(homeX).translationY(homeY).setDuration(180).start() else { dock(to); alpha = 0f; animate().alpha(1f).setDuration(200).start(); onDock(to) } }
                MotionEvent.ACTION_CANCEL -> animate().translationX(homeX).translationY(homeY).setDuration(180).start()
            }
            return true
        }
    }

    /** A colour to choose; the last one is the wheel with all of them. */
    private class Well(ctx: Context) : View(ctx) {
        var color = 0; var on = false; var wheel = false
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val d = resources.displayMetrics.density
        override fun onDraw(c: Canvas) {
            val x = width / 2f; val y = height / 2f; val r = 11 * d
            p.style = Paint.Style.FILL
            if (wheel) { p.color = -1; p.shader = SweepGradient(x, y, intArrayOf(0xFFFF3B30.toInt(), 0xFFFFCC00.toInt(), 0xFF34C759.toInt(), 0xFF32ADE6.toInt(), 0xFF5856D6.toInt(), 0xFFFF2D55.toInt(), 0xFFFF3B30.toInt()), null) } else p.color = color or 0xFF000000.toInt()
            c.drawCircle(x, y, if (on) r - 1.5f * d else r, p); p.shader = null
            p.style = Paint.Style.STROKE
            if (on) { p.color = if (Glass.light) Glass.ACCENT else -1; p.strokeWidth = 2 * d; c.drawCircle(x, y, r + 1.5f * d, p) } else { p.color = Glass.edge; p.strokeWidth = d; c.drawCircle(x, y, r, p) }
        }
    }

    /** One pen, drawn standing on its end with the tip up, and turned to point at the page from whichever edge it lies on. */
    @SuppressLint("ViewConstructor")
    private inner class Instrument(ctx: Context, val kind: Kind) : View(ctx) {
        private var on = false; private var ink = Color.BLACK; private var glow = false; private var lift = 0f; private var move: ValueAnimator? = null
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val path = Path(); private val d = resources.displayMetrics.density
        init { contentDescription = ctx.getString(kind.label); tooltipText = null }
        fun set(now: Boolean, color: Int, neon: Boolean) {
            ink = color or 0xFF000000.toInt(); glow = neon; isSelected = now
            if (now != on) { on = now; move?.cancel(); move = ValueAnimator.ofFloat(lift, if (now) 1f else 0f).apply { duration = 240; interpolator = OvershootInterpolator(1.4f); addUpdateListener { lift = it.animatedValue as Float; invalidate() }; start() } }
            invalidate()
        }
        /** A round barrel, lit from the left. */
        private fun barrel(c: Canvas, l: Float, t: Float, r: Float, b: Float, light: Int, mid: Int, dark: Int) {
            p.style = Paint.Style.FILL; p.color = -1; p.shader = LinearGradient(l, 0f, r, 0f, intArrayOf(mid, light, mid, dark), floatArrayOf(0f, 0.3f, 0.62f, 1f), Shader.TileMode.CLAMP); c.drawRect(l, t, r, b, p); p.shader = null }
        private fun shade(k: Float) = Color.rgb((Color.red(ink) * k).toInt().coerceIn(0, 255), (Color.green(ink) * k).toInt().coerceIn(0, 255), (Color.blue(ink) * k).toInt().coerceIn(0, 255))
        private fun band(c: Canvas, l: Float, t: Float, r: Float, b: Float) = barrel(c, l, t, r, b, mix(ink, -1, 0.35f), ink, shade(0.7f))
        private fun mix(a: Int, b: Int, k: Float) = Color.rgb((Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt())
        private fun cone(c: Canvas, x: Float, top: Float, half0: Float, bottom: Float, half1: Float, light: Int, mid: Int, dark: Int) {
            path.reset(); path.moveTo(x - half0, top); path.lineTo(x + half0, top); path.lineTo(x + half1, bottom); path.lineTo(x - half1, bottom); path.close()
            p.style = Paint.Style.FILL; p.color = -1; p.shader = LinearGradient(x - half1, 0f, x + half1, 0f, intArrayOf(mid, light, mid, dark), floatArrayOf(0f, 0.3f, 0.62f, 1f), Shader.TileMode.CLAMP); c.drawPath(path, p); p.shader = null }

        override fun onDraw(c: Canvas) {
            // Drawn as if the tray lay at the foot of the screen, then turned.
            val long = if (edge.upright) width.toFloat() else height.toFloat(); val wide = if (edge.upright) height.toFloat() else width.toFloat()
            c.save(); c.translate(width / 2f, height / 2f); c.rotate(when (edge) { Edge.BOTTOM -> 0f; Edge.LEFT -> 90f; Edge.TOP -> 180f; Edge.RIGHT -> -90f }); c.translate(-wide / 2f, -long / 2f)
            c.scale(d, d); val x = wide / d / 2f; val end = long / d + 12f; c.translate(0f, 21f - 14f * lift)
            val white = intArrayOf(0xFFFFFFFF.toInt(), 0xFFECECEF.toInt(), 0xFFB9B9BF.toInt()); val h = 9.5f
            // A thin line round it all, so that a white pen shows on a white tray.
            p.style = Paint.Style.FILL; p.color = 0x24000000; c.drawRoundRect(x - h - 1, 19f, x + h + 1, end, 2f, 2f, p)
            when (kind) {
                Kind.PEN -> { if (glow) { for (i in 3 downTo 1) { p.color = (ink and 0xFFFFFF) or 0x40000000; c.drawCircle(x, 3f, 3f + 3 * i, p) } }
                    cone(c, x, 1f, 1.3f, 8f, 3.4f, mix(ink, -1, .3f), ink, shade(.7f)); cone(c, x, 7f, 3.2f, 21f, h, 0xFFF4F4F6.toInt(), 0xFFC7C7CC.toInt(), 0xFF8E8E93.toInt()); barrel(c, x - h, 21f, x + h, end, white[0], white[1], white[2]); band(c, x - h, 31f, x + h, 36f) }
                Kind.PENCIL -> { cone(c, x, 9f, 3.1f, 24f, h, 0xFFF6DDB8.toInt(), 0xFFE8C795.toInt(), 0xFFC49A63.toInt()); cone(c, x, 1f, .8f, 9.5f, 3.3f, mix(ink, -1, .25f), ink, shade(.7f))
                    // Six flat sides.
                    for ((i, col) in intArrayOf(0xFFFFC93C.toInt(), 0xFFFFD866.toInt(), 0xFFE5A800.toInt()).withIndex()) { p.color = col; val w = 2 * h / 3; c.drawRect(x - h + i * w, 23f, x - h + (i + 1) * w, end, p); c.drawCircle(x - h + (i + .5f) * w, 23.4f, w / 2, p) }
                    band(c, x - h, 40f, x + h, 44f) }
                Kind.FELT -> { p.style = Paint.Style.FILL; p.color = ink; c.drawRoundRect(x - 3.6f, 1f, x + 3.6f, 14f, 3.6f, 3.6f, p); cone(c, x, 9f, 5f, 20f, h, 0xFF5A5A5F.toInt(), 0xFF3A3A3C.toInt(), 0xFF1C1C1E.toInt()); band(c, x - h, 20f, x + h, 27f); barrel(c, x - h, 27f, x + h, end, 0xFF6A6A6F.toInt(), 0xFF48484A.toInt(), 0xFF2C2C2E.toInt()) }
                Kind.MARKER -> { path.reset(); path.moveTo(x - 5f, 7f); path.lineTo(x + 5f, 1f); path.lineTo(x + 5f, 16f); path.lineTo(x - 5f, 16f); path.close(); p.style = Paint.Style.FILL; p.color = ink; c.drawPath(path, p)
                    cone(c, x, 13f, 6.4f, 22f, h + 1, 0xFFFFFFFF.toInt(), 0xFFE0E0E4.toInt(), 0xFFA9A9AF.toInt()); barrel(c, x - h - 1, 22f, x + h + 1, end, white[0], white[1], white[2]); band(c, x - h - 1, 28f, x + h + 1, 42f) }
                Kind.ERASER -> { p.style = Paint.Style.FILL; p.color = -1; p.shader = LinearGradient(x - h, 0f, x + h, 0f, intArrayOf(0xFFF5A3B5.toInt(), 0xFFFFC9D5.toInt(), 0xFFF08FA5.toInt(), 0xFFD4748B.toInt()), floatArrayOf(0f, .3f, .62f, 1f), Shader.TileMode.CLAMP)
                    c.drawRoundRect(x - h, 3f, x + h, 34f, 7f, 7f, p); p.shader = null; barrel(c, x - h, 22f, x + h, end, 0xFFF9F9FB.toInt(), 0xFFD1D1D6.toInt(), 0xFF8E8E93.toInt()); p.color = 0x33000000; for (i in 0 until 3) c.drawRect(x - h, 25f + i * 3, x + h, 26f + i * 3, p) }
                Kind.LASSO -> { p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = Glass.ACCENT; p.pathEffect = DashPathEffect(floatArrayOf(3.4f, 2.2f), 0f); c.drawOval(RectF(x - 8f, 1f, x + 8f, 15f), p); p.pathEffect = null; c.drawLine(x, 15f, x, 20f, p)
                    cone(c, x, 17f, 3.2f, 25f, h, 0xFFF4F4F6.toInt(), 0xFFC7C7CC.toInt(), 0xFF8E8E93.toInt()); barrel(c, x - h, 25f, x + h, end, white[0], white[1], white[2]); barrel(c, x - h, 32f, x + h, 36f, 0xFF64B1FF.toInt(), Glass.ACCENT, 0xFF0060C0.toInt()) }
            }
            c.restore()
        }
    }
}
