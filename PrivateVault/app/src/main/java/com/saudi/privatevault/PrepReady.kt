package com.saudi.privatevault

import android.content.Context

/**
 * How ready each task of the Private Pilot ACS (FAA-S-ACS-6C, airplane single-engine land) is, red, yellow or
 * green, from what the pilot has really done: the questions of that task answered, the maneuver practiced, the
 * instructor's open notes, and whether it was flown to the standard with the instructor. The app never says
 * a maneuver is flown well enough: only the pilot, with the instructor, marks that.
 */
object PrepReady {
    /** [flown]: judged in the air; otherwise by what the pilot knows. [book]: its maneuvers in the maneuver book. */
    class Task(val acs: String, val title: String, val flown: Boolean, val book: List<Int> = emptyList(), val man: List<String> = emptyList())

    val AREAS: List<Pair<String, List<Task>>> = listOf(
        "Preflight preparation" to listOf(
            Task("PA.I.A", "Pilot qualifications", false), Task("PA.I.B", "Airworthiness requirements", false), Task("PA.I.C", "Weather information", false),
            Task("PA.I.D", "Cross-country flight planning", false), Task("PA.I.E", "National airspace system", false), Task("PA.I.F", "Performance and limitations", false),
            Task("PA.I.G", "Operation of systems", false), Task("PA.I.H", "Human factors", false)),
        "Preflight procedures" to listOf(
            Task("PA.II.A", "Preflight assessment", true, listOf(1)), Task("PA.II.B", "Flight deck management", true, listOf(34)), Task("PA.II.C", "Engine starting", true, listOf(2)),
            Task("PA.II.D", "Taxiing", true, listOf(3)), Task("PA.II.F", "Before takeoff check", true, listOf(4))),
        "Airport operations" to listOf(
            Task("PA.III.A", "Communications, light signals and runway lighting", true, listOf(35)), Task("PA.III.B", "Traffic patterns", true, listOf(12), listOf("pattern"))),
        "Takeoffs, landings and go-arounds" to listOf(
            Task("PA.IV.A", "Normal takeoff and climb", true, listOf(10, 11), listOf("normal_to", "xwind_to")), Task("PA.IV.B", "Normal approach and landing", true, listOf(13, 16), listOf("normal_ldg", "xwind_ldg")),
            Task("PA.IV.C", "Soft-field takeoff and climb", true, listOf(30), listOf("soft_to")), Task("PA.IV.D", "Soft-field approach and landing", true, listOf(31), listOf("soft_ldg")),
            Task("PA.IV.E", "Short-field takeoff and maximum performance climb", true, listOf(28), listOf("short_to")), Task("PA.IV.F", "Short-field approach and landing", true, listOf(29), listOf("short_ldg")),
            Task("PA.IV.M", "Forward slip to a landing", true, listOf(14), listOf("slip")), Task("PA.IV.N", "Go-around / rejected landing", true, listOf(15), listOf("go_around"))),
        "Performance and ground reference maneuvers" to listOf(
            Task("PA.V.A", "Steep turns", true, listOf(24), listOf("steep")), Task("PA.V.B", "Ground reference maneuvers", true, listOf(25, 26, 27), listOf("rect", "sturns", "tap"))),
        "Navigation" to listOf(
            Task("PA.VI.A", "Pilotage and dead reckoning", true, listOf(36)), Task("PA.VI.B", "Navigation systems and radar services", true, listOf(37)),
            Task("PA.VI.C", "Diversion", true, listOf(38)), Task("PA.VI.D", "Lost procedures", true, listOf(39))),
        "Slow flight and stalls" to listOf(
            Task("PA.VII.A", "Maneuvering during slow flight", true, listOf(20), listOf("slow")), Task("PA.VII.B", "Power-off stalls", true, listOf(21), listOf("stall_off")),
            Task("PA.VII.C", "Power-on stalls", true, listOf(22), listOf("stall_on")), Task("PA.VII.D", "Spin awareness", false, listOf(23))),
        "Basic instrument maneuvers" to listOf(
            Task("PA.VIII.A", "Straight-and-level flight", true, listOf(32)), Task("PA.VIII.B", "Constant airspeed climbs", true, listOf(32), listOf("climb")),
            Task("PA.VIII.C", "Constant airspeed descents", true, listOf(32), listOf("descent")), Task("PA.VIII.D", "Turns to headings", true, listOf(32), listOf("turns")),
            Task("PA.VIII.E", "Recovery from unusual flight attitudes", true, listOf(32), listOf("unusual_high", "unusual_low")), Task("PA.VIII.F", "Radio, navigation systems and radar services", true, listOf(37))),
        "Emergency operations" to listOf(
            Task("PA.IX.A", "Emergency descent", true, listOf(18), listOf("emer_desc")), Task("PA.IX.B", "Emergency approach and landing (simulated)", true, listOf(19), listOf("emer")),
            Task("PA.IX.C", "Systems and equipment malfunctions", true, listOf(17)), Task("PA.IX.D", "Emergency equipment and survival gear", false, listOf(40))),
        "Night, and after landing" to listOf(
            Task("PA.XI.A", "Night operations", false, listOf(33)), Task("PA.XII.A", "After landing, parking and securing", true, listOf(5))),
    )
    val TASKS get() = AREAS.flatMap { it.second }

    /** The ACS task of a question: "PA.I.E" of PA.I.E.K2; where the bank printed no code, by its subject. */
    fun taskOf(q: PrepBank.Q): String {
        val p = q.acs.split('.')
        if (p.size >= 3 && p[0] == "PA") return p.take(3).joinToString(".")
        if (q.acs.isNotEmpty()) return ""
        return when (q.topic) {
            "AIRSPACE" -> "PA.I.E"; "WEATHER" -> "PA.I.C"; "REGULATIONS" -> "PA.I.A"; "PERFORMANCE", "WEIGHT & BALANCE", "AERODYNAMICS" -> "PA.I.F"
            "SYSTEMS" -> "PA.I.G"; "AEROMEDICAL" -> "PA.I.H"; "NAVIGATION" -> "PA.VI.B"; "PATTERN & RADIO" -> "PA.III.B"; "STALLS" -> "PA.VII.D"
            "EMERGENCIES" -> "PA.IX.C"; else -> ""
        }
    }

    const val RED = 0; const val YELLOW = 1; const val GREEN = 2
    class State(val task: Task, val level: Int, val why: List<String>, val qs: List<PrepBank.Q>)

    fun signed(ctx: Context, t: Task) = PrepStore.obj(ctx, "signed").optLong(t.acs)
    fun sign(ctx: Context, t: Task, on: Boolean) {
        val o = PrepStore.obj(ctx, "signed"); if (on) o.put(t.acs, System.currentTimeMillis()) else o.remove(t.acs); PrepStore.save(ctx) }

    fun all(ctx: Context, b: PrepStore.Book): List<State> { val by = b.qs.groupBy { taskOf(it) }; return TASKS.map { of(ctx, it, by[it.acs] ?: emptyList()) } }

    fun of(ctx: Context, t: Task, qs: List<PrepBank.Q>): State {
        val why = ArrayList<String>(); val levels = ArrayList<Int>()
        if (qs.isNotEmpty()) {
            val asked = qs.filter { PrepStore.asked(ctx, it) > 0 }; val right = asked.count { PrepStore.knows(ctx, it) }
            val pct = PrepBank.percent(right, asked.size); val need = minOf(qs.size, maxOf(5, qs.size * 3 / 10))
            levels.add(if (asked.isEmpty() || (asked.size >= 3 && pct < 60)) RED else if (asked.size >= need && pct >= 80) GREEN else YELLOW)
            why.add(if (asked.isEmpty()) "${qs.size} questions, none answered yet"
                else "$pct% of ${asked.size} answered right" + if (asked.size < need) ", ${need - asked.size} more to answer" else if (pct < 80) ", 80% for green" else "")
        }
        OralBank.ALL.filter { it.acs == t.acs }.let { l -> if (l.any { Oral.mark(ctx, it) != null }) why.add("${Oral.good(ctx, l)} of ${PrepUi.s(l.size, "oral question")} answered well") }
        if (t.flown || qs.isEmpty()) {
            val prefs = VaultLock.prefs(ctx)
            val notes = t.book.sumOf { PrepStore.notes(ctx, it, openOnly = true).size }
            val chair = t.man.sumOf { PrepStore.chair(ctx, it)?.optInt("n") ?: 0 } + t.book.sumOf { PrepStore.chair(ctx, "b$it")?.optInt("n") ?: 0 }
            val graded = PrepStore.grades(ctx).filter { it.optString("acs") == t.acs }
            val done = t.man.any { prefs.getBoolean("man_done_$it", false) }; val read = t.book.any { prefs.getBoolean("jepp_read_$it", false) }
            val ok = signed(ctx, t) > 0
            levels.add(if (ok && notes == 0) GREEN else if (ok || done || chair > 0 || read || graded.isNotEmpty()) YELLOW else RED)
            if (notes > 0) why.add(if (notes == 1) "1 open note from your instructor" else "$notes open notes from your instructor")
            if (ok) why.add(if (t.flown) "Flown to the ACS standard with your instructor" else "Explained without notes")
            else why.add(if (t.flown) "Not yet marked as flown to the standard" else "Not yet marked as explained without notes")
            graded.firstOrNull()?.let { why.add("Last GPS check: " + if (it.optBoolean("pass")) "inside the limits" else "outside a limit") }
            if (chair > 0) why.add("Chair flown $chair×"); if (done) why.add("Marked as practiced"); if (read && !done && chair == 0) why.add("Read in the book")
        }
        return State(t, levels.minOrNull() ?: RED, why, qs)
    }
}
