package com.saudi.privatevault

import android.content.Context
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.IdentityHashMap

/**
 * What is written on a page of the study book. One clear sheet lies over the whole page, and each mark belongs to the part it was
 * begun on (the question, a figure, an explanation, the note) and is kept in parts of that part's width: so it stays on its words
 * when the tablet is turned, another explanation is opened or the text above it grows.
 *
 * Kept with the page as "pen": { part: { w: the width it was written at, m: marks } }.
 */
class BookInk(private val paper: FrameLayout, val sheet: AnnotatedPageView) {
    /** Where a mark lies on its part: its points and its width in parts of the part's width, and where that put it on the sheet. */
    private class Spot(var key: String, var pts: FloatArray, var wide: Float) { var seen: FloatArray? = null; var seenWide = 0f }
    private val parts = LinkedHashMap<String, View>()
    private val rects = HashMap<String, RectF>()
    private val spots = IdentityHashMap<Mark, Spot>()
    private var page: JSONObject? = null
    /** Writing from before the parts, read once the sheet's width is known. */
    private var old: JSONArray? = null
    /** The marks were put elsewhere: what was done before cannot be taken back step by step. */
    var onMoved: () -> Unit = {}

    /** The pictures of the page, white as paper: a highlight on them is laid on as ink, and as light everywhere else. */
    private val whites = ArrayList<RectF>()
    init { sheet.glowAt = { m -> val w = sheet.width; val x = m.points[0] * w; val y = m.points.getOrElse(1) { 0f } * w; whites.none { it.contains(x, y) } } }
    private fun pictures(v: View) {
        if (v.visibility != View.VISIBLE) return
        if (v is android.widget.ImageView && v !is android.widget.ImageButton && v.width > 60 * v.resources.displayMetrics.density) { val r = RectF(0f, 0f, v.width.toFloat(), v.height.toFloat()); var u: View = v
            while (u !== paper) { u.matrix.mapRect(r); r.offset(u.left.toFloat(), u.top.toFloat()); u = u.parent as? View ?: return }; whites += r }
        else if (v is android.view.ViewGroup) for (i in 0 until v.childCount) pictures(v.getChildAt(i))
    }

    private fun kept(key: String) = page?.optJSONObject("pen")?.optJSONObject(key)
    fun has(key: String) = spots.values.any { it.key == key } || (kept(key)?.optJSONArray("m")?.length() ?: 0) > 0
    /** The width, in pixels, at which the words of a part were written on; 0 where nothing is written. */
    fun widthOf(key: String) = kept(key)?.optDouble("w", 0.0)?.let { (it * paper.resources.displayMetrics.density).toInt() } ?: 0

    fun start(p: JSONObject) { write(); page = p; parts.clear(); rects.clear(); spots.clear(); old = null; sheet.marks = ArrayList(); sheet.selected = null; sheet.clearGroup() }

    /** A part of the page and what is written on it. */
    fun part(key: String, v: View) {
        parts[key] = v; rects.remove(key)
        if (key == WHOLE && kept(key) == null) { old = page?.optJSONArray("ink"); return }
        (v as? Frozen)?.at = widthOf(key)
        val a = kept(key)?.optJSONArray("m") ?: return
        for (i in 0 until a.length()) add(key, Mark.fromJson(a.optJSONObject(i) ?: continue) ?: continue)
    }
    private fun add(key: String, m: Mark) { spots[m] = Spot(key, m.points.copyOf(), m.width); sheet.marks.add(m) }

    /** The part is taken off the page; what is written on it is kept for when it comes back. */
    fun drop(key: String) { write(); parts.remove(key); rects.remove(key); sheet.selected = null; sheet.clearGroup()
        val gone = sheet.marks.filter { spots[it]?.key == key }; for (m in gone) spots.remove(m); sheet.marks.removeAll(gone.toSet()); sheet.invalidate() }
    fun wipe(key: String) { drop(key); page?.optJSONObject("pen")?.let { it.remove(key); if (it.length() == 0) page?.remove("pen") } }

    /** The page has been laid out: every mark is put on its part, wherever that now is. */
    fun settle() {
        val w = sheet.width.toFloat(); if (w <= 0f) return
        old?.let { a -> old = null; for (m in fromOld(a, sheet.resources.displayMetrics.density / w)) add(WHOLE, m) }
        whites.clear(); for (i in 0 until paper.childCount) paper.getChildAt(i).let { if (it !== sheet) pictures(it) }
        var moved = false
        for ((k, v) in parts) {
            if (v.width == 0 || !v.isShown && v.visibility == View.GONE) continue
            val r = Rect(0, 0, v.width, v.height); paper.offsetDescendantRectToMyCoords(v, r); val now = RectF(r); val was = rects[k]
            val same = was != null && was.left == now.left && was.top == now.top && was.width() == now.width(); rects[k] = now
            if (was != null && !same && spots.values.any { it.key == k }) moved = true
            for ((m, s) in spots) if (s.key == k && (!same || s.seen == null)) {
                for (i in m.points.indices) m.points[i] = ((if (i % 2 == 0) now.left else now.top) + s.pts[i] * now.width()) / w
                m.width = s.wide * now.width() / w; s.seen = m.points.copyOf(); s.seenWide = m.width
            }
        }
        if (moved) onMoved(); sheet.invalidate()
    }

    private fun partAt(x: Float, y: Float): String? {
        fun far(r: RectF): Float { val dx = maxOf(r.left - x, 0f, x - r.right); val dy = maxOf(r.top - y, 0f, y - r.bottom); return dx * dx + dy * dy }
        return rects.entries.minByOrNull { far(it.value) }?.key
    }

    /** Each mark back to its part, and onto the page. */
    fun write() {
        val p = page ?: return; val w = sheet.width.toFloat(); if (w <= 0f || old != null || rects.isEmpty()) return
        val here = HashSet<Mark>(sheet.marks); spots.keys.toList().forEach { if (it !in here) spots.remove(it) }
        for (m in sheet.marks) {
            val s = spots[m]; if (s != null && (s.seen == null || (m.points.contentEquals(s.seen) && m.width == s.seenWide))) continue
            if (m.points.size < 2) continue
            val x = m.points[0] * w; val y = m.points[1] * w
            val k = s?.key?.takeIf { k -> rects[k]?.contains(x, y) == true } ?: partAt(x, y) ?: continue; val r = rects[k]!!
            val pts = FloatArray(m.points.size) { (m.points[it] * w - if (it % 2 == 0) r.left else r.top) / r.width() }
            spots[m] = Spot(k, pts, m.width * w / r.width()).apply { seen = m.points.copyOf(); seenWide = m.width }
        }
        val pen = p.optJSONObject("pen") ?: JSONObject(); val d = paper.resources.displayMetrics.density
        for ((k, v) in parts) {
            if (k !in rects) continue
            val a = JSONArray()
            for (m in sheet.marks) { val s = spots[m] ?: continue; if (s.key == k) a.put(Mark(m.tool, m.color, s.wide, s.pts, m.text, m.round, m.pen).toJson()) }
            if (a.length() == 0 && k != WHOLE) { pen.remove(k); continue }
            // The words stay as they are laid out now, larger or smaller with the page, or the ink would no longer lie on them.
            val f = v as? Frozen; if (f != null && f.at == 0) f.at = v.width
            pen.put(k, JSONObject().put("w", ((f?.at ?: v.width) / d).toDouble()).put("m", a))
        }
        if (pen.length() > 0) p.put("pen", pen) else p.remove("pen")
    }

    /** How far down its part the writing goes, in parts of the part's width. */
    fun low(key: String) = spots.values.filter { it.key == key }.maxOfOrNull { s -> (1 until s.pts.size step 2).maxOf { s.pts[it] } } ?: 0f

    companion object {
        /** The whole page as one part: pages written on before the page had parts keep their layout, and the ink its place. */
        const val WHOLE = "page"

        /** The strokes of the earlier pens as marks. [px]: a dp in parts of the sheet's width. */
        fun fromOld(a: JSONArray, px: Float): List<Mark> {
            val out = ArrayList<Mark>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue; val c = o.optInt("c"); val wide = o.optDouble("w", 3.5).toFloat()
                val p = o.optJSONArray("p")?.let { q -> FloatArray(q.length() / 2 * 2) { q.optDouble(it).toFloat() } } ?: continue
                if (p.size < 4) continue
                fun pen(vararg q: Float, colour: Int = c, thick: Float = wide * px) { out += Mark(Tool.PEN, colour or 0xFF000000.toInt(), thick, q) }
                if ((c ushr 24) < 0xFF) { out += Mark(Tool.HIGHLIGHT, (c and 0xFFFFFF) or (0xB3 shl 24), wide * px, p, round = true); continue }
                val twin = o.optInt("d2", 0); val n = p.size
                if (twin != 0) {
                    val dx = p[n - 2] - p[0]; val dy = p[n - 1] - p[1]; val len = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1e-6f)
                    var nx = -dy / len; var ny = dx / len; if (ny > 0 || (ny == 0f && nx > 0)) { nx = -nx; ny = -ny }
                    val g = (wide * 1.1f + 1.5f) * px
                    pen(p[0] + nx * g, p[1] + ny * g, p[n - 2] + nx * g, p[n - 1] + ny * g); pen(p[0] - nx * g, p[1] - ny * g, p[n - 2] - nx * g, p[n - 1] - ny * g, colour = twin); continue
                }
                when (o.optInt("k", 0)) {
                    1 -> out += Mark(Tool.POLY, c, wide * px, p)
                    2 -> out += Mark(Tool.CORNER, c, wide * px, p)
                    else -> {
                        val l = (0 until n step 2).minOf { p[it] }; val r = (0 until n step 2).maxOf { p[it] }; val t = (1 until n step 2).minOf { p[it] }; val b = (1 until n step 2).maxOf { p[it] }
                        fun near(x: Float, y: Float) = Math.abs(x - y) < 1e-4f
                        val closed = near(p[0], p[n - 2]) && near(p[1], p[n - 1])
                        // A box dragged out, and a ring, are shapes, so they can be made larger and smaller as shapes are.
                        if (n == 10 && closed && (0 until n step 2).all { near(p[it], l) || near(p[it], r) } && (1 until n step 2).all { near(p[it], t) || near(p[it], b) } && r - l > 1e-3f) out += Mark(Tool.RECT, c, wide * px, floatArrayOf(l, t, r, b))
                        else if (n == 98 && closed && ring(p, l, t, r, b)) out += Mark(Tool.OVAL, c, wide * px, floatArrayOf(l, t, r, b))
                        else pen(*p)
                    }
                }
            }
            return out
        }
        private fun ring(p: FloatArray, l: Float, t: Float, r: Float, b: Float): Boolean {
            val cx = (l + r) / 2; val cy = (t + b) / 2; val rx = (r - l) / 2; val ry = (b - t) / 2; if (rx < 1e-4f || ry < 1e-4f) return false
            return (p.indices step 2).all { val x = (p[it] - cx) / rx; val y = (p[it + 1] - cy) / ry; Math.abs(x * x + y * y - 1) < 0.06f }
        }
    }

    /** Words that keep the line breaks they were written on with: laid out at that width, and drawn larger or smaller to fill this one. */
    class Frozen(c: Context) : FrameLayout(c) {
        /** The width in pixels they are laid out at; 0 as wide as there is room. */
        var at = 0; set(v) { if (v != field) { field = v; requestLayout() } }
        override fun onMeasure(w: Int, h: Int) {
            val wide = MeasureSpec.getSize(w); val c = getChildAt(0); val own = if (at > 0) at else wide
            c.measure(MeasureSpec.makeMeasureSpec(own, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(wide, if (own == 0) 0 else Math.ceil(c.measuredHeight * wide.toDouble() / own).toInt())
        }
        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) { val c = getChildAt(0); c.layout(0, 0, c.measuredWidth, c.measuredHeight)
            val k = if (c.measuredWidth > 0) (r - l).toFloat() / c.measuredWidth else 1f; c.pivotX = 0f; c.pivotY = 0f; c.scaleX = k; c.scaleY = k }
    }

    /** The page and the sheet over it, which is told whenever they are laid out. */
    class Paper(c: Context) : FrameLayout(c) { var onLaid: () -> Unit = {}
        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(ch, l, t, r, b); onLaid() } }
}
