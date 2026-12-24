package com.saudi.privatevault

import android.view.MotionEvent

/** The pen's own eraser: its eraser end, or its side button held while writing (S Pen and others). */
object Stylus {
    private const val BUTTONS = MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY or MotionEvent.BUTTON_SECONDARY

    fun isPen(e: MotionEvent) = e.getToolType(0).let { it == MotionEvent.TOOL_TYPE_STYLUS || it == MotionEvent.TOOL_TYPE_ERASER }

    /** The pen turned over: its eraser end, not a button on it. */
    fun turnedOver(e: MotionEvent) = e.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER

    /** Every place the pen passed since the last event, so a quick rub skips nothing. */
    inline fun along(e: MotionEvent, f: (Float, Float) -> Unit) {
        for (h in 0 until e.historySize) f(e.getHistoricalX(h), e.getHistoricalY(h))
        f(e.x, e.y)
    }

    /** How far a place is from a line through [pts] (x, y, x, y…), anywhere along it and not only at its points. */
    fun away(pts: List<Float>, x: Float, y: Float): Float {
        if (pts.size < 2) return Float.MAX_VALUE
        var best = Math.hypot((pts[0] - x).toDouble(), (pts[1] - y).toDouble())
        for (k in 0 until pts.size / 2 - 1) {
            val ax = pts[2 * k]; val ay = pts[2 * k + 1]; val dx = pts[2 * k + 2] - ax; val dy = pts[2 * k + 3] - ay
            val l2 = dx * dx + dy * dy
            val u = if (l2 <= 0f) 0f else (((x - ax) * dx + (y - ay) * dy) / l2).coerceIn(0f, 1f)
            best = minOf(best, Math.hypot((ax + u * dx - x).toDouble(), (ay + u * dy - y).toDouble()))
        }
        return best.toFloat()
    }

    fun erasing(e: MotionEvent): Boolean {
        val t = e.getToolType(0)
        if (t == MotionEvent.TOOL_TYPE_ERASER) return true
        return t == MotionEvent.TOOL_TYPE_STYLUS && (e.buttonState and BUTTONS) != 0
    }
}
