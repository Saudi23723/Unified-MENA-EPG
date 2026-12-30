package com.saudi1.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** The match screens (Football Guide, NFL : NBA, PPV ...) in this device's own time (owner, 29 Dec 2026, as on the Samsung).
 *  They come as pictures made in one clock, California's or Dubai's. The same matches come as data too
 *  (sports_boards.json, world times): drawn here over the picture, by this device's own days and hours, while the screen
 *  goes on playing its music underneath. No data for a screen (news, weather, prayer) = its own picture, as always. */
class BoardView(c: Context) : View(c) {
    private class Row(val at: Long, val min: Int, val a: String, val b: String, val where: String)
    private class Page(val day: Long, val rows: List<Row>, val n: Int, val of: Int)

    private var key = ""
    private var pages: List<Page> = emptyList()
    private var i = 0
    private var job: Job? = null
    private var scope: CoroutineScope? = null
    /** told when it comes up or goes (the clock on the picture makes room: the time stands here already) */
    var changed: (() -> Unit)? = null
    val up get() = visibility == VISIBLE

    init { visibility = GONE; isClickable = false; isFocusable = false }

    companion object {
        private val NAME = Regex("/stream/(?:dubai_)?([a-z0-9_]+)\\.m3u8")
        private val SRC get() = App.prefs.getString("boards_src", null) ?: "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/sports_boards.json"
        private val DAYS = arrayOf("الأحد", "الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت")
        @Volatile private var all: JSONObject? = null
        @Volatile private var got = 0L
        /** the matches of every screen, read again after 4 minutes (off the main thread) */
        private fun load(): JSONObject? {
            val now = System.currentTimeMillis()
            if (all != null && now - got < 240_000) return all
            try {
                App.http.newCall(Request.Builder().url(SRC + "?t=" + now / 240_000).build()).execute().use { r -> if (r.isSuccessful) { all = JSONObject(r.body!!.string()); got = now } }
            } catch (e: Exception) { android.util.Log.w("SAUDI", "match screens: $e") }
            return all
        }
    }

    /** the channel on the screen changed */
    fun show(c: Channel?, s: CoroutineScope) {
        val k = c?.url?.let { NAME.find(it)?.groupValues?.get(1) }?.takeIf { it != "ain_fm" } ?: ""
        if (k == key && k.isNotEmpty() && job?.isActive == true) return
        key = k; scope = s; stop(); if (k.isNotEmpty()) go()
    }
    fun stop() { job?.cancel(); job = null; pages = emptyList(); i = 0; turn() }
    /** the screen is in front again */
    fun again() { if (key.isNotEmpty() && job?.isActive != true) go() }

    private fun go() {
        val s = scope ?: return
        job = s.launch {
            while (true) {
                val o = withContext(Dispatchers.IO) { load() }
                pages = o?.optJSONArray(key)?.let { cut(it) } ?: emptyList()
                i = 0; turn()
                if (pages.isEmpty()) { delay(60_000); continue }
                while (i < pages.size) { delay(12_000); i++; if (i < pages.size) turn() }
            }
        }
    }
    private fun turn() {
        val was = up; visibility = if (pages.isEmpty()) GONE else VISIBLE
        if (was != up) changed?.invoke(); invalidate()
    }

    private fun midnight(sec: Long): Long = Calendar.getInstance().apply { timeInMillis = sec * 1000; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis / 1000

    /** the coming days' matches by this device's own days, eight to a page; one still on from yesterday stands with today's */
    private fun cut(a: JSONArray): List<Page> {
        val now = System.currentTimeMillis() / 1000; val today = midnight(now); val by = java.util.TreeMap<Long, ArrayList<Row>>()
        for (k in 0 until a.length()) {
            val r = a.optJSONArray(k) ?: continue
            val at = r.optLong(0); val min = r.optInt(1); val league = r.optString(2); val match = r.optString(3)
            var d = midnight(at)
            if (d < today) { if (at + min * 60L <= now) continue; d = today }
            by.getOrPut(d) { ArrayList() }.add(Row(at, min, league.ifEmpty { match }, if (league.isEmpty()) "" else match, r.optString(4)))
        }
        if (by.isEmpty()) by[today] = ArrayList()
        return by.flatMap { (d, l) -> val parts = if (l.isEmpty()) listOf(emptyList()) else l.chunked(8); parts.mapIndexed { n, p -> Page(d, p, n + 1, parts.size) } }
    }

    // ---- the drawing: the same as on the Samsung, on a sheet of 1280 x 720
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val bold = Typeface.DEFAULT_BOLD
    private val shape = Path(); private val box = RectF()
    private fun hm(sec: Long): String { val c = Calendar.getInstance(); c.timeInMillis = sec * 1000; return "%02d:%02d".format(java.util.Locale.ENGLISH, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)) }
    private fun rect(cv: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int, round: Float = 0f) { fill.color = color; box.set(l, t, r, b); if (round > 0) cv.drawRoundRect(box, round, round, fill) else cv.drawRect(box, fill) }
    private fun set(size: Float, color: Int, heavy: Boolean, align: Paint.Align = Paint.Align.LEFT) { text.textSize = size; text.color = color; text.typeface = if (heavy) bold else Typeface.DEFAULT; text.textAlign = align }
    /** words in the middle of a line that begins at [top] and is [high] tall; cut with … at [wide] */
    private fun say(cv: Canvas, t: String, x: Float, top: Float, high: Float, wide: Float = 2000f) {
        val s = if (text.measureText(t) > wide) TextUtils.ellipsize(t, text, wide, TextUtils.TruncateAt.END).toString() else t
        val m = text.fontMetrics; cv.drawText(s, x, top + (high - m.descent - m.ascent) / 2, text)
    }

    override fun onDraw(cv: Canvas) {
        val g = pages.getOrNull(i) ?: return
        cv.drawColor(0xFF253ED6.toInt())
        val k = minOf(width / 1280f, height / 720f); if (k <= 0f) return
        cv.save(); cv.translate((width - 1280 * k) / 2, (height - 720 * k) / 2); cv.scale(k, k)
        for (q in arrayOf(intArrayOf(0x1A80C4, -260, 300), intArrayOf(0x22B0A8, 40, 290), intArrayOf(0x60D68A, 330, 300), intArrayOf(0x804AE2, 620, 360), intArrayOf(0x1A80C4, 980, 420))) {
            val x = q[1].toFloat(); val w = q[2].toFloat()
            shape.reset(); shape.moveTo(x, 720f); shape.lineTo(x + w, 720f); shape.lineTo(x + w + 720, 0f); shape.lineTo(x + 720, 0f); shape.close()
            fill.color = Color.BLACK or q[0]; cv.drawPath(shape, fill)
        }
        val now = System.currentTimeMillis() / 1000; val today = midnight(now); val away = Math.round((g.day - today) / 86400.0).toInt()
        val c = Calendar.getInstance(); c.timeInMillis = g.day * 1000
        val rtl = "\u200F"; val ltr = "\u200E"
        // the day, at the left; whose clock it is, at the right
        val day = rtl + (if (away == 0) "اليوم · " else if (away == 1) "غدًا · " else "") + DAYS[c.get(Calendar.DAY_OF_WEEK) - 1] + " " + ltr +
            "%02d.%02d.%d".format(java.util.Locale.ENGLISH, c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1, c.get(Calendar.YEAR)) + rtl + (if (g.of > 1) " · $ltr${g.n}/${g.of}$rtl" else "")
        set(22f, 0xFF08180C.toInt(), true); val dw = text.measureText(day)
        rect(cv, 48f, 40f, 48f + dw + 34, 80f, 0xFF7EE87A.toInt()); say(cv, day, 65f, 40f, 40f)
        val whose = rtl + (if (context.isTouch) "بتوقيت الجهاز" else "بتوقيت التلفزيون") + " · " + ltr + hm(now)
        set(20f, Color.WHITE, false); val zw = text.measureText(whose)
        rect(cv, 1232f - zw - 28, 40f, 1232f, 80f, 0xB8090C12.toInt()); say(cv, whose, 1232f - zw - 14, 40f, 40f)
        if (g.rows.isEmpty()) { set(30f, Color.WHITE, true, Paint.Align.CENTER); say(cv, "لا توجد مباراة معلنة اليوم", 640f, 320f, 40f) }
        var y = 88f
        for (r in g.rows) {
            val end = r.at + r.min * 60L; val live = now in r.at until end; val over = now >= end
            rect(cv, 48f, y, 1232f, y + 68, if (live) 0xFF4A1218.toInt() else if (over) 0xFF18212F.toInt() else 0xFF090C12.toInt())
            set(26f, if (live) 0xFFFF6961.toInt() else if (over) 0xFF8EA1BC.toInt() else 0xFF7EE87A.toInt(), true); say(cv, hm(r.at), 68f, y, 68f)
            var x = 160f
            if (live || over) {
                val m = if (live) "مباشر" else "انتهى"
                set(16f, Color.WHITE, false); val w = text.measureText(m)
                rect(cv, 160f, y + 20, 160f + w + 20, y + 48, if (live) 0xFFE03131.toInt() else 0xFF6C7C94.toInt(), 9f); say(cv, m, 170f, y + 20, 28f)
                x = 234f
            }
            val wide = 872f - x
            set(25f, Color.WHITE, true); say(cv, r.a, x, if (r.b.isEmpty()) y + 17 else y + 4, 34f, wide)
            if (r.b.isNotEmpty()) { set(21f, if (over) 0xFF8EA1BC.toInt() else 0xFFD6E2F2.toInt(), false); say(cv, r.b, x, y + 37, 28f, wide) }
            set(20f, if (over) 0xFF8EA1BC.toInt() else 0xFF96ACCA.toInt(), false, Paint.Align.RIGHT); say(cv, r.where, 1212f, y, 68f, 320f)
            y += 71
        }
        rect(cv, 0f, 690f, 1280f * (i + 1) / pages.size, 695f, 0xFF7EE87A.toInt())
        cv.restore()
    }
}
