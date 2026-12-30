package com.saudi1.tv

import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap

class Group(val id: String, val name: String, val channels: MutableList<Channel> = ArrayList()) {
    override fun toString() = name
}

class Channel(
    val id: Int, val num: Int, val name: String, val logo: String, val epgId: String, val group: String,
    val url: String = "",  // own streams (Dashboard): played as they are
    private val listed: Int = 0,  // tv_archive of the playlist's own list
) {
    /** days the provider keeps of this channel: "From the start" plays from it. The playlist's own list says it, or the provider's, which
     *  is read a moment after the lists: a channel that is on already learns it too */
    val archive: Int get() = if (url.isNotEmpty() || id <= 0) 0 else if (listed > 0) listed else NewGroups.kept()[id] ?: 0
}

class Program(val start: Long, val stop: Long, val title: String, val desc: String) {
    fun now(t: Long = System.currentTimeMillis() / 1000) = t in start until stop
}

/** Xtream player_api through the owner's relays, plus the repo's guide files read straight from GitHub. */
object Api {
    const val FAV = "__fav"
    const val ALL = "__all"
    private const val DATA = "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/xtream-data/"

    @Volatile private var built: List<Group> = emptyList()
    @Volatile private var builtIds: Map<Int, Channel> = emptyMap()
    /** the groups and the channels as the one who is watching may see them (a child: only what is for children, People.kt) */
    var groups: List<Group>
        get() = People.groups(built)
        set(v) { built = v }
    var byId: Map<Int, Channel>
        get() = People.channels(built, builtIds)
        set(v) { builtIds = v }
    /** every group of the playlist as a grown-up sees them (for choosing what children may see) */
    fun shown(): List<Group> = built
    /** the favorites read again: another person is watching, or another device changed them */
    fun refav() {
        People.again()
        val all = built.firstOrNull { it.id == ALL }?.channels ?: return
        built.firstOrNull { it.id == FAV }?.let { g -> val l = favSorted(liked(all, dash)); g.channels.clear(); g.channels.addAll(l) }
    }

    /** the favorites among the channels, and among the match screens, prayer times and Ain FM: those too stay in Favorites after the app is
     *  opened again, whatever playlist is on (owner, 27 Dec 2026, on the Samsung since then) */
    private fun liked(all: List<Channel>, d: Group?): List<Channel> { val fav = Prefs.favorites; return (all + d?.channels.orEmpty()).filter { it.id.toString() in fav }.distinctBy { it.id } }

    private fun url(action: String, extra: String = "") =
        "${Prefs.server}/player_api.php?username=${enc(Prefs.user)}&password=${enc(Prefs.pass)}" +
            (if (action.isEmpty()) "" else "&action=$action") + extra

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    fun streamUrl(c: Channel) = c.url.ifEmpty { "${direct?.takeIf { directFor == Prefs.server } ?: Prefs.server}/live/${enc(Prefs.user)}/${enc(Prefs.pass)}/${c.id}.ts" }

    /** Faster channel changes (owner, 25 Nov 2026): the relay only answers every video link with a redirect to the
     *  provider, so once that address is known the player goes there straight and skips one round trip per channel.
     *  Learnt from the first redirect; forgotten on any play error (the next try goes through the relay again). */
    @Volatile var direct: String? = null
    private var directFor = ""
    fun learnDirect(first: okhttp3.Response) {
        val req = first.request.url
        if (!first.isRedirect || !req.encodedPath.startsWith("/live/")) return
        val server = Prefs.server
        if (server.isEmpty() || !req.toString().startsWith(server)) return
        val to = first.header("Location")?.let { req.resolve(it) } ?: return
        val origin = to.scheme + "://" + to.host + (if (to.port != okhttp3.HttpUrl.defaultPort(to.scheme)) ":" + to.port else "")
        if (direct != origin || directFor != server) { direct = origin; directFor = server }
    }
    fun forgetDirect() { direct = null }

    /** the provider's clock (server_info.timezone): the archive's start time is written in it */
    @Volatile private var tz: java.util.TimeZone? = null
    private var tzFor = ""
    fun serverZone(): java.util.TimeZone {
        val key = Prefs.server + "|" + Prefs.user
        tz?.takeIf { tzFor == key }?.let { return it }
        // the provider itself is asked (the relay answers this question alone, with its own clock); what its clock shows
        // against the world's says more than the name it gives it
        val z = try {
            val o = NewGroups.origin() ?: Prefs.server
            val j = get("$o/player_api.php?username=${enc(Prefs.user)}&password=${enc(Prefs.pass)}").use { r -> org.json.JSONObject(r.body!!.string()) }
            j.optJSONObject("server_info")?.let { i ->
                val at = i.optString("timestamp_now").toLongOrNull() ?: 0
                val shows = try { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ENGLISH).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(i.optString("time_now"))!!.time / 1000 } catch (e: Exception) { 0L }
                if (at > 0 && shows > 0) java.util.SimpleTimeZone(Math.round((shows - at) / 900.0).toInt() * 900_000, "provider")
                else i.optString("timezone").takeIf { it.isNotBlank() }?.let { java.util.TimeZone.getTimeZone(it) }
            }
        } catch (e: Exception) { null } ?: return java.util.TimeZone.getTimeZone("UTC")
        tz = z; tzFor = key
        return z
    }

    /** can a programme that began then still be seen from its start? */
    fun keeps(c: Channel, startSec: Long): Boolean { val now = System.currentTimeMillis() / 1000; return c.archive > 0 && c.url.isEmpty() && startSec < now - 30 && startSec > now - c.archive * 86400L }

    /** what a channel showed in the days the provider keeps it: from the provider's own guide of it (ours begins a few hours ago); where
     *  it has none, one line for each hour. Oldest first. Never on the main thread */
    fun past(c: Channel): List<Program> {
        if (c.archive <= 0 || c.url.isNotEmpty()) return emptyList()
        val k = "past/" + Prefs.playlist + "/" + Prefs.server.hashCode() + "/" + c.id; val at = System.currentTimeMillis(); val now = at / 1000
        epg[k]?.let { if (at - it.first < 10 * 60_000) return it.second }
        val from = now - c.archive * 86400L
        val ours = guide(c).filter { it.stop <= now && keeps(c, it.start) }; val first = ours.firstOrNull()?.start ?: now
        var l: List<Program> = try {
            val o = NewGroups.origin()
            if (o == null) emptyList() else get("$o/player_api.php?username=${enc(Prefs.user)}&password=${enc(Prefs.pass)}&action=get_simple_data_table&stream_id=${c.id}").use { r -> parse(r.body!!.byteStream(), c.archive * 86400L) }
        } catch (e: Exception) { emptyList() }
        l = l.filter { it.stop <= first + 60 && it.stop > it.start && keeps(c, it.start) }.distinctBy { it.start }
        if (l.isEmpty()) {
            val f = Hours.f("h:mm a"); val b = ArrayList<Program>(); var h = (from + 3599) / 3600 * 3600 + 3600
            while (h + 3600 <= first + 60) { b.add(Program(h, h + 3600, f.format(java.util.Date(h * 1000)) + " – " + f.format(java.util.Date((h + 3600) * 1000)), "")); h += 3600 }
            l = b
        }
        val all: List<Program> = l + ours
        epg[k] = at to all
        return all
    }

    /** "From the start" (catch-up): the programme from its beginning, from the provider's archive of the channel.
     *  Only for channels the provider keeps (archive > 0) and a programme inside those days. */
    fun archiveUrl(c: Channel, startSec: Long, stopSec: Long): String? {
        if (c.archive <= 0 || c.url.isNotEmpty()) return null
        val now = System.currentTimeMillis() / 1000
        if (startSec < now - c.archive * 86400L || startSec > now) return null
        val f = java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm", java.util.Locale.ENGLISH).apply { timeZone = serverZone() }
        // one that has ended: to its end and ten minutes more (matches run late); the one that is on: until now
        val mins = (((if (stopSec <= now) stopSec + 600 else now + 300) - startSec + 59) / 60).coerceIn(5, 600)
        val base = direct?.takeIf { directFor == Prefs.server } ?: NewGroups.origin() ?: Prefs.server
        return "$base/timeshift/${enc(Prefs.user)}/${enc(Prefs.pass)}/$mins/${f.format(java.util.Date(startSec * 1000))}/${c.id}.ts"
    }

    const val DASH = "__dash"
    const val SEARCH = "__search_live"
    @Volatile var dash: Group? = null

    /** a group by id, the Sports today (dashboard) one included */
    fun group(id: String?): Group? = groups.firstOrNull { it.id == id } ?: dash?.takeIf { it.id == id && !People.kid }

    /** a device on Asian time (Jordan, Gulf) or Egypt's: the listing screens drawn for the Middle East */
    private fun eastern() = java.util.TimeZone.getDefault().id.let { it.startsWith("Asia/") || it.startsWith("Africa/Cairo") }

    /** The repo's dashboard screens (football / sports guide, news, weather, prayer, Ain FM) as the first group, in the
     *  device's own time: the Middle East set for a device on Asian time (Jordan, Gulf), else the US set. */
    private fun dashboard(): Group? {
        val file = if (eastern()) "ai_sports_dashboard_dubai.m3u" else "ai_sports_dashboard.m3u"
        val cf = cache("dash.m3u")
        val text = try {
            get("https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/$file?t=" + System.currentTimeMillis() / 600_000)
                .use { it.body!!.string() }.also { cf.writeText(it) }
        } catch (e: Exception) { if (cf.exists()) cf.readText() else return null }
        val g = Group(DASH, "⚽ Sports today")
        var name = ""; var logo = ""; var n = 0
        for (line in text.lines()) {
            if (line.startsWith("#EXTINF")) {
                name = line.substringAfterLast(',').trim()
                logo = Regex("tvg-logo=\"([^\"]*)\"").find(line)?.groupValues?.get(1) ?: ""
            } else if (line.startsWith("http") && name.isNotEmpty()) {
                n++; g.channels.add(Channel(-n, n, name, logo, "", DASH, line.trim())); name = ""
            }
        }
        return g.takeIf { it.channels.isNotEmpty() }
    }

    private fun get(u: String): okhttp3.Response {
        val r = App.http.newCall(Request.Builder().url(u).build()).execute()
        if (!r.isSuccessful) { r.close(); throw java.io.IOException("HTTP ${r.code}") }
        return r
    }

    /** true when the login works */
    fun login(): Boolean = get(url("")).use { r ->
        val o = JSONObject(r.body!!.string())
        o.optJSONObject("user_info")?.optInt("auth", 0) == 1
    }

    private fun cache(name: String) = File(App.app.filesDir, name)
    /** a file replaced in one go: whoever is reading it goes on reading the one of before */
    private fun File.put(b: ByteArray) { val t = File("$path.${Thread.currentThread().id}.new"); t.writeBytes(b); if (!t.renameTo(this)) { writeBytes(b); t.delete() } }

    /** the owner's arrangement and hidden groups of this playlist (from the repo), saved on the device */
    private fun ownerFiles() {
        // the owner's own arrangement of this playlist's live groups: everyone's, until he changes his own (Arrange)
        try {
            val pl = Prefs.playlist
            if (pl.isNotEmpty()) get("https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/xtream/$pl/owner_arrange.json").use { r ->
                val b = r.body?.bytes()
                if (r.isSuccessful && b != null && b.size > 20) { val f = Arrange.defFile(pl); if (!(f.isFile && f.readBytes().contentEquals(b))) f.put(b) }
                else if (r.code == 404) Arrange.defFile(pl).delete()
                Unit
            }
        } catch (e: Exception) { }
        // the provider's groups this playlist keeps hidden (built like the others; Settings -> Arrange shows them)
        try {
            val pl = Prefs.playlist
            if (pl.isNotEmpty()) get("https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/xtream/$pl/hidden_live.json").use { r ->
                val b = r.body?.bytes()
                val f = cache("hidden_live_$pl.json")
                // a list that comes short (26 Dec 2026: 268 of 429 groups for a few minutes) does not take the place of the
                // full one the device has, for three days
                val short = b != null && f.isFile && b.size < f.length() * 3 / 4 && System.currentTimeMillis() - f.lastModified() < 3 * 86_400_000L
                if (b != null && b.size > 20 && !short) f.put(b)
                Unit
            }
        } catch (e: Exception) { }
    }

    /** a list of groups that names some of the playlist's own (not only the relay's 9001 / 91xx extras) */
    private fun hasGroups(b: ByteArray?): Boolean = try {
        val a = org.json.JSONArray(String(b!!, Charsets.UTF_8)); var n = 0
        for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue; if (o.optString("category_name").isNotBlank() && !Regex("9001|91\\d\\d").matches(o.optString("category_id"))) n++ }
        n > 0
    } catch (e: Exception) { false }

    /** the playlist's groups as they were when this version was made, inside the app itself: needs no server at all */
    private fun packed(): ByteArray? = try {
        App.app.assets.open("groups/" + Prefs.playlist + ".json").use { it.readBytes() }.takeIf { hasGroups(it) }
    } catch (e: Exception) { null }

    /** a list of this playlist straight from the repository, null when it is not there */
    private fun ownList(file: String): ByteArray? = try {
        val pl = Prefs.playlist
        if (!Regex("[a-z0-9]+").matches(pl)) null
        else get("https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/xtream/$pl/$file").use { it.body!!.bytes() }
    } catch (e: Exception) { null }

    private val coming = java.util.concurrent.atomic.AtomicInteger()        // loads from the server that are under way
    private fun login1() = Prefs.server + "|" + Prefs.user
    /** The lists are there: from the copy on the device, from the load that another screen has under way, or from the server.
     *  (30 Dec 2026: Search opened while Live TV was still loading for the first time asked a second time, both wrote into one file, and
     *  nothing was found.) Not on the main thread. */
    fun ready(): Boolean {
        if (built.isEmpty()) try { load(cached = true) } catch (_: Exception) { }
        var n = 0; while (built.isEmpty() && coming.get() > 0 && n++ < 240) Thread.sleep(250)
        if (built.isEmpty()) try { load(cached = false) } catch (_: Exception) { }
        return built.isNotEmpty()
    }

    /** Load the lists: from the copy on the TV when [cached] (instant start), else from the server (and save it). */
    fun load(cached: Boolean): Boolean {
        val cf = cache("live_categories.json"); val sf = cache("live_streams.json")
        if (cached) synchronized(this) {
            if (!cf.exists() || !sf.exists()) return false
            // a copy saved while the groups came empty (every group "Other") is put right before it shows
            if (!hasGroups(cf.readBytes())) (packed() ?: ownList("live_categories.json")?.takeIf { hasGroups(it) })?.let { cf.put(it) }
            build(cf.inputStream(), sf.inputStream())
            return true
        }
        // each load has a file of its own; what a stopped app left behind goes
        App.app.filesDir.listFiles { f -> f.name.startsWith("live_streams") && f.name.endsWith(".tmp") && System.currentTimeMillis() - f.lastModified() > 600_000 }?.forEach { it.delete() }
        val tmp = cache("live_streams_${System.nanoTime()}.tmp"); coming.incrementAndGet()
        try { return fetch(cf, sf, tmp) } finally { coming.decrementAndGet(); tmp.delete() }
    }
    private fun fetch(cf: File, sf: File, tmp: File): Boolean {
        val who = login1()
        // the groups and the owner's arrangement are asked at the same time as the channels, not one after another
        var cats: ByteArray? = null; var catsErr: Exception? = null
        val catsT = Thread { try { cats = get(url("get_live_categories")).use { it.body!!.bytes() } } catch (e: Exception) { catsErr = e } }.apply { start() }
        // (the owner's files: a device that has them already does not wait for GitHub when it is slow, they count at the next load)
        val has = Arrange.defFile(Prefs.playlist).isFile || cache("hidden_live_${Prefs.playlist}.json").isFile
        val extrasT = Thread { ownerFiles() }.apply { start() }
        var strErr: Exception? = null
        try { get(url("get_live_streams")).use { r -> tmp.outputStream().use { o -> r.body!!.byteStream().copyTo(o) } } }
        catch (e: Exception) { strErr = e; tmp.delete() }
        finally { catsT.join(); extrasT.join(if (has) 4_000 else 12_000) }
        // the relay answers "fine" with an empty list when GitHub refuses it for a while (Argon, owner, 24 Dec 2026:
        // every group became "Other" and Reload failed): the list is then read from GitHub by the device itself, and an
        // empty list of groups is never kept over a good one
        if (!hasGroups(cats)) cats = ownList("live_categories.json")?.takeIf { hasGroups(it) }
        if (tmp.length() < 50) ownList("live_streams.json")?.takeIf { it.size > 50 }?.let { tmp.writeBytes(it) }
        if (cats == null && cf.exists()) cats = cf.readBytes().takeIf { hasGroups(it) }
        if (cats == null) cats = packed()
        if (cats == null) { tmp.delete(); throw (catsErr ?: java.io.IOException("no groups")) }
        val c = cats!!
        if (!tmp.exists() && !(cf.exists() && sf.exists())) throw (strErr ?: java.io.IOException("no channels"))
        // a server that answers with no channels (relay / provider trouble) must not wipe the lists already on the TV
        if (tmp.length() < 50) {
            tmp.delete()
            if (cf.exists() && sf.exists()) synchronized(this) { if (!hasGroups(cf.readBytes())) cf.put(c); build(cf.inputStream(), sf.inputStream()) }
            return false
        }
        synchronized(this) {
            if (who != login1()) return false       // another playlist was picked while this one was on its way
            build(c.inputStream(), tmp.inputStream())
            if (who != login1()) { groups = emptyList(); byId = emptyMap(); return false }
            cf.put(c); tmp.renameTo(sf)
        }
        // the provider's own list, asked now and then like TiviMate: groups the app does not have come in hidden, at the end
        val probe = built.firstOrNull { it.id == ALL }?.channels?.firstOrNull { it.id > 0 }?.id
        // what the playlist itself carries: the new groups' own channels are not "known" (else they would count as
        // already shown at the next check and drop out, then come back the check after)
        val known = builtIds.values.filter { it.id > 0 && !it.group.startsWith("pv") }.map { it.id }.toSet(); val pl = Prefs.playlist
        val events = HashMap(eventNames)
        // Reload (owner, 30 Nov 2026: "instantly, as soon as the customer reloads, the new ones show in hidden"): the
        // provider is asked right now, and Reload waits for it, instead of the every-6-hours check behind the screen
        val now = forceProvider; forceProvider = false
        if (now && probe == null) Health.report("groups", "GROUPS: no channel to find the provider with")
        if (probe != null && now) {
            try { if (NewGroups.check(known, probe, events.keys, force = true) || NewGroups.names(events)) build(cf.inputStream(), sf.inputStream()) }
            catch (e: Exception) { android.util.Log.w("SAUDI", "new groups: $e"); Health.report("groups", "GROUPS error: $e") }
        } else if (probe != null) Thread {
            try {
                val a = NewGroups.check(known, probe, events.keys)
                // today's names of the event / PPV channels (the provider renames them for each game), asked from the
                // provider by the device itself: right even when the relay's names are old (Dream4k, 26 Nov 2026)
                val b = NewGroups.names(events)
                if ((a || b) && pl == Prefs.playlist) build(cf.inputStream(), sf.inputStream())
            }
            catch (e: Exception) { android.util.Log.w("SAUDI", "new groups: $e") }
        }.start()
        return true
    }

    /** a group the list of groups did not name (the two lists are read a moment apart): the name the channel carries,
     *  else what the relay's extra event groups (91xx) are, never a bare "Other" twice */
    fun unlisted(cat: String, name: String) = name.trim().ifEmpty { if (EXTRA.matches(cat)) "🔥 PPV ᴇᴠᴇɴᴛꜱ" else "Other" }
    private val EXTRA = Regex("^91\\d\\d$")
    private val SLOT = Regex("\\d+")
    /** a channel's name without the invisible right-to-left marks the provider leaves in (":MLS 12") and without an
     *  empty ":" / "|" at the end when no game is on */
    fun clean(n: String) = n.replace(Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\u061C\\uFEFF]"), "")
        .replace(Regex("[\\s:|]+$"), "").trim()
    /** the US packages carry the US flag like ESPN's group (owner, 26 Nov 2026: "FOX ONE with the US flag") */
    private fun flagged(n: String): String {
        val t = n.removePrefix("🔥").trim()
        return if (Regex("^FOX ONE\\b", RegexOption.IGNORE_CASE).containsMatchIn(t)) "🇺🇲 | $t" else n
    }

    @Volatile var rawGroups: List<Group> = emptyList()
    /** set by Reload: the next load asks the provider for its groups at once */
    @Volatile var forceProvider = false
    /** our event / PPV channels with the names the playlist gave them (before today's names from the provider) */
    @Volatile private var eventNames: Map<Int, String> = emptyMap()

    @Synchronized private fun build(cats: InputStream, streams: InputStream) {
        val order = ArrayList<Group>(); val map = HashMap<String, Group>(); val extras = ArrayList<Group>()
        JsonReader(InputStreamReader(cats, Charsets.UTF_8)).use { j ->
            j.beginArray()
            while (j.hasNext()) {
                var id = ""; var name = ""
                j.beginObject()
                while (j.hasNext()) when (j.nextName()) {
                    "category_id" -> id = str(j)
                    "category_name" -> name = str(j)
                    else -> j.skipValue()
                }
                j.endObject()
                if (id.isNotEmpty() && id !in map) {
                    // the relay's extra PPV packages (91xx, owner 26 Nov 2026: groups the provider adds go hidden, at
                    // the end); their number follows the provider's order, so they are kept by name
                    val ex = EXTRA.matches(id)
                    val g = Group(if (ex) "px" + Integer.toHexString(name.trim().hashCode()) else id, if (ex) flagged(name.trim()) else name.trim()); map[id] = g
                    if (ex) extras.add(g) else order.add(g)
                }
            }
            j.endArray()
        }
        val all = ArrayList<Channel>(8000); val ids = HashMap<Int, Channel>(8000)
        val today = NewGroups.overrides(); val evn = HashMap<Int, String>()
        JsonReader(InputStreamReader(streams, Charsets.UTF_8)).use { j ->
            j.beginArray()
            while (j.hasNext()) {
                var id = 0; var num = 0; var name = ""; var logo = ""; var epg = ""; var cat = ""; var catName = ""
                var arch = 0; var archDays = 0
                j.beginObject()
                while (j.hasNext()) when (j.nextName()) {
                    "stream_id" -> id = str(j).toIntOrNull() ?: 0
                    "num" -> num = str(j).toIntOrNull() ?: 0
                    "name" -> name = str(j)
                    "stream_icon" -> logo = str(j)
                    "epg_channel_id" -> epg = str(j)
                    "category_id" -> cat = str(j)
                    "category_name" -> catName = str(j)
                    "tv_archive" -> arch = str(j).toIntOrNull() ?: 0
                    "tv_archive_duration" -> archDays = str(j).toIntOrNull() ?: 0
                    else -> j.skipValue()
                }
                j.endObject()
                if (id == 0 || ids.containsKey(id)) continue
                val g = map[cat] ?: map.getOrPut(cat) { Group(cat, unlisted(cat, catName)).also { order.add(it) } }
                if (NewGroups.OUR_EVENT.containsMatchIn(g.name)) evn[id] = name.trim()
                val ch = Channel(id, if (num > 0) num else all.size + 1, clean(today[id] ?: name), logo, epg, g.id, "", if (arch == 1) archDays.coerceAtLeast(1) else 0)
                ids[id] = ch; all.add(ch); g.channels.add(ch)
            }
            j.endArray()
        }
        // event / PPV groups in the order of their slots (owner, 9 Dec 2026: "MLS 12, 14 ... 20, then Live 1" was
        // wrong): sorted by the slot's number in the playlist's own name, the group's numbers handed out again in order
        for (g in map.values) {
            if (g.channels.size < 2 || !(g.id.startsWith("px") || NewGroups.OUR_EVENT.containsMatchIn(g.name))) continue
            val slot = g.channels.associate { c -> c.id to (SLOT.find(evn[c.id] ?: c.name)?.value?.toIntOrNull()) }
            if (slot.values.count { it != null } * 2 < g.channels.size) continue
            val sorted = g.channels.withIndex().sortedWith(compareBy({ slot[it.value.id] ?: Int.MAX_VALUE }, { it.index })).map { it.value }
            if (sorted == g.channels) continue
            val nums = g.channels.map { it.num }.sorted()
            val fresh = sorted.mapIndexed { i, c -> Channel(c.id, nums[i], c.name, c.logo, c.epgId, c.group, c.url, c.archive) }
            for (c in fresh) { ids[c.id] = c; val k = all.indexOfFirst { it.id == c.id }; if (k >= 0) all[k] = c }
            g.channels.clear(); g.channels.addAll(fresh)
        }
        // the hidden-by-default groups at the end (only when this list belongs to the playlist they were built for)
        val dh = HashSet<String>()
        var more = 0        // each has a number of its own after the playlist's last one (a shown group's rows all said the same)
        val copies = ArrayList<Triple<Int, String, Int>>()
        // a copy that belongs right before one channel (its look-alike): kept there whatever order the list ends in
        val anchors = ArrayList<Triple<Int, String, Int>>()
        try {
            for (hf in listOf(cache("hidden_live_" + Prefs.playlist + ".json"), NewGroups.file()))
            if (hf.isFile && (Prefs.playlist.isNotEmpty() || hf == NewGroups.file())) JsonReader(InputStreamReader(hf.inputStream(), Charsets.UTF_8)).use { j ->
                // streamed like the main lists (a big file read without building it all in memory)
                j.beginObject()
                while (j.hasNext()) when (j.nextName()) {
                    "cats" -> { j.beginArray(); while (j.hasNext()) {
                        var id = ""; var name = ""
                        j.beginObject(); while (j.hasNext()) when (j.nextName()) { "category_id" -> id = str(j); "category_name" -> name = str(j); else -> j.skipValue() }; j.endObject()
                        if (id.isNotEmpty() && id !in map) { val g = Group(id, name.trim()); map[id] = g; order.add(g); dh.add(id) }
                    }; j.endArray() }
                    "streams" -> { j.beginArray(); while (j.hasNext()) {
                        var id = 0; var name = ""; var logo = ""; var epg = ""; var cat = ""; var screen = ""
                        j.beginObject(); while (j.hasNext()) when (j.nextName()) {
                            "stream_id" -> id = str(j).toIntOrNull() ?: 0; "name" -> name = str(j); "stream_icon" -> logo = str(j)
                            "epg_channel_id" -> epg = str(j); "category_id" -> cat = str(j); "url" -> screen = str(j); else -> j.skipValue()
                        }; j.endObject()
                        if (id == 0 || ids.containsKey(id)) continue
                        val g = map[cat] ?: continue
                        // one of the repo's own listing screens in a playlist's group (COUPANG PPV LISTING, owner, 26 Dec 2026)
                        if (screen.isNotEmpty() && eastern()) screen = screen.replace("/stream/", "/stream/dubai_")
                        val ch = Channel(id, all.size + ++more, name.trim(), logo, epg, g.id, screen); ids[id] = ch; g.channels.add(ch)
                    }; j.endArray() }
                    // a channel shown in a second group too, at a set place (owner, 17 Nov 2026: FOX WEATHER 4th in USA)
                    "copies" -> { j.beginArray(); while (j.hasNext()) {
                        var id = 0; var cat = ""; var pos = 0; var before = 0
                        j.beginObject(); while (j.hasNext()) when (j.nextName()) {
                            "stream_id" -> id = str(j).toIntOrNull() ?: 0; "category_id" -> cat = str(j); "pos" -> pos = str(j).toIntOrNull() ?: 0
                            "before" -> before = str(j).toIntOrNull() ?: 0; else -> j.skipValue()
                        }; j.endObject()
                        if (id > 0 && cat.isNotEmpty()) copies.add(Triple(id, cat, pos))
                        if (id > 0 && cat.isNotEmpty() && before > 0) anchors.add(Triple(id, cat, before))
                    }; j.endArray() }
                    else -> j.skipValue()
                }
                j.endObject()
            }
        } catch (e: Exception) { }
        for (g in extras) { order.add(g); dh.add(g.id) }
        Arrange.defaultHidden = dh
        Arrange.nameOf = map.mapValues { it.value.name }
        for ((id, cat, pos) in copies) {
            val ch = ids[id] ?: continue; val g = map[cat] ?: continue
            if (g.channels.any { it.id == id }) continue
            g.channels.add((pos - 1).coerceIn(0, g.channels.size), ch)
        }
        val out = ArrayList<Group>()
        out.add(Group(FAV, "★ Favorites"))
        out.add(Group(ALL, "All channels", all))
        // the provider's groups as they came (for the arranging screen), then the viewer's own order / hidden ones
        rawGroups = order.filter { it.channels.isNotEmpty() }.map { Group(it.id, it.name, ArrayList(it.channels)) }
        out.addAll(Arrange.apply(order.filter { it.channels.isNotEmpty() }))
        // each copy right before its look-alike (owner, 17 Dec 2026: "The Weather Channel not under each other"):
        // done after the viewer's own order, so a moved channel or an older cached list cannot split them
        if (anchors.isNotEmpty()) for (g in out) for ((id, cat, before) in anchors) {
            if (g.id != cat) continue
            // a group whose channels the viewer arranged himself keeps exactly his order (owner, 22 Dec 2026: TV: FOX
            // WEATHER jumped back above US: FOX WEATHER after he had put it 4th)
            if (Arrange.ownChanOrder(cat)) continue
            val i = g.channels.indexOfFirst { it.id == id }; if (i < 0) continue
            val c = g.channels.removeAt(i)
            val b = g.channels.indexOfFirst { it.id == before }
            g.channels.add(if (b >= 0) b else i.coerceAtMost(g.channels.size), c)
        }
        // the dashboard screens open from "Sports today" on the home screen (not a group in the list);
        // Ain FM is the first channel of All channels
        val d = dashboard()
        out[0].channels.addAll(favSorted(liked(all, d)))
        d?.channels?.forEach { ids[it.id] = it }
        d?.channels?.firstOrNull { it.name.contains("Ain FM", true) }?.let { all.add(0, it) }
        out.add(2, Group(SEARCH, "🔍  Search channels & guide"))
        dash = d
        groups = out; byId = ids; baseCache = null; eventNames = evn
    }

    private fun str(j: JsonReader): String = when (j.peek()) {
        JsonToken.NULL -> { j.nextNull(); "" }
        JsonToken.BOOLEAN -> j.nextBoolean().toString()
        JsonToken.BEGIN_ARRAY, JsonToken.BEGIN_OBJECT -> { j.skipValue(); "" }
        else -> j.nextString()
    }

    /** a channel's name without quality / format marks: "beIN Sports 1 HD" and "beIN SPORTS 1 4K" are the same channel */
    @Volatile private var baseCache: Map<String, List<Channel>>? = null

    /** the same channel in all its qualities, from the whole list (built once per list load, in the background) */
    fun qualities(c: Channel): List<Channel> {
        val m = baseCache ?: (built.firstOrNull { it.id == ALL }?.channels ?: emptyList()).groupBy { baseName(it.name) }.also { baseCache = it }
        return m[baseName(c.name)] ?: listOf(c)
    }

    private val rPrefix = Regex("^\\|?[A-Z]{2,3}\\s*[:|]\\s*"); private val rLead = Regex("^[^A-Z0-9\\u0600-\\u06FF]+")
    private val rEn = Regex("\\bENGLISH\\b|\\bENG\\b"); private val rFr = Regex("\\bFRENCH\\b|\\bFRANCE\\b")
    private val rQ = Regex("\\b(UHD|FHD|HD|SD|LQ|4K|8K|HEVC|H265|RAW|3840P|2160P|1080P|720P|60FPS|50FPS|HDR|BACKUP|BK)\\b")
    private val rXtra = Regex("\\bXTRA\\s*(\\d)"); private val rZero = Regex("\\b0(\\d)\\b"); private val rRest = Regex("[^A-Z0-9\\u0600-\\u06FF]")

    fun baseName(n: String): String {
        var t = java.text.Normalizer.normalize(n, java.text.Normalizer.Form.NFKC).uppercase()
        t = t.replace(rPrefix, "").replace(rLead, "")
        t = t.replace(".QA", " ").replace(rEn, "EN").replace(rFr, "FR")
        t = t.replace(rQ, " ")
        t = t.replace("SPORTS", "SPORT").replace(rXtra, "$1 XTRA").replace(rZero, "$1")
        return t.replace(rRest, "")
    }

    fun toggleFavorite(c: Channel): Boolean {
        val f = Prefs.favorites.toMutableSet()
        val on = f.add(c.id.toString()) || run { f.remove(c.id.toString()); false }
        Prefs.favorites = f
        if (!on && Prefs.favOrder.isNotEmpty()) Prefs.favOrder = Prefs.favOrder - c.id.toString()
        groups.firstOrNull { it.id == FAV }?.let { g ->
            if (on) g.channels.add(c) else g.channels.removeAll { it.id == c.id }
        }
        return on
    }

    /** the favorites in the viewer's own order; one he never moved comes after them, in the list's order */
    fun favSorted(l: List<Channel>): List<Channel> {
        val o = Prefs.favOrder; if (o.isEmpty()) return l
        val at = HashMap<String, Int>(); o.forEachIndexed { i, id -> at[id] = i }
        return l.sortedBy { at[it.id.toString()] ?: Int.MAX_VALUE }        // a stable sort: the others keep their order
    }
    /** the order he gave them now; the favorites of his other playlists keep their places among them */
    fun favOrder(now: List<Channel>) {
        val mine = now.map { it.id.toString() }; val set = mine.toHashSet(); val next = mine.iterator()
        val had = Prefs.favOrder; val known = had.toHashSet(); val fav = Prefs.favorites
        val out = ArrayList<String>()
        for (id in had + fav.filter { it !in known }) { if (id in set) { if (next.hasNext()) out.add(next.next()) } else if (id in fav) out.add(id) }
        while (next.hasNext()) out.add(next.next())
        Prefs.favOrder = out
        groups.firstOrNull { it.id == FAV }?.let { g -> if (g.channels.size == now.size) { g.channels.clear(); g.channels.addAll(now) } }
    }

    // ---- guide: the repo's per-channel files (xtream-data branch), one small file per channel ----
    // kept per playlist: after a change of playlist the guides of the one before were looked up for the new
    // channels, and every channel said "No guide" (Argon, 9 Nov 2026)
    private val maps = ConcurrentHashMap<String, Map<String, String>>()
    private val epg = ConcurrentHashMap<String, Pair<Long, List<Program>>>()

    /** Update EPG (owner, 1 Dec 2026: "don't clear everything"): the channel lists of the guide are read again for
     *  the given channels, and each guide is read again; what was kept stays until a new one has come in */
    /** logos that are not the channel's own (owner, 1 Dec 2026: Argon's "SHOOF COMEDY" logo on every channel of the
     *  group, round placeholders): one picture used for three or more different channels (their names without numbers
     *  differ), and every logo of a group where most channels carry such a picture. These get the name tile instead. */
    @Volatile var genericLogos: Set<String> = emptySet()
    fun findGeneric(gs: List<Group>): Set<String> {
        val base = { n: String -> LogoBadge.short(n).lowercase().replace(Regex("[0-9]+"), "").replace(Regex("\\s+"), " ").trim() }
        val names = HashMap<String, HashSet<String>>()
        for (g in gs) for (c in g.channels) if (c.logo.isNotBlank()) names.getOrPut(c.logo) { HashSet() }.add(base(c.name))
        val out = names.filter { it.value.size >= 3 }.keys.toHashSet()
        for (g in gs) {
            val withLogo = g.channels.filter { it.logo.isNotBlank() }
            if (withLogo.size >= 4 && withLogo.count { it.logo in out } * 2 >= withLogo.size) withLogo.forEach { out.add(it.logo) }
        }
        return out
    }

    fun refreshMaps(cs: List<Channel>) {
        val pl = Prefs.playlist; if (pl.isEmpty()) return
        for (b in cs.map { it.id % 256 }.distinct()) try {
            get("$DATA" + "map/$pl/$b.json").use { r ->
                if (r.isSuccessful) { val o = JSONObject(r.body!!.string()); maps["$pl/$b"] = o.keys().asSequence().associateWith { o.getString(it) } }
            }
        } catch (e: Exception) { }
    }
    fun refreshGuide(c: Channel): Boolean {
        val list = try { fromRepo(c) } catch (e: Exception) { null } ?: return false
        if (list.isEmpty()) return false
        epg[Prefs.playlist + "/" + Prefs.server.hashCode() + "/" + c.id] = System.currentTimeMillis() to list
        return true
    }

    /** the guide already on the device for this channel (nothing is asked from the network), for the search */
    fun guideHeld(c: Channel): List<Program> = epg[Prefs.playlist + "/" + Prefs.server.hashCode() + "/" + c.id]?.second ?: emptyList()

    fun guide(c: Channel): List<Program> {
        val now = System.currentTimeMillis()
        val k = Prefs.playlist + "/" + Prefs.server.hashCode() + "/" + c.id
        // a guide that came back empty (or failed) is asked for again after 2 minutes, not half an hour
        epg[k]?.let { if (now - it.first < (if (it.second.isEmpty()) 2 else 30) * 60_000) return it.second }
        var list = try { fromRepo(c) ?: fromServer(c) } catch (e: Exception) { emptyList() }
        // a channel the repo has no guide for (the provider's new groups, owner 26 Nov 2026): the guide of the same
        // channel elsewhere in the list ("USA: FOX ONE" = "FOX ONE ᴴᴰ"), else the provider's own guide, asked directly
        if (list.isEmpty()) list = try {
            qualities(c).filter { it.id != c.id && it.id > 0 && !it.group.startsWith("pv") }.take(3)
                .firstNotNullOfOrNull { t -> fromRepo(t)?.takeIf { it.isNotEmpty() } } ?: emptyList()
        } catch (e: Exception) { emptyList() }
        if (list.isEmpty() && c.id > 0 && (c.group.startsWith("pv") || c.group.startsWith("px"))) list = try {
            NewGroups.origin()?.let { o ->
                get("$o/player_api.php?username=${enc(Prefs.user)}&password=${enc(Prefs.pass)}&action=get_simple_data_table&stream_id=${c.id}")
                    .use { r -> parse(r.body!!.byteStream()) }
            } ?: emptyList()
        } catch (e: Exception) { emptyList() }
        list = own247(c, list)
        epg[k] = now to list
        return list
    }

    /** a round-the-clock channel whose provider guide carries another channel's name (owner, 23 Dec 2026: "AR: ضيعة
     *  ضايعة 2" showed "العتاولة 2", "AR: عيلة سبع نجوم" showed "معاوية", each block described only "24/7"): when every
     *  block is such a placeholder under one name that is not this channel's, the blocks keep their times and take
     *  this channel's own name; a real guide (any block with another description) is left alone */
    private fun own247(c: Channel, list: List<Program>): List<Program> {
        if (list.isEmpty()) return list
        val tag = Regex("^\\s*(program\\s*)?24\\s*/\\s*7\\s*$", RegexOption.IGNORE_CASE)
        if (!list.all { tag.matches(it.desc) }) return list
        val names = list.map { it.title.trim() }.toSet()
        if (names.size != 1 || baseName(names.first()) == baseName(c.name)) return list
        val own = c.name.replace(rPrefix, "").trim().ifEmpty { return list }
        return list.map { Program(it.start, it.stop, own, it.desc) }
    }

    private fun fromRepo(c: Channel): List<Program>? {
        val pl = Prefs.playlist
        if (pl.isEmpty()) return null
        val bucket = c.id % 256
        val m = maps["$pl/$bucket"] ?: get("$DATA" + "map/$pl/$bucket.json").use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            val o = JSONObject(r.body!!.string())
            o.keys().asSequence().associateWith { o.getString(it) }
        }.also { maps["$pl/$bucket"] = it }
        val file = m[c.id.toString()] ?: return emptyList()
        return get("$DATA" + "epg/$file.json").use { r -> parse(r.body!!.byteStream()) }
    }

    private fun fromServer(c: Channel): List<Program> =
        get(url("get_simple_data_table", "&stream_id=${c.id}")).use { r -> parse(r.body!!.byteStream()) }

    private fun parse(ins: InputStream, back: Long = 6 * 3600L): List<Program> {
        val out = ArrayList<Program>()
        val t = System.currentTimeMillis() / 1000
        JsonReader(InputStreamReader(ins, Charsets.UTF_8)).use { j ->
            j.beginObject()
            while (j.hasNext()) {
                if (j.nextName() != "epg_listings" || j.peek() != JsonToken.BEGIN_ARRAY) { j.skipValue(); continue }
                j.beginArray()
                while (j.hasNext()) {
                    var s = 0L; var e = 0L; var title = ""; var desc = ""
                    j.beginObject()
                    while (j.hasNext()) when (j.nextName()) {
                        "start_timestamp" -> s = str(j).toLongOrNull() ?: 0
                        "stop_timestamp" -> e = str(j).toLongOrNull() ?: 0
                        "title" -> title = b64(str(j))
                        "description" -> desc = b64(str(j))
                        else -> j.skipValue()
                    }
                    j.endObject()
                    if (e > t - back && s > 0) out.add(Program(s, e, title, desc))
                }
                j.endArray()
            }
            j.endObject()
        }
        out.sortBy { it.start }
        return out
    }

    private fun b64(s: String): String = try {
        String(Base64.decode(s, Base64.DEFAULT), Charsets.UTF_8).trim()
    } catch (e: Exception) { s }
}

/** the last channels watched, newest first (LEFT in full screen) */
object History {
    fun ids(): List<Int> = (App.prefs.getString("history", "") ?: "").split(',').mapNotNull { it.toIntOrNull() }
    fun add(id: Int) {
        val l = (listOf(id) + ids().filter { it != id }).take(8)
        App.prefs.edit().putString("history", l.joinToString(",")).apply()
    }
}

/** channels that play only with their HLS (.m3u8) link: found once, then used straight away */
object Hls {
    private fun ids(): MutableSet<String> = (App.prefs.getStringSet("hls_ids", emptySet()) ?: emptySet()).toMutableSet()
    fun has(id: Int) = id.toString() in ids()
    fun add(id: Int) { val s = ids(); if (s.add(id.toString())) App.prefs.edit().putStringSet("hls_ids", s).apply() }
    fun remove(id: Int) { val s = ids(); if (s.remove(id.toString())) App.prefs.edit().putStringSet("hls_ids", s).apply() }
}
