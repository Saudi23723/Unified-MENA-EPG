package com.saudi.privatevault

import android.content.Context
import android.location.Location
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** One flight in the pilot's logbook, with every column of a paper pilot logbook. */
class LogEntry(
    var id: String = UUID.randomUUID().toString(),
    var date: String = today(),
    var aircraft: String = "",
    var from: String = "",
    var to: String = "",
    var route: String = "",
    var total: Double = 0.0,
    var dual: Double = 0.0,
    var solo: Double = 0.0,
    var pic: Double = 0.0,
    var xc: Double = 0.0,
    var night: Double = 0.0,
    /** Simulated instrument (hood). */
    var instrument: Double = 0.0,
    var dayLdg: Int = 0,
    var nightLdg: Int = 0,
    var toweredLdg: Int = 0,
    /** The farthest point from the departure, straight line, for the 50 nm cross-country rule. */
    var farthestNm: Double = 0.0,
    /** The whole distance flown, for the 100 and 150 nm cross-countries. */
    var distanceNm: Double = 0.0,
    var remarks: String = "",
    var tail: String = "",
    var timeOut: String = "",
    var timeIn: String = "",
    var hobbsOut: Double = 0.0,
    var hobbsIn: Double = 0.0,
    var actual: Double = 0.0,
    var groundTrainer: Double = 0.0,
    var approaches: Int = 0,
    var approachTypes: String = "",
    var holds: Int = 0,
    var instructor: String = "",
    var instructorCert: String = "",
    var instructorExp: String = "",
    /** The instructor's signature, as a PNG file in the app's storage. */
    var signature: String = "",
    var updated: Long = System.currentTimeMillis(),
    /** The GPS track of the flight, when it was recorded (a CSV file in the app's storage). */
    var track: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("date", date).put("ac", aircraft).put("from", from).put("to", to)
        .put("route", route).put("total", total).put("dual", dual).put("solo", solo).put("pic", pic).put("xc", xc)
        .put("night", night).put("inst", instrument).put("dl", dayLdg).put("nl", nightLdg).put("tl", toweredLdg)
        .put("far", farthestNm).put("dist", distanceNm).put("rem", remarks)
        .put("tail", tail).put("out", timeOut).put("in", timeIn).put("ho", hobbsOut).put("hi", hobbsIn)
        .put("act", actual).put("gt", groundTrainer).put("app", approaches).put("appt", approachTypes).put("hold", holds)
        .put("cfi", instructor).put("cfin", instructorCert).put("cfie", instructorExp).put("sig", signature).put("upd", updated).put("trk", track)

    fun dateMillis(): Long = try { FMT.parse(date)?.time ?: 0L } catch (e: Exception) { 0L }

    val signed get() = signature.isNotEmpty()

    companion object {
        val FMT = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        fun today(): String = FMT.format(Date())

        fun fromJson(o: JSONObject) = LogEntry(
            o.optString("id"), o.optString("date"), o.optString("ac"), o.optString("from"), o.optString("to"), o.optString("route"),
            o.optDouble("total", 0.0), o.optDouble("dual", 0.0), o.optDouble("solo", 0.0), o.optDouble("pic", 0.0), o.optDouble("xc", 0.0),
            o.optDouble("night", 0.0), o.optDouble("inst", 0.0), o.optInt("dl"), o.optInt("nl"), o.optInt("tl"),
            o.optDouble("far", 0.0), o.optDouble("dist", 0.0), o.optString("rem"),
            o.optString("tail"), o.optString("out"), o.optString("in"), o.optDouble("ho", 0.0), o.optDouble("hi", 0.0),
            o.optDouble("act", 0.0), o.optDouble("gt", 0.0), o.optInt("app"), o.optString("appt"), o.optInt("hold"),
            o.optString("cfi"), o.optString("cfin"), o.optString("cfie"), o.optString("sig"), o.optLong("upd", 0L), o.optString("trk"),
        )
    }
}

/** An instructor's endorsement (AC 61-65), with the instructor's signature. */
class Endorsement(
    var id: String = UUID.randomUUID().toString(),
    var title: String = "",
    var rule: String = "",
    var text: String = "",
    var date: String = LogEntry.today(),
    /** Days it stays valid (90 for solo), 0 when it does not lapse. */
    var validDays: Int = 0,
    var instructor: String = "",
    var instructorCert: String = "",
    var instructorExp: String = "",
    var signature: String = "",
    /** Its number in AC 61-65 (A.6, A.33…). */
    var ac: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("ac", ac).put("t", title).put("r", rule).put("x", text).put("d", date).put("v", validDays)
        .put("cfi", instructor).put("cfin", instructorCert).put("cfie", instructorExp).put("sig", signature)

    fun expires(): Long? = if (validDays <= 0) null else (try { LogEntry.FMT.parse(date)?.time } catch (e: Exception) { null })?.plus(validDays * 86400000L)

    companion object {
        fun fromJson(o: JSONObject) = Endorsement(o.optString("id"), o.optString("t"), o.optString("r"), o.optString("x"), o.optString("d"),
            o.optInt("v"), o.optString("cfi"), o.optString("cfin"), o.optString("cfie"), o.optString("sig"), o.optString("ac"))

    }
}

object Logbook {
    /** One writer at a time: a save from the screen and a merge from the vault never cross. */
    val LOCK = Any()
    private fun file(ctx: Context) = File(ctx.filesDir, "logbook.json")
    private fun endorsementsFile(ctx: Context) = File(ctx.filesDir, "endorsements.json")
    fun signatures(ctx: Context) = File(ctx.filesDir, "signatures").apply { mkdirs() }

    fun all(ctx: Context): MutableList<LogEntry> = try {
        val a = JSONArray(file(ctx).readText())
        (0 until a.length()).map { LogEntry.fromJson(a.getJSONObject(it)) }.sortedWith(compareByDescending<LogEntry> { it.date }.thenByDescending { it.timeOut }).toMutableList()
    } catch (e: Exception) {
        mutableListOf()
    }

    /**
     * The same flight written twice — one the GPS recorded, one the pilot edited or typed — is one
     * flight. Two lines count as the same when they are on the same day, off the blocks at the same
     * minute, and in the same aeroplane. The fuller line stays (signed first, then the longer time,
     * then the one edited last) and takes anything the other one alone had: its track, its route,
     * its distances, its landings. Nothing is ever thrown away silently with more in it.
     */
    fun fold(list: List<LogEntry>): List<LogEntry> {
        val out = ArrayList<LogEntry>()
        for (e in list) {
            val twin = out.firstOrNull { o ->
                o.date == e.date && o.timeOut.isNotEmpty() && o.timeOut == e.timeOut &&
                    (o.tail.isEmpty() || e.tail.isEmpty() || o.tail.equals(e.tail, true))
            }
            if (twin == null) { out.add(e); continue }
            val keep = when {
                twin.signed != e.signed -> if (twin.signed) twin else e
                Math.abs(twin.total - e.total) > 0.05 -> if (twin.total > e.total) twin else e
                else -> if (twin.updated >= e.updated) twin else e
            }
            val drop = if (keep === twin) e else twin
            if (keep.track.isEmpty()) keep.track = drop.track
            if (keep.route.isEmpty()) keep.route = drop.route
            if (keep.from.isEmpty()) keep.from = drop.from
            if (keep.to.isEmpty()) keep.to = drop.to
            if (keep.tail.isEmpty()) keep.tail = drop.tail
            if (keep.aircraft.isEmpty()) keep.aircraft = drop.aircraft
            if (keep.timeIn.isEmpty()) keep.timeIn = drop.timeIn
            if (keep.distanceNm == 0.0) keep.distanceNm = drop.distanceNm
            if (keep.farthestNm == 0.0) keep.farthestNm = drop.farthestNm
            if (keep.dayLdg == 0) keep.dayLdg = drop.dayLdg
            if (keep.nightLdg == 0) keep.nightLdg = drop.nightLdg
            if (keep.remarks.isEmpty()) keep.remarks = drop.remarks
            out[out.indexOf(twin)] = keep
        }
        return out
    }

    fun save(ctx: Context, list: List<LogEntry>, stamp: Boolean = true) = synchronized(LOCK) {
        val folded = fold(list)
        val before = if (stamp) all(ctx).associate { it.id to it.toJson().toString() } else emptyMap()
        val tmp = File(file(ctx).path + ".tmp")
        tmp.writeText(JSONArray().apply { for (e in folded) put(e.toJson()) }.toString())
        if (!tmp.renameTo(file(ctx))) { file(ctx).writeText(tmp.readText()); tmp.delete() }
        if (stamp) {
            LogbookSync.noteChange(ctx, "f", before, folded.associate { it.id to it.toJson().toString() })
            LogbookSync.soon(ctx)
        }
    }

    /** A flight the GPS recorded: kept at once, joined to a flight already typed for that day and field. */
    fun keepRecorded(ctx: Context, rec: LogEntry) = synchronized(LOCK) {
        val list = all(ctx)
        if (list.any { it.id == rec.id }) return@synchronized
        val same = list.firstOrNull { it.date == rec.date && it.track.isEmpty() && (it.from.isEmpty() || it.from == rec.from) }
        if (same != null) {
            same.track = rec.track
            if (same.route.isEmpty()) same.route = rec.route
            if (same.distanceNm == 0.0) same.distanceNm = rec.distanceNm
            if (same.farthestNm == 0.0) same.farthestNm = rec.farthestNm
            if (same.timeOut.isEmpty()) same.timeOut = rec.timeOut
            if (same.timeIn.isEmpty()) same.timeIn = rec.timeIn
            same.updated = System.currentTimeMillis()
            rec.id = same.id
        } else {
            val last = list.firstOrNull()
            if (rec.aircraft.isEmpty()) rec.aircraft = last?.aircraft ?: ""
            if (rec.tail.isEmpty()) rec.tail = last?.tail ?: ""
            // Still training with an instructor: the time is dual, theirs to correct.
            if (last != null && last.dual > 0 && last.solo == 0.0) {
                rec.dual = rec.total; rec.instructor = last.instructor; rec.instructorCert = last.instructorCert; rec.instructorExp = last.instructorExp
            }
            list.add(rec)
        }
        save(ctx, list.sortedWith(compareByDescending<LogEntry> { it.date }.thenByDescending { it.timeOut }))
    }

    /**
     * The same flight twice: one the GPS recorded, one typed by hand for the same day. The typed one
     * stays (it is the pilot's), the recording gives it its track and goes. True when something changed.
     */
    fun foldRecorded(ctx: Context): Boolean = synchronized(LOCK) {
        val list = all(ctx)
        var changed = false
        for ((_, day) in list.groupBy { it.date }) {
            if (day.size < 2) continue
            val typed = day.filter { !it.remarks.contains("Recorded by GPS") }
            val rec = day.filter { it.remarks.contains("Recorded by GPS") && !it.signed }
            if (typed.isEmpty() || rec.isEmpty()) continue
            for (r in rec) {
                val t = typed.firstOrNull { it.track.isEmpty() } ?: typed.first()
                if (t.track.isEmpty() && r.track.isNotEmpty()) t.track = r.track
                if (t.distanceNm == 0.0) t.distanceNm = r.distanceNm
                if (t.farthestNm == 0.0) t.farthestNm = r.farthestNm
                t.updated = System.currentTimeMillis()
                list.remove(r)
                changed = true
            }
        }
        if (changed) save(ctx, list)
        changed
    }

    /** A track file recorded but never joined to a flight: by the day it started. */
    private fun looseTracks(ctx: Context, list: List<LogEntry>): Map<String, String> {
        val used = list.map { it.track }.toSet()
        val dir = File(ctx.filesDir, "tracks")
        return dir.listFiles()?.filter { it.name.endsWith(".csv") && "tracks/${it.name}" !in used }
            ?.mapNotNull { f -> f.name.removeSuffix(".csv").toLongOrNull()?.let { LogEntry.FMT.format(Date(it)) to "tracks/${f.name}" } }
            ?.toMap().orEmpty()
    }

    /**
     * The pilot's paper logbook (Sporty's, 2026), line by line, as the record to follow: each line
     * finds its flight here (the same day, or within three when the day was typed differently),
     * takes the paper's times, landings and remarks, and a flight missing here is added. Twins of
     * one flight are folded into one. Runs once; the pilot's later edits are theirs.
     */
    private class Paper(val date: String, val total: Double, val sim: Double, val ldg: Int, val rem: String, val tail: String = "N79EV")
    private val PAPER = listOf(
        Paper("2026-10-27", 0.8, 0.0, 0, "Standard ops, turns, climbs, descents"),
        Paper("2026-10-30", 1.1, 0.0, 0, "Pattern introduction"),
        Paper("2026-10-31", 1.5, 0.0, 0, "Power on stalls, steep turns, pattern"),
        Paper("2026-11-05", 1.6, 0.0, 9, "Slow flight, power off stalls, turns around a point, pattern, X-wind landings"),
        Paper("2026-11-07", 1.6, 0.5, 3, "Sim inst, unusual attitudes, programming, fwd slip to land, pattern"),
        Paper("2026-11-08", 1.7, 0.0, 5, "Pattern, steep turns, radio calls", "N19EV"),
        Paper("2026-11-09", 1.2, 0.0, 6, "Pattern"),
        Paper("2026-11-10", 2.4, 0.7, 5, "Slow flight, power off stall, steep turns, sim inst, timed turns, compass turns, pattern, sim emergency landing, fwd slip to land"),
    )

    fun reconcilePaper(ctx: Context) = synchronized(LOCK) {
        val p = VaultLock.prefs(ctx)
        if (p.getBoolean("paper_2026_v3", false)) return@synchronized
        val list = all(ctx)
        // An empty logbook here (a new phone) waits for the vault's copy first: never a second set.
        if (list.isEmpty()) return@synchronized
        // Twins: the same day and time, one kept (the one with a track or a signature).
        val twins = list.groupBy { it.date + "|" + EfbUi.num(it.total) }.values.filter { it.size > 1 }
        for (g in twins) {
            val keep = g.maxByOrNull { (if (it.track.isNotEmpty()) 2 else 0) + (if (it.signed) 1 else 0) }!!
            for (x in g) if (x !== keep) { if (keep.track.isEmpty()) keep.track = x.track; list.remove(x) }
        }
        val loose = looseTracks(ctx, list)
        val taken = HashSet<String>()
        fun day(d: String) = try { LogEntry.FMT.parse(d)?.time ?: 0L } catch (e: Exception) { 0L }
        val ref = list.firstOrNull { it.tail.isNotEmpty() }
        for (row in PAPER) {
            val t = day(row.date)
            val e = list.filter { it.id !in taken && Math.abs(day(it.date) - t) <= 2 * 86400000L }
                .minByOrNull { Math.abs(day(it.date) - t) * 10 + (Math.abs(it.total - row.total) * 1000).toLong() }
                ?: LogEntry(date = row.date, aircraft = ref?.aircraft ?: "EVSS", tail = ref?.tail ?: "N79EV", from = "KBVU", to = "KBVU",
                    remarks = "", instructor = ref?.instructor ?: "", instructorCert = ref?.instructorCert ?: "", instructorExp = ref?.instructorExp ?: "").also { list.add(it) }
            taken.add(e.id)
            // The paper's day, when the one here was typed a day or two off.
            e.date = row.date
            // The aircraft flown, as the school's records (Flight Circle) show it.
            e.tail = row.tail
            if (e.aircraft.isBlank() || e.aircraft.equals("EVSS", true)) e.aircraft = "SportStar MAX"
            e.total = row.total; e.dual = row.total
            if (e.solo == row.total) e.solo = 0.0
            if (e.pic == row.total) e.pic = 0.0
            e.instrument = row.sim
            if (row.ldg > 0) e.dayLdg = row.ldg
            if (e.from.isEmpty()) e.from = "KBVU"
            if (e.to.isEmpty()) e.to = "KBVU"
            // The paper's words first; what the app had (e.g. "Recorded by GPS") kept after them.
            val old = e.remarks.trim()
            e.remarks = if (old.isEmpty() || old.equals(row.rem, true)) row.rem else if (old.contains(row.rem, true)) old else row.rem + " · " + old
            if (e.instructorCert.isEmpty()) e.instructorCert = "4682480"
            if (e.instructorExp.isEmpty()) e.instructorExp = "06/2027"
            if (e.instructor.isEmpty()) e.instructor = "Bryan"
            if (e.track.isEmpty()) loose[e.date]?.let { e.track = it }
            e.updated = System.currentTimeMillis()
        }
        save(ctx, list.sortedWith(compareByDescending<LogEntry> { it.date }.thenByDescending { it.timeOut }))
        p.edit().putBoolean("paper_2026_v3", true).apply()
    }

    fun endorsements(ctx: Context): MutableList<Endorsement> = try {
        val a = JSONArray(endorsementsFile(ctx).readText())
        (0 until a.length()).map { Endorsement.fromJson(a.getJSONObject(it)) }.sortedByDescending { it.date }.toMutableList()
    } catch (e: Exception) {
        mutableListOf()
    }

    fun saveEndorsements(ctx: Context, list: List<Endorsement>, stamp: Boolean = true) = synchronized(LOCK) {
        val before = if (stamp) endorsements(ctx).associate { it.id to it.toJson().toString() } else emptyMap()
        endorsementsFile(ctx).writeText(JSONArray().apply { for (e in list) put(e.toJson()) }.toString())
        if (stamp) {
            LogbookSync.noteChange(ctx, "e", before, list.associate { it.id to it.toJson().toString() })
            LogbookSync.soon(ctx)
        }
    }

    private fun groundFile(ctx: Context) = File(ctx.filesDir, "ground.json")

    fun ground(ctx: Context): MutableList<GroundLesson> = try {
        val a = JSONArray(groundFile(ctx).readText())
        (0 until a.length()).map { GroundLesson.fromJson(a.getJSONObject(it)) }.sortedByDescending { it.date }.toMutableList()
    } catch (e: Exception) {
        mutableListOf()
    }

    fun saveGround(ctx: Context, list: List<GroundLesson>, stamp: Boolean = true) = synchronized(LOCK) {
        val before = if (stamp) ground(ctx).associate { it.id to it.toJson().toString() } else emptyMap()
        groundFile(ctx).writeText(JSONArray().apply { for (e in list) put(e.toJson()) }.toString())
        if (stamp) {
            LogbookSync.noteChange(ctx, "g", before, list.associate { it.id to it.toJson().toString() })
            LogbookSync.soon(ctx)
        }
    }

    /** Everything, signatures included, as one file to keep or move to another phone. */
    fun backup(ctx: Context): String {
        val sigs = JSONObject()
        signatures(ctx).listFiles()?.forEach { sigs.put(it.name, android.util.Base64.encodeToString(it.readBytes(), android.util.Base64.NO_WRAP)) }
        return JSONObject().put("ssefb_logbook", 1)
            .put("flights", JSONArray().apply { for (e in all(ctx)) put(e.toJson()) })
            .put("endorsements", JSONArray().apply { for (e in endorsements(ctx)) put(e.toJson()) })
            .put("signatures", sigs).toString()
    }

    /** Merges a backup in: new flights are added, a flight on both sides keeps its newer edit. */
    fun restore(ctx: Context, text: String): Int {
        val o = JSONObject(text)
        val mine = all(ctx).associateBy { it.id }.toMutableMap()
        var n = 0
        o.optJSONArray("flights")?.let { a ->
            for (i in 0 until a.length()) {
                val e = LogEntry.fromJson(a.getJSONObject(i))
                val old = mine[e.id]
                if (old == null || e.updated > old.updated) { mine[e.id] = e; n++ }
            }
        }
        save(ctx, mine.values.toList())
        val ends = endorsements(ctx).associateBy { it.id }.toMutableMap()
        o.optJSONArray("endorsements")?.let { a -> for (i in 0 until a.length()) Endorsement.fromJson(a.getJSONObject(i)).let { ends.putIfAbsent(it.id, it) } }
        saveEndorsements(ctx, ends.values.toList())
        o.optJSONObject("signatures")?.let { s ->
            for (k in s.keys()) File(signatures(ctx), k.replace(Regex("[^A-Za-z0-9_.-]"), "")).let { f ->
                if (!f.exists()) f.writeBytes(android.util.Base64.decode(s.getString(k), android.util.Base64.DEFAULT))
            }
        }
        return n
    }

    fun csv(list: List<LogEntry>): String = buildString {
        append("Date,Aircraft,Ident,From,To,Route,Out,In,Hobbs Out,Hobbs In,Total,PIC,Dual Received,Solo,Cross-Country,Night,Actual Instrument,Simulated Instrument,Ground Trainer,Approaches,Holds,Day Ldg,Night Ldg,Towered Ldg,Distance nm,Instructor,CFI #,Remarks\n")
        for (e in list.sortedBy { it.date }) {
            append(listOf(e.date, e.aircraft, e.tail, e.from, e.to, e.route, e.timeOut, e.timeIn, e.hobbsOut, e.hobbsIn, e.total, e.pic, e.dual, e.solo,
                e.xc, e.night, e.actual, e.instrument, e.groundTrainer, e.approaches, e.holds, e.dayLdg, e.nightLdg, e.toweredLdg,
                "%.0f".format(e.distanceNm), e.instructor, e.instructorCert, e.remarks).joinToString(",") { "\"" + it.toString().replace("\"", "'") + "\"" })
            append('\n')
        }
    }

    /** The totals FAA Form 8710-1 (IACRA) asks for at the practical test. */
    fun iacra(list: List<LogEntry>): List<Pair<String, Double>> = listOf(
        "Total time" to list.sumOf { it.total },
        "Instruction received" to list.sumOf { it.dual },
        "Solo" to list.sumOf { it.solo },
        "Pilot in command" to list.sumOf { it.pic },
        "Cross-country instruction received" to list.sumOf { minOf(it.xc, it.dual) },
        "Cross-country solo" to list.sumOf { minOf(it.xc, it.solo) },
        "Cross-country PIC" to list.sumOf { minOf(it.xc, it.pic) },
        "Instrument (actual + simulated)" to list.sumOf { it.actual + it.instrument },
        "Night instruction received" to list.sumOf { minOf(it.night, it.dual) },
        "Night takeoffs / landings" to list.sumOf { it.nightLdg }.toDouble(),
        "Night PIC" to list.sumOf { minOf(it.night, it.pic) },
        "Night takeoff / landing PIC" to list.filter { it.pic > 0 }.sumOf { it.nightLdg }.toDouble(),
        "Number of flights" to list.size.toDouble(),
    )
}

object FlightRecorder {
    private const val KEY = "flight_recorder"
    private val HM = SimpleDateFormat("HH:mm", Locale.US)

    private class State(
        var started: Long = 0, var airborne: Boolean = false, var fast: Int = 0,
        var dep: String = "", var depLat: Double = 0.0, var depLon: Double = 0.0,
        var landings: Int = 0, var landedAt: Long = 0, var last: String = "", var airMs: Long = 0, var upAt: Long = 0,
        var dist: Double = 0.0, var far: Double = 0.0, var pLat: Double = 0.0, var pLon: Double = 0.0, var stops: String = "",
        var lastAir: Long = 0, var slow: Int = 0,
    ) {
        fun json() = JSONObject().put("s", started).put("a", airborne).put("f", fast).put("d", dep).put("dy", depLat).put("dx", depLon)
            .put("l", landings).put("la", landedAt).put("last", last).put("am", airMs).put("up", upAt).put("dist", dist).put("far", far)
            .put("py", pLat).put("px", pLon).put("stops", stops).put("lf", lastAir)
    }

    private var s: State? = null

    private fun state(ctx: Context): State {
        s?.let { return it }
        val o = try { JSONObject(VaultLock.prefs(ctx).getString(KEY, "{}")!!) } catch (e: Exception) { JSONObject() }
        return State(o.optLong("s"), o.optBoolean("a"), o.optInt("f"), o.optString("d"), o.optDouble("dy"), o.optDouble("dx"),
            o.optInt("l"), o.optLong("la"), o.optString("last"), o.optLong("am"), o.optLong("up"), o.optDouble("dist"), o.optDouble("far"),
            o.optDouble("py"), o.optDouble("px"), o.optString("stops"), o.optLong("lf")).also { s = it }
    }

    private fun store(ctx: Context, st: State) = VaultLock.prefs(ctx).edit().putString(KEY, st.json().toString()).apply()

    fun inProgress(ctx: Context) = state(ctx).started > 0

    /** Minutes flown so far in the flight being recorded. */
    fun airborneMinutes(ctx: Context): Double {
        val st = state(ctx)
        if (st.started == 0L) return 0.0
        return (st.airMs + if (st.airborne) System.currentTimeMillis() - st.upAt else 0) / 60000.0
    }

    fun summary(ctx: Context): String {
        val st = state(ctx)
        val air = st.airMs + if (st.airborne) System.currentTimeMillis() - st.upAt else 0
        return "${st.dep} → ${if (st.airborne) "✈" else st.last} · ${FlightPlan.hm(air / 60000.0)} · ${st.landings} ldg · %.0f nm".format(st.dist)
    }

    private fun nearest(lat: Double, lon: Double, airports: List<AviationData.Airport>): String {
        val a = airports.minByOrNull { Nav.distanceNm(lat, lon, it.lat, it.lon) }
        return if (a != null && Nav.distanceNm(lat, lon, a.lat, a.lon) < 3) a.icao.ifEmpty { a.ident } else "%.3f,%.3f".format(lat, lon)
    }

    /** Feeds one GPS fix; returns a finished flight when there is one. */
    fun onFix(ctx: Context, l: Location, airports: List<AviationData.Airport>): LogEntry? {
        if (!l.hasSpeed()) return null
        val st = state(ctx)
        val kt = l.speed * 1.943844
        val now = System.currentTimeMillis()
        var changed = false
        // A flight left open (the app closed on the ramp): it ends where it landed, never joined to the next day's.
        if (!st.airborne && st.started > 0) {
            if (st.landedAt > 0 && now - st.landedAt > 30 * 60000) { val e = finish(st); s = State(); store(ctx, s!!); return e }
            if (st.landedAt == 0L && now - st.started > 6 * 3600000L) { s = State(); store(ctx, s!!); return null }
        }
        if (!st.airborne) {
            st.fast = if (kt > 45) st.fast + 1 else 0
            if (st.fast >= 3) {
                if (st.started == 0L) {
                    st.started = now
                    st.dep = nearest(l.latitude, l.longitude, airports)
                    st.depLat = l.latitude; st.depLon = l.longitude
                    st.pLat = l.latitude; st.pLon = l.longitude
                    st.stops = st.dep
                }
                st.airborne = true
                st.upAt = now
                st.lastAir = now
                st.slow = 0
                changed = true
            } else if (st.started > 0 && kt < 3 && st.landedAt > 0 && now - st.landedAt > 5 * 60000) {
                val e = finish(st)
                s = State()
                store(ctx, s!!)
                return e
            }
        } else {
            st.dist += Nav.distanceNm(st.pLat, st.pLon, l.latitude, l.longitude)
            st.far = maxOf(st.far, Nav.distanceNm(st.depLat, st.depLon, l.latitude, l.longitude))
            st.pLat = l.latitude; st.pLon = l.longitude
            // Back after a gap (the GPS or the app was off): the flight ended at the last fix in the air, not now.
            val gap = st.lastAir > 0 && now - st.lastAir > 2 * 60000
            // Slow flight into a headwind is not a landing: slow for several fixes, or found slow after a gap.
            st.slow = if (kt < 30) st.slow + 1 else 0
            if (kt >= 30) st.lastAir = now
            if (st.slow >= 6 || (gap && kt < 30)) {
                val at = if (gap) st.lastAir else now
                st.airborne = false
                st.fast = 0
                st.slow = 0
                st.landings++
                st.landedAt = at
                st.airMs += (at - st.upAt).coerceAtLeast(0)
                st.last = nearest(l.latitude, l.longitude, airports)
                if (!st.stops.endsWith(st.last)) st.stops += " " + st.last
                changed = true
            }
        }
        if (st.started > 0) track(ctx, st.started, l)
        if (changed || (st.started > 0 && (now / 1000) % 15 == 0L)) store(ctx, st)
        return null
    }

    private var trackAt = 0L

    private fun trackFile(ctx: Context, started: Long) = File(File(ctx.filesDir, "tracks").apply { mkdirs() }, "$started.csv")

    /** One point a second into the flight's track: a steep turn goes round in half a minute. */
    private fun track(ctx: Context, started: Long, l: Location) {
        val now = System.currentTimeMillis()
        if (now - trackAt < 900) return
        trackAt = now
        val f = trackFile(ctx, started)
        if (!f.exists()) f.writeText("time,lat,lon,alt_ft,gs_kt,track\n")
        f.appendText("%d,%.6f,%.6f,%.0f,%.0f,%.0f\n".format(Locale.US, l.time, l.latitude, l.longitude,
            if (l.hasAltitude()) l.altitude * 3.28084 else 0.0, if (l.hasSpeed()) l.speed * 1.943844 else 0.0, if (l.hasBearing()) l.bearing.toDouble() else 0.0))
    }

    /** Ends the flight being recorded now, if it has landed at least once. */
    fun finishNow(ctx: Context): LogEntry? {
        val st = state(ctx)
        if (st.started == 0L) return null
        if (st.airborne) {
            val now = System.currentTimeMillis()
            val end = if (st.lastAir > 0 && now - st.lastAir > 2 * 60000) st.lastAir else now
            st.airMs += (end - st.upAt).coerceAtLeast(0); st.airborne = false
        }
        val e = finish(st)
        s = State()
        store(ctx, s!!)
        return e
    }

    private fun finish(st: State): LogEntry {
        // Logged time: airborne time plus a few minutes for taxi on each side.
        val hours = Math.round((st.airMs / 3600000.0 + 0.2) * 10) / 10.0
        return LogEntry(
            date = LogEntry.FMT.format(Date(st.started)), from = st.dep, to = st.last.ifEmpty { st.dep }, route = st.stops,
            total = hours, dayLdg = st.landings, farthestNm = Math.round(st.far * 10) / 10.0, distanceNm = Math.round(st.dist).toDouble(),
            xc = if (st.far > 50) hours else 0.0, remarks = "Recorded by GPS",
            track = "tracks/${st.started}.csv",
            timeOut = HM.format(Date(st.started)), timeIn = if (st.landedAt > 0) HM.format(Date(st.landedAt)) else "",
        )
    }
}

/** Ground instruction received: a lesson, a ground school session or a course, with its topics and the instructor's signature. */
class GroundLesson(
    var id: String = UUID.randomUUID().toString(),
    var date: String = LogEntry.today(),
    var hours: Double = 0.0,
    var kind: String = "Ground lesson",
    var topics: String = "",
    var instructor: String = "",
    var instructorCert: String = "",
    var instructorExp: String = "",
    var signature: String = "",
    var remarks: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("date", date).put("h", hours).put("k", kind).put("t", topics)
        .put("cfi", instructor).put("cfin", instructorCert).put("cfie", instructorExp).put("sig", signature).put("rem", remarks)

    companion object {
        fun fromJson(o: JSONObject) = GroundLesson(o.optString("id"), o.optString("date"), o.optDouble("h", 0.0), o.optString("k", "Ground lesson"),
            o.optString("t"), o.optString("cfi"), o.optString("cfin"), o.optString("cfie"), o.optString("sig"), o.optString("rem"))

        val KINDS = listOf("Ground lesson", "Ground school class", "Pre-flight briefing", "Post-flight debrief", "Online course", "Checkride / oral prep")

        /** The aeronautical knowledge areas of 14 CFR 61.105(b), and what a private pilot's ground school covers. */
        val TOPICS = listOf(
            "Regulations (Parts 61, 91)", "NTSB 830 accident reporting", "AIM & advisory circulars", "Airspace",
            "Charts, pilotage & dead reckoning", "Navigation systems", "Radio communication & ATC", "Weather theory",
            "Weather reports & forecasts", "Collision avoidance & wake turbulence", "Performance & density altitude",
            "Weight & balance", "Aerodynamics", "Aircraft systems & powerplant", "Stall & spin awareness",
            "ADM & risk management", "Preflight action", "Emergency procedures", "Night operations", "Aeromedical & human factors",
            "Knowledge test prep", "Checkride oral prep",
        )
    }
}

/** The pilot's own papers: certificate, medical, knowledge test; with what each means for the dates. */
object PilotDocs {
    val FIELDS = listOf(
        "cert_type" to "Certificate (e.g. Student, Private)", "cert_num" to "Certificate number", "cert_date" to "Certificate issued (yyyy-mm-dd)",
        "ftn" to "FAA Tracking Number (IACRA)", "dob" to "Date of birth (yyyy-mm-dd)",
        "med_class" to "Medical class (1, 2, 3 or BasicMed)", "med_date" to "Medical exam date (yyyy-mm-dd)",
        "kt_date" to "Knowledge test passed (yyyy-mm-dd)", "kt_score" to "Knowledge test score (%)",
        "checkride_date" to "Checkride planned (yyyy-mm-dd)", "dpe" to "Examiner (DPE)",
    )

    private fun file(ctx: android.content.Context) = java.io.File(ctx.filesDir, "pilot_docs.json")

    fun all(ctx: android.content.Context): JSONObject = try { JSONObject(file(ctx).readText()) } catch (e: Exception) { JSONObject() }

    fun put(ctx: android.content.Context, key: String, value: String) {
        val o = all(ctx).put(key, value).put("_t", System.currentTimeMillis())
        file(ctx).writeText(o.toString())
        LogbookSync.soon(ctx)
    }

    fun replace(ctx: android.content.Context, o: JSONObject) = file(ctx).writeText(o.toString())

    private fun day(s: String?): java.util.Calendar? = try {
        LogEntry.FMT.parse(s ?: "")?.let { d -> java.util.Calendar.getInstance().apply { time = d } }
    } catch (e: Exception) { null }

    /** The last day of the calendar month [months] after a date. */
    private fun endOfMonthAfter(c: java.util.Calendar, months: Int): Long = (c.clone() as java.util.Calendar).apply {
        add(java.util.Calendar.MONTH, months + 1); set(java.util.Calendar.DAY_OF_MONTH, 1); add(java.util.Calendar.DAY_OF_MONTH, -1)
    }.timeInMillis

    /**
     * When the medical stops being valid for a private or student pilot (61.23(d)): a first, second or
     * third class exam lasts 60 calendar months under 40 at the exam, 24 from 40. Null when unknown or BasicMed.
     */
    fun medicalEnds(ctx: android.content.Context): Long? {
        val o = all(ctx)
        val exam = day(o.optString("med_date")) ?: return null
        if (o.optString("med_class").contains("basic", true)) return null
        val dob = day(o.optString("dob"))
        val ageAtExam = dob?.let { exam.get(java.util.Calendar.YEAR) - it.get(java.util.Calendar.YEAR) -
            if (exam.get(java.util.Calendar.DAY_OF_YEAR) < it.get(java.util.Calendar.DAY_OF_YEAR)) 1 else 0 }
        return endOfMonthAfter(exam, if (ageAtExam != null && ageAtExam >= 40) 24 else 60)
    }

    /** The knowledge test result counts for the practical test for 24 calendar months (61.39(a)(1)). */
    fun knowledgeTestEnds(ctx: android.content.Context): Long? = day(all(ctx).optString("kt_date"))?.let { endOfMonthAfter(it, 24) }
}
