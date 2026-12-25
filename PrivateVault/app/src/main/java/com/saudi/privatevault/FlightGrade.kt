package com.saudi.privatevault

import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * A flown maneuver held against the Private Pilot ACS (FAA-S-ACS-6C), from the recorded GPS track alone.
 * GPS knows the ground: altitude, the track over it and the speed over it. It does not know airspeed or bank,
 * so airspeed is never judged and bank is only worked out from the speed and the rate of turn, and said to be so.
 */
object FlightGrade {
    enum class Kind(val title: String, val acs: String, val book: Int, val man: String?) {
        STEEP("Steep turn", "PA.V.A", 24, "steep"),
        POINT("Turn around a point", "PA.V.B", 27, "tap"),
        STURN("S-turns", "PA.V.B", 26, "sturns"),
        RECT("Rectangular course", "PA.V.B", 25, "rect"),
        LEVEL("Straight and level (cruise)", "PA.VI.A", 6, null),
    }

    /** One thing measured. [ok] null: told, but not judged. */
    class Line(val what: String, val got: String, val limit: String, val ok: Boolean?)
    class Item(val kind: Kind, val from: Int, val to: Int, val lines: List<Line>, val entryAlt: Double, val band: Double) {
        val pass get() = lines.none { it.ok == false }
    }

    private const val G = 9.80665
    private const val KT = 0.514444

    /** The track with what can be worked out of it: metres east and north, heading unwound, speed, rate of turn and bank. */
    class Flight(val pts: List<Tracks.Point>) {
        val n = pts.size
        val x = DoubleArray(n); val y = DoubleArray(n); val sec = DoubleArray(n)
        val head = DoubleArray(n); val ms = DoubleArray(n); val rate = DoubleArray(n); val bank = DoubleArray(n)
        /** Climb or descent, feet a minute, smoothed over half a minute: GPS height is not steady. */
        val fpm = DoubleArray(n)

        init {
            val la0 = pts.firstOrNull()?.lat ?: 0.0; val lo0 = pts.firstOrNull()?.lon ?: 0.0
            for (i in 0 until n) { x[i] = (pts[i].lon - lo0) * 111320 * cos(Math.toRadians(la0)); y[i] = (pts[i].lat - la0) * 110574; sec[i] = (pts[i].time - pts[0].time) / 1000.0 }
            val given = pts.count { !it.trk.isNaN() && it.trk != 0.0 } > n / 2
            for (i in 0 until n) {
                val a = maxOf(0, i - 1); val b = minOf(n - 1, i + 1); val dt = (sec[b] - sec[a]).coerceAtLeast(0.1)
                val raw = if (given) pts[i].trk else Math.toDegrees(atan2(x[b] - x[a], y[b] - y[a]))
                head[i] = if (i == 0) raw else head[i - 1] + turn(head[i - 1], raw)
                ms[i] = if (!pts[i].gs.isNaN() && pts[i].gs > 0) pts[i].gs * KT else hypot(x[b] - x[a], y[b] - y[a]) / dt
            }
            for (i in 0 until n) {
                val a = maxOf(0, i - 2); val b = minOf(n - 1, i + 2); val dt = sec[b] - sec[a]
                rate[i] = if (dt <= 0 || dt > 30) 0.0 else (head[b] - head[a]) / dt
                bank[i] = Math.toDegrees(atan2(ms[i] * Math.toRadians(abs(rate[i])), G))
                val lo = back(i, 15.0); val hi = on(i, 15.0)
                if (hi - lo >= 4) { val m = (lo + hi) / 2; val t = (m + 1..hi).map { sec[it] }.average() - (lo..m).map { sec[it] }.average(); if (t > 0) fpm[i] = (alt(m + 1, hi) - alt(lo, m)) / t * 60 }
            }
        }
        fun back(i: Int, s: Double): Int { var k = i; while (k > 0 && sec[i] - sec[k] < s) k--; return k }
        fun on(i: Int, s: Double): Int { var k = i; while (k < n - 1 && sec[k] - sec[i] < s) k++; return k }
        fun alt(a: Int, b: Int) = (a..b).map { pts[it].altFt }.average()
        fun flying(i: Int) = ms[i] > 35 * KT
    }

    /** From heading [a] to [b], the short way, degrees; right is positive. */
    fun turn(a: Double, b: Double): Double { var d = (b - a) % 360; if (d > 180) d -= 360; if (d < -180) d += 360; return d }

    private class Turn(val a: Int, val b: Int, val deg: Double, val bank: Double)

    private fun turns(f: Flight): List<Turn> {
        val out = ArrayList<Turn>()
        var i = 0
        while (i < f.n) {
            if (abs(f.rate[i]) < 1.2 || !f.flying(i)) { i++; continue }
            val s = Math.signum(f.rate[i]); var b = i; var k = i
            // A moment of level wings, or a gust, does not end a turn.
            while (k < f.n && f.sec[k] - f.sec[b] <= 4.5) { if (Math.signum(f.rate[k]) == s && abs(f.rate[k]) >= 1.2) b = k else if (Math.signum(f.rate[k]) == -s && abs(f.rate[k]) >= 1.2) break; k++ }
            val m = (b - i) / 6
            val deg = f.head[b] - f.head[i]
            if (b - i >= 3 && abs(deg) >= 40) out.add(Turn(i, b, deg, (i + m..b - m).map { f.bank[it] }.average()))
            i = b + 1
        }
        return out
    }

    /** The maneuvers that can be recognised in the track, in the order flown. */
    fun find(pts: List<Tracks.Point>): List<Item> {
        if (pts.size < 20) return emptyList()
        val f = Flight(pts); val t = turns(f); val used = BooleanArray(t.size); val out = ArrayList<Item>()
        for ((i, u) in t.withIndex()) if (abs(u.deg) >= 300) {
            used[i] = true
            out.add(judge(f, u.a, u.b, if (u.bank >= 35) Kind.STEEP else Kind.POINT))
        }
        // S-turns: half circles one way and the other, one straight after the other.
        var i = 0
        while (i < t.size) {
            var j = i
            fun half(k: Int) = !used[k] && abs(t[k].deg) in 130.0..230.0 && t[k].bank < 50
            if (half(i)) while (j + 1 < t.size && half(j + 1) && t[j].deg * t[j + 1].deg < 0 && f.sec[t[j + 1].a] - f.sec[t[j].b] < 14) j++
            if (j > i) { for (k in i..j) used[k] = true; out.add(judge(f, t[i].a, t[j].b, Kind.STURN)); i = j + 1 } else i++
        }
        // Four square corners the same way, at one height: a rectangular course. One that climbs or descends is a lap of the pattern, not judged.
        i = 0
        while (i + 3 < t.size) {
            val c = (i..i + 3)
            val square = c.all { !used[it] && abs(t[it].deg) in 60.0..120.0 && t[it].deg * t[i].deg > 0 } && (i until i + 3).all { f.sec[t[it + 1].a] - f.sec[t[it].b] in 5.0..180.0 }
            if (square && (t[i].a..t[i + 3].b).let { r -> r.maxOf { pts[it].altFt } - r.minOf { pts[it].altFt } } <= 400) { c.forEach { used[it] = true }; out.add(judge(f, t[i].a, t[i + 3].b, Kind.RECT)); i += 4 } else i++
        }
        // The longest stretches flown straight, at about one height.
        val runs = ArrayList<IntRange>(); var a = -1
        for (k in 0..f.n) {
            val straight = k < f.n && f.ms[k] > 50 * KT && abs(f.rate[k]) < 0.9 && abs(f.fpm[k]) < 250 && (k == 0 || f.sec[k] - f.sec[k - 1] < 20)
            if (straight && a < 0) a = k
            if (!straight && a >= 0) { if (f.sec[k - 1] - f.sec[a] >= 90) runs.add(a..k - 1); a = -1 }
        }
        for (r in runs.sortedByDescending { f.sec[it.last] - f.sec[it.first] }) {
            if (out.count { it.kind == Kind.LEVEL } >= 3) break
            val lo = f.on(r.first, 15.0); val hi = f.back(r.last, 15.0)
            if (hi - lo < 10) continue
            out.add(judge(f, lo, hi, Kind.LEVEL))
        }
        return out.sortedBy { it.from }
    }

    private fun ft(v: Double) = String.format(Locale.US, "%,d ft", Math.round(v))
    private fun signed(v: Double) = (if (v >= 0) "+" else "−") + String.format(Locale.US, "%,d", Math.round(abs(v)))

    fun judge(pts: List<Tracks.Point>, from: Int, to: Int, kind: Kind) = judge(Flight(pts), from.coerceIn(0, pts.size - 1), to.coerceIn(0, pts.size - 1), kind)

    fun judge(f: Flight, from: Int, to: Int, kind: Kind): Item {
        val lines = ArrayList<Line>()
        val entry = if (kind == Kind.LEVEL) f.alt(from, to) else f.alt(f.back(from, 8.0), from)
        val band = if (kind == Kind.LEVEL) 200.0 else 100.0
        // The turn is over a little after its last measured degree.
        val end = if (kind == Kind.LEVEL) to else f.on(to, 4.0)
        val hi = (from..end).maxOf { f.pts[it].altFt } - entry; val lo = (from..end).minOf { f.pts[it].altFt } - entry
        lines.add(Line("Altitude", "${signed(hi)} / ${signed(lo)} ft from ${ft(entry)}", "±${band.toInt()} ft", maxOf(hi, -lo) <= band + 0.5))
        val span = (from..to)
        val m = (to - from) / 6
        val bank = (from + m..to - m).map { f.bank[it] }
        val gs = span.map { f.ms[it] / KT }
        when (kind) {
            Kind.STEEP -> {
                // Rolled straight from one turn into the other: the heading at the change falls between two fixes, so it is told, not judged.
                val way = Math.signum(f.head[to] - f.head[from])
                fun other(k: Int) = f.flying(k) && Math.signum(f.rate[k]) == -way && abs(f.rate[k]) >= 1.2
                val before = (f.back(from, 7.0) until from).any { other(it) }; val after = (to + 1..f.on(to, 7.0)).any { other(it) }
                val h0 = if (before) peak(f, from, -way) else f.head[f.back(from, 6.0)]
                val total = (if (after) peak(f, to, way) else f.head[end]) - h0
                val rounds = Math.max(1, Math.round(abs(total) / 360).toInt()); val off = abs(total) - 360 * rounds
                lines.add(Line("Rollout heading", (if (before || after) "≈ " else "") + "${abs(Math.round(off))}° ${if (off >= 0.5) "late" else if (off <= -0.5) "early" else ""}".trim(), "±10°", if (before || after) null else abs(off) <= 10.5))
                lines.add(Line("Bank (worked out)", "≈ ${Math.round(bank.average())}°", "45° ±5°", null))
            }
            Kind.POINT, Kind.STURN -> {
                val rolled = if (kind == Kind.POINT) bank else turns(f).filter { it.a >= from && it.b <= to }.flatMap { t -> val q = (t.b - t.a) / 5; (t.a + q..t.b - q).map { f.bank[it] } }.ifEmpty { bank }
                lines.add(Line("Bank (worked out)", "≈ ${Math.round(rolled.minOrNull() ?: 0.0)}–${Math.round(rolled.maxOrNull() ?: 0.0)}°", "Steeper downwind", null))
                if (kind == Kind.POINT) circle(f, from, to)?.let { c ->
                    val r = span.map { hypot(f.x[it] - c[0], f.y[it] - c[1]) * 3.28084 }
                    lines.add(Line("Distance from the point", "${ft(r.minOrNull()!!)} – ${ft(r.maxOrNull()!!)}", "Constant", null))
                } else {
                    val parts = turns(f).filter { it.a >= from && it.b <= to }
                    val r = parts.map { abs(it.deg).let { d -> path(f, it.a, it.b) / Math.toRadians(d) } * 3.28084 }
                    if (r.isNotEmpty()) lines.add(Line("Radius of each half", r.joinToString(" · ") { ft(it) }, "The same", null))
                }
            }
            Kind.RECT -> lines.add(Line("Corners (worked out)", "bank up to ≈ ${Math.round(bank.maxOrNull() ?: 0.0)}°", "Even distance", null))
            Kind.LEVEL -> {
                val h = span.map { f.head[it] }.average(); val off = span.maxOf { abs(f.head[it] - h) }
                lines.add(Line("Track", "±${Math.round(off)}° about ${String.format(Locale.US, "%03d", ((Math.round(h) % 360 + 360) % 360).let { if (it == 0L) 360L else it })}°", "±15°", off <= 15.5))
            }
        }
        lines.add(Line("Groundspeed", "${Math.round(gs.minOrNull()!!)}–${Math.round(gs.maxOrNull()!!)} kt", "Airspeed ±10 kt: not known to GPS", null))
        return Item(kind, from, to, lines, entry, band)
    }

    private fun path(f: Flight, a: Int, b: Int) = (a + 1..b).sumOf { hypot(f.x[it] - f.x[it - 1], f.y[it] - f.y[it - 1]) }

    /** The furthest heading about fix [i] where one turn becomes the other ([way] 1 to the right): where the two straight lines of heading meet. */
    private fun peak(f: Flight, i: Int, way: Double): Double {
        var k = i
        for (j in f.back(i, 6.0)..f.on(i, 6.0)) if (f.head[j] * way > f.head[k] * way) k = j
        val a = k - 1; val b = k + 1
        if (a < 1 || b > f.n - 2) return f.head[k]
        val r1 = (f.head[a] - f.head[a - 1]) / (f.sec[a] - f.sec[a - 1]).coerceAtLeast(0.1); val r2 = (f.head[b + 1] - f.head[b]) / (f.sec[b + 1] - f.sec[b]).coerceAtLeast(0.1)
        if (r1 * way <= 0 || r2 * way >= 0) return f.head[k]
        val t = (f.head[b] - f.head[a] + r1 * f.sec[a] - r2 * f.sec[b]) / (r1 - r2)
        val h = f.head[a] + r1 * (t - f.sec[a])
        return if (abs(h - f.head[k]) < 25) h else f.head[k]
    }

    /** The middle of the circle that fits the points best. */
    private fun circle(f: Flight, a: Int, b: Int): DoubleArray? {
        val n = b - a + 1; val mx = (a..b).sumOf { f.x[it] } / n; val my = (a..b).sumOf { f.y[it] } / n
        var uu = 0.0; var vv = 0.0; var uv = 0.0; var p = 0.0; var q = 0.0
        for (i in a..b) { val u = f.x[i] - mx; val v = f.y[i] - my; val s = u * u + v * v; uu += u * u; vv += v * v; uv += u * v; p += u * s; q += v * s }
        val det = uu * vv - uv * uv
        if (abs(det) < 1e-6) return null
        val cx = (p * vv - q * uv) / (2 * det); val cy = (q * uu - p * uv) / (2 * det)
        return doubleArrayOf(cx + mx, cy + my, sqrt(cx * cx + cy * cy + (uu + vv) / n))
    }

    /** What to do about it, in words, from what was out. */
    fun advice(it: Item): String {
        val alt = it.lines.first { l -> l.what == "Altitude" }
        val bad = it.lines.filter { l -> l.ok == false }.map { l -> l.what }
        if (bad.isEmpty()) return "Inside every limit GPS can see. Airspeed and coordination are for you and your instructor to judge."
        val out = ArrayList<String>()
        if ("Altitude" in bad) out.add("Altitude left the ${alt.limit} band. " + when (it.kind) {
            Kind.STEEP -> "Add the back pressure as the bank passes 30°, and fix a sinking nose by taking off a little bank first."
            Kind.LEVEL -> "Trim, then make small corrections early, before the error grows."
            else -> "Glance at the altimeter in every quarter of the turn, not only at the reference on the ground." })
        if ("Rollout heading" in bad) out.add("Begin the rollout about half the bank before the entry heading.")
        if ("Track" in bad) out.add("Hold the heading with a reference far ahead, and check it against the heading indicator.")
        return out.joinToString(" ")
    }
}
