package com.saudi.privatevault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.appcompat.widget.AppCompatImageView
import kotlin.math.abs

/** Image view with pinch zoom, drag, double-tap zoom, and swipe when not zoomed. */
open class ZoomImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : AppCompatImageView(context, attrs) {

    /** -1 for a swipe towards the previous item, +1 towards the next one. */
    var onSwipe: ((Int) -> Unit)? = null
    var onTap: (() -> Unit)? = null

    /** A long press, at a point on the screen. */
    var onLongPress: ((Float, Float) -> Unit)? = null

    /** A single tap, at a point of the picture in its own pixels (not the screen). */
    var onTapAt: ((Float, Float) -> Unit)? = null

    private val m = Matrix()
    private val values = FloatArray(9)
    private var minScale = 1f

    // Where the current touch began, and whether it turned into a pinch.
    private var downX = 0f
    private var downY = 0f
    private var pinched = false

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            pinched = true
            val cur = currentScale()
            val target = (cur * detector.scaleFactor).coerceIn(minScale, minScale * 8f)
            val f = target / cur
            m.postScale(f, f, detector.focusX, detector.focusY)
            apply()
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (!isZoomed()) return false
            m.postTranslate(-distanceX, -distanceY)
            apply()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            onLongPress?.invoke(e.x, e.y)
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (isZoomed()) {
                fit()
            } else {
                m.postScale(2.5f, 2.5f, e.x, e.y)
                apply()
            }
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onTap?.invoke()
            onTapAt?.let { cb ->
                val inverse = Matrix()
                if (m.invert(inverse)) {
                    val pt = floatArrayOf(e.x, e.y)
                    inverse.mapPoints(pt)
                    cb(pt[0], pt[1])
                }
            }
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
    }

    /**
     * Like turning a page: dragging up or to the left goes forward, down or
     * to the right goes back. Pages follow the document, not the RTL screen.
     */
    private fun swipe(dx: Float, dy: Float) {
        val horizontal = abs(dx) > abs(dy)
        val far = if (horizontal) abs(dx) > width / 8f else abs(dy) > height / 10f
        if (!far) return
        val forward = if (horizontal) dx < 0 else dy < 0
        onSwipe?.invoke(if (forward) 1 else -1)
    }

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        fit()
        onFitted?.invoke()
    }

    /** The same picture, larger or smaller, put in its place without the page moving on the screen. */
    protected fun swapBitmap(bm: Bitmap) {
        val was = drawable?.intrinsicWidth ?: 0
        if (was <= 0) { setImageBitmap(bm); return }
        super.setImageBitmap(bm)
        val k = was / bm.width.toFloat()
        m.preScale(k, k); minScale *= k; imageMatrix = m
    }

    /** Takes over how another view of the same picture is placed, so that one gives way to the other unseen. */
    fun placeAs(other: ZoomImageView) {
        val a = drawable?.intrinsicWidth ?: return; val b = other.drawable?.intrinsicWidth ?: return
        val k = b / a.toFloat(); m.set(other.m); m.preScale(k, k); minScale = other.minScale * k; imageMatrix = m; onMoved?.invoke()
    }

    /** How far past its edges a page brought closer may be pulled, where part of the view is off the screen. */
    var slack = 0f

    /** Where the paper lies on this view. */
    open fun paperRect(): RectF? = edges()
    private val back = RectF()
    /** The shadow under the paper, drawn before it. */
    protected fun drawShadow(c: android.graphics.Canvas, r: RectF) { back.set(r); if (back.width() > 0) Glass.shadow(c, back, 1f, resources.displayMetrics.density) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fit()
    }

    fun fit() {
        val d = drawable ?: return
        if (width == 0 || height == 0 || d.intrinsicWidth <= 0 || d.intrinsicHeight <= 0) return
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        val s = minOf(width / dw, height / dh)
        m.reset()
        m.postScale(s, s)
        m.postTranslate((width - dw * s) / 2f, (height - dh * s) / 2f)
        minScale = s
        imageMatrix = m
        onMoved?.invoke()
    }

    private fun currentScale(): Float {
        m.getValues(values)
        return values[Matrix.MSCALE_X]
    }

    private fun isZoomed() = currentScale() > minScale * 1.02f

    // ---- for a remote control: set zoom levels, and a smooth move about a zoomed page ----

    /** Called whenever the page moves or zooms (for a position map). */
    var onMoved: (() -> Unit)? = null

    /** The part of the page on screen, as fractions of the page (0..1), or null. */
    fun viewport(): RectF? {
        val d = drawable ?: return null
        val inv = Matrix()
        if (!m.invert(inv)) return null
        val r = RectF(0f, 0f, width.toFloat(), height.toFloat())
        inv.mapRect(r)
        val w = d.intrinsicWidth.toFloat(); val h = d.intrinsicHeight.toFloat()
        return RectF((r.left / w).coerceIn(0f, 1f), (r.top / h).coerceIn(0f, 1f), (r.right / w).coerceIn(0f, 1f), (r.bottom / h).coerceIn(0f, 1f))
    }

    /** The page's shape, height over width. */
    fun aspect(): Float = drawable?.let { if (it.intrinsicWidth > 0) it.intrinsicHeight.toFloat() / it.intrinsicWidth else 1.3f } ?: 1.3f

    /** Called each time a new page is shown and fitted (so a reader can keep its zoom). */
    var onFitted: (() -> Unit)? = null

    fun zoomed() = isZoomed()

    /** The page's scale when it fills the width, as a multiple of the whole page fitted. */
    fun widthFactor(): Float {
        val d = drawable ?: return 1f
        if (d.intrinsicWidth <= 0 || minScale <= 0f) return 1f
        return (width / d.intrinsicWidth.toFloat()) / minScale
    }

    /**
     * Shows the page at [factor] times the whole-page size, its top (or its foot, [atFoot])
     * at the screen's edge and centred across.
     */
    fun zoomTo(factor: Float, atFoot: Boolean = false) {
        val d = drawable ?: return
        if (factor <= 1.001f) { fit(); return }
        val s = minScale * factor
        m.reset()
        m.postScale(s, s)
        val w = d.intrinsicWidth * s
        val h = d.intrinsicHeight * s
        m.postTranslate((width - w) / 2f, if (atFoot) height - h else 0f)
        apply()
    }

    /** Zoom to [factor], keeping the middle of the screen where it is. */
    fun zoomKeep(factor: Float) {
        if (factor <= 1.001f) { fit(); return }
        val cur = currentScale()
        val target = minScale * factor
        m.postScale(target / cur, target / cur, width / 2f, height / 2f)
        apply()
    }

    private fun edges(): RectF? {
        val d = drawable ?: return null
        return RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat()).also { m.mapRect(it) }
    }

    fun atTop() = edges()?.let { it.top >= -1f } ?: true
    fun atFoot() = edges()?.let { it.bottom <= height + 1f } ?: true
    fun atLeft() = edges()?.let { it.left >= -1f } ?: true
    fun atRight() = edges()?.let { it.right <= width + 1f } ?: true

    private var glide: android.animation.ValueAnimator? = null

    /** Moves a zoomed page by (dx, dy) screen pixels, smoothly, stopping at its edges. */
    fun panSmooth(dx: Float, dy: Float) {
        glide?.cancel()
        var done = 0f
        glide = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                val step = f - done
                done = f
                m.postTranslate(dx * step, dy * step)
                apply()
            }
            start()
        }
    }

    /** Keep the picture centred while smaller than the view, and its edges on screen when bigger. */
    private fun apply() {
        val d = drawable ?: return
        val r = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        m.mapRect(r)
        val dx = when {
            r.width() <= width -> (width - r.width()) / 2f - r.left
            r.left > slack -> slack - r.left
            r.right < width - slack -> width - slack - r.right
            else -> 0f
        }
        val dy = when {
            r.height() <= height -> (height - r.height()) / 2f - r.top
            r.top > slack -> slack - r.top
            r.bottom < height - slack -> height - slack - r.bottom
            else -> 0f
        }
        m.postTranslate(dx, dy)
        imageMatrix = m
        onMoved?.invoke()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                pinched = false
            }
            MotionEvent.ACTION_UP -> if (!pinched && !isZoomed()) swipe(event.x - downX, event.y - downY)
        }
        scaleDetector.onTouchEvent(event)
        gestures.onTouchEvent(event)
        parent?.requestDisallowInterceptTouchEvent(isZoomed())
        return true
    }
}
