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

    /** The speed times are worked out at: the one being flown, on the ground the cruise speed. */
    val kt: Double get() = groundSpeedKt().let { if (it > 20) it else cruiseKt() }

    /** The time a distance takes: at the speed being flown, on the ground at the cruise speed. */
    fun time(nm: Double): String {
        val kt = kt
        if (kt <= 20) return ""
        val min = nm / kt * 60
        return if (min < 59.5) "%d min".format(Math.max(1, Math.round(min).toInt())) else "%d:%02d h".format((Math.round(min) / 60).toInt(), (Math.round(min) % 60).toInt())
    }

    fun magnetic(a: GeoPoint, b: GeoPoint) =
        Nav.magnetic(Nav.bearingTrue(a.latitude, a.longitude, b.latitude, b.longitude), a.latitude, a.longitude)

    fun nm(a: GeoPoint, b: GeoPoint) = Nav.distanceNm(a.latitude, a.longitude, b.latitude, b.longitude)
}

/**
 * The look every measuring instrument shares, on the chart and over a picture, as an electronic
 * flight bag draws them: a see-through band with dashed edges and its reading along both sides,
 * thin cased lines, small knobs, and square dark labels. The ends of an instrument belong to the
 * ground; how thick it is drawn, and how big its lettering, is the pilot's choice ([size]).
 */
class Instrument(private val d: Float) {
    companion object {
        const val BLUE = 0xFF1F8FFF.toInt()
        const val AMBER = 0xFFF59E0B.toInt()
        const val GREEN = 0xFF12B76A.toInt()
        const val GREY = 0xFF94A3B8.toInt()
        private const val CASE = 0xB307121F.toInt()
        private const val DARK = 0xFF0B1C2E.toInt()
        private const val LABEL = 0xE63A3D41.toInt()
        private const val PALE = 0x8CFFFFFF.toInt()
        /** The band's half width, before [size]. */
        const val HALF = 15f

        /** The pilot's size for every instrument: 1 as designed. */
        var size = 1f
            private set
        fun load(ctx: android.content.Context) { size = VaultLock.prefs(ctx).getFloat("ins_size", 1f).coerceIn(0.7f, 2f) }
        fun resize(ctx: android.content.Context, by: Float) {
            size = (size * by).coerceIn(0.7f, 2f)
            VaultLock.prefs(ctx).edit().putFloat("ins_size", size).apply()
        }
    }

    /** A dp of an instrument, at the pilot's size. */
    private val u get() = d * size
    private val st = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fl = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    private val t2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE6EDF5.toInt(); isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    private val tm = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD); textAlign = Paint.Align.CENTER }
    private val tn = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true; textAlign = Paint.Align.CENTER; strokeJoin = Paint.Join.ROUND }

    private fun dash(on: Float, off: Float) = DashPathEffect(floatArrayOf(on * u, off * u), 0f)

    fun line(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, color: Int, w: Float = 2.4f, dashed: Boolean = false) {
        st.strokeCap = Paint.Cap.ROUND
        st.pathEffect = null; st.color = if (dashed) 0x5507121F else CASE; st.strokeWidth = (w + 2.2f) * u
        c.drawLine(x0, y0, x1, y1, st)
        st.pathEffect = if (dashed) dash(7f, 7f) else null; st.color = color; st.strokeWidth = w * u
        c.drawLine(x0, y0, x1, y1, st)
        st.pathEffect = null
    }

    fun path(c: Canvas, p: android.graphics.Path, color: Int, w: Float = 2.4f) {
        st.pathEffect = null; st.strokeJoin = Paint.Join.ROUND
        st.color = CASE; st.strokeWidth = (w + 2.2f) * u; c.drawPath(p, st)
        st.color = color; st.strokeWidth = w * u; c.drawPath(p, st)
    }

    fun knob(c: Canvas, x: Float, y: Float, color: Int, r: Float = 6f) {
        fl.color = 0x66000000; c.drawCircle(x, y, (r + 1.6f) * u, fl)
        fl.color = 0xFFFFFFFF.toInt(); c.drawCircle(x, y, (r + .8f) * u, fl)
        fl.color = color; c.drawCircle(x, y, (r - 1.2f) * u, fl)
    }

    /** A reading, centred on a place: one bold line, and smaller ones under it, on a square dark label. */
    fun pill(c: Canvas, x: Float, y: Float, big: String, vararg small: String) {
        t1.textSize = 13 * u; t2.textSize = 11 * u
        val s = small.filter { it.isNotEmpty() }
        val w = maxOf(t1.measureText(big), s.maxOfOrNull { t2.measureText(it) } ?: 0f) + 14 * u
        val h = (20 + 13.5f * s.size) * u
        val r = RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        fl.color = LABEL; c.drawRoundRect(r, 2.5f * u, 2.5f * u, fl)
        st.pathEffect = null; st.color = 0x66FFFFFF; st.strokeWidth = d; c.drawRoundRect(r, 2.5f * u, 2.5f * u, st)
        c.drawText(big, x, r.top + 14.5f * u, t1)
        s.forEachIndexed { i, t -> c.drawText(t, x, r.top + (27.5f + 13.5f * i) * u, t2) }
    }

    /** Where the reading of a line goes when it stands beside its middle: on the upper side, clear of it. */
    fun beside(x0: Float, y0: Float, x1: Float, y1: Float, lines: Int): FloatArray {
        val dx = x1 - x0; val dy = y1 - y0
        val l = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
        var nx = dy / l; var ny = -dx / l
        if (ny > 0 || (ny == 0f && nx < 0)) { nx = -nx; ny = -ny }
        val off = ((if (lines > 1) 14 + 7 * lines else 20) + Math.abs(nx) * (if (lines > 1) 58 else 34)) * u
        return floatArrayOf((x0 + x1) / 2 + nx * off, (y0 + y1) / 2 + ny * off)
    }

    /** A label turned with its line, its middle at a place. */
    private fun turned(c: Canvas, x: Float, y: Float, ang: Float, t: String) {
        val w = tm.measureText(t) + 14 * u
        c.save(); c.translate(x, y); c.rotate(ang)
        fl.color = LABEL; c.drawRect(-w / 2, -9 * u, w / 2, 9 * u, fl)
        c.drawText(t, 0f, 4.2f * u, tm)
        c.restore()
    }

    /**
     * A leg's label lying on the leg itself, as on a drawn route; when the leg is too short to
     * carry it, it stands beside. The words are never upside down.
     */
    fun onLine(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, t: String) {
        tm.textSize = 12 * u
        val len = Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
        if (len < tm.measureText(t) + 44 * u) {
            val q = beside(x0, y0, x1, y1, 1); val s = t.split("  ")
            pill(c, q[0], q[1], s[0], *s.drop(1).toTypedArray()); return
        }
        var ang = Math.toDegrees(Math.atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()
        if (ang > 90) ang -= 180 else if (ang < -90) ang += 180
        turned(c, (x0 + x1) / 2, (y0 + y1) / 2, ang, t)
    }

    /**
     * The band: dark glass between dashed edges, the straight line down its middle with a tick for
     * each mile (or as fine as fits), a bar at each end, and along each side what the course reads
     * in that direction, so one of them is always the right way up.
     */
    fun band(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, pxPerNm: Float, there: String, back: String) {
        val len = Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
        val ang = Math.toDegrees(Math.atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()
        val h = HALF * u; val over = Math.abs(ang) > 90
        c.save(); c.translate(x0, y0); c.rotate(ang)
        fl.color = 0x4D000000; c.drawRect(0f, -h, len, h, fl)
        st.strokeCap = Paint.Cap.BUTT
        fun ln(ax: Float, ay: Float, bx: Float, by: Float, w: Float, dashed: Boolean = false) {
            st.pathEffect = if (dashed) dash(8f, 4f) else null
            st.color = PALE; st.strokeWidth = (w + 1.6f) * u; c.drawLine(ax, ay, bx, by, st)
            st.color = DARK; st.strokeWidth = w * u; c.drawLine(ax, ay, bx, by, st)
        }
        ln(-9 * u, -h, len + 9 * u, -h, 1.5f, true); ln(-9 * u, h, len + 9 * u, h, 1.5f, true); ln(0f, 0f, len, 0f, 1.6f)
        ln(0f, -h - 7 * u, 0f, h + 7 * u, 1.8f); ln(len, -h - 7 * u, len, h + 7 * u, 1.8f)
        st.pathEffect = null
        if (pxPerNm > 0) {
            val mi = pxPerNm / u
            val (every, per) = listOf(.1f to 5, .2f to 5, .5f to 2, 1f to 5, 2f to 5, 5f to 2, 10f to 5, 20f to 5, 50f to 2, 100f to 5)
                .firstOrNull { it.first * mi >= 6 && it.first * it.second * mi >= 26 } ?: (500f to 2)
            tn.textSize = 8.5f * u
            var i = 1
            while (i < 500) {
                val x = i * every * pxPerNm
                if (x >= len - 2 * u) break
                val big = i % per == 0; val l = (if (big) 5f else 2.5f) * u
                st.color = DARK; st.strokeWidth = (if (big) 1.5f else 1f) * u; c.drawLine(x, -l, x, l, st)
                if (big && x < len - 14 * u && x > 12 * u) {
                    val v = i * every; val s = if (v == Math.round(v).toFloat()) Math.round(v).toString() else "%.1f".format(v)
                    c.save(); if (over) c.rotate(180f, x, 0f)
                    tn.style = Paint.Style.STROKE; tn.strokeWidth = 2 * u; tn.color = DARK; c.drawText(s, x, 12.6f * u, tn)
                    tn.style = Paint.Style.FILL; tn.color = 0xFFFFFFFF.toInt(); c.drawText(s, x, 12.6f * u, tn)
                    c.restore()
                }
                i++
            }
        }
        tm.textSize = 12 * u
        val o = h + 11 * u
        if (over) { turned(c, len / 2, o, 180f, back); turned(c, len / 2, -o, 0f, there) }
        else { turned(c, len / 2, -o, 0f, there); turned(c, len / 2, o, 180f, back) }
        c.restore()
    }

    /** A compass rose around a point as a chart prints it, its north turned [north] degrees from the top of the screen. */
    fun rose(c: Canvas, x: Float, y: Float, r0: Float, north: Float) {
        val r = r0 * size
        c.save(); c.translate(x, y); c.rotate(north)
        fl.color = 0x80FFFFFF.toInt(); c.drawCircle(0f, 0f, r, fl)
        st.pathEffect = null; st.strokeCap = Paint.Cap.BUTT; st.color = DARK; st.strokeWidth = 1.4f * u; c.drawCircle(0f, 0f, r, st)
        st.strokeWidth = .7f * u; c.drawCircle(0f, 0f, r - 22 * u, st)
        tn.style = Paint.Style.FILL; tn.color = DARK; tn.textSize = 9 * u
        for (a in 0 until 360 step 5) {
            c.save(); c.rotate(a.toFloat())
            st.strokeWidth = (if (a % 30 == 0) 1.4f else .7f) * u
            c.drawLine(0f, -r, 0f, -r + (if (a % 30 == 0) 9 else if (a % 10 == 0) 6 else 3) * u, st)
            if (a % 30 == 0) c.drawText(if (a % 90 == 0) "NESW"[a / 90].toString() else "${a / 10}", 0f, -r + 18.5f * u, tn)
            c.restore()
        }
        c.restore()
    }

    /** The angle from north round to a course, as a thin amber arc. */
    fun arc(c: Canvas, x: Float, y: Float, r0: Float, north: Float, course: Float) {
        val r = r0 * size
        st.pathEffect = null; st.color = AMBER; st.strokeWidth = 2.2f * u
        c.drawArc(RectF(x - r, y - r, x + r, y + r), north - 90, course, false, st)
    }
}

/** What a course says each way, as a flight bag writes it along its ruler: the course out, the miles, the time and fuel, the course back. */
object CourseText {
    fun both(a: GeoPoint, b: GeoPoint, kt: Double, gph: Double, trueToo: Boolean = false): Pair<String, String> {
        val nm = Nav.distanceNm(a.latitude, a.longitude, b.latitude, b.longitude)
        val t1 = Nav.bearingTrue(a.latitude, a.longitude, b.latitude, b.longitude); val t2 = Nav.bearingTrue(b.latitude, b.longitude, a.latitude, a.longitude)
        val out = Nav.deg(Nav.magnetic(t1, a.latitude, a.longitude)) + "M"; val back = Nav.deg(Nav.magnetic(t2, b.latitude, b.longitude)) + "M"
        val far = if (nm < 3) "%.2fnm %,dft".format(nm, Math.round(nm * 6076.12)) else "%.1fnm".format(nm)
        val min = if (kt > 20) Math.round(nm / kt * 60).toInt() else 0
        val time = if (kt <= 20) "" else ", " + (if (min >= 60) "${min / 60}h${min % 60}m" else "${maxOf(1, min)}min") +
            (if (gph > 0) "/%.1fg".format(nm / kt * gph) else "") + " (%d kt)".format(Math.round(kt))
        fun one(t: Double, from: String, to: String) = (if (trueToo) Nav.deg(t) + "T " else "") + "$from→ $far$time ←$to"
        return one(t1, out, back) to one(t2, back, out)
    }
}
