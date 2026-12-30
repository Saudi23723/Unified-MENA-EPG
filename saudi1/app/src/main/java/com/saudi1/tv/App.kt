package com.saudi1.tv

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class App : Application(), ImageLoaderFactory {
    private val syncWatch = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k -> if (k != null && Sync.shared(k)) Sync.stamp(k) }
    override fun onCreate() {
        super.onCreate()
        app = this
        raw = getSharedPreferences("saudi1", Context.MODE_PRIVATE); prefs = OwnPrefs(raw)
        People.start(); Ar.start()
        applyZone()
        // when the app stops by an error, what happened is kept (Settings › App › Last error) so it can be fixed
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                java.io.File(filesDir, "last_error.txt").writeText(java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.ENGLISH).format(java.util.Date()) +
                    "  ·  " + BuildConfig.VERSION_NAME + "\n" + sw.toString().take(6000))
            } catch (x: Throwable) { }
            before?.uncaughtException(t, e)
        }
        Front.watch(this)
        tidy()
        // planned recordings: their alarms set again (the system forgets them when the device restarts)
        try { RecAlarm.sync(this) } catch (e: Exception) { }
        // a TV that stays on for days never restarts the app: the daily clean is checked every hour too
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        h.postDelayed(object : Runnable { override fun run() { tidy(); h.postDelayed(this, 3600_000L) } }, 3600_000L)
        // favorites / continue watching: each change gets its time the moment it is made, for the devices of one customer
        ownTag()
        raw.registerOnSharedPreferenceChangeListener(syncWatch)
        Backup.auto(); Sync.soon()
        Health.start()
    }

    /** what was kept under the device's own link (favorites, Continue watching, positions, arrangement) moves once to
     *  the playlist's name, so it is the same list on every device of the customer; what the name already has stays */
    private fun ownTag() {
        try {
            val now = Prefs.playlist; if (now.isEmpty() || Prefs.server.isEmpty()) return
            val old = Integer.toHexString(Prefs.server.hashCode()); if (old == now) return
            val done = "tag_moved_$old"; if (raw.getBoolean(done, false)) return
            val re = Regex("(^|_)" + Regex.escape(old) + "(_|$)")
            val all = raw.all; val e = raw.edit()
            for ((k, v) in all) {
                if (!re.containsMatchIn(k)) continue
                val nk = k.replace(re) { m -> m.groupValues[1] + now + m.groupValues[2] }
                if (!all.containsKey(nk)) when (v) {
                    is String -> e.putString(nk, v); is Int -> e.putInt(nk, v); is Long -> e.putLong(nk, v)
                    is Boolean -> e.putBoolean(nk, v); is Float -> e.putFloat(nk, v)
                    is Set<*> -> e.putStringSet(nk, v.map { it.toString() }.toHashSet())
                }
                e.remove(k)
            }
            e.putBoolean(done, true).commit()
        } catch (x: Exception) { }
    }

    /** the cache is cleared by itself (owner, 10 Nov 2026), once a day: pictures not seen for 3 days, temp files, an old
     *  update file, lists of playlists no longer used; and everything of the pictures when they pass 350 MB.
     *  Favorites, Continue watching, settings, downloads and recordings are never touched. */
    fun tidy(force: Boolean = false, done: ((Long) -> Unit)? = null) {
        // once a day, and once right after each update (so the limits and the storage report apply at once)
        if (!force && System.currentTimeMillis() - prefs.getLong("tidy_at", 0) < 86400_000L && prefs.getInt("tidy_ver", 0) == BuildConfig.VERSION_CODE) return
        prefs.edit().putLong("tidy_at", System.currentTimeMillis()).putInt("tidy_ver", BuildConfig.VERSION_CODE).apply()
        Thread {
            var freed = 0L
            fun del(f: java.io.File) { val n = f.length(); if (f.delete()) freed += n }
            try {
                val now = System.currentTimeMillis()
                java.io.File(cacheDir, "update.apk").takeIf { it.isFile }?.let { del(it) }
                // the update files (update_<build>.apk since 148): gone once that version (or a newer one) is installed
                cacheDir.listFiles()?.forEach { f ->
                    val b = Regex("^update_(\\d+)\\.apk$").find(f.name)?.groupValues?.get(1)?.toIntOrNull()
                    if (b != null && b <= BuildConfig.VERSION_CODE) del(f)
                }
                // the lists of playlists this device no longer uses (the current one is rewritten at every refresh)
                filesDir.listFiles()?.forEach { f ->
                    val mine = f.name == NewGroups.file().name || f.name == "hidden_live_" + Prefs.playlist + ".json"
                    if (!mine && (f.name.startsWith("hidden_live_") || f.name.startsWith("new_groups_")) && now - f.lastModified() > 14 * 86400_000L) del(f)
                }
                // the pictures: old ones always; all of them when they grew too big (or when asked by hand)
                val img = listOf(java.io.File(cacheDir, "img"), java.io.File(cacheDir, "logos"))
                val size = img.sumOf { d -> d.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }
                for (d in img) d.walkBottomUp().forEach { if (it.isFile && (force || size > 350L * 1024 * 1024 || now - it.lastModified() > 3 * 86400_000L)) del(it) }
                if (force || size > 350L * 1024 * 1024) try { imageLoader.diskCache?.clear() } catch (e: Exception) { }
                java.io.File(cacheDir, "vod").walkBottomUp().forEach { if (it.isFile && now - it.lastModified() > 14 * 86400_000L) del(it) else if (it.isDirectory && it.list()?.isEmpty() == true) it.delete() }
                // limits (owner, 2 Dec 2026: a 4 GB Chromecast was full): the Movies/Series lists 150 MB, the details
                // 60 MB, the oldest go first
                fun cap(dirs: List<java.io.File>, max: Long) {
                    val fs = dirs.flatMap { d -> d.walkBottomUp().filter { it.isFile }.toList() }.sortedBy { it.lastModified() }
                    var total = fs.sumOf { it.length() }
                    for (f in fs) { if (total <= max) break; total -= f.length(); del(f) }
                }
                // only where space is short (owner, 2 Dec 2026: "the devices with room would lose"): a device of 8 GB or
                // less, or one with under 2 GB free, gets the limits; under 700 MB free, these copies are all let go by
                // themselves (nobody has to press Clear the cache). Big devices keep everything as before.
                val st = try { android.os.StatFs(filesDir.path) } catch (e: Exception) { null }
                val free = st?.availableBytes ?: Long.MAX_VALUE; val disk = st?.totalBytes ?: Long.MAX_VALUE
                val gb = 1024L * 1024 * 1024
                if (free < 700L * 1024 * 1024) {
                    for (n in listOf("vod", "info", "hero")) java.io.File(cacheDir, n).walkBottomUp().forEach { if (it.isFile) del(it) }
                    try { imageLoader.diskCache?.clear() } catch (e: Exception) { }
                } else if (disk <= 8 * gb || free < 2 * gb) {
                    cap(listOf(java.io.File(cacheDir, "vod")), 150L * 1024 * 1024)
                    cap(listOf(java.io.File(cacheDir, "info"), java.io.File(cacheDir, "hero")), 60L * 1024 * 1024)
                }
                storageReport()
                cacheDir.listFiles()?.forEach { if (it.isFile && (force || now - it.lastModified() > 3 * 86400_000L)) del(it) }
                if (force) try { imageLoader.memoryCache?.clear() } catch (e: Exception) { }
            } catch (e: Exception) { }
            done?.invoke(freed)
        }.start()
    }
    private val imageLoader by lazy { coil.Coil.imageLoader(this) }

    /** what the app keeps on the device, by folder, sent once a day when it is over 500 MB (owner, 2 Dec 2026: 1.5 GB on a
     *  Chromecast and no way to see what from outside) */
    private fun storageReport() {
        fun size(f: java.io.File): Long = if (!f.exists()) 0 else f.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        val parts = LinkedHashMap<String, Long>()
        cacheDir.listFiles()?.forEach { parts["cache/" + it.name] = size(it) }
        filesDir.listFiles()?.forEach { parts["files/" + it.name] = size(it) }
        java.io.File(applicationInfo.dataDir).listFiles()?.forEach { if (it.name != "cache" && it.name != "files") parts[it.name] = size(it) }
        getExternalFilesDir(null)?.let { parts["external"] = size(it) }
        val total = parts.values.sum()
        if (total < 500L * 1024 * 1024) return
        val mb = { b: Long -> (b / (1024 * 1024)).toString() + "MB" }
        Health.report("freeze", "STORAGE total " + mb(total) + " · " + parts.entries.sortedByDescending { it.value }.take(10).joinToString(" · ") { it.key + " " + mb(it.value) })
    }

    // small memory cache: the Chromecast has 2 GB for everything (Dream froze from memory pressure)
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        // pictures are asked for as a browser does: some logo hosts (StarzPlay's AD Sports...) refuse the players'
        // name the streams use (owner, 1 Dec 2026: the AD Sports logos were empty; checked on every playlist logo)
        .okHttpClient(http.newBuilder().addNetworkInterceptor { c ->
            c.proceed(c.request().newBuilder().header("User-Agent", "Mozilla/5.0 (Linux; Android 12; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36").build())
        }.build())
        // posters kept decoded for the rows around (RGB 565: half the memory, the same look for pictures);
        // kept on disk too, so a group opened again shows its posters at once
        .memoryCache { MemoryCache.Builder(this).maxSizeBytes(48 * 1024 * 1024).build() }
        .allowRgb565(true)
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("img")).maxSizeBytes(250L * 1024 * 1024).build() }
        .crossfade(false)
        .respectCacheHeaders(false)
        .components { add(Posters) }
        .build()

    companion object {
        /** the app's times in the zone of where the device is (the system zone stays as the TV has it) */
        fun useZone(id: String) {
            try { val z = java.util.TimeZone.getTimeZone(id); if (z.id == id && java.util.TimeZone.getDefault().id != id) java.util.TimeZone.setDefault(z) } catch (e: Exception) { }
        }

        /** Where the app's clock comes from (Settings › Time zone; owner, 21 Nov 2026: a phone on 5G showed the wrong
         *  hour, its internet comes out in another zone):
         *  "device" — the phone / TV's own time zone (the default on phones and tablets, they set it by themselves);
         *  "net"    — the zone of the place the internet is in (the default on TVs: a Chromecast does not find it);
         *  "manual" — a zone chosen in Settings. Only the app's own times change; the device's clock does not. */
        var zoneMode: String
            get() = prefs.getString("tz_mode", "").orEmpty().ifEmpty { if (app.isTouch) "device" else "net" }
            set(v) { prefs.edit().putString("tz_mode", v).apply(); applyZone() }
        var zoneManual: String
            get() = prefs.getString("tz_manual", "").orEmpty()
            set(v) { prefs.edit().putString("tz_manual", v).apply(); applyZone() }

        fun applyZone() {
            when (zoneMode) {
                "manual" -> zoneManual.takeIf { it.contains('/') }?.let { useZone(it) } ?: java.util.TimeZone.setDefault(null)
                "net" -> prefs.getString("net_tz", "")?.takeIf { it.contains('/') }?.let { useZone(it) } ?: java.util.TimeZone.setDefault(null)
                else -> java.util.TimeZone.setDefault(null)
            }
        }
        lateinit var app: App
        /** the store as the one who is watching sees it (People.kt); [raw] is the store itself */
        lateinit var prefs: SharedPreferences
        lateinit var raw: SharedPreferences
        const val DEFAULT_UA = "Lavf/60.3.100"
        var userAgent: String
            get() = (prefs.getString("user_agent", "") ?: "").ifBlank { DEFAULT_UA }
            set(v) = prefs.edit().putString("user_agent", v.trim()).apply()
        val http: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true).followSslRedirects(true)
                // every request, and every hop of a redirect, names the app with the User-Agent set in Settings
                // (default Lavf/60.3.100, what providers know from VLC / FFmpeg players: owner, 21 Nov 2026)
                .addNetworkInterceptor { c -> c.proceed(c.request().newBuilder().header("User-Agent", userAgent).build()) }
                // the provider's own address, learnt from the relay's redirect (Api.direct: faster channel changes)
                .addInterceptor { c -> c.proceed(c.request()).also { r -> try { Api.learnDirect(generateSequence(r) { it.priorResponse }.last()) } catch (_: Exception) { } } }
                .build()
        }
    }
}

object Prefs {
    var server: String
        get() = Secure.get("server")
        set(v) = Secure.put("server", v.trim().trimEnd('/'))
    var user: String
        get() = Secure.get("user")
        set(v) = Secure.put("user", v.trim())
    var pass: String
        get() = Secure.get("pass")
        set(v) = Secure.put("pass", v.trim())
    var lastChannel: Int
        get() = App.prefs.getInt("last_channel", -1)
        set(v) = App.prefs.edit().putInt("last_channel", v).apply()
    var lastGroup: String
        get() = App.prefs.getString("last_group", "") ?: ""
        set(v) = App.prefs.edit().putString("last_group", v).apply()
    var favorites: Set<String>
        get() = App.prefs.getStringSet("favorites", emptySet()) ?: emptySet()
        set(v) = App.prefs.edit().putStringSet("favorites", HashSet(v)).apply()
    /** the viewer's own order in Favorites, the first on top (owner, 29 Dec 2026, as on the Samsung); kept on this device */
    var favOrder: List<String>
        get() = try { org.json.JSONArray(App.prefs.getString("favs_order", "[]")).let { a -> (0 until a.length()).map { a.getString(it) } } } catch (e: Exception) { emptyList() }
        set(v) = App.prefs.edit().putString("favs_order", org.json.JSONArray(v).toString()).apply()
    val ready get() = server.isNotEmpty() && user.isNotEmpty() && pass.isNotEmpty()

    /** "strong" for https://strong.1saifsaudi.workers.dev: the repo's guide files are read straight from GitHub */
    val playlist: String
        get() {
            val u = android.net.Uri.parse(server); val h = u.host ?: return ""
            // a device's private link (saudi1.../r/<secret>/<playlist>, owner 8 Dec 2026): the playlist is its last part,
            // so the guide, Continue watching and favorites stay the playlist's own
            val seg = u.pathSegments
            // on any host of ours: the worker's own address and the owner's domain saudi1tv.uk (owner, 23 Dec 2026: a
            // phone and a TV on the same playlist never shared favorites: on saudi1tv.uk links each device kept them
            // under its own secret link, so no two devices had the same list)
            if (seg.size >= 3 && seg[0] == "r" && (h.endsWith(".1saifsaudi.workers.dev") || h == "saudi1tv.uk" || h.endsWith(".saudi1tv.uk"))) return seg[2]
            return if (h.endsWith(".1saifsaudi.workers.dev")) h.substringBefore('.') else ""
        }
}
