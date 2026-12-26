package com.saudi.privatevault

import android.content.Context
import kotlin.math.hypot
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.view.HapticFeedbackConstants
import android.util.AttributeSet
import android.view.MotionEvent

/**
 * A PDF page that can be written on, like a notes app: pen, highlighter,
 * shapes, text and an eraser over the page, drawn in page coordinates so
 * marks follow zoom and panning.
 *
 * With a stylus (S Pen), the pen writes and fingers keep turning pages and
 * zooming; the pen's side button erases. Without one, a finger writes and two
 * fingers zoom and pan.
 */
class AnnotatedPageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ZoomImageView(context, attrs) {

    var tool = Tool.HAND
        set(v) { if (v != field) chain = null; field = v }
    var penStyle = 0
    var color = MarkPainter.INK[0]
    /** Line thickness for the pen, highlighter and shapes, as a fraction of the page width. */
    var size = 0.0038f

    /** Text size, as a fraction of the page width. */
    var textSize = 0.028f

    /** Highlights get rounded ends. */
    var roundMarker = true

    /** The highlighter draws a straight band, level with the line of text, unless set free. */
    var straightMarker = true

    /** False once a stylus has been seen: then only the stylus writes. */
    var fingerDraws = true

    /** The marks of the page shown; set by the reader when the page changes. */
    var marks: MutableList<Mark> = mutableListOf()
        set(value) {
            field = value
            current = null
            selected = null
            invalidate()
        }

    /** Nothing of its own to show: a clear sheet over a page of words or a map. Its marks are fractions of its width both ways. */
    var flat = false
    /** Widths on a sheet as wide as the screen are no thicker than on a page. */
    val sizeK get() = if (flat && width > 0) minOf(1f, dpx(620f) / width) else 1f
    /** The eraser passed here; for what else lies under the sheet. */
    var onRub: ((Float, Float) -> Unit)? = null
    /** Whether a highlight lies on something dark, and is drawn as light over it. */
    var glowAt: ((Mark) -> Boolean)? = null
    /** A pen held over the sheet is held over the words under it. */
    override fun onHoverEvent(e: MotionEvent) = if (flat) false else super.onHoverEvent(e)
    /** Over a page that scrolls by itself: the touches of a finger that does not write, for the page under the sheet. */
    var passFinger: ((MotionEvent) -> Unit)? = null
    /** The edge of a ruler lying by a point of this view (x, y, x, y): a stroke begun there runs along it. */
    var guide: ((Float, Float) -> FloatArray?)? = null
    /** How wide one page is on this view now. */
    fun span() = pageW() * scaleNow()
    override fun onMeasure(w: Int, h: Int) = if (flat) setMeasuredDimension(MeasureSpec.getSize(w), if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else 0) else super.onMeasure(w, h)

    // ---- the open pages of a book, all in one picture ----

    /** How many pages wide the picture is, how many of them there are, and which one is written on. */
    var per = 1; private set
    private var leaves = 1
    var side = 0; private set
    /** What is written on, and the ribbon of, the page so many to the right of the first. */
    var marksAt: (Int) -> List<Mark> = { emptyList() }
    var ribbonAt: (Int) -> Int? = { null }
    /** The pen or the finger came down on another of the pages. */
    var onSide: ((Int) -> Unit)? = null
    fun lay(per: Int, leaves: Int, side: Int) { this.per = per; this.leaves = leaves; this.side = side.coerceIn(0, per - 1); invalidate() }
    /** The same pages drawn sharper. */
    fun sharpen(b: android.graphics.Bitmap) = swapBitmap(b)
    /** Which page a point of the picture is on. */
    fun leafAt(x: Float) = (x / pageW()).toInt().coerceIn(0, leaves - 1)
    /** The page's own place in the picture, in the picture's points. */
    private val shift get() = side * pageW()
    private fun onScreen(p: FloatArray) { p[0] += shift; imageMatrix.mapPoints(p) }
    private val fold = Paint()

    /** A mark was added or removed: [undo] puts it back the other way. */
    var onEdit: ((Edit) -> Unit)? = null
    var onStylusSeen: (() -> Unit)? = null

    /** The text tool was tapped at this page point (fractions). */
    var onTextAt: ((Float, Float) -> Unit)? = null

    /** The letters of the page shown, for selecting text with a long press; null until read. */
    var letters: List<PdfLinks.CharBox>? = null
        set(value) {
            field = value
            clearSelection()
            showFound()
        }

    /** Words searched for: shown on each page they are on, as a selection. */
    var find: String? = null
        set(value) {
            field = value
            clearSelection()
            showFound()
        }

    private fun showFound() {
        val q = find?.filterNot { it.isWhitespace() }?.lowercase() ?: return
        val ls = letters ?: return
        if (q.isEmpty()) return
        val sb = StringBuilder()
        val owner = ArrayList<Int>()
        ls.forEachIndexed { i, c -> for (ch in c.ch.lowercase()) { sb.append(ch); owner.add(i) } }
        val at = sb.indexOf(q)
        if (at < 0) return
        selFrom = owner[at]
        selTo = owner[at + q.length - 1]
        invalidate()
    }

    /** The aircraft on a georeferenced chart: x, y as page fractions and the track in degrees; null to hide. */
    var ownship: FloatArray? = null
        set(v) { field = v; invalidate() }
    private val shipFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF00E5FF.toInt() }
    private val shipEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt(); style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }

    /** Other aircraft on a georeferenced chart: x, y (page fractions), track, and a label each. */
    var traffic: List<Pair<FloatArray, String>> = emptyList()
        set(v) { field = v; invalidate() }
    private val tfFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFB020.toInt() }
    private val tfText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF111111.toInt(); isFakeBoldText = true }
    private val tfHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEEFFFFFF.toInt(); style = Paint.Style.STROKE; isFakeBoldText = true }

    private fun drawTraffic(c: Canvas) {
        val d = resources.displayMetrics.density
        for ((o, label) in traffic) {
            if (o[0] < -0.05f || o[0] > 1.05f || o[1] < -0.05f || o[1] > 1.05f) continue
            val p = floatArrayOf(o[0] * pageW(), o[1] * pageH())
            onScreen(p)
            val r = 9 * d
            c.save(); c.translate(p[0], p[1]); c.rotate(o[2])
            val path = android.graphics.Path().apply { moveTo(0f, -r); lineTo(r * 0.7f, r * 0.7f); lineTo(0f, r * 0.3f); lineTo(-r * 0.7f, r * 0.7f); close() }
            shipEdge.strokeWidth = 2f * d
            c.drawPath(path, shipEdge); c.drawPath(path, tfFill)
            c.restore()
            tfText.textSize = 11 * d; tfHalo.textSize = 11 * d; tfHalo.strokeWidth = 3 * d
            label.split('\n').forEachIndexed { i, s ->
                c.drawText(s, p[0] + 11 * d, p[1] - 2 * d + i * 12 * d, tfHalo)
                c.drawText(s, p[0] + 11 * d, p[1] - 2 * d + i * 12 * d, tfText)
            }
        }
    }

    private fun drawOwnship(c: Canvas) {
        drawTraffic(c)
        val o = ownship ?: return
        if (o[0] < -0.05f || o[0] > 1.05f || o[1] < -0.05f || o[1] > 1.05f) return
        val p = floatArrayOf(o[0] * pageW(), o[1] * pageH())
        onScreen(p)
        val d = resources.displayMetrics.density
        val s = 13 * d
        val path = android.graphics.Path().apply {
            moveTo(0f, -s); lineTo(s * 0.18f, -s * 0.2f); lineTo(s, s * 0.25f); lineTo(s, s * 0.45f); lineTo(s * 0.18f, s * 0.2f)
            lineTo(s * 0.15f, s * 0.7f); lineTo(s * 0.45f, s); lineTo(-s * 0.45f, s); lineTo(-s * 0.15f, s * 0.7f)
            lineTo(-s * 0.18f, s * 0.2f); lineTo(-s, s * 0.45f); lineTo(-s, s * 0.25f); lineTo(-s * 0.18f, -s * 0.2f); close()
        }
        c.save()
        c.translate(p[0], p[1])
        if (o.size > 2 && !o[2].isNaN()) c.rotate(o[2])
        shipEdge.strokeWidth = 2.5f * d
        c.drawPath(path, shipEdge); c.drawPath(path, shipFill)
        c.restore()
    }

    /** 💭 Notes pinned to words on this page: each anchor (x, y as page fractions), numbered from 1. */
    var bubbles: List<FloatArray> = emptyList()
        set(v) { field = v; invalidate() }
    /** A tap on a 💭 bubble: its index. */
    var onBubble: ((Int) -> Unit)? = null
    private var bubbleHit = -1
    private val bubbleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2E9BFF.toInt() }
    private val bubbleRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE }
    private val bubbleText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textAlign = Paint.Align.CENTER; isFakeBoldText = true }

    private fun bubbleAt(i: Int): FloatArray? {
        val b = bubbles.getOrNull(i) ?: return null
        val p = floatArrayOf(b[0] * pageW(), b[1] * pageH())
        onScreen(p)
        val d = resources.displayMetrics.density
        // Just above the end of the words, like a speech bubble.
        return floatArrayOf(p[0] + 4 * d, p[1] - 14 * d)
    }

    private fun drawBubbles(c: Canvas) {
        val d = resources.displayMetrics.density
        bubbleRim.strokeWidth = 2 * d; bubbleText.textSize = 12 * d
        for (i in bubbles.indices) {
            val p = bubbleAt(i) ?: continue
            val r = 11 * d
            val tail = android.graphics.Path().apply { moveTo(p[0] - 5 * d, p[1] + r * 0.6f); lineTo(p[0] - 9 * d, p[1] + r + 6 * d); lineTo(p[0] + 2 * d, p[1] + r * 0.8f); close() }
            c.drawPath(tail, bubbleFill)
            c.drawCircle(p[0], p[1], r, bubbleFill)
            c.drawCircle(p[0], p[1], r, bubbleRim)
            c.drawText((i + 1).toString(), p[0], p[1] + 4.3f * d, bubbleText)
        }
    }

    private fun bubbleUnder(x: Float, y: Float): Int {
        val r = 20 * resources.displayMetrics.density
        return bubbles.indices.firstOrNull { i -> bubbleAt(i)?.let { Math.hypot((it[0] - x).toDouble(), (it[1] - y).toDouble()) < r } == true } ?: -1
    }

    /** Where a note on the selected words is pinned: the end of their last line. */
    fun selectionAnchor(): FloatArray? {
        val b = selectionBands()
        if (b.size < 4) return null
        return floatArrayOf(b[b.size - 2], b[b.size - 3])
    }

    /** The top of the words now selected (a fraction of the page), for a read-later mark. */
    fun selectionTop(): Float = letters?.getOrNull(selFrom)?.top ?: 0f

    /** Words were selected: one band per line (l, t, r, b fractions) and the text. */
    var onSelection: ((FloatArray, String) -> Unit)? = null

    /** The ribbon takes the colour of the bookmark's group. */
    var ribbonColor: Int
        get() = ribbonPaint.color
        set(value) {
            ribbonPaint.color = value
            invalidate()
        }

    /** Shows a bookmark ribbon on the page's corner. */
    var bookmarked = false
        set(value) {
            field = value
            invalidate()
        }

    // Text selection: the word first pressed, and the letters now chosen.
    private var selecting = false
    private var anchorFrom = 0
    private var anchorTo = 0
    private var selFrom = -1
    private var selTo = -1
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x553D7BFF; style = Paint.Style.FILL }
    private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE53935.toInt(); style = Paint.Style.FILL }
    private val ribbon = Path()

    init {
        onLongPress = { x, y -> if (!lifted) beginSelection(x, y) }
    }

    sealed class Edit {
        /** When it was made, or last undone: with two pages open the latest one goes first, whichever page it is on. */
        var at = System.nanoTime()
        class Added(val mark: Mark) : Edit()
        class Removed(val removed: List<Pair<Int, Mark>>) : Edit()

        /** Several marks moved together (a lasso), by (dx, dy) page fractions. */
        class Moved(val marks: List<Mark>, val dx: Float, val dy: Float) : Edit()

        /** Moved, resized or recoloured: the points and colour before and after. */
        class Changed(
            val mark: Mark, val before: FloatArray, val after: FloatArray, val colorBefore: Int, val colorAfter: Int,
            val widthBefore: Float = Float.NaN, val widthAfter: Float = Float.NaN,
        ) : Edit()
    }

    /** The mark picked for moving, resizing, recolouring or deleting. */
    var selected: Mark? = null
        set(value) {
            field = value
            if (value == null) lifted = false
            onSelected?.invoke(value)
            invalidate()
        }
    var onSelected: ((Mark?) -> Unit)? = null

    private enum class Drag { NONE, MOVE, HANDLE }

    private var drag = Drag.NONE
    private var handle = -1
    private var lastX = 0f
    private var lastY = 0f
    private var before: FloatArray? = null
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF1E88E5.toInt()
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1E88E5.toInt() }
    private val knobRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }

    private var current: Mark? = null

    /** The points being joined, while the last one is still open to another; what they were before this touch, null when it is the first. */
    private var chain: Mark? = null
    private var joined: FloatArray? = null
    private var joining = false
    private fun unjoin() { if (!joining) return; joining = false; val c = chain ?: return; val b = joined; if (b == null) { marks.remove(c); chain = null } else c.points = b }
    /** Each tap is a point, joined to the one before it; the last one tapped again ends them. */
    private fun join(e: MotionEvent) {
        if (putDown) return
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!toPage(e.x, e.y)) return
                val c = chain?.takeIf { it in marks }; val n = c?.points?.size ?: 0
                if (c != null && hypot((c.points[n - 2] - pt[0]) * pageW(), (c.points[n - 1] - pt[1]) * pageH()) * scaleNow() < dpx(16f)) { chain = null; return }
                joining = true; joined = c?.points
                if (c == null) chain = Mark(Tool.POLY, color, size * sizeK, floatArrayOf(pt[0], pt[1])).also { marks.add(it) } else c.points = c.points + floatArrayOf(pt[0], pt[1])
            }
            MotionEvent.ACTION_MOVE -> if (joining && toPage(e.x, e.y)) chain?.points?.let { it[it.size - 2] = pt[0]; it[it.size - 1] = pt[1] }
            MotionEvent.ACTION_UP -> if (joining) { joining = false; chain?.let { c -> onEdit?.invoke(joined?.let { Edit.Changed(c, it, c.points.copyOf(), c.color, c.color) } ?: Edit.Added(c)) } }
            MotionEvent.ACTION_CANCEL -> unjoin()
        }
    }
    /** The right angle being drawn goes up or down first. */
    private var upright = false

    /** The pen draws straight lines only. */
    var straighten = false

    // A mark held down on is picked up with the pen still in hand: moved, made longer or shorter; a touch beside it puts it down.
    private var lifted = false
    private var putDown = false
    private var pressX = 0f
    private var pressY = 0f
    private val lift = Runnable {
        if (!toPage(pressX, pressY)) return@Runnable
        unjoin(); val x = pt[0]; val y = pt[1]; val m = under(x, y) ?: return@Runnable
        removeCallbacks(snap); current = null; rail = null; navigating = false
        parent?.requestDisallowInterceptTouchEvent(true)
        selected = m; lifted = true; drag = Drag.MOVE; before = m.points.copyOf(); lastX = x; lastY = y
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }
    private fun under(x: Float, y: Float) = marks.lastOrNull { it.tool != Tool.TEXTMARK && MarkPainter.hits(it, x * pageW(), y * pageH(), pageW(), pageH(), dpx(12f) / scaleNow()) }
    /** Whether a touch is on the mark that is picked up, or on one of its ends. */
    private fun holds(m: Mark, x: Float, y: Float) = handleAt(m, x, y) >= 0 ||
        if (m.tool == Tool.RECT || m.tool == Tool.OVAL || m.tool == Tool.TEXT) bodyAt(m, x, y) else MarkPainter.hits(m, x * pageW(), y * pageH(), pageW(), pageH(), dpx(18f) / scaleNow())

    /** The ruler's edge this stroke runs along. */
    private var rail: FloatArray? = null
    private fun along(x: Float, y: Float): FloatArray {
        val r = rail ?: return floatArrayOf(x, y); val dx = r[2] - r[0]; val dy = r[3] - r[1]
        val t = (((x - r[0]) * dx + (y - r[1]) * dy) / maxOf(1f, dx * dx + dy * dy)).coerceIn(0f, 1f)
        return floatArrayOf(r[0] + t * dx, r[1] + t * dy)
    }
    /** A line all but level or upright is exactly so. */
    private fun trued(ax: Float, ay: Float, x: Float, y: Float): Pair<Float, Float> {
        val dx = kotlin.math.abs(x - ax) * pageW(); val dy = kotlin.math.abs(y - ay) * pageH()
        return if (dy < dx * 0.055f) x to ay else if (dx < dy * 0.055f) ax to y else x to y
    }

    /** Neon that fades: what is written is not kept, and is gone four and a half seconds after the pen lifts. */
    var neonFade = false
    private val fading = ArrayList<Pair<Mark, Long>>()

    // Held still at the end of a stroke: the stroke becomes the shape it looks like.
    private var snapped = false
    private var holdX = 0f
    private var holdY = 0f
    private val snap = Runnable {
        val m = current ?: return@Runnable
        if (snapped || !freehand()) return@Runnable
        val shape = ShapeSnap.recognize(currentPoints.toFloatArray(), pageW(), pageH(), m, tool == Tool.HIGHLIGHT) ?: return@Runnable
        val p = shape.points
        if (shape.tool == Tool.LINE || (shape.tool == Tool.HIGHLIGHT && p.size == 4)) trued(p[0], p[1], p[2], p[3]).let { p[2] = it.first; p[3] = it.second }
        // A straight line keeps the look of the pen it was drawn with.
        current = if (shape.tool == Tool.LINE && penStyle != 0) Mark(Tool.PEN, shape.color, shape.width, p, pen = penStyle) else shape
        snapped = true
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }
    private fun holdSoon(x: Float, y: Float) {
        holdX = x; holdY = y
        removeCallbacks(snap)
        postDelayed(snap, 480)
    }

    // The lasso of the select tool, and the marks it caught (moved together).
    private var lasso: ArrayList<Float>? = null
    private var group: List<Mark> = emptyList()
    private var groupDx = 0f
    private var groupDy = 0f
    private var movingGroup = false
    private val lassoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF1E88E5.toInt()
    }
    private val lassoFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x221E88E5; style = Paint.Style.FILL }

    private fun groupBounds(): android.graphics.RectF? {
        if (group.isEmpty()) return null
        val r = android.graphics.RectF(MarkPainter.bounds(group[0], pageW(), pageH()))
        for (m in group.drop(1)) r.union(MarkPainter.bounds(m, pageW(), pageH()))
        return r
    }

    /** The marks the lasso goes round: by the middle of each. */
    private fun inLasso(poly: FloatArray, x: Float, y: Float): Boolean {
        var inside = false
        var j = poly.size - 2
        var i = 0
        while (i < poly.size) {
            val xi = poly[i]; val yi = poly[i + 1]; val xj = poly[j]; val yj = poly[j + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i; i += 2
        }
        return inside
    }

    fun hasGroup() = group.isNotEmpty()
    val groupSize get() = group.size
    fun clearGroup() { group = emptyList(); lasso = null; invalidate() }
    fun deleteGroup() {
        if (group.isEmpty()) return
        val removed = group.map { marks.indexOf(it) to it }.filter { it.first >= 0 }.sortedBy { it.first }
        for ((_, m) in removed.asReversed()) marks.remove(m)
        group = emptyList()
        onEdit?.invoke(Edit.Removed(removed))
        invalidate()
    }
    var onGroup: ((Int) -> Unit)? = null
    private var currentPoints = ArrayList<Float>()
    private var erased = ArrayList<Pair<Int, Mark>>()
    private var navigating = false
    private var stylusSeen = false
    private val inverse = Matrix()
    private val pt = FloatArray(2)

    private fun pageW() = if (flat) width.toFloat() else (drawable?.intrinsicWidth?.toFloat() ?: 0f) / per
    private fun pageH() = if (flat) width.toFloat() else drawable?.intrinsicHeight?.toFloat() ?: 0f

    /** Screen point to page fractions; false while no page is shown. */
    /** Where the last place touched is across the page, also beyond the fold. */
    private var past = 0f
    /** The end of a straight line from a place on the page to the last one touched: cut at the fold, not bent there. */
    private fun reach(ax: Float, ay: Float): Pair<Float, Float> {
        val (x, y) = if (rail != null) past to pt[1] else trued(ax, ay, past, pt[1])
        if (per == 1 || x in 0f..1f || x == ax) return x to y
        val edge = if (x < 0f) 0f else 1f
        return edge to ay + (y - ay) * (edge - ax) / (x - ax)
    }

    private fun toPage(x: Float, y: Float): Boolean {
        val w = pageW()
        val h = pageH()
        if (w <= 0f || h <= 0f || !imageMatrix.invert(inverse)) return false
        pt[0] = x
        pt[1] = y
        inverse.mapPoints(pt)
        pt[0] = pt[0] / w - side
        // A line drawn past the fold ends at it: each page keeps its own.
        past = pt[0]
        if (per > 1) pt[0] = pt[0].coerceIn(0f, 1f)
        pt[1] = pt[1] / h
        return true
    }

    private fun scaleNow(): Float {
        val v = FloatArray(9)
        imageMatrix.getValues(v)
        return v[Matrix.MSCALE_X].takeIf { it > 0f } ?: 1f
    }

    override fun onDraw(canvas: Canvas) {
        val w = pageW()
        val h = pageH()
        if (w <= 0f || h <= 0f) return
        if (!flat) {
            val paper = paperRect() ?: return
            if (leaves < per) paper.right = paper.left + paper.width() * leaves / per
            drawShadow(canvas, paper)
            canvas.save(); canvas.clipRect(paper); super.onDraw(canvas); canvas.restore()
        }
        canvas.save()
        canvas.concat(imageMatrix)
        if (per > 1) for (i in 0 until leaves) { canvas.save(); canvas.translate(i * w, 0f)
            if (i != side) { canvas.clipRect(0f, 0f, w, h); for (m in marksAt(i)) MarkPainter.draw(canvas, m, w, h) }
            ribbonAt(i)?.let { BookView.drawRibbon(canvas, it, w) }; canvas.restore() }
        if (per > 1 && leaves > 1) BookView.drawFold(canvas, fold, w, h)
        canvas.translate(shift, 0f)
        for (m in marks) MarkPainter.draw(canvas, m, w, h, glowAt?.invoke(m) == true)
        current?.let { MarkPainter.draw(canvas, it, w, h, glowAt?.invoke(it) == true) }
        if (fading.isNotEmpty()) {
            val now = System.currentTimeMillis()
            fading.removeAll { now - it.second > 4500 }
            for ((m, t) in fading) {
                val age = now - t
                val a = if (age < 3000) 255 else (255 * (1f - (age - 3000) / 1500f)).toInt().coerceIn(0, 255)
                canvas.saveLayerAlpha(null, a)
                MarkPainter.draw(canvas, m, w, h)
                canvas.restore()
            }
            postInvalidateOnAnimation()
        }
        selected?.let { drawSelected(canvas, it, w, h) }
        lasso?.let { l ->
            if (l.size >= 4) {
                val path = android.graphics.Path()
                path.moveTo(l[0] * w, l[1] * h)
                var k = 2
                while (k + 1 < l.size) { path.lineTo(l[k] * w, l[k + 1] * h); k += 2 }
                path.close()
                val sc = scaleNow()
                lassoPaint.strokeWidth = dpx(1.5f) / sc
                lassoPaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(dpx(6f) / sc, dpx(4f) / sc), 0f)
                canvas.drawPath(path, lassoFill)
                canvas.drawPath(path, lassoPaint)
            }
        }
        groupBounds()?.let { r ->
            val sc = scaleNow()
            r.inset(-dpx(8f) / sc, -dpx(8f) / sc)
            dash.strokeWidth = dpx(1.5f) / sc
            dash.pathEffect = android.graphics.DashPathEffect(floatArrayOf(dpx(5f) / sc, dpx(4f) / sc), 0f)
            canvas.drawRect(r, lassoFill)
            canvas.drawRect(r, dash)
        }
        val bands = selectionBands()
        var i = 0
        while (i + 3 < bands.size) {
            canvas.drawRect(bands[i] * w, bands[i + 1] * h, bands[i + 2] * w, bands[i + 3] * h, selPaint)
            i += 4
        }
        canvas.restore()
        if (bookmarked && per == 1) drawRibbon(canvas, w)
        if (bubbles.isNotEmpty()) drawBubbles(canvas)
        drawOwnship(canvas)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // A 💭 bubble takes its own tap.
        if (bubbles.isNotEmpty()) when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { bubbleHit = bubbleUnder(event.x, event.y); if (bubbleHit >= 0) return true }
            MotionEvent.ACTION_MOVE -> if (bubbleHit >= 0) return true
            MotionEvent.ACTION_UP -> if (bubbleHit >= 0) { val i = bubbleHit; bubbleHit = -1; onBubble?.invoke(i); return true }
            MotionEvent.ACTION_CANCEL -> bubbleHit = -1
        }
        if (selecting) return extendSelection(event)
        if (per > 1 && event.actionMasked == MotionEvent.ACTION_DOWN && imageMatrix.invert(inverse)) {
            pt[0] = event.x; pt[1] = event.y; inverse.mapPoints(pt); val i = leafAt(pt[0]); if (i != side) onSide?.invoke(i)
        }
        val type = event.getToolType(0)
        val stylus = type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER
        if (stylus && !stylusSeen) {
            stylusSeen = true
            fingerDraws = false
            onStylusSeen?.invoke()
        }
        // The pen's side button erases even with the hand tool in use.
        var writing = (tool != Tool.HAND && (stylus || fingerDraws)) || Stylus.erasing(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(lift); putDown = false; pressX = event.x; pressY = event.y
                // The finger moves what is picked up, also where only the pen writes; beside it, it puts it down.
                if (lifted && !writing && toPage(event.x, event.y)) { if (selected?.let { holds(it, pt[0], pt[1]) } == true) writing = true else selected = null }
                navigating = !writing
                if (tool != Tool.HAND && tool != Tool.SELECT && tool != Tool.ERASER && !neonFade && !lifted && !Stylus.erasing(event) &&
                    toPage(event.x, event.y) && under(pt[0], pt[1]) != null) postDelayed(lift, 380)
            }
            MotionEvent.ACTION_MOVE -> if (hypot(event.x - pressX, event.y - pressY) > dpx(8f)) removeCallbacks(lift)
            else -> removeCallbacks(lift)
        }
        // A second finger while writing with a finger means zoom or pan instead.
        if (!navigating && !stylus && event.pointerCount > 1) {
            current = null; unjoin()
            restoreErased()
            navigating = true
            invalidate()
        }
        // Over a page of words the finger that does not write moves the page under the sheet.
        if (navigating && flat) { parent?.requestDisallowInterceptTouchEvent(false); if (tool != Tool.HAND) passFinger?.invoke(event); return tool != Tool.HAND }
        if (navigating) return super.onTouchEvent(event)

        val erasing = tool == Tool.ERASER || Stylus.erasing(event)
        parent?.requestDisallowInterceptTouchEvent(true)
        if (grab(event, erasing)) {
            invalidate()
            return true
        }
        if (tool == Tool.POLY && !erasing) { join(event); invalidate(); return true }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                rail = if (!erasing && (tool == Tool.PEN || tool == Tool.HIGHLIGHT)) guide?.invoke(event.x, event.y) else null
                if (!along(event.x, event.y).let { toPage(it[0], it[1]) }) return true
                if (erasing) {
                    erased = ArrayList()
                    eraseAt(event.x, event.y)
                } else if (tool == Tool.TEXT) {
                    // Placed on lift, so a small slip of the finger does not matter.
                } else {
                    currentPoints = arrayListOf(pt[0], pt[1])
                    if (!freehand()) currentPoints.addAll(listOf(pt[0], pt[1]))
                    levelDecided = false
                    levelLocked = false
                    snapped = false
                    current = build()
                    if (freehand()) holdSoon(event.x, event.y)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (erasing) {
                    for (i in 0 until event.historySize) eraseAt(event.getHistoricalX(i), event.getHistoricalY(i))
                    eraseAt(event.x, event.y)
                } else if (current != null && snapped) {
                    // A shape now: it stays as recognised until the finger lifts; a straight line's end goes on with the finger.
                    val m = current!!; val p = m.points
                    if (p.size == 4 && (m.tool == Tool.LINE || m.tool == Tool.PEN || m.tool == Tool.HIGHLIGHT) && hypot(event.x - holdX, event.y - holdY) > dpx(9f) && toPage(event.x, event.y)) {
                        holdX = -1e6f; val (x, y) = reach(p[0], p[1]); p[2] = x; p[3] = y
                    }
                } else if (current != null) {
                    if (freehand() && hypot(event.x - holdX, event.y - holdY) > dpx(7f)) holdSoon(event.x, event.y)
                    if (freehand()) {
                        for (i in 0 until event.historySize) addPoint(event.getHistoricalX(i), event.getHistoricalY(i))
                        addPoint(event.x, event.y)
                    } else if (along(event.x, event.y).let { toPage(it[0], it[1]) }) {
                        currentPoints[2] = pt[0]
                        currentPoints[3] = pt[1]
                        if (rail == null && tool == Tool.HIGHLIGHT) { level(); if (levelDecided && !levelLocked) reach(currentPoints[0], currentPoints[1]).let { currentPoints[2] = it.first; currentPoints[3] = it.second } }
                        else if (tool != Tool.RECT && tool != Tool.OVAL && tool != Tool.CORNER) reach(currentPoints[0], currentPoints[1]).let { currentPoints[2] = it.first; currentPoints[3] = it.second }
                    }
                    current = build()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (erasing) {
                    if (erased.isNotEmpty()) onEdit?.invoke(Edit.Removed(erased))
                    erased = ArrayList()
                } else if (tool == Tool.TEXT) {
                    if (toPage(event.x, event.y)) onTextAt?.invoke(pt[0], pt[1])
                } else {
                    removeCallbacks(snap)
                    // The tap that puts a mark down writes nothing.
                    if (putDown && hypot(event.x - pressX, event.y - pressY) < dpx(10f)) current = null
                    val m = current
                    current = null; rail = null
                    if (m != null && neonFade) {
                        fading.add(m to System.currentTimeMillis())
                    } else if (m != null && worthKeeping(m)) {
                        marks.add(m)
                        onEdit?.invoke(Edit.Added(m))
                        // A new shape stays picked, so it can be moved or resized straight away.
                        if (isShape(tool)) selected = m else if (snapped) { selected = m; lifted = true }
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(snap)
                current = null
                restoreErased()
            }
        }
        invalidate()
        return true
    }

    private fun freehand() = rail == null && ((tool == Tool.PEN && !straighten && penStyle != PenStyle.DOUBLE.ordinal) || (tool == Tool.HIGHLIGHT && !straightMarker))

    // Whether this highlight is held level: decided once, after the first stretch of
    // the drag, so the band does not jump between level and slanted while moving.
    private var levelDecided = false
    private var levelLocked = false

    /** A highlight dragged roughly along a line of text lies exactly along it. */
    private fun level() {
        val s = scaleNow()
        val dx = (currentPoints[2] - currentPoints[0]) * pageW() * s
        val dy = (currentPoints[3] - currentPoints[1]) * pageH() * s
        if (!levelDecided) {
            // Until the finger has gone a little way, keep the band level.
            if (dx * dx + dy * dy < dpx(28f) * dpx(28f)) {
                currentPoints[3] = currentPoints[1]
                return
            }
            levelDecided = true
            levelLocked = kotlin.math.abs(dy) < kotlin.math.abs(dx) * 0.36f
        }
        if (levelLocked) currentPoints[3] = currentPoints[1]
    }

    // ---- picking, moving and resizing ----

    private fun isShape(t: Tool) = t == Tool.LINE || t == Tool.ARROW || t == Tool.RECT || t == Tool.OVAL || t == Tool.CORNER

    /** Handles of a picked shape, as page fractions: line ends, or rectangle corners. */
    private fun handles(m: Mark): List<Pair<Float, Float>> {
        val p = m.points
        if (m.tool == Tool.POLY || m.tool == Tool.CORNER) return List(p.size / 2) { p[2 * it] to p[2 * it + 1] }
        if (p.size < 4) return emptyList()
        return when (m.tool) {
            Tool.LINE, Tool.ARROW -> listOf(p[0] to p[1], p[2] to p[3])
            Tool.RECT, Tool.OVAL -> listOf(p[0] to p[1], p[2] to p[1], p[2] to p[3], p[0] to p[3])
            // A straight highlight: its two ends, to lengthen or shorten it.
            Tool.HIGHLIGHT, Tool.PEN -> if (p.size == 4) listOf(p[0] to p[1], p[2] to p[3]) else box(p).let { r -> listOf(r[0] to r[1], r[2] to r[1], r[2] to r[3], r[0] to r[3]) }
            else -> emptyList()
        }
    }

    /** The smallest box round what was written: left, top, right, bottom. */
    private fun box(p: FloatArray): FloatArray {
        val r = floatArrayOf(p[0], p[1], p[0], p[1]); var i = 0
        while (i + 1 < p.size) { r[0] = minOf(r[0], p[i]); r[1] = minOf(r[1], p[i + 1]); r[2] = maxOf(r[2], p[i]); r[3] = maxOf(r[3], p[i + 1]); i += 2 }
        return r
    }
    private fun lineLike(m: Mark) = m.points.size == 4 && (m.tool == Tool.LINE || m.tool == Tool.ARROW || m.tool == Tool.HIGHLIGHT || m.tool == Tool.PEN)
    /** One end, or one corner, taken to another place. */
    private fun pull(m: Mark, x: Float, y: Float) {
        val p = m.points
        if (m.tool == Tool.POLY || m.tool == Tool.CORNER) { p[2 * handle] = x; p[2 * handle + 1] = y; return }
        if (lineLike(m)) { val o = if (handle == 0) 2 else 0; val (a, b) = reach(p[o], p[o + 1]); p[2 - o] = a; p[3 - o] = b; return }
        if (m.tool == Tool.PEN || m.tool == Tool.HIGHLIGHT) {
            // Handwriting grows and shrinks whole, from the corner across.
            val was = before ?: return; val r = box(was); val left = handle == 0 || handle == 3; val top = handle < 2
            val ox = if (left) r[2] else r[0]; val oy = if (top) r[3] else r[1]
            val ux = ((if (left) r[0] else r[2]) - ox) * pageW(); val uy = ((if (top) r[1] else r[3]) - oy) * pageH(); val l2 = ux * ux + uy * uy
            if (l2 < 1f) return
            val k = (((x - ox) * pageW() * ux + (y - oy) * pageH() * uy) / l2).coerceIn(0.1f, 12f)
            var i = 0; while (i + 1 < p.size) { p[i] = ox + (was[i] - ox) * k; p[i + 1] = oy + (was[i + 1] - oy) * k; i += 2 }
            return
        }
        if (handle == 0 || handle == 3) p[0] = x else p[2] = x
        if (handle < 2) p[1] = y else p[3] = y
    }

    private fun dpx(v: Float) = v * resources.displayMetrics.density

    private fun handleAt(m: Mark, x: Float, y: Float): Int {
        val s = scaleNow()
        for ((i, hp) in handles(m).withIndex()) {
            val dx = (hp.first - x) * pageW() * s
            val dy = (hp.second - y) * pageH() * s
            if (dx * dx + dy * dy < dpx(26f) * dpx(26f)) return i
        }
        return -1
    }

    private fun bodyAt(m: Mark, x: Float, y: Float): Boolean {
        val w = pageW()
        val h = pageH()
        val slack = dpx(14f) / scaleNow()
        val r = MarkPainter.bounds(m, w, h)
        r.inset(-slack, -slack)
        return r.contains(x * w, y * h)
    }

    /**
     * The select tool, and the shape tools on a picked shape: drag a handle to
     * resize, the body to move. False to let the tool draw as usual.
     */
    private fun grab(event: MotionEvent, erasing: Boolean): Boolean {
        if (erasing) return false
        val picking = tool == Tool.SELECT || isShape(tool) || lifted
        if (!picking) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN && selected != null) selected = null
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!toPage(event.x, event.y)) return true
                val x = pt[0]
                val y = pt[1]
                lastX = x
                lastY = y
                drag = Drag.NONE
                val sel = selected
                if (sel != null) {
                    handle = handleAt(sel, x, y)
                    if (handle >= 0) drag = Drag.HANDLE else if (if (lifted) holds(sel, x, y) else bodyAt(sel, x, y)) drag = Drag.MOVE
                    // Beside it: it is put down, and the pen writes on.
                    if (lifted && drag == Drag.NONE) { selected = null; putDown = true; if (tool != Tool.SELECT) return false }
                }
                // Inside the lassoed marks: move them all.
                if (tool == Tool.SELECT && group.isNotEmpty()) {
                    val r = groupBounds()
                    if (r != null && r.apply { inset(-dpx(14f) / scaleNow(), -dpx(14f) / scaleNow()) }.contains(x * pageW(), y * pageH())) {
                        movingGroup = true; groupDx = 0f; groupDy = 0f
                        return true
                    }
                    group = emptyList()
                    onGroup?.invoke(0)
                }
                if (drag == Drag.NONE && tool == Tool.SELECT) {
                    val hit = marks.lastOrNull { MarkPainter.hits(it, x * pageW(), y * pageH(), pageW(), pageH(), dpx(14f) / scaleNow()) }
                        ?: marks.lastOrNull { bodyAt(it, x, y) }
                    selected = hit
                    if (hit != null) drag = Drag.MOVE
                }
                if (drag != Drag.NONE) {
                    before = selected?.points?.copyOf()
                    return true
                }
                if (tool != Tool.SELECT) selected = null
                // On nothing: draw a lasso round what to pick.
                if (tool == Tool.SELECT) lasso = arrayListOf(x, y)
                return tool == Tool.SELECT
            }
            MotionEvent.ACTION_MOVE -> {
                if (movingGroup) {
                    if (!toPage(event.x, event.y)) return true
                    val dx = pt[0] - lastX; val dy = pt[1] - lastY
                    for (m in group) { var i = 0; while (i + 1 < m.points.size) { m.points[i] += dx; m.points[i + 1] += dy; i += 2 } }
                    groupDx += dx; groupDy += dy
                    lastX = pt[0]; lastY = pt[1]
                    return true
                }
                lasso?.let { l -> if (toPage(event.x, event.y)) { l.add(pt[0]); l.add(pt[1]) }; return true }
                if (drag == Drag.NONE) return tool == Tool.SELECT
                val m = selected ?: return true
                if (!toPage(event.x, event.y)) return true
                val x = pt[0]
                val y = pt[1]
                val p = m.points
                if (drag == Drag.MOVE) {
                    val dx = x - lastX
                    val dy = y - lastY
                    var i = 0
                    while (i + 1 < p.size) {
                        p[i] += dx
                        p[i + 1] += dy
                        i += 2
                    }
                } else {
                    pull(m, x, y)
                }
                lastX = x
                lastY = y
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (movingGroup) {
                    movingGroup = false
                    if (groupDx != 0f || groupDy != 0f) onEdit?.invoke(Edit.Moved(group, groupDx, groupDy))
                    return true
                }
                lasso?.let { l ->
                    lasso = null
                    val poly = l.toFloatArray()
                    if (poly.size >= 6) {
                        val w = pageW(); val h = pageH()
                        group = marks.filter { m -> MarkPainter.bounds(m, w, h).let { r -> inLasso(poly, r.centerX() / w, r.centerY() / h) } }
                        if (group.size == 1) { selected = group[0]; group = emptyList() }
                        onGroup?.invoke(group.size)
                    }
                    return true
                }
                if (drag == Drag.NONE) return tool == Tool.SELECT
                val m = selected
                val b = before
                if (m != null && b != null && !b.contentEquals(m.points)) {
                    onEdit?.invoke(Edit.Changed(m, b, m.points.copyOf(), m.color, m.color))
                }
                drag = Drag.NONE
                before = null
                return true
            }
        }
        return drag != Drag.NONE
    }

    private fun drawSelected(canvas: Canvas, m: Mark, w: Float, h: Float) {
        val s = scaleNow()
        if (lineLike(m)) {
            // Along the line itself, so that nothing near it is covered.
            dash.pathEffect = null; dash.alpha = 0x46; dash.strokeCap = Paint.Cap.ROUND; dash.strokeWidth = m.width * w + dpx(9f) / s
            canvas.drawLine(m.points[0] * w, m.points[1] * h, m.points[2] * w, m.points[3] * h, dash); dash.alpha = 0xFF
        } else {
            val r = MarkPainter.bounds(m, w, h)
            r.inset(-dpx(6f) / s, -dpx(6f) / s)
            dash.strokeWidth = dpx(1.5f) / s
            dash.pathEffect = android.graphics.DashPathEffect(floatArrayOf(dpx(5f) / s, dpx(4f) / s), 0f)
            canvas.drawRect(r, dash)
        }
        for ((hx, hy) in handles(m)) {
            canvas.drawCircle(hx * w, hy * h, dpx(8f) / s, knobRing)
            canvas.drawCircle(hx * w, hy * h, dpx(6f) / s, knob)
        }
    }

    fun recolorSelected(color: Int) {
        val m = selected ?: return
        if (m.color == color) return
        val old = m.color
        m.color = color
        onEdit?.invoke(Edit.Changed(m, m.points.copyOf(), m.points.copyOf(), old, color))
        invalidate()
    }

    fun deleteSelected() {
        val m = selected ?: return
        val i = marks.indexOf(m)
        if (i < 0) return
        marks.removeAt(i)
        selected = null
        onEdit?.invoke(Edit.Removed(listOf(i to m)))
    }

    private fun addPoint(x: Float, y: Float) {
        if (!toPage(x, y)) return
        val n = currentPoints.size
        // Skip points closer than about a pixel on screen.
        val minStep = 1.2f / (scaleNow() * pageW())
        if (n >= 2 && kotlin.math.abs(currentPoints[n - 2] - pt[0]) < minStep &&
            kotlin.math.abs(currentPoints[n - 1] - pt[1]) < minStep
        ) return
        currentPoints.add(pt[0])
        currentPoints.add(pt[1])
    }

    private fun build(): Mark {
        val p = currentPoints.toFloatArray(); var t = tool
        if (t == Tool.PEN && !freehand() && p.size == 4) {
            // A tap with the straight pen is still a dot.
            if (hypot((p[2] - p[0]) * pageW(), (p[3] - p[1]) * pageH()) * scaleNow() < dpx(5f)) { p[2] = p[0]; p[3] = p[1] } else if (penStyle == 0) t = Tool.LINE
        }
        if (t == Tool.CORNER && p.size == 4) {
            // Along and then down, or down and then along: the way the hand sets off.
            val dx = kotlin.math.abs(p[2] - p[0]) * pageW() * scaleNow(); val dy = kotlin.math.abs(p[3] - p[1]) * pageH() * scaleNow()
            if (hypot(dx, dy) < dpx(24f)) upright = dy > dx
            return Mark(t, color, size * sizeK, if (upright) floatArrayOf(p[0], p[1], p[0], p[3], p[2], p[3]) else floatArrayOf(p[0], p[1], p[2], p[1], p[2], p[3]))
        }
        return Mark(t, color, size * sizeK, p, round = tool == Tool.HIGHLIGHT && roundMarker, pen = if (t == Tool.PEN) penStyle else 0)
    }

    /** A new thickness for the picked mark (a highlight, line or shape), undoable. */
    fun resizeSelected(w: Float, record: Boolean) {
        val m = selected ?: return
        val old = m.width
        m.width = w
        if (record) onEdit?.invoke(Edit.Changed(m, m.points.copyOf(), m.points.copyOf(), m.color, m.color, startWidth ?: old, w))
        startWidth = if (record) null else (startWidth ?: old)
        invalidate()
    }

    private var startWidth: Float? = null

    /** A shape needs some size; a pen dot is fine. */
    private fun worthKeeping(m: Mark): Boolean {
        if (m.tool == Tool.PEN || m.tool == Tool.HIGHLIGHT) return m.points.size >= 2
        val p = m.points
        return kotlin.math.hypot((p[p.size - 2] - p[0]) * pageW(), (p[p.size - 1] - p[1]) * pageH()) * scaleNow() > 12f
    }

    private fun eraseAt(x: Float, y: Float) {
        onRub?.invoke(x, y)
        if (!toPage(x, y)) return
        val w = pageW()
        val h = pageH()
        val slack = 14f / scaleNow()
        val px = pt[0] * w
        val py = pt[1] * h
        var i = marks.size - 1
        while (i >= 0) {
            if (MarkPainter.hits(marks[i], px, py, w, h, slack)) {
                val gone = marks.removeAt(i); erased.add(i to gone)
                // Its frame goes with it.
                if (selected === gone) selected = null
                if (gone in group) group = group - gone
            }
            i--
        }
    }

    private fun restoreErased() {
        for ((index, mark) in erased.asReversed()) marks.add(index.coerceAtMost(marks.size), mark)
        erased = ArrayList()
    }

    // ---- selecting words ----

    private fun pxW() = pageW()
    private fun pxH() = pageH()

    /** The letter under a screen point, or the nearest within a couple of lines. */
    private fun letterAt(x: Float, y: Float): Int {
        val ls = letters ?: return -1
        if (ls.isEmpty() || !toPage(x, y)) return -1
        val px = pt[0]
        val py = pt[1]
        var best = -1
        var bestD = Float.MAX_VALUE
        for ((i, c) in ls.withIndex()) {
            if (px >= c.left && px <= c.right && py >= c.top && py <= c.bottom) return i
            val dx = (if (px < c.left) c.left - px else if (px > c.right) px - c.right else 0f) * pxW()
            val dy = (if (py < c.top) c.top - py else if (py > c.bottom) py - c.bottom else 0f) * pxH()
            val d = dx * dx + dy * dy * 4f
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        val lineH = (ls[best].bottom - ls[best].top) * pxH()
        return if (bestD <= (lineH * 3f) * (lineH * 3f)) best else -1
    }

    private fun sameLine(a: PdfLinks.CharBox, b: PdfLinks.CharBox) =
        kotlin.math.abs(a.top - b.top) * pxH() < (a.bottom - a.top) * pxH() * 0.5f

    /** Whether a word ends between two neighbouring letters. */
    private fun gapBetween(a: PdfLinks.CharBox, b: PdfLinks.CharBox) =
        !sameLine(a, b) || (b.left - a.right) * pxW() > (a.bottom - a.top) * pxH() * 0.18f

    /** Words are being chosen with the finger down. */
    val choosing get() = selecting
    /** Chooses the word at a point; with the finger lifted already, that word alone. False where there is none. */
    fun choose(x: Float, y: Float, held: Boolean): Boolean {
        beginSelection(x, y); if (!selecting) return false
        if (!held) { selecting = false; onSelection?.invoke(selectionBands(), selectedText()) }
        return true
    }

    private fun beginSelection(x: Float, y: Float) {
        val ls = letters ?: return
        if (tool != Tool.HAND && fingerDraws) return
        val i = letterAt(x, y)
        if (i < 0) return
        var from = i
        var to = i
        while (from > 0 && !gapBetween(ls[from - 1], ls[from])) from--
        while (to < ls.size - 1 && !gapBetween(ls[to], ls[to + 1])) to++
        anchorFrom = from
        anchorTo = to
        selFrom = from
        selTo = to
        selecting = true
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    private fun extendSelection(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val i = letterAt(event.x, event.y)
                if (i >= 0) {
                    if (i < anchorFrom) {
                        selFrom = i
                        selTo = anchorTo
                    } else {
                        selFrom = anchorFrom
                        selTo = maxOf(i, anchorTo)
                    }
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                selecting = false
                val bands = selectionBands()
                if (bands.isNotEmpty()) onSelection?.invoke(bands, selectedText()) else clearSelection()
            }
            MotionEvent.ACTION_CANCEL -> {
                selecting = false
                clearSelection()
            }
        }
        return true
    }

    /** One band per line over the chosen letters. */
    private fun selectionBands(): FloatArray {
        val ls = letters ?: return FloatArray(0)
        if (selFrom < 0 || selTo < selFrom || selTo >= ls.size) return FloatArray(0)
        val out = ArrayList<Float>()
        var l = ls[selFrom].left
        var t = ls[selFrom].top
        var r = ls[selFrom].right
        var b = ls[selFrom].bottom
        for (i in selFrom + 1..selTo) {
            val c = ls[i]
            if (sameLine(ls[i - 1], c)) {
                l = minOf(l, c.left)
                t = minOf(t, c.top)
                r = maxOf(r, c.right)
                b = maxOf(b, c.bottom)
            } else {
                out.addAll(listOf(l, t, r, b))
                l = c.left
                t = c.top
                r = c.right
                b = c.bottom
            }
        }
        out.addAll(listOf(l, t, r, b))
        return out.toFloatArray()
    }

    private fun selectedText(): String {
        val ls = letters ?: return ""
        val sb = StringBuilder()
        for (i in selFrom..selTo) {
            if (i > selFrom) {
                if (!sameLine(ls[i - 1], ls[i])) sb.append('\n') else if (gapBetween(ls[i - 1], ls[i])) sb.append(' ')
            }
            sb.append(ls[i].ch)
        }
        return sb.toString()
    }

    fun clearSelection() {
        selFrom = -1
        selTo = -1
        selecting = false
        invalidate()
    }

    /** Keeps the chosen words as a highlight in the marker colour. */
    fun highlightSelection(color: Int) {
        val bands = selectionBands()
        clearSelection()
        if (bands.isEmpty()) return
        val m = Mark(Tool.TEXTMARK, color, 0f, bands, null, roundMarker)
        marks.add(m)
        onEdit?.invoke(Edit.Added(m))
        invalidate()
    }

    /** A small red ribbon hanging from the page's top corner. */
    private fun drawRibbon(canvas: Canvas, w: Float) {
        val corner = floatArrayOf(w, 0f)
        imageMatrix.mapPoints(corner)
        val d = resources.displayMetrics.density
        val right = minOf(corner[0], width.toFloat()) - 18 * d
        val top = maxOf(corner[1], 0f)
        ribbon.reset()
        ribbon.moveTo(right - 18 * d, top)
        ribbon.lineTo(right, top)
        ribbon.lineTo(right, top + 34 * d)
        ribbon.lineTo(right - 9 * d, top + 26 * d)
        ribbon.lineTo(right - 18 * d, top + 34 * d)
        ribbon.close()
        canvas.drawPath(ribbon, ribbonPaint)
    }

    fun addText(x: Float, y: Float, text: String) {
        val m = Mark(Tool.TEXT, color, textSize * sizeK, floatArrayOf(x, y), text)
        marks.add(m)
        onEdit?.invoke(Edit.Added(m))
        invalidate()
    }
}
