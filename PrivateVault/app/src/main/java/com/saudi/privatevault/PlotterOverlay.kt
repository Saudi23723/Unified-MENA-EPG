package com.saudi.privatevault

import android.graphics.Canvas
import android.graphics.Point
import android.view.MotionEvent
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay

/**
 * The plotter, as a pilot lays one on a paper chart.
 *
 * Put two fingers on the chart and hold them still for a moment and a ruler springs up between
 * them. Slide the fingers to measure elsewhere. Then lift them: the ruler stays where it was put,
 * pinned to the ground rather than to the glass, so the chart can be dragged and zoomed under it
 * and the measurement still runs between the same two places.
 *
 * Unlocked, either end can be picked up and moved, and a tap on the ruler puts it away. Locked, it
 * is a line drawn on the chart: nothing moves it, nothing clears it, and every finger belongs to
 * the map again. That is the lock the pilot asks for when the plotter keeps getting in the way.
 *
 * The reading is the one an electronic flight bag gives for two points: the distance, in feet as
 * well when it is under three miles so a runway can be measured, the magnetic course out and back,
 * the time at the speed being flown, and what the leg costs in fuel.
 */
class PlotterOverlay(
    private val map: MapView,
    private val groundSpeedKt: () -> Double,
    private val cruiseKt: () -> Double = { 0.0 },
    private val gph: () -> Double = { 0.0 },
    private val onChange: () -> Unit = {},
) : Overlay() {

    private val d = map.resources.displayMetrics.density
    private val look = Instrument(d)

    /** The two ends, pinned to the ground. */
    private var a: GeoPoint? = null
    private var b: GeoPoint? = null

    /** Locked: the ruler is part of the chart and no finger touches it. */
    var locked = false
        set(v) { field = v; map.invalidate(); onChange() }

    val up: Boolean get() = a != null && b != null

    fun clear() { a = null; b = null; locked = false; map.invalidate(); onChange() }

    /** The reading as the bar above the chart shows it, or null when the ruler is down. */
    fun reading(): String? {
        val p = a ?: return null
        val q = b ?: return null
        return "%.1f nm".format(Nav.distanceNm(p.latitude, p.longitude, q.latitude, q.longitude))
    }

    /** Waiting for the finger that will draw a ruler. Set by the ruler button on the chart. */
    var arming = false
        set(v) { field = v; map.invalidate(); onChange() }

    private var drawing = false
    /** 0 none, 1 the first end, 2 the second. */
    private var dragEnd = 0
    private val pa = Point()
    private val pb = Point()

    private fun near(x: Float, y: Float, p: Point) =
        Math.hypot((x - p.x).toDouble(), (y - p.y).toDouble()) < 26 * d

    private fun pin(mv: MapView) {
        val pr = mv.projection
        a?.let { pr.toPixels(it, pa) }
        b?.let { pr.toPixels(it, pb) }
    }

    /**
     * Two fingers belong to the chart, always — moving it, turning it, zooming it. The ruler used
     * to spring up whenever two fingers rested for a moment, which took the gesture away from the
     * chart just as it was being moved slowly, and the chart would not go where it was pushed. So
     * the ruler is asked for instead: the ruler button on the chart arms it, and the next finger
     * drawn across the chart lays it down.
     */
    override fun onTouchEvent(e: MotionEvent, mv: MapView): Boolean {
        if (e.pointerCount > 1) { drawing = false; dragEnd = 0; return false }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (arming) {
                    val g = mv.projection.fromPixels(e.x.toInt(), e.y.toInt()) as GeoPoint
                    a = g; b = g; drawing = true
                    mv.invalidate(); onChange()
                    return true
                }
                if (up && !locked) {
                    pin(mv)
                    dragEnd = if (near(e.x, e.y, pa)) 1 else if (near(e.x, e.y, pb)) 2 else 0
                    if (dragEnd != 0) return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (drawing) {
                    b = mv.projection.fromPixels(e.x.toInt(), e.y.toInt()) as GeoPoint
                    mv.invalidate(); onChange()
                    return true
                }
                if (dragEnd != 0) {
                    val g = mv.projection.fromPixels(e.x.toInt(), e.y.toInt()) as GeoPoint
                    if (dragEnd == 1) a = g else b = g
                    mv.invalidate(); onChange()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = drawing || dragEnd != 0
                if (drawing) arming = false
                drawing = false
                dragEnd = 0
                if (was) { mv.invalidate(); onChange(); return true }
            }
        }
        return false
    }

    /** A tap on the ruler puts it away — unless it is locked, when nothing does. */
    override fun onSingleTapConfirmed(e: MotionEvent, mv: MapView): Boolean {
        if (locked || !up) return false
        pin(mv)
        if (near(e.x, e.y, pa) || near(e.x, e.y, pb) || distToLine(e.x, e.y) < 22 * d) { clear(); return true }
        return false
    }

    private fun distToLine(x: Float, y: Float): Float {
        val x1 = pa.x.toFloat(); val y1 = pa.y.toFloat(); val x2 = pb.x.toFloat(); val y2 = pb.y.toFloat()
        val dx = x2 - x1; val dy = y2 - y1
        val len = dx * dx + dy * dy
        if (len < 1f) return Math.hypot((x - x1).toDouble(), (y - y1).toDouble()).toFloat()
        val t = (((x - x1) * dx + (y - y1) * dy) / len).coerceIn(0f, 1f)
        return Math.hypot((x - (x1 + t * dx)).toDouble(), (y - (y1 + t * dy)).toDouble()).toFloat()
    }

    override fun draw(c: Canvas, mv: MapView, shadow: Boolean) {
        if (shadow) return
        val p = a ?: return
        val q = b ?: return
        pin(mv)
        // Drawn upright on the glass, whichever way the chart is turned.
        val inv = mv.projection.invertedScaleRotateCanvasMatrix
        val e = floatArrayOf(pa.x.toFloat(), pa.y.toFloat(), pb.x.toFloat(), pb.y.toFloat())
        val turned = mv.mapOrientation != 0f
        if (turned) mv.projection.scaleRotateCanvasMatrix.mapPoints(e)
        val (ax, ay, bx, by) = e
        val nm = Nav.distanceNm(p.latitude, p.longitude, q.latitude, q.longitude)
        val out = Nav.magnetic(Nav.bearingTrue(p.latitude, p.longitude, q.latitude, q.longitude), p.latitude, p.longitude)
        val back = Nav.magnetic(Nav.bearingTrue(q.latitude, q.longitude, p.latitude, p.longitude), q.latitude, q.longitude)
        val colour = if (locked) Instrument.GREY else Instrument.BLUE
        c.save()
        if (turned) c.concat(inv)
        val len = Math.hypot((bx - ax).toDouble(), (by - ay).toDouble()).toFloat()
        look.strip(c, ax, ay, bx, by, if (nm > 0.01) (len / nm).toFloat() else 0f)
        look.line(c, ax, ay, bx, by, colour)
        look.knob(c, ax, ay, colour); look.knob(c, bx, by, colour)
        val gs = groundSpeedKt()
        val speed = if (gs > 20) gs else cruiseKt()
        val burn = gph()
        val l1 = if (nm < 3.0) "%.2f NM · %,d ft".format(nm, Math.round(nm * 6076.12)) else "%.1f NM".format(nm)
        val l3 = if (speed > 20) "%s at %d kt".format(FlightPlan.hm(nm / speed * 60), Math.round(speed)) + (if (burn > 0) " · %.1f gal".format(nm / speed * burn) else "") else ""
        val at = look.beside(ax, ay, bx, by, if (l3.isEmpty()) 2 else 3)
        look.pill(c, at[0], at[1], l1, "${Nav.deg(out)}M · back ${Nav.deg(back)}M", l3)
        c.restore()
    }
}
