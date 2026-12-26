package com.saudi.privatevault

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View

/** Aeroplanes put down on a held airport view: placed where touched, the nose towards the drag. It also holds the view under it still. */
@SuppressLint("ViewConstructor")
class PlaneStamps(ctx: Context, private val plane: Bitmap) : View(ctx) {
    class Stamp(val x: Float, val y: Float, var deg: Float = 0f)

    var armed: () -> Boolean = { false }
    var onPlaced: (Stamp) -> Unit = {}
    private val all = ArrayList<Stamp>()
    private var now: Stamp? = null
    private val d = ctx.resources.displayMetrics.density

    override fun onDraw(c: Canvas) { for (s in all) draw(c, s); now?.let { draw(c, it) } }
    private fun draw(c: Canvas, s: Stamp) {
        c.save(); c.rotate(s.deg, s.x, s.y); c.scale(1.6f, 1.6f, s.x, s.y)
        c.drawBitmap(plane, s.x - plane.width / 2f, s.y - plane.height / 2f, null); c.restore()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> now = if (armed()) Stamp(e.x, e.y) else null
            MotionEvent.ACTION_MOVE -> now?.let { val dx = (e.x - it.x).toDouble(); val dy = (e.y - it.y).toDouble(); if (Math.hypot(dx, dy) > 8 * d) it.deg = Math.toDegrees(Math.atan2(dx, -dy)).toFloat() }
            MotionEvent.ACTION_UP -> { now?.let { all += it; onPlaced(it) }; now = null }
            MotionEvent.ACTION_CANCEL -> now = null
        }
        invalidate()
        return true
    }

    fun put(s: Stamp) { all += s; invalidate() }
    fun take(s: Stamp) { all -= s; invalidate() }
    /** The one under the eraser, taken away. */
    fun rub(x: Float, y: Float): Stamp? = all.lastOrNull { Math.hypot((it.x - x).toDouble(), (it.y - y).toDouble()) < 26 * d }?.also { take(it) }
}
