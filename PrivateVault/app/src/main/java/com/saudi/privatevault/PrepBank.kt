package com.saudi.privatevault

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Random

/**
 * The questions of the study book as a bank to be tested on. It is read from the book itself, so a question
 * captured a moment ago is already in it. Here too: what makes two captures the same question, how a new
 * capture is laid into the page that is already there, which questions make up a test, and when a missed
 * one comes back.
 */
object PrepBank {
    /** The private pilot airplane knowledge test (PAR) by the FAA's Airman Knowledge Testing Matrix. */
    const val REAL_COUNT = 60
    const val REAL_SECONDS = 2 * 3600
    const val PASS = 70

    /** Days until a missed question comes back: first the next day, then further apart each time it is right. */
    val STEPS = intArrayOf(1, 3, 7, 16)

    class Q(val p: JSONObject) {
        val n: String = p.optString("n")
        val text: String = p.optString("q")
        val topic: String = p.optString("t").ifEmpty { "GENERAL" }
        val acs: String = p.optString("acs").trimEnd('.')
        val at: Long = p.optLong("at")
        val choices: List<JSONObject> = p.optJSONArray("ch")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("l").isNotEmpty() } } ?: emptyList()
        val right: String = rightOf(p, choices)
        val key: String = keyOf(p)
        val figures: List<String> get() = figuresOf(p)
        /** Can be asked: two choices or more, and the right one known. */
        val askable get() = choices.size >= 2 && right.isNotEmpty()
        override fun toString() = "$n $key"
    }

    fun figuresOf(p: JSONObject): List<String> {
        val out = ArrayList<String>()
        p.optJSONArray("imgs")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotEmpty() && it != "null" }?.let(out::add) }
        p.optString("img").takeIf { it.isNotEmpty() && it != "null" && it !in out }?.let(out::add)
        return out
    }

    /** The letter of the right choice: as the bank marked them, or as its answer line says; "" when neither does. */
    private fun rightOf(p: JSONObject, ch: List<JSONObject>): String {
        ch.filter { it.optBoolean("ok") }.let { if (it.size == 1) return it[0].optString("l") }
        val a = p.optString("ans")
        return ch.firstOrNull { it.optString("l").equals(a, true) }?.optString("l") ?: ""
    }

    // ---- the same question or another

    /** The words alone: how a page was spaced, or its little pictures, do not make another question of it. */
    fun norm(t: String): String {
        val sb = StringBuilder()
        for (c0 in t.lowercase()) { val c = if (c0 == '−' || c0 == '–') '-' else c0
            if (c in 'a'..'z' || c in '0'..'9' || c == '.' || c == '-' || c == '°') sb.append(c) }
        return sb.toString().trim('.', '-')
    }

    private fun drawn(p: JSONObject) = p.optString("q").any { InlineArt.has(it) } ||
        (p.optJSONArray("ch")?.let { a -> (0 until a.length()).any { i -> val t = a.optJSONObject(i)?.optString("t").orEmpty(); norm(t).isEmpty() || t.any { InlineArt.has(it) } } } ?: false)

    private fun choice(p: JSONObject, l: String): String? = p.optJSONArray("ch")?.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("l").equals(l, true) } }?.let { norm(StudyParse.choiceOnly(it.optString("t"))) }

    /** What a question is known by, whatever happens to its place in the book. */
    fun keyOf(p: JSONObject): String {
        val t = norm(p.optString("q")) + "|" + choice(p, "A").orEmpty().take(60) + if (drawn(p)) "|" + p.optString("n") else ""
        var h = -3750763034362895579L
        for (c in t) { h = h xor c.code.toLong(); h *= 1099511628211L }
        return java.lang.Long.toHexString(h)
    }

    /** Whether [a] and [b] are two captures of one question. */
    fun same(a: JSONObject, b: JSONObject): Boolean {
        if (a.optString("kind") != "qa" || b.optString("kind") != "qa") return false
        val qa = norm(a.optString("q")); val qb = norm(b.optString("q"))
        if (qa.length < 8 || qb.length < 8) return false
        val na = a.optString("n"); val nb = b.optString("n")
        val numbered = na.isNotEmpty() && na == nb && StudyParse.name(a.optString("unit")) == StudyParse.name(b.optString("unit"))
        if (qa != qb) {
            // An earlier capture that lost the end of the question: the same number, and the one begins the other.
            if (!numbered || minOf(qa.length, qb.length) < 40 || !(qa.startsWith(qb) || qb.startsWith(qa))) return false
        }
        // Pictures cannot be told apart by words: there the number decides.
        if (drawn(a) || drawn(b)) return numbered
        var met = 0
        for (l in listOf("A", "B", "C", "D")) {
            val x = choice(a, l) ?: continue; val y = choice(b, l) ?: continue
            if (x != y && !(x.length >= 4 && y.startsWith(x)) && !(y.length >= 4 && x.startsWith(y))) return false
            met++
        }
        return met > 0 || numbered
    }

    /** The pilot's own pictures of a page: the bank's page written over ("ink_…"), and the explanation written by hand ("note_…"). */
    fun handOf(p: JSONObject): List<String> = p.optJSONArray("mine")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() && it != "null" } } ?: emptyList()

    /** Where in [pages] the question of [p] is already kept, or -1. */
    fun find(pages: JSONArray, p: JSONObject): Int = (pages.length() - 1 downTo 0).firstOrNull { i -> pages.optJSONObject(i)?.let { same(it, p) } == true } ?: -1

    /**
     * A new capture [now] of the question kept as [old], in the place of the old one: the bank's words, choices,
     * reasons and figures as just read; the pilot's drawings, note, subject and saved explanations as they were.
     * [shape] gives a figure's height over its width, so that what was drawn on it goes with it to the new picture.
     */
    fun merge(old: JSONObject, now: JSONObject, shape: (String) -> Double = { 0.0 }): JSONObject {
        val out = JSONObject(old.toString())
        for (k in listOf("q", "n", "ans", "why", "wx", "acs", "src", "unit", "sub", "head", "u", "inl", "bid", "of")) {
            val v = now.opt(k) ?: continue
            if (v == JSONObject.NULL || v.toString().isEmpty()) continue
            // What was cut short this time does not take the place of the whole.
            if (k == "q" && norm(v.toString()).length < norm(old.optString("q")).length) continue
            out.put(k, v)
        }
        val was = old.optJSONArray("ch") ?: JSONArray(); val new = now.optJSONArray("ch") ?: JSONArray()
        // The pictures among the words are numbered page by page: choices and pictures are always taken together.
        val cut = norm(now.optString("q")).length < norm(old.optString("q")).length
        val fromNew = new.length() >= was.length() && new.length() > 0 && !(cut && (drawn(old) || drawn(now)))
        if (fromNew) {
            val list = JSONArray()
            for (i in 0 until new.length()) {
                val c = JSONObject(new.getJSONObject(i).toString())
                val o = (0 until was.length()).mapNotNull { was.optJSONObject(it) }.firstOrNull { it.optString("l") == c.optString("l") }
                if (o != null) {
                    if (c.optString("why").isEmpty() && o.optString("why").none { InlineArt.has(it) }) for (k in listOf("why", "wx")) if (o.has(k)) c.put(k, o.get(k))
                    if (c.optString("vid").isEmpty()) for (k in listOf("vid", "vidName")) if (o.has(k)) c.put(k, o.get(k))
                    if (!c.has("ok") && o.has("ok") && now.optString("ans").isEmpty()) c.put("ok", o.get("ok"))
                }
                list.put(c)
            }
            out.put("ch", list)
        } else for (k in listOf("q", "ans", "why", "wx", "inl")) if (old.has(k)) out.put(k, old.get(k)) else out.remove(k)
        // Figures.
        val fNew = figuresOf(now); val fOld = figuresOf(old)
        if (fNew.isNotEmpty()) {
            val stay = ArrayList<String>()
            for (ink in listOf("kink", "fink")) {
                val marks = out.optJSONObject(ink) ?: continue
                for (f in marks.keys().asSequence().toList()) {
                    if (f in fNew || f !in fOld) continue
                    val a = shape(f)
                    val to = fNew.firstOrNull { a > 0 && !marks.has(it) && Math.abs(shape(it) / a - 1) < 0.02 }
                    if (to != null) { marks.put(to, marks.get(f)); marks.remove(f) } else if (f !in stay) stay.add(f)
                }
            }
            out.put("imgs", JSONArray(fNew + stay))
            out.put("img", now.opt("img") ?: JSONObject.NULL)
            out.put("figk", now.optJSONObject("figk") ?: JSONObject())
        }
        val e0 = old.optString("e").trim(); val e1 = now.optString("e").trim()
        out.put("e", if (e1.isEmpty() || e0.contains(e1)) e0 else if (e0.isEmpty()) e1 else "$e0\n$e1")
        // What was written over the bank's page and beside it, each time.
        val pics = handOf(old) + handOf(now).filter { it !in handOf(old) }
        if (pics.isNotEmpty()) out.put("mine", JSONArray(pics))
        out.put("at", old.optLong("at"))
        return out
    }

    /** Pages kept more than once: for each question, the places of its copies, oldest first. */
    fun copies(pages: JSONArray): List<List<Int>> {
        val by = LinkedHashMap<String, MutableList<Int>>()
        for (i in 0 until pages.length()) {
            val p = pages.optJSONObject(i) ?: continue
            if (p.optString("kind") != "qa") continue
            by.getOrPut(norm(p.optString("q")).take(40)) { ArrayList() }.add(i)
        }
        val out = ArrayList<List<Int>>()
        for (l in by.values) {
            val left = l.sortedBy { pages.getJSONObject(it).optLong("at") }.toMutableList()
            while (left.size > 1) {
                val a = left.removeAt(0); val g = left.filter { same(pages.getJSONObject(a), pages.getJSONObject(it)) }
                if (g.isNotEmpty()) { out.add(listOf(a) + g); left.removeAll(g) }
            }
        }
        return out
    }

    // ---- the bank

    /** Every question of the book that can be asked, each once, the newest copy of it. */
    fun bank(pages: JSONArray): List<Q> = saved(pages).filter { it.askable }

    /** Every question of the book, each once, whether or not its answer is known. */
    fun saved(pages: JSONArray): List<Q> {
        val skip = copies(pages).flatMap { it.dropLast(1) }.toSet()
        val out = ArrayList<Q>()
        for (i in 0 until pages.length()) {
            if (i in skip) continue
            val p = pages.optJSONObject(i) ?: continue
            if (p.optString("kind") != "qa") continue
            try { StudyParse.mend(p) } catch (e: Exception) { }
            out.add(Q(p))
        }
        return out.sortedBy { !it.askable }.distinctBy { it.key }
    }

    /**
     * [count] questions out of [bank], each subject in the measure it has there; within a subject the ones
     * asked least often come first, and otherwise by lot.
     */
    fun draw(bank: List<Q>, count: Int, rnd: Random, asked: (Q) -> Int = { 0 }): List<Q> {
        if (bank.size <= count) return bank.shuffled(rnd)
        val by = bank.groupBy { it.topic }.mapValues { (_, l) -> l.shuffled(rnd).sortedBy(asked) }
        val share = by.mapValues { (_, l) -> l.size * count.toDouble() / bank.size }
        val take = share.mapValues { Math.floor(it.value).toInt() }.toMutableMap()
        var left = count - take.values.sum()
        for ((t, _) in share.entries.sortedByDescending { it.value - Math.floor(it.value) }) if (left > 0 && take[t]!! < by[t]!!.size) { take[t] = take[t]!! + 1; left-- }
        return by.flatMap { (t, l) -> l.take(take[t]!!) }.shuffled(rnd)
    }

    fun percent(right: Int, of: Int) = if (of == 0) 0 else Math.round(right * 100.0 / of).toInt()

    // ---- coming back

    fun day(now: Long, plus: Int): Long = Calendar.getInstance().apply {
        timeInMillis = now; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.DAY_OF_YEAR, plus)
    }.timeInMillis

    /** One answer put into what is known of a question: how often asked, how often right, and when it is asked again. */
    fun answer(s: JSONObject, ok: Boolean, now: Long): JSONObject {
        s.put("n", s.optInt("n") + 1).put("at", now).put("last", if (ok) 1 else 0)
        if (ok) s.put("ok", s.optInt("ok") + 1)
        if (!ok) { s.put("box", 0).put("due", day(now, STEPS[0])); s.remove("fixed") }
        else if (s.has("due") && now >= s.optLong("due")) {
            val b = s.optInt("box") + 1
            if (b >= STEPS.size) { s.remove("box"); s.remove("due"); s.put("fixed", now) } else s.put("box", b).put("due", day(now, STEPS[b]))
        }
        return s
    }

    // ---- finding

    class Hit(val i: Int, val p: JSONObject, val where: String)

    /** The pages that have every word of [ask], or whose question number it is; numbers first, then the question's own words. */
    fun search(pages: JSONArray, ask: String, most: Int = 80): List<Hit> {
        val q = ask.trim().lowercase(); if (q.isEmpty()) return emptyList()
        val num = q.removePrefix("#").removePrefix("q").trim().takeIf { it.isNotEmpty() && it.all { c -> c.isDigit() } }
        val words = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val first = ArrayList<Hit>(); val second = ArrayList<Hit>(); val third = ArrayList<Hit>()
        for (i in 0 until pages.length()) {
            val p = pages.optJSONObject(i) ?: continue
            if (num != null && p.optString("n") == num) { first.add(Hit(i, p, "n")); continue }
            if (num != null && num.length < 3) continue
            val main = InlineArt.plain(p.optString("q") + " " + p.optString("head"), p.optJSONArray("inl")).lowercase()
            if (words.all { main.contains(it) }) { second.add(Hit(i, p, "q")); continue }
            val rest = StringBuilder(main).append(' ').append(p.optString("why")).append(' ').append(p.optString("e")).append(' ').append(p.optString("acs")).append(' ')
                .append(p.optString("unit")).append(' ').append(p.optString("sub")).append(' ').append(p.optString("t"))
            p.optJSONArray("ch")?.let { a -> for (k in 0 until a.length()) a.optJSONObject(k)?.let { rest.append(' ').append(it.optString("t")).append(' ').append(it.optString("why")) } }
            p.optJSONArray("plist")?.let { a -> for (k in 0 until a.length()) rest.append(' ').append(a.optJSONObject(k)?.optString("t").orEmpty()) }
            p.optJSONArray("pts")?.let { a -> for (k in 0 until a.length()) rest.append(' ').append(a.optString(k)) }
            val low = rest.toString().lowercase()
            if (words.all { low.contains(it) }) third.add(Hit(i, p, "x"))
        }
        return (first + second + third).take(most)
    }
}
