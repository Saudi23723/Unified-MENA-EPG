package com.saudi.privatevault

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * The slide-rule side of a flight computer: the arithmetic of its scales and the drawing of its face.
 * A black plate with the outer scale (distance, fuel, true airspeed, true altitude) and a white disc that
 * turns on it with the inner scale (minutes, calibrated airspeed and altitude), the hours under it, and
 * three windows. Every scale is worked out, none is copied by eye, so whatever is lined up reads true.
 */
object FlightDisc {
    /** Where a value is on a scale of tens, in degrees clockwise from the 10. */
    fun angle(v: Double): Double {
        val l = Math.log10(v / 10.0)
        return 360.0 * (l - Math.floor(l))
    }

    /** The value at an angle: 10 to 100. */
    fun value(deg: Double): Double = 10.0 * Math.pow(10.0, norm(deg) / 360.0)

    fun norm(a: Double) = ((a % 360.0) + 360.0) % 360.0

    /** An angle from -180 to 180. */
    private fun near(a: Double): Double { val n = norm(a); return if (n > 180) n - 360 else n }

    // The standard atmosphere, by thousands of feet.
    private const val T0 = 288.15
    private fun stdTemp(kft: Double) = T0 - 1.9812 * kft
    private fun pressure(kft: Double) = Math.pow(1 - 6.8756e-3 * kft, 5.2559)
    private fun density(kft: Double) = Math.pow(1 - 6.8756e-3 * kft, 4.2559)

    /**
     * How far the disc is turned for a pressure altitude and an air temperature in the right-hand window:
     * the turn is the true airspeed over the calibrated one, and the density altitude shows by itself.
     */
    fun turnForTas(kft: Double, tempC: Double) = 180 * (Math.log10((tempC + 273.15) / T0) - Math.log10(pressure(kft)))
    /** The same for the left-hand window: true altitude over calibrated altitude. */
    fun turnForAltitude(kft: Double, tempC: Double) = 360 * Math.log10((tempC + 273.15) / stdTemp(kft))
    /** The density altitude under the pointer, in thousands of feet, or null when it is off its scale. */
    fun densityAltitude(turn: Double): Double? {
        val t = near(turn); if (t < -4 || t > 78) return null
        return (1 - Math.pow(10.0, -t / 180 / 4.2559)) / 6.8756e-3
    }

    // Where each window's scales start: on the disc, and on the plate behind it.
    private const val TAS_AT = 84.0
    private const val DEN_AT = 90.0
    private const val ALT_AT = 8.0
    private fun plateTasAlt(kft: Double) = TAS_AT - 180 * Math.log10(pressure(kft))
    private fun discTasTemp(c: Double) = TAS_AT - 180 * Math.log10((c + 273.15) / T0)
    private fun plateDensity(kft: Double) = DEN_AT - 180 * Math.log10(density(kft))
    private fun plateAltTemp(c: Double) = ALT_AT + 360 * Math.log10((c + 273.15) / T0)
    private fun discAltAlt(kft: Double) = ALT_AT + 360 * Math.log10(stdTemp(kft) / T0)

    /** The marks beside the scales: a name and its value. The same pair on both scales converts between them. */
    private const val USG = 128.0
    /** Names that stand too close to their neighbour are written a little to the side of their arrow, in degrees. */
    private val ASIDE = mapOf("STAT" to -4.6, "FUEL LB" to 4.6, "KM" to -1.5, "U.S. GAL" to 3.6)
    private val OUTER = listOf("NAUT" to 66.0, "STAT" to 76.0, "KM" to 122.2, "U.S. GAL" to USG, "IMP GAL" to USG * 0.83267, "LITERS" to USG * 3.78541,
        "FUEL LB" to USG * 6, "OIL LB" to USG * 7.5, "FT" to 144.0, "LB" to 360.0)
    private val INNER = listOf("STAT" to 76.0, "KM" to 122.2, "U.S. GAL" to USG, "IMP GAL" to USG * 0.83267, "LITERS" to USG * 3.78541,
        "SEC" to 36.0, "METERS" to 144.0 * 0.3048, "KG" to 360.0 * 0.45359)

    private val step = listOf(Triple(10.0, 15.0, 0.1), Triple(15.0, 30.0, 0.2), Triple(30.0, 60.0, 0.5), Triple(60.0, 100.0, 1.0))
    private class Tick(val a: Double, val big: Int, val label: String?)
    private val TICKS: List<Tick> = ArrayList<Tick>().apply {
        for ((from, to, s) in step) for (k in 0 until Math.round((to - from) / s).toInt()) {
            val v = from + k * s
            fun whole(q: Double) = Math.abs(v / q - Math.round(v / q)) < 1e-6
            val named = if (v < 25) whole(1.0) else if (v < 60) whole(5.0) else whole(10.0)
            val mid = if (v < 15) whole(0.5) else if (v < 30) whole(1.0) else if (v < 60) whole(1.0) else whole(5.0)
            add(Tick(angle(v), if (named) 2 else if (mid) 1 else 0, if (named) "${Math.round(v)}" else null))
        }
    }
    private val HOURS: List<Tick> = ArrayList<Tick>().apply {
        var m = 65
        while (m < 600) {
            val named = if (m < 120) m % 10 == 0 else if (m < 300) m % 30 == 0 else m % 60 == 0
            add(Tick(angle(m.toDouble()), if (named) 2 else 0, if (named) "%d:%02d".format(java.util.Locale.US, m / 60, m % 60) else null))
            m += if (m < 120) 5 else 10
        }
    }

    // The rings, as parts of the plate's radius.
    const val SEAM = 0.80f
    const val HUB = 0.565f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ln = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tx = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val box = RectF()

    private fun ray(c: Canvas, cx: Float, cy: Float, a: Double, r0: Float, r1: Float) {
        val s = Math.sin(Math.toRadians(a)).toFloat(); val k = Math.cos(Math.toRadians(a)).toFloat()
        c.drawLine(cx + r0 * s, cy - r0 * k, cx + r1 * s, cy - r1 * k, ln)
    }

    /** Words set round the circle at radius [r], upright to one looking out from the middle. */
    private fun word(c: Canvas, cx: Float, cy: Float, a: Double, r: Float, t: String) {
        c.save(); c.translate(cx, cy); c.rotate(a.toFloat()); c.drawText(t, 0f, -r + tx.textSize * 0.36f, tx); c.restore()
    }

    /** The same, letter by letter along the curve: for longer words. */
    private fun curved(c: Canvas, cx: Float, cy: Float, a: Double, r: Float, t: String) {
        val gap = tx.textSize * 0.06f
        val whole = t.sumOf { (tx.measureText(it.toString()) + gap).toDouble() }
        var at = a - Math.toDegrees(whole / 2 / r)
        for (ch in t) {
            val w = tx.measureText(ch.toString()) + gap; val half = Math.toDegrees(w / 2.0 / r)
            word(c, cx, cy, at + half, r, ch.toString()); at += 2 * half
        }
    }

    private fun arrow(c: Canvas, cx: Float, cy: Float, a: Double, tip: Float, back: Float, half: Float) {
        c.save(); c.translate(cx, cy); c.rotate(a.toFloat())
        c.drawPath(Path().apply { moveTo(0f, -tip); lineTo(-half, -back); lineTo(half, -back); close() }, fill)
        c.restore()
    }

    /** An opening in the disc, from [a0] to [a1] on the disc, with the plate behind it. */
    private fun opening(c: Canvas, cx: Float, cy: Float, a0: Double, a1: Double, r0: Float, r1: Float, turn: Double, col: (Int) -> Int) {
        val m = (r0 + r1) / 2
        box.set(cx - m, cy - m, cx + m, cy + m)
        ln.color = col(0x15181D); ln.strokeWidth = r1 - r0; ln.strokeCap = Paint.Cap.BUTT
        c.drawArc(box, (a0 + turn - 90).toFloat(), (a1 - a0).toFloat(), false, ln)
    }

    /**
     * The whole face. [turn] is how far the disc is turned clockwise; [line] the angle of the red line on the
     * plate, or null; [see] how solid it all is, 0 to 255.
     */
    fun draw(c: Canvas, cx: Float, cy: Float, r: Float, turn: Double, line: Double?, see: Int = 255) {
        fun col(rgb: Int) = (see shl 24) or (rgb and 0xFFFFFF)
        val u = r / 100f
        val white = 0xF7F8FA; val black = 0x15181D; val red = 0xD92D3A
        tx.isFakeBoldText = false; ln.strokeCap = Paint.Cap.BUTT

        // The plate and its scale.
        fill.style = Paint.Style.FILL; fill.color = col(black); c.drawCircle(cx, cy, r, fill)
        val seam = r * SEAM
        ln.color = col(white); tx.color = col(white)
        for (t in TICKS) {
            ln.strokeWidth = (if (t.big == 2) 0.55f else if (t.big == 1) 0.45f else 0.3f) * u
            ray(c, cx, cy, t.a, seam, seam + (if (t.big == 2) 6f else if (t.big == 1) 4.6f else 3.2f) * u)
        }
        tx.textSize = 5.6f * u; tx.isFakeBoldText = true
        for (t in TICKS) if (t.label != null && t.label != "10") word(c, cx, cy, t.a, r * 0.893f, t.label)
        // The ten, where answers are read, stands in a white box.
        fill.color = col(white); c.drawRoundRect(cx - 5f * u, cy - 93.2f * u, cx + 5f * u, cy - 86.2f * u, u, u, fill)
        tx.color = col(black); word(c, cx, cy, 0.0, r * 0.897f, "10")
        fill.color = col(0xFFD166); tx.color = col(0xFFD166); tx.textSize = 3.1f * u
        for ((n, v) in OUTER) { arrow(c, cx, cy, angle(v), seam + 0.6f * u, seam + 5.4f * u, 1f * u); curved(c, cx, cy, angle(v) + (ASIDE[n] ?: 0.0), r * 0.955f, n) }

        // The disc.
        fill.color = col(white); c.drawCircle(cx, cy, seam, fill)
        ln.color = col(black); ln.strokeWidth = 0.4f * u; c.drawCircle(cx, cy, seam, ln)
        tx.color = col(black); tx.textSize = 5.3f * u
        for (t in TICKS) {
            ln.strokeWidth = (if (t.big == 2) 0.55f else if (t.big == 1) 0.45f else 0.3f) * u
            ray(c, cx, cy, t.a + turn, seam, seam - (if (t.big == 2) 5.6f else if (t.big == 1) 4.4f else 3f) * u)
            if (t.label != null && t.label != "10" && t.label != "60") word(c, cx, cy, t.a + turn, r * 0.713f, t.label)
        }
        fill.color = col(black); val ten = turn
        c.save(); c.translate(cx, cy); c.rotate(ten.toFloat()); c.drawRoundRect(-4.6f * u, -74.4f * u, 4.6f * u, -68f * u, u, u, fill); c.restore()
        tx.color = col(white); word(c, cx, cy, ten, r * 0.713f, "10")
        tx.isFakeBoldText = false; fill.color = col(0x1565C0); tx.color = col(0x1565C0); tx.textSize = 2.9f * u
        for ((n, v) in INNER) { arrow(c, cx, cy, angle(v) + turn, seam - 0.6f * u, seam - 5f * u, 0.9f * u); curved(c, cx, cy, angle(v) + turn + (if (n == "STAT") 0.0 else ASIDE[n] ?: 0.0), r * 0.668f, n) }
        // The hours, under the minutes.
        ln.color = col(black); ln.strokeWidth = 0.35f * u
        c.drawCircle(cx, cy, r * 0.648f, ln); c.drawCircle(cx, cy, r * HUB, ln)
        tx.color = col(black); tx.textSize = 3.9f * u; tx.isFakeBoldText = true
        for (t in HOURS) {
            ln.strokeWidth = 0.35f * u; ray(c, cx, cy, t.a + turn, r * 0.648f, r * (if (t.big == 2) 0.622f else 0.632f))
            if (t.label != null) word(c, cx, cy, t.a + turn, r * 0.596f, t.label)
        }
        // The speed index: the big arrow at 60 minutes.
        fill.color = col(red); val idx = angle(60.0) + turn
        arrow(c, cx, cy, idx, seam - 0.2f * u, r * 0.585f, 3.6f * u)
        tx.color = col(0xFFFFFF); tx.textSize = 3.4f * u; word(c, cx, cy, idx, r * 0.615f, "60")

        // True airspeed: air temperature on the disc over pressure altitude in the opening, and density altitude below it.
        val o0 = r * 0.445f; val o1 = r * 0.5f
        opening(c, cx, cy, discTasTemp(50.0) - 2, discTasTemp(-50.0) + 2, o0, o1, turn, ::col)
        ln.color = col(white); tx.color = col(white); tx.textSize = 3.3f * u
        for (k in 0..30) plateTasAlt(k.toDouble()).let { a ->
            if (near(a - turn - discTasTemp(50.0)) >= -1.6 && near(a - turn - discTasTemp(-50.0)) <= 1.6) {
                ln.strokeWidth = 0.35f * u; ray(c, cx, cy, a, o1, o1 - (if (k % 5 == 0) 2f else 1.3f) * u)
                if (k % 5 == 0) word(c, cx, cy, a, r * 0.461f, "$k")
            }
        }
        ln.color = col(black); tx.color = col(black); tx.textSize = 2.9f * u
        for (t in -50..50 step 10) { ln.strokeWidth = 0.35f * u; ray(c, cx, cy, discTasTemp(t.toDouble()) + turn, o1, o1 + (if (t % 50 == 0) 2.2f else 1.5f) * u)
            if (t % 50 == 0) word(c, cx, cy, discTasTemp(t.toDouble()) + turn, r * 0.54f, if (t > 0) "+$t" else "$t") }
        tx.isFakeBoldText = false; tx.textSize = 2.5f * u
        curved(c, cx, cy, TAS_AT + turn - 23, r * 0.515f, "AIR TEMP °C ▸"); curved(c, cx, cy, TAS_AT + turn - 25, r * 0.462f, "PRESS ALT ×1000 ▸")
        val e0 = r * 0.335f; val e1 = r * 0.385f
        opening(c, cx, cy, DEN_AT - 17, DEN_AT + 17, e0, e1, turn, ::col)
        ln.color = col(white); tx.color = col(white); tx.isFakeBoldText = true; tx.textSize = 3.1f * u
        for (k in -2..30) plateDensity(k.toDouble()).let { a ->
            if (Math.abs(near(a - turn - DEN_AT)) <= 15.5) { ln.strokeWidth = 0.3f * u; ray(c, cx, cy, a, e1, e1 - (if (k % 5 == 0) 1.8f else 1.1f) * u); if (k % 5 == 0) word(c, cx, cy, a, r * 0.351f, "$k") }
        }
        fill.color = col(red); arrow(c, cx, cy, DEN_AT + turn, e1 - 0.4f * u, e1 + 3f * u, 1.2f * u)
        tx.isFakeBoldText = false; tx.color = col(black); tx.textSize = 2.5f * u; curved(c, cx, cy, DEN_AT + turn, r * 0.305f, "DENSITY ALT ×1000")

        // True altitude: pressure altitude on the disc over air temperature in the opening.
        val p1 = discAltAlt(0.0); val p0 = discAltAlt(30.0)
        opening(c, cx, cy, p0 - 2, p1 + 2, o0, o1, turn, ::col)
        ln.color = col(white); tx.color = col(white); tx.isFakeBoldText = true; tx.textSize = 2.6f * u
        for (t in -50..50 step 5) plateAltTemp(t.toDouble()).let { a ->
            if (near(a - turn - p0) >= -1.6 && near(a - turn - p1) <= 1.6) { ln.strokeWidth = 0.35f * u; ray(c, cx, cy, a, o0, o0 + (if (t % 10 == 0) 1.8f else 1.2f) * u); if (t % 10 == 0) word(c, cx, cy, a, r * 0.481f, "$t") }
        }
        ln.color = col(black); tx.color = col(black); tx.textSize = 2.9f * u
        for (k in 0..30) { val a = discAltAlt(k.toDouble()) + turn; ln.strokeWidth = 0.3f * u; ray(c, cx, cy, a, o0, o0 - (if (k % 10 == 0) 2f else if (k % 5 == 0) 1.7f else 1.1f) * u); if (k % 10 == 0) word(c, cx, cy, a, r * 0.408f, "$k") }
        tx.isFakeBoldText = false; tx.textSize = 2.5f * u
        curved(c, cx, cy, (p0 + p1) / 2 + turn, r * 0.522f, "TRUE ALTITUDE · AIR TEMP °C"); curved(c, cx, cy, (p0 + p1) / 2 + turn, r * 0.372f, "PRESS ALT ×1000")

        // How it is worked, on the disc's lower half.
        c.save(); c.translate(cx, cy); c.rotate(turn.toFloat())
        val how = listOf("TIME · SPEED · DISTANCE" to 1, "speed over the red arrow" to 0, "distance over minutes" to 0,
            "FUEL" to 1, "gal per hour over the red arrow" to 0, "gallons over minutes" to 0,
            "TAS" to 1, "true over calibrated airspeed" to 0)
        var y = 13f * u
        for ((t, head) in how) {
            tx.isFakeBoldText = head == 1; tx.textSize = (if (head == 1) 2.9f else 3f) * u; tx.color = col(if (head == 1) 0x1565C0 else black)
            if (head == 1) y += 1.3f * u
            c.drawText(t, 0f, y, tx); y += 4.2f * u
        }
        c.restore(); tx.isFakeBoldText = false
        // The rivet.
        fill.color = col(0xB8BEC8); c.drawCircle(cx, cy, 2.6f * u, fill); ln.color = col(black); ln.strokeWidth = 0.4f * u; c.drawCircle(cx, cy, 2.6f * u, ln)

        if (line != null) { ln.color = 0xFFFF1744.toInt(); ln.strokeWidth = maxOf(0.5f * u, 1f); ray(c, cx, cy, line, r * 0.57f, r * 0.985f) }
    }
}
