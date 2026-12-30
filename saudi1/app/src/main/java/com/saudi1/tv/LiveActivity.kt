package com.saudi1.tv

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@SuppressLint("SetTextI18n", "NotifyDataSetChanged")
class LiveActivity : BaseActivity() {
    private lateinit var playerView: PlayerView
    private lateinit var player: ExoPlayer
    private lateinit var groupsRv: RemoteList
    private lateinit var channelsRv: RemoteList
    private lateinit var groupsPanel: View
    private lateinit var browse: View
    private lateinit var rightCol: View
    private lateinit var channelCol: View
    private lateinit var previewBox: View
    private lateinit var banner: View
    private lateinit var fullClock: TextView
    private lateinit var epgPanel: View
    private lateinit var epgList: RemoteList
    private lateinit var toastV: TextView
    /** over the picture, in its own place and size: a match screen drawn here, the reason why nothing plays, and the last
     *  picture of a channel that comes out of Multiview */
    private lateinit var over: FrameLayout
    private val why by lazy { Why(this) }
    private val board by lazy { BoardView(this) }
    private lateinit var still: ImageView
    private lateinit var listener: Player.Listener
    /** this screen's own player, resting while a channel out of Multiview plays on Multiview's */
    private var spare: ExoPlayer? = null

    private var group: Group? = null
    private var playing: Channel? = null
    /** the group the channel on the screen was put on from, and the channel as the viewer chose it (a slow line may play
     *  another copy of it): where the list comes back to (backToPlaying) */
    private var playedIn: String? = null
    private var chosen: Channel? = null
    private var previous: Channel? = null
    private var focused: Channel? = null
    private var full = false
    private var overlay = false      // full screen with the channel list over the picture (OK)
    private var infoJob: Job? = null
    private var bannerJob: Job? = null
    private var toastJob: Job? = null
    private var overlayJob: Job? = null
    private var tries = 0
    private val playErrors = ArrayList<String>()   // this channel's failed tries, for the play report
    /** a report line without the login: password / token and user name blanked */
    private fun hide(t: String): String {
        var o = t.replace(Regex("token=[^&\\s]+"), "token=[T]")
        if (Prefs.pass.length >= 3) o = o.replace(Prefs.pass, "[P]")
        if (Prefs.user.length >= 3) o = o.replace(Prefs.user, "[U]")
        return o
    }
    private var usingHls = false
    private var playedId = 0
    private val time = Hours.f("h:mm")
    private val clockF get() = Hours.f("h:mm a")
    private val dayF = SimpleDateFormat("EEEE d MMMM", Locale.ENGLISH)

    private val groupAdapter = GroupAdapter()
    private val channelAdapter = ChannelAdapter()
    private val programAdapter = ProgramAdapter()
    private val guideAdapter = GuideAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        here = java.lang.ref.WeakReference(this)
        Pip.closeOther(this)
        setContentView(R.layout.activity_live)
        playerView = findViewById(R.id.player)
        groupsRv = findViewById(R.id.groups)
        channelsRv = findViewById(R.id.channels)
        groupsPanel = findViewById(R.id.groupsPanel)
        browse = findViewById(R.id.browse)
        rightCol = findViewById(R.id.rightCol)
        channelCol = findViewById(R.id.channelCol)
        previewBox = findViewById(R.id.previewBox)
        banner = findViewById(R.id.banner)
        fullClock = findViewById(R.id.fullClock)
        epgPanel = findViewById(R.id.epgPanel)
        epgList = findViewById(R.id.epgList)
        toastV = findViewById(R.id.toast)
        over = FrameLayout(this)
        still = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
        over.addView(still, FrameLayout.LayoutParams(-1, -1)); over.addView(board, FrameLayout.LayoutParams(-1, -1))
        over.addView(why.box, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        findViewById<ViewGroup>(R.id.root).addView(over, FrameLayout.LayoutParams(-1, -1)); toastV.bringToFront()
        board.changed = { clockShow() }
        clockPlace()

        // ▲▼ in these lists: RemoteList. A new press at the end goes round to the other end, a held one stops there
        groupsRv.round = true; groupsRv.adapter = groupAdapter
        channelsRv.round = true; channelsRv.adapter = channelAdapter
        // a list with nothing in it (Favorites): ◀ still opens the groups
        channelsRv.setOnKeyListener { _, k, e -> if (k == KeyEvent.KEYCODE_DPAD_LEFT && e.action == KeyEvent.ACTION_DOWN && channelsRv.isFocused) { openGroups(); true } else false }
        epgList.light = { it.itemView.findViewById<View>(R.id.row).requestFocus() }; epgList.adapter = guideAdapter
        findViewById<RecyclerView>(R.id.programs).apply {
            layoutManager = LinearLayoutManager(this@LiveActivity); adapter = programAdapter; isFocusable = false
        }

        // fast start for live TV: small buffers, play as soon as there is a second of video
        player = Players.make(this, live = true, offAir = true)
        playerView.player = player
        applyMode()
        listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { stillOff() }
            override fun onPlayerError(error: PlaybackException) {
                val c = playing ?: return
                // the provider sent its off-air file instead of the channel: the same channel from its next stream
                if (OffAir.isOffAir(error)) {
                    val played = playedId
                    android.util.Log.w("SAUDI", "off air: ${c.name} stream $played after ${android.os.SystemClock.elapsedRealtime() - zapAt}ms")
                    lifecycleScope.launch {
                        val to = withContext(Dispatchers.Default) { OffAir.next(c, played) }
                        if (playing !== c) return@launch
                        if (to != null) start(c) else why.start(error, live = true, own = false) { if (playing === c) { tries = 0; start(c) } }
                    }
                    return
                }
                // fell behind the live edge (HLS): jump back to live, no error for the viewer
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) { player.seekToDefaultPosition(); player.prepare(); return }
                // 1st: the same link again (a provider "500" is often a busy moment); 2nd: the channel's HLS link
                // (some channels are sent as HLS on the .ts address: "no extractor could read the stream"); then give up
                // the reason goes to the log only (owner, 25 Nov 2026: shown on screen in build 126 for the diagnosis, removed in 127)
                val why = error.errorCodeName + (generateSequence(error as Throwable?) { it.cause }.lastOrNull()?.let { " · " + it.javaClass.simpleName + ": " + (it.message ?: "").take(80) } ?: "")
                android.util.Log.w("SAUDI", "play error: $why")
                // what the server answered, for the admin site when the channel is given up (owner, 2 Dec 2026): the HTTP code and the address it came from, with no
                // login, password or token in it
                val http = generateSequence(error as Throwable?) { it.cause }.filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                val where = http?.dataSpec?.uri?.let { u -> (u.host ?: "") + (if (u.port > 0) ":" + u.port else "") + hide(u.path ?: "") } ?: ""
                playErrors.add(hide("$why${if (http != null) " · HTTP ${http.responseCode} at $where" else ""}"))
                when (tries++) {
                    0 -> { Api.forgetDirect(); lifecycleScope.launch { delay(300); if (playing === c) start(c) } }
                    1 -> lifecycleScope.launch { delay(500); if (playing === c) start(c, hls = !Hls.has(c.id)) }
                    else -> {
                        if (this@LiveActivity.why.first) Health.report("play", "PLAY ${Prefs.playlist} · ${c.name} (${c.id})\n" + playErrors.joinToString("\n"))
                        playErrors.clear()
                        // the reason on the picture, and again by itself after a while (owner, 29 Dec 2026)
                        this@LiveActivity.why.start(error, live = true, own = c.url.isNotEmpty()) { if (playing === c) { tries = 0; start(c) } }
                    }
                }
            }
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                applyMode()
                // the banner opened before the picture: its line gets the real quality as soon as it is known
                val c = playing ?: return
                if (banner.visibility == View.VISIBLE) findViewById<TextView>(R.id.bName).text = c.name + qualityTag()
            }
            override fun onPlaybackStateChanged(state: Int) {
                // every moment spent waiting after the picture started puts the viewer that much behind live
                if (state == Player.STATE_BUFFERING && player.currentPosition > 0) {
                    bufStart = android.os.SystemClock.elapsedRealtime()
                    android.util.Log.w("SAUDI", "wait: ${playing?.name} ahead=${player.bufferedPosition - player.currentPosition}ms speed=${player.playbackParameters.speed}")
                    slowLine()
                }
                if (state == Player.STATE_READY && bufStart > 0) android.util.Log.w("SAUDI", "wait over after ${android.os.SystemClock.elapsedRealtime() - bufStart}ms")
                if (state != Player.STATE_BUFFERING && bufStart > 0) { lag += android.os.SystemClock.elapsedRealtime() - bufStart; bufStart = 0 }
                if (state == Player.STATE_READY && zapAt > 0) {
                    // how long a channel takes to come (owner, 17 Nov 2026: "changing channels should be quicker")
                    android.util.Log.w("SAUDI", "zap: ${playing?.name} picture in ${android.os.SystemClock.elapsedRealtime() - zapAt}ms")
                    zapAt = 0
                }
                if (state == Player.STATE_READY) {
                    playErrors.clear(); why.clear()
                    // remember which link worked for this channel
                    playing?.let { c -> if (usingHls) Hls.add(c.id) else if (tries > 0) Hls.remove(c.id) }
                    tries = 0
                }
            }
        }
        player.addListener(listener)
        // phones / tablets: a tap on the picture shows the controls, a swipe ▲▼ changes channel, a tap in browse mode goes full screen
        if (isTouch) touchSetup() else playerView.setOnClickListener { if (!full) setFull(true) else if (overlay) hideOverlay() else showOverlay() }
        findViewById<View>(R.id.groupName).setOnClickListener { if (groupsPanel.visibility == View.VISIBLE) closeGroups() else openGroups() }

        // the preview box keeps 16:9 whatever the width (groups open / closed, phone / TV), and the picture follows it
        previewBox.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or, ob ->
            val want = (r - l) * 9 / 16
            if (want > 0 && v.layoutParams.height != want) { v.layoutParams.height = want; v.post { v.requestLayout() } }
            if (!full && (l != ol || t != ot || r != or || b != ob)) v.post { if (!full) place() }
        }
        findViewById<View>(R.id.root).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (!full) previewBox.post { if (!full) place() } }

        lifecycleScope.launch { while (isActive) { delay(1000); if (shifting) shiftLabel() } }
        lifecycleScope.launch {
            val clock = findViewById<TextView>(R.id.clock); val bClock = findViewById<TextView>(R.id.bClock)
            while (isActive) { val t = clockF.format(Date()); clock.text = t; bClock.text = t; fullClock.text = t; delay(5_000) }
        }
        lifecycleScope.launch { start() }
        // always close to live (.ts channels): with picture in reserve it plays 1.07x until it is back, the sound
        // keeps its pitch; far behind with nothing in reserve (a long hiccup) = the channel again, straight at live
        lifecycleScope.launch {
            while (isActive) {
                delay(1000)
                maybeBackUp()
                if (playing == null || usingHls || shifting || player.playbackState != Player.STATE_READY || !player.isPlaying) continue
                val ahead = player.bufferedPosition - player.currentPosition
                val fast = player.playbackParameters.speed > 1f
                if (fast) lag = (lag - 50).coerceAtLeast(0)
                // smooth first (owner, 9 Nov 2026: short freezes): what the provider sends ahead is KEPT as a reserve
                // (up to ~9 s) so its small gaps do not show; only more than that is caught up. Being a few seconds
                // behind live costs nothing, a spinner every few minutes does.
                // owner, 29 Nov 2026 ("buffer sometimes"): a bigger reserve — catch up only past 25 s ahead, down to 15 s
                val want = when { ahead > 25_000 -> 1.04f; fast && ahead > 15_000 -> 1.04f; else -> 1f }
                if (want != player.playbackParameters.speed) player.setPlaybackSpeed(want)
                // far behind after long stalls: back to live only when nothing is in reserve and it is really far (20 s),
                // not after a few short waits (a restart is itself a black moment)
                if (lag > 20_000 && ahead < 1_500) { lag = 0; playing?.let { start(it) } }
            }
        }
        // a picture that stops moving (the provider's stream stalls) starts again by itself
        lifecycleScope.launch {
            var last = -1L; var still = 0
            var frames = -1; var frozen = 0
            while (isActive) {
                delay(3000)
                val c = playing
                if (c == null || !player.playWhenReady || player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) { still = 0; last = -1; frames = -1; frozen = 0; continue }
                Device.now("live", c.name)
                val pos = player.currentPosition
                if (pos == last) { if (++still >= 3) { still = 0; last = -1; android.util.Log.w("SAUDI", "stalled: restart ${c.name}"); start(c); continue } } else still = 0
                last = pos
                // the sound goes on but the picture is stuck (the video decoder stopped): the clock still moves, so
                // watch the pictures shown instead — none for 6 s while playing = the channel again
                val n = player.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount } ?: -1
                if (player.isPlaying && player.videoFormat != null && n >= 0 && n == frames) {
                    if (++frozen >= 2) { frozen = 0; frames = -1; android.util.Log.w("SAUDI", "picture frozen: restart ${c.name}"); player.setPlaybackSpeed(1f); start(c); continue }
                } else frozen = 0
                frames = n
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Handover.coming = false
        if (takeBack()) return
        if (intent.getBooleanExtra("external", false)) external?.let { external = null; play(it); focused = it; setFull(true); return }
        if (intent.hasExtra("channel")) Api.byId[intent.getIntExtra("channel", 0)]?.let { tune(it) }
    }
    companion object {
        /** a channel of another playlist of the device (from Multiview), played full screen as it is */
        @JvmStatic var external: Channel? = null
        private var here: java.lang.ref.WeakReference<LiveActivity>? = null
        /** many accounts may use one connection only: the channel gives up its own before the provider is asked for the copy of a
         *  programme ("From the start", also out of the TV Guide). It comes back by itself when its screen does (onStart) */
        fun letGo() { here?.get()?.takeIf { !it.isDestroyed }?.run { try { if (shift != null) stopShift(); if (!usingLocal) player.stop() } catch (e: Exception) { } } }
    }

    /** a reminder: straight to the channel, full screen */
    override fun tuneTo(channel: Int) { Api.byId[channel]?.let { tune(it) } }

    private fun tune(c: Channel) {
        val g = Api.group(c.group) ?: group
        if (g != null && g !== group) showGroup(g, c)
        play(c); focused = c
        setFull(true)
    }

    private suspend fun start() {
        Handover.coming = false
        if (Api.groups.isEmpty()) withContext(Dispatchers.IO) {
            try { Api.load(cached = true) } catch (_: Exception) { }
            if (Api.groups.isEmpty()) try { Api.load(cached = false) } catch (_: Exception) { }
        }
        if (Api.groups.isEmpty()) { toast("Could not load the channels"); return }
        started = true; seen = Api.groups
        groupAdapter.show(Api.groups)
        fun ok(c: Channel?) = c?.takeIf { ch -> !Parental.isLocked(ch.group, Api.group(ch.group)?.name ?: "") }
        val asked = if (intent.hasExtra("channel")) ok(Api.byId[intent.getIntExtra("channel", 0)]) else null
        // a guide screen (Sports today) is never "the last channel": Live TV opens on the real channels
        val last = asked ?: ok(Api.byId[Prefs.lastChannel])?.takeIf { it.id > 0 && it.group != Api.DASH }
        val wantGroup = intent.getStringExtra("group")
        // the same channel can sit in two groups (Fox Weather: USA and FOX): the group the viewer watched it from
        // comes back, not the first group the channel is in (owner, 27 Nov 2026)
        val mine = Prefs.lastGroup.takeIf { gid -> gid != Api.DASH && last != null && Api.group(gid)?.channels?.any { it.id == last.id } == true }
        val g = Api.group(wantGroup ?: mine ?: asked?.group ?: last?.group ?: Prefs.lastGroup.takeIf { it != Api.DASH })?.takeIf { it.channels.isNotEmpty() && !Parental.isLocked(it.id, it.name) }
            ?: Api.groups.firstOrNull { it.id != Api.FAV && it.id != Api.ALL && it.id != Api.SEARCH && it.channels.isNotEmpty() } ?: Api.groups[0]
        showGroup(g, last)
        if (takeBack()) { }
        else if (intent.getBooleanExtra("external", false) && external != null) { val x = external!!; external = null; play(x); setFull(true) }
        else { last?.let { play(it) }; if (asked != null) setFull(true) }
        // today's event names (NBA, PPV...) change: fresh lists every 15 minutes while the screen is open
        while (true) {
            delay(15 * 60_000)
            val ok = withContext(Dispatchers.IO) { try { Api.load(cached = false) } catch (e: Exception) { false } }
            if (ok) refreshLists()
        }
    }

    /** back from Arrange (or Settings) with the lists cleared: build them again with the viewer's new order at once
     *  (owner, 22 Dec 2026: a channel moved in Arrange showed in its old place here, because this screen kept the lists
     *  it had when it opened) */
    private var started = false
    private var seen: List<Group>? = null   // the lists this screen shows (another screen may have built new ones)
    override fun onResume() {
        super.onResume()
        if (started && (Api.groups.isEmpty() || Api.groups !== seen)) lifecycleScope.launch {
            if (Api.groups.isEmpty()) withContext(Dispatchers.IO) { try { if (!Api.load(cached = true)) Api.load(cached = false) } catch (e: Exception) { } }
            if (Api.groups.isNotEmpty()) refreshLists()
        }
    }

    /** the lists were built again (every 15 minutes, back from Arrange, a new day's channels): shown at once, and the
     *  group and the channel that are lit stay lit, wherever they are now (owner, 25 Dec 2026: the light was gone) */
    private fun refreshLists() {
        val gs = Api.groups; if (gs.isEmpty() || carry >= 0 || pulling) return       // a favorite is being moved: after it
        seen = gs
        val gid = group?.id; val fid = focused?.id
        val litG = groupAdapter.items.getOrNull(groupsRv.lit)?.id
        groupsRv.keep({ groupAdapter.items.indexOfFirst { it.id == litG } }) { groupAdapter.show(gs) }
        if (fid != null) focused = Api.byId[fid] ?: focused
        playing = playing?.let { Api.byId[it.id] ?: it }
        val g = Api.group(gid) ?: return
        group = g
        if (searchQ != null) { searchRun(searchQ ?: ""); return }
        findViewById<TextView>(R.id.groupName).text = g.name
        findViewById<TextView>(R.id.groupCount).text = g.channels.size.toString()
        if (channelAdapter.same(g.channels)) channelAdapter.swap(g.channels)     // nothing new in this group: nothing moves
        else channelsRv.keep({ channelAdapter.items.indexOfFirst { it.id == fid } }) { channelAdapter.show(g.channels) }
        // back from another screen with nothing lit: the list takes the light again
        if (!full && currentFocus == null) focusChannel(focused)
    }

    /** [light] false: the list is not on the screen, it only takes its rows and its place */
    private fun showGroup(g: Group, select: Channel? = null, light: Boolean = true) {
        if (searchQ != null) endSearchBox()
        group = g
        // the guide screens (Sports today) are not a real group: Live TV opens on the normal channels next time
        if (g.id != Api.DASH) Prefs.lastGroup = g.id
        findViewById<TextView>(R.id.groupName).text = g.name
        findViewById<TextView>(R.id.groupCount).text = g.channels.size.toString()
        if (light) { channelAdapter.show(g.channels); focusChannel(select) }
        else channelsRv.keep({ g.channels.indexOfFirst { it.id == select?.id } }) { channelAdapter.show(g.channels) }
        groupAdapter.notifyDataSetChanged()     // the mark of the open group
    }

    /** The list back on the channel that is on the screen, in the group it was put on from (owner, 26 Dec 2026: "I am on
     *  Fox Soccer, I start looking for another channel, stop, hold Back and stay on Fox Soccer; when I press Back again
     *  the selection must be on Fox Soccer, not where I stopped looking"). Looked for in another group, the list opened
     *  on that group's first channel, and ▲▼ in full screen went on from there too. Done while the list is hidden
     *  ([light] false) and once more when it comes back. */
    private fun backToPlaying(light: Boolean) {
        val c = playing ?: return
        fun on(g: Group?): Pair<Group, Channel>? {
            if (g == null) return null
            val his = chosen?.id
            val ch = g.channels.firstOrNull { it.id == c.id } ?: g.channels.firstOrNull { it.id == his } ?: return null
            return Pair(g, ch)
        }
        val shown = if (searchQ == null) group else null
        val at = on(Api.group(playedIn)) ?: on(shown) ?: on(Api.group(c.group))
        if (at == null) { if (light) focusChannel(c); return }      // from another playlist (Multiview): in no group here
        val (g, ch) = at
        if (g.id != group?.id || searchQ != null) showGroup(g, ch, light) else if (light) focusChannel(ch)
        focused = ch
    }

    private fun focusChannel(c: Channel?) {
        channelsRv.jump(c?.let { s -> channelAdapter.items.indexOfFirst { it.id == s.id } }?.takeIf { it >= 0 } ?: 0)
    }

    /** The picture never changes size: it is always full screen and, in the list, only drawn smaller over the
     *  preview box (scale + move). Changing its real size made the TV rebuild the video surface each time, the lag
     *  going to full screen and back (owner, 17 and 18 Nov 2026). */
    private fun place() {
        // a phone is longer than its preview box: beside the list the picture's place is cut to the box's own shape, so nothing is
        // pressed together there (the picture itself keeps its size); a TV and the box have the same shape
        val root0 = findViewById<View>(R.id.root)
        val long = !full && previewBox.height > 0 && root0.height > 0 && root0.width.toFloat() / root0.height > 1.03f * previewBox.width / previewBox.height
        val wide = if (long) Math.round(root0.height * previewBox.width / previewBox.height.toFloat()) else ViewGroup.LayoutParams.MATCH_PARENT
        for (v in listOf(playerView, over)) {
            val lp = v.layoutParams as FrameLayout.LayoutParams
            if (lp.width != wide || lp.height != ViewGroup.LayoutParams.MATCH_PARENT || lp.leftMargin != 0 || lp.topMargin != 0) {
                lp.width = wide; lp.height = ViewGroup.LayoutParams.MATCH_PARENT
                lp.leftMargin = 0; lp.topMargin = 0
                v.layoutParams = lp
            }
        }
        playerView.pivotX = 0f; playerView.pivotY = 0f
        playerView.setBackgroundColor(if (full) 0xFF000000.toInt() else 0)       // beside a picture that is not as wide as the screen: black
        if (full) {
            playerView.scaleX = 1f; playerView.scaleY = 1f; playerView.translationX = 0f; playerView.translationY = 0f
        } else {
            val rootV = findViewById<View>(R.id.root)
            if (previewBox.width == 0 || previewBox.height == 0 || rootV.width == 0) { previewBox.post { place() }; return }
            val loc = IntArray(2); previewBox.getLocationInWindow(loc)
            val root = IntArray(2); rootV.getLocationInWindow(root)
            playerView.scaleX = previewBox.width / (if (long) wide else rootV.width).toFloat()
            playerView.scaleY = previewBox.height / rootV.height.toFloat()
            playerView.translationX = (loc[0] - root[0]).toFloat(); playerView.translationY = (loc[1] - root[1]).toFloat()
        }
        over.pivotX = 0f; over.pivotY = 0f; over.scaleX = playerView.scaleX; over.scaleY = playerView.scaleY
        over.translationX = playerView.translationX; over.translationY = playerView.translationY
        why.box.textSize = if (full) 22f else 34f       // beside the list the picture is about half as large
    }

    private fun play(c: Channel) {
        playedIn = if (searchQ == null) group?.id else c.group
        chosen = c
        if (playing?.id == c.id && playing?.url == c.url && player.playbackState != Player.STATE_IDLE) return
        val old = playing
        if (old != null && old.id != c.id) previous = old
        if (c.id > 0 && c.url.isEmpty()) { History.add(c.id); Prefs.lastChannel = c.id }
        playing = c
        why.clear()
        tries = 0; playErrors.clear(); if (c.id != loweredFor) stalls.clear()
        start(c)
        board.show(c, lifecycleScope)
        channelAdapter.items.indexOfFirst { it.id == old?.id }.takeIf { it >= 0 }?.let { channelAdapter.notifyItemChanged(it) }
        channelAdapter.items.indexOfFirst { it.id == c.id }.takeIf { it >= 0 }?.let { channelAdapter.notifyItemChanged(it) }
    }

    private var lag = 0L; private var bufStart = 0L
    private var backHeld = false
    private var backDown = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val backHold = Runnable {
        if (!backDown || full || isFinishing) return@Runnable
        backDown = false; backHeld = true
        groupsPanel.animate().cancel(); groupsPanel.visibility = View.GONE
        setFull(true)
    }
    private var zapAt = 0L

    // ---- the connection cannot carry this quality: after 3 waits in 2 minutes the channel goes to its next lighter
    // copy by itself (4K → FHD → HD → SD), once per channel; MENU › Quality goes back (Settings can turn this off)
    private val stalls = ArrayList<Long>()
    private var backTo: Channel? = null
    private var lowAt = 0L
    private val wentBack = HashSet<Int>()
    /** the better copy again, when the lighter one has played 5 minutes without a single wait */
    private fun maybeBackUp() {
        val up = backTo ?: return
        val c = playing ?: return
        if (c.id != loweredFor) { backTo = null; return }                       // the viewer moved on
        val now = android.os.SystemClock.elapsedRealtime()
        if (stalls.isNotEmpty()) { lowAt = now; stalls.clear(); return }           // a wait: the 5 minutes start again
        if (now - lowAt < 300_000) return
        backTo = null; wentBack.add(up.id); loweredFor = -1
        toast("Connection is better — back on ${up.name}")
        otherCopy(up)
    }
    private var loweredFor = -1
    private fun tier(n: String): Int { val u = n.uppercase(); return when {
        Regex("\\b(8K|4K|UHD|2160P?|3840P?|RAW)\\b").containsMatchIn(u) -> 4; Regex("\\b(FHD|1080P?)\\b").containsMatchIn(u) -> 3
        Regex("\\b(SD|LQ|LOW|LITE|480P?|576P?)\\b").containsMatchIn(u) -> 1; else -> 2 } }
    private fun slowLine() {
        val c = playing ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        stalls.add(now); stalls.removeAll { now - it > 120_000 }
        if (!App.prefs.getBoolean("auto_quality", true) || c.id <= 0 || loweredFor == c.id) return
        if (stalls.size < 3) return
        stalls.clear()
        val mine = tier(c.name)
        val lower = Api.qualities(c).filter { it.id != c.id && tier(it.name) < mine }.maxByOrNull { tier(it.name) } ?: return
        loweredFor = lower.id
        // it goes back up by itself after 5 clean minutes — once; if that does not hold, it stays on the lighter copy
        backTo = if (c.id in wentBack) null else c; lowAt = now
        toast("Slow connection — now on ${lower.name}")
        otherCopy(lower)
    }
    /** the app's own change to another copy of the channel: the viewer's list stays where he is in it (it went to the
     *  copy's group under his hands) */
    private fun otherCopy(p: Channel) {
        val from = playedIn; val his = chosen
        play(p)
        playedIn = from; chosen = his
        if (full && !overlay) showBanner()
    }

    private fun start(c: Channel, hls: Boolean = Hls.has(c.id), noShift: Boolean = false) {
        stopShift(); why.off(); ownAgain(); stillOff()
        zapAt = android.os.SystemClock.elapsedRealtime()
        // a channel switched off at the provider plays from another stream of the same channel (OffAir)
        playedId = if (c.url.isEmpty()) OffAir.streamFor(c.id) else c.id
        // the channel that is recording plays from the recording's own connection (no second one to the provider)
        val local = Recorder.localFor(c.id)
        usingLocal = local != null
        val u = local ?: if (playedId == c.id) Api.streamUrl(c) else Api.streamUrl(Channel(playedId, c.num, c.name, c.logo, c.epgId, c.group))
        usingHls = local == null && hls && u.endsWith(".ts")
        // HLS: the player itself stays 6 s from live, a little faster / slower to keep there
        val liveCfg = MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(6_000).setMinOffsetMs(3_000).setMaxOffsetMs(20_000)
            .setMinPlaybackSpeed(0.97f).setMaxPlaybackSpeed(1.06f).build()
        player.setMediaItem(if (usingHls) MediaItem.Builder().setUri(u.removeSuffix(".ts") + ".m3u8")
            .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8).setLiveConfiguration(liveCfg).build() else MediaItem.fromUri(u))
        lag = 0; bufStart = 0
        player.setPlaybackSpeed(1f)
        player.prepare()
        player.playWhenReady = true
    }

    // ======================= into Multiview and back (owner, 29 Dec 2026) =======================
    // The channel goes on with its player (Handover). What cannot: a channel paused or behind live, one that is being
    // recorded, a listing screen; those start in Multiview as they always did.
    private fun toMultiview() {
        val c = playing
        val go = Intent(this, MultiviewActivity::class.java).putExtra("channel", c?.id ?: -1)
        val can = Handover.into && c != null && !why.on && !board.up && !shifting && !usingLocal && Recorder.current == null && player.isPlaying && player.playbackState == Player.STATE_READY &&
            (c.id > 0 || c.url.isNotEmpty() && c.group != Api.DASH) && (playedId == c.id || c.url.isNotEmpty())
        if (!can) { startActivity(go); return }
        picture { b ->
            if (isFinishing || isDestroyed || playing !== c || !player.isPlaying) { startActivity(go); return@picture }
            val p = player
            p.removeListener(listener)
            val mine = spare == null
            // this screen keeps a player of its own for later: the resting one, or a new one (nothing is loaded in it)
            val next = spare ?: Players.make(this, live = true, offAir = true).also { it.addListener(listener) }
            spare = null
            if (b != null) { still.setImageBitmap(b); still.visibility = View.VISIBLE }
            Handover.put(Handover.Show(p, c!!, b, mine, playerView))
            player = next
            startActivity(go)
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
    }

    /** the picture as it is now, half as large; null when the TV cannot give it */
    private fun picture(got: (android.graphics.Bitmap?) -> Unit) {
        val v = playerView.videoSurfaceView as? android.view.SurfaceView
        if (v == null || android.os.Build.VERSION.SDK_INT < 24 || v.width < 2 || !v.holder.surface.isValid) { got(null); return }
        var told = false; fun tell(b: android.graphics.Bitmap?) { if (!told) { told = true; got(b) } }
        try {
            val b = android.graphics.Bitmap.createBitmap((v.width / 2).coerceAtLeast(2), (v.height / 2).coerceAtLeast(2), android.graphics.Bitmap.Config.ARGB_8888)
            android.view.PixelCopy.request(v, b, { r -> tell(if (r == android.view.PixelCopy.SUCCESS) b else null) }, handler)
            handler.postDelayed({ tell(null) }, 250)
        } catch (e: Exception) { tell(null) }
    }

    /** out of Multiview: what played there goes on here as the whole picture. True = there was something */
    private fun takeBack(): Boolean {
        val s = Handover.take() ?: return false
        val p = s.player; val c = Api.byId[s.channel.id]?.takeIf { it.url == s.channel.url && it.name == s.channel.name } ?: s.channel
        stopShift(); why.clear(); player.removeListener(listener)
        val rest = player
        s.onto(playerView); player = p
        if (s.standard) { spare?.release(); spare = null; rest.release() }       // its own player came home
        else if (spare != null) rest.release() else { rest.addListener(listener); spare = rest }
        if (s.still != null) { still.setImageBitmap(s.still); still.visibility = View.VISIBLE; handler.postDelayed({ stillOff() }, 1500) }
        p.volume = 1f; p.audioAttributes.let { p.setAudioAttributes(it, true) }
        p.addListener(listener); applyMode()
        val old = playing
        playedIn = group?.takeIf { g -> searchQ == null && g.channels.any { it.id == c.id } }?.id ?: c.group
        chosen = c; if (old != null && old.id != c.id) previous = old
        if (c.id > 0 && c.url.isEmpty()) { History.add(c.id); Prefs.lastChannel = c.id }
        playing = c; focused = c; tries = 0; playErrors.clear(); stalls.clear(); lag = 0; bufStart = 0; zapAt = 0
        usingHls = false; usingLocal = false; playedId = c.id
        board.show(c, lifecycleScope)
        for (x in listOf(old, c)) channelAdapter.items.indexOfFirst { it.id == x?.id }.takeIf { it >= 0 }?.let { channelAdapter.notifyItemChanged(it) }
        p.playWhenReady = true
        setFull(true, now = true)
        if (s.still != null && !Handover.dark(s.still)) handler.postDelayed({ cameAlong(p, c, false) }, 2500)
        return true
    }
    /** did the picture come over with its channel? Looked at twice; black both times = started here, as before */
    private fun cameAlong(p: ExoPlayer, c: Channel, again: Boolean) {
        if (isFinishing || isDestroyed || player !== p || playing !== c || !p.isPlaying || android.os.Build.VERSION.SDK_INT < 24) return
        val v = playerView.videoSurfaceView as? android.view.SurfaceView ?: return
        if (!v.holder.surface.isValid) return
        val b = android.graphics.Bitmap.createBitmap(32, 18, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            android.view.PixelCopy.request(v, b, { r ->
                val black = r == android.view.PixelCopy.ERROR_SOURCE_NO_DATA || r == android.view.PixelCopy.SUCCESS && Handover.lost(b)
                if (black && player === p && playing === c) {
                    if (!again) handler.postDelayed({ cameAlong(p, c, true) }, 900)
                    else { Handover.bad("mv_out_bad"); tries = 0; start(c) }
                }
            }, handler)
        } catch (e: Exception) { }
    }
    /** the channel after one that came out of Multiview plays on this screen's own player again */
    private fun ownAgain() {
        val o = spare ?: return
        spare = null
        val g = player; g.removeListener(listener)
        playerView.player = o; player = o
        g.release(); applyMode()
    }
    private fun stillOff() { if (still.visibility != View.GONE) { still.visibility = View.GONE; still.setImageDrawable(null) } }

    // ======================= Timeshift (owner, 16 Dec 2026) =======================
    // Pause the channel, go back, LIVE again: TimeShift keeps the channel on the device while it plays from there.
    // Off (the default): Pause starts it at that moment. On (Options › Timeshift): from the moment the channel opens.
    private var shift: TimeShift? = null
    private var shifting = false
    private var shiftJob: Job? = null
    private var shiftTv: TextView? = null
    private val shiftAlways get() = false   // Timeshift taken out (owner, 16 Dec 2026)
    private fun canShift(c: Channel) = c.url.isEmpty()

    private fun stopShift() {
        shiftJob?.cancel(); shiftJob = null
        shift?.stop(); shift = null; shifting = false
        shiftTv?.visibility = View.GONE
    }

    private fun liveSrc(c: Channel): String = Recorder.localFor(c.id)
        ?: if (playedId == c.id || playedId == 0) Api.streamUrl(c) else Api.streamUrl(Channel(playedId, c.num, c.name, c.logo, c.epgId, c.group))

    /** the channel from the device's copy; paused = stays on its first second until Play */
    private fun playShift(c: Channel, src: String, paused: Boolean) {
        shift?.stop()
        val s = TimeShift.open(this, src); shift = s; shifting = true
        shiftJob = lifecycleScope.launch {
            var waited = 0
            while (!s.ready && !s.failed && waited < 15_000) { delay(150); waited += 150 }
            if (shift !== s || playing !== c) return@launch
            if (!s.ready) { stopShift(); toast("Timeshift could not start on this channel"); start(c, noShift = true); return@launch }
            player.setMediaItem(MediaItem.Builder().setUri(s.uri).setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(5_000).setMinOffsetMs(2_000)
                    .setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build()).build())
            if (paused) player.seekTo(0)
            player.prepare()
            player.playWhenReady = !paused
            shiftLabel()
        }
    }

    private fun pauseLive() {
        val c = playing ?: return
        if (shifting || !canShift(c)) { player.pause(); shiftLabel(); return }
        // the one connection moves to the copy: the picture stops on this second and the channel keeps coming in
        player.stop()
        playShift(c, liveSrc(c), paused = true)
        toast("Paused · the channel keeps coming in on this TV")
    }
    private fun playLive() { player.play(); shiftLabel() }

    private fun behindMs(): Long {
        if (!shifting) return 0
        val d = player.duration; if (d <= 0) return 0
        return (d - player.currentPosition - 5_000).coerceAtLeast(0)
    }

    private fun seekShift(ms: Long) {
        if (!shifting) { if (ms < 0) toast("Pause first (or turn Timeshift on in Options) to go back"); return }
        val d = player.duration
        player.seekTo((player.currentPosition + ms).coerceIn(0, if (d > 0) (d - 5_000).coerceAtLeast(0) else Long.MAX_VALUE))
        shiftLabel()
    }

    private fun goLive() { if (shifting) { player.seekToDefaultPosition(); player.play(); shiftLabel(); toast("LIVE") } }

    private fun fmtMs(ms: Long): String { val t = ms / 1000; return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60) }

    /** on the picture while paused or behind: "⏸  −05:32" */
    private fun shiftLabel() {
        val behind = behindMs()
        val show = shifting && full && (!player.playWhenReady || behind > 8_000)
        if (!show) { shiftTv?.visibility = View.GONE; return }
        val tv = shiftTv ?: TextView(this).apply {
            textSize = 17f; setTextColor(0xFFFFFFFF.toInt()); typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = px(10f).toFloat(); setColor(0xB3000000.toInt()) }
            setPadding(px(14f), px(8f), px(14f), px(8f))
        }.also { (window.decorView as ViewGroup).addView(it, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.START).apply { setMargins(px(28f), px(24f), 0, 0) }); shiftTv = it }
        tv.text = "−" + fmtMs(behind) + "   ·   ▼  LIVE"
        tv.compoundDrawablePadding = px(10f)
        tv.setCompoundDrawablesRelativeWithIntrinsicBounds(if (!player.playWhenReady) R.drawable.ic_tv_pause else R.drawable.ic_tv_rew, 0, 0, 0)
        tv.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt())
        tv.visibility = View.VISIBLE; tv.bringToFront()
    }

    private fun tsAvailable() = playing?.let { canShift(it) || it.archive > 0 } == true

    // ---- the playback bar (owner, 16 Dec 2026): OK = what is on and the last channels; ▼ = this bar, small along the
    // bottom: the line of what is kept (− how far behind, LIVE), and round buttons drawn as icons:
    // From the start · back 30 s · Pause / Play · on 30 s · LIVE. ▼ again the options; ▲ back to what is on ----
    private var tsView: View? = null
    private var tsJob: Job? = null
    private var tsIdle: Job? = null
    private fun stayTs() { tsIdle?.cancel(); tsIdle = lifecycleScope.launch { delay(8_000); if (menus.top === tsView) closeTs() } }
    private fun closeTs() { tsJob?.cancel(); tsIdle?.cancel(); if (menus.top === tsView) menus.pop(); tsView = null }

    private fun tsBar() {
        val c = playing ?: return
        if (menus.open) return
        val white = 0xFFFFFFFF.toInt()
        val root = FrameLayout(this).apply { isClickable = true }
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xCC000000.toInt(), 0xF2000000.toInt()))
            setPadding(px(48f), px(60f), px(48f), px(26f)); clipChildren = false; clipToPadding = false
        }
        val t0 = System.currentTimeMillis() / 1000
        val cur = Api.guideHeld(c).firstOrNull { it.now(t0) }
        box.addView(TextView(this).apply {
            text = "${c.num}   ${c.name}" + (cur?.let { "   ·   ${it.title}" } ?: ""); textSize = 17f; setTextColor(0xD9FFFFFF.toInt()); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        })
        val line = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressDrawable = android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.GradientDrawable().apply { setColor(0x40FFFFFF); cornerRadius = px(2f).toFloat() },
                android.graphics.drawable.ClipDrawable(android.graphics.drawable.GradientDrawable().apply { setColor(white); cornerRadius = px(2f).toFloat() }, android.view.Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)
            )).apply { setId(0, android.R.id.background); setId(1, android.R.id.progress) }
        }
        box.addView(line, android.widget.LinearLayout.LayoutParams(-1, px(4f)).apply { topMargin = px(12f) })
        val times = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
        val leftT = TextView(this).apply { textSize = 15f; setTextColor(white) }
        val liveT = TextView(this).apply { textSize = 13f; setTextColor(white); typeface = android.graphics.Typeface.DEFAULT_BOLD; setPadding(px(8f), px(2f), px(8f), px(2f)) }
        times.addView(leftT, android.widget.LinearLayout.LayoutParams(0, -2, 1f)); times.addView(liveT)
        box.addView(times, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6f) })
        val line2 = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        val row = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER; clipChildren = false; clipToPadding = false }
        line2.addView(row, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        val focusables = ArrayList<View>()
        /** a round button: a drawn icon, and the seconds inside it for the jumps (⟲ 30 / 30 ⟳) */
        fun btn(icon: Int, big: Boolean, secs: String = "", mirror: Boolean = false, go: () -> Unit): View {
            val size = px(if (big) 64f else 50f)
            val b = FrameLayout(this).apply { isFocusable = true; isClickable = true; contentDescription = when (icon) {
                R.drawable.ic_tv_prev -> "From the start"; R.drawable.ic_tv_replay -> if (mirror) "30 seconds on" else "30 seconds back"; else -> "Pause / Play" } }
            val ic = ImageView(this).apply { setImageResource(icon); scaleType = ImageView.ScaleType.FIT_CENTER; if (mirror) scaleX = -1f }
            val pad = px(if (big) 18f else 12f)
            b.addView(ic, FrameLayout.LayoutParams(-1, -1).apply { setMargins(pad, pad, pad, pad) })
            val num = TextView(this).apply { text = secs; textSize = 9f; typeface = android.graphics.Typeface.DEFAULT_BOLD; gravity = android.view.Gravity.CENTER; setTextColor(white) }
            if (secs.isNotEmpty()) b.addView(num, FrameLayout.LayoutParams(-1, -1).apply { topMargin = px(4f) })
            fun paint(f: Boolean) {
                b.background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(if (f) TvUi.FOCUS else if (big) white else 0x2EFFFFFF) }
                val fg = if (f || big) 0xFF0B0E14.toInt() else white
                ic.imageTintList = android.content.res.ColorStateList.valueOf(fg); num.setTextColor(fg)
                b.animate().scaleX(if (f) 1.14f else 1f).scaleY(if (f) 1.14f else 1f).setDuration(ms(110)).start()
            }
            paint(false); b.setOnFocusChangeListener { _, f -> paint(f) }
            b.setOnClickListener { stayTs(); go() }
            row.addView(b, android.widget.LinearLayout.LayoutParams(size, size).apply { marginStart = px(14f); marginEnd = px(14f) })
            focusables += b
            return b
        }
        if (c.archive > 0 && cur != null) btn(R.drawable.ic_tv_prev, false) { closeTs(); fromStart(c, cur) }
        var play: ImageView? = null
        if (canShift(c)) {
            btn(R.drawable.ic_tv_replay, false, "30") { seekShift(-30_000) }
            val pb = btn(if (player.playWhenReady) R.drawable.ic_tv_pause else R.drawable.ic_tv_play, true) { if (player.playWhenReady) pauseLive() else playLive() }
            play = (pb as ViewGroup).getChildAt(0) as ImageView
            btn(R.drawable.ic_tv_replay, false, "30", mirror = true) { seekShift(30_000) }
            // LIVE: a pill with a red dot, on the right of the same line
            val live = TextView(this).apply {
                text = "LIVE"; textSize = 15f; typeface = android.graphics.Typeface.DEFAULT_BOLD; isFocusable = true; isClickable = true; gravity = android.view.Gravity.CENTER
                setPadding(px(18f), px(10f), px(18f), px(10f)); compoundDrawablePadding = px(8f)
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_tv_live, 0, 0, 0)
                compoundDrawableTintList = android.content.res.ColorStateList.valueOf(0xFFE50914.toInt())
            }
            fun paintL(f: Boolean) {
                live.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = px(30f).toFloat(); setColor(if (f) TvUi.FOCUS else 0x2EFFFFFF) }
                live.setTextColor(if (f) 0xFF0B0E14.toInt() else white)
                live.animate().scaleX(if (f) 1.08f else 1f).scaleY(if (f) 1.08f else 1f).setDuration(ms(110)).start()
            }
            paintL(false); live.setOnFocusChangeListener { _, f -> paintL(f) }
            live.setOnClickListener { stayTs(); goLive() }
            line2.addView(live, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL))
            focusables += live
        }
        // ◀ ▶ go along the buttons in their order, and stop at the ends
        focusables.forEachIndexed { i, v -> v.id = View.generateViewId() }
        focusables.forEachIndexed { i, v ->
            v.nextFocusLeftId = (focusables.getOrNull(i - 1) ?: v).id; v.nextFocusRightId = (focusables.getOrNull(i + 1) ?: v).id
            v.nextFocusUpId = v.id; v.nextFocusDownId = v.id
        }
        box.addView(line2, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(14f) })
        box.addView(TextView(this).apply { text = "▲  Options"; textSize = 12f; setTextColor(0x80FFFFFF.toInt()); gravity = android.view.Gravity.CENTER },
            android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12f) })
        root.addView(box, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
        root.alpha = 0f; root.animate().alpha(1f).setDuration(ms(160)).start()
        tsView = root
        menus.push(root)
        val first: View? = (play?.parent as? View) ?: focusables.firstOrNull()
        if (first == null) root.isFocusable = true
        root.post { (first ?: root).requestFocus() }
        stayTs()
        fun tick() {
            val behind = behindMs(); val d = player.duration
            line.progress = if (shifting && d > 0) ((player.currentPosition * 1000) / d).toInt().coerceIn(0, 1000) else 1000
            leftT.text = if (!shifting) "Pause to keep the channel on this TV" else if (behind > 3_000) "−" + fmtMs(behind) + "   ·   kept " + fmtMs(shift?.bufferedMs ?: 0) else "Kept " + fmtMs(shift?.bufferedMs ?: 0)
            val atLive = !shifting || (behind <= 3_000 && player.playWhenReady)
            liveT.text = if (atLive) "LIVE" else "BEHIND"
            liveT.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = px(4f).toFloat(); setColor(if (atLive) 0xFFE50914.toInt() else 0x59FFFFFF) }
            play?.setImageResource(if (player.playWhenReady) R.drawable.ic_tv_pause else R.drawable.ic_tv_play)
        }
        tick()
        tsJob = lifecycleScope.launch { while (isActive && tsView === root) { delay(500); tick() } }
    }

    /** "From the start" (catch-up): the programme from its beginning from the provider's archive of the channel */
    private fun fromStart(c: Channel, p: Program) {
        openFromStart(c, p) { closeStrip(); menus.close(); optBar = null }
    }

    // ---------------- full screen ----------------

    /** Going full screen, the TV moves its video picture a quarter of a second after the app has redrawn, and in
     *  between the picture showed small in a corner on black (owner, 2 Dec 2026). So the list stays drawn over the
     *  picture for that moment, with a window cut where the preview is: the viewer keeps seeing the list and the
     *  small picture, and when the list goes the picture is already full */
    private var fullStep: Runnable? = null
    private class CutBg(private val color: Int, private val cut: android.graphics.Rect) : android.graphics.drawable.Drawable() {
        private val paint = android.graphics.Paint().apply { this.color = color }
        override fun draw(c: android.graphics.Canvas) {
            c.save(); c.clipOutRect(cut); c.drawRect(bounds, paint); c.restore()
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(f: android.graphics.ColorFilter?) {}
        @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    private fun setFull(on: Boolean, now: Boolean = false) {
        fullStep?.let { handler.removeCallbacks(it); fullStep = null; previewBox.setBackgroundColor(0xFF000000.toInt()) }
        browse.animate().cancel(); browse.alpha = 1f
        if (on && !now && !full && !overlay && !isTouch && browse.visibility == View.VISIBLE && previewBox.width > 0 &&
            android.os.Build.VERSION.SDK_INT >= 26) {
            val b = IntArray(2); browse.getLocationInWindow(b)
            val p = IntArray(2); previewBox.getLocationInWindow(p)
            val cut = android.graphics.Rect(p[0] - b[0], p[1] - b[1], p[0] - b[0] + previewBox.width, p[1] - b[1] + previewBox.height)
            full = true
            hideTouch(); epgPanel.visibility = View.GONE
            browse.background = CutBg(getColor(R.color.bg), cut)
            previewBox.background = null
            place()                                   // the picture goes full behind the list
            browse.bringToFront(); toastV.bringToFront()
            // measured frame by frame on the owner's TV (3 Dec 2026, three videos): the picture is full about 50 ms
            // after this. Taking the list away at 50 ms was too early: the TV then kept the small picture on black
            // for 230 ms. Holding 350 ms was too long: the picture showed cut in the window. So the list holds 70 ms,
            // then fades over the full picture for 90 ms, and only then goes
            browse.animate().alpha(0f).setStartDelay(70).setDuration(ms(90)).withLayer().start()
            fullStep = Runnable { setFull(true, now = true) }
            handler.postDelayed(fullStep!!, 170)
            return
        }
        val t0 = android.os.SystemClock.uptimeMillis()
        android.view.Choreographer.getInstance().postFrameCallback { android.view.Choreographer.getInstance().postFrameCallback {
            android.util.Log.w("SAUDI", "switch to ${if (on) "full" else "list"} drawn in ${android.os.SystemClock.uptimeMillis() - t0}ms") } }
        full = on; overlay = false
        hideTouch()
        epgPanel.visibility = View.GONE
        browse.background = ColorDrawable(getColor(R.color.bg))
        rightCol.visibility = View.VISIBLE
        channelCol.background = null
        browse.visibility = if (on) View.INVISIBLE else View.VISIBLE
        place()
        if (on) { showBanner(); backToPlaying(light = false) } else {
            banner.visibility = View.GONE
            backToPlaying(light = true)
        }
        playerView.bringToFront(); over.bringToFront()
        if (on) { banner.bringToFront(); fullClock.bringToFront() }
        clockShow()
        toastV.bringToFront()
        applyDim()
    }

    // the clock on the picture stands in the corner the viewer chose (Settings; owner, 29 Dec 2026, as on the Samsung)
    private val clockAt get() = App.prefs.getString("clock_at", "br") ?: "br"
    private fun clockPlace() {
        val lp = fullClock.layoutParams as FrameLayout.LayoutParams
        lp.gravity = (if (clockAt.startsWith("t")) android.view.Gravity.TOP else android.view.Gravity.BOTTOM) or (if (clockAt.endsWith("l")) android.view.Gravity.START else android.view.Gravity.END)
        fullClock.layoutParams = lp
    }
    private fun clockShow() {
        // on the left it makes room for the list and, at the bottom, for the channel's name; a match screen has the time on it
        val room = !board.up && !(clockAt.endsWith("l") && (overlay || clockAt == "bl" && banner.visibility == View.VISIBLE))
        fullClock.visibility = if (full && room && App.prefs.getBoolean("clock", true)) View.VISIBLE else View.GONE
    }

    /** OK in full screen: the channel list over the picture, the picture keeps playing (like TiviMate) */
    private fun showOverlay() {
        overlay = true
        hideTouch()
        banner.visibility = View.GONE; epgPanel.visibility = View.GONE
        browse.background = null
        rightCol.visibility = View.INVISIBLE
        channelCol.setBackgroundResource(R.drawable.panel_bg)
        browse.visibility = View.VISIBLE
        browse.bringToFront(); fullClock.bringToFront(); toastV.bringToFront()
        clockShow()
        backToPlaying(light = true)
        applyDim()
        stayOverlay()
    }

    private fun stayOverlay() {
        overlayJob?.cancel()
        overlayJob = lifecycleScope.launch { delay(12_000); if (overlay) hideOverlay() }
    }

    private fun hideOverlay() {
        overlay = false; overlayJob?.cancel()
        groupsPanel.visibility = View.GONE
        browse.visibility = View.INVISIBLE
        browse.background = ColorDrawable(getColor(R.color.bg))
        rightCol.visibility = View.VISIBLE
        channelCol.background = null
        clockShow()
        backToPlaying(light = false)
    }

    private fun showEpgPanel() {
        val c = playing ?: return
        banner.visibility = View.GONE
        epgPanel.visibility = View.VISIBLE
        epgPanel.bringToFront(); toastV.bringToFront()
        clockShow()
        findViewById<TextView>(R.id.epgTitle).raw().text = "${c.num}   ${c.name}" + if (c.archive > 0) "   ·   ↺ " + Ar.tr(if (c.archive == 1) "1 day back" else "${c.archive} days back") else ""
        guideAdapter.channel = c; guideAdapter.items = emptyList(); guideAdapter.notifyDataSetChanged()
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { Api.guide(c) }
            val t = System.currentTimeMillis() / 1000
            guideAdapter.items = list.filter { it.stop > t }
            guideAdapter.notifyDataSetChanged()
            if (list.isEmpty() && c.archive <= 0) toast("No guide for this channel")
            epgList.jump(0)
            // a channel the provider keeps: the days before stand above what is on (▲), OK plays one from its start
            if (c.archive > 0) {
                val old = withContext(Dispatchers.IO) { try { Api.past(c) } catch (e: Exception) { emptyList() } }
                if (old.isEmpty() || guideAdapter.channel !== c || epgPanel.visibility != View.VISIBLE) return@launch
                val was = epgList.lit.coerceAtLeast(0)
                guideAdapter.items = old + guideAdapter.items
                guideAdapter.notifyDataSetChanged()
                epgList.jump((old.size + was).coerceAtMost(guideAdapter.items.size - 1))
            }
        }
        applyDim()
    }

    private fun zap(step: Int) {
        val list = group?.channels ?: return
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.id == playing?.id }.takeIf { it >= 0 } ?: list.indexOfFirst { it.id == chosen?.id }
        val n = list[((if (i < 0) 0 else i + step) % list.size + list.size) % list.size]
        play(n); focused = n
        showBanner()
    }

    private fun back() {
        val p = previous ?: History.ids().drop(1).firstNotNullOfOrNull { Api.byId[it] } ?: run { toast("No previous channel"); return }
        jump(p)
    }

    private fun jump(p: Channel) {
        val g = Api.group(p.group) ?: group
        if (g != null && g !== group) showGroup(g, p)
        play(p); focused = p
        showBanner()
    }

    /** LEFT: the last channels watched (up to 5) — OK on one goes there; LEFT again = the one before */
    private fun recent() {
        val list = History.ids().filter { it != playing?.id }.mapNotNull { Api.byId[it] }.take(5)
        if (list.isEmpty()) { toast("No previous channel"); return }
        recentList = list
        side("Last channels", list.map { "${it.num}   ${it.name}" }, -1) { w -> recentList = null; jump(list[w]) }
    }

    /** what the channel really sends (like TiviMate): "  ·  1080p50 HEVC" — empty until the picture is there */
    private fun qualityTag(): String {
        val f = player.videoFormat ?: return ""
        if (f.height <= 0) return ""
        val res = when { f.height >= 2000 -> "4K"; f.height >= 1000 -> "1080p"; f.height >= 700 -> "720p"; else -> "${f.height}p SD" }
        val fps = if (f.frameRate > 1) f.frameRate.toInt().toString() else ""
        val m = f.sampleMimeType ?: ""
        val co = when { m.contains("hevc") -> " HEVC"; m.contains("avc") -> " H.264"; else -> "" }
        return "   ·   $res$fps$co" + (if (Relay.on) "   ·   🚀 SERVER" else "")
    }

    private fun showBanner() {
        val c = playing ?: return
        findViewById<TextView>(R.id.bNum).text = c.num.toString()
        findViewById<TextView>(R.id.bName).text = c.name + qualityTag()
        LogoBadge.into(findViewById(R.id.bLogo), c, 240, 136)
        banner.visibility = View.VISIBLE
        banner.bringToFront(); fullClock.bringToFront(); clockShow()
        fillNow(c, findViewById(R.id.bNow), findViewById(R.id.bProgress), null, findViewById(R.id.bNext))
        bannerJob?.cancel()
        bannerJob = lifecycleScope.launch { delay(5000); banner.visibility = View.GONE; clockShow() }
        applyDim()
    }

    // ---- the menus, TiviMate's way (owner, 17 Nov 2026): a bar of icons at the bottom, the choices on the right ----
    private val menus by lazy { TvUi.Stack(this) }
    private var recentList: List<Channel>? = null

    /** live TV keeps one display mode for all channels (the old "Picture size" carried over) */
    private fun mode(): Int {
        val m = App.prefs.getInt("dm_live", -1)
        if (m in TvUi.MODES.indices) return m
        return when (App.prefs.getInt("resize", 0)) { AspectRatioFrameLayout.RESIZE_MODE_FILL -> 1; AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> 2; else -> 0 }
    }
    private fun applyMode() = TvUi.applyMode(playerView, player.videoSize, mode())

    private fun side(title: String, items: List<String>, checked: Int, pick: (Int) -> Unit) =
        menus.push(TvUi.side(this, title, items, checked, { k -> menus.close(); pick(k) }))

    private fun trackNow(type: Int): String {
        val g = player.currentTracks.groups.firstOrNull { it.type == type && it.isSelected } ?: return if (type == C.TRACK_TYPE_TEXT) "Off" else ""
        val f = (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) } ?: return ""
        return listOfNotNull(f.language?.takeIf { it != "und" && it.isNotBlank() }?.let { Locale(it).displayLanguage }, if (f.channelCount > 2) "${f.channelCount}ch" else null)
            .joinToString(" ").ifEmpty { f.label ?: if (type == C.TRACK_TYPE_AUDIO) "Default" else "On" }
    }

    /** MENU, hold OK, or ▼ under what is on: the bar of icons in the owner's order (5 Dec 2026: Search, Settings,
     *  Display, Multiview, Record, Audio, Night mode, then the rest; "Last channels" is now the row above it) */
    private var optBar: View? = null
    private fun options(fromPanel: Boolean = false) {
        if (menus.open) return
        val recording = Recorder.current != null
        val tiles = ArrayList<TvUi.Tile>()
        // Search from full screen: back to the list with the search box open and the keyboard up, results filling
        // in while typing, the picture keeps playing in the corner (owner, 1 Dec 2026)
        tiles += TvUi.Tile("⌕", "Search", "") { menus.close(); optBar = null; if (full) setFull(false); channelsRv.post { openSearch() } }
        // the settings over the picture, the channel playing on behind them (like TiviMate)
        tiles += TvUi.Tile("⚙", "Settings", "") { menus.close(); optBar = null; People.grown(this) { startActivity(Intent(this, SettingsPanelActivity::class.java)) } }
        tiles += TvUi.Tile("▭", "Display", TvUi.MODES[mode()]) {
            side("Display mode", TvUi.MODES.toList(), mode()) { k -> App.prefs.edit().putInt("dm_live", k).apply(); applyMode() }
        }
        if (!People.kid) tiles += TvUi.Tile("▦", "Multiview", "") { menus.close(); optBar = null; toMultiview() }
        tiles += TvUi.Tile(if (recording) "■" else "●", if (recording) "Stop rec." else "Record", if (recording) "On" else "", id = "Record") {
            menus.close(); optBar = null; if (recording) { Recorder.stop(this); toast("Recording stopped") } else record()
        }
        tiles += TvUi.Tile("♫", "Audio", trackNow(C.TRACK_TYPE_AUDIO)) { tracks(C.TRACK_TYPE_AUDIO) }
        tiles += TvUi.Tile("☾", "Night mode", if (Dim.level > 0 || Dim.warm > 0) "On" else "Off") { menus.close(); optBar = null; dimDialog() }
        tiles += TvUi.Tile("CC", "Subtitles", trackNow(C.TRACK_TYPE_TEXT)) { tracks(C.TRACK_TYPE_TEXT) }
        tiles += TvUi.Tile("HD", "Quality", player.videoFormat?.height?.takeIf { it > 0 }?.let { if (it >= 2000) "4K" else "${it}p" } ?: "") { quality() }
        tiles += TvUi.Tile("☰", "TV Guide", "") { menus.close(); optBar = null; startActivity(Intent(this, GuideActivity::class.java)) }
        // Hardware ↔ Software picture decoding (a channel the TV's chip shows badly), at once
        tiles += TvUi.Tile("◈", "Decoder", if (Players.softwareVideo) "Software" else "Hardware") {
            menus.close(); optBar = null; Players.softwareVideo = !Players.softwareVideo
            playing?.let { player.stop(); start(it) }
            toast("Decoder: " + if (Players.softwareVideo) "Software" else "Hardware")
        }
        if (Pip.can(this) && playing != null) tiles += TvUi.Tile("⧉", "Small window", "") { menus.close(); optBar = null; if (!full) setFull(true); Pip.enter(this) }
        playing?.takeIf { it.archive > 0 }?.let { c ->
            tiles += TvUi.Tile("↺", "From the start", "") {
                val t = System.currentTimeMillis() / 1000
                val cur = Api.guideHeld(c).firstOrNull { it.now(t) }
                // no guide of it: the days before, hour by hour
                if (cur == null) { menus.close(); optBar = null; showEpgPanel() } else fromStart(c, cur)
            }
        }
        tiles += TvUi.Tile(if (player.volume == 0f) "×" else "♪", if (player.volume == 0f) "Unmute" else "Mute", "", id = "Mute") {
            player.volume = if (player.volume == 0f) 1f else 0f; menus.close(); optBar = null
            toast(if (player.volume == 0f) "Muted" else "Sound on")
        }
        tiles += TvUi.Tile("◷", "Sleep timer", if (sleepAt > 0) "${((sleepAt - System.currentTimeMillis()) / 60000 + 1)} min" else "Off") {
            val mins = intArrayOf(0, 15, 30, 45, 60, 90, 120)
            side("Stop playing after", mins.map { if (it == 0) "Off" else "$it minutes" }, if (sleepAt > 0) -1 else 0) { k ->
                sleepJob?.cancel(); sleepAt = 0; optBar = null
                if (mins[k] > 0) {
                    sleepAt = System.currentTimeMillis() + mins[k] * 60_000L
                    sleepJob = lifecycleScope.launch { delay(mins[k] * 60_000L); player.stop(); finish() }
                    toast("Stops in ${mins[k]} minutes")
                }
            }
        }
        tiles += TvUi.Tile("⇆", "Audio sync", Players.syncMs.let { if (it == 0) "0 ms" else (if (it > 0) "+" else "") + "$it ms" }) {
            val steps = (-10..10).map { it * 100 }
            side("Audio sync", steps.map { when { it == 0 -> "0 ms  ·  as it comes"; it > 0 -> "+$it ms  ·  the sound is late"; else -> "$it ms  ·  the sound is early" } },
                steps.indexOf((Players.syncMs / 100) * 100).coerceAtLeast(0)) { k -> Players.syncMs = steps[k]; optBar = null; toast("Audio sync: ${steps[k]} ms") }
        }
        if (!isTouch) tiles += TvUi.Tile("⊘", "Lock remote", "") {
            menus.close(); optBar = null; RemoteLock.on = true; toast("Remote locked · hold OK for 3 seconds to unlock")
        }
        tiles += TvUi.Tile("!", "Report problem", "") {
            val c = playing
            val why = listOf("No picture", "No sound", "Freezing / buffering", "Wrong channel", "Guide (EPG) is wrong", "Wrong language / subtitles", "Something else")
            side("Report a problem", why, -1) { k ->
                optBar = null
                Health.report("report", "REPORT ${Prefs.playlist} · ${why[k]} · ${c?.name} (${c?.id})")
                toast("Thank you, sent to the admin")
            }
        }
        liveTiles = tiles
        val bar = TvUi.bar(this, (playing?.let { "${it.num}   ${it.name}" } ?: "Options"), TvUi.arranged(this, "live", tiles) { liveCustomize(0) })
        optBar = bar
        menus.push(bar)
    }

    private var liveTiles: List<TvUi.Tile> = emptyList()
    private var sleepAt = 0L
    private var sleepJob: Job? = null
    private fun liveCustomize(at: Int) {
        menus.close(); optBar = null; TvUi.openCustomize(this, "live")
    }

    // ---- OK in full screen (owner, 5 Dec 2026, like TiviMate): the channel now (what it sends, the programme on and
    // how far it is) and the last channels watched along the bottom. ◀ ▶ move along them, OK goes to one, ▼ the options
    // bar, ▲ or Back away. It goes by itself after 10 s without a key ----
    private var strip: View? = null
    private var stripPills: android.widget.LinearLayout? = null
    private var stripRecents: android.widget.LinearLayout? = null
    private var stripJob: Job? = null
    private fun px(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun stayStrip() { stripJob?.cancel(); stripJob = lifecycleScope.launch { delay(10_000); if (menus.top === strip) closeStrip() } }
    private fun closeStrip() { stripJob?.cancel(); if (menus.top === strip) menus.pop(); strip = null }

    private fun okPanel() {
        val c = playing ?: return
        if (menus.open) return
        val white = 0xFFFFFFFF.toInt(); val soft = 0xB3FFFFFF.toInt()
        val medium = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        val bold = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        val root = FrameLayout(this).apply { isClickable = true }
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x00000000, 0xB3000000.toInt(), 0xF2000000.toInt()))
            setPadding(px(40f), px(36f), px(40f), px(14f))
        }
        // the channel: number, name, what it sends (1080P · 50 FPS · STEREO)
        val head = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply { text = "${c.num}"; textSize = 20f; typeface = bold; setTextColor(white); setPadding(0, 0, px(14f), 0) })
        head.addView(TextView(this).apply { text = c.name; textSize = 20f; typeface = medium; setTextColor(white); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
            android.widget.LinearLayout.LayoutParams(-2, -2).apply { weight = 0f })
        val v = player.videoFormat; val a = player.audioFormat
        listOfNotNull(
            v?.takeIf { it.height > 0 }?.let { f -> val h = minOf(f.height, f.width.takeIf { it > 0 } ?: f.height); when { h >= 2000 -> "4K"; h >= 1000 -> "1080P"; h >= 700 -> "720P"; else -> "${h}P" } },
            v?.frameRate?.takeIf { it > 1 }?.let { "${Math.round(it)} FPS" },
            a?.channelCount?.takeIf { it > 0 }?.let { when (it) { 1 -> "MONO"; 2 -> "STEREO"; 6 -> "5.1"; 8 -> "7.1"; else -> "${it} CH" } }
        ).forEach { t ->
            head.addView(TextView(this).apply {
                text = t; textSize = 11f; typeface = bold; setTextColor(0xFF0B0E14.toInt()); setPadding(px(6f), px(1f), px(6f), px(1f))
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = px(4f).toFloat(); setColor(0xE6FFFFFF.toInt()) }
            }, android.widget.LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(10f) })
        }
        box.addView(head)
        // the programme on now, its time, how far it is, and the next one
        val prog = TextView(this).apply { textSize = 17f; typeface = medium; setTextColor(white); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val span = TextView(this).apply { textSize = 15f; setTextColor(soft) }
        val line = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressDrawable = android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.GradientDrawable().apply { setColor(0x40FFFFFF); cornerRadius = px(2f).toFloat() },
                android.graphics.drawable.ClipDrawable(android.graphics.drawable.GradientDrawable().apply { setColor(white); cornerRadius = px(2f).toFloat() }, android.view.Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)
            )).apply { setId(0, android.R.id.background); setId(1, android.R.id.progress) }
        }
        val nxt = TextView(this).apply { textSize = 14f; setTextColor(0x99FFFFFF.toInt()); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        box.addView(prog, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6f) })
        box.addView(span)
        box.addView(line, android.widget.LinearLayout.LayoutParams(-1, px(4f)).apply { topMargin = px(8f) })
        box.addView(nxt, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6f) })
        fun fill(ch: Channel, title: TextView, time: TextView?, bar: ProgressBar?, next: TextView?) {
            fun put(list: List<Program>) {
                val t = System.currentTimeMillis() / 1000
                val cur = list.firstOrNull { it.now(t) }
                val nx = list.firstOrNull { it.start >= (cur?.stop ?: t) }
                title.text = cur?.title ?: if (time != null) "No guide for this channel" else ""
                time?.text = cur?.let { "\u200E${this.time.format(Date(it.start * 1000))} – ${this.time.format(Date(it.stop * 1000))}" +
                    "   ·   ${((t - it.start) / 60).coerceAtLeast(0)} min in   ·   ${((it.stop - t) / 60 + 1).coerceAtLeast(1)} min left" } ?: ""
                bar?.progress = cur?.let { (((t - it.start) * 1000) / (it.stop - it.start).coerceAtLeast(1)).toInt() } ?: 0
                next?.text = nx?.let { "Next   ${this.time.format(Date(it.start * 1000))}   ${it.title}" } ?: ""
            }
            put(Api.guideHeld(ch))
            lifecycleScope.launch { val l = withContext(Dispatchers.IO) { try { Api.guide(ch) } catch (e: Exception) { emptyList() } }; if (strip === root) put(l) }
        }
        fill(c, prog, span, line, nxt)
        // the last channels watched (up to 7), newest first
        val recents = History.ids().filter { it != c.id }.mapNotNull { Api.byId[it] }.take(7)
        box.addView(TextView(this).apply { text = if (recents.isEmpty()) "No other channel watched yet" else "Last channels"; textSize = 13f; setTextColor(0x99FFFFFF.toInt()) },
            android.widget.LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(10f); bottomMargin = px(6f) })
        // the chosen channel grows a little: nothing around it cuts it (owner, 16 Dec 2026)
        val row = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.HORIZONTAL; setPadding(px(8f), px(6f), px(8f), px(6f)); clipChildren = false; clipToPadding = false }
        box.clipChildren = false; box.clipToPadding = false; root.clipChildren = false
        val tileW = ((resources.displayMetrics.widthPixels - px(96f)) / 7) - px(10f)
        var first: View? = null
        recents.forEach { ch ->
            val tile = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL; isFocusable = true; isClickable = true
                setPadding(px(8f), px(6f), px(8f), px(6f))
            }
            val logo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            LogoBadge.into(logo, ch, 160, 90)
            val name = TextView(this).apply { text = ch.name; textSize = 13f; typeface = bold; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            val now = TextView(this).apply { textSize = 12f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000; progressDrawable = android.graphics.drawable.LayerDrawable(arrayOf(
                    android.graphics.drawable.GradientDrawable().apply { setColor(0x33FFFFFF) },
                    android.graphics.drawable.ClipDrawable(android.graphics.drawable.GradientDrawable().apply { setColor(0xFF10B981.toInt()) }, android.view.Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)
                )).apply { setId(0, android.R.id.background); setId(1, android.R.id.progress) }
            }
            tile.addView(logo, android.widget.LinearLayout.LayoutParams(-1, px(30f)))
            tile.addView(name, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(4f) })
            tile.addView(now)
            tile.addView(bar, android.widget.LinearLayout.LayoutParams(-1, px(3f)).apply { topMargin = px(6f) })
            fun paint(f: Boolean) {
                tile.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = px(12f).toFloat(); setColor(if (f) TvUi.FOCUS else 0x26FFFFFF) }
                name.setTextColor(if (f) 0xFF0B0E14.toInt() else white); now.setTextColor(if (f) 0xCC0B0E14.toInt() else soft)
                tile.animate().scaleX(if (f) 1.06f else 1f).scaleY(if (f) 1.06f else 1f).setDuration(ms(120)).start()
                // the chosen one: its whole name (and what is on) runs along (owner, 16 Dec 2026)
                for (t in listOf(name, now)) {
                    t.ellipsize = if (f) android.text.TextUtils.TruncateAt.MARQUEE else android.text.TextUtils.TruncateAt.END
                    t.marqueeRepeatLimit = -1; t.setHorizontallyScrolling(f); t.isSelected = f
                }
            }
            paint(false)
            tile.setOnFocusChangeListener { _, f -> paint(f) }
            tile.setOnClickListener { closeStrip(); jump(ch) }
            fill(ch, now, null, bar, null)
            row.addView(tile, android.widget.LinearLayout.LayoutParams(tileW, -2).apply { marginEnd = px(10f) })
            if (first == null) first = tile
        }
        box.addView(row)
        stripRecents = row
        box.addView(TextView(this).apply { text = "▼  Options"; textSize = 12f; setTextColor(0x80FFFFFF.toInt()); gravity = android.view.Gravity.CENTER },
            android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6f) })
        root.addView(box, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
        root.alpha = 0f; root.animate().alpha(1f).setDuration(ms(160)).start()
        strip = root
        menus.push(root)
        if (first == null) root.isFocusable = true
        root.post { (first ?: root).requestFocus() }
        stayStrip()
    }

    /** record the playing channel: until the program ends, or for a set time */
    private fun record() {
        val c = playing ?: return
        lifecycleScope.launch {
            val t = System.currentTimeMillis() / 1000
            val cur = withContext(Dispatchers.IO) { Api.guide(c) }.firstOrNull { it.now(t) }
            val opts = ArrayList<Pair<String, Long>>()
            if (cur != null) opts.add("Until “${cur.title}” ends (${time.format(Date(cur.stop * 1000))})" to cur.stop * 1000 + 120_000)
            listOf(30, 60, 120, 180).forEach { m -> opts.add("$m minutes" to System.currentTimeMillis() + m * 60_000L) }
            val free = Recordings.free(this@LiveActivity) / (1024 * 1024 * 1024.0)
            side("Record ${c.name}  ·  %.1f GB free".format(free), opts.map { it.first }, -1) { w ->
                Recorder.start(this@LiveActivity, c, opts[w].second)
                toast("⏺ Recording — find it in Settings › Recordings")
            }
        }
    }

    /** the same channel in its other qualities (4K / FHD / HD / SD / HEVC / RAW...) from the whole list */
    private fun quality() {
        val c = playing ?: return
        lifecycleScope.launch {
            val same = withContext(Dispatchers.Default) { Api.qualities(c) }
            if (same.size < 2) { toast("This channel has one quality"); return@launch }
            val labels = same.map { it.name + "   ·   " + (Api.group(it.group)?.name ?: "") }
            side("Quality", labels, same.indexOfFirst { it.id == c.id }) { w -> if (same[w].id != c.id) jump(same[w]) }
        }
    }

    private fun dimDialog() {
        nightDialog()
    }

    private fun tracks(type: Int) {
        val groups = player.currentTracks.groups.filter { it.type == type }
        val names = ArrayList<String>(); val picks = ArrayList<Pair<Int, Int>>()
        if (type == C.TRACK_TYPE_TEXT) { names.add("Off"); picks.add(-1 to -1) }
        groups.forEachIndexed { gi, g ->
            for (t in 0 until g.length) {
                if (!g.isTrackSupported(t)) continue
                val f = g.getTrackFormat(t)
                val lang = f.language?.let { Locale(it).displayLanguage }?.takeIf { it.isNotBlank() } ?: "Track ${names.size + 1}"
                names.add(listOfNotNull(lang, f.label, if (f.channelCount > 0) "${f.channelCount}ch" else null).distinct().joinToString(" · "))
                picks.add(gi to t)
            }
        }
        if (names.isEmpty() || (type == C.TRACK_TYPE_AUDIO && names.size < 2)) { toast(if (type == C.TRACK_TYPE_AUDIO) "This channel has one audio" else "No subtitles on this channel"); return }
        val now = picks.indexOfFirst { (gi, t) -> if (gi < 0) player.currentTracks.groups.none { it.type == type && it.isSelected } else groups[gi].isTrackSelected(t) }
        side(if (type == C.TRACK_TYPE_AUDIO) "Audio" else "Subtitles", names, now) { w ->
            val (gi, t) = picks[w]
            val b = player.trackSelectionParameters.buildUpon()
            if (gi < 0) b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            else b.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(groups[gi].mediaTrackGroup, t))
            player.trackSelectionParameters = b.build()
        }
    }

    /** now / next of a channel into the given views (guide read in the background, cached for 30 minutes) */
    private fun fillNow(c: Channel, now: TextView, bar: ProgressBar, desc: TextView?, next: TextView?) {
        now.text = ""; bar.progress = 0; desc?.text = ""; next?.text = ""
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { Api.guide(c) }
            if (focused?.id != c.id && playing?.id != c.id) return@launch
            val t = System.currentTimeMillis() / 1000
            val cur = list.firstOrNull { it.now(t) }
            val nx = list.firstOrNull { it.start >= (cur?.stop ?: t) }
            if (cur != null) {
                now.text = "\u200E${time.format(Date(cur.start * 1000))} – ${time.format(Date(cur.stop * 1000))}   ${cur.title}"
                bar.progress = (((t - cur.start) * 1000) / (cur.stop - cur.start).coerceAtLeast(1)).toInt()
                desc?.text = cur.desc
            } else now.text = "No guide"
            next?.text = nx?.let { "Next  ${time.format(Date(it.start * 1000))}   ${it.title}" } ?: ""
            if (desc != null) {
                programAdapter.items = list.filter { it.stop > t }.take(12); programAdapter.notifyDataSetChanged()
                // the cards say it all; the old lines stay only for "No guide"
                bar.visibility = View.GONE; desc.visibility = View.GONE
                now.visibility = if (programAdapter.items.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun onFocusChannel(c: Channel) {
        focused = c
        if (overlay) stayOverlay()
        infoJob?.cancel()
        infoJob = lifecycleScope.launch {
            delay(200)  // scrolling fast through the list does not load every guide
            findViewById<TextView>(R.id.chName).text = "${c.num}   ${c.name}"
            fillNow(c, findViewById(R.id.nowTitle), findViewById(R.id.nowProgress), findViewById(R.id.nowDesc), null)
        }
    }

    private fun toast(s: String) {
        toastV.text = s; toastV.visibility = View.VISIBLE; toastV.bringToFront()
        toastJob?.cancel(); toastJob = lifecycleScope.launch { delay(3000); toastV.visibility = View.GONE }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (lockGate(e)) return true
        if (menus.open) {
            val top = menus.top
            if (top != null && top === strip) {
                if (e.action == KeyEvent.ACTION_DOWN) stayStrip()
                // ▼ the playback bar (Pause, back, LIVE) when the channel has it, else the options bar; ▲ away (as Back)
                if (e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) { closeStrip(); options(fromPanel = true) }
                    return true
                }
                if (e.keyCode == KeyEvent.KEYCODE_DPAD_UP) { if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) closeStrip(); return true }
                if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) closeStrip(); return true }
                return super.dispatchKeyEvent(e)
            }
            if (top != null && top === tsView) {
                if (e.action == KeyEvent.ACTION_DOWN) stayTs()
                if (e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return true
                if (e.keyCode == KeyEvent.KEYCODE_DPAD_UP) { if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) { closeTs(); options(fromPanel = true) }; return true }
                if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) closeTs(); return true }
                return super.dispatchKeyEvent(e)
            }
            // ▲ on the options bar: back up to what is on and the last channels (full screen)
            if (top != null && top === optBar && full && e.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) { menus.pop(); optBar = null; okPanel() }
                return true
            }
            if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) { menus.pop(); if (!menus.open) { recentList = null; optBar = null } }; return true }
            // Last channels: LEFT again goes straight to the one before
            val r = recentList
            if (r != null && e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) { menus.close(); recentList = null; jump(r[0]) }
                return true
            }
            return super.dispatchKeyEvent(e)
        }
        if (overlayOpen) return super.dispatchKeyEvent(e)
        if (carry >= 0) return carryKey(e)
        if (pulling && e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) pullOff(); return true }
        val down = e.action == KeyEvent.ACTION_DOWN
        // after a held Back has put the picture full screen, the rest of that press (its repeats and the release)
        // belongs to it: before, the release reached the full-screen Back and went straight back to the list
        if (backHeld && e.keyCode == KeyEvent.KEYCODE_BACK) { if (!down) backHeld = false; return true }
        if (full && !overlay && epgPanel.visibility != View.VISIBLE) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { if (down) zap(if (App.prefs.getBoolean("zap_invert", false)) -1 else 1); return true }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { if (down) zap(if (App.prefs.getBoolean("zap_invert", false)) 1 else -1); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    // short press: what is on and the last channels along the bottom, ▼ the options (owner, 5 Dec 2026,
                    // like TiviMate); hold: the options at once
                    if (down && e.repeatCount == 1) options()
                    else if (!down && !e.isCanceled && e.eventTime - e.downTime < 500) { if (!why.now()) okPanel() }
                    return true
                }
                // ◀: the channel list over the picture (what OK did before); ◀ again in the list opens the groups
                KeyEvent.KEYCODE_DPAD_LEFT -> { if (down && e.repeatCount == 0) showOverlay(); return true }
                KeyEvent.KEYCODE_LAST_CHANNEL -> { if (down) back(); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_GUIDE -> { if (down) showEpgPanel(); return true }
                KeyEvent.KEYCODE_INFO -> { if (down) showBanner(); return true }
                KeyEvent.KEYCODE_MENU -> { if (down) options(); return true }

                KeyEvent.KEYCODE_BACK -> { if (!down) setFull(false); return true }
            }
        }
        if (full && epgPanel.visibility == View.VISIBLE && e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (!down) epgPanel.visibility = View.GONE; return true
        }
        if (full && overlay) {
            if (down) stayOverlay()
            if (e.keyCode == KeyEvent.KEYCODE_BACK) {
                if (!down) { if (groupsPanel.visibility == View.VISIBLE) closeGroups() else hideOverlay() }
                return true
            }
        }
        // hold Back in the list: back to full screen on the channel playing (owner, 17 and 19 Nov 2026). The app times
        // the hold itself (0.3 s): waiting for the remote's own repeat took 0.5 s to a second, and some remotes
        // never repeat Back at all, which felt like lag
        if (!full && searchQ != null && e.keyCode == KeyEvent.KEYCODE_BACK && groupsPanel.visibility != View.VISIBLE && playing == null) {
            if (!down) closeSearch(); return true
        }
        if (!full && e.keyCode == KeyEvent.KEYCODE_BACK && playing != null) {
            if (down) {
                if (e.repeatCount == 0) { backDown = true; handler.removeCallbacks(backHold); handler.postDelayed(backHold, 300) }
                return true
            }
            handler.removeCallbacks(backHold)
            val wasDown = backDown; backDown = false
            if (!wasDown || e.isCanceled) return true
            // a short press: what Back always did
            if (groupsPanel.visibility == View.VISIBLE) closeGroups() else if (searchQ != null) closeSearch() else onBackPressedDispatcher.onBackPressed()
            return true
        }
        if (down && !full) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_CHANNEL_UP -> { zap(1); return true }
                KeyEvent.KEYCODE_CHANNEL_DOWN -> { zap(-1); return true }
                KeyEvent.KEYCODE_LAST_CHANNEL -> { back(); return true }
                KeyEvent.KEYCODE_BACK -> if (groupsPanel.visibility == View.VISIBLE) { closeGroups(); return true }
                KeyEvent.KEYCODE_MENU -> { options(); return true }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    // ---- search inside Live TV (preview, owner 1 Dec 2026: like HotPlayer) ----
    private var searchQ: String? = null
    private val searchBox by lazy {
        findViewById<android.widget.EditText>(R.id.liveSearch).also { b ->
            b.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(t: CharSequence?, a: Int, c: Int, d: Int) {}
                override fun onTextChanged(t: CharSequence?, a: Int, c: Int, d: Int) {}
                override fun afterTextChanged(t: android.text.Editable?) { if (searchQ != null) searchRun(t?.toString() ?: "") }
            })
            // OK / Search on the keyboard, or ▼: down to the results
            b.setOnEditorActionListener { _, _, _ -> toResults(); true }
            b.setOnKeyListener { _, k, e ->
                if (e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_DOWN && channelAdapter.items.isNotEmpty()) { toResults(); true } else false
            }
        }
    }
    /** the channel that was lit when Search opened: Back out of Search lights it again */
    private var litBefore: Channel? = null
    private val phone by lazy { PhoneType(this, searchBox) { toResults() } }
    private fun openSearch() {
        groupsPanel.visibility = View.GONE
        if (searchQ == null) litBefore = focused
        searchQ = ""
        findViewById<View>(R.id.groupName).visibility = View.GONE
        searchBox.visibility = View.VISIBLE; searchBox.setText("")
        channelAdapter.show(emptyList())
        findViewById<TextView>(R.id.groupCount).text = ""
        searchBox.requestFocus(); phone.watch()
        searchBox.post { (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(searchBox, 0) }        // the guides of the channels he uses (the group he was in, favorites, last watched) are read behind the search,
        // so their programs can be found by name
        val want = (group?.channels.orEmpty() + Api.groups.firstOrNull { it.id == Api.FAV }?.channels.orEmpty() +
            History.ids().mapNotNull { Api.byId[it] }).filter { it.id > 0 }.distinctBy { it.id }.take(120)
        lifecycleScope.launch(Dispatchers.IO) {
            for (part in want.chunked(8)) {
                if (searchQ == null) return@launch
                part.map { c -> async { try { Api.guide(c) } catch (e: Exception) { } } }.forEach { it.await() }
                withContext(Dispatchers.Main) { val q = searchQ; if (q != null && q.trim().length >= 3 && searchBox.hasFocus()) searchRun(q) }
            }
        }
    }
    private fun searchRun(q0: String) {
        searchQ = q0
        val q = q0.trim()
        // every channel the viewer can see: "All channels" holds only the playlist's own list, so the channels of a
        // hidden group he showed were never found (owner, 3 Dec 2026: "italia" did not find "IT: ITALIA 1 UHD")
        val seen = HashSet<Int>(); val all = ArrayList<Channel>()
        (Api.groups.firstOrNull { it.id == Api.ALL }?.channels.orEmpty()).forEach { if (seen.add(it.id)) all.add(it) }
        Api.groups.filter { it.id != Api.ALL && it.id != Api.FAV && it.id != Api.SEARCH }.forEach { g -> g.channels.forEach { if (seen.add(it.id)) all.add(it) } }
        val hits = if (q.isEmpty()) emptyList() else {
            val num = q.toIntOrNull()
            val byName = all.filter { c -> (num != null && c.num == num) || c.name.contains(q, true) || Vod.shown(c.name).contains(q, true) }
            // then the channels showing a program of that name now or later ("coppa": Coppa Italia on Italia 1), from
            // the guides already on the device
            val t = System.currentTimeMillis() / 1000
            val byProg = if (q.length < 3) emptyList() else all.filter { c -> Api.guideHeld(c).any { it.stop > t && it.title.contains(q, true) } }
            (byProg + byName).distinctBy { it.id }.take(400)
        }
        val lit = channelAdapter.items.getOrNull(channelsRv.lit)?.id
        channelsRv.keep({ hits.indexOfFirst { it.id == lit } }) { channelAdapter.show(hits) }
        findViewById<TextView>(R.id.groupCount).text = if (q.isEmpty()) "" else hits.size.toString()
    }
    private fun toResults() {
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(searchBox.windowToken, 0)
        if (channelAdapter.items.isNotEmpty()) channelsRv.jump(0)
    }
    private fun endSearchBox() {
        searchQ = null; phone.stop()
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(searchBox.windowToken, 0)
        searchBox.visibility = View.GONE; findViewById<View>(R.id.groupName).visibility = View.VISIBLE
    }
    private fun closeSearch() {
        endSearchBox()
        val g = group ?: return
        showGroup(g, listOf(litBefore, playing).firstOrNull { c -> c != null && g.channels.any { it.id == c.id } })
    }

    private fun openGroups() {
        // lists built since this screen opened (the app reads them again behind Home): these are the groups to show
        if (searchQ == null && Api.groups.isNotEmpty() && Api.groups !== seen) refreshLists()
        groupsPanel.visibility = View.VISIBLE
        if (overlay) groupsPanel.setBackgroundResource(R.drawable.panel_bg) else groupsPanel.setBackgroundColor(getColor(R.color.bg))
        // a short slide in, over the channel list: nothing else on the screen moves or resizes
        groupsPanel.alpha = 0f; groupsPanel.translationX = -30 * resources.displayMetrics.density
        groupsPanel.animate().alpha(1f).translationX(0f).setDuration(ms(140)).start()
        groupsRv.jump(groupAdapter.items.indexOfFirst { it.id == group?.id }.coerceAtLeast(0))
    }

    private fun closeGroups() {
        groupsPanel.visibility = View.GONE
        channelsRv.post { showGroup(group ?: return@post, focused) }
    }

    private fun fav(c: Channel) {
        val on = Api.toggleFavorite(c)
        toast(if (on) "★ Added to Favorites" else "Removed from Favorites")
        val i = channelAdapter.items.indexOfFirst { it.id == c.id }
        if (!on && i >= 0 && group?.id == Api.FAV && searchQ == null) {
            // in Favorites its row goes and the one after it is lit (owner, 25 Dec 2026: the row stayed, and from then on
            // OK opened the channel under the lit one)
            val left = channelAdapter.items.filter { it.id != c.id }
            channelsRv.keep({ i.coerceAtMost(left.size - 1) }) { channelAdapter.show(left) }
            findViewById<TextView>(R.id.groupCount).text = left.size.toString()
        } else if (i >= 0) channelAdapter.notifyItemChanged(i)
        groupAdapter.items.indexOfFirst { it.id == Api.FAV }.takeIf { it >= 0 }?.let { groupAdapter.notifyItemChanged(it) }
    }

    // ---- the viewer's own order in Favorites (owner, 29 Dec 2026, as on the Samsung). Hold OK on one of them (a long press with
    // the finger): it is picked up and ▲▼ carry it, or it goes straight to the top or the end, or out of Favorites
    private var carry = -1              // the remote: the place of the row that is picked up
    private var pulling = false         // the finger: a row that is held can be pulled to its place
    private fun favMenu(i: Int) {
        val c = channelAdapter.items.getOrNull(i) ?: return
        Dlg(this).setTitle(c.name).setItems(arrayOf(
            if (isTouch) "✥  Move  (hold a channel and pull it)" else "✥  Move  (pick it up, ▲▼ to carry, OK to drop)", "⤒  Move to the top", "⤓  Move to the end", "★  Remove from Favorites")) { _, w ->
            when (w) {
                0 -> if (isTouch) pullOn() else { carry = i; channelAdapter.notifyItemChanged(i); channelsRv.jump(i); toast("✥ Picked up — ▲▼ one place · ◀▶ ten places · OK to drop") }
                1 -> { favMove(i, 0); favSave() }
                2 -> { favMove(i, channelAdapter.itemCount - 1); favSave() }
                3 -> fav(c)
            }
        }.show()
    }
    private fun favMove(from: Int, to0: Int): Int {
        val to = to0.coerceIn(0, channelAdapter.itemCount - 1); if (to == from) return from
        channelAdapter.move(from, to); channelAdapter.notifyItemChanged(to); channelsRv.jump(to)
        return to
    }
    private fun favSave() {
        val i = carry; carry = -1
        if (i >= 0) channelAdapter.notifyItemChanged(i)
        Api.favOrder(channelAdapter.items)
    }
    private fun carryKey(e: KeyEvent): Boolean {
        when (e.keyCode) { KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> return super.dispatchKeyEvent(e) }
        if (e.action != KeyEvent.ACTION_DOWN) return true
        val step = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> -1; KeyEvent.KEYCODE_DPAD_DOWN -> 1
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> -10
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> 10
            else -> 0
        }
        if (step != 0) carry = favMove(carry, carry + step)
        else if (e.repeatCount == 0 && (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER || e.keyCode == KeyEvent.KEYCODE_BACK)) { favSave(); toast("✓ Dropped here") }
        return true
    }
    private val puller by lazy { androidx.recyclerview.widget.ItemTouchHelper(object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
        androidx.recyclerview.widget.ItemTouchHelper.UP or androidx.recyclerview.widget.ItemTouchHelper.DOWN, 0) {
        override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder): Boolean { channelAdapter.move(a.bindingAdapterPosition, b.bindingAdapterPosition); return true }
        override fun onSwiped(h: RecyclerView.ViewHolder, d: Int) { }
        override fun clearView(rv: RecyclerView, h: RecyclerView.ViewHolder) { super.clearView(rv, h); Api.favOrder(channelAdapter.items) }
    }) }
    private fun pullOn() { pulling = true; puller.attachToRecyclerView(channelsRv); channelAdapter.notifyDataSetChanged(); toast("Hold a channel and pull it to its place  ·  Back when you are done") }
    private fun pullOff() { if (!pulling) return; pulling = false; puller.attachToRecyclerView(null); Api.favOrder(channelAdapter.items); channelAdapter.notifyDataSetChanged(); toast("✓ Saved") }
    override fun onPause() { if (carry >= 0) favSave(); pullOff(); if (searchQ != null) phone.stop(); super.onPause() }

    /** the finger counts like the remote (owner, 25 Dec 2026): the list over the picture, and the buttons, went away while
     *  they were being moved by hand */
    private var touchAt = 0L
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked != android.view.MotionEvent.ACTION_MOVE || ev.eventTime - touchAt > 1000) {
            touchAt = ev.eventTime
            if (overlay) stayOverlay()
            if (touchBar?.visibility == View.VISIBLE) stayTouch()
        }
        return super.dispatchTouchEvent(ev)
    }

    // the small window (phones and tablets) opens from the options only (Pip.kt); closed with its ✕: this screen ends
    override fun onPictureInPictureModeChanged(pip: Boolean, cfg: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(pip, cfg)
        if (pip) { banner.visibility = View.GONE; fullClock.visibility = View.GONE; hideTouch() }
        else { Pip.left(this); clockShow(); if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) finish() }
    }
    // a recording of another channel running: the picture lets go of its connection while the screen is away (a
    // subscription with one connection would otherwise cut the recording), and starts again when it is back
    override fun onStop() {
        super.onStop()
        why.off(); board.stop()
        if (playerView.player !== player) playerView.player = player        // the one that went into Multiview is not this screen's now
        if (shift != null) { stopShift(); player.stop(); return }
        if (Recorder.current != null && !usingLocal) player.stop() else player.pause()
    }
    override fun onStart() {
        super.onStart()
        applyMode()
        SubLook.apply(playerView)
        Recorder.onChange = { runOnUiThread { recordingChanged() } }
        clockPlace(); clockShow()
        if (started && takeBack()) return
        if (playerView.player !== player) playerView.player = player
        board.again(); stillOff()
        if (Handover.coming) { Handover.coming = false; return }        // Multiview sends another channel: it comes at once (onNewIntent)
        playing?.let { if (player.playbackState == Player.STATE_IDLE) start(it) else player.play() }
    }
    override fun onDestroy() { super.onDestroy(); Device.nowStop(); if (Recorder.onChange != null) Recorder.onChange = null; player.release(); spare?.release() }

    /** a recording started or ended: the channel on screen moves to / from the recording's connection */
    private var usingLocal = false
    private fun recordingChanged() {
        val c = playing ?: return
        if (isFinishing || isDestroyed) return
        if ((Recorder.localFor(c.id) != null) != usingLocal) { tries = 0; start(c) }
    }

    // ---------------- phones / tablets ----------------

    private var touchBar: View? = null
    private var touchJob: Job? = null
    private var touchName: TextView? = null

    @SuppressLint("ClickableViewAccessibility")
    private fun touchSetup() {
        val d = resources.displayMetrics.density
        fun btn(t: String, size: Float = 15f, go: () -> Unit) = TextView(this).apply {
            text = t; textSize = size; gravity = android.view.Gravity.CENTER; setTypeface(typeface, android.graphics.Typeface.BOLD)
            setBackgroundResource(R.drawable.touch_btn); isClickable = true
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
            setOnClickListener { go(); stayTouch() }
        }
        val bar = FrameLayout(this).apply { setBackgroundResource(R.drawable.touch_scrim); visibility = View.GONE; isClickable = true }
        val top = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        top.addView(btn("✕", 18f) { setFull(false) })
        touchName = TextView(this).apply { textSize = 18f; setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding((16 * d).toInt(), 0, 0, 0); setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END }
        top.addView(touchName, android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(btn("⋮", 20f) { options() })
        bar.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.TOP).apply { setMargins((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), 0) })
        val side = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        side.addView(btn("▲", 22f) { zap(1) }); side.addView(View(this), android.widget.LinearLayout.LayoutParams(1, (14 * d).toInt())); side.addView(btn("▼", 22f) { zap(-1) })
        bar.addView(side, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL).apply { marginEnd = (18 * d).toInt() })
        val bottom = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER }
        listOf<Pair<String, () -> Unit>>(
            "☰  Channels" to { showOverlay() }, "⟲  Last" to { recent() }, "🗓  Guide" to { showEpgPanel() },
            "HD  Quality" to { quality() }, "🔈  Audio" to { tracks(C.TRACK_TYPE_AUDIO) }, "◐  Night" to { nightDialog() },
        ).forEach { (t, go) ->
            bottom.addView(btn(t) { go() }, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = (5 * d).toInt(); marginEnd = (5 * d).toInt() })
        }
        bar.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(bottom) },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (18 * d).toInt() })
        bar.setOnClickListener { hideTouch() }
        (findViewById<ViewGroup>(R.id.root)).addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        touchBar = bar

        val gd = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent) = true
            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                when { !full -> setFull(true); overlay -> hideOverlay(); else -> showTouch() }
                return true
            }
            override fun onDoubleTap(e: android.view.MotionEvent): Boolean { if (full) showOverlay(); return true }
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                if (!full || e1 == null) return false
                val dx = e2.x - e1.x; val dy = e2.y - e1.y
                if (kotlin.math.abs(dy) > kotlin.math.abs(dx) && kotlin.math.abs(dy) > 80 * d) zap(if (dy < 0) 1 else -1)   // swipe up = next
                else if (kotlin.math.abs(dx) > 80 * d) { if (dx < 0) showEpgPanel() else recent() }
                return true
            }
        })
        playerView.setOnTouchListener { _, ev -> gd.onTouchEvent(ev) }
    }

    private fun showTouch() {
        val b = touchBar ?: return
        touchName?.text = playing?.let { "${it.num}   ${it.name}" } ?: ""
        b.visibility = View.VISIBLE; b.bringToFront(); toastV.bringToFront()
        showBanner(); b.bringToFront()
        applyDim()
        stayTouch()
    }

    private fun stayTouch() { touchJob?.cancel(); touchJob = lifecycleScope.launch { delay(6000); hideTouch() } }
    private fun hideTouch() { touchJob?.cancel(); touchBar?.visibility = View.GONE }

    // ---------------- adapters ----------------

    inner class GroupAdapter : RecyclerView.Adapter<GroupAdapter.H>() {
        inner class H(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById<TextView>(R.id.name).side(); val count: TextView = v.findViewById<TextView>(R.id.count).side()
        }
        /** this screen's own copy: the app builds the lists again behind the screens, and a list that became shorter
         *  under the remote closed the app ("Inconsistency detected", owner, 25 Dec 2026) */
        var items: List<Group> = emptyList()
            private set
        fun show(l: List<Group>) { items = l.toList(); notifyDataSetChanged() }
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = H(LayoutInflater.from(p.context).inflate(R.layout.item_group_hp, p, false))
        override fun onBindViewHolder(h: H, i: Int) {
            val g = items[i]
            h.name.raw(g.id != Api.FAV && g.id != Api.ALL && g.id != Api.SEARCH); h.name.text = g.name; h.count.text = if (g.id == Api.SEARCH) "" else "Total : " + g.channels.size
            h.itemView.isActivated = g.id == group?.id
            h.name.text = (if (Parental.isLocked(g.id, g.name)) "🔒 " else "") + g.name
            h.itemView.setOnClickListener {
                if (g.id == Api.SEARCH) { openSearch(); return@setOnClickListener }
                if (g.channels.isEmpty()) return@setOnClickListener
                Parental.ask(this@LiveActivity) { groupsPanel.visibility = View.GONE; channelsRv.post { showGroup(g); groupAdapter.notifyDataSetChanged() } }
            }
            h.itemView.setOnKeyListener { _, k, e ->
                if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val p = h.bindingAdapterPosition
                when {
                    k == KeyEvent.KEYCODE_DPAD_RIGHT -> { closeGroups(); true }
                    // ◀ to the first group, ◀ again on the first to the last (owner, 1 Dec 2026)
                    k == KeyEvent.KEYCODE_DPAD_LEFT -> { if (e.repeatCount == 0) groupsRv.jump(if (p == 0) itemCount - 1 else 0); true }
                    else -> false
                }
            }
        }
    }

    inner class ChannelAdapter : RecyclerView.Adapter<ChannelAdapter.H>() {
        /** this screen's own copy (Favorites' list is changed by a held OK while it is on the screen) */
        var items: List<Channel> = emptyList()
            private set
        fun show(l: List<Channel>) { items = l.toList(); notifyDataSetChanged() }
        /** the same channels in the same order, with the same names and logos */
        fun same(l: List<Channel>) = l.size == items.size && l.indices.all { i -> val a = l[i]; val b = items[i]; a.id == b.id && a.num == b.num && a.name == b.name && a.logo == b.logo }
        fun swap(l: List<Channel>) { items = l.toList() }
        fun move(from: Int, to: Int) {
            if (from !in items.indices || to !in items.indices) return
            items = items.toMutableList().apply { add(to, removeAt(from)) }; notifyItemMoved(from, to)
        }
        private val carried by lazy { android.graphics.drawable.GradientDrawable().apply { setColor(0); setStroke(px(3f), 0xFFF2C230.toInt()); cornerRadius = px(8f).toFloat() } }
        inner class H(v: View) : RecyclerView.ViewHolder(v) {
            val num: TextView = v.findViewById(R.id.num); val logo: ImageView = v.findViewById(R.id.logo)
            val name: TextView = v.findViewById(R.id.name); val now: TextView = v.findViewById(R.id.now)
            val fav: View = v.findViewById(R.id.fav)
        }
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int): H {
            val h = H(LayoutInflater.from(p.context).inflate(R.layout.item_channel_hp, p, false))
            // the focused channel's whole name scrolls (a long name was cut with "…"), once the remote rests on it:
            // started at every step it laid the whole screen out again each time (the lag, owner, 25 Dec 2026)
            val roll = Runnable { if (h.itemView.isFocused) h.name.isSelected = true }
            h.itemView.setOnFocusChangeListener { v, f ->
                v.removeCallbacks(roll)
                if (f) { v.postDelayed(roll, 450); items.getOrNull(h.bindingAdapterPosition)?.let { onFocusChannel(it) } }
                else if (h.name.isSelected) h.name.isSelected = false
            }
            h.itemView.setOnClickListener {
                val c = items.getOrNull(h.bindingAdapterPosition) ?: return@setOnClickListener
                when {
                    overlay -> { play(c); hideOverlay(); showBanner() }
                    playing?.id == c.id -> { why.now(); setFull(true) }
                    else -> play(c)
                }
            }
            h.itemView.setOnLongClickListener {
                if (pulling) return@setOnLongClickListener false        // held to be pulled
                val i = h.bindingAdapterPosition
                items.getOrNull(i)?.let { if (group?.id == Api.FAV && searchQ == null) favMenu(i) else fav(it) }; true
            }
            h.itemView.setOnKeyListener { _, k, e ->
                if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when {
                    // a new press only: ◀ kept a moment too long in full screen opened the list and the groups on top of it
                    k == KeyEvent.KEYCODE_DPAD_LEFT -> { if (e.repeatCount == 0) openGroups(); true }
                    // ▲▼: RemoteList
                    else -> false
                }
            }
            return h
        }
        override fun onBindViewHolder(h: H, i: Int) {
            val c = items[i]
            h.num.text = if (i == carry || pulling) "⇅" else c.num.toString()
            h.itemView.foreground = if (i == carry) carried else null
            h.name.text = c.name
            h.now.text = if (playing?.id == c.id) "▶ Playing" else ""
            h.itemView.isActivated = playing?.id == c.id
            h.fav.visibility = if (c.id.toString() in Prefs.favorites) View.VISIBLE else View.GONE
            LogoBadge.into(h.logo, c)
        }
    }

    inner class ProgramAdapter : RecyclerView.Adapter<ProgramAdapter.H>() {
        var items: List<Program> = emptyList()
        inner class H(v: View) : RecyclerView.ViewHolder(v) {
            val time: TextView = v.findViewById(R.id.time); val title: TextView = v.findViewById(R.id.title)
        }
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = H(LayoutInflater.from(p.context).inflate(R.layout.item_program_hp, p, false))
        override fun onBindViewHolder(h: H, i: Int) {
            val p = items[i]
            h.time.text = time.format(Date(p.start * 1000)) + " – " + time.format(Date(p.stop * 1000))
            h.title.text = Reminders.mark(currentChannelForPrograms(), p.start) + p.title
            // NOW in a yellow card (story, how far), NEXT in a light card under it, the rest plain (owner, 1 Dec 2026:
            // "see the guide on the right clearly, now and next")
            h.time.text = time.format(Date(p.start * 1000)) + " – " + time.format(Date(p.stop * 1000))
            val now = p.now()
            val next = !now && (i == 0 || items[i - 1].now())
            val dark = 0xFF0D1A30.toInt()
            when {
                now -> h.itemView.setBackgroundResource(R.drawable.hp_now)
                next -> h.itemView.setBackgroundColor(0xFF21406E.toInt())
                else -> h.itemView.background = null
            }
            h.title.setTextColor(if (now) dark else 0xFFFFFFFF.toInt()); h.time.setTextColor(if (now) dark else 0xFF9FB0CC.toInt())
            val tag = h.itemView.findViewById<TextView>(R.id.tag)
            tag.visibility = if (now || next) View.VISIBLE else View.GONE
            tag.text = if (now) "NOW" else "NEXT"
            tag.setTextColor(if (now) 0xFFF2C230.toInt() else dark)
            tag.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 3 * resources.displayMetrics.density; setColor(if (now) dark else 0xFFF2C230.toInt()) }
            val desc = h.itemView.findViewById<TextView>(R.id.desc)
            desc.visibility = if (now && p.desc.isNotBlank()) View.VISIBLE else View.GONE
            desc.text = p.desc; desc.setTextColor(0xFF33405A.toInt())
            val bar = h.itemView.findViewById<ProgressBar>(R.id.bar)
            bar.visibility = if (now) View.VISIBLE else View.GONE
            val nowS = System.currentTimeMillis() / 1000
            bar.progress = if (p.stop > p.start) ((nowS - p.start) * 1000 / (p.stop - p.start)).toInt().coerceIn(0, 1000) else 0
        }
    }

    private fun currentChannelForPrograms() = focused?.id ?: -1

    /** the channel's guide for the coming days; OK on a coming program sets / removes a reminder */
    inner class GuideAdapter : RecyclerView.Adapter<GuideAdapter.H>() {
        var items: List<Program> = emptyList()
        var channel: Channel? = null
        inner class H(v: View) : RecyclerView.ViewHolder(v) {
            val day: TextView = v.findViewById(R.id.day); val row: View = v.findViewById(R.id.row)
            val time: TextView = v.findViewById(R.id.time); val title: TextView = v.findViewById(R.id.title)
            val desc: TextView = v.findViewById(R.id.desc); val mark: TextView = v.findViewById(R.id.mark)
        }
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int): H {
            val h = H(LayoutInflater.from(p.context).inflate(R.layout.item_guide, p, false))
            h.row.setOnClickListener {
                val pr = items.getOrNull(h.bindingAdapterPosition) ?: return@setOnClickListener
                val c = channel ?: return@setOnClickListener
                if (pr.now()) { epgPanel.visibility = View.GONE; return@setOnClickListener }
                if (Api.keeps(c, pr.start)) { openFromStart(c, pr) { epgPanel.visibility = View.GONE }; return@setOnClickListener }
                val pos = h.bindingAdapterPosition
                planDialog(c, pr.start, pr.stop, pr.title) { notifyItemChanged(pos) }
            }
            return h
        }
        override fun onBindViewHolder(h: H, i: Int) {
            val p = items[i]
            val d = dayF.format(Date(p.start * 1000))
            val prev = items.getOrNull(i - 1)?.let { dayF.format(Date(it.start * 1000)) }
            h.day.visibility = if (d != prev) View.VISIBLE else View.GONE
            h.day.text = if (d == dayF.format(Date())) "Today" else d
            h.time.text = time.format(Date(p.start * 1000))
            h.title.text = p.title
            h.desc.text = p.desc
            val c = channel
            h.mark.text = when {
                p.now() -> "LIVE"
                c != null && p.stop <= System.currentTimeMillis() / 1000 -> "↺"
                c != null && Reminders.has(c.id, p.start) -> "⏰"
                else -> ""
            }
            h.mark.setTextColor(getColor(if (p.now()) R.color.live else R.color.accent))
        }
    }
}
