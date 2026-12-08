package com.saudi.privatevault

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay

/**
 * A VFR flight plan: the route, how the aircraft flies it (altitude, true
 * airspeed, fuel burn) and the wind at altitude; from these the nav log,
 * leg by leg, the way a student fills it by hand.
 */
class FlightPlan {

    class Waypoint(val id: String, val lat: Double, val lon: Double)

    class Leg(
        val from: Waypoint, val to: Waypoint, val tc: Double, val dist: Double, val wca: Double,
        val th: Double, val mh: Double, val gs: Double, val minutes: Double, val fuel: Double,
    )

    val points = ArrayList<Waypoint>()
    var altitude = 5500
    var tas = 100
    var gph = 5.0
    var windDir = 0
    var windKt = 0
    var fuelOnBoard = 24.0
    /** Going straight to one point from wherever the aircraft is. */
    var direct: Waypoint? = null
    /** The waypoint being flown to, along the route. */
    var active = 1

    /** The forecast wind of each leg (from, kt, temperature °C), by leg number; the single wind is used where none. */
    val legWinds = HashMap<Int, Triple<Int, Int, Int?>>()
    /** Off the blocks, as minutes since midnight: the clock times in the log run from it. Null for times from now. */
    var etdMin: Int? = null
    /** The fuel the tanks must still hold on landing (VFR day: 30 minutes, night: 45; 91.151). */
    var reserveMin = 30
    /** Airfields to divert to. */
    val alternates = ArrayList<Waypoint>()

    /** The alternate that is farthest away at the worst point of the route: the nearest one from each point, the largest of those. */
    class AltReserve(val nm: Double, val minutes: Double, val worstFrom: String, val to: String, val detail: List<String>)

    fun alternateReserve(tasKt: Double): AltReserve? {
        if (alternates.isEmpty() || points.isEmpty() || tasKt <= 0) return null
        val detail = ArrayList<String>()
        var worst: Triple<Double, String, String>? = null
        for (p in points) {
            val near = alternates.minByOrNull { Nav.distanceNm(p.lat, p.lon, it.lat, it.lon) } ?: continue
            val d = Nav.distanceNm(p.lat, p.lon, near.lat, near.lon)
            detail.add("%s → %s  %.0f nm".format(p.id, near.id, d))
            if (worst == null || d > worst.first) worst = Triple(d, p.id, near.id)
        }
        val w = worst ?: return null
        return AltReserve(w.first, w.first * 60.0 / tasKt, w.second, w.third, detail)
    }

    /** One line of the navigation log: a leg with everything that is true of it by its end. */
    class Row(
        val index: Int, val leg: Leg, val windDir: Int, val windKt: Int, val tempC: Int?,
        val cumDist: Double, val cumMin: Double, val cumFuel: Double, val fuelLeft: Double,
    )

    /** What the whole flight comes to, and whether it is legal and within the fuel. */
    class Summary(
        val dist: Double, val minutes: Double, val fuel: Double, val fuelLeft: Double,
        val reserveGal: Double, val reserveKept: Boolean, val enduranceMin: Double, val farthestNm: Double,
    )

    fun rows(): List<Row> {
        val out = ArrayList<Row>()
        var d = 0.0; var m = 0.0; var fu = 0.0
        for ((i, l) in legs().withIndex()) {
            d += l.dist; m += l.minutes; fu += l.fuel
            val w = legWinds[i]
            out.add(Row(i, l, w?.first ?: windDir, w?.second ?: windKt, w?.third, d, m, fu, fuelOnBoard - fu))
        }
        return out
    }

    fun summary(): Summary {
        val r = rows()
        val dist = r.lastOrNull()?.cumDist ?: 0.0
        val min = r.lastOrNull()?.cumMin ?: 0.0
        val fuel = r.lastOrNull()?.cumFuel ?: 0.0
        val left = fuelOnBoard - fuel
        val reserve = gph * reserveMin / 60.0
        return Summary(dist, min, fuel, left, reserve, left >= reserve - 1e-9,
            if (gph > 0) fuelOnBoard / gph * 60 else 0.0, farthestNm())
    }

    /** The clock time a given number of minutes into the flight, from the planned departure (or from now). */
    fun clock(minutesIn: Double): String {
        val base = etdMin?.let { it * 60000L + startOfToday() } ?: System.currentTimeMillis()
        return java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(base + (minutesIn * 60000).toLong()))
    }

    private fun startOfToday(): Long {
        val c = java.util.Calendar.getInstance()
        c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0)
        c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    /** What the log has to say beyond the numbers: the fuel, the reserve, the cross-country rule, the wind. */
    fun notes(): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>()
        if (points.size < 2) return out
        val s = summary()
        out.add("Fuel on board %.1f gal · burn %.1f · on landing %.1f gal (%s left to fly)"
            .format(fuelOnBoard, s.fuel, s.fuelLeft, hm(if (gph > 0) s.fuelLeft / gph * 60 else 0.0)) to s.reserveKept)
        out.add((if (s.reserveKept) "VFR %d min reserve kept (%.1f gal, 91.151)".format(reserveMin, s.reserveGal)
            else "BELOW the %d min VFR reserve (%.1f gal needed, %.1f left) — 91.151".format(reserveMin, s.reserveGal, s.fuelLeft)) to s.reserveKept)
        out.add((if (s.farthestNm > 50) "Cross-country: the farthest point is %.0f nm out (61.109 asks more than 50)".format(s.farthestNm)
            else "Not a 61.109 cross-country: the farthest point is %.0f nm out (more than 50 needed)".format(s.farthestNm)) to (s.farthestNm > 50))
        val head = rows().minByOrNull { it.leg.gs }
        if (head != null && head.leg.gs < tas * 0.8) out.add("Slowest leg %s → %s: %d kt over the ground against %d kt of wind"
            .format(head.leg.from.id, head.leg.to.id, Math.round(head.leg.gs).toInt(), head.windKt) to false)
        if (legWinds.isEmpty() && windKt == 0) out.add("No wind in the plan: fetch the winds aloft before you fly it" to false)
        return out
    }

    fun legs(): List<Leg> = (1 until points.size).map { i -> leg(points[i - 1], points[i], i - 1) }

    fun leg(a: Waypoint, b: Waypoint, index: Int = -1): Leg {
        val (windDir, windKt) = legWinds[index]?.let { it.first to it.second } ?: (this.windDir to this.windKt)
        val tc = Nav.bearingTrue(a.lat, a.lon, b.lat, b.lon)
        val dist = Nav.distanceNm(a.lat, a.lon, b.lat, b.lon)
        // The wind triangle: the heading that holds the course, and the speed over the ground.
        val rel = Math.toRadians(windDir - tc)
        val s = (windKt * Math.sin(rel) / tas).coerceIn(-1.0, 1.0)
        val wca = Math.toDegrees(Math.asin(s))
        val gs = (tas * Math.cos(Math.asin(s)) - windKt * Math.cos(rel)).coerceAtLeast(1.0)
        val th = (tc + wca + 360) % 360
        val mh = Nav.magnetic(th, (a.lat + b.lat) / 2, (a.lon + b.lon) / 2)
        val minutes = dist / gs * 60
        return Leg(a, b, tc, dist, wca, th, mh, gs, minutes, minutes / 60 * gph)
    }

    /** The farthest any point of the route lies from the departure, for the cross-country rule (more than 50 nm). */
    fun farthestNm(): Double {
        val a = points.firstOrNull() ?: return 0.0
        return points.maxOfOrNull { Nav.distanceNm(a.lat, a.lon, it.lat, it.lon) } ?: 0.0
    }

    /** Where the aircraft is headed: the direct-to point, or the active waypoint of the route. */
    fun target(): Waypoint? = direct ?: points.getOrNull(active.coerceAtLeast(1)).takeIf { points.size > 1 }

    /** Moves to the next waypoint once the aircraft is close to the one it flies to. */
    fun sequence(lat: Double, lon: Double): Boolean {
        val t = target() ?: return false
        if (Nav.distanceNm(lat, lon, t.lat, t.lon) > 0.6) return false
        if (direct != null) {
            val i = points.indexOfFirst { it.id == t.id && it.lat == t.lat }
            direct = null
            if (i >= 0 && i + 1 < points.size) active = i + 1 else return true
            return true
        }
        if (active + 1 < points.size) {
            active++
            return true
        }
        return false
    }

    /** The log as plain text, for sharing: the same numbers the table shows. */
    fun navLog(): String {
        val sb = StringBuilder()
        sb.append(points.joinToString(" ") { it.id }).append("\n")
        sb.append("ALT %,d ft · TAS %d kt · %.1f gph · fuel %.1f gal%s\n\n".format(altitude, tas, gph, fuelOnBoard,
            etdMin?.let { " · off %02d:%02d".format(it / 60, it % 60) } ?: ""))
        sb.append("%-13s %8s %4s %5s %4s %5s %5s %5s %5s\n".format("LEG", "WIND", "MH", "DIST", "GS", "ETE", "ETA", "FUEL", "REM"))
        for (r in rows()) {
            val l = r.leg
            sb.append("%-13s %8s %4s %5.1f %4d %5s %5s %5.1f %5.1f\n".format(
                "${l.from.id.take(6)}-${l.to.id.take(6)}", "%03d/%d".format(r.windDir, r.windKt), Nav.deg(l.mh),
                l.dist, Math.round(l.gs).toInt(), hm(l.minutes), clock(r.cumMin), l.fuel, r.fuelLeft,
            ))
        }
        val s = summary()
        sb.append("%-13s %8s %4s %5.1f %4s %5s %5s %5.1f %5.1f\n".format("TOTAL", "", "", s.dist, "", hm(s.minutes), clock(s.minutes), s.fuel, s.fuelLeft))
        sb.append("\n")
        for ((n, ok) in notes()) sb.append(if (ok) "✅ " else "• ").append(n).append("\n")
        return sb.toString()
    }

    fun toJson(): JSONObject = JSONObject()
        .put("pts", JSONArray().apply { for (p in points) put(JSONArray().put(p.id).put(p.lat).put(p.lon)) })
        .put("alt", altitude).put("tas", tas).put("gph", gph).put("wd", windDir).put("ws", windKt).put("fob", fuelOnBoard)
        .put("etd", etdMin ?: JSONObject.NULL).put("res", reserveMin)
        // Where the aeroplane is being flown to, and which leg of the route is the live one. Both
        // belong to the plan, not to the map: every page that loads the plan has to see them, or a
        // Direct-To looks like no flight at all to the nav log.
        .put("act", active)
        .put("alts", JSONArray().apply { for (p in alternates) put(JSONArray().put(p.id).put(p.lat).put(p.lon)) })
        .put("dct", direct?.let { JSONArray().put(it.id).put(it.lat).put(it.lon) } ?: JSONObject.NULL)
        .put("lw", JSONObject().apply { for ((k, v) in legWinds) put(k.toString(), JSONArray().put(v.first).put(v.second).put(v.third ?: JSONObject.NULL)) })

    fun save(ctx: Context) = VaultLock.prefs(ctx).edit().putString("flight_plan", toJson().toString()).apply()

    companion object {
        fun hm(minutes: Double): String {
            val m = Math.round(minutes).toInt().coerceAtLeast(0)
            return "%d:%02d".format(m / 60, m % 60)
        }

        fun load(ctx: Context): FlightPlan = FlightPlan().apply {
            val o = try { JSONObject(VaultLock.prefs(ctx).getString("flight_plan", "{}")!!) } catch (e: Exception) { JSONObject() }
            o.optJSONArray("pts")?.let { a ->
                for (i in 0 until a.length()) a.optJSONArray(i)?.let { points.add(Waypoint(it.getString(0), it.getDouble(1), it.getDouble(2))) }
            }
            altitude = o.optInt("alt", 5500)
            tas = o.optInt("tas", VaultLock.prefs(ctx).getFloat("cruise_kt", 100f).toInt())
            gph = o.optDouble("gph", 5.0)
            windDir = o.optInt("wd", 0)
            windKt = o.optInt("ws", 0)
            fuelOnBoard = o.optDouble("fob", 24.0)
            etdMin = if (o.isNull("etd")) null else o.optInt("etd")
            reserveMin = o.optInt("res", 30)
            active = o.optInt("act", 1).coerceAtLeast(1)
            o.optJSONArray("alts")?.let { a ->
                for (i in 0 until a.length()) a.optJSONArray(i)?.let { alternates.add(Waypoint(it.getString(0), it.getDouble(1), it.getDouble(2))) }
            }
            o.optJSONArray("dct")?.let { direct = Waypoint(it.getString(0), it.getDouble(1), it.getDouble(2)) }
            o.optJSONObject("lw")?.let { w ->
                for (k in w.keys()) w.optJSONArray(k)?.let { a -> legWinds[k.toInt()] = Triple(a.optInt(0), a.optInt(1), if (a.isNull(2)) null else a.optInt(2)) }
            }
        }

        /** The navigation log as a printable page: the plan, each leg with its wind, the totals and the fuel. */
        fun html(p: FlightPlan, title: String): String {
            fun e(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
            val rows = StringBuilder()
            for (r in p.rows()) {
                val l = r.leg
                val w = "%03d/%d".format(r.windDir, r.windKt) + (r.tempC?.let { t -> " %+d°".format(t) } ?: "")
                rows.append("<tr><td><b>${e(l.from.id)}</b> → <b>${e(l.to.id)}</b></td><td>${"%,d".format(p.altitude)}</td><td>$w</td>" +
                    "<td>${Nav.deg(l.tc)}</td><td>${"%+d".format(Math.round(l.wca).toInt())}</td><td>${Nav.deg(l.th)}</td><td><b>${Nav.deg(l.mh)}</b></td>" +
                    "<td>${"%.1f".format(l.dist)}</td><td>${"%.1f".format(r.cumDist)}</td><td>${Math.round(l.gs)}</td><td>${hm(l.minutes)}</td>" +
                    "<td>${p.clock(r.cumMin)}</td><td></td><td>${"%.1f".format(l.fuel)}</td><td>${"%.1f".format(r.fuelLeft)}</td></tr>")
            }
            val sum = p.summary()
            val dist = sum.dist; val min = sum.minutes; val fuel = sum.fuel; val left = sum.fuelLeft
            return """<html><head><meta charset="utf-8"><style>
                body{font-family:sans-serif;margin:18px;color:#111} h1{font-size:20px;margin:0} .sub{color:#555;margin:4px 0 14px}
                table{border-collapse:collapse;width:100%;font-size:12px} th,td{border:1px solid #999;padding:5px;text-align:center}
                th{background:#1b2a3a;color:#fff} td:first-child{text-align:left} .tot td{font-weight:bold;background:#eef}
                .box{display:inline-block;border:1px solid #999;padding:6px 10px;margin:10px 8px 0 0;min-width:130px}
            </style></head><body>
            <h1>NAVLOG · ${e(title)}</h1>
            <div class="sub">${e(p.points.joinToString(" ") { it.id })} · ALT ${"%,d".format(p.altitude)} ft · TAS ${p.tas} kt · ${"%.1f".format(p.gph)} gph · fuel on board ${"%.1f".format(p.fuelOnBoard)} gal</div>
            <table><tr><th>Leg</th><th>Alt</th><th>Wind</th><th>TC</th><th>WCA</th><th>TH</th><th>MH</th><th>Dist</th><th>Rem nm</th><th>GS</th><th>ETE</th><th>ETA</th><th>ATA</th><th>Fuel</th><th>Rem gal</th></tr>
            $rows
            <tr class="tot"><td>TOTAL</td><td colspan="6"></td><td>${"%.1f".format(dist)}</td><td></td><td></td><td>${hm(min)}</td><td>${p.clock(min)}</td><td></td><td>${"%.1f".format(fuel)}</td><td>${"%.1f".format(left)}</td></tr></table>
            <div class="box">Fuel after landing<br><b>${"%.1f".format(left)} gal (${hm(left / p.gph * 60)})</b></div>
            <div class="box">VFR reserve ${p.reserveMin} min<br><b>${"%.1f".format(sum.reserveGal)} gal · ${if (sum.reserveKept) "kept ✓" else "NOT kept ⚠"}</b></div>
            <div class="box">ATIS<br><br></div><div class="box">Altimeter<br><br></div><div class="box">Clearance / squawk<br><br></div>
            <p style="color:#777;font-size:10px;margin-top:16px">Winds from the NWS winds-aloft forecast where fetched. For planning; verify with an official briefing.</p>
            </body></html>"""
        }
    }
}

/** The route in magenta, as on a moving map, its waypoints, and the line to a direct-to point. */
class RouteOverlay(map: MapView, private val plan: () -> FlightPlan, private val aircraft: () -> GeoPoint?) : Overlay() {

    private val d = map.resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE040FB.toInt()
        strokeWidth = 5 * d
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    // Legs already flown: green, like the trail; the rest magenta.
    private val past = Paint(line).apply { color = 0xFF2BD96B.toInt(); strokeWidth = 4.5f * d }
    private val outline = Paint(line).apply { color = 0xFFFFFFFF.toInt(); strokeWidth = 8 * d }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFAA00FF.toInt(); style = Paint.Style.STROKE; strokeWidth = 3 * d }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * d; isFakeBoldText = true; color = 0xFF4A148C.toInt() }
    private val halo = Paint(text).apply { style = Paint.Style.STROKE; strokeWidth = 3.5f * d; color = 0xF0FFFFFF.toInt() }
    private val pt = Point()
    private val pt2 = Point()

    override fun draw(c: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val p = plan()
        val pr = mapView.projection
        if (p.points.size > 1) {
            for (i in 1 until p.points.size) {
                val a = p.points[i - 1]; val b = p.points[i]
                pr.toPixels(GeoPoint(a.lat, a.lon), pt)
                pr.toPixels(GeoPoint(b.lat, b.lon), pt2)
                val done = p.direct == null && i < p.active
                val x1 = pt.x.toFloat(); val y1 = pt.y.toFloat(); val x2 = pt2.x.toFloat(); val y2 = pt2.y.toFloat()
                c.drawLine(x1, y1, x2, y2, outline)
                val here = aircraft()
                if (!done && p.direct == null && i == p.active && here != null) {
                    // The active leg: green up to abeam the aircraft, magenta ahead of it.
                    pr.toPixels(here, pt)
                    val dx = x2 - x1; val dy = y2 - y1; val len2 = dx * dx + dy * dy
                    val t = if (len2 > 0) (((pt.x - x1) * dx + (pt.y - y1) * dy) / len2).coerceIn(0f, 1f) else 0f
                    val mx = x1 + dx * t; val my = y1 + dy * t
                    c.drawLine(x1, y1, mx, my, past)
                    c.drawLine(mx, my, x2, y2, line)
                } else c.drawLine(x1, y1, x2, y2, if (done) past else line)
            }
        }
        p.direct?.let { t ->
            val from = aircraft() ?: return@let
            pr.toPixels(from, pt)
            pr.toPixels(GeoPoint(t.lat, t.lon), pt2)
            c.drawLine(pt.x.toFloat(), pt.y.toFloat(), pt2.x.toFloat(), pt2.y.toFloat(), outline)
            c.drawLine(pt.x.toFloat(), pt.y.toFloat(), pt2.x.toFloat(), pt2.y.toFloat(), line)
        }
        val target = p.target()
        val shown = p.points + listOfNotNull(p.direct)
        for (w in shown) {
            pr.toPixels(GeoPoint(w.lat, w.lon), pt)
            c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), 6 * d, dot)
            c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), 6 * d, ring)
            if (w === target) c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), 11 * d, ring)
            c.save()
            c.rotate(-mapView.mapOrientation, pt.x.toFloat(), pt.y.toFloat())
            c.drawText(w.id, pt.x + 10 * d, pt.y - 8 * d, halo)
            c.drawText(w.id, pt.x + 10 * d, pt.y - 8 * d, text)
            c.restore()
        }
    }
}

/** The weight and balance of an aircraft: its empty weight, its loading stations and its CG envelope. */
class Aircraft(
    var name: String,
    var emptyWeight: Double, var emptyArm: Double, var maxWeight: Double,
    val stations: MutableList<Station>,
    /** The envelope as (CG arm, weight) corners, in order around it. */
    var envelope: MutableList<Pair<Double, Double>>,
    var example: Boolean = false,
    /** The mean aerodynamic chord in inches, from the datum, when the C.G. limits are given in %MAC. */
    var mac: Double = 0.0,
) {
    fun pctMac(arm: Double) = if (mac > 0) arm / mac * 100 else Double.NaN

    class Station(val name: String, var arm: Double, var max: Double, val fuel: Boolean = false, var load: Double = 0.0)

    class Result(val weight: Double, val cg: Double, val inside: Boolean)

    fun compute(fuelBurnGal: Double = 0.0): Pair<Result, Result> {
        var w = emptyWeight; var m = emptyWeight * emptyArm
        var fuelArm = 0.0
        for (s in stations) {
            val lb = if (s.fuel) s.load * 6.0 else s.load
            w += lb; m += lb * s.arm
            if (s.fuel) fuelArm = s.arm
        }
        val takeoff = Result(w, m / w, inside(m / w, w) && w <= maxWeight + 0.01)
        val burn = fuelBurnGal.coerceAtMost(stations.filter { it.fuel }.sumOf { it.load }) * 6.0
        val lw = w - burn; val lm = m - burn * fuelArm
        return takeoff to Result(lw, lm / lw, inside(lm / lw, lw) && lw <= maxWeight + 0.01)
    }

    fun inside(cg: Double, w: Double): Boolean {
        var inside = false
        var j = envelope.size - 1
        for (i in envelope.indices) {
            val (xi, yi) = envelope[i]; val (xj, yj) = envelope[j]
            if ((yi > w) != (yj > w) && cg < (xj - xi) * (w - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    fun toJson(): JSONObject = JSONObject().put("n", name).put("ew", emptyWeight).put("ea", emptyArm).put("mw", maxWeight).put("ex", example).put("mac", mac)
        .put("st", JSONArray().apply { for (s in stations) put(JSONObject().put("n", s.name).put("a", s.arm).put("m", s.max).put("f", s.fuel).put("l", s.load)) })
        .put("env", JSONArray().apply { for ((x, y) in envelope) put(JSONArray().put(x).put(y)) })

    companion object {
        fun fromJson(o: JSONObject) = Aircraft(
            o.getString("n"), o.getDouble("ew"), o.getDouble("ea"), o.getDouble("mw"),
            o.getJSONArray("st").let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let {
                Station(it.getString("n"), it.getDouble("a"), it.getDouble("m"), it.optBoolean("f"), it.optDouble("l", 0.0))
            } }.toMutableList() },
            o.getJSONArray("env").let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let { it.getDouble(0) to it.getDouble(1) } }.toMutableList() },
            o.optBoolean("ex"),
            o.optDouble("mac", 0.0),
        )

        /** Cessna 172S, normal category (POH section 6); the empty weight and arm are typical: use the aircraft's own sheet. */
        fun c172() = Aircraft(
            "Cessna 172S", 1663.0, 41.0, 2550.0,
            mutableListOf(
                Station("Pilot + front passenger (lb)", 37.0, 400.0, load = 170.0),
                Station("Rear passengers (lb)", 73.0, 400.0),
                Station("Fuel (gal)", 48.0, 53.0, fuel = true, load = 40.0),
                Station("Baggage A (lb)", 95.0, 120.0),
                Station("Baggage B (lb)", 123.0, 50.0),
            ),
            mutableListOf(35.0 to 1500.0, 35.0 to 1950.0, 39.5 to 2550.0, 47.3 to 2550.0, 47.3 to 1500.0),
            example = true,
        )

        /** Evektor SportStar: only a starting point. Every number must come from the aircraft's own weight and balance sheet. */
        /**
         * Evektor SportStar MAX, from its Aircraft Operating Instructions (SSM2008AOIUS): arms on page 6-8,
         * C.G. range 20 to 34 %MAC on page 2-7, MAC 4.1 ft (49.2 in) on page 1-7, the wing leading edge as datum.
         * The empty weight and C.G. are each aircraft's own (N19EV: 765 lb, 19.81 %MAC, page 6-5).
         */
        fun sportStarMax(tail: String = "N19EV", empty: Double = 765.0, pctMac: Double = 19.81) = Aircraft(
            "SportStar MAX $tail", empty, Math.round(pctMac * MAX_MAC / 100 * 1000) / 1000.0, 1320.0,
            mutableListOf(
                Station("Crew (lb)", 21.45, 560.0, load = 170.0),
                Station("Fuel (US gal)", 26.75, 31.2, fuel = true, load = 20.0),
                Station("Baggage (lb)", 42.65, 55.0),
            ),
            mutableListOf(20 * MAX_MAC / 100 to 700.0, 20 * MAX_MAC / 100 to 1320.0, 34 * MAX_MAC / 100 to 1320.0, 34 * MAX_MAC / 100 to 700.0),
            mac = MAX_MAC,
        )

        const val MAX_MAC = 49.2

        fun all(ctx: Context): MutableList<Aircraft> {
            val text = VaultLock.prefs(ctx).getString("wb_aircraft", null)
            return try {
                val a = JSONArray(text!!)
                (0 until a.length()).map { fromJson(a.getJSONObject(it)) }.toMutableList()
                    // The old placeholder SportStar gives way to the real SportStar MAX numbers.
                    .filterNot { it.example && it.name == "Evektor SportStar" }.toMutableList()
                    .also { l -> if (l.none { it.name.startsWith("SportStar MAX") }) l.add(0, sportStarMax()) }
            } catch (e: Exception) {
                mutableListOf(sportStarMax(), c172())
            }
        }

        fun saveAll(ctx: Context, list: List<Aircraft>) =
            VaultLock.prefs(ctx).edit().putString("wb_aircraft", JSONArray().apply { for (a in list) put(a.toJson()) }.toString()).apply()
    }
}
