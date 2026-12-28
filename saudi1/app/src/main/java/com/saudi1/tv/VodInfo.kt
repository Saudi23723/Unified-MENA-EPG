package com.saudi1.tv

import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONObject

/** The details of a movie or a series (plot, cast, picture), kept for 20 minutes: the big title at the top of
 *  Movies / Series and the details screen read the same copy (TiviMate-style preview, owner 1 Dec 2026). */
object VodInfo {
    // the whole answer (episodes included) for the few last opened; the short top-of-screen details for many more,
    // kept on the device too so they show at once next time (owner, 1 Dec 2026: "slow, the picture does not show")
    private val cache = android.util.LruCache<String, Pair<Long, JSONObject>>(12)
    /** a series' episodes, already read out of its details while the poster had the focus (owner, 1 Dec 2026: "it
     *  pauses before it puts the episodes"): the series page puts them in its first frame */
    private val epsCache = android.util.LruCache<Int, Map<String, List<Episode>>>(12)
    fun episodesPeek(id: Int): Map<String, List<Episode>>? = epsCache.get(id)
    fun episodes(id: Int, j: JSONObject): Map<String, List<Episode>> = epsCache.get(id) ?: Vod.episodes(j).also { epsCache.put(id, it) }
    class Hero(val line: String, val cast: String, val plot: String, val art: String, val rating: String)
    private val heroes = android.util.LruCache<String, Hero>(600)
    private fun heroFile(key: String) = java.io.File(App.app.cacheDir, "hero/$key.txt")

    /** the short details: memory, else the device (read on a background thread by the caller), else null */
    fun heroPeek(series: Boolean, id: Int): Hero? = heroes.get(k(series, id))
    fun heroDisk(series: Boolean, id: Int): Hero? = try {
        val f = heroFile(k(series, id))
        if (!f.isFile || System.currentTimeMillis() - f.lastModified() > 7 * 86400_000L) null
        else f.readText().split('\u0001').let { p -> if (p.size < 5) null else Hero(p[0], p[1], p[2], p[3], p[4]).also { heroes.put(k(series, id), it) } }
    } catch (e: Exception) { null }
    private fun keepHero(series: Boolean, id: Int, j: JSONObject, poster: String) {
        val h = Hero(line(j, series, ""), cast(j).toString(), plot(j), backdrop(j, poster), info(j).optString("rating"))
        heroes.put(k(series, id), h)
        try { heroFile(k(series, id)).apply { parentFile?.mkdirs() }.writeText(listOf(h.line, h.cast, h.plot, h.art, h.rating).joinToString("\u0001") { it.replace('\u0001', ' ') }) } catch (e: Exception) { }
    }
    /** the short details from the provider (and kept) */
    suspend fun hero(series: Boolean, id: Int, poster: String): Hero? {
        heroPeek(series, id)?.let { return it }
        withContext(Dispatchers.IO) { heroDisk(series, id) }?.let { return it }
        val j = get(series, id) ?: return null
        return withContext(Dispatchers.IO) { keepHero(series, id, j, poster); heroes.get(k(series, id)) }
    }
    private fun k(series: Boolean, id: Int) = (if (series) "s" else "m") + Resume.pl() + "_" + id

    fun peek(series: Boolean, id: Int): JSONObject? =
        cache.get(k(series, id))?.takeIf { System.currentTimeMillis() - it.first < 20 * 60_000L }?.second

    /** the whole details kept on the device too (owner, 2 Dec 2026: the series page waited 1-2 s for the provider):
     *  a title opened before shows at once from here, and is read again from the provider behind the screen */
    private fun infoFile(key: String) = java.io.File(App.app.cacheDir, "info/$key.json")
    private fun fetch(series: Boolean, id: Int): JSONObject? = try {
        (if (series) Vod.seriesInfo(id) else Vod.movieInfo(id)).also { j ->
            cache.put(k(series, id), System.currentTimeMillis() to j)
            try { infoFile(k(series, id)).apply { parentFile?.mkdirs() }.writeText(j.toString()) } catch (e: Exception) { }
        }
    } catch (e: Exception) { null }

    suspend fun get(series: Boolean, id: Int): JSONObject? {
        peek(series, id)?.let { return it }
        return withContext(Dispatchers.IO) {
            val f = infoFile(k(series, id))
            val kept = try { if (f.isFile && System.currentTimeMillis() - f.lastModified() < 7 * 86400_000L) JSONObject(f.readText()) else null } catch (e: Exception) { null }
            if (kept != null) {
                cache.put(k(series, id), System.currentTimeMillis() to kept)
                // older than half an hour: read again quietly, for the next time (new episodes)
                if (System.currentTimeMillis() - f.lastModified() > 10 * 60_000L)   // new episodes sooner (was 30 min)
                    kotlinx.coroutines.GlobalScope.launch(Dispatchers.IO) { fetch(series, id) }
                kept
            } else fetch(series, id)
        }
    }

    fun info(j: JSONObject?): JSONObject = j?.optJSONObject("info") ?: JSONObject()

    /** the wide picture: the provider's backdrop, else its big cover, else the poster */
    fun backdrop(j: JSONObject?, poster: String): String {
        val i = info(j)
        val b = i.opt("backdrop_path")
        val first = when (b) {
            is org.json.JSONArray -> (0 until b.length()).map { b.optString(it) }.firstOrNull { it.startsWith("http") }
            is String -> b.takeIf { it.startsWith("http") }
            else -> null
        }
        return first ?: i.optString("cover_big").takeIf { it.startsWith("http") } ?: i.optString("movie_image").takeIf { it.startsWith("http") } ?: poster
    }

    fun year(j: JSONObject?, fallback: String): String {
        val i = info(j)
        return listOf(i.optString("releasedate"), i.optString("releaseDate"), i.optString("release_date"), i.optString("year"))
            .map { it.take(4) }.firstOrNull { it.length == 4 && it.all(Char::isDigit) } ?: fallback
    }

    /** "2024  •  4 seasons  •  War & Politics, Drama" / "2019  •  1h 52m  •  Drama" */
    fun line(j: JSONObject?, series: Boolean, yearFallback: String): String {
        val i = info(j)
        val mid = if (series) {
            val n = j?.optJSONObject("episodes")?.length() ?: 0
            if (n > 0) "$n season" + (if (n > 1) "s" else "") else ""
        } else dur(i.optString("duration"), i.optInt("duration_secs"))
        return listOf(year(j, yearFallback), mid, i.optString("genre").trim()).filter { it.isNotBlank() }.joinToString("  •  ")
    }

    private fun dur(t: String, secs: Int): String {
        var s = secs
        if (s <= 0) { val p = t.trim().split(':').mapNotNull { it.trim().toIntOrNull() }; if (p.size == 3) s = p[0] * 3600 + p[1] * 60 + p[2] }
        if (s <= 0) return ""
        val h = s / 3600; val m = s / 60 % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    fun cast(j: JSONObject?): CharSequence {
        val i = info(j)
        val c = i.optString("cast").ifEmpty { i.optString("actors") }.trim()
        if (c.isEmpty() || c == "null") return ""
        val s = SpannableString("Cast:  $c")
        s.setSpan(ForegroundColorSpan(0xFFB4BCCB.toInt()), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return s
    }

    fun plot(j: JSONObject?): String {
        val i = info(j)
        return i.optString("plot").ifEmpty { i.optString("description") }.trim().takeIf { it != "null" } ?: ""
    }

    fun trailer(j: JSONObject?): String {
        val t = info(j).optString("youtube_trailer").trim()
        return when { t.isEmpty() || t == "null" -> ""; t.startsWith("http") -> t; else -> "https://www.youtube.com/watch?v=$t" }
    }

    /** "8.0" for the small box (TiviMate shows the number alone) */
    fun rating(r: String): String {
        val v = r.toDoubleOrNull()?.takeIf { it > 0 } ?: return ""
        val t = Math.round(v * 10).toInt(); return "" + (t / 10) + "." + (t % 10)
    }
}
