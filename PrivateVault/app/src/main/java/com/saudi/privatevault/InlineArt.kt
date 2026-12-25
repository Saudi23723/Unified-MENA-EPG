package com.saudi.privatevault

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * A little picture standing in a sentence, as a bank prints an altitude over another or a chart's sign:
 * in the text it is one letter, U+E000 and up, and the picture itself is kept with the page, in "inl".
 */
object InlineArt {
    private const val FIRST = 0xE000
    private const val MOST = 0xFF
    fun has(c: Char) = c.code in FIRST..FIRST + MOST

    /** A text off the page with its pictures [im] taken into page [p], each once; its letters then name the page's own. */
    fun keep(p: JSONObject, text: String, im: JSONArray): String {
        if (text.none { has(it) }) return text
        val own = p.optJSONArray("inl") ?: JSONArray()
        val sb = StringBuilder()
        for (c in text) {
            if (!has(c)) { sb.append(c); continue }
            val o = im.optJSONObject(c.code - FIRST) ?: continue
            val d = o.optString("d")
            if (d.isEmpty()) { sb.append(o.optString("a")); continue }
            var at = (0 until own.length()).firstOrNull { own.optJSONObject(it)?.optString("d") == d } ?: -1
            if (at < 0 && own.length() < 24 && d.length < 120_000) {
                own.put(JSONObject().put("d", d).put("s", o.optDouble("s", 1.5)).put("a", o.optString("a"))); at = own.length() - 1
            }
            if (at >= 0) sb.append((FIRST + at).toChar()) else sb.append(o.optString("a"))
        }
        if (own.length() > 0) p.put("inl", own)
        return sb.toString()
    }

    /** The text with its pictures drawn in it, [size] pixels being the height of its letters. */
    fun dress(ctx: Context, text: String, inl: JSONArray?, size: Float): CharSequence {
        if (text.none { has(it) }) return text
        val s = SpannableString(text)
        for (i in text.indices) if (has(text[i])) {
            val o = inl?.optJSONObject(text[i].code - FIRST)
            val b = try { o?.optString("d")?.let { Base64.decode(it, Base64.DEFAULT) }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } } catch (e: Throwable) { null }
            val tall = size * (o?.optDouble("s", 1.5) ?: 0.0).toFloat().coerceIn(0.6f, 6f)
            s.setSpan(Tile(b, tall, ctx.resources.displayMetrics.density), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return s
    }

    /** The text for a reader of words only. */
    fun plain(text: String, inl: JSONArray?): String = if (text.none { has(it) }) text else buildString {
        for (c in text) if (!has(c)) append(c) else append(inl?.optJSONObject(c.code - FIRST)?.optString("a")?.ifEmpty { null } ?: if (inl == null) "" else "[small picture]")
    }

    fun html(text: String, inl: JSONArray?): String = if (text.none { has(it) }) text else buildString {
        for (c in text) if (!has(c)) append(c) else inl?.optJSONObject(c.code - FIRST)?.let { o ->
            append("<img src='data:image/png;base64,${o.optString("d")}' style='display:inline;vertical-align:middle;border:0;margin:0 3px;height:${o.optDouble("s", 1.5)}em'>") }
    }

    /** The picture on its own white paper, in the middle of the line. */
    private class Tile(val b: android.graphics.Bitmap?, val tall: Float, val d: Float) : ReplacementSpan() {
        private val wide = if (b == null || b.height == 0) 0f else tall * b.width / b.height
        private val paper = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        override fun getSize(p: Paint, t: CharSequence?, a: Int, z: Int, fm: Paint.FontMetricsInt?): Int {
            if (fm != null && b != null) {
                val mid = (p.ascent() + p.descent()) / 2; val h = tall / 2 + 3 * d
                fm.ascent = minOf(fm.ascent, (mid - h).toInt()); fm.top = minOf(fm.top, fm.ascent)
                fm.descent = maxOf(fm.descent, (mid + h).toInt()); fm.bottom = maxOf(fm.bottom, fm.descent)
            }
            return if (b == null) 0 else (wide + 8 * d).toInt()
        }
        override fun draw(c: Canvas, t: CharSequence?, a: Int, z: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
            val pic = b ?: return
            val mid = y + (p.ascent() + p.descent()) / 2; val l = x + 4 * d
            c.drawRoundRect(l - 2 * d, mid - tall / 2 - 2 * d, l + wide + 2 * d, mid + tall / 2 + 2 * d, 3 * d, 3 * d, paper)
            c.drawBitmap(pic, null, android.graphics.RectF(l, mid - tall / 2, l + wide, mid + tall / 2), ink)
        }
    }
}
