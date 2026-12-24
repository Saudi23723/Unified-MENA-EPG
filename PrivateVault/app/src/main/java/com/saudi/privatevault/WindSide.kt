package com.saudi.privatevault

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

/**
 * The wind side of a flight computer, laid over the picture: a turning compass ring with the
 * true index at the top, a see-through disc to mark the wind dot on, and the speed card that
 * slides under it. Used as on the real one:
 *  1. turn the ring until the wind direction is under the true index, tap the disc to mark
 *     the wind dot straight up from the grommet by the wind speed;
 *  2. turn the ring until the true course is under the true index;
 *  3. drag up or down in the window to slide the card until the true airspeed arc is under the dot;
 *  4. the groundspeed is under the grommet and the correction angle is from the centre line to the dot.
 * The numbers are read out underneath as it is worked. Drag the black rim to move it, pinch to
 * size it, ◐ to see more or less through it, ✕ to put it away. Touches away from it go to the
 * picture and the pen underneath.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class WindSide(ctx: Context, start: Float = 150f, private val onFlip: (() -> Unit)? = null, private val onClose: () -> Unit) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private var cx = 0f
    private var cy = 0f
    private var size = 150 * d          // radius to the outside of the ring
    private var placed = false
    private var rot = 0f                // degrees under the true index
    private var gs = start.coerceIn(60f, 250f)               // card speed under the grommet
    private var dotDir = Float.NaN      // the wind dot, on the disc: direction and knots from the grommet
    private var dotKt = 0f
    private var alphaStep = 0
    private val alphas = intArrayOf(255, 175, 110)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ln = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tx = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    private val rim get() = size + 18 * d
    private val ringIn get() = size * 0.80f
    private val win get() = size * 0.74f
    /** Pixels per knot on the card: about 45 knots across the window's half-width. */
    private val k get() = win / 45f

    // ---- touch ----
    private var mode = 0 // 1 move, 2 turn ring, 3 slide card, 4 pinch, 5 tap in window
    private var lx = 0f
    private var ly = 0f
    private var a0 = 0f
    private var rot0 = 0f
    private var d0 = 0f
    private var size0 = 0f
    private var downX = 0f
    private var downY = 0f

    private fun btn(i: Int): Pair<Float, Float> {
        // Three round buttons on the rim's upper right: close, see-through, clear the dot.
        val a = Math.toRadians((-60.0 + i * 22.0))
        val r = rim - 9 * d
        return (cx + (r * Math.cos(a)).toFloat()) to (cy + (r * Math.sin(a)).toFloat())
    }

    private fun readout() = RectF(cx - 150 * d, cy + rim + 6 * d, cx + 150 * d, cy + rim + 52 * d)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val r = Math.hypot((x - cx).toDouble(), (y - cy).toDouble()).toFloat()
                for (i in 0..(if (onFlip == null) 2 else 3)) {
                    val (bx, by) = btn(i)
                    if (Math.hypot((x - bx).toDouble(), (y - by).toDouble()) < 14 * d) {
                        when (i) {
                            0 -> { onClose(); return true }
                            1 -> alphaStep = (alphaStep + 1) % alphas.size
                            2 -> dotDir = Float.NaN
                            3 -> { onFlip?.invoke(); return true }
                        }
                        invalidate(); return true
                    }
                }
                mode = when {
                    r > rim + 2 * d -> if (readout().contains(x, y)) 1 else return false
                    r > size -> 1
                    r > ringIn -> 2
                    r <= win -> 5
                    else -> 1
                }
                lx = x; ly = y; downX = x; downY = y
                a0 = Math.toDegrees(Math.atan2((x - cx).toDouble(), -(y - cy).toDouble())).toFloat(); rot0 = rot
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                mode = 4
                d0 = Math.hypot((e.getX(1) - e.getX(0)).toDouble(), (e.getY(1) - e.getY(0)).toDouble()).toFloat(); size0 = size
            }
            MotionEvent.ACTION_MOVE -> when (mode) {
                1 -> { cx += x - lx; cy += y - ly; lx = x; ly = y }
                2 -> {
                    val a = Math.toDegrees(Math.atan2((x - cx).toDouble(), -(y - cy).toDouble())).toFloat()
                    // The ring turns under the finger: what is under the index goes the other way.
                    rot = (((rot0 - (a - a0)) % 360) + 360) % 360
                }
                5, 3 -> if (mode == 3 || Math.abs(y - downY) > 8 * d || Math.abs(x - downX) > 8 * d) {
                    mode = 3
                    gs = (gs + (y - ly) / k).coerceIn(30f, 300f); lx = x; ly = y
                }
                4 -> if (e.pointerCount >= 2 && d0 > 0) {
                    val dd = Math.hypot((e.getX(1) - e.getX(0)).toDouble(), (e.getY(1) - e.getY(0)).toDouble()).toFloat()
                    size = (size0 * dd / d0).coerceIn(90 * d, 420 * d)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (mode == 5) {
                    // A tap marks the wind dot where it lands, on the disc so it turns with the ring.
                    val dx = x - cx; val dy = y - cy
                    dotKt = (Math.hypot(dx.toDouble(), dy.toDouble()) / k).toFloat()
                    dotDir = ((Math.toDegrees(Math.atan2(dx.toDouble(), -dy.toDouble())).toFloat() + rot) % 360 + 360) % 360
                }
                mode = 0
            }
            MotionEvent.ACTION_CANCEL -> mode = 0
        }
        invalidate()
        return true
    }

    /** The wind dot on the screen, or null. */
    private fun dot(): Pair<Float, Float>? {
        if (dotDir.isNaN()) return null
        val a = Math.toRadians((dotDir - rot).toDouble())
        return (cx + (dotKt * k * Math.sin(a)).toFloat()) to (cy - (dotKt * k * Math.cos(a)).toFloat())
    }

    override fun onDraw(c: Canvas) {
        if (!placed && width > 0) { cx = width / 2f; cy = height * 0.42f; placed = true }
        val al = alphas[alphaStep]
        fun col(rgb: Int, a: Int = 255) = (((a * al) / 255) shl 24) or (rgb and 0xFFFFFF)

        // The rim.
        fill.style = Paint.Style.FILL
        fill.color = col(0x111214); c.drawCircle(cx, cy, rim, fill)
        // The compass ring, white, numbered every ten degrees.
        fill.color = col(0xF4F4F0); c.drawCircle(cx, cy, size, fill)
        // The window: the card shows through.
        fill.color = col(0xFFFFFF, 235); c.drawCircle(cx, cy, ringIn, fill)
        c.save()
        val clip = Path().apply { addCircle(cx, cy, win, Path.Direction.CW) }
        c.clipPath(clip)
        drawCard(c, ::col)
        c.restore()
        ln.color = col(0x111214); ln.strokeWidth = 1.4f * d
        c.drawCircle(cx, cy, win, ln); c.drawCircle(cx, cy, size, ln); c.drawCircle(cx, cy, ringIn, ln)

        // Ring ticks and numbers, turned by rot.
        tx.color = col(0x111214); tx.textSize = 10.5f * d * (size / (150 * d)).coerceIn(0.8f, 1.6f)
        for (deg in 0 until 360) {
            val a = Math.toRadians((deg - rot).toDouble())
            val sn = Math.sin(a).toFloat(); val cs = Math.cos(a).toFloat()
            val len = when { deg % 10 == 0 -> 10 * d; deg % 5 == 0 -> 7 * d; else -> 4 * d }
            ln.strokeWidth = if (deg % 10 == 0) 1.3f * d else 0.8f * d
            c.drawLine(cx + size * sn, cy - size * cs, cx + (size - len) * sn, cy - (size - len) * cs, ln)
            if (deg % 10 == 0) {
                val r = size - len - tx.textSize * 0.9f
                c.save(); c.translate(cx + r * sn, cy - r * cs); c.rotate((deg - rot))
                c.drawText("$deg", 0f, tx.textSize * 0.35f, tx)
                c.restore()
            }
        }
        // The compass points inside the ring.
        tx.textSize *= 0.95f
        for ((deg, lbl) in listOf(0 to "N", 90 to "E", 180 to "S", 270 to "W")) {
            val a = Math.toRadians((deg - rot).toDouble())
            val r = ringIn - tx.textSize * 1.1f
            c.save(); c.translate(cx + r * Math.sin(a).toFloat(), cy - r * Math.cos(a).toFloat()); c.rotate(deg - rot)
            tx.isFakeBoldText = true; tx.color = col(0xB00020); c.drawText(lbl, 0f, tx.textSize * 0.35f, tx); tx.isFakeBoldText = false
            c.restore()
        }
        tx.color = col(0x111214)

        // The true index, fixed at the top.
        fill.color = col(0xD32F2F)
        val p = Path().apply { moveTo(cx, cy - size + 2 * d); lineTo(cx - 8 * d, cy - rim + 3 * d); lineTo(cx + 8 * d, cy - rim + 3 * d); close() }
        c.drawPath(p, fill)
        tx.color = col(0xFFFFFF); tx.textSize = 9.5f * d
        c.drawText("TRUE INDEX", cx - 46 * d, cy - rim + 12 * d, tx)

        // The grommet and the wind dot.
        ln.color = col(0x1565C0); ln.strokeWidth = 1.6f * d
        c.drawCircle(cx, cy, 4.5f * d, ln)
        dot()?.let { (x, y) ->
            ln.color = col(0x1565C0); ln.strokeWidth = 1.4f * d; c.drawLine(cx, cy, x, y, ln)
            fill.color = col(0xE53935); c.drawCircle(x, y, 5 * d, fill)
        }

        // Buttons on the rim.
        for ((i, s) in (if (onFlip == null) listOf("✕", "◐", "⌫") else listOf("✕", "◐", "⌫", "⇄")).withIndex()) {
            val (bx, by) = btn(i)
            fill.color = col(0x2A3B4D, 255); c.drawCircle(bx, by, 12 * d, fill)
            tx.color = 0xFFFFFFFF.toInt(); tx.textSize = 12 * d; c.drawText(s, bx, by + 4.5f * d, tx)
        }

        // What it reads.
        val rr = readout()
        fill.color = 0xE6161D25.toInt(); c.drawRoundRect(rr, 10 * d, 10 * d, fill)
        tx.color = 0xFFFFFFFF.toInt(); tx.textSize = 12.5f * d
        val tc = Math.round(rot) % 360
        val line1: String; val line2: String
        val dt = dot()
        if (dt == null) {
            line1 = "TC under index %03d°   ·   GS under grommet %d kt".format(tc, Math.round(gs))
            line2 = "Tap the window to mark the wind dot"
        } else {
            val (x, y) = dt
            val ccy = cy + gs * k
            val tas = Math.hypot((x - cx).toDouble(), (y - ccy).toDouble()) / k
            val wca = Math.toDegrees(Math.atan2((x - cx).toDouble(), (ccy - y).toDouble()))
            val th = ((tc + wca) % 360 + 360) % 360
            line1 = "TC %03d°   TAS %d   GS %d kt".format(tc, Math.round(tas), Math.round(gs))
            line2 = "WCA %s %.0f°   →   TH %03.0f°".format(if (wca >= 0) "R" else "L", Math.abs(wca), th)
        }
        c.drawText(line1, rr.centerX(), rr.top + 19 * d, tx)
        tx.color = 0xFFFFD60A.toInt(); c.drawText(line2, rr.centerX(), rr.top + 38 * d, tx)
    }

    /** The speed card: arcs of speed about a centre far below, and lines of correction angle from it. */
    private fun drawCard(c: Canvas, col: (Int, Int) -> Int) {
        val ccy = cy + gs * k
        val top = cy - win; val bottom = cy + win
        ln.color = col(0x37474F, 255)
        tx.color = col(0x111214, 255); tx.textSize = 9.5f * d
        val sLo = (gs - 50).toInt().coerceAtLeast(10); val sHi = (gs + 50).toInt()
        for (s in sLo..sHi) {
            if (s % 2 != 0) continue
            val r = s * k
            ln.strokeWidth = if (s % 10 == 0) 1.3f * d else 0.5f * d
            c.drawCircle(cx, ccy, r, ln)
            if (s % 10 == 0 && ccy - r > top - 2 && ccy - r < bottom + 2) {
                fill.color = col(0xFFFFFF, 255)
                c.drawRect(cx - 12 * d, ccy - r - 6 * d, cx + 12 * d, ccy - r + 5 * d, fill)
                c.drawText("$s", cx, ccy - r + 3.5f * d, tx)
            }
        }
        // Correction-angle lines, one per degree, every fifth heavier and numbered.
        val rFar = (gs + 60) * k
        for (deg in -40..40) {
            val a = Math.toRadians(deg.toDouble())
            ln.strokeWidth = when { deg == 0 -> 1.6f * d; deg % 5 == 0 -> 1.1f * d; else -> 0.45f * d }
            ln.color = if (deg == 0) col(0x111214, 255) else col(0x37474F, 255)
            c.drawLine(cx, ccy, cx + (rFar * Math.sin(a)).toFloat(), ccy - (rFar * Math.cos(a)).toFloat(), ln)
            if (deg != 0 && deg % 5 == 0) {
                val r = (gs - 18) * k
                val x = cx + (r * Math.sin(a)).toFloat(); val y = ccy - (r * Math.cos(a)).toFloat()
                if (Math.hypot((x - cx).toDouble(), (y - cy).toDouble()) < win - 8 * d) {
                    fill.color = col(0xFFFFFF, 255); c.drawRect(x - 7 * d, y - 6 * d, x + 7 * d, y + 5 * d, fill)
                    c.drawText("${Math.abs(deg)}", x, y + 3.5f * d, tx)
                }
            }
        }
    }
}
