package com.saudi.privatevault

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A page explained as a short story of sketch cards: each card one big idea, drawn line by line in
 * blue ink on a ruled notebook page the way a teacher sketches it, with a few plain lines under the
 * drawing and the idea said simply. No voice, no film: a drawing and its explanation, accurate and
 * easy to keep. Cards can be starred into the pilot's own deck.
 */
object SketchCards {
    /** The way cards are made now; older ones are made again. */
    const val V = 11
    private const val SAVED = "sb_cards_saved"

    private const val INK = 0xFF1F3AA8.toInt()
    private const val RED = 0xFFC8283C.toInt()
    private const val GREEN = 0xFF1E7B45.toInt()
    private const val BLACK = 0xFF23262B.toInt()
    private const val PURPLE = 0xFF7B3FA0.toInt()
    private const val ORANGE = 0xFFE0661B.toInt()
    private const val TEAL = 0xFF0E8C8C.toInt()
    private const val BROWN = 0xFF8A5A2B.toInt()
    private const val PAPER = 0xFFFBFAF4.toInt()
    private const val RULE = 0xFFB9CBE6.toInt()
    private const val MARGIN = 0xFFE7A1A8.toInt()
    private const val HIGHLIGHT = 0x77FFE14D

    @Volatile var lastProblem = ""

    /** The pen's colours on white paper: 32, in families, light to dark. */
    val PAPER_INKS = intArrayOf(
        0xFF1F3AA8.toInt(), 0xFF2D7FF9.toInt(), 0xFF64D2FF.toInt(), 0xFF0A84FF.toInt(), 0xFF5E5CE6.toInt(), 0xFF3A2D9C.toInt(), 0xFF00C7BE.toInt(), 0xFF0E8C8C.toInt(),
        0xFF1E7B45.toInt(), 0xFF30D158.toInt(), 0xFFB4F000.toInt(), 0xFF6B8E23.toInt(), 0xFFFFD60A.toInt(), 0xFFF2C200.toInt(), 0xFFFFB800.toInt(), 0xFFFF9F0A.toInt(),
        0xFFE0661B.toInt(), 0xFFFF6B3D.toInt(), 0xFFFF375F.toInt(), 0xFFC8283C.toInt(), 0xFF8B0000.toInt(), 0xFFFF6FD8.toInt(), 0xFFD63384.toInt(), 0xFFBF5AF2.toInt(),
        0xFF7B3FA0.toInt(), 0xFFA2845E.toInt(), 0xFF8A5A2B.toInt(), 0xFF5D4037.toInt(), 0xFF8E8E93.toInt(), 0xFF48484A.toInt(), 0xFF23262B.toInt(), 0xFF000000.toInt(),
    )

    /** What makes a deck: how to teach it, every drawing the app can make, and the rules for words and Arabic. */
    private const val CRAFT = """THINK LIKE THE BEST AVIATION ILLUSTRATOR AND CFI: before each card, decide what picture a great textbook would print to make
this idea obvious — the REAL thing, drawn the way it really looks and works: a battery, alternator and bus wired together; the real runway
markings in their real colours; the real airport signs; the wind sock; the propeller blade at its angle; the traffic pattern from above.
Never a generic gauge, a box with words in it, or a few lines with labels when a real object explains it better. A drawing must teach
MORE than the page's own figure: show cause and effect, what the pilot sees and what the pilot does.

THE STORY: 4 to 7 cards, in order, together covering EVERYTHING on the page (every definition, rule, number and figure):
 card 1 — the big picture; middle cards — one idea per card (a calculation worked step by step with the page's own numbers);
 ONE card is the PRACTICAL APPLICATION: a real flight situation drawn correctly and accurately (e.g. taxiing to runway 22 and stopping
 before the solid lines; the wind cone and segmented circle seen on arrival), with what the pilot sees, decides and does;
 last card — what to remember, and the exam traps.

EACH CARD (clear English, correct FAA terms):
 "title": 2 to 5 words;
 "big": the big idea in ONE sentence;
 "ar": the same big idea in one Arabic sentence;
 "explain": 4 to 7 sentences that teach it properly — what it is, how it works and WHY, how a pilot uses it, what goes wrong if
            it is misunderstood. Precise and detailed, no filler;
 "explain_ar": the same full explanation in Arabic (4 to 7 sentences) — see ARABIC below;
 "steps": only for a calculation or procedure — the ordered steps with the page's numbers, e.g. "1. …", "2. …";
 "notes": 1 to 3 short exam facts or traps (exact values from the page);
 "simple": one line "in plain words" — an everyday comparison;
 "remember": optional real, correct memory aid;
 "sketch": an exact scene or instrument from the list below, when the card is about one; otherwise [];
 "table": only when a comparison, a set of minimums or a rule with numbers is clearer as a table —
          {"head":["…","…"],"rows":[["…","…"],…]}, 2 to 4 columns, at most 6 rows, each cell a few words or a number
          (exact values from the page / FAA); omit it otherwise;
 "draw": 1 to 3 sentences — the illustration for this card (every card has one): what it shows, from what view, the parts to
        label. Be specific and correct (see DRAW).

DRAW: in "draw", say exactly WHICH thing the picture shows and how it really looks (which cloud genus, which fog type, which chart
symbol, which aircraft type, which sign, the pilot himself for a rule about the pilot) — the illustrator draws from it.

THE SKETCH — the app draws these SCENES, SIGNS and INSTRUMENTS exactly right, in their real colours, with their own labels. ALWAYS use
one when the idea is about it; never build them yourself from circles, lines and numbers:
 {"k":"altitudes","msl":5500,"terrain":2000,"pressure":6000,"density":8000}  true (MSL) and absolute (AGL) altitude over sea level and
    the ground; "pressure" adds the standard datum plane and pressure altitude; "density" adds density altitude. Omit what the card
    does not teach. Use the page's numbers, or simple round example numbers.
 {"k":"forces","pitch":0,"path":0,"lift":1,"weight":1,"thrust":1,"drag":1}  the four forces (path = climb angle; the four values are
    relative arrow lengths, e.g. "thrust":1.3,"drag":1 for accelerating)
 {"k":"airfoil","aoa":6,"stall":false}  wing section, chord line, relative wind, angle of attack, lift; "stall":true shows separation
 {"k":"pattern","dir":"left","rwy":"09","alt":1000}  traffic pattern seen from above with all legs and the 45° entry
 {"k":"gyro","show":"rigidity"|"precession"}  a gyroscope: rigidity in space (gimbals, fixed axis) or precession (force felt 90° on)
 {"k":"pitotstatic"}  pitot tube and static port and which of ASI, ALT, VSI each one feeds
 {"k":"groundeffect"}  the wing within one wingspan of the ground: downwash, wingtip vortices, lift tilt, induced drag
 {"k":"electrical","show":"normal"|"charging"|"discharging"|"altfail"}  battery, master switch, alternator, ammeter, bus bar, circuit
    breakers and loads, wired as they really are; the ammeter shows charge or discharge; "altfail" crosses the alternator out
 {"k":"prop","show":"pitch"}  constant-speed propeller: blade angle at low pitch / high RPM against high pitch / low RPM
 {"k":"powerchange"}  throttle, propeller and mixture levers in their real colours and the order to move them to add or reduce power
 {"k":"runwaymarks","num":"22","displaced":true,"blastpad":true}  a runway from above with its real markings: blast pad chevrons,
    demarcation bar, displaced-threshold arrows, threshold bar, threshold stripes, runway number, centreline, aiming point
 {"k":"holdshort","rwy":"4-22","twy":"A","ils":false}  a taxiway meeting a runway: the four yellow hold lines (solid on the taxiway side,
    dashed on the runway side), the red runway holding position sign, the location sign, an aeroplane holding short
 {"k":"signs","items":[{"type":"mandatory","t":"4-22"},{"type":"location","t":"A"},{"type":"direction","t":"← B"},{"type":"destination","t":"22 →"},
    {"type":"distance","t":"3"},{"type":"info","t":"…"},{"type":"noentry"},{"type":"ending"},{"type":"rwyboundary"},{"type":"ilsboundary"},
    {"type":"ils","t":"ILS"}]}  airport signs in their real colours (each item may add "c":"caption"; an item may be "parts":[…] for a sign array)
 {"k":"segmentedcircle","rwy":["9-27"],"wind":300,"right":["27"]}  segmented circle from above: wind cone showing the wind, landing strip
    indicators, L-shaped traffic pattern indicators (right traffic for the runways in "right", left for the rest), and the runway to use
 {"k":"windsock","kt":10}  a wind sock on its pole at that wind speed (fully out at 15 kt or more)
 {"k":"crosswind","rwy":26,"wind":315,"kt":15}  a runway from above with the wind arrow and its headwind and crosswind parts, worked out
 {"k":"turncoord","x":…,"y":…,"r":0.32,"rate":1,"ball":0}  turn coordinator (rate 1 = standard-rate right turn, -1 left; ball -1..1)
 {"k":"altimeter","x":0.3,"y":0.5,"r":0.32,"alt":4500,"set":"29.92"}  three-pointer altimeter showing that exact altitude
 {"k":"airspeed","x":…,"y":…,"r":0.32,"v":95,"vso":40,"vfe":85,"vs1":48,"vno":127,"vne":160}  arcs only from the page's own speeds
 {"k":"attitude","x":…,"y":…,"r":0.32,"pitch":5,"bank":20}   {"k":"heading","x":…,"y":…,"r":0.32,"hdg":270}
 {"k":"vsi","x":…,"y":…,"r":0.32,"fpm":500}   {"k":"gauge","x":…,"y":…,"r":0.3,"min":0,"max":100,"v":60,"t":"unit"} (e.g. manifold
    pressure in "Hg, tachometer in RPM, ammeter, oil pressure; only the page's numbers)
 A scene fills the whole sketch unless it has "box":[x1,y1,x2,y2]. Two instruments side by side: x 0.27 and 0.73, r 0.3.
Then add 2 to 5 CALLOUTS that explain the parts — the app places the words where they are clear and draws the arrow:
 {"k":"note","t":"short explanation (2 to 7 words)","to":"plane"}   "to" is a named spot, or [x,y] in the box
 named spots: altitudes: plane, sea, ground, true, absolute, sdp, pressure, density; forces: lift, weight, thrust, drag, cg;
 airfoil: le, te, chord, upper, lower, lift, aoa, wind; gyro: rotor, axis, gimbal, spin, force, precession;
 pitotstatic: pitot, static, asi, alt, vsi; turncoord: turncoord, ball, wings; groundeffect: high, low, downwash, vortex, lift, lowlift, ground;
 pattern: runway, upwind, crosswind, downwind, base, final, entry; electrical: battery, master, alternator, ammeter, bus, breakers, loads;
 prop: lowpitch, highpitch; powerchange: throttle, prop, mixture; runwaymarks: blastpad, demarcation, displaced, arrows,
 thresholdbar, threshold, number, centerline, aiming, landing; holdshort: solid, dashed, sign, location, runway, taxiway, plane;
 segmentedcircle: cone, circle, strip, indicator, runway; windsock: sock, pole; crosswind: wind, headwind, crosswind, runway;
 instruments: altimeter, 100s, 1000s, 10000s, kollsman, airspeed, vso, vfe, vs1, vno, vne, attitude, horizon, miniature, bank,
 heading, lubber, vsi, gauge.
WORDS AND LINES NEVER CROSS: no arrow or line may pass through words; never write a label on a line or inside a shape it does not fit
 in; put explanations in CALLOUTS (notes), which the app places clear of the drawing. Labels are short (2 to 6 words).
Colour with meaning — any item may add "c": "red" (key point, warning, danger), "green" (correct, safe, airflow), "purple",
"orange", "teal", "brown" (terrain) or "black"; use 3 or more colours on a card so the parts stand apart. Text or a note may add "hl":true.

ACCURACY FIRST: every fact, number, unit and term must match the page and FAA sources (PHAK, AFH, AIM, 14 CFR); use the page's
own numbers; never invent aircraft figures. If the page shows a figure, teach what it shows, correctly. Check each drawing: is every
height measured from the right reference, is every instrument reading exactly the value in the text, is every colour the real one?

ARABIC ("ar", "explain_ar"): fluent, professional Modern Standard Arabic, as written by an Arabic-speaking flight instructor in a
published textbook — natural sentences, correct grammar, never word-for-word. Each FAA term in English in brackets right after its
Arabic term the first time, e.g. «زاوية الهجوم (angle of attack)». Numbers, units, frequencies and references in English characters,
each in its own brackets, e.g. (108.0 MHz), (14 CFR 91.171), (±4°). No English words in the middle of an Arabic phrase except terms.
FORMULAS in plain text with the words written out: "Fuel = excess weight ÷ 6 lb per gal" — never LaTeX, underscores or subscripts.

Reply with ONLY this JSON, no prose, no code fences:
{"title":"…","cards":[{"title":"…","big":"…","ar":"…","explain":"…","explain_ar":"…","steps":["…"],"notes":["…"],"simple":"…","remember":"…","table":{"head":["…"],"rows":[["…"]]},"draw":"…","sketch":[…]}]}"""

    private fun prompt(pageText: String, deep: String): String {
        val lesson = if (deep.isBlank()) "" else "\n\nTHE THOROUGH LESSON ON THIS PAGE (use it for depth, facts and the practical application; " +
            "the page itself is the authority where they differ):\n" + deep.take(9000)
        return "Explain this study page as a short story of SKETCH CARDS, the way an excellent flight instructor (CFI) teaches it with a pen: " +
            "THE DRAWING IS THE EXPLANATION, and the text under it explains it precisely and in detail.\n\n" + CRAFT +
            "\n\nTHE PAGE:\n" + pageText + lesson
    }

    /** The pilot pressed Improve: the deck goes back with the page, to be made better than it was. */
    private fun improvePrompt(deck: JSONObject, pageText: String, deep: String): String {
        val plain = JSONObject(deck.toString())
        plain.optJSONArray("cards")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.remove("ink") }
        return "The pilot pressed IMPROVE on these sketch cards because they want them BETTER than this. Review every card as a strict " +
            "examiner, an expert CFI and a professional illustrator, and rewrite the whole deck: fix every factual error; replace any weak, " +
            "wrong or generic drawing with the right real-world picture: think again about EXACTLY what it is and how it really looks, and draw " +
            "the illustration again ('draw') far richer, more correct and more specific, or use an exact scene below; remove any line or " +
            "arrow that crosses words, and any label written on a line or squeezed into a shape; make each explanation deeper, clearer and more " +
            "precise; fix every Arabic sentence that is awkward, literal or wrong; make sure one card is an accurate practical application. Keep " +
            "the same number of cards in the same order unless a card is wrong or missing.\n\n" + CRAFT +
            "\n\nTHE CARDS AS THEY ARE NOW:\n" + plain.toString().take(14000) +
            (if (pageText.isBlank()) "" else "\n\nTHE PAGE:\n$pageText") +
            (if (deep.isBlank()) "" else "\n\nTHE THOROUGH LESSON ON THIS PAGE:\n" + deep.take(7000))
    }

    private fun parse(raw: String?): JSONObject? {
        if (raw.isNullOrBlank()) return null
        val clean = mend(raw.replace("```json", "").replace("```", ""))
        val a = clean.indexOf('{'); val b = clean.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        try {
            JSONObject(clean.substring(a, b + 1)).takeIf { (it.optJSONArray("cards")?.length() ?: 0) > 0 }?.let { return it }
        } catch (e: Exception) { }
        // A reply cut short or with a slip in it: every card that is whole is kept.
        val at = clean.indexOf("\"cards\""); if (at < 0) return null
        val open = clean.indexOf('[', at); if (open < 0) return null
        val cards = JSONArray()
        var i = open + 1
        while (i < clean.length) {
            val start = clean.indexOf('{', i); if (start < 0) break
            val end = closing(clean, start); if (end < 0) break
            try { cards.put(JSONObject(clean.substring(start, end + 1))) } catch (e: Exception) { }
            i = end + 1
            val next = clean.indexOfFirst(i) { it == ',' || it == ']' }
            if (next < 0 || clean[next] == ']') break
        }
        if (cards.length() == 0) return null
        val title = Regex("\"title\"\\s*:\\s*\"([^\"]*)\"").find(clean.substring(0, at))?.groupValues?.get(1).orEmpty()
        return JSONObject().put("title", title).put("cards", cards)
    }

    private inline fun String.indexOfFirst(from: Int, ok: (Char) -> Boolean): Int {
        for (k in from until length) if (ok(this[k])) return k
        return -1
    }

    /** Where the object opened at [start] closes, minding strings; -1 when it never does. */
    private fun closing(t: String, start: Int): Int {
        var depth = 0; var inStr = false; var esc = false
        for (k in start until t.length) {
            val ch = t[k]
            if (inStr) { if (esc) esc = false else if (ch == '\\') esc = true else if (ch == '"') inStr = false; continue }
            when (ch) { '"' -> inStr = true; '{', '[' -> depth++; '}', ']' -> { depth--; if (depth == 0) return k } }
        }
        return -1
    }

    /** Line breaks and tabs written raw inside strings escaped, and commas before a closing bracket dropped. */
    private fun mend(t: String): String {
        val sb = StringBuilder(t.length + 64)
        var inStr = false; var esc = false
        for (ch in t) {
            if (inStr) {
                when {
                    esc -> { esc = false; sb.append(ch) }
                    ch == '\\' -> { esc = true; sb.append(ch) }
                    ch == '"' -> { inStr = false; sb.append(ch) }
                    ch == '\n' -> sb.append("\\n")
                    ch == '\r' -> {}
                    ch == '\t' -> sb.append(' ')
                    else -> sb.append(ch)
                }
            } else { if (ch == '"') inStr = true; sb.append(ch) }
        }
        return sb.toString().replace(Regex(",\\s*([}\\]])"), "$1")
    }

    /** Asks for a deck and reads it: the careful model first, the quick one if that fails. Not on the main thread. */
    private fun ask(ctx: Context, text: String): JSONObject? {
        var deck: JSONObject? = null
        for (attempt in 0..1) {
            val ans = try {
                Gemini.chat(ctx, listOf(Gemini.Turn(true, text)), deep = attempt == 0,
                    system = "You are a precise flight instructor (CFI) and a professional aviation illustrator who teaches with exact drawings. " +
                        "Reply with JSON only.\n" + AvKnow.PRIMER) { }
            } catch (e: Exception) { null }
            deck = parse(ans?.text)
            if (deck != null) break
            lastProblem = ans?.problem ?: "the reply could not be read"
        }
        deck?.put("v", V)?.put("ar", false)
        return deck
    }

    /** The cards for a page, made now (not on the main thread), from the page and its thorough lesson. */
    fun makeNow(ctx: Context, pageText: String, deep: String = ""): JSONObject? =
        if (!Gemini.hasKey(ctx)) null else ask(ctx, prompt(pageText, deep))

    /** Makes the cards for a page in the background; [done] gets them (or null) on the main thread. */
    fun make(ctx: Context, pageText: String, deep: String = "", done: (JSONObject?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        if (!Gemini.hasKey(ctx)) { done(null); return }
        Thread { val deck = makeNow(ctx, pageText, deep); main.post { done(deck) } }.start()
    }

    /** The deck made better, on the pilot's asking; [done] gets the new one (or null) on the main thread. */
    fun improve(ctx: Context, deck: JSONObject, pageText: String, deep: String, done: (JSONObject?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        if (!Gemini.hasKey(ctx)) { done(null); return }
        Thread { val better = ask(ctx, improvePrompt(deck, pageText, deep)); main.post { done(better) } }.start()
    }

    // ---------------------------------------------------------------- the saved deck

    private fun key(card: JSONObject) = card.optString("title") + "|" + card.optString("big")

    fun saved(ctx: Context): JSONArray = try { JSONArray(VaultLock.prefs(ctx).getString(SAVED, "[]")) } catch (e: Exception) { JSONArray() }

    private fun isSaved(ctx: Context, card: JSONObject): Boolean {
        val k = key(card); val a = saved(ctx)
        return (0 until a.length()).any { a.optJSONObject(it)?.optJSONObject("card")?.let(::key) == k }
    }

    private fun setSaved(ctx: Context, card: JSONObject, from: String, on: Boolean, ar: Boolean) {
        val k = key(card); val a = saved(ctx); val out = JSONArray()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { if (it.optJSONObject("card")?.let(::key) != k) out.put(it) }
        if (on) out.put(JSONObject().put("card", card).put("from", from).put("ar", ar).put("at", System.currentTimeMillis()))
        VaultLock.prefs(ctx).edit().putString(SAVED, out.toString()).apply()
    }

    /** The pilot's own deck: every card starred, newest last. */
    fun showSaved(act: Activity) {
        val a = saved(act)
        if (a.length() == 0) { Toast.makeText(act, "No saved cards yet — tap ☆ on a card to keep it", Toast.LENGTH_LONG).show(); return }
        val cards = JSONArray(); val froms = ArrayList<String>(); val ars = ArrayList<Boolean>()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { cards.put(it.optJSONObject("card")); froms.add(it.optString("from")); ars.add(it.optBoolean("ar")) }
        // Writing on a kept card is kept with it.
        show(act, JSONObject().put("title", "My cards").put("cards", cards), "My cards", froms, ars) {
            VaultLock.prefs(act).edit().putString(SAVED, a.toString()).apply()
        }
    }

    // ---------------------------------------------------------------- the viewer

    /** The cards, one at a time on a notebook page: swipe or ‹ › to turn, ☆ to keep, ↻ to draw it again. */
    fun show(act: Activity, deck: JSONObject, from: String, froms: List<String>? = null, ars: List<Boolean>? = null,
             pageText: String? = null, deep: String = "", onChange: (() -> Unit)? = null) {
        val cards = deck.optJSONArray("cards") ?: return
        if (cards.length() == 0) return
        val d = act.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val hand = Typeface.create("casual", Typeface.NORMAL)
        val handBold = Typeface.create("casual", Typeface.BOLD)
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF2E3238.toInt()) }
        root.setOnApplyWindowInsetsListener { v, ins ->
            @Suppress("DEPRECATION") v.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
            ins
        }
        // The top: what it is, where we are, keep, close.
        val top = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14f), dp(8f), dp(8f), dp(6f)) }
        val head = TextView(act).apply { setTextColor(0xFFFFD60A.toInt()); textSize = 15f; typeface = handBold; maxLines = 1 }
        val count = TextView(act).apply { setTextColor(0xFFB8C0CA.toInt()); textSize = 13f; setPadding(dp(8f), 0, dp(8f), 0) }
        fun topBtn(t: String, go: () -> Unit) = TextView(act).apply {
            text = t; textSize = 17f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            background = EfbUi.cardBg(act, 0x33FFFFFF, 18); setOnClickListener { go() }
        }
        top.addView(head, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(count)
        val star = topBtn("☆") {}
        val redraw = topBtn("↻") {}
        val penBtn = topBtn("✎") {}
        // Improve: sent back to be made better — the drawing, the lines, the explanation and the Arabic.
        val better = topBtn("✨") {}
        top.addView(better, LinearLayout.LayoutParams(dp(42f), dp(38f)).apply { marginEnd = dp(6f) })
        top.addView(penBtn, LinearLayout.LayoutParams(dp(42f), dp(38f)).apply { marginEnd = dp(6f) })
        top.addView(redraw, LinearLayout.LayoutParams(dp(42f), dp(38f)).apply { marginEnd = dp(6f) })
        top.addView(star, LinearLayout.LayoutParams(dp(42f), dp(38f)).apply { marginEnd = dp(6f) })
        val saveAll = topBtn("★ All") {}
        if (froms == null) top.addView(saveAll, LinearLayout.LayoutParams(-2, dp(38f)).apply { marginEnd = dp(6f) })
        saveAll.setPadding(dp(10f), 0, dp(10f), 0)
        top.addView(topBtn("✕") { dlg.dismiss() }, LinearLayout.LayoutParams(dp(42f), dp(38f)))
        root.addView(top)

        // The page, with the pen's layer over it, and the floating palette over the page.
        val layer = InkLayer(act).apply { changed = onChange }
        val paper = Paper(act)
        val sheetFrame = FrameLayout(act)
        sheetFrame.addView(paper, FrameLayout.LayoutParams(-1, -2))
        sheetFrame.addView(layer, FrameLayout.LayoutParams(-1, -1))
        val scroll = ScrollView(act).apply { isFillViewport = true; addView(sheetFrame) }
        val stage = FrameLayout(act)
        stage.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(dp(10f), dp(2f), dp(10f), dp(6f)) })
        val palette = CardPalette(act, stage, layer)
        penBtn.setOnClickListener {
            layer.on = !layer.on
            if (!layer.on) layer.drop()
            palette.show(layer.on)
            penBtn.background = EfbUi.cardBg(act, if (layer.on) 0xFF2F6FE0.toInt() else 0x33FFFFFF, 18)
        }

        // The bottom: back, the dots, on.
        val nav = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10f), dp(4f), dp(10f), dp(10f)) }
        val prev = topBtn("‹") {}
        val next = topBtn("›") {}
        val dots = TextView(act).apply { setTextColor(0xFFDDE3EA.toInt()); textSize = 14f; gravity = Gravity.CENTER; letterSpacing = 0.2f }
        nav.addView(prev, LinearLayout.LayoutParams(dp(64f), dp(44f)))
        nav.addView(dots, LinearLayout.LayoutParams(0, -2, 1f))
        nav.addView(next, LinearLayout.LayoutParams(dp(64f), dp(44f)))
        root.addView(nav)

        var at = 0
        var sketch: SketchBoard? = null
        var artView: WebView? = null
        fun arOf(i: Int) = ars?.getOrNull(i) ?: deck.optBoolean("ar", false)
        fun fromOf(i: Int) = froms?.getOrNull(i) ?: from
        fun paintStar() { cards.optJSONObject(at)?.let { star.text = if (isSaved(act, it)) "★" else "☆" } }

        fun render(i: Int) {
            at = i
            val card = cards.optJSONObject(i) ?: return
            val ar = arOf(i)
            head.text = fromOf(i).ifEmpty { deck.optString("title") }
            count.text = "${i + 1} / ${cards.length()}"
            dots.text = (0 until cards.length()).joinToString(" ") { if (it == i) "●" else "○" }
            prev.alpha = if (i > 0) 1f else 0.35f; next.alpha = if (i < cards.length() - 1) 1f else 0.35f
            paintStar()
            layer.load(card)
            paper.removeAllViews()
            fun ink(t: CharSequence, size: Float, colour: Int = INK, bold: Boolean = false, rtl: Boolean = false) = TextView(act).apply {
                text = t; textSize = size; setTextColor(colour); typeface = if (bold) handBold else hand
                setLineSpacing(dp(4f).toFloat(), 1f)
                textDirection = if (rtl) View.TEXT_DIRECTION_ANY_RTL else View.TEXT_DIRECTION_FIRST_STRONG
            }
            paper.addView(ink(card.optString("title"), 28f, INK, bold = true), LinearLayout.LayoutParams(-1, -2))
            paper.addView(Squiggle(act), LinearLayout.LayoutParams(dp(150f), dp(10f)).apply { bottomMargin = dp(8f) })
            card.optString("big").takeIf { it.isNotBlank() }?.let {
                paper.addView(ink(bidi(it, ar), 22f, BLACK, bold = true, rtl = ar), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4f) })
            }
            card.optString("ar").takeIf { it.isNotBlank() && !ar }?.let {
                paper.addView(ink(bidi(it, true), 17f, 0xFF5A6270.toInt(), rtl = true), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10f) })
            }
            // The card's own illustration, drawn as a picture (SVG), then the app's exact scene if it has one.
            val art = cleanSvg(card.optString("svg"))
            val rawSketch = card.optJSONArray("sketch") ?: JSONArray()
            if (art != null && !CardDraw.has(card) && Gemini.hasKey(act)) {
                // An older drawing: shown now, and drawn again (checked this time) in the background.
                val mine = i
                CardDraw.draw(act.applicationContext, card, pageText ?: "") { ok ->
                    if (ok) onChange?.invoke()
                    if (ok && dlg.isShowing && at == mine) render(mine)
                }
            }
            if (art == null && Gemini.hasKey(act)) {
                // Not drawn yet: drawn now, with the seconds counted so it never looks stuck.
                val wait = TextView(act).apply {
                    textSize = 16f; setTextColor(0xFF6A7280.toInt()); gravity = Gravity.CENTER; typeface = hand
                    background = EfbUi.cardBg(act, 0xFFF0ECE0.toInt(), 10); text = "✏️ Drawing the illustration…"
                }
                val h = ((act.resources.displayMetrics.widthPixels - dp(84f)) * 9f / 16f).toInt()
                paper.addView(wait, LinearLayout.LayoutParams(-1, h).apply { bottomMargin = dp(12f) })
                val mine = i; val t0 = System.currentTimeMillis()
                val tick = object : Runnable { override fun run() {
                    if (!dlg.isShowing || at != mine || !wait.text.startsWith("✏️")) return
                    wait.text = "✏️ Drawing the illustration… ${(System.currentTimeMillis() - t0) / 1000} s"
                    wait.postDelayed(this, 1000)
                } }
                wait.postDelayed(tick, 1000)
                CardDraw.draw(act.applicationContext, card, pageText ?: "") { ok ->
                    if (ok) onChange?.invoke()
                    if (!dlg.isShowing || at != mine) return@draw
                    if (ok) render(mine) else wait.text = "Could not draw it: ${CardDraw.lastProblem.ifEmpty { "hold ↻ to try again" }}"
                }
            }
            if (art != null) {
                val web = WebView(act).apply {
                    setBackgroundColor(0)
                    settings.javaScriptEnabled = true
                    settings.blockNetworkLoads = true
                    settings.allowFileAccess = false
                    isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false
                    val tap = GestureDetector(act, object : GestureDetector.SimpleOnGestureListener() {
                        override fun onSingleTapUp(e: MotionEvent): Boolean { zoomSvg(act, art); return true }
                    })
                    setOnTouchListener { _, e -> tap.onTouchEvent(e); true }
                    loadDataWithBaseURL(null, svgPage(art), "text/html", "utf-8", null)
                }
                artView = web
                val box = FrameLayout(act)
                box.addView(web, FrameLayout.LayoutParams(-1, -1))
                val h = ((act.resources.displayMetrics.widthPixels - dp(84f)) * 9f / 16f).toInt()
                paper.addView(box, LinearLayout.LayoutParams(-1, h).apply { bottomMargin = dp(12f) })
                box.post { if (box.width > 0) { box.layoutParams = box.layoutParams.apply { height = box.width * 9 / 16 }; box.requestLayout() } }
            } else artView = null
            val sb = SketchBoard(act, rawSketch, hand)
            sketch = sb
            if (rawSketch.length() > 0 && art == null) paper.addView(sb, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12f) })
            card.optJSONObject("table")?.let { tb -> tableView(act, tb)?.let { tv ->
                paper.addView(tv, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12f) }) } }
            card.optString("explain").takeIf { it.isNotBlank() }?.let {
                paper.addView(ink(bidi(it, ar), 19f, BLACK, rtl = ar), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10f) })
            }
            card.optString("explain_ar").takeIf { it.isNotBlank() && !ar }?.let {
                paper.addView(ink(bidi(it, true), 18f, 0xFF3C4350.toInt(), rtl = true), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10f) })
            }
            card.optJSONArray("steps")?.let { n ->
                for (k in 0 until n.length()) n.optString(k).takeIf { it.isNotBlank() }?.let {
                    paper.addView(ink(bidi(it, ar), 19f, INK, bold = true, rtl = ar), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5f); marginStart = dp(8f) })
                }
            }
            card.optJSONArray("notes")?.let { n ->
                for (k in 0 until n.length()) n.optString(k).takeIf { it.isNotBlank() }?.let {
                    paper.addView(ink(bidi("•  $it", ar), 20f, INK, rtl = ar), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6f) })
                }
            }
            card.optString("simple").takeIf { it.isNotBlank() }?.let {
                val lead = if (ar) "ببساطة: " else "Simply: "
                val s = SpannableString(bidi(lead + it, ar))
                s.setSpan(BackgroundColorSpan(HIGHLIGHT), 0, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                paper.addView(ink(s, 20f, BLACK, bold = true, rtl = ar), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f); bottomMargin = dp(6f) })
            }
            card.optString("remember").takeIf { it.isNotBlank() }?.let {
                val lead = if (ar) "✎ تذكّر: " else "✎ Remember: "
                paper.addView(ink(bidi(lead + it, ar), 19f, RED, rtl = ar), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
            }
            scroll.scrollTo(0, 0)
            paper.alpha = 0f; paper.animate().alpha(1f).setDuration(260).start()
        }

        fun go(to: Int) { if (to in 0 until cards.length() && to != at) render(to) }
        var improving = false
        better.setOnClickListener {
            if (improving) { Toast.makeText(act, "✨ Still making them better…", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            if (!Gemini.hasKey(act)) {
                (act as? androidx.appcompat.app.AppCompatActivity)?.let { AiKey.ask(it) }
                    ?: Toast.makeText(act, "Add your Gemini key first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            // The pilot's own deck mixes pages: only the card in view goes back. A page's deck goes back whole.
            val single = froms != null
            val send = if (single) JSONObject().put("title", deck.optString("title")).put("cards", JSONArray().put(cards.optJSONObject(at)))
                else deck
            improving = true
            better.alpha = 0.4f
            Toast.makeText(act, if (single) "✨ Making this card better… (about 30 s)" else "✨ Making these cards better — drawings, explanation and Arabic… (about a minute)",
                Toast.LENGTH_LONG).show()
            improve(act, send, pageText ?: "", deep) { nd ->
                improving = false
                better.alpha = 1f
                val fresh = nd?.optJSONArray("cards")
                if (fresh == null || fresh.length() == 0) {
                    Toast.makeText(act, "Could not improve them: ${lastProblem.ifEmpty { "try again" }}", Toast.LENGTH_LONG).show()
                    return@improve
                }
                // Each card changed where it is, keeping the pilot's own writing on it.
                fun refill(old: JSONObject, nw: JSONObject) {
                    val keep = old.opt("ink")
                    val keys = old.keys().asSequence().toList()
                    for (k in keys) old.remove(k)
                    for (k in nw.keys().asSequence().toList()) old.put(k, nw.get(k))
                    if (keep != null) old.put("ink", keep)
                }
                if (single) cards.optJSONObject(at)?.let { refill(it, fresh.optJSONObject(0) ?: return@let) }
                else {
                    for (i in 0 until fresh.length()) {
                        val nw = fresh.optJSONObject(i) ?: continue
                        val old = cards.optJSONObject(i)
                        if (old != null) refill(old, nw) else cards.put(nw)
                    }
                    while (cards.length() > fresh.length()) cards.remove(cards.length() - 1)
                    nd?.optString("title")?.takeIf { it.isNotBlank() }?.let { deck.put("title", it) }
                    deck.put("v", V)
                }
                onChange?.invoke()
                // The new pictures drawn in the background; each card shows its own when it is ready.
                val toDraw = if (single) JSONObject().put("cards", JSONArray().put(cards.optJSONObject(at))) else deck
                val ctx0 = act.applicationContext
                Thread { try { CardDraw.drawAll(ctx0, toDraw, pageText ?: "") } catch (e: Exception) { }
                    android.os.Handler(android.os.Looper.getMainLooper()).post { onChange?.invoke() } }.start()
                if (dlg.isShowing) {
                    render(at.coerceIn(0, cards.length() - 1))
                    Toast.makeText(act, "✨ Improved", Toast.LENGTH_SHORT).show()
                }
            }
        }
        prev.setOnClickListener { go(at - 1) }
        next.setOnClickListener { go(at + 1) }
        redraw.setOnClickListener {
            sketch?.replay()
            artView?.let { w -> cleanSvg(cards.optJSONObject(at)?.optString("svg"))?.let { w.loadDataWithBaseURL(null, svgPage(it), "text/html", "utf-8", null) } }
        }
        // Held: the picture drawn again, new.
        redraw.setOnLongClickListener {
            val c = cards.optJSONObject(at) ?: return@setOnLongClickListener true
            if (!Gemini.hasKey(act)) { Toast.makeText(act, "Add your Gemini key first", Toast.LENGTH_SHORT).show(); return@setOnLongClickListener true }
            if (CardDraw.drawing(c)) { Toast.makeText(act, "✏️ Still drawing…", Toast.LENGTH_SHORT).show(); return@setOnLongClickListener true }
            c.remove("svg"); onChange?.invoke()
            Toast.makeText(act, "✏️ Drawing it again…", Toast.LENGTH_SHORT).show()
            render(at)
            true
        }
        star.setOnClickListener {
            val c = cards.optJSONObject(at) ?: return@setOnClickListener
            val on = !isSaved(act, c)
            setSaved(act, c, fromOf(at), on, arOf(at))
            paintStar()
            Toast.makeText(act, if (on) "★ Kept in My cards" else "Removed from My cards", Toast.LENGTH_SHORT).show()
        }
        saveAll.setOnClickListener {
            for (i in 0 until cards.length()) cards.optJSONObject(i)?.let { setSaved(act, it, fromOf(i), true, arOf(i)) }
            paintStar()
            Toast.makeText(act, "★ All ${cards.length()} cards kept in My cards", Toast.LENGTH_SHORT).show()
        }
        // A sideways swipe turns the card; up and down still scrolls it.
        val swipe = GestureDetector(act, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val s = e1 ?: return false
                val dx = e2.x - s.x; val dy = e2.y - s.y
                if (abs(dx) > dp(70f) && abs(dx) > abs(dy) * 1.5f) {
                    // Pages turn the way the reading goes.
                    val forward = if (arOf(at)) dx > 0 else dx < 0
                    go(if (forward) at + 1 else at - 1); return true
                }
                return false
            }
        })
        scroll.setOnTouchListener { _, e -> swipe.onTouchEvent(e); false }

        dlg.setContentView(root)
        dlg.show()
        render(0)
    }

    /** The drawing as the assistant wrote it, made safe: only the SVG, with no scripts, handlers or outside links. */
    private fun cleanSvg(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val a = raw.indexOf("<svg"); val b = raw.lastIndexOf("</svg>")
        if (a < 0 || b <= a) return null
        var t = raw.substring(a, b + 6)
        t = t.replace(Regex("(?is)<script.*?</script>"), "").replace(Regex("(?is)<foreignObject.*?</foreignObject>"), "")
        t = t.replace(Regex("(?i)\\son\\w+\\s*=\\s*(\"[^\"]*\"|'[^']*')"), "")
        t = t.replace(Regex("(?i)(xlink:)?href\\s*=\\s*(\"(?!#)[^\"]*\"|'(?!#)[^']*')"), "")
        return t
    }

    /**
     * Tidies the drawing before it shows: words too small to read made bigger (their label box refitted), and labels that
     * collide pushed apart, up or down, until none overlaps another, all kept inside the picture.
     */
    private const val TIDY = """function tidy(s){try{
var vb=s.viewBox&&s.viewBox.baseVal;var W=vb&&vb.width?vb.width:1600,H=vb&&vb.height?vb.height:900,minF=W*0.017;
var ts=[].slice.call(s.querySelectorAll('text')).filter(function(t){return !t.closest('defs,marker,clipPath,mask,pattern')});
var units=[];
ts.forEach(function(t){var fs=parseFloat(getComputedStyle(t).fontSize)||16;if(fs<minF){t.style.fontSize=minF+'px';
t.querySelectorAll('tspan').forEach(function(sp){sp.style.fontSize=minF+'px'});}
var g=t.parentNode,u=t,box=null;
if(g&&g.tagName=='g'&&g.querySelectorAll('text').length==1&&g.querySelectorAll('rect').length<=1&&g.children.length<=4){u=g;box=g.querySelector('rect');}
else{var pr=t.previousElementSibling;if(pr&&pr.tagName=='rect'){var a=pr.getBBox(),b=t.getBBox();
if(b.x>=a.x-20&&b.x+b.width<=a.x+a.width+400&&b.y>=a.y-20&&b.y+b.height<=a.y+a.height+40)box=pr;}}
var cell=box&&u===t;
if(cell){var cb=box.getBBox(),tb=t.getBBox();var room=cb.x+cb.width-6-tb.x;if(tb.width>room&&room>20){var f0=parseFloat(getComputedStyle(t).fontSize)||16;
t.style.fontSize=Math.max(10,f0*room/tb.width)+'px';}box=box;}
else if(box){var bb=t.getBBox(),bx=+box.getAttribute('x')||0,by=+box.getAttribute('y')||0,bw=+box.getAttribute('width')||0,bh=+box.getAttribute('height')||0;
if(bb.width>0&&(bb.x<bx||bb.y<by||bb.x+bb.width>bx+bw||bb.y+bb.height>by+bh)){var x1=Math.min(bx,bb.x-10),y1=Math.min(by,bb.y-6),
x2=Math.max(bx+bw,bb.x+bb.width+10),y2=Math.max(by+bh,bb.y+bb.height+6);box.setAttribute('x',x1);box.setAttribute('y',y1);
box.setAttribute('width',x2-x1);box.setAttribute('height',y2-y1);}}
if(!units.some(function(q){return q.el===u}))units.push({el:u,box:box,t:t,dy:0});});
function rect(o){var sr=s.getBoundingClientRect();var sc=W/(sr.width||W);var c=(o.box&&o.el!==o.t?o.box:o.t).getBoundingClientRect();
return {x:(c.left-sr.left)*sc,y:(c.top-sr.top)*sc,w:c.width*sc,h:c.height*sc};}
function move(o,dy,dx){o.dy+=dy;o.dx=(o.dx||0)+(dx||0);var tr=' translate('+o.dx+','+o.dy+')';
if(o.el===o.t&&o.box){o.box.setAttribute('transform',(o.box.getAttribute('data-t0')||'')+tr);}
o.el.setAttribute('transform',(o.el.getAttribute('data-t0')||'')+tr);}
units.forEach(function(o){o.el.setAttribute('data-t0',o.el.getAttribute('transform')||'');if(o.box)o.box.setAttribute('data-t0',o.box.getAttribute('transform')||'');});
units.forEach(function(o){if(o.box&&o.el===o.t)return;var r=rect(o);if(r.x+r.w>W-8)move(o,0,W-8-r.x-r.w);r=rect(o);if(r.x<8)move(o,0,8-r.x);});
for(var it=0;it<40;it++){var moved=false;
for(var i=0;i<units.length;i++)for(var j=i+1;j<units.length;j++){var a=rect(units[i]),b=rect(units[j]);var m=(units[i].box&&units[j].box)?-2:6;
if(a.x<b.x+b.w+m&&b.x<a.x+a.w+m&&a.y<b.y+b.h+m&&b.y<a.y+a.h+m){
var down=(b.y+b.h/2)>=(a.y+a.h/2);var need=down?(a.y+a.h+m-b.y):(b.y+b.h+m-a.y);
var o=units[j];var r=rect(o);var dy=down?need:-need;
if(r.y+dy<10||r.y+r.h+dy>H-10){dy=-dy;}
move(o,dy/2+ (dy>0?2:-2));moved=true;}}
if(!moved)break;}
units.forEach(function(o){var r=rect(o);if(r.y<8)move(o,8-r.y);if(r.y+r.h>H-8)move(o,H-8-r.y-r.h);
r=rect(o);if(!(o.box&&o.el===o.t)){if(r.x+r.w>W-8)move(o,0,W-8-r.x-r.w);r=rect(o);if(r.x<8)move(o,0,8-r.x);}});
}catch(x){}}"""

    /**
     * The drawing's labels, set by the app: each in a white box with a dot on its part and a leader line, tried in many
     * places around its point and put where it overlaps no other label, no other point and no other line, inside the picture.
     */
    private const val PLACE = """function place(s){try{
var d=s.querySelector('#labels');if(!d)return;var L=JSON.parse(d.textContent||'[]');if(!L.length)return;
var vb=s.viewBox&&s.viewBox.baseVal;var W=vb&&vb.width?vb.width:1600,H=vb&&vb.height?vb.height:900,X0=vb?vb.x:0,Y0=vb?vb.y:0;
var NS='http://www.w3.org/2000/svg',M=18,P=W/1600;
function mk(t,a){var e=document.createElementNS(NS,t);for(var k in a)e.setAttribute(k,a[k]);return e;}
var lay=mk('g',{'class':'lbls'});s.appendChild(lay);
var lines=mk('g',{});var dots=mk('g',{});var boxes=mk('g',{});lay.appendChild(lines);lay.appendChild(dots);lay.appendChild(boxes);
var placed=[],legs=[];
function hit(a,b,m){return a.x<b.x+b.w+m&&b.x<a.x+a.w+m&&a.y<b.y+b.h+m&&b.y<a.y+a.h+m;}
function cross(p1,p2,p3,p4){function o(a,b,c){return (b.x-a.x)*(c.y-a.y)-(b.y-a.y)*(c.x-a.x);}
return o(p1,p2,p3)*o(p1,p2,p4)<0&&o(p3,p4,p1)*o(p3,p4,p2)<0;}
function segBox(p,q,r){if(p.x>r.x&&p.x<r.x+r.w&&p.y>r.y&&p.y<r.y+r.h)return true;var c=[{x:r.x,y:r.y},{x:r.x+r.w,y:r.y},{x:r.x+r.w,y:r.y+r.h},{x:r.x,y:r.y+r.h}];
for(var i=0;i<4;i++)if(cross(p,q,c[i],c[(i+1)%4]))return true;return false;}
function edge(r,p){var cx=Math.max(r.x,Math.min(p.x,r.x+r.w)),cy=Math.max(r.y,Math.min(p.y,r.y+r.h));return {x:cx,y:cy};}
var ctm=s.getScreenCTM();var big=W*H*0.6;
function busy(r){if(!ctm)return 0;var n=0;for(var u=0;u<3;u++)for(var v=0;v<3;v++){var x=r.x+r.w*(0.15+0.35*u),y=r.y+r.h*(0.15+0.35*v);
var q=s.createSVGPoint();q.x=x;q.y=y;q=q.matrixTransform(ctm);var es=document.elementsFromPoint(q.x,q.y);
for(var m=0;m<es.length;m++){var e=es[m];if(e===s||!s.contains(e)||e.closest('.lbls'))continue;
try{var b=e.getBBox();if(b.width*b.height>big)continue;}catch(z){continue;}n++;break;}}return n;}
var pts=L.map(function(l){return {x:Math.max(X0,Math.min(X0+W,+l.x)),y:Math.max(Y0,Math.min(Y0+H,+l.y))};});
L.forEach(function(l,i){var fs=40*P;var g=mk('g',{});var txt=mk('text',{'font-size':fs,'font-weight':'600','fill':'#1f2a44','font-family':'sans-serif'});
var words=String(l.t).split(/\s+/);var lines2=[words.join(' ')];g.appendChild(txt);boxes.appendChild(g);
txt.textContent=lines2[0];var tw=txt.getComputedTextLength();
if(tw>W*0.34&&words.length>1){var h=Math.ceil(words.length/2);lines2=[words.slice(0,h).join(' '),words.slice(h).join(' ')];}
while(txt.firstChild)txt.removeChild(txt.firstChild);
lines2.forEach(function(t,k){var sp=mk('tspan',{x:0,dy:k?fs*1.15:0});sp.textContent=t;txt.appendChild(sp);});
var bb=txt.getBBox();var pw=bb.width+28*P,ph=bb.height+18*P;
var a=pts[i],best=null,bs=1e9;
var dist=[170,240,320,410,500,130].map(function(v){return v*P;});
for(var di=0;di<dist.length;di++)for(var k=0;k<16;k++){var an=k*Math.PI/8-Math.PI/2;
var cx=a.x+Math.cos(an)*dist[di],cy=a.y+Math.sin(an)*dist[di]*0.75;
var r={x:cx-pw/2,y:cy-ph/2,w:pw,h:ph};
if(r.x<X0+M||r.y<Y0+M||r.x+r.w>X0+W-M||r.y+r.h>Y0+H-M)continue;
var sc=dist[di]/P*0.6;var bad=false;
placed.forEach(function(o){if(hit(r,o,16*P))bad=true;});if(bad)continue;
pts.forEach(function(q,j){if(q.x>r.x-14*P&&q.x<r.x+r.w+14*P&&q.y>r.y-14*P&&q.y<r.y+r.h+14*P)sc+=j===i?2000:900;});
var e=edge(r,a);legs.forEach(function(s2){if(cross(a,e,s2.a,s2.b))sc+=500;});
placed.forEach(function(o){if(segBox(a,e,o))sc+=700;});
if(sc<bs)sc+=busy(r)*90;
legs.forEach(function(s2){if(segBox(s2.a,s2.b,r))sc+=600;});
if(sc<bs){bs=sc;best=r;}}
if(!best){var r0={x:Math.max(X0+M,Math.min(X0+W-M-pw,a.x-pw/2)),y:a.y<Y0+H/2?Y0+M:Y0+H-M-ph,w:pw,h:ph};
for(var t=0;t<30&&placed.some(function(o){return hit(r0,o,12*P)});t++){r0.x+=(a.x<X0+W/2?1:-1)*(pw*0.5+10);
if(r0.x<X0+M||r0.x+pw>X0+W-M){r0.x=Math.max(X0+M,Math.min(X0+W-M-pw,r0.x));r0.y+=(a.y<Y0+H/2?1:-1)*(ph+12*P);}}best=r0;}
placed.push(best);var e=edge(best,a);legs.push({a:a,b:e});
lines.appendChild(mk('line',{x1:a.x,y1:a.y,x2:e.x,y2:e.y,stroke:'#ffffff','stroke-width':7*P,'stroke-linecap':'round','opacity':'0.85'}));
lines.appendChild(mk('line',{x1:a.x,y1:a.y,x2:e.x,y2:e.y,stroke:'#1f2a44','stroke-width':2.6*P,'stroke-linecap':'round'}));
dots.appendChild(mk('circle',{cx:a.x,cy:a.y,r:8*P,fill:'#1f2a44',stroke:'#ffffff','stroke-width':3*P}));
var rc=mk('rect',{x:best.x,y:best.y,width:best.w,height:best.h,rx:12*P,fill:'#ffffff','fill-opacity':'0.95',stroke:'#9fb0c8','stroke-width':2*P});
g.insertBefore(rc,txt);
txt.setAttribute('transform','translate('+(best.x+14*P-bb.x)+','+(best.y+9*P-bb.y)+')');});
}catch(x){}}"""

    /** A card's table, laid out by the app: a coloured header, ruled rows, words that wrap inside their cells. */
    private fun tableView(act: Activity, tb: JSONObject): View? {
        val head = tb.optJSONArray("head"); val rows = tb.optJSONArray("rows") ?: return null
        if (rows.length() == 0) return null
        var cols = head?.length() ?: 0
        for (r in 0 until rows.length()) cols = maxOf(cols, rows.optJSONArray(r)?.length() ?: 0)
        if (cols == 0) return null
        val d = act.resources.displayMetrics.density
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = EfbUi.cardBg(act, 0xFF9DB3D3.toInt(), 8); clipToOutline = true
            setPadding((1 * d).toInt(), (1 * d).toInt(), (1 * d).toInt(), (1 * d).toInt())
        }
        fun row(cells: org.json.JSONArray?, header: Boolean, n: Int) {
            val line = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until cols) {
                val t = TextView(act).apply {
                    text = cells?.optString(c).orEmpty(); textSize = if (header) 15f else 16f
                    setTextColor(if (header) 0xFFFFFFFF.toInt() else 0xFF1F2A44.toInt())
                    typeface = if (header || c == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setBackgroundColor(if (header) 0xFF1F3AA8.toInt() else if (n % 2 == 0) 0xFFFFFFFF.toInt() else 0xFFEEF3FA.toInt())
                    setPadding((8 * d).toInt(), (7 * d).toInt(), (8 * d).toInt(), (7 * d).toInt())
                }
                line.addView(t, LinearLayout.LayoutParams(0, -1, if (c == 0) 1.2f else 1f).apply {
                    if (c > 0) marginStart = (1 * d).toInt() })
            }
            box.addView(line, LinearLayout.LayoutParams(-1, -2).apply { if (box.childCount > 0) topMargin = (1 * d).toInt() })
        }
        if (head != null && head.length() > 0) row(head, true, 0)
        for (r in 0 until rows.length()) row(rows.optJSONArray(r), false, r)
        return box
    }

    /** The drawing full screen, to pinch and look closely. */
    private fun zoomSvg(act: Activity, svg: String) {
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val web = WebView(act).apply {
            setBackgroundColor(0xFFFFFFFF.toInt())
            settings.javaScriptEnabled = true
            settings.blockNetworkLoads = true
            settings.allowFileAccess = false
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.setSupportZoom(true)
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            val page = "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=8,user-scalable=yes'>" +
                "<style>html,body{margin:0;background:#fff;height:100%}body{display:flex;align-items:center}svg{width:100%;height:auto;font-family:sans-serif}</style>" +
                "</head><body>" + svg + "<script>" + TIDY + ";" + PLACE + ";var s=document.querySelector('svg');if(s){tidy(s);place(s);}</script></body></html>"
            loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
        }
        val frame = FrameLayout(act)
        frame.addView(web, FrameLayout.LayoutParams(-1, -1))
        val close = TextView(act).apply {
            text = "✕"; textSize = 20f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            background = EfbUi.cardBg(act, 0xCC2E3238.toInt(), 22); setOnClickListener { dlg.dismiss() }
        }
        val d = act.resources.displayMetrics.density
        frame.addView(close, FrameLayout.LayoutParams((46 * d).toInt(), (46 * d).toInt(), Gravity.TOP or Gravity.END).apply {
            topMargin = (36 * d).toInt(); marginEnd = (14 * d).toInt() })
        dlg.setContentView(frame)
        dlg.show()
    }

    /** The page that shows the drawing: it fills the frame and draws itself in, outlines first, then colour, then words. */
    private fun svgPage(svg: String) = """<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>
<style>html,body{margin:0;padding:0;background:transparent;overflow:hidden;height:100%}
svg{width:100%;height:100%;display:block;font-family:sans-serif}
.dr{animation:dr 1.1s ease forwards}.fd{opacity:0;animation:fd .7s ease forwards}
@keyframes dr{to{stroke-dashoffset:0}}@keyframes fd{to{opacity:1}}</style></head><body>$svg
<script>$TIDY
$PLACE
(function(){var s=document.querySelector('svg');if(!s)return;
if(!s.getAttribute('preserveAspectRatio'))s.setAttribute('preserveAspectRatio','xMidYMid meet');
tidy(s);place(s);
var els=s.querySelectorAll('path,line,polyline,polygon,circle,ellipse,rect,text,g>use');var i=0;var n=els.length;var step=Math.min(45,1600/Math.max(1,n));
els.forEach(function(e){if(e.closest('defs,marker,clipPath,mask,pattern'))return;var d=(i++)*step;
if(e.tagName=='text'){e.classList.add('fd');e.style.animationDelay=(d+500)+'ms';return;}
var st=getComputedStyle(e).stroke;
if(st&&st!='none'&&e.getTotalLength){try{var L=e.getTotalLength();e.style.strokeDasharray=L;e.style.strokeDashoffset=L;
e.classList.add('dr');e.style.animationDelay=d+'ms';}catch(x){}}
var f=getComputedStyle(e).fill;var fo=getComputedStyle(e).fillOpacity||1;if(f&&f!='none'){e.animate([{fillOpacity:0},{fillOpacity:fo}],
{duration:600,delay:d+250,fill:'forwards'});}});})();</script></body></html>"""

    /** English runs set apart in Arabic text, so brackets and full stops stay in place. */
    private fun bidi(t: String, ar: Boolean): String {
        if (!ar) return t
        return Bidi.text(t)
    }

    /** The notebook page: ruled blue lines, a red margin, a little shadow of paper on the desk. */
    private class Paper(ctx: Context) : LinearLayout(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val rule = Paint().apply { color = RULE; strokeWidth = 1f * d }
        private val margin = Paint().apply { color = MARGIN; strokeWidth = 1.2f * d }
        init {
            orientation = VERTICAL
            setWillNotDraw(false)
            background = EfbUi.cardBg(ctx, PAPER, 6)
            setPadding((22 * d).toInt(), (22 * d).toInt(), (18 * d).toInt(), (28 * d).toInt())
        }
        override fun onDraw(c: Canvas) { super.onDraw(c) }
    }

    /** The pilot's own writing over a card, kept with the card as fractions of its width. */
    private class InkLayer(ctx: Context) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        var on = false
        /** 0 the straight pen, 1 the pen, 2 the highlighter, 3 a circle, 4 a square, 5 the eraser, 6 the double line. */
        var tool = 0
        var colour = INK
        /** The double line's second colour; 0 means the same as the first. */
        var colour2 = 0
        var nib = 2.8f
        var penOnly = false
        var changed: (() -> Unit)? = null
        private var card: JSONObject? = null
        /** [d2] set: a double line, its second line in that colour. */
        private class Stroke(val c: Int, val w: Float, val p: ArrayList<Float>, val d2: Int = 0)
        private val strokes = ArrayList<Stroke>()
        private var cur: Stroke? = null
        private var sx = 0f; private var sy = 0f
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

        fun load(c: JSONObject) {
            card = c; strokes.clear(); cur = null; sel = null
            c.optJSONArray("ink")?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { o ->
                    val pts = ArrayList<Float>()
                    o.optJSONArray("p")?.let { q -> for (k in 0 until q.length()) pts.add(q.optDouble(k).toFloat()) }
                    strokes.add(Stroke(o.optInt("c", INK), o.optDouble("w", 2.6).toFloat(), pts, o.optInt("d2", 0)))
                }
            }
            invalidate()
        }
        private fun store() {
            val a = JSONArray()
            for (st in strokes) {
                val q = JSONArray(); for (v in st.p) q.put(Math.round(v * 10000.0) / 10000.0)
                val so = JSONObject().put("c", st.c).put("w", st.w.toDouble()).put("p", q)
                if (st.d2 != 0) so.put("d2", st.d2)
                a.put(so)
            }
            card?.put("ink", a)
            changed?.invoke()
        }
        fun undo() { if (strokes.isNotEmpty()) { strokes.removeAt(strokes.size - 1); store(); invalidate() } }
        fun clear() { if (strokes.isNotEmpty()) { strokes.clear(); store(); invalidate() } }

        /** The points of the stroke being made, from where the pen went down to where it is now. */
        private fun shape(st: Stroke, x: Float, y: Float, w: Float) {
            st.p.clear()
            when (tool) {
                0, 2, 6 -> {
                    // Straight, and set level or upright when it is nearly so.
                    var ex = x; var ey = y
                    val ang = Math.toDegrees(Math.atan2((ey - sy).toDouble(), (ex - sx).toDouble()))
                    val a = abs(ang) % 180
                    if (a < 10 || a > 170) ey = sy else if (abs(a - 90) < 10) ex = sx
                    st.p.addAll(listOf(sx / w, sy / w, ex / w, ey / w))
                }
                3 -> {
                    val cx = (sx + x) / 2; val cy = (sy + y) / 2; val rx = abs(x - sx) / 2; val ry = abs(y - sy) / 2
                    for (k in 0..48) { val t = k * Math.PI * 2 / 48; st.p.add((cx + rx * cos(t)).toFloat() / w); st.p.add((cy + ry * sin(t)).toFloat() / w) }
                }
                4 -> st.p.addAll(listOf(sx / w, sy / w, x / w, sy / w, x / w, y / w, sx / w, y / w, sx / w, sy / w))
            }
        }

        // Held on a line or shape: it is picked up. Drag it to move it, drag an end (a line) or a corner (anything else) to
        // resize it; a tap anywhere else puts it down and the pen carries on.
        private var sel: Stroke? = null
        private var grab = 0          // 0 move, 1/2 a line's ends, 3..6 the corners
        private var orig: List<Float> = emptyList()
        private var ox = 0f; private var oy = 0f
        private var swallow = false
        private var pressStroke: Stroke? = null
        private val hold = Runnable {
            val st = cur ?: return@Runnable
            val w = width.toFloat().coerceAtLeast(1f)
            val hit = hitTest(sx, sy, w, except = st) ?: return@Runnable
            strokes.remove(st); cur = null
            sel = hit; grab = 0; orig = ArrayList(hit.p); ox = sx; oy = sy; pressStroke = hit
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            invalidate()
        }

        private fun hitTest(x: Float, y: Float, w: Float, except: Stroke? = null): Stroke? {
            var best: Stroke? = null; var bd = 18 * d
            for (st in strokes.asReversed()) {
                if (st === except || st.p.size < 2) continue
                if (st.p.size == 2) { val dd = hypot(st.p[0] * w - x, st.p[1] * w - y) - st.w * d / 2; if (dd < bd) { bd = dd; best = st } }
                var i = 0
                while (i + 3 < st.p.size) {
                    val dd = segDist(x, y, st.p[i] * w, st.p[i + 1] * w, st.p[i + 2] * w, st.p[i + 3] * w) - st.w * d / 2
                    if (dd < bd) { bd = dd; best = st }
                    i += 2
                }
            }
            return best
        }
        private fun segDist(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
            val dx = x2 - x1; val dy = y2 - y1; val l = dx * dx + dy * dy
            val t = if (l < 0.01f) 0f else (((px - x1) * dx + (py - y1) * dy) / l).coerceIn(0f, 1f)
            return hypot(px - (x1 + t * dx), py - (y1 + t * dy))
        }
        private fun bounds(p: List<Float>, w: Float): RectF {
            val r = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
            var i = 0
            while (i + 1 < p.size) { r.union(p[i] * w, p[i + 1] * w); i += 2 }
            return r
        }
        /** The handles: a line's two ends, or the four corners round anything else. */
        private fun handles(st: Stroke, w: Float): List<Pair<Float, Float>> =
            if (st.p.size == 4) listOf(st.p[0] * w to st.p[1] * w, st.p[2] * w to st.p[3] * w)
            else bounds(st.p, w).let { b -> listOf(b.left to b.top, b.right to b.top, b.right to b.bottom, b.left to b.bottom) }

        /** The eraser: every stroke it passes over comes off. */
        private fun rubOut(x: Float, y: Float, w: Float): Boolean {
            val r = 14 * d
            val gone = strokes.filter { st ->
                if (st.p.size == 2) hypot(st.p[0] * w - x, st.p[1] * w - y) < r + st.w * d / 2
                else (0 until st.p.size / 2 - 1).any { k ->
                    segDist(x, y, st.p[2 * k] * w, st.p[2 * k + 1] * w, st.p[2 * k + 2] * w, st.p[2 * k + 3] * w) < r + st.w * d / 2 + (if (st.d2 != 0) st.w * d * 1.2f else 0f)
                }
            }
            if (gone.isEmpty()) return false
            strokes.removeAll(gone.toSet()); invalidate(); return true
        }
        private var rubbed = false

        private fun dragSelected(x: Float, y: Float, w: Float) {
            val st = sel ?: return
            val o = orig
            st.p.clear()
            when {
                grab == 1 || grab == 2 -> {
                    // A line's end: the other end stays; kept level or upright when it is nearly so.
                    val fx = if (grab == 1) o[2] * w else o[0] * w; val fy = if (grab == 1) o[3] * w else o[1] * w
                    var ex = x; var ey = y
                    val a = abs(Math.toDegrees(Math.atan2((ey - fy).toDouble(), (ex - fx).toDouble()))) % 180
                    if (a < 8 || a > 172) ey = fy else if (abs(a - 90) < 8) ex = fx
                    if (grab == 1) st.p.addAll(listOf(ex / w, ey / w, o[2], o[3])) else st.p.addAll(listOf(o[0], o[1], ex / w, ey / w))
                }
                grab >= 3 -> {
                    // A corner: the opposite corner stays, and the drawing stretches to the finger.
                    val b = bounds(o, w)
                    val fxp = if (grab == 3 || grab == 6) b.right else b.left; val fyp = if (grab == 3 || grab == 4) b.bottom else b.top
                    val sxp = if (grab == 3 || grab == 6) b.left else b.right; val syp = if (grab == 3 || grab == 4) b.top else b.bottom
                    val kx = if (abs(sxp - fxp) < 1f) 1f else (x - fxp) / (sxp - fxp)
                    val ky = if (abs(syp - fyp) < 1f) 1f else (y - fyp) / (syp - fyp)
                    var i = 0
                    while (i + 1 < o.size) { st.p.add((fxp + (o[i] * w - fxp) * kx) / w); st.p.add((fyp + (o[i + 1] * w - fyp) * ky) / w); i += 2 }
                }
                else -> {
                    val dx = (x - ox) / w; val dy = (y - oy) / w
                    var i = 0
                    while (i + 1 < o.size) { st.p.add(o[i] + dx); st.p.add(o[i + 1] + dy); i += 2 }
                }
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            // The pen turned over rubs out even when the pens are put away.
            if (!on && !(Stylus.turnedOver(e) && strokes.isNotEmpty())) return false
            if (Stylus.erasing(e)) sel = null
            // Pen only: a finger still scrolls the card.
            if (penOnly && e.actionMasked == MotionEvent.ACTION_DOWN && !Stylus.isPen(e)) return false
            val w = width.toFloat().coerceAtLeast(1f)
            // The eraser, or the pen's side button or its back end: rub out what it passes over.
            if ((tool == 5 || Stylus.erasing(e)) && sel == null) {
                removeCallbacks(hold)
                cur?.let { strokes.remove(it); cur = null }
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); rubbed = false; if (rubOut(e.x, e.y, w)) rubbed = true }
                    MotionEvent.ACTION_MOVE -> {
                        for (h in 0 until e.historySize) if (rubOut(e.getHistoricalX(h), e.getHistoricalY(h), w)) rubbed = true
                        if (rubOut(e.x, e.y, w)) rubbed = true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (rubbed) store(); rubbed = false }
                }
                return true
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    sx = e.x; sy = e.y; swallow = false; pressStroke = null
                    sel?.let { st ->
                        // Something is picked up: a handle, the thing itself, or a tap away that puts it down.
                        val hs = handles(st, w)
                        val h = hs.indexOfFirst { hypot(it.first - e.x, it.second - e.y) < 24 * d }
                        val inside = bounds(st.p, w).apply { inset(-16 * d, -16 * d) }.contains(e.x, e.y)
                        if (h >= 0 || inside || hitTest(e.x, e.y, w) === st) {
                            grab = if (h < 0) 0 else if (hs.size == 2) h + 1 else h + 3
                            orig = ArrayList(st.p); ox = e.x; oy = e.y
                        } else { sel = null; swallow = true; store() }
                        invalidate()
                        return true
                    }
                    val hl = tool == 2
                    val st = Stroke(if (hl) (colour and 0x00FFFFFF) or 0x59000000 else colour, if (hl) 16f else nib, arrayListOf(e.x / w, e.y / w),
                        if (tool == 6) (if (colour2 != 0) colour2 else colour) else 0)
                    strokes.add(st); cur = st; invalidate()
                    postDelayed(hold, 450)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (swallow) return true
                    if (sel != null) { dragSelected(e.x, e.y, w); invalidate(); return true }
                    if (hypot(e.x - sx, e.y - sy) > 8 * d) removeCallbacks(hold)
                    cur?.let { st ->
                        if (tool == 1) {
                            for (h in 0 until e.historySize) { st.p.add(e.getHistoricalX(h) / w); st.p.add(e.getHistoricalY(h) / w) }
                            st.p.add(e.x / w); st.p.add(e.y / w)
                        } else shape(st, e.x, e.y, w)
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(hold)
                    if (swallow) { swallow = false; return true }
                    if (sel != null) { store(); invalidate(); return true }
                    cur?.let { st ->
                        // A tap with a drawing tool leaves a dot only for the pen; a shape too small to see is dropped.
                        if (tool != 1 && hypot(e.x - sx, e.y - sy) < 6 * d) strokes.remove(st)
                        cur = null; store(); invalidate()
                    }
                }
            }
            return true
        }

        private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF2D7FF9.toInt() }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            for (st in strokes) {
                val p = st.p; if (p.size < 2) continue
                pen.color = st.c; pen.strokeWidth = st.w * d
                // A highlight lies flat with square ends, like a real marker.
                pen.strokeCap = if ((st.c ushr 24) < 0xFF) Paint.Cap.SQUARE else Paint.Cap.ROUND
                if (st.d2 != 0 && p.size >= 4) {
                    // Two straight lines side by side, the first above (or left of) the second.
                    val x1 = p[0] * w; val y1 = p[1] * w; val x2 = p[p.size - 2] * w; val y2 = p[p.size - 1] * w
                    val len = hypot(x2 - x1, y2 - y1).coerceAtLeast(1f)
                    var nx = -(y2 - y1) / len; var ny = (x2 - x1) / len
                    if (ny > 0 || (ny == 0f && nx > 0)) { nx = -nx; ny = -ny }
                    val g = st.w * d * 1.1f + 1.5f * d
                    c.drawLine(x1 + nx * g, y1 + ny * g, x2 + nx * g, y2 + ny * g, pen)
                    pen.color = st.d2
                    c.drawLine(x1 - nx * g, y1 - ny * g, x2 - nx * g, y2 - ny * g, pen)
                    continue
                }
                val path = Path(); path.moveTo(p[0] * w, p[1] * w)
                var i = 2
                while (i + 1 < p.size) { path.lineTo(p[i] * w, p[i + 1] * w); i += 2 }
                if (InkDot.has(FloatArray(p.size) { p[it] * w }, InkDot.tremble(st.w * d))) {
                    InkDot.into(path, p[0] * w, p[1] * w); if ((st.c ushr 24) == 0xFF) pen.strokeWidth = st.w * d * InkDot.FULL
                }
                c.drawPath(path, pen)
            }
            // What is picked up: a light dashed box and small rings to grab.
            sel?.let { st ->
                if (st.p.size > 4) {
                    val b = bounds(st.p, w).apply { inset(-6 * d, -6 * d) }
                    selPaint.strokeWidth = 1.2f * d; selPaint.pathEffect = DashPathEffect(floatArrayOf(6 * d, 5 * d), 0f)
                    c.drawRect(b, selPaint); selPaint.pathEffect = null
                }
                selPaint.strokeWidth = 2f * d
                for ((hx, hy) in handles(st, w)) c.drawCircle(hx, hy, 6 * d, selPaint)
            }
        }
        /** Puts down whatever is picked up, e.g. when the pen is switched off. */
        fun drop() { if (sel != null) { sel = null; store(); invalidate() } }
    }

    /**
     * The floating pen palette, the same as the study book's: a white bar that can be dragged anywhere,
     * folded to a dot, laid along or stood up the side, with the pens, the shapes, undo, clear, the
     * colour well (colours and thickness) and the pen-only switch.
     */
    private class CardPalette(val act: Activity, val host: FrameLayout, val layer: InkLayer) {
        private val d = act.resources.displayMetrics.density
        private fun dp(v: Int) = (v * d).toInt()
        private val prefs = VaultLock.prefs(act)
        private var view: View? = null
        private val colours = PAPER_INKS

        init {
            layer.tool = prefs.getInt("sc_tool", 0)
            layer.colour = prefs.getInt("sc_ink", INK)
            layer.nib = prefs.getFloat("sc_nib", 2.8f)
            layer.penOnly = prefs.getBoolean("sc_pen_only", false)
            layer.colour2 = prefs.getInt("sc_ink2", 0)
        }

        fun show(on: Boolean) { view?.let { host.removeView(it) }; view = null; if (on) build() }

        private fun refresh() {
            prefs.edit().putInt("sc_tool", layer.tool).putInt("sc_ink", layer.colour).putFloat("sc_nib", layer.nib)
                .putBoolean("sc_pen_only", layer.penOnly).putInt("sc_ink2", layer.colour2).apply()
            show(true)
        }

        private fun build() {
            val panel = if (prefs.getBoolean("sc_pal_min", false)) dot() else bar()
            host.addView(panel, FrameLayout.LayoutParams(-2, -2))
            view = panel
            panel.visibility = View.INVISIBLE
            panel.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    if (v.width == 0 || host.width == 0) return
                    v.removeOnLayoutChangeListener(this)
                    val fx = prefs.getFloat("sc_pal_x", 0.5f); val fy = prefs.getFloat("sc_pal_y", 0.9f)
                    v.x = (fx * host.width - v.width / 2f).coerceIn(0f, (host.width - v.width).coerceAtLeast(0).toFloat())
                    v.y = (fy * host.height - v.height / 2f).coerceIn(0f, (host.height - v.height).coerceAtLeast(0).toFloat())
                    v.visibility = View.VISIBLE
                }
            })
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        private fun dragger(handle: View, panel: View, tap: () -> Unit) {
            var dx = 0f; var dy = 0f; var sx = 0f; var sy = 0f; var moved = false
            handle.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { dx = panel.x - e.rawX; dy = panel.y - e.rawY; sx = e.rawX; sy = e.rawY; moved = false }
                    MotionEvent.ACTION_MOVE -> {
                        if (!moved && (abs(e.rawX - sx) > dp(6) || abs(e.rawY - sy) > dp(6))) moved = true
                        if (moved) {
                            panel.x = (e.rawX + dx).coerceIn(0f, (host.width - panel.width).coerceAtLeast(0).toFloat())
                            panel.y = (e.rawY + dy).coerceIn(0f, (host.height - panel.height).coerceAtLeast(0).toFloat())
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (moved) prefs.edit().putFloat("sc_pal_x", (panel.x + panel.width / 2f) / host.width.coerceAtLeast(1))
                            .putFloat("sc_pal_y", (panel.y + panel.height / 2f) / host.height.coerceAtLeast(1)).apply()
                        else tap()
                    }
                }
                true
            }
        }

        private fun bg(radius: Int) = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(radius).toFloat(); setColor(0xF5F4F4F7.toInt()); setStroke(dp(1), 0x22000000)
        }
        private fun oval(fill: Int, stroke: Int = 0, sw: Int = 0) = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(fill); if (sw > 0) setStroke(dp(sw), stroke)
        }

        private fun dot(): View {
            val f = FrameLayout(act).apply { background = oval(0xF5F4F4F7.toInt(), layer.colour, 3); elevation = dp(8).toFloat() }
            f.addView(PenGlyph(act, if (layer.tool in 0..2) layer.tool else 0).apply { on = true; tint = layer.colour; isClickable = false },
                FrameLayout.LayoutParams(dp(30), dp(40), Gravity.CENTER))
            f.minimumWidth = dp(54); f.minimumHeight = dp(54)
            dragger(f, f) { prefs.edit().putBoolean("sc_pal_min", false).apply(); refresh() }
            return f
        }

        private fun bar(): View {
            val vert = prefs.getBoolean("sc_pal_vert", false)
            fun lp(along: Int, across: Int) = if (vert) LinearLayout.LayoutParams(dp(across), dp(along)) else LinearLayout.LayoutParams(dp(along), dp(across))
            fun gap(lp: LinearLayout.LayoutParams, n: Int) = lp.apply { if (vert) { topMargin = dp(n); bottomMargin = dp(n) } else { marginStart = dp(n); marginEnd = dp(n) } }
            val bar = LinearLayout(act).apply {
                orientation = if (vert) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                gravity = if (vert) Gravity.START or Gravity.CENTER_HORIZONTAL else Gravity.BOTTOM or Gravity.CENTER_VERTICAL
                background = bg(22); elevation = dp(10).toFloat()
                if (vert) setPadding(0, dp(6), 0, dp(10)) else setPadding(dp(6), 0, dp(10), 0)
                clipToOutline = true
            }
            fun glyph(t: String, size: Float, go: () -> Unit) = TextView(act).apply {
                text = t; textSize = size; gravity = Gravity.CENTER; setTextColor(0xFF3A3A3C.toInt()); setOnClickListener { go() }
            }
            fun divider() = bar.addView(View(act).apply { setBackgroundColor(0x22000000) },
                gap((if (vert) LinearLayout.LayoutParams(dp(30), dp(1)) else LinearLayout.LayoutParams(dp(1), dp(30))).apply { gravity = Gravity.CENTER }, 5))
            val grip = glyph("⠿", 18f) {}
            bar.addView(grip, lp(30, 56))
            dragger(grip, bar) { prefs.edit().putBoolean("sc_pal_min", true).apply(); refresh() }
            for (k in 0..2) bar.addView(PenGlyph(act, k).apply {
                on = layer.tool == k; tint = layer.colour; sideways = vert
                contentDescription = listOf("Straight pen", "Pen", "Highlighter")[k]
                setOnClickListener { layer.tool = k; refresh() }
            }, gap(lp(34, 56), 3))
            divider()
            for ((k, t) in listOf(3 to "◯", 4 to "▢", 6 to (if (vert) "║" else "═"))) bar.addView(glyph(t, if (k == 6) 22f else 19f) { layer.tool = if (layer.tool == k) 0 else k; refresh() }.apply {
                if (layer.tool == k) { setTextColor(0xFFFFFFFF.toInt()); background = oval(0xFF2D7FF9.toInt()) }
            }, gap(lp(36, 36).apply { gravity = Gravity.CENTER }, 3))
            divider()
            bar.addView(glyph("↶", 20f) { layer.undo() }, lp(38, 56))
            // The eraser: tap to rub out with it; hold it to take everything off the card.
            bar.addView(EraserGlyph(act).apply {
                on = layer.tool == 5; contentDescription = "Eraser — hold to clear the card"
                setOnClickListener { layer.tool = if (layer.tool == 5) 0 else 5; refresh() }
                setOnLongClickListener {
                    android.app.AlertDialog.Builder(act).setMessage("Take all your writing off this card?")
                        .setPositiveButton("Clear") { _, _ -> layer.clear() }.setNegativeButton("Cancel", null).show()
                    true
                }
            }, gap(lp(36, 44).apply { gravity = Gravity.CENTER }, 3))
            val well = View(act).apply {
                background = oval(layer.colour, 0xFFFFFFFF.toInt(), 3); elevation = dp(2).toFloat()
                setOnClickListener { v -> colourPop(v) }
            }
            bar.addView(well, gap(LinearLayout.LayoutParams(dp(30), dp(30)).apply { gravity = Gravity.CENTER }, 6))
            bar.addView(glyph(if (layer.penOnly) "✏" else "✍", 18f) {
                layer.penOnly = !layer.penOnly
                Toast.makeText(act, if (layer.penOnly) "✏ Pen only — your finger scrolls" else "✍ Pen and finger both write", Toast.LENGTH_SHORT).show()
                refresh()
            }.apply { if (layer.penOnly) { setTextColor(0xFFFFFFFF.toInt()); background = oval(0xFF2D7FF9.toInt()) } }, gap(lp(36, 36).apply { gravity = Gravity.CENTER }, 3))
            bar.addView(glyph(if (vert) "⇆" else "⇅", 18f) { prefs.edit().putBoolean("sc_pal_vert", !vert).apply(); refresh() }, lp(38, 56))
            return bar
        }

        private fun colourPop(anchor: View) {
            val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; background = bg(18); elevation = dp(12).toFloat(); setPadding(dp(12), dp(12), dp(12), dp(10)) }
            val pop = android.widget.PopupWindow(box, -2, -2, true)
            // The double line: which of its two lines the colour is for (the second can match the first).
            var second = false
            val grid = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            fun fill() {
                grid.removeAllViews()
                val now = if (second) (if (layer.colour2 != 0) layer.colour2 else layer.colour) else layer.colour
                for (r in 0 until (colours.size + 7) / 8) {
                    val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                    for (c in colours.copyOfRange(r * 8, minOf(r * 8 + 8, colours.size))) row.addView(View(act).apply {
                        background = oval(c, if (c == now) 0xFF2D7FF9.toInt() else 0x33000000, if (c == now) 3 else 1)
                        setOnClickListener { if (second) layer.colour2 = c else layer.colour = c; pop.dismiss(); refresh() }
                    }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
                    grid.addView(row)
                }
            }
            if (layer.tool == 6) {
                val tabs = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(6)) }
                val t1 = TextView(act); val t2 = TextView(act); val same = TextView(act)
                fun paintTabs() {
                    for ((tv, onIt) in listOf(t1 to !second, t2 to second)) {
                        tv.setTextColor(if (onIt) 0xFFFFFFFF.toInt() else 0xFF3A3A3C.toInt())
                        tv.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(if (onIt) 0xFF2D7FF9.toInt() else 0x14000000) }
                    }
                }
                for ((tv, label) in listOf(t1 to "Line 1", t2 to "Line 2", same to "Same colour")) {
                    tv.text = label; tv.textSize = 13f; tv.setPadding(dp(12), dp(6), dp(12), dp(6))
                    tabs.addView(tv, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
                }
                same.setTextColor(0xFF2D7FF9.toInt())
                t1.setOnClickListener { second = false; paintTabs(); fill() }
                t2.setOnClickListener { second = true; paintTabs(); fill() }
                same.setOnClickListener { layer.colour2 = 0; pop.dismiss(); refresh() }
                paintTabs()
                box.addView(tabs)
            }
            fill()
            box.addView(grid)
            val nibs = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }
            for (w in listOf(2f, 2.8f, 4.5f, 7f)) nibs.addView(FrameLayout(act).apply {
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(if (layer.nib == w) 0x332D7FF9 else 0) }
                addView(View(act).apply { background = oval(0xFF3A3A3C.toInt()) }, FrameLayout.LayoutParams(dp((w * 2.4f).toInt()), dp((w * 2.4f).toInt()), Gravity.CENTER))
                setOnClickListener { layer.nib = w; pop.dismiss(); refresh() }
            }, LinearLayout.LayoutParams(dp(40), dp(36)).apply { marginEnd = dp(4) })
            box.addView(nibs)
            box.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val loc = IntArray(2); anchor.getLocationOnScreen(loc)
            val above = loc[1] > box.measuredHeight + dp(40)
            pop.showAsDropDown(anchor, -box.measuredWidth / 2 + anchor.width / 2, if (above) -anchor.height - box.measuredHeight - dp(14) else dp(10))
        }
    }

    /** A pen drawn as it stands in the palette: 0 the straight pen (a ruler on it), 1 the pen, 2 the highlighter. */
    private class PenGlyph(ctx: Context, val kind: Int) : View(ctx) {
        var on = false
        var tint = 0xFF000000.toInt()
        var sideways = false
        private val u = ctx.resources.displayMetrics.density
        private val pp = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            if (sideways) { c.save(); c.translate(0f, height.toFloat()); c.rotate(-90f) }
            val w = (if (sideways) height else width).toFloat(); val h = (if (sideways) width else height).toFloat(); val cx = w / 2
            val bw = w * 0.62f
            val top = h * 0.40f + if (on) 0f else h * 0.16f
            val tipH = if (kind == 2) h * 0.20f else h * 0.28f
            val r = 3 * u
            pp.style = Paint.Style.FILL; pp.color = 0xFFFFFFFF.toInt()
            c.drawRoundRect(cx - bw / 2, top, cx + bw / 2, h + r * 2, r, r, pp)
            pp.style = Paint.Style.STROKE; pp.strokeWidth = u; pp.color = 0x33000000
            c.drawRoundRect(cx - bw / 2, top, cx + bw / 2, h + r * 2, r, r, pp)
            val tip = Path()
            if (kind == 2) {
                tip.moveTo(cx - bw / 2, top); tip.lineTo(cx - bw * 0.32f, top - tipH * 0.6f)
                tip.lineTo(cx + bw * 0.32f, top - tipH); tip.lineTo(cx + bw / 2, top); tip.close()
                pp.style = Paint.Style.FILL; pp.color = (tint and 0x00FFFFFF) or 0xDD000000.toInt(); c.drawPath(tip, pp)
            } else {
                tip.moveTo(cx - bw / 2, top); tip.lineTo(cx, top - tipH); tip.lineTo(cx + bw / 2, top); tip.close()
                pp.style = Paint.Style.FILL; pp.color = if (kind == 1) 0xFFE8D9BC.toInt() else 0xFFD9DCE1.toInt(); c.drawPath(tip, pp)
                val pt = Path(); val f = 0.38f
                pt.moveTo(cx - bw / 2 * f, top - tipH * (1 - f)); pt.lineTo(cx, top - tipH); pt.lineTo(cx + bw / 2 * f, top - tipH * (1 - f)); pt.close()
                pp.color = tint; c.drawPath(pt, pp)
            }
            pp.style = Paint.Style.STROKE; pp.color = 0x33000000; c.drawPath(tip, pp)
            pp.style = Paint.Style.FILL; pp.color = tint
            c.drawRect(cx - bw / 2, top + h * 0.10f, cx + bw / 2, top + h * 0.15f, pp)
            if (kind == 0) {
                pp.color = 0xFF8E8E93.toInt(); pp.strokeWidth = u
                var y = top + h * 0.22f; var i = 0
                while (y < h) { c.drawLine(cx - bw / 2, y, cx - bw / 2 + if (i % 2 == 0) bw * 0.45f else bw * 0.25f, y, pp); y += h * 0.06f; i++ }
            }
            if (sideways) c.restore()
        }
    }

    /** The eraser, as it stands in a palette: a block with a band round it, ringed blue while in use. */
    class EraserGlyph(ctx: Context) : View(ctx) {
        var on = false
            set(v) { field = v; invalidate() }
        private val u = ctx.resources.displayMetrics.density
        private val pp = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND }
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            if (on) { pp.style = Paint.Style.FILL; pp.color = 0xFF2D7FF9.toInt(); c.drawCircle(cx, cy, minOf(width, height) / 2f - u, pp) }
            c.save(); c.rotate(-35f, cx, cy)
            val bw = minOf(width, height) * 0.62f; val bh = bw * 0.46f
            val r = RectF(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2)
            pp.style = Paint.Style.FILL; pp.color = 0xFFFF8FA3.toInt(); c.drawRoundRect(r, 3 * u, 3 * u, pp)
            pp.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(RectF(r.left, r.top, r.left + bw * 0.38f, r.bottom), 3 * u, 3 * u, pp)
            pp.color = 0xFF2D7FF9.toInt(); c.drawRect(r.left + bw * 0.38f, r.top, r.left + bw * 0.48f, r.bottom, pp)
            pp.style = Paint.Style.STROKE; pp.strokeWidth = 1.4f * u; pp.color = if (on) 0xFFFFFFFF.toInt() else 0xFF3A3A3C.toInt()
            c.drawRoundRect(r, 3 * u, 3 * u, pp)
            c.restore()
        }
    }

    /** A pen's quick underline under the card's title. */
    private class Squiggle(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = RED; style = Paint.Style.STROKE; strokeWidth = 2.4f * ctx.resources.displayMetrics.density; strokeCap = Paint.Cap.ROUND }
        override fun onDraw(c: Canvas) {
            val path = Path(); val h = height / 2f
            path.moveTo(2f, h)
            var x = 2f; var up = true
            while (x < width - 2) { path.quadTo(x + 9f, if (up) h - 4f else h + 4f, x + 18f, h); x += 18f; up = !up }
            c.drawPath(path, p)
        }
    }

    /**
     * The drawing, made line by line as a hand would make it: each item is turned into slightly
     * uneven pen strokes, and the strokes are drawn out over time, then words written in.
     */
    private class SketchBoard(ctx: Context, val items: JSONArray, val hand: Typeface) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = hand }
        private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = HIGHLIGHT; style = Paint.Style.FILL }
        private val paperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (PAPER and 0x00FFFFFF) or (0xEE shl 24); style = Paint.Style.FILL }

        /** One stroke of the pen, or one word written. */
        private class Op(val path: Path?, val colour: Int, val width: Float, val dashed: Boolean = false,
                         val text: String? = null, val tx: Float = 0f, val ty: Float = 0f, val size: Float = 0f, val hl: Boolean = false,
                         val filled: Boolean = false, val cap: Int = 0, val rot: Float = 0f, val face: Int = 0,
                         val px: Float = 0f, val py: Float = 0f) {
            /** Written over a line: the paper is cleared under the word first, so no line runs through it. */
            var knock = false
            val len: Float = path?.let { PathMeasure(it, false).let { m -> var l = 0f; do { l += m.length } while (m.nextContour()); l } } ?: 0f
            var start = 0L; var dur = 0L
        }
        private var ops: List<Op> = emptyList()
        private var builtFor = 0
        private var t0 = 0L

        fun replay() { t0 = SystemClock.uptimeMillis(); invalidate() }

        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            val screenH = resources.displayMetrics.heightPixels
            setMeasuredDimension(width, minOf((width * 0.62f).toInt(), (screenH * 0.62f).toInt()).coerceAtLeast((220 * d).toInt()))
        }

        private fun colourOf(o: JSONObject) = when (o.optString("c").lowercase()) {
            "red" -> RED; "green" -> GREEN; "black" -> BLACK; "purple" -> PURPLE; "orange" -> ORANGE; "teal" -> TEAL; "brown" -> BROWN
            "yellow" -> 0xFFB8860B.toInt(); "gray", "grey" -> 0xFF6B7280.toInt(); else -> INK
        }
        /** A fill for a free shape, in a real paint colour. */
        private fun fillOf(c: String): Int? = when (c.lowercase()) {
            "yellow" -> 0xFFF2C200.toInt(); "red" -> 0xFFC8102E.toInt(); "black" -> 0xFF15171A.toInt(); "white" -> 0xFFFFFFFF.toInt()
            "gray", "grey", "asphalt" -> 0xFF555B63.toInt(); "green" -> 0xFF5DAE6B.toInt(); "blue" -> 0xFF5B8DEF.toInt(); "orange" -> 0xFFFF6A13.toInt()
            "" -> null; else -> null
        }

        /** A little unevenness, the same every time for the same drawing. */
        private val rnd = java.util.Random(items.toString().hashCode().toLong())
        private fun j(a: Float) = (rnd.nextFloat() - 0.5f) * 2f * a

        private fun shaky(pts: List<Pair<Float, Float>>, closed: Boolean = false): Path {
            val p = Path()
            if (pts.isEmpty()) return p
            val wob = 0.9f * d
            var first = true
            for (k in 0 until pts.size - 1) {
                val (x1, y1) = pts[k]; val (x2, y2) = pts[k + 1]
                val n = (hypot(x2 - x1, y2 - y1) / (14 * d)).toInt().coerceAtLeast(1)
                val nx = -(y2 - y1); val ny = x2 - x1; val nl = hypot(nx, ny).coerceAtLeast(1f)
                for (s in 0..n) {
                    if (s == 0 && !first) continue
                    val f = s / n.toFloat()
                    val o = if (s == 0 || s == n) 0f else j(wob)
                    val x = x1 + (x2 - x1) * f + nx / nl * o; val y = y1 + (y2 - y1) * f + ny / nl * o
                    if (first) { p.moveTo(x, y); first = false } else p.lineTo(x, y)
                }
            }
            if (closed) p.close()
            return p
        }

        private fun smooth(pts: List<Pair<Float, Float>>): Path {
            val p = Path()
            if (pts.size < 2) return p
            p.moveTo(pts[0].first, pts[0].second)
            for (k in 0 until pts.size - 1) {
                val p0 = pts[maxOf(0, k - 1)]; val p1 = pts[k]; val p2 = pts[k + 1]; val p3 = pts[minOf(pts.size - 1, k + 2)]
                p.cubicTo(p1.first + (p2.first - p0.first) / 6f, p1.second + (p2.second - p0.second) / 6f,
                    p2.first - (p3.first - p1.first) / 6f, p2.second - (p3.second - p1.second) / 6f, p2.first, p2.second)
            }
            return p
        }

        private fun ring(cx: Float, cy: Float, rx: Float, ry: Float = rx, overshoot: Boolean = true): Path {
            val p = Path()
            val a0 = rnd.nextFloat() * 6.28f
            val sweep = if (overshoot) 6.28f * 1.06f else 6.28f
            val n = 44
            for (k in 0..n) {
                val a = a0 + sweep * k / n
                val r = 1f + j(0.025f)
                val x = cx + rx * r * cos(a); val y = cy + ry * r * sin(a)
                if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            return p
        }

        private fun arrowHead(p: Path, x1: Float, y1: Float, x2: Float, y2: Float, size: Float) {
            val a = Math.atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
            for (s in listOf(2.6, -2.6)) {
                p.moveTo(x2, y2)
                p.lineTo((x2 + size * cos(a + s)).toFloat(), (y2 + size * sin(a + s)).toFloat())
            }
        }

        /** How the assistant's numbers map to the box: fractions as asked, or percent / pixels when it slipped. */
        private fun scaleOf(): Double {
            var mx = 0.0
            fun see(v: Double) { if (!v.isNaN()) mx = maxOf(mx, abs(v)) }
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                for (k in listOf("x", "y")) if (o.has(k)) see(o.optDouble(k))
                o.optJSONArray("p")?.let { a -> for (n in 0 until a.length()) see(a.optDouble(n)) }
                o.optJSONArray("to")?.let { a -> for (n in 0 until a.length()) see(a.optDouble(n)) }
            }
            return when { mx <= 1.6 -> 1.0; mx <= 100.0 -> 100.0; else -> mx / 0.98 }
        }

        // ---------------------------------------------------------------- building the drawing

        /** Words wait until every line is down, then each is written where it is clear: [pr] 0 a part's own label, 1 free words, 2 a callout. */
        private class Word(val t: String, val x: Float, val y: Float, val col: Int, val size: Float, val hl: Boolean, val pr: Int,
                           val to: Pair<Float, Float>? = null, val toName: String? = null, val near: Boolean = false)

        private val out = ArrayList<Op>()
        private val words = ArrayList<Word>()
        private val inkBoxes = ArrayList<RectF>()
        private val solid = ArrayList<RectF>()
        private val textBoxes = ArrayList<RectF>()
        private val leaders = ArrayList<FloatArray>()
        private val anchors = HashMap<String, Pair<Float, Float>>()
        private val planes = ArrayList<FloatArray>()
        private val surfaces = ArrayList<(Float) -> Float?>()
        private var bw = 0f; private var bh = 0f; private var kk = 1.0
        private val pad get() = 10 * d
        private val base get() = 2.6f * d

        private fun X(v: Double) = (pad + (v / kk).coerceIn(-0.02, 1.02) * (bw - 2 * pad)).toFloat()
        private fun Y(v: Double) = (pad + (v / kk).coerceIn(-0.02, 1.02) * (bh - 2 * pad)).toFloat()
        /** A size (a radius): a share of the box's smaller side, so a dial is round and fits. */
        private fun S(v: Double) = ((if (v > 1.6) v / kk else v).coerceIn(0.01, 0.6) * minOf(bw, bh)).toFloat()
        private fun pts(a: JSONArray?): List<Pair<Float, Float>> {
            val l = ArrayList<Pair<Float, Float>>()
            if (a != null) { var i = 0; while (i + 1 < a.length()) { l.add(X(a.optDouble(i)) to Y(a.optDouble(i + 1))); i += 2 } }
            return l
        }

        /** Puts a stroke down and remembers where the ink is, so no word is later written over it. */
        private fun ink(p: Path, col: Int, w: Float = base, dashed: Boolean = false) {
            out.add(Op(p, col, w, dashed)); markInk(p)
        }
        private fun markInk(p: Path) {
            val m = PathMeasure(p, false); val xy = FloatArray(2); val r = 3 * d
            do {
                val l = m.length; var s = 0f
                while (s <= l) { if (m.getPosTan(s, xy, null)) inkBoxes.add(RectF(xy[0] - r, xy[1] - r, xy[0] + r, xy[1] + r)); s += 7 * d }
            } while (m.nextContour())
        }
        /** Words printed inside an instrument, at a fixed place. */
        private fun fixedText(t: String, x: Float, y: Float, size: Float, col: Int = BLACK, hl: Boolean = false) {
            out.add(Op(null, col, 0f, text = t, tx = x, ty = y, size = size, hl = hl))
        }
        private fun arrowPx(x1: Float, y1: Float, x2: Float, y2: Float, col: Int, w: Float = base, head: Float = 10 * d) {
            val p = shaky(listOf(x1 to y1, x2 to y2)); arrowHead(p, x1, y1, x2, y2, head); ink(p, col, w)
        }
        private fun dimPx(x: Float, y1: Float, y2: Float, t: String, col: Int, hl: Boolean = false) {
            val top = minOf(y1, y2); val bot = maxOf(y1, y2)
            if (bot - top < 8 * d) return
            val p = shaky(listOf(x to top, x to bot))
            arrowHead(p, x, bot, x, top, 8 * d); arrowHead(p, x, top, x, bot, 8 * d)
            p.moveTo(x - 7 * d, top); p.lineTo(x + 7 * d, top); p.moveTo(x - 7 * d, bot); p.lineTo(x + 7 * d, bot)
            ink(p, col)
            if (t.isNotBlank()) words.add(Word(t, x + 9 * d, (top + bot) / 2 + 6 * d, col, 17f, hl, 0))
        }
        private fun ft(v: Double) = String.format("%,d ft", Math.round(v))
        private fun region(o: JSONObject): RectF {
            val b = o.optJSONArray("box")
            return if (b != null && b.length() >= 4) RectF(X(b.optDouble(0)), Y(b.optDouble(1)), X(b.optDouble(2)), Y(b.optDouble(3)))
            else RectF(pad, pad, bw - pad, bh - pad)
        }
        private fun wave(x1: Float, x2: Float, y: Float): Path {
            val p = Path(); p.moveTo(x1, y); var x = x1; var up = true
            while (x < x2) { p.quadTo(x + 7 * d, if (up) y - 4 * d else y + 4 * d, x + 14 * d, y); x += 14 * d; up = !up }
            return p
        }

        private fun build() {
            bw = width.toFloat(); bh = height.toFloat()
            if (bw <= 0f) return
            kk = scaleOf()
            out.clear(); words.clear(); inkBoxes.clear(); solid.clear(); textBoxes.clear(); leaders.clear(); anchors.clear(); planes.clear(); surfaces.clear()
            val dims = ArrayList<JSONObject>()
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                val col = colourOf(o)
                when (o.optString("k").lowercase()) {
                    // Whole scenes the app draws exactly right.
                    "altitudes" -> sceneAltitudes(o, region(o))
                    "forces" -> sceneForces(o, region(o))
                    "airfoil" -> sceneAirfoil(o, region(o))
                    "pattern" -> scenePattern(o, region(o))
                    "groundeffect" -> sceneGroundEffect(o, region(o))
                    "gyro" -> sceneGyro(o, region(o))
                    "pitotstatic" -> scenePitotStatic(o, region(o))
                    "electrical", "battery", "alternator" -> sceneElectrical(o, region(o))
                    "prop", "propeller" -> sceneProp(o, region(o))
                    "powerchange", "levers" -> scenePowerChange(o, region(o))
                    "runwaymarks", "runwaymarkings" -> sceneRunwayMarks(o, region(o))
                    "holdshort", "holding" -> sceneHoldShort(o, region(o))
                    "signs" -> sceneSigns(o, region(o))
                    "segmentedcircle" -> sceneSegmentedCircle(o, region(o))
                    "windsock", "windcone" -> sceneWindsock(o, region(o))
                    "crosswind" -> sceneCrosswind(o, region(o))
                    "sign" -> {
                        val sh = minOf(bh * 0.13f, 34 * d)
                        sign(o.optString("type", "info"), o.optString("t"), X(o.optDouble("x", 0.4 * kk)), Y(o.optDouble("y", 0.5 * kk)), sh)
                    }
                    "turncoord" -> turnCoordinator(X(o.optDouble("x", 0.5 * kk)), Y(o.optDouble("y", 0.5 * kk)), S(o.optDouble("r", 0.3)),
                        o.optDouble("rate", 0.0).toFloat(), o.optDouble("ball", 0.0).toFloat())
                    // Instruments.
                    "altimeter" -> altimeter(X(o.optDouble("x", 0.5 * kk)), Y(o.optDouble("y", 0.5 * kk)), S(o.optDouble("r", 0.3)),
                        o.optDouble("alt", 0.0), o.optString("set", "29.92"), col)
                    "airspeed" -> airspeed(o, X(o.optDouble("x", 0.5 * kk)), Y(o.optDouble("y", 0.5 * kk)), S(o.optDouble("r", 0.3)), col)
                    "attitude" -> attitude(X(o.optDouble("x", 0.5 * kk)), Y(o.optDouble("y", 0.5 * kk)), S(o.optDouble("r", 0.3)),
                        o.optDouble("pitch", 0.0).toFloat(), o.optDouble("bank", 0.0).toFloat())
                    "heading" -> heading(X(o.optDouble("x", 0.5 * kk)), Y(o.optDouble("y", 0.5 * kk)), S(o.optDouble("r", 0.3)), o.optDouble("hdg", 0.0).toFloat(), col)
                    "vsi" -> vsi(X(o.optDouble("x", 0.5 * kk)), Y(o.optDouble("y", 0.5 * kk)), S(o.optDouble("r", 0.3)), o.optDouble("fpm", 0.0), col)
                    "gauge" -> gauge(X(o.optDouble("x", 0.5 * kk)), Y(o.optDouble("y", 0.5 * kk)), S(o.optDouble("r", 0.3)),
                        o.optDouble("min", 0.0), o.optDouble("max", 100.0), o.optDouble("v", 0.0), o.optString("t"), col)
                    // Free drawing.
                    "line", "dashed" -> {
                        val l = pts(o.optJSONArray("p")); if (l.size < 2) continue
                        ink(shaky(l), col, base, dashed = o.optString("k") == "dashed")
                        // A level line is something a height can be measured to.
                        if (l.size == 2 && abs(l[0].second - l[1].second) < 4 * d) {
                            val y = l[0].second; val a = minOf(l[0].first, l[1].first); val b = maxOf(l[0].first, l[1].first)
                            surfaces.add { x -> if (x in a - 20 * d..b + 20 * d) y else null }
                        }
                    }
                    "curve" -> ink(smooth(pts(o.optJSONArray("p"))), col)
                    "arrow" -> {
                        val l = pts(o.optJSONArray("p")); if (l.size < 2) continue
                        val p = shaky(l)
                        arrowHead(p, l[l.size - 2].first, l[l.size - 2].second, l.last().first, l.last().second, 10 * d)
                        ink(p, col)
                    }
                    "dim" -> dims.add(o)
                    "rect" -> {
                        val a = o.optJSONArray("p") ?: continue
                        val x1 = X(a.optDouble(0)); val y1 = Y(a.optDouble(1)); val x2 = X(a.optDouble(2)); val y2 = Y(a.optDouble(3))
                        fillOf(o.optString("fill"))?.let { paintFill(rectPath(x1, y1, x2, y2), it, keepClear = false) }
                        ink(shaky(listOf(x1 to y1, x2 to y1, x2 to y2, x1 to y2, x1 to y1)), col)
                    }
                    "circle" -> ink(ring(X(o.optDouble("x")), Y(o.optDouble("y")), S(o.optDouble("r", 0.08)) * 0.8f), col)
                    "text" -> words.add(Word(o.optString("t"), X(o.optDouble("x")), Y(o.optDouble("y")), col,
                        (18.0 * o.optDouble("s", 1.0)).toFloat().coerceIn(13f, 30f), o.optBoolean("hl"), 1))
                    "note" -> {
                        val to = o.opt("to")
                        val tp = (to as? JSONArray)?.takeIf { it.length() >= 2 }?.let { X(it.optDouble(0)) to Y(it.optDouble(1)) }
                        words.add(Word(o.optString("t"), X(o.optDouble("x", 0.05 * kk)), Y(o.optDouble("y", 0.1 * kk)), if (o.has("c")) col else BLACK,
                            17f, o.optBoolean("hl"), 2, to = tp, toName = (to as? String)?.lowercase()))
                    }
                    "check" -> { val x = X(o.optDouble("x")); val y = Y(o.optDouble("y"))
                        ink(shaky(listOf(x - 10 * d to y, x - 3 * d to y + 8 * d, x + 12 * d to y - 10 * d)), if (o.has("c")) col else GREEN, base * 1.3f) }
                    "cross" -> { val x = X(o.optDouble("x")); val y = Y(o.optDouble("y"))
                        val p = shaky(listOf(x - 9 * d to y - 9 * d, x + 9 * d to y + 9 * d)); p.addPath(shaky(listOf(x + 9 * d to y - 9 * d, x - 9 * d to y + 9 * d)))
                        ink(p, if (o.has("c")) col else RED, base * 1.3f) }
                    "ground" -> {
                        val y = Y(o.optDouble("y", 0.9 * kk))
                        out.add(Op(rectPath(pad, y, bw - pad, y + 14 * d), 0xFFCFE3B0.toInt(), 0f, filled = true))
                        val p = shaky(listOf(pad to y, bw - pad to y))
                        var x = pad + 10 * d
                        while (x < bw - pad - 6 * d) { p.moveTo(x, y); p.lineTo(x - 2 * d, y - 5 * d); p.moveTo(x + 3 * d, y); p.lineTo(x + 5 * d, y - 4 * d); x += 26 * d }
                        ink(p, if (o.has("c")) col else 0xFF4E7A32.toInt()); surfaces.add { y }; anchors["ground"] = bw / 2 to y
                    }
                    "sea" -> {
                        val y = Y(o.optDouble("y", 0.94 * kk))
                        out.add(Op(rectPath(pad, y, bw - pad, y + 14 * d), 0xFFBFDDF0.toInt(), 0f, filled = true))
                        ink(wave(pad, bw - pad, y), if (o.has("c")) col else 0xFF2F6FB0.toInt()); surfaces.add { y }; anchors["sea"] = bw / 2 to y
                        words.add(Word("Sea level (MSL)", pad + 4 * d, y + 20 * d, col, 15f, false, 0))
                    }
                    "runway" -> {
                        val a = o.optJSONArray("p") ?: continue
                        val x1 = X(a.optDouble(0)); val y = Y(a.optDouble(1)); val x2 = X(a.optDouble(2))
                        out.add(Op(rectPath(x1, y, x2, y + 9 * d), 0xFF4A4F57.toInt(), 0f, filled = true))
                        var x = x1 + 12 * d
                        while (x < x2 - 14 * d) { stripe(x, y + 4.5f * d, x + 9 * d, y + 4.5f * d, 0xFFFFFFFF.toInt(), 1.6f * d); x += 20 * d }
                        ink(shaky(listOf(x1 to y, x2 to y)), 0xFF2B2F36.toInt(), base * 0.7f); surfaces.add { xx -> if (xx in x1..x2) y else null }; anchors["runway"] = (x1 + x2) / 2 to y
                    }
                    "mountain" -> {
                        val a = o.optJSONArray("p") ?: continue
                        val x1 = X(a.optDouble(0)); val x2 = X(a.optDouble(1))
                        val gy = Y(o.optDouble("y", 0.9 * kk)); val h = S(o.optDouble("h", 0.35))
                        val m = (x1 + x2) / 2
                        val l = listOf(x1 to gy, m - (x2 - x1) * 0.12f to gy - h * 0.7f, m to gy - h, m + (x2 - x1) * 0.18f to gy - h * 0.6f, x2 to gy)
                        out.add(Op(poly(*l.flatMap { listOf(it.first, it.second) }.toFloatArray()), 0xFFC9B48E.toInt(), 0f, filled = true))
                        val cap = 0.28f
                        out.add(Op(poly(m - (m - l[1].first) * cap, gy - h + (h - (gy - l[1].second)) * cap, m, gy - h,
                            m + (l[3].first - m) * cap, gy - h + (h - (gy - l[3].second)) * cap), 0xFFFFFFFF.toInt(), 0f, filled = true))
                        ink(shaky(l), if (o.has("c")) col else 0xFF6B5636.toInt())
                        surfaces.add { x ->
                            if (x < x1 || x > x2) null else {
                                var y: Float? = null
                                for (n in 0 until l.size - 1) if (x >= l[n].first && x <= l[n + 1].first) {
                                    val f = (x - l[n].first) / (l[n + 1].first - l[n].first).coerceAtLeast(1f)
                                    y = l[n].second + (l[n + 1].second - l[n].second) * f
                                }
                                y
                            }
                        }
                        anchors["mountain"] = m to gy - h
                    }
                    "cloud" -> {
                        val cx = X(o.optDouble("x")); val cy = Y(o.optDouble("y")); val s = (o.optDouble("s", 1.0) * 14 * d).toFloat()
                        var p = Path()
                        for ((dx, dy, rr) in listOf(Triple(-1.35f, 0.15f, 0.7f), Triple(-0.55f, -0.4f, 0.95f), Triple(0.45f, -0.6f, 1.05f),
                                Triple(1.35f, -0.1f, 0.8f), Triple(2.0f, 0.3f, 0.55f))) {
                            val c1 = Path(); c1.addCircle(cx + dx * s, cy + dy * s, rr * s, Path.Direction.CW)
                            p.op(c1, Path.Op.UNION)
                        }
                        val base0 = Path(); base0.addRect(cx - 1.9f * s, cy, cx + 2.4f * s, cy + 0.75f * s, Path.Direction.CW)
                        p.op(base0, Path.Op.UNION)
                        val cut = Path(); cut.addRect(cx - 4 * s, cy - 4 * s, cx + 4 * s, cy + 0.75f * s, Path.Direction.CW)
                        p.op(cut, Path.Op.INTERSECT)
                        val shade = Path(); shade.addRect(cx - 4 * s, cy + 0.2f * s, cx + 4 * s, cy + 0.75f * s, Path.Direction.CW)
                        shade.op(p, Path.Op.INTERSECT)
                        val dark = o.optString("c").lowercase() in setOf("gray", "grey", "black")
                        out.add(Op(p, if (dark) 0xFFB7BEC8.toInt() else 0xFFF7F9FC.toInt(), 0f, filled = true))
                        out.add(Op(shade, if (dark) 0xFF8E97A3.toInt() else 0xFFDCE4EE.toInt(), 0f, filled = true))
                        ink(p, if (o.has("c") && !dark) col else 0xFF6F7C8C.toInt(), base * 0.8f); anchors["cloud"] = cx to cy
                    }
                    "sun" -> {
                        val cx = X(o.optDouble("x")); val cy = Y(o.optDouble("y")); val r = 12 * d
                        out.add(Op(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }, 0xFFFFD54F.toInt(), 0f, filled = true))
                        val p = ring(cx, cy, r)
                        for (n in 0 until 8) { val a = n * Math.PI / 4; p.moveTo((cx + 1.5f * r * cos(a)).toFloat(), (cy + 1.5f * r * sin(a)).toFloat()); p.lineTo((cx + 2.1f * r * cos(a)).toFloat(), (cy + 2.1f * r * sin(a)).toFloat()) }
                        ink(p, if (o.has("c")) col else 0xFFD08A00.toInt())
                    }
                    "plane" -> {
                        val x = X(o.optDouble("x")); val y = Y(o.optDouble("y"))
                        val s = (o.optDouble("s", 1.0).coerceIn(0.4, 3.0) * minOf(bw, bh) * 0.16).toFloat()
                        val top = o.optString("view", "side") == "top"; val r = o.optDouble("r", 0.0).toFloat()
                        drawPlane(x, y, s, r, top, col)
                        if (!top && abs(r) < 15f) planes.add(floatArrayOf(x, y, s))
                        if (!anchors.containsKey("plane")) anchors["plane"] = x to y
                    }
                }
            }
            // Heights drawn by the assistant: their ends are set on the aeroplane and on the surface they measure from.
            for (o in dims) {
                val a = o.optJSONArray("p") ?: continue
                val x = X(a.optDouble(0)); var y1 = Y(a.optDouble(1)); var y2 = Y(a.optDouble(2))
                if (y1 > y2) { val t = y1; y1 = y2; y2 = t }
                var level: FloatArray? = null
                planes.minByOrNull { abs(it[1] - y1) + abs(it[0] - x) * 0.3f }?.let { pl ->
                    if (abs(pl[0] - x) < bw * 0.4f && abs(pl[1] - y1) < bh * 0.18f) { y1 = pl[1] + 0.29f * pl[2]; level = pl }
                }
                surfaces.mapNotNull { it(x) }.minByOrNull { abs(it - y2) }?.let { sy -> if (abs(sy - y2) < bh * 0.14f && sy > y1) y2 = sy }
                level?.let { pl ->
                    val gap = abs(pl[0] - x)
                    if (gap > pl[2] * 0.7f) {
                        val from = if (x < pl[0]) pl[0] - pl[2] * 0.7f else pl[0] + pl[2] * 0.7f
                        ink(shaky(listOf(from to y1, x to y1)), colourOf(o), 1.4f * d, dashed = true)
                    }
                }
                dimPx(x, y1, y2, o.optString("t"), colourOf(o), o.optBoolean("hl"))
            }
            placeWords()
            // Timing: a stroke takes time by its length, a word a moment; the whole drawing a few seconds.
            var at = 0L
            for (op in out) {
                op.start = at
                op.dur = if (op.text != null) (op.text.length * 12L).coerceIn(100L, 320L) else (op.len / d * 1.1f).toLong().coerceIn(80L, 360L)
                at += op.dur + 12L
            }
            ops = ArrayList(out)
            builtFor = width
        }

        // ---------------------------------------------------------------- words in clear places

        private fun crosses(a: FloatArray, b: FloatArray): Boolean {
            fun o(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float) = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
            val d1 = o(b[0], b[1], b[2], b[3], a[0], a[1]); val d2 = o(b[0], b[1], b[2], b[3], a[2], a[3])
            val d3 = o(a[0], a[1], a[2], a[3], b[0], b[1]); val d4 = o(a[0], a[1], a[2], a[3], b[2], b[3])
            return (d1 > 0) != (d2 > 0) && (d3 > 0) != (d4 > 0)
        }
        private fun crossInk(l: FloatArray): Int {
            val len = hypot(l[2] - l[0], l[3] - l[1]); if (len < 1f) return 0
            var n = 0; var s = len * 0.12f
            while (s < len * 0.82f) {
                val x = l[0] + (l[2] - l[0]) * s / len; val y = l[1] + (l[3] - l[1]) * s / len
                if (inkBoxes.any { it.contains(x, y) }) n++
                s += 6 * d
            }
            return n
        }
        /** How much of a callout's line runs through words already written. */
        private fun crossWords(l: FloatArray): Int {
            val len = hypot(l[2] - l[0], l[3] - l[1]); if (len < 1f) return 0
            var n = 0; var s = 6 * d
            while (s < len - 4 * d) {
                val x = l[0] + (l[2] - l[0]) * s / len; val y = l[1] + (l[3] - l[1]) * s / len
                if (textBoxes.any { it.contains(x, y) }) n++
                s += 5 * d
            }
            return n
        }

        /** The callout's line: from the nearest edge of its words to just short of the spot it explains. */
        private fun leadFrom(r: RectF, tx: Float, ty: Float): FloatArray {
            val sx = tx.coerceIn(r.left, r.right); val sy = if (tx in r.left..r.right) ty.coerceIn(r.top, r.bottom) else r.centerY()
            val len = hypot(tx - sx, ty - sy).coerceAtLeast(1f)
            val ex = tx - (tx - sx) / len * 3 * d; val ey = ty - (ty - sy) / len * 3 * d
            return floatArrayOf(sx, sy, ex, ey)
        }

        private fun placeWords() {
            txt.typeface = hand
            for (w in words.sortedBy { it.pr }) {
                if (w.t.isBlank()) continue
                var sz = w.size * d
                txt.textSize = sz
                var tw = txt.measureText(w.t)
                // Words too long for the drawing are written a little smaller, never cut off at the edge.
                if (tw > bw - 2 * pad) { sz *= (bw - 2 * pad) / tw; txt.textSize = sz; tw = txt.measureText(w.t) }
                fun clampX(x: Float) = x.coerceIn(pad, (bw - pad - tw).coerceAtLeast(pad))
                fun clampY(y: Float) = y.coerceIn(pad + sz, bh - pad)
                fun boxAt(x: Float, y: Float) = RectF(x - 2 * d, y - sz * 0.95f, x + tw + 2 * d, y + sz * 0.3f)
                fun cost(r: RectF): Float {
                    if (r.left < 2 * d || r.right > bw - 2 * d || r.top < 2 * d || r.bottom > bh - 2 * d) return 1e9f
                    var c = 0f
                    for (b in textBoxes) if (RectF.intersects(b, r)) c += 5000f
                    for (b in solid) if (RectF.intersects(b, r)) c += 4000f
                    for (b in inkBoxes) if (RectF.intersects(b, r)) c += 220f
                    return c
                }
                val to = w.to ?: w.toName?.let { anchors[it] }
                var bx = w.x; var by = w.y; var best = Float.MAX_VALUE; var lead: FloatArray? = null
                if (to == null) {
                    for (dy in listOf(0f, -1f, 1f, -2f, 2f, -3f, 3f, -4f, 4f, -5f, 5f, -6f, 6f, -8f, 8f)) for (dx in listOf(0f, -0.5f, 0.5f, -1f, 1f, -1.5f, 1.5f, -2f, 2f)) {
                        val x = clampX(w.x + dx * tw); val y = clampY(w.y + dy * sz * 1.05f)
                        val c = cost(boxAt(x, y)) + abs(dx) * 60f + abs(dy) * 45f
                        if (c < best) { best = c; bx = x; by = y }
                    }
                } else {
                    val (tx, ty) = to
                    val cands = ArrayList<Pair<Float, Float>>()
                    if (w.toName == null) cands.add(clampX(w.x) to clampY(w.y))
                    // Beside the page's edges too, so words can stand clear of a big dial.
                    var yy = -6
                    while (yy <= 6) { val y = ty + yy * sz * 1.2f + sz * 0.35f; cands.add(pad to y); cands.add(bw - pad - tw to y); yy++ }
                    for (rad in listOf(34f, 56f, 84f, 118f, 160f, 210f, 270f, 340f)) for (n in 0 until 16) {
                        val a = n * Math.PI / 8; val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
                        val px = tx + rad * d * ca; val py = ty + rad * d * sa
                        val x = when { ca > 0.35f -> px + 3 * d; ca < -0.35f -> px - tw - 3 * d; else -> px - tw / 2 }
                        val y = when { sa > 0.35f -> py + sz; sa < -0.35f -> py - 3 * d; else -> py + sz * 0.35f }
                        cands.add(x to y)
                    }
                    for ((x, y) in cands) {
                        val r = boxAt(x, y)
                        var c = cost(r); if (c >= 1e9f) continue
                        val l = leadFrom(r, tx, ty)
                        c += hypot(l[2] - l[0], l[3] - l[1]) / d * 0.7f
                        for (o in leaders) if (crosses(o, l)) c += 3000f
                        c += crossInk(l) * 60f
                        c += crossWords(l) * 900f
                        if (c < best) { best = c; bx = x; by = y; lead = l }
                    }
                }
                if (best == Float.MAX_VALUE) {
                    bx = bx.coerceIn(pad, (bw - pad - tw).coerceAtLeast(pad)); by = by.coerceIn(pad + sz, bh - pad)
                    to?.let { lead = leadFrom(boxAt(bx, by), it.first, it.second) }
                }
                val placed = boxAt(bx, by)
                textBoxes.add(placed)
                out.add(Op(null, w.col, 0f, text = w.t, tx = bx, ty = by, size = sz, hl = w.hl).apply {
                    knock = inkBoxes.any { RectF.intersects(it, placed) } || solid.any { RectF.intersects(it, placed) }
                })
                lead?.let { l ->
                    if (hypot(l[2] - l[0], l[3] - l[1]) > 10 * d) {
                        leaders.add(l)
                        val p = shaky(listOf(l[0] to l[1], l[2] to l[3]))
                        arrowHead(p, l[0], l[1], l[2], l[3], 9 * d)
                        out.add(Op(p, w.col, 1.8f * d)); markInk(p)
                    }
                }
            }
        }

        // ---------------------------------------------------------------- scenes drawn exactly

        /** Sea level, the ground under the aeroplane, the aeroplane, and each altitude measured from its own reference. */
        private fun sceneAltitudes(o: JSONObject, R: RectF) {
            val msl = o.optDouble("msl", 5500.0).coerceAtLeast(100.0)
            val terr = o.optDouble("terrain", 0.0).coerceIn(0.0, msl - 100.0)
            val pa = o.optDouble("pressure", Double.NaN)
            val da = o.optDouble("density", Double.NaN)
            val sdp = if (pa.isNaN()) Double.NaN else msl - pa
            val lo = minOf(0.0, if (sdp.isNaN()) 0.0 else sdp)
            val hi = maxOf(msl, if (da.isNaN()) 0.0 else da).coerceAtLeast(lo + 100.0)
            val s = minOf(R.width(), R.height()) * 0.16f
            val top = R.top + s * 0.6f + 8 * d; val bot = R.bottom - 26 * d
            fun ey(v: Double) = (bot - (v - lo) / (hi - lo) * (bot - top)).toFloat()
            fun fx(f: Float) = R.left + R.width() * f
            val sea = ey(0.0)
            ink(wave(R.left, R.right, sea), INK)
            words.add(Word("Sea level (MSL) = 0 ft", R.left + 4 * d, sea + 20 * d, INK, 15f, false, 0))
            anchors["sea"] = fx(0.06f) to sea
            val px = fx(0.48f); val ty = ey(terr)
            if (terr > 0) {
                val rise = sea - ty
                val hill = listOf(fx(0.2f) to sea, fx(0.3f) to ty + rise * 0.3f, fx(0.37f) to ty, fx(0.6f) to ty, fx(0.68f) to ty + rise * 0.35f, fx(0.78f) to sea)
                val p = shaky(hill)
                var x = fx(0.38f) + 8 * d
                while (x < fx(0.6f) - 4 * d) { p.moveTo(x, ty); p.lineTo(x - 6 * d, ty + 7 * d); x += 15 * d }
                ink(p, INK)
                words.add(Word("Ground ${ft(terr)} MSL", fx(0.6f) + 8 * d, ty + 22 * d, INK, 15f, false, 0))
            }
            anchors["terrain"] = fx(0.55f) to ty; anchors["ground"] = fx(0.55f) to ty
            val alt = ey(msl)
            ink(plane(px, alt - 0.29f * s, s, 0f, false), INK)
            anchors["plane"] = px to alt - 0.29f * s
            val trueX = fx(0.1f)
            ink(shaky(listOf(trueX to alt, px - 0.7f * s to alt)), INK, 1.4f * d, dashed = true)
            dimPx(trueX, alt, sea, "True altitude ${ft(msl)} MSL", RED)
            dimPx(px, alt, ty, "Absolute altitude ${ft(msl - terr)} AGL", GREEN)
            anchors["true"] = trueX to (alt + sea) / 2; anchors["absolute"] = px to (alt + ty) / 2
            var lastX = px + 0.7f * s
            if (!sdp.isNaN()) {
                val sy = ey(sdp); val pX = fx(if (da.isNaN()) 0.86f else 0.76f)
                ink(shaky(listOf(R.left to sy, R.right to sy)), BLACK, 1.8f * d, dashed = true)
                words.add(Word("Standard datum plane (29.92\" Hg)", fx(0.5f), sy - 6 * d, BLACK, 15f, false, 0))
                ink(shaky(listOf(lastX to alt, pX to alt)), INK, 1.4f * d, dashed = true); lastX = pX
                dimPx(pX, alt, sy, "Pressure altitude ${ft(pa)}", BLACK)
                anchors["sdp"] = fx(0.5f) to sy; anchors["pressure"] = pX to (alt + sy) / 2
            }
            if (!da.isNaN()) {
                val dy = ey(da); val dX = fx(0.92f)
                ink(plane(dX - 0.5f * s, dy - 0.2f * s, s * 0.7f, 0f, false), PURPLE, 1.6f * d, dashed = true)
                dimPx(dX, dy, sea, "Density altitude ${ft(da)}", PURPLE)
                words.add(Word("performs as if here", dX - 1.2f * s, dy - 0.6f * s, PURPLE, 14f, false, 0))
                anchors["density"] = dX to dy
            }
        }

        /** The four forces on an aeroplane: lift square to the flight path, weight straight down, thrust along the axis, drag back along the path. */
        private fun sceneForces(o: JSONObject, R: RectF) {
            val pitch = o.optDouble("pitch", 0.0).toFloat().coerceIn(-30f, 30f)
            val path = o.optDouble("path", 0.0).toFloat().coerceIn(-30f, 30f)
            val cx = R.centerX(); val cy = R.centerY() + R.height() * 0.03f
            val s = minOf(R.width() * 0.36f, R.height() * 0.6f)
            ink(plane(cx, cy, s, pitch, false), INK)
            fun f(k: String) = o.optDouble(k, 1.0).toFloat().coerceIn(0.3f, 1.6f)
            val v = R.height() * 0.38f; val hz = R.width() * 0.2f
            val g = Math.toRadians(path.toDouble()); val fxv = cos(g).toFloat(); val fyv = -sin(g).toFloat()
            val a = Math.toRadians(pitch.toDouble()); val ax = cos(a).toFloat(); val ay = -sin(a).toFloat()
            val lx = cx + fyv * v * f("lift"); val ly = cy - fxv * v * f("lift")
            arrowPx(cx, cy - s * 0.04f, lx, ly, GREEN, 3.4f * d, 13 * d); words.add(Word("Lift", lx + 8 * d, ly + 6 * d, GREEN, 19f, false, 0))
            val wy = cy + v * f("weight")
            arrowPx(cx, cy + s * 0.12f, cx, wy, RED, 3.4f * d, 13 * d); words.add(Word("Weight", cx + 8 * d, wy, RED, 19f, false, 0))
            val nx = cx + 0.66f * s * ax; val ny = cy + 0.66f * s * ay
            val tx = nx + hz * f("thrust") * ax; val tyy = ny + hz * f("thrust") * ay
            arrowPx(nx, ny, tx, tyy, INK, 3.4f * d, 13 * d); words.add(Word("Thrust", tx - 20 * d, tyy - 14 * d, INK, 19f, false, 0))
            val bx = cx - 0.7f * s * ax; val byy = cy - 0.7f * s * ay
            val dx = bx - hz * f("drag") * fxv; val dyy = byy - hz * f("drag") * fyv
            arrowPx(bx, byy, dx, dyy, BLACK, 3.4f * d, 13 * d); words.add(Word("Drag", dx, dyy - 14 * d, BLACK, 19f, false, 0))
            if (path != 0f || pitch != 0f) {
                ink(shaky(listOf(cx - fxv * R.width() * 0.45f to cy - fyv * R.width() * 0.45f, cx + fxv * R.width() * 0.45f to cy + fyv * R.width() * 0.45f)), BLACK, 1.3f * d, dashed = true)
                words.add(Word("Flight path", cx + fxv * R.width() * 0.3f, cy + fyv * R.width() * 0.3f + 20 * d, BLACK, 15f, false, 0))
            }
            anchors["plane"] = cx to cy; anchors["cg"] = cx to cy; anchors["lift"] = lx to ly; anchors["weight"] = cx to wy
            anchors["thrust"] = tx to tyy; anchors["drag"] = dx to dyy
        }

        /** A wing section in the airflow: chord line, relative wind, the angle of attack between them, and lift. */
        private fun sceneAirfoil(o: JSONObject, R: RectF) {
            val aoa = o.optDouble("aoa", 6.0).toFloat().coerceIn(-10f, 30f)
            val stall = o.optBoolean("stall", false)
            val c = R.width() * 0.48f
            val lx = R.left + R.width() * 0.27f; val ly = R.centerY() + R.height() * 0.04f
            val m = android.graphics.Matrix(); m.setRotate(aoa, lx, ly)
            fun rot(x: Float, y: Float): Pair<Float, Float> { val q = floatArrayOf(x, y); m.mapPoints(q); return q[0] to q[1] }
            val upper = ArrayList<Pair<Float, Float>>(); val lower = ArrayList<Pair<Float, Float>>()
            for (i in 0..28) {
                val xc = ((1 - cos(Math.PI * i / 28)) / 2)
                val yt = 5 * 0.12 * (0.2969 * Math.sqrt(xc) - 0.1260 * xc - 0.3516 * xc * xc + 0.2843 * xc * xc * xc - 0.1015 * xc * xc * xc * xc)
                val yc = if (xc < 0.4) 0.02 / 0.16 * (0.8 * xc - xc * xc) else 0.02 / 0.36 * (0.2 + 0.8 * xc - xc * xc)
                upper.add(rot(lx + (xc * c).toFloat(), ly - ((yc + yt) * c).toFloat()))
                lower.add(rot(lx + (xc * c).toFloat(), ly - ((yc - yt) * c).toFloat()))
            }
            val shape = Path(); shape.moveTo(upper.last().first, upper.last().second)
            for (p in upper.reversed()) shape.lineTo(p.first, p.second)
            for (p in lower) shape.lineTo(p.first, p.second)
            ink(shape, INK, 2.8f * d)
            val te = rot(lx + c, ly); val le = lx to ly
            val c1 = rot(lx - 0.1f * c, ly); val c2 = rot(lx + 1.22f * c, ly)
            ink(shaky(listOf(c1, c2)), BLACK, 1.6f * d, dashed = true)
            // The relative wind: straight at the wing, opposite to the flight path.
            ink(shaky(listOf(lx to ly, lx + 1.25f * c to ly)), INK, 1.2f * d, dashed = true)
            for (k in listOf(-0.3f, 0f, 0.3f)) arrowPx(R.left + 4 * d, ly + k * c, lx - 0.16f * c, ly + k * c, INK, 2f * d)
            words.add(Word("Relative wind", R.left + 4 * d, ly - 0.3f * c - 10 * d, INK, 16f, false, 0))
            val arc = Path(); arc.addArc(RectF(lx - 0.62f * c, ly - 0.62f * c, lx + 0.62f * c, ly + 0.62f * c), 0f, aoa)
            ink(arc, if (stall) RED else INK, 2.2f * d)
            val mid = Math.toRadians(aoa / 2.0)
            words.add(Word("AOA ${if (aoa % 1f == 0f) aoa.toInt().toString() else aoa.toString()}°", lx + 0.66f * c * cos(mid).toFloat() + 6 * d,
                ly + 0.66f * c * sin(mid).toFloat() + 8 * d, if (stall) RED else INK, 18f, true, 0))
            val cp = rot(lx + 0.25f * c, ly - 0.08f * c)
            val lift = (if (stall) 0.32f else 0.6f) * c
            arrowPx(cp.first, cp.second, cp.first, cp.second - lift, GREEN, 3.2f * d, 12 * d)
            words.add(Word("Lift", cp.first + 8 * d, cp.second - lift + 6 * d, GREEN, 18f, false, 0))
            if (stall) {
                for (k in 0 until 4) {
                    val b = upper[14 + k * 3]; val r = c * 0.045f * (1 + k * 0.25f)
                    ink(ring(b.first + r, b.second - r * 1.4f, r, overshoot = false), RED, 1.6f * d)
                }
                words.add(Word("Airflow separates: stall", te.first - 0.3f * c, upper[20].second - c * 0.25f, RED, 16f, true, 0))
            }
            words.add(Word("Leading edge", 0f, 0f, BLACK, 15f, false, 0, to = le, toName = "le"))
            words.add(Word("Trailing edge", 0f, 0f, BLACK, 15f, false, 0, to = te, toName = "te"))
            words.add(Word("Chord line", 0f, 0f, BLACK, 15f, false, 0, to = c2, toName = "chord"))
            anchors["le"] = le; anchors["te"] = te; anchors["chord"] = c2; anchors["upper"] = upper[10]; anchors["lower"] = lower[12]
            anchors["lift"] = cp; anchors["aoa"] = lx + 0.62f * c to ly; anchors["wind"] = R.left + 0.1f * R.width() to ly
        }

        /** A curl of a wingtip vortex, turning down. */
        private fun curl(x: Float, y: Float, r: Float, col: Int) {
            val p = Path(); p.addArc(RectF(x - r, y - r, x + r, y + r), 180f, 200f)
            val a = Math.toRadians(20.0); val ex = (x + r * cos(a)).toFloat(); val ey = (y + r * sin(a)).toFloat()
            arrowHead(p, ex + r * 0.3f, ey - r * 0.4f, ex, ey, r * 0.45f)
            ink(p, col, 2.2f * d)
        }

        /** Ground effect: the same wing high and near the ground — downwash, vortices, the tilt of lift, induced drag. */
        private fun sceneGroundEffect(o: JSONObject, R: RectF) {
            val half = R.height() / 2f
            for (low in listOf(false, true)) {
                val top = R.top + (if (low) half else 0f); val bot = top + half
                val s = minOf(R.width() * 0.34f, half * 0.9f)
                val cx = R.left + R.width() * 0.56f
                val gy = bot - 10 * d
                val cy = if (low) gy - s * 0.42f else top + half * 0.62f
                if (low) {
                    val g = shaky(listOf(R.left to gy, R.right to gy)); var x = R.left + 10 * d
                    while (x < R.right) { g.moveTo(x, gy); g.lineTo(x - 6 * d, gy + 7 * d); x += 15 * d }
                    ink(g, BROWN)
                } else ink(shaky(listOf(R.left + 6 * d to bot - 2 * d, R.right - 6 * d to bot - 2 * d)), 0xFFB8BEC8.toInt(), 1f * d)
                ink(plane(cx, cy, s, 0f, false), 0xFF8C96A6.toInt(), 2f * d)
                val wx = cx + s * 0.05f; val wy = cy - s * 0.03f
                // The airflow: over the wing and pushed down behind it — far less when the ground is close.
                val drop = if (low) s * 0.12f else s * 0.5f
                ink(smooth(listOf(R.right - 4 * d to wy + s * 0.12f, wx + s * 0.4f to wy + s * 0.02f, wx to wy - s * 0.04f,
                    wx - s * 0.5f to wy + drop * 0.35f, R.left + R.width() * 0.08f to wy + drop)), GREEN, 2.4f * d)
                arrowPx(R.left + R.width() * 0.12f, wy + drop * 0.97f, R.left + R.width() * 0.06f, wy + drop * 1.02f, GREEN, 2.4f * d)
                val n = if (low) 3 else 5
                for (k in 0 until n) {
                    val f = (k + 1f) / (n + 1)
                    val x = wx - f * s * 0.95f; val y = wy + drop * f * 0.7f
                    curl(x, y + s * 0.04f, s * (if (low) 0.04f else 0.05f + 0.025f * k), RED)
                }
                // Lift: square to the relative wind it meets; tilted back by the downwash high up, nearly upright near the ground.
                val tilt = Math.toRadians(if (low) 3.0 else 14.0); val L = s * 0.62f
                arrowPx(wx, wy, wx, wy - L, BLACK, 1.8f * d, 9 * d)
                val lx = wx - (L * sin(tilt)).toFloat(); val ly = wy - (L * cos(tilt)).toFloat()
                arrowPx(wx, wy, lx, ly, GREEN, 3f * d, 11 * d)
                words.add(Word(if (low) "Less induced drag near the ground" else "More induced drag (downwash)", R.left + 6 * d, top + 22 * d,
                    if (low) GREEN else RED, 17f, true, 0))
                if (low) {
                    dimPx(cx + s * 0.85f, cy + s * 0.25f, gy, "within 1 wingspan", RED)
                    anchors["ground"] = cx to gy; anchors["low"] = wx to wy; anchors["lowlift"] = lx to ly
                } else { anchors["high"] = wx to wy; anchors["downwash"] = wx - s * 0.6f to wy + drop * 0.5f; anchors["vortex"] = wx - s * 0.5f to wy + drop * 0.4f; anchors["lift"] = lx to ly }
            }
        }

        /**
         * A gyroscope. "rigidity": the spinning rotor in its gimbals, its axis held fixed in space while the case tilts.
         * "precession": the rotor seen from above, a force pushed in at one point and felt 90° further round in the direction of spin.
         */
        private fun sceneGyro(o: JSONObject, R: RectF) {
            val cx = R.centerX(); val cy = R.centerY() + R.height() * 0.04f
            val r = minOf(R.width() * 0.22f, R.height() * 0.36f)
            if (o.optString("show").lowercase().startsWith("p")) {
                ink(ring(cx, cy, r, overshoot = false), INK, 3f * d)
                ink(Path().apply { addCircle(cx, cy, r * 0.06f, Path.Direction.CW) }, INK, 2f * d)
                // Spin: counter-clockwise seen from above.
                val sp = Path(); sp.addArc(RectF(cx - r * 1.18f, cy - r * 1.18f, cx + r * 1.18f, cy + r * 1.18f), 200f, -100f)
                arrowHead(sp, (cx + r * 1.18f * cos(Math.toRadians(103.0))).toFloat(), (cy + r * 1.18f * sin(Math.toRadians(103.0))).toFloat(),
                    (cx + r * 1.18f * cos(Math.toRadians(100.0))).toFloat(), (cy + r * 1.18f * sin(Math.toRadians(100.0))).toFloat(), 10 * d)
                ink(sp, TEAL, 2.4f * d)
                words.add(Word("Direction of spin", cx - r * 1.9f, cy + r * 1.2f, TEAL, 16f, false, 0))
                // The force goes in at the top of the rim; the rotor reacts 90° further round in the direction of spin (the left side).
                arrowPx(cx, cy - r * 1.75f, cx, cy - r * 1.04f, RED, 3.2f * d, 12 * d)
                words.add(Word("Force applied here", cx + 10 * d, cy - r * 1.5f, RED, 17f, true, 0))
                val ex = cx - r; val ey = cy
                ink(Path().apply { addCircle(ex, ey, 7 * d, Path.Direction.CW) }, GREEN, 3f * d)
                arrowPx(ex - r * 0.1f, ey - r * 0.55f, ex - r * 0.1f, ey + r * 0.55f, GREEN, 3f * d, 12 * d)
                words.add(Word("…acts here, 90° later", ex - r * 1.3f, ey - r * 0.7f, GREEN, 17f, true, 0))
                anchors["rotor"] = cx to cy; anchors["force"] = cx to cy - r; anchors["precession"] = ex to ey; anchors["spin"] = cx - r * 1.18f to cy
            } else {
                // The rotor seen at an angle, its axle upright, inside two gimbal rings.
                ink(ring(cx, cy, r * 1.25f, r * 1.25f, overshoot = false), 0xFF8C96A6.toInt(), 2f * d)
                ink(ring(cx, cy, r * 1.25f, r * 0.42f, overshoot = false), 0xFF8C96A6.toInt(), 2f * d)
                ink(ring(cx, cy, r * 0.8f, r * 0.26f, overshoot = false), INK, 3.2f * d)
                ink(ring(cx, cy + r * 0.08f, r * 0.8f, r * 0.26f, overshoot = false), INK, 1.6f * d)
                ink(shaky(listOf(cx to cy - r * 1.55f, cx to cy + r * 1.55f)), RED, 2.6f * d)
                val sp = Path(); sp.addArc(RectF(cx - r * 0.95f, cy - r * 0.42f, cx + r * 0.95f, cy + r * 0.42f), 20f, 140f)
                arrowHead(sp, cx - r * 0.85f, cy + r * 0.2f, cx - r * 0.9f, cy + r * 0.12f, 10 * d)
                ink(sp, TEAL, 2.2f * d)
                words.add(Word("Spin axis stays fixed in space", cx + 10 * d, cy - r * 1.4f, RED, 17f, true, 0))
                // The aeroplane banks round it; the gyro does not follow.
                ink(plane(R.left + R.width() * 0.13f, cy, minOf(R.width(), R.height()) * 0.16f, 0f, false), 0xFF8C96A6.toInt(), 1.8f * d)
                ink(plane(R.right - R.width() * 0.13f, cy, minOf(R.width(), R.height()) * 0.16f, 25f, false), 0xFF8C96A6.toInt(), 1.8f * d)
                words.add(Word("Aircraft moves around it", R.right - R.width() * 0.3f, cy + R.height() * 0.3f, BLACK, 15f, false, 0))
                anchors["rotor"] = cx + r * 0.8f to cy; anchors["axis"] = cx to cy - r * 1.4f; anchors["gimbal"] = cx - r * 1.25f to cy; anchors["spin"] = cx to cy + r * 0.42f
            }
        }

        /** The pitot-static system: ram air from the pitot tube to the airspeed indicator only; static air to all three. */
        private fun scenePitotStatic(o: JSONObject, R: RectF) {
            fun px(f: Float) = R.left + R.width() * f
            fun py(f: Float) = R.top + R.height() * f
            val ir = minOf(R.width() * 0.085f, R.height() * 0.15f)
            val names = listOf("ASI", "ALT", "VSI"); val xs = listOf(0.5f, 0.68f, 0.86f)
            for (k in 0..2) {
                val cx = px(xs[k]); val cy = py(0.22f)
                ink(Path().apply { addCircle(cx, cy, ir, Path.Direction.CW) }, BLACK, 2.2f * d)
                solid.add(RectF(cx - ir, cy - ir, cx + ir, cy + ir))
                txt.textSize = ir * 0.5f
                fixedText(names[k], cx - txt.measureText(names[k]) / 2, cy + ir * 0.18f, ir * 0.5f)
                anchors[names[k].lowercase()] = cx to cy + ir
            }
            // The pitot tube under the wing, facing into the airflow, and its line to the ASI only.
            val tx = px(0.06f); val ty = py(0.78f)
            val tube = Path(); tube.addRect(tx, ty - 5 * d, tx + R.width() * 0.12f, ty + 5 * d, Path.Direction.CW)
            ink(tube, RED, 2.4f * d)
            for (k in listOf(-0.06f, 0f, 0.06f)) arrowPx(R.left, ty + k * R.height() - 0f, tx - 3 * d, ty, RED, 1.6f * d, 7 * d)
            ink(shaky(listOf(tx + R.width() * 0.12f to ty, px(0.5f) to ty, px(0.5f) to py(0.22f) + ir)), RED, 3f * d)
            words.add(Word("Pitot tube: ram (total) pressure", px(0.04f), ty + 30 * d, RED, 16f, true, 0))
            // The static port on the side of the fuselage, and its line to all three.
            val sx = px(0.14f); val sy = py(0.5f)
            ink(Path().apply { addCircle(sx, sy, 7 * d, Path.Direction.CW) }, INK, 2.4f * d)
            ink(shaky(listOf(sx + 7 * d to sy, px(0.86f) to sy)), INK, 3f * d)
            for (x in xs) ink(shaky(listOf(px(x) to sy, px(x) to py(0.22f) + ir)), INK, 3f * d)
            words.add(Word("Static port: still air pressure", px(0.04f), sy - 16 * d, INK, 16f, true, 0))
            words.add(Word("ASI = pitot − static", px(0.42f), py(0.22f) - ir - 10 * d, RED, 15f, false, 0))
            words.add(Word("ALT and VSI: static only", px(0.62f), sy + 26 * d, INK, 15f, false, 0))
            anchors["pitot"] = tx + R.width() * 0.06f to ty; anchors["static"] = sx to sy
        }

        /** A traffic pattern from above: the five legs flown round the runway, and the 45° entry to downwind. */
        private fun scenePattern(o: JSONObject, R: RectF) {
            val right = o.optString("dir").lowercase().startsWith("r")
            fun px(f: Float) = R.left + R.width() * f
            fun py(f: Float) = R.top + R.height() * (if (right) 1f - f else f)
            val ry = 0.74f
            val rw = Path()
            rw.addPath(shaky(listOf(px(0.3f) to py(ry) - 7 * d, px(0.64f) to py(ry) - 7 * d)))
            rw.addPath(shaky(listOf(px(0.3f) to py(ry) + 7 * d, px(0.64f) to py(ry) + 7 * d)))
            rw.addPath(shaky(listOf(px(0.3f) to py(ry) - 7 * d, px(0.3f) to py(ry) + 7 * d)))
            rw.addPath(shaky(listOf(px(0.64f) to py(ry) - 7 * d, px(0.64f) to py(ry) + 7 * d)))
            ink(rw, BLACK, 2f * d)
            ink(shaky(listOf(px(0.33f) to py(ry), px(0.61f) to py(ry))), BLACK, 1.2f * d, dashed = true)
            o.optString("rwy").takeIf { it.isNotBlank() }?.let { words.add(Word("RWY $it", px(0.3f), py(ry) + (if (right) -14 else 26) * d, BLACK, 15f, false, 0)) }
            val route = listOf(0.44f to ry, 0.76f to ry, 0.84f to ry - 0.04f, 0.86f to ry - 0.12f, 0.86f to 0.33f, 0.84f to 0.25f, 0.77f to 0.21f,
                0.22f to 0.21f, 0.14f to 0.25f, 0.12f to 0.33f, 0.12f to ry - 0.12f, 0.14f to ry - 0.04f, 0.21f to ry, 0.3f to ry)
            ink(smooth(route.map { px(it.first) to py(it.second) }), INK, 2.6f * d)
            fun mark(a: Pair<Float, Float>, b: Pair<Float, Float>) {
                val p = Path(); arrowHead(p, px(a.first), py(a.second), px(b.first), py(b.second), 11 * d); ink(p, INK, 2.6f * d)
            }
            mark(0.6f to ry, 0.66f to ry); mark(0.86f to 0.5f, 0.86f to 0.46f); mark(0.52f to 0.21f, 0.48f to 0.21f)
            mark(0.12f to 0.44f, 0.12f to 0.48f); mark(0.2f to ry, 0.24f to ry)
            val side = if (right) 1 else -1
            words.add(Word("Upwind", px(0.66f), py(ry) - side * 22 * d + (if (right) 0f else 12 * d), INK, 17f, false, 0))
            words.add(Word("Crosswind", px(0.88f), py(0.5f), INK, 17f, false, 0))
            words.add(Word("Downwind", px(0.42f), py(0.21f) + side * 14 * d, INK, 17f, false, 0))
            words.add(Word("Base", px(0.01f), py(0.47f), INK, 17f, false, 0))
            words.add(Word("Final", px(0.16f), py(ry) + (if (right) -14 else 26) * d, INK, 17f, false, 0))
            arrowPx(px(0.74f), py(0.02f), px(0.6f), py(0.19f), GREEN, 2.2f * d)
            words.add(Word("45° entry", px(0.75f), py(0.06f), GREEN, 16f, false, 0))
            if (o.has("alt")) words.add(Word("Pattern altitude ${ft(o.optDouble("alt"))} AGL", px(0.3f), py(0.12f), BLACK, 15f, true, 0))
            anchors["runway"] = px(0.47f) to py(ry); anchors["upwind"] = px(0.7f) to py(ry); anchors["crosswind"] = px(0.86f) to py(0.5f)
            anchors["downwind"] = px(0.5f) to py(0.21f); anchors["base"] = px(0.12f) to py(0.47f); anchors["final"] = px(0.22f) to py(ry)
            anchors["entry"] = px(0.67f) to py(0.1f)
        }

        // ---------------------------------------------------------------- real things, in their real colours

        private val ASPHALT = 0xFF555B63.toInt()
        private val SIGN_RED = 0xFFC8102E.toInt()
        private val SIGN_YELLOW = 0xFFF2C200.toInt()
        private val PAINT_YELLOW = 0xFFF5C518.toInt()
        private val SIGN_BLACK = 0xFF15171A.toInt()
        private val WHITE = 0xFFFFFFFF.toInt()
        private val CONE = 0xFFFF6A13.toInt()

        /** A filled shape, drawn at once; words keep clear of it. */
        private fun paintFill(p: Path, col: Int, keepClear: Boolean = true) {
            out.add(Op(p, col, 0f, filled = true))
            if (keepClear) { val r = RectF(); p.computeBounds(r, true); solid.add(r) }
        }
        private fun rectPath(l: Float, t: Float, r: Float, b: Float) = Path().apply { addRect(minOf(l, r), minOf(t, b), maxOf(l, r), maxOf(t, b), Path.Direction.CW) }
        private fun poly(vararg xy: Float) = Path().apply {
            moveTo(xy[0], xy[1]); var i = 2
            while (i + 1 < xy.size) { lineTo(xy[i], xy[i + 1]); i += 2 }
            close()
        }
        /** A straight painted line (a marking), crisp rather than drawn by hand. */
        private fun stripe(x1: Float, y1: Float, x2: Float, y2: Float, col: Int, w: Float) {
            out.add(Op(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, col, w, cap = 1))
        }
        /** Words set at a fixed place, centred on (cx, cy): a sign's legend, a marking's number. */
        private fun centred(t: String, cx: Float, cy: Float, size: Float, col: Int, bold: Boolean = true, rot: Float = 0f) {
            txt.textSize = size; txt.typeface = if (bold) Typeface.DEFAULT_BOLD else hand
            val w = txt.measureText(t)
            out.add(Op(null, col, 0f, text = t, tx = cx - w / 2, ty = cy + size * 0.36f, size = size, rot = rot, face = if (bold) 1 else 0, px = cx, py = cy))
            txt.typeface = hand
        }
        /** An explanation with its arrow to the spot, placed where it is clear. */
        private fun callout(t: String, x: Float, y: Float, col: Int = BLACK) {
            val name = "_c" + words.size
            anchors[name] = x to y
            words.add(Word(t, x, y, col, 16f, false, 2, toName = name))
        }
        private fun dirX(bearing: Double) = sin(Math.toRadians(bearing)).toFloat()
        private fun dirY(bearing: Double) = -cos(Math.toRadians(bearing)).toFloat()

        /** One airport sign, its left side at [x], centred on [cy], [h] tall; returns how wide it is. */
        private fun sign(type: String, t: String, x: Float, cy: Float, h: Float): Float {
            val size = h * 0.6f
            txt.textSize = size; txt.typeface = Typeface.DEFAULT_BOLD
            val ty = type.lowercase()
            val legend = t.ifBlank { if (ty == "ils") "ILS" else "" }
            val w = when (ty) {
                "noentry" -> h * 1.15f
                "ending" -> h * 1.5f
                "rwyboundary", "ilsboundary" -> h * 1.6f
                else -> maxOf(h * 0.9f, txt.measureText(legend) + h * 0.55f)
            }
            txt.typeface = hand
            val top = cy - h / 2; val bot = cy + h / 2; val r = x + w
            val body = rectPath(x, top, r, bot)
            when (ty) {
                "mandatory", "ils" -> { paintFill(body, SIGN_RED); centred(legend, x + w / 2, cy, size, WHITE) }
                "location" -> {
                    paintFill(body, SIGN_BLACK)
                    val inset = h * 0.1f
                    out.add(Op(rectPath(x + inset, top + inset, r - inset, bot - inset), SIGN_YELLOW, h * 0.06f, cap = 1))
                    centred(legend, x + w / 2, cy, size, SIGN_YELLOW)
                }
                "distance" -> { paintFill(body, SIGN_BLACK); centred(legend, x + w / 2, cy, size, WHITE) }
                "noentry" -> {
                    paintFill(body, SIGN_RED)
                    out.add(Op(Path().apply { addCircle(x + w / 2, cy, h * 0.34f, Path.Direction.CW) }, WHITE, h * 0.08f, cap = 1))
                    stripe(x + w / 2 - h * 0.3f, cy, x + w / 2 + h * 0.3f, cy, WHITE, h * 0.12f)
                }
                "ending" -> {
                    paintFill(body, SIGN_YELLOW)
                    val stripes = Path()
                    var sx = x - h
                    while (sx < r) { stripes.addPath(poly(sx, bot, sx + h * 0.3f, bot, sx + h * 0.3f + h, top, sx + h, top)); sx += h * 0.6f }
                    stripes.op(body, Path.Op.INTERSECT)
                    out.add(Op(stripes, SIGN_BLACK, 0f, filled = true))
                }
                "rwyboundary" -> {
                    // The hold lines as a pilot leaving the runway sees them: dashed nearest (below), solid beyond.
                    paintFill(body, SIGN_YELLOW)
                    val lw = h * 0.07f
                    for (k in 0..1) stripe(x + w * 0.12f, top + h * (0.22f + k * 0.16f), r - w * 0.12f, top + h * (0.22f + k * 0.16f), SIGN_BLACK, lw)
                    for (k in 0..1) {
                        val yy = top + h * (0.62f + k * 0.16f); var dx = x + w * 0.12f
                        while (dx < r - w * 0.14f) { stripe(dx, yy, minOf(dx + w * 0.1f, r - w * 0.12f), yy, SIGN_BLACK, lw); dx += w * 0.17f }
                    }
                }
                "ilsboundary" -> {
                    // The ILS critical area's ladder.
                    paintFill(body, SIGN_YELLOW)
                    val lw = h * 0.07f
                    stripe(x + w * 0.12f, top + h * 0.3f, r - w * 0.12f, top + h * 0.3f, SIGN_BLACK, lw)
                    stripe(x + w * 0.12f, top + h * 0.7f, r - w * 0.12f, top + h * 0.7f, SIGN_BLACK, lw)
                    var rx = x + w * 0.16f
                    while (rx < r - w * 0.12f) { stripe(rx, top + h * 0.3f, rx, top + h * 0.7f, SIGN_BLACK, lw); rx += w * 0.12f }
                }
                else -> { paintFill(body, SIGN_YELLOW); centred(legend, x + w / 2, cy, size, SIGN_BLACK) }
            }
            return w
        }
        private fun signCaption(type: String) = when (type.lowercase()) {
            "mandatory" -> "Runway holding position"; "ils" -> "ILS critical area holding position"; "location" -> "Location: you are here"
            "direction" -> "Direction"; "destination" -> "Destination"; "distance" -> "Runway distance remaining (1,000s ft)"
            "noentry" -> "No entry"; "ending" -> "Taxiway ending marker"; "rwyboundary" -> "Runway boundary"; "ilsboundary" -> "ILS critical area boundary"
            else -> "Information"
        }

        /** Airport signs in a chart, each in its real colours with what it means under it. */
        private fun sceneSigns(o: JSONObject, R: RectF) {
            val items = o.optJSONArray("items") ?: JSONArray()
            if (items.length() == 0) return
            val h = minOf(R.height() * 0.17f, 40 * d)
            val capSize = 12.5f * d
            class Cell(val parts: List<Pair<String, String>>, val cap: String) { var w = 0f }
            val cells = ArrayList<Cell>()
            for (i in 0 until items.length()) {
                val ob = items.optJSONObject(i) ?: continue
                val parts = ArrayList<Pair<String, String>>()
                val pa = ob.optJSONArray("parts")
                if (pa != null) { for (k in 0 until pa.length()) pa.optJSONObject(k)?.let { q -> parts.add(q.optString("type", "info") to q.optString("t")) } }
                else parts.add(ob.optString("type", "info") to ob.optString("t"))
                if (parts.isEmpty()) continue
                cells.add(Cell(parts, ob.optString("c").ifBlank { if (parts.size > 1) "Sign array" else signCaption(parts[0].first) }))
            }
            // Measure: the signs side by side, or the caption, whichever is wider.
            txt.textSize = h * 0.6f; txt.typeface = Typeface.DEFAULT_BOLD
            for (c in cells) {
                var sw = 0f
                for ((ty, t) in c.parts) sw += when (ty.lowercase()) {
                    "noentry" -> h * 1.15f; "ending" -> h * 1.5f; "rwyboundary", "ilsboundary" -> h * 1.6f
                    else -> maxOf(h * 0.9f, txt.measureText(t.ifBlank { if (ty == "ils") "ILS" else "" }) + h * 0.55f)
                }
                txt.typeface = hand; txt.textSize = capSize
                c.w = maxOf(sw, minOf(txt.measureText(c.cap), R.width() * 0.45f))
                txt.typeface = Typeface.DEFAULT_BOLD; txt.textSize = h * 0.6f
            }
            txt.typeface = hand
            val gap = 18 * d
            val rows = ArrayList<ArrayList<Cell>>(); var row = ArrayList<Cell>(); var used = 0f
            for (c in cells) {
                if (row.isNotEmpty() && used + gap + c.w > R.width()) { rows.add(row); row = ArrayList(); used = 0f }
                used += (if (row.isEmpty()) 0f else gap) + c.w; row.add(c)
            }
            if (row.isNotEmpty()) rows.add(row)
            val rowH = h + capSize * 2.6f + 10 * d
            var y = R.centerY() - rows.size * rowH / 2 + h / 2
            for (rw in rows) {
                val tw = rw.sumOf { it.w.toDouble() }.toFloat() + gap * (rw.size - 1)
                var x = R.centerX() - tw / 2
                for (c in rw) {
                    var sw = 0f
                    for ((ty, t) in c.parts) {
                        txt.typeface = Typeface.DEFAULT_BOLD; txt.textSize = h * 0.6f
                        val one = when (ty.lowercase()) { "noentry" -> h * 1.15f; "ending" -> h * 1.5f; "rwyboundary", "ilsboundary" -> h * 1.6f
                            else -> maxOf(h * 0.9f, txt.measureText(t.ifBlank { if (ty == "ils") "ILS" else "" }) + h * 0.55f) }
                        sw += one
                    }
                    var sx = x + (c.w - sw) / 2
                    for ((ty, t) in c.parts) sx += sign(ty, t, sx, y, h)
                    // The caption, smaller and grey, under the sign (two lines when it is long).
                    txt.typeface = hand; txt.textSize = capSize
                    val capWords = c.cap.split(" ")
                    val lines = ArrayList<String>(); var line = ""
                    for (wd in capWords) { val tryL = if (line.isEmpty()) wd else "$line $wd"; if (txt.measureText(tryL) > c.w + 6 * d && line.isNotEmpty()) { lines.add(line); line = wd } else line = tryL }
                    if (line.isNotEmpty()) lines.add(line)
                    for ((n, l) in lines.take(2).withIndex()) centred(l, x + c.w / 2, y + h / 2 + capSize * (1.0f + n * 1.15f), capSize, 0xFF3C4350.toInt(), bold = false)
                    solid.add(RectF(x - 4 * d, y - h / 2 - 4 * d, x + c.w + 4 * d, y + h / 2 + capSize * 2.6f))
                    anchors[c.parts[0].first.lowercase()] = x + c.w / 2 to y
                    x += c.w + gap
                }
                y += rowH
            }
        }

        /** A taxiway meeting a runway from above: the hold lines, the holding position sign, an aeroplane holding short. */
        private fun sceneHoldShort(o: JSONObject, R: RectF) {
            fun px(f: Float) = R.left + R.width() * f
            fun py(f: Float) = R.top + R.height() * f
            val rwy = o.optString("rwy", "4-22").ifBlank { "4-22" }
            val twy = o.optString("twy", "A").ifBlank { "A" }
            val rTop = py(0.06f); val rBot = py(0.34f)
            val tx = px(0.5f); val tw = R.width() * 0.13f
            // Taxiway first, then the runway over its end.
            paintFill(rectPath(tx - tw / 2, rBot - 2 * d, tx + tw / 2, R.bottom), ASPHALT, keepClear = false)
            paintFill(rectPath(R.left, rTop, R.right, rBot), ASPHALT, keepClear = false)
            stripe(R.left, rTop + 3 * d, R.right, rTop + 3 * d, WHITE, 1.6f * d)
            stripe(R.left, rBot - 3 * d, tx - tw / 2, rBot - 3 * d, WHITE, 1.6f * d)
            stripe(tx + tw / 2, rBot - 3 * d, R.right, rBot - 3 * d, WHITE, 1.6f * d)
            var cx = R.left + 6 * d
            while (cx < R.right - 20 * d) { stripe(cx, (rTop + rBot) / 2, cx + 22 * d, (rTop + rBot) / 2, WHITE, 2.2f * d); cx += 40 * d }
            centred("RWY $rwy", px(0.84f), rTop + (rBot - rTop) * 0.28f, 12 * d, WHITE)
            // The taxiway's yellow centreline, curving onto the runway.
            out.add(Op(Path().apply { moveTo(tx, R.bottom); lineTo(tx, rBot + 8 * d); quadTo(tx, (rTop + rBot) / 2, tx + R.width() * 0.12f, (rTop + rBot) / 2) }, PAINT_YELLOW, 2.2f * d, cap = 1))
            // The holding position marking: two solid lines on the taxiway side, two dashed on the runway side.
            val hy = rBot + R.height() * 0.14f; val sp = 5.5f * d; val lw = 2.4f * d
            val l = tx - tw / 2 + 2 * d; val r = tx + tw / 2 - 2 * d
            for (k in 0..1) { val yy = hy - sp * 1.5f + k * sp; var dx = l; while (dx < r) { stripe(dx, yy, minOf(dx + 7 * d, r), yy, PAINT_YELLOW, lw); dx += 12 * d } }
            for (k in 0..1) { val yy = hy + sp * 0.5f + k * sp; stripe(l, yy, r, yy, PAINT_YELLOW, lw) }
            anchors["dashed"] = r - 6 * d to hy - sp; anchors["solid"] = r - 6 * d to hy + sp
            // The red runway holding position sign, with the location sign, on the left of the taxiway.
            val sh = minOf(26 * d, R.height() * 0.1f)
            txt.textSize = sh * 0.6f; txt.typeface = Typeface.DEFAULT_BOLD
            val wMand = maxOf(sh * 0.9f, txt.measureText(rwy) + sh * 0.55f); val wLoc = maxOf(sh * 0.9f, txt.measureText(twy) + sh * 0.55f)
            txt.typeface = hand
            var sx = tx - tw / 2 - 12 * d - wMand - wLoc
            sx += sign("location", twy, sx, hy, sh)
            sign("mandatory", rwy, sx, hy, sh)
            anchors["location"] = sx - wLoc / 2 to hy; anchors["sign"] = sx + wMand / 2 to hy
            var planeY = hy + sp * 2.5f
            if (o.optBoolean("ils")) {
                // The ILS critical area holding position: a yellow ladder across the taxiway, and its red ILS sign.
                val iy = hy + R.height() * 0.2f
                stripe(l, iy - 5 * d, r, iy - 5 * d, PAINT_YELLOW, lw); stripe(l, iy + 5 * d, r, iy + 5 * d, PAINT_YELLOW, lw)
                var rx = l + 4 * d; while (rx < r) { stripe(rx, iy - 5 * d, rx, iy + 5 * d, PAINT_YELLOW, lw); rx += 10 * d }
                sign("ils", "ILS", tx - tw / 2 - 12 * d - sh * 1.6f, iy, sh)
                anchors["ils"] = tx to iy
                planeY = iy + 8 * d
            }
            // The aeroplane on the taxiway, nose short of the solid lines.
            val s = minOf(tw * 1.5f, R.height() * 0.24f)
            val pcy = planeY + s * 0.55f + 4 * d
            if (pcy + s * 0.6f < R.bottom + 4 * d) { ink(plane(tx, pcy, s, 0f, true), INK, 2.4f * d); anchors["plane"] = tx to pcy }
            anchors["runway"] = px(0.2f) to (rTop + rBot) / 2; anchors["taxiway"] = tx to R.bottom - 10 * d
            if (!o.optBoolean("quiet")) {
                callout("Solid side: STOP here — hold short", anchors["solid"]!!.first, anchors["solid"]!!.second, RED)
                callout("Dashed side: cross only to leave the runway", anchors["dashed"]!!.first, anchors["dashed"]!!.second, INK)
                callout("Red sign: runway ahead — ATC clearance to cross", anchors["sign"]!!.first, anchors["sign"]!!.second - sh / 2, RED)
                callout("You are on taxiway $twy", anchors["location"]!!.first, anchors["location"]!!.second + sh / 2, BLACK)
            }
        }

        /** A runway from above, approached from the left, with its markings where and how they are painted. */
        private fun sceneRunwayMarks(o: JSONObject, R: RectF) {
            val num = o.optString("num", "22").ifBlank { "22" }
            val displaced = o.optBoolean("displaced", true); val blast = o.optBoolean("blastpad", true)
            val cy = R.centerY(); val hh = R.height() * 0.17f
            val top = cy - hh; val bot = cy + hh
            val xb = if (blast) R.left + R.width() * 0.14f else R.left
            val xt = if (displaced) xb + R.width() * 0.25f else xb + R.width() * 0.02f
            paintFill(rectPath(R.left, top, R.right, bot), ASPHALT, keepClear = false)
            solid.add(RectF(R.left, top, R.right, bot))
            if (blast) {
                // Yellow chevrons, pointing toward the runway.
                var x = R.left + 6 * d
                while (x < xb - hh * 0.5f) {
                    out.add(Op(Path().apply { moveTo(x, top + 4 * d); lineTo(x + hh * 0.55f, cy); lineTo(x, bot - 4 * d) }, PAINT_YELLOW, 3.2f * d, cap = 1))
                    x += hh * 0.5f
                }
                anchors["blastpad"] = (R.left + xb) / 2 to cy
                if (displaced) { stripe(xb, top, xb, bot, PAINT_YELLOW, 4 * d); anchors["demarcation"] = xb to top }
            }
            if (displaced) {
                // Arrows down the centre toward the threshold, and arrowheads across the runway just before it.
                val ax1 = xb + 10 * d; val ax2 = xt - hh * 0.75f
                var x = ax1
                while (x + 26 * d < ax2) {
                    val p = Path(); p.moveTo(x, cy); p.lineTo(x + 22 * d, cy); arrowHead(p, x, cy, x + 24 * d, cy, 8 * d)
                    out.add(Op(p, WHITE, 2.6f * d, cap = 1)); x += 36 * d
                }
                for (k in listOf(-0.62f, -0.21f, 0.21f, 0.62f)) {
                    val yy = cy + hh * k; val xx = xt - hh * 0.55f
                    out.add(Op(Path().apply { moveTo(xx, yy - hh * 0.14f); lineTo(xx + hh * 0.22f, yy); lineTo(xx, yy + hh * 0.14f) }, WHITE, 2.6f * d, cap = 1))
                }
                stripe(xt, top + 2 * d, xt, bot - 2 * d, WHITE, 5 * d)
                anchors["displaced"] = (xb + xt) / 2 to cy; anchors["arrows"] = (xb + xt) / 2 to cy; anchors["thresholdbar"] = xt to bot
            }
            // Threshold stripes, either side of the centre.
            val sx1 = xt + 6 * d; val sx2 = sx1 + R.width() * 0.07f
            for (k in 0 until 4) {
                val off = hh * (0.18f + k * 0.2f)
                stripe(sx1, cy - off, sx2, cy - off, WHITE, hh * 0.1f); stripe(sx1, cy + off, sx2, cy + off, WHITE, hh * 0.1f)
            }
            anchors["threshold"] = (sx1 + sx2) / 2 to top
            // The number, read by a pilot landing from the left.
            val nx = sx2 + hh * 0.75f
            centred(num, nx, cy, hh * 0.85f, WHITE, rot = 90f)
            anchors["number"] = nx to bot
            // The centreline, the aiming point and the edge lines.
            var x = nx + hh * 0.8f
            while (x < R.right - 10 * d) { stripe(x, cy, minOf(x + 24 * d, R.right), cy, WHITE, 2.4f * d); x += 40 * d }
            val ap = minOf(xt + R.width() * 0.36f, R.right - R.width() * 0.12f)
            stripe(ap, cy - hh * 0.55f, ap + R.width() * 0.07f, cy - hh * 0.55f, WHITE, hh * 0.22f)
            stripe(ap, cy + hh * 0.55f, ap + R.width() * 0.07f, cy + hh * 0.55f, WHITE, hh * 0.22f)
            stripe(xt, top + 2.5f * d, R.right, top + 2.5f * d, WHITE, 1.4f * d); stripe(xt, bot - 2.5f * d, R.right, bot - 2.5f * d, WHITE, 1.4f * d)
            anchors["aiming"] = ap + R.width() * 0.035f to cy - hh * 0.55f; anchors["centerline"] = R.right - 30 * d to cy
            anchors["landing"] = (xt + R.right) / 2 to cy
            if (!o.optBoolean("quiet")) {
                if (blast) callout("Blast pad: no taxi, takeoff or landing", anchors["blastpad"]!!.first, top, 0xFFB8860B.toInt())
                if (displaced) callout("Displaced threshold: taxi & takeoff OK — no touchdown", anchors["displaced"]!!.first, bot, INK)
                callout(if (displaced) "Threshold bar: the landing area begins" else "Threshold: the landing area begins", xt + 4 * d, top, BLACK)
                callout("Rwy $num ≈ ${num.filter { it.isDigit() }.ifEmpty { "0" }}0° magnetic", nx, bot, BLACK)
                callout("Aiming point", anchors["aiming"]!!.first, top, GREEN)
            }
        }

        /** A segmented circle from above: the wind cone, the landing strip indicators and the L-shaped traffic pattern indicators. */
        private fun sceneSegmentedCircle(o: JSONObject, R: RectF) {
            val cx = R.centerX(); val cy = R.centerY() + R.height() * 0.02f
            val r = minOf(R.width(), R.height()) * 0.19f
            val wind = o.optDouble("wind", 300.0)
            val rights = HashSet<String>()
            o.optJSONArray("right")?.let { a -> for (i in 0 until a.length()) rights.add(a.optString(i).trimStart('0')) }
            val rw = ArrayList<String>()
            when (val v = o.opt("rwy")) {
                is JSONArray -> for (i in 0 until v.length()) rw.add(v.optString(i))
                is String -> rw.addAll(v.split(",", ";").map { it.trim() })
            }
            if (rw.isEmpty()) rw.add("9-27")
            // The circle, in segments.
            for (k in 0 until 12) {
                val p = Path(); p.addArc(RectF(cx - r, cy - r, cx + r, cy + r), k * 30f + 4f, 22f)
                out.add(Op(p, BLACK, 4.5f * d, cap = 1))
            }
            solid.add(RectF(cx - r, cy - r, cx + r, cy + r))
            anchors["circle"] = cx + r * 0.7f to cy - r * 0.7f
            // Each runway end: its landing strip indicator on the side it is approached from, the foot of the L toward its pattern.
            var best = ""; var bestHead = -2.0; var bestFoot = cx to cy; var bestStrip = cx to cy
            for (one in rw) {
                val ends = one.split("-", "/").map { it.trim() }.filter { it.isNotEmpty() }
                for (e in ends) {
                    val n = e.filter { it.isDigit() }.toIntOrNull() ?: continue
                    val hdg = n * 10.0
                    val app = hdg + 180
                    val x1 = cx + dirX(app) * r * 1.18f; val y1 = cy + dirY(app) * r * 1.18f
                    val x2 = cx + dirX(app) * r * 1.9f; val y2 = cy + dirY(app) * r * 1.9f
                    stripe(x1, y1, x2, y2, BLACK, 4.5f * d)
                    val right = rights.contains(n.toString()) || rights.contains(e.trimStart('0'))
                    val side = if (right) hdg + 90 else hdg - 90
                    val fx = x2 + dirX(side) * r * 0.42f; val fy = y2 + dirY(side) * r * 0.42f
                    stripe(x2, y2, fx, fy, BLACK, 4.5f * d)
                    centred(e, cx + dirX(app) * r * 2.18f, cy + dirY(app) * r * 2.18f, 14 * d, BLACK)
                    val head = cos(Math.toRadians(wind - hdg))
                    if (head > bestHead) { bestHead = head; best = e + if (right) " — right traffic" else " — left traffic"; bestFoot = fx to fy; bestStrip = (x1 + x2) / 2 to (y1 + y2) / 2 }
                }
            }
            anchors["strip"] = bestStrip; anchors["indicator"] = bestFoot; anchors["runway"] = bestStrip
            // The wind cone on its pole at the centre, its tail blown downwind in orange and white bands.
            val down = wind + 180
            val len = r * 0.82f; val mouth = r * 0.17f; val tip = r * 0.06f
            val ux = dirX(down); val uy = dirY(down); val nx = -uy; val ny = ux
            for (k in 0 until 5) {
                val a = k / 5f; val b = (k + 1) / 5f
                val wa = mouth + (tip - mouth) * a; val wb = mouth + (tip - mouth) * b
                val p = poly(cx + ux * len * a + nx * wa, cy + uy * len * a + ny * wa, cx + ux * len * b + nx * wb, cy + uy * len * b + ny * wb,
                    cx + ux * len * b - nx * wb, cy + uy * len * b - ny * wb, cx + ux * len * a - nx * wa, cy + uy * len * a - ny * wa)
                out.add(Op(p, if (k % 2 == 0) CONE else WHITE, 0f, filled = true))
                out.add(Op(p, BLACK, 1.2f * d))
            }
            out.add(Op(Path().apply { addCircle(cx, cy, 3.5f * d, Path.Direction.CW) }, BLACK, 0f, filled = true))
            anchors["cone"] = cx + ux * len * 0.6f to cy + uy * len * 0.6f
            // North, and the wind arrow coming in from where the wind blows.
            val nX = R.left + 16 * d; val nY = R.top + 34 * d
            arrowPx(nX, nY + 18 * d, nX, nY - 14 * d, BLACK, 2f * d, 8 * d)
            centred("N", nX, nY - 24 * d, 13 * d, BLACK)
            val wx1 = cx + dirX(wind) * r * 2.75f; val wy1 = cy + dirY(wind) * r * 2.75f
            val wx2 = cx + dirX(wind) * r * 2.25f; val wy2 = cy + dirY(wind) * r * 2.25f
            if (wx1 in R.left..R.right && wy1 in R.top..R.bottom) arrowPx(wx1, wy1, wx2, wy2, GREEN, 3f * d, 11 * d)
            if (!o.optBoolean("quiet")) {
                callout("Wind from ${Math.round(wind)}°: the cone points downwind", anchors["cone"]!!.first, anchors["cone"]!!.second, 0xFFB34700.toInt())
                callout("Land Rwy $best", bestStrip.first, bestStrip.second, GREEN)
                callout("L shows the turn onto final", bestFoot.first, bestFoot.second, INK)
            }
        }

        /** A wind sock on its pole, standing out as far as the wind blows it (all the way at 15 kt or more). */
        private fun sceneWindsock(o: JSONObject, R: RectF) {
            val kt = o.optDouble("kt", 10.0).coerceIn(0.0, 40.0)
            val gy = R.bottom - R.height() * 0.08f
            val px = R.left + R.width() * 0.3f; val topY = R.top + R.height() * 0.2f
            ink(shaky(listOf(R.left to gy, R.right to gy)), GREEN, 2f * d)
            stripe(px, gy, px, topY - 6 * d, BLACK, 3.5f * d)
            val droop = 80.0 * (1 - minOf(kt, 15.0) / 15.0)
            val len = R.width() * 0.42f; val mouth = R.height() * 0.1f; val tip = R.height() * 0.035f
            val ux = cos(Math.toRadians(droop)).toFloat(); val uy = sin(Math.toRadians(droop)).toFloat(); val nx = -uy; val ny = ux
            val sx = px; val sy = topY
            for (k in 0 until 5) {
                val a = k / 5f; val b = (k + 1) / 5f
                val wa = mouth + (tip - mouth) * a; val wb = mouth + (tip - mouth) * b
                val p = poly(sx + ux * len * a + nx * wa, sy + uy * len * a + ny * wa, sx + ux * len * b + nx * wb, sy + uy * len * b + ny * wb,
                    sx + ux * len * b - nx * wb, sy + uy * len * b - ny * wb, sx + ux * len * a - nx * wa, sy + uy * len * a - ny * wa)
                out.add(Op(p, if (k % 2 == 0) CONE else WHITE, 0f, filled = true))
                out.add(Op(p, BLACK, 1.2f * d))
            }
            for (k in 0..2) { val yy = topY - 18 * d + k * 22 * d; arrowPx(R.left + 6 * d, yy, R.left + R.width() * 0.16f, yy, GREEN, 2.4f * d, 9 * d) }
            anchors["sock"] = sx + ux * len * 0.6f to sy + uy * len * 0.6f; anchors["pole"] = px to (gy + topY) / 2
            if (!o.optBoolean("quiet")) {
                callout("Wind from the left: the sock points downwind", anchors["sock"]!!.first, anchors["sock"]!!.second, 0xFFB34700.toInt())
                callout(if (kt >= 15) "Straight out: 15 kt or more" else "≈ ${Math.round(kt)} kt: straight out only at 15 kt", px, topY, BLACK)
            }
        }

        /** A runway from above with the wind on it, split into the part along the runway and the part across it. */
        private fun sceneCrosswind(o: JSONObject, R: RectF) {
            val rn = o.optString("rwy", "26").filter { it.isDigit() }.toIntOrNull() ?: 26
            val hdg = rn * 10.0
            val wind = o.optDouble("wind", 315.0); val kt = o.optDouble("kt", 15.0)
            var rel = wind - hdg
            while (rel > 180) rel -= 360
            while (rel <= -180) rel += 360
            val head = kt * cos(Math.toRadians(rel)); val cross = kt * sin(Math.toRadians(rel))
            // The runway, upright, landing up the page.
            val rx = R.left + R.width() * 0.25f; val rwW = R.width() * 0.085f
            val top = R.top + 6 * d; val bot = R.bottom - 6 * d
            paintFill(rectPath(rx - rwW / 2, top, rx + rwW / 2, bot), ASPHALT)
            var y = top + R.height() * 0.2f
            while (y < bot - R.height() * 0.22f) { stripe(rx, y, rx, y + 16 * d, WHITE, 2f * d); y += 28 * d }
            centred("$rn", rx, bot - R.height() * 0.1f, rwW * 0.55f, WHITE)
            val opp = ((rn + 18 - 1) % 36) + 1
            centred("$opp", rx, top + R.height() * 0.1f, rwW * 0.55f, WHITE, rot = 180f)
            val s = minOf(rwW * 1.8f, R.height() * 0.22f)
            ink(plane(rx, bot - R.height() * 0.32f, s, 0f, true), INK, 2.2f * d)
            // The wind, coming in from its real direction relative to the runway.
            val cyw = R.centerY()
            val wl = minOf(R.width() * 0.2f, R.height() * 0.38f)
            val wx1 = rx + dirX(rel) * wl * 1.25f; val wy1 = cyw + dirY(rel) * wl * 1.25f
            arrowPx(wx1, wy1, rx + dirX(rel) * rwW, cyw + dirY(rel) * rwW, GREEN, 3.4f * d, 13 * d)
            anchors["wind"] = wx1 to wy1; anchors["runway"] = rx to top + R.height() * 0.3f
            // The wind split into its two parts, beside the runway.
            val ox = R.left + R.width() * 0.72f; val oy = R.centerY() + R.height() * 0.18f
            val sc = R.height() * 0.5f / maxOf(kt, 1.0).toFloat()
            val hx = 0f; val hy = -(head * sc).toFloat(); val cxp = (cross * sc).toFloat()
            // The full wind vector ends at the origin; it comes from (cross, -head) in screen terms.
            val fx = ox + cxp; val fy = oy + hy
            arrowPx(fx, fy, ox, oy, GREEN, 3f * d, 11 * d)
            arrowPx(ox + hx, fy, ox, oy, if (head >= 0) INK else RED, 2.6f * d, 10 * d)
            arrowPx(fx, oy, ox, oy, PURPLE, 2.6f * d, 10 * d)
            ink(shaky(listOf(ox to fy, fx to fy, fx to oy)), 0xFF8C96A6.toInt(), 1.2f * d, dashed = true)
            anchors["headwind"] = ox to (oy + fy) / 2; anchors["crosswind"] = (ox + fx) / 2 to oy
            val side = if (cross >= 0) "right" else "left"
            val kind = when {
                abs(rel) < 10 -> "Headwind straight down the runway"
                abs(rel) <= 80 -> "$side-quartering headwind".replaceFirstChar { it.uppercase() }
                abs(rel) < 100 -> "Direct crosswind from the $side"
                abs(rel) <= 170 -> "$side-quartering tailwind".replaceFirstChar { it.uppercase() }
                else -> "Tailwind"
            }
            if (!o.optBoolean("quiet")) {
                callout("Wind ${Math.round(wind)}° at ${Math.round(kt)} kt", wx1, wy1, GREEN)
                callout((if (head >= 0) "Headwind " else "Tailwind ") + "${Math.round(abs(head))} kt", ox, (oy + fy) / 2, if (head >= 0) INK else RED)
                callout("Crosswind ${Math.round(abs(cross))} kt from the $side", (ox + fx) / 2, oy, PURPLE)
                words.add(Word("Rwy $rn: $kind", ox - R.width() * 0.2f, R.bottom - 8 * d, BLACK, 17f, true, 0))
            }
        }

        /** The electrical system as it is wired: battery and master switch, ammeter, bus bar, breakers and loads, alternator. */
        private fun sceneElectrical(o: JSONObject, R: RectF) {
            fun px(f: Float) = R.left + R.width() * f
            fun py(f: Float) = R.top + R.height() * f
            val show = o.optString("show", "normal").lowercase()
            val fail = show.startsWith("alt") || show.contains("fail")
            val dis = show.startsWith("dis") || fail
            val wire = 2.4f * d
            // The battery: a case, its cells, + and − posts.
            val bl = px(0.03f); val bt = py(0.6f); val br = px(0.21f); val bb = py(0.9f)
            paintFill(rectPath(bl, bt, br, bb), 0xFFE9EDF2.toInt())
            out.add(Op(rectPath(bl, bt, br, bb), BLACK, 2.2f * d, cap = 1))
            for (k in 0 until 3) { val cxx = bl + (br - bl) * (0.25f + k * 0.25f); stripe(cxx, bt + (bb - bt) * 0.3f, cxx, bb - (bb - bt) * 0.3f, BLACK, 3 * d)
                stripe(cxx + 5 * d, bt + (bb - bt) * 0.4f, cxx + 5 * d, bb - (bb - bt) * 0.4f, BLACK, 1.6f * d) }
            val plusX = br - (br - bl) * 0.22f; val minusX = bl + (br - bl) * 0.22f
            out.add(Op(rectPath(plusX - 5 * d, bt - 6 * d, plusX + 5 * d, bt), RED, 0f, filled = true))
            out.add(Op(rectPath(minusX - 5 * d, bt - 6 * d, minusX + 5 * d, bt), BLACK, 0f, filled = true))
            centred("+", plusX, bt + 10 * d, 13 * d, RED); centred("−", minusX, bt + 10 * d, 13 * d, BLACK)
            centred("BATTERY", (bl + br) / 2, bb - (bb - bt) * 0.12f, 10 * d, BLACK)
            anchors["battery"] = bl to (bt + bb) / 2
            // The − post to ground.
            val gy = bt - 22 * d
            stripe(minusX, bt - 6 * d, minusX, gy, BLACK, wire)
            for (k in 0..2) stripe(minusX - (9 - k * 3) * d, gy - k * 4 * d, minusX + (9 - k * 3) * d, gy - k * 4 * d, BLACK, 2 * d)
            // The + post up through the master switch and the ammeter to the bus bar.
            val busY = py(0.2f); val swB = py(0.48f); val swT = py(0.36f)
            stripe(plusX, bt - 6 * d, plusX, swB, BLACK, wire)
            out.add(Op(Path().apply { addCircle(plusX, swB, 3.5f * d, Path.Direction.CW); addCircle(plusX, swT, 3.5f * d, Path.Direction.CW) }, BLACK, 0f, filled = true))
            stripe(plusX, swB, plusX - 3 * d, swT + 1 * d, BLACK, 3 * d)
            centred("MASTER", plusX + 30 * d, (swB + swT) / 2, 10 * d, BLACK)
            anchors["master"] = plusX to (swB + swT) / 2
            stripe(plusX, swT, plusX, busY, BLACK, wire)
            val amX = px(0.33f); val amR = minOf(R.height() * 0.09f, 22 * d)
            stripe(plusX, busY, amX - amR, busY, BLACK, wire)
            out.add(Op(Path().apply { addCircle(amX, busY, amR, Path.Direction.CW) }, WHITE, 0f, filled = true))
            out.add(Op(Path().apply { addCircle(amX, busY, amR, Path.Direction.CW) }, BLACK, 2.2f * d, cap = 1))
            solid.add(RectF(amX - amR, busY - amR, amX + amR, busY + amR))
            centred("−", amX - amR * 0.55f, busY + amR * 0.45f, amR * 0.5f, BLACK); centred("+", amX + amR * 0.55f, busY + amR * 0.45f, amR * 0.5f, BLACK)
            val needle = if (dis) -40.0 else if (show.startsWith("char")) 40.0 else 10.0
            stripe(amX, busY + amR * 0.25f, amX + dirX(needle) * amR * 0.85f, busY + amR * 0.25f + dirY(needle) * amR * 0.85f, if (dis) RED else GREEN, 2.2f * d)
            anchors["ammeter"] = amX to busY + amR
            // The bus bar.
            val b1 = amX + amR; val b2 = px(0.95f)
            stripe(b1, busY, b2, busY, 0xFFB87333.toInt(), 7 * d)
            anchors["bus"] = px(0.62f) to busY
            // Breakers and loads hanging from the bus.
            val loads = listOf("RADIOS", "LIGHTS", "PITOT HEAT")
            val lx = listOf(0.47f, 0.61f, 0.75f)
            for (k in loads.indices) {
                val x = px(lx[k]); val cbY = py(0.34f)
                stripe(x, busY, x, cbY - 6 * d, BLACK, wire)
                out.add(Op(Path().apply { addArc(RectF(x - 6 * d, cbY - 6 * d, x + 6 * d, cbY + 6 * d), 270f, 180f) }, BLACK, 2 * d))
                stripe(x, cbY + 6 * d, x, py(0.46f), BLACK, wire)
                txt.textSize = 9.5f * d; txt.typeface = Typeface.DEFAULT_BOLD
                val tw = txt.measureText(loads[k]) + 10 * d; txt.typeface = hand
                out.add(Op(rectPath(x - tw / 2, py(0.46f), x + tw / 2, py(0.46f) + 20 * d), BLACK, 1.8f * d, cap = 1))
                solid.add(RectF(x - tw / 2, py(0.46f), x + tw / 2, py(0.46f) + 20 * d))
                centred(loads[k], x, py(0.46f) + 10 * d, 9.5f * d, BLACK)
                if (k == 0) anchors["breakers"] = x + 6 * d to cbY
                if (k == 1) anchors["loads"] = x to py(0.46f) + 20 * d
            }
            // The alternator, driven by the engine, feeding the bus.
            val ax = px(0.88f); val ay = py(0.72f); val ar = minOf(R.height() * 0.12f, 28 * d)
            stripe(ax, busY, ax, ay - ar, BLACK, wire)
            out.add(Op(Path().apply { addCircle(ax, ay, ar, Path.Direction.CW) }, 0xFFE9EDF2.toInt(), 0f, filled = true))
            out.add(Op(Path().apply { addCircle(ax, ay, ar, Path.Direction.CW) }, BLACK, 2.2f * d, cap = 1))
            solid.add(RectF(ax - ar, ay - ar, ax + ar, ay + ar))
            centred("ALT", ax, ay, ar * 0.55f, BLACK)
            anchors["alternator"] = ax - ar to ay
            if (fail) { stripe(ax - ar, ay - ar, ax + ar, ay + ar, RED, 3.5f * d); stripe(ax + ar, ay - ar, ax - ar, ay + ar, RED, 3.5f * d) }
            // Which way the current flows.
            if (dis) { arrowPx(plusX + 8 * d, py(0.56f), plusX + 8 * d, py(0.42f), RED, 2.6f * d, 9 * d) }
            else {
                arrowPx(ax - 10 * d, ay - ar - 6 * d, ax - 10 * d, busY + 14 * d, GREEN, 2.6f * d, 9 * d)
                if (show.startsWith("char")) arrowPx(plusX + 8 * d, py(0.42f), plusX + 8 * d, py(0.56f), GREEN, 2.6f * d, 9 * d)
            }
            if (!o.optBoolean("quiet")) {
                callout("Battery: starts the engine, backs up the alternator", anchors["battery"]!!.first, anchors["battery"]!!.second, INK)
                callout(if (fail) "Alternator failed: the battery alone is running down" else "Alternator: powers the bus, recharges the battery",
                    anchors["alternator"]!!.first, anchors["alternator"]!!.second, if (fail) RED else GREEN)
                callout(if (dis) "Ammeter −: discharging" else "Ammeter +: charging", amX, busY + amR, if (dis) RED else GREEN)
                callout("Circuit breakers protect each circuit", anchors["breakers"]!!.first, anchors["breakers"]!!.second, BLACK)
            }
        }

        /** A constant-speed propeller blade, cut through, at low pitch and at high pitch. */
        private fun sceneProp(o: JSONObject, R: RectF) {
            for ((k, ang) in listOf(12.0, 32.0).withIndex()) {
                val cx = R.left + R.width() * (0.25f + k * 0.5f); val cy = R.centerY() + R.height() * 0.06f
                val half = R.width() * 0.17f
                ink(shaky(listOf(cx - half * 1.15f to cy, cx + half * 1.15f to cy)), 0xFF8C96A6.toInt(), 1.4f * d, dashed = true)
                // The blade section: leading edge to the left (the way it turns), raised by the blade angle.
                val c = cos(Math.toRadians(ang)).toFloat(); val s = sin(Math.toRadians(ang)).toFloat()
                // q runs along the chord, from the trailing edge (right, low) to the leading edge (left, raised); v across it.
                fun at(q: Float, v: Float) = (cx + q * c + v * s) to (cy + q * s - v * c)
                val p = Path()
                val top = ArrayList<Pair<Float, Float>>(); val bot = ArrayList<Pair<Float, Float>>()
                for (n in 0..20) {
                    val t = n / 20f
                    val q = half - 2 * half * t
                    val th = half * 0.2f * Math.sqrt((4 * t * (1 - t)).toDouble()).toFloat() * (0.5f + 0.5f * t)
                    top.add(at(q, th)); bot.add(at(q, -th * 0.35f))
                }
                p.moveTo(top[0].first, top[0].second); for (q in top) p.lineTo(q.first, q.second)
                for (q in bot.asReversed()) p.lineTo(q.first, q.second); p.close()
                out.add(Op(p, 0xFFDCE3EC.toInt(), 0f, filled = true)); ink(p, INK, 2.4f * d)
                // The chord line and the blade angle between it and the plane of rotation.
                val le = at(-half, 0f); val te = at(half, 0f)
                anchors[if (k == 0) "lowpitch" else "highpitch"] = le
                ink(shaky(listOf(te.first + (te.first - le.first) * 0.15f to te.second + (te.second - le.second) * 0.15f, le.first - (te.first - le.first) * 0.2f to le.second - (te.second - le.second) * 0.2f)), RED, 1.6f * d, dashed = true)
                val arc = Path(); val rr = half * 0.9f
                arc.addArc(RectF(cx - rr, cy - rr, cx + rr, cy + rr), 180f, ang.toFloat())
                ink(arc, RED, 2.2f * d)
                txt.textSize = 13 * d
                centred("${ang.toInt()}°", cx - rr - 16 * d, cy - rr * 0.18f - 6 * d, 13 * d, RED, bold = false)
                arrowPx(cx + half * 0.6f, cy + R.height() * 0.2f, cx - half * 0.6f, cy + R.height() * 0.2f, TEAL, 2.2f * d, 9 * d)
                arrowPx(cx, cy - R.height() * 0.3f, cx, cy - R.height() * 0.42f, GREEN, 2.2f * d, 9 * d)
            }
            centred("Plane of rotation", R.centerX(), R.centerY() + R.height() * 0.06f, 11 * d, 0xFF8C96A6.toInt(), bold = false)
            if (!o.optBoolean("quiet")) {
                words.add(Word("Low pitch (fine): high RPM — takeoff, climb", R.left + 4 * d, R.bottom - 6 * d, INK, 15f, true, 0))
                words.add(Word("High pitch (coarse): lower RPM — cruise", R.left + R.width() * 0.52f, R.top + 18 * d, INK, 15f, true, 0))
                words.add(Word("Rotation", R.left + R.width() * 0.25f, R.centerY() + R.height() * 0.32f, TEAL, 14f, false, 0))
                words.add(Word("Flight", R.left + R.width() * 0.25f + 10 * d, R.top + R.height() * 0.12f, GREEN, 14f, false, 0))
            }
        }

        /** The power levers in their real colours, and the order to move them: up for more power, back for less. */
        private fun scenePowerChange(o: JSONObject, R: RectF) {
            val names = listOf("Throttle", "Prop", "Mixture")
            val cols = listOf(SIGN_BLACK, 0xFF2D6CDF.toInt(), RED)
            val orders = listOf(listOf(3, 2, 1), listOf(1, 2, 3))
            for (panel in 0..1) {
                val pl = R.left + R.width() * (if (panel == 0) 0.02f else 0.52f); val pw = R.width() * 0.46f
                val slotT = R.top + R.height() * 0.24f; val slotB = R.bottom - R.height() * 0.2f
                centred(if (panel == 0) "INCREASE POWER" else "DECREASE POWER", pl + pw / 2, R.top + 12 * d, 13 * d, if (panel == 0) GREEN else RED)
                for (k in 0..2) {
                    val x = pl + pw * (0.2f + k * 0.3f)
                    out.add(Op(rectPath(x - 4 * d, slotT, x + 4 * d, slotB), 0xFF3C4350.toInt(), 0f, filled = true))
                    val knobY = if (panel == 0) slotT + (slotB - slotT) * 0.15f else slotT + (slotB - slotT) * 0.7f
                    val kr = 11 * d
                    if (k == 2) out.add(Op(Path().apply { addCircle(x, knobY, kr, Path.Direction.CW) }, cols[k], 0f, filled = true))
                    else if (k == 1) out.add(Op(poly(x - kr, knobY - kr * 0.6f, x + kr, knobY - kr * 0.6f, x + kr * 0.7f, knobY + kr * 0.7f, x - kr * 0.7f, knobY + kr * 0.7f), cols[k], 0f, filled = true))
                    else out.add(Op(rectPath(x - kr * 1.1f, knobY - kr * 0.7f, x + kr * 1.1f, knobY + kr * 0.7f), cols[k], 0f, filled = true))
                    solid.add(RectF(x - kr * 1.2f, slotT, x + kr * 1.2f, slotB))
                    val ord = orders[panel][k]
                    val oy = slotT - 16 * d
                    out.add(Op(Path().apply { addCircle(x, oy, 10 * d, Path.Direction.CW) }, if (panel == 0) GREEN else RED, 0f, filled = true))
                    centred("$ord", x, oy, 12 * d, WHITE)
                    centred(names[k], x, slotB + 14 * d, 12 * d, BLACK)
                    val ax = x + 16 * d
                    if (panel == 0) arrowPx(ax, slotT + (slotB - slotT) * 0.6f, ax, slotT + (slotB - slotT) * 0.25f, GREEN, 2.4f * d, 8 * d)
                    else arrowPx(ax, slotT + (slotB - slotT) * 0.3f, ax, slotT + (slotB - slotT) * 0.65f, RED, 2.4f * d, 8 * d)
                    anchors[names[k].lowercase()] = x to knobY
                }
            }
            if (!o.optBoolean("quiet")) words.add(Word("Up: RPM before MP. Down: MP before RPM.", R.left + R.width() * 0.18f, R.bottom - 2 * d, BLACK, 16f, true, 0))
        }

        // ---------------------------------------------------------------- instruments

        /** An instrument's case: a clean round bezel, and nothing written over its face. */
        private fun face(cx: Float, cy: Float, r: Float) {
            val p = Path(); p.addCircle(cx, cy, r, Path.Direction.CW); p.addCircle(cx, cy, r * 1.04f, Path.Direction.CW)
            out.add(Op(p, BLACK, 2f * d))
            solid.add(RectF(cx - r * 1.06f, cy - r * 1.06f, cx + r * 1.06f, cy + r * 1.06f))
        }

        /** A true three-pointer: long hand the hundreds, short hand the thousands, thin hand the ten thousands. */
        private fun altimeter(cx: Float, cy: Float, r: Float, alt: Double, set: String, col: Int) {
            face(cx, cy, r)
            val p = Path()
            for (n in 0 until 50) {
                val a = Math.toRadians(n * 7.2 - 90)
                val l = if (n % 5 == 0) 0.84f else 0.91f
                p.moveTo((cx + r * l * cos(a)).toFloat(), (cy + r * l * sin(a)).toFloat()); p.lineTo((cx + r * 0.98f * cos(a)).toFloat(), (cy + r * 0.98f * sin(a)).toFloat())
            }
            out.add(Op(p, BLACK, 1.6f * d))
            txt.textSize = r * 0.2f
            for (n in 0..9) {
                val a = Math.toRadians(n * 36.0 - 90)
                fixedText("$n", (cx + r * 0.68f * cos(a)).toFloat() - txt.measureText("$n") / 2, (cy + r * 0.68f * sin(a)).toFloat() + r * 0.07f, r * 0.2f)
            }
            // The Kollsman window, at three o'clock inside the numbers.
            out.add(Op(Path().apply { addRect(cx + r * 0.2f, cy - r * 0.09f, cx + r * 0.52f, cy + r * 0.09f, Path.Direction.CW) }, BLACK, 1.2f * d))
            fixedText(set, cx + r * 0.22f, cy + r * 0.05f, r * 0.11f)
            fun hand(fr: Double, len: Float, w: Float, tri: Boolean, hc: Int) {
                val a = Math.toRadians(fr * 360 - 90)
                val ex = (cx + len * r * cos(a)).toFloat(); val ey = (cy + len * r * sin(a)).toFloat()
                val h = Path(); h.moveTo(cx, cy); h.lineTo(ex, ey)
                if (tri) { val qx = (-sin(a)).toFloat() * r * 0.07f; val qy = cos(a).toFloat() * r * 0.07f
                    h.moveTo(ex + qx, ey + qy); h.lineTo(ex + (cos(a)).toFloat() * r * 0.1f, ey + (sin(a)).toFloat() * r * 0.1f); h.lineTo(ex - qx, ey - qy); h.close() }
                out.add(Op(h, hc, w))
            }
            val a = alt.coerceIn(0.0, 99999.0)
            // Each hand its own colour, so it is plain which is which.
            hand((a % 100000) / 100000.0, 0.88f, 1.4f * d, true, PURPLE)
            hand((a % 10000) / 10000.0, 0.5f, 4.6f * d, false, RED)
            hand((a % 1000) / 1000.0, 0.8f, 2.4f * d, false, INK)
            out.add(Op(Path().apply { addCircle(cx, cy, r * 0.05f, Path.Direction.CW) }, col, 2f * d))
            words.add(Word(String.format("%,d ft", a.toLong()), cx - r * 0.35f, cy + r + 26 * d, col, 19f, true, 0))
            // A key to the hands, under the dial.
            words.add(Word("━ 100 ft", cx - r * 1.05f, cy + r + 52 * d, INK, 15f, false, 0))
            words.add(Word("━ 1,000 ft", cx - r * 0.3f, cy + r + 52 * d, RED, 15f, false, 0))
            words.add(Word("━ 10,000 ft", cx + r * 0.55f, cy + r + 52 * d, PURPLE, 15f, false, 0))
            anchors["altimeter"] = cx to cy
            anchors["100s"] = (cx + 0.6f * r * cos(Math.toRadians((a % 1000) / 1000.0 * 360 - 90)).toFloat()) to (cy + 0.6f * r * sin(Math.toRadians((a % 1000) / 1000.0 * 360 - 90)).toFloat())
            anchors["1000s"] = (cx + 0.38f * r * cos(Math.toRadians((a % 10000) / 10000.0 * 360 - 90)).toFloat()) to (cy + 0.38f * r * sin(Math.toRadians((a % 10000) / 10000.0 * 360 - 90)).toFloat())
            anchors["10000s"] = (cx + 0.85f * r * cos(Math.toRadians((a % 100000) / 100000.0 * 360 - 90)).toFloat()) to (cy + 0.85f * r * sin(Math.toRadians((a % 100000) / 100000.0 * 360 - 90)).toFloat())
            anchors["kollsman"] = cx + r * 0.52f to cy
        }

        /** An airspeed indicator with its coloured arcs, from the page's own speeds only. */
        private fun airspeed(o: JSONObject, cx: Float, cy: Float, r: Float, col: Int) {
            val vne = o.optDouble("vne", Double.NaN)
            val max = o.optDouble("max", if (vne.isNaN()) 200.0 else Math.ceil(vne * 1.15 / 20) * 20)
            fun ang(v: Double) = -90.0 + (v / max).coerceIn(0.0, 1.0) * 330.0
            face(cx, cy, r)
            fun band(a: Double, b: Double, rr: Float, colour: Int, w: Float) {
                if (a.isNaN() || b.isNaN() || b <= a) return
                val p = Path(); p.addArc(RectF(cx - rr, cy - rr, cx + rr, cy + rr), ang(a).toFloat(), (ang(b) - ang(a)).toFloat())
                out.add(Op(p, colour, w))
            }
            band(o.optDouble("vso", Double.NaN), o.optDouble("vfe", Double.NaN), r * 0.78f, 0xFF9AA0A6.toInt(), r * 0.07f)
            band(o.optDouble("vs1", Double.NaN), o.optDouble("vno", Double.NaN), r * 0.88f, GREEN, r * 0.08f)
            band(o.optDouble("vno", Double.NaN), vne, r * 0.88f, 0xFFE0B000.toInt(), r * 0.08f)
            if (!vne.isNaN()) { val a = Math.toRadians(ang(vne))
                out.add(Op(Path().apply { moveTo((cx + r * 0.8f * cos(a)).toFloat(), (cy + r * 0.8f * sin(a)).toFloat()); lineTo((cx + r * 0.98f * cos(a)).toFloat(), (cy + r * 0.98f * sin(a)).toFloat()) }, RED, 3.4f * d)) }
            val step = when { max <= 120 -> 20.0; max <= 260 -> 40.0; else -> 50.0 }
            val p = Path(); var v = 0.0
            txt.textSize = r * 0.15f
            while (v <= max + 0.1) {
                val a = Math.toRadians(ang(v))
                p.moveTo((cx + r * 0.84f * cos(a)).toFloat(), (cy + r * 0.84f * sin(a)).toFloat()); p.lineTo((cx + r * 0.98f * cos(a)).toFloat(), (cy + r * 0.98f * sin(a)).toFloat())
                if (v > 0) fixedText("${v.toLong()}", (cx + r * 0.62f * cos(a)).toFloat() - txt.measureText("${v.toLong()}") / 2, (cy + r * 0.62f * sin(a)).toFloat() + r * 0.05f, r * 0.15f)
                v += step
            }
            out.add(Op(p, BLACK, 1.6f * d))
            fixedText("KNOTS", cx - r * 0.2f, cy + r * 0.35f, r * 0.11f)
            val now = o.optDouble("v", Double.NaN)
            if (!now.isNaN()) {
                val a = Math.toRadians(ang(now))
                out.add(Op(Path().apply { moveTo(cx, cy); lineTo((cx + r * 0.82f * cos(a)).toFloat(), (cy + r * 0.82f * sin(a)).toFloat()) }, col, 2.6f * d))
                words.add(Word("${now.toLong()} KIAS", cx - r * 0.3f, cy + r + 24 * d, col, 18f, true, 0))
            }
            anchors["airspeed"] = cx to cy
            for ((k, n) in listOf("vso" to 0.78f, "vfe" to 0.78f, "vs1" to 0.88f, "vno" to 0.88f, "vne" to 0.9f)) {
                val vv = o.optDouble(k, Double.NaN); if (vv.isNaN()) continue
                val a = Math.toRadians(ang(vv)); anchors[k] = (cx + r * n * cos(a)).toFloat() to (cy + r * n * sin(a)).toFloat()
            }
        }

        /** An attitude indicator: the horizon tilts with the bank and moves down as the nose comes up. */
        private fun attitude(cx: Float, cy: Float, r: Float, pitch: Float, bank: Float) {
            face(cx, cy, r)
            val R0 = r * 0.92f
            val b = Math.toRadians(bank.toDouble())
            val ux = cos(b).toFloat(); val uy = -sin(b).toFloat()
            val nx = sin(b).toFloat(); val ny = cos(b).toFloat()
            fun chord(dist: Float): Pair<Pair<Float, Float>, Pair<Float, Float>>? {
                if (abs(dist) >= R0) return null
                val h = Math.sqrt((R0 * R0 - dist * dist).toDouble()).toFloat()
                val mx = cx + nx * dist; val my = cy + ny * dist
                return (mx - ux * h to my - uy * h) to (mx + ux * h to my + uy * h)
            }
            val off = (pitch / 25f).coerceIn(-0.85f, 0.85f) * r
            chord(off)?.let { ink(shaky(listOf(it.first, it.second)), INK, 3f * d) }
            val hatch = Path(); var dd = off + 9 * d
            while (dd < R0) { chord(dd)?.let { hatch.moveTo(it.first.first, it.first.second); hatch.lineTo(it.second.first, it.second.second) }; dd += 9 * d }
            out.add(Op(hatch, 0xFF8A5A2B.toInt(), 1.2f * d))
            for (pl in listOf(-10f, 10f)) chord(off - pl / 25f * r)?.let {
                val mxp = (it.first.first + it.second.first) / 2; val myp = (it.first.second + it.second.second) / 2
                out.add(Op(Path().apply { moveTo(mxp - ux * r * 0.2f, myp - uy * r * 0.2f); lineTo(mxp + ux * r * 0.2f, myp + uy * r * 0.2f) }, INK, 1.2f * d))
            }
            val ticks = Path()
            for (t in listOf(-60, -45, -30, -20, -10, 0, 10, 20, 30, 45, 60)) {
                val a = Math.toRadians(-90.0 + t); val l = if (t % 30 == 0) 0.8f else 0.87f
                ticks.moveTo((cx + r * l * cos(a)).toFloat(), (cy + r * l * sin(a)).toFloat()); ticks.lineTo((cx + r * 0.97f * cos(a)).toFloat(), (cy + r * 0.97f * sin(a)).toFloat())
            }
            out.add(Op(ticks, BLACK, 1.6f * d))
            val pa = Math.toRadians(-90.0 - bank); val tipx = (cx + r * 0.78f * cos(pa)).toFloat(); val tipy = (cy + r * 0.78f * sin(pa)).toFloat()
            out.add(Op(Path().apply { moveTo(tipx, tipy); lineTo((cx + r * 0.66f * cos(pa - 0.07)).toFloat(), (cy + r * 0.66f * sin(pa - 0.07)).toFloat())
                lineTo((cx + r * 0.66f * cos(pa + 0.07)).toFloat(), (cy + r * 0.66f * sin(pa + 0.07)).toFloat()); close() }, RED, 2f * d))
            val wing = Path()
            wing.moveTo(cx - r * 0.5f, cy); wing.lineTo(cx - r * 0.18f, cy); wing.lineTo(cx, cy + r * 0.1f); wing.lineTo(cx + r * 0.18f, cy); wing.lineTo(cx + r * 0.5f, cy)
            wing.addCircle(cx, cy, r * 0.03f, Path.Direction.CW)
            out.add(Op(wing, 0xFFE07A00.toInt(), 3.4f * d))
            val bankTxt = when { bank > 0.5f -> "${bank.toInt()}° right"; bank < -0.5f -> "${(-bank).toInt()}° left"; else -> "wings level" }
            val pitchTxt = when { pitch > 0.5f -> "${pitch.toInt()}° nose up"; pitch < -0.5f -> "${(-pitch).toInt()}° nose down"; else -> "level" }
            words.add(Word("$pitchTxt, $bankTxt", cx - r * 0.8f, cy + r + 24 * d, INK, 17f, true, 0))
            anchors["attitude"] = cx to cy; anchors["horizon"] = cx + nx * off + ux * r * 0.6f to cy + ny * off + uy * r * 0.6f
            anchors["miniature"] = cx + r * 0.4f to cy; anchors["bank"] = tipx to tipy
        }

        /** A heading indicator, the card turned so the heading sits under the lubber line. */
        private fun heading(cx: Float, cy: Float, r: Float, hdg: Float, col: Int) {
            face(cx, cy, r)
            val p = Path()
            txt.textSize = r * 0.17f
            for (h in 0 until 360 step 5) {
                val a = Math.toRadians(-90.0 + (h - hdg)); val l = if (h % 10 == 0) 0.82f else 0.9f
                p.moveTo((cx + r * l * cos(a)).toFloat(), (cy + r * l * sin(a)).toFloat()); p.lineTo((cx + r * 0.97f * cos(a)).toFloat(), (cy + r * 0.97f * sin(a)).toFloat())
                if (h % 30 == 0) {
                    val t = when (h) { 0 -> "N"; 90 -> "E"; 180 -> "S"; 270 -> "W"; else -> "${h / 10}" }
                    fixedText(t, (cx + r * 0.64f * cos(a)).toFloat() - txt.measureText(t) / 2, (cy + r * 0.64f * sin(a)).toFloat() + r * 0.06f, r * 0.17f,
                        if (t.length == 1 && t[0].isLetter()) RED else BLACK)
                }
            }
            out.add(Op(p, BLACK, 1.4f * d))
            out.add(Op(Path().apply { moveTo(cx, cy - r * 1.02f); lineTo(cx - r * 0.07f, cy - r * 1.16f); lineTo(cx + r * 0.07f, cy - r * 1.16f); close() }, col, 2.2f * d))
            val wing = Path(); wing.moveTo(cx, cy - r * 0.3f); wing.lineTo(cx, cy + r * 0.25f); wing.moveTo(cx - r * 0.25f, cy - r * 0.05f); wing.lineTo(cx + r * 0.25f, cy - r * 0.05f)
            wing.moveTo(cx - r * 0.1f, cy + r * 0.2f); wing.lineTo(cx + r * 0.1f, cy + r * 0.2f)
            out.add(Op(wing, 0xFFE07A00.toInt(), 2.6f * d))
            words.add(Word(String.format("Heading %03d°", Math.round(((hdg % 360) + 360) % 360)), cx - r * 0.55f, cy + r + 24 * d, col, 17f, true, 0))
            anchors["heading"] = cx to cy; anchors["lubber"] = cx to cy - r * 1.05f
        }

        /** A vertical speed indicator: zero at nine o'clock, up above and down below, in hundreds of feet a minute. */
        private fun vsi(cx: Float, cy: Float, r: Float, fpm: Double, col: Int) {
            face(cx, cy, r)
            fun ang(v: Double) = Math.toRadians(180.0 + (v / 2000.0).coerceIn(-1.0, 1.0) * 168.0)
            val p = Path()
            txt.textSize = r * 0.16f
            for (v in -20..20) {
                val a = ang(v * 100.0); val l = if (v % 5 == 0) 0.82f else 0.9f
                if (abs(v) <= 10 || v % 5 == 0) { p.moveTo((cx + r * l * cos(a)).toFloat(), (cy + r * l * sin(a)).toFloat()); p.lineTo((cx + r * 0.97f * cos(a)).toFloat(), (cy + r * 0.97f * sin(a)).toFloat()) }
                if (v % 5 == 0 && v >= 0) {
                    val t = "${abs(v) / 1}"; val q = ang(v * 100.0)
                    fixedText(t, (cx + r * 0.64f * cos(q)).toFloat() - txt.measureText(t) / 2, (cy + r * 0.64f * sin(q)).toFloat() + r * 0.06f, r * 0.16f)
                    if (v != 0) { val q2 = ang(-v * 100.0); fixedText(t, (cx + r * 0.64f * cos(q2)).toFloat() - txt.measureText(t) / 2, (cy + r * 0.64f * sin(q2)).toFloat() + r * 0.06f, r * 0.16f) }
                }
            }
            out.add(Op(p, BLACK, 1.4f * d))
            fixedText("UP", cx - r * 0.1f, cy - r * 0.28f, r * 0.13f); fixedText("DOWN", cx - r * 0.2f, cy + r * 0.38f, r * 0.13f)
            fixedText("×100 ft/min", cx - r * 0.02f, cy + r * 0.05f, r * 0.1f)
            val a = ang(fpm)
            out.add(Op(Path().apply { moveTo(cx, cy); lineTo((cx + r * 0.84f * cos(a)).toFloat(), (cy + r * 0.84f * sin(a)).toFloat()) }, col, 2.6f * d))
            val t = when { fpm > 0 -> "${fpm.toLong()} fpm climb"; fpm < 0 -> "${(-fpm).toLong()} fpm descent"; else -> "level" }
            words.add(Word(t, cx - r * 0.5f, cy + r + 24 * d, col, 17f, true, 0))
            anchors["vsi"] = cx to cy
        }

        /** A turn coordinator: the little aeroplane banked by the rate of turn, the ball in its glass below. */
        private fun turnCoordinator(cx: Float, cy: Float, r: Float, rate: Float, ball: Float) {
            face(cx, cy, r)
            // The standard-rate marks, level and about 20° each side.
            val m = Path()
            for (a in listOf(180.0, 0.0, 160.0, 20.0)) {
                val t = Math.toRadians(a)
                m.moveTo((cx + r * 0.78f * cos(t)).toFloat(), (cy + r * 0.78f * sin(t)).toFloat()); m.lineTo((cx + r * 0.97f * cos(t)).toFloat(), (cy + r * 0.97f * sin(t)).toFloat())
            }
            out.add(Op(m, BLACK, 2.6f * d))
            txt.textSize = r * 0.15f
            fixedText("L", cx - r * 0.86f, cy + r * 0.45f, r * 0.15f); fixedText("R", cx + r * 0.76f, cy + r * 0.45f, r * 0.15f)
            fixedText("2 MIN", cx - txt.measureText("2 MIN") / 2, cy + r * 0.82f, r * 0.12f)
            // The aeroplane, seen from behind, banked by the rate (1 = standard rate).
            val bank = rate.coerceIn(-1.5f, 1.5f) * 20f
            val pl = Path()
            pl.moveTo(cx - r * 0.7f, cy); pl.lineTo(cx + r * 0.7f, cy)
            pl.addCircle(cx, cy, r * 0.09f, Path.Direction.CW)
            pl.moveTo(cx, cy - r * 0.09f); pl.lineTo(cx, cy - r * 0.24f)
            pl.transform(android.graphics.Matrix().apply { setRotate(bank, cx, cy) })
            out.add(Op(pl, 0xFFE07A00.toInt(), 3.6f * d))
            // The inclinometer: a curved glass with the ball, and its two reference lines.
            val gy = cy + r * 0.5f
            val glass = Path(); glass.addArc(RectF(cx - r * 0.5f, gy - r * 0.42f, cx + r * 0.5f, gy + r * 0.2f), 30f, 120f)
            out.add(Op(glass, BLACK, 1.6f * d))
            out.add(Op(Path().apply { moveTo(cx - r * 0.09f, gy + 0.08f * r); lineTo(cx - r * 0.09f, gy + 0.22f * r); moveTo(cx + r * 0.09f, gy + 0.08f * r); lineTo(cx + r * 0.09f, gy + 0.22f * r) }, BLACK, 1.4f * d))
            val bx = cx + ball.coerceIn(-1f, 1f) * r * 0.3f
            out.add(Op(Path().apply { addCircle(bx, gy + r * 0.15f, r * 0.065f, Path.Direction.CW) }, BLACK, 4f * d))
            val turn = when { rate > 0.05f -> "Turning right${if (abs(rate - 1f) < 0.1f) ", standard rate" else ""}"; rate < -0.05f -> "Turning left${if (abs(rate + 1f) < 0.1f) ", standard rate" else ""}"; else -> "Wings level" }
            val slip = when { ball > 0.15f -> " · ball right: step on right rudder"; ball < -0.15f -> " · ball left: step on left rudder"; else -> " · ball centred: coordinated" }
            words.add(Word(turn, cx - r * 0.8f, cy + r + 26 * d, INK, 17f, true, 0))
            words.add(Word(slip.removePrefix(" · "), cx - r * 1.1f, cy + r + 50 * d, if (abs(ball) > 0.15f) RED else GREEN, 15f, false, 0))
            anchors["turncoord"] = cx to cy; anchors["ball"] = bx to gy + r * 0.15f; anchors["wings"] = cx + r * 0.6f to cy
        }

        private fun gauge(cx: Float, cy: Float, r: Float, mn: Double, mx: Double, v: Double, t: String, col: Int) {
            val span = (mx - mn).takeIf { it > 0 } ?: 1.0
            val p = Path()
            p.addArc(RectF(cx - r, cy - r, cx + r, cy + r), 135f, 270f)
            for (n in 0..10) {
                val a = Math.toRadians(135.0 + n * 27)
                p.moveTo((cx + r * 0.86f * cos(a)).toFloat(), (cy + r * 0.86f * sin(a)).toFloat()); p.lineTo((cx + r * cos(a)).toFloat(), (cy + r * sin(a)).toFloat())
            }
            ink(p, BLACK, 1.8f * d); solid.add(RectF(cx - r * 1.4f, cy - r * 1.3f, cx + r * 1.4f, cy + r * 1.05f))
            // The numbers outside the scale, where the needle never crosses them.
            for (n in 0..10 step 5) {
                val a = Math.toRadians(135.0 + n * 27)
                val num = mn + span * n / 10
                val t = if (num % 1.0 == 0.0) "${num.toLong()}" else String.format("%.1f", num)
                txt.textSize = r * 0.17f
                val tw = txt.measureText(t)
                val rx = (cx + r * 1.16f * cos(a)).toFloat(); val ry = (cy + r * 1.16f * sin(a)).toFloat()
                fixedText(t, rx - tw / 2 + (cos(a) * tw * 0.35f).toFloat(), ry + r * 0.06f, r * 0.17f)
            }
            val a = Math.toRadians(135.0 + ((v - mn) / span).coerceIn(0.0, 1.0) * 270)
            out.add(Op(Path().apply { moveTo(cx, cy); lineTo((cx + r * 0.8f * cos(a)).toFloat(), (cy + r * 0.8f * sin(a)).toFloat()) }, col, 2.6f * d))
            words.add(Word((if (v % 1.0 == 0.0) "${v.toLong()}" else "$v") + if (t.isNotEmpty()) " $t" else "", cx - r * 0.4f, cy + r * 0.75f, col, 17f, true, 0))
            anchors["gauge"] = cx to cy
        }

        /** A real-looking light aeroplane (a high-wing trainer): white body, coloured stripe, windows, wheels, the prop turning. */
        private fun drawPlane(x: Float, y: Float, s: Float, r: Float, top: Boolean, col: Int) {
            val m = android.graphics.Matrix()
            fun P(vararg u: Float): Path {
                val p = Path(); p.moveTo(x + u[0] * s, y + u[1] * s); var i = 2
                while (i + 1 < u.size) { p.lineTo(x + u[i] * s, y + u[i + 1] * s); i += 2 }
                p.close(); p.transform(m); return p
            }
            fun fill(p: Path, c: Int) = out.add(Op(p, c, 0f, filled = true))
            val outline = if (col == INK || col == BLACK) 0xFF2B3442.toInt() else col
            val w = base * 0.85f
            if (top) {
                m.setRotate(r, x, y)
                val wing = P(-0.78f, -0.16f, 0.78f, -0.16f, 0.74f, -0.02f, -0.74f, -0.02f)
                val tail = P(-0.3f, 0.5f, 0.3f, 0.5f, 0.27f, 0.6f, -0.27f, 0.6f)
                val body = Path().apply {
                    moveTo(x, y - 0.56f * s)
                    cubicTo(x + 0.1f * s, y - 0.55f * s, x + 0.11f * s, y - 0.2f * s, x + 0.09f * s, y)
                    lineTo(x + 0.035f * s, y + 0.62f * s); lineTo(x - 0.035f * s, y + 0.62f * s); lineTo(x - 0.09f * s, y)
                    cubicTo(x - 0.11f * s, y - 0.2f * s, x - 0.1f * s, y - 0.55f * s, x, y - 0.56f * s); close(); transform(m)
                }
                for (p in listOf(wing, tail, body)) fill(p, 0xFFFFFFFF.toInt())
                fill(P(-0.78f, -0.16f, -0.62f, -0.16f, -0.62f, -0.02f, -0.74f, -0.02f), 0xFFD7263D.toInt())
                fill(P(0.62f, -0.16f, 0.78f, -0.16f, 0.74f, -0.02f, 0.62f, -0.02f), 0xFF2E9E4F.toInt())
                fill(P(-0.06f, -0.36f, 0.06f, -0.36f, 0.07f, -0.2f, -0.07f, -0.2f), 0xFF9CC7E8.toInt())
                for (p in listOf(wing, tail, body)) ink(p, outline, w)
                return
            }
            m.setRotate(-r, x, y)
            val body = P(0.62f, -0.02f, 0.5f, -0.13f, 0.34f, -0.15f, 0.2f, -0.27f, -0.12f, -0.27f, -0.26f, -0.15f, -0.62f, -0.1f,
                -0.72f, -0.06f, -0.7f, 0.0f, -0.2f, 0.08f, 0.3f, 0.09f, 0.56f, 0.06f, 0.63f, 0.02f)
            val fin = P(-0.47f, -0.11f, -0.63f, -0.4f, -0.73f, -0.4f, -0.71f, -0.07f)
            val stab = P(-0.56f, -0.06f, -0.79f, -0.08f, -0.79f, -0.04f, -0.56f, -0.03f)
            val wing = P(-0.2f, -0.31f, 0.24f, -0.31f, 0.26f, -0.28f, -0.2f, -0.27f)
            val prop = Path().apply { addOval(RectF(x + 0.62f * s, y - 0.24f * s, x + 0.68f * s, y + 0.2f * s), Path.Direction.CW); transform(m) }
            fill(prop, 0x55707A86)
            for (p in listOf(fin, stab, body, wing)) fill(p, 0xFFFFFFFF.toInt())
            fill(P(-0.7f, -0.04f, 0.58f, 0.0f, 0.6f, 0.03f, -0.69f, -0.01f), 0xFF2F6FE0.toInt())
            fill(P(-0.66f, -0.3f, -0.7f, -0.37f, -0.63f, -0.37f), 0xFF2F6FE0.toInt())
            fill(P(0.31f, -0.15f, 0.19f, -0.25f, 0.02f, -0.25f, 0.02f, -0.15f), 0xFF9CC7E8.toInt())
            fill(P(-0.02f, -0.25f, -0.11f, -0.25f, -0.22f, -0.15f, -0.02f, -0.15f), 0xFF9CC7E8.toInt())
            for (p in listOf(fin, stab, body, wing)) ink(p, outline, w)
            val legs = Path().apply {
                moveTo(x + 0.03f * s, y - 0.27f * s); lineTo(x - 0.03f * s, y + 0.05f * s)
                moveTo(x + 0.0f * s, y + 0.08f * s); lineTo(x - 0.03f * s, y + 0.21f * s)
                moveTo(x + 0.5f * s, y + 0.07f * s); lineTo(x + 0.5f * s, y + 0.19f * s); transform(m)
            }
            ink(legs, outline, w * 0.8f)
            val wheels = Path().apply {
                addCircle(x - 0.03f * s, y + 0.245f * s, 0.045f * s, Path.Direction.CW)
                addCircle(x + 0.5f * s, y + 0.225f * s, 0.035f * s, Path.Direction.CW); transform(m)
            }
            fill(wheels, 0xFF2B2F36.toInt())
            fill(Path().apply { addCircle(x + 0.64f * s, y - 0.01f * s, 0.03f * s, Path.Direction.CW); transform(m) }, 0xFFD7263D.toInt())
        }

        private fun plane(x: Float, y: Float, s: Float, r: Float, top: Boolean): Path {
            val p = Path()
            val m = android.graphics.Matrix()
            if (top) {
                // From above: fuselage, wings, tailplane.
                p.addPath(shaky(listOf(x to y - s * 0.55f, x to y + s * 0.6f)))
                p.addPath(shaky(listOf(x - s * 0.75f to y - s * 0.12f, x + s * 0.75f to y - s * 0.12f)))
                p.addPath(shaky(listOf(x - s * 0.28f to y + s * 0.52f, x + s * 0.28f to y + s * 0.52f)))
                m.setRotate(r, x, y)
            } else {
                // From the side, nose to the right: body, wing, tail fin, tailplane, propeller, wheels.
                val body = Path()
                body.moveTo(x + s * 0.62f, y)
                body.quadTo(x + s * 0.55f, y - s * 0.17f, x + s * 0.2f, y - s * 0.2f)
                body.lineTo(x - s * 0.15f, y - s * 0.18f)
                body.lineTo(x - s * 0.62f, y - s * 0.08f)
                body.lineTo(x - s * 0.66f, y - s * 0.36f)
                body.lineTo(x - s * 0.52f, y - s * 0.36f)
                body.lineTo(x - s * 0.38f, y - s * 0.1f)
                body.moveTo(x - s * 0.62f, y - s * 0.08f)
                body.lineTo(x - s * 0.6f, y + s * 0.02f)
                body.lineTo(x + s * 0.55f, y + s * 0.07f)
                body.quadTo(x + s * 0.66f, y + s * 0.05f, x + s * 0.62f, y)
                p.addPath(body)
                p.addPath(shaky(listOf(x - s * 0.2f to y - s * 0.02f, x + s * 0.28f to y - s * 0.04f)))
                p.addPath(shaky(listOf(x - s * 0.72f to y - s * 0.06f, x - s * 0.46f to y - s * 0.06f)))
                p.addPath(shaky(listOf(x + s * 0.66f to y - s * 0.2f, x + s * 0.66f to y + s * 0.2f)))
                p.addPath(shaky(listOf(x + s * 0.1f to y + s * 0.07f, x + s * 0.08f to y + s * 0.22f)))
                p.addCircle(x + s * 0.08f, y + s * 0.25f, s * 0.04f, Path.Direction.CW)
                m.setRotate(-r, x, y)
            }
            p.transform(m)
            return p
        }

        override fun onDraw(c: Canvas) {
            if (builtFor != width) { build(); t0 = SystemClock.uptimeMillis() }
            val now = SystemClock.uptimeMillis() - t0
            var busy = false
            val seg = Path()
            for (op in ops) {
                if (now < op.start) { busy = true; break }
                val f = ((now - op.start).toFloat() / op.dur).coerceIn(0f, 1f)
                if (f < 1f) busy = true
                if (op.text != null) {
                    txt.textSize = op.size; txt.color = op.colour
                    txt.typeface = if (op.face == 1) Typeface.DEFAULT_BOLD else hand
                    val shown = op.text.substring(0, (op.text.length * f).toInt().coerceAtLeast(if (f > 0f) 1 else 0))
                    if (op.rot != 0f) { c.save(); c.rotate(op.rot, op.px, op.py) }
                    val w = txt.measureText(op.text)
                    if (op.knock && shown.isNotEmpty())
                        c.drawRoundRect(op.tx - 3 * d, op.ty - op.size * 0.9f, op.tx + w + 3 * d, op.ty + op.size * 0.3f, 4 * d, 4 * d, paperPaint)
                    if (op.hl && shown.isNotEmpty())
                        c.drawRoundRect(op.tx - 3 * d, op.ty - op.size * 0.85f, op.tx + w * f + 3 * d, op.ty + op.size * 0.25f, 4 * d, 4 * d, mark)
                    c.drawText(shown, op.tx, op.ty, txt)
                    if (op.rot != 0f) c.restore()
                    continue
                }
                if (op.filled) {
                    val fp = op.path ?: continue
                    fill.color = op.colour; fill.alpha = ((op.colour ushr 24) * f).toInt().coerceIn(0, 255)
                    c.drawPath(fp, fill); fill.alpha = 255
                    continue
                }
                val path = op.path ?: continue
                pen.color = op.colour; pen.strokeWidth = op.width
                pen.strokeCap = if (op.cap == 1) Paint.Cap.BUTT else Paint.Cap.ROUND
                pen.pathEffect = if (op.dashed) DashPathEffect(floatArrayOf(9 * d, 7 * d), 0f) else null
                if (f >= 1f) { c.drawPath(path, pen); continue }
                // Part way: only as much of the stroke as the pen has travelled.
                seg.reset()
                val m = PathMeasure(path, false)
                var left = op.len * f
                do {
                    val l = m.length
                    if (left <= 0f) break
                    m.getSegment(0f, minOf(l, left), seg, true)
                    left -= l
                } while (m.nextContour())
                c.drawPath(seg, pen)
            }
            if (busy) postInvalidateOnAnimation()
        }
    }
}
