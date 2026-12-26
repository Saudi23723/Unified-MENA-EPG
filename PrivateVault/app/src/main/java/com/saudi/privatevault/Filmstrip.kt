package com.saudi.privatevault

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * The document's pages in small along the foot of the screen, the open ones larger. A finger drawn along it goes through
 * the document with the page under it shown above, and lifting it opens that page. Bookmarks are dots over their pages.
 */
class Filmstrip @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var count = 0
    /** A page's height over its width. */
    var shape = 1.414f; set(v) { field = v; plan(); invalidate() }
    var onPick: ((Int) -> Unit)? = null
    /** Draws a page in small, so many points wide; answered later. */
    var ask: ((Int, Int, (Bitmap?) -> Unit) -> Unit)? = null
    var filter: ColorFilter? = null; set(v) { field = v; paper.colorFilter = v; invalidate() }
    /** While true the small pages are being drawn, one after the other. */
    var awake = false; set(v) { field = v; if (v) next() }

    private var from = 0; private var to = 0; private var marks: List<Pair<Int, Int>> = emptyList()
    private val small = HashMap<Int, Bitmap?>(); private var busy = false; private var held = -1; private var heldX = 0f
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val paper = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pill = RectF(); private var at = listOf<Int>(); private var tw = 0f; private var th = 0f

    fun show(first: Int, last: Int) { from = first; to = last; next(); invalidate() }
    fun bookmarks(list: List<Pair<Int, Int>>) { marks = list; invalidate() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (PILL + 214).times(d).toInt())
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = plan()

    /** Which pages are shown: all of them when they fit, else some at even steps. */
    private fun plan() {
        if (width == 0 || count == 0) return
        th = 38 * d; tw = (th / shape).coerceIn(18 * d, 64 * d); val step = tw + 5 * d; val room = width - 40 * d
        val n = minOf(count, (room / step).toInt().coerceAtLeast(2)); at = if (n >= count) (0 until count).toList() else (0 until n).map { Math.round(it * (count - 1f) / (n - 1)) }
        val w = n * step - 5 * d + 32 * d; pill.set((width - w) / 2, height - PILL * d, (width + w) / 2, height.toFloat()); next()
    }
    private fun x(page: Int) = if (count < 2) pill.centerX() else pill.left + 16 * d + tw / 2 + page * (pill.width() - 32 * d - tw) / (count - 1)
    private fun page(x: Float) = if (count < 2) 0 else Math.round((x - x(0)) / (x(count - 1) - x(0)) * (count - 1)).coerceIn(0, count - 1)

    private fun next() {
        if (!awake || busy || at.isEmpty()) return
        val want = (from..to).firstOrNull { it < count && it !in small } ?: held.takeIf { it >= 0 && it !in small } ?: at.firstOrNull { it !in small } ?: return
        busy = true
        ask?.invoke(want, (tw * 1.8f).toInt().coerceIn(40, 220)) { b -> busy = false; if (small.size > 160) small.keys.filter { it !in at }.forEach { small.remove(it) }; small[want] = b; invalidate(); next() }
    }

    private fun leaf(c: Canvas, page: Int, x: Float, y: Float, w: Float, h: Float, lit: Boolean) {
        val b = small[page]; var bw = w; var bh = h
        if (b != null) { val k = minOf(w / b.width, h / b.height); bw = b.width * k; bh = b.height * k }
        val r = RectF(x - bw / 2, y - bh / 2, x + bw / 2, y + bh / 2)
        if (lit) { p.style = Paint.Style.FILL; p.color = Glass.ACCENT; c.drawRoundRect(r.left - 2.5f * d, r.top - 2.5f * d, r.right + 2.5f * d, r.bottom + 2.5f * d, 4 * d, 4 * d, p) }
        if (b != null) c.drawBitmap(b, null, r, paper) else { paper.color = -1; c.drawRect(r, paper); }
        p.style = Paint.Style.STROKE; p.strokeWidth = d * 0.6f; p.color = 0x33000000; c.drawRect(r, p)
    }

    override fun onDraw(c: Canvas) {
        if (count < 2 || at.isEmpty()) return
        p.style = Paint.Style.FILL; p.color = Glass.fill; c.drawRoundRect(pill, 18 * d, 18 * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = d * 0.8f; p.color = Glass.edge; c.drawRoundRect(pill, 18 * d, 18 * d, p)
        val y = pill.centerY(); val now = if (held >= 0) held..held else from..to
        for (i in at) if (i !in now) leaf(c, i, x(i), y, tw, th, false)
        // The open pages, larger and beside each other whatever the scale.
        val mid = (x(now.first) + x(now.last)) / 2; val bw = tw * 1.24f; val n = now.last - now.first + 1
        for ((k, i) in now.withIndex()) leaf(c, i, mid + (k - (n - 1) / 2f) * bw, y, bw, th * 1.24f, true)
        p.style = Paint.Style.FILL; for ((i, col) in marks) { p.color = col; c.drawCircle(x(i), pill.top + 4.5f * d, 2.8f * d, p) }
        if (held >= 0) {
            val h = 150 * d; val w = h / shape; val cx = heldX.coerceIn(w / 2 + 16 * d, maxOf(w / 2 + 16 * d, width - w / 2 - 16 * d)); val top = pill.top - h - 44 * d
            p.color = Glass.fill or 0xFF000000.toInt(); c.drawRoundRect(cx - w / 2 - 8 * d, top - 8 * d, cx + w / 2 + 8 * d, top + h + 30 * d, 14 * d, 14 * d, p)
            leaf(c, held, cx, top + h / 2, w, h, false)
            p.style = Paint.Style.FILL; p.color = Glass.ink; p.textSize = 15 * d; p.typeface = EfbUi.MEDIUM; p.textAlign = Paint.Align.CENTER; c.drawText("${held + 1}", cx, top + h + 20 * d, p)
        }
    }

    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { if (count < 2 || !RectF(pill).apply { inset(-8 * d, -8 * d) }.contains(e.x, e.y)) return false; parent?.requestDisallowInterceptTouchEvent(true); held = page(e.x); heldX = e.x }
            MotionEvent.ACTION_MOVE -> { held = page(e.x); heldX = e.x }
            MotionEvent.ACTION_UP -> { val i = held; held = -1; onPick?.invoke(i) }
            MotionEvent.ACTION_CANCEL -> held = -1
        }
        next(); invalidate(); return true
    }

    companion object { const val PILL = 58 }
}
