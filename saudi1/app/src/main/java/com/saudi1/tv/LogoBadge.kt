package com.saudi1.tv

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.widget.ImageView
import coil.load

/** A channel with no logo, or a logo that does not load, still gets one (owner, 1 Dec 2026: "make sure you include
 *  all logos"): a neat rounded tile in a colour of its own with the channel's short name, drawn on the TV itself. */
class LogoBadge(name: String) : Drawable() {
    private val tile = tileOf(name)
    private val text = tile.text
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tile.color }
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); typeface = face; textAlign = Paint.Align.CENTER }
    private val r = RectF()

    override fun draw(c: Canvas) {
        val b = bounds; if (b.isEmpty) return
        val h = b.height().toFloat(); val w = b.width().toFloat()
        r.set(b.left.toFloat(), b.top + h * 0.06f, b.right.toFloat(), b.bottom - h * 0.06f)
        c.drawRoundRect(r, h * 0.2f, h * 0.2f, bg)
        val lines = if (text.length > 7 && text.contains(' ')) {
            val i = text.lastIndexOf(' ', text.length / 2 + 2).takeIf { it > 0 } ?: text.indexOf(' ')
            listOf(text.substring(0, i), text.substring(i + 1))
        } else listOf(text)
        var size = h * (if (lines.size == 1) 0.44f else 0.33f)
        fg.textSize = size
        val widest = lines.maxOf { fg.measureText(it) }
        if (widest > w * 0.86f) { size *= w * 0.86f / widest; fg.textSize = size }
        val lh = size * 1.05f
        var y = b.exactCenterY() - lh * (lines.size - 1) / 2 - (fg.descent() + fg.ascent()) / 2
        for (l in lines) { c.drawText(l, b.exactCenterX(), y, fg); y += lh }
    }
    override fun setAlpha(a: Int) { bg.alpha = a; fg.alpha = a }
    override fun setColorFilter(cf: ColorFilter?) { fg.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT

    private class Tile(val text: String, val color: Int)

    companion object {
        private val face by lazy { Typeface.create("sans-serif-condensed", Typeface.BOLD) }
        /** a name's tile, worked out once (owner, 25 Dec 2026: lag in the channel list): a dozen searches in the name,
         *  for every row, each time it came by */
        private val tiles = android.util.LruCache<String, Tile>(1500)
        private fun tileOf(name: String): Tile = tiles.get(name) ?: short(name).let { t -> Tile(t, brand(t) ?: COLORS[Math.floorMod(t.hashCode(), COLORS.size)]) }.also { tiles.put(name, it) }
        private val COLORS = intArrayOf(0xFF2563EB.toInt(), 0xFF7C3AED.toInt(), 0xFFDB2777.toInt(), 0xFFDC2626.toInt(), 0xFFEA580C.toInt(),
            0xFF0D9488.toInt(), 0xFF059669.toInt(), 0xFF4F46E5.toInt(), 0xFF9333EA.toInt(), 0xFF0284C7.toInt())
        /** the channel's own colour where it has one (owner, 2 Dec 2026, Up1's Mozaik group: "nice colours"):
         *  beIN purple, tabii green, S Sport red, Fikstur orange, Haber green-blue, Spor blue, Ulusal navy */
        private val BRANDS = listOf(
            Regex("(?i)\\bbein\\b") to 0xFF5B2A86.toInt(), Regex("(?i)\\btabii\\b") to 0xFF16A34A.toInt(),
            Regex("(?i)^s\\s*sport\\b") to 0xFFDC2626.toInt(), Regex("(?i)fikst") to 0xFFEA580C.toInt(),
            Regex("(?i)^haber\\b") to 0xFF0D9488.toInt(), Regex("(?i)^spor\\b") to 0xFF0284C7.toInt(),
            Regex("(?i)^ulusal\\b") to 0xFF1E3A8A.toInt())
        fun brand(t: String): Int? = BRANDS.firstOrNull { it.first.containsMatchIn(t) }?.second
        private val prefix = Regex("^\\s*([A-Z]{2,4}|[^:|]{1,6})\\s*[:|]\\s*")
        private val decor = Regex("[\\u02B0-\\u02FF\\u1D00-\\u1DBF\\u2070-\\u209F\\u00B2\\u00B3\\u00B9]+|\\b(HD|FHD|UHD|SD|4K|8K|RAW|HEVC|H265|60FPS|50FPS)\\b|[()\\[\\]#*]")
        /** "US: NBC BOSTON NEWS (PC) ᴿᴬᵂ" -> "NBC BOSTON NEWS" */
        fun short(n: String): String {
            val s = Vod.shown(n).replace(prefix, "").replace(decor, " ").replace(Regex("\\s{2,}"), " ").trim()
            val t = s.ifEmpty { n.trim() }
            return if (t.length <= 16) t else t.split(' ').filter { it.isNotBlank() }.take(3).joinToString(" ").take(16)
        }
        /** the channel's logo, or the tile when there is none or it does not load */
        fun into(v: ImageView, logo: String, name: String, w: Int = 124, h: Int = 80) {
            val badge = LogoBadge(name)
            v.load(logo.ifBlank { null }) {
                size(w, h); error(badge); fallback(badge); allowHardware(false)
                // a logo that comes but shows nothing (see-through, one plain colour, a dot) gets the tile too
                listener(onSuccess = { _, r -> if (blank(r.drawable)) v.setImageDrawable(badge) })
            }
        }
        /** our own generic pictures (owner, 2 Dec 2026: Shoof Comedy, Noor Play, the series and PPV loops have no logo of
         *  their own): the repo's logos/gen/ folder and the Shoof Max picture. Never a channel's real logo (Fox, Al Jazeera
         *  and the rest keep theirs) */
        /** channels of the loop groups have no logo of their own (owner, 2 Dec 2026: Shoof Comedy / Shoof Max, Noor
         *  Play, Solo Sports, On Demand): the name tile, whatever picture the list gives them */
        private val SC = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ"; private val PL = "abcdefghijklmnopqrstuvwyz"
        // + Up1's Mozaik group (owner, 2 Dec 2026: "beIN Mozaik and tabii Spor Mozaik like the others"): all name tiles
        private val loopGroup = Regex("shoof|noor\\s*play|solo\\s*sport|on\\s*demand|mozaik")
        private val loops = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        fun loop(c: Channel): Boolean {
            val n = Api.group(c.group)?.name ?: return false
            return loops[n] ?: loopGroup.containsMatchIn(n.map { ch -> SC.indexOf(ch).let { i -> if (i >= 0) PL[i] else ch } }.joinToString("").lowercase()).also { loops[n] = it }
        }
        /** a channel: its logo, or the name tile (no logo, a stand-in picture, or a loop group) */
        fun into(v: ImageView, c: Channel, w: Int = 124, h: Int = 80) = into(v, if (loop(c)) "" else c.logo, c.name, w, h)
        fun standIn(u: String) = u.contains("/logos/gen/") || u.substringBefore('#').endsWith("/logos/shoofmax.png")
        private fun blank(d: Drawable): Boolean {
            val b = (d as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return false
            if (b.width < 12 || b.height < 12) return true
            var seen = 0; var first = 0; var same = true; var n = 0
            for (yi in 0 until 16) for (xi in 0 until 16) {
                val p = b.getPixel((b.width - 1) * xi / 15, (b.height - 1) * yi / 15); n++
                if (android.graphics.Color.alpha(p) > 30) {
                    if (seen == 0) first = p else if (Math.abs(android.graphics.Color.red(p) - android.graphics.Color.red(first)) +
                        Math.abs(android.graphics.Color.green(p) - android.graphics.Color.green(first)) + Math.abs(android.graphics.Color.blue(p) - android.graphics.Color.blue(first)) > 40) same = false
                    seen++
                }
            }
            return seen < n * 0.03 || (same && seen == n)
        }
    }
}
