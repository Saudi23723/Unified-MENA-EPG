package com.saudi.privatevault

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What the listener is asked, and what is made of its answers. Nothing here touches the phone, so all of it can be tried at a desk. */
object NoteText {
    /** Why a model did not answer: wait a minute, its day is used, the key has no use of it, the key is refused, Google is busy, it is gone, else. */
    enum class No(val said: String) { MINUTE("too many at once"), DAY("today's share used"), NONE("not in the free plan"), KEY("key refused"), BUSY("busy"), GONE("no longer offered"), OTHER("refused") }

    /** What Google's refusal means, and after how many seconds it says to ask again. */
    fun refusal(code: Int, msg: String): Pair<No, Int> {
        if (code == 401 || code == 403 || (code == 400 && msg.contains("API key", true))) return No.KEY to 0
        if (code == 404) return No.GONE to 0
        if (code >= 500) return No.BUSY to 0
        if (code != 429) return No.OTHER to 0
        if (Regex("(?i)prepay|credits? (are|is|have)|spend(ing)? (cap|limit)").containsMatchIn(msg)) return No.OTHER to 0
        if (Regex("limit: 0(?![\\d.])|\"quotaValue\"\\s*:\\s*\"0\"").containsMatchIn(msg)) return No.NONE to 0
        val s = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)|retry in (\\d+)").find(msg)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] }.toIntOrNull() }
        return if (msg.contains("PerDay") || (s != null && s > 75)) No.DAY to 0 else No.MINUTE to (s ?: 20)
    }

    /** What to tell the pilot when no model answered. [no]: each model's reason, [net]: the line itself failed. */
    fun stopped(no: Map<String, No>, net: Boolean, said: String): String {
        val open = no.values.filter { it != No.GONE && it != No.NONE }
        val head = when {
            No.KEY in open && open.all { it == No.KEY } -> "Google refused the Gemini key. Check it and try again."
            net -> "The internet dropped. What is done is kept: tap to go on."
            No.OTHER in open -> "Gemini could not answer: ${said.ifBlank { "no reason given" }}"
            No.MINUTE in open || No.BUSY in open -> "Gemini is busy right now. What is done is kept: go on in a few minutes."
            No.DAY in open -> "Today's free share of Gemini is used up. What is done is kept: tap to go on tomorrow."
            No.NONE in no.values -> "Google gives this key no free use of Gemini. Check its plan in Google AI Studio."
            else -> "Gemini could not answer. Try again later." }
        return head + if (no.isEmpty() || No.KEY in open) "" else "\n" + no.entries.joinToString(" · ") { "${it.key.removePrefix("gemini-")}: ${it.value.said}" }
    }

    /** "3:07", "01:03:07.5" or 187.5, in seconds; NaN when it is none of these. */
    fun secs(v: Any?): Double = when (v) {
        is Number -> v.toDouble()
        is String -> { val p = v.trim().replace(',', '.').split(':').map { it.toDoubleOrNull() }
            if (p.isEmpty() || p.size > 3 || p.any { it == null }) Double.NaN else p.fold(0.0) { a, x -> a * 60 + x!! } }
        else -> Double.NaN
    }

    /** The JSON object in an answer, whatever was written around it; null when there is none or it was cut off. */
    fun obj(s: String): JSONObject? {
        // Some models leave the outer braces away and answer with the bare list.
        val q = s.indexOf('['); if (q >= 0 && q < s.indexOf('{')) try { JSONArray(s.substring(q, s.lastIndexOf(']') + 1)).let { return JSONObject().put("lines", it).put("figs", it).put("fixes", it) } } catch (e: Exception) { return null }
        val f = s.indexOf('{'); val l = s.lastIndexOf('}'); if (f < 0 || l < f) return null
        return try { JSONObject(s.substring(f, l + 1)) } catch (e: JSONException) { null } }

    private fun strings(a: JSONArray?) = a?.let { (0 until it.length()).map { i -> it.optString(i).trim() }.filter { s -> s.isNotEmpty() && s != "null" } } ?: emptyList()

    /**
     * The lines of one piece of the sound, [from] seconds into the video and [len] long: in order, inside the piece,
     * without the stutter these models fall into (the same line over and over).
     */
    fun lines(o: JSONObject, from: Double, len: Double): List<NoteLine> {
        fun JSONObject.any(vararg k: String): Any? = k.firstNotNullOfOrNull { opt(it)?.takeIf { v -> v != JSONObject.NULL } }
        // The list goes by other names too, now and then.
        val a = o.optJSONArray("lines") ?: o.keys().asSequence().mapNotNull { o.optJSONArray(it) }.firstOrNull { it.optJSONObject(0)?.any("en", "text", "transcript", "line") != null } ?: return emptyList(); val out = ArrayList<NoteLine>(); var at = 0.0; var again = 0
        for (i in 0 until a.length()) {
            val x = a.optJSONObject(i) ?: continue; val en = x.any("en", "text", "transcript", "line")?.toString().orEmpty().trim(); if (en.isEmpty() || en == "null") continue
            var t = secs(x.any("t", "start")); if (t.isNaN()) t = at; t = t.coerceIn(at, len); var e = secs(x.any("e", "end")); if (e.isNaN() || e <= t) e = t + maxOf(1.5, en.length / 15.0); e = minOf(e, len + 1)
            again = if (out.isNotEmpty() && out.last().en.equals(en, true)) again + 1 else 0
            if (again >= 2) continue
            out += NoteLine(from + t, from + maxOf(e, t + 0.5), en, x.optString("ar").trim().let { if (it == "null") "" else it }, strings(x.optJSONArray("unsure")).toMutableList()); at = t
        }
        // A line ends where the next begins, at the latest.
        return out.mapIndexed { i, l -> val n = out.getOrNull(i + 1); if (n != null && l.e > n.t && n.t > l.t) NoteLine(l.t, n.t, l.en, l.ar, l.unsure) else l }
    }

    private val WORDS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
        "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety", "hundred", "thousand", "niner", "half", "left", "right", "not", "never", "above", "below")
    private val NUM = Regex("\\d[\\d,]*(?:\\.\\d+)?|[A-Za-z]+")
    /** The words where a slip changes the meaning: numbers, left and right, not, above and below. */
    private fun facts(s: String) = NUM.findAll(s).map { it.value }.filter { it[0].isDigit() || it.lowercase() in WORDS }.toList()
    private fun norm(w: String): String { val x = w.lowercase().replace(",", ""); val i = WORDS.indexOf(x)
        return when { x == "niner" -> "9"; i in 0..20 -> "$i"; i in 21..27 -> "${(i - 18) * 10}"; else -> x } }

    /** "Forty-five" heard as words and written as 45 is the same thing. */
    private fun tens(s: String) = Regex("(?i)\\b(twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)[- ](one|two|three|four|five|six|seven|eight|nine)\\b").replace(s) { "${norm(it.groupValues[1]).toInt() + norm(it.groupValues[2]).toInt()}" }

    /** Marks in [b], the second hearing, each number or turning word that the first hearing [a] did not have near that time. */
    fun doubt(a: List<NoteLine>, b: List<NoteLine>) {
        for (l in b) { val near = a.filter { it.e >= l.t - 8 && it.t <= l.e + 8 }.flatMap { facts(tens(it.en)) }.map(::norm).toSet()
            for (w in facts(tens(l.en))) if (norm(w) !in near && l.unsure.none { it.equals(w, true) }) l.unsure += w }
    }

    /** Changes one value in the sheet: "sections[2].en". Only what is there already, and only a text or a number. */
    fun patch(s: JSONObject, path: String, now: Any?): Boolean {
        val keys = Regex("[A-Za-z]+|\\d+").findAll(path).map { it.value }.toList(); if (keys.isEmpty() || now == null || now == JSONObject.NULL || now is JSONObject || now is JSONArray) return false
        var o: Any? = s
        for (k in keys.dropLast(1)) o = when (o) { is JSONObject -> o.opt(k); is JSONArray -> o.opt(k.toIntOrNull() ?: return false); else -> return false }
        val k = keys.last()
        return when (o) {
            is JSONObject -> { val was = o.opt(k); if (was is String || was is Number) { o.put(k, if (was is Number && now is String) now.toDoubleOrNull() ?: return false else now); true } else false }
            is JSONArray -> { val i = k.toIntOrNull(); if (i != null && i < o.length() && (o.opt(i) is String || o.opt(i) is Number)) { o.put(i, now); true } else false }
            else -> false
        }
    }

    fun json(l: List<NoteLine>) = JSONArray().apply { for (x in l) put(JSONObject().put("t", x.t).put("e", x.e).put("en", x.en).put("ar", x.ar).put("unsure", JSONArray(x.unsure))) }
    fun read(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }.map { NoteLine(it.getDouble("t"), it.getDouble("e"), it.getString("en"), it.optString("ar"), strings(it.optJSONArray("unsure")).toMutableList()) }
    /** The captions the player shows, in milliseconds. */
    fun cues(l: List<NoteLine>) = JSONArray().apply { for (x in l) put(JSONObject().put("s", (x.t * 1000).toLong()).put("e", (x.e * 1000).toLong()).put("en", x.en).put("ar", x.ar)) }
    fun plain(l: List<NoteLine>) = l.joinToString("\n") { "[${NoteSheet.clock(it.t)}] ${it.en}" + if (it.unsure.isEmpty()) "" else "  (not clear: ${it.unsure.joinToString(", ")})" }

    // ---- what is asked ----

    private const val SHAPE = "Answer with JSON only: {\"lines\":[{\"t\":\"M:SS\",\"e\":\"M:SS\",\"en\":\"…\""
    fun first(terms: String) = "This is a piece of the sound of a flight-training video. Write down every word that is spoken, exactly, in the language spoken, from the first second to the last. " +
        "One line per sentence, at most about 14 words a line. t and e are when the line starts and ends, counted from the start of THIS piece of sound. " +
        "Do not summarise, do not add, do not correct the speaker. Write numbers, speeds, headings, frequencies and call signs exactly as said, in figures. " +
        "When a word is not clear, write your best hearing and put that word in \"unsure\"; never invent. No line for music or silence. If nobody speaks, lines is empty.\n" +
        "Words to expect: $terms\nAirplanes and equipment to expect: ${NoteCraft.COMMON}\n$SHAPE,\"unsure\":[\"…\"]}]}"

    fun second(draft: List<NoteLine>, from: Double) = "Below is a first draft of what is said in this sound. Listen to the whole sound again and compare it with the draft word by word. " +
        "Put right every word that was heard wrong, add what was left out, take out what is not said, and set the times right. Be strictest with numbers, units, left/right, above/below, not/never, airplane names, V-speeds, regulations and aviation terms. " +
        "The pictures are from the video at the times written above them: use what is written on the screen to spell names and terms, but write only what is SAID. " +
        "Keep a word in \"unsure\" only when it is still not clear after listening again.\n" +
        "In \"ar\" give the meaning of the line in clear, simple Arabic for a Jordanian student pilot. Keep the aviation term itself in English inside the Arabic (stall, yoke, flaps, heading), and all numbers in figures with their units in English.\n" +
        "In \"shows\" list the pictures that show a drawing, a diagram, a chart or an instrument worth keeping in study notes, not a face or a title: {\"t\":\"M:SS\",\"what\":\"…\"}.\n" +
        "$SHAPE,\"ar\":\"…\",\"unsure\":[]}],\"shows\":[]}\n\nDRAFT:\n" + draft.joinToString("\n") { "[${NoteSheet.clock(it.t - from)}-${NoteSheet.clock(it.e - from)}] ${it.en}" }

    fun sheet(name: String, long: Double, lines: List<NoteLine>, shows: List<Pair<Double, String>>, figures: String, tasks: String, terms: String) = """
You are a careful flight instructor and textbook editor. Turn what was said in this video into study notes that a student pilot (PPL, FAA) can learn from without the video. Think it through before you write.

RULES
- Teach what the video teaches, all of it, in the video's own order. Do not add topics it does not touch. You may explain WHY where the speaker skipped it.
- Everything must be right by FAA sources (PHAK, AFH, AIM, 14 CFR, ACS). Where the speaker says something that is wrong or out of date by those, teach the right thing and list it under "careful" with the source. If you are not certain that it is wrong, leave it out of "careful".
- Never invent a number. Speeds, weights and limits of an airplane only if the speaker gives them, and say that the POH decides.
- "en": simple, short English sentences. **bold** for a key term, ==yellow== for the one thing to remember in the section. "ar": the same idea explained in warm, simple Jordanian Arabic, 1 to 3 sentences, with the aviation terms kept in English and numbers in figures.
- One section for each idea (4 to 14 of them, by the length of the video). "t" is where in the video it is explained.
- "fig": the id of the ONE figure from the list below that shows exactly this idea, or "" when none does. Never use an id that is not in the list, never the same one twice. If no figure fits and one of the video's own pictures does, give its time in "frame", else -1.
- "steps" only for a procedure; "table" only when a comparison is clearer in one; "formula" only when there is one, in plain text with × ÷ √ ², never LaTeX.
- "problems": the calculations in the video, and 1 to 4 more of the same kind when the topic is one a pilot calculates (performance, wind, weight and balance, time, speed, distance, fuel, turns, altitudes). None if the topic has no calculation. Each step has "expr", the sum in plain figures that a calculator can work out (+ - * / ^ sqrt( ) sin( ) cos( ) tan( ) atan( ), angles in degrees, no units, no letters, no = sign), and "value", its result. Work it out twice.
- "aircraft": every airplane that the speaker names, by its full name, and what was said about it. "terms": every aviation term a student may not know, with a definition true to the FAA's.
- "check": 3 to 8 questions that test understanding, with short answers.
- "acs": only codes from the list below that this video really teaches.

JSON ONLY, in this shape:
{"title":"","level":"Private Pilot","acs":[],"goal":"one sentence","goalAr":"","numbers":[{"v":"45° ±5°","what":"bank"}],
"sections":[{"h":"","t":"M:SS","en":"","ar":"","fig":"","frame":-1,"formula":"","steps":[],"table":{"head":[],"rows":[[]]}}],
"problems":[{"q":"","t":"M:SS","steps":[{"say":"","expr":"","value":0,"unit":""}],"ar":""}],
"careful":[{"t":"M:SS","said":"","right":"","src":""}],
"check":[{"q":"","a":""}],"remember":"one line in Arabic","terms":[{"en":"","ar":"","def":""}],"aircraft":[{"name":"","said":"","t":"M:SS"}]}
"numbers": the 2 to 4 figures of this lesson to know by heart, or empty.

ACS CODES: $tasks

THE APP'S OWN DICTIONARY (use these spellings): $terms

FIGURES (id|what it shows|shape):
$figures

PICTURES IN THE VIDEO: ${if (shows.isEmpty()) "none" else shows.joinToString("; ") { "${it.first.toInt()} = ${it.second}" }}

THE VIDEO "$name", ${NoteSheet.clock(long)} long, as said:
${plain(lines)}
""".trim()

    fun review(s: JSONObject, lines: List<NoteLine>, sums: List<String>) = "You are checking study notes for a student pilot before they are printed. Compare them with what was said in the video and with FAA sources (PHAK, AFH, AIM, 14 CFR, ACS). " +
        "Look for: anything wrong or unsafe, a number or unit that differs from the video without being listed under careful, a claim that neither the video nor the FAA makes, a figure that does not show what its section says, an Arabic explanation that does not say the same as the English. Do not polish the style.\n" +
        (if (sums.isEmpty()) "" else "THESE SUMS ARE WRONG and must be put right (fix the expr, the value, or the number in the text):\n" + sums.joinToString("\n") + "\n") +
        "Answer with JSON only: {\"fixes\":[{\"path\":\"sections[2].en\",\"now\":\"the whole new value\",\"why\":\"…\"}]}. fixes is empty when all is right. A path leads to one text or number that is there already; to take out a wrong figure, set its fig to \"\".\n\nNOTES:\n$s\n\nAS SAID:\n${plain(lines)}"

    /** Times written as M:SS become seconds, so that the page can count on them. */
    /** Asks for the figures of a lesson that has none. */
    fun pictures(s: JSONObject, figures: String): String { val a = s.optJSONArray("sections") ?: JSONArray()
        return "These are the sections of a flight lesson, and a list of figures from the FAA's handbooks and a pilot textbook. For each section choose the ONE figure that helps a student see its idea. " +
            "Leave a section out when no figure really shows it: a wrong picture is worse than none. Never the same figure twice, never an id that is not in the list.\n" +
            "Answer with JSON only: {\"figs\":[{\"section\":0,\"fig\":\"P5-34\"}]}\n\nSECTIONS:\n" + (0 until a.length()).joinToString("\n") { i -> "$i. ${a.optJSONObject(i)?.optString("h")}: ${a.optJSONObject(i)?.optString("en")?.take(300)?.replace('\n', ' ')}" } +
            "\n\nFIGURES (id|what it shows|shape):\n$figures" }
    /** Puts the figures chosen in their sections; only ones that exist, and each once. */
    fun place(s: JSONObject, o: JSONObject, known: Set<String>): Int { val a = o.optJSONArray("figs") ?: return 0; val used = HashSet<String>(); val secs = s.optJSONArray("sections") ?: return 0; var n = 0
        for (i in 0 until a.length()) { val x = a.optJSONObject(i) ?: continue; val id = x.optString("fig"); val sec = secs.optJSONObject(x.optInt("section", -1)) ?: continue
            if (id in known && sec.optString("fig").isBlank() && used.add(id)) { sec.put("fig", id); n++ } }
        return n }

    fun settle(s: JSONObject): JSONObject { for (k in listOf("sections", "problems", "careful", "aircraft")) s.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { o ->
        o.put("t", secs(o.opt("t")).let { if (it.isNaN()) -1.0 else it }); if (o.has("frame")) o.put("frame", secs(o.opt("frame")).let { if (it.isNaN()) -1.0 else it }) } }; return s }
}
