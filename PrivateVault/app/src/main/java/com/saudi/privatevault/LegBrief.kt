package com.saudi.privatevault

import android.content.Context

/**
 * What a pilot checks about one leg before flying it, the way a planning briefing lays it out:
 * the lowest safe altitude over the ground and the obstacles near the line, the airspace the line
 * crosses (and whether the planned altitude is inside it), and a beacon to fix position by.
 * For planning only: the chart is the reference.
 */
object LegBrief {

    class Crossed(val area: Airspace.Area, val inBand: Boolean)

    class Brief(
        val msa: Int?, val terrainMsa: Int?, val obstacles: List<Obstacles.Along>,
        val crossed: List<Crossed>, val vor: String?,
    )

    /** Half the width of the corridor checked for obstacles, in nm. */
    const val CORRIDOR_NM = 5.0

    /** Slow (files and the network): run on a background thread. */
    fun build(ctx: Context, a: FlightPlan.Waypoint, b: FlightPlan.Waypoint, altFt: Int): Brief {
        if (Airspace.areas.isEmpty()) try { Airspace.load(ctx) } catch (e: Throwable) { }
        val legPts = listOf(a, b)
        val obs = try { Obstacles.alongRoute(ctx, legPts, CORRIDOR_NM) } catch (e: Exception) { emptyList() }
        val top = obs.sortedByDescending { it.obstacle.topFt }.take(3)
        val mora = try { Navlog.mora(a.lat, a.lon, b.lat, b.lon) } catch (e: Exception) { null }
        // The mora is the ground plus its margin; a taller obstacle in the corridor raises it.
        val margin = { ft: Int -> if (ft > 5000) 2000 else 1000 }
        val obsMsa = top.firstOrNull()?.obstacle?.topFt?.let { t -> (Math.ceil((t + margin(t)) / 100.0) * 100).toInt() }
        val msa = listOfNotNull(mora, obsMsa).maxOrNull()
        return Brief(msa, mora, top, crossed(a, b, altFt), vorFix(ctx, b.lat, b.lon))
    }

    /** Every airspace the line passes through, in the order it is met. */
    fun crossed(a: FlightPlan.Waypoint, b: FlightPlan.Waypoint, altFt: Int): List<Crossed> {
        val d = Nav.distanceNm(a.lat, a.lon, b.lat, b.lon)
        val steps = (d / 0.5).toInt().coerceIn(2, 600)
        val seen = LinkedHashMap<Airspace.Area, Boolean>()
        val all = Airspace.areas
        for (k in 0..steps) {
            val f = k.toDouble() / steps
            val lat = a.lat + (b.lat - a.lat) * f
            val lon = a.lon + (b.lon - a.lon) * f
            for (ar in all) if (ar !in seen && ar.contains(lat, lon)) seen[ar] = ar.spans(altFt.toDouble())
        }
        return seen.map { Crossed(it.key, it.value) }
    }

    /**
     * The nearest VOR to a point, as a fix off it: ident, frequency, the radial the point is on
     * and how far out, and the course to fly to the beacon from there.
     */
    fun vorFix(ctx: Context, lat: Double, lon: Double, maxNm: Double = 45.0): String? =
        vorRef(ctx, lat, lon, maxNm, wait = true)?.let { r ->
            val freq = if (r.vor.freq > 0) " %.1f".format(java.util.Locale.US, r.vor.freq) else ""
            if (r.distNm < 1.0) "${r.vor.id}$freq · over the station"
            else "${r.vor.id}$freq · R-%03d, %.0f nm · TO %03d°".format(r.radial, r.distNm, r.toCourse)
        }

    class VorRef(val vor: Navaids.Navaid, val radial: Int, val distNm: Double, val toCourse: Int)

    /** The nearest VOR to a point and the point's radial off it; [wait] only off the main thread. */
    fun vorRef(ctx: Context, lat: Double, lon: Double, maxNm: Double = 45.0, wait: Boolean = false): VorRef? {
        Navaids.init(ctx)
        val pad = 0.8
        var list = Navaids.inView(lat - pad, lon - pad * 1.3, lat + pad, lon + pad * 1.3)
        // The squares not yet on the phone come in the background; wait a moment for them.
        var tries = 0
        while (wait && list.none { it.isVor } && tries < 8) {
            try { Thread.sleep(500) } catch (e: InterruptedException) { break }
            list = Navaids.inView(lat - pad, lon - pad * 1.3, lat + pad, lon + pad * 1.3)
            tries++
        }
        val v = list.filter { it.isVor }
            .minByOrNull { Nav.distanceNm(it.lat, it.lon, lat, lon) } ?: return null
        val dist = Nav.distanceNm(v.lat, v.lon, lat, lon)
        if (dist > maxNm) return null
        // A VOR's radials are laid out on its own variation.
        val vVar = if (v.magVar != 0.0) v.magVar else Nav.variation(v.lat, v.lon)
        val radial = (Nav.bearingTrue(v.lat, v.lon, lat, lon) - vVar + 360) % 360
        val toCourse = (radial + 180) % 360
        return VorRef(v, Math.round(radial).toInt() % 360, dist, Math.round(toCourse).toInt() % 360)
    }

    /** How the airspace's kind reads on a briefing. */
    fun kindName(kind: String) = when (kind) {
        "B", "C", "D", "E" -> "Class $kind"
        else -> Airspace.spoken(kind).replace("M O A", "MOA")
    }
}
