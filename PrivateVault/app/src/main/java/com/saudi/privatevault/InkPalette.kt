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
    enum class Tool { HAND, PEN, MARKER, PENCIL, ERASER, RULER, PLANE, NEON, NEON_FADE, HILINE, SHAPE, MEASURE, POLY, POINT, MOVE, RADIAL, CIRCLE, OFF }
    enum class Shape { LINE, ARROW, RECT, OVAL, TRIANGLE,
        /** Two lines at a right angle: along first and then down (or up), or the other way about. */
        CORNER, CORNER_UP }

    private class Mark(val tool: Tool, val color: Int, val pts: ArrayList<Float>, var t: Long = 0L, var w: Float = 1f,
                       var shape: Shape? = null, var open: Boolean = false) {
        /** On a chart: the same points on the ground, or null while the finger is still changing them. */
        var geo: DoubleArray? = null
        /** The radius of a circle, in miles. */
        var nm = 0.0
        /** The beacon a radial is from. */
        var nav: Navaids.Navaid? = null
        /** How many of [pts] are places (the rest is a number or a turn). */
        val places get() = if (tool == Tool.PLANE || tool == Tool.POINT) 2 else pts.size - pts.size % 2
        fun copy() = Mark(tool, color, ArrayList(pts), t, w, shape, open).also { it.geo = geo; it.nm = nm; it.nav = nav }
    }

    /**
     * The chart under the ink, when there is one: what is written is then pinned to the ground,
     * lengths and courses are the real ones, and two fingers always move the chart.
     */
    var ground: InkGround? = null
        set(v) { field = v; v?.watchers?.add { follow() } }
    /** How the chart lay when the points were last put on the screen. */
    private var seen: InkGround.Shot? = null
    private var seenMe: org.osmdroid.util.GeoPoint? = null

    /** The chart moved: every mark goes where its ground went. */
    private fun follow() {
        val g = ground ?: return
        if (!g.ready()) return
        val s = g.now(); val was = seen
        if (s != was) {
            if (was != null) for (m in marks) pin(m)
            seen = s
            for (m in marks) m.geo?.let { s.place(it, m.pts) }
            if (marks.isNotEmpty()) invalidate()
        }
        // An off-course line without a place set reads from the aeroplane, so it moves when that does.
        if (marks.any { it.tool == Tool.OFF && it.pts.size == 4 }) { val me = g.me(); if (me != seenMe) { seenMe = me; invalidate() } }
    }

    private fun pin(m: Mark): DoubleArray? { if (m.geo == null) m.geo = seen?.world(m.pts, m.places); return m.geo }
    private fun place(m: Mark, i: Int): org.osmdroid.util.GeoPoint? = pin(m)?.let { InkGround.geoOf(it[2 * i], it[2 * i + 1]) }

    /** What is written on the chart, by its places on the ground. */
    fun exportGround(): String {
        val a = org.json.JSONArray()
        for (m in marks) {
            if (m.tool == Tool.NEON_FADE) continue
            val g = pin(m) ?: continue
            val o = org.json.JSONObject().put("tool", m.tool.name).put("c", m.color).put("w", m.w.toDouble()).put("s", m.shape?.name ?: "")
                .put("g", org.json.JSONArray().apply { g.forEach { put(it) } }).put("nm", m.nm)
            if (m.pts.size > m.places) o.put("n", m.pts[m.places].toDouble())
            m.nav?.let { v -> o.put("nav", org.json.JSONObject().put("id", v.id).put("type", v.type).put("name", v.name).put("lat", v.lat).put("lon", v.lon).put("f", v.freq).put("v", v.magVar)) }
            a.put(o)
        }
        return a.toString()
    }

    fun importGround(text: String) {
        val a = try { org.json.JSONArray(text) } catch (e: Exception) { return }
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val t = try { Tool.valueOf(o.optString("tool")) } catch (e: Exception) { continue }
            val ga = o.optJSONArray("g") ?: continue
            val g = DoubleArray(ga.length()) { ga.optDouble(it) }
            if (g.size < 2 || g.size % 2 != 0 || g.any { it.isNaN() }) continue
            val pts = ArrayList<Float>(); repeat(g.size) { pts.add(0f) }
            if (o.has("n")) pts.add(o.optDouble("n").toFloat()) else if (t == Tool.POINT || t == Tool.PLANE) pts.add(0f)
            val sh = o.optString("s").takeIf { it.isNotEmpty() }?.let { try { Shape.valueOf(it) } catch (e: Exception) { null } }
            val m = Mark(t, o.optInt("c"), pts, w = o.optDouble("w", 1.0).toFloat(), shape = sh)
            m.geo = g; m.nm = o.optDouble("nm", 0.0)
            o.optJSONObject("nav")?.let { v -> m.nav = Navaids.Navaid(v.optString("id"), v.optString("type"), v.optString("name"), v.optDouble("lat"), v.optDouble("lon"), v.optDouble("f"), v.optDouble("v")) }
            if ((t == Tool.RADIAL && m.nav == null) || (t == Tool.CIRCLE && m.nm <= 0)) continue
            marks.add(m)
        }
        seen?.let { s -> for (m in marks) m.geo?.let { s.place(it, m.pts) } }
        invalidate()
    }

    /** What the chart knows for the flight computer: the course last drawn, its length and variation, and the aeroplane's speed and fuel. */
    fun known(act: Activity): Map<String, String> {
        val out = HashMap<String, String>()
        val m = marks.lastOrNull { (it.tool == Tool.MEASURE || it.tool == Tool.OFF) && it.pts.size >= 4 || it.tool == Tool.POLY && it.pts.size >= 4 }
        val a = m?.let { place(it, 0) }; val b = m?.let { place(it, 1) }
        if (a != null && b != null) {
            out["tc"] = "%.0f".format(java.util.Locale.US, Nav.bearingTrue(a.latitude, a.longitude, b.latitude, b.longitude))
            out["dist"] = "%.1f".format(java.util.Locale.US, Nav.distanceNm(a.latitude, a.longitude, b.latitude, b.longitude))
            out["var"] = "%.0f".format(java.util.Locale.US, -Nav.variation(a.latitude, a.longitude))
        }
        val p = AircraftProfile.current(act)
        if (p.cruiseTas > 0) out["tas"] = "%.0f".format(java.util.Locale.US, p.cruiseTas)
        if (p.cruiseGph > 0) out["gph"] = "%.1f".format(java.util.Locale.US, p.cruiseGph)
        return out
    }

    /** What the last measuring mark says, in words (also for the tests). */
    var said = ""
        private set
    /** Says something short to the pilot, when a tool needs it. */
    var onSay: ((String) -> Unit)? = null
    /** Asks for a circle's radius: given what it is, it answers with what it should be. */
    var onRadius: ((Double, (Double) -> Unit) -> Unit)? = null
    /** The radius the next circle is given by a tap: the last one used. */
    var lastNm = 5.0
    private var offPart = 0
    private var snapped = false
    private var toMap = false
    private var before: List<Mark>? = null
    private val look = Instrument(ctx.resources.displayMetrics.density)

    /** The finger's place, or the airport it is right on. */
    private fun onField(x: Float, y: Float): FloatArray {
        val f = seen?.let { ground?.airportAt(it, x, y) }
        if ((f != null) != snapped) { snapped = f != null; if (snapped) tick() }
        return f ?: floatArrayOf(x, y)
    }

    /** Points numbered 1, 2, 3…, and the lengths and courses written on lines; off, just the dots and lines. */
    var numbers = true

    /** The shape the shape tool draws. */
    var shape = Shape.LINE
    /** Screen pixels to a nautical mile, once a measured line has been told its length; 0 until then. */
    var pxPerNm = 0f
    /** Called as a stroke begins, so the open tray gets out of the way. */
    var onBegin: (() -> Unit)? = null
    var trayOpen: (() -> Boolean)? = null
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
    fun endPoly() { marks.lastOrNull()?.let { if (it.tool == Tool.POLY) it.open = false }; sel = null; invalidate() }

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
        marks.clear(); undone.clear(); edits.clear(); sel = null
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

    fun undo() {
        sel = null
        // The last thing done was a move or a change of length: that is what goes back.
        val was = edits.lastOrNull()
        if (was != null && was.size == marks.size) { edits.removeAt(edits.size - 1); putBack(was) }
        else marks.removeLastOrNull()?.let { undone.add(it) }
        invalidate()
    }
    fun clear() { marks.clear(); undone.clear(); edits.clear(); sel = null; invalidate() }

    // ------------------------------------------------------------------ holding a mark: moved, longer, shorter

    /** The mark picked up by a long press: it is moved by itself, and made longer or shorter by its ends. */
    private var sel: Mark? = null
    /** What of it the finger has: [FREE] nothing, [WHOLE] all of it, else the number of the handle. */
    private var grab = FREE
    private var gx = 0f
    private var gy = 0f
    private var orig = FloatArray(0)
    private var origAt = FloatArray(0)
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    /** The mark under a finger that has not moved yet, picked up if it stays. */
    private var armed: Mark? = null
    /** The hand is on a mark, but it may still be the chart that is meant. The chart is told of the finger only
     *  once it moves or lifts ([given]), so the chart's own long press never competes with picking the mark up. */
    private var passing = false
    private var given = false
    /** A touch that only let go of a mark: it writes nothing. */
    private var swallow = false
    private var letGo = false
    /** How everything was before each move, for undo. */
    private val edits = ArrayList<List<Mark>>()
    private var unmoved: List<Mark>? = null
    /** True while a mark is picked up (also for the tests). */
    val holding get() = sel != null

    private var due = 0L
    private val pick: Runnable = Runnable { pickUp() }
    private fun pickUp() {
        // The screen was busy and this comes late: the finger may have moved meanwhile, so its moves are heard first.
        // Once only: on a screen that stays busy, a finger that stays still still picks the mark up.
        if (armed != null && due > 0 && SystemClock.uptimeMillis() - due > 40) { due = 0; postDelayed(pick, 80); return }
        armed?.let { m ->
            armed = null
            removeCallbacks(snap); cur = null; held = false
            if (passing) passing = false else before?.let { putBack(it) }
            sel = m; take(WHOLE, lastX, lastY); tick(); invalidate()
        }
    }

    private fun disarm() { armed = null; removeCallbacks(pick) }

    private fun putBack(was: List<Mark>) {
        marks.clear(); marks.addAll(was)
        seen?.let { s -> for (m in marks) m.geo?.let { w -> s.place(w, m.pts) } }
    }

    private fun arm(m: Mark) { armed = m; due = SystemClock.uptimeMillis() + 350; postDelayed(pick, 350) }
    private fun under(x: Float, y: Float) = marks.indexOfLast { it.tool != Tool.NEON_FADE && near(it, x, y) < 18 * d }

    private fun take(h: Int, x: Float, y: Float) {
        val m = sel ?: return
        grab = h; gx = x; gy = y; orig = m.pts.toFloatArray(); origAt = handles(m)
        unmoved = marks.map { pin(it); it.copy() }
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    /** What of a held mark is under the finger. */
    private fun reach(m: Mark, x: Float, y: Float): Int {
        val h = handles(m)
        val short = h.size >= 4 && Math.hypot((h[h.size - 2] - h[0]).toDouble(), (h[h.size - 1] - h[1]).toDouble()) < 64 * d
        var best = FREE; var bd = (if (short) 16 else 28) * d
        for (i in 0 until h.size / 2) { val r = Math.hypot((h[2 * i] - x).toDouble(), (h[2 * i + 1] - y).toDouble()).toFloat(); if (r < bd) { bd = r; best = i } }
        return if (best != FREE) best else if (near(m, x, y) < 24 * d) WHOLE else FREE
    }

    private fun straight(m: Mark) = m.places == 4 && (m.shape == null || m.shape == Shape.LINE || m.shape == Shape.ARROW)

    private fun bounds(p: FloatArray, n: Int): FloatArray {
        val b = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        var i = 0
        while (i + 1 < n) { b[0] = minOf(b[0], p[i]); b[1] = minOf(b[1], p[i + 1]); b[2] = maxOf(b[2], p[i]); b[3] = maxOf(b[3], p[i + 1]); i += 2 }
        return b
    }

    /** A drawing that comes back to where it began, or a box, a circle, a triangle: sized by its corners. */
    private fun boxed(m: Mark): Boolean {
        if (straight(m) || m.tool == Tool.POLY || m.tool == Tool.OFF || m.tool == Tool.RADIAL || m.tool == Tool.CIRCLE) return false
        if (m.shape != null) return true
        val n = m.places; if (n < 8) return false
        val b = bounds(m.pts.toFloatArray(), n)
        return Math.hypot((m.pts[n - 2] - m.pts[0]).toDouble(), (m.pts[n - 1] - m.pts[1]).toDouble()) < 0.22 * maxOf(b[2] - b[0], b[3] - b[1])
    }

    /** The places a held mark is made longer or shorter by: x, y, x, y… */
    private fun handles(m: Mark): FloatArray {
        val p = m.pts; val n = m.places
        return when {
            m.tool == Tool.POINT || m.tool == Tool.PLANE || n < 2 -> floatArrayOf()
            m.tool == Tool.CIRCLE -> ring(m).let { if (it.size > 37) floatArrayOf(it[36], it[37]) else floatArrayOf() }
            m.tool == Tool.RADIAL -> floatArrayOf(p[2], p[3])
            m.tool == Tool.POLY || m.tool == Tool.OFF -> FloatArray(n) { p[it] }
            boxed(m) -> bounds(p.toFloatArray(), n).let { b -> floatArrayOf(b[0], b[1], b[2], b[1], b[0], b[3], b[2], b[3]) }
            n < 4 -> floatArrayOf()
            else -> floatArrayOf(p[0], p[1], p[n - 2], p[n - 1])
        }
    }

    /** The held mark follows the finger: all of it, or the end that was taken. */
    private fun carry(e: MotionEvent): Boolean {
        val m = sel
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (m != null) {
                unmoved?.let { if (Math.hypot((e.x - gx).toDouble(), (e.y - gy).toDouble()) < 3 * d) return true; edits.add(it); if (edits.size > 20) edits.removeAt(0); unmoved = null }
                change(m, e.x - gx, e.y - gy); m.geo = null
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { grab = FREE; unmoved = null; snapped = false; wasLevel = false }
        }
        invalidate()
        return true
    }

    private fun change(m: Mark, dx: Float, dy: Float) {
        val n = minOf(m.places, orig.size)
        if (grab == WHOLE) {
            // A radial stays on its beacon; only its far end is moved.
            var i = if (m.tool == Tool.RADIAL) 2 else 0
            while (i + 1 < n) { m.pts[i] = orig[i] + dx; m.pts[i + 1] = orig[i + 1] + dy; i += 2 }
            return
        }
        if (2 * grab + 1 >= origAt.size) return
        val x0 = origAt[2 * grab]; val y0 = origAt[2 * grab + 1]; val x = x0 + dx; val y = y0 + dy
        fun field() = if (ground != null) onField(x, y) else floatArrayOf(x, y)
        when {
            m.tool == Tool.CIRCLE -> radius(m, x, y)
            m.tool == Tool.RADIAL -> { m.pts[2] = x; m.pts[3] = y }
            m.tool == Tool.MEASURE || m.tool == Tool.POLY || m.tool == Tool.OFF -> { val q = field(); m.pts[2 * grab] = q[0]; m.pts[2 * grab + 1] = q[1] }
            straight(m) -> {
                // A straight line stays straight, and settles level or upright when it is nearly so.
                val f = if (grab == 0) 2 else 0; val lx = x - orig[f]; val ly = y - orig[f + 1]
                val len = Math.hypot(lx.toDouble(), ly.toDouble()); val ang = Math.toDegrees(Math.atan2(ly.toDouble(), lx.toDouble())); val step = Math.round(ang / 45.0) * 45.0
                val level = len > 12 * d && Math.abs(ang - step) < 2.5
                m.pts[2 * grab] = if (level) (orig[f] + len * Math.cos(Math.toRadians(step))).toFloat() else x
                m.pts[2 * grab + 1] = if (level) (orig[f + 1] + len * Math.sin(Math.toRadians(step))).toFloat() else y
                if (level != wasLevel) { wasLevel = level; if (level) tick() }
            }
            boxed(m) -> {
                // The corner across from the finger stays where it is.
                val fx = origAt[2 * (3 - grab)]; val fy = origAt[2 * (3 - grab) + 1]
                fun k(new: Float, old: Float, fix: Float): Float { val w = old - fix; if (Math.abs(w) < 2 * d) return 1f; val r = (new - fix) / w; val least = 10 * d / Math.abs(w); return if (Math.abs(r) < least) (if (r < 0) -least else least) else r }
                val kx = k(x, x0, fx); val ky = k(y, y0, fy)
                var i = 0; while (i + 1 < n) { m.pts[i] = fx + (orig[i] - fx) * kx; m.pts[i + 1] = fy + (orig[i + 1] - fy) * ky; i += 2 }
            }
            else -> {
                // Something drawn by hand is stretched and turned from its other end, keeping its form.
                val f = if (grab == 0) n - 2 else 0; val fx = orig[f]; val fy = orig[f + 1]
                val ux = x0 - fx; val uy = y0 - fy; val l2 = ux * ux + uy * uy; if (l2 < d * d) return
                val vx = x - fx; val vy = y - fy; val a = (ux * vx + uy * vy) / l2; val b = (ux * vy - uy * vx) / l2
                var i = 0; while (i + 1 < n) { val px = orig[i] - fx; val py = orig[i + 1] - fy; m.pts[i] = fx + a * px - b * py; m.pts[i + 1] = fy + b * px + a * py; i += 2 }
            }
        }
    }

    /** A circle drawn out to a place: its radius over the ground, in round miles. */
    private fun radius(m: Mark, x: Float, y: Float) {
        val g = ground ?: return
        val a = seen?.geo(m.pts[0], m.pts[1]) ?: return; val b = seen?.geo(x, y) ?: return
        val r = g.nm(a, b); m.nm = maxOf(0.1, if (r < 20) Math.round(r * 10) / 10.0 else Math.round(r).toDouble()); lastNm = m.nm
    }

    /** What is held, marked: open rings at its ends, that cover nothing under them. */
    private fun drawHeld(c: Canvas, m: Mark) {
        val h = handles(m)
        val at = if (h.isEmpty() && m.pts.size >= 2) floatArrayOf(m.pts[0], m.pts[1]) else h
        p.strokeCap = Paint.Cap.ROUND; p.pathEffect = null
        if (boxed(m)) { p.color = 0xFF1AA5F0.toInt(); p.strokeWidth = 1.5f * d; p.pathEffect = android.graphics.DashPathEffect(floatArrayOf(5 * d, 4 * d), 0f); c.drawRect(h[0], h[1], h[6], h[7], p); p.pathEffect = null }
        for (i in 0 until at.size / 2) {
            p.color = 0xFFFFFFFF.toInt(); p.strokeWidth = 5.5f * d; c.drawCircle(at[2 * i], at[2 * i + 1], 12 * d, p)
            p.color = 0xFF1AA5F0.toInt(); p.strokeWidth = 3 * d; c.drawCircle(at[2 * i], at[2 * i + 1], 12 * d, p)
        }
    }

    /** The hand on a chart: it moves the chart, and a long press on a mark picks the mark up. */
    private fun hand(e: MotionEvent): Boolean {
        val g = ground ?: return false
        if (onBegin == null) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            passing = false; follow()
            sel?.let { m ->
                val h = reach(m, e.x, e.y)
                if (h != FREE) { take(h, e.x, e.y); return true }
                sel = null; letGo = true; invalidate()
            }
            val i = under(e.x, e.y); if (i < 0 && !letGo) return false
            passing = true; given = false; if (i >= 0) arm(marks[i])
        }
        if (!passing || armed != null) return true
        // A tap that puts a mark down does only that: it opens nothing on the chart. A drag moves the chart as ever.
        if (letGo && !given && e.pointerCount == 1) {
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { passing = false; return true }
            if (Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) <= 10 * d) return true
        }
        if (!given) {
            given = true
            val down = MotionEvent.obtain(e.eventTime, e.eventTime, MotionEvent.ACTION_DOWN, downX, downY, 0)
            g.touch(down); down.recycle()
        }
        g.touch(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) passing = false
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val a = e.actionMasked
        if (a == MotionEvent.ACTION_DOWN) { rubbing = stylusErase(e); disarm(); swallow = false; letGo = false; grab = FREE; downX = e.x; downY = e.y }
        else if (a == MotionEvent.ACTION_MOVE && !rubbing && grab == FREE && stylusErase(e)) { rubbing = true; cur = null; removeCallbacks(snap) }
        lastX = e.x; lastY = e.y
        // Held still, it picks up what is under it; moved, lifted or joined by another finger, it does not.
        if (a != MotionEvent.ACTION_DOWN && armed != null && (a != MotionEvent.ACTION_MOVE || rubbing || Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) > 10 * d)) disarm()
        if (grab != FREE) { follow(); return carry(e) }
        if (tool == Tool.HAND && !rubbing) return hand(e)
        val g = ground
        if (g != null) follow()
        if (a == MotionEvent.ACTION_DOWN) { toMap = false; if (g != null) marks.forEach { pin(it) }; before = marks.map { it.copy() } }
        if (g != null) {
            if (toMap) { g.touch(e); if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) toMap = false; return true }
            else if (a == MotionEvent.ACTION_POINTER_DOWN && e.pointerCount == 2 && e.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS) {
                // A second finger: this is the chart being moved or zoomed. What the first had begun is taken back.
                removeCallbacks(snap); cur = null; held = false; rubbing = false; snapped = false
                before?.let { putBack(it) }
                toMap = true
                val down = MotionEvent.obtain(e.downTime, e.eventTime, MotionEvent.ACTION_DOWN, e.getX(0), e.getY(0), 0)
                g.touch(down); down.recycle(); g.touch(e)
                invalidate(); return true
            }
        }
        if (a == MotionEvent.ACTION_DOWN && !rubbing) sel?.let { m ->
            val h = reach(m, e.x, e.y)
            if (h != FREE) { onBegin?.invoke(); take(h, e.x, e.y); return true }
            // A touch away from it lets it go; a tap for that writes nothing.
            sel = null; letGo = true; invalidate()
            swallow = tool == Tool.POINT || tool == Tool.POLY || tool == Tool.PLANE || tool == Tool.CIRCLE || tool == Tool.OFF || tool == Tool.RADIAL
        }
        if (swallow) return true
        val on = if (a == MotionEvent.ACTION_DOWN && !rubbing && tool != Tool.ERASER && tool != Tool.MOVE) under(e.x, e.y) else -1
        if (a == MotionEvent.ACTION_UP && letGo) cur?.let { m ->
            val b = bounds(m.pts.toFloatArray(), m.places); if (maxOf(b[2] - b[0], b[3] - b[1]) < 6 * d) { marks.remove(m); cur = null }
        }
        val used = write(e)
        // A question was asked instead (a scale, a radius): then nothing is picked up.
        val asked = cur == null && (tool == Tool.CIRCLE || (tool == Tool.MEASURE && g == null))
        if (on >= 0 && !asked) before?.getOrNull(on)?.let { arm(it) }
        // What the finger changed is pinned to the ground afresh.
        if (g != null) cur?.geo = null
        return used
    }

    private fun write(e: MotionEvent): Boolean {
        val g = ground
        val x: Float; val y: Float
        if (g != null && !rubbing && (tool == Tool.MEASURE || tool == Tool.POLY || tool == Tool.CIRCLE || tool == Tool.OFF)) { val q = onField(e.x, e.y); x = q[0]; y = q[1] }
        else { x = e.x; y = e.y }
        if (rubbing) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); erase(x, y) }
                MotionEvent.ACTION_MOVE -> Stylus.along(e) { ex, ey -> erase(ex, ey) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> rubbing = false
            }
            invalidate()
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // A tap that closes the open tray writes no dot.
                if (tool in setOf(Tool.PEN, Tool.MARKER, Tool.PENCIL, Tool.NEON) && trayOpen?.invoke() == true) letGo = true
                onBegin?.invoke()
                parent?.requestDisallowInterceptTouchEvent(true)
                stillX = x; stillY = y; held = false
                when (tool) {
                    Tool.ERASER -> erase(x, y)
                    Tool.MEASURE -> {
                        // A tap on a measured line's middle asks how long it really is, to set the scale.
                        val hit = if (g != null) null else marks.lastOrNull { m -> m.tool == Tool.MEASURE && m.pts.size >= 4 && (
                            Math.hypot(((m.pts[0] + m.pts[2]) / 2 - x).toDouble(), ((m.pts[1] + m.pts[3]) / 2 - y).toDouble()) < 26 * d ||
                            look.beside(m.pts[0], m.pts[1], m.pts[2], m.pts[3], 2).let { q -> Math.abs(q[0] - x) < 60 * d && Math.abs(q[1] - y) < 22 * d }) }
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
                    // A radial: from the beacon the finger lands on, out to wherever it is drawn.
                    Tool.RADIAL -> {
                        val v = seen?.let { g?.vorNear(it, x, y) }
                        if (v == null) { onSay?.invoke("Start on a VOR, then drag to your place"); cur = null }
                        else {
                            val q = seen!!.screen(v.lat, v.lon); tick()
                            cur = Mark(Tool.RADIAL, color, arrayListOf(q[0], q[1], x, y), w = size).also { it.nav = v; marks.add(it); undone.clear() }
                        }
                    }
                    // A circle: a tap gives the usual radius, a drag sets it, a tap on its reading asks for it.
                    Tool.CIRCLE -> {
                        val hit = marks.lastOrNull { m -> m.tool == Tool.CIRCLE && ringTop(m).let { q -> Math.abs(q[0] - e.x) < 44 * d && Math.abs(q[1] - e.y) < 20 * d } }
                        if (hit != null) { cur = null; onRadius?.invoke(hit.nm) { v -> if (v > 0) { hit.nm = v; lastNm = v; invalidate() } } }
                        else cur = Mark(Tool.CIRCLE, color, arrayListOf(x, y), w = size).also { it.nm = lastNm; marks.add(it); undone.clear() }
                    }
                    // Off course: drag the course that was planned, then touch where the aeroplane is.
                    Tool.OFF -> {
                        val m = marks.lastOrNull { it.tool == Tool.OFF }
                        val part = m?.let { o -> (0 until o.pts.size / 2).firstOrNull { Math.hypot((o.pts[2 * it] - e.x).toDouble(), (o.pts[2 * it + 1] - e.y).toDouble()) < 22 * d } }
                        if (m != null && part != null) { cur = m; offPart = part }
                        else if (m != null && m.pts.size == 4) { m.pts.add(e.x); m.pts.add(e.y); cur = m; offPart = 2 }
                        else { cur = Mark(Tool.OFF, color, arrayListOf(x, y, x, y), w = size).also { marks.add(it); undone.clear() }; offPart = 1 }
                    }
                    // Select: the nearest mark under the finger is picked up at once, and follows it.
                    Tool.MOVE -> { sel = marks.lastOrNull { m -> near(m, x, y) < 28 * d }; if (sel != null) { take(WHOLE, x, y); tick() } }
                    Tool.SHAPE, Tool.HILINE -> cur = Mark(tool, color, arrayListOf(x, y, x, y), w = size,
                        shape = if (tool == Tool.SHAPE) shape else null).also { marks.add(it); undone.clear() }
                    Tool.PLANE -> { marks.add(Mark(Tool.PLANE, color, arrayListOf(x, y, 0f), w = size)); undone.clear() }
                    else -> { cur = Mark(tool, color, arrayListOf(x, y), w = size).also { marks.add(it); undone.clear() } }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                when (tool) {
                    Tool.ERASER -> erase(x, y)
                    Tool.MEASURE, Tool.SHAPE -> cur?.let { m -> if (m.pts.size >= 4) {
                        // A right angle sets off the way the finger does.
                        if ((m.shape == Shape.CORNER || m.shape == Shape.CORNER_UP) && Math.hypot((x - m.pts[0]).toDouble(), (y - m.pts[1]).toDouble()) < 24 * d)
                            m.shape = if (Math.abs(y - m.pts[1]) > Math.abs(x - m.pts[0])) Shape.CORNER_UP else Shape.CORNER
                        m.pts[2] = x; m.pts[3] = y
                    } }
                    Tool.MOVE -> {}
                    Tool.POINT -> {}
                    Tool.RADIAL -> cur?.let { m -> m.pts[2] = x; m.pts[3] = y }
                    Tool.CIRCLE -> cur?.let { m -> if (Math.hypot((x - m.pts[0]).toDouble(), (y - m.pts[1]).toDouble()) > 16 * d) radius(m, x, y) }
                    Tool.OFF -> cur?.let { m -> if (m.pts.size > 2 * offPart + 1) { m.pts[2 * offPart] = if (offPart == 2) e.x else x; m.pts[2 * offPart + 1] = if (offPart == 2) e.y else y } }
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
                cur?.let { if (it.tool == Tool.NEON_FADE) it.t = SystemClock.uptimeMillis() }
                // A shape too small to be meant is a slip of the finger.
                cur?.let { m -> if ((m.tool == Tool.SHAPE || m.tool == Tool.MEASURE || m.tool == Tool.HILINE || m.tool == Tool.RADIAL || (m.tool == Tool.OFF && offPart < 2)) && m.pts.size >= 4 &&
                    Math.hypot((m.pts[2] - m.pts[0]).toDouble(), (m.pts[3] - m.pts[1]).toDouble()) < 6 * d) marks.remove(m) }
                // On a chart a box or a circle becomes its outline, so it turns and grows with the ground.
                if (g != null) cur?.let { m -> outline(m); m.geo = null }
                if (tool != Tool.POLY) cur = null
                snapped = false
                wasLevel = false
            }
        }
        invalidate()
        return true
    }

    /** Where a right angle turns. */
    private fun bend(m: Mark) = if (m.shape == Shape.CORNER) m.pts[2] to m.pts[1] else m.pts[0] to m.pts[3]

    private fun outline(m: Mark) {
        if (m.pts.size < 4) return
        val l = minOf(m.pts[0], m.pts[2]); val r = maxOf(m.pts[0], m.pts[2]); val t = minOf(m.pts[1], m.pts[3]); val b = maxOf(m.pts[1], m.pts[3])
        val q = when (m.shape) {
            Shape.RECT -> listOf(l, t, r, t, r, b, l, b, l, t)
            Shape.CORNER, Shape.CORNER_UP -> bend(m).let { (kx, ky) -> listOf(m.pts[0], m.pts[1], kx, ky, m.pts[2], m.pts[3]) }
            Shape.TRIANGLE -> listOf((l + r) / 2, t, r, b, l, b, (l + r) / 2, t)
            Shape.OVAL -> (0..72).flatMap { i -> val a = Math.toRadians(i * 5.0); listOf(((l + r) / 2 + (r - l) / 2 * Math.cos(a)).toFloat(), ((t + b) / 2 + (b - t) / 2 * Math.sin(a)).toFloat()) }
            else -> return
        }
        m.shape = null; m.pts.clear(); m.pts.addAll(q)
    }

    /** A circle's points on the screen: every five degrees around its middle, at its radius over the ground. */
    private fun ring(m: Mark): FloatArray {
        val s = seen ?: return floatArrayOf(); val c = place(m, 0) ?: return floatArrayOf()
        val out = FloatArray(146)
        for (i in 0..72) { val q = Nav.destination(c.latitude, c.longitude, i * 5.0, m.nm).let { s.screen(it.latitude, it.longitude) }; out[2 * i] = q[0]; out[2 * i + 1] = q[1] }
        return out
    }

    /** Where a circle's reading stands: over its highest point on the screen. */
    private fun ringTop(m: Mark): FloatArray {
        val r = ring(m); if (r.isEmpty()) return floatArrayOf(-9999f, -9999f)
        return floatArrayOf(m.pts[0], (0..72).minOf { r[2 * it + 1] } - 17 * d)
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
                Shape.CORNER, Shape.CORNER_UP -> bend(m).let { (kx, ky) -> minOf(distSeg(x, y, p[0], p[1], kx, ky), distSeg(x, y, kx, ky, p[2], p[3])) }
                Shape.OVAL -> {
                    val cx = (l + r) / 2; val cy = (t + b) / 2; val rx = maxOf(1f, (r - l) / 2); val ry = maxOf(1f, (b - t) / 2)
                    val k = Math.hypot(((x - cx) / rx).toDouble(), ((y - cy) / ry).toDouble()).toFloat()
                    Math.abs(k - 1f) * minOf(rx, ry)
                }
                null -> Float.MAX_VALUE
            }
        }
        if (m.tool == Tool.CIRCLE) {
            val r = ring(m); var best = Math.hypot((p[0] - x).toDouble(), (p[1] - y).toDouble()).toFloat()
            var i = 2; while (i + 1 < r.size) { best = minOf(best, distSeg(x, y, r[i - 2], r[i - 1], r[i], r[i + 1])); i += 2 }
            return best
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
        if (hit != null) { marks.remove(hit); undone.add(hit); edits.clear() }
    }

    override fun onDraw(c: Canvas) {
        if (ground != null && seen == null) { follow(); if (seen == null) return }
        val now = SystemClock.uptimeMillis()
        var live = false
        val it = marks.iterator()
        while (it.hasNext()) {
            val m = it.next()
            // Fading neon stays bright two seconds after the finger lifts, then fades over two more.
            if (m.tool == Tool.NEON_FADE && m.t > 0 && now - m.t > 4000) { it.remove(); continue }
            if (m.shape != null) { drawShape(c, m); continue }
            if (m.tool == Tool.MEASURE) { drawMeasure(c, m); continue }
            if (m.tool == Tool.RADIAL) { drawRadial(c, m); continue }
            if (m.tool == Tool.CIRCLE) { drawCircle(c, m); continue }
            if (m.tool == Tool.OFF) { drawOff(c, m); continue }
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
                        var i = 2
                        while (i + 1 < m.pts.size) { lineTo(m.pts[i], m.pts[i + 1]); i += 2 }
                        if (InkDot.has(m.pts.toFloatArray())) InkDot.into(this, m.pts[0], m.pts[1])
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
                            p.color = (m.color and 0x00FFFFFF) or ((0x50 * fade).toInt() shl 24); p.strokeWidth = 16 * d * m.w
                            c.drawPath(path, p)
                            p.color = (m.color and 0x00FFFFFF) or ((0xE6 * fade).toInt() shl 24); p.strokeWidth = 8 * d * m.w
                            c.drawPath(path, p)
                            p.color = 0x00FFFFFF or ((0xF0 * fade).toInt() shl 24); p.strokeWidth = 3f * d * m.w
                        }
                        Tool.RULER -> { p.color = m.color; p.strokeWidth = 3 * d * m.w; p.strokeCap = Paint.Cap.ROUND }
                        Tool.HILINE -> { p.color = (m.color and 0x00FFFFFF) or 0x66000000; p.strokeWidth = 16 * d * m.w; p.strokeCap = Paint.Cap.ROUND }
                        Tool.POLY -> { p.color = m.color; p.strokeWidth = 2.6f * d * m.w; p.strokeCap = Paint.Cap.ROUND }
                        else -> { p.color = m.color; p.strokeWidth = 3.2f * d * m.w; p.strokeCap = Paint.Cap.ROUND }
                    }
                    if (m.tool == Tool.PEN && InkDot.has(m.pts.toFloatArray(), InkDot.tremble(p.strokeWidth))) {
                        InkDot.into(path, m.pts[0], m.pts[1]); p.strokeWidth *= InkDot.FULL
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
        sel?.let { m -> if (marks.none { it === m }) sel = null else drawHeld(c, m) }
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
            Shape.CORNER, Shape.CORNER_UP -> bend(m).let { (kx, ky) -> c.drawPath(Path().apply { moveTo(m.pts[0], m.pts[1]); lineTo(kx, ky); lineTo(m.pts[2], m.pts[3]) }, p) }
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

    private fun miles(nm: Double) = when {
        nm < 1 -> "%.2f NM".format(nm)
        nm < 100 -> "%.1f NM".format(nm)
        else -> "%.0f NM".format(nm)
    }
    private fun dots(vararg s: String) = s.filter { it.isNotEmpty() }.joinToString(" · ")

    /** Connect two points: the line, a knob at each end, its length and its course. Over a picture, a tap on the reading sets the scale. */
    private fun drawMeasure(c: Canvas, m: Mark) {
        if (m.pts.size < 4) return
        val (x0, y0, x1, y1) = m.pts
        look.line(c, x0, y0, x1, y1, m.color); look.knob(c, x0, y0, m.color); look.knob(c, x1, y1, m.color)
        val l = Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
        if (l < 6 * d || !numbers) return
        val q = look.beside(x0, y0, x1, y1, 2)
        val g = ground; val a = if (g != null) place(m, 0) else null; val b = if (g != null) place(m, 1) else null
        if (g != null && a != null && b != null) {
            val nm = g.nm(a, b); said = dots(miles(nm), Nav.deg(g.magnetic(a, b)) + "M", g.time(nm))
            look.onLine(c, x0, y0, x1, y1, listOf(Nav.deg(g.magnetic(a, b)) + "M", miles(nm), g.time(nm)).filter { it.isNotEmpty() }.joinToString("  "))
            look.knob(c, x0, y0, m.color); look.knob(c, x1, y1, m.color)
        } else look.pill(c, q[0], q[1], len(l), bearing(x0, y0, x1, y1) + (if (pxPerNm > 0) "" else " · tap to set scale"))
    }

    /** The line tool: each leg's course and length, and the total at the end. */
    private fun drawLegs(c: Canvas, m: Mark) {
        val n = m.pts.size / 2
        for (i in 0 until n) look.knob(c, m.pts[2 * i], m.pts[2 * i + 1], m.color, 5f)
        if (!numbers) return
        val g = ground
        var total = 0f; var way = 0.0
        for (i in 1 until n) {
            val x0 = m.pts[2 * i - 2]; val y0 = m.pts[2 * i - 1]; val x1 = m.pts[2 * i]; val y1 = m.pts[2 * i + 1]
            val l = Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
            total += l
            val a = if (g != null) place(m, i - 1) else null; val b = if (g != null) place(m, i) else null
            val nm = if (g != null && a != null && b != null) g.nm(a, b) else 0.0
            way += nm
            if (l <= 44 * d) continue
            if (g != null && a != null && b != null) look.onLine(c, x0, y0, x1, y1, listOf(Nav.deg(g.magnetic(a, b)) + "M", miles(nm), g.time(nm)).filter { it.isNotEmpty() }.joinToString("  "))
            else look.onLine(c, x0, y0, x1, y1, bearing(x0, y0, x1, y1) + "  " + len(l))
        }
        if (g != null) said = dots(miles(way), g.time(way))
        if (n > 2) {
            val x = m.pts[2 * n - 2]; val y = m.pts[2 * n - 1] + 30 * d
            if (g != null) look.pill(c, x, y, "Total " + miles(way), g.time(way)) else look.pill(c, x, y, "Total " + len(total))
        }
    }

    /** A radial: which one it is, how far out, and the course to the station. */
    private fun drawRadial(c: Canvas, m: Mark) {
        val v = m.nav ?: return; val g = ground ?: return; val b = place(m, 1) ?: return
        val (x0, y0, x1, y1) = m.pts
        look.line(c, x0, y0, x1, y1, m.color); look.knob(c, x0, y0, Instrument.GREY, 5f); look.knob(c, x1, y1, m.color)
        // The station's own variation: the one its compass rose is set to, which is what the needle shows.
        val r = (Nav.bearingTrue(v.lat, v.lon, b.latitude, b.longitude) - (if (v.magVar != 0.0) v.magVar else Nav.variation(v.lat, v.lon)) + 360) % 360
        val nm = Nav.distanceNm(v.lat, v.lon, b.latitude, b.longitude)
        val R = Nav.deg(r).dropLast(1)
        said = "${v.id} R-$R · ${miles(nm)}"
        if (numbers) look.pill(c, x1, y1 - 34 * d, "${v.id} R-$R", "${miles(nm)} · to it ${Nav.deg((r + 180) % 360)}")
    }

    private fun drawCircle(c: Canvas, m: Mark) {
        val r = ring(m); if (r.isEmpty()) return
        val path = Path().apply { moveTo(r[0], r[1]); var i = 2; while (i + 1 < r.size) { lineTo(r[i], r[i + 1]); i += 2 }; close() }
        f.style = Paint.Style.FILL; f.color = (m.color and 0x00FFFFFF) or 0x14000000; c.drawPath(path, f)
        look.path(c, path, m.color, 2.2f); look.knob(c, m.pts[0], m.pts[1], m.color, 4.5f)
        said = miles(m.nm)
        if (numbers) { val q = ringTop(m); look.pill(c, q[0], q[1], if (m.nm == Math.floor(m.nm)) "%.0f NM".format(m.nm) else miles(m.nm)) }
    }

    /**
     * Off course: the course as planned (dashed), the way really made from the start to where the
     * aeroplane is, and the way from there straight to the destination: how far off, how much to turn.
     */
    private fun drawOff(c: Canvas, m: Mark) {
        val g = ground ?: return
        if (m.pts.size < 4) return
        val a = place(m, 0) ?: return; val b = place(m, 1) ?: return
        val x0 = m.pts[0]; val y0 = m.pts[1]; val x1 = m.pts[2]; val y1 = m.pts[3]
        look.line(c, x0, y0, x1, y1, m.color, 2f, dashed = true)
        val at = if (m.pts.size >= 6) place(m, 2) else g.me()
        if (at != null) {
            val q = if (m.pts.size >= 6) floatArrayOf(m.pts[4], m.pts[5]) else seen!!.screen(at.latitude, at.longitude)
            look.line(c, x0, y0, q[0], q[1], Instrument.AMBER); look.line(c, q[0], q[1], x1, y1, Instrument.GREEN)
            look.knob(c, x0, y0, m.color); look.knob(c, x1, y1, m.color); look.knob(c, q[0], q[1], Instrument.AMBER)
            val off = Nav.crossTrack(a.latitude, a.longitude, b.latitude, b.longitude, at.latitude, at.longitude)
            val made = Nav.bearingTrue(a.latitude, a.longitude, at.latitude, at.longitude)
            val turn = Math.round((Nav.bearingTrue(at.latitude, at.longitude, b.latitude, b.longitude) - made + 540) % 360 - 180).toInt()
            val l1 = if (Math.abs(off) < 0.05) "On course" else miles(Math.abs(off)) + (if (off > 0) " right" else " left")
            val l2 = (if (turn == 0) "Hold" else "Turn ${Math.abs(turn)}° " + (if (turn > 0) "right" else "left")) + " → " + Nav.deg(g.magnetic(at, b)) + "M"
            said = "$l1 · $l2"
            if (numbers) look.pill(c, q[0], q[1] - 42 * d, l1, l2, dots(miles(g.nm(at, b)) + " to go", g.time(g.nm(at, b))))
        } else {
            look.knob(c, x0, y0, m.color); look.knob(c, x1, y1, m.color)
            if (cur !== m) { val q = look.beside(x0, y0, x1, y1, 1); look.pill(c, q[0], q[1], "Now tap where you are") }
        }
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
        private const val FREE = -2
        private const val WHOLE = -1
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

        /**
         * Puts the palette over a chart away. What was written stays on the chart, pinned to the ground,
         * and is kept for next time; the finger moves the chart again.
         */
        private fun shut(content: FrameLayout, box: View, act: Activity) {
            content.removeView(box)
            val host = act as? InkHost ?: return
            host.mapInk?.let { ink ->
                ink.endPoly(); ink.tool = Tool.HAND; ink.onBegin = null; ink.trayOpen = null; ink.onSay = null; ink.onRadius = null
                (ink.parent as? ViewGroup)?.let { p -> p.findViewWithTag<View>("ink_plotter")?.let { p.removeView(it) } }
            }
            host.keepInk()
        }

        /** Opens the palette over the screen, or over [host] — a full-screen picture, say (or closes it when open). */
        fun toggle(act: Activity, host: FrameLayout? = null) {
            val content = host ?: act.findViewById<FrameLayout>(android.R.id.content) ?: return
            content.findViewWithTag<View>(TAG)?.let {
                if (host != null) { showBar(host, !barShown(host)); return }
                shut(content, it, act); return
            }
            val dd = act.resources.displayMetrics.density
            fun dp(v: Int) = (v * dd).toInt()
            Instrument.load(act)
            val prefs = VaultLock.prefs(act)
            val box = FrameLayout(act).apply { tag = TAG; elevation = dp(30).toFloat() }
            // On a chart the sheet is the chart's own, lying on it under the buttons; elsewhere a new one over the screen.
            val chart = if (host == null) (act as? InkHost)?.mapInk?.takeIf { it.ground != null } else null
            val ink = (chart ?: InkSheet(act)).apply { color = prefs.getInt("ink_color", 0xFFFF3B30.toInt()); if (chart == null) pxPerNm = scaleNm else tool = Tool.PEN }
            if (chart == null) box.addView(ink, FrameLayout.LayoutParams(-1, -1))
            var plotter: PlotterSheet? = null
            fun laid(v: View) { val p = if (chart != null) ink.parent as ViewGroup else box; p.addView(v, p.indexOfChild(ink) + 1, FrameLayout.LayoutParams(-1, -1)) }
            ink.onSay = { t -> android.widget.Toast.makeText(act, t, android.widget.Toast.LENGTH_SHORT).show() }
            ink.onRadius = { was, done ->
                val field = android.widget.EditText(act).apply {
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                    setText(if (was == Math.floor(was)) "%.0f".format(was) else "%.1f".format(java.util.Locale.US, was)); selectAll()
                }
                android.app.AlertDialog.Builder(act).setTitle("Radius, nautical miles").setView(field)
                    .setPositiveButton("OK") { _, _ -> field.text.toString().replace(',', '.').toDoubleOrNull()?.let { if (it in 0.1..500.0) done(it) } }
                    .setNegativeButton("Cancel", null).show()
            }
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
            val panelBg = { r: Int -> GradientDrawable().apply { setColor(0xF21D3653.toInt()); cornerRadius = dp(r).toFloat(); setStroke(dp(1), 0x26FFFFFF) } }
            val bar = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(6), dp(8), dp(6)); layoutDirection = View.LAYOUT_DIRECTION_LTR
                background = panelBg(12); elevation = dp(16).toFloat()
            }
            val tray = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(10), dp(10), dp(10)); isClickable = true
                background = panelBg(12).apply { setColor(0xF714273C.toInt()) }; layoutDirection = View.LAYOUT_DIRECTION_LTR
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
                background = GradientDrawable().apply { cornerRadius = dp(7).toFloat(); setColor(0xFF1AA5F0.toInt()) }
                contentDescription = "Tools"
            }
            // The tool to go back to when the hand is put down.
            var lastTool = Tool.PEN
            fun mark() {
                toolViews.forEach { (t, v) ->
                    val on = t == ink.tool
                    v.background = GradientDrawable().apply { cornerRadius = dp(7).toFloat(); setColor(if (on) 0xFF1AA5F0.toInt() else 0xFF0E1A26.toInt()) }
                    v.setColorFilter(if (on) 0xFFFFFFFF.toInt() else 0xD9FFFFFF.toInt())
                }
                val on = ink.tool != Tool.HAND
                if (on) lastTool = ink.tool
                toolRes[lastTool]?.let { curBtn.setImageResource(it) }
                // One of the two is lit, never both: the hand, or the tool.
                curBtn.background = GradientDrawable().apply { cornerRadius = dp(7).toFloat(); setColor(if (on) 0xFF1AA5F0.toInt() else 0xFF0E1A26.toInt()) }
                curBtn.setColorFilter(if (on) 0xFFFFFFFF.toInt() else 0xD9FFFFFF.toInt())
                curBtn.isSelected = on; toolViews[Tool.HAND]?.isSelected = !on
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
            ink.trayOpen = { trayBox.visibility == View.VISIBLE }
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
                Shape.OVAL to R.drawable.ic_tool_oval, Shape.TRIANGLE to R.drawable.ic_tool_triangle, Shape.CORNER to R.drawable.ic_tool_corner)
            ink.shape = try { Shape.valueOf(prefs.getString("ink_shape", "LINE") ?: "LINE") } catch (e: Exception) { Shape.LINE }
            val names = mapOf(Tool.HAND to "Hand", Tool.PEN to "Pen", Tool.MARKER to "Marker", Tool.SHAPE to "Shapes", Tool.ERASER to "Eraser",
                Tool.MOVE to "Select", Tool.RULER to "Ruler", Tool.POINT to "Points", Tool.MEASURE to "Measure", Tool.POLY to "Route",
                Tool.PLANE to "Airplane", Tool.NEON_FADE to "Laser", Tool.RADIAL to "VOR radial", Tool.CIRCLE to "NM circle", Tool.OFF to "Off course")
            val tiles = ArrayList<View>()
            var handBtn: View? = null
            for ((t, res) in listOf(Tool.HAND to R.drawable.ic_tool_hand, Tool.PEN to R.drawable.ic_tool_pen, Tool.MARKER to R.drawable.ic_tool_highlight,
                Tool.SHAPE to (shapeIcon[ink.shape] ?: R.drawable.ic_tool_shapes),
                Tool.ERASER to R.drawable.ic_tool_eraser, Tool.MOVE to R.drawable.ic_tool_select, Tool.RULER to R.drawable.ic_ruler,
                Tool.POINT to R.drawable.ic_tool_point, Tool.MEASURE to R.drawable.ic_tool_measure, Tool.POLY to R.drawable.ic_tool_poly, Tool.PLANE to R.drawable.ic_tool_plane,
                Tool.RADIAL to R.drawable.ic_tool_radial, Tool.CIRCLE to R.drawable.ic_tool_circle, Tool.OFF to R.drawable.ic_tool_offcourse,
                Tool.NEON_FADE to R.drawable.ic_tool_neon_fade)) {
                // The chart has its own ruler and its own aeroplane; the miles and the beacons are only on a chart.
                if (if (chart != null) t == Tool.RULER || t == Tool.PLANE else t == Tool.RADIAL || t == Tool.CIRCLE || t == Tool.OFF) continue
                toolRes[t] = res
                val v = icon(res) {
                    ink.endPoly(); ink.tool = t; mark()
                    if (t == Tool.OFF) ink.onSay?.invoke("Drag your planned course, then tap where you are")
                    if (t == Tool.RADIAL) ink.onSay?.invoke("Start on a VOR and drag to your place")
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
                // Six of them: as wide as the tray is on a phone.
                shapes.addView(icon(res) {
                    ink.shape = sh; prefs.edit().putString("ink_shape", sh.name).apply()
                    toolViews[Tool.SHAPE]?.setImageResource(res); toolRes[Tool.SHAPE] = res
                    ink.tool = Tool.SHAPE; mark(); shapes.visibility = View.GONE; closeTray()
                }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(2) })
                shapes.getChildAt(shapes.childCount - 1).contentDescription = "shape " + sh.name.lowercase()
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
                if (pl != null) { (pl.parent as? ViewGroup)?.removeView(pl); plotter = null; plotBtn.background = null }
                else {
                    plotter = PlotterSheet(act, ink).also { it.tag = "ink_plotter"; laid(it) }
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
                    calc = FlightCalc.card(act, if (chart != null) chart.known(act) else emptyMap()).also { box.addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(12), dp(90), 0, 0) }) }
                    calcBtn.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x552D8CFF) }
                    closeTray()
                }
            }
            calcBtn.setOnLongClickListener { act.startActivity(android.content.Intent(act, E6bActivity::class.java)); true }
            // The wind side of the flight computer, see-through and movable over the picture.
            var wind: View? = null
            val windBtn = icon(R.drawable.ic_tool_wind) {}
            fun closeWind() { wind?.let { box.removeView(it) }; wind = null; windBtn.background = null }
            windBtn.setOnClickListener {
                if (wind != null) closeWind()
                else {
                    wind = WindSide(act, if (chart != null) AircraftProfile.current(act).cruiseTas.toFloat().takeIf { it > 0 } ?: 150f else 150f) { closeWind() }.also { box.addView(it, if (chart != null) 0 else 1, FrameLayout.LayoutParams(-1, -1)) }
                    windBtn.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x552D8CFF) }
                    closeTray()
                }
            }
            // The slide-rule side of the flight computer, the wind side behind it.
            val discBtn = icon(R.drawable.ic_tool_disc) {}
            discBtn.contentDescription = "disc"
            val deck = FlightDeck(act, if (chart != null) AircraftProfile.current(act).cruiseTas.toFloat().takeIf { it > 0 } ?: 150f else 150f) { on ->
                discBtn.background = if (on) GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x552D8CFF) } else null
            }
            discBtn.setOnClickListener { deck.toggle(box, if (chart != null) 0 else 1); closeTray() }
            // How big the instruments are drawn: the pilot's, and kept.
            fun sized(by: Float) { Instrument.resize(act, by); ink.invalidate(); plotter?.invalidate(); chart?.ground?.redraw() }
            fun sign(t: String, by: Float) = TextView(act).apply { text = t; textSize = 20f; gravity = Gravity.CENTER; setTextColor(0xFFFFFFFF.toInt()); contentDescription = if (by > 1) "Bigger" else "Smaller"
                setTypeface(typeface, android.graphics.Typeface.BOLD); background = GradientDrawable().apply { cornerRadius = dp(7).toFloat(); setColor(0xFF0E1A26.toInt()) }; setOnClickListener { sized(by) } }
            section("Chart")
            grid(listOf(tile(plotBtn, "Plotter"), tile(discBtn, "E6B disc"), tile(calcBtn, "Computer"), tile(windBtn, "Wind side"), tile(numBtn, "Labels")))
            // The colour: a ringed dot on the capsule; the colours and sizes in the tray.
            val swatch = View(act)
            fun paintSwatch() { swatch.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ink.color); setStroke(dp(2), 0xFFFFFFFF.toInt()) } }
            paintSwatch()
            val colourViews = ArrayList<Pair<Int, View>>()
            fun paintColours() = colourViews.forEach { (cl, v) ->
                v.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(cl)
                    if (cl == ink.color) setStroke(dp(3), 0xFF1AA5F0.toInt()) else setStroke(dp(1), 0xFF636366.toInt()) }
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
                    setColor(if (sizes[i] == ink.size) 0x442D8CFF else 0x14FFFFFF); if (sizes[i] == ink.size) setStroke(dp(2), 0xFF1AA5F0.toInt()) }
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

            curBtn.setOnClickListener {
                // From the hand, a tap takes the tool up again; with the tool in the hand, it opens them all.
                if (ink.tool == Tool.HAND) { ink.endPoly(); ink.tool = lastTool; mark() } else openTray(trayBox.visibility != View.VISIBLE)
            }
            swatch.setOnClickListener { openTray(trayBox.visibility != View.VISIBLE) }
            // The size of the instruments and their lettering, always at hand.
            val sizeKeys = listOf(sign("−", 1 / 1.15f), sign("+", 1.15f))
            handBtn?.let { bar.addView(it, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(4) }) }
            bar.addView(curBtn, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(6) })
            bar.addView(swatch, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginStart = dp(4); marginEnd = dp(8) })
            bar.addView(icon(R.drawable.ic_undo) { ink.undo() }, LinearLayout.LayoutParams(dp(40), dp(40)))
            for (v in sizeKeys) bar.addView(v, LinearLayout.LayoutParams(dp(34), dp(40)).apply { marginStart = dp(4) })
            bar.addView(icon(R.drawable.ic_check) { closeTray(); if (host != null) showBar(host, false) else shut(content, box, act) }.apply {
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
 * A plotter laid over the picture or the chart: a slim straightedge between two ends, and a compass
 * rose around the first. Each end is put where it belongs with a finger, or the whole of it slid by
 * its middle. On a chart it lies on the ground, moves with it, and reads the real miles and the
 * magnetic and true courses; over a picture it reads by the scale that was set, north up.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class PlotterSheet(ctx: Context, private val sheet: InkSheet) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val look = Instrument(d)
    /** The two ends on the screen: x, y, x, y. */
    private val pts = arrayListOf(0f, 0f, 0f, 0f)
    private var geo: DoubleArray? = null
    private var seen: InkGround.Shot? = null
    private var placed = false
    private var hold = 0 // 0 none, 1 the first end, 2 the second, 3 the whole
    private var lx = 0f
    private var ly = 0f
    private val from = FloatArray(8)
    private val who = IntArray(2)
    private val watch: () -> Unit = { follow() }
    /** On a page of its own: the pixels of a mile, what is read between the ends, where north is, a tap on the band, and whether the pen writes along it. */
    var perNm: (() -> Float)? = null
    var said: ((FloatArray) -> Pair<String, String>)? = null
    var north: () -> Float = { 0f }
    var onTap: (() -> Unit)? = null
    var lets: () -> Boolean = { false }
    private var x0 = 0f
    private var y0 = 0f

    override fun onAttachedToWindow() { super.onAttachedToWindow(); sheet.ground?.watchers?.add(watch) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); sheet.ground?.watchers?.remove(watch) }

    private fun follow() {
        val s = sheet.ground?.takeIf { it.ready() }?.now() ?: return
        if (s == seen || !placed) { seen = s; return }
        val g = geo ?: seen?.world(pts, 4) ?: return
        geo = g; seen = s; s.place(g, pts); invalidate()
    }

    private fun first() {
        if (placed || width == 0) return
        val r = minOf(width * 0.34f, 170 * d)
        pts[0] = width / 2f - r; pts[1] = height * 0.5f + r * 0.6f; pts[2] = width / 2f + r; pts[3] = height * 0.5f - r * 0.6f
        placed = true
        sheet.ground?.takeIf { it.ready() }?.let { seen = it.now() }
    }

    private fun off(x: Float, y: Float): Float {
        val dx = pts[2] - pts[0]; val dy = pts[3] - pts[1]; val l2 = dx * dx + dy * dy
        val t = if (l2 == 0f) 0f else (((x - pts[0]) * dx + (y - pts[1]) * dy) / l2).coerceIn(0f, 1f)
        return Math.hypot((pts[0] + t * dx - x).toDouble(), (pts[1] + t * dy - y).toDouble()).toFloat()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                follow()
                val a = Math.hypot((e.x - pts[0]).toDouble(), (e.y - pts[1]).toDouble()); val b = Math.hypot((e.x - pts[2]).toDouble(), (e.y - pts[3]).toDouble())
                hold = if (minOf(a, b) < 24 * d) (if (b <= a) 2 else 1) else if (off(e.x, e.y) < (Instrument.HALF + 5) * Instrument.size * d) 3 else 0
                if (hold == 0 || (hold == 3 && Stylus.isPen(e) && lets())) { hold = 0; return false }
                lx = e.x; ly = e.y; x0 = lx; y0 = ly
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            // Two fingers on it take an end each: it stretches and turns with them.
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                follow(); hold = 4
                fun far(i: Int, k: Int) = Math.hypot((e.getX(i) - pts[2 * k]).toDouble(), (e.getY(i) - pts[2 * k + 1]).toDouble())
                val straight = far(0, 0) + far(1, 1) <= far(0, 1) + far(1, 0)
                for (k in 0..1) { val i = if (straight) k else 1 - k; from[4 * k] = pts[2 * k]; from[4 * k + 1] = pts[2 * k + 1]; from[4 * k + 2] = e.getX(i); from[4 * k + 3] = e.getY(i); who[k] = e.getPointerId(i) }
            }
            MotionEvent.ACTION_POINTER_UP -> { hold = 0 }
            MotionEvent.ACTION_MOVE -> if (hold == 4) {
                // The turn and stretch between the two fingers, laid on the two ends.
                val i = e.findPointerIndex(who[0]); val j = e.findPointerIndex(who[1])
                if (i >= 0 && j >= 0) {
                    val ux = from[6] - from[2]; val uy = from[7] - from[3]; val vx = e.getX(j) - e.getX(i); val vy = e.getY(j) - e.getY(i)
                    val l2 = maxOf(1f, ux * ux + uy * uy); val a = (ux * vx + uy * vy) / l2; val b = (ux * vy - uy * vx) / l2
                    for (k in 0..1) { val px = from[4 * k] - from[2]; val py = from[4 * k + 1] - from[3]
                        pts[2 * k] = e.getX(i) + a * px - b * py; pts[2 * k + 1] = e.getY(i) + b * px + a * py }
                    geo = null
                }
            } else if (hold != 0) {
                follow()
                if (hold == 3) { for (i in 0..1) { pts[2 * i] += e.x - lx; pts[2 * i + 1] += e.y - ly } }
                else {
                    // An end put right on an airport settles on its middle.
                    val q = seen?.let { sheet.ground?.airportAt(it, e.x, e.y) } ?: floatArrayOf(e.x, e.y)
                    pts[2 * hold - 2] = q[0]; pts[2 * hold - 1] = q[1]
                }
                geo = null; lx = e.x; ly = e.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (hold == 3 && e.actionMasked == MotionEvent.ACTION_UP && e.eventTime - e.downTime < 400 && Math.hypot((e.x - x0).toDouble(), (e.y - y0).toDouble()) < 6 * d) onTap?.invoke()
                hold = 0
            }
        }
        invalidate()
        return true
    }

    /** What it reads now: the distance over the courses. */
    fun reading(): Pair<String, String> = read()
    /** Where its two ends are on the screen. */
    fun ends(): FloatArray { follow(); return pts.toFloatArray() }

    private fun read(): Pair<String, String> {
        val g = sheet.ground; val s = seen
        if (g != null && s != null) {
            val w = geo ?: s.world(pts, 4)
            return CourseText.both(InkGround.geoOf(w[0], w[1]), InkGround.geoOf(w[2], w[3]), g.kt, 0.0, trueToo = true)
        }
        said?.let { return it(pts.toFloatArray()) }
        val brg = (Math.toDegrees(Math.atan2((pts[2] - pts[0]).toDouble(), -(pts[3] - pts[1]).toDouble())) + 360) % 360
        val len = Math.hypot((pts[2] - pts[0]).toDouble(), (pts[3] - pts[1]).toDouble()).toFloat()
        val out = Nav.deg(brg); val back = Nav.deg((brg + 180) % 360)
        val far = if (sheet.pxPerNm > 0) "%.1fnm".format(len / sheet.pxPerNm) else "set the scale with Measure"
        return "$out→ $far ←$back" to "$back→ $far ←$out"
    }

    override fun onDraw(c: Canvas) {
        first()
        if (!placed) return
        val x0 = pts[0]; val y0 = pts[1]; val x1 = pts[2]; val y1 = pts[3]
        val s = seen; val g = sheet.ground
        val north = s?.turn?.toFloat() ?: this.north()
        val px = if (g != null && s != null) InkGround.geoOf(s.wx(x0, y0), s.wy(x0, y0)).let { g.pxPerNm(s, it.latitude, it.longitude) } else perNm?.invoke() ?: sheet.pxPerNm
        look.rose(c, x0, y0, 50 * d, north)
        val brg = ((Math.toDegrees(Math.atan2((x1 - x0).toDouble(), -(y1 - y0).toDouble())) - north + 720) % 360).toFloat()
        look.arc(c, x0, y0, 24 * d, north, brg)
        val r = read()
        look.band(c, x0, y0, x1, y1, px, r.first, r.second)
        look.knob(c, x0, y0, Instrument.BLUE); look.knob(c, x1, y1, Instrument.BLUE)
    }
}


/**
 * The flight computer's working side in a small card over the chart: the wind triangle (true
 * course, true airspeed and the wind give the correction angle, heading and groundspeed, and with
 * the variation the magnetic heading), then time and fuel for the leg. Dragged by its title.
 */
object FlightCalc {
    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    fun card(act: Activity, known: Map<String, String> = emptyMap()): View {
        val dd = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * dd).toInt()
        val prefs = VaultLock.prefs(act)
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(10))
            background = GradientDrawable().apply { setColor(0xF714273C.toInt()); cornerRadius = dp(12).toFloat(); setStroke(dp(1), 0x33FFFFFF) }
            elevation = dp(20).toFloat()
        }
        val title = TextView(act).apply { text = "Flight computer"; setTextColor(0xFFFFFFFF.toInt()); textSize = 13f; setTypeface(typeface, android.graphics.Typeface.BOLD) }
        box.addView(title)
        val fields = LinkedHashMap<String, android.widget.EditText>()
        val grid = android.widget.GridLayout(act).apply { columnCount = 4 }
        for ((k, label) in listOf("tc" to "TC °", "tas" to "TAS kt", "wd" to "Wind from °", "ws" to "Wind kt",
            "var" to "Var (E−/W+)", "dist" to "Dist NM", "gph" to "Fuel GPH")) {
            grid.addView(TextView(act).apply { text = label; setTextColor(0xFFA9B6C3.toInt()); textSize = 11f; setPadding(0, dp(4), dp(6), 0) })
            val e = android.widget.EditText(act).apply {
                setText(known[k] ?: prefs.getString("fc_$k", "")); textSize = 14f; setTextColor(0xFFFFFFFF.toInt())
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
        // Its size is the pilot's: the corner pulled out makes all of it bigger, pushed in smaller, and it is kept.
        val shown = FrameLayout(act).apply { addView(box, FrameLayout.LayoutParams(-2, -2)); pivotX = 0f; pivotY = 0f; val k = prefs.getFloat("fc_scale", 1f).coerceIn(0.6f, 2.2f); scaleX = k; scaleY = k }
        val corner = android.widget.ImageView(act).apply { setImageResource(R.drawable.ic_resize_corner); setPadding(dp(16), dp(16), dp(6), dp(6)); contentDescription = "Size"; elevation = dp(21).toFloat() }
        shown.addView(corner, FrameLayout.LayoutParams(dp(38), dp(38), Gravity.BOTTOM or Gravity.END))
        corner.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; hx = shown.scaleX; v.parent?.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_MOVE -> {
                    val w = shown.width.coerceAtLeast(1); val h = shown.height.coerceAtLeast(1); val room = shown.parent as? View
                    var k = hx + maxOf((e.rawX - sx) / w, (e.rawY - sy) / h).let { up -> if (up > 0) up else minOf((e.rawX - sx) / w, (e.rawY - sy) / h) }
                    if (room != null) k = minOf(k, (room.width - shown.x) / w, (room.height - shown.y) / h)
                    k = k.coerceIn(0.6f, 2.2f); shown.scaleX = k; shown.scaleY = k
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> prefs.edit().putFloat("fc_scale", shown.scaleX).apply()
            }
            true
        }
        title.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; hx = shown.translationX; hy = shown.translationY; shown.parent?.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_MOVE -> { shown.translationX = hx + e.rawX - sx; shown.translationY = hy + e.rawY - sy }
            }
            true
        }
        return shown
    }
}
