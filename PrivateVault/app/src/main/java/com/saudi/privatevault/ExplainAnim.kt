package com.saudi.privatevault

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * A short animated explanation of a question, made by the assistant and drawn by the app: a few
 * scenes, each a sentence spoken aloud while its drawing builds itself on a dark board — the
 * airplane, the arrows, the numbers — the way an instructor draws on a whiteboard while talking.
 */
object ExplainAnim {
    /** Bumped when the way animations are made gets better, so older ones are made again. */
    const val VERSION = 12

    private val SYSTEM = "You are a senior FAA Gold Seal flight instructor (CFI, CFII) and ground school teacher, precise and professional, making a short whiteboard explainer for a student pilot " +
        "preparing for the FAA knowledge test. Use correct FAA and ICAO aviation terminology exactly as in the FAR/AIM, PHAK, AFH and " +
        "Aviation Weather Handbook (e.g. pressure altitude, density altitude, true course, magnetic heading, wind correction angle, " +
        "groundspeed, CTAF, Class D airspace, VFR minimums, load factor, angle of attack, METAR, TAF, NOTAM). " +
        "Teach like an animated explainer video: every scene SHOWS the idea with a moving picture; never put the question or the answer text on screen and never read them out. " +
        "Reply with ONLY a JSON object, no prose, no code fences. Never invent aircraft figures; use only the numbers given."

    fun prompt(ctx: Context, pageText: String): String {
        // Spoken in English always: the voice reads English well and the test is in English.
        val lang = "clear, simple English"
        // A lesson page gets a shorter clip, like a looping GIF of the one idea it teaches.
        val qa = pageText.trimStart().startsWith("QUESTION:")
        val what = if (qa) "of the idea behind this test question" else
            "of the ONE main idea in this lesson section (it is a lesson, not a question: there are no choices — " +
            "in place of \"compare\" show the common mistake beside the right way; keep it to 3 or 4 scenes, about 20 to 30 seconds)"
        return """Make a SHORT, SIMPLE animated explainer (4 to 6 scenes, about 30 to 50 seconds spoken) $what,
like a flight-training app animation: one clear idea per scene, a moving picture, a few key numbers, easy to remember.
The student should understand the idea and remember it — so be simple and concrete, no long talk.

NARRATION ("say"): $lang, ONE or TWO short sentences per scene (under 25 words), simple words, explains why, written to be spoken naturally by a human voice:
normal sentences with the standard abbreviations written normally (MSL, AGL, VFR, NOTAM, 14 CFR 91.155) — never spell
letters out with spaces, never add hyphens to words, units written as words (knots, feet, nautical miles).
ON-SCREEN words ("t", "cap", list items): short, in English, with the proper abbreviations (MSL, kt, 14 CFR 91.155).

THE PICTURES. Every scene has ONE moving picture "vis" that the app animates for you. Pick the one that SHOWS the idea:
{"type":"flight","alt":[1500,5500,3000],"elev":1000,"ground":"flat|mountain","clouds":true,"agl":true,"from":"KABC","to":"KXYZ"}
   a plane flying a profile over the ground, its MSL and AGL altitude counting — altitudes, climbs, descents, terrain clearance.
{"type":"wind","course":50,"wind":270,"speed":20,"tas":110}
   top view: wind streaming, the plane drifting off course, then crabbing; it works out WCA, heading and groundspeed itself.
{"type":"gauge","name":"Altimeter","unit":"ft","min":0,"max":10000,"from":0,"to":5500,"window":"29.92","bands":[{"from":0,"to":60,"c":"white"}]}
   a dial whose needle sweeps from→to — altimeter, airspeed (with white/green/yellow/red arcs), VSI, tachometer, fuel.
{"type":"balance","items":[{"t":"Empty","w":1500,"arm":38},{"t":"Pilot","w":170,"arm":37},{"t":"Fuel","w":240,"arm":48}],"range":[35,47.3]}
   weights dropping onto a beam at their arms, totals and the CG sliding to moment ÷ weight, the limits shown.
{"type":"timeline","len":30,"unit":"days","marks":[{"at":0,"t":"Accident"},{"at":10,"t":"Report due"}]}
   a clock running along a line, deadlines popping up — regulations with times (days, months, hours).
{"type":"radio","clicks":5,"within":5,"level":"medium","freq":"CTAF 122.8"}
   the mic keyed click by click, then the runway lights coming up — pilot-controlled lighting, radio procedures.
{"type":"weather","kind":"cold|warm|fog|thunderstorm|icing|stable|unstable","temp":15,"dew":13,"ice":"rime|clear"}
   fronts moving with their clouds and rain, temperature and dew point closing into fog, a storm growing through its stages, ice building on a wing.
{"type":"turn","bank":60}   the plane rolling into a bank, lift tilting and growing, load factor and stall speed counting up.
{"type":"forces","focus":"lift|weight|thrust|drag","pitch":5}   the four forces growing on the plane, one pulsing.
{"type":"calc","lines":["PA = 29.92 − 30.12 = −0.20 inHg","−0.20 × 1,000 = −200 ft","PA = 1,250 − 200 = 1,050 ft"]}
   a sum written line by line, the result boxed — use for every calculation, with the question's own numbers.
{"type":"compare","items":[{"t":"A — 5 clicks","ok":true,"why":"medium intensity"},{"t":"B — 7 clicks","ok":false,"why":"that is high intensity"}]}
   the choices sliding in and stamped right or wrong — use ONLY in the last scene.
{"type":"airspace","cls":"B|C|D|E|G|A","alt":4500,"clear":true}   the airspace shape around an airport with a plane flying through it, cloud clearances.
{"type":"points","title":"Remember","items":["Elevator → pitch → lateral axis","Ailerons → roll → longitudinal axis","Rudder → yaw → vertical axis"]}
   key points appearing one by one with ticks — memory aids, rules, summaries.
{"type":"terms","items":[{"en":"Lateral axis","ar":"المحور العرضي"},{"en":"Pitch","ar":"الميلان الطولي"}]}
   key aviation words, English beside Arabic, appearing one by one — use it once, early, when the topic has words to learn.
{"type":"axes","axis":"lateral|longitudinal|vertical"}   the plane moving about one axis (pitch/elevator, roll/ailerons, yaw/rudder).
{"type":"stall","aoa":[2,20],"critical":16}   an airfoil in the relative wind, angle of attack growing, the airflow breaking away at the critical angle.
{"type":"pattern","side":"left|right","runway":"27","entry":true,"tpa":"1,000 ft AGL"}   a plane flying the traffic pattern, legs named as it goes.
{"type":"papi"} or {"type":"vasi"}   a plane on approach going high, on, low, with the lights changing.
{"type":"holding","inbound":270,"turns":"right|left","fix":"ABC VOR","entry":"direct|teardrop|parallel"}   a plane flying the hold.
{"type":"density","elev":5000,"temp":30}   dense vs thin air and the takeoff run getting longer, density altitude worked out.
Optional extra labels on top ("draw"), coordinates are fractions 0..1 of a 16:9 board, keep them few and short:
{"k":"text","x":0.06,"y":0.12,"t":"Pilot-controlled lighting"}  {"k":"num","x":0.7,"y":0.2,"t":"5 clicks"}  {"k":"arrow","a":[x1,y1,x2,y2],"t":"label"}

FIT THE TOPIC — every topic gets its own kind of explainer, not one template:
 - a simple fact or rule (a regulation, a definition, a light signal): 3 to 4 scenes;
 - an idea of how something works (aerodynamics, weather, systems, instruments): 4 to 5 scenes;
 - a calculation or a procedure (weight and balance, wind, density altitude, fuel, a holding entry): 5 to 7 scenes, the sum worked step by step.
 Pick the pictures that belong to THAT topic (weather → weather and flight; instruments → gauge; regulations → timeline and points;
 performance → density, flight; navigation → wind, pattern, holding; aerodynamics → forces, stall, turn, axes).
 Each scene may set "theme": "sky" (side views, weather, aerodynamics), "map" (from above: navigation, pattern, wind),
 "panel" (instruments, radios, systems) or "board" (rules, sums, choices, summaries); if left out the app picks one from the picture.
THE STORY:
 1) the situation, shown with a picture (not the question text);
 2–3) the idea, one simple step per scene, each with its own picture (and the sum with "calc" if there are numbers);
 4) "compare": why the right choice is right and the others wrong;
 last) "points": 2 to 4 short things to remember (a rule of thumb, a mnemonic).
Add "strip" only when the topic has real key numbers or facts to show: up to 4 key facts shown like cockpit readouts, label 1–5 letters, value very short,
e.g. {"AXIS":"Lateral","MOVE":"Pitch","CTRL":"Elevator"} or {"IAS":"66","ALT":"500","FLAP":"30°"} or {"CLICKS":"5","LIGHTS":"MED"}.
"cap" is a short step label of 2 to 5 words like "Base: descend · flaps" or "Elevator → pitch".
Use a DIFFERENT picture in most scenes. Each "cap" is at most 6 words. Each scene also has "ar": the narration in clear Arabic
(easy for a Levantine speaker) with aviation terms kept in English letters. "say" explains like an instructor talking over the animation — it must not repeat the question or the choices word for word.
Speak like a professional instructor: correct FAA terms every time (never loose words — say "angle of attack", not "tilt"),
name the reference when there is one (14 CFR part, AIM chapter, PHAK chapter, ACS task).
Also give "terms": the 3 to 5 key aviation words of this topic, each {"en":"…","ar":"…"} with the Arabic aviation term.
Keep the whole reply compact, valid JSON (no comments, no trailing commas, escape any quote inside a string).
Get the facts right; if the book's explanation is given, follow it.

FLIGHT FILMS — make it feel like a professional flight-training video (Jeppesen / King style), not a slideshow:
whenever the idea is about flying the airplane (takeoff, climb, landing, flare, float, ground effect, go-around, slips,
crosswind, the pattern, turns, steep turns, slow flight, stalls, emergencies, performance, wind drift), give 1 to 3 scenes
a "clip": the real airplane flying it, with its altitude, airspeed, pitch and flaps shown live. Either
 a ready film by id: {"id":"…"} — one of: ${clipIds()}
 or your own side-view flight: {"keys":[[t,x,y,pitch,ias,flaps], …],"seconds":8,"runway":[x1,x2],"phases":[[0,"label"],[0.5,"label"]]}
   where t runs 0..1, x is feet along the ground, y feet above it, pitch degrees nose-up, ias knots, flaps degrees;
   at least 4 keys, realistic numbers for a light-sport trainer only where the page gives none, and phases of 2 to 5 words.
A scene with a clip still has "cap", "say" and "ar"; its "say" talks over the film. Other scenes use "vis" or "draw" as before.
Make 5 to 8 scenes for a full, connected story: open with the situation, build the idea, show it flown, end with the points.

Format: {"title":"...","terms":[...],"scenes":[{"cap":"short step label","say":"narration","ar":"الشرح بالعربي","strip":{"LBL":"value"},"vis":{...},"draw":[...],"clip":{...}}]}

$pageText"""
    }

    fun system() = SYSTEM + "\n" + AvKnow.PRIMER

    /** The ready flight films the assistant may name, as "id (what it shows)". */
    private fun clipIds() = Maneuvers.ALL.joinToString(", ") { "${it.id} (${it.title})" }

    /**
     * A scene's flight film: one of the maneuver films by id, or a side view flown through the
     * assistant's own keys. Null when the scene has none or it cannot be flown.
     */
    fun clipOf(sc: JSONObject): ManeuverAnim? {
        val c = sc.optJSONObject("clip") ?: return null
        c.optString("id").takeIf { it.isNotEmpty() }?.let { id ->
            return Maneuvers.ALL.firstOrNull { it.id == id }?.let { m -> try { m.anim() } catch (e: Exception) { null } }
        }
        val ks = c.optJSONArray("keys") ?: return null
        val keys = ArrayList<ProfileKeys.Key>()
        for (i in 0 until ks.length()) {
            val k = ks.optJSONArray(i) ?: continue
            if (k.length() < 5) continue
            keys.add(ProfileKeys.Key(k.optDouble(0).toFloat().coerceIn(0f, 1f), k.optDouble(1).toFloat(), k.optDouble(2).toFloat().coerceAtLeast(0f),
                k.optDouble(3).toFloat().coerceIn(-30f, 40f), k.optDouble(4).toFloat().coerceIn(0f, 250f), k.optInt(5, 0)))
        }
        if (keys.size < 2) return null
        keys.sortBy { it.t }
        return try {
            ProfileKeys(c.optDouble("seconds", 8.0).toFloat().coerceIn(4f, 20f), keys).apply {
                c.optJSONArray("runway")?.let { r -> if (r.length() >= 2) scene.runway = floatArrayOf(r.optDouble(0).toFloat(), r.optDouble(1).toFloat()) }
                if (scene.runway == null && keys.all { it.y > 200f }) scene.horizonOnly = true
                val ph = ArrayList<Pair<Float, String>>()
                c.optJSONArray("phases")?.let { a -> for (i in 0 until a.length()) a.optJSONArray(i)?.let { ph.add(it.optDouble(0).toFloat() to it.optString(1)) } }
                phases = ph.sortedBy { it.first }
            }
        } catch (e: Exception) { null }
    }

    /** The story from the assistant's reply, or null when it is not a usable one. */
    fun parse(raw: String?): JSONObject? {
        if (raw.isNullOrBlank()) return null
        val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        try {
            val o = JSONObject(raw.substring(a, b + 1))
            if ((o.optJSONArray("scenes")?.length() ?: 0) > 0) return o
        } catch (e: Exception) { }
        return salvage(raw)
    }

    /** Every complete {...} inside [t] from [from], in order, read even when the whole text is cut off or broken. */
    private fun objects(t: String, from: Int): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        var depth = 0; var start = -1; var inStr = false; var esc = false
        var i = from
        while (i < t.length) {
            val ch = t[i]
            if (inStr) { if (esc) esc = false else if (ch == '\\') esc = true else if (ch == '"') inStr = false }
            else when (ch) {
                '"' -> inStr = true
                '{' -> { if (depth == 0) start = i; depth++ }
                '}' -> { depth--; if (depth == 0 && start >= 0) { try { out.add(JSONObject(t.substring(start, i + 1))) } catch (e: Exception) { }; start = -1 } }
                ']' -> if (depth == 0) return out
            }
            i++
        }
        return out
    }

    /** A reply that was cut short or has a slip in it: the scenes that came through whole are kept. */
    private fun salvage(raw: String): JSONObject? {
        val si = raw.indexOf("\"scenes\"").takeIf { it >= 0 } ?: return null
        val arr = raw.indexOf('[', si).takeIf { it >= 0 } ?: return null
        val scenes = objects(raw, arr + 1).filter { it.has("say") || it.has("vis") }
        if (scenes.isEmpty()) return null
        val o = JSONObject().put("scenes", JSONArray(scenes))
        Regex("\"title\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(raw)?.let { o.put("title", it.groupValues[1]) }
        val ti = raw.indexOf("\"terms\"")
        if (ti >= 0) raw.indexOf('[', ti).takeIf { it >= 0 && (it < si || ti > si) }?.let { o.put("terms", JSONArray(objects(raw, it + 1))) }
        return o
    }

    /** Why the last animation could not be made, to show the student. */
    @Volatile var lastProblem = ""

    /** Makes the story for a page in the background; [done] gets it (or null) on the main thread. */
    fun make(ctx: Context, pageText: String, done: (JSONObject?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        if (!Gemini.hasKey(ctx)) { done(null); return }
        Thread {
            var ans = try { Gemini.chat(ctx, listOf(Gemini.Turn(true, prompt(ctx, pageText))), deep = true, system = system()) { } } catch (e: Exception) { null }
            var story = parse(ans?.text)
            if (story == null) {
                // Once more, the quick way, before giving up.
                ans = try { Gemini.chat(ctx, listOf(Gemini.Turn(true, prompt(ctx, pageText))), system = system()) { } } catch (e: Exception) { null }
                story = parse(ans?.text)
            }
            story?.put("v", VERSION)
            lastProblem = when {
                story != null -> ""
                ans?.text.isNullOrBlank() -> "No answer from the assistant: " + (ans?.problem ?: "no connection")
                else -> "The assistant's answer could not be read"
            }
            try { AvGlossary.learn(ctx, story?.optJSONArray("terms")) } catch (e: Exception) { }
            main.post { done(story) }
        }.start()
    }

    /** The scene's moving picture, when it names one the app can draw. */
    private fun visOf(sc: JSONObject) = sc.optJSONObject("vis")?.takeIf { it.optString("type").lowercase() in AnimVis.KINDS }

    /** A scene's drawing; a scene the assistant left bare gets its caption written up on the board. */
    private fun withPicture(sc: JSONObject): JSONArray {
        val dr = sc.optJSONArray("draw") ?: JSONArray()
        if (visOf(sc) != null) {
            // Over a moving picture only small pictures are added; words would sit on top of it.
            val keep = JSONArray()
            for (i in 0 until dr.length()) dr.optJSONObject(i)?.let { if (it.optString("k", it.optString("type")) in setOf("arrow", "plane", "cloud", "check", "cross", "circle")) keep.put(it) }
            return keep
        }
        if (dr.length() > 0) return dr
        val out = JSONArray()
        out.put(JSONObject().put("k", "box").put("a", JSONArray(listOf(0.08, 0.12, 0.92, 0.42))).put("t", sc.optString("cap")).put("c", "yellow"))
        out.put(JSONObject().put("k", "plane").put("x", 0.5).put("y", 0.68).put("r", 45).put("s", 1.4))
        return out
    }

    /** About how long the voice takes on a sentence, so the drawing is spread over it. */
    private fun estimateMs(say: String) = (say.split(Regex("\\s+")).size * 380L).coerceIn(2500L, 20000L)

    private val SAY = listOf(
        Regex("(?<=\\d)\\s?kts?\\b") to " knots", Regex("(?<=\\d)\\s?ft\\b") to " feet", Regex("(?<=\\d)\\s?(?i:nm)\\b") to " nautical miles",
        Regex("\\bfpm\\b") to "feet per minute", Regex("\\bgph\\b") to "gallons per hour", Regex("(?<=\\d)\\s?lbs?\\b") to " pounds",
        Regex("\\bin\\.?\\s?Hg\\b") to "inches of mercury", Regex("\\bRwy\\b|\\bRWY\\b") to "runway",
        Regex("°\\s?F\\b") to " degrees Fahrenheit", Regex("°\\s?C\\b") to " degrees Celsius", Regex("°") to " degrees")
    /** The narration as the voice should say it: aviation abbreviations and units read the way pilots say them. */
    fun speakable(t: String): String {
        var s = t
        for ((r, w) in SAY) s = r.replace(s, w)
        return s
    }

    /**
     * Arabic for a story made without it: every narration translated in one go, kept in the
     * story as "ar". [done] gets whether it worked, on the main thread.
     */
    fun translate(ctx: Context, story: JSONObject, done: (Boolean) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val scenes = story.optJSONArray("scenes") ?: run { done(false); return }
        if (!Gemini.hasKey(ctx)) { done(false); return }
        val src = JSONArray()
        for (i in 0 until scenes.length()) src.put(scenes.optJSONObject(i)?.optString("say") ?: "")
        Thread {
            val prompt = "Translate each English sentence of this JSON array into clear Arabic (easy for a Levantine speaker), " +
                "for a student pilot. Keep aviation terms and abbreviations in English letters (e.g. elevator, AGL, METAR). " +
                "Reply with ONLY a JSON array of the same length, no prose.\n" + src.toString()
            val ans = try { Gemini.chat(ctx, listOf(Gemini.Turn(true, prompt)), system = system()) { } } catch (e: Exception) { null }
            var ok = false
            try {
                val t = ans?.text ?: ""
                val arr = JSONArray(t.substring(t.indexOf('['), t.lastIndexOf(']') + 1))
                for (i in 0 until minOf(arr.length(), scenes.length())) scenes.optJSONObject(i)?.put("ar", arr.optString(i))
                ok = arr.length() > 0
            } catch (e: Exception) { }
            main.post { done(ok) }
        }.start()
    }

    /** Plays the story full screen: the drawing builds while the narration is spoken, scene by scene. */
    @SuppressLint("SetTextI18n")
    fun play(act: Activity, story: JSONObject, onChange: (() -> Unit)? = null) {
        val scenes = story.optJSONArray("scenes") ?: return
        val d = act.resources.displayMetrics.density
        val prefs = VaultLock.prefs(act)
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val box = FrameLayout(act).apply { setBackgroundColor(0xFF0E1A14.toInt()) }
        // Title, picture, then the subtitles under it — never over it — and clear of the system bars.
        val colm = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        box.addView(colm, FrameLayout.LayoutParams(-1, -1))
        box.setOnApplyWindowInsetsListener { v, ins ->
            @Suppress("DEPRECATION")
            colm.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
            ins
        }
        val title = TextView(act).apply {
            text = story.optString("title"); setTextColor(0xFFFFD60A.toInt()); textSize = 16f
            setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (6 * d).toInt())
        }
        colm.addView(title, LinearLayout.LayoutParams(-1, -2))
        val board = Board(act)
        // The flight film plays over the board for scenes that have one, the airplane flying the idea.
        val stage = FrameLayout(act)
        stage.addView(board, FrameLayout.LayoutParams(-1, -1))
        val film = ManeuverAnimationView(act).apply { visibility = View.GONE; setBackgroundColor(0xFF0B1220.toInt()) }
        stage.addView(film, FrameLayout.LayoutParams(-1, -1))
        colm.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        val subs = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xF2000000.toInt()) }
        val cap = TextView(act).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 19f; gravity = Gravity.CENTER
            setShadowLayer(4f, 0f, 1f, 0xFF000000.toInt())
            setLineSpacing(0f, 1.15f)
            setPadding((20 * d).toInt(), (12 * d).toInt(), (20 * d).toInt(), (6 * d).toInt())
        }
        val arSub = TextView(act).apply {
            setTextColor(0xFFFFD60A.toInt()); textSize = 19f; gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_RTL
            setLineSpacing(0f, 1.15f)
            setPadding((20 * d).toInt(), 0, (20 * d).toInt(), (12 * d).toInt())
        }
        subs.addView(cap); subs.addView(arSub)
        colm.addView(subs, LinearLayout.LayoutParams(-1, -2))
        val bar = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        fun btn(t: String, go: () -> Unit) = TextView(act).apply {
            text = t; textSize = 19f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            background = EfbUi.cardBg(act, 0x99000000.toInt(), 22)
            setOnClickListener { go() }
        }
        val bars = android.widget.HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(bar) }
        box.addView(bars, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins((12 * d).toInt(), (44 * d).toInt(), (12 * d).toInt(), 0) })

        val main = Handler(Looper.getMainLooper())
        var tts: TextToSpeech? = null
        var playing: NeuralVoice.Playing? = null
        var neural = prefs.getBoolean("anim_neural", true)
        fun hush() { tts?.stop(); playing?.stop(); playing = null }
        var ready = false
        var at = -1
        var paused = false
        var muted = prefs.getBoolean("anim_mute", false)
        // 0 English, 1 English voice with Arabic words underneath, 2 Arabic voice and words.
        var lang = prefs.getInt("anim_lang", 0)
        var gen = 0
        var speed = prefs.getFloat("anim_speed", 1f)
        board.speed = speed

        fun voiceFor(t: TextToSpeech, arabic: Boolean) {
            t.language = if (arabic) Locale("ar") else Locale.US
            try {
                t.voices?.filter { v -> v.locale.language == (if (arabic) "ar" else "en") && !v.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
                    ?.sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }
                        .thenByDescending { it.locale.country == "US" }.thenBy { it.isNetworkConnectionRequired })
                    ?.firstOrNull()?.let { t.voice = it }
            } catch (e: Exception) { }
            t.setSpeechRate((if (arabic) 0.95f else 0.92f) * speed); t.setPitch(1.0f)
        }

        fun show(i: Int, speak: Boolean = true) {
            gen++
            val g = gen
            if (i >= scenes.length()) { cap.text = "✓"; arSub.text = ""; return }
            at = i
            val sc = scenes.optJSONObject(i) ?: return
            cap.text = sc.optString("say").ifEmpty { sc.optString("cap") }
            val ar = sc.optString("ar")
            arSub.text = if (lang > 0) ar.ifEmpty { "…" } else ""
            arSub.visibility = if (lang > 0) View.VISIBLE else View.GONE
            val arabicVoice = lang == 2 && ar.isNotEmpty()
            val plain = if (arabicVoice) ar else sc.optString("say")
            val say = if (arabicVoice) ar else speakable(sc.optString("say"))
            val est = estimateMs(say)
            board.start(withPicture(sc), est, visOf(sc))
            board.label(sc.optString("cap"), sc.optJSONObject("strip"), i, scenes.length())
            board.theme(sc.optString("theme"))
            // A flight film for the scene, faded in; otherwise the drawn picture, faded in.
            val clip = clipOf(sc)
            if (clip != null) {
                film.anim = clip; film.speed = speed; film.playing = !paused
                film.visibility = View.VISIBLE; film.alpha = 0f; film.animate().alpha(1f).setDuration(450).start()
            } else {
                film.animate().cancel(); film.visibility = View.GONE; film.anim = null
                board.alpha = 0f; board.animate().alpha(1f).setDuration(380).start()
            }
            val t = tts
            if (!speak) return
            // The next sentence is made while this one plays.
            if (neural && !muted && i + 1 < scenes.length()) scenes.optJSONObject(i + 1)?.let { nx ->
                val nAr = lang == 2 && nx.optString("ar").isNotEmpty()
                val nt = if (nAr) nx.optString("ar") else nx.optString("say")
                if (NeuralVoice.cached(act, nt, nAr) == null) Thread { NeuralVoice.fetch(act, nt, nAr) }.start()
            }
            fun afterVoice() {
                if (g == gen && !paused) main.postDelayed({ if (g == gen && !paused) show(at + 1) }, maxOf(700L, (board.remainingMs() / speed).toLong() + 500L))
            }
            fun robot() {
                if (!muted && ready && t != null && say.isNotEmpty()) { voiceFor(t, arabicVoice); t.speak(say, TextToSpeech.QUEUE_FLUSH, null, "s$i:$g") }
                else main.postDelayed({ if (g == gen && !paused) show(i + 1) }, maxOf((est / speed).toLong() + 900L, (board.remainingMs() / speed).toLong() + 600L))
            }
            fun human(f: java.io.File) {
                // The picture keeps time with the real length of the sentence.
                board.start(withPicture(sc), NeuralVoice.durationMs(f), visOf(sc))
                board.frozen = paused
                playing = NeuralVoice.play(f, speed) { if (g == gen) afterVoice() }
            }
            if (!muted && neural && Gemini.hasKey(act) && plain.isNotBlank()) {
                val have = NeuralVoice.cached(act, plain, arabicVoice)
                if (have != null) { human(have); return }
                board.frozen = true
                Thread {
                    val f = NeuralVoice.fetch(act, plain, arabicVoice)
                    main.post {
                        if (g != gen) return@post
                        board.frozen = paused
                        if (f != null) human(f) else robot()
                    }
                }.start()
                return
            }
            if (!muted && ready && t != null && say.isNotEmpty()) {
                voiceFor(t, lang == 2 && ar.isNotEmpty())
                t.speak(say, TextToSpeech.QUEUE_FLUSH, null, "s$i:$g")
            } else {
                // Without the voice the scene still gets its time, then moves on.
                main.postDelayed({ if (g == gen && !paused) show(i + 1) }, maxOf((est / speed).toLong() + 900L, (board.remainingMs() / speed).toLong() + 600L))
            }
        }
        tts = TextToSpeech(act) { st ->
            val t = tts ?: return@TextToSpeech
            if (st == TextToSpeech.SUCCESS) {
                ready = true
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    @Deprecated("Deprecated in Java") override fun onError(id: String?) {
                        main.post { val g = id?.substringAfter(':')?.toIntOrNull(); if (g == gen && !paused) main.postDelayed({ if (g == gen) show(at + 1) }, 800) }
                    }
                    override fun onDone(id: String?) {
                        main.post {
                            val g = id?.substringAfter(':')?.toIntOrNull() ?: return@post
                            // The drawing finishes before the next scene, and the eye gets a moment on it.
                            if (g == gen && !paused) main.postDelayed({ if (g == gen && !paused) show(at + 1) }, maxOf(900L, (board.remainingMs() / speed).toLong() + 600L))
                        }
                    }
                })
            }
            show(0)
        }
        val lp = { LinearLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt()).apply { marginEnd = (6 * d).toInt() } }
        bar.addView(btn("⏮") { hush(); show(maxOf(0, at - 1)) }, lp())
        val pp = btn("⏸") {}
        pp.setOnClickListener {
            paused = !paused
            pp.text = if (paused) "▶" else "⏸"
            board.frozen = paused
            if (film.anim != null) film.playing = !paused
            if (paused) { gen++; hush() } else show(at)
        }
        // Dragging the bar: the picture follows the finger; let go and it plays on from there.
        board.onSeek = { f, done ->
            val n = scenes.length()
            val pos = f * n
            val i = pos.toInt().coerceIn(0, n - 1)
            val within = pos - i
            gen++; hush()
            if (!done) {
                if (i != at) show(i, false)
                board.frozen = true; board.seekFrac(within)
            } else if (paused) {
                show(i, false); board.frozen = true; board.seekFrac(within)
            } else {
                board.frozen = false; show(i); board.seekFrac(within)
            }
        }
        bar.addView(pp, lp())
        bar.addView(btn("⏭") { hush(); show(at + 1) }, lp())
        // Stop: back to the start, waiting.
        bar.addView(btn("⏹") {
            gen++; hush(); paused = true; pp.text = "▶"
            show(0, false); board.frozen = true
        }, lp())
        val speeds = floatArrayOf(0.75f, 1f, 1.25f, 1.5f, 2f)
        fun speedLabel() = (if (speed % 1f == 0f) "${speed.toInt()}" else "$speed".trimEnd('0')) + "×"
        val sp = btn(speedLabel()) {}
        sp.textSize = 14f
        sp.setOnClickListener {
            val k = speeds.indexOfFirst { kotlin.math.abs(it - speed) < 0.01f }
            speed = speeds[(k + 1) % speeds.size]
            prefs.edit().putFloat("anim_speed", speed).apply()
            board.speed = speed; sp.text = speedLabel()
            hush(); if (!paused) show(at)
        }
        bar.addView(sp, LinearLayout.LayoutParams((52 * d).toInt(), (44 * d).toInt()).apply { marginEnd = (6 * d).toInt() })
        val mute = btn(if (muted) "🔇" else "🔊") {}
        mute.setOnLongClickListener {
            neural = !neural; prefs.edit().putBoolean("anim_neural", neural).apply()
            android.widget.Toast.makeText(act, if (neural) "Natural voice" else "Phone voice", android.widget.Toast.LENGTH_SHORT).show()
            hush(); if (!paused) show(at); true
        }
        mute.setOnClickListener {
            muted = !muted; prefs.edit().putBoolean("anim_mute", muted).apply()
            mute.text = if (muted) "🔇" else "🔊"
            hush(); if (!paused) show(at)
        }
        bar.addView(mute, lp())
        val langBtn = btn(when (lang) { 1 -> "EN+ع"; 2 -> "ع"; else -> "EN" }) {}
        langBtn.textSize = 14f
        fun needArabic(then: () -> Unit) {
            val have = (0 until scenes.length()).any { scenes.optJSONObject(it)?.optString("ar")?.isNotEmpty() == true }
            if (have) { then(); return }
            arSub.visibility = View.VISIBLE; arSub.text = "… جاري الترجمة"
            translate(act, story) { ok ->
                if (ok) onChange?.invoke()
                else android.widget.Toast.makeText(act, "Translation failed — try again", android.widget.Toast.LENGTH_LONG).show()
                then()
            }
        }
        langBtn.setOnClickListener {
            lang = (lang + 1) % 3; prefs.edit().putInt("anim_lang", lang).apply()
            langBtn.text = when (lang) { 1 -> "EN+ع"; 2 -> "ع"; else -> "EN" }
            android.widget.Toast.makeText(act, when (lang) { 1 -> "English voice, Arabic words"; 2 -> "صوت وكلام عربي"; else -> "English" }, android.widget.Toast.LENGTH_SHORT).show()
            hush()
            if (lang > 0) needArabic { if (!paused) show(at) } else if (!paused) show(at)
        }
        bar.addView(langBtn, LinearLayout.LayoutParams((56 * d).toInt(), (44 * d).toInt()).apply { marginEnd = (6 * d).toInt() })
        bar.addView(btn("🔍") {
            // What the assistant sent for this scene, to see why a drawing is missing.
            val sc = scenes.optJSONObject(maxOf(0, at))
            android.app.AlertDialog.Builder(act).setTitle("Scene ${at + 1} — ${board.count()} drawings on the board")
                .setMessage(sc?.toString(2) ?: "—").setPositiveButton("OK", null).show()
        }, lp())
        bar.addView(btn("✕") { dlg.dismiss() }, LinearLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt()))
        dlg.setOnDismissListener { gen++; hush(); film.playing = false; tts?.shutdown(); main.removeCallbacksAndMessages(null) }
        dlg.setContentView(box)
        dlg.show()
        if (lang > 0) needArabic { }
    }

    /** The board: each item drawn in turn, lines growing from their start, words appearing. */
    private class Board(ctx: Context) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private var items = JSONArray()
        private var t0 = 0L
        /** Playing speed, and the scene's own clock that runs at it and stands still when paused. */
        var speed = 1f
        var frozen = false
        private var acc = 0L
        private var lastReal = 0L
        private fun clock(): Long {
            val now = SystemClock.uptimeMillis()
            if (!frozen && lastReal > 0) acc += ((now - lastReal) * speed).toLong()
            lastReal = now
            return acc
        }
        /** Jumps to a point in the scene, 0..1. */
        fun seekFrac(f: Float) { acc = (f.coerceIn(0f, 1f) * flyMs * 0.9f).toLong(); lastReal = SystemClock.uptimeMillis(); invalidate() }
        /** Called while the progress bar is dragged (done = false) and when it is let go. */
        var onSeek: ((Float, Boolean) -> Unit)? = null
        private var barRect = RectF()
        private var scrubbing = false

        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            val hit = RectF(barRect.left - 12 * d, barRect.top - 22 * d, barRect.right + 12 * d, barRect.bottom + 22 * d)
            if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN && !hit.contains(e.x, e.y)) return false
            val f = ((e.x - barRect.left) / maxOf(1f, barRect.width())).coerceIn(0f, 0.999f)
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { scrubbing = true; parent?.requestDisallowInterceptTouchEvent(true); onSeek?.invoke(f, false) }
                android.view.MotionEvent.ACTION_MOVE -> if (scrubbing) onSeek?.invoke(f, false)
                android.view.MotionEvent.ACTION_UP -> { if (scrubbing) onSeek?.invoke(f, true); scrubbing = false }
                android.view.MotionEvent.ACTION_CANCEL -> scrubbing = false
            }
            invalidate()
            return true
        }
        private var per = 700L
        private var flyMs = 6000L
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val f = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tx = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true }

        private var vis: JSONObject? = null

        fun start(a: JSONArray, speakMs: Long = 6000L, v: JSONObject? = null) {
            vis = v
            // Items written with another key for their kind are read all the same.
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { o ->
                if (o.optString("k").isEmpty()) o.put("k", o.optString("type").ifEmpty { o.optString("kind") }.lowercase())
            }
            fit(a)
            items = a; t0 = SystemClock.uptimeMillis(); acc = 0L; lastReal = t0
            // The drawing keeps pace with the voice: spread over about three quarters of the sentence.
            per = if (a.length() == 0) 700L else (speakMs * 3 / 4 / a.length()).coerceIn(350L, 1400L)
            flyMs = speakMs
            invalidate()
        }

        fun count() = items.length() + (if (vis != null) 1 else 0)

        private var chip = ""
        private var strip: JSONObject? = null
        private var sceneAt = 0
        private var sceneN = 1
        /** The step label on the board and the cockpit readouts across its top, as on the maneuver animations. */
        fun label(cap: String, st: JSONObject?, i: Int, n: Int) { chip = cap; strip = st; sceneAt = i; sceneN = maxOf(1, n); invalidate() }

        private val bg = Paint(Paint.ANTI_ALIAS_FLAG)

        private var sceneTheme = ""
        fun theme(t: String) { sceneTheme = t }

        /** The look that fits the picture: sky for side views, fields from above, a panel for instruments, a board for rules and sums. */
        private fun themeNow(): String {
            sceneTheme.lowercase().takeIf { it in setOf("sky", "map", "panel", "board") }?.let { return it }
            return when (vis?.optString("type")?.lowercase()) {
                "wind", "pattern", "holding" -> "map"
                "flight", "weather", "stall", "turn", "forces", "axes", "papi", "vasi", "density", "airspace" -> "sky"
                "gauge", "radio" -> "panel"
                "terms" -> "board"
                else -> "board"
            }
        }

        /** The background of the board, by theme. */
        private fun ground(c: Canvas, r: RectF) {
            val rr = 14 * d
            c.save()
            c.clipPath(android.graphics.Path().apply { addRoundRect(r, rr, rr, android.graphics.Path.Direction.CW) })
            when (themeNow()) {
                "sky" -> {
                    bg.shader = android.graphics.LinearGradient(0f, r.top, 0f, r.bottom, 0xFF0F3254.toInt(), 0xFF3B76A8.toInt(), android.graphics.Shader.TileMode.CLAMP)
                    c.drawRect(r, bg); bg.shader = null
                    c.restore(); return
                }
                "panel" -> {
                    bg.color = 0xFF1B1E23.toInt(); c.drawRect(r, bg)
                    p.color = 0x0DFFFFFF; p.strokeWidth = 1f
                    var yy = r.top; while (yy < r.bottom) { c.drawLine(r.left, yy, r.right, yy, p); yy += 3 * d }
                    bg.color = 0xFF3A3F47.toInt()
                    for ((sx, sy) in listOf(r.left + 12 * d to r.top + 12 * d, r.right - 12 * d to r.top + 12 * d, r.left + 12 * d to r.bottom - 12 * d, r.right - 12 * d to r.bottom - 12 * d)) {
                        c.drawCircle(sx, sy, 5 * d, bg); p.color = 0x55000000; p.strokeWidth = 1.5f * d; c.drawLine(sx - 3 * d, sy, sx + 3 * d, sy, p)
                    }
                    c.restore(); return
                }
                "board" -> {
                    bg.color = 0xFF1D2A25.toInt(); c.drawRect(r, bg)
                    p.color = 0x10FFFFFF; p.strokeWidth = 1f
                    val g = r.height() / 12f
                    var xx = r.left; while (xx < r.right) { c.drawLine(xx, r.top, xx, r.bottom, p); xx += g }
                    var yy = r.top; while (yy < r.bottom) { c.drawLine(r.left, yy, r.right, yy, p); yy += g }
                    c.restore(); return
                }
            }
            bg.color = 0xFF2B4F33.toInt(); c.drawRect(r, bg)
            val tile = r.height() / 7f
            var row = 0; var y = r.top
            while (y < r.bottom) {
                var col = 0; var x = r.left
                while (x < r.right) {
                    val h = ((row * 7 + col * 13) % 5)
                    bg.color = when (h) { 0 -> 0xFF35603C.toInt(); 1 -> 0xFF2F5737.toInt(); 2 -> 0xFF3A6741.toInt(); 3 -> 0xFF284A30.toInt(); else -> 0xFF325B39.toInt() }
                    c.drawRect(x, y, x + tile, y + tile, bg)
                    x += tile; col++
                }
                y += tile; row++
            }
            bg.color = 0x55000000; c.drawRect(r, bg)
            c.restore()
        }

        private fun overlay(c: Canvas, r: RectF, prog: Float) {
            // Readouts across the top.
            val st = strip
            if (st != null && st.length() > 0) {
                val keys = st.keys().asSequence().take(4).toList()
                tx.textAlign = Paint.Align.CENTER
                val cw = 64 * d; val h = 40 * d
                val total = cw * keys.size
                val box = RectF(r.centerX() - total / 2, r.top + 8 * d, r.centerX() + total / 2, r.top + 8 * d + h)
                bg.color = 0xE6161D25.toInt(); c.drawRoundRect(box, 10 * d, 10 * d, bg)
                p.color = 0x55FFFFFF; p.strokeWidth = 1.2f * d; c.drawRoundRect(box, 10 * d, 10 * d, p)
                keys.forEachIndexed { k, key ->
                    val cx = box.left + cw * k + cw / 2
                    if (k > 0) { p.color = 0x33FFFFFF; c.drawLine(box.left + cw * k, box.top + 7 * d, box.left + cw * k, box.bottom - 7 * d, p) }
                    tx.color = 0xFF8E9AA6.toInt(); tx.textSize = 9.5f * d; c.drawText(key.uppercase().take(6), cx, box.top + 14 * d, tx)
                    tx.color = 0xFFFFFFFF.toInt(); tx.textSize = 15f * d
                    var v = st.optString(key)
                    while (tx.measureText(v) > cw - 6 * d && tx.textSize > 9 * d) tx.textSize = tx.textSize * 0.9f
                    c.drawText(v, cx, box.top + 33 * d, tx)
                }
                tx.textAlign = Paint.Align.LEFT
            }
            // The step label in a pill at the bottom.
            if (chip.isNotEmpty()) {
                tx.textSize = 14f * d; tx.color = 0xFFFFFFFF.toInt(); tx.textAlign = Paint.Align.CENTER
                val w = tx.measureText(chip) + 28 * d
                val pill = RectF(r.centerX() - w / 2, r.bottom - 40 * d, r.centerX() + w / 2, r.bottom - 12 * d)
                bg.color = 0xE6161D25.toInt(); c.drawRoundRect(pill, 14 * d, 14 * d, bg)
                p.color = 0xFF2D8CFF.toInt(); p.strokeWidth = 1.5f * d; c.drawRoundRect(pill, 14 * d, 14 * d, p)
                c.drawText(chip, r.centerX(), pill.centerY() + 5 * d, tx)
                tx.textAlign = Paint.Align.LEFT
            }
            // Progress through the whole explainer.
            val all = ((sceneAt + prog) / sceneN).coerceIn(0f, 1f)
            // A bar you can drag: back to rewind, forward to skip.
            barRect = RectF(r.left, r.bottom + 6 * d, r.right, r.bottom + 12 * d)
            bg.color = 0x33FFFFFF; c.drawRoundRect(barRect, 3 * d, 3 * d, bg)
            bg.color = 0xFF2D8CFF.toInt(); c.drawRoundRect(RectF(r.left, barRect.top, r.left + r.width() * all, barRect.bottom), 3 * d, 3 * d, bg)
            for (k in 1 until sceneN) { bg.color = 0x66000000; val x = r.left + r.width() * k / sceneN; c.drawRect(x - d, barRect.top, x + d, barRect.bottom, bg) }
            bg.color = 0xFFFFFFFF.toInt(); c.drawCircle(r.left + r.width() * all, barRect.centerY(), (if (scrubbing) 11 else 8) * d, bg)
        }

        /**
         * Puts every drawing on the board: coordinates sent as percent or as pixels are brought
         * back to 0..1, and anything still off the edge is pulled in.
         */
        private fun fit(a: JSONArray) {
            var mx = 0.0; var my = 0.0
            fun pairs(o: JSONObject, f: (JSONArray, Int) -> Unit) {
                for (key in listOf("a", "p", "to", "c")) o.optJSONArray(key)?.let { arr ->
                    val n = if (key == "c") 2 else arr.length()
                    var j = 0; while (j + 1 < n) { f(arr, j); j += 2 }
                }
            }
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { o ->
                if (o.has("x")) mx = maxOf(mx, o.optDouble("x", 0.0)); if (o.has("y")) my = maxOf(my, o.optDouble("y", 0.0))
                pairs(o) { arr, j -> mx = maxOf(mx, arr.optDouble(j, 0.0)); my = maxOf(my, arr.optDouble(j + 1, 0.0)) }
            }
            fun div(m: Double) = when { m <= 1.5 -> 1.0; m <= 100.0 -> 100.0; else -> m / 0.92 }
            val dx = div(mx); val dy = div(my)
            fun cx(v: Double) = (v / dx).coerceIn(0.03, 0.97)
            fun cy(v: Double) = (v / dy).coerceIn(0.05, 0.97)
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { o ->
                if (o.has("x")) o.put("x", cx(o.optDouble("x", 0.5))); if (o.has("y")) o.put("y", cy(o.optDouble("y", 0.5)))
                pairs(o) { arr, j -> arr.put(j, cx(arr.optDouble(j, 0.5))); arr.put(j + 1, cy(arr.optDouble(j + 1, 0.5))) }
                o.optJSONArray("c")?.let { if (it.length() > 2 && it.optDouble(2) > 1.0) it.put(2, (it.optDouble(2) / dx).coerceIn(0.02, 0.4)) }
                // A missing place puts the item in the middle rather than at the corner.
                val k = o.optString("k")
                if (k in setOf("text", "num", "plane", "cloud", "mountain", "check", "cross", "compass", "wind", "runway", "list") && !o.has("x")) { o.put("x", 0.5); o.put("y", 0.5) }
            }
        }

        /** Words wrapped to a width, drawn from a baseline down. */
        private fun wrap(c: Canvas, t: String, x: Float, y: Float, maxW: Float, k: Float) {
            val n = (t.length * k).toInt().coerceAtLeast(1)
            val shown = t.take(n)
            var line = ""; var yy = y
            for (w in shown.split(' ')) {
                val tryL = if (line.isEmpty()) w else "$line $w"
                if (tx.measureText(tryL) > maxW && line.isNotEmpty()) { c.drawText(line, x, yy, tx); yy += tx.textSize * 1.2f; line = w }
                else line = tryL
            }
            if (line.isNotEmpty()) c.drawText(line, x, yy, tx)
        }
        fun remainingMs(): Long {
            val el = clock()
            val v = if (vis != null) (flyMs * 9 / 10 + 800) - el else 0L
            return maxOf(0L, items.length() * per - el, v)
        }

        private fun colour(o: JSONObject) = when (o.optString("c")) {
            "red" -> 0xFFFF5A5F.toInt(); "green" -> 0xFF4CD964.toInt(); "blue" -> 0xFF64D2FF.toInt()
            "white" -> 0xFFFFFFFF.toInt(); "yellow" -> 0xFFFFD60A.toInt(); "orange" -> 0xFFFF9F0A.toInt()
            else -> when (o.optString("k")) { "num" -> 0xFFFFD60A.toInt(); "arrow" -> 0xFF64D2FF.toInt(); "cross" -> 0xFFFF5A5F.toInt(); "check" -> 0xFF4CD964.toInt(); else -> 0xFFF2F2F2.toInt() }
        }

        override fun onDraw(c: Canvas) {
            // The board fitted 16:9 in the middle of the screen, under the title and above the caption.
            val w0 = width.toFloat() - 16 * d; val h0 = height - 30 * d
            val bw = minOf(w0, h0 * 16f / 9f); val bh = bw * 9f / 16f
            val ox = (width - bw) / 2; val oy = (h0 - bh) / 2 + 6 * d
            fun X(v: Double) = (ox + v * bw).toFloat()
            fun Y(v: Double) = (oy + v * bh).toFloat()
            val el = clock()
            ground(c, RectF(ox, oy, ox + bw, oy + bh))
            // The moving picture under everything, keeping pace with the voice.
            // The picture sits between the readouts at the top and the step label at the bottom.
            val vr = RectF(ox, oy + (if ((strip?.length() ?: 0) > 0) 52 * d else 0f), ox + bw, oy + bh - (if (chip.isNotEmpty()) 44 * d else 0f))
            vis?.let { AnimVis.draw(c, it, vr, (el / (flyMs * 0.9f)).coerceIn(0f, 1f), el, d) }
            var live = false
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                val k = ((el - i * per).toFloat() / per).coerceIn(0f, 1f)
                if (k <= 0f) { live = true; continue }
                if (k < 1f) live = true
                val col = colour(o)
                p.color = col; p.strokeWidth = 3.5f * d; f.color = col; tx.color = col
                val s = o.optDouble("s", 1.0).toFloat()
                when (o.optString("k")) {
                    "text", "num" -> {
                        val t = o.optString("t")
                        tx.textSize = (if (o.optString("k") == "num") 34f else 20f) * d * s
                        val x0 = X(o.optDouble("x")).coerceIn(ox + 4 * d, ox + bw - 40 * d)
                        wrap(c, t, x0, Y(o.optDouble("y")), ox + bw - x0 - 8 * d, k)
                    }
                    "box" -> {
                        val a = o.optJSONArray("a") ?: continue
                        val r = RectF(X(a.optDouble(0)), Y(a.optDouble(1)), X(a.optDouble(2)), Y(a.optDouble(3)))
                        f.color = (col and 0x00FFFFFF) or 0x22000000; c.drawRoundRect(r, 10 * d, 10 * d, f)
                        drawPart(c, Path().apply { addRoundRect(r, 10 * d, 10 * d, Path.Direction.CW) }, minOf(1f, k * 1.6f))
                        tx.textSize = 17f * d * s
                        if (k > 0.4f) wrap(c, o.optString("t"), r.left + 10 * d, r.top + tx.textSize + 6 * d, r.width() - 20 * d, ((k - 0.4f) / 0.6f))
                    }
                    "list" -> {
                        val its = o.optJSONArray("items") ?: continue
                        tx.textSize = 17f * d * s
                        var yy = Y(o.optDouble("y")); val x0 = X(o.optDouble("x"))
                        val n = its.length()
                        for (j in 0 until n) {
                            val kk = (k * n - j).coerceIn(0f, 1f)
                            if (kk <= 0f) break
                            c.drawCircle(x0 + 5 * d, yy - tx.textSize * 0.35f, 4 * d, f)
                            wrap(c, its.optString(j), x0 + 16 * d, yy, ox + bw - x0 - 24 * d, kk)
                            yy += tx.textSize * 1.6f * maxOf(1, Math.ceil((tx.measureText(its.optString(j)) / (ox + bw - x0 - 24 * d)).toDouble()).toInt())
                        }
                    }
                    "dash" -> {
                        val a = o.optJSONArray("a") ?: continue
                        val x1 = X(a.optDouble(0)); val y1 = Y(a.optDouble(1)); val x2 = X(a.optDouble(2)); val y2 = Y(a.optDouble(3))
                        p.pathEffect = android.graphics.DashPathEffect(floatArrayOf(14 * d, 10 * d), 0f)
                        c.drawLine(x1, y1, x1 + (x2 - x1) * k, y1 + (y2 - y1) * k, p)
                        p.pathEffect = null
                    }
                    "curve" -> {
                        val a = o.optJSONArray("p") ?: continue
                        if (a.length() < 4) continue
                        val path = Path().apply {
                            moveTo(X(a.optDouble(0)), Y(a.optDouble(1)))
                            var j = 2; while (j + 1 < a.length()) { lineTo(X(a.optDouble(j)), Y(a.optDouble(j + 1))); j += 2 }
                        }
                        drawPart(c, path, k)
                    }
                    "compass" -> {
                        val cx = X(o.optDouble("x")); val cy = Y(o.optDouble("y")); val r = 60 * d * s
                        p.strokeWidth = 2.5f * d
                        c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, 360f * k, false, p)
                        if (k >= 1f) {
                            p.strokeWidth = 1.5f * d
                            for (deg in 0 until 360 step 30) {
                                val an = Math.toRadians(deg.toDouble()); val r2 = if (deg % 90 == 0) r - 12 * d else r - 7 * d
                                c.drawLine(cx + (r * Math.sin(an)).toFloat(), cy - (r * Math.cos(an)).toFloat(), cx + (r2 * Math.sin(an)).toFloat(), cy - (r2 * Math.cos(an)).toFloat(), p)
                            }
                            tx.textSize = 13f * d * s; tx.textAlign = Paint.Align.CENTER
                            for ((deg, l) in listOf(0 to "N", 90 to "E", 180 to "S", 270 to "W")) {
                                val an = Math.toRadians(deg.toDouble()); val r3 = r - 22 * d * s
                                c.drawText(l, cx + (r3 * Math.sin(an)).toFloat(), cy - (r3 * Math.cos(an)).toFloat() + 5 * d, tx)
                            }
                            tx.textAlign = Paint.Align.LEFT
                        }
                        if (o.has("h")) {
                            val an = Math.toRadians(o.optDouble("h")); val rl = r * 0.8f * k
                            p.color = 0xFFFF5A5F.toInt(); p.strokeWidth = 3.5f * d
                            c.drawLine(cx, cy, cx + (rl * Math.sin(an)).toFloat(), cy - (rl * Math.cos(an)).toFloat(), p)
                        }
                    }
                    "wind" -> {
                        // Wind from r: the arrow blows towards r + 180.
                        val cx = X(o.optDouble("x")); val cy = Y(o.optDouble("y")); val L = 70 * d * s
                        val an = Math.toRadians(o.optDouble("r") + 180.0)
                        val dx = (Math.sin(an) * L).toFloat(); val dy = (-Math.cos(an) * L).toFloat()
                        val x1 = cx - dx / 2; val y1 = cy - dy / 2; val x2 = x1 + dx * k; val y2 = y1 + dy * k
                        p.color = 0xFF64D2FF.toInt().takeIf { !o.has("c") } ?: col
                        for (off in floatArrayOf(-8f, 0f, 8f)) {
                            val nx = (-dy / L * off * d); val ny = (dx / L * off * d)
                            c.drawLine(x1 + nx, y1 + ny, x2 + nx, y2 + ny, p)
                        }
                        if (k >= 1f) {
                            val ang = Math.atan2(dy.toDouble(), dx.toDouble()); val h = 16 * d
                            for (sg in doubleArrayOf(2.6, -2.6)) c.drawLine(x2, y2, (x2 + h * Math.cos(ang + sg)).toFloat(), (y2 + h * Math.sin(ang + sg)).toFloat(), p)
                            o.optString("t").takeIf { it.isNotEmpty() }?.let { tx.color = p.color; tx.textSize = 15f * d; c.drawText(it, cx - tx.measureText(it) / 2, cy + L / 2 + 20 * d, tx) }
                        }
                    }
                    "line", "arrow" -> {
                        val a = o.optJSONArray("a") ?: continue
                        val x1 = X(a.optDouble(0)); val y1 = Y(a.optDouble(1)); val x2 = X(a.optDouble(2)); val y2 = Y(a.optDouble(3))
                        val ex = x1 + (x2 - x1) * k; val ey = y1 + (y2 - y1) * k
                        c.drawLine(x1, y1, ex, ey, p)
                        if (o.optString("k") == "arrow" && k >= 1f) {
                            val ang = Math.atan2((y2 - y1).toDouble(), (x2 - x1).toDouble()); val h = 14 * d
                            for (sg in doubleArrayOf(2.6, -2.6)) c.drawLine(x2, y2, (x2 + h * Math.cos(ang + sg)).toFloat(), (y2 + h * Math.sin(ang + sg)).toFloat(), p)
                            o.optString("t").takeIf { it.isNotEmpty() }?.let { tx.textSize = 15f * d; c.drawText(it, (x1 + x2) / 2 + 6 * d, (y1 + y2) / 2 - 6 * d, tx) }
                        }
                    }
                    "rect" -> {
                        val a = o.optJSONArray("a") ?: continue
                        val r = RectF(X(a.optDouble(0)), Y(a.optDouble(1)), X(a.optDouble(2)), Y(a.optDouble(3)))
                        val path = Path().apply { addRect(r, Path.Direction.CW) }
                        drawPart(c, path, k)
                    }
                    "circle" -> {
                        val a = o.optJSONArray("c") ?: continue
                        c.drawArc(RectF(X(a.optDouble(0)) - (a.optDouble(2) * bw).toFloat(), Y(a.optDouble(1)) - (a.optDouble(2) * bw).toFloat(),
                            X(a.optDouble(0)) + (a.optDouble(2) * bw).toFloat(), Y(a.optDouble(1)) + (a.optDouble(2) * bw).toFloat()), -90f, 360f * k, false, p)
                    }
                    "plane" -> {
                        // A plane given somewhere to go flies there over the rest of the scene.
                        val to = o.optJSONArray("to")
                        var px = X(o.optDouble("x")); var py = Y(o.optDouble("y")); var rr = o.optDouble("r", 0.0).toFloat()
                        if (to != null && to.length() >= 2) {
                            val fly = ((el - i * per).toFloat() / maxOf(1500f, flyMs.toFloat())).coerceIn(0f, 1f)
                            val e2 = fly * fly * (3 - 2 * fly)
                            val tx2 = X(to.optDouble(0)); val ty2 = Y(to.optDouble(1))
                            if (!o.has("r")) rr = Math.toDegrees(Math.atan2((tx2 - px).toDouble(), -(ty2 - py).toDouble())).toFloat()
                            px += (tx2 - px) * e2; py += (ty2 - py) * e2
                            if (fly < 1f) live = true
                        }
                        drawPlane(c, px, py, rr, 26 * d * s, col, k)
                    }
                    "runway" -> {
                        c.save(); c.translate(X(o.optDouble("x")), Y(o.optDouble("y"))); c.rotate(o.optDouble("r").toFloat())
                        val L = 90 * d * s * k; val W = 12 * d * s
                        f.color = 0xFF4A4A4A.toInt(); c.drawRect(-W / 2, -L / 2, W / 2, L / 2, f)
                        p.color = 0xFFFFFFFF.toInt(); p.strokeWidth = 1.5f * d
                        var yy = -L / 2 + 6 * d
                        while (yy < L / 2 - 6 * d) { c.drawLine(0f, yy, 0f, yy + 6 * d, p); yy += 12 * d }
                        c.restore()
                        o.optString("t").takeIf { it.isNotEmpty() && k >= 1f }?.let { tx.textSize = 15f * d; c.drawText(it, X(o.optDouble("x")) + 14 * d * s, Y(o.optDouble("y")), tx) }
                    }
                    "cloud" -> {
                        val cx = X(o.optDouble("x")); val cy = Y(o.optDouble("y")); val r = 16 * d * s
                        f.color = (col and 0x00FFFFFF) or ((0xCC * k).toInt() shl 24)
                        c.drawCircle(cx - r, cy, r, f); c.drawCircle(cx, cy - r * 0.6f, r * 1.2f, f); c.drawCircle(cx + r, cy, r, f)
                    }
                    "mountain" -> {
                        val cx = X(o.optDouble("x")); val cy = Y(o.optDouble("y")); val r = 50 * d * s
                        drawPart(c, Path().apply { moveTo(cx - r, cy); lineTo(cx, cy - r); lineTo(cx + r, cy) }, k)
                    }
                    "check" -> drawPart(c, Path().apply { val x = X(o.optDouble("x")); val y = Y(o.optDouble("y")); moveTo(x - 14 * d, y); lineTo(x - 4 * d, y + 10 * d); lineTo(x + 16 * d, y - 14 * d) }, k)
                    "cross" -> drawPart(c, Path().apply { val x = X(o.optDouble("x")); val y = Y(o.optDouble("y")); moveTo(x - 12 * d, y - 12 * d); lineTo(x + 12 * d, y + 12 * d); moveTo(x + 12 * d, y - 12 * d); lineTo(x - 12 * d, y + 12 * d) }, k)
                }
            }
            overlay(c, RectF(ox, oy, ox + bw, oy + bh), (el / (flyMs * 0.9f)).coerceIn(0f, 1f))
            if (live || vis != null) postInvalidateOnAnimation()
        }

        private fun drawPart(c: Canvas, path: Path, k: Float) {
            val pm = android.graphics.PathMeasure(path, false)
            val out = Path()
            do { pm.getSegment(0f, pm.length * k, out, true) } while (pm.nextContour())
            c.drawPath(out, p)
        }

        private fun drawPlane(c: Canvas, x: Float, y: Float, rot: Float, sz: Float, col: Int, k: Float) {
            val path = Path().apply {
                moveTo(0f, -sz); lineTo(sz * 0.18f, -sz * 0.2f); lineTo(sz, sz * 0.25f); lineTo(sz, sz * 0.45f); lineTo(sz * 0.18f, sz * 0.2f)
                lineTo(sz * 0.15f, sz * 0.7f); lineTo(sz * 0.45f, sz); lineTo(-sz * 0.45f, sz); lineTo(-sz * 0.15f, sz * 0.7f)
                lineTo(-sz * 0.18f, sz * 0.2f); lineTo(-sz, sz * 0.45f); lineTo(-sz, sz * 0.25f); lineTo(-sz * 0.18f, -sz * 0.2f); close()
            }
            c.save(); c.translate(x, y); c.rotate(rot); c.scale(0.4f + 0.6f * k, 0.4f + 0.6f * k)
            f.color = (col and 0x00FFFFFF) or ((0xFF * k).toInt() shl 24); c.drawPath(path, f)
            c.restore()
        }
    }
}
