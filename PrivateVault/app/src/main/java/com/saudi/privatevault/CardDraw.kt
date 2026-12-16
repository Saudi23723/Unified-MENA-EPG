package com.saudi.privatevault

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject

/**
 * Each card's illustration, drawn in its own request: the assistant first works out exactly what it is and how
 * it really looks, then draws it as a full SVG figure. One picture per request draws far better (and more
 * reliably) than pictures squeezed into the deck's JSON.
 */
object CardDraw {
    private const val RULES = """FIRST, THINK AND RESEARCH WHAT YOU DRAW: aviation has a huge variety of things that look different and must never be drawn as a
generic shape. Before each picture decide EXACTLY which one it is and recall how it really looks in the FAA handbooks (PHAK, AFH, AIM,
Aviation Weather Handbook AC 00-45/00-6, Instrument Flying Handbook, Chart User's Guide, Airplane Flying Handbook), then draw THAT
with the features that tell it apart. For example: clouds by genus and stage — cumulus (flat base, cauliflower top), towering cumulus,
cumulonimbus (anvil top, rain shaft, gust front), stratus (flat grey layer), nimbostratus (thick dark layer with steady rain),
stratocumulus, altocumulus, standing lenticular (smooth lens over the mountain wave with rotor below), cirrus, cirrostratus halo,
fog types (radiation fog pooled in valleys under a clear sky, advection fog rolling in from the sea); fronts with their real map
symbols; chart symbols exactly as the sectional prints them (towered/non-towered/private/seaplane bases, airspace boundaries and
their colours, MEF, obstacles); real instrument faces; real aircraft shapes (high-wing trainer, low-wing, twin, airliner, helicopter);
real people when a rule is about the pilot (a pilot with a drink for alcohol rules, a tired pilot for fatigue, a passenger briefing).
The same care for every subject — systems, aerodynamics, weather, regulations, navigation, physiology, procedures.

You draw it as ONE complete SVG, the quality of a professional aviation textbook figure:
 <svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 1600 900'> … </svg>, no scripts, no images, no external links, no fonts other than sans-serif.
 Draw with filled shapes, linearGradient / radialGradient for sky, ground, water, metal and depth, soft shadows (an ellipse under
 objects), a clean outline (stroke #2b3442, 3 to 4 px), rounded joins; real proportions and real colours (FAA sign and marking colours,
 sectional chart colours, sky blues, cloud whites and greys, terrain greens and browns). A clear focal subject, a simple background
 that sets the scene, nothing crowded; use the full 1600 x 900.
 ONLY THE PICTURE: draw the real thing — the object, the scene, the aircraft, the instrument, the chart symbol, the weather.
 NO text blocks of any kind: no tables, no step boxes, no panels, no cards, no titles, no captions, no rule or regulation text,
 no sentences, no lists. The app shows the card's table, steps and explanation itself, neatly, under the picture — never draw them.
 Words in the picture are ONLY its short labels (and real markings that belong on the object, e.g. a runway number, kept short).
 Labels: 2 to 4, each 1 to 4 words, English, font-size 38 to 46 (never smaller), font-weight 600, font-weight 600, fill #1f2a44, each on a white rounded label box (rect rx 10, fill
 white, opacity 0.92) placed in clear space, with a thin leader line (stroke #1f2a44, 2.5 px) ending on the part with a small dot.
 Each label is a <g> holding exactly one rect and one text. Before writing each label, check its box against every other label
 box you have placed: boxes must be at least 30 units apart and never overlap anything else's text; spread them around the picture
 (corners and edges), never stacked on top of each other. No label sits on a line or over a shape it does not name; no line passes
 through any label. No title inside the picture. Keep every label fully inside 1600 x 900 with 30 units of margin.
 Show cause and effect with arrows (marker-end arrowheads) and colour: red for danger, green for safe or airflow, blue for air and water.
 Use the page's numbers where a number is shown; never invent aircraft figures.
 LAYOUT: plan the picture as a grid before drawing — give every object, table and step box its own area; no panel, table, card
 or object may lie on top of another or hide part of it; every label must fit inside its box with 20 units to spare."""

    @Volatile var lastProblem = ""
    private val main = Handler(Looper.getMainLooper())
    private val busy = HashMap<String, MutableList<(String?) -> Unit>>()

    private fun keyOf(card: JSONObject) = card.optString("title") + "|" + card.optString("big")

    /** The drawing's make: drawings from before the self-check are drawn again. */
    const val REV = 3
    fun has(card: JSONObject) = card.optString("svg").contains("<svg") && card.optInt("svgv") >= REV
    fun drawing(card: JSONObject) = synchronized(busy) { busy.containsKey(keyOf(card)) }

    private fun prompt(card: JSONObject, pageText: String): String {
        val c = JSONObject(card.toString()); for (k in listOf("ink", "svg", "ar", "explain_ar", "sketch")) c.remove(k)
        return "Draw the illustration for this sketch card of an aviation study page (PPL / Instrument / CFI).\n\n" + RULES +
            "\n\nFirst think: what EXACTLY must this picture show to teach the card, and how does it really look? Then draw it." +
            "\n\nTHE CARD:\n" + c.toString().take(5000) +
            (if (pageText.isBlank()) "" else "\n\nTHE PAGE IT COMES FROM:\n" + pageText.take(5000)) +
            "\n\nReply with ONLY the SVG, from <svg to </svg>, nothing else."
    }

    /** Draws the card's picture now (not on the main thread); true when the card has one afterwards. */
    fun drawNow(ctx: Context, card: JSONObject, pageText: String): Boolean {
        if (!Gemini.hasKey(ctx)) { lastProblem = "no Gemini key"; return false }
        val text = prompt(card, pageText)
        for (attempt in 0..1) {
            val ans = try {
                Gemini.chat(ctx, listOf(Gemini.Turn(true, text)), deep = attempt == 0,
                    system = "You are a professional aviation illustrator and an expert flight instructor (CFI). You draw accurate, " +
                        "beautiful textbook figures as SVG. Reply with the SVG only.\n" + AvKnow.PRIMER) { }
            } catch (e: Exception) { null }
            val raw = ans?.text.orEmpty()
            val a = raw.indexOf("<svg"); val b = raw.lastIndexOf("</svg>")
            if (a >= 0 && b > a) {
                var svg = raw.substring(a, b + 6)
                // It looks at what it drew and corrects it, twice at most.
                for (round in 0..2) {
                    val wordy = wordy(svg)
                    if (round == 2 && !wordy) break
                    val fixed = review(ctx, card, svg, wordy) ?: break
                    if (fixed == svg && !wordy) break
                    svg = fixed
                }
                card.put("svg", svg).put("svgv", REV); return true
            }
            lastProblem = ans?.problem ?: "no drawing in the reply"
        }
        return false
    }

    /** The drawing as it really looks, as a JPEG (null when it cannot be drawn here). */
    private fun picture(svg: String): ByteArray? = try {
        val doc = com.caverock.androidsvg.SVG.getFromString(svg)
        val w = 1280; val h = 720
        doc.setDocumentWidth(w.toFloat()); doc.setDocumentHeight(h.toFloat())
        val bm = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bm); c.drawColor(0xFFFFFFFF.toInt())
        doc.renderToCanvas(c)
        val out = java.io.ByteArrayOutputStream()
        bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out); bm.recycle()
        out.toByteArray()
    } catch (e: Throwable) { null }

    /** Shows the assistant its own drawing and has it corrected; null when nothing came back. */
    /** Too many words for a picture: more than 6 pieces of text or 90 letters. */
    private fun wordy(svg: String): Boolean {
        val texts = Regex("(?is)<text[^>]*>(.*?)</text>").findAll(svg).map { it.groupValues[1].replace(Regex("<[^>]+>"), "").trim() }
            .filter { it.isNotEmpty() }.toList()
        return texts.size > 6 || texts.sumOf { it.length } > 90
    }

    private fun review(ctx: Context, card: JSONObject, svg: String, wordy: Boolean = false): String? {
        val img = picture(svg) ?: return null
        val c = JSONObject(card.toString()); for (k in listOf("ink", "svg", "ar", "explain_ar", "sketch")) c.remove(k)
        val ask = "The image is how your SVG drawing below really renders. Inspect the IMAGE closely, like a strict editor and an FAA " +
            "examiner, and list to yourself every fault:\n" +
            "1. any text touching or overlapping other text, a label box, a line, an arrow or a shape; any line or arrow crossing a word;\n" +
            "2. any text cut off at the picture's edge, or spilling out of its box or table cell;\n" +
            "3. any table whose values sit in the wrong row or column, or whose columns are not aligned;\n" +
            "4. any fact, number or term that is wrong for the card and FAA sources (PHAK, AIM, 14 CFR);\n" +
            "5. any panel, table, box or object lying on top of another or hiding part of it;\n" +
            "6. anything drawn badly or unrecognisably (aircraft, instruments, clouds, terrain), or an empty, cluttered or confusing area.\n" +
            (if (wordy) "FIRST FAULT: the picture has far too much text. Remove every table, step box, panel, title, caption and sentence; " +
                "keep only 2 to 4 short labels (1 to 4 words each). The app shows tables and steps itself.\n" else "") +
            "Then rewrite the SVG fixing every fault: move labels into clear space, shorten them, resize boxes and cells to fit, keep 30 units " +
            "from every edge, redraw what is wrong. Keep what is good. Reply with ONLY the complete corrected SVG, from <svg to </svg>.\n\n" +
            RULES + "\n\nTHE CARD:\n" + c.toString().take(4000) + "\n\nYOUR SVG:\n" + svg
        val ans = try {
            Gemini.chat(ctx, listOf(Gemini.Turn(true, ask, img)), deep = true,
                system = "You are a meticulous aviation illustrator and editor. Reply with the corrected SVG only.") { }
        } catch (e: Exception) { null } ?: return null
        val raw = ans.text.orEmpty()
        val a = raw.indexOf("<svg"); val b = raw.lastIndexOf("</svg>")
        return if (a >= 0 && b > a) raw.substring(a, b + 6) else null
    }

    /** Draws it in the background; [done] is told on the main thread. One drawing per card at a time. */
    fun draw(ctx: Context, card: JSONObject, pageText: String, done: (Boolean) -> Unit) {
        val k = keyOf(card)
        // Whoever draws it, this card takes the picture too (the deck may be held twice, here and in the background).
        val mine: (String?) -> Unit = { svg -> if (svg != null) card.put("svg", svg).put("svgv", REV); done(svg != null) }
        synchronized(busy) { busy[k]?.let { it.add(mine); return }; busy[k] = mutableListOf(mine) }
        Thread {
            val ok = try { drawNow(ctx, card, pageText) } catch (e: Exception) { false }
            val svg = if (ok) card.optString("svg") else null
            val waiting = synchronized(busy) { busy.remove(k) } ?: mutableListOf()
            main.post { for (w in waiting) w(svg) }
        }.start()
    }

    /** Every card of a deck drawn that is not yet, three at a time (not on the main thread). */
    fun drawAll(ctx: Context, deck: JSONObject, pageText: String) {
        val cards = deck.optJSONArray("cards") ?: return
        val pool = java.util.concurrent.Executors.newFixedThreadPool(3)
        for (i in 0 until cards.length()) {
            val c = cards.optJSONObject(i) ?: continue
            if (has(c)) continue
            val k = keyOf(c)
            val mine = synchronized(busy) { if (busy.containsKey(k)) false else { busy[k] = mutableListOf(); true } }
            if (!mine) continue
            pool.execute {
                val ok = try { drawNow(ctx, c, pageText) } catch (e: Exception) { false }
                val svg = if (ok) c.optString("svg") else null
                val waiting = synchronized(busy) { busy.remove(k) } ?: mutableListOf()
                main.post { for (w in waiting) w(svg) }
            }
        }
        pool.shutdown()
        try { pool.awaitTermination(10, java.util.concurrent.TimeUnit.MINUTES) } catch (e: Exception) { }
    }
}
