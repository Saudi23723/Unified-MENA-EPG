package com.saudi.privatevault

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * Each page added to the study book is studied in the background: first the thorough lesson on it
 * (kept with the page, folded away until asked for), then its sketch cards drawn from that lesson, so
 * both are ready the moment they are tapped. One page at a time, in the order they were added.
 */
object CardPrep {
    private const val KEY = "study_book_pages"
    private val main = Handler(Looper.getMainLooper())
    private val busy = HashSet<Long>()
    private val line = ArrayDeque<Long>()
    private var running = false
    private val waiters = HashMap<Long, (JSONObject?) -> Unit>()

    /** The reader, while it is open: a field written to a page in the background, for its own copy of the book. */
    var onField: ((Long, String, Any) -> Unit)? = null

    /** How every explanation is written: plain formulas, and Arabic that reads as a textbook does. */
    const val WRITING = "\n\nWRITING RULES: write every formula in plain text with its words written out, e.g. " +
        "'Fuel volume = excess weight ÷ 6 lb per gallon' — never LaTeX, never underscores or subscripts such as W_excess. " +
        "When writing Arabic: fluent, professional Modern Standard Arabic as in a published Arabic aviation textbook, never a " +
        "word-for-word translation; each FAA term in English in brackets right after its Arabic term the first time, e.g. " +
        "زاوية الهجوم (angle of attack); numbers, units, frequencies and references written in English characters, each in " +
        "its own brackets or on its own, e.g. (108.0 MHz), (14 CFR 91.171), (±4°); never put English words in the middle of an " +
        "Arabic phrase apart from the terms."

    fun thoroughPrompt(qa: Boolean, pageText: String): String =
        "Write a thorough study lesson on this page, in the style of a professional ground-school textbook " +
            "(FAA PHAK / AFH level): formal, precise and well organised, with no casual language, no stories and no filler. " +
            "Sections in this order, each with short paragraphs or bullets. Each starts with a heading line that is ONLY the " +
            "heading's name as given here, never the guidance after the colon: " +
            "'## Overview': what the topic is and why it matters to a pilot; " +
            "'## Principle': the underlying theory or rule, developed step by step, with the reason for each step; " +
            "'## Terms and values': each term and number on the page defined, with where each value comes from; " +
            "'## Practical application': how it appears in flight operations, and the consequence of getting it wrong; " +
            "'## Common errors': the usual misconceptions and test traps, and how to distinguish them; " +
            (if (qa) "'## This question': why the correct answer is correct and why each other choice is incorrect; " else "") +
            "'## Related topics': links to other PPL, Instrument and CFI material; " +
            "'## Self-check': three questions, each followed by its answer; " +
            "'## Terms': key terms, each an English term, a dash, then its Arabic aviation term. " +
            "Cite sources (PHAK chapter, AIM paragraph, 14 CFR section) where they apply. " +
            "Keep the book's facts and numbers exactly; never contradict the book.\n\n" + WRITING + "\n\n" + pageText

    fun pageText(p: JSONObject): String {
        StudyParse.mend(p)
        val sb = StringBuilder()
        if (p.optString("kind") == "qa") {
            sb.append("QUESTION: ").append(p.optString("q")).append("\n")
            val ans = p.optString("ans")
            p.optJSONArray("ch")?.let { ch -> for (k in 0 until ch.length()) {
                val o = ch.optJSONObject(k) ?: continue
                val right = if (o.has("ok")) o.optBoolean("ok") else o.optString("l").equals(ans, true)
                sb.append(o.optString("l")).append(". ").append(StudyParse.choiceOnly(o.optString("t")))
                if (ans.isNotEmpty() || o.has("ok")) sb.append(if (right) "   [CORRECT]" else "   [WRONG]")
                sb.append("\n")
                if (o.optString("why").isNotEmpty()) sb.append("   Book's reason: ").append(o.optString("why")).append("\n")
            } }
            if (p.optString("why").isNotEmpty()) sb.append("BOOK'S EXPLANATION: ").append(p.optString("why")).append("\n")
        } else {
            sb.append(p.optString("head")).append("\n")
            val pl = p.optJSONArray("plist")
            if (pl != null) for (k in 0 until pl.length()) pl.optJSONObject(k)?.let { o ->
                if (o.has("t")) sb.append("  ".repeat(o.optInt("d"))).append(o.optString("m")).append(" ").append(o.optString("t")).append("\n")
                o.optJSONArray("tb")?.let { rs -> for (r in 0 until rs.length()) rs.optJSONArray(r)?.let { row ->
                    sb.append((0 until row.length()).joinToString("  |  ") { row.optJSONObject(it)?.optString("t").orEmpty() }).append("\n") } }
            } else sb.append(p.optString("q"))
        }
        listOf("unit", "sub", "acs", "src").forEach { k -> p.optString(k).takeIf { it.isNotEmpty() }?.let { sb.append(k.uppercase()).append(": ").append(it).append("\n") } }
        return InlineArt.plain(sb.toString(), p.optJSONArray("inl")).take(12000)
    }


    fun isBusy(at: Long) = at != 0L && busy.contains(at)

    /** [go] gets the page's cards (or null) when they are done. */
    fun whenDone(at: Long, go: (JSONObject?) -> Unit) { waiters[at] = go }

    /** Studies the page added at [at] in the background; [force] draws its cards again even if it has them. */
    fun queue(ctx: Context, at: Long, force: Boolean = false) {
        if (at == 0L || !Gemini.hasKey(ctx) || busy.contains(at)) return
        busy.add(at)
        line.addLast(at)
        if (force) forced.add(at)
        next(ctx.applicationContext)
    }
    private val forced = HashSet<Long>()

    private fun next(ctx: Context) {
        if (running) return
        val at = line.removeFirstOrNull() ?: return
        running = true
        val force = forced.remove(at)
        Thread { work(ctx, at, force) }.start()
    }

    private fun find(ctx: Context, at: Long): JSONObject? {
        val pages = try { JSONArray(VaultLock.prefs(ctx).getString(KEY, "[]")) } catch (e: Exception) { return null }
        for (i in 0 until pages.length()) pages.optJSONObject(i)?.let { if (it.optLong("at") == at) return it }
        return null
    }

    /** Writes [fields] into the page, in the saved book and in the open reader's copy. On the main thread. */
    private fun put(ctx: Context, at: Long, fields: Map<String, Any>) {
        val prefs = VaultLock.prefs(ctx)
        val pages = try { JSONArray(prefs.getString(KEY, "[]")) } catch (e: Exception) { return }
        for (i in 0 until pages.length()) pages.optJSONObject(i)?.let { p ->
            if (p.optLong("at") == at) { for ((k, v) in fields) p.put(k, v); prefs.edit().putString(KEY, pages.toString()).apply() }
        }
        for ((k, v) in fields) onField?.invoke(at, k, v)
    }

    private fun work(ctx: Context, at: Long, force: Boolean) {
        var deck: JSONObject? = null
        try {
            val p = find(ctx, at)
            if (p != null) {
                val text = pageText(p)
                val qa = p.optString("kind") == "qa"
                var deep = if (p.optInt("deepv") >= StudyBookReaderActivity.AI_V) p.optString("deep") else ""
                if (deep.isBlank()) {
                    val ans = try {
                        Gemini.chat(ctx, listOf(Gemini.Turn(true, thoroughPrompt(qa, text))), deep = true,
                            system = Gemini.system(ctx) + "\n" + AvKnow.PRIMER) { }
                    } catch (e: Exception) { null }
                    deep = ans?.text.orEmpty()
                    if (deep.isNotBlank()) {
                        val d = deep
                        main.post { put(ctx, at, mapOf("deep" to d, "deepv" to StudyBookReaderActivity.AI_V, "deepbg" to true)) }
                    }
                }
                val have = p.optJSONObject("cards")?.takeIf { it.optInt("v") >= SketchCards.V }
                deck = if (have != null && !force) have else SketchCards.makeNow(ctx, text, deep)
                if (deck != null && deck !== have) {
                    val dk = deck!!
                    main.post { put(ctx, at, mapOf("cards" to dk)) }
                    // Then each card's illustration, so the pictures are ready when the cards open.
                    try { CardDraw.drawAll(ctx, dk, text) } catch (e: Exception) { }
                    main.post { put(ctx, at, mapOf("cards" to dk)) }
                }
            }
        } catch (e: Exception) { deck = null }
        val done = deck
        main.post {
            busy.remove(at)
            running = false
            waiters.remove(at)?.invoke(done)
            next(ctx)
        }
    }
}
