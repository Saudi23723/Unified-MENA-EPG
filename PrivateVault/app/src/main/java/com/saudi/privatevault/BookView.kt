package com.saudi.privatevault

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

/**
 * A document held like an open book: two pages side by side on a wide screen, one on a tall one.
 * The pages follow the finger as they are turned, and the next ones are ready before that.
 * What is written on them shows; writing itself is done on the single page.
 */
class BookView(ctx: Context) : ZoomImageView(ctx) {
    var count = 0
    /** A page's height over its width. */
    var shape = 1.414f
    /** The first page on the left. */
    var first = 0; private set
    /** How many pages lie open: 1 or 2. */
    var per = 1; private set

    /** Draws the pages from the first one given, each so wide and high, side by side; the picture comes back later. */
    var paint: ((first: Int, per: Int, w: Int, h: Int, done: (Bitmap?) -> Unit) -> Unit)? = null
    var marksOn: (Int) -> List<Mark> = { emptyList() }
    var ribbonOn: (Int) -> Int? = { null }
    /** Notes pinned to a page, as parts of its width and height. */
    var pins: Map<Int, List<FloatArray>> = emptyMap()
    /** The page last touched, which is the one to write on. */
    var touched = 0; private set
    /** Other pages lie open now. */
    var onTurned: ((Int) -> Unit)? = null
    /** The book took its size, and with it one page or two. */
    var onLaid: (() -> Unit)? = null

    private val ready = HashMap<Int, Bitmap>()
    private val asked = HashSet<Int>()
    private var sharp = -1
    private var round = 0
    private var drag = 0f
    private var dragging = false
    private var moving: ValueAnimator? = null
    private var x0 = 0f; private var y0 = 0f; private var many = false; private var deaf = false
    private var speed: VelocityTracker? = null
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val flat = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val blank = Paint().apply { color = 0xFFFFFFFF.toInt() }
    private val fold = Paint(); private val ribbon = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Two pages when they are read larger that way than one page alone would leave empty beside it. */
    private fun openFor(w: Int, h: Int) = if (count > 1 && shape > 1.05f && w > h * 1.15f) 2 else 1
    private fun cell(): Pair<Float, Float> { val h = minOf(height.toFloat(), width.toFloat() / per * shape); return h / shape to h }

    /** Opens the book at a page. */
    fun show(page: Int) {
        if (width == 0 || height == 0 || count == 0) { first = page.coerceAtLeast(0); touched = first; return }
        moving?.cancel(); drag = 0f; per = openFor(width, height)
        val to = page.coerceIn(0, count - 1).let { it - it % per }
        first = to; touched = page.coerceIn(0, count - 1); settle()
    }

    /** All pages drawn afresh, for another size or another document. */
    fun reset() { round++; ready.clear(); asked.clear(); sharp = -1; setImageDrawable(null) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0 && count > 0) { reset(); post { show(maxOf(first, touched)); onLaid?.invoke() } }
    }

    /** What lies open is on the screen, sharp; what comes before and after it waits. */
    private fun settle() {
        val here = first
        ready.keys.toList().forEach { if (abs(it - here) > per) ready.remove(it) }
        if (sharp != here) sharp = -1
        ready[here]?.let { setImageBitmap(it) } ?: setImageDrawable(null)
        invalidate()
        fun ask(at: Int, k: Float, then: () -> Unit) {
            if (at < 0 || at >= count || (k <= 1f && ready.containsKey(at)) || !asked.add(at * 2 + if (k > 1f) 1 else 0)) return then()
            val r = round; val (w, h) = cell()
            // Twice the screen, so a page stays sharp when it is brought closer; within what a device can hold.
            val f = minOf(k, 3600f / (w * per)).coerceAtLeast(0.5f)
            paint?.invoke(at, per, (w * f).toInt().coerceAtLeast(1), (h * f).toInt().coerceAtLeast(1)) { b ->
                if (r != round) return@invoke
                asked.remove(at * 2 + if (k > 1f) 1 else 0)
                if (b != null && abs(at - first) <= per) {
                    ready[at] = b
                    if (at == first) { if (k > 1f) sharp = at; if (drawable == null) setImageBitmap(b) else swapBitmap(b) }
                    invalidate()
                }
                then()
            }
        }
        ask(here, 1f) { if (first == here) ask(here + per, 1f) { if (first == here) ask(here - per, 1f) { if (first == here && sharp != here) ask(here, 2f) { } } } }
    }

    /** Turns the pages with a movement: +1 onward, -1 back. False at the covers. */
    fun turn(dir: Int): Boolean {
        val to = first + dir * per
        if (to < 0 || to >= count || width == 0) { slide(0f) { }; return false }
        if (moving?.isRunning == true) return false
        slide(-dir * width.toFloat()) { first = to; touched = to; drag = 0f; settle(); onTurned?.invoke(first) }
        return true
    }

    private fun slide(to: Float, then: () -> Unit) {
        moving?.cancel(); var stopped = false
        moving = ValueAnimator.ofFloat(drag, to).apply {
            duration = (120 + 160 * abs(to - drag) / width.coerceAtLeast(1)).toLong(); interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { drag = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(a: Animator) { stopped = true }
                override fun onAnimationEnd(a: Animator) { if (!stopped) then() }
            }); start()
        }
    }

    override fun onDraw(c: Canvas) {
        if (drag == 0f) { spread(c, first, drawable != null); return }
        c.save(); c.translate(drag, 0f); spread(c, first, drawable != null); c.restore()
        val side = if (drag < 0) 1 else -1; val other = first + side * per
        if (other in 0 until count) { c.save(); c.translate(drag + side * width, 0f); spread(c, other, false); c.restore() }
    }

    private fun spread(c: Canvas, at: Int, own: Boolean) {
        val (w, h) = cell(); val m = Matrix(); val b = ready[at]
        if (own) super.onDraw(c)
        if (own) m.set(imageMatrix) else m.setTranslate((width - w * per) / 2f, (height - h) / 2f)
        val bw = if (own) drawable.intrinsicWidth / per.toFloat() else w; val bh = if (own) drawable.intrinsicHeight.toFloat() else h
        c.save(); c.concat(m)
        if (!own) { flat.colorFilter = colorFilter; blank.colorFilter = colorFilter
            if (b != null) c.drawBitmap(b, null, android.graphics.RectF(0f, 0f, bw * per, bh), flat)
            else c.drawRect(0f, 0f, bw * minOf(per, count - at), bh, blank) }
        for (i in 0 until per) { val p = at + i; if (p >= count) break
            c.save(); c.translate(i * bw, 0f); c.clipRect(0f, 0f, bw, bh)
            for (k in marksOn(p)) MarkPainter.draw(c, k, bw, bh)
            ribbonOn(p)?.let { col -> ribbon.color = col; val s = bw * 0.035f; c.drawPath(android.graphics.Path().apply { moveTo(bw - 3 * s, 0f); lineTo(bw - 2 * s, 0f); lineTo(bw - 2 * s, 2.4f * s); lineTo(bw - 2.5f * s, 1.9f * s); lineTo(bw - 3 * s, 2.4f * s); close() }, ribbon) }
            pins[p]?.forEach { q -> ribbon.color = 0xFFFFD60A.toInt(); c.drawCircle(q[0] * bw, q[1] * bh, bw * 0.012f, ribbon) }
            c.restore() }
        // The fold in the middle of an open book.
        if (per == 2 && at + 1 < count) { val s = bw * 0.035f
            fold.shader = LinearGradient(bw - s, 0f, bw + s, 0f, intArrayOf(0x00000000, 0x2E000000, 0x00000000), null, Shader.TileMode.CLAMP); c.drawRect(bw - s, 0f, bw + s, bh, fold) }
        c.restore()
    }

    /** The page under a point of the picture, and the point on that page as parts of its width and height. */
    fun pageAt(x: Float, y: Float): Triple<Int, Float, Float>? {
        val d = drawable ?: return null; val w = d.intrinsicWidth / per.toFloat(); val i = (x / w).toInt()
        if (x < 0 || i !in 0 until per || first + i >= count || y < 0 || y > d.intrinsicHeight) return null
        return Triple(first + i, x / w - i, y / d.intrinsicHeight)
    }

    /** The same for a point of the screen. */
    fun pageOnScreen(x: Float, y: Float): Triple<Int, Float, Float>? { val inv = Matrix(); if (!imageMatrix.invert(inv)) return null; val p = floatArrayOf(x, y); inv.mapPoints(p); return pageAt(p[0], p[1]) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { many = false; dragging = false; deaf = moving?.isRunning == true; pageOnScreen(e.x, e.y)?.let { touched = it.first }; x0 = e.x; y0 = e.y; speed?.recycle(); speed = VelocityTracker.obtain() }
            MotionEvent.ACTION_POINTER_DOWN -> { many = true; if (dragging) { dragging = false; slide(0f) { drag = 0f } } }
        }
        // While the pages are still turning, a touch waits for the next one.
        if (deaf) return true
        speed?.addMovement(e)
        if (!dragging && !many && !zoomed() && e.actionMasked == MotionEvent.ACTION_MOVE && abs(e.x - x0) > slop && abs(e.x - x0) > abs(e.y - y0) * 1.2f) {
            // From here on the finger holds the page: the tap, the long press and the pinch are off.
            dragging = true; x0 = e.x; val off = MotionEvent.obtain(e); off.action = MotionEvent.ACTION_CANCEL; super.onTouchEvent(off); off.recycle()
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (!dragging) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> { val d = e.x - x0; val end = if (d < 0) first + per >= count else first == 0
                // At a cover the page gives a little and comes back.
                drag = (if (end) d * 0.25f else d).coerceIn(-width.toFloat(), width.toFloat()); invalidate() }
            MotionEvent.ACTION_UP -> { dragging = false; speed?.computeCurrentVelocity(1000); val v = speed?.xVelocity ?: 0f; val fast = 500 * resources.displayMetrics.density
                val dir = when { drag < 0 && v <= fast / 2 && (drag < -width / 5f || v < -fast) -> 1; drag > 0 && v >= -fast / 2 && (drag > width / 5f || v > fast) -> -1; else -> 0 }
                if (dir == 0) slide(0f) { drag = 0f } else turn(dir) }
            MotionEvent.ACTION_CANCEL -> { dragging = false; slide(0f) { drag = 0f } }
        }
        return true
    }
}
