package com.saudi.privatevault

import android.content.Context

/**
 * The briefing pack: the whole flight on paper, the sections the pilot picks — route and fuel
 * (with the alternate), the navigation log with a VOR fix for each check point, each leg's safety
 * brief (lowest safe altitude, obstacles, airspace crossed), the METARs and TAFs, and the weight
 * and balance at take-off and landing. Built as one page set, printed or kept as a PDF.
 */
object BriefingPack {

    val SECTIONS = arrayOf(
        "Route & fuel (with alternate)",
        "Navigation log (with VOR fixes)",
        "Leg safety: min safe altitude, obstacles, airspace crossed",
        "Weather: METAR & TAF",
        "Weight & balance",
        "Notes & NOTAM reminder",
    )

    private fun e(x: String) = x.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /** Slow (network, files): build on a background thread. */
    fun html(ctx: Context, plan: FlightPlan, r: Navlog.Result, profile: AircraftProfile, pick: BooleanArray): String {
        val pts = plan.points
        val dep = pts.firstOrNull()?.id ?: ""
        val dest = pts.lastOrNull()?.id ?: ""
        val sb = StringBuilder()
        sb.append("""<html><head><meta charset="utf-8"><style>
            body{font-family:sans-serif;font-size:11px;color:#111;margin:18px}
            h1{font-size:18px;margin:0 0 2px} h2{font-size:13px;margin:16px 0 6px;padding:4px 8px;background:#1F3A5F;color:#fff;border-radius:4px}
            table{border-collapse:collapse;width:100%} th,td{border:1px solid #999;padding:3px 4px;text-align:center}
            th{background:#E8EEF5;font-size:10px} td.l{text-align:left} .warn{color:#B00020;font-weight:bold} .ok{color:#1B7F3B;font-weight:bold}
            .muted{color:#666;font-size:10px} .box{display:inline-block;border:1px solid #999;border-radius:4px;padding:5px 9px;margin:2px 4px 2px 0}
            pre{white-space:pre-wrap;font-size:10.5px;margin:2px 0 8px;background:#F4F6F8;padding:5px;border-radius:4px}
            .leg{page-break-inside:avoid;border:1px solid #ccc;border-radius:5px;padding:6px 8px;margin-bottom:6px}
        </style></head><body>""")
        val stamp = java.text.SimpleDateFormat("d MMM yyyy HH:mm", java.util.Locale.US).format(java.util.Date())
        sb.append("<h1>Briefing pack · ${e(dep)} → ${e(dest)}</h1>")
        sb.append("<div class='muted'>${e(pts.joinToString(" ") { it.id })} · %,d ft · ${e(profile.name)} · made $stamp</div>".format(plan.altitude))

        val alt = plan.alternateReserve(profile.cruiseTas)
        val altGal = (alt?.minutes ?: 0.0) / 60.0 * profile.cruiseGph

        if (pick.getOrElse(0) { false }) {
            sb.append("<h2>Route &amp; fuel</h2>")
            fun box(k: String, v: String) = sb.append("<span class='box'>$k <b>$v</b></span>")
            box("Distance", "%.0f nm".format(r.distNm))
            box("ETE", Navlog.hm(r.minutes))
            box("ETD", plan.etdMin?.let { "%02d:%02d".format(it / 60, it % 60) } ?: "—")
            box("ETA", plan.clock(r.minutes))
            box("Cruise", "%.0f kt · %.1f gph".format(profile.cruiseTas, profile.cruiseGph))
            sb.append("<table style='margin-top:6px'><tr><th>Trip</th><th>Reserve (${plan.reserveMin} min)</th><th>Alternate</th><th>Taxi</th><th>Total required</th><th>On board</th></tr>")
            val need = r.fuelGal + r.reserveGal + altGal + profile.taxiGal
            val okFuel = need <= plan.fuelOnBoard + 1e-9
            sb.append("<tr><td>%.1f gal</td><td>%.1f gal</td><td>%s</td><td>%.1f gal</td><td><b>%.1f gal</b></td><td class='%s'>%.1f gal %s</td></tr></table>".format(
                r.fuelGal, r.reserveGal, if (alt != null) "%.1f gal".format(altGal) else "none", profile.taxiGal, need,
                if (okFuel) "ok" else "warn", plan.fuelOnBoard, if (okFuel) "✓" else "⚠ not enough"))
            if (alt != null) {
                sb.append("<div class='muted' style='margin-top:4px'>Alternates: ${e(plan.alternates.joinToString(", ") { it.id })}. " +
                    "From each point of the route, the nearest alternate; the farthest of those is planned for: " +
                    "${e(alt.worstFrom)} → ${e(alt.to)} %.0f nm × 60 / %.0f kt = %.0f min.</div>".format(alt.nm, profile.cruiseTas, alt.minutes))
            }
            for (w in r.warnings) sb.append("<div class='warn'>⚠ ${e(w)}</div>")
        }

        if (pick.getOrElse(1) { false }) {
            sb.append("<h2>Navigation log</h2><table><tr><th>Check point</th><th>VOR fix</th><th>Alt</th><th>TC</th><th>MH</th><th>Wind</th><th>GS</th>" +
                "<th>Dist</th><th>ETE</th><th>ETO</th><th>Fuel left</th><th>ATA</th><th>Notes</th></tr>")
            sb.append("<tr><td class='l'><b>${e(dep)}</b></td><td></td><td></td><td></td><td></td><td></td><td></td><td></td><td></td><td>${plan.clock(0.0)}</td><td>%.1f</td><td></td><td></td></tr>".format(plan.fuelOnBoard))
            for (x in r.rows) {
                val vr = LegBrief.vorRef(ctx, x.to.lat, x.to.lon, wait = true)
                val vor = vr?.let { "${e(it.vor.id)} %s<br>R-%03d / %.0f nm".format(if (it.vor.freq > 0) "%.1f".format(java.util.Locale.US, it.vor.freq) else "", it.radial, it.distNm) } ?: ""
                sb.append("<tr><td class='l'><b>${e(x.to.id)}</b></td><td>$vor</td><td>%,d</td><td>%03d</td><td><b>%03d</b></td><td>%03d/%d</td><td>%d</td><td>%.1f</td><td>%s</td><td>%s</td><td>%.1f</td><td></td><td></td></tr>".format(
                    x.altFt, Math.round(x.tc).toInt() % 360, Math.round(x.mh).toInt() % 360, x.windDir, x.windKt,
                    Math.round(x.gs).toInt(), x.distNm, Navlog.hm(x.minutes), plan.clock(x.cumMinutes), x.fuelLeftGal))
            }
            sb.append("</table>")
        }

        if (pick.getOrElse(2) { false }) {
            sb.append("<h2>Leg safety</h2>")
            for (i in 1 until pts.size) {
                val a = pts[i - 1]; val b = pts[i]
                val br = try { LegBrief.build(ctx, a, b, plan.altitude) } catch (ex: Exception) { null }
                val tc = Nav.bearingTrue(a.lat, a.lon, b.lat, b.lon)
                sb.append("<div class='leg'><b>Leg %d · ${e(a.id)} → ${e(b.id)}</b> · TC %03d° · %.1f nm<br>".format(i, Math.round(tc).toInt() % 360, Nav.distanceNm(a.lat, a.lon, b.lat, b.lon)))
                if (br == null) { sb.append("<span class='muted'>not available</span></div>"); continue }
                val low = br.msa != null && plan.altitude < br.msa
                sb.append("Min safe altitude: <span class='${if (low) "warn" else "ok"}'>${br.msa?.let { "%,d ft".format(it) } ?: "terrain not loaded"}${if (low) " — above the planned %,d ft".format(plan.altitude) else ""}</span><br>")
                if (br.obstacles.isEmpty()) sb.append("Obstacles within %.0f nm: none listed<br>".format(LegBrief.CORRIDOR_NM))
                else sb.append("Obstacles within %.0f nm: ".format(LegBrief.CORRIDOR_NM) + br.obstacles.joinToString("; ") {
                    "${it.obstacle.name} %,d MSL (%,d AGL), %.1f nm off".format(it.obstacle.topFt, it.obstacle.aglFt, it.offsetNm) } + "<br>")
                if (br.crossed.isEmpty()) sb.append("Airspace crossed: none")
                else {
                    sb.append("Airspace crossed:<br>")
                    for (c in br.crossed) sb.append("&nbsp;• <b>${e(LegBrief.kindName(c.area.kind))} ${e(c.area.name)}</b> — floor ${e(c.area.low.ifEmpty { "?" })}, ceiling ${e(c.area.high.ifEmpty { "?" })}" +
                        (if (c.inBand) " <span class='warn'>inside at %,d ft</span>".format(plan.altitude) else " <span class='ok'>clear at %,d ft</span>".format(plan.altitude)) +
                        (if (c.area.note.isNotEmpty()) " <span class='muted'>${e(c.area.note)}</span>" else "") + "<br>")
                }
                br.vor?.let { sb.append("<br>Fix the leg end: ${e(it)}") }
                sb.append("</div>")
            }
            sb.append("<div class='muted'>Minimum safe altitude here: 1,000 ft over the highest ground or obstacle within %.0f nm (2,000 ft over ground above 5,000 ft).</div>".format(LegBrief.CORRIDOR_NM))
        }

        if (pick.getOrElse(3) { false }) {
            sb.append("<h2>Weather</h2>")
            val stations = (listOf(dep, dest) + plan.alternates.map { it.id }).filter { it.length in 3..4 }.distinct()
            if (stations.isEmpty()) sb.append("<div class='muted'>No airports in the route to report on.</div>")
            for (st in stations) {
                val m = try { AviationData.metar(st) } catch (ex: Exception) { null }
                val t = try { AviationData.taf(st) } catch (ex: Exception) { null }
                sb.append("<b>${e(st)}</b> ${m?.category?.takeIf { it.isNotEmpty() }?.let { "· $it" } ?: ""}")
                sb.append("<pre>${e(m?.raw ?: "No METAR")}</pre>")
                if (t != null) sb.append("<pre>${e(t)}</pre>")
            }
        }

        if (pick.getOrElse(4) { false }) {
            sb.append("<h2>Weight &amp; balance</h2>")
            val list = Aircraft.all(ctx)
            val ac = list.getOrNull(VaultLock.prefs(ctx).getInt("wb_current", 0).coerceIn(0, maxOf(0, list.size - 1)))
            if (ac == null) sb.append("<div class='muted'>No aircraft set up in Weight &amp; Balance.</div>")
            else {
                val (to, ld) = ac.compute(r.fuelGal)
                sb.append("<div><b>${e(ac.name)}</b></div><table><tr><th>Station</th><th>Load</th><th>Arm</th></tr>")
                for (s in ac.stations) sb.append("<tr><td class='l'>${e(s.name)}</td><td>%s</td><td>%.1f</td></tr>".format(
                    if (s.fuel) "%.1f gal".format(s.load) else "%.0f lb".format(s.load), s.arm))
                sb.append("</table><table style='margin-top:6px'><tr><th></th><th>Weight</th><th>CG</th><th>Within limits</th></tr>")
                fun row(n: String, x: Aircraft.Result) = sb.append("<tr><td>$n</td><td>%,.0f lb</td><td>%.2f</td><td class='%s'>%s</td></tr>".format(
                    x.weight, x.cg, if (x.inside) "ok" else "warn", if (x.inside) "yes ✓" else "NO ⚠"))
                row("Take-off", to); row("Landing (after %.1f gal)".format(r.fuelGal), ld)
                sb.append("</table><div class='muted'>Max weight %,.0f lb.</div>".format(ac.maxWeight))
            }
        }

        if (pick.getOrElse(5) { false }) {
            sb.append("<h2>Notes</h2><div class='muted'>Check the NOTAMs and TFRs and get an official briefing (1800wxbrief.com) before the flight.</div>")
            sb.append("<div style='border:1px solid #999;height:150px;margin-top:6px;border-radius:4px'></div>")
        }

        sb.append("<p class='muted' style='margin-top:14px'>A planning aid. The official FAA charts, publications and an official briefing are the reference.</p></body></html>")
        return sb.toString()
    }
}
