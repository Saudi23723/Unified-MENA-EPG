package com.saudi.privatevault

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * Chair flying: a maneuver's steps read aloud one at a time, with time after each to move the hands and feet and say
 * the numbers, as if in the airplane. The steps, speeds and limits are the ones on the maneuver's own page.
 */
class ChairFlyActivity : BaseActivity() {
    override val quickTools = false
    private fun dp(v: Int) = EfbUi.dp(this, v)
    private class Say(val head: String, val text: String, val move: Boolean)
    private class Flight(val id: String, val title: String, val book: Int, val says: List<Say>, val man: Maneuvers.M?)

    private var tts: TextToSpeech? = null
    private var heard = false
    private val hand = Handler(Looper.getMainLooper())
    private val prefs get() = VaultLock.prefs(this)
    private var wait: Int get() = prefs.getInt("chair_wait", 6); set(v) { prefs.edit().putInt("chair_wait", v).apply() }
    private var speed: Float get() = prefs.getFloat("chair_speed", 0.95f); set(v) { prefs.edit().putFloat("chair_speed", v).apply() }
    private var at = 0
    private var playing = false
    /** Told apart by its number, so that a line spoken before a skip does not move the next one on. */
    private var turn = 0
    private lateinit var flight: Flight
    private lateinit var headV: TextView; private lateinit var textV: TextView; private lateinit var countV: TextView; private lateinit var play: TextView
    private lateinit var ring: Wait; private var film: ManeuverAnimationView? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val id = intent.getStringExtra(EXTRA_ID)
        val f = id?.let { of(it) }
        if (f == null) list() else { flight = f; at = (b?.getInt("at") ?: 0).coerceIn(0, f.says.size - 1); cockpit() }
    }

    private fun of(id: String): Flight? {
        Maneuvers.byId(id)?.let { m ->
            val says = listOf(Say("Get ready", "${m.title}. ${m.objective}", false), Say("The numbers", m.numbers.joinToString(". ") { "${it.first}: ${it.second}" } + ".", true)) +
                m.steps.mapIndexed { i, s -> Say("Step ${i + 1} of ${m.steps.size}", s, true) } +
                Say("Hold it to", m.standards.joinToString(". ") { "${it.first}: ${it.second}" } + ".", false) + Say("Remember", m.tip, false)
            return Flight(id, m.title, ManeuverBook.FOR[id] ?: 0, says, m)
        }
        // The book's other maneuvers: their numbered steps.
        val no = id.removePrefix("b").toIntOrNull() ?: return null
        val o = JeppBookActivity.maneuvers(this).firstOrNull { it.second.getInt("no") == no }?.second ?: return null
        val bl = o.getJSONArray("blocks"); val steps = (0 until bl.length()).map { bl.getJSONObject(it) }.filter { it.optString("t") == "s" }.map { it.optString("x") }
        if (steps.isEmpty()) return null
        return Flight(id, o.getString("title"), no, listOf(Say("Get ready", o.getString("title") + ".", false)) + steps.mapIndexed { i, s -> Say("Step ${i + 1} of ${steps.size}", s, true) }, null)
    }

    // ---------------------------------------------------------------- choosing

    private fun list() {
        val col = EfbUi.screen(this, "Chair flying"); col.layoutDirection = View.LAYOUT_DIRECTION_LTR
        val side = if (resources.configuration.screenWidthDp >= 840) dp(32) else dp(14); col.setPadding(side, dp(8), side, dp(40))
        col.addView(EfbUi.text(this, "Sit as you do in the airplane, hands on an imagined yoke and throttle. Each step is read aloud; make the movement and say the numbers before the next one.", 14.5f, EfbUi.DIM).apply { setPadding(dp(4), dp(10), dp(4), 0) })
        fun group(name: String, l: List<Triple<String, String, String>>) {
            if (l.isEmpty()) return
            col.addView(EfbUi.text(this, name, 20f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; setPadding(dp(4), dp(26), dp(4), dp(8)) })
            val g = PrepUi.group(this)
            for ((i, x) in l.withIndex()) { if (i > 0) PrepUi.rule(this, g, 70)
                val n = PrepStore.chair(this, x.first)?.optInt("n") ?: 0
                g.addView(PrepUi.row(this, "🎧", 0xFF5E5CE6.toInt(), x.second, x.third, if (n > 0) "$n×" else "›", EfbUi.GOOD) { open(this, x.first) }) }
            col.addView(g)
        }
        for (gr in Maneuvers.GROUPS) group(gr, Maneuvers.ALL.filter { it.group == gr }.map { Triple(it.id, it.title, it.line) })
        val mine = ManeuverBook.FOR.values.toSet()
        group("More from the maneuver book", ManeuverBook.ENTRIES.filter { it.no !in mine }.mapNotNull { e -> of("b${e.no}")?.let { Triple("b${e.no}", e.title, e.chapter) } })
    }

    override fun onUnlockedResume() { if (intent.getStringExtra(EXTRA_ID) == null && listed) list(); listed = true }
    private var listed = false

    // ---------------------------------------------------------------- flying

    private fun cockpit() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        window.statusBarColor = EfbUi.BG; window.navigationBarColor = EfbUi.BG
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply { isAppearanceLightStatusBars = EfbUi.light; isAppearanceLightNavigationBars = EfbUi.light }
        val root = PrepUi.rows(this).apply { setBackgroundColor(EfbUi.BG); layoutDirection = View.LAYOUT_DIRECTION_LTR }
        val bar = PrepUi.line(this).apply { setPadding(dp(14), dp(10), dp(14), dp(10)) }
        bar.addView(round("✕", 44, EfbUi.BAND, EfbUi.TEXT, "Close") { finish() })
        bar.addView(PrepUi.rows(this).apply { addView(EfbUi.text(this@ChairFlyActivity, flight.title, 17f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            countV = EfbUi.text(this@ChairFlyActivity, "", 13f, EfbUi.DIM); addView(countV) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        root.addView(bar)
        val wide = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE && resources.configuration.screenWidthDp >= 700
        val mid = LinearLayout(this).apply { orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), 0) }
        flight.man?.let { m ->
            val fr = FrameLayout(this).apply { background = EfbUi.cardBg(this@ChairFlyActivity, 0xFF0E1712.toInt(), 18); clipToOutline = true }
            film = ManeuverAnimationView(this).apply { anim = m.anim(); speed = 0.5f; playing = false }.also { fr.addView(it, FrameLayout.LayoutParams(-1, -1)) }
            mid.addView(fr, if (wide) LinearLayout.LayoutParams(0, -1, 1f) else LinearLayout.LayoutParams(-1, 0, 0.72f))
        }
        val words = PrepUi.rows(this).apply { gravity = Gravity.CENTER_VERTICAL }
        headV = EfbUi.text(this, "", 16f, EfbUi.ACCENT).apply { typeface = EfbUi.MEDIUM }
        textV = EfbUi.text(this, "", 28f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; setLineSpacing(0f, 1.12f); setPadding(0, dp(10), 0, 0) }
        words.addView(headV); words.addView(textV)
        // Long words stay readable: the size gives way before the page does.
        textV.setAutoSizeTextTypeUniformWithConfiguration(16, if (resources.configuration.screenWidthDp >= 700) 34 else 27, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        (textV.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(-1, 0, 1f)).let { textV.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }; textV.gravity = Gravity.TOP
        words.setPadding(if (wide && flight.man != null) dp(26) else dp(4), dp(18), dp(4), dp(8))
        mid.addView(words, if (wide) LinearLayout.LayoutParams(0, -1, 1f) else LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(mid, LinearLayout.LayoutParams(-1, 0, 1f))

        val keys = PrepUi.line(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(12)) }
        keys.addView(round("⏮", 60, EfbUi.BAND, EfbUi.TEXT, "Step before") { to(at - 1) })
        val centre = FrameLayout(this); ring = Wait(this); centre.addView(ring, FrameLayout.LayoutParams(dp(104), dp(104), Gravity.CENTER))
        play = round("▶", 80, EfbUi.ACCENT, 0xFFFFFFFF.toInt(), "Play") { if (playing) pause() else if (at >= flight.says.size) to(0) else start() }.apply { textSize = 28f }
        centre.addView(play, FrameLayout.LayoutParams(dp(80), dp(80), Gravity.CENTER))
        keys.addView(centre, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(24); marginEnd = dp(24) })
        keys.addView(round("⏭", 60, EfbUi.BAND, EfbUi.TEXT, "Next step") { to(at + 1) })
        root.addView(keys)
        val opts = PrepUi.line(this).apply { gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), dp(16)) }
        val waits = listOf(3, 6, 10, 15); val wc = ArrayList<TextView>()
        opts.addView(EfbUi.text(this, "Time to move", 13.5f, EfbUi.DIM).apply { setPadding(0, 0, dp(10), 0) })
        for (w in waits) wc.add(PrepUi.chip(this, "$w s", wait == w) { wait = w; wc.forEachIndexed { i, c -> PrepUi.lit(c, waits[i] == w) } }.also { opts.addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) }) })
        val sc = PrepUi.chip(this, "", false) {}
        fun sl() { sc.text = if (speed < 0.9f) "Slow voice" else if (speed > 1.05f) "Fast voice" else "Normal voice" }; sl()
        sc.setOnClickListener { speed = if (speed < 0.9f) 0.95f else if (speed > 1.05f) 0.8f else 1.15f; tts?.setSpeechRate(speed); sl() }
        opts.addView(sc)
        root.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(opts) })
        setContentView(root)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, ins -> val b = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()); v.setPadding(b.left, b.top, b.right, b.bottom); ins }
        show()
        tts = TextToSpeech(applicationContext) { st -> hand.post {
            val t = tts ?: return@post
            if (st != TextToSpeech.SUCCESS || isDestroyed) return@post
            val ok = t.setLanguage(Locale.US)
            if (ok == TextToSpeech.LANG_MISSING_DATA || ok == TextToSpeech.LANG_NOT_SUPPORTED) { android.widget.Toast.makeText(this, "This device has no English voice installed. The steps still move on by themselves.", android.widget.Toast.LENGTH_LONG).show(); return@post }
            try { t.voices?.filter { v -> v.locale.language == "en" && !v.isNetworkConnectionRequired && !v.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
                ?.sortedWith(compareByDescending<android.speech.tts.Voice> { it.locale.country == "US" }.thenByDescending { it.quality })?.firstOrNull()?.let { t.voice = it } } catch (e: Exception) { }
            t.setSpeechRate(speed)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { hand.post { said(id) } }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { hand.post { said(id) } }
                override fun onError(id: String?, code: Int) { hand.post { said(id) } }
            })
            heard = true
        } }
    }

    private fun round(label: String, size: Int, ground: Int, ink: Int, what: String, go: () -> Unit) = TextView(this).apply {
        text = label; textSize = size / 3f; gravity = Gravity.CENTER; setTextColor(ink); contentDescription = what; background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ground) }
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)); setOnClickListener { go() } }

    private fun show() {
        val s = flight.says.getOrNull(at)
        countV.text = if (s == null) "Done" else "${at + 1} of ${flight.says.size}"
        headV.text = s?.head ?: "Well flown"
        textV.text = s?.text ?: "Chair flown ${PrepUi.s(PrepStore.chair(this, flight.id)?.optInt("n") ?: 0, "time")}. Again, or the next one."
        play.text = if (playing) "❚❚" else if (s == null) "↻" else "▶"; play.contentDescription = if (playing) "Pause" else "Play"
        ring.stop()
    }

    private fun start() { playing = true; film?.playing = true; say() }
    private fun pause() { playing = false; turn++; hand.removeCallbacksAndMessages(null); tts?.stop(); film?.playing = false; show() }
    private fun to(i: Int) { val go = playing || at >= flight.says.size; turn++; hand.removeCallbacksAndMessages(null); tts?.stop(); at = i.coerceIn(0, flight.says.size - 1); if (go) start() else show() }

    private fun say() {
        show()
        val s = flight.says.getOrNull(at) ?: return
        val me = ++turn; val words = ExplainAnim.speakable(s.text).replace("±", "plus or minus ").replace("≈", "about ").replace("≥", "at least ").replace("·", ",").replace("KIAS", "knots")
        val spokenAloud = heard && tts?.speak((if (s.move && s.head.startsWith("Step")) s.head.substringBefore(" of") + ". " else "") + words, TextToSpeech.QUEUE_FLUSH, null, "$me") == TextToSpeech.SUCCESS
        // Without a voice, as long as reading it takes; with one, a limit in case it never says it is done.
        val read = 1200L + words.length * 65L
        began = android.os.SystemClock.uptimeMillis(); reading = read; least = words.length * 25L
        hand.postDelayed({ spoken("$me") }, if (spokenAloud) read * 3 + 8000 else read)
    }

    /** The voice says it is done. One that failed, or finished sooner than anyone can speak, said nothing: then the step stays as long as reading it takes. */
    private var began = 0L; private var reading = 0L; private var least = 0L
    private fun said(id: String?) {
        if (id != "$turn" || !playing) return
        val took = android.os.SystemClock.uptimeMillis() - began
        if (took >= least) { spoken(id); return }
        hand.removeCallbacksAndMessages(null); hand.postDelayed({ spoken(id) }, (reading - took).coerceAtLeast(0))
    }

    private fun spoken(id: String?) {
        if (id != "$turn" || !playing) return
        hand.removeCallbacksAndMessages(null)
        val me = ++turn; val ms = if (flight.says[at].move) wait * 1000L else 900L
        if (flight.says[at].move) { ring.run(ms); headV.text = flight.says[at].head + "  ·  your move" }
        hand.postDelayed({ if (me == turn && playing) { at++
            if (at >= flight.says.size) { playing = false; film?.playing = false; PrepStore.flewChair(this, flight.id); show() } else say() } }, ms)
    }

    /** The time to move, running round the button. */
    private class Wait(ctx: Context) : View(ctx) {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND }
        private var from = 0L; private var len = 0L
        fun run(ms: Long) { from = android.os.SystemClock.uptimeMillis(); len = ms; invalidate() }
        fun stop() { len = 0; invalidate() }
        override fun onDraw(c: android.graphics.Canvas) {
            val w = 5 * resources.displayMetrics.density; p.strokeWidth = w; p.color = EfbUi.BAND
            c.drawArc(w, w, width - w, height - w, 0f, 360f, false, p)
            if (len <= 0) return
            val f = (android.os.SystemClock.uptimeMillis() - from).toFloat() / len
            p.color = EfbUi.GOOD; c.drawArc(w, w, width - w, height - w, -90f, 360f * f.coerceIn(0f, 1f), false, p)
            if (f < 1) postInvalidateOnAnimation()
        }
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("at", at) }
    override fun onPause() { super.onPause(); if (playing) pause() }
    override fun onDestroy() { hand.removeCallbacksAndMessages(null); tts?.stop(); tts?.shutdown(); tts = null; super.onDestroy() }

    companion object {
        private const val EXTRA_ID = "id"
        fun open(ctx: Context, id: String? = null) = ctx.startActivity(Intent(ctx, ChairFlyActivity::class.java).apply { if (id != null) putExtra(EXTRA_ID, id) })
    }
}
