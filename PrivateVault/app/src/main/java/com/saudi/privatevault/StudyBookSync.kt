package com.saudi.privatevault

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The Study Book the same on the phone and in the vault on the laptop, as the logbook is: each
 * page travels on its own with the time it last changed, the newer copy wins, and a page deleted
 * here is deleted there. Its figures go up once each and come down when a page needs them.
 *
 * Losing one side loses nothing: wipe the laptop and the phone puts it all back at the next sync;
 * lose the phone and the laptop gives it all back.
 */
object StudyBookSync {
    private const val NAME = "studybook"
    private const val KEY = "study_book_pages"
    private val LOCK = Any()

    @Volatile var lastError: String? = null

    private fun stampsFile(ctx: Context) = File(ctx.filesDir, "studybook_stamps.json")
    /** page id → [time it last changed, its hash when sent, deleted?] */
    private fun stamps(ctx: Context): JSONObject = try { JSONObject(stampsFile(ctx).readText()) } catch (e: Exception) { JSONObject() }
    private fun figDir(ctx: Context) = File(ctx.filesDir, "studybook").apply { mkdirs() }

    /** A page's own name: the moment it was added. */
    fun idOf(p: JSONObject): String = p.optLong("at", 0L).takeIf { it > 0 }?.toString() ?: ("q" + p.optString("q").hashCode())

    private fun figuresOf(p: JSONObject): List<String> {
        val out = ArrayList<String>()
        p.optJSONArray("imgs")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotEmpty() && it != "null" }?.let(out::add) }
        p.optString("img").takeIf { it.isNotEmpty() && it != "null" && it !in out }?.let(out::add)
        out += PrepBank.handOf(p)
        return out.filter { !it.contains('/') && !it.contains("..") }
    }

    /** Sends what changed here and takes what is newer there; the number of pages taken, or -1. Off the main thread. */
    fun sync(ctx: Context): Int {
        if (!LaptopClient.isLinked(ctx)) { lastError = "not linked"; return -1 }
        val prefs = VaultLock.prefs(ctx)
        val pages = JSONObject()
        val t = JSONObject()
        val now = System.currentTimeMillis()
        val local = try { JSONArray(prefs.getString(KEY, "[]")) } catch (e: Exception) { JSONArray() }
        synchronized(LOCK) {
            val st = stamps(ctx)
            val seen = HashSet<String>()
            for (i in 0 until local.length()) {
                val p = local.optJSONObject(i) ?: continue
                val id = idOf(p); seen.add(id)
                val h = p.toString().hashCode()
                val old = st.optJSONArray(id)
                if (old == null || old.optInt(1) != h || old.optBoolean(2)) st.put(id, JSONArray().put(now).put(h).put(false))
                pages.put("p:$id", JSONArray().put(p)); t.put("p:$id", st.getJSONArray(id).optLong(0))
            }
            // Only a page taken out on purpose is deleted on the laptop. A page simply missing here
            // (a screen that kept an older copy of the book) is not: it is fetched back instead.
            val deleted = prefs.getStringSet("sb_deleted", emptySet())!!
            for (k in st.keys().asSequence().toList()) {
                val a = st.getJSONArray(k)
                if (k !in seen && !a.optBoolean(2)) {
                    if (k in deleted) st.put(k, JSONArray().put(now).put(0).put(true)) else { st.remove(k); continue }
                }
                if (st.getJSONArray(k).optBoolean(2)) { pages.put("p:$k", JSONArray()); t.put("p:$k", st.getJSONArray(k).optLong(0)) }
            }
            for (k in deleted) if (!st.has(k) && k !in seen) { st.put(k, JSONArray().put(now).put(0).put(true)); pages.put("p:$k", JSONArray()); t.put("p:$k", now) }
            stampsFile(ctx).writeText(st.toString())
        }
        val merged = LaptopClient.syncKv(ctx, NAME, JSONObject().put("v", 2).put("pages", pages).put("t", t).toString())
        if (merged == null) { lastError = "vault unreachable"; return -1 }
        lastError = null
        prefs.edit().remove("sb_deleted").apply()

        // Figures: each one sent once.
        val sent = prefs.getStringSet("sb_figs_sent", emptySet())!!.toMutableSet()
        for (i in 0 until local.length()) for (n in figuresOf(local.optJSONObject(i) ?: continue)) {
            if (n in sent) continue
            val f = File(figDir(ctx), n)
            if (!f.exists() || f.length() > 12_000_000) continue
            val body = JSONObject().put("v", 2)
                .put("pages", JSONObject().put("f", JSONArray().put(android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP))))
                .put("t", JSONObject().put("f", 1))
            if (LaptopClient.syncKv(ctx, "sbfig-$n", body.toString()) != null) sent.add(n)
        }
        prefs.edit().putStringSet("sb_figs_sent", sent).apply()

        // Take what is newer there, against the book as it is NOW, so an edit made meanwhile is kept.
        val rp = merged.optJSONObject("pages") ?: return 0
        val rt = merged.optJSONObject("t") ?: JSONObject()
        var taken = 0
        val needFigs = ArrayList<String>()
        synchronized(LOCK) {
            val cur = try { JSONArray(prefs.getString(KEY, "[]")) } catch (e: Exception) { JSONArray() }
            val byId = LinkedHashMap<String, JSONObject>()
            for (i in 0 until cur.length()) cur.optJSONObject(i)?.let { byId[idOf(it)] = it }
            val st = stamps(ctx)
            var changed = false
            for (k in rp.keys()) {
                if (!k.startsWith("p:")) continue
                val id = k.substring(2)
                val remoteT = rt.optLong(k, 0)
                val localT = st.optJSONArray(id)?.optLong(0) ?: -1L
                if (remoteT <= localT) continue
                val v = rp.optJSONArray(k) ?: continue
                if (v.length() == 0) {
                    if (byId.remove(id) != null) changed = true
                    st.put(id, JSONArray().put(remoteT).put(0).put(true))
                } else {
                    val p = v.optJSONObject(0) ?: continue
                    byId[id] = p; changed = true
                    st.put(id, JSONArray().put(remoteT).put(p.toString().hashCode()).put(false))
                    needFigs.addAll(figuresOf(p))
                }
                taken++
            }
            if (changed) {
                val out = JSONArray()
                for (p in byId.values) out.put(p)
                prefs.edit().putString(KEY, out.toString()).apply()
            }
            stampsFile(ctx).writeText(st.toString())
        }
        // The figures those pages need, brought down.
        for (n in needFigs.distinct()) {
            val f = File(figDir(ctx), n)
            if (f.exists()) continue
            val o = LaptopClient.syncKv(ctx, "sbfig-$n", null)?.optJSONObject("pages")?.optJSONArray("f") ?: continue
            try { f.writeBytes(android.util.Base64.decode(o.getString(0), android.util.Base64.DEFAULT)); sent.add(n) } catch (e: Exception) { }
        }
        prefs.edit().putStringSet("sb_figs_sent", sent).putLong("studybook_synced", System.currentTimeMillis()).apply()
        return taken
    }

    /** In the background, when linked; [done] gets the number of pages taken, on the main thread. */
    fun soon(ctx: Context, done: ((Int) -> Unit)? = null) {
        if (!LaptopClient.isLinked(ctx)) return
        val app = ctx.applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val n = try { sync(app) } catch (e: Exception) { -1 }
            if (done != null) main.post { done(n) }
        }.start()
    }
}
