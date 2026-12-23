package com.saudi.privatevault

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Ink over any screen, with a floating tool palette as iPadOS has it: a dark rounded capsule that
 * can be dragged anywhere, holding the tools (hand, pen, marker, pencil, eraser, ruler, airplane
 * stamp, fading neon), the colour, undo, clear and done. The hand lets the screen underneath work; any
 * other tool writes on a clear sheet over it.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class InkSheet(ctx: Context) : View(ctx) {
    enum class Tool { HAND, PEN, MARKER, PENCIL, ERASER, RULER, PLANE, NEON, NEON_FADE, HILINE, SHAPE, MEASURE, POLY, POINT, MOVE }
    enum class Shape { LINE, ARROW, RECT, OVAL, TRIANGLE }

    private class Mark(val tool: Tool, val color: Int, val pts: ArrayList<Float>, var t: Long = 0L, var w: Float = 1f,
                       var shape: Shape? = null, var open: Boolean = false)

    /** Points numbered 1, 2, 3…, and the lengths and courses written on lines; off, just the dots and lines. */
    var numbers = true

    /** The shape the shape tool draws. */
    var shape = Shape.LINE
    /** Screen pixels to a nautical mile, once a measured line has been told its length; 0 until then. */
    var pxPerNm = 0f
    /** Called as a stroke begins, so the open tray gets out of the way. */
    var onBegin: (() -> Unit)? = null
    /** Asks for the real length of a measured line, to set the scale (the palette shows the question). */
    var onScale: ((Float) -> Unit)? = null

    var tool = Tool.PEN
    var color = 0xFFFF3B30.toInt()
    /** The pen's size: small, medium, large (a factor on every tool's width). */
    var size = 1f
    /** True while the ruler is sitting on a clean angle, so the tap is felt once, not continuously. */
    private var wasLevel = false
    private val marks = ArrayList<Mark>()
    private val undone = ArrayList<Mark>()
    private var cur: Mark? = null
    private val d = ctx.resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tx = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f * ctx.resources.displayMetrics.density; isFakeBoldText = true }

    /** Holding still at the end of a stroke straightens it into the shape it was meant to be. */
    private var stillX = 0f
    private var stillY = 0f
    private var held = false
    private val snap = Runnable { cur?.let { m -> if (recognize(m)) { held = true; tick(); invalidate() } } }
    /** The pen's side button (or its eraser end) rubs out, whatever tool is in the hand. */
    private var rubbing = false

    private fun tick() = try {
        performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP, android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING)
    } catch (e: Exception) { false }

    private fun stylusErase(e: MotionEvent) = Stylus.erasing(e)

    /** Ends the line being drawn with the line tool, so the next tap starts a new one. */
    fun endPoly() { marks.lastOrNull()?.let { if (it.tool == Tool.POLY) it.open = false }; invalidate() }

    /**
     * Moves every mark with the picture under it: [m] takes the screen as it was to the screen as it
     * is now (a zoom or a slide of the picture), so what was written stays on what it was written on.
     */
    fun transform(m: android.graphics.Matrix) {
        val v = FloatArray(9); m.getValues(v)
        val k = Math.hypot(v[0].toDouble(), v[3].toDouble()).toFloat()
        for (mk in marks) {
            val n = if (mk.tool == Tool.PLANE) 2 else mk.pts.size - mk.pts.size % 2
            val a = FloatArray(n) { mk.pts[it] }
            m.mapPoints(a)
            for (i in 0 until n) mk.pts[i] = a[i]
            mk.w *= k
        }
        if (pxPerNm > 0) pxPerNm *= k
        invalidate()
    }

    /** The marks in the picture's own pixels ([toImage] takes the screen to the picture), to keep with it. */
    fun exportMarks(toImage: android.graphics.Matrix): org.json.JSONObject {
        val v = FloatArray(9); toImage.getValues(v)
        val k = Math.hypot(v[0].toDouble(), v[3].toDouble()).toFloat()
        val a = org.json.JSONArray()
        for (mk in marks) {
            if (mk.tool == Tool.NEON_FADE) continue
            val n = if (mk.tool == Tool.PLANE) 2 else mk.pts.size - mk.pts.size % 2
            val q = FloatArray(n) { mk.pts[it] }
            toImage.mapPoints(q)
            val pts = org.json.JSONArray()
            for (i in mk.pts.indices) pts.put((if (i < n) q[i] else mk.pts[i]).toDouble())
            a.put(org.json.JSONObject().put("tool", mk.tool.name).put("c", mk.color).put("w", (mk.w * k).toDouble())
                .put("s", mk.shape?.name ?: "").put("p", pts))
        }
        return org.json.JSONObject().put("m", a).put("nm", (pxPerNm * k).toDouble())
    }

    /** Puts kept marks back over the picture ([toScreen] takes the picture to the screen as it is now). */
    fun importMarks(o: org.json.JSONObject?, toScreen: android.graphics.Matrix) {
        marks.clear(); undone.clear()
        if (o == null) { invalidate(); return }
        val v = FloatArray(9); toScreen.getValues(v)
        val k = Math.hypot(v[0].toDouble(), v[3].toDouble()).toFloat()
        val a = o.optJSONArray("m")
        if (a != null) for (i in 0 until a.length()) {
            val j = a.optJSONObject(i) ?: continue
            val tl = try { Tool.valueOf(j.optString("tool")) } catch (e: Exception) { continue }
            val pa = j.optJSONArray("p") ?: continue
            val raw = FloatArray(pa.length()) { pa.optDouble(it).toFloat() }
            val n = if (tl == Tool.PLANE) 2 else raw.size - raw.size % 2
            val q = raw.copyOf(n); toScreen.mapPoints(q)
            val pts = ArrayList<Float>()
            for (x in raw.indices) pts.add(if (x < n) q[x] else raw[x])
            val sh = j.optString("s").takeIf { it.isNotEmpty() }?.let { try { Shape.valueOf(it) } catch (e: Exception) { null } }
            marks.add(Mark(tl, j.optInt("c"), pts, w = j.optDouble("w", 1.0).toFloat() * k, shape = sh))
        }
        val nm = o.optDouble("nm", 0.0).toFloat()
        if (nm > 0) pxPerNm = nm * k
        invalidate()
    }

    fun undo() { marks.removeLastOrNull()?.let { undone.add(it) }; invalidate() }
    fun clear() { marks.clear(); undone.clear(); invalidate() }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) rubbing = stylusErase(e)
        else if (e.actionMasked == MotionEvent.ACTION_MOVE && !rubbing && stylusErase(e)) { rubbing = true; cur = null; removeCallbacks(snap) }
        if (tool == Tool.HAND && !rubbing) return false
        val x = e.x; val y = e.y
        if (rubbing) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); erase(x, y) }
                MotionEvent.ACTION_MOVE -> erase(x, y)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> rubbing = false
            }
            invalidate()
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onBegin?.invoke()
                parent?.requestDisallowInterceptTouchEvent(true)
                stillX = x; stillY = y; held = false
                when (tool) {
                    Tool.ERASER -> erase(x, y)
                    Tool.MEASURE -> {
                        // A tap on a measured line's middle asks how long it really is, to set the scale.
                        val hit = marks.lastOrNull { m -> m.tool == Tool.MEASURE && m.pts.size >= 4 &&
                            Math.hypot(((m.pts[0] + m.pts[2]) / 2 - x).toDouble(), ((m.pts[1] + m.pts[3]) / 2 - y).toDouble()) < 26 * d }
                        if (hit != null) {
                            onScale?.invoke(Math.hypot((hit.pts[2] - hit.pts[0]).toDouble(), (hit.pts[3] - hit.pts[1]).toDouble()).toFloat())
                            cur = null
                        } else cur = Mark(Tool.MEASURE, color, arrayListOf(x, y, x, y), w = size).also { marks.add(it); undone.clear() }
                    }
                    Tool.POLY -> {
                        // Each tap adds a point to the line being drawn; a tap on its last point ends it.
                        val m = marks.lastOrNull()?.takeIf { it.tool == Tool.POLY && it.open }
                        if (m != null && m.pts.size >= 2 && Math.hypot((m.pts[m.pts.size - 2] - x).toDouble(), (m.pts[m.pts.size - 1] - y).toDouble()) < 18 * d) {
                            m.open = false; cur = null
                        } else if (m != null) { m.pts.add(x); m.pts.add(y); cur = m }
                        else cur = Mark(Tool.POLY, color, arrayListOf(x, y), w = size, open = true).also { marks.add(it); undone.clear() }
                    }
                    // A point: a dot where the finger lands, numbered in turn when numbers are on.
                    Tool.POINT -> { marks.add(Mark(Tool.POINT, color, arrayListOf(x, y, (marks.count { it.tool == Tool.POINT } + 1).toFloat()), w = size)); undone.clear() }
                    // Move: the nearest mark under the finger is picked up and follows it.
                    Tool.MOVE -> { moving = marks.lastOrNull { m -> near(m, x, y) < 28 * d }; mx = x; my = y; if (moving != null) tick() }
                    Tool.SHAPE, Tool.HILINE -> cur = Mark(tool, color, arrayListOf(x, y, x, y), w = size,
                        shape = if (tool == Tool.SHAPE) shape else null).also { marks.add(it); undone.clear() }
                    Tool.PLANE -> { marks.add(Mark(Tool.PLANE, color, arrayListOf(x, y, 0f), w = size)); undone.clear() }
                    else -> { cur = Mark(tool, color, arrayListOf(x, y), w = size).also { marks.add(it); undone.clear() } }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                when (tool) {
                    Tool.ERASER -> erase(x, y)
                    Tool.MEASURE, Tool.SHAPE -> cur?.let { m -> if (m.pts.size >= 4) { m.pts[2] = x; m.pts[3] = y } }
                    Tool.MOVE -> moving?.let { m ->
                        val dx = x - mx; val dy = y - my
                        val n = if (m.tool == Tool.PLANE || m.tool == Tool.POINT) 2 else m.pts.size - m.pts.size % 2
                        var i = 0
                        while (i + 1 < n) { m.pts[i] += dx; m.pts[i + 1] += dy; i += 2 }
                        mx = x; my = y
                    }
                    Tool.POINT -> {}
                    Tool.POLY -> cur?.let { m -> if (m.pts.size >= 2) { m.pts[m.pts.size - 2] = x; m.pts[m.pts.size - 1] = y } }
                    // The straight highlighter: a bar from where it starts to the finger, laid level when it
                    // is nearly level, as one runs it under a line of text.
                    Tool.HILINE -> cur?.let { m ->
                        val ang = Math.toDegrees(Math.atan2((y - m.pts[1]).toDouble(), (x - m.pts[0]).toDouble()))
                        val level = Math.abs(ang) < 9 || Math.abs(ang) > 171
                        m.pts[2] = x; m.pts[3] = if (level) m.pts[1] else y
                        if (level != wasLevel) { wasLevel = level; if (level) tick() }
                    }
                    // The airplane stamp turns toward the drag.
                    Tool.PLANE -> marks.lastOrNull()?.let { m -> m.pts[2] = Math.toDegrees(Math.atan2((x - m.pts[0]).toDouble(), -(y - m.pts[1]).toDouble())).toFloat() }
                    Tool.RULER -> cur?.let { m ->
                        while (m.pts.size > 2) m.pts.removeAt(m.pts.size - 1)
                        // Within a couple of degrees of level, upright, or a clean 45: the line
                        // clicks onto it and the tablet taps your hand, so a straight line is straight.
                        val dx = x - m.pts[0]; val dy = y - m.pts[1]
                        val len = Math.hypot(dx.toDouble(), dy.toDouble())
                        var nx = x; var ny = y
                        var snapped = false
                        if (len > 12 * d) {
                            val ang = Math.toDegrees(Math.atan2(dy.toDouble(), dx.toDouble()))
                            val step = Math.round(ang / 45.0) * 45.0
                            if (Math.abs(((ang - step + 540) % 360) - 180) < 2.5) {
                                nx = (m.pts[0] + len * Math.cos(Math.toRadians(step))).toFloat()
                                ny = (m.pts[1] + len * Math.sin(Math.toRadians(step))).toFloat()
                                snapped = true
                            }
                        }
                        if (snapped != wasLevel) {
                            wasLevel = snapped
                            if (snapped) try {
                                performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP,
                                    android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING)
                            } catch (e: Exception) { }
                        }
                        m.pts.add(nx); m.pts.add(ny)
                    }
                    else -> cur?.let { m ->
                        if (m.shape != null || held) return@let
                        m.pts.add(x); m.pts.add(y)
                        // Moved on: the hold starts again from here.
                        if (Math.hypot((x - stillX).toDouble(), (y - stillY).toDouble()) > 6 * d) {
                            stillX = x; stillY = y
                            removeCallbacks(snap); postDelayed(snap, 550)
                        }
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(snap)
                moving = null
                cur?.let { if (it.tool == Tool.NEON_FADE) it.t = SystemClock.uptimeMillis() }
                // A shape too small to be meant is a slip of the finger.
                cur?.let { m -> if ((m.tool == Tool.SHAPE || m.tool == Tool.MEASURE || m.tool == Tool.HILINE) && m.pts.size >= 4 &&
                    Math.hypot((m.pts[2] - m.pts[0]).toDouble(), (m.pts[3] - m.pts[1]).toDouble()) < 6 * d) marks.remove(m) }
                if (tool != Tool.POLY) cur = null
                wasLevel = false
            }
        }
        invalidate()
        return true
    }

    /**
     * What a held stroke was meant to be: a straight line, a circle, a triangle, a box or another
     * figure with straight sides. Recognised, the stroke is redrawn clean in its place; anything
     * else is left as it was drawn.
     */
    private fun recognize(m: Mark): Boolean {
        if (m.tool !in setOf(Tool.PEN, Tool.MARKER, Tool.PENCIL, Tool.NEON, Tool.NEON_FADE) || m.shape != null) return false
        val n = m.pts.size / 2
        if (n < 6) return false
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 0 until n) { val x = m.pts[2 * i]; val y = m.pts[2 * i + 1]
            if (x < minX) minX = x; if (x > maxX) maxX = x; if (y < minY) minY = y; if (y > maxY) maxY = y }
        val size = maxOf(maxX - minX, maxY - minY)
        if (size < 24 * d) return false
        val x0 = m.pts[0]; val y0 = m.pts[1]; val x1 = m.pts[2 * n - 2]; val y1 = m.pts[2 * n - 1]
        val chord = Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
        val closed = chord < 0.22f * size
        if (!closed) {
            // A line: nothing strays far from the straight way between its ends.
            var dev = 0f
            for (i in 0 until n) dev = maxOf(dev, distSeg(m.pts[2 * i], m.pts[2 * i + 1], x0, y0, x1, y1))
            if (dev > 0.08f * chord) return false
            var ex = x1; var ey = y1
            val ang = Math.toDegrees(Math.atan2((y1 - y0).toDouble(), (x1 - x0).toDouble()))
            val step = Math.round(ang / 45.0) * 45.0
            if (Math.abs(ang - step) < 6) {
                ex = (x0 + chord * Math.cos(Math.toRadians(step))).toFloat(); ey = (y0 + chord * Math.sin(Math.toRadians(step))).toFloat()
            }
            m.pts.clear(); m.pts.addAll(listOf(x0, y0, ex, ey))
            return true
        }
        // Closed: a circle when every point is about as far from the middle as the others.
        var cx = 0f; var cy = 0f
        for (i in 0 until n) { cx += m.pts[2 * i]; cy += m.pts[2 * i + 1] }
        cx /= n; cy /= n
        val r = (0 until n).map { Math.hypot((m.pts[2 * it] - cx).toDouble(), (m.pts[2 * it + 1] - cy).toDouble()) }
        val mean = r.average()
        val sd = Math.sqrt(r.sumOf { (it - mean) * (it - mean) } / n)
        // The corners, found by keeping only the points the outline cannot do without.
        val ring = ArrayList<Float>(m.pts)
        var perim = 0.0
        for (i in 1 until n) perim += Math.hypot((m.pts[2 * i] - m.pts[2 * i - 2]).toDouble(), (m.pts[2 * i + 1] - m.pts[2 * i - 1]).toDouble())
        val corners = simplify(ring, (0.055 * perim).toFloat())
        val k = corners.size / 2 - 1 // the last repeats the first
        if (sd / mean < 0.16 && (k > 5 || k < 3)) {
            m.shape = Shape.OVAL
            m.pts.clear(); m.pts.addAll(listOf(minX, minY, maxX, maxY))
            return true
        }
        if (k in 3..6) {
            // A box drawn roughly square to the screen is set square to it.
            if (k == 4) {
                var square = true
                for (i in 0 until 4) {
                    val dx = corners[2 * i + 2] - corners[2 * i]; val dy = corners[2 * i + 3] - corners[2 * i + 1]
                    val a = Math.toDegrees(Math.atan2(Math.abs(dy).toDouble(), Math.abs(dx).toDouble()))
                    if (a > 12 && a < 78) square = false
                }
                if (square) { m.shape = Shape.RECT; m.pts.clear(); m.pts.addAll(listOf(minX, minY, maxX, maxY)); return true }
            }
            m.pts.clear()
            for (i in 0 until k) { m.pts.add(corners[2 * i]); m.pts.add(corners[2 * i + 1]) }
            m.pts.add(corners[0]); m.pts.add(corners[1])
            return true
        }
        if (sd / mean < 0.22) {
            m.shape = Shape.OVAL
            m.pts.clear(); m.pts.addAll(listOf(minX, minY, maxX, maxY))
            return true
        }
        return false
    }

    private fun distSeg(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        val t = if (l2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f)
        return Math.hypot((ax + t * dx - px).toDouble(), (ay + t * dy - py).toDouble()).toFloat()
    }

    /** The outline with only the points that matter (Douglas–Peucker), closed: the last point is the first. */
    private fun simplify(pts: List<Float>, eps: Float): ArrayList<Float> {
        val n = pts.size / 2
        val keep = BooleanArray(n)
        keep[0] = true; keep[n - 1] = true
        // The farthest point from the start splits the ring in two, so a closed outline simplifies well.
        var far = 0; var fd = -1.0
        for (i in 0 until n) { val dd = Math.hypot((pts[2 * i] - pts[0]).toDouble(), (pts[2 * i + 1] - pts[1]).toDouble()); if (dd > fd) { fd = dd; far = i } }
        keep[far] = true
        fun rdp(a: Int, b: Int) {
            if (b <= a + 1) return
            var best = -1; var bd = 0f
            for (i in a + 1 until b) {
                val dd = distSeg(pts[2 * i], pts[2 * i + 1], pts[2 * a], pts[2 * a + 1], pts[2 * b], pts[2 * b + 1])
                if (dd > bd) { bd = dd; best = i }
            }
            if (best >= 0 && bd > eps) { keep[best] = true; rdp(a, best); rdp(best, b) }
        }
        rdp(0, far); rdp(far, n - 1)
        val out = ArrayList<Float>()
        for (i in 0 until n - 1) if (keep[i]) { out.add(pts[2 * i]); out.add(pts[2 * i + 1]) }
        out.add(out[0]); out.add(out[1])
        return out
    }

    /**
     * How near a point is to a mark, measured to what is drawn: the whole length of a straight line
     * or a leg (not only its two ends), and the outline of a box, a circle or a triangle.
     */
    private fun near(m: Mark, x: Float, y: Float): Float {
        val p = m.pts
        if (m.tool == Tool.PLANE || m.tool == Tool.POINT) return if (p.size >= 2) Math.hypot((p[0] - x).toDouble(), (p[1] - y).toDouble()).toFloat() else Float.MAX_VALUE
        if (m.shape != null && p.size >= 4) {
            val l = minOf(p[0], p[2]); val r = maxOf(p[0], p[2]); val t = minOf(p[1], p[3]); val b = maxOf(p[1], p[3])
            return when (m.shape) {
                Shape.LINE, Shape.ARROW -> distSeg(x, y, p[0], p[1], p[2], p[3])
                Shape.RECT -> minOf(minOf(distSeg(x, y, l, t, r, t), distSeg(x, y, r, t, r, b)), minOf(distSeg(x, y, r, b, l, b), distSeg(x, y, l, b, l, t)))
                Shape.TRIANGLE -> minOf(distSeg(x, y, (l + r) / 2, t, r, b), minOf(distSeg(x, y, r, b, l, b), distSeg(x, y, l, b, (l + r) / 2, t)))
                Shape.OVAL -> {
                    val cx = (l + r) / 2; val cy = (t + b) / 2; val rx = maxOf(1f, (r - l) / 2); val ry = maxOf(1f, (b - t) / 2)
                    val k = Math.hypot(((x - cx) / rx).toDouble(), ((y - cy) / ry).toDouble()).toFloat()
                    Math.abs(k - 1f) * minOf(rx, ry)
                }
                null -> Float.MAX_VALUE
            }
        }
        if (p.size == 2) return Math.hypot((p[0] - x).toDouble(), (p[1] - y).toDouble()).toFloat()
        var best = Float.MAX_VALUE
        var i = 2
        while (i + 1 < p.size) { best = minOf(best, distSeg(x, y, p[i - 2], p[i - 1], p[i], p[i + 1])); i += 2 }
        return best
    }

    private fun erase(x: Float, y: Float) {
        val r = 18 * d
        val hit = marks.lastOrNull { m -> near(m, x, y) < r + 4 * d * m.w }
        if (hit != null) { marks.remove(hit); undone.add(hit) }
    }

    /** The mark being moved by hand, and where the finger was. */
    private var moving: Mark? = null
    private var mx = 0f
    private var my = 0f

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        var live = false
        val it = marks.iterator()
        while (it.hasNext()) {
            val m = it.next()
            // Fading neon stays bright two seconds after the finger lifts, then fades over two more.
            if (m.tool == Tool.NEON_FADE && m.t > 0 && now - m.t > 4000) { it.remove(); continue }
            if (m.shape != null) { drawShape(c, m); continue }
            if (m.tool == Tool.MEASURE) { drawMeasure(c, m); continue }
            if (m.tool == Tool.POINT) {
                f.style = Paint.Style.FILL; f.color = 0xFFFFFFFF.toInt()
                c.drawCircle(m.pts[0], m.pts[1], 7 * d * maxOf(0.7f, m.w), f)
                f.color = m.color; c.drawCircle(m.pts[0], m.pts[1], 5 * d * maxOf(0.7f, m.w), f)
                if (numbers && m.pts.size >= 3) label(c, m.pts[2].toInt().toString(), m.pts[0] + 9 * d, m.pts[1] - 9 * d, m.color)
                continue
            }
            when (m.tool) {
                Tool.PLANE -> plane(c, m.pts[0], m.pts[1], m.pts[2], m.color, m.w)
                else -> {
                    if (m.pts.size < 2) continue
                    val path = Path().apply {
                        moveTo(m.pts[0], m.pts[1])
                        if (m.pts.size == 2) lineTo(m.pts[0] + 0.1f, m.pts[1])
                        var i = 2
                        while (i + 1 < m.pts.size) { lineTo(m.pts[i], m.pts[i + 1]); i += 2 }
                    }
                    p.pathEffect = null
                    when (m.tool) {
                        Tool.MARKER -> { p.color = (m.color and 0x00FFFFFF) or 0x66000000; p.strokeWidth = 16 * d * m.w; p.strokeCap = Paint.Cap.ROUND }
                        Tool.PENCIL -> { p.color = (m.color and 0x00FFFFFF) or 0xCC000000.toInt(); p.strokeWidth = 1.8f * d * m.w; p.strokeCap = Paint.Cap.ROUND }
                        Tool.NEON_FADE, Tool.NEON -> {
                            val fade = if (m.tool == Tool.NEON || m.t == 0L) 1f else (1f - (now - m.t - 2000) / 2000f).coerceIn(0f, 1f)
                            if (m.tool == Tool.NEON_FADE) live = true
                            p.strokeCap = Paint.Cap.ROUND
                            // Neon as a sign glows: a wide soft halo, a strong coloured tube, a white-hot core.
                            p.color = (m.color and 0x00FFFFFF) or ((0x50 * fade).toInt() shl 24); p.strokeWidth = 24 * d * m.w
                            c.drawPath(path, p)
                            p.color = (m.color and 0x00FFFFFF) or ((0xE6 * fade).toInt() shl 24); p.strokeWidth = 10 * d * m.w
                            c.drawPath(path, p)
                            p.color = 0x00FFFFFF or ((0xF0 * fade).toInt() shl 24); p.strokeWidth = 3.5f * d * m.w
                        }
                        Tool.RULER -> { p.color = m.color; p.strokeWidth = 3 * d * m.w; p.strokeCap = Paint.Cap.ROUND }
                        Tool.HILINE -> { p.color = (m.color and 0x00FFFFFF) or 0x66000000; p.strokeWidth = 16 * d * m.w; p.strokeCap = Paint.Cap.ROUND }
                        Tool.POLY -> { p.color = m.color; p.strokeWidth = 2.6f * d * m.w; p.strokeCap = Paint.Cap.ROUND }
                        else -> { p.color = m.color; p.strokeWidth = 3.2f * d * m.w; p.strokeCap = Paint.Cap.ROUND }
                    }
                    c.drawPath(path, p)
                    if (m.tool == Tool.POLY) drawLegs(c, m)
                    if (m.tool == Tool.RULER && m.pts.size >= 4) {
                        // The straightedge's angle, as a bearing on the screen.
                        val ang = (Math.toDegrees(Math.atan2((m.pts[2] - m.pts[0]).toDouble(), -(m.pts[3] - m.pts[1]).toDouble())) + 360) % 360
                        val s = "%03.0f°".format(ang)
                        tx.color = m.color
                        c.drawText(s, (m.pts[0] + m.pts[2]) / 2 + 8 * d, (m.pts[1] + m.pts[3]) / 2 - 8 * d, tx)
                    }
                }
            }
        }
        if (live) postInvalidateOnAnimation()
    }

    private fun stroke(m: Mark) {
        p.pathEffect = null; p.color = m.color; p.strokeWidth = 3.2f * d * m.w; p.strokeCap = Paint.Cap.ROUND
        p.style = Paint.Style.STROKE
        when (m.tool) {
            Tool.MARKER -> { p.color = (m.color and 0x00FFFFFF) or 0x66000000; p.strokeWidth = 12 * d * m.w }
            Tool.PENCIL -> { p.color = (m.color and 0x00FFFFFF) or 0xCC000000.toInt(); p.strokeWidth = 1.8f * d * m.w }
            Tool.NEON, Tool.NEON_FADE -> p.strokeWidth = 6 * d * m.w
            else -> {}
        }
    }

    private fun drawShape(c: Canvas, m: Mark) {
        if (m.pts.size < 4) return
        stroke(m)
        val l = minOf(m.pts[0], m.pts[2]); val r = maxOf(m.pts[0], m.pts[2])
        val t = minOf(m.pts[1], m.pts[3]); val b = maxOf(m.pts[1], m.pts[3])
        when (m.shape) {
            Shape.LINE -> c.drawLine(m.pts[0], m.pts[1], m.pts[2], m.pts[3], p)
            Shape.ARROW -> {
                c.drawLine(m.pts[0], m.pts[1], m.pts[2], m.pts[3], p)
                val a = Math.atan2((m.pts[3] - m.pts[1]).toDouble(), (m.pts[2] - m.pts[0]).toDouble())
                val h = 14 * d * maxOf(0.8f, m.w)
                for (s in doubleArrayOf(2.6, -2.6)) c.drawLine(m.pts[2], m.pts[3],
                    (m.pts[2] + h * Math.cos(a + s)).toFloat(), (m.pts[3] + h * Math.sin(a + s)).toFloat(), p)
            }
            Shape.RECT -> c.drawRect(l, t, r, b, p)
            Shape.OVAL -> c.drawOval(android.graphics.RectF(l, t, r, b), p)
            Shape.TRIANGLE -> c.drawPath(Path().apply { moveTo((l + r) / 2, t); lineTo(r, b); lineTo(l, b); close() }, p)
            null -> {}
        }
    }

    /** A length as the chart gives it: nautical miles once the scale is set, else screen units. */
    private fun len(px: Float) = if (pxPerNm > 0) "%.1f NM".format(px / pxPerNm) else "%.0f".format(px / d)

    private fun bearing(x0: Float, y0: Float, x1: Float, y1: Float) =
        "%03.0f°".format((Math.toDegrees(Math.atan2((x1 - x0).toDouble(), -(y1 - y0).toDouble())) + 360) % 360)

    private fun label(c: Canvas, s: String, x: Float, y: Float, color: Int) {
        val w = tx.measureText(s)
        f.style = Paint.Style.FILL; f.color = 0xCC000000.toInt()
        c.drawRoundRect(x - 6 * d, y - 15 * d, x + w + 6 * d, y + 5 * d, 6 * d, 6 * d, f)
        tx.color = color; c.drawText(s, x, y, tx)
    }

    /** Connect two points: the line, a dot at each end, its length and its course. A tap on the label sets the scale. */
    private fun drawMeasure(c: Canvas, m: Mark) {
        if (m.pts.size < 4) return
        p.pathEffect = null; p.style = Paint.Style.STROKE; p.color = m.color; p.strokeWidth = 2.4f * d; p.strokeCap = Paint.Cap.ROUND
        c.drawLine(m.pts[0], m.pts[1], m.pts[2], m.pts[3], p)
        f.style = Paint.Style.FILL; f.color = m.color
        c.drawCircle(m.pts[0], m.pts[1], 5 * d, f); c.drawCircle(m.pts[2], m.pts[3], 5 * d, f)
        val l = Math.hypot((m.pts[2] - m.pts[0]).toDouble(), (m.pts[3] - m.pts[1]).toDouble()).toFloat()
        if (l < 6 * d || !numbers) return
        label(c, len(l) + "  ·  " + bearing(m.pts[0], m.pts[1], m.pts[2], m.pts[3]) + (if (pxPerNm > 0) "" else "  · tap to set scale"),
            (m.pts[0] + m.pts[2]) / 2 + 8 * d, (m.pts[1] + m.pts[3]) / 2 - 8 * d, m.color)
    }

    /** The line tool: each leg's course and length, and the total at the end. */
    private fun drawLegs(c: Canvas, m: Mark) {
        f.style = Paint.Style.FILL; f.color = m.color
        if (!numbers) { for (i in 0 until m.pts.size / 2) c.drawCircle(m.pts[2 * i], m.pts[2 * i + 1], 4.5f * d, f); return }
        var total = 0f
        val n = m.pts.size / 2
        for (i in 0 until n) c.drawCircle(m.pts[2 * i], m.pts[2 * i + 1], 4.5f * d, f)
        for (i in 1 until n) {
            val x0 = m.pts[2 * i - 2]; val y0 = m.pts[2 * i - 1]; val x1 = m.pts[2 * i]; val y1 = m.pts[2 * i + 1]
            val l = Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
            total += l
            if (l > 30 * d) label(c, bearing(x0, y0, x1, y1) + "  " + len(l), (x0 + x1) / 2 + 6 * d, (y0 + y1) / 2 - 6 * d, m.color)
        }
        if (n > 2) label(c, "Σ " + len(total), m.pts[2 * n - 2] + 10 * d, m.pts[2 * n - 1] + 22 * d, m.color)
    }

    private fun plane(c: Canvas, x: Float, y: Float, rot: Float, color: Int, w: Float = 1f) {
        val s = 16 * d * w
        val path = Path().apply {
            moveTo(0f, -s); lineTo(s * 0.18f, -s * 0.2f); lineTo(s, s * 0.25f); lineTo(s, s * 0.45f); lineTo(s * 0.18f, s * 0.2f)
            lineTo(s * 0.15f, s * 0.7f); lineTo(s * 0.45f, s); lineTo(-s * 0.45f, s); lineTo(-s * 0.15f, s * 0.7f)
            lineTo(-s * 0.18f, s * 0.2f); lineTo(-s, s * 0.45f); lineTo(-s, s * 0.25f); lineTo(-s * 0.18f, -s * 0.2f); close()
        }
        c.save(); c.translate(x, y); c.rotate(rot)
        f.color = 0xFF000000.toInt(); f.style = Paint.Style.STROKE; f.strokeWidth = 2.5f * d; c.drawPath(path, f)
        f.style = Paint.Style.FILL; f.color = color; c.drawPath(path, f)
        c.restore()
    }

    companion object {
        private const val TAG = "ink_palette"

        fun isOpen(act: Activity) = act.findViewById<FrameLayout>(android.R.id.content)?.findViewWithTag<View>(TAG) != null

        /** Opens the palette over the screen (or closes it when open). */
        /** The chart's scale, kept while the app runs so the plotter and measures read in miles on the next picture too. */
        private var scaleNm = 0f

        /** The ink over [host], if the palette has been opened there. */
        fun sheetIn(host: FrameLayout): InkSheet? = (host.findViewWithTag<FrameLayout>(TAG)?.getChildAt(0)) as? InkSheet

        /**
         * Over a picture the writing stays when the bar is put away: the bar hides and the hand takes
         * over, so the picture can be zoomed and moved with the writing on it.
         */
        fun showBar(host: FrameLayout, show: Boolean) {
            val box = host.findViewWithTag<FrameLayout>(TAG) ?: return
            val ink = box.getChildAt(0) as? InkSheet ?: return
            box.findViewWithTag<View>("ink_holder")?.visibility = if (show) View.VISIBLE else View.GONE
            box.findViewWithTag<View>("ink_tray")?.visibility = View.GONE
            if (!show) { ink.endPoly(); ink.tool = Tool.HAND }
            else if (ink.tool == Tool.HAND) { ink.tool = Tool.PEN; box.findViewWithTag<View>("ink_holder")?.let { (it.getTag(R.id.tag_mark) as? (() -> Unit))?.invoke() } }
        }

        fun barShown(host: FrameLayout) = host.findViewWithTag<FrameLayout>(TAG)?.findViewWithTag<View>("ink_holder")?.visibility == View.VISIBLE

        /** Opens the palette over the screen, or over [host] — a full-screen picture, say (or closes it when open). */
        fun toggle(act: Activity, host: FrameLayout? = null) {
            val content = host ?: act.findViewById<FrameLayout>(android.R.id.content) ?: return
            content.findViewWithTag<View>(TAG)?.let {
                if (host != null) { showBar(host, !barShown(host)); return }
                content.removeView(it); return
            }
            val dd = act.resources.displayMetrics.density
            fun dp(v: Int) = (v * dd).toInt()
            val prefs = VaultLock.prefs(act)
            val box = FrameLayout(act).apply { tag = TAG; elevation = dp(30).toFloat() }
            val ink = InkSheet(act).apply { color = prefs.getInt("ink_color", 0xFFFF3B30.toInt()); pxPerNm = scaleNm }
            box.addView(ink, FrameLayout.LayoutParams(-1, -1))
            var plotter: PlotterSheet? = null
            // A measured line, told its real length, sets the scale for every reading after it.
            ink.onScale = { px ->
                val field = android.widget.EditText(act).apply {
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                    hint = "NM"
                }
                android.app.AlertDialog.Builder(act).setTitle("How many nautical miles is this line?")
                    .setMessage("Measure a known distance on the chart (its scale bar, or two places a known distance apart).")
                    .setView(field)
                    .setPositiveButton("Set scale") { _, _ ->
                        val nm = field.text.toString().toFloatOrNull()
                        if (nm != null && nm > 0) { scaleNm = px / nm; ink.pxPerNm = scaleNm; ink.invalidate(); plotter?.invalidate() }
                    }
                    .setNegativeButton("Clear scale") { _, _ -> scaleNm = 0f; ink.pxPerNm = 0f; ink.invalidate(); plotter?.invalidate() }
                    .show()
            }

            // The capsule: a small dark glass bar (grip, hand, the tool in use, the colour, undo, done).
            // The tool in use opens the tray above it with every tool, the shapes, the chart instruments,
            // the colours and sizes, clear and notes, each named.
            val panelBg = { r: Int -> GradientDrawable().apply { setColor(0xF0171B22.toInt()); cornerRadius = dp(r).toFloat(); setStroke(dp(1), 0x26FFFFFF) } }
            val bar = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(6), dp(8), dp(6)); layoutDirection = View.LAYOUT_DIRECTION_LTR
                background = panelBg(28); elevation = dp(16).toFloat()
            }
            val tray = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(10), dp(10), dp(10)); isClickable = true
                background = panelBg(22); layoutDirection = View.LAYOUT_DIRECTION_LTR
            }
            // The handle to drag it by: a short pill, not a symbol.
            val grip = FrameLayout(act).apply {
                addView(View(act).apply { background = GradientDrawable().apply { setColor(0x66FFFFFF); cornerRadius = dp(2).toFloat() } },
                    FrameLayout.LayoutParams(dp(4), dp(20), Gravity.CENTER))
            }
            bar.addView(grip, LinearLayout.LayoutParams(dp(22), dp(40)))
            val toolViews = HashMap<Tool, android.widget.ImageView>()
            val toolRes = HashMap<Tool, Int>()
            val curBtn = android.widget.ImageView(act).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE; setPadding(dp(10), dp(10), dp(10), dp(10)); setColorFilter(0xFFFFFFFF.toInt())
                background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0xFF2D8CFF.toInt()) }
                contentDescription = "Tools"
            }
            fun mark() {
                toolViews.forEach { (t, v) ->
                    val on = t == ink.tool
                    v.background = if (on) GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF2D8CFF.toInt()) } else null
                    v.setColorFilter(if (on) 0xFFFFFFFF.toInt() else 0xD9FFFFFF.toInt())
                }
                val shown = if (ink.tool == Tool.HAND) Tool.PEN else ink.tool
                toolRes[shown]?.let { curBtn.setImageResource(it) }
                curBtn.alpha = if (ink.tool == Tool.HAND) 0.55f else 1f
            }
            fun icon(res: Int, onClick: () -> Unit) = android.widget.ImageView(act).apply {
                setImageResource(res); setColorFilter(0xD9FFFFFF.toInt())
                scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(9), dp(9), dp(9), dp(9))
                setOnClickListener { onClick() }
            }
            // The tray is its own view, set beside the bar when it opens: the bar itself never moves for it.
            val trayBox = android.widget.ScrollView(act).apply {
                isVerticalScrollBarEnabled = false; visibility = View.GONE; tag = "ink_tray"; elevation = dp(16).toFloat(); addView(tray)
            }
            fun placeTray() {
                if (trayBox.visibility != View.VISIBLE || box.height == 0) return
                val gap = dp(8); val top = dp(36)
                val barTop = (bar.parent as View).y; val barBottom = barTop + bar.height
                val above = (barTop - gap - top).toInt(); val below = (box.height - barBottom - gap - dp(24)).toInt()
                tray.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                val up = above >= tray.measuredHeight || above >= below
                val h = minOf(tray.measuredHeight, maxOf(if (up) above else below, dp(160)))
                if (trayBox.layoutParams.height != h) { trayBox.layoutParams.height = h; trayBox.requestLayout() }
                val cx = (bar.parent as View).x + bar.width / 2f
                trayBox.x = (cx - tray.measuredWidth / 2f).coerceIn(dp(4).toFloat(), maxOf(dp(4).toFloat(), (box.width - tray.measuredWidth - dp(4)).toFloat()))
                trayBox.y = if (up) barTop - gap - h else barBottom + gap
            }
            fun openTray(open: Boolean) { trayBox.visibility = if (open) View.VISIBLE else View.GONE; placeTray() }
            fun closeTray() = openTray(false)
            ink.onBegin = { if (trayBox.visibility == View.VISIBLE) closeTray() }
            // A named tile: the icon over its name; a tap anywhere on it is a tap on the icon.
            fun tile(v: View, name: String) = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(2), 0, dp(4))
                addView(v, LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(TextView(act).apply { text = name; textSize = 10f; gravity = Gravity.CENTER; setTextColor(0xFF9AA6B8.toInt()); maxLines = 1 })
                setOnClickListener { v.performClick() }
            }
            fun section(t: String) = tray.addView(TextView(act).apply {
                text = t; textSize = 10.5f; setTextColor(0xFF6B7789.toInt()); isAllCaps = true; letterSpacing = 0.08f; setPadding(dp(4), dp(8), 0, dp(2))
            })
            // Wide screens lay the tiles out in longer rows, so the tray stays short.
            val wideCols = if (act.resources.configuration.screenWidthDp >= 700) 6 else 4
            fun grid(views: List<View>, cols: Int = wideCols) {
                var row: LinearLayout? = null
                views.forEachIndexed { i, v ->
                    if (i % cols == 0) row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }.also { tray.addView(it) }
                    row!!.addView(v, LinearLayout.LayoutParams(dp(70), -2))
                }
            }
            // The shapes, in the tray when the shapes tile is tapped: line, arrow, box, circle, triangle.
            val shapes = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE; setPadding(dp(4), dp(2), dp(4), dp(4)) }
            val shapeIcon = mapOf(Shape.LINE to R.drawable.ic_tool_line, Shape.ARROW to R.drawable.ic_tool_arrow, Shape.RECT to R.drawable.ic_tool_rect,
                Shape.OVAL to R.drawable.ic_tool_oval, Shape.TRIANGLE to R.drawable.ic_tool_triangle)
            ink.shape = try { Shape.valueOf(prefs.getString("ink_shape", "LINE") ?: "LINE") } catch (e: Exception) { Shape.LINE }
            val names = mapOf(Tool.HAND to "Hand", Tool.PEN to "Pen", Tool.MARKER to "Marker", Tool.SHAPE to "Shapes", Tool.ERASER to "Eraser",
                Tool.MOVE to "Select", Tool.RULER to "Ruler", Tool.POINT to "Points", Tool.MEASURE to "Measure", Tool.POLY to "Route",
                Tool.PLANE to "Airplane", Tool.NEON_FADE to "Laser")
            val tiles = ArrayList<View>()
            var handBtn: View? = null
            for ((t, res) in listOf(Tool.HAND to R.drawable.ic_tool_hand, Tool.PEN to R.drawable.ic_tool_pen, Tool.MARKER to R.drawable.ic_tool_highlight,
                Tool.SHAPE to (shapeIcon[ink.shape] ?: R.drawable.ic_tool_shapes),
                Tool.ERASER to R.drawable.ic_tool_eraser, Tool.MOVE to R.drawable.ic_tool_select, Tool.RULER to R.drawable.ic_ruler,
                Tool.POINT to R.drawable.ic_tool_point, Tool.MEASURE to R.drawable.ic_tool_measure, Tool.POLY to R.drawable.ic_tool_poly, Tool.PLANE to R.drawable.ic_tool_plane,
                Tool.NEON_FADE to R.drawable.ic_tool_neon_fade)) {
                toolRes[t] = res
                val v = icon(res) {
                    ink.endPoly(); ink.tool = t; mark()
                    if (t == Tool.SHAPE) { shapes.visibility = if (shapes.visibility == View.VISIBLE) View.GONE else View.VISIBLE; placeTray() }
                    else { shapes.visibility = View.GONE; closeTray() }
                }
                v.contentDescription = t.name.lowercase()
                toolViews[t] = v
                if (t == Tool.HAND) {
                    // The hand stays on the capsule: the chart moves under the finger without opening the tray.
                    handBtn = v
                } else tiles.add(tile(v, names[t] ?: ""))
            }
            for ((sh, res) in shapeIcon) {
                shapes.addView(icon(res) {
                    ink.shape = sh; prefs.edit().putString("ink_shape", sh.name).apply()
                    toolViews[Tool.SHAPE]?.setImageResource(res); toolRes[Tool.SHAPE] = res
                    ink.tool = Tool.SHAPE; mark(); shapes.visibility = View.GONE; closeTray()
                }, LinearLayout.LayoutParams(dp(48), dp(44)).apply { marginEnd = dp(6) })
            }
            section("Draw")
            grid(tiles)
            tray.addView(shapes)
            // Numbers on or off: the points' numbers and the lengths and courses on lines.
            ink.numbers = prefs.getBoolean("ink_numbers", true)
            val numBtn = TextView(act).apply {
                text = "#"; textSize = 17f; gravity = Gravity.CENTER; setTypeface(typeface, android.graphics.Typeface.BOLD)
                fun paint() { setTextColor(if (ink.numbers) 0xFFFFFFFF.toInt() else 0x66FFFFFF)
                    background = if (ink.numbers) GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x552D8CFF) } else null }
                paint()
                setOnClickListener { ink.numbers = !ink.numbers; prefs.edit().putBoolean("ink_numbers", ink.numbers).apply(); paint(); ink.invalidate() }
            }
            // The plotter laid over the picture, and the flight computer.
            val plotBtn = icon(R.drawable.ic_tool_plotter) {}
            plotBtn.setOnClickListener {
                val pl = plotter
                if (pl != null) { box.removeView(pl); plotter = null; plotBtn.background = null }
                else {
                    plotter = PlotterSheet(act, ink).also { box.addView(it, 1, FrameLayout.LayoutParams(-1, -1)) }
                    plotBtn.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x552D8CFF) }
                    closeTray()
                }
            }
            // The flight computer, floating over the picture while the chart is read; held, the full E6B.
            var calc: View? = null
            val calcBtn = icon(R.drawable.ic_compass) {}
            calcBtn.setOnClickListener {
                val c0 = calc
                if (c0 != null) { box.removeView(c0); calc = null; calcBtn.background = null }
                else {
                    calc = FlightCalc.card(act).also { box.addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(12), dp(90), 0, 0) }) }
                    calcBtn.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x552D8CFF) }
                    closeTray()
                }
            }
            calcBtn.setOnLongClickListener { act.startActivity(android.content.Intent(act, E6bActivity::class.java)); true }
            // The wind side of the flight computer, see-through and movable over the picture.
            var wind: View? = null
            val windBtn = TextView(act).apply { text = "🧭"; textSize = 18f; gravity = Gravity.CENTER }
            fun closeWind() { wind?.let { box.removeView(it) }; wind = null; windBtn.background = null }
            windBtn.setOnClickListener {
                if (wind != null) closeWind()
                else {
                    wind = WindSide(act) { closeWind() }.also { box.addView(it, 1, FrameLayout.LayoutParams(-1, -1)) }
                    windBtn.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x552D8CFF) }
                    closeTray()
                }
            }
            section("Chart")
            grid(listOf(tile(plotBtn, "Plotter"), tile(calcBtn, "Computer"), tile(windBtn, "Wind side"), tile(numBtn, "Labels")))
            // The colour: a ringed dot on the capsule; the colours and sizes in the tray.
            val swatch = View(act)
            fun paintSwatch() { swatch.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ink.color); setStroke(dp(2), 0xFFFFFFFF.toInt()) } }
            paintSwatch()
            val colourViews = ArrayList<Pair<Int, View>>()
            fun paintColours() = colourViews.forEach { (cl, v) ->
                v.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(cl)
                    if (cl == ink.color) setStroke(dp(3), 0xFF2D8CFF.toInt()) else setStroke(dp(1), 0xFF636366.toInt()) }
            }
            section("Colour and size")
            val colours = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(4), dp(4), dp(4), dp(4)) }
            for (cl in intArrayOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFFF1744.toInt(), 0xFFFF9100.toInt(), 0xFFFFEA00.toInt(), 0xFF39FF14.toInt(),
                0xFF00E5FF.toInt(), 0xFF2979FF.toInt(), 0xFFD500F9.toInt(), 0xFFFF2BD6.toInt())) {
                val v = View(act).apply {
                    setOnClickListener { ink.color = cl; prefs.edit().putInt("ink_color", cl).apply(); paintSwatch(); paintColours() }
                }
                colourViews.add(cl to v)
                colours.addView(v, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(4) })
            }
            paintColours()
            tray.addView(colours)
            // The sizes: three dots that grow with it, the one in use ringed.
            val sizes = floatArrayOf(0.45f, 1f, 1.8f)
            ink.size = sizes[prefs.getInt("ink_size", 1).coerceIn(0, 2)]
            val sizeRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(6), dp(4), dp(2)) }
            val sizeBtns = ArrayList<FrameLayout>()
            fun paintSize() = sizeBtns.forEachIndexed { i, b ->
                b.background = GradientDrawable().apply { cornerRadius = dp(12).toFloat()
                    setColor(if (sizes[i] == ink.size) 0x442D8CFF else 0x14FFFFFF); if (sizes[i] == ink.size) setStroke(dp(2), 0xFF2D8CFF.toInt()) }
            }
            for (i in sizes.indices) {
                val b = FrameLayout(act).apply {
                    addView(View(act).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFFFFFF.toInt()) } },
                        FrameLayout.LayoutParams(dp(6 + i * 5), dp(6 + i * 5), Gravity.CENTER))
                    setOnClickListener { ink.size = sizes[i]; prefs.edit().putInt("ink_size", i).apply(); paintSize() }
                }
                sizeBtns.add(b)
                sizeRow.addView(b, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) })
            }
            paintSize()
            tray.addView(sizeRow)
            section("Page")
            grid(listOf(tile(icon(R.drawable.ic_delete) { ink.clear(); closeTray() }, "Clear all"),
                tile(icon(R.drawable.ic_tool_note) { closeTray(); if (NotePad.isOpen()) NotePad.close(act) else Notebooks.scratch(act) }, "Notes")))

            curBtn.setOnClickListener { openTray(trayBox.visibility != View.VISIBLE) }
            swatch.setOnClickListener { openTray(trayBox.visibility != View.VISIBLE) }
            handBtn?.let { bar.addView(it, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(4) }) }
            bar.addView(curBtn, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(6) })
            bar.addView(swatch, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginStart = dp(4); marginEnd = dp(8) })
            bar.addView(icon(R.drawable.ic_undo) { ink.undo() }, LinearLayout.LayoutParams(dp(40), dp(40)))
            bar.addView(icon(R.drawable.ic_check) { closeTray(); if (host != null) showBar(host, false) else (box.parent as? ViewGroup)?.removeView(box) }.apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x332D8CFF) }
            }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(4) })
            mark()

            val holder = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; tag = "ink_holder" }
            holder.setTag(R.id.tag_mark, { mark() })
            holder.addView(bar)
            box.addView(holder, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(150) })
            box.addView(trayBox, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.LEFT))
            // Dragged by its handle anywhere on the screen; the place is kept, but never off the screen:
            // a bar dragged out of sight earlier would open where nobody could see it.
            fun clampIn() {
                if (box.width == 0 || holder.width == 0) return
                val baseX = (box.width - holder.width) / 2f
                val baseY = box.height - dp(150) - holder.height.toFloat()
                val minX = -baseX + dp(4); val maxX = baseX - dp(4)
                val minY = -baseY + dp(40); val maxY = dp(140).toFloat()
                holder.translationX = holder.translationX.coerceIn(minOf(minX, 0f), maxOf(maxX, 0f))
                holder.translationY = holder.translationY.coerceIn(minOf(minY, 0f), maxY)
            }
            holder.translationX = prefs.getFloat("ink_x", 0f); holder.translationY = prefs.getFloat("ink_y", 0f)
            holder.post { clampIn() }
            // The screen turned or resized: the bar stays on it, and the open tray beside the bar.
            box.addOnLayoutChangeListener { _, l, t, r, b, l0, t0, r0, b0 ->
                if (r - l != r0 - l0 || b - t != b0 - t0) box.post { clampIn(); placeTray() }
            }
            var sx = 0f; var sy = 0f; var hx = 0f; var hy = 0f
            grip.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; hx = holder.translationX; hy = holder.translationY; v.parent?.requestDisallowInterceptTouchEvent(true) }
                    MotionEvent.ACTION_MOVE -> { holder.translationX = hx + e.rawX - sx; holder.translationY = hy + e.rawY - sy; placeTray() }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { clampIn(); placeTray(); prefs.edit().putFloat("ink_x", holder.translationX).putFloat("ink_y", holder.translationY).apply() }
                }
                true
            }
            content.addView(box, FrameLayout.LayoutParams(-1, -1))
            holder.alpha = 0f; holder.scaleX = 0.92f; holder.scaleY = 0.92f
            holder.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160).start()
        }
    }
}


/**
 * A plotter laid over the picture, as on the paper chart: a straightedge with a scale and a
 * protractor on it. One finger slides it, two fingers turn it and size it to the chart's own scale.
 * The protractor reads the course straight off: line the straightedge along the course with the
 * centre hole on a meridian, and the degrees under the meridian are the true course.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class PlotterSheet(ctx: Context, private val sheet: InkSheet) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private var cx = 0f
    private var cy = 0f
    private var ang = 0f
    private var len = 300 * d
    private var placed = false
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ln = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF0A2540.toInt() }
    private val tx = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0A2540.toInt(); textAlign = Paint.Align.CENTER; textSize = 9.5f * ctx.resources.displayMetrics.density }

    private var mode = 0 // 0 none, 1 move, 2 turn
    private var lx = 0f
    private var ly = 0f
    private var a0 = 0f
    private var d0 = 0f
    private var ang0 = 0f
    private var len0 = 0f

    private fun local(x: Float, y: Float): Pair<Float, Float> {
        val r = Math.toRadians(-ang.toDouble())
        val dx = x - cx; val dy = y - cy
        return ((dx * Math.cos(r) - dy * Math.sin(r)).toFloat()) to ((dx * Math.sin(r) + dy * Math.cos(r)).toFloat())
    }

    private fun inside(x: Float, y: Float): Boolean {
        val (u, v) = local(x, y)
        val h = 34 * d
        return (Math.abs(u) <= len / 2 && v >= -4 * d && v <= h) || (v < 0 && Math.hypot(u.toDouble(), v.toDouble()) <= len * 0.36)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!inside(e.x, e.y)) return false
                mode = 1; lx = e.x; ly = e.y
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                mode = 2
                a0 = Math.toDegrees(Math.atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()
                d0 = Math.hypot((e.getX(1) - e.getX(0)).toDouble(), (e.getY(1) - e.getY(0)).toDouble()).toFloat()
                ang0 = ang; len0 = len
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == 1 && e.pointerCount == 1) { cx += e.x - lx; cy += e.y - ly; lx = e.x; ly = e.y }
                else if (mode == 2 && e.pointerCount >= 2) {
                    val a = Math.toDegrees(Math.atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()
                    val dd = Math.hypot((e.getX(1) - e.getX(0)).toDouble(), (e.getY(1) - e.getY(0)).toDouble()).toFloat()
                    ang = ang0 + (a - a0)
                    // A turn within a degree of square to the screen settles on it.
                    val sq = Math.round(ang / 90f) * 90f
                    if (Math.abs(ang - sq) < 1.2f) ang = sq
                    if (d0 > 0) len = (len0 * dd / d0).coerceIn(120 * d, 1400 * d)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> if (e.pointerCount <= 2) { mode = 1; val k = if (e.actionIndex == 0) 1 else 0; lx = e.getX(k); ly = e.getY(k) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> mode = 0
        }
        invalidate()
        return true
    }

    override fun onDraw(c: Canvas) {
        if (!placed && width > 0) { cx = width / 2f; cy = height * 0.55f; placed = true }
        c.save(); c.translate(cx, cy); c.rotate(ang)
        val h = 34 * d
        val r = len * 0.34f
        // The protractor, a half circle on the straightedge.
        body.style = Paint.Style.FILL; body.color = 0x66CFE8FF
        c.drawArc(android.graphics.RectF(-r, -r, r, r), 180f, 180f, true, body)
        body.color = 0x88E9F4FF.toInt()
        c.drawRect(-len / 2, 0f, len / 2, h, body)
        ln.strokeWidth = 1.2f * d
        c.drawRect(-len / 2, 0f, len / 2, h, ln)
        c.drawArc(android.graphics.RectF(-r, -r, r, r), 180f, 180f, false, ln)
        for (deg in 0..180 step 5) {
            val a = Math.toRadians(180.0 + deg)
            val inner = r - (if (deg % 30 == 0) 12 else if (deg % 10 == 0) 8 else 5) * d
            c.drawLine((inner * Math.cos(a)).toFloat(), (inner * Math.sin(a)).toFloat(), (r * Math.cos(a)).toFloat(), (r * Math.sin(a)).toFloat(), ln)
            if (deg % 30 == 0) {
                val tr = r - 20 * d
                // Course read on the outer ring, its reciprocal underneath.
                c.drawText("$deg", (tr * Math.cos(a)).toFloat(), (tr * Math.sin(a)).toFloat() + 3 * d, tx)
                c.drawText("${(deg + 180) % 360}", ((tr - 13 * d) * Math.cos(a)).toFloat(), ((tr - 13 * d) * Math.sin(a)).toFloat() + 3 * d, tx)
            }
        }
        // The centre hole and the straightedge's centre line.
        c.drawCircle(0f, 0f, 3.5f * d, ln)
        c.drawLine(0f, -r, 0f, h, ln)
        // The scale along the edge: nautical miles once the scale is set, else plain marks.
        val nm = sheet.pxPerNm
        if (nm > 0) {
            val step = if (len / nm > 80) 5 else 1
            var i = 0
            while (i * nm <= len) {
                val x = -len / 2 + i * nm
                val big = i % (step * 2) == 0
                if (i % step == 0) {
                    c.drawLine(x, h, x, h - (if (big) 12 else 7) * d, ln)
                    if (big) c.drawText("$i", x, h - 15 * d, tx)
                }
                i++
            }
            tx.textAlign = Paint.Align.LEFT; c.drawText("NM", -len / 2 + 4 * d, 12 * d, tx); tx.textAlign = Paint.Align.CENTER
        } else {
            var x = -len / 2; var i = 0
            while (x <= len / 2) { c.drawLine(x, h, x, h - (if (i % 5 == 0) 12 else 6) * d, ln); x += 10 * d; i++ }
            tx.textAlign = Paint.Align.LEFT
            c.drawText("Set the scale: measure a known distance with the two-point tool and tap its label", -len / 2 + 4 * d, 12 * d, tx)
            tx.textAlign = Paint.Align.CENTER
        }
        // Its angle against the screen's north, for reading a course straight off.
        val brg = ((ang + 90) % 360 + 360) % 360
        tx.textAlign = Paint.Align.RIGHT; c.drawText("%03.0f° / %03.0f°".format(brg, (brg + 180) % 360), len / 2 - 4 * d, 12 * d, tx); tx.textAlign = Paint.Align.CENTER
        c.restore()
    }
}


/**
 * The flight computer's working side in a small card over the chart: the wind triangle (true
 * course, true airspeed and the wind give the correction angle, heading and groundspeed, and with
 * the variation the magnetic heading), then time and fuel for the leg. Dragged by its title.
 */
object FlightCalc {
    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    fun card(act: Activity): View {
        val dd = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * dd).toInt()
        val prefs = VaultLock.prefs(act)
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(10))
            background = GradientDrawable().apply { setColor(0xF0202226.toInt()); cornerRadius = dp(16).toFloat(); setStroke(dp(1), 0x33FFFFFF) }
            elevation = dp(20).toFloat()
        }
        val title = TextView(act).apply { text = "✈ Flight computer"; setTextColor(0xFFFFD60A.toInt()); textSize = 13f; setTypeface(typeface, android.graphics.Typeface.BOLD) }
        box.addView(title)
        val fields = LinkedHashMap<String, android.widget.EditText>()
        val grid = android.widget.GridLayout(act).apply { columnCount = 4 }
        for ((k, label) in listOf("tc" to "TC °", "tas" to "TAS kt", "wd" to "Wind from °", "ws" to "Wind kt",
            "var" to "Var (E−/W+)", "dist" to "Dist NM", "gph" to "Fuel GPH")) {
            grid.addView(TextView(act).apply { text = label; setTextColor(0xFFA9B6C3.toInt()); textSize = 11f; setPadding(0, dp(4), dp(6), 0) })
            val e = android.widget.EditText(act).apply {
                setText(prefs.getString("fc_$k", "")); textSize = 14f; setTextColor(0xFFFFFFFF.toInt())
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
                minWidth = dp(64); setPadding(dp(4), dp(2), dp(4), dp(2))
            }
            fields[k] = e
            grid.addView(e)
        }
        box.addView(grid)
        val out = TextView(act).apply { setTextColor(0xFF64D2FF.toInt()); textSize = 14f; setPadding(0, dp(6), 0, 0); setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD) }
        box.addView(out)
        fun num(k: String) = fields[k]?.text?.toString()?.toDoubleOrNull()
        fun calc() {
            for ((k, e) in fields) prefs.edit().putString("fc_$k", e.text.toString()).apply()
            val tc = num("tc"); val tas = num("tas")
            if (tc == null || tas == null || tas <= 0) { out.text = "Enter TC and TAS (and the wind)"; return }
            val wd = num("wd") ?: 0.0; val ws = num("ws") ?: 0.0
            // The wind triangle: the angle between the wind and the course, the crosswind it gives,
            // the correction into it, and what is left of the airspeed along the course.
            val rel = Math.toRadians(wd - tc)
            val sinWca = (ws * Math.sin(rel) / tas).coerceIn(-1.0, 1.0)
            val wca = Math.toDegrees(Math.asin(sinWca))
            val gs = tas * Math.cos(Math.asin(sinWca)) - ws * Math.cos(rel)
            val th = ((tc + wca) % 360 + 360) % 360
            val sb = StringBuilder()
            sb.append("WCA %+.0f°   TH %03.0f°\n".format(wca, th))
            num("var")?.let { v -> sb.append("MH %03.0f°   (TH %+.0f var)\n".format(((th + v) % 360 + 360) % 360, v)) }
            sb.append("GS %.0f kt".format(gs))
            val dist = num("dist")
            if (dist != null && gs > 0) {
                val min = dist / gs * 60
                sb.append("\nETE %d:%02d".format((min / 60).toInt(), Math.round(min % 60).toInt()))
                num("gph")?.let { g -> sb.append("   Fuel %.1f gal".format(g * min / 60)) }
            }
            out.text = sb.toString()
        }
        for (e in fields.values) e.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(x: android.text.Editable?) = calc()
            override fun beforeTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        calc()
        var sx = 0f; var sy = 0f; var hx = 0f; var hy = 0f
        title.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; hx = box.translationX; hy = box.translationY; box.parent?.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_MOVE -> { box.translationX = hx + e.rawX - sx; box.translationY = hy + e.rawY - sy }
            }
            true
        }
        return box
    }
}
