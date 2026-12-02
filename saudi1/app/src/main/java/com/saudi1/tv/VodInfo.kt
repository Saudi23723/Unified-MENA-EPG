package com.saudi1.tv

import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The details of a movie or a series (plot, cast, picture), kept for 20 minutes: the big title at the top of
 *  Movies / Series and the details screen read the same copy (TiviMate-style preview, owner 1 Dec 2026). */
object VodInfo {
    private val cache = android.util.LruCache<String, Pair<Long, JSONObject>>(150)
    private fun k(series: Boolean, id: Int) = (if (series) "s" else "m") + Resume.pl() + "_" + id

    fun peek(series: Boolean, id: Int): JSONObject? =
        cache.get(k(series, id))?.takeIf { System.currentTimeMillis() - it.first < 20 * 60_000L }?.second

    suspend fun get(series: Boolean, id: Int): JSONObject? {
        peek(series, id)?.let { return it }
        return withContext(Dispatchers.IO) {
            try { (if (series) Vod.seriesInfo(id) else Vod.movieInfo(id)).also { cache.put(k(series, id), System.currentTimeMillis() to it) } }
            catch (e: Exception) { null }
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
