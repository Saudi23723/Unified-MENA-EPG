package com.saudi1.tv

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Who is watching (owner, 30 Dec 2026; the same as on the Samsung since 1.18): each person has his own favorites, Continue
 *  watching and last channels. Children see only what is for children, and leave their page with the PIN. Nothing of it shows
 *  until a second person is added in Settings. The people and their things travel to the customer's other devices (Sync). */
class Person(val id: String, val n: String, val c: Int, val kid: Boolean, val t: Long) {
    val name get() = n.ifEmpty { if (id == "0") "Family" else "Profile" }
    fun json(): JSONObject = JSONObject().put("id", id).put("n", n).put("c", c).put("kid", if (kid) 1 else 0).put("t", t)
    fun with(n: String = this.n, c: Int = this.c) = Person(id, n, c, kid, t)
}

object People {
    /** what belongs to one person; everything else is the device's. The first person's things keep the names they always
     *  had, the others' stand under "u<id>." (as on the Samsung) */
    private val OWN = Regex("^(favorites$|favs_order$|vfav_|resume$|resume_|pos_|done_|last_channel$|last_group$|history$|vod_cat_)")
    private val UID = Regex("^u[0-9a-z]+\\.")
    const val MAX = 6
    /** each one's two colours (light, dark), as on the Samsung */
    val COL = arrayOf(intArrayOf(0xFF6EE7B7.toInt(), 0xFF10B981.toInt()), intArrayOf(0xFF93C5FD.toInt(), 0xFF3B82F6.toInt()), intArrayOf(0xFFC4B5FD.toInt(), 0xFF8B5CF6.toInt()),
        intArrayOf(0xFFFDBA74.toInt(), 0xFFF97316.toInt()), intArrayOf(0xFFFDA4AF.toInt(), 0xFFF43F5E.toInt()), intArrayOf(0xFFFDE68A.toInt(), 0xFFEAB308.toInt()))

    /** who is watching: "" = the first one */
    @Volatile var me = ""
        private set
    fun own(k: String) = OWN.containsMatchIn(k)
    fun named(k: String) = UID.containsMatchIn(k)
    fun bare(k: String) = k.replace(UID, "")
    fun key(k: String) = if (me.isNotEmpty() && own(k)) "u$me.$k" else k

    fun start() {
        val id = App.raw.getString("profile", "") ?: ""
        me = if (id.isNotEmpty() && id != "0" && all().any { it.id == id }) id else ""
    }

    @Volatile private var txt: String? = null
    @Volatile private var list: List<Person> = emptyList()
    /** everybody; the first one is always there ("0") */
    fun all(): List<Person> {
        val t = App.raw.getString("profiles", "") ?: ""
        if (t != txt) { list = read(t); txt = t }
        return list
    }
    private fun read(t: String): List<Person> {
        var first = Person("0", "", 0, false, 0); val more = ArrayList<Person>()
        try {
            val a = JSONArray(t.ifEmpty { "[]" })
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue; val id = o.opt("id")?.toString() ?: continue
                val p = Person(id, o.optString("n"), o.optInt("c"), o.optInt("kid") == 1 || o.optBoolean("kid"), o.optLong("t"))
                if (id == "0") first = Person("0", p.n, p.c, false, 0) else if (Regex("[0-9a-z]+").matches(id)) more.add(p)
            }
        } catch (e: Exception) { }
        return (listOf(first) + more.sortedBy { it.t }).take(MAX)
    }
    fun save(l: List<Person>) {
        App.raw.edit().putString("profiles", JSONArray(l.filter { it.id != "0" || it.n.isNotEmpty() || it.c != 0 }.map { it.json() }).toString()).apply()
        Sync.soon(2000)
    }

    val now: Person get() { val id = me.ifEmpty { "0" }; val l = all(); return l.firstOrNull { it.id == id } ?: l[0] }
    val kid: Boolean get() = me.isNotEmpty() && now.kid
    val many: Boolean get() = all().size > 1
    /** another device took away the one who is watching here: at the next Home it is the first one */
    val gone: Boolean get() = me.isNotEmpty() && all().none { it.id == me }
    /** Settings > Profiles: asked each time the app opens */
    var ask: Boolean
        get() = App.raw.getBoolean("ask_who", true)
        set(v) = App.raw.edit().putBoolean("ask_who", v).apply()

    fun use(p: Person) {
        val id = if (p.id == "0") "" else p.id
        if (id == me) return
        me = id; App.raw.edit().putString("profile", id.ifEmpty { "0" }).apply()
        Parental.unlocked = false
        Api.refav()
    }
    /** a new one; null = there is no room */
    fun add(name: String, kid: Boolean): Person? {
        val l = all(); if (l.size >= MAX) return null
        val used = l.map { it.c }.toSet()
        val p = Person(java.lang.Long.toString(System.currentTimeMillis(), 36).takeLast(6), name.trim().take(16), (0..5).firstOrNull { it !in used } ?: 5, kid, System.currentTimeMillis())
        save(l + p); return p
    }
    fun change(p: Person) = save(all().map { if (it.id == p.id) p else it })
    /** gone with everything of his */
    fun remove(p: Person) {
        if (p.id == "0") return
        if (me == p.id) use(all()[0])
        val e = App.raw.edit(); for (k in App.raw.all.keys) if (k.startsWith("u${p.id}.")) e.remove(k)
        e.apply(); save(all().filter { it.id != p.id })
    }

    // ---------------- children ----------------
    private fun pk(kind: String) = "kids_" + Resume.pl() + "_" + kind
    private fun picks(kind: String): JSONObject = try { JSONObject(App.raw.getString(pk(kind), "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
    /** a group children may see: by its name, until a grown-up says otherwise. kind: "l" live, "m" movies, "s" series */
    fun ok(id: String, name: String, kind: String): Boolean {
        if (Parental.isAdult(name)) return false
        val p = picks(kind); return if (p.has(id)) p.optInt(id) == 1 else Kids.group(name)
    }
    fun allow(id: String, kind: String, on: Boolean) { App.raw.edit().putString(pk(kind), picks(kind).put(id, if (on) 1 else 0).toString()).apply() }
    fun vod(l: List<VodCat>, series: Boolean): List<VodCat> = if (!kid) l else l.filter { ok(it.id, it.name, if (series) "s" else "m") }

    // the channel lists of a child: his favorites, every channel for children of the playlist in one group, then the groups he may see
    private var of: List<Group>? = null; private var by = ""
    private var view: List<Group> = emptyList(); private var ids: Map<Int, Channel> = emptyMap()
    @Synchronized private fun make(l: List<Group>) {
        val k = me + "|" + Resume.pl() + "|" + (App.raw.getString(pk("l"), "") ?: "") + "|" + Ar.on
        if (l === of && k == by) return
        val mine = l.filter { it.id != Api.FAV && it.id != Api.ALL && it.id != Api.SEARCH && it.id != Api.DASH }
        val kids = Group("kids", "🧸 | " + if (Ar.on) "أطفال" else "KIDS"); val seen = HashSet<Int>()
        for (g in mine) {
            if (Parental.isAdult(g.name) || Kids.event(g.name)) continue
            for (c in g.channels) if (c.id > 0 && c.id !in seen && Kids.channel(c.name)) { seen.add(c.id); kids.channels.add(c) }
        }
        val out = listOf(kids) + mine.filter { ok(it.id, it.name, "l") }
        val all = LinkedHashMap<Int, Channel>(); for (g in out) for (c in g.channels) if (!all.containsKey(c.id)) all[c.id] = c
        val fav = Prefs.favorites
        view = listOf(Group(Api.FAV, "★ Favorites", Api.favSorted(all.values.filter { it.id.toString() in fav }).toMutableList()), Group(Api.ALL, "All channels", all.values.toMutableList())) +
            l.filter { it.id == Api.SEARCH } + out
        ids = all; of = l; by = k
    }
    fun groups(l: List<Group>): List<Group> { if (!kid || l.isEmpty()) return l; make(l); return view }
    fun channels(l: List<Group>, m: Map<Int, Channel>): Map<Int, Channel> { if (!kid || l.isEmpty()) return m; make(l); return ids }
    /** the favorites are another person's now, or came from another device */
    @Synchronized fun again() { of = null }

    /** the titles a child can find: those of his groups */
    fun titles(series: Boolean): List<VodItem> {
        val seen = HashSet<Int>(); val out = ArrayList<VodItem>()
        for (c in vod(try { Arrange.vod(series, Vod.cats(series)) } catch (e: Exception) { emptyList() }, series))
            for (x in Vod.cached(series, c.id)?.second ?: try { Vod.list(series, c.id) } catch (e: Exception) { emptyList() }) if (seen.add(x.id)) out.add(x)
        return out
    }
}

/** The app's store as the one who is watching sees it: his own things under their plain names, nobody else's. Every screen goes on
 *  reading and writing "favorites" or "resume_strong" as before. What looks after everybody's things (the exchange between the
 *  devices, the backup) takes the store itself (App.raw). */
class OwnPrefs(private val raw: SharedPreferences) : SharedPreferences {
    override fun getAll(): MutableMap<String, *> {
        val me = People.me; val pre = "u$me."; val out = HashMap<String, Any?>()
        for ((k, v) in raw.all) {
            if (People.named(k)) { if (me.isNotEmpty() && k.startsWith(pre)) out[k.substring(pre.length)] = v }
            else if (me.isEmpty() || !People.own(k)) out[k] = v
        }
        return out
    }
    override fun getString(k: String?, d: String?): String? = raw.getString(k?.let { People.key(it) }, d)
    override fun getStringSet(k: String?, d: MutableSet<String>?): MutableSet<String>? = raw.getStringSet(k?.let { People.key(it) }, d)
    override fun getInt(k: String?, d: Int) = raw.getInt(k?.let { People.key(it) }, d)
    override fun getLong(k: String?, d: Long) = raw.getLong(k?.let { People.key(it) }, d)
    override fun getFloat(k: String?, d: Float) = raw.getFloat(k?.let { People.key(it) }, d)
    override fun getBoolean(k: String?, d: Boolean) = raw.getBoolean(k?.let { People.key(it) }, d)
    override fun contains(k: String?) = raw.contains(k?.let { People.key(it) })
    override fun edit(): SharedPreferences.Editor = E(raw.edit())
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = raw.registerOnSharedPreferenceChangeListener(l)
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = raw.unregisterOnSharedPreferenceChangeListener(l)

    private class E(private val e: SharedPreferences.Editor) : SharedPreferences.Editor {
        private fun n(k: String?) = k?.let { People.key(it) }
        override fun putString(k: String?, v: String?): SharedPreferences.Editor { e.putString(n(k), v); return this }
        override fun putStringSet(k: String?, v: MutableSet<String>?): SharedPreferences.Editor { e.putStringSet(n(k), v); return this }
        override fun putInt(k: String?, v: Int): SharedPreferences.Editor { e.putInt(n(k), v); return this }
        override fun putLong(k: String?, v: Long): SharedPreferences.Editor { e.putLong(n(k), v); return this }
        override fun putFloat(k: String?, v: Float): SharedPreferences.Editor { e.putFloat(n(k), v); return this }
        override fun putBoolean(k: String?, v: Boolean): SharedPreferences.Editor { e.putBoolean(n(k), v); return this }
        override fun remove(k: String?): SharedPreferences.Editor { e.remove(n(k)); return this }
        override fun clear(): SharedPreferences.Editor { e.clear(); return this }
        override fun commit(): Boolean = e.commit()
        override fun apply() { e.apply() }
    }
}
