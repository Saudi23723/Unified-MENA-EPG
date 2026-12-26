package com.saudi.privatevault

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.Locale

/**
 * The oral part of the checkride. The examiner asks aloud; the pilot answers aloud (or types); the answer is compared
 * with the complete one written in [OralBank], a second question leads to what was left out, and then it is all shown.
 * Without the internet the pilot ticks what they said themselves.
 */
class OralExamActivity : BaseActivity() {
    override val quickTools = false
    private fun dp(v: Int) = EfbUi.dp(this, v)
    private val hand = Handler(Looper.getMainLooper())

    /** What the page is doing: asking, listening, comparing, wanting more, or showing how it went. */
    private enum class Now { ASK, HEAR, THINK, MORE, RESULT, DONE }
    private var now = Now.ASK
    private var list: List<OralBank.Q> = emptyList(); private var at = 0; private var whole = false
    private var had = BooleanArray(0); private val wrong = ArrayList<String>(); private var verdict: Oral.Verdict? = null
    /** The second question, once it was put; and whether the pilot ticks the points because nobody could listen. */
    private var followed = ""; private var self = ""; private val pcts = ArrayList<Pair<OralBank.Q, Int>>()
    private var turn = 0
    private val q get() = list[at]

    private var tts: TextToSpeech? = null; private var ready = false; private var waiting: String? = null
    private var rec: MediaRecorder? = null; private var since = 0L; private val sound by lazy { File(cacheDir, "oral.m4a") }

    private lateinit var body: LinearLayout; private lateinit var foot: LinearLayout; private lateinit var countV: TextView; private lateinit var groupV: TextView; private lateinit var scroll: ScrollView; private lateinit var bars: Bars
    private var inExam = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val acs = intent.getStringExtra(EXTRA_ACS)
        if (acs != null) OralBank.ALL.filter { it.acs == acs }.takeIf { it.isNotEmpty() }?.let { begin(Oral.order(this, it), false); return }
        menu()
    }

    override fun onUnlockedResume() { if (!inExam && drawn) menu(); drawn = true }
    private var drawn = false

    // ---------------------------------------------------------------- choosing

    private fun menu() {
        inExam = false
        val col = EfbUi.screen(this, "Oral exam"); col.layoutDirection = View.LAYOUT_DIRECTION_LTR
        val side = if (resources.configuration.screenWidthDp >= 840) dp(32) else dp(14); col.setPadding(side, dp(8), side, dp(40))
        val all = OralBank.ALL; val good = Oral.good(this, all); val missed = Oral.missed(this)
        val hero = PrepUi.line(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF10203A.toInt(), 0xFF24407A.toInt(), 0xFF3B62C9.toInt())).apply { cornerRadius = dp(22).toFloat() }; setPadding(dp(22), dp(20), dp(22), dp(20)) }
        hero.addView(PrepUi.rows(this).apply {
            addView(EfbUi.text(this@OralExamActivity, "The examiner asks, you answer aloud", 22f, 0xFFFFFFFF.toInt()).apply { typeface = EfbUi.MEDIUM })
            addView(EfbUi.text(this@OralExamActivity, "Then you see what you said, what you left out, and where it is written.", 14.5f, 0xDDFFFFFF.toInt()).apply { setPadding(0, dp(6), 0, dp(16)); setLineSpacing(0f, 1.15f) })
            addView(PrepUi.button(this@OralExamActivity, "Start the oral  ·  ${OralBank.GROUPS.size} questions", 0xFF2D8CFF.toInt()) { begin(Oral.full(this@OralExamActivity), true) }.apply { contentDescription = "Start the oral" }, LinearLayout.LayoutParams(-2, -2))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(PrepUi.rows(this).apply { gravity = Gravity.CENTER_HORIZONTAL
            addView(PrepUi.Ring(this@OralExamActivity, PrepBank.percent(good, all.size), "$good", 0xFF7FD0FF.toInt(), 0xFFFFFFFF.toInt(), 0x33FFFFFF), LinearLayout.LayoutParams(dp(96), dp(96)))
            addView(EfbUi.text(this@OralExamActivity, "of ${all.size} answered\nwell", 12.5f, 0xDDFFFFFF.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(18) })
        col.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val g0 = PrepUi.group(this); var rows = 0
        fun line(v: View) { if (rows++ > 0) PrepUi.rule(this, g0, 70); g0.addView(v) }
        if (!Gemini.hasKey(this)) line(PrepUi.row(this, "🔑", 0xFFFF9F0A.toInt(), "Let the examiner hear you", "Add your free Gemini key. Without it you check your answers yourself.") { AiKey.ask(this) })
        if (missed.isNotEmpty()) line(PrepUi.row(this, "🔁", 0xFFFF453A.toInt(), "Ask me again what I missed", PrepUi.s(missed.size, "question")) { begin(Oral.order(this, missed).take(20), false) })
        Oral.last(this)?.let { o -> line(PrepUi.row(this, "📋", 0xFF34C759.toInt(), "Last full oral: ${o.optInt("right")} of ${o.optInt("asked")} answered well", PrepUi.date(o.optLong("at")), "") {}.apply { isClickable = false }) }
        if (rows > 0) col.addView(g0, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        col.addView(EfbUi.text(this, "By subject", 20f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; setPadding(dp(4), dp(26), dp(4), dp(8)) })
        val g = PrepUi.group(this)
        for ((i, x) in OralBank.GROUPS.withIndex()) { if (i > 0) PrepUi.rule(this, g, 70)
            val l = all.filter { it.group == x.first }; val n = Oral.good(this, l); val asked = l.count { Oral.mark(this, it) != null }
            g.addView(PrepUi.row(this, x.second, 0xFF3B62C9.toInt(), x.first, if (asked == 0) PrepUi.s(l.size, "question") else "$n of ${l.size} answered well", if (n == l.size) "✓" else "›", if (n == l.size) EfbUi.GOOD else EfbUi.DIM) { begin(Oral.order(this, l), false) }) }
        col.addView(g)
        col.addView(EfbUi.text(this, "The questions and their complete answers come with the app, each with the rule or handbook it is from. Your recording goes to Gemini with your own key to be compared, and the app does not keep it.", 13f, EfbUi.DIM).apply { setPadding(dp(4), dp(16), dp(4), 0); setLineSpacing(0f, 1.15f) })
    }

    // ---------------------------------------------------------------- the exam

    private fun begin(l: List<OralBank.Q>, full: Boolean) {
        if (l.isEmpty()) return
        inExam = true; list = l; whole = full; at = 0; pcts.clear()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        window.statusBarColor = EfbUi.BG; window.navigationBarColor = EfbUi.BG
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply { isAppearanceLightStatusBars = EfbUi.light; isAppearanceLightNavigationBars = EfbUi.light }
        val root = PrepUi.rows(this).apply { setBackgroundColor(EfbUi.BG); layoutDirection = View.LAYOUT_DIRECTION_LTR }
        val bar = PrepUi.line(this).apply { setPadding(dp(14), dp(10), dp(14), dp(10)) }
        bar.addView(TextView(this).apply { text = "✕"; textSize = 16f; gravity = Gravity.CENTER; setTextColor(EfbUi.TEXT); contentDescription = "Close"; background = oval(EfbUi.BAND); setOnClickListener { leave() } }, LinearLayout.LayoutParams(dp(44), dp(44)))
        groupV = EfbUi.text(this, "", 17f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; maxLines = 1 }; countV = EfbUi.text(this, "", 13f, EfbUi.DIM)
        bar.addView(PrepUi.rows(this).apply { addView(groupV); addView(countV) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        root.addView(bar)
        body = PrepUi.rows(this).apply { setPadding(dp(20), dp(10), dp(20), dp(24)) }
        // Not wider than reads well.
        val room = minOf(resources.displayMetrics.widthPixels, dp(860))
        scroll = ScrollView(this).apply { isFillViewport = true; addView(FrameLayout(this@OralExamActivity).apply { addView(body, FrameLayout.LayoutParams(room, -2, Gravity.CENTER)) }) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        foot = PrepUi.rows(this).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(16), dp(10), dp(16), dp(18)) }; root.addView(foot)
        setContentView(root)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, ins -> val b = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.ime()); v.setPadding(b.left, b.top, b.right, b.bottom); ins }
        androidx.core.view.ViewCompat.requestApplyInsets(root)
        voice(); put()
    }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); if (!inExam) { menu(); return }
        body.layoutParams = body.layoutParams.apply { width = minOf(resources.displayMetrics.widthPixels, dp(860)) }; if (now != Now.HEAR) show() }
    private fun oval(c: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }

    /** The next question, put from the start. */
    private fun put() {
        turn++; had = BooleanArray(q.has.size); wrong.clear(); verdict = null; followed = ""; self = ""; now = Now.ASK
        show(); say(q.ask)
    }

    private fun show() {
        groupV.text = if (now == Now.DONE) "How it went" else q.group; countV.text = if (now == Now.DONE) PrepUi.s(list.size, "question") else "Question ${at + 1} of ${list.size}"
        body.removeAllViews(); foot.removeAllViews(); scroll.scrollTo(0, 0)
        when (now) {
            Now.DONE -> { report(); return }
            Now.RESULT -> { result(); return }
            else -> {}
        }
        if (now == Now.MORE || followed.isNotEmpty()) {
            body.addView(EfbUi.text(this, q.ask, 16f, EfbUi.DIM).apply { setLineSpacing(0f, 1.15f) })
            verdict?.say?.takeIf { it.isNotEmpty() }?.let { body.addView(EfbUi.text(this, it, 17f, EfbUi.TEXT).apply { setPadding(0, dp(18), 0, 0); setLineSpacing(0f, 1.15f) }) }
            body.addView(big(followed)); body.addView(EfbUi.text(this, "${had.count { it }} of ${had.size} points said so far", 14f, EfbUi.DIM).apply { setPadding(0, dp(14), 0, 0) })
        } else body.addView(big(q.ask))
        if (self.isNotEmpty() && now == Now.ASK) body.addView(EfbUi.text(this, self, 14.5f, EfbUi.WARN).apply { setPadding(0, dp(16), 0, 0) })
        when (now) {
            Now.THINK -> { foot.addView(EfbUi.text(this, "The examiner is thinking about your answer…", 15f, EfbUi.DIM).apply { gravity = Gravity.CENTER; setPadding(0, dp(30), 0, dp(40)) }) }
            Now.HEAR -> {
                bars = Bars(this); foot.addView(bars, LinearLayout.LayoutParams(dp(260), dp(54)).apply { bottomMargin = dp(12) })
                foot.addView(mic(true)); foot.addView(EfbUi.text(this, "Tap when you have finished", 14f, EfbUi.DIM).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
            }
            else -> {
                val r = PrepUi.line(this).apply { gravity = Gravity.CENTER }
                r.addView(small(R.drawable.ic_oral_voice, "Say it again") { say(if (followed.isNotEmpty()) followed else q.ask) })
                r.addView(mic(false), LinearLayout.LayoutParams(dp(92), dp(92)).apply { marginStart = dp(30); marginEnd = dp(30) })
                r.addView(small(R.drawable.ic_oral_keys, "Type the answer") { typing() }); foot.addView(r)
                foot.addView(EfbUi.text(this, "Tap and answer", 14f, EfbUi.DIM).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
                foot.addView(EfbUi.text(this, if (followed.isEmpty()) "Show me the answer" else "That is all I know", 15f, EfbUi.ACCENT).apply { typeface = EfbUi.MEDIUM; gravity = Gravity.CENTER; setPadding(dp(16), dp(12), dp(16), dp(4)); setOnClickListener { giveUp() } })
            }
        }
    }
    private fun big(t: String) = EfbUi.text(this, t, if (resources.configuration.screenWidthDp >= 600) 27f else 22f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; setLineSpacing(0f, 1.15f); setPadding(0, dp(12), 0, 0) }
    private fun small(icon: Int, what: String, go: () -> Unit) = ImageView(this).apply { setImageResource(icon); setColorFilter(EfbUi.TEXT); setPadding(dp(17), dp(17), dp(17), dp(17)); background = oval(EfbUi.BAND); contentDescription = what; layoutParams = LinearLayout.LayoutParams(dp(58), dp(58)); setOnClickListener { go() } }
    private fun mic(on: Boolean) = ImageView(this).apply { layoutParams = LinearLayout.LayoutParams(dp(92), dp(92)); contentDescription = if (on) "I have finished" else "Answer"
        if (on) { val s = GradientDrawable().apply { cornerRadius = dp(7).toFloat(); setColor(0xFFFFFFFF.toInt()); setSize(dp(30), dp(30)) }; setImageDrawable(s); scaleType = ImageView.ScaleType.CENTER; background = oval(EfbUi.BAD) }
        else { setImageResource(R.drawable.ic_oral_mic); setColorFilter(0xFFFFFFFF.toInt()); setPadding(dp(25), dp(25), dp(25), dp(25)); background = oval(EfbUi.ACCENT) }
        setOnClickListener { if (on) heard() else listen() } }

    // ---- answering

    private fun listen() {
        hush()
        if (!Gemini.hasKey(this)) { giveUp(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { VaultLock.keepUnlockedOnce = true; requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7); return }
        try {
            sound.delete()
            @Suppress("DEPRECATION") val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder(); rec = r
            r.setAudioSource(MediaRecorder.AudioSource.MIC); r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1); r.setAudioSamplingRate(16000); r.setAudioEncodingBitRate(48000); r.setOutputFile(sound.path); r.prepare(); r.start()
        } catch (e: Exception) { drop(); tell("The microphone cannot be used now. You can type the answer."); return }
        since = SystemClock.elapsedRealtime(); now = Now.HEAR; show(); watch(++turn)
    }
    /** Follows the voice on the screen; an answer longer than three minutes ends by itself. */
    private fun watch(t: Int) {
        val r = rec ?: return; if (t != turn || now != Now.HEAR) return
        bars.add(try { r.maxAmplitude } catch (e: Exception) { 0 }, (SystemClock.elapsedRealtime() - since) / 1000)
        if (SystemClock.elapsedRealtime() - since > 180_000) heard() else hand.postDelayed({ watch(t) }, 70)
    }
    private fun drop(): Boolean { val r = rec ?: return false; rec = null; return try { r.stop(); true } catch (e: Exception) { false } finally { r.release() } }
    private fun heard() {
        val long = SystemClock.elapsedRealtime() - since; val ok = drop(); turn++
        val b = if (ok && long > 700) try { sound.readBytes() } catch (e: Exception) { null } else null; sound.delete()
        if (b == null || b.isEmpty()) { now = if (followed.isEmpty()) Now.ASK else Now.MORE; show(); tell("That was too short to hear. Tap, answer, then tap again."); return }
        judge(b, "")
    }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(code, permissions, grants)
        if (code != 7 || !inExam) return
        if (grants.firstOrNull() == PackageManager.PERMISSION_GRANTED) listen() else tell("Without the microphone you can type the answer.")
    }

    private fun typing() {
        hush(); if (!Gemini.hasKey(this)) { giveUp(); return }
        val e = EditText(this).apply { textSize = 17f; setTextColor(EfbUi.TEXT); setHintTextColor(EfbUi.DIM); hint = "Your answer"; minLines = 3; gravity = Gravity.TOP; background = EfbUi.cardBg(this@OralExamActivity, EfbUi.CARD, 14); setPadding(dp(16), dp(14), dp(16), dp(14)); contentDescription = "Your answer" }
        foot.removeAllViews(); val w = minOf(resources.displayMetrics.widthPixels - dp(32), dp(820))
        foot.addView(e, LinearLayout.LayoutParams(w, -2))
        foot.addView(PrepUi.line(this).apply { addView(PrepUi.button(this@OralExamActivity, "Back", EfbUi.ACCENT, false) { keys(e, false); show() }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(PrepUi.button(this@OralExamActivity, "That is my answer") { val t = e.text.toString().trim(); if (t.isNotEmpty()) { keys(e, false); judge(null, t) } }, LinearLayout.LayoutParams(0, -2, 2f).apply { marginStart = dp(10) }) }, LinearLayout.LayoutParams(w, -2).apply { topMargin = dp(10) })
        e.requestFocus(); keys(e, true)
    }
    private fun keys(v: View, on: Boolean) { val m = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager; if (on) v.postDelayed({ m.showSoftInput(v, 0) }, 150) else m.hideSoftInputFromWindow(v.windowToken, 0) }
    private fun tell(t: String) = android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_LONG).show()

    private fun judge(b: ByteArray?, typed: String) {
        val t = ++turn; now = Now.THINK; show(); val ask = q; val was = had.copyOf(); val second = followed
        Thread {
            var why = ""; val v = try { Oral.judge(applicationContext, ask, was, b, typed, second) } catch (e: Oral.No) { why = e.message.orEmpty(); null } catch (e: Exception) { why = "The answer could not be compared."; null }
            hand.post { if (t == turn && !isDestroyed) compared(v, why) }
        }.start()
    }

    private fun compared(v: Oral.Verdict?, why: String) {
        if (v == null) { self = "$why Tick what you said yourself."; now = Now.RESULT; show(); return }
        if (v.heard.isEmpty()) { now = if (followed.isEmpty()) Now.ASK else Now.MORE; show(); tell("I did not hear an answer. Try once more, closer to the microphone."); return }
        verdict = v; for (i in had.indices) had[i] = had[i] || v.got[i]; wrong += v.wrong
        // One more chance for what was left out, as an examiner gives it.
        if (followed.isEmpty() && !had.all { it } && v.follow.isNotEmpty()) { followed = v.follow; now = Now.MORE; show(); say(listOf(v.say, v.follow).filter { it.isNotEmpty() }.joinToString(" ")) }
        else { finish1(); say(v.say) }
    }
    private fun giveUp() { hush(); turn++
        if (verdict == null) self = if (Gemini.hasKey(this)) "Tick what you knew." else "Say your answer aloud, then tick what you said."
        if (self.isEmpty()) finish1() else { now = Now.RESULT; show() } }
    private fun finish1() { note(Oral.pct(had.count { it }, had.size, wrong.size)); now = Now.RESULT; show() }
    private fun note(p: Int) { Oral.keep(this, q, p); pcts.removeAll { it.first === q }; pcts += q to p }

    // ---- how it went

    private fun result() {
        val p = Oral.pct(had.count { it }, had.size, wrong.size); val own = self.isNotEmpty()
        body.addView(EfbUi.text(this, q.ask, 17f, EfbUi.DIM).apply { setLineSpacing(0f, 1.15f) })
        if (own) body.addView(EfbUi.text(this, self, 17f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; setPadding(0, dp(16), 0, 0) })
        else body.addView(PrepUi.line(this).apply { setPadding(0, dp(16), 0, 0)
            val (t, c) = if (p >= Oral.PASS) "Satisfactory" to EfbUi.GOOD else if (p >= 50) "Almost there" to EfbUi.WARN else "Not yet" to EfbUi.BAD
            addView(EfbUi.text(this@OralExamActivity, t, 24f, c).apply { typeface = EfbUi.MEDIUM }); addView(EfbUi.text(this@OralExamActivity, "${had.count { it }} of ${had.size} points", 15f, EfbUi.DIM).apply { setPadding(dp(14), dp(4), 0, 0) }) })
        // A complete answer, point by point: said or left out.
        val g = PrepUi.group(this)
        for ((i, h) in q.has.withIndex()) { if (i > 0) PrepUi.rule(this, g, 52); val r = PrepUi.line(this).apply { gravity = Gravity.TOP; setPadding(dp(16), dp(13), dp(16), dp(13)) }
            val m = EfbUi.text(this, "", 17f, EfbUi.DIM).apply { typeface = EfbUi.MEDIUM }; val x = EfbUi.text(this, h, 16f, EfbUi.TEXT).apply { setLineSpacing(0f, 1.12f) }
            fun look() { m.text = if (had[i]) "✓" else if (own) "○" else "✕"; m.setTextColor(if (had[i]) EfbUi.GOOD else if (own) EfbUi.DIM else EfbUi.BAD) }; look()
            r.addView(m, LinearLayout.LayoutParams(dp(36), -2)); r.addView(x, LinearLayout.LayoutParams(0, -2, 1f)); r.contentDescription = h + if (had[i]) ": said" else ": left out"
            if (own) r.setOnClickListener { had[i] = !had[i]; look() }
            g.addView(r) }
        body.addView(g, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        fun part(name: String, text: String, c: Int) { body.addView(EfbUi.text(this, name, 13f, c).apply { typeface = EfbUi.MEDIUM; setPadding(dp(4), dp(18), dp(4), dp(4)) }); body.addView(EfbUi.text(this, if (text.any { it in '\u0600'..'\u06FF' }) Bidi.text(text) else text, 16f, EfbUi.TEXT).apply { setPadding(dp(4), 0, dp(4), 0); setLineSpacing(0f, 1.18f); textDirection = View.TEXT_DIRECTION_FIRST_STRONG; textAlignment = View.TEXT_ALIGNMENT_TEXT_START }) }
        if (!own) { for (w in wrong) part("Not right", w, EfbUi.BAD)
            verdict?.let { v -> if (v.note.isNotEmpty()) part("Remember", v.note, EfbUi.ACCENT); if (v.heard.isNotEmpty()) part(if (followed.isEmpty()) "What I heard" else "What I heard last", v.heard, EfbUi.DIM) } }
        part("Where it is written", q.ref, EfbUi.DIM)
        val w = minOf(resources.displayMetrics.widthPixels - dp(32), dp(820))
        foot.addView(PrepUi.line(this).apply {
            addView(PrepUi.button(this@OralExamActivity, "Answer again", EfbUi.ACCENT, false) { hush(); put() }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(PrepUi.button(this@OralExamActivity, if (at + 1 < list.size) "Next question" else "How it went") { next() }, LinearLayout.LayoutParams(0, -2, 1.6f).apply { marginStart = dp(10) }) }, LinearLayout.LayoutParams(w, -2))
    }
    private fun next() {
        hush(); if (self.isNotEmpty()) note(Oral.pct(had.count { it }, had.size, 0))
        if (at + 1 < list.size) { at++; put() } else { if (whole) Oral.keepExam(this, pcts.size, pcts.count { it.second >= Oral.PASS }); turn++; now = Now.DONE; show() }
    }
    private fun report() {
        val good = pcts.count { it.second >= Oral.PASS }
        body.addView(EfbUi.text(this, if (good == pcts.size) "All of it answered well" else "$good of ${pcts.size} answered well", 27f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM })
        val weak = pcts.filter { it.second < Oral.PASS }.sortedBy { it.second }
        if (weak.isNotEmpty()) {
            body.addView(EfbUi.text(this, "Go over these again. They come first the next time.", 15.5f, EfbUi.DIM).apply { setPadding(0, dp(8), 0, dp(12)) }); val g = PrepUi.group(this)
            for ((i, x) in weak.withIndex()) { if (i > 0) PrepUi.rule(this, g, 16)
                g.addView(PrepUi.rows(this).apply { setPadding(dp(16), dp(13), dp(16), dp(13)); addView(EfbUi.text(this@OralExamActivity, x.first.ask, 16f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; setLineSpacing(0f, 1.12f) }); addView(EfbUi.text(this@OralExamActivity, "${x.first.group}  ·  ${x.first.ref}", 13.5f, EfbUi.DIM).apply { setPadding(0, dp(5), 0, 0) }) }) }
            body.addView(g)
        }
        val w = minOf(resources.displayMetrics.widthPixels - dp(32), dp(820))
        foot.addView(PrepUi.line(this).apply { if (weak.isNotEmpty()) addView(PrepUi.button(this@OralExamActivity, "Ask me these again", EfbUi.ACCENT, false) { begin(weak.map { it.first }, false) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
            addView(PrepUi.button(this@OralExamActivity, "Done") { leave() }, LinearLayout.LayoutParams(0, -2, 1f)) }, LinearLayout.LayoutParams(w, -2))
    }
    private fun leave() { hush(); drop(); turn++; window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (intent.hasExtra(EXTRA_ACS)) finish() else menu() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() { if (inExam) leave() else @Suppress("DEPRECATION") super.onBackPressed() }

    // ---------------------------------------------------------------- the voice

    private fun voice() {
        if (tts != null) return
        tts = TextToSpeech(applicationContext) { st -> hand.post {
            val t = tts ?: return@post
            if (st != TextToSpeech.SUCCESS || isDestroyed) return@post
            val ok = t.setLanguage(Locale.US); if (ok == TextToSpeech.LANG_MISSING_DATA || ok == TextToSpeech.LANG_NOT_SUPPORTED) return@post
            try { t.voices?.filter { v -> v.locale.language == "en" && !v.isNetworkConnectionRequired && !v.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
                ?.sortedWith(compareByDescending<android.speech.tts.Voice> { it.locale.country == "US" }.thenByDescending { it.quality })?.firstOrNull()?.let { t.voice = it } } catch (e: Exception) { }
            t.setSpeechRate(0.95f)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() { override fun onStart(id: String?) {}; override fun onDone(id: String?) {}; @Deprecated("Deprecated in Java") override fun onError(id: String?) {} })
            ready = true; waiting?.let { w -> waiting = null; say(w) }
        } }
    }
    private fun say(t: String) { if (t.isBlank()) return; if (!ready) { waiting = t; return }; tts?.speak(t.replace("METAR", "meetar").replace("PAPI", "pappy").replace("SIGMET", "sigmet"), TextToSpeech.QUEUE_FLUSH, null, "oral") }
    /** Nobody speaks while the pilot does. */
    private fun hush() { waiting = null; tts?.stop() }

    /** The loudness of the voice as it comes, and for how long it has been. */
    private class Bars(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }; private val l = ArrayDeque<Float>(); private var s = 0L
        fun add(a: Int, sec: Long) { l.addLast((kotlin.math.sqrt(a / 12000f)).coerceIn(0.05f, 1f)); if (l.size > 40) l.removeFirst(); s = sec; contentDescription = "Listening, ${PrepUi.clock(sec.toInt())}"; invalidate() }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density; val step = width / 40f; p.strokeWidth = 3.4f * d; p.color = EfbUi.BAD; val h = height * 0.62f
            for ((i, v) in l.withIndex()) { val x = width - (l.size - i - 0.5f) * step; c.drawLine(x, h / 2 - v * h / 2.4f, x, h / 2 + v * h / 2.4f, p) }
            p.color = EfbUi.DIM; p.textSize = 13 * d; p.textAlign = Paint.Align.CENTER; c.drawText(PrepUi.clock(s.toInt()), width / 2f, height - 2 * d, p)
        }
    }

    override fun onPause() { super.onPause(); hush(); if (rec != null) { drop(); sound.delete(); turn++; now = if (followed.isEmpty()) Now.ASK else Now.MORE; show() } }
    override fun onDestroy() { hand.removeCallbacksAndMessages(null); drop(); tts?.stop(); tts?.shutdown(); tts = null; super.onDestroy() }

    companion object {
        private const val EXTRA_ACS = "acs"
        /** [acs]: only the questions of that task. */
        fun open(ctx: Context, acs: String? = null) = ctx.startActivity(Intent(ctx, OralExamActivity::class.java).apply { if (acs != null) putExtra(EXTRA_ACS, acs) })
    }
}
