package com.saudi1.tv

import android.content.Intent
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HomeActivity : BaseActivity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)
        findViewById<View>(R.id.homeBg).setLayerType(View.LAYER_TYPE_HARDWARE, null)
        status = findViewById(R.id.status)
        val logo = SpannableString("SAUDI.TV")
        logo.setSpan(ForegroundColorSpan(getColor(R.color.accent)), 5, 8, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        findViewById<TextView>(R.id.logo).text = logo
        findViewById<TextView>(R.id.footer).text = "Version " + BuildConfig.VERSION_NAME

        buildCards()
        lifecycleScope.launch {
            val clock = findViewById<TextView>(R.id.clock); val date = findViewById<TextView>(R.id.date); val hello = findViewById<TextView>(R.id.hello)
            val tf = SimpleDateFormat("h:mm a", Locale.ENGLISH); val df = SimpleDateFormat("EEEE d MMMM", Locale.ENGLISH)
            while (true) {
                val now = Date(); clock.text = tf.format(now); date.text = df.format(now)
                val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                // the name the owner gave this device on the admin site greets its viewer
                val who = Device.name.trim().substringBefore(' ').takeIf { it.length in 2..20 }?.let { ", $it" } ?: ""
                hello.text = (when (h) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; in 17..21 -> "Good evening"; else -> "Good night" }) + who
                delay(15_000)
            }
        }
    }

    // ---------------- the cards ----------------
    // one calm style: dark slate glass cards, each with its own colour in a round icon badge; the focused card
    // fills with its colour, gets an even white edge and grows a little.
    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Float) = (v * d).toInt()
    private val k by lazy { if (isTouch) 0.8f else 1f }
    private var liveName: TextView? = null
    private var liveCard: View? = null
    private var liveNow: TextView? = null
    private var liveBar: android.widget.ProgressBar? = null
    private val SLATE = 0xFF141B2B.toInt()
    private fun grad(a: Int, b: Int, r: Float) = android.graphics.drawable.GradientDrawable(
        android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(a, b)).apply { cornerRadius = r * d }
    private fun solid(c: Int, r: Float, line: Int = 0) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = r * d; setColor(c); if (line != 0) setStroke(dp(1f), line) }
    private fun tv(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size * k; setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
    }

    /** focus: fill with the card's colour, even white edge, eased grow */
    private fun focusFx(v: View, rest: android.graphics.drawable.Drawable, on: android.graphics.drawable.Drawable, r: Float, also: (Boolean) -> Unit = {}) {
        val ring = solid(0, r).apply { setStroke(dp(2.5f), 0xFFFFFFFF.toInt()) }
        v.background = rest
        v.setOnFocusChangeListener { _, f ->
            v.background = if (f) on else rest
            v.foreground = if (f) ring else null
            also(f)
            v.animate().cancel()
            v.animate().scaleX(if (f) 1.045f else 1f).scaleY(if (f) 1.045f else 1f).setDuration(200)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).withLayer().start()
        }
    }

    private fun badge(icon: String, color: Int, size: Float) = TextView(this).apply {
        text = icon; textSize = size * 0.48f * k; gravity = android.view.Gravity.CENTER
        background = solid((color and 0x00FFFFFF) or 0x33000000, size / 2)
        layoutParams = LinearLayout.LayoutParams(dp(size * k), dp(size * k))
    }

    /** a grid card: badge top-left, name and one line at the bottom */
    private fun card(parent: LinearLayout, icon: String, title: String, sub: String, c1: Int, c2: Int, endGap: Boolean, go: () -> Unit) {
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isFocusable = true; isClickable = true; setPadding(dp(20f), dp(18f), dp(20f), dp(16f)) }
        val b = badge(icon, c1, 46f); v.addView(b)
        v.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        v.addView(tv(title, 19f, 0xFFFFFFFF.toInt(), true))
        val st = tv(sub, 13f, 0xFF8B95A9.toInt()); v.addView(st)
        v.setOnClickListener { go() }
        focusFx(v, solid(SLATE, 22f, 0x1AFFFFFF), grad(c1, c2, 22f), 22f) { f ->
            st.setTextColor(if (f) 0xE6FFFFFF.toInt() else 0xFF8B95A9.toInt())
            b.background = solid(if (f) 0x40FFFFFF else (c1 and 0x00FFFFFF) or 0x33000000, 23f)
        }
        parent.addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (endGap) marginEnd = dp(18f) })
    }

    /** a shortcut in the bottom row */
    private fun chip(row: LinearLayout, icon: String, label: String, last: Boolean = false, go: () -> Unit) {
        val v = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER; isFocusable = true; isClickable = true }
        val ic = tv(icon, 18f, 0xFFFFFFFF.toInt()); val lb = tv(label, 16f, 0xFFE6E9F0.toInt(), true)
        v.addView(ic); v.addView(lb, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10f) })
        v.setOnClickListener { go() }
        focusFx(v, solid(0xFF16284A.toInt(), 10f, 0x33FFFFFF), solid(0xFFF4F6FB.toInt(), 10f), 10f) { f -> lb.setTextColor(if (f) 0xFF0D1A30.toInt() else 0xFFE6E9F0.toInt()); ic.setTextColor(if (f) 0xFF0D1A30.toInt() else 0xFFFFFFFF.toInt()) }
        row.addView(v, LinearLayout.LayoutParams(-2, dp(46f * k)).apply { if (!last) marginEnd = dp(12f) })
        v.setPadding(dp(18f), 0, dp(18f), 0)
    }

    // VPN ON / OFF on Home, only on a device that has a VPN (owner, 11 Nov 2026): green ON, grey OFF
    private var vpnBtn: LinearLayout? = null
    private var vpnLb: TextView? = null
    private val vpnBg = android.graphics.drawable.GradientDrawable()
    private var vpnBusy = false
    private fun vpnChip(row: LinearLayout) {
        vpnBg.cornerRadius = 16f * d
        val v = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER; isFocusable = true; isClickable = true }
        val lb = tv("VPN", 16f, 0xFFFFFFFF.toInt(), true)
        v.addView(lb)
        v.setOnClickListener { vpnTap() }
        focusFx(v, vpnBg, solid(0xFFF2F4F8.toInt(), 16f), 16f) { f -> lb.setTextColor(if (f) 0xFF0B0E14.toInt() else 0xFFFFFFFF.toInt()) }
        row.addView(v, LinearLayout.LayoutParams(-2, dp(46f * k)).apply { marginEnd = dp(12f) }); v.setPadding(dp(18f), 0, dp(18f), 0)
        vpnBtn = v; vpnLb = lb
        vpnShow()
    }
    private fun vpnShow() {
        val b = vpnBtn ?: return
        b.visibility = if (Vpn.conf.isBlank()) View.GONE else View.VISIBLE
        vpnLb?.text = when { vpnBusy -> "🛡  VPN …"; Vpn.up -> "🛡  VPN  ON"; else -> "🛡  VPN  OFF" }
        vpnBg.setColor(if (Vpn.up) 0xFF10B981.toInt() else 0xFF4B5563.toInt())
    }
    private fun vpnTap() {
        if (vpnBusy || Vpn.conf.isBlank()) return
        if (Vpn.up) {
            Vpn.wanted = false; vpnBusy = true; vpnShow()
            lifecycleScope.launch { withContext(Dispatchers.IO) { Vpn.stop(this@HomeActivity) }; vpnBusy = false; vpnShow() }
            return
        }
        val ask = android.net.VpnService.prepare(this)
        if (ask != null) startActivityForResult(ask, 20) else vpnGo()
    }
    private fun vpnGo() {
        vpnBusy = true; vpnShow()
        lifecycleScope.launch {
            val err = withContext(Dispatchers.IO) { Vpn.start(this@HomeActivity) }
            Vpn.wanted = err == null; vpnBusy = false; vpnShow()
            if (err != null) android.widget.Toast.makeText(this@HomeActivity, "VPN failed: $err", android.widget.Toast.LENGTH_LONG).show()
        }
    }
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 20 && res == RESULT_OK) vpnGo()
    }

    /** Home in HotPlayer's style (preview, owner 1 Dec 2026): five square tiles in the middle (Live TV, Movies,
     *  Series, TV Guide, Sports today), navy with a thin edge, yellow when focused; the channel that was on under them;
     *  a row of small buttons below (Search, Playlists, Reload, Update EPG, VPN, Settings). */
    private fun buildCards() {
        val main = findViewById<LinearLayout>(R.id.mainRow); val small = findViewById<LinearLayout>(R.id.smallRow)
        main.gravity = android.view.Gravity.CENTER_HORIZONTAL
        val size = dp(172f * k)
        // focus: a clean white tile with navy text (owner, 1 Dec 2026: "a more professional, modern colour")
        val FOCUS = 0xFFF4F6FB.toInt(); val INK = 0xFF0D1A30.toInt()
        fun tile(icon: Int, title: String, go: () -> Unit): View {
            val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER; isFocusable = true; isClickable = true }
            val ic = android.widget.ImageView(this).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt()) }
            val lb = tv(title, 17f, 0xFFFFFFFF.toInt(), true).apply { gravity = android.view.Gravity.CENTER }
            v.addView(ic, LinearLayout.LayoutParams(dp(64f * k), dp(64f * k)))
            v.addView(lb.apply { textSize = 19f * k }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14f) })
            v.setOnClickListener { go() }
            val rest = solid(0xFF16284A.toInt(), 16f, 0x33FFFFFF); val on = solid(FOCUS, 16f)
            v.background = rest
            v.setOnFocusChangeListener { _, f ->
                v.background = if (f) on else rest
                val c = if (f) INK else 0xFFFFFFFF.toInt()
                ic.imageTintList = android.content.res.ColorStateList.valueOf(c); lb.setTextColor(c)
                v.animate().scaleX(if (f) 1.06f else 1f).scaleY(if (f) 1.06f else 1f).setDuration(150).start()
            }
            main.addView(v, LinearLayout.LayoutParams(size, size).apply { marginStart = dp(14f); marginEnd = dp(14f) })
            return v
        }
        val live = tile(R.drawable.hp_ic_live, "Live TV") { open(LiveActivity::class.java) }
        tile(R.drawable.hp_ic_movies, "Movies") { startActivity(Intent(this, VodActivity::class.java).putExtra("series", false)) }
        tile(R.drawable.hp_ic_series, "Series") { startActivity(Intent(this, VodActivity::class.java).putExtra("series", true)) }
        liveCard = live
        // the channel that was on, what is on it now and how far along, in one line under the tiles
        val col = findViewById<LinearLayout>(R.id.homeCol)
        val strip = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL }
        liveName = tv("", 15f, 0xE6FFFFFF.toInt(), true).apply { gravity = android.view.Gravity.CENTER }.also { strip.addView(it) }
        liveNow = tv("", 13f, 0xB3FFFFFF.toInt()).apply { gravity = android.view.Gravity.CENTER }.also { strip.addView(it, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2f) }) }
        liveBar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressDrawable = resources.getDrawable(R.drawable.hp_progress, theme); visibility = View.INVISIBLE
        }.also { strip.addView(it, LinearLayout.LayoutParams(dp(260f), dp(3f)).apply { topMargin = dp(6f) }) }
        col.addView(strip, col.indexOfChild(small), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18f) })

        small.gravity = android.view.Gravity.CENTER_HORIZONTAL
        chip(small, "🔍", "Search") { open(SearchActivity::class.java) }
        chip(small, "☰", "Playlists") { playlists() }
        chip(small, "⟳", "Reload") { reload() }
        chip(small, "🗓", "Update EPG") { updateEpg() }
        vpnChip(small)
        chip(small, "⚙", "Settings", last = true) { startActivity(Intent(this, SettingsActivity::class.java)) }
        // TV Guide and Sports today: two smaller tiles side by side under the buttons, in the middle
        val extra = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_HORIZONTAL; clipChildren = false }
        fun wide(icon: Int, title: String, go: () -> Unit) {
            val v = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER; isFocusable = true; isClickable = true }
            val ic = android.widget.ImageView(this).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt()) }
            val lb = tv(title, 17f, 0xFFFFFFFF.toInt(), true)
            v.addView(ic, LinearLayout.LayoutParams(dp(30f * k), dp(30f * k)))
            v.addView(lb, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12f) })
            v.setOnClickListener { go() }
            val rest = solid(0xFF16284A.toInt(), 14f, 0x33FFFFFF); val on = solid(FOCUS, 14f)
            v.background = rest
            v.setOnFocusChangeListener { _, f ->
                v.background = if (f) on else rest
                val c = if (f) INK else 0xFFFFFFFF.toInt()
                ic.imageTintList = android.content.res.ColorStateList.valueOf(c); lb.setTextColor(c)
                v.animate().scaleX(if (f) 1.05f else 1f).scaleY(if (f) 1.05f else 1f).setDuration(150).start()
            }
            extra.addView(v, LinearLayout.LayoutParams(dp(230f * k), dp(72f * k)).apply { marginStart = dp(10f); marginEnd = dp(10f) })
        }
        wide(R.drawable.hp_ic_guide, "TV Guide") { open(GuideActivity::class.java) }
        wide(R.drawable.hp_ic_sports, "Sports today") { open(SportsActivity::class.java) }
        col.addView(extra, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18f) })
        live.requestFocus()
        if (isTouch) findViewById<View>(R.id.homeCol).setPadding(dp(22f), dp(14f), dp(22f), dp(40f))
    }

    /** Update EPG, as in TiviMate (owner, 1 Dec 2026): every guide kept on the device is dropped and the guides of the
     *  favourites and of the last group are read again at once, eight at a time, with the count on screen */
    private var epgBusy = false
    private fun updateEpg() {
        if (epgBusy) return
        epgBusy = true
        lifecycleScope.launch {
            try {
                status.text = "Updating EPG…"
                Api.clearGuides()
                val fav = Api.groups.firstOrNull { it.id == Api.FAV }?.channels ?: emptyList()
                val last = Api.groups.firstOrNull { it.id == Prefs.lastGroup }?.channels ?: emptyList()
                val list = (fav + last).filter { it.id > 0 }.distinctBy { it.id }.take(400)
                var done = 0; var with = 0
                withContext(Dispatchers.IO) {
                    list.chunked(8).forEach { part ->
                        part.map { c -> async { try { Api.guide(c).isNotEmpty() } catch (e: Exception) { false } } }.forEach { if (it.await()) with++ }
                        done += part.size
                        withContext(Dispatchers.Main) { status.text = "Updating EPG…  $done / ${list.size}" }
                    }
                }
                status.text = "EPG updated · $with channels with a guide"
                android.widget.Toast.makeText(this@HomeActivity, "EPG updated", android.widget.Toast.LENGTH_SHORT).show()
                showLast()
            } finally { epgBusy = false }
        }
    }

    /** Live TV card: the channel that was on, what is on it now and how far along it is */
    private fun showLast() {
        val c = Api.byId[Prefs.lastChannel]?.takeIf { it.id > 0 && it.group != Api.DASH } ?: return
        liveName?.text = c.name
        lifecycleScope.launch {
            val p = withContext(Dispatchers.IO) { try { Api.guide(c) } catch (e: Exception) { emptyList() } }.firstOrNull { it.now() } ?: return@launch
            val now = System.currentTimeMillis() / 1000
            liveNow?.text = "\u200E" + SimpleDateFormat("h:mm", Locale.ENGLISH).format(Date(p.start * 1000)) + " – " +
                SimpleDateFormat("h:mm", Locale.ENGLISH).format(Date(p.stop * 1000)) + "   " + p.title
            liveBar?.apply { progress = ((now - p.start) * 1000 / (p.stop - p.start).coerceAtLeast(1)).toInt(); visibility = View.VISIBLE }
        }
    }

    // nobody touches the remote on Home for a minute and a half: the showcase of new and top rated titles
    private var idleJob: kotlinx.coroutines.Job? = null
    private fun armIdle() {
        idleJob?.cancel()
        if (!App.prefs.getBoolean("showcase", true) || !Prefs.ready || isTouch) return
        idleJob = lifecycleScope.launch { delay(60_000); if (!overlayOpen && hasWindowFocus()) startActivity(Intent(this@HomeActivity, ShowcaseActivity::class.java)) }
    }
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean { armIdle(); return super.dispatchKeyEvent(event) }
    override fun onPause() { super.onPause(); idleJob?.cancel() }

    // Home left with the welcome still up (another screen opened, HOME pressed): it goes at once
    override fun onStop() { Welcome.dismiss(); super.onStop() }

    override fun onResume() {
        super.onResume(); Backup.syncSoon()
        armIdle()
        var welcomed = false
        // only when "Start on the last channel" is on: straight to the channel that was on
        val fresh = !resumedOnce; resumedOnce = true
        if (fresh || BaseActivity.cameBack) {
            BaseActivity.cameBack = false
            if (Prefs.ready && App.prefs.contains("last_channel") && App.prefs.getBoolean("open_last", false)) {
                startActivity(Intent(this, LiveActivity::class.java).putExtra("channel", Prefs.lastChannel)); return
            }
            // every time the app opens: the welcome, then Home comes up (and the first time the short tour)
            if (Prefs.ready) {
                val col = findViewById<View>(R.id.homeCol)
                col.alpha = 0f
                welcomed = true
                // a new version is offered on Home itself, once the welcome has gone (owner, 26 Nov 2026)
                Welcome.show(this) {
                    col.postDelayed({ Updater.offer(this) }, 1200)
                    col.translationY = dp(26f).toFloat()
                    col.animate().alpha(1f).translationY(0f).setStartDelay(150).setDuration(650)
                        .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start()
                    liveCard?.requestFocus()
                    if (!Intro.seen) Intro.show(this)
                }
            }
        }
        if (!Prefs.ready) { startActivity(Intent(this, SetupActivity::class.java)); return }
        if (!welcomed) Updater.offer(this)
        vpnShow()
        status.text = (Device.name.ifEmpty { Prefs.server.substringAfter("://") }) + "   ·   Device " + Device.pretty
        // the lists are ready before Live TV opens: from the copy on the TV first, then fresh in the background
        lifecycleScope.launch(Dispatchers.IO) {
            if (Api.groups.isEmpty()) try { Api.load(cached = true) } catch (_: Exception) { }
            // stopped / expired / moved to another playlist on the admin site
            if (!Device.manual && Device.check() != "offline" && !Prefs.ready) {
                withContext(Dispatchers.Main) { startActivity(Intent(this@HomeActivity, SetupActivity::class.java)) }
                return@launch
            }
            // the VPN starts by itself when it is on (Android asked for permission once, in Settings)
            if (Vpn.wanted && !Vpn.up && Vpn.conf.isNotBlank() && android.net.VpnService.prepare(this@HomeActivity) == null) Vpn.start(this@HomeActivity)
            withContext(Dispatchers.Main) { vpnShow() }
            withContext(Dispatchers.Main) { showLast() }
            if (Api.groups.isEmpty() || System.currentTimeMillis() - lastLoad > 15 * 60_000) {
                try { if (Api.load(cached = false)) lastLoad = System.currentTimeMillis() } catch (_: Exception) { }
            }
        }
    }

    private var lastLoad = 0L
    private var resumedOnce = false

    private fun playlists() {
        val ps = Device.playlists()
        if (ps.size < 2) { android.widget.Toast.makeText(this, if (ps.isEmpty()) "One playlist on this device" else "Playlist: " + ps[0].optString("name"), android.widget.Toast.LENGTH_LONG).show(); return }
        val cur = ps.indexOfFirst { it.optString("name") == Device.active }.coerceAtLeast(0)
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Playlists")
            .setSingleChoiceItems(ps.map { it.optString("name").replaceFirstChar { c -> c.uppercase() } }.toTypedArray(), cur) { d, w ->
                d.dismiss()
                if (w == cur) return@setSingleChoiceItems
                Device.use(ps[w]); reload()
            }.show()
    }

    private fun dim() {
        nightDialog()
    }

    private fun open(c: Class<*>) = startActivity(Intent(this, c))

    private fun soon() = android.widget.Toast.makeText(this, "Coming in the next update", android.widget.Toast.LENGTH_SHORT).show()

    private fun reload() {
        status.text = "Loading…"
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                // the owner may have changed this device's playlist or login on the admin site
                if (!Device.manual) Device.check()
                Api.forceProvider = true
                val r = try { Prefs.ready && Api.load(cached = false) } catch (e: Exception) { false }
                // the movie and series groups too: a group the provider added comes in hidden, at the end
                if (r) for (sr in listOf(false, true)) try { Arrange.vod(sr, Vod.cats(sr, true)) } catch (e: Exception) { }
                r
            }
            if (!Prefs.ready) { startActivity(Intent(this@HomeActivity, SetupActivity::class.java)); return@launch }
            val n = Api.groups.firstOrNull { it.id == Api.ALL }?.channels?.size ?: 0
            status.text = if (ok) "Updated · $n channels" else "Could not reach the server"
        }
    }
}
