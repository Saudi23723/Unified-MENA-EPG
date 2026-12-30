package com.saudi1.tv

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The devices of one customer (the same group on the admin site) share favorites and continue watching, item by item
 *  (owner, 16 Dec 2026: "exact"). Each item (one favorite, one title in Continue watching, one position, one
 *  "watched") carries the time it was changed on its device; the newest change of each item wins everywhere, a removal
 *  included. Two devices changing different items at the same time both keep their change: nothing is overwritten
 *  as a whole any more. Only those items travel, nothing else of the device. */
object Sync {
    // (30 Dec 2026) each person's things travel under his name, "u<id>.favorites" (People.kt), and "profiles" says who there is
    fun shared(k0: String): Boolean { val k = People.bare(k0); return k0 == "profiles" || k == "favorites" || k.startsWith("vfav_") || k.startsWith("resume_") || k.startsWith("pos_") ||
        k.startsWith("done_") || k0.startsWith("skip_") }
    private fun isResume(k: String) = People.bare(k).startsWith("resume_")
    private fun isList(k: String) = k == "profiles" || isResume(k) || People.bare(k).startsWith("vfav_")
    private fun isSet(k: String) = People.bare(k) == "favorites"
    /** what the viewer put there by hand: it goes first, and soon */
    private fun first(vk: String) = vk.startsWith("profiles") || People.bare(vk).let { it.startsWith("vfav_") || it.startsWith("favorites") }
    private fun baseOf(vk: String) = vk.substringBefore('#')

    /** what is known of each item: "time|fingerprint|1 when not sent yet" (an empty fingerprint = removed) */
    private val meta by lazy { App.app.getSharedPreferences("sync_meta", Context.MODE_PRIVATE) }
    private class M(val t: Long, val h: String, val dirty: Boolean)
    private fun read(vk: String): M? = meta.getString(vk, null)?.split('|')?.let { if (it.size < 3) null else M(it[0].toLongOrNull() ?: 0, it[1], it[2] == "1") }
    private fun fp(s: String) = java.security.MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    private fun typed(v: Any?): String? = when (v) {
        is String -> JSONObject().put("t", "s").put("v", v)
        is Int -> JSONObject().put("t", "i").put("v", v)
        is Long -> JSONObject().put("t", "l").put("v", v)
        is Boolean -> JSONObject().put("t", "b").put("v", v)
        is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
        else -> null
    }?.toString()

    /** the items of one setting: a list or a set gives one item for each of its entries */
    private fun items(k: String, v: Any?): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        if (v == null) return out
        if (isSet(k)) { (v as? Set<*>)?.forEach { out["$k#$it"] = "1" }; return out }
        if (isList(k)) {
            val a = try { JSONArray(v as? String ?: "[]") } catch (e: Exception) { return out }
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val id = if (isResume(k)) o.optString("k") else o.opt("id")?.toString().orEmpty()
                if (id.isNotEmpty() && !out.containsKey("$k#$id")) out["$k#$id"] = o.toString()
            }
            return out
        }
        typed(v)?.let { out[k] = it }
        return out
    }
    private fun metaKeys(k: String): List<String> = if (isList(k) || isSet(k)) meta.all.keys.filter { it.startsWith("$k#") } else listOfNotNull(k.takeIf { meta.contains(it) })

    /** a setting changed on this device: what changed in it gets this moment as its time */
    fun stamp(k: String, now: Long = System.currentTimeMillis(), value: Any? = App.raw.all[k]) = synchronized(this) {
        val cur = items(k, value); val e = meta.edit(); var any = false
        for ((vk, v) in cur) { val m = read(vk); val h = fp(v); if (m == null || m.h != h) { e.putString(vk, "$now|$h|1"); any = true } }
        for (vk in metaKeys(k)) if (vk !in cur) { val m = read(vk); if (m != null && m.h.isNotEmpty()) { e.putString(vk, "$now||1"); any = true } }
        if (any) { e.apply(); soon(if (first(k)) 2_000 else 15_000) }
    }

    /** everything checked again (a change the watcher missed); the very first time all counts as old (time 1) */
    private fun rescan() = synchronized(this) {
        val first = !meta.contains("~init")
        val all = App.raw.all
        for (k in all.keys) if (shared(k)) stamp(k, if (first) 1 else System.currentTimeMillis(), all[k])
        // settings gone as a whole
        val bases = meta.all.keys.filter { !it.startsWith("~") }.map { baseOf(it) }.toSet()
        for (b in bases) if (!all.containsKey(b)) stamp(b, value = null)
        if (first) meta.edit().putBoolean("~init", true).apply()
    }

    /** once a day (and once after this update) every favorite is sent again with the time it really changed, and all the
     *  customer's items are asked for: one that was lost on the way comes back by itself; nothing newer is touched */
    private fun again() = synchronized(this) {
        val now = System.currentTimeMillis()
        if (now - meta.getLong("~full", 0) in 0 until 24 * 3600_000L) return@synchronized
        val e = meta.edit()
        for ((k, v) in meta.all) if (first(k) && v is String && v.endsWith("|0")) e.putString(k, v.dropLast(1) + "1")
        e.putLong("~cursor", 0).putLong("~full", now).commit()
    }

    /** the remote changes put on this device; meta first, so the watcher does not take them as new */
    private fun take(rows: JSONArray): Boolean = synchronized(this) {
        val got = HashMap<String, MutableMap<String, String?>>()
        val me = meta.edit()
        for (i in 0 until rows.length()) {
            val r = rows.optJSONObject(i) ?: continue
            val vk = r.optString("k"); if (vk.isEmpty() || !shared(baseOf(vk))) continue
            val t = r.optLong("t"); val v = if (r.isNull("v")) null else r.optString("v")
            // a broken item would drop out of the list here and then count as removed on every device
            if (v != null && isList(baseOf(vk)) && try { JSONObject(v); false } catch (e: Exception) { true }) continue
            val m = read(vk)
            if (m != null && t <= m.t) continue
            if (m == null && v == null) { me.putString(vk, "$t||0"); continue }
            me.putString(vk, "$t|${v?.let { fp(it) } ?: ""}|0")
            got.getOrPut(baseOf(vk)) { HashMap() }[vk] = v
        }
        me.commit()
        if (got.isEmpty()) return false
        val pe = App.raw.edit()
        for ((b, ch) in got) {
            if (!isList(b) && !isSet(b)) {
                val v = ch[b]
                if (v == null) pe.remove(b) else try {
                    val x = JSONObject(v)
                    when (x.optString("t")) {
                        "s" -> pe.putString(b, x.optString("v")); "i" -> pe.putInt(b, x.optInt("v")); "l" -> pe.putLong(b, x.optLong("v"))
                        "b" -> pe.putBoolean(b, x.optBoolean("v")); "f" -> pe.putFloat(b, x.optDouble("v").toFloat())
                    }
                } catch (e: Exception) { }
                continue
            }
            val cur = items(b, App.raw.all[b])
            for ((vk, v) in ch) if (v == null) cur.remove(vk) else cur[vk] = v
            // newest first (the order of each list), the same time keeps the order it had
            val order = cur.keys.toList()
            val sorted = order.sortedWith(compareByDescending<String> { read(it)?.t ?: 0 }.thenBy { order.indexOf(it) })
            if (isSet(b)) pe.putStringSet(b, sorted.map { it.substringAfter('#') }.toHashSet())
            else pe.putString(b, JSONArray(sorted.mapNotNull { try { JSONObject(cur[it]!!) } catch (e: Exception) { null } }).toString())
        }
        pe.commit()
        // the favorites of the one who is watching, changed on another device: Live TV shows them at once
        if (People.key("favorites") in got.keys) android.os.Handler(android.os.Looper.getMainLooper()).post { Api.refav() }
        true
    }

    /** a screen showing Continue watching / favorites hears when other devices changed them */
    @Volatile var onPulled: (() -> Unit)? = null

    private val ex = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var pending = false
    private var lastRun = 0L
    fun soon(delay: Long = 0) {
        if (delay <= 0) { ex.execute { run() }; return }
        if (pending) return
        pending = true
        ex.schedule({ pending = false; run() }, delay, TimeUnit.MILLISECONDS)
    }

    /** how the last exchange went, for Settings › App › Sync (owner, 23 Dec 2026: favorites did not travel and nothing
     *  showed why) */
    @Volatile var status: String = "not run yet"
    @Volatile var ok = true
    @Volatile var onNote: (() -> Unit)? = null
    private var tries = 0
    /** a device alone (no group on the admin site) has nothing to share: said in Settings only, not asked again */
    val alone get() = status.contains("no customer group")
    private fun note(s: String) {
        ok = s.startsWith("OK"); if (ok) tries = 0
        else if ((s.startsWith("failed") || s.startsWith("server answered 5")) && tries++ < 5) soon(20_000)
        try { return say(s) } finally { onNote?.invoke() }
    }
    private fun say(s: String) { status = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ENGLISH).format(java.util.Date()) + "  ·  " + s }

    /** send what changed here, take what changed elsewhere (background thread only) */
    private fun run() {
        if (!Prefs.ready) { note("no login yet"); return }
        if (Device.code.isBlank()) { note("no device code"); return }
        if (System.currentTimeMillis() - lastRun < 3000) { soon(3000); return }   // later, not never
        lastRun = System.currentTimeMillis()
        try {
            rescan(); again()
            val out = synchronized(this) {
                val cache = HashMap<String, Map<String, String>>()
                meta.all.entries.filter { (k, v) -> !k.startsWith("~") && v is String && v.endsWith("|1") }.map { (vk, raw) ->
                    val m = read(vk)!!
                    val v = if (m.h.isEmpty()) null else cache.getOrPut(baseOf(vk)) { items(baseOf(vk), App.raw.all[baseOf(vk)]) }[vk]
                    Triple(vk, raw as String, JSONObject().put("k", vk).put("t", m.t).put("v", v ?: JSONObject.NULL))
                }.sortedBy { if (first(it.first)) 0 else 1 }   // favorites go first
            }
            var since = meta.getLong("~cursor", 0)
            var changed = false
            val chunks = if (out.isEmpty()) listOf(emptyList()) else out.chunked(40)
            for (part in chunks) {
                val body = JSONObject().put("code", Device.code).put("since", if (since > 0) since - 120_000 else 0)
                    .put("items", JSONArray(part.map { it.third })).toString()
                val res = App.http.newCall(Request.Builder().url(Device.site + "/api/sync2").post(body.toRequestBody("application/json".toMediaType())).build())
                    .execute().use { r ->
                        if (!r.isSuccessful) { note(if (r.code == 404) "this device has no customer group on the admin site" else "server answered ${r.code}"); return }
                        JSONObject(r.body!!.string()) }
                synchronized(this) {
                    // sent: no longer waiting, unless it changed again meanwhile
                    val e = meta.edit()
                    for ((vk, raw, _) in part) if (meta.getString(vk, null) == raw) e.putString(vk, raw.dropLast(1) + "0")
                    e.commit()
                }
                if (take(res.optJSONArray("rows") ?: JSONArray())) changed = true
                since = res.optLong("now", since)
            }
            meta.edit().putLong("~cursor", since).apply()
            note("OK  ·  sent ${out.size}" + if (changed) "  ·  received changes" else "")
            if (changed) onPulled?.invoke()
        } catch (e: Exception) { note("failed: " + (e.message ?: e.javaClass.simpleName).take(80)) }
    }
}
