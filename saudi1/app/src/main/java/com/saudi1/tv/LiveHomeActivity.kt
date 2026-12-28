package com.saudi1.tv

import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The NVR of this device's home cameras (owner, 9 Dec 2026), set on the admin site; null when it has none. */
/** a way to the NVR: either a direct address (DDNS or IP, forwarded on the home router, no cloud at all) or, when the
 *  owner gave none, the P2P tunnel through Dahua's cloud (DhP2p). The screen uses this the same way either way. */
class Link(val rtspHost: String, val rtspPort: Int, val httpHost: String, val httpPort: Int, val p2p: DhP2p?) {
    val alive: Boolean get() = p2p?.alive ?: true
    fun close() { p2p?.close() }
}

object HomeCams {
    fun conf(): JSONObject? = try { Secure.get("cams").takeIf { it.isNotBlank() }?.let { JSONObject(it) }?.takeIf { it.optString("sn").isNotEmpty() || it.optString("host").isNotEmpty() } } catch (e: Exception) { null }
    @Volatile private var p2p: DhP2p? = null
    @Volatile private var forKey = ""
    @Volatile private var link: Link? = null
    /** the way to the NVR, made once and kept while it answers (blocking: call off the main thread) */
    @Synchronized fun tunnel(): Link {
        val c = conf() ?: throw Exception("No cameras on this device")
        // a direct address: straight RTSP, no cloud, no tunnel (the clean way; needs the port forwarded at home)
        val host = c.optString("host").trim()
        if (host.isNotEmpty()) {
            val rp = c.optInt("rport", 554).let { if (it in 1..65535) it else 554 }
            val wp = c.optInt("wport", 80).let { if (it in 1..65535) it else 80 }
            return Link(host, rp, host, wp, null).also { link = it }
        }
        val k = c.optString("sn") + "|" + c.optString("user") + "|" + c.optString("pass").hashCode()
        link?.let { if (it.p2p?.alive == true && forKey == k && it.rtspPort > 0) return it }
        p2p?.close(); p2p = null
        // Keep each attempt on the configured provider. Never send credentials to a fallback cloud.
        val provider = if (c.optString("cloud") == "amcrest") "amcrest" else "easy4ip"
        val t = DhP2p(CloudRoute.serial(c.optString("sn")), c.optString("user", "admin"),
            c.optString("pass"), provider, true)
        try {
            t.start()
            p2p = t
            forKey = k
            return Link("127.0.0.1", t.rtspPort, "127.0.0.1", t.httpPort, t).also { link = it }
        } catch (e: Exception) {
            t.close()
            throw e
        }
    }
    fun closeTunnel() { p2p?.close(); p2p = null; link = null }
}

/**
 * Live Home (owner, 9 Dec 2026: "inside our app, 1 - 4 - 9 screens, live 24/7, no recording"):
 * the cameras of the owner's Dahua NVR. The 4 and 9 screens are live video (each camera's small stream; a screen the
 * TV cannot play shows the NVR's pictures, fresh every moment); OK on a camera = that camera live, full screen. ◀ ▶ in full screen =
 * the camera before / after; BACK = the screens again. MENU (or hold OK) = 1, 4 or 9 screens.
 */
class LiveHomeActivity : BaseActivity() {
    private lateinit var stage: FrameLayout
    private lateinit var grid: GridLayout
    private lateinit var status: TextView
    private lateinit var hint: TextView
    private var pv: PlayerView? = null
    private var player: ExoPlayer? = null
    private var per = 4
    private var page = 0
    private var full = -1               // the camera shown full screen (0-based), -1 = the screens
    private var count = 4
    private var snaps: Job? = null
    private var tiles = ArrayList<Pair<ImageView, TextView>>()
    private val boxes = ArrayList<FrameLayout>()
    private val gridPlayers = HashMap<Int, ExoPlayer>()
    /** the screens whose video does not play here (too many for the TV): the NVR's pictures there instead */
    private val stills = HashSet<Int>()
    private var http: okhttp3.OkHttpClient? = null
    private var quran: ExoPlayer? = null
    private var quranJob: Job? = null
    private fun quranOn() = App.prefs.getBoolean("home_quran", true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val c = HomeCams.conf()
        if (c == null) {
            android.widget.Toast.makeText(this, "لم يتم إعداد الكاميرات لهذا الجهاز", android.widget.Toast.LENGTH_LONG).show()
            finish()
            return
        }
        count = c.optInt("ch", 4).coerceIn(1, 64)
        per = App.prefs.getInt("home_per", if (count == 1) 1 else if (count <= 4) 4 else 9)
        val d = resources.displayMetrics.density
        stage = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        grid = GridLayout(this)
        stage.addView(grid, FrameLayout.LayoutParams(-1, -1))
        status = TextView(this).apply { setTextColor(0xFFFFFFFF.toInt()); textSize = 20f; gravity = Gravity.CENTER; text = "🏠  Live Home\n\nConnecting to the cameras…" }
        stage.addView(status, FrameLayout.LayoutParams(-1, -1))
        hint = TextView(this).apply {
            setTextColor(0xCCFFFFFF.toInt()); textSize = 13f; setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (6 * d).toInt())
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0x99000000.toInt()); cornerRadius = 14 * d }
        }
        stage.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, (14 * d).toInt(), (14 * d).toInt(), 0) })
        setContentView(stage)
        status.setOnClickListener { if (status.tag == "dmss") openDmss() else if (status.tag == "retry") connect() }
        connect()
        startQuran()
    }

    private fun connect() {
        status.tag = null
        status.visibility = View.VISIBLE; status.text = "🏠  Live Home\n\nConnecting to the cameras…"
        lifecycleScope.launch {
            val t = try { withContext(Dispatchers.IO) { HomeCams.tunnel() } } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                // the NVR the owner's app (DMSS) reaches but ours cannot: Live Home opens DMSS itself, signed in once on
                // this TV (owner, 9 Dec 2026) — kept with the new link (owner, 22 Dec 2026)
                if (dmssPkg() != null) { status.text = "🏠  Live Home\n\nOpening DMSS…"; status.tag = "dmss"; openDmss(); return@launch }
                val outcome = e as? CloudRoute.Error
                val reason = when (outcome?.kind) {
                    CloudRoute.Failure.ACCESS -> "رفضت الخدمة المصادقة. توقّفت المحاولة لحماية الحساب."
                    CloudRoute.Failure.DIRECTORY -> "لم يُرجع دليل السحابة عنواناً للمسجّل. قارن الرقم التسلسلي مع ملصق الجهاز."
                    CloudRoute.Failure.DEVICE -> "404 · لم تؤكّد السحابة اتصال المسجّل. قارن الرقم التسلسلي وتحقق من حالة P2P."
                    CloudRoute.Failure.CHANNEL -> "404 · استجاب استعلام المسجّل، لكن السحابة لم تفتح قناة الفيديو."
                    CloudRoute.Failure.TRANSPORT -> "انتهت مهلة الاتصال بدليل السحابة أو تعذّر الوصول إليه."
                    null -> when (e) {
                        is java.net.UnknownHostException -> "تعذّر تحديد عنوان خدمة السحابة."
                        is IllegalArgumentException -> "راجع صيغة الرقم التسلسلي وعنوان الاتصال."
                        else -> "تعذّر تجهيز البث. تحقّق من اتصال الشبكة."
                    }
                }
                val code = outcome?.let { "${it.kind.name} · ${it.routes}" } ?: "LINK"
                status.text = "Live Home\n\n$reason\n\n$code\n\nOK · إعادة المحاولة داخل التطبيق"
                status.tag = "retry"
                return@launch
            }
            status.tag = null
            http = App.http.newBuilder().authenticator(Digest(user(), pass())).callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()
            status.visibility = View.GONE
            if (full >= 0) showFull(full) else showGrid()
        }
    }

    private fun user() = HomeCams.conf()?.optString("user", "admin") ?: "admin"
    private fun pass() = HomeCams.conf()?.optString("pass") ?: ""
    private fun pages() = (count + per - 1) / per

    private fun stopGrid() {
        for ((_, p) in gridPlayers) p.release()
        gridPlayers.clear()
        for (b in boxes) for (k in b.childCount - 1 downTo 0) if (b.getChildAt(k) is PlayerView) b.removeViewAt(k)
    }

    private fun showGrid() {
        stopPlayer(); stopGrid(); full = -1; stills.clear(); boxes.clear()
        page = page.coerceIn(0, (pages() - 1).coerceAtLeast(0))
        grid.removeAllViews(); tiles.clear()
        val side = when (per) { 1 -> 1; 4 -> 2; else -> 3 }
        grid.columnCount = side; grid.rowCount = side
        val d = resources.displayMetrics.density; val g = (3 * d).toInt()
        for (i in 0 until per) {
            val cam = page * per + i
            val box = FrameLayout(this).apply {
                isFocusable = cam < count; isClickable = cam < count
                setBackgroundColor(0xFF111418.toInt()); setPadding(g, g, g, g)
                foreground = android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), android.graphics.drawable.GradientDrawable().apply { setColor(0); setStroke((3 * d).toInt(), getColor(R.color.accent)) })
                }
            }
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            val lb = TextView(this).apply {
                setTextColor(0xFFFFFFFF.toInt()); textSize = 13f; text = if (cam < count) "Camera ${cam + 1}" else ""
                setShadowLayer(6f, 0f, 0f, 0xFF000000.toInt()); setPadding((10 * d).toInt(), (6 * d).toInt(), 0, 0)
            }
            box.addView(iv, FrameLayout.LayoutParams(-1, -1)); box.addView(lb, FrameLayout.LayoutParams(-2, -2))
            if (cam < count) { box.setOnClickListener { showFull(cam) }; box.setOnLongClickListener { layouts(); true } }
            grid.addView(box, GridLayout.LayoutParams(GridLayout.spec(i / side, 1f), GridLayout.spec(i % side, 1f)).apply { width = 0; height = 0 })
            tiles.add(iv to lb); boxes.add(box)
        }
        grid.visibility = View.VISIBLE
        grid.getChildAt(0)?.requestFocus()
        hint.text = "OK  full screen   ·   MENU  1 · 4 · 9" + (if (pages() > 1) "   ·   CH ▲▼  page ${page + 1}/${pages()}" else "")
        snaps?.cancel()
        snaps = lifecycleScope.launch { gridVideo(); snapLoop() }
    }

    /** every screen live (owner, 9 Dec 2026: "live video, not pictures"): each camera's small stream; the TV's chip
     *  plays the first two (a Chromecast has two), the others go to the processor (the software decoder); a screen the
     *  TV cannot play falls back to the NVR's pictures, fresh every moment */
    private suspend fun gridVideo() {
        val t = try { withContext(Dispatchers.IO) { HomeCams.tunnel() } } catch (e: Exception) { return }
        if (per == 1) return
        for (i in tiles.indices) {
            val cam = page * per + i
            if (cam >= count || full >= 0) continue
            val rf = androidx.media3.exoplayer.DefaultRenderersFactory(this).setEnableDecoderFallback(true)
                .setExtensionRendererMode(if (i < 2) androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON else androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            val p = ExoPlayer.Builder(this, rf).build().apply { volume = 0f }
            val v = PlayerView(this).apply { useController = false; setShutterBackgroundColor(0); resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT; player = p; isFocusable = false }
            boxes.getOrNull(i)?.addView(v, 1, FrameLayout.LayoutParams(-1, -1))
            gridPlayers[i] = p
            val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20") }
            p.setMediaSource(RtspMediaSource.Factory().setForceUseRtpTcp(true).setTimeoutMs(10_000)
                .createMediaSource(MediaItem.fromUri("rtsp://${enc(user())}:${enc(pass())}@${t.rtspHost}:${t.rtspPort}/cam/realmonitor?channel=${cam + 1}&subtype=1")))
            p.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    gridPlayers.remove(i)?.release(); boxes.getOrNull(i)?.removeView(v); stills.add(i)
                }
            })
            p.prepare(); p.playWhenReady = true
            delay(400)   // one at a time: the NVR and the way here are not asked for all at once
        }
    }

    /** the NVR's pictures, one camera after another, two at a time */
    private suspend fun snapLoop() {
        val c = http ?: return
        val t = try { withContext(Dispatchers.IO) { HomeCams.tunnel() } } catch (e: Exception) { return }
        while (isActiveScope()) {
            val start = System.currentTimeMillis()
            val jobs = tiles.indices.filter { page * per + it < count && (per == 1 || it in stills || gridPlayers[it]?.isPlaying != true) }.chunked(2).map { pair ->
                pair.map { i ->
                    lifecycleScope.launch {
                        val cam = page * per + i + 1
                        val bmp = withContext(Dispatchers.IO) {
                            try {
                                c.newCall(okhttp3.Request.Builder().url("http://${t.httpHost}:${t.httpPort}/cgi-bin/snapshot.cgi?channel=$cam&subtype=1").build()).execute().use { r ->
                                    if (!r.isSuccessful) null else r.body?.bytes()?.let { b -> BitmapFactory.decodeByteArray(b, 0, b.size) }
                                }
                            } catch (e: Exception) { null }
                        }
                        val (iv, lb) = tiles.getOrNull(i) ?: return@launch
                        if (bmp != null) { iv.setImageBitmap(bmp); lb.text = "Camera $cam" } else if (iv.drawable == null) lb.text = "Camera $cam  ·  …"
                    }
                }
            }
            for (pair in jobs) for (j in pair) j.join()
            delay((700 - (System.currentTimeMillis() - start)).coerceAtLeast(150))
            if (!t.alive) { connect(); return }
        }
    }
    private fun isActiveScope() = full < 0 && !isFinishing

    private fun showFull(cam: Int) {
        snaps?.cancel(); stopGrid(); full = cam
        grid.visibility = View.GONE
        lifecycleScope.launch {
            val t = try { withContext(Dispatchers.IO) { HomeCams.tunnel() } } catch (e: Exception) { connect(); return@launch }
            if (full == cam) startFull(t, cam)
        }
    }

    private fun startFull(t: Link, cam: Int) {
        stopPlayer()
        val p = ExoPlayer.Builder(this).build()
        val v = PlayerView(this).apply { useController = false; setShutterBackgroundColor(0xFF000000.toInt()); player = p }
        stage.addView(v, 0, FrameLayout.LayoutParams(-1, -1)); pv = v; player = p
        hint.text = "Camera ${cam + 1}/$count   ·   ◀ ▶  camera   ·   BACK  all cameras"
        p.volume = if (quran != null) 0f else 1f
        play(t, cam, 0)
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // the main stream too big for the way here: the camera's small stream
                val sub = (p.currentMediaItem?.localConfiguration?.uri?.getQueryParameter("subtype") ?: "0").toIntOrNull() ?: 0
                if (sub == 0) play(t, cam, 1) else { hint.text = "Camera ${cam + 1}: no picture (${error.errorCodeName})   ·   OK  again" }
            }
        })
    }

    private fun play(t: Link, cam: Int, sub: Int) {
        val p = player ?: return
        val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20") }
        val uri = "rtsp://${enc(user())}:${enc(pass())}@${t.rtspHost}:${t.rtspPort}/cam/realmonitor?channel=${cam + 1}&subtype=$sub"
        p.setMediaSource(RtspMediaSource.Factory().setForceUseRtpTcp(true).setTimeoutMs(10_000).createMediaSource(MediaItem.fromUri(uri)))
        p.prepare(); p.playWhenReady = true
    }

    private fun stopPlayer() {
        player?.release(); player = null
        pv?.let { stage.removeView(it) }; pv = null
    }

    private fun layouts() {
        val opts = listOf(1, 4, 9).filter { it == 1 || count > 1 }
        val items = opts.map { if (it == 1) "1 camera" else "$it cameras" } + ("Quran sound: " + if (quranOn()) "ON" else "OFF")
        AlertDialog.Builder(this).setTitle("Live Home")
            .setItems(items.toTypedArray()) { _, w ->
                if (w == opts.size) { App.prefs.edit().putBoolean("home_quran", !quranOn()).apply(); if (quranOn()) startQuran() else stopQuran(); return@setItems }
                per = opts[w]; App.prefs.edit().putInt("home_per", per).apply(); page = 0
                if (per == 1) showFull(0) else showGrid()
            }.show()
    }

    /** the Quran, live, while the cameras are on (owner, 9 Dec 2026: "24/7, never sleeps, never cuts"): the sound only of
     *  the playlist's Quran channel (no picture decoder taken from the cameras), started again by itself whenever it
     *  stops; the cameras' own sound is off meanwhile. MENU › Quran sound turns it off and on. */
    private fun startQuran() {
        if (!quranOn() || quranJob?.isActive == true) return
        quranJob = lifecycleScope.launch {
            val ch = withContext(Dispatchers.IO) {
                if (Api.byId.isEmpty()) try { Api.load(true) || Api.load(false) } catch (e: Exception) { }
                findQuran()
            } ?: return@launch
            var stuck = 0
            while (isActive && quranOn()) {
                val p = quran ?: Players.make(this@LiveHomeActivity, live = true, audioFocus = false).also { np ->
                    np.trackSelectionParameters = np.trackSelectionParameters.buildUpon().setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_VIDEO, true).build()
                    quran = np; player?.volume = 0f
                }
                if (!p.isPlaying && p.playbackState != Player.STATE_BUFFERING) stuck++ else stuck = 0
                if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED || p.playerError != null || stuck >= 3) {
                    p.setMediaItem(MediaItem.fromUri(Api.streamUrl(ch))); p.prepare(); p.playWhenReady = true; stuck = 0
                }
                delay(5000)
            }
        }
    }
    private fun stopQuran() { quranJob?.cancel(); quranJob = null; quran?.release(); quran = null; player?.volume = 1f }
    private fun findQuran(): Channel? {
        val all = Api.groups.filter { it.id != Api.FAV && it.id != Api.ALL }.flatMap { it.channels }.filter { it.id > 0 }
        val ranks = listOf(Regex("saudi.{0,3}quran|quran.{0,3}saudi|القرآن.{0,6}السعود", RegexOption.IGNORE_CASE), Regex("makkah|mecca|مكة", RegexOption.IGNORE_CASE),
            Regex("\\bquran\\b|القرآن", RegexOption.IGNORE_CASE))
        for (rx in ranks) all.firstOrNull { rx.containsMatchIn(it.name) && !Regex("radio|24/7 ", RegexOption.IGNORE_CASE).containsMatchIn(it.name) }?.let { return it }
        return null
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (status.visibility == View.VISIBLE && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
            if (status.tag == "dmss" && event.repeatCount == 0) { openDmss(); return true }
            if (status.tag == "retry" && event.repeatCount == 0) connect()
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_MENU -> { layouts(); return true }
            KeyEvent.KEYCODE_BACK -> if (full >= 0 && per > 1) { showGrid(); grid.getChildAt(full % per)?.requestFocus(); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT -> if (full >= 0) {
                val n = (full + (if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1) + count) % count; showFull(n); return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (full >= 0 && player?.playerError != null) { showFull(full); return true }
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT -> if (full < 0 && pages() > 1) { page = (page + 1) % pages(); showGrid(); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (full < 0 && pages() > 1) { page = (page - 1 + pages()) % pages(); showGrid(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onStop() { super.onStop(); snaps?.cancel(); stopPlayer(); stopGrid(); stopQuranOnly() }
    /** the owner's camera app on this TV, if it is installed (DMSS, then gDMSS Plus / Lite) */
    private fun dmssPkg(): String? = listOf("com.mm.android.dmss", "com.mm.android.direct.gdmssphone", "com.mm.android.direct.gdmssphoneLite")
        .firstOrNull { try { packageManager.getLaunchIntentForPackage(it) != null } catch (e: Exception) { false } }
    private fun openDmss() {
        val pkg = dmssPkg() ?: return
        try { packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it); finish() } } catch (e: Exception) {
            status.text = "🏠  Live Home\n\nCould not open DMSS\n${e.message ?: e}"; status.tag = "retry" }
    }

    override fun onRestart() { super.onRestart(); if (status.visibility == View.VISIBLE) return; if (full >= 0) showFull(full) else showGrid(); startQuran() }
    override fun onDestroy() { super.onDestroy(); snaps?.cancel(); stopPlayer(); stopQuranOnly(); if (isFinishing) HomeCams.closeTunnel() }
    private fun stopQuranOnly() { quranJob?.cancel(); quranJob = null; quran?.release(); quran = null }

    /** the NVR's web pictures ask for Digest login */
    private class Digest(val user: String, val pass: String) : okhttp3.Authenticator {
        override fun authenticate(route: okhttp3.Route?, response: okhttp3.Response): okhttp3.Request? {
            if (response.request.header("Authorization") != null) return null
            val h = response.headers("WWW-Authenticate").firstOrNull { it.startsWith("Digest", true) } ?: return null
            fun f(k: String) = Regex("$k=\"?([^\",]*)\"?").find(h)?.groupValues?.get(1) ?: ""
            fun md5(s: String) = java.security.MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
            val realm = f("realm"); val nonce = f("nonce"); val qop = f("qop"); val opaque = f("opaque")
            val uri = response.request.url.encodedPath + (response.request.url.encodedQuery?.let { "?$it" } ?: "")
            val cn = java.lang.Long.toHexString(System.nanoTime()); val nc = "00000001"
            val ha1 = md5("$user:$realm:$pass"); val ha2 = md5("${response.request.method}:$uri")
            val resp = if (qop.isNotEmpty()) md5("$ha1:$nonce:$nc:$cn:auth:$ha2") else md5("$ha1:$nonce:$ha2")
            val v = "Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$resp\"" +
                (if (qop.isNotEmpty()) ", qop=auth, nc=$nc, cnonce=\"$cn\"" else "") + (if (opaque.isNotEmpty()) ", opaque=\"$opaque\"" else "")
            return response.request.newBuilder().header("Authorization", v).build()
        }
    }
}
