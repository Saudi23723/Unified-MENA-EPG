package com.saudi.privatevault

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay

/** A screen whose ink lies on a real chart: the sheet belongs to the chart, and stays on it when the palette is put away. */
interface InkHost {
    val mapInk: InkSheet?
    /** Keeps what is written on the chart for next time. */
    fun keepInk()
}

/**
 * The ground under the ink: where a place of the chart is on the screen at this moment, and back.
 * The ink keeps its points on the ground (as fractions of the world's flat Mercator sheet), so it
 * moves, turns and zooms with the chart, and every distance and course is the real one.
 */
class InkGround(
    private val map: MapView,
    private val groundSpeedKt: () -> Double,
    private val cruiseKt: () -> Double,
    /** Where the aeroplane is, when the position is known. */
    val me: () -> GeoPoint?,
    private val airports: () -> List<AviationData.Airport>,
) {
    /** The chart as it lies now. */
    data class Shot(val size: Double, val qx: Double, val qy: Double, val cx: Double, val cy: Double, val turn: Double) {
        private val cos = Math.cos(Math.toRadians(turn))
        private val sin = Math.sin(Math.toRadians(turn))
        fun x(wx: Double, wy: Double) = (cx + cos * (wx * size + qx) - sin * (wy * size + qy)).toFloat()
        fun y(wx: Double, wy: Double) = (cy + sin * (wx * size + qx) + cos * (wy * size + qy)).toFloat()
        fun wx(x: Float, y: Float) = (cos * (x - cx) + sin * (y - cy) - qx) / size
        fun wy(x: Float, y: Float) = (-sin * (x - cx) + cos * (y - cy) - qy) / size

        fun world(pts: List<Float>, n: Int) = DoubleArray(n) { i -> val k = i - i % 2; if (i % 2 == 0) wx(pts[k], pts[k + 1]) else wy(pts[k], pts[k + 1]) }
        fun place(w: DoubleArray, into: MutableList<Float>) {
            var i = 0
            while (i + 1 < w.size) { into[i] = x(w[i], w[i + 1]); into[i + 1] = y(w[i], w[i + 1]); i += 2 }
        }
        fun geo(x: Float, y: Float) = geoOf(wx(x, y), wy(x, y))
        fun screen(lat: Double, lon: Double): FloatArray { val u = wxOf(lon); val v = wyOf(lat); return floatArrayOf(x(u, v), y(u, v)) }
    }

    companion object {
        fun wxOf(lon: Double) = (lon + 180) / 360
        fun wyOf(lat: Double): Double {
            val s = Math.sin(Math.toRadians(lat.coerceIn(-85.05, 85.05)))
            return 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)
        }
        fun geoOf(wx: Double, wy: Double) =
            GeoPoint(Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * wy.coerceIn(0.0, 1.0))))), wx * 360 - 180)
    }

    private val d = map.resources.displayMetrics.density

    /** Told each time the chart is drawn, so what is laid on it can go where it went. */
    val watchers = ArrayList<() -> Unit>()

    init {
        map.overlays.add(object : Overlay() {
            override fun draw(c: Canvas, mv: MapView, shadow: Boolean) { if (!shadow) for (w in watchers.toList()) w() }
        })
    }

    fun ready() = map.width > 0 && map.height > 0

    fun now(): Shot {
        val p = map.projection
        val cx = p.screenCenterX.toDouble(); val cy = p.screenCenterY.toDouble()
        return Shot(p.worldMapSize, p.offsetX - cx, p.offsetY - cy, cx, cy, p.orientation.toDouble())
    }

    /** Two fingers are always the chart's: the touch is handed on to it. */
    fun touch(e: MotionEvent) { map.dispatchTouchEvent(e) }

    fun redraw() = map.postInvalidate()

    /** Screen pixels to a nautical mile, around a place. */
    fun pxPerNm(s: Shot, lat: Double, lon: Double): Float {
        val a = s.screen(lat, lon); val n = Nav.destination(lat, lon, 0.0, 1.0); val b = s.screen(n.latitude, n.longitude)
        return Math.hypot((a[0] - b[0]).toDouble(), (a[1] - b[1]).toDouble()).toFloat()
    }

    /** The beacon under the finger, the nearest within a fingertip or so. */
    fun vorNear(s: Shot, x: Float, y: Float): Navaids.Navaid? {
        val r = 60 * d
        val c = listOf(s.geo(x - r, y - r), s.geo(x + r, y - r), s.geo(x - r, y + r), s.geo(x + r, y + r))
        return Navaids.inView(c.minOf { it.latitude }, c.minOf { it.longitude }, c.maxOf { it.latitude }, c.maxOf { it.longitude })
            .filter { it.isVor || it.isTacan }
            .map { it to s.screen(it.lat, it.lon).let { p -> Math.hypot((p[0] - x).toDouble(), (p[1] - y).toDouble()) } }
            .filter { it.second <= r }.minByOrNull { it.second }?.first
    }

    /** The middle of an airport when the finger is right on it, so a course runs from field to field exactly. */
    fun airportAt(s: Shot, x: Float, y: Float): FloatArray? {
        val r = 13 * d
        val g = s.geo(x, y)
        var best: FloatArray? = null; var bd = r.toDouble()
        for (a in airports()) {
            if (Math.abs(a.lat - g.latitude) > 1 || Math.abs(a.lon - g.longitude) > 1) continue
            val p = s.screen(a.lat, a.lon)
            val dd = Math.hypot((p[0] - x).toDouble(), (p[1] - y).toDouble())
            if (dd < bd) { bd = dd; best = p }
        }
        return best
    }

    /** The time a distance takes: at the speed being flown, on the ground at the cruise speed. */
    fun time(nm: Double): String {
        val gs = groundSpeedKt()
        val kt = if (gs > 20) gs else cruiseKt()
        if (kt <= 20) return ""
        val min = nm / kt * 60
        return if (min < 59.5) "%d min".format(Math.max(1, Math.round(min).toInt())) else "%d:%02d h".format((Math.round(min) / 60).toInt(), (Math.round(min) % 60).toInt())
    }

    fun magnetic(a: GeoPoint, b: GeoPoint) =
        Nav.magnetic(Nav.bearingTrue(a.latitude, a.longitude, b.latitude, b.longitude), a.latitude, a.longitude)

    fun nm(a: GeoPoint, b: GeoPoint) = Nav.distanceNm(a.latitude, a.longitude, b.latitude, b.longitude)
}

/**
 * The look every measuring instrument shares, on the chart and over a picture: a thin cased line,
 * small ringed knobs, a slim strip of glass with the miles on it, and the reading on dark glass.
 */
class Instrument(private val d: Float) {
    companion object {
        const val BLUE = 0xFF1F8FFF.toInt()
        const val AMBER = 0xFFF59E0B.toInt()
        const val GREEN = 0xFF12B76A.toInt()
        const val GREY = 0xFF94A3B8.toInt()
        private const val CASE = 0xB307121F.toInt()
        private const val TICK = 0xFF0B2545.toInt()
    }

    private val st = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fl = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 13.5f * d; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    private val t2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF7CC4FF.toInt(); textSize = 11f * d; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    private val tn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TICK; textSize = 8.5f * d; isFakeBoldText = true }
    private val dash = DashPathEffect(floatArrayOf(7 * d, 7 * d), 0f)

    fun line(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, color: Int, w: Float = 2.4f, dashed: Boolean = false) {
        st.pathEffect = null; st.color = if (dashed) 0x5507121F else CASE; st.strokeWidth = (w + 2.4f) * d
        c.drawLine(x0, y0, x1, y1, st)
        st.pathEffect = if (dashed) dash else null; st.color = color; st.strokeWidth = w * d
        c.drawLine(x0, y0, x1, y1, st)
        st.pathEffect = null
    }

    fun path(c: Canvas, p: android.graphics.Path, color: Int, w: Float = 2.4f) {
        st.pathEffect = null; st.strokeJoin = Paint.Join.ROUND
        st.color = CASE; st.strokeWidth = (w + 2.4f) * d; c.drawPath(p, st)
        st.color = color; st.strokeWidth = w * d; c.drawPath(p, st)
    }

    fun knob(c: Canvas, x: Float, y: Float, color: Int, r: Float = 6.5f) {
        fl.color = 0x66000000; c.drawCircle(x, y, (r + 2.4f) * d, fl)
        fl.color = 0xFFFFFFFF.toInt(); c.drawCircle(x, y, (r + 1.4f) * d, fl)
        fl.color = color; c.drawCircle(x, y, (r - 0.8f) * d, fl)
    }

    /** A reading, centred on a place: one bold line, and smaller ones under it. */
    fun pill(c: Canvas, x: Float, y: Float, big: String, vararg small: String) {
        val s = small.filter { it.isNotEmpty() }
        val w = maxOf(t1.measureText(big), s.maxOfOrNull { t2.measureText(it) } ?: 0f) + 18 * d
        val h = (22 + 14 * s.size) * d
        val r = RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        fl.color = 0xE810161F.toInt(); c.drawRoundRect(r, 11 * d, 11 * d, fl)
        st.pathEffect = null; st.color = 0x2EFFFFFF; st.strokeWidth = d; c.drawRoundRect(r, 11 * d, 11 * d, st)
        c.drawText(big, x, r.top + 15.5f * d, t1)
        s.forEachIndexed { i, t -> c.drawText(t, x, r.top + (29f + 14 * i) * d, t2) }
    }

    /** Where the reading of a line goes: beside its middle, on the upper side, clear of it. */
    fun beside(x0: Float, y0: Float, x1: Float, y1: Float, lines: Int): FloatArray {
        val dx = x1 - x0; val dy = y1 - y0
        val l = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
        var nx = dy / l; var ny = -dx / l
        if (ny > 0 || (ny == 0f && nx < 0)) { nx = -nx; ny = -ny }
        val off = ((if (lines > 1) 14 + 7 * lines else 20) + Math.abs(nx) * (if (lines > 1) 58 else 34)) * d
        return floatArrayOf((x0 + x1) / 2 + nx * off, (y0 + y1) / 2 + ny * off)
    }

    /** The slim strip along a line: glass, a tick for each mile (or as fine as fits) and round numbers. */
    fun strip(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, pxPerNm: Float) {
        val len = Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
        if (len < 4 * d) return
        val ang = Math.toDegrees(Math.atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()
        val h = 15 * d
        c.save(); c.translate(x0, y0); c.rotate(ang)
        fl.color = 0x8CFFFFFF.toInt(); c.drawRect(0f, 0f, len, h, fl)
        if (pxPerNm > 0) {
            val mi = pxPerNm / d
            val (every, per) = listOf(.1f to 5, .2f to 5, .5f to 2, 1f to 5, 2f to 5, 5f to 2, 10f to 5, 20f to 5, 50f to 2, 100f to 5)
                .firstOrNull { it.first * mi >= 5 && it.first * it.second * mi >= 24 } ?: (500f to 2)
            val over = Math.abs(ang) > 90
            tn.textAlign = if (over) Paint.Align.RIGHT else Paint.Align.LEFT
            st.pathEffect = null; st.color = TICK
            var i = 0
            while (i < 500) {
                val x = i * every * pxPerNm
                if (x > len) break
                val big = i % per == 0
                st.strokeWidth = (if (big) 1.2f else .8f) * d
                c.drawLine(x, 0f, x, h * (if (big) .72f else .42f), st)
                if (big && i > 0 && x < len - 14 * d) {
                    val v = i * every; val s = if (v == Math.round(v).toFloat()) Math.round(v).toString() else "%.1f".format(v)
                    val tx = x + 3 * d; val ty = h - 2.6f * d
                    if (over) { c.save(); c.rotate(180f, tx, ty - 3 * d); c.drawText(s, tx, ty, tn); c.restore() } else c.drawText(s, tx, ty, tn)
                }
                i++
            }
        }
        c.restore()
    }

    /** A compass rose around a point, its north turned [north] degrees from the top of the screen. */
    fun rose(c: Canvas, x: Float, y: Float, r: Float, north: Float) {
        c.save(); c.translate(x, y); c.rotate(north)
        fl.color = 0x8CFFFFFF.toInt(); c.drawCircle(0f, 0f, r, fl)
        st.pathEffect = null; st.color = CASE; st.strokeWidth = d; c.drawCircle(0f, 0f, r, st)
        st.color = TICK; tn.textAlign = Paint.Align.CENTER
        for (a in 0 until 360 step 5) {
            c.save(); c.rotate(a.toFloat())
            st.strokeWidth = (if (a % 30 == 0) 1.4f else .7f) * d
            c.drawLine(0f, -r, 0f, -r + (if (a % 30 == 0) 9 else if (a % 10 == 0) 6 else 3) * d, st)
            if (a % 30 == 0) c.drawText(if (a % 90 == 0) "NESW"[a / 90].toString() else "${a / 10}", 0f, -r + 18 * d, tn)
            c.restore()
        }
        c.restore()
    }

    /** The angle from north round to a course, as a thin amber arc. */
    fun arc(c: Canvas, x: Float, y: Float, r: Float, north: Float, course: Float) {
        st.pathEffect = null; st.color = AMBER; st.strokeWidth = 2.2f * d
        c.drawArc(RectF(x - r, y - r, x + r, y + r), north - 90, course, false, st)
    }
}
