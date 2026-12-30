package com.saudi1.tv

import android.graphics.Outline
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Multiview (owner, 25 Nov 2026): as many screens as the device has playlists (each screen its own playlist, so no
 *  provider cuts one off): 2 playlists = 2 screens; 3 or 4 = a choice of 2, 3 or 4 (⋮ › Screens). A Chromecast decodes
 *  2 pictures at most. One tap (OK) on a screen makes it the big one, a tap on the big one = all the same size;
 *  ⋮ (MENU) or hold OK = the options of the selected screen. CH+/CH- (▲▼ where no screen is above/below) = next/previous channel. */
class MultiviewActivity : BaseActivity() {
    private class Tile(val root: View, val pv: PlayerView, var player: ExoPlayer, val bar: View, val logo: ImageView,
                       val name: TextView, val now: TextView, val sound: TextView, val empty: View) {
        var channel: Channel? = null
        var src: OtherList? = null     // null = the device's playlist in use; else one of its other playlists
        var tries = 0
        var lastPos = -1L; var still = 0
        /** it plays the lighter copy of a 4K channel */
        var lite = false
        /** the last picture of the live screen, until the first one comes here */
        var pic: ImageView? = null
        var ear: androidx.media3.common.Player.Listener? = null
    }
    /** the player that came in from the live screen with its channel (Handover) */
    private var given: ExoPlayer? = null
    private var givenStandard = false
    private var gone: Tile? = null       // the screen whose player went out again
    private var leaving = false
    private val tiles = ArrayList<Tile>()
    private lateinit var stage: android.widget.FrameLayout
    private var gap = 0
    private var dots: View? = null
    private var sel = 0          // the selected screen (touch: the last one tapped; remote: the focused one)

    /** how many screens this device may show: one per playlist, at least 2, at most 4 (2 on a Chromecast) */
    private fun maxScreens(): Int {
        val cap = if (android.os.Build.MODEL.contains("Chromecast", true) || android.os.Build.MODEL.contains("Google TV", true)) 2 else 4
        val lists = Device.playlists().count { it.optString("user").isNotEmpty() }
        return lists.coerceIn(2, cap)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val most = maxScreens()
        val n = App.prefs.getInt("mv_n", most).coerceIn(2, most)
        val two = n == 2
        gap = if (two) 0 else (5 * d).toInt()
        stage = android.widget.FrameLayout(this).apply { setBackgroundResource(R.drawable.multi_screen_bg) }
        setContentView(stage)
        fill = App.prefs.getBoolean("mv_fill", false)
        big = App.prefs.getInt("mv_big", -1).takeIf { it in 0 until n } ?: -1
        val ring = android.graphics.drawable.GradientDrawable().apply { setColor(0); setStroke((2.5f * d).toInt(), getColor(R.color.accent)); cornerRadius = if (two) 0f else 15 * d }
        val round = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, 15 * d) }
        }
        val came = Handover.take()      // the channel that is on comes in as it is: nothing is started again
        for (i in 0 until n) {
            val v = LayoutInflater.from(this).inflate(R.layout.item_multiview, stage, false)
            if (two) { v.setPadding(0, 0, 0, 0); v.background = null } else v.findViewById<View>(R.id.clip).apply { outlineProvider = round; clipToOutline = true }
            val pv = v.findViewById<PlayerView>(R.id.pv)
            // no audio focus: with it, each new screen took the focus and the other one paused (froze)
            val here = if (i == 0) came else null
            val p = here?.player ?: Players.make(this, live = true, audioFocus = false, maxHd = true, noEffects = true)
            if (here == null) pv.player = p
            else { given = p; givenStandard = here.standard; p.setAudioAttributes(p.audioAttributes, false); here.onto(pv) }
            val t = Tile(v, pv, p, v.findViewById(R.id.bar), v.findViewById(R.id.logo), v.findViewById(R.id.name),
                v.findViewById(R.id.now), v.findViewById(R.id.sound), v.findViewById(R.id.empty))
            // texture views (item_multiview.xml): a small screen can lie on top of the big one and screens can move
            // without their picture going black (25 Nov 2026: with surface views the big screen stayed black)
            v.id = View.generateViewId()
            stage.addView(v, android.widget.FrameLayout.LayoutParams(10, 10))
            if (here?.still != null) t.pic = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setImageBitmap(here.still) }
                .also { v.findViewById<android.widget.FrameLayout>(R.id.clip).addView(it, 1, android.widget.FrameLayout.LayoutParams(-1, -1)); it.postDelayed({ picOff(t) }, 1500) }
            val idx = i
            v.setOnClickListener { sel = idx; tap(idx) }
            v.setOnLongClickListener { sel = idx; if (tiles[idx].channel != null) leave(tiles[idx]); true }   // touch; the remote's OK is read in dispatchKeyEvent
            v.setOnFocusChangeListener { view, f ->
                view.foreground = if (f) ring else null
                if (f) { sel = idx; sound(idx); flash(tiles[idx]) }
            }
            tiles.add(t)
            // a screen that fails or stops moving starts again by itself (then its other quality)
            t.ear = object : androidx.media3.common.Player.Listener {
                // by player, not by screen: the screens can change places
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) { tiles.firstOrNull { it.player === p }?.let { recover(it) } }
                override fun onRenderedFirstFrame() { picOff(t) }
            }.also { p.addListener(it) }
        }
        // ⋮ : the options of the selected screen (phones and tablets; the remote has MENU)
        if (isTouch) dots = TextView(this).apply {
            text = "⋮"; textSize = 26f; setTextColor(0xFFFFFFFF.toInt()); gravity = android.view.Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x99000000.toInt()) }
            setOnClickListener { menu(sel) }
        }.also { stage.addView(it, android.widget.FrameLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt(), android.view.Gravity.TOP or android.view.Gravity.END).apply {
            val m = (12 * d).toInt(); setMargins(m, m, m, m) }) }
        // the channel that came in shrinks from the whole TV to its place, and the others come in from the right
        stage.post {
            if (came != null && Handover.on) { val w = stage.width; val h = stage.height; laid = true
                tiles.forEachIndexed { k, t -> at(t, if (k == 0) intArrayOf(0, 0, w, h) else intArrayOf(w, h / 4, w / 2, h / 2)) } }
            relayout()
        }
        lifecycleScope.launch {
            while (true) {
                kotlinx.coroutines.delay(4000)
                for (t in tiles) {
                    if (t.channel == null || leaving) continue
                    val pos = t.player.currentPosition
                    if (t.player.playWhenReady && pos == t.lastPos) { if (++t.still >= 3) { t.still = 0; recover(t) } } else t.still = 0
                    t.lastPos = pos
                }
            }
        }
        first = came?.channel ?: Api.byId[intent.getIntExtra("channel", -1)]?.takeIf { it.id > 0 }
        // each other screen gets its own playlist of the device, in order (none left: it shares the one in use)
        others = Device.playlists().filter { it.optString("name") != Device.active && it.optString("user").isNotEmpty() }.map { OtherList.of(it) }
        came?.channel?.let { c -> tiles[0].src = others.firstOrNull { it.owns(c) } }       // it came from another playlist before
        if (first != null) set(0, first, running = came != null)
        if (came?.still != null && !Handover.dark(came.still)) stage.postDelayed({ cameAlong(false) }, 2500)
        fillOthers()
        if (n == 2) {
            // ◀ ▶ ▲ ▼ always go to the other screen (the small one can lie inside the big one)
            val a = tiles[0].root; val b = tiles[1].root
            a.nextFocusRightId = b.id; a.nextFocusLeftId = b.id; a.nextFocusUpId = b.id; a.nextFocusDownId = b.id
            b.nextFocusRightId = a.id; b.nextFocusLeftId = a.id; b.nextFocusUpId = a.id; b.nextFocusDownId = a.id
        }
        tiles[0].root.post { tiles[0].root.requestFocus() }
    }

    private var first: Channel? = null
    private var fill = false
    /** -1 = all the same size, else the index of the big screen (the others small); screens move, pictures stay */
    private var big = -1

    /** where every screen goes: all the same size, or one big and the others small */
    private fun relayout() {
        val sw = stage.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val sh = stage.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val n = tiles.size
        val goal = LinkedHashMap<Tile, IntArray>()
        fun put(t: Tile, x: Int, y: Int, w: Int, h: Int) { goal[t] = intArrayOf(x, y, w, h) }
        // the big screen first, then the others in their order
        val order = if (big in tiles.indices) listOf(tiles[big]) + tiles.filterIndexed { k, _ -> k != big } else tiles
        val zoom = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        val fit = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
        tiles.forEach { it.pv.resizeMode = fit }
        if (n == 2 && big < 0) {
            // the same size, side by side; fill = each half of the TV all picture (the sides cut)
            val w = sw / 2; val h = if (fill) sh else minOf(sh, w * 9 / 16)
            tiles.forEachIndexed { k, t -> put(t, k * w, (sh - h) / 2, w, h); if (fill) t.pv.resizeMode = zoom }
        } else if (n == 2) {
            // big = the whole TV, small = a picture in the corner on top of it
            put(order[0], 0, 0, sw, sh)
            val w = sw * 30 / 100; val m = sw * 2 / 100; val h = w * 9 / 16
            put(order[1], sw - w - m, sh - h - m, w, h)
        } else if (big < 0) {
            // 3 or 4 the same size: two rows of two (three: the last one in the middle of the second row)
            val w = (sw - gap * 3) / 2; val h = minOf((sh - gap * 3) / 2, w * 9 / 16)
            val top = (sh - h * 2 - gap) / 2
            tiles.forEachIndexed { k, t ->
                val row = k / 2; val col = k % 2
                val x = if (n == 3 && k == 2) (sw - w) / 2 else gap + col * (w + gap)
                put(t, x, top + row * (h + gap), w, h)
            }
        } else {
            // one big on the left, the others small in a column on the right
            val sideW = (sw - gap * 3) * 30 / 100
            val bigW = sw - gap * 3 - sideW
            val bigH = minOf(sh - gap * 2, bigW * 9 / 16)
            put(order[0], gap, (sh - bigH) / 2, bigW, bigH)
            val k = n - 1
            val h = minOf((sh - gap * (k + 1)) / k, sideW * 9 / 16)
            val top = (sh - h * k - gap * (k - 1)) / 2
            for (j in 1 until n) put(order[j], gap * 2 + bigW, top + (j - 1) * (h + gap), sideW, h)
        }
        for (j in 1 until n) order[j].root.bringToFront()
        dots?.bringToFront()
        slide(goal)
    }

    // ---- the screens glide to their places (owner, 29 Dec 2026: "smoother"); Settings › Smooth Multiview off: they jump
    private var laid = false
    private var sliding: android.animation.ValueAnimator? = null
    private fun at(t: Tile, r: IntArray) {
        val lp = t.root.layoutParams as android.widget.FrameLayout.LayoutParams
        lp.gravity = android.view.Gravity.TOP or android.view.Gravity.START
        lp.leftMargin = r[0]; lp.topMargin = r[1]; lp.width = r[2]; lp.height = r[3]
        t.root.layoutParams = lp
    }
    private fun slide(goal: Map<Tile, IntArray>, then: () -> Unit = { }) {
        sliding?.cancel(); sliding = null
        if (!laid || !Handover.on) { goal.forEach { (t, r) -> at(t, r) }; laid = true; then(); return }
        val from = goal.keys.associateWith { t -> (t.root.layoutParams as android.widget.FrameLayout.LayoutParams).let { intArrayOf(it.leftMargin, it.topMargin, it.width, it.height) } }
        sliding = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260; interpolator = android.view.animation.DecelerateInterpolator(1.8f)
            addUpdateListener { a -> val f = a.animatedValue as Float
                goal.forEach { (t, r) -> val o = from.getValue(t); at(t, IntArray(4) { k -> Math.round(o[k] + (r[k] - o[k]) * f) }) } }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var stopped = false
                override fun onAnimationCancel(a: android.animation.Animator) { stopped = true }
                override fun onAnimationEnd(a: android.animation.Animator) { if (!stopped) then() }
            })
            start()
        }
    }
    /** did the picture come over with its channel? Looked at twice; black both times = started here, as before */
    private fun cameAlong(again: Boolean) {
        val t = tiles.firstOrNull { it.player === given } ?: return
        if (isFinishing || isDestroyed || leaving || t.channel == null || t.lite || !t.player.isPlaying) return
        val v = t.pv.videoSurfaceView as? android.view.TextureView ?: return
        if (!Handover.lost(try { if (v.isAvailable) v.getBitmap(32, 18) else null } catch (e: Throwable) { null })) return
        if (!again) { stage.postDelayed({ cameAlong(true) }, 900); return }
        Handover.bad("mv_in_bad"); t.player.stop(); set(tiles.indexOf(t), t.channel)
    }
    private fun picOff(t: Tile) { val p = t.pic ?: return; t.pic = null; (p.parent as? android.view.ViewGroup)?.removeView(p) }

    /** out of Multiview: this screen grows to the whole TV and goes on on the live screen with its player. What cannot go on
     *  (the light copy of a 4K channel, one that does not play) is started there, as before */
    private fun leave(t: Tile) {
        if (leaving) return
        val c = t.channel ?: run { finish(); return }
        val p = t.player
        if (!Handover.out || t.lite || p.playbackState != androidx.media3.common.Player.STATE_READY || !p.playWhenReady) { openFull(c); return }
        leaving = true
        tiles.forEach { if (it !== t) { it.player.stop(); it.root.visibility = View.INVISIBLE } }
        p.volume = 1f
        hide[t]?.let { t.bar.removeCallbacks(it) }; t.bar.animate().cancel(); t.bar.visibility = View.GONE; dots?.visibility = View.GONE
        t.root.foreground = null; t.root.bringToFront(); t.pv.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
        slide(mapOf(t to intArrayOf(0, 0, stage.width, stage.height))) {
            if (isFinishing || isDestroyed) return@slide
            if (p.playbackState == androidx.media3.common.Player.STATE_IDLE || p.playbackState == androidx.media3.common.Player.STATE_ENDED) { openFull(c); return@slide }
            val still = try { (t.pv.videoSurfaceView as? android.view.TextureView)?.let { v -> if (v.isAvailable && v.width > 1) v.getBitmap(v.width / 2, v.height / 2) else null } } catch (e: Throwable) { null }
            t.ear?.let { p.removeListener(it) }
            gone = t
            Handover.put(Handover.Show(p, c, still, p === given && givenStandard, t.pv))
            startActivity(android.content.Intent(this, LiveActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
    }
    /** Back: the first screen goes on as the whole picture (the next one when that is empty) */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { val t = tiles.firstOrNull { it.channel != null }; if (t != null) leave(t) else finish() }

    /** two screens change places without connecting again: the players swap their pictures */
    private fun swap(i: Int, j: Int) {
        if (i == j) return
        val a = tiles[i]; val b = tiles[j]
        val pa = a.player; val pb = b.player
        a.pv.player = null; b.pv.player = null
        a.player = pb; b.player = pa
        a.pv.player = pb; b.pv.player = pa
        val c = a.channel; a.channel = b.channel; b.channel = c
        val sr = a.src; a.src = b.src; b.src = sr
        for (t in listOf(a, b)) {
            t.tries = 0; t.still = 0; t.lastPos = -1
            val ch = t.channel
            t.empty.visibility = if (ch == null) View.VISIBLE else View.GONE
            t.bar.visibility = if (ch == null) View.GONE else View.VISIBLE
            if (ch != null) { t.name.text = "${ch.num}   ${ch.name}" + (t.src?.let { "   ·   " + it.name } ?: ""); t.now.text = ""; LogoBadge.into(t.logo, ch) }
            else (t.empty as? TextView)?.text = "＋\nAdd a channel" + (t.src?.let { "\n(${it.name})" } ?: "")
        }
    }

    /** one tap: an empty screen = choose its channel; a small screen = it becomes the big one; the big one = all the same size */
    private fun tap(i: Int) {
        if (tiles[i].channel == null) { pick(i); return }
        if (big == i) { setBig(-1); say("Same size") } else { setBig(i); say("Big") }
        tiles[i].root.requestFocus(); sel = i; sound(i)
    }
    private fun say(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    private var okHeld = false
    private var okDown = false

    private fun setBig(i: Int) { big = i; App.prefs.edit().putInt("mv_big", i).apply(); relayout() }

    /** two screens: whole picture (16:9, black above / below) or fill the TV (the sides of each picture are cut) */
    private fun setFill(on: Boolean) {
        fill = on; App.prefs.edit().putBoolean("mv_fill", on).apply()
        relayout()
    }
    private var others: List<OtherList> = emptyList()

    /** "Second screen · which playlist?" — the same one, or another playlist of this device (its own connection) */
    private fun choosePlaylist(title: String = "Other screen", now: OtherList? = null, done: (OtherList?) -> Unit) {
        // every playlist of the device, the one in use marked; a playlist another screen uses shares its connection
        val names = arrayOf("${Device.active}" + (if (now == null) "   ✓" else "")) + others.map { it.name + (if (it === now) "   ✓" else "") }
        AlertDialog.Builder(this).setTitle("$title · which playlist?").setItems(names) { _, w -> done(if (w == 0) null else others[w - 1]) }
            .setOnCancelListener { if (title == "Other screen") done(others.firstOrNull()) }.show()
    }

    /** screen k (k ≥ 1) gets the k-th other playlist of the device (none left: the one in use), and a channel:
     *  the same as screen 0's there, else one of the last watched */
    private fun fillOthers() {
        val recent = History.ids().filter { it != first?.id && it > 0 }.mapNotNull { Api.byId[it] }
        // the playlists the first screen does not use, in order (null = the one in use)
        val free = (listOf<OtherList?>(null) + others).filter { it !== tiles[0].src }
        tiles.forEachIndexed { k, t ->
            if (k == 0) return@forEachIndexed
            val src = free.getOrNull(k - 1)
            t.src = src
            val want = recent.getOrNull(k - 1) ?: first?.takeIf { it.url.isEmpty() }
            // the first screen is on another playlist: this one has the playlist in use, and starts empty with its list
            if (src == null && tiles[0].src != null && k == 1) { if (!pickedOnce) { pickedOnce = true; t.root.post { t.root.requestFocus(); pick(k) } }; return@forEachIndexed }
            if (src == null) { want?.let { set(k, it) }; return@forEachIndexed }
            (t.empty as? TextView)?.text = "＋\nAdd a channel\n(${src.name})"
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) { try { src.load() } catch (e: Exception) { false } }
                if (!ok) { (t.empty as? TextView)?.text = "${src.name}: could not load"; return@launch }
                // a screen of another playlist starts empty with its channel list open: the viewer picks (owner, 1 Dec 2026)
                if (t.src === src && t.channel == null && !pickedOnce) { pickedOnce = true; tiles[k].root.requestFocus(); pick(k) }
            }
        }
    }

    private fun recover(t: Tile) {
        val c = t.channel ?: return
        t.tries++
        val pick = if (t.src != null) t.src!!.let { lightIn(it, c) } else if (t.tries % 2 == 0) Api.qualities(c).filter { it.id != c.id }.getOrNull(t.tries / 2 - 1) ?: light(c) else light(c)
        // most subscriptions allow ONE stream at a time: a second screen is refused by the provider. Two tries only,
        // so the other screen is not kicked off again and again.
        if (t.tries > 2) { t.now.text = if (t.src != null) "⚠ ${t.src?.name}: not available right now" else "⚠ The subscription allows 1 screen — add a 2nd playlist on the admin site"; hide[t]?.let { t.bar.removeCallbacks(it) }; t.bar.alpha = 1f; t.bar.visibility = View.VISIBLE; return }
        t.now.text = "Reconnecting…"; flash(t); t.lite = pick.id != c.id
        t.player.setMediaItem(MediaItem.fromUri(Api.streamUrl(pick)))
        t.player.prepare(); t.player.playWhenReady = true
    }

    /** the channel name shows for 4 s (new channel, or the screen gets the focus), then fades away: all picture */
    private val hide = HashMap<Tile, Runnable>()
    private fun flash(t: Tile) {
        if (t.channel == null) return
        hide[t]?.let { t.bar.removeCallbacks(it) }
        t.bar.animate().cancel(); t.bar.alpha = 1f; t.bar.visibility = View.VISIBLE
        val r = Runnable { t.bar.animate().alpha(0f).setDuration(400).withEndAction { t.bar.visibility = View.INVISIBLE }.start() }
        hide[t] = r; t.bar.postDelayed(r, 4000)
    }

    private fun sound(i: Int) {
        tiles.forEachIndexed { k, t ->
            t.player.volume = if (k == i) 1f else 0f
            t.sound.visibility = if (k == i && t.channel != null) View.VISIBLE else View.GONE
        }
    }

    /** [running]: it came in playing (Handover) */
    private fun set(i: Int, c: Channel?, running: Boolean = false) {
        val t = tiles[i]
        t.channel = c; t.tries = 0; t.still = 0; t.lastPos = -1
        t.empty.visibility = if (c == null) View.VISIBLE else View.GONE
        t.bar.visibility = if (c == null) View.GONE else View.VISIBLE
        if (c != null) flash(t)
        if (c == null) { t.player.stop(); t.player.clearMediaItems(); sound(tiles.indexOfFirst { it.root.hasFocus() }.coerceAtLeast(0)); return }
        t.name.text = "${c.num}   ${c.name}" + (t.src?.let { "   ·   " + it.name } ?: ""); t.now.text = ""
        LogoBadge.into(t.logo, c)
        // the TV's chip decodes 2 pictures at once only when they are light: a 4K / HEVC channel plays in its HD copy
        // (one that came in from the live screen as it was gives way to its HD copy only now, when a second one starts)
        if (running) t.lite = false
        else {
            for (o in tiles) { val oc = o.channel; if (o === t || oc == null || o.lite) continue
                val l = o.src?.let { lightIn(it, oc) } ?: light(oc); if (l.id == oc.id) continue
                o.lite = true; o.player.setMediaItem(MediaItem.fromUri(Api.streamUrl(l))); o.player.prepare(); o.player.playWhenReady = true }
            val l = t.src?.let { lightIn(it, c) } ?: light(c); t.lite = l.id != c.id
            t.player.setMediaItem(MediaItem.fromUri(Api.streamUrl(l)))
            t.player.prepare(); t.player.playWhenReady = true
        }
        sound(tiles.indexOfFirst { it.root.hasFocus() }.coerceAtLeast(0))
        if (t.src != null) return
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { Api.guide(c) }
            val now = System.currentTimeMillis() / 1000
            if (t.channel?.id == c.id) t.now.text = list.firstOrNull { it.now(now) }?.title ?: ""
        }
    }

    private val heavy = Regex("(?i)\\b(4k|uhd|8k|hevc|h265|2160p?|3840p?|raw)\\b")
    private fun light(c: Channel): Channel {
        if (!heavy.containsMatchIn(c.name)) return c
        val q = Api.qualities(c).filter { !heavy.containsMatchIn(it.name) }
        return q.firstOrNull { Regex("(?i)\\bfhd|1080").containsMatchIn(it.name) } ?: q.firstOrNull { Regex("(?i)\\bhd\\b").containsMatchIn(it.name) } ?: q.firstOrNull() ?: c
    }

    /** the same for a channel of the other playlist: its HD copy there when the channel is 4K / HEVC */
    private var pickedOnce = false
    private fun lightIn(src: OtherList, c: Channel): Channel {
        if (!heavy.containsMatchIn(c.name)) return c
        val b = Api.baseName(c.name)
        val q = src.groups.asSequence().flatMap { it.channels.asSequence() }.filter { Api.baseName(it.name) == b && !heavy.containsMatchIn(it.name) }.toList()
        return q.firstOrNull { Regex("(?i)\\bfhd|1080").containsMatchIn(it.name) } ?: q.firstOrNull() ?: c
    }

    private fun hasTile(i: Int, dir: Int): Boolean {
        val f = tiles[i].root.focusSearch(dir) ?: return false
        return tiles.any { t -> t.root === f || (f.parent as? View)?.let { p -> generateSequence(p) { it.parent as? View }.any { it === t.root } } == true }
    }
    /** the next / previous channel of the group the screen's channel is in (its own playlist for another playlist) */
    private fun zap(i: Int, dir: Int) {
        val c = tiles[i].channel ?: return
        val src = tiles[i].src
        val list = if (src == null) (Api.group(c.group)?.channels ?: Api.groups.firstOrNull { g -> g.channels.any { it.id == c.id } }?.channels)
            else src.groups.firstOrNull { g -> g.channels.any { it.id == c.id } }?.channels
        val l = list?.filter { it.id > 0 || it.url.isNotEmpty() } ?: return
        if (l.size < 2) return
        val at = l.indexOfFirst { it.id == c.id }.coerceAtLeast(0)
        val n = l[(at + dir + l.size) % l.size]
        set(i, n); say("${n.num}   ${n.name}")
    }

    private fun pick(i: Int) {
        val src = tiles[i].src
        if (src != null) {
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) { try { src.load() } catch (e: Exception) { false } }
                if (!ok) { android.widget.Toast.makeText(this@MultiviewActivity, "${src.name}: could not load", android.widget.Toast.LENGTH_LONG).show(); return@launch }
                AlertDialog.Builder(this@MultiviewActivity).setTitle("${src.name} · group").setItems(src.groups.map { it.name }.toTypedArray()) { _, g ->
                    val gr = src.groups[g]
                    AlertDialog.Builder(this@MultiviewActivity).setTitle(gr.name).setItems(gr.channels.map { "${it.num}   ${it.name}" }.toTypedArray()) { _, k -> set(i, gr.channels[k]) }.show()
                }.show()
            }
            return
        }
        val gs = Api.groups.filter { it.channels.isNotEmpty() }
        val recent = History.ids().mapNotNull { Api.byId[it] }.take(5)
        val names = recent.map { "↺   ${it.num}   ${it.name}" } + gs.map { "▸   " + it.name }
        AlertDialog.Builder(this).setTitle("Channel for this screen").setItems(names.toTypedArray()) { _, w ->
            if (w < recent.size) { set(i, recent[w]); return@setItems }
            val g = gs[w - recent.size]
            AlertDialog.Builder(this).setTitle(g.name).setItems(g.channels.map { "${it.num}   ${it.name}" }.toTypedArray()) { _, k -> set(i, g.channels[k]) }.show()
        }.show()
    }

    private fun openFull(c0: Channel) {
        // a channel of the other playlist opens full screen as the same channel of the playlist in use
        val c = if (Api.byId[c0.id]?.name == c0.name && c0.url.isEmpty()) c0 else Api.qualities(c0).firstOrNull { Api.byId[it.id] != null && it.url.isEmpty() }
        // a channel only the other playlist has (owner, 1 Dec 2026: "full screen goes back to the first one") plays
        // full screen from that playlist itself
        val i = android.content.Intent(this, LiveActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        Handover.coming = true
        if (c != null) i.putExtra("channel", c.id) else { LiveActivity.external = c0; i.putExtra("external", true) }
        startActivity(i)
        finish()
    }

    /** ⋮ / MENU: the options of screen i, and how many screens */
    private fun menu(i0: Int) {
        val i = i0.coerceIn(0, tiles.lastIndex)
        val items = arrayListOf("Change channel", "Remove channel", "Full screen")
        if (others.isNotEmpty()) items.add("Change playlist")
        val most = maxScreens()
        val screensItem = if (most > 2) "Screens: ${tiles.size}  (2 – $most)" else null
        screensItem?.let { items.add(it) }
        val fillItem = if (tiles.size == 2 && big < 0) (if (fill) "Show the whole picture" else "Fill the screen (crop the sides)") else null
        fillItem?.let { items.add(it) }
        val sizeItem = if (big == i) "All the same size" else "Make this screen big"
        items.add(sizeItem)
        AlertDialog.Builder(this).setTitle(tiles[i].channel?.name ?: "Screen ${i + 1}").setItems(items.toTypedArray()) { _, w ->
            when (items[w]) {
                "Change channel" -> pick(i)
                "Remove channel" -> set(i, null)
                "Full screen" -> if (tiles[i].channel != null) leave(tiles[i])
                "Change playlist" -> choosePlaylist("This screen", tiles[i].src) { src -> val c = tiles[i].channel; tiles[i].src = src; set(i, null)
                    if (src == null) c?.let { ch -> (Api.byId[ch.id] ?: Api.byId.values.firstOrNull { Api.baseName(it.name) == Api.baseName(ch.name) } ?: first)?.let { set(i, it) } }
                    else lifecycleScope.launch {
                        val ok = withContext(Dispatchers.IO) { try { src.load() } catch (e: Exception) { false } }
                        if (!ok) { say("${src.name}: could not load"); return@launch }
                        pick(i)
                    } }
                screensItem -> {
                    val opts = (2..most).toList()
                    AlertDialog.Builder(this).setTitle("How many screens").setSingleChoiceItems(opts.map { "$it screens" }.toTypedArray(), opts.indexOf(tiles.size)) { d, k ->
                        d.dismiss(); if (opts[k] != tiles.size) { App.prefs.edit().putInt("mv_n", opts[k]).apply(); recreate() }
                    }.show()
                }
                fillItem -> setFill(!fill)
                sizeItem -> if (big == i) setBig(-1) else { setBig(i); tiles[i].root.requestFocus(); sound(i) }
            }
        }.show()
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (!overlayOpen && e.action == KeyEvent.ACTION_DOWN) {
            val i = tiles.indexOfFirst { it.root.hasFocus() }
            // OK is read here: a short press = big / same size (on release), a hold = that channel full screen
            if ((e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER) && i >= 0) {
                if (e.repeatCount == 0) { okHeld = false; okDown = true }
                // hold OK = this screen's options (change channel, full screen...): TV remotes without a MENU key
                // had no way to change a channel (owner, 27 Nov 2026)
                else if (!okHeld && e.repeatCount >= 1) { okHeld = true; if (tiles[i].channel == null) pick(i) else menu(i) }
                return true
            }
            if (e.keyCode == KeyEvent.KEYCODE_MENU && i >= 0) { menu(i); return true }
            // CH+ / CH- (and ▲▼ where no screen is above / below): the next / previous channel of the same group
            if (i >= 0 && tiles[i].channel != null) {
                val k = e.keyCode
                val dir = when {
                    k == KeyEvent.KEYCODE_CHANNEL_UP || k == KeyEvent.KEYCODE_PAGE_UP -> -1
                    k == KeyEvent.KEYCODE_CHANNEL_DOWN || k == KeyEvent.KEYCODE_PAGE_DOWN -> 1
                    k == KeyEvent.KEYCODE_DPAD_UP && !hasTile(i, View.FOCUS_UP) -> -1
                    k == KeyEvent.KEYCODE_DPAD_DOWN && !hasTile(i, View.FOCUS_DOWN) -> 1
                    else -> 0
                }
                if (dir != 0) { zap(i, dir); return true }
            }
        }
        if (!overlayOpen && e.action == KeyEvent.ACTION_UP && (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER)) {
            val i = tiles.indexOfFirst { it.root.hasFocus() }
            // only a press that began on the screen (not the end of an OK that closed a list)
            if (i >= 0 && okDown) { okDown = false; if (!okHeld) tap(i); okHeld = false; return true }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onPostCreate(b: android.os.Bundle?) {
        super.onPostCreate(b)
        if (!isTouch) android.widget.Toast.makeText(this, "OK: big / same size  ·  Hold OK: options  ·  ▲▼ or CH: change channel", android.widget.Toast.LENGTH_LONG).show()
    }
    override fun onStop() { super.onStop(); tiles.forEach { if (it !== gone) it.player.pause() } }
    override fun onStart() { super.onStart(); tiles.forEach { if (it.channel != null && it !== gone) it.player.play() } }
    override fun onDestroy() { super.onDestroy(); sliding?.cancel(); tiles.forEach { if (it !== gone) it.player.release() } }
}
