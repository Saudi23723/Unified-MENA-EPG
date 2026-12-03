package com.saudi.privatevault

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The moving pictures of the animated explanations. The assistant only says which picture and
 * gives its numbers; the app draws it and moves it: a plane climbing over the ground with its
 * altitude counting, the wind pushing a plane off course and the crab that fixes it, a gauge
 * needle sweeping, weights dropping on a beam and the CG sliding, a timeline running, the mic
 * clicks lighting a runway, fronts moving, a plane banking with its lift growing, the four
 * forces, a sum written line by line, the answer choices stamped right or wrong, and airspace.
 * [prog] runs 0..1 over the scene's narration; [ms] is the time in the scene, for things that keep moving.
 */
object AnimVis {
    val KINDS = setOf("flight", "wind", "gauge", "balance", "timeline", "radio", "weather", "turn", "forces", "calc", "compare", "airspace", "axes", "stall", "pattern", "papi", "vasi", "holding", "density", "points", "terms")

    private const val W = 0xFFF2F2F2.toInt()
    private const val Y = 0xFFFFD60A.toInt()
    private const val B = 0xFF64D2FF.toInt()
    private const val R = 0xFFFF5A5F.toInt()
    private const val G = 0xFF4CD964.toInt()
    private const val O = 0xFFFF9F0A.toInt()
    private const val M = 0xFFE07BFF.toInt()
    private const val PINK = 0xFFFF2D95.toInt()

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tx = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true }

    private fun rad(deg: Float) = deg * PI.toFloat() / 180f
    private fun deg(r: Float) = r * 180f / PI.toFloat()
    private fun ease(x: Float): Float { val v = x.coerceIn(0f, 1f); return v * v * (3 - 2 * v) }
    private fun seg(v: Float, a: Float, b: Float) = ((v - a) / (b - a)).coerceIn(0f, 1f)
    private fun alpha(color: Int, a: Float) = (((color ushr 24) * a.coerceIn(0f, 1f)).toInt() shl 24) or (color and 0xFFFFFF)
    private fun fmt(v: Float) = "%,d".format(v.roundToInt())

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.CENTER) {
        tx.textSize = size; tx.color = color; tx.textAlign = align
        c.drawText(s, x, y, tx)
        tx.textAlign = Paint.Align.LEFT
    }

    private fun arrow(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, w: Float) {
        p.color = color; p.strokeWidth = w
        c.drawLine(x1, y1, x2, y2, p)
        val len = Math.hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()).toFloat()
        if (len < w * 2) return
        val a = atan2(y2 - y1, x2 - x1); val h = w * 3.2f
        c.drawLine(x2, y2, x2 + h * cos(a + 2.6f), y2 + h * sin(a + 2.6f), p)
        c.drawLine(x2, y2, x2 + h * cos(a - 2.6f), y2 + h * sin(a - 2.6f), p)
    }

    private fun dashed(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, w: Float) {
        p.color = color; p.strokeWidth = w; p.pathEffect = DashPathEffect(floatArrayOf(w * 4, w * 3), 0f)
        c.drawLine(x1, y1, x2, y2, p); p.pathEffect = null
    }

    /** A path drawn as a glowing pink line, the flown track. */
    private fun neon(c: Canvas, path: Path, w: Float) {
        p.color = alpha(PINK, 0.3f); p.strokeWidth = w * 3f; c.drawPath(path, p)
        p.color = PINK; p.strokeWidth = w; c.drawPath(path, p)
    }

    private fun nums(o: JSONObject, key: String, def: List<Float>): List<Float> =
        o.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optDouble(it).toFloat() }.filter { !it.isNaN() } }?.takeIf { it.isNotEmpty() } ?: def

    private fun cloud(c: Canvas, x: Float, y: Float, s: Float, color: Int) {
        f.color = color
        c.drawCircle(x - s, y, s * 0.9f, f); c.drawCircle(x, y - s * 0.5f, s * 1.15f, f); c.drawCircle(x + s, y, s * 0.9f, f)
        c.drawRect(x - s, y - s * 0.2f, x + s, y + s * 0.9f, f)
    }

    /** An airplane seen from the side, nose to the right; [pitch] up is positive. */
    private fun sidePlane(c: Canvas, x: Float, y: Float, sz: Float, pitch: Float, color: Int) {
        c.save(); c.translate(x, y); c.rotate(-pitch)
        f.color = color
        val body = Path().apply {
            moveTo(-sz, -sz * 0.08f); lineTo(sz * 0.6f, -sz * 0.16f); quadTo(sz, -sz * 0.1f, sz, 0f)
            quadTo(sz, sz * 0.12f, sz * 0.6f, sz * 0.16f); lineTo(-sz * 0.85f, sz * 0.08f); close()
        }
        c.drawPath(body, f)
        c.drawPath(Path().apply { moveTo(-sz * 0.7f, -sz * 0.08f); lineTo(-sz, -sz * 0.6f); lineTo(-sz * 0.82f, -sz * 0.6f); lineTo(-sz * 0.45f, -sz * 0.1f); close() }, f)
        p.color = alpha(0xFF000000.toInt(), 0.5f); p.strokeWidth = sz * 0.07f
        c.drawLine(-sz * 0.1f, sz * 0.02f, sz * 0.35f, sz * 0.02f, p)
        f.color = alpha(0xFF0E1A14.toInt(), 0.8f); c.drawRect(sz * 0.35f, -sz * 0.13f, sz * 0.6f, -sz * 0.03f, f)
        c.restore()
    }

    /** An airplane seen from above, nose on [heading] (0 = up). */
    private fun topPlane(c: Canvas, x: Float, y: Float, heading: Float, sz: Float, color: Int) {
        val path = Path().apply {
            moveTo(0f, -sz); lineTo(sz * 0.14f, -sz * 0.55f); lineTo(sz * 0.14f, -sz * 0.25f); lineTo(sz, -sz * 0.05f); lineTo(sz, sz * 0.12f)
            lineTo(sz * 0.14f, sz * 0.05f); lineTo(sz * 0.1f, sz * 0.62f); lineTo(sz * 0.42f, sz * 0.78f); lineTo(sz * 0.42f, sz * 0.92f)
            lineTo(-sz * 0.42f, sz * 0.92f); lineTo(-sz * 0.42f, sz * 0.78f); lineTo(-sz * 0.1f, sz * 0.62f); lineTo(-sz * 0.14f, sz * 0.05f)
            lineTo(-sz, sz * 0.12f); lineTo(-sz, -sz * 0.05f); lineTo(-sz * 0.14f, -sz * 0.25f); lineTo(-sz * 0.14f, -sz * 0.55f); close()
        }
        c.save(); c.translate(x, y); c.rotate(heading); f.color = color; c.drawPath(path, f); c.restore()
    }

    fun draw(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, d: Float) {
        val u = r.height() / 100f
        try {
            when (o.optString("type").lowercase()) {
                "flight" -> flight(c, o, r, prog, ms, u)
                "wind" -> wind(c, o, r, prog, ms, u)
                "gauge" -> gauge(c, o, r, prog, u)
                "balance" -> balance(c, o, r, prog, u)
                "timeline" -> timeline(c, o, r, prog, u)
                "radio" -> radio(c, o, r, prog, ms, u)
                "weather" -> weather(c, o, r, prog, ms, u)
                "turn" -> turn(c, o, r, prog, u)
                "forces" -> forces(c, o, r, prog, ms, u)
                "calc" -> calc(c, o, r, prog, ms, u)
                "compare" -> compare(c, o, r, prog, u)
                "airspace" -> airspace(c, o, r, prog, ms, u)
                "axes" -> axes(c, o, r, prog, ms, u)
                "stall" -> stall(c, o, r, prog, ms, u)
                "pattern" -> pattern(c, o, r, prog, ms, u)
                "papi" -> papi(c, o, r, prog, u)
                "vasi" -> papi(c, JSONObject(o.toString()).put("kind", "vasi"), r, prog, u)
                "holding" -> holding(c, o, r, prog, ms, u)
                "density" -> density(c, o, r, prog, ms, u)
                "points" -> points(c, o, r, prog, ms, u)
                "terms" -> terms(c, o, r, prog, u)
            }
        } catch (e: Exception) { }
    }

    // ---------------------------------------------------------------- flight profile
    private fun flight(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val alts = nums(o, "alt", listOf(1000f, 5500f))
        val elev = o.optDouble("elev", 0.0).toFloat().coerceAtLeast(0f)
        val mount = o.optString("ground") == "mountain"
        val top = (alts.maxOrNull() ?: 5000f).coerceAtLeast(elev) * 1.25f + 500f
        val left = r.left + u * 16; val right = r.right - u * 8; val base = r.bottom - u * 10; val high = r.top + u * 12
        fun ya(a: Float) = base - (a / top) * (base - high)
        fun xf(t: Float) = left + t * (right - left)
        fun g(t: Float) = if (mount) elev * max(0f, 1f - abs(t - 0.55f) / 0.25f) else elev
        p.color = alpha(W, 0.35f); p.strokeWidth = u * 0.3f
        for (i in 0..4) {
            val a = top * i / 5f; val y = ya(a)
            c.drawLine(left - u * 2, y, left, y, p)
            text(c, fmt(a), left - u * 3, y + u * 1.2f, u * 3f, alpha(W, 0.6f), Paint.Align.RIGHT)
        }
        val gp = Path().apply {
            moveTo(left, base + u * 8); var t = 0f
            while (t <= 1.001f) { lineTo(xf(t), ya(g(t))); t += 0.02f }
            lineTo(right, base + u * 8); close()
        }
        f.color = 0xFF2E4A2A.toInt(); c.drawPath(gp, f)
        if (elev > 0) { dashed(c, left, ya(0f), right, ya(0f), alpha(B, 0.6f), u * 0.4f); text(c, "Sea level — MSL 0 ft", right, ya(0f) - u, u * 2.8f, alpha(B, 0.8f), Paint.Align.RIGHT) }
        if (o.optBoolean("clouds")) for (i in 0..2) {
            val cx = left + ((0.15f + i * 0.33f + ms / 40000f) % 1f) * (right - left)
            cloud(c, cx, ya(top * 0.86f), u * 3.5f, alpha(W, 0.35f))
        }
        val e = ease(seg(prog, 0.05f, 0.9f))
        fun altAt(t: Float): Float {
            if (alts.size == 1) return alts[0]
            val k = t * (alts.size - 1); val i = floor(k).toInt().coerceIn(0, alts.size - 2); val fr = ease(k - i)
            return alts[i] + (alts[i + 1] - alts[i]) * fr
        }
        val tr = Path(); tr.moveTo(xf(0f), ya(altAt(0f)))
        var t = 0f
        while (t < e) { t = min(e, t + 0.01f); tr.lineTo(xf(t), ya(altAt(t))) }
        neon(c, tr, u * 0.8f)
        val a = altAt(e); val px = xf(e); val py = ya(a)
        val e2 = min(1f, e + 0.01f)
        val pitch = deg(atan2(py - ya(altAt(e2)), xf(e2) - px)).coerceIn(-20f, 20f)
        sidePlane(c, px, py, u * 6, pitch, W)
        val gr = g(e)
        if (o.optBoolean("agl", true) && a > gr) {
            dashed(c, px, ya(gr), px, py + u * 3, alpha(Y, 0.8f), u * 0.4f)
            text(c, "${fmt(a - gr)} ft AGL", px + u * 2, (ya(gr) + py) / 2 + u * 3, u * 3.4f, Y, Paint.Align.LEFT)
        }
        text(c, "${fmt(a)} ft MSL", px, py - u * 6, u * 3.8f, W)
        o.optString("from").takeIf { it.isNotEmpty() }?.let { text(c, it, xf(0f), base + u * 6, u * 3f, alpha(W, 0.8f), Paint.Align.LEFT) }
        o.optString("to").takeIf { it.isNotEmpty() }?.let { text(c, it, right, base + u * 6, u * 3f, alpha(W, 0.8f), Paint.Align.RIGHT) }
    }

    // ---------------------------------------------------------------- wind triangle
    private fun wind(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val crs = o.optDouble("course", 360.0).toFloat()
        val wd = o.optDouble("wind", 270.0).toFloat()
        val ws = o.optDouble("speed", 20.0).toFloat().coerceAtLeast(0f)
        val tas = o.optDouble("tas", 100.0).toFloat().coerceAtLeast(ws + 1f)
        val cx = r.centerX() + u * 12; val cy = r.centerY() + u * 3; val L = min(r.width(), r.height()) * 0.42f
        val cdx = sin(rad(crs)); val cdy = -cos(rad(crs))
        dashed(c, cx - cdx * L, cy - cdy * L, cx + cdx * L, cy + cdy * L, alpha(W, 0.55f), u * 0.5f)
        text(c, "TC %03d°".format(crs.roundToInt() % 360), cx + cdx * L * 0.95f + u * 2, cy + cdy * L * 0.95f, u * 3.4f, W, Paint.Align.LEFT)
        // The wind, streaming downwind across the board.
        val wdx = sin(rad(wd + 180f)); val wdy = -cos(rad(wd + 180f))
        for (i in 0 until 20) {
            val ph = ((ms / 2600f) + i * 0.137f) % 1f
            val q = ((i * 0.618f) % 1f - 0.5f) * 2.2f * L
            val bx = cx - wdx * L * 1.1f - wdy * q; val by = cy - wdy * L * 1.1f + wdx * q
            val x = bx + wdx * 2.2f * L * ph; val y = by + wdy * 2.2f * L * ph
            p.color = alpha(B, 0.55f * sin(ph * PI.toFloat())); p.strokeWidth = u * 0.5f
            c.drawLine(x, y, x + wdx * u * 5, y + wdy * u * 5, p)
        }
        val ang = rad(wd - crs)
        val wca = asin((ws * sin(ang) / tas).coerceIn(-1f, 1f))
        val gs = tas * cos(wca) - ws * cos(ang)
        val wcaD = deg(wca)
        val k = 1.5f * L / tas
        val sx = cx - cdx * L * 0.8f; val sy = cy - cdy * L * 0.8f
        val t1 = ease(seg(prog, 0.05f, 0.42f))
        val dx1 = (cdx * tas + wdx * ws) * k; val dy1 = (cdy * tas + wdy * ws) * k
        dashed(c, sx, sy, sx + dx1 * t1, sy + dy1 * t1, alpha(R, if (prog < 0.47f) 0.9f else 0.35f), u * 0.5f)
        if (prog < 0.47f) {
            topPlane(c, sx + dx1 * t1, sy + dy1 * t1, crs, u * 5, W)
            if (t1 > 0.5f) text(c, "No correction → drifts off course", sx + dx1 * t1, sy + dy1 * t1 + u * 9, u * 3.2f, R)
        } else {
            val t2 = ease(seg(prog, 0.5f, 0.95f))
            val x = sx + cdx * gs * k * t2; val y = sy + cdy * gs * k * t2
            neon(c, Path().apply { moveTo(sx, sy); lineTo(x, y) }, u * 0.8f)
            topPlane(c, x, y, crs + wcaD, u * 5, G)
            text(c, "Crab into the wind → stays on course", x, y + u * 9, u * 3.2f, G)
        }
        // The numbers, worked out.
        val bx = r.left + u * 4; var by = r.top + u * 10
        f.color = alpha(0xFF000000.toInt(), 0.45f); c.drawRoundRect(RectF(bx - u * 2, by - u * 6, bx + u * 46, by + u * 26), u * 2, u * 2, f)
        text(c, "Wind %03d° / %d kt".format(wd.roundToInt() % 360, ws.roundToInt()), bx, by, u * 3.6f, B, Paint.Align.LEFT); by += u * 5.5f
        text(c, "TAS %d kt".format(tas.roundToInt()), bx, by, u * 3.6f, W, Paint.Align.LEFT); by += u * 5.5f
        if (prog >= 0.5f) {
            text(c, "WCA %d° %s".format(abs(wcaD).roundToInt(), if (wcaD >= 0) "right" else "left"), bx, by, u * 3.6f, Y, Paint.Align.LEFT); by += u * 5.5f
            text(c, "TH %03d°   GS %d kt".format(((crs + wcaD).roundToInt() % 360 + 360) % 360, gs.roundToInt()), bx, by, u * 3.6f, G, Paint.Align.LEFT)
        }
    }

    // ---------------------------------------------------------------- gauge
    private fun gauge(c: Canvas, o: JSONObject, r: RectF, prog: Float, u: Float) {
        val mn = o.optDouble("min", 0.0).toFloat(); val mx = o.optDouble("max", 200.0).toFloat().let { if (it <= mn) mn + 1 else it }
        val from = o.optDouble("from", mn.toDouble()).toFloat(); val to = o.optDouble("to", mx.toDouble()).toFloat()
        val cx = r.centerX(); val cy = r.centerY() + u * 2; val rad0 = min(r.width(), r.height()) * 0.4f
        f.color = 0xFF1C1C1E.toInt(); c.drawCircle(cx, cy, rad0, f)
        p.color = alpha(W, 0.8f); p.strokeWidth = u * 0.8f; c.drawCircle(cx, cy, rad0, p)
        val start = 135f; val sweep = 270f
        fun angOf(v: Float) = start + ((v - mn) / (mx - mn)).coerceIn(0f, 1f) * sweep
        o.optJSONArray("bands")?.let { bands ->
            for (i in 0 until bands.length()) {
                val b = bands.optJSONObject(i) ?: continue
                val col = when (b.optString("c")) { "green" -> G; "yellow" -> Y; "red" -> R; "white" -> W; else -> B }
                p.color = col; p.strokeWidth = u * 2.4f
                val a1 = angOf(b.optDouble("from").toFloat()); val a2 = angOf(b.optDouble("to").toFloat())
                c.drawArc(RectF(cx - rad0 * 0.86f, cy - rad0 * 0.86f, cx + rad0 * 0.86f, cy + rad0 * 0.86f), a1, a2 - a1, false, p)
            }
        }
        for (i in 0..50) {
            val a = rad(start + sweep * i / 50f); val big = i % 5 == 0
            val r1 = rad0 * (if (big) 0.78f else 0.84f)
            p.color = W; p.strokeWidth = u * (if (big) 0.6f else 0.3f)
            c.drawLine(cx + cos(a) * r1, cy + sin(a) * r1, cx + cos(a) * rad0 * 0.93f, cy + sin(a) * rad0 * 0.93f, p)
            if (big) text(c, fmt(mn + (mx - mn) * i / 50f), cx + cos(a) * rad0 * 0.64f, cy + sin(a) * rad0 * 0.64f + u * 1.3f, u * 3f, alpha(W, 0.85f))
        }
        val v = from + (to - from) * ease(seg(prog, 0.15f, 0.75f))
        val a = rad(angOf(v))
        p.color = O; p.strokeWidth = u * 1.2f
        c.drawLine(cx - cos(a) * rad0 * 0.12f, cy - sin(a) * rad0 * 0.12f, cx + cos(a) * rad0 * 0.8f, cy + sin(a) * rad0 * 0.8f, p)
        f.color = W; c.drawCircle(cx, cy, u * 2, f)
        text(c, o.optString("name"), cx, cy - rad0 * 0.3f, u * 3.6f, alpha(W, 0.9f))
        text(c, "${fmt(v)} ${o.optString("unit")}", cx, cy + rad0 * 0.45f, u * 5.5f, Y)
        o.optString("window").takeIf { it.isNotEmpty() }?.let {
            val wx = cx + rad0 * 0.45f; val wy = cy + u * 1.5f
            f.color = 0xFF000000.toInt(); c.drawRect(wx - u * 8, wy - u * 4, wx + u * 8, wy + u * 2, f)
            text(c, it, wx, wy, u * 3.4f, W)
        }
    }

    // ---------------------------------------------------------------- weight and balance
    private fun balance(c: Canvas, o: JSONObject, r: RectF, prog: Float, u: Float) {
        val arr = o.optJSONArray("items") ?: return
        data class It(val t: String, val w: Float, val arm: Float)
        val items = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { It(it.optString("t"), it.optDouble("w", 0.0).toFloat(), it.optDouble("arm", 0.0).toFloat()) } }
        if (items.isEmpty()) return
        val range = nums(o, "range", emptyList())
        val all = items.map { it.arm } + range
        val pad = ((all.maxOrNull()!! - all.minOrNull()!!) * 0.12f).coerceAtLeast(2f)
        val aMin = all.minOrNull()!! - pad; val aMax = all.maxOrNull()!! + pad
        fun ax(a: Float) = r.left + u * 8 + (a - aMin) / (aMax - aMin) * (r.width() - u * 16)
        val maxW = items.maxOf { it.w }.coerceAtLeast(1f)
        val n = items.size
        var tw = 0f; var tm = 0f
        val shown = items.mapIndexed { i, it -> val k = ease(seg(prog, 0.06f + i * 0.6f / n, 0.06f + (i + 1) * 0.6f / n)); if (k > 0.5f) { tw += it.w; tm += it.w * it.arm }; k }
        val cg = if (tw > 0) tm / tw else (aMin + aMax) / 2
        val lo = range.getOrNull(0); val hi = range.getOrNull(1)
        val by = r.top + r.height() * 0.58f
        val fx = if (lo != null && hi != null) ax((lo + hi) / 2) else r.centerX()
        val tilt = if (lo != null && hi != null && tw > 0) (((cg - (lo + hi) / 2) / ((hi - lo).coerceAtLeast(1f))).coerceIn(-1f, 1f) * 5f) else 0f
        c.save(); c.rotate(tilt, fx, by)
        f.color = 0xFF8E8E93.toInt(); c.drawRect(r.left + u * 6, by - u * 1.2f, r.right - u * 6, by + u * 1.2f, f)
        if (lo != null && hi != null) { f.color = alpha(G, 0.45f); c.drawRect(ax(lo), by + u * 1.2f, ax(hi), by + u * 3.5f, f) }
        val step = listOf(1f, 2f, 5f, 10f, 20f, 50f, 100f).firstOrNull { (aMax - aMin) / it <= 12 } ?: 500f
        var a = ceil(aMin / step) * step
        while (a <= aMax) { text(c, fmt(a), ax(a), by + u * 7.5f, u * 2.6f, alpha(W, 0.6f)); a += step }
        items.forEachIndexed { i, it ->
            val k = shown[i]; if (k <= 0f) return@forEachIndexed
            val h = u * (6 + 12 * sqrt(it.w / maxW)); val x = ax(it.arm); val drop = (1 - k) * u * 30
            f.color = alpha(listOf(B, O, M, G, Y, R)[i % 6], k)
            c.drawRoundRect(RectF(x - u * 4.5f, by - u * 1.2f - h - drop, x + u * 4.5f, by - u * 1.2f - drop), u, u, f)
            text(c, it.t, x, by - u * 2.5f - h - drop, u * 2.8f, alpha(W, k))
            text(c, "${fmt(it.w)} lb", x, by - u * 2.5f - h / 2 - drop, u * 2.6f, alpha(0xFF000000.toInt(), k))
        }
        c.restore()
        f.color = alpha(W, 0.8f)
        c.drawPath(Path().apply { moveTo(fx, by + u * 1.5f); lineTo(fx - u * 3, by + u * 9); lineTo(fx + u * 3, by + u * 9); close() }, f)
        if (tw > 0) {
            val ok = lo == null || hi == null || cg in lo..hi
            val px = ax(cg)
            f.color = if (ok) G else R
            c.drawPath(Path().apply { moveTo(px, by + u * 10); lineTo(px - u * 2.5f, by + u * 15); lineTo(px + u * 2.5f, by + u * 15); close() }, f)
            text(c, "CG %.1f".format(cg), px, by + u * 19, u * 3.4f, if (ok) G else R)
        }
        text(c, "Total ${fmt(tw)} lb   ·   Moment ${fmt(tm)}   ·   CG = moment ÷ weight", r.centerX(), r.bottom - u * 4, u * 3.4f, Y)
        if (lo != null && hi != null) text(c, "Limits ${"%.1f".format(lo)} – ${"%.1f".format(hi)}", r.centerX(), r.top + u * 8, u * 3f, alpha(G, 0.9f))
    }

    // ---------------------------------------------------------------- timeline
    private fun timeline(c: Canvas, o: JSONObject, r: RectF, prog: Float, u: Float) {
        val len = o.optDouble("len", 10.0).toFloat().coerceAtLeast(1f)
        val unit = o.optString("unit", "days")
        val x0 = r.left + u * 10; val x1 = r.right - u * 10; val y = r.centerY() + u * 4
        val grow = ease(seg(prog, 0f, 0.2f))
        p.color = W; p.strokeWidth = u * 0.8f; c.drawLine(x0, y, x0 + (x1 - x0) * grow, y, p)
        val tickStep = when { len <= 15 -> 1f; len <= 40 -> 5f; len <= 120 -> 10f; else -> ceil(len / 12f) }
        var t = 0f
        while (t <= len && grow >= 1f) { val x = x0 + (x1 - x0) * t / len; p.strokeWidth = u * 0.4f; c.drawLine(x, y - u * 1.5f, x, y + u * 1.5f, p); text(c, fmt(t), x, y + u * 6, u * 2.6f, alpha(W, 0.6f)); t += tickStep }
        val cur = ease(seg(prog, 0.22f, 0.9f)) * len
        val cxp = x0 + (x1 - x0) * cur / len
        val marks = o.optJSONArray("marks")
        if (marks != null) for (i in 0 until marks.length()) {
            val m = marks.optJSONObject(i) ?: continue
            val at = m.optDouble("at", 0.0).toFloat()
            if (cur + 0.0001f < at) continue
            val k = ease(seg(cur - at, 0f, len * 0.06f + 0.0001f))
            val x = x0 + (x1 - x0) * at / len; val up = i % 2 == 0
            val yy = if (up) y - u * (10 + 8 * k) else y + u * (12 + 8 * k)
            p.color = alpha(Y, k); p.strokeWidth = u * 0.5f; c.drawLine(x, y, x, yy, p)
            f.color = alpha(Y, k); c.drawCircle(x, y, u * 1.4f, f)
            text(c, m.optString("t"), x, if (up) yy - u else yy + u * 4, u * 3.4f, alpha(Y, k))
        }
        f.color = B; c.drawCircle(cxp, y, u * 2, f)
        if (prog > 0.22f) text(c, "${unit.replaceFirstChar { it.uppercase() }} ${fmt(cur)}", cxp, y - u * 5, u * 3.6f, B)
    }

    // ---------------------------------------------------------------- radio clicks and runway lights
    private fun radio(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val n = o.optInt("clicks", 5).coerceIn(1, 12)
        val level = o.optString("level", "medium").lowercase()
        val within = o.optInt("within", 5)
        val mx = r.left + r.width() * 0.18f; val my = r.top + r.height() * 0.48f
        o.optString("freq").takeIf { it.isNotEmpty() }?.let { text(c, it, mx, r.top + u * 12, u * 3.6f, B) }
        f.color = 0xFF3A3A3C.toInt(); c.drawRoundRect(RectF(mx - u * 7, my - u * 13, mx + u * 7, my + u * 13), u * 6, u * 6, f)
        p.color = alpha(W, 0.4f); p.strokeWidth = u * 0.3f
        for (i in -2..2) c.drawLine(mx - u * 4, my - u * 6 + i * u * 2, mx + u * 4, my - u * 6 + i * u * 2, p)
        val cp = seg(prog, 0.08f, 0.55f)
        val count = if (cp <= 0f) 0 else min(n, ceil(cp * n).toInt())
        val local = (cp * n) % 1f
        val pressing = cp in 0.0001f..0.999f && local < 0.45f
        f.color = if (pressing) O else 0xFF636366.toInt()
        c.drawRoundRect(RectF(mx + u * 7, my - u * 2, mx + u * 9.5f, my + u * 6), u, u, f)
        if (cp in 0.0001f..0.999f) for (k in 0..2) {
            val rr = u * (10 + (local + k * 0.33f) % 1f * 16)
            p.color = alpha(O, 1f - ((local + k * 0.33f) % 1f)); p.strokeWidth = u * 0.6f
            c.drawArc(RectF(mx - rr, my - u * 10 - rr, mx + rr, my - u * 10 + rr), -60f, 120f, false, p)
        }
        text(c, "$count", mx, my + u * 26, u * 9, if (count == n) G else O)
        text(c, "clicks of $n  ·  within $within s", mx, my + u * 32, u * 3f, alpha(W, 0.8f))
        val rx0 = r.left + r.width() * 0.42f; val rx1 = r.right - u * 5; val ry = r.top + r.height() * 0.38f
        f.color = 0xFF3A3A3C.toInt(); c.drawRect(rx0, ry - u * 6, rx1, ry + u * 6, f)
        p.color = alpha(W, 0.6f); p.strokeWidth = u * 0.4f; p.pathEffect = DashPathEffect(floatArrayOf(u * 3, u * 2.5f), 0f)
        c.drawLine(rx0 + u * 3, ry, rx1 - u * 3, ry, p); p.pathEffect = null
        val inten = when (level) { "high" -> 1f; "low" -> 0.3f; else -> 0.62f } * ease(seg(prog, 0.58f, 0.75f))
        var x = rx0 + u * 2
        while (x < rx1) {
            for (yy in floatArrayOf(ry - u * 7, ry + u * 7)) {
                if (inten > 0f) { f.color = alpha(0xFFFFF3B0.toInt(), 0.25f * inten); c.drawCircle(x, yy, u * (1.5f + 3.5f * inten), f) }
                f.color = if (inten > 0f) alpha(0xFFFFF3B0.toInt(), 0.4f + 0.6f * inten) else 0xFF555555.toInt(); c.drawCircle(x, yy, u * 0.9f, f)
            }
            x += u * 5
        }
        val rows = listOf(7 to "HIGH", 5 to "MEDIUM", 3 to "LOW")
        var ty = ry + u * 20
        for ((k, name) in rows) {
            val sel = prog > 0.6f && name.lowercase() == level
            text(c, "$k clicks  →  $name intensity", (rx0 + rx1) / 2, ty, u * (if (sel) 4.2f else 3.4f), if (sel) Y else alpha(W, 0.55f))
            ty += u * 7
        }
    }

    // ---------------------------------------------------------------- weather
    private fun weather(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val kind = o.optString("kind", "cold").lowercase()
        val ground = r.bottom - u * 10
        f.color = 0xFF2E4A2A.toInt(); c.drawRect(r.left, ground, r.right, r.bottom, f)
        val e = ease(seg(prog, 0.05f, 0.9f))
        fun rain(x0: Float, x1: Float, y0: Float, col: Int) {
            p.color = col; p.strokeWidth = u * 0.3f
            var x = x0; var i = 0
            while (x < x1) { val ph = ((ms / 700f) + i * 0.29f) % 1f; val yy = y0 + (ground - y0) * ph; c.drawLine(x, yy, x - u, yy + u * 3, p); x += u * 3; i++ }
        }
        when (kind) {
            "cold" -> {
                val fx = r.left + r.width() * (0.25f + 0.45f * e)
                f.color = alpha(B, 0.25f)
                c.drawPath(Path().apply { moveTo(r.left, ground); lineTo(fx, ground); quadTo(fx - u * 6, ground - u * 30, fx - r.width() * 0.22f, r.top + r.height() * 0.3f); lineTo(r.left, r.top + r.height() * 0.3f); close() }, f)
                text(c, "Cold air", r.left + u * 10, ground - u * 8, u * 4, B, Paint.Align.LEFT)
                text(c, "Warm, moist air", r.right - u * 4, ground - u * 8, u * 4, O, Paint.Align.RIGHT)
                arrow(c, fx + u * 14, ground - u * 6, fx + u * 2, r.top + r.height() * 0.35f, O, u * 0.8f)
                val cs = u * (3 + 6 * e)
                cloud(c, fx + u * 6, r.top + r.height() * 0.3f, cs, alpha(W, 0.75f))
                if (e > 0.4f) rain(fx - u * 2, fx + u * 14, r.top + r.height() * 0.38f, alpha(B, 0.7f))
                p.color = B; p.strokeWidth = u * 0.8f; c.drawLine(fx - u * 18, ground, fx + u * 2, ground, p)
                f.color = B
                for (k in 0..3) { val tx0 = fx - u * 17 + k * u * 5; c.drawPath(Path().apply { moveTo(tx0, ground); lineTo(tx0 + u * 3.5f, ground); lineTo(tx0 + u * 1.75f, ground - u * 3); close() }, f) }
                text(c, "Cold front: fast, steep → cumulus, showers, thunderstorms, turbulence", r.centerX(), r.top + u * 8, u * 3.2f, Y)
            }
            "warm" -> {
                val fx = r.left + r.width() * (0.2f + 0.3f * e)
                f.color = alpha(B, 0.22f)
                c.drawPath(Path().apply { moveTo(fx, ground); lineTo(r.right, ground - r.height() * 0.45f); lineTo(r.right, ground); close() }, f)
                text(c, "Cold air", r.right - u * 4, ground - u * 5, u * 4, B, Paint.Align.RIGHT)
                text(c, "Warm air", r.left + u * 6, ground - u * 8, u * 4, O, Paint.Align.LEFT)
                arrow(c, fx - u * 12, ground - u * 6, fx + r.width() * 0.3f, ground - r.height() * 0.3f, O, u * 0.8f)
                for (k in 0..2) {
                    val kk = ease(seg(prog, 0.15f + k * 0.2f, 0.35f + k * 0.2f))
                    val lx = fx + r.width() * (0.12f + k * 0.15f); val ly = ground - r.height() * (0.22f + k * 0.15f)
                    f.color = alpha(W, 0.55f * kk); c.drawRoundRect(RectF(lx - u * 12, ly - u * 2.5f, lx + u * 12, ly + u * 2.5f), u * 2, u * 2, f)
                }
                if (e > 0.5f) rain(fx + u * 4, fx + r.width() * 0.2f, ground - r.height() * 0.2f, alpha(B, 0.5f))
                p.color = R; p.strokeWidth = u * 0.8f; c.drawLine(fx - u * 18, ground, fx + u * 2, ground, p)
                f.color = R
                for (k in 0..3) { val cx0 = fx - u * 15 + k * u * 5; c.drawArc(RectF(cx0 - u * 1.8f, ground - u * 1.8f, cx0 + u * 1.8f, ground + u * 1.8f), 180f, 180f, true, f) }
                text(c, "Warm front: slow, shallow → layered stratus, steady rain, low ceilings, poor visibility", r.centerX(), r.top + u * 8, u * 3.2f, Y)
            }
            "fog" -> {
                val temp = o.optDouble("temp", 15.0).toFloat(); val dew = o.optDouble("dew", 10.0).toFloat().coerceAtMost(temp)
                val now = temp - (temp - dew) * e
                val lo = dew - 5; val hi = temp + 5
                fun ty(v: Float) = ground - u * 6 - (v - lo) / (hi - lo) * (ground - r.top - u * 24)
                val bx1 = r.left + u * 14; val bx2 = r.left + u * 30
                f.color = alpha(W, 0.15f); c.drawRoundRect(RectF(bx1 - u * 2, ty(hi), bx1 + u * 2, ground - u * 4), u * 2, u * 2, f); c.drawRoundRect(RectF(bx2 - u * 2, ty(hi), bx2 + u * 2, ground - u * 4), u * 2, u * 2, f)
                f.color = R; c.drawRect(bx1 - u * 1.2f, ty(now), bx1 + u * 1.2f, ground - u * 4, f)
                f.color = B; c.drawRect(bx2 - u * 1.2f, ty(dew), bx2 + u * 1.2f, ground - u * 4, f)
                text(c, "Temp ${fmt(now)}°", bx1, ty(hi) - u * 2, u * 3, R); text(c, "Dew pt ${fmt(dew)}°", bx2 + u * 4, ty(hi) - u * 2, u * 3, B)
                val spread = now - dew
                text(c, "Spread ${"%.0f".format(spread)} °C", r.left + u * 22, r.top + u * 10, u * 4, Y)
                val fog = seg(1.5f - spread, 0f, 1.5f)
                f.color = alpha(0xFFD0D6DC.toInt(), 0.75f * fog); c.drawRect(r.left + r.width() * 0.38f, ground - u * 18, r.right, ground, f)
                text(c, if (fog > 0.5f) "Spread near 0 → fog / low clouds" else "Cloud base ≈ spread ÷ 2.5 × 1,000 ft", r.left + r.width() * 0.68f, r.top + u * 20, u * 3.6f, if (fog > 0.5f) W else alpha(W, 0.8f))
            }
            "thunderstorm" -> {
                val st = prog * 3f
                val cx = r.centerX(); val baseY = ground - r.height() * 0.32f
                val name = when { st < 1f -> "Cumulus stage — updrafts"; st < 2f -> "Mature stage — rain begins, up and downdrafts, most severe"; else -> "Dissipating stage — downdrafts" }
                val grow = ease(seg(st, 0f, 1.2f)); val fade = 1f - 0.6f * ease(seg(st, 2f, 3f))
                val h = r.height() * (0.15f + 0.45f * grow)
                f.color = alpha(W, 0.7f * fade)
                c.drawRoundRect(RectF(cx - u * 14, baseY - h, cx + u * 14, baseY), u * 10, u * 10, f)
                if (st > 1f) c.drawPath(Path().apply { moveTo(cx - u * 14, baseY - h + u * 4); lineTo(cx - u * 34, baseY - h); lineTo(cx + u * 34, baseY - h); lineTo(cx + u * 14, baseY - h + u * 4); close() }, f)
                if (st < 2.2f) for (k in -1..1) arrow(c, cx + k * u * 8, baseY - u * 2, cx + k * u * 8, baseY - h * 0.7f, alpha(O, 0.9f * fade), u * 0.8f)
                if (st > 1f) {
                    for (k in listOf(-1, 1)) arrow(c, cx + k * u * 18, baseY - h * 0.5f, cx + k * u * 18, ground - u * 2, alpha(B, 0.9f), u * 0.8f)
                    rain(cx - u * 12, cx + u * 12, baseY, alpha(B, 0.6f * fade))
                }
                if (st in 1.1f..2f && (ms / 180) % 9 == 0L) {
                    p.color = Y; p.strokeWidth = u * 0.7f
                    c.drawPath(Path().apply { moveTo(cx + u * 4, baseY); lineTo(cx, baseY + u * 8); lineTo(cx + u * 5, baseY + u * 8); lineTo(cx + u, ground) }, p)
                }
                text(c, name, cx, r.top + u * 8, u * 3.6f, Y)
                text(c, "Needs: moisture · lifting action · unstable air", cx, r.bottom - u * 3, u * 3f, alpha(W, 0.9f))
            }
            "icing" -> {
                val cx = r.centerX() + u * 10; val cy = r.centerY()
                f.color = 0xFFB0B8C0.toInt()
                c.drawPath(Path().apply { moveTo(cx - u * 30, cy); cubicTo(cx - u * 30, cy - u * 9, cx - u * 5, cy - u * 9, cx + u * 30, cy + u * 1); cubicTo(cx, cy + u * 4, cx - u * 30, cy + u * 5, cx - u * 30, cy); close() }, f)
                for (i in 0 until 14) {
                    val ph = ((ms / 1400f) + i * 0.21f) % 1f
                    val yy = cy - u * 14 + (i * 7 % 28) * u
                    f.color = alpha(B, 0.8f); c.drawCircle(r.left + u * 6 + (cx - u * 31 - r.left - u * 6) * ph, yy, u * 0.9f, f)
                }
                val clear = o.optString("ice") == "clear"
                val th = u * (0.5f + 5f * e)
                f.color = if (clear) alpha(0xFFDDF3FF.toInt(), 0.6f) else alpha(W, 0.95f)
                c.drawOval(RectF(cx - u * 30 - th, cy - u * 4 - th * 0.4f, cx - u * 26, cy + u * 4 + th * 0.4f), f)
                text(c, if (clear) "Clear ice — large drops, freezing rain" else "Rime ice — small drops, rough and milky", cx - u * 10, cy + u * 22, u * 3.6f, Y)
                text(c, "Visible moisture + temperature at or below 0 °C", r.centerX(), r.top + u * 8, u * 3.4f, W)
            }
            else -> {
                val stable = kind == "stable"
                val cx = r.centerX(); val k = e
                val rise = if (stable) sin(k * PI.toFloat()) * 0.2f else k
                val py = ground - u * 6 - rise * (ground - r.top - u * 30)
                f.color = alpha(O, 0.8f); c.drawCircle(cx, py, u * (3 + if (stable) 0f else 4 * k), f)
                if (stable) {
                    for (j in 0..2) { f.color = alpha(W, 0.4f); c.drawRoundRect(RectF(r.left + u * 6, r.top + u * (16 + j * 6), r.right - u * 6, r.top + u * (18.5f + j * 6)), u, u, f) }
                    text(c, "Stable air: parcel sinks back — stratus, smooth air, poor visibility, steady rain", cx, r.bottom - u * 3, u * 3.2f, Y)
                } else {
                    if (k > 0.6f) cloud(c, cx, r.top + u * 20, u * (3 + 10 * seg(k, 0.6f, 1f)), alpha(W, 0.8f))
                    arrow(c, cx + u * 10, ground - u * 6, cx + u * 10, py, alpha(O, 0.8f), u * 0.7f)
                    text(c, "Unstable air: parcel keeps rising — cumulus, turbulence, good visibility, showers", cx, r.bottom - u * 3, u * 3.2f, Y)
                }
            }
        }
    }

    // ---------------------------------------------------------------- turn and load factor
    private fun turn(c: Canvas, o: JSONObject, r: RectF, prog: Float, u: Float) {
        val bank = o.optDouble("bank", 45.0).toFloat().coerceIn(0f, 80f)
        val b = bank * ease(seg(prog, 0.08f, 0.55f))
        val cx = r.centerX() - u * 10; val cy = r.centerY() + u * 8
        dashed(c, r.left + u * 4, cy, r.right - u * 4, cy, alpha(W, 0.25f), u * 0.4f)
        val n = 1f / cos(rad(b)); val base = u * 18
        val la = rad(b)
        arrow(c, cx, cy, cx + sin(la) * base * n, cy - cos(la) * base * n, G, u * 1f)
        dashed(c, cx, cy, cx, cy - base, alpha(G, 0.6f), u * 0.5f)
        if (b > 3f) arrow(c, cx, cy - base, cx + sin(la) * base * n, cy - base, alpha(O, 0.9f), u * 0.6f)
        arrow(c, cx, cy, cx, cy + base, R, u * 1f)
        c.save(); c.translate(cx, cy); c.rotate(b)
        val sz = u * 22
        p.color = W; p.strokeWidth = u * 1.6f; c.drawLine(-sz, 0f, sz, 0f, p)
        f.color = W; c.drawCircle(0f, 0f, u * 3.2f, f)
        p.strokeWidth = u * 0.9f; c.drawLine(0f, -u * 3f, 0f, -u * 9f, p); c.drawLine(-u * 6, -u * 3.5f, u * 6, -u * 3.5f, p)
        c.restore()
        val tx0 = r.right - u * 4; var ty = r.top + u * 14
        text(c, "Bank ${b.roundToInt()}°", tx0, ty, u * 4.6f, W, Paint.Align.RIGHT); ty += u * 7
        text(c, "Load factor ${"%.2f".format(n)} G", tx0, ty, u * 4.6f, Y, Paint.Align.RIGHT); ty += u * 7
        text(c, "Stall speed +${((sqrt(n) - 1f) * 100f).roundToInt()}%", tx0, ty, u * 4f, R, Paint.Align.RIGHT); ty += u * 7
        text(c, "Lift", cx + sin(la) * base * n + u * 3, cy - cos(la) * base * n, u * 3.4f, G, Paint.Align.LEFT)
        text(c, "Weight", cx + u * 3, cy + base, u * 3.4f, R, Paint.Align.LEFT)
        if (b > 3f) text(c, "turns the plane", cx + sin(la) * base * n / 2, cy - base - u * 2, u * 2.8f, O)
    }

    // ---------------------------------------------------------------- four forces
    private fun forces(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val focus = o.optString("focus").lowercase()
        val cx = r.centerX(); val cy = r.centerY() + u * 2
        sidePlane(c, cx, cy, u * 14, o.optDouble("pitch", 0.0).toFloat(), W)
        val list = listOf(Triple("lift", G, floatArrayOf(0f, -1f)), Triple("weight", R, floatArrayOf(0f, 1f)), Triple("thrust", B, floatArrayOf(1f, 0f)), Triple("drag", O, floatArrayOf(-1f, 0f)))
        list.forEachIndexed { i, (name, col, dir) ->
            val k = ease(seg(prog, 0.05f + i * 0.15f, 0.2f + i * 0.15f)); if (k <= 0f) return@forEachIndexed
            val pulse = if (name == focus) 1f + 0.15f * sin(ms / 180f) else 1f
            val len = u * 26 * k * pulse
            val sx = cx + dir[0] * u * 15; val sy = cy + dir[1] * u * 4
            arrow(c, sx, sy, sx + dir[0] * len, sy + dir[1] * len, col, u * (if (name == focus) 1.4f else 0.9f))
            text(c, name.replaceFirstChar { it.uppercase() }, sx + dir[0] * (len + u * 7), sy + dir[1] * (len + u * 5) + u * 1.5f, u * (if (name == focus) 4.6f else 3.6f), col)
        }
    }

    // ---------------------------------------------------------------- a sum, written out
    private fun calc(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val arr = o.optJSONArray("lines") ?: return
        val lines = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return
        val n = lines.size
        var size = min(u * 7.5f, (r.height() - u * 16) / (n * 1.6f))
        val x = r.left + u * 8
        var y = r.top + u * 12 + size
        lines.forEachIndexed { i, line ->
            val k = seg(prog, 0.04f + i * 0.85f / n, 0.04f + (i + 0.8f) * 0.85f / n)
            if (k <= 0f) return@forEachIndexed
            tx.textSize = size
            var s = size
            while (tx.measureText(line) > r.width() - u * 16 && s > u * 3) { s *= 0.92f; tx.textSize = s }
            val shown = line.take((line.length * k).roundToInt().coerceAtLeast(1))
            val last = i == n - 1
            text(c, shown, x, y, s, if (last) Y else W, Paint.Align.LEFT)
            if (k < 1f && (ms / 300) % 2 == 0L) { tx.textSize = s; f.color = W; c.drawRect(x + tx.measureText(shown) + u, y - s * 0.8f, x + tx.measureText(shown) + u * 1.8f, y + s * 0.1f, f) }
            if (last && k >= 1f) { tx.textSize = s; p.color = Y; p.strokeWidth = u * 0.6f; c.drawRoundRect(RectF(x - u * 2, y - s * 1.05f, x + tx.measureText(line) + u * 2, y + s * 0.4f), u, u, p) }
            y += size * 1.6f
        }
    }

    // ---------------------------------------------------------------- the choices, judged
    private fun compare(c: Canvas, o: JSONObject, r: RectF, prog: Float, u: Float) {
        val arr = o.optJSONArray("items") ?: return
        val n = arr.length(); if (n == 0) return
        val gap = u * 3
        val h = min(u * 22, (r.height() - u * 10 - gap * (n - 1)) / n)
        var y = r.top + u * 5
        for (i in 0 until n) {
            val it = arr.optJSONObject(i) ?: continue
            val inK = ease(seg(prog, 0.03f + i * 0.3f / n, 0.03f + (i + 1) * 0.3f / n))
            if (inK <= 0f) { y += h + gap; continue }
            val judged = ease(seg(prog, 0.4f + i * 0.5f / n, 0.4f + (i + 0.6f) * 0.5f / n))
            val ok = it.optBoolean("ok")
            val off = (1 - inK) * r.width()
            val rect = RectF(r.left + u * 6 + off, y, r.right - u * 6 + off, y + h)
            f.color = if (judged > 0f && !ok) alpha(0xFF2C2C2E.toInt(), 0.9f) else alpha(0xFF2C3E50.toInt(), 0.95f)
            c.drawRoundRect(rect, u * 2, u * 2, f)
            if (judged > 0f) { p.color = alpha(if (ok) G else R, judged); p.strokeWidth = u * 0.7f; c.drawRoundRect(rect, u * 2, u * 2, p) }
            val ts = min(u * 4.4f, h * 0.38f)
            text(c, it.optString("t"), rect.left + u * 4, rect.top + h * (if (it.optString("why").isNotEmpty() && judged > 0f) 0.42f else 0.6f), ts, if (judged > 0f && !ok) alpha(W, 0.55f) else W, Paint.Align.LEFT)
            if (judged > 0f) {
                it.optString("why").takeIf { w -> w.isNotEmpty() }?.let { w -> text(c, w, rect.left + u * 4, rect.top + h * 0.8f, ts * 0.72f, alpha(if (ok) G else R, judged), Paint.Align.LEFT) }
                val sx = rect.right - h * 0.5f; val sy = rect.centerY(); val s = h * 0.28f * (1.6f - 0.6f * judged)
                p.color = alpha(if (ok) G else R, judged); p.strokeWidth = u * 1.2f
                if (ok) c.drawPath(Path().apply { moveTo(sx - s, sy); lineTo(sx - s * 0.3f, sy + s * 0.7f); lineTo(sx + s, sy - s * 0.8f) }, p)
                else { c.drawLine(sx - s, sy - s, sx + s, sy + s, p); c.drawLine(sx + s, sy - s, sx - s, sy + s, p) }
            }
            y += h + gap
        }
    }

    // ---------------------------------------------------------------- airspace
    private fun airspace(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val cls = o.optString("cls", "D").uppercase().take(1)
        val ground = r.bottom - u * 8; val topY = r.top + u * 10
        fun ya(ft: Float) = ground - ft / 12000f * (ground - topY)
        val cx = r.centerX()
        f.color = 0xFF2E4A2A.toInt(); c.drawRect(r.left, ground, r.right, r.bottom, f)
        f.color = alpha(W, 0.08f); c.drawRect(r.left, ya(1200f), r.right, ground, f)
        text(c, "G  surface – 1,200 AGL", r.left + u * 3, ya(1200f) + u * 4, u * 2.8f, alpha(W, 0.75f), Paint.Align.LEFT)
        f.color = alpha(M, 0.1f); c.drawRect(r.left, topY, r.right, ya(1200f), f)
        text(c, "E  1,200 AGL – 17,999 MSL", r.left + u * 3, topY + u * 4, u * 2.8f, alpha(M, 0.9f), Paint.Align.LEFT)
        val g = ease(seg(prog, 0.05f, 0.4f))
        fun block(hw: Float, lo: Float, hi: Float, col: Int, dashedLine: Boolean) {
            val rect = RectF(cx - r.width() * hw, ya(lo + (hi - lo) * (1 - g)).coerceAtMost(ya(lo)), cx + r.width() * hw, ya(lo))
            rect.top = ya(lo) - (ya(lo) - ya(hi)) * g
            f.color = alpha(col, 0.18f); c.drawRect(rect, f)
            p.color = col; p.strokeWidth = u * 0.6f
            if (dashedLine) p.pathEffect = DashPathEffect(floatArrayOf(u * 2, u * 1.5f), 0f)
            c.drawRect(rect, p); p.pathEffect = null
        }
        val label = when (cls) {
            "B" -> { block(0.08f, 0f, 10000f, B, false); block(0.17f, 3000f, 10000f, B, false); block(0.27f, 6000f, 10000f, B, false); "B  surface – 10,000 MSL (shelves vary)" }
            "C" -> { block(0.09f, 0f, 4000f, M, false); block(0.18f, 1200f, 4000f, M, false); "C  surface – 4,000 AGL, shelf from 1,200" }
            "A" -> "A  18,000 MSL – FL600, IFR only"
            else -> { block(0.1f, 0f, 2500f, B, true); "D  surface – 2,500 AGL" }
        }
        text(c, label, cx, topY - u * 2, u * 3.8f, Y)
        f.color = 0xFF555555.toInt(); c.drawRect(cx - u * 6, ground - u * 0.8f, cx + u * 6, ground, f)
        f.color = W; c.drawRect(cx + u * 7, ground - u * 5, cx + u * 8.5f, ground, f); c.drawRect(cx + u * 6, ground - u * 7, cx + u * 9.5f, ground - u * 5, f)
        val alt = o.optDouble("alt", 4500.0).toFloat()
        val e = ease(seg(prog, 0.4f, 0.95f))
        val px = r.left + u * 8 + (r.width() - u * 16) * e; val py = ya(alt)
        if (prog > 0.38f) {
            sidePlane(c, px, py, u * 4, 0f, O)
            text(c, "${fmt(alt)} ft", px, py - u * 4, u * 3, O)
            if (o.optBoolean("clear")) {
                dashed(c, px - u * 16, py - u * 7, px + u * 16, py - u * 7, alpha(Y, 0.8f), u * 0.4f)
                dashed(c, px - u * 16, py + u * 4, px + u * 16, py + u * 4, alpha(Y, 0.8f), u * 0.4f)
                text(c, "1,000 above", px, py - u * 8, u * 2.6f, Y); text(c, "500 below", px, py + u * 7.5f, u * 2.6f, Y)
                text(c, "2,000 horizontal", px + u * 17, py, u * 2.6f, Y, Paint.Align.LEFT)
            }
        }
    }

    /** A point and direction along a path, at fraction [t] of its length. */
    private fun follow(path: Path, t: Float): FloatArray {
        val pm = android.graphics.PathMeasure(path, false)
        val pos = FloatArray(2); val tan = FloatArray(2)
        pm.getPosTan(pm.length * (t.coerceIn(0f, 1f)), pos, tan)
        // heading: 0 = up, clockwise
        return floatArrayOf(pos[0], pos[1], deg(atan2(tan[0], -tan[1])))
    }

    private fun drawPathPart(c: Canvas, path: Path, t: Float) {
        val pm = android.graphics.PathMeasure(path, false)
        val out = Path(); pm.getSegment(0f, pm.length * t.coerceIn(0f, 1f), out, true); c.drawPath(out, p)
    }

    // ---------------------------------------------------------------- the three axes
    private fun axes(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val axis = o.optString("axis", "lateral").lowercase()
        val swing = sin(ms / 650f) * ease(seg(prog, 0.1f, 0.3f))
        val cx = r.centerX(); val cy = r.centerY()
        val sz = u * 26
        val (name, motion, surface) = when (axis) {
            "longitudinal" -> Triple("Longitudinal axis", "ROLL", "ailerons")
            "vertical" -> Triple("Vertical axis", "YAW", "rudder")
            else -> Triple("Lateral axis", "PITCH", "elevator")
        }
        when (axis) {
            "longitudinal" -> {
                // From behind: the wings roll about the axis running nose to tail.
                val bank = 30f * swing
                c.save(); c.translate(cx, cy); c.rotate(bank)
                p.color = W; p.strokeWidth = u * 1.8f; c.drawLine(-sz, 0f, sz, 0f, p)
                f.color = W; c.drawCircle(0f, 0f, u * 3.5f, f)
                p.strokeWidth = u * 1f; c.drawLine(0f, -u * 3.5f, 0f, -u * 10, p); c.drawLine(-u * 7, -u * 4f, u * 7, -u * 4f, p)
                p.color = O; p.strokeWidth = u * 1.6f
                val def = u * 3f * swing
                c.drawLine(-sz, 0f, -sz * 0.7f, -def, p); c.drawLine(sz * 0.7f, def, sz, 0f, p)
                c.restore()
                f.color = Y; c.drawCircle(cx, cy, u * 1.6f, f)
                p.color = Y; p.strokeWidth = u * 0.5f; c.drawCircle(cx, cy, u * 3, p)
                text(c, "axis runs nose to tail, out of the screen", cx, cy + sz * 0.6f + u * 6, u * 3, alpha(Y, 0.9f))
            }
            "vertical" -> {
                // From above: the nose swings left and right about the axis through the top.
                val yaw = 20f * swing
                topPlane(c, cx, cy, yaw, sz, W)
                c.save(); c.translate(cx, cy); c.rotate(yaw)
                p.color = O; p.strokeWidth = u * 1.4f
                c.drawLine(0f, sz * 0.78f, -u * 4f * swing, sz * 0.98f, p)
                c.restore()
                f.color = Y; c.drawCircle(cx, cy, u * 1.6f, f)
                p.color = Y; p.strokeWidth = u * 0.5f; c.drawCircle(cx, cy, u * 3, p)
                text(c, "axis runs top to bottom, through the CG", cx, cy + sz + u * 8, u * 3, alpha(Y, 0.9f))
            }
            else -> {
                // From the side: the nose goes up and down about the axis from wingtip to wingtip.
                val pitch = 15f * swing
                c.save(); c.translate(cx, cy); c.rotate(-pitch)
                sidePlane(c, 0f, 0f, sz, 0f, W)
                p.color = O; p.strokeWidth = u * 1.4f
                c.drawLine(-sz * 0.9f, -u * 0.5f, -sz * 1.12f, -u * 0.5f + u * 4 * swing, p)
                c.restore()
                f.color = Y; c.drawCircle(cx, cy, u * 1.6f, f)
                p.color = Y; p.strokeWidth = u * 0.5f; c.drawCircle(cx, cy, u * 3, p)
                text(c, "axis runs wingtip to wingtip, out of the screen", cx, cy + sz * 0.6f + u * 8, u * 3, alpha(Y, 0.9f))
            }
        }
        text(c, name, r.left + u * 5, r.top + u * 10, u * 4.6f, Y, Paint.Align.LEFT)
        text(c, "Motion: $motion", r.left + u * 5, r.top + u * 17, u * 4f, W, Paint.Align.LEFT)
        text(c, "Control: $surface", r.left + u * 5, r.top + u * 23, u * 4f, O, Paint.Align.LEFT)
        text(c, "All three axes pass through the center of gravity", r.centerX(), r.bottom - u * 3, u * 3f, alpha(W, 0.8f))
    }

    // ---------------------------------------------------------------- angle of attack and the stall
    private fun stall(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val crit = o.optDouble("critical", 16.0).toFloat()
        val aoas = nums(o, "aoa", listOf(2f, crit + 4f))
        val aoa = aoas.first() + (aoas.last() - aoas.first()) * ease(seg(prog, 0.1f, 0.8f))
        val cx = r.centerX() - u * 4; val cy = r.centerY() + u * 4
        val ch = u * 50
        for (i in 0 until 7) {
            val y = cy - u * 21 + i * u * 7
            val ph = ((ms / 1100f) + i * 0.17f) % 1f
            val x = r.left + u * 4 + ph * u * 20
            arrow(c, x, y, x + u * 8, y, alpha(B, 0.6f), u * 0.4f)
        }
        text(c, "Relative wind", r.left + u * 5, cy + u * 30, u * 3, B, Paint.Align.LEFT)
        c.save(); c.translate(cx, cy); c.rotate(-aoa)
        f.color = 0xFFB0B8C0.toInt()
        c.drawPath(Path().apply {
            moveTo(-ch / 2, 0f); cubicTo(-ch / 2, -u * 9, -ch * 0.1f, -u * 8, ch / 2, 0f)
            cubicTo(0f, u * 3, -ch / 2, u * 4, -ch / 2, 0f); close()
        }, f)
        dashed(c, -ch / 2 - u * 4, 0f, ch / 2 + u * 4, 0f, alpha(W, 0.5f), u * 0.3f)
        c.restore()
        dashed(c, cx - ch / 2 - u * 6, cy, cx + ch / 2 + u * 6, cy, alpha(B, 0.5f), u * 0.3f)
        p.color = Y; p.strokeWidth = u * 0.5f
        c.drawArc(RectF(cx + ch / 2 - u * 10, cy - u * 10, cx + ch / 2 + u * 10, cy + u * 10), -aoa, aoa, false, p)
        text(c, "AoA ${aoa.roundToInt()}°", cx + ch / 2 + u * 12, cy - u * 2, u * 4f, Y, Paint.Align.LEFT)
        val stalled = aoa > crit
        // The air over the top: smooth below the critical angle, breaking away above it.
        if (!stalled) {
            p.color = alpha(B, 0.8f); p.strokeWidth = u * 0.5f
            val path = Path(); path.moveTo(cx - ch / 2 - u * 6, cy - u * 9)
            path.quadTo(cx - ch * 0.1f, cy - u * 13 - aoa * u * 0.3f, cx + ch / 2 + u * 6, cy - u * 2 + aoa * u * 0.6f)
            c.drawPath(path, p)
        } else {
            for (k in 0 until 6) {
                val ph = ((ms / 900f) + k * 0.19f) % 1f
                val x = cx - u * 4 + ph * u * 36; val y = cy - u * 9 - sin(ph * 6f + k) * u * 3
                p.color = alpha(R, 0.8f * (1 - ph)); p.strokeWidth = u * 0.5f
                c.drawCircle(x, y, u * (1.5f + ph * 3), p)
            }
        }
        val lift = if (stalled) 0.55f - 0.05f * (aoa - crit) else aoa / crit
        arrow(c, cx, cy - u * 4, cx, cy - u * 4 - u * 26 * lift.coerceIn(0.1f, 1f), if (stalled) R else G, u * 1f)
        text(c, if (stalled) "Past the critical angle of attack (${crit.roundToInt()}°) → STALL: lift drops" else "More angle of attack → more lift",
            r.centerX(), r.top + u * 8, u * 3.8f, if (stalled) R else G)
        text(c, "A stall can happen at any airspeed, attitude or power", r.centerX(), r.bottom - u * 3, u * 3, alpha(W, 0.8f))
    }

    // ---------------------------------------------------------------- traffic pattern
    private fun pattern(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val right = o.optString("side", "left").lowercase() == "right"
        val cx = r.centerX(); val ry = r.top + r.height() * (if (right) 0.3f else 0.7f)
        val rl = r.width() * 0.3f
        f.color = 0xFF4A4A4A.toInt(); c.drawRect(cx - rl / 2, ry - u * 3, cx + rl / 2, ry + u * 3, f)
        dashed(c, cx - rl / 2 + u * 3, ry, cx + rl / 2 - u * 3, ry, alpha(W, 0.7f), u * 0.4f)
        o.optString("runway").takeIf { it.isNotEmpty() }?.let { text(c, it, cx - rl / 2 + u * 6, ry + u * 1.2f, u * 3f, W) }
        val sgn = if (right) 1f else -1f
        val dy = r.height() * 0.42f * sgn
        val x0 = cx - rl / 2 - u * 18; val x1 = cx + rl / 2 + u * 18
        val path = Path().apply {
            moveTo(cx - rl / 2 - u * 30, ry)            // final from the left, landing to the right? no: start on final
        }
        path.reset()
        path.moveTo(cx - rl / 2, ry)                   // takeoff
        path.lineTo(x1 - u * 8, ry)                   // upwind
        path.quadTo(x1, ry, x1, ry + dy * 0.3f)
        path.lineTo(x1, ry + dy * 0.85f)              // crosswind
        path.quadTo(x1, ry + dy, x1 - u * 8, ry + dy)
        path.lineTo(x0 + u * 8, ry + dy)              // downwind
        path.quadTo(x0, ry + dy, x0, ry + dy * 0.85f)
        path.lineTo(x0, ry + dy * 0.3f)               // base
        path.quadTo(x0, ry, x0 + u * 8, ry)
        path.lineTo(cx - rl / 2 + u * 6, ry)          // final
        p.color = alpha(W, 0.25f); p.strokeWidth = u * 0.6f; c.drawPath(path, p)
        run { val pm = android.graphics.PathMeasure(path, false); val out = Path(); pm.getSegment(0f, pm.length * prog.coerceIn(0f, 1f), out, true); neon(c, out, u * 0.8f) }
        val pos = follow(path, ease(seg(prog, 0.02f, 0.98f)))
        topPlane(c, pos[0], pos[1], pos[2], u * 4.5f, O)
        val legs = listOf("Upwind" to floatArrayOf((cx + x1) / 2, ry), "Crosswind" to floatArrayOf(x1, ry + dy * 0.55f),
            "Downwind" to floatArrayOf(cx, ry + dy), "Base" to floatArrayOf(x0, ry + dy * 0.55f), "Final" to floatArrayOf((x0 + cx - rl / 2) / 2, ry))
        val legAt = when { prog < 0.2f -> 0; prog < 0.36f -> 1; prog < 0.64f -> 2; prog < 0.8f -> 3; else -> 4 }
        legs.forEachIndexed { i, (n, pt) ->
            val off = when (i) { 1 -> u * 3; 3 -> -u * 3; else -> 0f }
            val al = if (i == 1) Paint.Align.LEFT else if (i == 3) Paint.Align.RIGHT else Paint.Align.CENTER
            val yy = pt[1] + (if (i == 2) sgn * u * 6 else if (i == 0 || i == 4) -sgn * u * 5 else 0f)
            text(c, n, pt[0] + off, yy, u * (if (i == legAt) 4.2f else 3.2f), if (i == legAt) Y else alpha(W, 0.7f), al)
        }
        if (o.optBoolean("entry", true)) {
            val ex = cx + rl * 0.2f; val ey = ry + dy
            arrow(c, ex + u * 18, ey + sgn * u * 18, ex + u * 2, ey + sgn * u * 2, alpha(G, 0.8f), u * 0.6f)
            text(c, "45° entry to midfield downwind", ex + u * 20, ey + sgn * u * 22, u * 3, G, Paint.Align.LEFT)
        }
        text(c, (if (right) "Right" else "Left") + " traffic — " + o.optString("tpa", "pattern altitude about 1,000 ft AGL"), r.left + u * 4, r.top + u * 6 + (if (right) r.height() * 0.84f else 0f), u * 3.2f, alpha(W, 0.85f), Paint.Align.LEFT)
    }

    // ---------------------------------------------------------------- PAPI / VASI glide path lights
    private fun papi(c: Canvas, o: JSONObject, r: RectF, prog: Float, u: Float) {
        val vasi = o.optString("kind").lowercase() == "vasi"
        val gx = r.right - u * 12; val gy = r.bottom - u * 12
        f.color = 0xFF2E4A2A.toInt(); c.drawRect(r.left, gy, r.right, r.bottom, f)
        f.color = 0xFF4A4A4A.toInt(); c.drawRect(gx - u * 30, gy - u * 1, r.right, gy + u * 1, f)
        val ang = rad(6f)
        val sx = r.left + u * 6
        val gpY = { x: Float -> gy - (gx - x) * sin(ang) / cos(ang) }
        dashed(c, sx, gpY(sx), gx, gy, alpha(G, 0.6f), u * 0.4f)
        // Above, then on, then below, then back on the glide path.
        val dev = when {
            prog < 0.3f -> 2f - 2f * ease(seg(prog, 0f, 0.3f))
            prog < 0.6f -> -2f * ease(seg(prog, 0.3f, 0.6f))
            else -> -2f + 2f * ease(seg(prog, 0.6f, 0.9f))
        }
        val px = sx + (gx - sx) * (0.15f + 0.55f * prog)
        val py = gpY(px) - dev * u * 7
        sidePlane(c, px, py, u * 4.5f, -3f, W)
        val bx = r.left + u * 6; val by = r.top + u * 8
        f.color = alpha(0xFF000000.toInt(), 0.6f); c.drawRoundRect(RectF(bx - u * 2, by - u * 2, bx + u * 40, by + u * (if (vasi) 14 else 8)), u * 2, u * 2, f)
        if (vasi) {
            val near = if (dev > -0.7f) W else R; val far = if (dev > 0.7f) W else R
            for (k in 0..1) { f.color = far; c.drawCircle(bx + u * (8 + k * 20), by + u * 3, u * 2.5f, f); f.color = near; c.drawCircle(bx + u * (8 + k * 20), by + u * 10, u * 2.5f, f) }
        } else {
            val whites = when { dev > 1.4f -> 4; dev > 0.5f -> 3; dev > -0.5f -> 2; dev > -1.4f -> 1; else -> 0 }
            for (k in 0..3) { f.color = if (k < whites) W else R; c.drawCircle(bx + u * (5 + k * 9.5f), by + u * 3, u * 2.8f, f) }
        }
        val msg = when { dev > 1.4f -> "Too high"; dev > 0.5f -> "Slightly high"; dev > -0.5f -> "On the glide path"; dev > -1.4f -> "Slightly low"; else -> "Too low" }
        text(c, msg, bx + u * 46, by + u * 4, u * 4.4f, when { abs(dev) <= 0.5f -> G; dev > 0 -> W; else -> R }, Paint.Align.LEFT)
        text(c, if (vasi) "Red over white — you're all right" else "PAPI: 2 white + 2 red = on the glide path", r.centerX(), r.bottom - u * 3, u * 3.2f, Y)
    }

    // ---------------------------------------------------------------- holding pattern
    private fun holding(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val inb = o.optDouble("inbound", 270.0).toFloat()
        val leftTurns = o.optString("turns", "right").lowercase() == "left"
        val vx = sin(rad(inb)); val vy = -cos(rad(inb))
        var rx = cos(rad(inb)); var ry = sin(rad(inb))
        if (leftTurns) { rx = -rx; ry = -ry }
        val L = min(r.width(), r.height()) * 0.42f; val rad0 = L * 0.22f
        val fx = r.centerX() + vx * L * 0.3f - rx * rad0; val fy = r.centerY() + vy * L * 0.3f - ry * rad0
        val ax = fx - vx * L; val ay = fy - vy * L
        val path = Path(); path.moveTo(ax, ay); path.lineTo(fx, fy)
        val c1x = fx + rx * rad0; val c1y = fy + ry * rad0
        for (k in 1..24) { val th = PI.toFloat() * k / 24; path.lineTo(c1x - rx * rad0 * cos(th) + vx * rad0 * sin(th), c1y - ry * rad0 * cos(th) + vy * rad0 * sin(th)) }
        val bx = fx + rx * 2 * rad0; val by = fy + ry * 2 * rad0
        path.lineTo(bx - vx * L, by - vy * L)
        val c2x = ax + rx * rad0; val c2y = ay + ry * rad0
        for (k in 1..24) { val th = PI.toFloat() * k / 24; path.lineTo(c2x + rx * rad0 * cos(th) - vx * rad0 * sin(th), c2y + ry * rad0 * cos(th) - vy * rad0 * sin(th)) }
        neon(c, path, u * 0.7f)
        val loop = ((ms / 14000f) % 1f)
        val pos = follow(path, loop)
        topPlane(c, pos[0], pos[1], pos[2], u * 4.5f, O)
        f.color = Y; c.drawPath(Path().apply { moveTo(fx, fy - u * 2.5f); lineTo(fx + u * 2.2f, fy + u * 1.5f); lineTo(fx - u * 2.2f, fy + u * 1.5f); close() }, f)
        text(c, o.optString("fix", "Fix"), fx - rx * u * 6, fy - ry * u * 6, u * 3.4f, Y)
        text(c, "Inbound %03d°".format(inb.roundToInt() % 360), (ax + fx) / 2 - rx * u * 6, (ay + fy) / 2 - ry * u * 6, u * 3.2f, W)
        text(c, if (leftTurns) "Non-standard: left turns" else "Standard: right turns", r.left + u * 4, r.top + u * 8, u * 3.6f, Y, Paint.Align.LEFT)
        text(c, "1-minute inbound legs at or below 14,000 MSL", r.left + u * 4, r.top + u * 14, u * 3f, alpha(W, 0.8f), Paint.Align.LEFT)
        o.optString("entry").takeIf { it.isNotEmpty() }?.let { text(c, "Entry: ${it.replaceFirstChar { ch -> ch.uppercase() }}", r.left + u * 4, r.top + u * 20, u * 3.4f, G, Paint.Align.LEFT) }
    }

    // ---------------------------------------------------------------- density altitude
    private fun density(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val elev = o.optDouble("elev", 5000.0).toFloat()
        val pa = o.optDouble("pa", elev.toDouble()).toFloat()
        val temp = o.optDouble("temp", 30.0).toFloat()
        val isa = 15f - 2f * pa / 1000f
        val da = pa + 120f * (temp - isa)
        val half = r.width() / 2
        for (side in 0..1) {
            val x0 = r.left + side * half; val hot = side == 1
            val n = if (hot) 26 else 48
            for (i in 0 until n) {
                val bx = x0 + u * 4 + ((i * 37) % 97) / 97f * (half - u * 8)
                val by = r.top + u * 16 + ((i * 53) % 89) / 89f * (r.height() * 0.42f)
                val j = sin(ms / (if (hot) 120f else 260f) + i) * u * (if (hot) 1.5f else 0.6f)
                f.color = alpha(if (hot) O else B, 0.7f); c.drawCircle(bx + j, by - j, u * 0.9f, f)
            }
            val gy = r.bottom - u * 14
            f.color = 0xFF4A4A4A.toInt(); c.drawRect(x0 + u * 4, gy - u * 2, x0 + half - u * 4, gy + u * 2, f)
            val need = if (hot) (0.45f + 0.4f * ((da - pa) / 4000f).coerceIn(0f, 1f)) else 0.45f
            val e = ease(seg(prog, 0.3f, 0.85f))
            val run = (e / need).coerceAtMost(1f)
            val px = x0 + u * 8 + run * need * (half - u * 16)
            val lift = if (e > need) (e - need) * u * 30 else 0f
            sidePlane(c, px, gy - u * 4 - lift, u * 4, if (lift > 0) 8f else 0f, W)
            if (e >= need) { p.color = alpha(Y, 0.8f); p.strokeWidth = u * 0.4f; c.drawLine(x0 + u * 8 + need * (half - u * 16), gy + u * 3, x0 + u * 8 + need * (half - u * 16), gy - u * 3, p) }
            text(c, if (hot) "Hot / high: thin air" else "Standard day: dense air", x0 + half / 2, r.top + u * 9, u * 3.6f, if (hot) O else B)
        }
        text(c, "PA ${fmt(pa)} ft · OAT ${temp.roundToInt()}°C · ISA ${isa.roundToInt()}°C  →  DA ≈ ${fmt(da)} ft", r.centerX(), r.bottom - u * 3, u * 3.4f, Y)
    }

    // ---------------------------------------------------------------- key points to remember
    private fun points(c: Canvas, o: JSONObject, r: RectF, prog: Float, ms: Long, u: Float) {
        val arr = o.optJSONArray("items") ?: return
        val items = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        if (items.isEmpty()) return
        val title = o.optString("title", "Remember")
        text(c, title, r.left + u * 6, r.top + u * 11, u * 6f, Y, Paint.Align.LEFT)
        p.color = alpha(Y, 0.6f); p.strokeWidth = u * 0.5f
        tx.textSize = u * 6f
        c.drawLine(r.left + u * 6, r.top + u * 14, r.left + u * 6 + tx.measureText(title) * ease(seg(prog, 0f, 0.15f)), r.top + u * 14, p)
        val n = items.size
        var size = min(u * 5.2f, (r.height() - u * 26) / (n * 1.7f))
        var y = r.top + u * 22 + size
        items.forEachIndexed { i, s ->
            val k = ease(seg(prog, 0.12f + i * 0.75f / n, 0.12f + (i + 0.5f) * 0.75f / n))
            if (k <= 0f) return@forEachIndexed
            val x = r.left + u * 8 + (1 - k) * u * 20
            // A tick drawn in, then the words.
            p.color = alpha(G, k); p.strokeWidth = u * 0.9f
            c.drawPath(Path().apply { moveTo(x, y - size * 0.35f); lineTo(x + size * 0.3f, y); lineTo(x + size * 0.8f, y - size * 0.75f) }, p)
            tx.textSize = size
            var sz = size
            while (tx.measureText(s) > r.width() - u * 24 && sz > u * 2.6f) { sz *= 0.93f; tx.textSize = sz }
            text(c, s, x + size * 1.3f, y, sz, alpha(W, k), Paint.Align.LEFT)
            y += size * 1.7f
        }
    }

    // ---------------------------------------------------------------- key words, English and Arabic
    private fun terms(c: Canvas, o: JSONObject, r: RectF, prog: Float, u: Float) {
        val arr = o.optJSONArray("items") ?: return
        val n = arr.length(); if (n == 0) return
        text(c, "Key terms  ·  المصطلحات", r.centerX(), r.top + u * 10, u * 5f, Y)
        val gap = u * 2.5f
        val h = min(u * 15, (r.height() - u * 18 - gap * (n - 1)) / n)
        var y = r.top + u * 15
        for (i in 0 until n) {
            val it = arr.optJSONObject(i) ?: continue
            val k = ease(seg(prog, 0.05f + i * 0.8f / n, 0.05f + (i + 0.6f) * 0.8f / n))
            if (k <= 0f) { y += h + gap; continue }
            val rect = RectF(r.left + u * 6, y, r.right - u * 6, y + h)
            f.color = alpha(0xFF22303C.toInt(), 0.95f * k); c.drawRoundRect(rect, u * 2, u * 2, f)
            p.color = alpha(B, 0.5f * k); p.strokeWidth = u * 0.4f; c.drawRoundRect(rect, u * 2, u * 2, p)
            val ts = min(u * 5f, h * 0.45f)
            // English slides in from the left, Arabic from the right, meeting in the middle.
            text(c, it.optString("en"), rect.left + u * 4 - (1 - k) * u * 20, rect.centerY() + ts * 0.35f, ts, alpha(W, k), Paint.Align.LEFT)
            p.color = alpha(W, 0.25f * k); c.drawLine(rect.centerX(), rect.top + h * 0.2f, rect.centerX(), rect.bottom - h * 0.2f, p)
            text(c, it.optString("ar"), rect.right - u * 4 + (1 - k) * u * 20, rect.centerY() + ts * 0.35f, ts, alpha(B, k), Paint.Align.RIGHT)
            y += h + gap
        }
    }
}
