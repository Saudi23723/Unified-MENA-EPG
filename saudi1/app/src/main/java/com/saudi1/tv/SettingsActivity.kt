package com.saudi1.tv

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Settings: account, picture, night dimming, clock, update, about.
 *  The look (owner, 5 Dec 2026: "the settings page must look better and more professional, like TiviMate"): the
 *  sections down the left, the chosen section's settings on the right; from Live TV (SettingsPanelActivity) a panel on
 *  the right of the screen with the channel playing on behind it: the sections, OK opens one, Back goes back. */
open class SettingsActivity : BaseActivity() {
    private val d by lazy { resources.displayMetrics.density }
    protected open val panel = false

    private class Row(val title: String, val value: String, val go: (() -> Unit)?)
    private val sections = ArrayList<Pair<String, ArrayList<Row>>>()
    private var cur = 0                 // the section shown
    private var inSection = false       // panel: a section is open (else the list of sections)
    private var focusRow = -1           // the row to give the focus back to after a change
    private lateinit var rootV: android.widget.FrameLayout
    // (owner, 8 Dec 2026: "moving goes up and down instead of back to where I was") the section column and, for each
    // section, the setting last chosen in it: ◀ from a setting goes back to its own section, ▶ to the setting left
    private var navV: LinearLayout? = null
    private val lastRow = HashMap<Int, Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // "Update now" on Home: straight to the download (Updater.offer)
        if (savedInstanceState == null && intent.getBooleanExtra("update_now", false)) window.decorView.post { update() }
        rootV = android.widget.FrameLayout(this)
        setContentView(rootV)
        // drawn again for the other language: at the same place
        savedInstanceState?.let { cur = it.getInt("cur"); inSection = it.getBoolean("in"); focusRow = it.getInt("row", -1) }
        build()
    }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("cur", cur); o.putBoolean("in", inSection); o.putInt("row", focusRow) }

    override fun onResume() { super.onResume(); build() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // the panel: Back from a section goes to the sections first
        if (panel && inSection) { inSection = false; focusRow = -1; render(); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun build() {
        // the row that has the focus now comes back focused after the change (a switch turned on stays chosen)
        val f = currentFocus
        if (f != null && f.tag is Int) focusRow = f.tag as Int
        sections.clear()
        rows()
        if (cur >= sections.size) cur = 0
        render()
    }

    private fun rows() {
        // (owner, 8 Dec 2026: "the settings need more order") six sections, each about one thing, the everyday ones first
        section("Account")
        val exp = if (Device.expires > 0) SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(Date(Device.expires)) else "—"
        row("Device code", Device.pretty, null)
        row("Customer", Device.name.ifEmpty { "—" }, null)
        row("Playlist", Device.active.ifEmpty { Prefs.playlist }.ifEmpty { Prefs.server.substringAfter("://").substringBefore('.') }.ifEmpty { "—" }.replaceFirstChar { it.uppercase() }, null)
        row("Subscription ends", exp, null)
        row("Reload channels", "Get the newest lists now") { reload() }
        row("Change playlist / login", "Device code or Xtream login") { startActivity(Intent(this, SetupActivity::class.java)) }

        section("Live TV")
        val starts = listOf("home" to "Home", "live" to "Live TV", "last" to "The last channel, full screen")
        pick("The app opens on", starts, App.startOn) { App.startOn = it }
        val zapInvert = App.prefs.getBoolean("zap_invert", false)
        row("Channel change with ▲ / ▼", if (zapInvert) "▲ previous · ▼ next" else "▲ next · ▼ previous") {
            App.prefs.edit().putBoolean("zap_invert", !zapInvert).apply(); build()
        }
        val clock = App.prefs.getBoolean("clock", true)
        row("Clock on the picture", if (clock) "On" else "Off") { App.prefs.edit().putBoolean("clock", !clock).apply(); build() }
        // (owner, 29 Dec 2026: what the Samsung had more, here too; nothing of before is gone)
        val spots = arrayOf("br" to "Bottom right", "bl" to "Bottom left", "tr" to "Top right", "tl" to "Top left")
        val spot = App.prefs.getString("clock_at", "br") ?: "br"
        row("Where the clock stands", spots.firstOrNull { it.first == spot }?.second ?: "Bottom right") {
            Dlg(this).setTitle("Where the clock stands").setSingleChoiceItems(spots.map { it.second }.toTypedArray(), spots.indexOfFirst { it.first == spot }) { x, w ->
                App.prefs.edit().putString("clock_at", spots[w].first).putBoolean("clock", true).apply(); x.dismiss(); build() }.show()
        }
        pick("Loaded before it starts", Ahead.WAYS, Ahead.way) { Ahead.way = it }
        row("Smooth Multiview", if (Handover.on) "On · the channel goes on without a stop, and the pictures glide to their size" else "Off · the channels start again on the way in and out") { Handover.on = !Handover.on; build() }
        row("Customize the player bar", "Live TV and Movies & Series: which buttons the options bar shows, and their order") { startActivity(android.content.Intent(this, BarArrangeActivity::class.java)) }
        row("Arrange groups and channels", if (Arrange.any) "Your own order · ${Arrange.hiddenGroups.size} groups and ${Arrange.hiddenChannels.size} channels hidden" else "Live TV, Movies and Series: move or hide groups, hide channels") { startActivity(android.content.Intent(this, ArrangeActivity::class.java)) }
        val rs = Reminders.all()
        row("Reminders", if (rs.isEmpty()) "None" else "${rs.size} set") {
            if (rs.isEmpty()) return@row
            val f = Hours.f("EEE h:mm a")
            Dlg(this).setTitle("Tap to remove").setItems(rs.map { f.format(Date(it.start * 1000)) + "  " + it.title + "  ·  " + it.channelName }.toTypedArray()) { _, w ->
                Reminders.remove(rs[w]); build()
            }.show()
        }
        val recs = Recordings.all(this)
        row("Recordings", (if (Recorder.current != null) "⏺ recording now · " else "") + if (recs.isEmpty()) "None" else "${recs.size}") {
            if (recs.isEmpty()) return@row
            Dlg(this).setTitle("Recordings").setItems(recs.map { it.nameWithoutExtension + "   ·   %.1f GB".format(it.length() / 1e9) }.toTypedArray()) { _, w ->
                val f = recs[w]
                Dlg(this).setTitle(f.nameWithoutExtension).setItems(arrayOf("▶ Play", "🗑 Delete")) { _, a ->
                    if (a == 0) startActivity(Intent(this, PlayerActivity::class.java).putExtra("url", android.net.Uri.fromFile(f).toString()).putExtra("title", f.nameWithoutExtension).putExtra("key", "r" + f.name))
                    else { f.delete(); build() }
                }.show()
            }.show()
        }
        if (Recorder.current != null) row("Stop recording", Recorder.current ?: "") { Recorder.stop(this); build() }

        section("Movies and Series")
        val auto = App.raw.getBoolean("autonext", true)
        row("Play the next episode by itself", if (auto) "On · ten seconds after an episode ends" else "Off") { App.raw.edit().putBoolean("autonext", !auto).apply(); build() }
        val asks = App.raw.getBoolean("askgo", true)
        row("Ask before resuming", if (asks) "On · resume or start over" else "Off · it goes on at once") { App.raw.edit().putBoolean("askgo", !asks).apply(); build() }
        val card = App.prefs.getString("next_style", "line") == "card"
        row("Next episode", if (card) "The card with its picture, the last two minutes" else "One small line in the top corner, the last minute") {
            App.prefs.edit().putString("next_style", if (card) "line" else "card").apply(); build() }
        // only what was watched to the end, or only what was started: each on its own (owner, 8 Dec 2026: "clear
        // movies should be only the watched ones")
        val doneM = Resume.finishedCount(false); val doneS = Resume.finishedCount(true)
        val startedM = Resume.list().count { it.optString("k").startsWith("m") && !it.optBoolean("fin", false) }
        val startedS = Resume.list().count { it.optString("k").startsWith("e") && !it.optBoolean("fin", false) }
        row("Clear watched movies", if (doneM > 0) "$doneM watched to the end · their ✓ goes" else "None watched to the end") {
            if (doneM == 0) return@row
            ask("Clear watched movies?", "The movies you watched to the end lose their ✓. Movies you are in the middle of stay in Continue watching.") {
                Resume.clearFinished(false); toast("Watched movies cleared") }
        }
        row("Clear watched episodes", if (doneS > 0) "$doneS watched to the end · their ✓ goes" else "None watched to the end") {
            if (doneS == 0) return@row
            ask("Clear watched episodes?", "The episodes you watched to the end lose their ✓. Series you are in the middle of stay in Continue watching.") {
                Resume.clearFinished(true); toast("Watched episodes cleared") }
        }
        row("Clear Continue watching", if (startedM + startedS > 0) "$startedM movies · $startedS series started" else "Nothing started") {
            if (startedM + startedS == 0) return@row
            Dlg(this).setTitle("Clear Continue watching").setItems(arrayOf("Movies ($startedM)", "Series ($startedS)", "Both")) { _, w ->
                if (w != 1) Resume.clearStarted(false); if (w != 0) Resume.clearStarted(true); toast("Continue watching cleared"); build()
            }.show()
        }
        row("Downloads", if (Downloads.enabled) "On · episodes and movies can be kept on this device" else "Off · nothing is downloaded on this device") {
            if (Downloads.enabled) Dlg(this).setTitle("Turn downloads off?")
                .setMessage("Every downloaded or half-downloaded episode and movie on this device is deleted, and no new download starts until you turn it on again.")
                .setPositiveButton("Turn off and delete") { _, _ -> Downloads.enabled = false; Downloads.clearAll(this); build() }
                .setNegativeButton("Cancel", null).show()
            else { Downloads.enabled = true; build() }
        }

        section("Picture")
        val sizes = arrayOf("Fit", "Stretch", "Zoom"); val modes = intArrayOf(0, 3, 4)  // AspectRatioFrameLayout modes
        row("Picture size", sizes[modes.indexOf(App.prefs.getInt("resize", 0)).coerceAtLeast(0)]) {
            Dlg(this).setTitle("Picture size").setItems(sizes) { _, w -> App.prefs.edit().putInt("resize", modes[w]).apply(); build() }.show()
        }
        // the subtitles, with a look at them on the screen each time
        pick("Subtitle size", SubLook.SIZES, SubLook.get("size")) { SubLook.set("size", it); subSample() }
        pick("Subtitle color", SubLook.COLORS, SubLook.get("color")) { SubLook.set("color", it); subSample() }
        pick("Subtitle background", SubLook.BACKS, SubLook.get("bg")) { SubLook.set("bg", it); subSample() }
        pick("Motion", listOf("full" to "Full", "light" to "Light  ·  for older TVs"), if (Motion.light) "light" else "full") { App.raw.edit().putString("motion", it).apply() }
        row("Night mode", (if (Dim.level == 0) "Dimming off" else "Dimming ${Dim.level} %") + " · Eye comfort " + Dim.warmNames[Dim.warm]) {
            nightDialog()
        }
        row("Night mode at a set time", if (Dim.scheduled) "On · every day " + Dim.clock(Dim.from) + " – " + Dim.clock(Dim.to) else "Off") { nightSchedule() }
        val aq = App.prefs.getBoolean("auto_quality", true)
        row("Lower the quality when the connection is slow", if (aq) "On · 4K → FHD → HD by itself after repeated waits" else "Off") { App.prefs.edit().putBoolean("auto_quality", !aq).apply(); build() }
        row("Picture decoder", if (Players.softwareVideo) "Software (the TV's processor)" else "Hardware (the TV's video chip · fastest)") {
            Players.softwareVideo = !Players.softwareVideo; build() }
        val sc = App.prefs.getBoolean("showcase", true)
        row("Showcase on Home", if (sc) "On · new and top rated titles when the remote rests" else "Off") { App.prefs.edit().putBoolean("showcase", !sc).apply(); build() }

        section("General")
        row("Test the connection", "Is it the internet or the provider: the speed of both") { netTest() }
        row("Language  /  اللغة", if (Ar.on) "العربية   ·   OK: English" else "English   ·   OK: العربية") { Ar.flip(); rootV.removeAllViews(); recreate() }
        row("Clock", if (Hours.full) "24 hours" else "12 hours") { Hours.full = !Hours.full; build() }
        val zm = App.zoneMode
        row("Time zone", when (zm) { "manual" -> "Chosen: " + App.zoneManual; "net" -> "Where the internet is · " + java.util.TimeZone.getDefault().id; else -> "This device's own · " + java.util.TimeZone.getDefault().id } +
            "  ·  " + Hours.f("h:mm a").format(Date())) { zoneDialog() }
        row("PIN lock", if (Parental.on) "On · adult groups are locked" else "Off") { pinDialog() }
        if (Parental.on) row("Lock / unlock groups", "${Parental.locked.size} chosen groups") {
            Parental.ask(this) {
                val gs = Api.groups.filter { it.id != Api.FAV && it.id != Api.ALL && it.id != Api.SEARCH }
                val chk = gs.map { it.id in Parental.locked }.toBooleanArray()
                Dlg(this).setTitle("Locked groups").setMultiChoiceItems(gs.map { it.name }.toTypedArray(), chk) { _, w, c -> chk[w] = c }
                    .setPositiveButton("Save") { _, _ -> Parental.locked = gs.filterIndexed { i, _ -> chk[i] }.map { it.id }.toSet(); build() }.show()
            }
        }
        // only on a device the owner gave a VPN on the admin site (owner, 11 Nov 2026)
        if (Vpn.conf.isNotBlank()) row("VPN", if (Vpn.up) "🛡 On · " + Vpn.endpoint() else "Off · " + Vpn.endpoint()) { vpnToggle() }
        val bf = Hours.f("d MMM, h:mm a")
        row("Back up now", "Favorites, continue watching, reminders and settings · " + (if (Backup.at > 0) "last " + bf.format(Date(Backup.at)) else "not yet") + " · daily by itself") {
            Thread { val ok = Backup.save(); runOnUiThread { Toasts.makeText(this, if (ok) "Backed up ✓" else "Could not back up (no connection?)", android.widget.Toast.LENGTH_LONG).show(); build() } }.start()
        }
        row("Restore", "Put back the last backup of this device") {
            Dlg(this).setTitle("Restore the last backup?").setMessage("Favorites, continue watching, reminders and settings go back to how they were at the last backup.")
                .setPositiveButton("Restore") { _, _ ->
                    Thread { val t = Backup.restore(); runOnUiThread {
                        Toasts.makeText(this, if (t != null) "Restored ✓ (backup of " + bf.format(Date(t)) + ")" else "No backup found for this device", android.widget.Toast.LENGTH_LONG).show()
                        Api.groups = emptyList(); applyDim(); build() } }.start()
                }.setNegativeButton("Cancel", null).show()
        }

        // who is watching (owner, 30 Dec 2026, as on the Samsung)
        section("Profiles")
        val people = People.all(); val me = People.now.id
        for (p in people) row(p.name, (if (p.id == me) "✓  Watching now" else "OK: name, color, remove") + if (p.kid) "   ·   For children" else "") { Faces.edit(this, p) { build() } }
        if (people.size < People.MAX) row("＋  Add a profile", "Favorites and Continue watching of their own") { Faces.add(this) { build() } }
        if (people.size > 1) {
            row("Change who is watching", "Who is watching?") { startActivity(Intent(this, WhoActivity::class.java)); finish() }
            row("Ask who is watching", if (People.ask) "On · each time the app opens" else "Off") { People.ask = !People.ask; build() }
        }
        if (people.any { it.kid }) row("What children may see", "Groups of Live TV, Movies and Series") { Faces.choose(this) }

        section("App")
        row("Version", BuildConfig.VERSION_NAME + "   ·   Check for update") { update() }
        if (Updater.canAlone) row("Update by itself", if (Updater.auto) "On · a new version comes down while you watch and is put in when you leave the app" else "Off · the app asks first") { Updater.auto = !Updater.auto; build() }
        row("Welcome", if (WelcomeFilm.on) "The film" else "The drawn one") { WelcomeFilm.on = !WelcomeFilm.on; build() }
        if (WelcomeFilm.on) row("Sound of the welcome", if (WelcomeFilm.sound) "On" else "Off") { WelcomeFilm.sound = !WelcomeFilm.sound; build() }
        row("How to use", "The welcome and a short tour of the remote") { Intro.show(this) }
        row("Clear the cache", "Pictures and temporary files · also done by itself every day") {
            App.app.tidy(true) { freed -> runOnUiThread { Toasts.makeText(this, "Cache cleared · ${freed / 1048576} MB", android.widget.Toast.LENGTH_SHORT).show() } }
        }
        row("Sync", Sync.status + "  ·  list: " + Resume.pl() + "  ·  ★ movies " + VodFav.list(false).size + "  ·  series " + VodFav.list(true).size + "   ·   Sync now") {
            Sync.soon(); window.decorView.postDelayed({ if (!isFinishing) build() }, 3500)
        }
        row("User-Agent", App.userAgent + if (App.userAgent == App.DEFAULT_UA) "  ·  default" else "") { uaDialog() }
        val err = try { java.io.File(filesDir, "last_error.txt").takeIf { it.isFile }?.readText() } catch (e: Exception) { null }
        if (err != null) row("Last error", err.lineSequence().take(2).joinToString("  ·  ").take(90)) {
            Dlg(this).setTitle("Last error").setMessage(err.take(2500)).setPositiveButton("OK", null)
                .setNegativeButton("Clear") { _, _ -> java.io.File(filesDir, "last_error.txt").delete(); build() }.show()
        }
        row("Download link", "saudi1.1saifsaudi.workers.dev/apk", null)
    }

    /** a row that opens its choices, the one in use marked */
    private fun pick(title: String, l: List<Pair<String, String>>, now: String, set: (String) -> Unit) = row(title, l.firstOrNull { it.first == now }?.second ?: l[0].second) {
        Dlg(this).setTitle(title).setSingleChoiceItems(l.map { it.second }.toTypedArray(), l.indexOfFirst { it.first == now }.coerceAtLeast(0)) { x, w -> set(l[w].first); x.dismiss(); build() }.show()
    }

    /** the subtitles as they look now, for four seconds */
    private var sample: View? = null
    private fun subSample() {
        val root = window.decorView as ViewGroup; sample?.let { root.removeView(it) }
        val v = androidx.media3.ui.SubtitleView(this)
        v.setCues(listOf(androidx.media3.common.text.Cue.Builder().setText("This is how the subtitles look\nهكذا تظهر الترجمة").build()))
        root.addView(v, ViewGroup.LayoutParams(-1, -1)); SubLook.apply(v); sample = v
        v.postDelayed({ if (sample === v) { root.removeView(v); sample = null } }, 4000)
    }

    /** the internet of this device, then the provider: which of the two is slow */
    private fun netTest() {
        if (NetTest.running) return; NetTest.running = true
        val wait = Dlg(this).setTitle("Test the connection").setMessage("Testing the internet of this device…").setCancelable(false).show()
        lifecycleScope.launch {
            try {
                val net = withContext(Dispatchers.IO) { NetTest.internet() }
                if (net > 0) wait.setMessage("Testing the provider…")
                val pro = if (net > 0) withContext(Dispatchers.IO) { NetTest.provider() } else 0.0
                wait.dismiss()
                val l = NetTest.say(net, pro)
                Dlg(this@SettingsActivity).setTitle("Connection").setItems(l.toTypedArray(), null).setPositiveButton("OK", null).show()
            } finally { NetTest.running = false; if (wait.isShowing) try { wait.dismiss() } catch (e: Exception) { } }
        }
    }

    private fun ask(title: String, msg: String, yes: () -> Unit) {
        Dlg(this).setTitle(title).setMessage(msg).setPositiveButton("Clear") { _, _ -> yes(); build() }.setNegativeButton("Cancel", null).show()
    }
    private fun toast(t: String) = Toasts.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()

    private fun vpnToggle() {
        if (Vpn.conf.isBlank()) return
        if (Vpn.up) {
            Vpn.wanted = false
            lifecycleScope.launch { withContext(Dispatchers.IO) { Vpn.stop(this@SettingsActivity) }; build() }
            return
        }
        val ask = android.net.VpnService.prepare(this)
        if (ask != null) startActivityForResult(ask, 10) else vpnStart()
    }

    private fun vpnStart() {
        Toasts.makeText(this, "Connecting the VPN…", android.widget.Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val err = withContext(Dispatchers.IO) { Vpn.start(this@SettingsActivity) }
            Vpn.wanted = err == null
            Toasts.makeText(this@SettingsActivity, if (err == null) "🛡 VPN on" else "VPN failed: $err", android.widget.Toast.LENGTH_LONG).show()
            build()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 10 && res == RESULT_OK) vpnStart()
    }

    /** the app's clock: the device's own zone, where the internet is, or one chosen here (the TV's clock and the
     *  prayer times keep the device's own time either way) */
    private fun zoneDialog() {
        val opts = arrayOf("This device's own time zone", "Where the internet is (for TVs that do not know their zone)", "Choose one…")
        val now = when (App.zoneMode) { "net" -> 1; "manual" -> 2; else -> 0 }
        Dlg(this).setTitle("Time zone of the app").setSingleChoiceItems(opts, now) { d, w ->
            d.dismiss()
            when (w) {
                0 -> { App.zoneMode = "device"; build() }
                1 -> { App.zoneMode = "net"; build() }
                else -> {
                    val zones = listOf("Asia/Riyadh", "Asia/Dubai", "Asia/Kuwait", "Asia/Qatar", "Asia/Bahrain", "Asia/Muscat", "Asia/Amman",
                        "Asia/Baghdad", "Asia/Beirut", "Asia/Damascus", "Africa/Cairo", "Europe/Istanbul", "Europe/London", "Europe/Berlin",
                        "America/New_York", "America/Chicago", "America/Denver", "America/Phoenix", "America/Los_Angeles", "America/Toronto", "Australia/Sydney")
                    val fmt = Hours.f("h:mm a")
                    val labels = zones.map { z -> fmt.timeZone = java.util.TimeZone.getTimeZone(z); z.substringAfter('/').replace('_', ' ') + "   ·   " + fmt.format(Date()) }
                    Dlg(this).setTitle("Choose the time zone").setItems(labels.toTypedArray()) { _, k ->
                        App.zoneManual = zones[k]; App.zoneMode = "manual"; build()
                    }.show()
                }
            }
        }.show()
    }

    /** the name the app gives itself to the servers (default Lavf/60.3.100); kept on every redirect */
    private fun uaDialog() {
        val e = android.widget.EditText(this).apply { setText(App.userAgent); setSingleLine(); selectAll() }
        Dlg(this).setTitle("User-Agent").setView(e)
            .setPositiveButton("Save") { _, _ -> App.userAgent = e.text.toString(); build() }
            .setNeutralButton("Default (" + App.DEFAULT_UA + ")") { _, _ -> App.userAgent = ""; build() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun pinDialog() {
        val e = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(android.text.InputFilter.LengthFilter(4)); hint = "4 digits"; gravity = Gravity.CENTER; textSize = 26f
        }
        val set = { Dlg(this).setTitle("New PIN (4 digits)").setView(e).setPositiveButton("Save") { _, _ ->
            val p = e.text.toString(); if (p.length == 4) { Parental.pin = p; Parental.unlocked = false; build() } }.setNeutralButton("Turn off") { _, _ -> Parental.pin = ""; build() }.show() }
        if (Parental.on) Parental.ask(this) { set() } else set()
    }

    /** the viewer's own order: pick a group, then move it, hide it, or hide channels inside it */
    private fun arrange(at: Int = 0) {
        if (Api.rawGroups.isEmpty()) { Toasts.makeText(this, "Open Live TV once first", android.widget.Toast.LENGTH_SHORT).show(); return }
        val gs = Arrange.apply(Api.rawGroups, all = true)
        val hg = Arrange.hiddenGroups; val hc = Arrange.hiddenChannels
        val names = gs.map { g -> (if (g.id in hg) "✕  " else "") + g.name + g.channels.count { it.id.toString() in hc }.let { n -> if (n > 0) "   ($n hidden)" else "" } } + listOf("↺  Back to the playlist's own order (show everything)")
        val dlg = Dlg(this).setTitle("Arrange · pick a group").setItems(names.toTypedArray()) { _, w ->
            if (w == gs.size) { Arrange.reset(); Api.groups = emptyList(); build(); return@setItems }
            val g = gs[w]; val hidden = g.id in hg
            fun move(to: Int) {
                val ids = gs.map { it.id }.toMutableList(); ids.removeAt(w); ids.add(to.coerceIn(0, ids.size), g.id)
                Arrange.saveOrder(ids); Api.groups = emptyList(); arrange(to.coerceIn(0, ids.size - 1))
            }
            Dlg(this).setTitle(g.name).setItems(arrayOf("▲  Move up", "▼  Move down", "⤒  Move to the top", "⤓  Move to the end",
                if (hidden) "👁  Show this group" else "✕  Hide this group", "Hide / show channels in this group…")) { _, a ->
                when (a) {
                    0 -> move(w - 1); 1 -> move(w + 1); 2 -> move(0); 3 -> move(gs.size - 1)
                    4 -> { Arrange.hiddenGroups = if (hidden) hg - g.id else hg + g.id; Api.groups = emptyList(); arrange(w) }
                    5 -> {
                        val chk = g.channels.map { it.id.toString() in hc }.toBooleanArray()
                        Dlg(this).setTitle("Tick the channels to hide").setMultiChoiceItems(g.channels.map { it.name }.toTypedArray(), chk) { _, i, c -> chk[i] = c }
                            .setPositiveButton("Save") { _, _ ->
                                val ids = g.channels.map { it.id.toString() }
                                Arrange.hiddenChannels = (hc - ids.toSet()) + ids.filterIndexed { i, _ -> chk[i] }
                                Api.groups = emptyList(); arrange(w)
                            }.setNegativeButton("Cancel", null).show()
                    }
                }
            }.show()
        }.setOnDismissListener { build() }.create()
        dlg.show()
        dlg.listView?.setSelection(at)
    }

    private fun section(t: String) { sections.add(t to ArrayList()) }

    private fun row(title: String, value: String, go: (() -> Unit)?) {
        if (sections.isEmpty()) section("Settings")
        sections.last().second.add(Row(title, value, go))
    }

    private val ICONS = mapOf("Account" to "👤", "Live TV" to "📺", "Movies and Series" to "🎬", "Picture" to "▭", "General" to "⚙", "Profiles" to "☺",
        "App" to "ⓘ")

    /** draws the screen from the sections: the full page, or the panel over Live TV */
    private fun render() {
        rootV.removeAllViews()
        if (sections.isEmpty()) return
        val white = 0xFFFFFFFF.toInt()
        if (panel) {
            // over Live TV: a dark glass panel on the right, the picture showing on the left
            rootV.setBackgroundColor(0x33000000)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding((14 * d).toInt(), (24 * d).toInt(), (14 * d).toInt(), (14 * d).toInt())
                background = android.graphics.drawable.GradientDrawable().apply { setColor(0xF2181B22.toInt()); cornerRadius = 22 * d }
            }
            card.addView(TextView(this).apply {
                text = if (inSection) "‹  " + sections[cur].first else "Settings"; textSize = 22f; setTextColor(white)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (14 * d).toInt())
            })
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            if (!inSection) sections.forEachIndexed { i, (name, _) ->
                list.addView(navItem(name, i == cur, true) { cur = i; inSection = true; focusRow = -1; render() }.also { it.tag = 1000 + i })
            } else sections[cur].second.forEachIndexed { i, r -> list.addView(rowView(r, i, compact = true)) }
            card.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
            val w = (resources.displayMetrics.widthPixels * 0.40f).toInt().coerceAtLeast((380 * d).toInt())
            rootV.addView(card, android.widget.FrameLayout.LayoutParams(w, -1, android.view.Gravity.END).apply {
                setMargins(0, (24 * d).toInt(), (24 * d).toInt(), (24 * d).toInt())
            })
            card.translationX = 60 * d; card.alpha = 0f; card.animate().translationX(0f).alpha(1f).setDuration(ms(180)).start()
            focusIn(list, if (inSection) focusRow else 1000 + cur)
            return
        }
        // the full page: a column of sections on the left, the section's settings on the right
        rootV.setBackgroundColor(getColor(R.color.bg))
        val narrow = resources.configuration.screenWidthDp < 600
        val page = LinearLayout(this).apply { orientation = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        val nav = LinearLayout(this).apply {
            orientation = if (narrow) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding((28 * d).toInt(), (30 * d).toInt(), (14 * d).toInt(), (20 * d).toInt())
        }
        if (!narrow) {
            nav.addView(TextView(this).apply { text = "Settings"; textSize = 28f; setTextColor(white); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); setPadding((12 * d).toInt(), 0, 0, (4 * d).toInt()) })
            nav.addView(TextView(this).apply { text = "Device ${Device.pretty}   ·   ${BuildConfig.VERSION_NAME}"; textSize = 13f; setTextColor(0x99FFFFFF.toInt()); setPadding((12 * d).toInt(), 0, 0, (18 * d).toInt()) })
        }
        sections.forEachIndexed { i, (name, _) ->
            nav.addView(navItem(name, i == cur, false) { }.also { v ->
                v.tag = 1000 + i
                // moving down the sections shows each one on the right at once (as the TV's own settings do)
                // moving down the sections: only the one shown is marked (green), the one with the focus is white
                v.setOnFocusChangeListener { _, f ->
                    if (f && cur != i) { cur = i; focusRow = -1; showRows(page) }
                    for (k in 0 until nav.childCount) { val n = nav.getChildAt(k); val t = n.tag as? Int ?: continue
                        if (t >= 1000) paintNav(n, t - 1000 == cur, n.isFocused) }
                }
                v.setOnClickListener { cur = i; showRows(page); enterRows(page) }
                v.setOnKeyListener { _, code, ev ->
                    if (code == KeyEvent.KEYCODE_DPAD_RIGHT && ev.action == KeyEvent.ACTION_DOWN) { enterRows(page); true } else false
                }
            })
        }
        navV = nav
        val navScroll: ViewGroup = if (narrow) android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(nav) }
            else ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(nav) }
        page.addView(navScroll, if (narrow) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.27f).toInt(), -1))
        page.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false }, if (narrow) LinearLayout.LayoutParams(-1, 0, 1f) else LinearLayout.LayoutParams(0, -1, 1f))
        rootV.addView(page)
        showRows(page)
        if (focusRow >= 0) focusIn(page.getChildAt(1) as ViewGroup, focusRow) else focusIn(nav, 1000 + cur)
    }

    /** the settings of the section shown, on the right of the page */
    private fun showRows(page: LinearLayout) {
        val scroll = page.getChildAt(1) as ScrollView
        scroll.removeAllViews()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (34 * d).toInt(), (48 * d).toInt(), (48 * d).toInt()) }
        list.addView(TextView(this).apply { text = sections[cur].first; textSize = 22f; setTextColor(0xFFFFFFFF.toInt()); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); setPadding((6 * d).toInt(), 0, 0, (14 * d).toInt()) })
        sections[cur].second.forEachIndexed { i, r -> list.addView(rowView(r, i, compact = false)) }
        scroll.addView(list)
    }

    /** into the settings of the section shown: the one chosen there before, else the first */
    private fun enterRows(page: LinearLayout) {
        val g = page.getChildAt(1) as? ViewGroup ?: return
        val t = lastRow[cur]
        ((if (t != null) g.findViewWithTag<View>(t) else null)?.takeIf { it.isFocusable } ?: firstFocusable(g))?.requestFocus()
    }

    private fun focusIn(g: ViewGroup, tag: Int) {
        g.post { (g.findViewWithTag<View>(tag) ?: firstFocusable(g))?.requestFocus() }
    }
    private fun firstFocusable(g: ViewGroup): View? {
        for (i in 0 until g.childCount) {
            val c = g.getChildAt(i)
            if (c.isFocusable && c.visibility == View.VISIBLE) return c
            if (c is ViewGroup) firstFocusable(c)?.let { return it }
        }
        return null
    }

    private fun paintNav(v: View, chosen: Boolean, focused: Boolean) {
        v.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = 14 * d; setColor(when { focused -> 0xFFFFFFFF.toInt(); chosen -> 0x2610B981; else -> 0 })
        }
        (v as? LinearLayout)?.let { l -> for (k in 0 until l.childCount) (l.getChildAt(k) as? TextView)?.setTextColor(if (focused) 0xFF0B0E14.toInt() else if (chosen) 0xFF34D399.toInt() else 0xFFFFFFFF.toInt()) }
    }

    private fun navItem(name: String, chosen: Boolean, arrow: Boolean, go: () -> Unit): View {
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; isFocusable = true; isClickable = true
            setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
        }
        v.addView(TextView(this).apply { text = ICONS[name] ?: "•"; textSize = 17f; gravity = android.view.Gravity.CENTER }, LinearLayout.LayoutParams((30 * d).toInt(), -2))
        v.addView(TextView(this).apply { text = name; textSize = 17f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setPadding((10 * d).toInt(), 0, 0, 0) },
            LinearLayout.LayoutParams(0, -2, 1f))
        if (arrow) v.addView(TextView(this).apply { text = "›"; textSize = 20f })
        paintNav(v, chosen, false)
        v.setOnFocusChangeListener { _, f -> paintNav(v, chosen, f) }
        v.setOnClickListener { go() }
        return v
    }

    private fun rowView(row: Row, index: Int, compact: Boolean): View {
        val title = row.title; val value = row.value; val go = row.go
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.item_bg); isFocusable = go != null; isClickable = go != null
            setPadding((18 * d).toInt(), if (compact) (10 * d).toInt() else 0, (18 * d).toInt(), if (compact) (10 * d).toInt() else 0)
            tag = index
            if (go != null) setOnClickListener { focusRow = index; go() }
            if (!compact) {
                setOnFocusChangeListener { _, f -> if (f) lastRow[cur] = index }
                // ◀ goes back to this section in the column, not to whichever section is nearest on the screen
                setOnKeyListener { _, code, ev ->
                    if (code == KeyEvent.KEYCODE_DPAD_LEFT && ev.action == KeyEvent.ACTION_DOWN && resources.configuration.screenWidthDp >= 600) {
                        navV?.findViewWithTag<View>(1000 + cur)?.requestFocus(); true
                    } else false
                }
            }
        }
        if (compact) {
            // the panel is narrow: the value goes under the title
            r.orientation = LinearLayout.VERTICAL; r.gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            r.addView(TextView(this).apply { text = title; textSize = 16f; setTypeface(typeface, Typeface.BOLD); setTextColor(getColorStateList(R.color.on_focus)); isDuplicateParentStateEnabled = true })
            if (value.isNotEmpty()) r.addView(TextView(this).apply { text = value; textSize = 13f; setTextColor(getColorStateList(R.color.on_focus2)); isDuplicateParentStateEnabled = true; maxLines = 2 })
            return r.also { it.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (4 * d).toInt() } }
        }
        val a = TextView(this).apply { text = title; textSize = 17f; setTypeface(typeface, Typeface.BOLD); setTextColor(getColorStateList(R.color.on_focus)); isDuplicateParentStateEnabled = true }
        // On / Off settings show a switch: green ON, grey OFF (owner, 11 Nov 2026); the rest of the text stays beside it
        val on = value == "On" || value.startsWith("On ·") || value.startsWith("On  ·")
        val off = value == "Off" || value.startsWith("Off ·")
        val detail = if (on || off) value.substringAfter("·", "").trim() else value
        val b = TextView(this).apply { text = detail; textSize = 15f; setTextColor(getColorStateList(R.color.on_focus2)); isDuplicateParentStateEnabled = true; gravity = Gravity.END }
        r.addView(a, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f))
        if (on || off) {
            val sw = TextView(this).apply {
                text = if (on) "ON" else "OFF"; textSize = 13f; setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
                setTextColor(if (on) 0xFF04140D.toInt() else 0xFFE5E7EB.toInt())
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20 * d; setColor(if (on) 0xFF10B981.toInt() else 0xFF4B5563.toInt()) }
            }
            r.addView(sw, LinearLayout.LayoutParams((64 * d).toInt(), (30 * d).toInt()).apply { marginStart = (14 * d).toInt() })
        }
        r.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (58 * d).toInt()).apply { bottomMargin = (6 * d).toInt() }
        return r
    }

    /** a small picture of Home in a theme: its background and glows, the colour band, three tiles (the first one
     *  focused) and the accent line */
    private fun themeMini(t: Theme.T, w: Float, h: Float): View {
        val px = { v: Float -> (v * d).toInt() }
        val f = android.widget.FrameLayout(this).apply {
            background = Theme.background(t, w * d * 0.9f)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 8 * d) }
            }
        }
        Theme.band(this, t)?.let { f.addView(it, android.widget.FrameLayout.LayoutParams(-1, px(h * 0.07f).coerceAtLeast(2), Gravity.TOP)) }
        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        for (i in 0 until 3) tiles.addView(View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = h * d * 0.07f; setColor(if (i == 0) t.focus else t.tile) }
        }, LinearLayout.LayoutParams(px(w * 0.2f), px(w * 0.2f)).apply { if (i < 2) marginEnd = px(w * 0.05f) })
        f.addView(tiles, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { bottomMargin = px(h * 0.08f) })
        f.addView(View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 4 * d; setColor(t.accent) }
        }, android.widget.FrameLayout.LayoutParams(px(w * 0.3f), px(h * 0.06f).coerceAtLeast(2), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(h * 0.12f) })
        return f
    }

    /** every theme as a picture, three in a row; the one in use has a tick, the focused one a white frame */
    private fun themePicker() {
        val all = Theme.all; val cols = 3
        val cw = 200f; val ch = 112f
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (10 * d).toInt(), (20 * d).toInt(), (10 * d).toInt()) }
        lateinit var dlg: AlertDialog
        var first: View? = null
        for (r in 0 until (all.size + cols - 1) / cols) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until cols) {
                val i = r * cols + c; if (i >= all.size) break
                val t = all[i]
                val cell = android.widget.FrameLayout(this).apply { isFocusable = true; isClickable = true; setPadding((4 * d).toInt(), (4 * d).toInt(), (4 * d).toInt(), (4 * d).toInt()) }
                cell.addView(themeMini(t, cw - 8, ch - 8), android.widget.FrameLayout.LayoutParams(-1, -1))
                if (i == 0) cell.addView(TextView(this).apply {
                    text = "Default"; textSize = 13f; setTypeface(typeface, Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt())
                    background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 6 * d; setColor(0x99000000.toInt()) }
                    setPadding((8 * d).toInt(), (2 * d).toInt(), (8 * d).toInt(), (2 * d).toInt())
                }, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins((12 * d).toInt(), (12 * d).toInt(), 0, 0) })
                if (t.key == Theme.now.key) cell.addView(TextView(this).apply {
                    text = "✓"; textSize = 15f; setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER; setTextColor(0xFF0B0E14.toInt())
                    background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0xFFFFFFFF.toInt()) }
                }, android.widget.FrameLayout.LayoutParams((26 * d).toInt(), (26 * d).toInt(), Gravity.TOP or Gravity.END).apply { setMargins(0, (10 * d).toInt(), (10 * d).toInt(), 0) })
                val ring = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 11 * d; setStroke((3 * d).toInt(), 0xFFFFFFFF.toInt()) }
                cell.setOnFocusChangeListener { v, f -> v.foreground = if (f) ring else null }
                cell.setOnClickListener { Theme.key = t.key; dlg.dismiss(); build() }
                line.addView(cell, LinearLayout.LayoutParams((cw * d).toInt(), (ch * d).toInt()).apply { if (c < cols - 1) marginEnd = (10 * d).toInt() })
                if (t.key == Theme.now.key) first = cell
            }
            grid.addView(line, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = (10 * d).toInt() })
        }
        dlg = Dlg(this).setTitle("Theme").setView(android.widget.ScrollView(this).apply { addView(grid) }).create()
        dlg.setOnShowListener { (first ?: grid).requestFocus() }
        dlg.show()
        dlg.window?.setLayout(((cw * cols + 20 * (cols - 1) + 60) * d).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun reload() {
        Toasts.makeText(this, "Loading…", android.widget.Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                if (!Device.manual) Device.check()
                Api.forceProvider = true
                val r = try { Prefs.ready && Api.load(cached = false) } catch (e: Exception) { false }
                // the movie and series groups too: a group the provider added comes in hidden, at the end
                if (r) for (sr in listOf(false, true)) try { Arrange.vod(sr, Vod.cats(sr, true)) } catch (e: Exception) { }
                r
            }
            val n = Api.groups.firstOrNull { it.id == Api.ALL }?.channels?.size ?: 0
            Toasts.makeText(this@SettingsActivity, if (ok) "Updated · $n channels" else "Could not reach the server", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** newest build from the release (Updater.kt); Android asks once to allow installing it */
    private fun update() {
        lifecycleScope.launch {
            val n = Updater.newest()
            val toast = { m: String -> Toasts.makeText(this@SettingsActivity, m, android.widget.Toast.LENGTH_LONG).show() }
            if (n < 0) { toast("Could not check for updates"); return@launch }
            if (n <= BuildConfig.VERSION_CODE) { toast("You have the newest version"); return@launch }
            Updater.install(this@SettingsActivity, n)
        }
    }
}

/** Settings opened from Live TV (owner, 5 Dec 2026, like TiviMate): a panel on the right, the channel playing on behind */
class SettingsPanelActivity : SettingsActivity() {
    override val panel = true
}
