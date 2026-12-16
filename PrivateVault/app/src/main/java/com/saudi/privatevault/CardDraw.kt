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
 NO WORDS IN THE SVG: no <text> at all, no labels, no label boxes, no leader lines, no tables, panels, cards, titles, captions,
 checklists, clipboards or documents with writing, no signs or banners with sentences. The only <text> allowed is a real marking
 of 1 to 4 characters that belongs on the object (a runway number "27", a taxiway letter "B", a sign legend "A3", "N"). The app
 adds the labels itself, neatly, so they never overlap — and shows the card's table, steps and explanation under the picture.
 For an exam question NEVER draw the question, its answer choices or check marks: draw the real-world thing the question is about
 (the radar display, the VASI lights seen from the cockpit, the passengers sharing the bill, the aircraft in the weather).
 Show cause and effect with arrows (marker-end arrowheads) and colour: red for danger, green for safe or airflow, blue for air and water.
 Never invent aircraft figures. Plan the picture as a clear composition: every object in its own area, nothing lying on top of
 another or hiding part of it, the subject large and centred, the edges (top 120 units, sides 60) kept calm for the app's labels.

THE LABELS: right after </svg>, write ONE line:
LABELS: [{"t":"Severe storm cell","x":1250,"y":610},{"t":"20 NM clearance","x":1480,"y":330}]
2 to 5 labels, each 1 to 4 words (at most 28 characters), naming the parts that teach the card; x,y is the exact point ON that
part in the 1600 x 900 viewBox (the app draws a dot there and a leader line to the label). Two labels never name the same point."""

    @Volatile var lastProblem = ""
    private val main = Handler(Looper.getMainLooper())
    private val busy = HashMap<String, MutableList<(String?) -> Unit>>()

    private fun keyOf(card: JSONObject) = card.optString("title") + "|" + card.optString("big")

    /** The drawing's make: drawings from before the self-check are drawn again. */
    const val REV = 4
    fun has(card: JSONObject) = card.optString("svg").contains("<svg") && card.optInt("svgv") >= REV
    fun drawing(card: JSONObject) = synchronized(busy) { busy.containsKey(keyOf(card)) }

    private fun prompt(card: JSONObject, pageText: String): String {
        val c = JSONObject(card.toString()); for (k in listOf("ink", "svg", "ar", "explain_ar", "sketch")) c.remove(k)
        return "Draw the illustration for this sketch card of an aviation study page (PPL / Instrument / CFI).\n\n" + RULES +
            "\n\nFirst think: what EXACTLY must this picture show to teach the card, and how does it really look? Then draw it." +
            "\n\nTHE CARD:\n" + c.toString().take(5000) +
            (if (pageText.isBlank()) "" else "\n\nTHE PAGE IT COMES FROM:\n" + pageText.take(5000)) +
            "\n\nReply with ONLY the SVG, from <svg to </svg>, then the LABELS line, nothing else."
    }

    /** Draws the card's picture now (not on the main thread); true when the card has one afterwards. */
    fun drawNow(ctx: Context, card: JSONObject, pageText: String): Boolean {
        if (!Gemini.hasKey(ctx)) { lastProblem = "no Gemini key"; return false }
        val text = prompt(card, pageText)
        for (attempt in 0..1) {
            val ans = try {
                Gemini.chat(ctx, listOf(Gemini.Turn(true, text)), deep = attempt == 0,
                    system = "You are a professional aviation illustrator and an expert flight instructor (CFI). You draw accurate, " +
                        "beautiful textbook figures as SVG. Reply with the SVG and its LABELS line only.\n" + AvKnow.PRIMER) { }
            } catch (e: Exception) { null }
            var got = split(ans?.text.orEmpty())
            if (got != null) {
                // It looks at what it drew and corrects it, twice at most.
                for (round in 0..1) {
                    val fixed = review(ctx, card, got!!) ?: break
                    if (fixed.first == got.first) break
                    got = fixed
                }
                card.put("svg", finish(got!!)).put("svgv", REV); return true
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

    /** A reply split into the picture (its words taken out) and its labels; null when it holds no SVG. */
    private fun split(raw: String): Pair<String, org.json.JSONArray>? {
        val a = raw.indexOf("<svg"); val b = raw.lastIndexOf("</svg>")
        if (a < 0 || b <= a) return null
        var svg = raw.substring(a, b + 6)
        // Words longer than a marking come out: the app sets the labels itself, so nothing overlaps.
        svg = svg.replace(Regex("(?is)<text\\b[^>]*>(.*?)</text>")) { m ->
            if (m.groupValues[1].replace(Regex("<[^>]+>"), "").trim().length > 4) "" else m.value }
        svg = svg.replace(Regex("(?is)<desc\\s+id=['\"]labels['\"][^>]*>.*?</desc>"), "")
        val vb = Regex("viewBox\\s*=\\s*['\"]\\s*([-\\d.]+)[\\s,]+([-\\d.]+)[\\s,]+([\\d.]+)[\\s,]+([\\d.]+)").find(svg)
        val w = vb?.groupValues?.get(3)?.toDoubleOrNull() ?: 1600.0; val h = vb?.groupValues?.get(4)?.toDoubleOrNull() ?: 900.0
        val out = org.json.JSONArray()
        val after = raw.substring(b + 6)
        val la = after.indexOf('['); val lb = after.lastIndexOf(']')
        if (la >= 0 && lb > la) try {
            val arr = org.json.JSONArray(after.substring(la, lb + 1))
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val t = o.optString("t").trim().take(40)
                val x = o.optDouble("x", Double.NaN); val y = o.optDouble("y", Double.NaN)
                if (t.isEmpty() || x.isNaN() || y.isNaN()) continue
                out.put(JSONObject().put("t", t).put("x", x.coerceIn(0.0, w)).put("y", y.coerceIn(0.0, h)))
                if (out.length() == 5) break
            }
        } catch (e: Exception) { }
        return svg to out
    }

    /** The picture with its labels kept inside it, for the app to lay out when it shows it. */
    private fun finish(p: Pair<String, org.json.JSONArray>): String {
        val (svg, labels) = p
        if (labels.length() == 0) return svg
        val esc = labels.toString().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val open = svg.indexOf('>', svg.indexOf("<svg"))
        return svg.substring(0, open + 1) + "<desc id='labels'>" + esc + "</desc>" + svg.substring(open + 1)
    }

    /** Shows the assistant its own drawing and has it corrected; null when nothing came back. */
    private fun review(ctx: Context, card: JSONObject, got: Pair<String, org.json.JSONArray>): Pair<String, org.json.JSONArray>? {
        val img = picture(got.first) ?: return null
        val c = JSONObject(card.toString()); for (k in listOf("ink", "svg", "ar", "explain_ar", "sketch")) c.remove(k)
        val ask = "The image is how your SVG drawing below really renders (the app has removed any words you wrote; it adds the " +
            "labels itself at the points you gave). Inspect the IMAGE closely, like a strict editor and an FAA examiner, and list to " +
            "yourself every fault:\n" +
            "1. anything drawn badly, wrongly or unrecognisably (aircraft, instruments, lights, clouds, terrain, chart symbols, people);\n" +
            "2. any fact that is wrong for the card and FAA sources (PHAK, AIM, 14 CFR) — colours, shapes, positions, directions;\n" +
            "3. anything that relied on words and now makes no sense without them (empty boxes, blank signs, clipboards, answer lists): " +
            "remove it or show the idea by drawing;\n" +
            "4. objects lying on top of one another, a cluttered or empty area, a subject too small;\n" +
            "5. a label point that is not exactly on the part it names.\n" +
            "Then rewrite the SVG fixing every fault, keeping what is good, and write the LABELS line again.\n\n" +
            RULES + "\n\nTHE CARD:\n" + c.toString().take(4000) + "\n\nYOUR SVG:\n" + got.first + "\nLABELS: " + got.second
        val ans = try {
            Gemini.chat(ctx, listOf(Gemini.Turn(true, ask, img)), deep = true,
                system = "You are a meticulous aviation illustrator and editor. Reply with the corrected SVG and its LABELS line only.") { }
        } catch (e: Exception) { null } ?: return null
        val fixed = split(ans.text.orEmpty()) ?: return null
        return if (fixed.second.length() == 0) fixed.first to got.second else fixed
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
