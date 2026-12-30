package com.saudi1.tv

import android.content.Context
import android.graphics.Color
import androidx.lifecycle.lifecycleScope
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

// The settings that came on 30 December 2026 (owner: "do them all"; the same as on the Samsung). Each one starts as the app was
// before it: nothing changes until somebody changes it.

/** the clock in 12 or 24 hours (Settings › General) */
object Hours {
    var full: Boolean
        get() = App.raw.getBoolean("h24", false)
        set(v) = App.raw.edit().putBoolean("h24", v).apply()
    private fun way(p: String, on: Boolean) = if (on) p.replace("h:mm a", "HH:mm").replace("h:mm", "HH:mm") else p
    fun f(p: String): SimpleDateFormat = SimpleDateFormat(way(p, full), Locale.ENGLISH)
    /** the film player went by the device's own clock until somebody chooses here */
    fun f(p: String, c: Context): SimpleDateFormat = SimpleDateFormat(way(p, if (App.raw.contains("h24")) full else android.text.format.DateFormat.is24HourFormat(c)), Locale.ENGLISH)
    fun of(minutes: Int): String { val h = minutes / 60; return if (full) "%02d:%02d".format(Locale.ENGLISH, h, minutes % 60) else "%d:%02d %s".format(Locale.ENGLISH, if (h % 12 == 0) 12 else h % 12, minutes % 60, if (h < 12) "AM" else "PM") }
}

/** how long a movement on the screen takes; none at all with Settings › Picture › Motion on Light (for older TVs) */
object Motion { val light get() = App.raw.getString("motion", "full") == "light" }
fun ms(n: Int): Long = if (Motion.light) 0L else n.toLong()

/** what the app opens on: "home", "live", or "last" (the channel that was on, full screen; a switch of its own before) */
var App.Companion.startOn: String
    get() = raw.getString("start_on", null) ?: if (raw.getBoolean("open_last", false)) "last" else "home"
    set(v) = raw.edit().putString("start_on", v).putBoolean("open_last", v == "last").apply()

/** the size, the colour and the background of the subtitles; "" = as the device has them (as before) */
object SubLook {
    val SIZES = listOf("" to "As this device", "s" to "Small", "n" to "Normal", "l" to "Large", "x" to "Very large")
    val COLORS = listOf("" to "As this device", "white" to "White", "yellow" to "Yellow")
    val BACKS = listOf("" to "As this device", "soft" to "Soft", "black" to "Black", "none" to "None")
    fun get(k: String) = App.raw.getString("sub_$k", "") ?: ""
    fun set(k: String, v: String) = App.raw.edit().putString("sub_$k", v).apply()
    private val FRAC = mapOf("s" to .036f, "n" to .046f, "l" to .057f, "x" to .070f)

    fun apply(v: PlayerView?) { apply(v?.subtitleView ?: return) }
    fun apply(s: SubtitleView) {
        val size = get("size"); val color = get("color"); val back = get("bg")
        s.setUserDefaultStyle(); s.setUserDefaultTextSize()
        val own = size.isNotEmpty() || color.isNotEmpty() || back.isNotEmpty()
        s.setApplyEmbeddedStyles(!own); s.setApplyEmbeddedFontSizes(!own)
        if (color.isNotEmpty() || back.isNotEmpty()) s.setStyle(CaptionStyleCompat(if (color == "yellow") 0xFFFFE04A.toInt() else Color.WHITE,
            when (back) { "black" -> Color.BLACK; "none" -> Color.TRANSPARENT; else -> 0x8C000000.toInt() }, Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null))
        FRAC[size]?.let { s.setFractionalTextSize(it) }
    }
}

/** how much is loaded before a channel or a film starts (and after it stopped): "" = the app's own way */
object Ahead {
    val WAYS = listOf("" to "Automatic", "short" to "Short  ·  channels open quicker", "long" to "Long  ·  for a slow connection", "xlong" to "Very long")
    var way: String
        get() = App.raw.getString("ahead", "") ?: ""
        set(v) = App.raw.edit().putString("ahead", v).apply()
    /** milliseconds before the first picture, and before it goes on after a stop */
    fun live() = when (way) { "short" -> 500 to 2_000; "long" -> 4_000 to 8_000; "xlong" -> 9_000 to 14_000; else -> 1_000 to 4_000 }
    fun film() = when (way) { "short" -> 500 to 2_000; "long" -> 5_000 to 9_000; "xlong" -> 12_000 to 18_000; else -> 800 to 3_000 }
}

/** (owner, 30 Dec 2026) when a channel stops, is it the internet or the provider? First the line of this device, then a film of the
 *  provider: megabits a second, eight seconds and twenty-five megabytes at the most (0 = nothing came). Never on the main thread */
object NetTest {
    @Volatile var running = false
    fun speed(url: String): Double {
        val c = App.http.newBuilder().callTimeout(14, java.util.concurrent.TimeUnit.SECONDS).connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()
        var n = 0L; var first = 0L; var t1 = 0L; var last = 0L
        try {
            c.newCall(okhttp3.Request.Builder().url(url).header("Cache-Control", "no-cache").build()).execute().use { r ->
                if (!r.isSuccessful) return 0.0
                val s = r.body!!.byteStream(); val b = ByteArray(65536)
                while (true) {
                    val k = s.read(b); if (k < 0) break
                    n += k; last = System.nanoTime(); if (t1 == 0L) { t1 = last; first = n }
                    if (n > 24_000_000 || last - t1 > 8_000_000_000L) break
                }
            }
        } catch (e: Exception) { }
        val sec = (last - t1) / 1e9
        return if (n - first > 200_000 && sec > .02) (n - first) * 8 / 1e6 / sec else if (n > 0 && sec <= .02) 100.0 else 0.0
    }
    fun internet() = speed("https://speed.cloudflare.com/__down?bytes=25000000&t=" + System.currentTimeMillis())
    fun provider(): Double {
        try {
            val cat = Vod.cats(false).firstOrNull { !Parental.isAdult(it.name) } ?: return 0.0
            for (m in (Vod.cached(false, cat.id)?.second ?: Vod.list(false, cat.id)).take(2)) { val v = speed(Vod.fastUrl(Vod.movieUrl(m.id, m.ext))); if (v > 0) return v }
        } catch (e: Exception) { }
        return 0.0
    }
    private fun mb(v: Double) = if (v < 10) "%.1f Mbps".format(Locale.ENGLISH, v) else "${Math.round(v)} Mbps"
    /** the two speeds and what they mean */
    fun say(net: Double, pro: Double): List<String> { val low = minOf(net, pro); return listOf("Internet of this device:  " + if (net > 0) mb(net) else "none", "From the provider:  " + if (pro > 0) mb(pro) else "not answering",
        if (net <= 0) "Check the internet of this device" else if (pro <= 0) "The internet works, the provider does not answer" else if (low >= 25) "Good for 4K" else if (low >= 10) "Good for Full HD"
        else if (net >= 20 && pro < net / 2) "The internet is good, the provider is slow now" else if (net < 10) "The internet is slow: choose HD or SD channels" else "Good for HD") }
}

/** "From the start": a programme from its beginning, from the provider's copy of the channel */
fun androidx.appcompat.app.AppCompatActivity.openFromStart(c: Channel, p: Program, before: () -> Unit = {}) {
    lifecycleScope.launch {
        val u = withContext(Dispatchers.IO) { try { Api.archiveUrl(c, p.start, p.stop) } catch (e: Exception) { null } }
        if (u == null) { Toasts.makeText(this@openFromStart, "The provider keeps no copy of this programme", android.widget.Toast.LENGTH_LONG).show(); return@launch }
        before(); LiveActivity.letGo()
        startActivity(android.content.Intent(this@openFromStart, PlayerActivity::class.java).putExtra("url", u).putExtra("url2", u.removeSuffix(".ts") + ".m3u8")
            .putExtra("title", "${c.name} · ${p.title}").putExtra("key", "a${c.id}").putExtra("noSave", true)
            .putExtra("oldc", c.id).putExtra("olds", p.start).putExtra("olde", p.stop))
    }
}

/** The provider's copy of a programme, as it is played (PlayerActivity). The copy of one that is still on goes only as far as the minute
 *  it was asked for: where it ends the rest is asked for, so the viewer misses nothing until the programme is over, or until he is
 *  less than two minutes behind the channel itself (as on the Samsung). All in seconds, but for the place in the piece: in ms. */
class OldCopy(private val c: Channel, start: Long, private val stop: Long) {
    private val end = stop + 600                       // matches run late: ten minutes more
    val start = start / 60 * 60
    var from = this.start; private set                 // where the piece on the screen begins
    private var asked = System.currentTimeMillis() / 1000; private var last = 0L
    /** this provider gives it as a list (HLS), not as a file: a list can be asked for longer, and goes on at the same second */
    var list = false

    /** the two addresses of the piece from [at] on, the likelier one first; null = the provider keeps no more of it */
    fun piece(at: Long): Pair<String, String>? {
        val a = at / 60 * 60; val file = Api.archiveUrl(c, a, stop) ?: return null; val l = file.removeSuffix(".ts") + ".m3u8"
        from = a; asked = System.currentTimeMillis() / 1000; return if (list) l to file else file to l
    }
    /** this piece has ended after [pos] ms: where the next one begins, and the place in it; null = over, or caught up with */
    fun next(pos: Long): Pair<Long, Long>? {
        val now = System.currentTimeMillis() / 1000; if (asked >= end) return null
        var r = from + pos / 1000; if (r < asked - 900 || r > asked + 330) r = asked - 90      // the copy has a hole: the minute it was asked for counts
        if (r >= end - 60 || now - r < 120 || last > 0 && r < last + 30) return null
        last = r; return if (list) from to pos else (r + 20) / 60 * 60 to 0L
    }
    /** a jump from [pos] to [to] in a piece that cannot jump by itself: the minute to ask for */
    fun at(pos: Long, to: Long): Long { val s = from + to / 1000; return (if (to > pos) (s + 59) / 60 * 60 else s / 60 * 60).coerceIn(start, maxOf(from, System.currentTimeMillis() / 1000 - 120)) }
}
