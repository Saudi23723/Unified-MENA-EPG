package com.saudi1.tv

import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Movies / episodes: ◀ ▶ = 10 s (hold = faster and faster), ⏪ ⏩ = 1 min, hold OK = options;
 *  the place is remembered, and a series goes on to the next episode by itself. */
class PlayerActivity : BaseActivity() {
    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private lateinit var seekLabel: TextView
    private lateinit var topTitle: TextView
    private lateinit var topClock: TextView
    private lateinit var topSe: TextView
    private lateinit var topSub: TextView
    private lateinit var topChips: LinearLayout
    private var topBarV: View? = null
    private var barShown = false
    private var key = ""; private var title = ""; private var url = ""; private var poster = ""
    private val nextUrls = ArrayList<String>(); private val nextTitles = ArrayList<String>(); private val nextKeys = ArrayList<String>()
    private var pendingSeek: Long? = null
    private var seekJob: Job? = null
    private var seekAt = 0L             // when the box of ◀ ▶ last moved
    private var seekBar = false         // the bar is up only because of ◀ ▶: they keep moving the film until it goes
    private var nextBox: View? = null
    private var nextJob: Job? = null
    private val d by lazy { resources.displayMetrics.density }
    private val why by lazy { Why(this) }       // the reason, on the picture, when it does not start
    @Volatile private var began = false          // this film / episode has shown a picture
    private var startAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Pip.closeOther(this)
        url = intent.getStringExtra("url") ?: run { finish(); return }
        title = intent.getStringExtra("title") ?: ""; key = intent.getStringExtra("key") ?: url; poster = intent.getStringExtra("poster") ?: ""
        url2 = intent.getStringExtra("url2") ?: ""
        Api.byId[intent.getIntExtra("oldc", 0)]?.let { c -> old = OldCopy(c, intent.getLongExtra("olds", 0), intent.getLongExtra("olde", 0)) }
        intent.getStringArrayListExtra("nextUrls")?.let { nextUrls.addAll(it) }
        intent.getStringArrayListExtra("nextTitles")?.let { nextTitles.addAll(it) }
        intent.getStringArrayListExtra("nextKeys")?.let { nextKeys.addAll(it) }
        view = PlayerView(this)
        seekLabel = TextView(this).apply {
            textSize = 26f; setTypeface(typeface, android.graphics.Typeface.BOLD); setBackgroundResource(R.drawable.panel_bg)
            setPadding((26 * d).toInt(), (14 * d).toInt(), (26 * d).toInt(), (14 * d).toInt()); visibility = View.GONE
        }
        // the top of the bar (owner, 16 Dec 2026, "the full bar"): S4 · E8 in gold, the name, and the story while
        // paused on the left; the time now and the picture's details (1080P · 5.1) on the right
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP; alpha = 0f; topBarV = this
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xD9000000.toInt(), 0x00000000))
            setPadding((40 * d).toInt(), (22 * d).toInt(), (40 * d).toInt(), (56 * d).toInt())
        }
        val medium = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        topSe = TextView(this).apply { textSize = 15f; setTextColor(0xFFE9B949.toInt()); typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD); letterSpacing = 0.05f }
        topTitle = TextView(this).apply { textSize = 24f; setTextColor(0xFFFFFFFF.toInt()); typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; textDirection = View.TEXT_DIRECTION_FIRST_STRONG; textAlignment = View.TEXT_ALIGNMENT_VIEW_START }
        topSub = TextView(this).apply { textSize = 15f; setTextColor(0xD9FFFFFF.toInt()); maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END; visibility = View.GONE; setLineSpacing(0f, 1.15f); textDirection = View.TEXT_DIRECTION_FIRST_STRONG; textAlignment = View.TEXT_ALIGNMENT_VIEW_START }
        left.addView(topSe); left.addView(topTitle)
        left.addView(topSub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * d).toInt() })
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        topClock = TextView(this).apply { textSize = 22f; setTextColor(0xFFFFFFFF.toInt()); typeface = medium }
        topChips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        right.addView(topClock); right.addView(topChips, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (8 * d).toInt() })
        topBar.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (40 * d).toInt() })
        topBar.addView(right)
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt()); addView(view)
            addView(topBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
            addView(why.box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            addView(seekLabel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        })
        view.setControllerVisibilityListener(androidx.media3.ui.PlayerView.ControllerVisibilityListener { v ->
            // the bar's state as the app saw it (the player's own "fully visible" said no while it was up, so OK
            // showed the bar again instead of pausing: owner, 16 Dec 2026)
            barShown = v == View.VISIBLE
            if (v == View.VISIBLE) {
                topClock.text = hourF().format(java.util.Date())
                topSe.text = seOf(title); topSe.visibility = if (topSe.text.isEmpty()) View.GONE else View.VISIBLE
                topTitle.raw().text = nameOf(title)
                fillChips(); showPlot(); drawMarks(); tickLeft(); playIcon()
            } else { seekBar = false; if (rowMode) leaveRow(); if (scrubMode) leaveScrub() }
            topBar.animate().alpha(if (v == View.VISIBLE) 1f else 0f).setDuration(ms(180)).start()
        })
        // a series: its sound is listened to for the intro (IntroPrint); a film: the player as always
        player = if (sid != 0) Players.make(this, live = false, listen = object : androidx.media3.exoplayer.audio.TeeAudioProcessor.AudioBufferSink {
            private val main = android.os.Handler(android.os.Looper.getMainLooper())
            override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
                try {
                    val s = introPrint.flush(sampleRateHz, channelCount, encoding == C.ENCODING_PCM_16BIT)
                    main.post { try { introPrint.setBase(s, player.currentPosition) } catch (e: Throwable) {} }
                } catch (e: Throwable) {}
            }
            override fun handleBuffer(buffer: java.nio.ByteBuffer) { try { introPrint.feed(buffer) } catch (e: Throwable) {} }
        }, early = { !began }) else Players.make(this, live = false, early = { !began })
        view.player = player; SubLook.apply(view)
        view.setShowNextButton(nextUrls.isNotEmpty()); view.setShowPreviousButton(false)
        // the Pause bar shows Pause and the options arrow only; it appears and goes without sliding (the sliding moved
        // the time line down over the buttons, owner 1 Dec 2026)
        view.setShowRewindButton(true); view.setShowFastForwardButton(true); view.setControllerAnimationEnabled(false)
        // the remote: ◀ ▶ always move 10 s (faster when held), OK = pause / play — the bar shows by itself only then
        view.controllerAutoShow = false; view.useController = true; view.controllerShowTimeoutMs = 2000
        // the ⚙ on the player's bar opens this app's options (picture, audio, subtitles, speed...), not the small built-in menu
        view.findViewById<View>(androidx.media3.ui.R.id.exo_settings)?.setOnClickListener { options() }
        view.findViewById<View>(R.id.tm_prev)?.setOnClickListener { fromStart() }
        view.findViewById<View>(R.id.tm_next)?.apply { alpha = 1f; setOnClickListener { if (nextUrls.isNotEmpty()) playNext() else toastS(if (sid != 0) "This is the last episode for now" else "No next episode") } }
        setupBar()
        // the picture: TiviMate's display modes (owner, 15 Nov 2026), for this title or for all movies and shows
        applyMode()
        printBegin()
        val from = intent.getLongExtra("from", Resume.get(key))
        load(url, from)
        // a film / an episode left in the middle: Resume or Start over, before it plays (owner, 16 Dec 2026)
        // (not when OK was held on Home, nor with "Ask before resuming" off: it goes on at once)
        if (from > 60_000 && (key.startsWith("m") || key.startsWith("e")) && !intent.getBooleanExtra("noSave", false) && !intent.getBooleanExtra("now", false) && App.raw.getBoolean("askgo", true)) resumeAsk(from)
        loadInfo()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // the connection dropped (provider or internet): carry on from the same second by itself, up to 6 times,
                // instead of stopping the film (owner, 21 Nov 2026)
                val net = error.errorCode in 2000..2999
                // "From the start": the provider gives its copy as TS or as HLS
                val off = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                if (!began && !off && url2.isNotEmpty() && url != url2) { url = url2; old?.list = url.endsWith(".m3u8"); load(url, startAt); return }
                val cur = player.currentMediaItem?.localConfiguration?.uri?.toString() ?: ""
                if (origUrl.isNotEmpty() && cur != origUrl && reconnects == 0) {
                    val at = player.currentPosition; reconnects++
                    android.util.Log.w("SAUDI", "vod: provider link failed (${error.errorCodeName}), the relay's link again")
                    player.setMediaItem(MediaItem.fromUri(origUrl)); player.prepare(); if (at > 0) player.seekTo(at); player.playWhenReady = true
                    return
                }
                // the provider said no before the first picture: asked six times more it says the same
                val no = !began && generateSequence(error as Throwable?) { it.cause }.filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().any { it.responseCode in 400..599 }
                if (net && reconnects < 6 && !no) {
                    reconnects++
                    val at = player.currentPosition
                    android.util.Log.w("SAUDI", "vod reconnect $reconnects at ${at / 1000}s: ${error.errorCodeName}")
                    val o = old?.takeIf { began && !player.isCurrentMediaItemSeekable }     // a copy that cannot jump would begin again: from this minute on
                    lifecycleScope.launch { delay(1500L * reconnects); if (!isFinishing) { if (o != null) piece(o.from + at / 1000) else { player.prepare(); if (at > 0) player.seekTo(at); player.playWhenReady = true } } }
                    return
                }
                if (!url.startsWith("http")) { Toasts.makeText(this@PlayerActivity, "Could not play this (${error.errorCodeName})", android.widget.Toast.LENGTH_LONG).show(); return }
                // the reason on the picture, and again by itself after a while (owner, 29 Dec 2026)
                val at = player.currentPosition.takeIf { it > 0 } ?: startAt
                why.start(error, live = false, own = false) { old?.let { piece(it.from, at) } ?: load(url, at) }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playIcon(); view.post { playIcon() }
                view.controllerShowTimeoutMs = barTimeout()
                if (barShown) view.showController()   // the count starts again with the new time
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) { reconnects = 0; began = true; why.clear(); player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.DEFAULT) }
                sessionState(); playIcon()
                if (barShown) showPlot()
            }
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) { applyMode() }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) { save(); if (nextUrls.isNotEmpty()) nextCard(true) else if (!goesOn()) finish() }
            }
        })
        lifecycleScope.launch { while (isActive) { tellNow(); delay(15_000); save() } }
        lifecycleScope.launch { while (isActive) { delay(500); skipTick(); if (barShown || topBar.alpha > 0f) tickLeft(); hideIfIdle(); seekIdle() } }
    }

    private var reconnects = 0

    /** the small white boxes over the line on the right: 1080P · 25 FPS · AAC 2.0 (as TiviMate shows them) */
    private fun fillChips() {
        val box = topChips
        box.removeAllViews()
        val v = player.videoFormat; val a = player.audioFormat
        val chips = listOfNotNull(
            v?.takeIf { it.height > 0 }?.let { f -> val h = minOf(f.height, f.width.takeIf { it > 0 } ?: f.height); when { h >= 2000 -> "4K"; h >= 1400 -> "1440P"; h >= 1000 -> "1080P"; h >= 700 -> "720P"; else -> "${h}P" } },
            v?.frameRate?.takeIf { it > 0 }?.let { "${Math.round(it)} FPS" },
            a?.let { f -> codec(f.sampleMimeType).uppercase(Locale.ENGLISH).replace("DOLBY DIGITAL+", "E-AC3").replace("DOLBY DIGITAL", "AC3") +
                when (f.channelCount) { 1 -> " 1.0"; 2 -> " 2.0"; 6 -> " 5.1"; 8 -> " 7.1"; else -> "" } },
            // through our server (the admin site's switch)
            if (Relay.on) "🚀 SERVER" else null)
        for (c in chips) box.addView(TextView(this).apply {
            text = c; textSize = 11f; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(0xFF0B0E14.toInt())
            setBackgroundResource(R.drawable.tm_chip); setPadding((6 * d).toInt(), (1 * d).toInt(), (6 * d).toInt(), (1 * d).toInt())
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = (6 * d).toInt() })
    }

    /** Hardware ↔ Software picture decoding, at once, from the same second (for a film the TV's chip shows badly) */
    private fun switchDecoder() {
        Players.softwareVideo = !Players.softwareVideo
        val at = player.currentPosition; val o = old?.takeIf { began && !player.isCurrentMediaItemSeekable }
        if (o != null) piece(o.from + at / 1000) else { player.stop(); player.prepare(); if (at > 0) player.seekTo(at); player.playWhenReady = true }
        Toasts.makeText(this, "Decoder: " + if (Players.softwareVideo) "Software" else "Hardware", android.widget.Toast.LENGTH_SHORT).show()
    }

    // ---- the provider's copy of a programme (Extras.OldCopy), piece by piece
    private var old: OldCopy? = null; private var url2 = ""
    /** the piece from the second [at] on, [ms] into it */
    private fun piece(at: Long, ms: Long = 0) {
        val o = old ?: return
        lifecycleScope.launch {
            val p = withContext(Dispatchers.IO) { try { o.piece(at) } catch (e: Exception) { null } }
            if (isFinishing) return@launch
            if (p == null) finish() else { url = p.first; url2 = p.second; load(url, ms) }
        }
    }
    /** the copy has ended: the rest of the programme, when there is more of it by now */
    private fun goesOn(): Boolean { val n = old?.next(player.currentPosition) ?: return false; piece(n.first, n.second); return true }
    /** a jump; in a copy that cannot jump by itself (the player would begin it again) the copy is asked for from there */
    private fun jump(to: Long) {
        val o = old; val pos = player.currentPosition
        if (o != null && began && to <= 0 && pos < 12_000 && o.from > o.start) piece(o.from - 60)       // back over the edge of a later piece: the minute before it
        else if (o == null || !began || player.isCurrentMediaItemSeekable) player.seekTo(to) else piece(o.at(pos, to))
    }
    private fun fromStart() { val o = old; if (o != null && o.from > o.start) piece(o.start) else jump(0); player.play() }

    private var origUrl = ""
    private fun load(u: String, from: Long) {
        // straight to the provider (one trip less), and going on from the nearest key picture (the exact frame took
        // a second more to find); the relay's link again if the provider's own one fails
        origUrl = u; reconnects = 0; began = false; startAt = from; why.off()
        pendingSeek = null; seekLabel.visibility = View.GONE   // a jump meant for the film before is not this one's
        player.setMediaItem(MediaItem.fromUri(if (u.startsWith("http")) Vod.fastUrl(u) else u))
        if (from > 0) { player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC); player.seekTo(from) }
        player.prepare(); player.playWhenReady = true
    }

    private fun save() {
        if (intent.getBooleanExtra("noSave", false)) return
        if (player.duration > 0) {
            val n = org.json.JSONArray(); for (i in nextUrls.indices.take(60)) n.put(org.json.JSONArray().put(nextUrls[i]).put(nextTitles.getOrElse(i) { "" }).put(nextKeys.getOrElse(i) { "" }))
            Resume.set(key, player.currentPosition, player.duration, title, poster, url, if (nextUrls.isEmpty()) null else n, intent.getIntExtra("sid", 0))
        }
    }

    // ---------------- next episode ----------------

    private fun playNext() {
        learnCredits()
        closeNext()
        if (nextUrls.isEmpty()) { finish(); return }
        save()
        url = nextUrls.removeAt(0); title = nextTitles.removeAt(0); key = nextKeys.removeAt(0)
        printBegin(); why.clear()
        view.setShowNextButton(nextUrls.isNotEmpty()); view.findViewById<View>(R.id.tm_next)?.alpha = 1f
        load(url, Resume.get(key))
        creditsAsked = false; nextOff = false; hideSkip()
        Toasts.makeText(this, title, android.widget.Toast.LENGTH_SHORT).show()
        showPlot()
    }

    /** the episode ended (or its credits began): the next one starts in 10 s, on card A */
    private fun askNext() = nextCard(true)

    // ---------------- skip intro / credits (owner, 25 Nov 2026) ----------------
    // Learnt per series, from what the viewer does once: jumping forward in the first minutes of an episode marks the
    // intro (from where to where); going to the next episode before the end marks the credits (how long before the
    // end). The next episodes then show "Skip intro" at that moment, and the next episode is offered when the credits
    // begin. Shared with the customer's other devices (Backup: skip_*). Nothing learnt yet: nothing shown.
    private val sid get() = intent.getIntExtra("sid", 0)
    /** the season, from the title ("… S2 E5"): each season of a series learns its own intro and credits */
    private val season get() = Regex("(?i)\\bS(\\d{1,2})\\s*E\\d").find(title)?.groupValues?.get(1)?.toInt() ?: 0
    private var skipBtn: View? = null        // the box on screen: "Skip intro", or "Next episode" with "Cancel"
    private var skipMain: View? = null
    private var skipIsNext = false          // the button on screen is "Next episode", not "Skip intro"
    private var nextOff = false             // Back took "Next episode" away for this episode
    private var creditsAsked = false

    // Skip intro by sound (owner, 3 Dec 2026): the season's intro is found by itself from the sound that two episodes
    // share, and recognised in the next ones wherever it sits (IntroPrint). The marks learnt from the viewer's own
    // jumps (below) stay as they were, for when the sound has told nothing.
    private val introPrint = IntroPrint()
    private fun printBegin() { try { introPrint.begin(if (sid != 0) java.io.File(filesDir, "intro") else null, sid, season, key) } catch (e: Throwable) {} }

    private fun marks(): org.json.JSONObject = try { org.json.JSONObject(App.prefs.getString("skip_${sid}_$season", "{}") ?: "{}") } catch (e: Exception) { org.json.JSONObject() }
    private fun saveMarks(o: org.json.JSONObject) { if (sid != 0) { App.prefs.edit().putString("skip_${sid}_$season", o.toString()).apply(); Backup.syncSoon() } }

    /** a jump forward of 20 s – 4 min that starts in the first 8 minutes = the intro, from where to where */
    private fun learnIntro(from: Long, to: Long) {
        if (sid == 0) return
        val jump = to - from
        if (from > 8 * 60_000L || jump < 20_000L || jump > 4 * 60_000L) return
        // pressing "Skip intro" itself teaches nothing new
        if (skipBtn != null && !skipIsNext) return
        saveMarks(confirm(marks(), "is", "ie", from, to, 8_000L))
    }

    /** the next episode asked for before the end (from 15 s to 10 min before it) = the credits' length */
    private fun learnCredits() {
        val dur = player.duration; val pos = player.currentPosition
        if (sid == 0 || dur <= 0 || creditsAsked) return
        val left = dur - pos
        if (left in 15_000L..10 * 60_000L) saveMarks(confirm(marks(), "cr", null, left, 0, 10_000L))
    }

    /** a mark counts only when two episodes agree (within tol): the first skip is a candidate ("c" + name), the next
     *  one that agrees makes it the mark (the average); a skip that disagrees becomes the new candidate, and two that
     *  agree replace the old mark. So one odd episode (a longer cold open, a skip by mistake) never moves the button. */
    private fun confirm(o: org.json.JSONObject, a: String, b: String?, va: Long, vb: Long, tol: Long): org.json.JSONObject {
        fun near(x: Long, y: Long) = kotlin.math.abs(x - y) <= tol
        val ca = o.optLong("c$a", -1); val cb = if (b != null) o.optLong("c$b", -1) else 0
        if (ca >= 0 && near(ca, va) && (b == null || near(cb, vb))) {
            o.put(a, (ca + va) / 2); if (b != null) o.put(b, (cb + vb) / 2)
            o.remove("c$a"); if (b != null) o.remove("c$b")
        } else {
            val same = o.has(a) && near(o.optLong(a), va) && (b == null || near(o.optLong(b), vb))
            if (!same) { o.put("c$a", va); if (b != null) o.put("c$b", vb) }
        }
        return o
    }

    private fun skipTick() {
        if (sid == 0 || !::player.isInitialized) return
        val pos = player.currentPosition; val dur = player.duration
        val m = marks()
        var st = m.optLong("is", -1); var en = m.optLong("ie", -1)
        // the intro heard in this episode comes before the learnt mark
        try { introPrint.detect(); if (introPrint.start() >= 0 && introPrint.end() > introPrint.start()) { st = introPrint.start(); en = introPrint.end() } } catch (e: Throwable) {}
        // the intro: the button from 3 s before it starts until 3 s before it ends
        // the last minute of an episode (the last two with the card): "Next episode" as a choice (owner, 3 Dec 2026). Nothing starts by itself:
        // OK goes to the next episode, Back takes the button away and the episode plays to its end
        val nearEnd = dur > 0 && nextUrls.isNotEmpty() && nextBox == null && !nextOff && pos >= dur - offer && pos < dur - 1500L
        if (st >= 0 && en > st && pos in (st - 3000).coerceAtLeast(0)..(en - 3000)) { if (skipIsNext) hideSkip(); showSkip(en) }
        else if (nearEnd) { if (skipBtn != null && !skipIsNext) hideSkip(); if (skipBtn == null) { if (small) nextLine() else nextCard(false) }; tickRing(dur - pos) }
        else hideSkip()
        // the credits: the next episode is offered when they begin
        val cr = m.optLong("cr", -1)
        if (cr > 0 && dur > 0 && !creditsAsked && nextUrls.isNotEmpty() && nextBox == null && player.isPlaying && pos >= dur - cr) {
            creditsAsked = true; save(); askNext()
        }
    }

    /** the round buttons of "Skip intro" / "Next episode" (owner, 4 Dec 2026: lower, with a Cancel, more professional):
     *  dark glass with a thin edge, white when chosen, as the streaming apps draw them */
    private fun pill(label: String, icon: Int = 0, go: () -> Unit) = TextView(this).apply {
        text = label; textSize = 17f; isFocusable = true; isClickable = true; gravity = Gravity.CENTER; maxLines = 1
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        setPadding((24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt(), (12 * d).toInt())
        fun paint(f: Boolean) {
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 30 * d; setColor(if (f) TvUi.FOCUS else 0xCC14181F.toInt())
                setStroke((1.5f * d).toInt(), if (f) TvUi.FOCUS else 0x59FFFFFF)
            }
            setTextColor(if (f) 0xFF0B0E14.toInt() else 0xFFFFFFFF.toInt())
            animate().scaleX(if (f) 1.05f else 1f).scaleY(if (f) 1.05f else 1f).setDuration(ms(120)).start()
        }
        paint(false); setOnFocusChangeListener { _, f -> paint(f); compoundDrawableTintList = android.content.res.ColorStateList.valueOf(currentTextColor) }
        if (icon != 0) {
            androidx.core.content.ContextCompat.getDrawable(context, icon)?.mutate()?.let { dr ->
                val sz = (20 * d).toInt(); dr.setBounds(0, 0, sz, sz); setCompoundDrawablesRelative(dr, null, null, null); compoundDrawablePadding = (10 * d).toInt()
                compoundDrawableTintList = android.content.res.ColorStateList.valueOf(currentTextColor)
            }
        }
        setOnClickListener { go() }
    }

    private fun showSkip(to: Long) {
        if (skipBtn != null || nextBox != null || menus.isNotEmpty()) return
        val box = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        // going on from this button teaches no credits mark (creditsAsked): the choice stays a choice
        val main = pill(if (to < 0) "Next episode" else "Skip intro", R.drawable.ic_tv_ffwd) {
            if (to < 0) { creditsAsked = true; playNext() } else { player.seekTo(to); hideSkip() }
        }
        if (to < 0) {
            // Cancel: the button goes, the episode plays to its end (as Back does)
            box.addView(pill("Cancel") { nextOff = true; hideSkip() })
            box.addView(View(this), LinearLayout.LayoutParams((14 * d).toInt(), 1))
        }
        box.addView(main)
        box.alpha = 0f; box.translationY = 16 * d
        (window.decorView as ViewGroup).addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, (48 * d).toInt(), (64 * d).toInt())
        })
        box.animate().alpha(1f).translationY(0f).setDuration(ms(200)).start()
        skipBtn = box; skipMain = main; skipIsNext = to < 0
        main.requestFocus()
    }

    private fun hideSkip() { skipBtn?.let { (window.decorView as ViewGroup).removeView(it) }; skipBtn = null; skipMain = null; skipIsNext = false; if (nextBox == null) ring = null }

    private fun closeNext() {
        nextJob?.cancel(); nextBox?.let { (window.decorView as ViewGroup).removeView(it) }; nextBox = null; if (skipBtn == null) ring = null
    }

    // ---------------- keys ----------------

    /** ◀ ▶ held: 10 s, then 30 s, 1 min, 2 min, 5 min steps; the picture jumps when the key is let go */
    private fun seekStep(repeat: Int) = when {
        repeat < 4 -> 10_000L; repeat < 12 -> 30_000L; repeat < 24 -> 60_000L; repeat < 40 -> 120_000L; else -> 300_000L
    }

    private fun fmt(ms: Long): String { val t = ms / 1000; return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60) }

    /** ◀ ▶ on the picture: the box says where to, the film goes there when the key is let go */
    private fun seekKey(e: KeyEvent) {
        if (e.action != KeyEvent.ACTION_DOWN) { commitSeek(); return }
        if (!barShown) seekBar = true
        val dir = if (e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
        val base = pendingSeek ?: player.currentPosition
        val max = if (player.duration > 0) (player.duration - 1000).coerceAtLeast(0) else Long.MAX_VALUE
        val to = (base + dir * seekStep(e.repeatCount)).coerceIn(0, max)
        pendingSeek = to
        showSeek(to)
    }

    /** the box never stays on the picture: when the key's release did not arrive, the jump is made here */
    private fun seekIdle() {
        if (seekLabel.visibility != View.VISIBLE || android.os.SystemClock.uptimeMillis() - seekAt < 1500) return
        if (pendingSeek != null) commitSeek() else seekLabel.visibility = View.GONE
    }

    private fun showSeek(target: Long) {
        seekAt = android.os.SystemClock.uptimeMillis()
        val diff = target - player.currentPosition
        seekLabel.text = (if (diff >= 0) "+" else "−") + fmt(kotlin.math.abs(diff)) + "     " + fmt(target) +
            (if (player.duration > 0) "  /  " + fmt(player.duration) else "")
        seekLabel.visibility = View.VISIBLE; seekLabel.bringToFront(); view.showController()
        seekJob?.cancel()
    }

    private fun commitSeek() {
        val t = pendingSeek ?: return
        pendingSeek = null
        learnIntro(player.currentPosition, t)
        jump(t)
        seekJob?.cancel(); seekJob = lifecycleScope.launch { delay(900); seekLabel.visibility = View.GONE }
    }

    // a touch counts like a key: on a tablet / phone the bar stayed only half a second (owner, 20 Dec 2026)
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        lastKeyAt = android.os.SystemClock.uptimeMillis()
        return super.dispatchTouchEvent(ev)
    }
    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean {
        lastKeyAt = android.os.SystemClock.uptimeMillis()
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        lastKeyAt = android.os.SystemClock.uptimeMillis()
        if (lockGate(e)) return true
        // Resume / Start over on screen: ◀ ▶ choose, OK presses, Back leaves the film
        askBox?.let {
            if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) { askJob?.cancel(); finish() }; return true }
            return super.dispatchKeyEvent(e)
        }
        // the reason why it does not play stands on the picture: OK tries at once
        if (why.on && menus.isEmpty() && !overlayOpen && (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER)) {
            if (e.action == KeyEvent.ACTION_UP && !e.isCanceled) why.now(); return true
        }
        // ◀ ▶ that began to move the film stay with it until they are let go, whatever came on the screen meanwhile
        // (owner, 24 Dec 2026, Dunkirk: the bar that ▶ itself brings up took the key's release since 16 Dec, so the
        // jump was never made, its box stayed on the picture, and ◀ 38 minutes later counted from that old place: 0:21)
        val side = e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        if (side && pendingSeek != null && (e.action == KeyEvent.ACTION_UP || menus.isEmpty())) { seekKey(e); return true }
        // any other key of the remote takes the bar over: ◀ ▶ then go along its buttons
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS, KeyEvent.KEYCODE_INFO -> seekBar = false
        }
        // the menus (bottom bar, side panels): Back closes the top one, the other keys move in them
        if (menus.isNotEmpty()) {
            val tv = trayView
            if (tv != null && menus.lastOrNull() === tv) {
                val f = currentFocus
                val inChips = f != null && trayChips?.let { c -> generateSequence(f.parent) { it.parent }.any { it === c } } == true
                if (e.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                        if (inChips || trayChips == null) { popMenu(); view.showController() } else trayChip?.requestFocus()
                    }
                    return true
                }
                if (e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && inChips) trayCard?.requestFocus()
                    return true
                }
            }
            if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) popMenu(); return true }
            // ▲ on the options bar goes back up to the Pause bar (owner, 1 Dec 2026)
            if (e.keyCode == KeyEvent.KEYCODE_DPAD_UP && menus.size == 1) {
                if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) { popMenu(); view.showController() }
                return true
            }
            return super.dispatchKeyEvent(e)
        }
        // ▼ once (the bar up): the buttons of the bar can be chosen; ◀ ▶ move, OK presses, ▼ the episodes / the story,
        // ▲ or Back back to the line (owner, 16 Dec 2026)
        // on the line (▲ from the buttons): ◀ ▶ move through the episode (held: faster), OK plays / pauses,
        // ▼ back to the buttons, ▲ / Back off the line (owner, 16 Dec 2026)
        if (scrubMode) {
            val down = e.action == KeyEvent.ACTION_DOWN
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    // the line itself takes the key: its dot is held and slides, the picture jumps when you let go
                    val bar = timeBar() ?: return true
                    if (!bar.hasFocus()) bar.requestFocus()
                    if (down) {
                        bar.setKeyTimeIncrement(when { e.repeatCount > 20 -> 60_000L; e.repeatCount > 6 -> 30_000L; else -> 10_000L })
                        scrubAt = android.os.SystemClock.uptimeMillis()
                    }
                    return bar.dispatchKeyEvent(e) || true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    // OK while sliding: jump there now; otherwise play / pause
                    if (android.os.SystemClock.uptimeMillis() - scrubAt < 1000) { timeBar()?.dispatchKeyEvent(e); if (!down) scrubAt = 0; return true }
                    if (!down && !e.isCanceled) { if (player.playWhenReady) player.pause() else player.play(); view.showController() }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> { if (down && e.repeatCount == 0) { leaveScrub(); enterRow() }; return true }
                KeyEvent.KEYCODE_DPAD_UP -> { if (down && e.repeatCount == 0) leaveScrub(); return true }
                KeyEvent.KEYCODE_BACK -> { if (!down) leaveScrub(); return true }
            }
        }
        // the bar called up (OK, ▼, a pause): ◀ ▶ go along its buttons (owner, 16 Dec 2026), never seek; a bar that
        // came up by ◀ ▶ themselves leaves them to the film
        if (side && !rowMode && barShown && !seekBar && !overlayOpen && nextBox == null && skipBtn == null && askBox == null) {
            if (e.action == KeyEvent.ACTION_DOWN) { enterRow(); rowStep(if (e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1) }
            return true
        }
        if (rowMode && !overlayOpen && nextBox == null && skipBtn == null) {
            val down = e.action == KeyEvent.ACTION_DOWN
            when (e.keyCode) {
                KeyEvent.KEYCODE_BACK -> { if (!down) leaveRow(); return true }
                KeyEvent.KEYCODE_DPAD_UP -> { if (down && e.repeatCount == 0) { leaveRow(); enterScrub() }; return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { if (down && e.repeatCount == 0) { leaveRow(); tray() }; return true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (down) rowStep(if (e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (!down && !e.isCanceled) { view.showController(); currentFocus?.performClick() }
                    return true
                }
            }
        }
        // Back with "Next episode" showing: the button goes, the episode plays on
        if (e.keyCode == KeyEvent.KEYCODE_BACK && skipIsNext && skipBtn != null && nextBox == null && !overlayOpen) {
            if (e.action == KeyEvent.ACTION_UP) { nextOff = true; hideSkip() }; return true
        }
        // Back with the bar (seek bar, buttons) showing: only the bar goes, the picture stays (owner, 17 Nov 2026)
        if (e.keyCode == KeyEvent.KEYCODE_BACK && nextBox == null && !overlayOpen && barShown) {
            if (e.action == KeyEvent.ACTION_UP) view.hideController(); return true
        }
        if (nextBox != null && e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) { closeNext(); if (player.playbackState == Player.STATE_ENDED) finish() }; return true }
        // "Skip intro" on screen: OK presses it (the other keys work as always); "Next episode" with "Cancel":
        // ◀ ▶ choose between the two, OK presses the one chosen
        skipBtn?.let { sb -> if (!overlayOpen && nextBox == null) {
            if (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER) {
                if (e.action == KeyEvent.ACTION_UP) { val f = currentFocus; (if (f != null && f.parent === sb) f else skipMain)?.performClick() }
                return true
            }
        } }
        if (!overlayOpen && nextBox == null) {
            val down = e.action == KeyEvent.ACTION_DOWN
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> { seekKey(e); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) { jump(player.currentPosition + 60_000); view.showController() }; return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) { jump((player.currentPosition - 60_000).coerceAtLeast(0)); view.showController() }; return true }
                KeyEvent.KEYCODE_MEDIA_NEXT -> { if (down && nextUrls.isNotEmpty()) playNext(); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    // short press: the first shows the bar (where it is, the time, the title) and keeps playing;
                    // with the bar up it pauses / plays (owner, 17 Nov 2026) · hold: options
                    if (down && e.repeatCount == 1) options()
                    else if (!down && !e.isCanceled && e.eventTime - e.downTime < 500) {
                        // (owner, 16 Dec 2026) the first OK only shows the bar, paused or not; the second pauses / plays,
                        // and a pause puts the choice on the Play button: ◀ ▶ then go along the bar's buttons
                        if (e.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && !barShown) view.showController()
                        else {
                            val pausing = player.isPlaying || player.playWhenReady
                            if (pausing) player.pause() else player.play()
                            view.showController()
                            if (pausing && e.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) enterRow()
                        }
                    }
                    return true
                }
                // ▲ / ▼ show the bar; ▼ again while the bar is up opens the options (remotes with no MENU key, owner 11 Nov 2026)
                // ▲ (playing or paused): straight onto the line, ◀ ▶ then slide it (owner, 16 Dec 2026)
                KeyEvent.KEYCODE_DPAD_UP -> { if (down && e.repeatCount == 0) enterScrub(); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { if (down && e.repeatCount == 0) { if (barShown) enterRow() else view.showController() }; return true }
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS, KeyEvent.KEYCODE_INFO -> { if (down) options(); return true }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    // ---- display mode, as in TiviMate: Normal, Full, Zoom, Zoom 2.35:1, Reduced, 4:3, 16:9, 2.35:1 ----
    private val MODES = TvUi.MODES
    /** the title's own choice, else the one for all movies and shows (the old "Picture" choice carried over) */
    private fun mode(): Int {
        val own = App.prefs.getInt("dm_$key", -1)
        if (own in MODES.indices) return own
        val all = App.prefs.getInt("dm_all", -1)
        if (all in MODES.indices) return all
        return when (App.prefs.getInt("vod_resize", App.prefs.getInt("resize", 0))) { 3 -> 1; 4 -> 2; else -> 0 }
    }

    private fun applyMode() = TvUi.applyMode(view, player.videoSize, mode())

    private fun displayModes() {
        val all = App.prefs.getInt("dm_$key", -1) !in MODES.indices
        pushMenu(TvUi.side(this, "Display mode", MODES.toList(), mode(), { k ->
            if (all) App.prefs.edit().putInt("dm_all", k).apply() else App.prefs.edit().putInt("dm_$key", k).apply()
            applyMode(); closeMenus()
        }, "Apply to all movies and shows", all, {
            // the switch: this title keeps its own mode, or follows the one for all
            val e = App.prefs.edit()
            if (all) e.putInt("dm_$key", mode()) else { e.putInt("dm_all", mode()); e.remove("dm_$key") }
            e.apply(); popMenu(); displayModes()
        }))
    }

    // ---- the menus, TiviMate's way: a bar of icons at the bottom, the choices in a panel on the right ----
    private val menus = ArrayList<View>()
    private fun pushMenu(v: View) {
        view.hideController(); topBarV?.alpha = 0f
        (window.decorView as ViewGroup).addView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        menus.add(v); applyDim()
    }
    private fun popMenu() {
        val v = menus.removeLastOrNull() ?: return
        (window.decorView as ViewGroup).removeView(v)
        // back on the bar: the focus returns to it
        menus.lastOrNull()?.let { it.post { it.findFocus() ?: it.requestFocus(View.FOCUS_DOWN) } }
    }
    private fun closeMenus() { while (menus.isNotEmpty()) popMenu() }

    private fun options() {
        if (menus.isNotEmpty()) return
        val tiles = vodTiles()
        pushMenu(TvUi.bar(this, title, TvUi.arranged(this, "vod", tiles) { customize(0) }))
    }

    private fun customize(at: Int) { closeMenus(); TvUi.openCustomize(this, "vod") }

    /** every tile of the options bar, in the app's own order (the viewer's order and choice: TvUi.arranged) */
    private fun vodTiles(): List<TvUi.Tile> {
        val sp = player.playbackParameters.speed
        val tiles = ArrayList<TvUi.Tile>()
        if (Pip.can(this)) tiles += TvUi.Tile("⧉", "Small window", "") { closeMenus(); Pip.enter(this) }
        if (sid != 0) tiles += TvUi.Tile("☰", "Episodes", "") { closeMenus(); tray() }
        else if (key.startsWith("m")) tiles += TvUi.Tile("i", "Story", "") { closeMenus(); tray() }
        tiles += TvUi.Tile("▭", "Display", MODES[mode()]) { displayModes() }
        tiles += TvUi.Tile("♫", "Audio", trackNow(C.TRACK_TYPE_AUDIO)) { tracks(C.TRACK_TYPE_AUDIO) }
        tiles += TvUi.Tile("CC", "Subtitles", trackNow(C.TRACK_TYPE_TEXT)) { tracks(C.TRACK_TYPE_TEXT) }
        tiles += TvUi.Tile("⇆", "Audio sync", syncText()) { syncMenu() }
        tiles += TvUi.Tile("»", "Speed", if (sp == 1f) "Normal" else "${sp}x") { speedMenu() }
        tiles += TvUi.Tile(if (player.volume == 0f) "×" else "♪", if (player.volume == 0f) "Unmute" else "Mute", "", id = "Mute") {
            player.volume = if (player.volume == 0f) 1f else 0f; closeMenus()
            toastS(if (player.volume == 0f) "Muted" else "Sound on")
        }
        favId()?.let { (ser, id) ->
            val on = VodFav.has(ser, id)
            tiles += TvUi.Tile(if (on) "★" else "☆", "My list", if (on) "Added" else "") {
                val now = VodFav.toggle(ser, id, nameOf(title), poster, if (ser) "" else url.substringAfterLast('.').substringBefore('?').take(5), "")
                closeMenus(); toastS(if (now) "★  Added to My list" else "Removed from My list")
            }
        }
        if (nextUrls.isNotEmpty()) tiles += TvUi.Tile("⇥", "Next episode", "") { closeMenus(); playNext() }
        tiles += TvUi.Tile("↺", "From start", "") { closeMenus(); fromStart() }
        tiles += TvUi.Tile("◷", "Sleep timer", if (sleepAt > 0) "${((sleepAt - System.currentTimeMillis()) / 60000 + 1)} min" else "Off") {
            val mins = intArrayOf(0, 15, 30, 45, 60, 90, 120)
            val now = if (sleepAt > 0) -1 else 0
            pushMenu(TvUi.side(this, "Stop playing after", mins.map { if (it == 0) "Off" else "$it minutes" }, now, { k ->
                sleepJob?.cancel(); sleepAt = 0
                if (mins[k] > 0) {
                    sleepAt = System.currentTimeMillis() + mins[k] * 60_000L
                    sleepJob = lifecycleScope.launch { delay(mins[k] * 60_000L); save(); finish() }
                }
                closeMenus()
            }))
        }
        if (!isTouch) tiles += TvUi.Tile("⊘", "Lock remote", "") {
            closeMenus(); RemoteLock.on = true; toastS("Remote locked · hold OK for 3 seconds to unlock")
        }
        tiles += TvUi.Tile("!", "Report problem", "") { report() }
        tiles += TvUi.Tile("⚙", "Decoder", if (Players.softwareVideo) "Software" else "Hardware") {
            closeMenus(); switchDecoder() }
        tiles += TvUi.Tile("☾", "Night mode", if (Dim.level > 0 || Dim.warm > 0) "On" else "Off") { closeMenus(); nightDialog() }
        tiles += TvUi.Tile("i", "Info", "") {
            val v = player.videoFormat; val a = player.audioFormat
            val lines = listOfNotNull(
                v?.let { "Picture: ${it.width}×${it.height}" + (if (it.frameRate > 0) "  ·  ${it.frameRate.toInt()} fps" else "") + "  ·  " + codec(it.sampleMimeType) },
                a?.let { "Sound: " + codec(it.sampleMimeType) + (if (it.channelCount > 0) "  ·  ${it.channelCount} ch" else "") + (it.language?.let { l -> "  ·  " + Locale(l).displayLanguage } ?: "") },
                if (player.duration > 0) "Length: ${player.duration / 60000} min" else null).ifEmpty { listOf("No details yet") }
            pushMenu(TvUi.side(this, title, listOf("Close"), -1, { closeMenus() }, lines = lines))
        }
        return tiles
    }

    /** what is chosen now, for the bar */
    private fun trackNow(type: Int): String {
        val g = player.currentTracks.groups.firstOrNull { it.type == type && it.isSelected } ?: return if (type == C.TRACK_TYPE_TEXT) "Off" else ""
        val f = (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) } ?: return ""
        return listOfNotNull(f.language?.takeIf { it != "und" && it.isNotBlank() }?.let { Locale(it).displayLanguage }, if (f.channelCount > 2) "${f.channelCount}ch" else null).joinToString(" ").ifEmpty { f.label ?: if (type == C.TRACK_TYPE_AUDIO) "Default" else "On" }
    }

    private var sleepAt = 0L
    private var sleepJob: Job? = null
    private fun codec(m: String?) = when {
        m == null -> "?"; m.contains("hevc") -> "HEVC"; m.contains("avc") -> "H.264"; m.contains("av01") -> "AV1"; m.contains("vp9") -> "VP9"
        m.contains("eac3") -> "Dolby Digital+"; m.contains("ac3") -> "Dolby Digital"; m.contains("mp4a") || m.contains("aac") -> "AAC"
        m.contains("dts") -> "DTS"; m.contains("mpeg") -> "MPEG"; else -> m.substringAfter('/')
    }

    private fun tracks(type: Int) {
        val groups = player.currentTracks.groups.filter { it.type == type }
        val names = ArrayList<String>(); val picks = ArrayList<Pair<Int, Int>>()
        if (type == C.TRACK_TYPE_TEXT) { names.add("Off"); picks.add(-1 to -1) }
        groups.forEachIndexed { gi, g ->
            for (t in 0 until g.length) {
                if (!g.isTrackSupported(t)) continue
                val f = g.getTrackFormat(t)
                names.add(listOfNotNull(f.language?.let { Locale(it).displayLanguage }, f.label, if (f.channelCount > 0) "${f.channelCount}ch" else null)
                    .distinct().joinToString(" · ").ifEmpty { "Track ${names.size + 1}" })
                picks.add(gi to t)
            }
        }
        if (names.size < 2 && type == C.TRACK_TYPE_AUDIO || names.isEmpty()) {
            Toasts.makeText(this, if (type == C.TRACK_TYPE_AUDIO) "One audio only" else "No subtitles", android.widget.Toast.LENGTH_SHORT).show(); return
        }
        val now = picks.indexOfFirst { (gi, t) -> if (gi < 0) player.currentTracks.groups.none { it.type == type && it.isSelected } else groups[gi].isTrackSelected(t) }
        pushMenu(TvUi.side(this, if (type == C.TRACK_TYPE_AUDIO) "Audio" else "Subtitles", names, now, { w ->
            val (gi, t) = picks[w]
            val b = player.trackSelectionParameters.buildUpon()
            if (gi < 0) b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            else b.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(groups[gi].mediaTrackGroup, t))
            player.trackSelectionParameters = b.build()
            closeMenus()
        }))
    }

    // ======================= the full bar (owner, 16 Dec 2026) =======================

    private fun toastS(t: String) = Toasts.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()
    private fun clockF() = Hours.f("EEE, MMM d, h:mm a", this)
    private fun hourF() = Hours.f("h:mm a", this)
    /** "AR-SUBS - Tulsa King (2022) · S4 E8" -> "AR-SUBS - Tulsa King (2022)" */
    private fun nameOf(t: String) = Vod.shown(t.substringBefore(" · S")).trim()
    /** -> "S4 · E8" (a film: "") */
    private fun seOf(t: String) = Regex("S(\\d+)\\s*E(\\d+)").find(t.substringAfterLast(" · ", ""))?.let { "S${it.groupValues[1]} · E${it.groupValues[2]}" } ?: ""

    /** the series (true, id) or the film (false, id) this is, for My list */
    private fun favId(): Pair<Boolean, Int>? = when {
        sid != 0 -> true to sid
        key.startsWith("m") -> key.drop(1).toIntOrNull()?.let { false to it }
        else -> null
    }

    // ---- the story, the episodes' pictures: from the provider's details (kept by VodInfo) ----
    private var seasons: Map<String, List<Episode>>? = null
    private var movieJson: org.json.JSONObject? = null
    private val epPlot = HashMap<String, String>()
    private val epImg = HashMap<String, String>()
    private fun loadInfo() {
        lifecycleScope.launch {
            try {
                if (sid != 0) {
                    val j = VodInfo.get(true, sid) ?: return@launch
                    val se = withContext(Dispatchers.Default) { VodInfo.episodes(sid, j) }
                    seasons = se
                    for (l in se.values) for (ep in l) { epPlot["e${ep.id}"] = ep.plot; epImg["e${ep.id}"] = ep.image }
                    if (nextUrls.isEmpty()) {
                        val name = nameOf(title)
                        val flat = se.flatMap { (sn, l) -> l.map { sn to it } }
                        val i = flat.indexOfFirst { "e${it.second.id}" == key }
                        if (i >= 0) flat.drop(i + 1).take(40).forEach { (s2, e2) -> nextUrls += Vod.episodeUrl(e2.id, e2.ext); nextTitles += "$name · S$s2 E${e2.num}"; nextKeys += "e${e2.id}" }
                        view.findViewById<View>(R.id.tm_next)?.alpha = 1f
                    }
                } else if (key.startsWith("m")) {
                    movieJson = key.drop(1).toIntOrNull()?.let { VodInfo.get(false, it) }
                }
            } catch (e: Exception) {}
            if (barShown) showPlot()
        }
    }
    private fun plotNow(): String = (if (sid != 0) epPlot[key] else null)?.takeIf { it.isNotBlank() && it != "null" } ?: VodInfo.plot(movieJson)

    /** paused with the bar up: the story under the name (owner, 16 Dec 2026) */
    private fun showPlot() {
        val p = if (!player.isPlaying) plotNow() else ""
        topSub.raw().text = p; topSub.visibility = if (p.isEmpty()) View.GONE else View.VISIBLE
    }

    private var lastKeyAt = 0L
    /** the bar goes away by itself while playing (owner, 19 Dec 2026: it stayed up): a safety net over the
     *  player's own timeout — 4 s with no key, playing, and no row / scrub / menu open */
    private fun hideIfIdle() {
        if (!barShown && (topBarV?.alpha ?: 0f) <= 0f) return
        if (!player.isPlaying || rowMode || scrubMode || askBox != null || menus.isNotEmpty()) return
        if (android.os.SystemClock.uptimeMillis() - lastKeyAt < 4000) return
        view.hideController(); topBarV?.animate()?.alpha(0f)?.setDuration(ms(180))?.start()
    }

    /** "−29:31 · Ends 06:47" */
    private fun tickLeft() {
        // the clock at the top and "Ends" from the same moment, both kept fresh while the bar is up (the clock
        // stayed at the minute the bar opened, so the two did not add up: owner, 17 Dec 2026)
        val now = System.currentTimeMillis()
        topClock.text = hourF().format(java.util.Date(now))
        val tv = view.findViewById<TextView>(R.id.tm_left) ?: return
        val dur = player.duration; val pos = player.currentPosition
        if (dur <= 0) { tv.text = ""; return }
        val left = (dur - pos).coerceAtLeast(0)
        val real = (left / player.playbackParameters.speed.coerceAtLeast(0.1f)).toLong()
        tv.text = "−" + fmt(left) + "  ·  Ends " + hourF().format(java.util.Date(now + real))
    }

    /** the intro and the credits in gold on the line, with their names over them */
    private fun drawMarks() {
        val box = view.findViewById<FrameLayout>(R.id.tm_marks) ?: return
        box.removeAllViews()
        val dur = player.duration
        if (sid == 0 || dur <= 0) { view.setExtraAdGroupMarkers(null, null); return }
        val m = marks()
        var st = m.optLong("is", -1)
        try { if (introPrint.start() >= 0 && introPrint.end() > introPrint.start()) st = introPrint.start() } catch (e: Throwable) {}
        val cr = m.optLong("cr", -1)
        val at = ArrayList<Pair<Long, String>>()
        if (st > 0 && st < dur) at += st to "Intro"
        if (cr > 0 && cr < dur) at += (dur - cr) to "Credits"
        view.setExtraAdGroupMarkers(at.map { it.first }.toLongArray(), BooleanArray(at.size))
        val bar = view.findViewById<View>(androidx.media3.ui.R.id.exo_progress) ?: return
        bar.post {
            val w = bar.width - (14 * d).toInt()
            for ((t, label) in at) {
                val tv = TextView(this).apply { text = label; textSize = 11f; setTextColor(0xFFE9B949.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD) }
                tv.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                val x = (7 * d) + w * (t.toFloat() / dur) - tv.measuredWidth / 2f
                box.addView(tv, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
                tv.translationX = x.coerceIn(0f, (box.width - tv.measuredWidth).toFloat().coerceAtLeast(0f))
            }
        }
    }

    // ---- the buttons of the bar ----
    private val rowIds by lazy { intArrayOf(R.id.tm_pill_eps, R.id.tm_pill_audio, R.id.tm_prev, androidx.media3.ui.R.id.exo_rew,
        androidx.media3.ui.R.id.exo_play_pause, androidx.media3.ui.R.id.exo_ffwd, R.id.tm_next, R.id.tm_pill_speed, R.id.tm_pill_more) }
    private var rowMode = false

    /** a pill's icon, drawn (not a character): white, dark when the pill is chosen */
    private fun pillIcon(t: TextView, icon: Int) {
        val dr = androidx.core.content.ContextCompat.getDrawable(this, icon)?.mutate() ?: return
        val sz = (18 * d).toInt(); dr.setBounds(0, 0, sz, sz)
        t.setCompoundDrawablesRelative(dr, null, null, null); t.compoundDrawablePadding = (8 * d).toInt()
        t.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(t.currentTextColor)
    }

    private fun pillStyle(t: TextView) {
        t.textSize = 15f; t.gravity = Gravity.CENTER; t.maxLines = 1; t.isClickable = true; t.isFocusable = false
        t.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        t.setPadding((16 * d).toInt(), (9 * d).toInt(), (16 * d).toInt(), (9 * d).toInt())
        fun paint(f: Boolean) {
            t.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 30 * d; setColor(if (f) TvUi.FOCUS else 0x2EFFFFFF)
                setStroke((1 * d).toInt(), if (f) TvUi.FOCUS else 0x33FFFFFF)
            }
            t.setTextColor(if (f) 0xFF0B0E14.toInt() else 0xFFFFFFFF.toInt())
            t.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(t.currentTextColor)
            t.animate().scaleX(if (f) 1.06f else 1f).scaleY(if (f) 1.06f else 1f).setDuration(ms(110)).start()
        }
        paint(false); t.setOnFocusChangeListener { _, f -> paint(f) }
    }

    private fun setupBar() {
        view.findViewById<TextView>(R.id.tm_pill_eps)?.apply {
            pillStyle(this)
            when { sid != 0 -> { text = "Episodes"; pillIcon(this, R.drawable.ic_tv_list) }; key.startsWith("m") -> { text = "Story"; pillIcon(this, R.drawable.ic_tv_info) }; else -> visibility = View.GONE }
            setOnClickListener { leaveRow(); tray() }
        }
        view.findViewById<TextView>(R.id.tm_pill_audio)?.apply { pillStyle(this); text = "Audio & Subs"; pillIcon(this, R.drawable.ic_tv_subs); setOnClickListener { leaveRow(); audioSubs() } }
        view.findViewById<TextView>(R.id.tm_pill_speed)?.apply { pillStyle(this); setOnClickListener { leaveRow(); speedMenu() } }
        view.findViewById<TextView>(R.id.tm_pill_more)?.apply { pillStyle(this); text = "More"; pillIcon(this, R.drawable.ic_tv_more); setOnClickListener { leaveRow(); options() } }
        view.findViewById<View>(R.id.tm_down)?.setOnClickListener { tray() }
        // the round buttons: white with a dark mark when chosen
        for (id in intArrayOf(R.id.tm_prev, androidx.media3.ui.R.id.exo_rew, androidx.media3.ui.R.id.exo_ffwd, R.id.tm_next, androidx.media3.ui.R.id.exo_play_pause)) {
            val b = view.findViewById<android.widget.ImageButton>(id) ?: continue
            val play = id == androidx.media3.ui.R.id.exo_play_pause
            val plain = b.background
            val green = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(TvUi.FOCUS) }
            b.setOnFocusChangeListener { v, f ->
                b.background = if (f) green else plain
                if (!play) { if (f) b.setColorFilter(0xFF0B0E14.toInt()) else b.clearColorFilter() }
                v.animate().scaleX(if (f) 1.16f else 1f).scaleY(if (f) 1.16f else 1f).setDuration(ms(110)).start()
            }
        }
        // ◀ ▶ go along the bar in its order, and stop at its ends
        val vs = rowIds.toList().mapNotNull { view.findViewById<View>(it) }
        vs.forEachIndexed { i, v ->
            v.nextFocusLeftId = (vs.getOrNull(i - 1) ?: v).id
            v.nextFocusRightId = (vs.getOrNull(i + 1) ?: v).id
            v.nextFocusUpId = v.id; v.nextFocusDownId = v.id
        }
        refreshSpeedPill()
        // phones (owner, 16 Dec 2026: Audio & Subs ran under the buttons): when the pills don't fit beside the five
        // buttons they keep only their icons
        view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> view.post { fitPills() } }
        if (isTouch) touchSetup()
        // the bar itself never cuts a button that grows when chosen
        (view.findViewById<View>(androidx.media3.ui.R.id.exo_controller) as? ViewGroup)?.let { it.clipChildren = false; it.clipToPadding = false }
        playIcon()
    }

    /** ▶ while paused, ❚❚ while playing (owner, 16 Dec 2026: it stayed ❚❚ after a pause) */
    private fun playIcon() {
        val b = view.findViewById<android.widget.ImageView>(androidx.media3.ui.R.id.exo_play_pause) ?: return
        val playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        b.setImageResource(if (playing) androidx.media3.ui.R.drawable.exo_styled_controls_pause else androidx.media3.ui.R.drawable.exo_styled_controls_play)
        b.contentDescription = if (playing) "Pause" else "Play"
    }

    private var pillsCompact = false
    private fun fitPills() {
        val left = view.findViewById<View>(R.id.tm_pill_audio)?.parent as? View ?: return
        val right = view.findViewById<View>(R.id.tm_pill_more)?.parent as? View ?: return
        val mid = view.findViewById<View>(R.id.tm_prev)?.parent as? View ?: return
        if (mid.width == 0 || pillsCompact) return
        if (left.right + (8 * d) > mid.left || right.left - (8 * d) < mid.right) {
            pillsCompact = true
            for (id in intArrayOf(R.id.tm_pill_eps, R.id.tm_pill_audio, R.id.tm_pill_more)) view.findViewById<TextView>(id)?.let {
                it.contentDescription = it.text; it.text = ""; it.compoundDrawablePadding = 0
                it.setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
            }
        }
    }

    // ---- touch (phones, tablets): a double tap on the left / right of the picture goes back / on 10 s, as the
    // streaming apps do; one tap shows / hides the bar as before ----
    private fun touchSetup() {
        val gd = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(ev: android.view.MotionEvent): Boolean {
                val w = view.width.toFloat(); if (w <= 0) return false
                val x = ev.x
                val dir = when { x < w * 0.4f -> -1; x > w * 0.6f -> 1; else -> 0 }
                if (dir == 0) { if (player.isPlaying) player.pause() else player.play(); view.showController(); return true }
                val max = if (player.duration > 0) player.duration - 1000 else Long.MAX_VALUE
                val to = (player.currentPosition + dir * 10_000L).coerceIn(0, max)
                showSeek(to); jump(to)
                seekJob = lifecycleScope.launch { delay(700); seekLabel.visibility = View.GONE }
                return true
            }
        })
        view.setOnTouchListener { _, ev -> gd.onTouchEvent(ev); false }
    }

    private fun refreshSpeedPill() {
        val sp = player.playbackParameters.speed
        view.findViewById<TextView>(R.id.tm_pill_speed)?.text = if (sp == 1f) "1.0x" else "${sp}x"
    }

    private fun enterRow() {
        rowMode = true
        view.controllerShowTimeoutMs = barTimeout()
        view.showController()
        val vs = rowIds.toList().mapNotNull { view.findViewById<View>(it)?.takeIf { v -> v.visibility == View.VISIBLE } }
        vs.forEach { it.isFocusable = true }
        view.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)?.requestFocus()
    }

    // ---- the line chosen (▲ from the buttons): it turns green and its dot grows ----
    private var scrubMode = false
    private var scrubAt = 0L
    private var scrubHooked = false
    private fun timeBar() = view.findViewById<androidx.media3.ui.DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)
    private fun enterScrub() {
        scrubMode = true; scrubAt = 0
        view.controllerShowTimeoutMs = 0; view.showController()
        timeBar()?.apply {
            isFocusable = true; requestFocus()
            setPlayedColor(TvUi.FOCUS); setScrubberColor(TvUi.FOCUS); showScrubber(); scaleY = 1.35f
            if (!scrubHooked) {
                scrubHooked = true
                addListener(object : androidx.media3.ui.TimeBar.OnScrubListener {
                    override fun onScrubStart(t: androidx.media3.ui.TimeBar, pos: Long) { showSeek(pos) }
                    override fun onScrubMove(t: androidx.media3.ui.TimeBar, pos: Long) { showSeek(pos) }
                    override fun onScrubStop(t: androidx.media3.ui.TimeBar, pos: Long, canceled: Boolean) {
                        seekJob?.cancel(); seekJob = lifecycleScope.launch { delay(900); seekLabel.visibility = View.GONE }
                        view.controllerShowTimeoutMs = if (scrubMode) 0 else barTimeout(); view.showController()
                    }
                })
            }
        }
    }
    private fun leaveScrub() {
        if (!scrubMode) return
        scrubMode = false
        timeBar()?.apply {
            setPlayedColor(0xFFFFFFFF.toInt()); setScrubberColor(0xFFFFFFFF.toInt()); scaleY = 1f; clearFocus()
        }
        view.controllerShowTimeoutMs = barTimeout(); if (barShown) view.showController()
    }

    /** the bar goes 2 s after Play; while paused it stays until Play (owner, 16 Dec 2026). 0 = never hides by itself */
    private fun barTimeout() = if (player.playWhenReady) 2000 else 0

    /** one button along the bar (◀ −1, ▶ +1), from the one chosen (Play when none) */
    private fun rowStep(dir: Int) {
        val vs = rowIds.toList().mapNotNull { view.findViewById<View>(it)?.takeIf { v -> v.visibility == View.VISIBLE } }
        if (vs.isEmpty()) return
        vs.forEach { it.isFocusable = true }
        val cur = vs.indexOf(currentFocus).takeIf { it >= 0 } ?: vs.indexOfFirst { it.id == androidx.media3.ui.R.id.exo_play_pause }.coerceAtLeast(0)
        val first = currentFocus == null || vs.indexOf(currentFocus) < 0
        val to = if (first) cur else (cur + dir).coerceIn(0, vs.size - 1)
        vs[to].requestFocus()
        view.showController()
    }

    private fun leaveRow() {
        if (!rowMode) return
        rowMode = false
        rowIds.forEach { id -> view.findViewById<View>(id)?.let { it.clearFocus(); it.isFocusable = false } }
        view.controllerShowTimeoutMs = barTimeout()
        if (barShown) view.showController()
    }

    // ---- Audio & Subs, speed, audio sync ----
    private fun syncText() = Players.syncMs.let { if (it == 0) "0 ms" else (if (it > 0) "+" else "") + "$it ms" }

    private fun audioSubs() {
        val items = listOf("Audio  ·  " + trackNow(C.TRACK_TYPE_AUDIO).ifEmpty { "Default" },
            "Subtitles  ·  " + trackNow(C.TRACK_TYPE_TEXT), "Audio sync  ·  " + syncText())
        pushMenu(TvUi.side(this, "Audio & Subtitles", items, -1, { k ->
            when (k) { 0 -> tracks(C.TRACK_TYPE_AUDIO); 1 -> tracks(C.TRACK_TYPE_TEXT); else -> syncMenu() }
        }))
    }

    private fun syncMenu() {
        val steps = (-10..10).map { it * 100 }
        pushMenu(TvUi.side(this, "Audio sync", steps.map { when { it == 0 -> "0 ms  ·  as it comes"; it > 0 -> "+$it ms  ·  the sound is late"; else -> "$it ms  ·  the sound is early" } },
            steps.indexOf((Players.syncMs / 100) * 100).coerceAtLeast(0), { k ->
                Players.syncMs = steps[k]
                // the sound's clock moves at once: a tiny seek lets the picture catch up with it
                if (old == null || player.isCurrentMediaItemSeekable) player.seekTo(player.currentPosition)
                closeMenus(); toastS("Audio sync: " + syncText())
            }))
    }

    private fun speedMenu() {
        val speeds = floatArrayOf(0.75f, 1f, 1.25f, 1.5f, 2f)
        val sp = player.playbackParameters.speed
        pushMenu(TvUi.side(this, "Speed", speeds.map { if (it == 1f) "Normal  ·  1.0x" else "${it}x" }, speeds.indexOfFirst { it == sp }.coerceAtLeast(1), { k ->
            val want = speeds[k]
            player.setPlaybackSpeed(want); closeMenus(); refreshSpeedPill()
            // the sound going straight to a sound bar (Dolby, DTS) can't change speed: the player stays on 1x
            lifecycleScope.launch {
                delay(600)
                if (want != 1f && player.playbackParameters.speed != want) {
                    player.setPlaybackSpeed(1f); refreshSpeedPill()
                    toastS("This sound (${codec(player.audioFormat?.sampleMimeType)}) can't change speed")
                }
            }
        }))
    }

    // ---- Report problem: to the admin site, with the device and what plays ----
    private fun report() {
        val why = listOf("Doesn't play", "No sound", "Stops / keeps loading", "Picture problem", "Wrong subtitles", "Wrong language", "Something else")
        pushMenu(TvUi.side(this, "Report a problem", why, -1, { k ->
            val pos = player.currentPosition / 1000
            Health.report("report", "REPORT ${Prefs.playlist} · ${why[k]} · $title ($key) at ${pos / 60}:" + String.format(Locale.ENGLISH, "%02d", pos % 60))
            closeMenus(); toastS("Thank you, sent to the admin")
        }))
    }

    // ---- Resume / Start over (owner, 16 Dec 2026) ----
    private var askBox: View? = null
    private var askJob: Job? = null
    private fun resumeAsk(from: Long) {
        player.playWhenReady = false
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 22 * d; setColor(0xE6101218.toInt()); setStroke((1 * d).toInt(), 0x26FFFFFF) }
            setPadding((30 * d).toInt(), (24 * d).toInt(), (30 * d).toInt(), (24 * d).toInt())
        }
        box.addView(TextView(this).apply { text = nameOf(title); textSize = 20f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        seOf(title).takeIf { it.isNotEmpty() }?.let { se -> box.addView(TextView(this).apply { text = se; textSize = 14f; setTextColor(0xFFE9B949.toInt()) }) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding((8 * d).toInt(), (18 * d).toInt(), (8 * d).toInt(), (4 * d).toInt()); clipChildren = false; clipToPadding = false }
        box.clipChildren = false; box.clipToPadding = false
        fun go(start: Boolean) {
            askJob?.cancel(); askBox?.let { (window.decorView as ViewGroup).removeView(it) }; askBox = null
            if (start) player.seekTo(0)
            player.playWhenReady = true
        }
        val res = pill("Resume from ${fmt(from)}", R.drawable.ic_tv_play) { go(false) }
        row.addView(res)
        row.addView(View(this), LinearLayout.LayoutParams((14 * d).toInt(), 1))
        row.addView(pill("Start over", R.drawable.ic_tv_restart) { go(true) })
        box.addView(row)
        val count = TextView(this).apply { textSize = 13f; setTextColor(0x99FFFFFF.toInt()); setPadding(0, (12 * d).toInt(), 0, 0) }
        box.addView(count)
        (window.decorView as ViewGroup).addView(box, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        askBox = box
        res.requestFocus()
        askJob = lifecycleScope.launch { for (left in 10 downTo 1) { count.text = "Resumes by itself in $left s"; delay(1000) }; go(false) }
    }

    // ---- ▼▼: the episodes of the season (a series) or the story (a film) ----
    private fun tray() {
        if (sid != 0) { if (seasons.isNullOrEmpty()) { toastS("Loading the episodes…"); loadInfo(); return }; episodesTray(null) }
        else if (key.startsWith("m")) storyTray()
    }

    private fun card(w: Int, h: Int, img: String, top: String?, topColor: Int, done: Float): Pair<FrameLayout, View> {
        val f = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 12 * d; setColor(0xFF1B2030.toInt()) }
            clipToOutline = true
        }
        val iv = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP }
        if (img.isNotEmpty()) iv.load(img) { crossfade(150); size(w, h) }
        f.addView(iv, FrameLayout.LayoutParams(-1, -1))
        if (top != null) f.addView(TextView(this).apply {
            text = top; textSize = 11f; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(if (topColor == 0xFFFFFFFF.toInt()) 0xFF000000.toInt() else 0xFF1A1200.toInt())
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 6 * d; setColor(topColor) }
            setPadding((8 * d).toInt(), (3 * d).toInt(), (8 * d).toInt(), (3 * d).toInt())
        }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins((8 * d).toInt(), (8 * d).toInt(), 0, 0) })
        val line = View(this).apply { setBackgroundColor(0xFFE50914.toInt()) }
        if (done > 0f) f.addView(line, FrameLayout.LayoutParams((w * done.coerceIn(0.04f, 1f)).toInt(), (4 * d).toInt(), Gravity.BOTTOM or Gravity.START))
        return f to iv
    }

    private fun focusFrame(item: View, pic: View) {
        item.setOnFocusChangeListener { _, fo ->
            pic.foreground = if (fo) android.graphics.drawable.GradientDrawable().apply { cornerRadius = 12 * d; setColor(0); setStroke((3 * d).toInt(), TvUi.FOCUS) } else null
            item.animate().scaleX(if (fo) 1.06f else 1f).scaleY(if (fo) 1.06f else 1f).setDuration(ms(110)).start()
        }
    }

    private fun trayRoot(): Pair<FrameLayout, LinearLayout> {
        val root = FrameLayout(this).apply { isClickable = true }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xD9000000.toInt(), 0xF5000000.toInt()))
            setPadding((40 * d).toInt(), (80 * d).toInt(), (40 * d).toInt(), (28 * d).toInt())
        }
        root.addView(box, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        return root to box
    }

    private var trayView: View? = null
    private var trayChips: ViewGroup? = null
    private var trayChip: View? = null
    private var trayCard: View? = null

    private fun episodesTray(season0: String?) {
        val se = seasons
        if (se == null || se.isEmpty()) { toastS("Loading the episodes…"); loadInfo(); return }
        val cur = se.entries.firstOrNull { (_, l) -> l.any { "e${it.id}" == key } }?.key
        val s = season0 ?: cur ?: se.keys.first()
        val list = se[s] ?: return
        val lastId = se.values.lastOrNull { it.isNotEmpty() }?.lastOrNull()?.id
        val (root, box) = trayRoot()
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply { text = nameOf(title); textSize = 20f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, -2, 1f))
        // the seasons: a chip each, the one shown white
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding((8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt()); clipChildren = false; clipToPadding = false }
        for (sn in se.keys) {
            val c = TextView(this).apply { text = "Season $sn"; isFocusable = true; isClickable = true }
            pillStyle(c); c.isFocusable = true
            if (sn == s) c.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 30 * d; setColor(0x59FFFFFF); setStroke((1 * d).toInt(), 0xFFFFFFFF.toInt()) }
            c.setOnClickListener { if (sn != s) { popMenu(); episodesTray(sn) } }
            chips.addView(c, LinearLayout.LayoutParams(-2, -2).apply { marginStart = (8 * d).toInt() })
            if (sn == s) trayChip = c
        }
        val chipScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipChildren = false; clipToPadding = false; addView(chips) }
        head.clipChildren = false; head.clipToPadding = false
        head.addView(chipScroll, LinearLayout.LayoutParams(-2, -2))
        box.addView(head)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding((6 * d).toInt(), (16 * d).toInt(), (6 * d).toInt(), (8 * d).toInt()); clipChildren = false; clipToPadding = false }
        val w = (196 * d).toInt(); val h = w * 9 / 16
        var first: View? = null
        for (ep in list) {
            val k = "e${ep.id}"
            val now = k == key
            val done = Resume.done(k)
            val pos = if (now) player.currentPosition else Resume.get(k)
            val dur = if (now) player.duration else Resume.dur(k)
            val frac = when { done -> 1f; dur > 0 && pos > 0 -> pos.toFloat() / dur; else -> 0f }
            val badge = when { now -> "NOW"; ep.id == lastId -> "LAST EPISODE"; else -> null }
            val (pic, _) = card(w, h, ep.image.ifEmpty { poster }, badge, if (now) 0xFFFFFFFF.toInt() else 0xFFE9B949.toInt(), frac)
            val item = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isFocusable = true; isClickable = true }
            item.addView(pic, LinearLayout.LayoutParams(w, h))
            item.addView(TextView(this).apply { text = "E${ep.num}"; textSize = 15f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, (8 * d).toInt(), 0, 0) })
            item.addView(TextView(this).apply {
                text = when { now -> fmt(pos) + " / " + (if (dur > 0) fmt(dur) else "…"); done -> "✓  Watched"; pos > 0 && dur > 0 -> fmt(dur - pos) + " left"; else -> ep.duration.ifEmpty { ep.title.substringAfterLast(" - ").take(30) } }
                textSize = 13f; setTextColor(0xA6FFFFFF.toInt()); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(w, -2))
            focusFrame(item, pic)
            item.setOnClickListener { if (now) { closeMenus(); player.play() } else playEpisode(s, ep) }
            row.addView(item, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (16 * d).toInt() })
            if (now || first == null) first = item
        }
        val scroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipChildren = false; clipToPadding = false; addView(row) }
        box.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        pushMenu(root)
        trayView = root; trayChips = chips; trayCard = first
        val f = first
        root.post { f?.requestFocus(); f?.let { v -> scroll.smoothScrollTo((v.left - (80 * d).toInt()).coerceAtLeast(0), 0) } }
    }

    /** another episode from the tray: it plays here, and the ones after it follow */
    private fun playEpisode(s: String, ep: Episode) {
        val se = seasons ?: return
        val name = nameOf(title)
        val flat = se.flatMap { (sn, l) -> l.map { sn to it } }
        val i = flat.indexOfFirst { it.second.id == ep.id }
        save(); closeMenus(); closeNext(); hideSkip()
        url = Vod.episodeUrl(ep.id, ep.ext); title = "$name · S$s E${ep.num}"; key = "e${ep.id}"
        nextUrls.clear(); nextTitles.clear(); nextKeys.clear()
        flat.drop(i + 1).take(40).forEach { (s2, e2) -> nextUrls += Vod.episodeUrl(e2.id, e2.ext); nextTitles += "$name · S$s2 E${e2.num}"; nextKeys += "e${e2.id}" }
        printBegin()
        view.findViewById<View>(R.id.tm_next)?.alpha = 1f
        load(url, Resume.get(key).takeIf { !Resume.done(key) } ?: 0)
        creditsAsked = false; nextOff = false
        toastS(title)
    }

    /** a film: its story, year, kind, cast, and other films of its group */
    private fun storyTray() {
        val j = movieJson
        val (root, box) = trayRoot()
        box.addView(TextView(this).apply { text = nameOf(title); textSize = 22f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        VodInfo.line(j, false, "").takeIf { it.isNotBlank() }?.let { l -> box.addView(TextView(this).apply { text = l; textSize = 15f; setTextColor(0xFFE9B949.toInt()); setPadding(0, (4 * d).toInt(), 0, 0) }) }
        VodInfo.plot(j).takeIf { it.isNotBlank() }?.let { p -> box.addView(TextView(this).apply { text = p; textSize = 15f; setTextColor(0xE6FFFFFF.toInt()); maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, (10 * d).toInt(), 0, 0); textDirection = View.TEXT_DIRECTION_FIRST_STRONG; textAlignment = View.TEXT_ALIGNMENT_VIEW_START }, LinearLayout.LayoutParams((620 * d).toInt().coerceAtMost(resources.displayMetrics.widthPixels - (80 * d).toInt()), -2)) }
        VodInfo.cast(j).takeIf { it.isNotEmpty() }?.let { c -> box.addView(TextView(this).apply { text = c; textSize = 13f; setTextColor(0xB3FFFFFF.toInt()); maxLines = 2; setPadding(0, (8 * d).toInt(), 0, 0) }) }
        val more = TextView(this).apply { text = "More like this"; textSize = 16f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0, (18 * d).toInt(), 0, (10 * d).toInt()); visibility = View.GONE }
        box.addView(more)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding((6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt()); clipChildren = false; clipToPadding = false }
        val scroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipChildren = false; clipToPadding = false; addView(row) }
        box.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        root.isFocusable = true
        pushMenu(root)
        root.post { root.requestFocus() }
        val cat = j?.optJSONObject("movie_data")?.optString("category_id")?.takeIf { it.isNotBlank() } ?: return
        if (People.kid && People.vod(try { Vod.cats(false) } catch (e: Exception) { emptyList() }, false).none { it.id == cat }) return
        val me = key.drop(1).toIntOrNull() ?: 0
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { try { Vod.list(false, cat) } catch (e: Exception) { emptyList() } }.filter { it.id != me }.take(14)
            if (items.isEmpty() || menus.lastOrNull() !== root) return@launch
            more.visibility = View.VISIBLE
            val w = (104 * d).toInt(); val h = w * 3 / 2
            var first: View? = null
            for (mv in items) {
                val (pic, _) = card(w, h, mv.poster, null, 0, 0f)
                val item = LinearLayout(this@PlayerActivity).apply { orientation = LinearLayout.VERTICAL; isFocusable = true; isClickable = true }
                item.addView(pic, LinearLayout.LayoutParams(w, h))
                item.addView(TextView(this@PlayerActivity).apply { text = Vod.shown(mv.name); textSize = 12f; setTextColor(0xD9FFFFFF.toInt()); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, (6 * d).toInt(), 0, 0) }, LinearLayout.LayoutParams(w, -2))
                focusFrame(item, pic)
                item.setOnClickListener {
                    startActivity(android.content.Intent(this@PlayerActivity, VodDetailActivity::class.java).putExtra("t0", android.os.SystemClock.uptimeMillis())
                        .putExtra("series", false).putExtra("id", mv.id).putExtra("name", mv.name).putExtra("poster", mv.poster).putExtra("ext", mv.ext))
                    save(); finish()
                }
                row.addView(item, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (14 * d).toInt() })
                if (first == null) first = item
            }
            first?.requestFocus()
        }
    }

    // ---- the next episode, card A (owner, 16 Dec 2026): its picture with a round count, S4 E9, the series, Play now ----
    private class Ring(c: android.content.Context) : View(c) {
        var frac = 1f; var label = ""
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val oval = android.graphics.RectF()
        override fun onDraw(cv: android.graphics.Canvas) {
            val w = width.toFloat(); val st = w * 0.09f
            p.style = android.graphics.Paint.Style.FILL; p.color = 0x99000000.toInt(); cv.drawCircle(w / 2, w / 2, w / 2, p)
            p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = st; p.color = 0x40FFFFFF; cv.drawCircle(w / 2, w / 2, w / 2 - st, p)
            p.color = 0xFFFFFFFF.toInt(); p.strokeCap = android.graphics.Paint.Cap.ROUND
            oval.set(st, st, w - st, w - st); cv.drawArc(oval, -90f, 360f * frac.coerceIn(0f, 1f), false, p)
            p.style = android.graphics.Paint.Style.FILL; p.textSize = w * (if (label.length > 2) 0.28f else 0.38f); p.textAlign = android.graphics.Paint.Align.CENTER
            p.typeface = android.graphics.Typeface.DEFAULT_BOLD
            cv.drawText(label, w / 2, w / 2 - (p.descent() + p.ascent()) / 2, p)
        }
    }
    private var ring: Ring? = null

    private fun tickRing(leftMs: Long) {
        val r = ring ?: return
        if (nextBox != null) return
        val sec = (leftMs / 1000).coerceAtLeast(0)
        r.frac = leftMs / offer.toFloat(); r.label = "$sec"; r.invalidate()
        // the title and the time come up in the same corner: the line steps down for them
        if (small) skipBtn?.translationY = if (barShown) 86 * d else 0f
    }

    // ---- the next episode as one small line in the top corner, the last minute, off the picture and the subtitles
    // (owner, 29 Dec 2026, as on the Samsung). Settings › Movies and Series › Next episode brings the card of before back
    private val small get() = App.prefs.getString("next_style", "line") != "card"
    private val offer get() = if (small) 60_000L else 119_000L
    private fun nextLine() {
        if (nextUrls.isEmpty() || skipBtn != null || nextBox != null || menus.isNotEmpty()) return
        val nt = nextTitles.getOrNull(0) ?: ""
        fun words(t: String, color: Int, bold: Boolean) = TextView(this).apply { text = t; textSize = 14f; setTextColor(color); maxLines = 1; if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD) }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isFocusable = true; isClickable = true
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20 * d; setColor(0xCC0C1018.toInt()) }
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            setPadding((5 * d).toInt(), (5 * d).toInt(), (6 * d).toInt(), (5 * d).toInt())
            setOnClickListener { creditsAsked = true; playNext() }
        }
        val r = Ring(this)
        row.addView(r, LinearLayout.LayoutParams((28 * d).toInt(), (28 * d).toInt()))
        row.addView(words("Next episode", 0xFFFFFFFF.toInt(), true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = (8 * d).toInt() })
        row.addView(words(seOf(nt).replace(" · ", " "), 0xFFC3C8D0.toInt(), false), LinearLayout.LayoutParams(-2, -2).apply { marginStart = (6 * d).toInt() })
        row.addView(words(if (isTouch) "▶" else "OK", 0xFF0B0E14.toInt(), true).apply {
            gravity = Gravity.CENTER; background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 13 * d; setColor(0xFFF2C230.toInt()) }; setPadding((11 * d).toInt(), (3 * d).toInt(), (11 * d).toInt(), (3 * d).toInt())
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = (10 * d).toInt() })
        row.alpha = 0f
        (window.decorView as ViewGroup).addView(row, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, (27 * d).toInt(), (32 * d).toInt(), 0) })
        row.animate().alpha(1f).setDuration(ms(220)).start()
        ring = r; skipBtn = row; skipMain = row; skipIsNext = true; row.requestFocus(); applyDim()
    }

    /** auto = the episode ended (or its credits began): the next one starts after a 10 s count; else the last two
     *  minutes: the card waits, OK goes on, Back takes it away */
    private fun nextCard(auto: Boolean) {
        if (nextUrls.isEmpty()) { if (auto) finish(); return }
        if (auto) { hideSkip(); closeNext() } else if (skipBtn != null || nextBox != null || menus.isNotEmpty()) return
        val nk = nextKeys.getOrNull(0) ?: ""; val nt = nextTitles.getOrNull(0) ?: ""
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 18 * d; setColor(0xE0101218.toInt()); setStroke((1 * d).toInt(), 0x24FFFFFF) }
            setPadding((12 * d).toInt(), (12 * d).toInt(), (20 * d).toInt(), (12 * d).toInt())
            elevation = 12 * d
        }
        val pw = (150 * d).toInt(); val ph = pw * 9 / 16
        val pic = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 10 * d; setColor(0xFF1B2030.toInt()) }; clipToOutline = true
        }
        val iv = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP }
        (epImg[nk]?.takeIf { it.isNotBlank() } ?: poster).takeIf { it.isNotEmpty() }?.let { iv.load(it) { crossfade(150); size(pw, ph) } }
        pic.addView(iv, FrameLayout.LayoutParams(-1, -1))
        val r = Ring(this).apply { label = if (auto) "10" else "" }
        pic.addView(r, FrameLayout.LayoutParams((38 * d).toInt(), (38 * d).toInt(), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, (6 * d).toInt(), (6 * d).toInt()) })
        card.addView(pic, LinearLayout.LayoutParams(pw, ph))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((16 * d).toInt(), 0, 0, 0) }
        col.addView(TextView(this).apply { text = "NEXT EPISODE"; textSize = 11f; letterSpacing = 0.15f; setTextColor(0xFF9AA3B2.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        col.addView(TextView(this).apply { text = seOf(nt).replace(" · ", " ").ifEmpty { nt }; textSize = 20f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD); maxLines = 1 })
        col.addView(TextView(this).apply { text = nameOf(nt); textSize = 13f; setTextColor(0xFFC3C8D0.toInt()); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams((210 * d).toInt(), -2))
        val play = pill("Play now", R.drawable.ic_tv_play) { if (!auto) creditsAsked = true; playNext() }
        play.textSize = 15f; play.setPadding((18 * d).toInt(), (8 * d).toInt(), (18 * d).toInt(), (8 * d).toInt())
        col.addView(play, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (10 * d).toInt() })
        card.addView(col)
        card.alpha = 0f; card.translationY = 18 * d
        (window.decorView as ViewGroup).addView(card, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, (36 * d).toInt(), (44 * d).toInt()) })
        card.animate().alpha(1f).translationY(0f).setDuration(ms(220)).start()
        ring = r
        if (auto) {
            nextBox = card; applyDim(); play.requestFocus()
            // Settings › Movies and Series › Play the next episode by itself: off, the card waits for OK
            if (App.raw.getBoolean("autonext", true)) nextJob = lifecycleScope.launch {
                for (left in 10 downTo 1) { r.frac = left / 10f; r.label = "$left"; r.invalidate(); delay(1000) }
                playNext()
            } else { r.label = ""; r.frac = 1f }
        } else {
            skipBtn = card; skipMain = play; skipIsNext = true; play.requestFocus()
        }
    }

    // the small window (phones and tablets) opens from the options only (Pip.kt); closed with its ✕: this screen ends
    override fun onPictureInPictureModeChanged(pip: Boolean, cfg: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(pip, cfg)
        view.useController = !pip
        if (pip) view.hideController()
        else { Pip.left(this); if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) { save(); finish() } }
    }
    private val inPip get() = android.os.Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode
    override fun onPause() { super.onPause(); save(); introPrint.checkpoint(false); if (!inPip) player.pause() }
    // the small window closed: stopped (while it is open the screen is only paused, not stopped)
    override fun onStop() { super.onStop(); player.pause(); Sync.soon(); try { session?.isActive = false } catch (e: Exception) {} }

    /** the admin site shows what is playing (only while it plays) */
    private fun tellNow() {
        if (!player.isPlaying && player.playbackState != androidx.media3.common.Player.STATE_BUFFERING) return
        Device.now(when { key.startsWith("e") -> "series"; key.startsWith("m") -> "movie"; key.startsWith("r") -> "recording"; else -> "video" }, title)
    }
    override fun onDestroy() { super.onDestroy(); Device.nowStop(); introPrint.checkpoint(true); try { session?.release() } catch (e: Exception) {}; session = null; player.release() }

    // ---- Bluetooth earbuds (owner, 4 Dec 2026: Huawei FreeClip, a double tap = pause / play): their play / pause
    // reaches the app through a media session, only while a movie or an episode is on screen (never in Live TV) ----
    private var session: android.media.session.MediaSession? = null
    private fun sessionState() {
        val s = session ?: return
        try {
            s.setPlaybackState(android.media.session.PlaybackState.Builder()
                .setActions(android.media.session.PlaybackState.ACTION_PLAY or android.media.session.PlaybackState.ACTION_PAUSE or android.media.session.PlaybackState.ACTION_PLAY_PAUSE)
                .setState(if (player.isPlaying) android.media.session.PlaybackState.STATE_PLAYING else android.media.session.PlaybackState.STATE_PAUSED, player.currentPosition, if (player.isPlaying) 1f else 0f)
                .build())
        } catch (e: Exception) {}
    }
    private fun sessionUp() {
        if (session != null) { try { session?.isActive = true } catch (e: Exception) {}; sessionState(); return }
        try {
            val s = android.media.session.MediaSession(this, "saudi1-vod")
            s.setCallback(object : android.media.session.MediaSession.Callback() {
                override fun onPlay() { player.play(); view.showController() }
                override fun onPause() { player.pause(); view.showController() }
                override fun onMediaButtonEvent(i: android.content.Intent): Boolean {
                    @Suppress("DEPRECATION") val k = i.getParcelableExtra<KeyEvent>(android.content.Intent.EXTRA_KEY_EVENT) ?: return super.onMediaButtonEvent(i)
                    if (k.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k.keyCode == KeyEvent.KEYCODE_HEADSETHOOK ||
                        k.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || k.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                        if (k.action == KeyEvent.ACTION_DOWN && k.repeatCount == 0) {
                            when (k.keyCode) {
                                KeyEvent.KEYCODE_MEDIA_PLAY -> player.play()
                                KeyEvent.KEYCODE_MEDIA_PAUSE -> player.pause()
                                else -> if (player.isPlaying) player.pause() else player.play()
                            }
                            view.showController()
                        }
                        return true
                    }
                    return super.onMediaButtonEvent(i)
                }
            })
            s.isActive = true; session = s; sessionState()
        } catch (e: Exception) {}
    }
    override fun onStart() { super.onStart(); if (::player.isInitialized) sessionUp() }
}
