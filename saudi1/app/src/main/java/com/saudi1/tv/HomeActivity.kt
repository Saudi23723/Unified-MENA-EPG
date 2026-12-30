package com.saudi1.tv

import android.content.Intent
import coil.load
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
        if (People.gone) People.use(People.all()[0])
        shownFor = whoKey()
        findViewById<TextView>(R.id.footer).text = "Version " + BuildConfig.VERSION_NAME

        buildCards()
        lifecycleScope.launch {
            val clock = findViewById<TextView>(R.id.clock); val date = findViewById<TextView>(R.id.date); val hello = findViewById<TextView>(R.id.hello)
            val df = SimpleDateFormat("EEEE d MMMM", Locale.ENGLISH)
            while (true) {
                val now = Date(); clock.text = Hours.f("h:mm a").format(now); date.text = df.format(now)
                val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                // the name the owner gave this device on the admin site greets its viewer
                val who = (if (People.many) People.now.n else "").ifEmpty { Device.name.trim().substringBefore(' ') }.takeIf { it.length in 2..20 }?.let { ", $it" } ?: ""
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
    // the size of Home on a touch screen follows the screen (owner, 1 Dec 2026: tiny on the tablet): the block of tiles
    // takes the width it can and the height left under the clock; the TV stays as it is
    // a phone on its side (owner, 2 Dec 2026: "on the phone the Home buttons are small"): the screen is wide and very
    // low (Pixel 9a: 866 x 387dp), so the height alone set the size and everything came out at the 0.6 floor. There
    // the big tiles become wide cards (0.8 of their height), the header loses its second lines and the rows sit
    // closer: the height buys a bigger size and the width (kw) is used for the widths.
    private val short by lazy { isTouch && resources.configuration.screenHeightDp < 560 }
    private val tileH get() = if (short) 0.8f else 1f
    private val k by lazy {
        if (!isTouch) 1f else {
            val c = resources.configuration
            val w = (c.screenWidthDp - 44) * 0.92f / 636f
            val h = if (short) (c.screenHeightDp - 14 - 24 - 46 - 10) / (188f * 0.8f + 64 + 68 + 30 + 26)
                    else (c.screenHeightDp - 14 - 40 - 96 - 26) / 376f
            minOf(w, h).coerceIn(0.6f, 2.2f)
        }
    }
    /** the widths: on a phone on its side as wide as the screen lets them (never narrower than k) */
    private val kw by lazy {
        if (!short) k else maxOf(k, minOf((resources.configuration.screenWidthDp - 44) * 0.92f / 636f, k * 1.9f))
    }
    private var liveName: TextView? = null
    private var liveCard: View? = null
    private var liveNow: TextView? = null
    private var liveBar: android.widget.ProgressBar? = null
    // (owner, 30 Dec 2026: "keep Home as it looks, but you can make it better", as on the Samsung) each tile says what waits behind
    // it, and OK kept pressed on it goes on at once
    private class Lines(val name: TextView, val sub: TextView, val bar: android.widget.ProgressBar)
    private var filmL: Lines? = null; private var seriesL: Lines? = null
    private var film: org.json.JSONObject? = null; private var serie: org.json.JSONObject? = null
    private var guideSub: TextView? = null; private var sportsSub: TextView? = null; private var tip: TextView? = null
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
        val ring = solid(0, r).apply { setStroke(dp(1.5f), 0x66FFFFFF) }
        v.background = rest
        v.setOnFocusChangeListener { _, f ->
            v.background = if (f) on else rest
            v.foreground = if (f) ring else null
            also(f)
            v.animate().cancel()
            v.animate().scaleX(if (f) 1.045f else 1f).scaleY(if (f) 1.045f else 1f).setDuration(ms(200))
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
    // the small buttons (owner, 1 Dec 2026: no emoji, room between them, the whole name shown): a line icon above the name
    private fun chip(row: LinearLayout, icon: Int, label: String, last: Boolean = false, go: () -> Unit): View {
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER; isFocusable = true; isClickable = true }
        val ic = android.widget.ImageView(this).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt()) }
        val lb = tv(label, 13.5f, 0xFFE6E9F0.toInt(), true).apply { gravity = android.view.Gravity.CENTER }
        v.addView(ic, LinearLayout.LayoutParams(dp(22f * k), dp(22f * k)))
        v.addView(lb, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6f) })
        v.setOnClickListener { go() }
        val t = Theme.now
        focusFx(v, solid(t.tile, 14f, Theme.edge(t)), solid(t.focus, 14f), 14f) { f ->
            lb.setTextColor(if (f) t.ink else 0xFFE6E9F0.toInt()); ic.imageTintList = android.content.res.ColorStateList.valueOf(if (f) t.ink else 0xFFFFFFFF.toInt()) }
        row.addView(v, LinearLayout.LayoutParams(0, dp(68f * k), 1f).apply { if (!last) marginEnd = dp(CHIP_GAP * k) })
        return v
    }
    private val CHIP_GAP = 16f
    private var homeBtn: View? = null

    // VPN ON / OFF on Home, only on a device that has a VPN (owner, 11 Nov 2026): green ON, grey OFF
    private var vpnBtn: LinearLayout? = null
    private var vpnLb: TextView? = null
    private val vpnBg = android.graphics.drawable.GradientDrawable()
    private var vpnBusy = false
    private var vpnIc: android.widget.ImageView? = null
    private fun vpnChip(row: LinearLayout) {
        vpnBg.cornerRadius = 14f * d
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER; isFocusable = true; isClickable = true }
        val ic = android.widget.ImageView(this).apply { setImageResource(R.drawable.hp_ic_vpn); imageTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt()) }
        val lb = tv("VPN", 13.5f, 0xFFFFFFFF.toInt(), true).apply { gravity = android.view.Gravity.CENTER }
        v.addView(ic, LinearLayout.LayoutParams(dp(22f * k), dp(22f * k)))
        v.addView(lb, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6f) })
        v.setOnClickListener { vpnTap() }
        focusFx(v, vpnBg, solid(0xFFF2F4F8.toInt(), 14f), 14f) { f ->
            val c = if (f) 0xFF0B0E14.toInt() else 0xFFFFFFFF.toInt(); lb.setTextColor(c); ic.imageTintList = android.content.res.ColorStateList.valueOf(c) }
        row.addView(v, LinearLayout.LayoutParams(0, dp(68f * k), 1f).apply { marginEnd = dp(CHIP_GAP * k) })
        vpnBtn = v; vpnLb = lb; vpnIc = ic
        vpnShow()
    }
    private fun vpnShow() {
        homeBtn?.visibility = if (HomeCams.conf() != null) View.VISIBLE else View.GONE
        val b = vpnBtn ?: return
        b.visibility = if (Vpn.conf.isBlank()) View.GONE else View.VISIBLE
        vpnLb?.text = when { vpnBusy -> "VPN …"; Vpn.up -> "VPN ON"; else -> "VPN OFF" }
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
            if (err != null) Toasts.makeText(this@HomeActivity, "VPN failed: $err", android.widget.Toast.LENGTH_LONG).show()
        }
    }
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 20 && res == RESULT_OK) vpnGo()
    }

    /** Home (owner, 1 Dec 2026: "modern, professional, well organised"): one block in the middle, every row the same
     *  width — three large tiles (Live TV with the channel that was on, Movies, Series), TV Guide and Sports today
     *  under them, the small buttons last. Colours from Settings › Theme. */
    private fun buildCards() {
        val t = Theme.now
        val main = findViewById<LinearLayout>(R.id.mainRow); val small = findViewById<LinearLayout>(R.id.smallRow)
        val col = findViewById<LinearLayout>(R.id.homeCol)
        findViewById<View>(R.id.homeBg).background = Theme.background()
        Theme.band(this)?.let { (findViewById<View>(R.id.homeBg).parent as android.widget.FrameLayout).addView(it, 1, android.widget.FrameLayout.LayoutParams(-1, dp(5f), android.view.Gravity.TOP)) }
        // USA and Jordan: only the dot in the accent, "TV" white (owner, 2 Dec 2026)
        val logo = SpannableString("SAUDI.TV"); logo.setSpan(ForegroundColorSpan(t.accent), 5, if (t.key == "usa" || t.key == "jordan") 6 else 8, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        findViewById<TextView>(R.id.logo).text = logo
        main.gravity = android.view.Gravity.CENTER_HORIZONTAL
        val size = dp(188f * kw); val gap = dp(36f * kw); val width = size * 3 + gap * 2
        val tileHeight = dp(188f * k * tileH)
        fun focusable(v: View, r: Float, parts: List<View>) {
            val rest = solid(t.tile, r, Theme.edge(t)); val on = solid(t.focus, r)
            v.background = rest
            v.setOnFocusChangeListener { _, f ->
                v.background = if (f) on else rest
                val c = if (f) t.ink else 0xFFFFFFFF.toInt()
                for (p in parts) when (p) { is android.widget.ImageView -> p.imageTintList = android.content.res.ColorStateList.valueOf(c); is TextView -> p.setTextColor(if (f) t.ink else (p.tag as? Int ?: 0xFFFFFFFF.toInt())) }
                v.animate().scaleX(if (f) 1.05f else 1f).scaleY(if (f) 1.05f else 1f).setDuration(ms(150)).start()
            }
        }
        fun lines(v: LinearLayout): Lines {
            fun t(size: Float, c: Int) = tv("", size, c).apply { gravity = android.view.Gravity.CENTER; tag = c }
            val name = t(12.5f, 0xB3FFFFFF.toInt()).raw(); val sub = t(11.5f, 0x80FFFFFF.toInt())
            v.addView(name, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f); marginStart = dp(10f); marginEnd = dp(10f) })
            v.addView(sub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(1f); marginStart = dp(10f); marginEnd = dp(10f) })
            val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000; progressDrawable = resources.getDrawable(R.drawable.hp_progress, theme); visibility = View.INVISIBLE
                if (t.key != "default") progressTintList = android.content.res.ColorStateList.valueOf(t.accent)
            }
            v.addView(bar, LinearLayout.LayoutParams(dp(110f), dp(3f)).apply { topMargin = dp(6f) })
            return Lines(name, sub, bar)
        }
        fun tile(icon: Int, title: String, last: Boolean, go: () -> Unit): LinearLayout {
            val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER; isFocusable = true; isClickable = true }
            val ic = android.widget.ImageView(this).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt()) }
            val lb = tv(title, 19f, 0xFFFFFFFF.toInt(), true).apply { gravity = android.view.Gravity.CENTER }
            v.addView(ic, LinearLayout.LayoutParams(dp(60f * k), dp(60f * k)))
            v.addView(lb, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12f) })
            v.setOnClickListener { go() }
            focusable(v, 18f, listOf(ic, lb))
            main.addView(v, LinearLayout.LayoutParams(size, tileHeight).apply { if (!last) marginEnd = gap })
            return v
        }
        val live = tile(R.drawable.hp_ic_live, "Live TV", false) { open(LiveActivity::class.java) }
        // the channel that was on, small, inside the Live TV tile; the film and the series left in the middle in theirs
        fun withLines(v: LinearLayout, hold: () -> Boolean): Lines {
            val l = lines(v); v.setOnFocusChangeListener(null); focusable(v, 18f, listOf(v.getChildAt(0), v.getChildAt(1), l.name, l.sub))
            v.setOnLongClickListener { hold() }; return l
        }
        withLines(live) { lastChannels() }.let { liveName = it.name; liveNow = it.sub.raw(); liveBar = it.bar }
        filmL = withLines(tile(R.drawable.hp_ic_movies, "Movies", false) { startActivity(Intent(this, VodActivity::class.java).putExtra("series", false)) }) { goOn(film) }
        seriesL = withLines(tile(R.drawable.hp_ic_series, "Series", true) { startActivity(Intent(this, VodActivity::class.java).putExtra("series", true)) }) { goOn(serie) }
        liveCard = live

        // TV Guide and Sports today: one row, the same width as the tiles above
        val two = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        fun wide(icon: Int, title: String, last: Boolean, go: () -> Unit): TextView {
            val v = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER; isFocusable = true; isClickable = true }
            val ic = android.widget.ImageView(this).apply { setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt()) }
            val lb = tv(title, 17f, 0xFFFFFFFF.toInt(), true)
            val sub = tv("", 11.5f, 0x99FFFFFF.toInt()).apply { tag = 0x99FFFFFF.toInt(); visibility = View.GONE }
            val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(lb); addView(sub) }
            v.addView(ic, LinearLayout.LayoutParams(dp(28f * k), dp(28f * k)))
            v.addView(words, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12f); marginEnd = dp(8f) })
            v.setOnClickListener { go() }
            focusable(v, 14f, listOf(ic, lb, sub))
            two.addView(v, LinearLayout.LayoutParams(0, dp(64f * k), 1f).apply { if (!last) marginEnd = gap })
            return sub
        }
        val kid = People.kid
        guideSub = wide(R.drawable.hp_ic_guide, "TV Guide", false) { open(GuideActivity::class.java) }
        if (kid) wide(R.drawable.hp_ic_who, "Who is watching?", true) { open(WhoActivity::class.java) }
        else sportsSub = wide(R.drawable.hp_ic_sports, "Sports today", true) { open(SportsActivity::class.java) }
        val wrap2 = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL; clipChildren = false }
        wrap2.addView(two, LinearLayout.LayoutParams(width, -2))
        col.addView(wrap2, col.indexOfChild(small), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(30f * k) })

        // the small buttons: one even row, the same width again
        small.gravity = android.view.Gravity.CENTER_HORIZONTAL
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        small.addView(row, LinearLayout.LayoutParams(width, -2))
        chip(row, R.drawable.hp_ic_search, "Search") { open(SearchActivity::class.java) }
        if (!kid) chip(row, R.drawable.hp_ic_list, "Playlists") { playlists() }
        chip(row, R.drawable.hp_ic_reload, "Reload") { reload() }
        // a child has only these three: search, reload, and Settings behind the PIN
        if (!kid) chip(row, R.drawable.hp_ic_epg, "Update EPG") { updateEpg() }
        if (!kid) vpnChip(row)
        // the owner's home cameras, only on the devices he gave them to (Live Home, 9 Dec 2026)
        // always made, shown as soon as the admin site gives this device cameras (no restart needed)
        if (!kid) homeBtn = chip(row, R.drawable.hp_ic_home, "Live Home") { open(LiveHomeActivity::class.java) }
        chip(row, R.drawable.hp_ic_settings, "Settings", last = true) { People.grown(this) { startActivity(Intent(this, SettingsActivity::class.java)) } }
        face(); tipLine(); refreshLines()
        (small.layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(26f * k)
        if (style != HomeStyle.ORIGINAL) modern()
        liveCard?.requestFocus()
        if (isTouch) findViewById<View>(R.id.homeCol).setPadding(dp(22f), dp(14f), dp(22f), dp(if (short) 24f else 40f))
        if (short) {
            // the header in one line each side: logo and clock, the greeting and the date go
            findViewById<View>(R.id.hello).visibility = View.GONE; findViewById<View>(R.id.date).visibility = View.GONE
            (main.layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(10f)
        }
    }

    /** Update EPG, as in TiviMate (owner, 1 Dec 2026): every guide kept on the device is dropped and the guides of the
     *  favourites and of the last group are read again at once, eight at a time, with the count on screen */
    private val style by lazy { HomeStyle.current(this) }
    private var refreshShelf: (() -> Unit)? = null

    private fun decorate(main: LinearLayout, two: LinearLayout, wrap: LinearLayout, col: LinearLayout) {
        val pro = style == HomeStyle.PRO
        val cinema = style == HomeStyle.CINEMA
        val arabic = Locale.getDefault().language == "ar"
        fun title(en: String, ar: String) = if (arabic) ar else en
        val labels = listOf(title("Live TV","البث المباشر"), title("Movies","أفلام"), title("Series","مسلسلات"),
            title("TV Guide","دليل البرامج"), title("Sports today","مباريات اليوم"))
        if (arabic) {
            main.layoutDirection = View.LAYOUT_DIRECTION_RTL
            two.layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val accent = Theme.now.accent
        val white = android.graphics.Color.WHITE
        val space = dp(12f * k)
        col.setPadding(dp(32f), dp(12f), dp(32f), dp(40f))
        (main.layoutParams as LinearLayout.LayoutParams).topMargin = space
        (wrap.layoutParams as LinearLayout.LayoutParams).topMargin = space
        val buttons = (0..2).map { main.getChildAt(it) as LinearLayout } +
            (0..1).map { two.getChildAt(it) as LinearLayout }
        if (!pro) {
            two.removeAllViews()
            wrap.visibility = View.GONE
            buttons.drop(3).forEach { main.addView(it) }
            findViewById<View>(R.id.hello).visibility = View.GONE
            findViewById<View>(R.id.date).visibility = View.GONE
            findViewById<TextView>(R.id.clock).textSize = 24f * k
        } else {
            two.layoutParams.width = -1
            liveNow = tv("", 12f, white).also { buttons.first().addView(it) }
        }
        buttons.forEachIndexed { i, button ->
            val icon = button.getChildAt(0)
            val text = button.getChildAt(1) as TextView
            text.text = labels[i]
            val large = pro && i < 3
            button.layoutParams = LinearLayout.LayoutParams(0, dp((if (large) 205f else 62f) * k), 1f).apply {
                if (i != 4 && !(pro && i == 2)) marginEnd = space
            }
            if (!large) {
                button.orientation = LinearLayout.HORIZONTAL
                val side = dp(21f * k)
                icon.layoutParams = LinearLayout.LayoutParams(side, side)
                text.textSize = 14f * k
                text.layoutParams = LinearLayout.LayoutParams(-2,-2).apply { marginStart = dp(6f*k) }
                if (i == 0) while (button.childCount > 2) button.removeViewAt(2)
            }
            val old = button.onFocusChangeListener
            button.setOnFocusChangeListener { v, focused ->
                old?.onFocusChange(v, focused)
                if (focused) v.background = solid(white, 16f).apply { setStroke(dp(2f), accent) }
                else v.background = solid(0xFF112238.toInt(), 16f, 0x334E88AA)
                if (i == 0) liveNow?.setTextColor(if (focused) Theme.now.ink else white)
            }
        }
        if (pro) return
        val hero = android.widget.FrameLayout(this)
        col.addView(hero, 1, LinearLayout.LayoutParams(-1, dp((if (cinema) 228f else 165f)*k)).apply { topMargin = space })
        val shelf = LinearLayout(this).apply { clipChildren = false }
        col.addView(shelf, if (cinema) 2 else 3, LinearLayout.LayoutParams(-1, dp(102f*k)).apply { topMargin = space })
        fun feature(frame: android.widget.FrameLayout, caption: String, name: String, art: String,
                    big: Boolean, progress: Float, action: () -> Unit) {
            frame.removeAllViews()
            frame.isFocusable = true
            frame.clipToOutline = true
            frame.background = solid(0xFF102039.toInt(), 14f)
            frame.setOnClickListener { action() }
            frame.setOnFocusChangeListener { v, f ->
                v.foreground = solid(0,14f).apply { setStroke(dp(if (f) 3f else 1f), if (f) accent else 0x44628799) }
            }
            frame.onFocusChangeListener?.onFocusChange(frame, frame.hasFocus())
            val picture = android.widget.ImageView(this).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                if (art.isNotBlank()) load(art) {
                    size(if (big) 960 else 360, if (big) 480 else 200)
                    error(R.drawable.home_dunes)
                }
                else {
                    if (arabic) scaleX = -1f
                    setImageResource(if (cinema) R.drawable.home_dunes else R.drawable.home_pitch)
                }
            }
            frame.addView(picture, android.widget.FrameLayout.LayoutParams(-1,-1))
            val copy = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (big) android.view.Gravity.CENTER_VERTICAL else android.view.Gravity.BOTTOM
                val pad = dp((if (big) 24f else 10f)*k)
                setPadding(pad,0,pad,if (big) 0 else pad)
                background = android.graphics.drawable.GradientDrawable(
                    if (!big) android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP
                    else if (layoutDirection == View.LAYOUT_DIRECTION_RTL || arabic) android.graphics.drawable.GradientDrawable.Orientation.RIGHT_LEFT
                    else android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0xFF06101D.toInt(),0xBA06101D.toInt(),0x0906101D))
            }
            frame.addView(copy, android.widget.FrameLayout.LayoutParams(-1,-1))
            if (arabic) copy.layoutDirection = View.LAYOUT_DIRECTION_RTL
            copy.addView(tv(caption, 12f, accent, true))
            copy.addView(tv(name, if (big) 29f else 14f, white, true))
            if (big) copy.addView(tv("▶   " + title("Open","فتح"),15f,Theme.now.ink,true).apply {
                background = solid(accent,8f)
                setPadding(space*2,space/2,space*2,space/2)
            }, LinearLayout.LayoutParams(-2,-2).apply { topMargin = space })
            if (progress > 0) copy.addView(android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
                this.progress = (progress*100).toInt()
                progressTintList = android.content.res.ColorStateList.valueOf(accent)
            }, LinearLayout.LayoutParams(-1,dp(5f)).apply { topMargin = space/2 })
        }
        var fixtures = emptyList<Triple<Long,String,String>>()
        fun sportsBanner() {
            val now = System.currentTimeMillis() / 1000
            val next = fixtures.filter { it.first in now..(now + 86400) }.minByOrNull { it.first }
            val caption = next?.let { labels[4] + "   /   " +
                SimpleDateFormat("EEE  HH:mm", Locale.getDefault()).format(Date(it.first * 1000)) }
            feature(hero, caption ?: "SAUDI.TV   /   PREMIUM", next?.second ?: labels[4], "", true, 0f) {
                buttons[4].performClick()
            }
        }
        if (!cinema) lifecycleScope.launch {
            delay(1500L)
            while (true) {
                if (Prefs.ready && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                    fixtures = withContext(Dispatchers.IO) {
                        try { sportsListings() } catch (_: Exception) { emptyList() }
                    }
                    sportsBanner()
                }
                delay(300_000L)
            }
        }
        refreshShelf = {
            val previous = shelf.indexOfChild(shelf.focusedChild)
            shelf.removeAllViews()
            val recent = if (Parental.on || !Prefs.ready) emptyList() else Resume.list().filter {
                val key = it.optString("k")
                (key.startsWith("m") || key.startsWith("e")) && !it.optBoolean("fin") &&
                    it.optString("u").isNotBlank() && !Resume.done(key)
            }.take(4)
            fun resumeCard(frame: android.widget.FrameLayout, r: org.json.JSONObject, big: Boolean) {
                val key = r.optString("k")
                val playlist = Resume.pl()
                val episode = key.startsWith("e")
                val id = if (episode) r.optInt("s") else key.drop(1).toIntOrNull() ?: 0
                val art = VodInfo.heroPeek(episode,id)?.art.orEmpty().ifBlank { r.optString("p") }
                feature(frame,title("Continue watching","أكمل المشاهدة"),r.optString("t"),art,big,
                    r.optLong("pos").toFloat()/r.optLong("dur").coerceAtLeast(1)) {
                    if (Prefs.ready && !Parental.on && playlist == Resume.pl()) resumeHome(r)
                }
                val image = frame.getChildAt(0) as android.widget.ImageView
                if (id > 0 && VodInfo.heroPeek(episode,id) == null) lifecycleScope.launch {
                    val wide = withContext(Dispatchers.IO) { VodInfo.heroDisk(episode,id)?.art }
                    if (!wide.isNullOrBlank() && wide != art && image.parent == frame && playlist == Resume.pl()) {
                        image.scaleX = 1f
                        image.load(wide) { size(if (big) 960 else 360, if (big) 480 else 200); error(R.drawable.home_dunes) }
                    }
                }
            }
            if (cinema && recent.isNotEmpty()) resumeCard(hero,recent.first(),true)
            else if (cinema) feature(hero,"SAUDI.TV   /   CINEMA",labels[1],"",true,0f) { buttons[1].performClick() }
            else sportsBanner()
            val items = recent.drop(if (cinema) 1 else 0)
            shelf.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
            items.forEachIndexed { i, r ->
                val card = android.widget.FrameLayout(this)
                shelf.addView(card, LinearLayout.LayoutParams(0,-1,1f).apply { if (i>0) marginStart = space })
                resumeCard(card,r,false)
            }
            if (previous >= 0) (shelf.getChildAt(previous) ?: hero).requestFocus()
        }
        hero.isFocusable = true
        liveCard = hero
    }

    /** Premium, Cinema and Classic Pro (owner, 22 Dec 2026: "they should look like the pictures"): a full screen of its
     *  own over the original one — a top bar (logo, the sections, the clock, settings), then per layout: Premium a
     *  stadium banner with the next match and four section tiles, Cinema the title being watched as a big banner,
     *  Classic Pro three big tiles over a green glow. Continue watching under Premium and Cinema. Arabic, right to left. */
    private fun modern() {
        val root = findViewById<View>(R.id.homeBg).parent as android.widget.FrameLayout
        findViewById<View>(R.id.homeCol).visibility = View.GONE
        findViewById<View>(R.id.footer)?.visibility = View.GONE
        val cinema = style == HomeStyle.CINEMA; val pro = style == HomeStyle.PRO
        val accent = 0xFF1ED98A.toInt(); val white = 0xFFFFFFFF.toInt(); val mute = 0xFF9FB0C3.toInt()
        val card = 0xFF0E1A2B.toInt(); val edge = 0xFF22324A.toInt()
        val page = android.widget.FrameLayout(this)
        page.setBackgroundColor(if (cinema) 0xFF05090F.toInt() else 0xFF061019.toInt())
        if (pro) page.addView(android.widget.ImageView(this).apply { setImageResource(R.drawable.home_glow); scaleType = android.widget.ImageView.ScaleType.CENTER_CROP },
            android.widget.FrameLayout.LayoutParams(-1, -1))
        root.addView(page, android.widget.FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
        page.addView(col, android.widget.FrameLayout.LayoutParams(-1, -1))
        val gap = dp(12f * k); val side = dp(28f * k)

        // the focus look of every card: a bright accent ring and a small grow
        fun focusRing(v: View, r: Float, rest: Int = card, on: Int = card, onChange: (Boolean) -> Unit = {}) {
            v.isFocusable = true; v.isClickable = true
            v.background = solid(rest, r, edge)
            v.setOnFocusChangeListener { _, f ->
                v.background = if (f) solid(on, r).apply { setStroke(dp(2.5f), accent) } else solid(rest, r, edge)
                v.animate().scaleX(if (f) 1.04f else 1f).scaleY(if (f) 1.04f else 1f).setDuration(ms(140)).start()
                onChange(f)
            }
        }
        fun icon(res: Int, size: Float, tint: Int) = android.widget.ImageView(this).apply {
            setImageResource(res); imageTintList = android.content.res.ColorStateList.valueOf(tint)
            layoutParams = LinearLayout.LayoutParams(dp(size * k), dp(size * k))
        }

        // ── the top bar: logo · the sections · clock and settings ──
        val bar = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_LTR; setPadding(side, dp(14f * k), side, dp(6f * k)) }
        col.addView(bar, LinearLayout.LayoutParams(-1, -2))
        val logo = SpannableString("SAUDI.TV").apply { setSpan(ForegroundColorSpan(accent), 5, 6, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        bar.addView(tv("", 21f, white, true).apply { text = logo; setTypeface(android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD_ITALIC)) })
        if (!pro) bar.addView(tv(if (cinema) "Cinema" else "Premium", 12.5f, mute).apply { setPadding(dp(10f), 0, 0, 0) })
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val tabs = LinearLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_RTL; gravity = android.view.Gravity.CENTER_VERTICAL }
        bar.addView(tabs)
        fun tab(name: String, on: Boolean, go: (() -> Unit)?) {
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL; setPadding(dp(14f * k), dp(4f), dp(14f * k), dp(4f)) }
            val t = tv(name, 14f, if (on) white else 0xFFC7D2DE.toInt(), on)
            val line = View(this).apply { setBackgroundColor(if (on) accent else 0); }
            box.addView(t); box.addView(line, LinearLayout.LayoutParams(-1, dp(2.5f)).apply { topMargin = dp(5f) })
            if (go != null) {
                box.isFocusable = true; box.isClickable = true; box.setOnClickListener { go() }
                box.setOnFocusChangeListener { _, f -> t.setTextColor(if (f) accent else 0xFFC7D2DE.toInt()); line.setBackgroundColor(if (f) accent else 0) }
            }
            tabs.addView(box)
        }
        tab("الرئيسية", true, null)
        tab("مباشر", false) { open(LiveActivity::class.java) }
        tab("أفلام", false) { startActivity(Intent(this, VodActivity::class.java).putExtra("series", false)) }
        tab("مسلسلات", false) { startActivity(Intent(this, VodActivity::class.java).putExtra("series", true)) }
        tab("الرياضة", false) { open(SportsActivity::class.java) }
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val clock = tv("", 14f, white).apply { setPadding(0, 0, dp(14f), 0) }
        bar.addView(clock)
        lifecycleScope.launch { while (true) { clock.text = Hours.f("h:mm a").format(Date()); delay(20_000) } }
        val me = android.widget.FrameLayout(this).apply {
            addView(icon(R.drawable.hp_ic_settings, 20f, white), android.widget.FrameLayout.LayoutParams(dp(20f * k), dp(20f * k), android.view.Gravity.CENTER))
            setOnClickListener { startActivity(Intent(this@HomeActivity, SettingsActivity::class.java)) }
        }
        focusRing(me, 40f)
        bar.addView(me, LinearLayout.LayoutParams(dp(38f * k), dp(38f * k)))

        // ── a banner: picture, a dark fade on the reading side, title, buttons ──
        fun banner(h: Float, picture: android.widget.ImageView.() -> Unit): Pair<android.widget.FrameLayout, LinearLayout> {
            val fr = android.widget.FrameLayout(this).apply { clipToOutline = true }
            val img = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; picture() }
            fr.addView(img, android.widget.FrameLayout.LayoutParams(-1, -1))
            fr.addView(View(this).apply { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xF0050A12.toInt(), 0x99050A12.toInt(), 0x00050A12)) }, android.widget.FrameLayout.LayoutParams(-1, -1))
            fr.addView(View(this).apply { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(if (cinema) 0xFF05090F.toInt() else 0xFF061019.toInt(), 0x00061019)) }, android.widget.FrameLayout.LayoutParams(-1, dp(70f * k), android.view.Gravity.BOTTOM))
            val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(side + dp(8f), 0, side, 0) }
            fr.addView(text, android.widget.FrameLayout.LayoutParams(-2, -1, android.view.Gravity.START))
            col.addView(fr, LinearLayout.LayoutParams(-1, dp(h * k)))
            return fr to text
        }
        fun button(label: String, filled: Boolean, go: () -> Unit) = tv(label, 15f, if (filled) 0xFF03140B.toInt() else white, true).apply {
            gravity = android.view.Gravity.CENTER; setPadding(dp(22f * k), dp(9f * k), dp(22f * k), dp(9f * k))
            isFocusable = true; isClickable = true; setOnClickListener { go() }
            val rest = if (filled) solid(accent, 8f) else solid(0x22FFFFFF, 8f, 0xCCFFFFFF.toInt())
            background = rest
            setOnFocusChangeListener { v, f ->
                v.background = if (f) solid(if (filled) accent else 0x44FFFFFF, 8f).apply { setStroke(dp(2.5f), white) } else rest
                v.animate().scaleX(if (f) 1.06f else 1f).scaleY(if (f) 1.06f else 1f).setDuration(ms(140)).start()
            }
        }
        fun hms(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

        // ── continue watching: cards with the picture, time and a line of how far ──
        val shelfTitle = tv("أكمل المشاهدة", 15.5f, white, true).apply { gravity = android.view.Gravity.END }
        val shelf = LinearLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_RTL; clipChildren = false; clipToPadding = false; setPadding(side, 0, side, 0) }
        fun resumeItems() = if (Parental.on || !Prefs.ready) emptyList() else Resume.list().filter {
            val key = it.optString("k"); (key.startsWith("m") || key.startsWith("e")) && !it.optBoolean("fin") && it.optString("u").isNotBlank() && !Resume.done(key)
        }
        fun art(r: org.json.JSONObject, into: android.widget.ImageView) {
            val key = r.optString("k"); val ep = key.startsWith("e"); val id = if (ep) r.optInt("s") else key.drop(1).toIntOrNull() ?: 0
            val a = (if (id > 0) VodInfo.heroPeek(ep, id)?.art else null).orEmpty().ifBlank { r.optString("p") }
            if (a.isNotBlank()) into.load(a) { size(960, 540); error(R.drawable.home_desert) } else into.setImageResource(R.drawable.home_desert)
            if (id > 0 && VodInfo.heroPeek(ep, id) == null) lifecycleScope.launch {
                val wide = withContext(Dispatchers.IO) { try { VodInfo.heroDisk(ep, id)?.art } catch (e: Exception) { null } }
                if (!wide.isNullOrBlank() && wide != a) into.load(wide) { size(960, 540) }
            }
        }
        fun fillShelf(items: List<org.json.JSONObject>, n: Int) {
            shelf.removeAllViews()
            shelfTitle.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
            shelf.visibility = shelfTitle.visibility
            for ((i, r) in items.take(n).withIndex()) {
                val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
                val fr = android.widget.FrameLayout(this).apply { clipToOutline = true; setPadding(dp(2f), dp(2f), dp(2f), dp(2f)) }
                val img = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP }
                art(r, img)
                fr.addView(img, android.widget.FrameLayout.LayoutParams(-1, -1))
                fr.addView(View(this).apply { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xE6000000.toInt(), 0x00000000)) },
                    android.widget.FrameLayout.LayoutParams(-1, dp(40f * k), android.view.Gravity.BOTTOM))
                val pos = r.optLong("pos"); val dur = r.optLong("dur").coerceAtLeast(1)
                val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8f), 0, dp(8f), dp(7f)) }
                if (!cinema) bottom.addView(tv("\u200E" + hms(pos) + " / " + hms(dur), 9.5f, white).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR; gravity = android.view.Gravity.START })
                bottom.addView(android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 1000; progress = (pos * 1000 / dur).toInt(); progressTintList = android.content.res.ColorStateList.valueOf(accent)
                    progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x55FFFFFF)
                }, LinearLayout.LayoutParams(-1, dp(4f)).apply { topMargin = dp(3f) })
                fr.addView(bottom, android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
                fr.setOnClickListener { if (Prefs.ready && !Parental.on) resumeHome(r) }
                focusRing(fr, 10f)
                cell.addView(fr, LinearLayout.LayoutParams(-1, dp((if (cinema) 92f else 98f) * k)))
                if (!cinema) cell.addView(tv(r.optString("t"), 12.5f, white, true).apply { gravity = android.view.Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6f) })
                shelf.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = gap })
            }
        }

        if (pro) {
            // ── Classic Pro: three big tiles, two wide ones, three small ones ──
            val big = LinearLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_RTL; clipChildren = false; setPadding(side + dp(10f), dp(14f * k), side + dp(10f), 0) }
            col.addView(big, LinearLayout.LayoutParams(-1, dp(205f * k)))
            fun bigTile(res: Int, label: String, go: () -> Unit): LinearLayout {
                val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER; setOnClickListener { go() } }
                val ic = icon(res, 56f, white); val lb = tv(label, 25f, white, true).apply { gravity = android.view.Gravity.CENTER }
                v.addView(ic); v.addView(lb, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8f) })
                focusRing(v, 18f, 0xFF0B1A33.toInt(), 0xFFF7FAF8.toInt()) { f ->
                    val c = if (f) 0xFF061019.toInt() else white
                    ic.imageTintList = android.content.res.ColorStateList.valueOf(c); lb.setTextColor(c)
                    liveName?.takeIf { it.parent == v }?.setTextColor(if (f) 0xFF061019.toInt() else 0xCCFFFFFF.toInt())
                }
                big.addView(v, LinearLayout.LayoutParams(0, -1, if (big.childCount == 0) 1.15f else 1f).apply { if (big.childCount > 0) marginStart = gap })
                return v
            }
            val live = bigTile(R.drawable.hp_ic_live, "البث المباشر") { open(LiveActivity::class.java) }
            liveName = tv("", 12.5f, 0xCCFFFFFF.toInt()).apply { gravity = android.view.Gravity.CENTER }.also { live.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6f); marginStart = dp(12f); marginEnd = dp(12f) }) }
            liveNow = tv("", 11f, 0x99FFFFFF.toInt()).apply { gravity = android.view.Gravity.CENTER }.also { live.addView(it, LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(12f); marginEnd = dp(12f) }) }
            liveBar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000; visibility = View.INVISIBLE; progressTintList = android.content.res.ColorStateList.valueOf(accent)
            }.also { live.addView(it, LinearLayout.LayoutParams(dp(150f * k), dp(4f)).apply { topMargin = dp(6f) }) }
            bigTile(R.drawable.hp_ic_movies, "أفلام") { startActivity(Intent(this, VodActivity::class.java).putExtra("series", false)) }
            bigTile(R.drawable.hp_ic_series, "مسلسلات") { startActivity(Intent(this, VodActivity::class.java).putExtra("series", true)) }
            val two = LinearLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_RTL; clipChildren = false; setPadding(side + dp(10f), 0, side + dp(10f), 0) }
            col.addView(two, LinearLayout.LayoutParams(-1, dp(56f * k)).apply { topMargin = gap })
            fun wideTile(res: Int, label: String, go: () -> Unit) {
                val v = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER; setOnClickListener { go() } }
                val ic = icon(res, 28f, white); val lb = tv(label, 19f, white, true)
                v.addView(ic); v.addView(lb, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(14f) })
                focusRing(v, 14f, 0xFF0B1A33.toInt(), 0xFFF7FAF8.toInt()) { f -> val c = if (f) 0xFF061019.toInt() else white; ic.imageTintList = android.content.res.ColorStateList.valueOf(c); lb.setTextColor(c) }
                two.addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (two.childCount > 0) marginStart = gap })
            }
            wideTile(R.drawable.hp_ic_guide, "دليل البرامج") { open(GuideActivity::class.java) }
            wideTile(R.drawable.hp_ic_sports, "مباريات اليوم") { open(SportsActivity::class.java) }
            val small = LinearLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_RTL; gravity = android.view.Gravity.CENTER; clipChildren = false }
            col.addView(small, LinearLayout.LayoutParams(-1, dp(38f * k)).apply { topMargin = gap })
            fun pill(res: Int, label: String, go: () -> Unit) {
                val v = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER; setPadding(dp(22f * k), 0, dp(22f * k), 0); setOnClickListener { go() } }
                val ic = icon(res, 18f, white); val lb = tv(label, 14f, white, true)
                v.addView(ic); v.addView(lb, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10f) })
                focusRing(v, 12f, 0xFF0B1A33.toInt(), 0xFFF7FAF8.toInt()) { f -> val c = if (f) 0xFF061019.toInt() else white; ic.imageTintList = android.content.res.ColorStateList.valueOf(c); lb.setTextColor(c) }
                small.addView(v, LinearLayout.LayoutParams(dp(170f * k), -1).apply { if (small.childCount > 0) marginStart = gap })
            }
            pill(R.drawable.hp_ic_reload, "تحديث") { reload() }
            pill(R.drawable.hp_ic_search, "بحث") { open(SearchActivity::class.java) }
            pill(R.drawable.hp_ic_settings, "الإعدادات") { startActivity(Intent(this, SettingsActivity::class.java)) }
            liveCard = live
            refreshShelf = null
            showLast()
            return
        }

        if (!cinema) {
            // ── Premium: the stadium banner with the next match, then the four sections ──
            val (hero, text) = banner(232f) { setImageResource(R.drawable.home_stadium) }
            hero.setPadding(0, dp(4f), 0, 0)
            val title = tv("مباريات اليوم", 33f, white, true).apply { setSingleLine(false); maxLines = 2 }
            val sub = tv("", 13f, mute)
            val row = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
            val watch = button("▶  شاهد الآن", true) { open(SportsActivity::class.java) }
            val liveChip = tv("((•))  مباشر", 13.5f, white, true).apply { setPadding(dp(14f), dp(7f), dp(14f), dp(7f)); background = solid(0xFFE11D2E.toInt(), 8f); visibility = View.GONE }
            row.addView(watch); row.addView(liveChip, LinearLayout.LayoutParams(-2, -2).apply { marginStart = gap })
            text.addView(title, LinearLayout.LayoutParams(dp(420f * k), -2)); text.addView(sub, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4f) })
            text.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14f * k) })
            lifecycleScope.launch {
                while (true) {
                    val list = withContext(Dispatchers.IO) { try { sportsListings() } catch (e: Exception) { emptyList() } }
                    val now = System.currentTimeMillis() / 1000
                    val m = list.filter { it.first in (now - 6300)..(now + 86400) }.minByOrNull { it.first }
                    if (m != null) {
                        title.text = m.second.replace(Regex("\\s+vs\\.?\\s+", RegexOption.IGNORE_CASE), " × ")
                        val on = m.first <= now
                        liveChip.visibility = if (on) View.VISIBLE else View.GONE
                        sub.text = (if (on) "" else Hours.f("EEE  h:mm a").format(Date(m.first * 1000)) + "   ") + m.third.take(60)
                    }
                    delay(300_000)
                }
            }
            val tiles = LinearLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_RTL; clipChildren = false; setPadding(side, 0, side, 0) }
            col.addView(tiles, LinearLayout.LayoutParams(-1, dp(50f * k)).apply { topMargin = dp(4f * k) })
            fun tile(res: Int, label: String, go: () -> Unit): View {
                val v = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER; setOnClickListener { go() } }
                v.addView(icon(res, 24f, accent)); v.addView(tv(label, 15f, white, true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12f) })
                focusRing(v, 10f)
                tiles.addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (tiles.childCount > 0) marginStart = gap })
                return v
            }
            liveCard = tile(R.drawable.hp_ic_live, "البث المباشر") { open(LiveActivity::class.java) }
            tile(R.drawable.hp_ic_movies, "أفلام") { startActivity(Intent(this, VodActivity::class.java).putExtra("series", false)) }
            tile(R.drawable.hp_ic_series, "مسلسلات") { startActivity(Intent(this, VodActivity::class.java).putExtra("series", true)) }
            tile(R.drawable.hp_ic_guide, "دليل البرامج") { open(GuideActivity::class.java) }
            col.addView(shelfTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16f * k); marginEnd = side; marginStart = side })
            col.addView(shelf, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f * k) })
            refreshShelf = { fillShelf(resumeItems(), 4) }
            refreshShelf?.invoke()
            return
        }

        // ── Cinema: the title being watched as the banner, the rest under it ──
        val (hero, text) = banner(272f) { setImageResource(R.drawable.home_desert) }
        val img = hero.getChildAt(0) as android.widget.ImageView
        text.addView(tv("", 13f, white, true).apply { this.text = SpannableString("SAUDI.TV Cinema").apply { setSpan(ForegroundColorSpan(accent), 5, 6, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) } })
        val title = tv("أفلام ومسلسلات", 36f, 0xFFF0C77A.toInt(), true).apply { setSingleLine(false); maxLines = 2 }
        text.addView(title, LinearLayout.LayoutParams(dp(440f * k), -2).apply { topMargin = dp(6f) })
        val meta = tv("", 12.5f, 0xFFCFD6DE.toInt())
        text.addView(meta, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6f) })
        val row = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        text.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16f * k) })
        var first: org.json.JSONObject? = null
        val watch = button("▶  شاهد الآن", true) { val r = first; if (r != null && Prefs.ready && !Parental.on) resumeHome(r) else startActivity(Intent(this, VodActivity::class.java).putExtra("series", false)) }
        row.addView(watch)
        row.addView(button("🔖  قائمتي", false) { startActivity(Intent(this, VodActivity::class.java).putExtra("series", false)) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = gap })
        col.addView(shelfTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6f * k); marginEnd = side; marginStart = side })
        col.addView(shelf, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f * k) })
        refreshShelf = {
            val items = resumeItems()
            first = items.firstOrNull()
            first?.let { r ->
                title.text = r.optString("t")
                val pos = r.optLong("pos"); val dur = r.optLong("dur").coerceAtLeast(1)
                meta.text = "\u200E" + hms(pos) + " / " + hms(dur)
                art(r, img)
            }
            fillShelf(items.drop(if (first != null) 1 else 0), 5)
        }
        refreshShelf?.invoke()
        liveCard = watch
    }

    // ---------------- what waits behind the tiles, who is watching ----------------

    /** what this Home was drawn for: it is drawn again when another person or another language is chosen */
    private var shownFor = ""
    private fun whoKey() = People.me + "|" + People.many + "|" + People.now.name + "|" + People.now.c + "|" + Ar.on

    /** the face beside the app's name, only when there is more than one person */
    private fun face() {
        if (!People.many) return
        val logo = findViewById<TextView>(R.id.logo); val box = logo.parent as LinearLayout; val at = box.indexOfChild(logo)
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false }
        box.clipChildren = false; box.clipToPadding = false; box.removeView(logo); line.addView(logo)
        val px = dp(34f); val f = Faces.view(this, People.now, px)
        val wrap = android.widget.FrameLayout(this).apply { isFocusable = true; isClickable = true; contentDescription = "Who is watching?"; addView(f, android.widget.FrameLayout.LayoutParams(px, px, android.view.Gravity.CENTER)) }
        if (android.os.Build.VERSION.SDK_INT >= 26) wrap.defaultFocusHighlightEnabled = false
        val ring = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0); setStroke(dp(3f), 0xFFF4F6FB.toInt()) }
        wrap.setOnFocusChangeListener { _, on -> wrap.foreground = if (on) ring else null }
        wrap.setOnClickListener { open(WhoActivity::class.java) }
        line.addView(wrap, LinearLayout.LayoutParams(px + dp(8f), px + dp(8f)).apply { marginStart = dp(12f) })
        box.addView(line, at, LinearLayout.LayoutParams(-2, -2))
    }

    /** one small line at the bottom, only when there is something to go on with */
    private fun tipLine() {
        tip = TextView(this).apply { textSize = 12f; setTextColor(0xFF5E6880.toInt()); visibility = View.GONE; text = if (isTouch) "Long press on Movies, Series or Live TV:  goes on where you stopped" else "Hold OK on Movies, Series or Live TV:  goes on where you stopped" }
        val root = findViewById<View>(R.id.homeBg).parent as android.widget.FrameLayout
        root.addView(tip, android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(14f) })
    }

    /** the film ("m") or the series ("e") that was left last and is not finished; null when nothing waits */
    private fun onward(c: String): org.json.JSONObject? {
        if (!Prefs.ready) return null
        val cut = System.currentTimeMillis() - (if (c == "e") 30L else 15L) * 86_400_000L
        return Resume.list().firstOrNull { val key = it.optString("k"); key.startsWith(c) && !it.optBoolean("fin") && it.optString("u").isNotBlank() &&
            (it.optLong("at", 0) == 0L || it.optLong("at") > cut) && !(it.optLong("pos") <= 0 && Resume.done(key)) && !(Parental.on && Parental.isAdult(it.optString("t"))) }
    }
    private fun left(ms: Long): String { val m = (ms / 60_000).coerceAtLeast(1); return if (m >= 60) "${m / 60}h ${m % 60}m left" else "$m min left" }
    private fun fill(l: Lines?, r: org.json.JSONObject?) {
        if (l == null) return
        val t = r?.optString("t").orEmpty(); val pos = r?.optLong("pos") ?: 0L; val dur = r?.optLong("dur") ?: 0L
        val e = Regex("S(\\d+)\\s*E(\\d+)").find(t); val more = if (r == null) "" else if (pos > 0 && dur > pos) left(dur - pos) else if (e != null && pos <= 0) "Next episode" else ""
        l.name.text = if (r == null) "" else Vod.shown(if (e != null) t.substringBefore(" · S") else t)
        l.sub.text = listOfNotNull(e?.let { "S${it.groupValues[1]} E${it.groupValues[2]}" }, more.takeIf { it.isNotEmpty() }).joinToString("  ·  ")
        l.bar.progress = if (pos > 0 && dur > 0) (pos * 1000 / dur).toInt().coerceIn(30, 1000) else 0
        l.bar.visibility = if (pos > 0 && dur > 0) View.VISIBLE else View.INVISIBLE
    }
    private fun refreshLines() {
        film = onward("m"); serie = onward("e"); fill(filmL, film); fill(seriesL, serie)
        tip?.visibility = if (!short && (film != null || serie != null)) View.VISIBLE else View.GONE
        val now = System.currentTimeMillis() / 1000
        val r = Reminders.all().filter { it.start > now }.minByOrNull { it.start }
        under(guideSub, if (r == null) "" else "⏰  " + soonAt(r.start))
        matchLine()
    }
    private fun under(v: TextView?, t: String) { v?.text = t; v?.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE }
    /** "5:30 PM" today, "Thu 5:30 PM" later */
    private fun soonAt(sec: Long): String { val d = Date(sec * 1000); val day = SimpleDateFormat("yyyyMMdd", Locale.ENGLISH); return Hours.f(if (day.format(d) == day.format(Date())) "h:mm a" else "EEE h:mm a").format(d) }

    /** the match that is on or comes next, under Sports today; the file is read when Home rests, kept twenty minutes */
    private var matches: List<Triple<Long, String, String>> = emptyList(); private var matchesAt = 0L
    private fun matchLine() {
        if (sportsSub == null) return
        val now = System.currentTimeMillis() / 1000
        val on = matches.filter { it.first <= now && now < it.first + 6600 }.distinctBy { it.second }; val next = matches.filter { it.first > now && it.first < now + 86_400 }.minByOrNull { it.first }
        fun short(t: String) = t.replace(Regex("\\s+vs\\.?\\s+", RegexOption.IGNORE_CASE), " - ")
        under(sportsSub, when { on.size > 1 -> "●  ${on.size} matches on now"; on.isNotEmpty() -> "●  " + short(on[0].second); next != null -> soonAt(next.first) + "  ·  " + short(next.second); else -> "" })
    }
    private var matchJob: kotlinx.coroutines.Job? = null
    private fun matchWatch() {
        matchJob?.cancel(); if (sportsSub == null) return
        matchJob = lifecycleScope.launch {
            delay(2500)
            while (true) {
                if (Prefs.ready && System.currentTimeMillis() - matchesAt > 20 * 60_000) {
                    matchesAt = System.currentTimeMillis()
                    val l = withContext(Dispatchers.IO) { try { sportsListings() } catch (e: Exception) { null } }
                    if (l != null) matches = l else matchesAt = System.currentTimeMillis() - 15 * 60_000
                }
                matchLine(); delay(60_000)
            }
        }
    }

    /** OK kept pressed on Movies or Series: it goes on at once, from where it was left */
    private fun goOn(r: org.json.JSONObject?): Boolean { if (r == null || !Prefs.ready) return false; resumeHome(r, true); return true }
    /** OK kept pressed on Live TV: the last channels */
    private fun lastChannels(): Boolean {
        val l = History.ids().mapNotNull { Api.byId[it] }.filter { it.id > 0 && !Parental.isLocked(it.group, Api.group(it.group)?.name ?: "") }.take(9)
        if (l.isEmpty()) return false
        Dlg(this).setTitle("Last channels").setItems(l.map { it.name }.toTypedArray()) { _, w -> startActivity(Intent(this, LiveActivity::class.java).putExtra("channel", l[w].id)) }.show()
        return true
    }

    private fun resumeHome(r: org.json.JSONObject, now: Boolean = false) {
        val key = r.optString("k")
        val play = Intent(this,PlayerActivity::class.java).putExtra("now", now)
            .putExtra("url",Resume.now(r.optString("u"))).putExtra("title",r.optString("t"))
            .putExtra("key",key).putExtra("poster",r.optString("p")).putExtra("sid",r.optInt("s"))
            .putExtra("from",Resume.get(key).let { if (it < 60000L) 0L else it })
        r.optJSONArray("n")?.let { next ->
            val rows = (0 until next.length()).mapNotNull { next.optJSONArray(it) }
            play.putStringArrayListExtra("nextUrls",ArrayList(rows.map { Resume.now(it.optString(0)) }))
            play.putStringArrayListExtra("nextTitles",ArrayList(rows.map { it.optString(1) }))
            play.putStringArrayListExtra("nextKeys",ArrayList(rows.map { it.optString(2) }))
        }
        startActivity(play)
    }

    private var epgBusy = false
    private fun updateEpg() {
        if (epgBusy) return
        // the owner picks the groups (1 Dec 2026): a list of the Live groups with ticks, remembered for the next time;
        // the first time: Favorites and the last group
        val gs = Api.groups.filter { it.id != Api.DASH && it.channels.any { c -> c.id > 0 } }
        if (gs.isEmpty()) { Toasts.makeText(this, "No channels yet", android.widget.Toast.LENGTH_SHORT).show(); return }
        val saved = App.prefs.getStringSet("epg_groups", null) ?: setOf(Api.FAV, Prefs.lastGroup)
        val chk = BooleanArray(gs.size) { gs[it].id in saved }
        val names = gs.map { it.name + "  (" + it.channels.count { c -> c.id > 0 } + ")" }.toTypedArray()
        Dlg(this).setTitle("Update EPG · pick the groups")
            .setMultiChoiceItems(names, chk) { _, w, on -> chk[w] = on }
            .setPositiveButton("Update") { _, _ ->
                val pick = gs.filterIndexed { i, _ -> chk[i] }
                App.prefs.edit().putStringSet("epg_groups", pick.map { it.id }.toSet()).apply()
                if (pick.isNotEmpty()) runEpg(pick.flatMap { it.channels })
            }
            .setNeutralButton("All") { _, _ -> App.prefs.edit().putStringSet("epg_groups", gs.map { it.id }.toSet()).apply(); runEpg(gs.flatMap { it.channels }) }
            .setNegativeButton("Cancel", null).show().also { dlg ->
                // ◀◀ (twice quickly): to the last group, or back to the first one (owner, 1 Dec 2026)
                val lv = dlg.listView; var lastLeft = 0L
                lv.setOnKeyListener { _, k, e ->
                    if (k != android.view.KeyEvent.KEYCODE_DPAD_LEFT) return@setOnKeyListener false
                    if (e.action == android.view.KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastLeft < 450) {
                            val to = if (lv.selectedItemPosition <= 0) lv.count - 1 else 0
                            lv.setSelection(to); lv.requestFocus(); lastLeft = 0
                        } else lastLeft = now
                    }
                    true
                }
            }
    }
    /** reads the guides again from the repo only (never the provider), eight at a time, the count on Home; a channel
     *  whose new guide does not come keeps the one it had */
    private fun runEpg(cs: List<Channel>) {
        epgBusy = true
        lifecycleScope.launch {
            try {
                val list = cs.filter { it.id > 0 }.distinctBy { it.id }
                var done = 0; var fresh = 0
                status.text = "Updating EPG…  0 / ${list.size}"
                withContext(Dispatchers.IO) {
                    Api.refreshMaps(list)
                    list.chunked(8).forEach { part ->
                        part.map { c -> async { try { Api.refreshGuide(c) } catch (e: Exception) { false } } }.forEach { if (it.await()) fresh++ }
                        done += part.size
                        withContext(Dispatchers.Main) { status.text = "Updating EPG…  $done / ${list.size}" }
                    }
                }
                status.text = "EPG updated · $fresh of ${list.size} channels have a guide"
                Toasts.makeText(this@HomeActivity, "EPG updated", android.widget.Toast.LENGTH_SHORT).show()
                showLast()
            } finally { epgBusy = false }
        }
    }

    /** Live TV card: the channel that was on, what is on it now and how far along it is */
    private fun showLast() {
        val c = Api.byId[Prefs.lastChannel]?.takeIf { it.id > 0 && it.group != Api.DASH } ?: return
        liveName?.raw()?.text = c.name
        lifecycleScope.launch {
            val p = withContext(Dispatchers.IO) { try { Api.guide(c) } catch (e: Exception) { emptyList() } }.firstOrNull { it.now() } ?: return@launch
            val now = System.currentTimeMillis() / 1000
            liveNow?.text = if (style == HomeStyle.ORIGINAL) p.title else "\u200E" + Hours.f("h:mm").format(Date(p.start * 1000)) + " – " + Hours.f("h:mm").format(Date(p.stop * 1000)) + "   " + p.title
            liveBar?.apply { progress = ((now - p.start) * 1000 / (p.stop - p.start).coerceAtLeast(1)).toInt(); visibility = View.VISIBLE }
        }
    }

    // nobody touches the remote on Home for a minute and a half: the showcase of new and top rated titles
    private var idleJob: kotlinx.coroutines.Job? = null
    private fun armIdle() {
        idleJob?.cancel()
        // phones and tablets too (owner, 2 Dec 2026: "still the same on phones"): untouched for a minute
        // (never for a child: it shows titles of the whole playlist)
        if (!App.prefs.getBoolean("showcase", true) || !Prefs.ready || People.kid) return
        // a phone turns its screen off after 30 seconds by itself (Pixel's own setting), before the minute was up: on a
        // touch screen the showcase comes after 20 seconds and the screen stays on until then
        if (isTouch) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        idleJob = lifecycleScope.launch { delay(if (isTouch) 20_000 else 60_000); if (!overlayOpen && hasWindowFocus()) startActivity(Intent(this@HomeActivity, ShowcaseActivity::class.java)) }
    }
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean { armIdle(); return super.dispatchKeyEvent(event) }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean { if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) armIdle(); return super.dispatchTouchEvent(ev) }
    override fun onPause() { super.onPause(); Sync.onPulled = null; matchJob?.cancel(); idleJob?.cancel(); window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    // Home left with the welcome still up (another screen opened, HOME pressed): it goes at once
    override fun onStop() { Welcome.dismiss(); super.onStop() }

    private var themeShown = ""
    companion object { @JvmStatic var quietRebuild = false }
    override fun onResume() {
        // a new theme rebuilds Home: no welcome, no jump to the last channel (owner, 2 Dec 2026: it went back to the welcome)
        if (themeShown.isNotEmpty() && themeShown != Theme.key) { themeShown = Theme.key; quietRebuild = true; recreate() } else themeShown = Theme.key
        super.onResume()
        // another person, or the other language: drawn again, without the welcome
        if (People.gone) People.use(People.all()[0])
        if (shownFor != whoKey()) { shownFor = whoKey(); quietRebuild = true; recreate(); return }
        refreshLines(); matchWatch()
        Sync.onPulled = { runOnUiThread { if (!isFinishing && !isDestroyed) { if (People.gone) People.use(People.all()[0]); if (shownFor != whoKey()) { shownFor = whoKey(); quietRebuild = true; recreate() } else refreshLines() } } }
        if (style != HomeStyle.current(this)) {
            quietRebuild = true
            recreate()
            return
        }
        refreshShelf?.invoke()
        Backup.syncSoon()
        armIdle()
        var welcomed = false
        // only when "Start on the last channel" is on: straight to the channel that was on
        val fresh = !resumedOnce && !quietRebuild; resumedOnce = true; quietRebuild = false
        if (fresh || BaseActivity.cameBack) {
            BaseActivity.cameBack = false
            val ask = Prefs.ready && People.many && People.ask       // first: who is watching?
            if (Prefs.ready && App.startOn == "last") {
                if (ask) { open(WhoActivity::class.java, "last"); return }
                if (App.prefs.contains("last_channel")) { startActivity(Intent(this, LiveActivity::class.java).putExtra("channel", Prefs.lastChannel)); return }
            }
            // every time the app opens: the welcome, then Home comes up (and the first time the short tour)
            if (Prefs.ready) {
                val col = findViewById<View>(R.id.homeCol)
                col.alpha = 0f
                welcomed = true
                // a new version is offered on Home itself, once the welcome has gone (owner, 26 Nov 2026)
                Welcome.show(this) {
                    window.decorView.postDelayed({ Updater.offer(this) }, 800)
                    col.translationY = dp(26f).toFloat()
                    col.animate().alpha(1f).translationY(0f).setStartDelay(150).setDuration(ms(650))
                        .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start()
                    liveCard?.requestFocus()
                    if (ask) open(WhoActivity::class.java, App.startOn)
                    else if (App.startOn == "live" && Intro.seen) open(LiveActivity::class.java)
                    else if (!Intro.seen) Intro.show(this)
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
            withContext(Dispatchers.Main) { showLast(); refreshShelf?.invoke() }
            if (Api.groups.isEmpty() || System.currentTimeMillis() - lastLoad > 15 * 60_000) {
                try { if (Api.load(cached = false)) lastLoad = System.currentTimeMillis() } catch (_: Exception) { }
            }
        }
    }

    private var lastLoad = 0L
    private var resumedOnce = false

    private fun playlists() {
        val ps = Device.playlists()
        if (ps.size < 2) { Toasts.makeText(this, if (ps.isEmpty()) "One playlist on this device" else "Playlist: " + ps[0].optString("name"), android.widget.Toast.LENGTH_LONG).show(); return }
        val cur = ps.indexOfFirst { it.optString("name") == Device.active }.coerceAtLeast(0)
        // beside each playlist: how long its subscription has left (owner, 5 Dec 2026), from the provider's own answer,
        // kept for 6 hours; the list shows at once and the days fill in as they come
        fun label(p: org.json.JSONObject) = p.optString("name").replaceFirstChar { c -> c.uppercase() } + PlaylistDays.text(p)
        val labels = ps.map { label(it) }.toMutableList()
        val adapter = android.widget.ArrayAdapter(this, android.R.layout.select_dialog_singlechoice, labels)
        Dlg(this).setTitle("Playlists")
            .setSingleChoiceItems(adapter, cur) { d, w ->
                d.dismiss()
                if (w == cur) return@setSingleChoiceItems
                Device.use(ps[w]); refreshShelf?.invoke(); reload(switching = true)
            }.show()
        lifecycleScope.launch {
            ps.forEachIndexed { i, p ->
                if (PlaylistDays.fresh(p)) return@forEachIndexed
                launch {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PlaylistDays.ask(p) }
                    labels[i] = label(p); adapter.notifyDataSetChanged()
                }
            }
        }
    }

    private fun dim() {
        nightDialog()
    }

    private fun open(c: Class<*>) = startActivity(Intent(this, c))
    private fun open(c: Class<*>, next: String) = startActivity(Intent(this, c).putExtra("next", next))

    private fun soon() = Toasts.makeText(this, "Coming in the next update", android.widget.Toast.LENGTH_SHORT).show()

    /** [switching]: another playlist was just picked. It opens at once from its own copy when it has one, and the
     *  slow steps (asking the provider for new groups, the movie and series groups) run behind it instead of before
     *  it (owner, 2 Dec 2026: "changing playlists takes a long time") */
    private fun reload(switching: Boolean = false) {
        status.text = "Loading…"
        lifecycleScope.launch {
            if (switching) {
                val n0 = withContext(Dispatchers.IO) { try { if (Api.load(cached = true)) Api.groups.firstOrNull { it.id == Api.ALL }?.channels?.size ?: 0 else 0 } catch (e: Exception) { 0 } }
                if (n0 > 0) status.text = "Ready · $n0 channels"
            }
            val ok = withContext(Dispatchers.IO) {
                // the owner may have changed this device's playlist or login on the admin site
                if (!switching && !Device.manual) Device.check()
                Api.forceProvider = !switching
                val r = try { Prefs.ready && Api.load(cached = false) } catch (e: Exception) { false }
                // the movie and series groups too: a group the provider added comes in hidden, at the end
                if (r && !switching) for (sr in listOf(false, true)) try { Arrange.vod(sr, Vod.cats(sr, true)) } catch (e: Exception) { }
                r
            }
            vpnShow()   // a VPN or home cameras given on the admin site show at once
            if (ok && switching) launch(Dispatchers.IO) { for (sr in listOf(false, true)) try { Arrange.vod(sr, Vod.cats(sr, true)) } catch (e: Exception) { } }
            if (!Prefs.ready) { startActivity(Intent(this@HomeActivity, SetupActivity::class.java)); return@launch }
            val n = Api.groups.firstOrNull { it.id == Api.ALL }?.channels?.size ?: 0
            status.text = if (ok) "Updated · $n channels" else if (n > 0) "Not updated now · the $n saved channels stay" else "Could not reach the server"
        }
    }
}
