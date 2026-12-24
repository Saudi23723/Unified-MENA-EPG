package com.saudi.privatevault

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

/**
 * The flight computer's slide-rule side, laid over the page: the white disc turns under the finger, the black
 * rim moves the whole of it, two fingers make it bigger or smaller, and a tap on the scales lays a red line
 * there and reads both of them. On the strip above it: what is under the red arrow, ◐ to see through it, the
 * wind side, and ✕. Touches away from it go to the page and the pen underneath.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class FlightComputer(ctx: Context, private val onWind: (() -> Unit)?, private val onClose: () -> Unit) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val prefs = ctx.getSharedPreferences("flight_disc", Context.MODE_PRIVATE)
    private var cx = 0f
    private var cy = 0f
    private var r = 0f
    private var laid = 0
    /** How far the disc is turned, in degrees clockwise. */
    var turn = prefs.getFloat("turn", 0f).toDouble()
        private set
    /** The red line, an angle on the plate; or none. */
    var line: Double? = null
        private set
    private var see = 0
    private val seen = intArrayOf(255, 185, 115)

    private var mode = 0 // 1 move, 2 turn, 3 two fingers, 4 a button
    private var lx = 0f; private var ly = 0f
    private var x0 = 0f; private var y0 = 0f
    private var a0 = 0.0; private var turn0 = 0.0
    private var span = 0f; private var r0 = 0f
    private var tapping = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tx = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    init { contentDescription = "Flight computer" }

    /** Bigger than this it would not leave the finger room to turn it; smaller, nobody could read it. */
    private fun fit(v: Float) = v.coerceIn(120 * d, maxOf(120 * d, maxOf(width, height) * 0.75f))

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (w <= 0 || h <= 0) return
        // Its strip above it and the pens' bar below it stay clear. Upright and on its side it has a size of its own.
        val whole = minOf(w / 2f - 6 * d, (h - TOP * d - FOOT * d) / 2f)
        r = prefs.getFloat(sizeKey(), 0f).let { if (it > 0) fit(it * d) else maxOf(120 * d, minOf(whole, 330 * d)) }
        // Opened, or the screen turned: in the middle again, never lost off an edge.
        cx = w / 2f; cy = (h + (TOP - FOOT) * d) / 2f; laid++
        inside()
    }

    private fun sizeKey() = if (width > height) "r_wide" else "r_tall"

    private fun inside() { cx = cx.coerceIn(40 * d - r * 0.5f, width - 40 * d + r * 0.5f); cy = cy.coerceIn(40 * d - r * 0.5f, height - 40 * d + r * 0.5f) }

    private fun strip(): RectF {
        val half = minOf(190 * d, width / 2f - 4 * d); val x = cx.coerceIn(half + 4 * d, maxOf(half + 4 * d, width - half - 4 * d))
        val top = (cy - r - 56 * d).coerceIn(minOf(28 * d, height - 54 * d), height - 54 * d)
        return RectF(x - half, top, x + half, top + 50 * d)
    }
    /** The strip's buttons, from the right: close, see-through, wind side. */
    private fun button(i: Int): Pair<Float, Float> { val s = strip(); return (s.right - (24 + 42 * i) * d) to s.centerY() }

    private fun angleAt(x: Float, y: Float) = Math.toDegrees(Math.atan2((x - cx).toDouble(), -(y - cy).toDouble()))

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tapping = true; x0 = x; y0 = y; lx = x; ly = y
                val far = Math.hypot((x - cx).toDouble(), (y - cy).toDouble())
                mode = when {
                    strip().contains(x, y) -> {
                        val i = (0..(if (onWind == null) 1 else 2)).firstOrNull { val (bx, by) = button(it); Math.hypot((x - bx).toDouble(), (y - by).toDouble()) < 21 * d }
                        when (i) { null -> 1; else -> { performClick(); when (i) { 0 -> onClose(); 1 -> see = (see + 1) % seen.size; else -> onWind?.invoke() }; invalidate(); 4 } }
                    }
                    far > r + 4 * d -> return false
                    far > r * FlightDisc.SEAM -> 1
                    else -> 2
                }
                a0 = angleAt(x, y); turn0 = turn
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2 && mode != 4) {
                // What the first finger had begun to turn is put back: this is the size.
                if (mode == 2) turn = turn0
                mode = 3; tapping = false; span = span(e); r0 = r; lx = (e.getX(0) + e.getX(1)) / 2; ly = (e.getY(0) + e.getY(1)) / 2
            }
            MotionEvent.ACTION_MOVE -> {
                if (tapping && Math.hypot((x - x0).toDouble(), (y - y0).toDouble()) > 7 * d) tapping = false
                when (mode) {
                    1 -> if (!tapping) { cx += x - lx; cy += y - ly; lx = x; ly = y; inside() }
                    2 -> if (!tapping) turn = FlightDisc.norm(turn0 + angleAt(x, y) - a0)
                    3 -> if (e.pointerCount >= 2 && span > 0) {
                        val mx = (e.getX(0) + e.getX(1)) / 2; val my = (e.getY(0) + e.getY(1)) / 2
                        val n = fit(r0 * span(e) / span); val k = n / r
                        // It grows about the fingers, and goes along with them.
                        cx = mx + (cx - lx) * k; cy = my + (cy - ly) * k; r = n; lx = mx; ly = my; inside()
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> if (mode == 3) mode = 5
            MotionEvent.ACTION_UP -> {
                val far = Math.hypot((x - cx).toDouble(), (y - cy).toDouble())
                if (tapping && (mode == 1 || mode == 2) && far <= r && far > r * FlightDisc.HUB) {
                    // A tap on the scales lays the line there; on the line itself, it takes it off.
                    val a = angleAt(x, y); val l = line
                    line = if (l != null && Math.abs((FlightDisc.norm(a - l) + 180) % 360 - 180) < 2.5) null else FlightDisc.norm(a)
                }
                keep(); mode = 0
            }
            MotionEvent.ACTION_CANCEL -> { keep(); mode = 0 }
        }
        invalidate()
        return true
    }

    private fun span(e: MotionEvent) = Math.hypot((e.getX(1) - e.getX(0)).toDouble(), (e.getY(1) - e.getY(0)).toDouble()).toFloat()
    private fun keep() = prefs.edit().putFloat("turn", turn.toFloat()).putFloat(sizeKey(), r / d).apply()

    private companion object { const val TOP = 86f; const val FOOT = 84f }

    /** Where a place on the disc's face is on the screen: a value of the outer scale, at a part of the radius. */
    fun place(degrees: Double, part: Float) = floatArrayOf(cx + r * part * Math.sin(Math.toRadians(degrees)).toFloat(), cy - r * part * Math.cos(Math.toRadians(degrees)).toFloat())

    /** Where its Wind button is, and its ✕. */
    fun windAt() = button(2).let { floatArrayOf(it.first, it.second) }
    fun closeAt() = button(0).let { floatArrayOf(it.first, it.second) }

    private fun n(v: Double) = if (v < 99.95) "%.1f".format(java.util.Locale.US, v) else "10.0"
    /** What stands over the red arrow: the speed, or the gallons an hour. */
    fun arrow() = n(FlightDisc.value(FlightDisc.angle(60.0) + turn))
    /** Both scales at the red line. */
    fun atLine(): String? = line?.let { l ->
        val m = FlightDisc.value(l - turn); val h = Math.round(if (m >= 60) m else m * 10).toInt()
        "Line  ${n(FlightDisc.value(l))} over ${n(m)}  ·  %d:%02d".format(java.util.Locale.US, h / 60, h % 60)
    }

    override fun onDraw(c: Canvas) {
        if (laid == 0) return
        FlightDisc.draw(c, cx, cy, r, turn, line, seen[see])
        val s = strip()
        fill.color = 0xF0161D25.toInt(); c.drawRoundRect(s, 12 * d, 12 * d, fill)
        val marks = if (onWind == null) listOf("✕", "◐") else listOf("✕", "◐", "Wind")
        for ((i, t) in marks.withIndex()) {
            val (bx, by) = button(i)
            fill.color = 0xFF2A3B4D.toInt(); c.drawCircle(bx, by, 18 * d, fill)
            tx.color = 0xFFFFFFFF.toInt(); tx.textAlign = Paint.Align.CENTER; tx.textSize = (if (t.length > 1) 11f else 16f) * d
            c.drawText(t, bx, by + tx.textSize * 0.36f, tx)
        }
        val room = button(marks.size - 1).first - 22 * d - s.left - 12 * d
        fun say(t: String, y: Float, colour: Int, size: Float) {
            tx.textAlign = Paint.Align.LEFT; tx.textSize = size * d; tx.color = colour
            val w = tx.measureText(t); if (w > room) tx.textSize *= room / w
            c.drawText(t, s.left + 12 * d, y, tx)
        }
        say("▲ ${arrow()}   ·   10 over ${n(FlightDisc.value(-turn))}", s.top + 21 * d, 0xFFFFFFFF.toInt(), 13.5f)
        say(atLine() ?: "Turn the white disc · tap a number to line it up", s.top + 39 * d, 0xFFFFD60A.toInt(), 11.5f)
    }
}

/**
 * Both sides of the flight computer over any page: the slide rule, and the wind side behind its Wind button.
 * [open] tells whether it is out; it is carried to a page drawn afresh with [carry], as it was left.
 */
class FlightDeck(private val ctx: Context, private val tas: Float = 150f, private val changed: (Boolean) -> Unit = {}) {
    private var view: View? = null
    val open get() = view != null

    fun toggle(parent: android.view.ViewGroup, at: Int = -1) { if (open) close() else disc(parent, at) }

    private fun disc(parent: android.view.ViewGroup, at: Int): Unit = put(parent, at, FlightComputer(ctx, { turnOver(at, wind = true) }) { close() })
    private fun turnOver(at: Int, wind: Boolean) {
        val parent = view?.parent as? android.view.ViewGroup ?: return
        if (wind) put(parent, at, WindSide(ctx, tas, { turnOver(at, wind = false) }) { close() }) else disc(parent, at)
    }

    private fun put(parent: android.view.ViewGroup, at: Int, v: View) {
        view?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        view = v
        parent.addView(v, if (at in 0..parent.childCount) at else parent.childCount, android.widget.FrameLayout.LayoutParams(-1, -1))
        changed(true)
    }

    fun carry(parent: android.view.ViewGroup, at: Int) = view?.let { put(parent, at, it) }

    fun close() { view?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; view = null; changed(false) }
}
