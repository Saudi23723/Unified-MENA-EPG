package com.saudi.privatevault

import android.app.Activity
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider

/** A screen with the pen tray over it: the floating pencil brings the tray out there, when there is something to write on. */
interface PenHost { fun pens(): Boolean }

/** Takes a step back on the marks it was made on. */
fun AnnotatedPageView.Edit.back(list: MutableList<Mark>) { when (this) {
    is AnnotatedPageView.Edit.Added -> list.remove(mark)
    is AnnotatedPageView.Edit.Removed -> for ((i, m) in removed.asReversed()) list.add(i.coerceAtMost(list.size), m)
    is AnnotatedPageView.Edit.Moved -> shift(-dx, -dy)
    is AnnotatedPageView.Edit.Changed -> { mark.points = before.copyOf(); mark.color = colorBefore; if (!widthBefore.isNaN()) mark.width = widthBefore }
} }
/** And makes it again. */
fun AnnotatedPageView.Edit.again(list: MutableList<Mark>) { when (this) {
    is AnnotatedPageView.Edit.Added -> list.add(mark)
    is AnnotatedPageView.Edit.Removed -> for ((_, m) in removed) list.remove(m)
    is AnnotatedPageView.Edit.Moved -> shift(dx, dy)
    is AnnotatedPageView.Edit.Changed -> { mark.points = after.copyOf(); mark.color = colorAfter; if (!widthAfter.isNaN()) mark.width = widthAfter }
} }
private fun AnnotatedPageView.Edit.Moved.shift(x: Float, y: Float) { for (m in marks) { var i = 0; while (i + 1 < m.points.size) { m.points[i] += x; m.points[i + 1] += y; i += 2 } } }

/**
 * The pens of a screen: the tray with its cards, what is picked, and the instruments laid over the page. The same on the
 * reader's pages, over the regulations and over an airport's picture; what is written lies on [page], everything else on [root].
 */
class PenCase(private val act: Activity, val root: FrameLayout, val page: AnnotatedPageView, private val place: String = "") {
    private val pref get() = VaultLock.prefs(act)
    private fun dp(v: Int) = Glass.dp(act, v)
    private fun tint(c: Int) = android.content.res.ColorStateList.valueOf(c)

    /** Whether the pens are out. */
    var active = false; private set
    var tray: PenTray? = null; private set
    private var pickedBar: LinearLayout? = null
    private var pickedCount: TextView? = null
    private var pickedSize: View? = null
    /** Over something dark, where black does not show: the pen's colour there until one is chosen. Kept apart from the one on paper. */
    var night: Int? = null
    private fun colorKey(k: PenTray.Kind) = k.key + (if (night != null) "_night" else "") + "_color"
    var markerColor = pref.getInt("marker_color", MarkPainter.MARKER[0])

    // ---- what the screen adds ----

    /** Where the tray lies until it is put somewhere else, and what of the screen it stays clear of. */
    var usual: () -> PenTray.Edge = { PenTray.Edge.BOTTOM }
    var clear: () -> Rect = { Rect() }
    var onDone: () -> Unit = {}
    /** The tray was laid along an edge. */
    var onDocked: () -> Unit = {}
    var onFinger: (Boolean) -> Unit = {}
    var onNeon: (() -> Unit)? = { use(PenTray.Kind.PEN); page.penStyle = PenStyle.NEON.ordinal; page.neonFade = true; Toast.makeText(act, R.string.neon_fade_on, Toast.LENGTH_LONG).show() }
    /** Everything written here rubbed out at once, where the screen offers it. */
    var onClear: (() -> Unit)? = null
    var onUndo: () -> Unit = { step(done, undone) { it.undo() } }
    var onRedo: () -> Unit = { step(undone, done) { it.redo() } }
    /** Whether there is something to take back, and to bring back. */
    var can: () -> Pair<Boolean, Boolean> = { done.isNotEmpty() to undone.isNotEmpty() }
    /** The view right over which the instruments are laid. */
    var under: View? = null
    /** More on the card of tools: a picture, its name, and what a tap does. */
    class Extra(val icon: Int, val label: Int, val go: () -> Unit)
    var extras: List<Extra> = emptyList()
    /** On a picture with a place on the ground: what the ruler reads between two points of [root], the pixels of a mile, and where north is. */
    var reading: ((FloatArray) -> Pair<String, String>?)? = null
    var mile: (() -> Float)? = null
    var north: () -> Float = { 0f }

    /** What was done, for a screen of one page that leaves it to the pens. */
    class Step(val undo: () -> Unit, val redo: () -> Unit)
    private val done = ArrayDeque<Step>(); private val undone = ArrayDeque<Step>()
    fun did(s: Step) { done.addLast(s); undone.clear(); refreshUndo() }
    /** For a screen of one page: every step on it can be taken back, and [save] is told of each change. */
    fun keep(save: () -> Unit) {
        page.onEdit = { e -> save(); did(Step({ e.back(page.marks); save() }, { e.again(page.marks); save() })) }
        onClear = { if (page.marks.isNotEmpty()) { val e = AnnotatedPageView.Edit.Removed(page.marks.mapIndexed { i, m -> i to m }); page.selected = null; e.again(page.marks); page.invalidate(); page.onEdit?.invoke(e) } }
    }
    /** Another page lies there now: the steps of the one before cannot be taken back on it. */
    fun forget() { done.clear(); undone.clear(); refreshUndo(); showPicked() }
    /** Takes everything of its own off the screen. */
    fun dispose() { close(); tray?.let { root.removeView(it) }; pickedBar?.let { root.removeView(it) }; tray = null; pickedBar = null }
    private fun step(from: ArrayDeque<Step>, to: ArrayDeque<Step>, go: (Step) -> Unit) { val s = from.removeLastOrNull() ?: return; page.selected = null; go(s); to.addLast(s); page.invalidate(); refreshUndo() }

    init {
        page.fingerDraws = pref.getBoolean("finger_draws", true)
        page.onStylusSeen = {
            if (!pref.contains("finger_draws")) Toast.makeText(act, R.string.pen_stylus_found, Toast.LENGTH_LONG).show()
            else page.fingerDraws = pref.getBoolean("finger_draws", false)
            finger(page.fingerDraws)
        }
        page.onTextAt = { x, y -> askText(x, y) }
        page.straightMarker = pref.getBoolean("straight_marker", true)
        page.straighten = pref.getBoolean("pen_straight", false)
        page.roundMarker = pref.getBoolean("round_marker", true)
        page.textSize = pref.getFloat("size_text", 0.028f)
        page.onGroup = { showPicked() }
        page.onSelected = { showPicked() }
        page.guide = { x, y -> edgeBy(x, y) }
        page.tool = Tool.HAND
    }

    fun finger(on: Boolean) { page.fingerDraws = on; pref.edit().putBoolean("finger_draws", on).apply(); onFinger(on) }

    /** The pens come out. */
    fun open() {
        if (active) return
        active = true; tray?.fold(false); dock()
        tray!!.let { it.visibility = View.VISIBLE; it.alpha = 0f; it.animate().alpha(1f).setDuration(200).start() }
        if (form != null) useForm(form!!) else use(kind)
    }
    /** And are put away, the instruments with them. */
    fun close() {
        if (!active) return
        active = false; stamping = false
        page.selected = null; page.clearGroup(); Glass.closePop(root); page.tool = Tool.HAND; page.neonFade = false
        ruler(false); calculator(false); windSide(false); deck.close()
        tray?.visibility = View.GONE; showPicked()
    }

    private fun trayKey() = place + if (root.width > root.height) "tray_wide" else "tray_tall"
    /** The pens on the edge they were last put. */
    fun dock() {
        val t = tray ?: PenTray(act).also { t -> tray = t; root.addView(t)
            t.colorOf = { inkOf(it) }; t.wells = { wells() }
            t.onKind = { k, again, v -> if (again && kind == k && form == null && !stamping) penOptions(k, v) else { use(k); if (again) penOptions(k, v) } }
            t.onColor = { c -> applyColor(if (paintsMarker()) (markerColor and 0xFF000000.toInt()) or (c and 0xFFFFFF) else c, paintsMarker(), page.selected) }
            t.onWheel = { chooseColor(it) }
            t.onShapes = { v -> Glass.pop(root, v, 332) { col, close -> val row = LinearLayout(act).apply { gravity = Gravity.CENTER }
                for ((tool, icon, label) in listOf(Triple(Tool.LINE, R.drawable.ic_tool_line, R.string.pen_line), Triple(Tool.ARROW, R.drawable.ic_tool_arrow, R.string.pen_arrow), Triple(Tool.RECT, R.drawable.ic_tool_rect, R.string.pen_rect), Triple(Tool.OVAL, R.drawable.ic_tool_oval, R.string.pen_oval),
                    Triple(Tool.CORNER, R.drawable.ic_tool_corner, R.string.pen_corner), Triple(Tool.POLY, R.drawable.ic_tool_poly, R.string.pen_join)))
                    row.addView(Glass.button(act, icon, label) { close(); useForm(tool); if (tool == Tool.POLY) Toast.makeText(act, R.string.pen_join_hint, Toast.LENGTH_LONG).show() }.apply { background = Glass.ripple(dp(12).toFloat(), form == tool) }, LinearLayout.LayoutParams(dp(48), dp(48)))
                col.addView(row) } }
            t.onText = { useForm(Tool.TEXT) }
            t.onStraight = { straight(); Toast.makeText(act, if (if (paintsMarker()) page.straightMarker else page.straighten) R.string.pen_straight_on else R.string.pen_straight_off, Toast.LENGTH_SHORT).show() }
            t.onTools = { toolCard(it) }
            t.onUndo = { onUndo() }; t.onRedo = { onRedo() }; t.onDone = { onDone() }; t.onMore = { trayMore(it) }
            t.spot = pref.getString("tray_spot", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 2 }?.toFloatArray()
            t.onSpot = { pref.edit().putString("tray_spot", "${it[0]},${it[1]}").apply() }
            t.onFold = { Glass.closePop(root); onDocked(); showPicked() }
            t.onDock = { e -> pref.edit().putInt(trayKey(), e.ordinal).apply(); onDocked(); showPicked() }
        }
        t.clear = clear()
        t.dock(PenTray.Edge.values().getOrElse(pref.getInt(trayKey(), -1)) { usual() }); refreshTray(); onDocked()
    }

    /** The pen, or the highlighter, draws straight lines only; again, and it writes freely. */
    private fun straight() {
        if (paintsMarker()) { page.straightMarker = !page.straightMarker; pref.edit().putBoolean("straight_marker", page.straightMarker).apply() }
        else { page.straighten = !page.straighten; pref.edit().putBoolean("pen_straight", page.straighten).apply()
            if (page.straighten && form == null && page.tool != Tool.PEN) use(PenTray.Kind.PEN) }
        refreshTray()
    }

    fun refreshUndo() { can().let { tray?.canUndo(it.first, it.second) } }

    private fun trayMore(at: View) = Glass.pop(root, at, 300) { col, close ->
        toggleRow(col, R.string.pen_finger, page.fingerDraws) { finger(it) }
        onNeon?.let { neon -> col.addView(Glass.text(act, act.getString(R.string.qt_neon_t)).apply { background = Glass.ripple(dp(12).toFloat()); setPadding(dp(4), 0, dp(4), 0); setOnClickListener { close(); neon() } }, LinearLayout.LayoutParams(-1, dp(46))) }
        onClear?.let { go -> col.addView(Glass.text(act, act.getString(R.string.pen_clear_all)).apply { background = Glass.ripple(dp(12).toFloat()); setPadding(dp(4), 0, dp(4), 0); setOnClickListener { close(); go() } }, LinearLayout.LayoutParams(-1, dp(46))) }
        col.addView(Glass.text(act, act.getString(R.string.pen_hold_hint), 12.5f, Glass.dim).apply { setPadding(dp(4), dp(6), dp(4), dp(6)) })
    }

    // ---- the instruments, over the page and under the pens ----

    private var plotter: PlotterSheet? = null
    private var calc: View? = null
    private var wind: View? = null
    private val deck by lazy { FlightDeck(act) { refreshTray() } }
    /** Something of the screen's own is in the hand, not a pen. */
    var stamping = false; private set
    fun stamp() { stamping = true; form = null; page.selected = null; page.clearGroup(); page.tool = Tool.HAND; refreshTray() }

    private fun over() = (under?.let { root.indexOfChild(it) } ?: -1).let { if (it < 0) root.childCount else it + 1 }

    private fun toolCard(at: View) = Glass.pop(root, at, 300) { col, close ->
        val all = ArrayList<View>()
        fun tile(icon: Int, label: Int, on: Boolean, tint: Boolean = true, go: () -> Unit) { all += LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = Glass.ripple(dp(14).toFloat(), on); contentDescription = act.getString(label); isSelected = on
            addView(ImageView(act).apply { setImageResource(icon); if (tint) imageTintList = android.content.res.ColorStateList.valueOf(if (on) Glass.ACCENT else Glass.ink) }, LinearLayout.LayoutParams(dp(26), dp(26)))
            addView(Glass.text(act, act.getString(label), 12f).apply { gravity = Gravity.CENTER; setPadding(0, dp(5), 0, 0) })
            setOnClickListener { close(); go(); refreshTray() } } }
        tile(R.drawable.ic_ruler, R.string.tool_ruler, plotter != null) { ruler(plotter == null) }
        tile(R.drawable.ic_tool_disc, R.string.tool_disc, deck.open) { deck.toggle(root, over()) }
        tile(R.drawable.ic_tool_calc, R.string.tool_calc, calc != null) { calculator(calc == null) }
        tile(R.drawable.ic_tool_wind, R.string.tool_wind, wind != null) { windSide(wind == null) }
        for (e in extras) tile(e.icon, e.label, false) { e.go() }
        for (three in all.chunked(3)) col.addView(LinearLayout(act).apply { for (v in three) addView(v, LinearLayout.LayoutParams(0, dp(74), 1f)); repeat(3 - three.size) { addView(View(act), LinearLayout.LayoutParams(0, dp(74), 1f)) } })
        // How big the instruments and their lettering are drawn.
        val size = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(6), dp(4), 0) }
        size.addView(Glass.text(act, act.getString(R.string.tool_size), 14f), LinearLayout.LayoutParams(0, dp(42), 1f))
        for ((t, by) in listOf("−" to 1 / 1.15f, "+" to 1.15f)) size.addView(Glass.text(act, t, 22f).apply { gravity = Gravity.CENTER; background = Glass.ripple(dp(12).toFloat(), true); setOnClickListener { Instrument.resize(act, by); plotter?.invalidate() } },
            LinearLayout.LayoutParams(dp(48), dp(40)).apply { marginStart = dp(6) })
        col.addView(size)
    }

    /** Miles in one width of the page, once the pilot has told the ruler a length; for as long as this page is open. */
    private var pageNm = 0f
    private var lastSpan = 0f
    private val watch = ViewTreeObserver.OnPreDrawListener { val s = if (mile != null) mile!!() else pageSpan(); if (s != lastSpan) { lastSpan = s; plotter?.invalidate() }; true }
    private fun pageSpan(): Float { val p = floatArrayOf(0f, 0f, page.span(), 0f); toRoot().mapPoints(p); return Math.hypot((p[2] - p[0]).toDouble(), (p[3] - p[1]).toDouble()).toFloat() }
    private fun nmPx() = mile?.invoke() ?: if (pageNm > 0) pageSpan() / pageNm else 0f

    private fun ruler(on: Boolean) {
        if (on == (plotter != null)) return
        if (!on) { root.viewTreeObserver.removeOnPreDrawListener(watch); root.removeView(plotter); plotter = null; return }
        Instrument.load(act)
        plotter = PlotterSheet(act, InkSheet(act)).also { v ->
            v.perNm = { nmPx() }; v.north = north
            v.said = { e -> reading?.invoke(e) ?: run {
                val b = Math.round((Math.toDegrees(Math.atan2((e[2] - e[0]).toDouble(), -(e[3] - e[1]).toDouble())) + 360) % 360).toInt(); val px = nmPx()
                val far = if (px > 0) "%.1f NM".format(java.util.Locale.US, Math.hypot((e[2] - e[0]).toDouble(), (e[3] - e[1]).toDouble()) / px) else act.getString(R.string.tool_set_scale)
                fun deg(x: Int) = "%03d°".format(java.util.Locale.US, if (x % 360 == 0) 360 else x % 360)
                "${deg(b)}→ $far" to "${deg(b + 180)}→ $far" } }
            // The pen writes along the ruler; only the finger moves it.
            v.lets = { page.tool != Tool.HAND }
            if (mile == null) v.onTap = { setScale() }
            root.addView(v, over(), FrameLayout.LayoutParams(-1, -1))
        }
        root.viewTreeObserver.addOnPreDrawListener(watch)
    }

    /** The ruler laid on a known distance, told how long it is. */
    private fun setScale() {
        val e = plotter?.ends() ?: return; val len = Math.hypot((e[2] - e[0]).toDouble(), (e[3] - e[1]).toDouble()).toFloat(); if (len < 1f) return
        val field = EditText(act).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL; hint = "NM" }
        MaterialAlertDialogBuilder(act).setTitle(R.string.tool_scale_title).setMessage(R.string.tool_scale_text)
            .setView(FrameLayout(act).apply { setPadding(dp(20), 0, dp(20), 0); addView(field) })
            .setPositiveButton(R.string.ok) { _, _ -> field.text.toString().replace(',', '.').toFloatOrNull()?.takeIf { it > 0 }?.let { pageNm = it * pageSpan() / len; plotter?.invalidate() } }
            .setNeutralButton(R.string.tool_scale_clear) { _, _ -> pageNm = 0f; plotter?.invalidate() }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun calculator(on: Boolean) {
        if (on == (calc != null)) return
        if (!on) { root.removeView(calc); calc = null; return }
        calc = FlightCalc.card(act).also { root.addView(it, over(), FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.LEFT).apply { setMargins(if (tray?.edge == PenTray.Edge.LEFT) tray!!.depth else dp(14), clear().top + dp(70), 0, 0) }) }
    }
    private fun windSide(on: Boolean) {
        if (on == (wind != null)) return
        if (!on) { root.removeView(wind); wind = null; return }
        wind = WindSide(act) { windSide(false); refreshTray() }.also { root.addView(it, over(), FrameLayout.LayoutParams(-1, -1)) }
    }

    /** From the page's view to [root], through whatever it is moved and scaled by. */
    private fun toRoot(): Matrix {
        val m = Matrix(); var v: View = page
        while (v !== root) { m.postConcat(v.matrix); val up = v.parent as? View ?: break; m.postTranslate((v.left - up.scrollX).toFloat(), (v.top - up.scrollY).toFloat()); v = up }
        return m
    }
    /** The ruler's edge that a stroke begun at a point of the page would run along. */
    private fun edgeBy(x: Float, y: Float): FloatArray? {
        val e = plotter?.ends() ?: return null; val m = toRoot(); val q = floatArrayOf(x, y); m.mapPoints(q)
        val dx = e[2] - e[0]; val dy = e[3] - e[1]; val l = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat(); if (l < 1f) return null
        val nx = -dy / l; val ny = dx / l; val off = (q[0] - e[0]) * nx + (q[1] - e[1]) * ny; val t = ((q[0] - e[0]) * dx + (q[1] - e[1]) * dy) / (l * l)
        val half = (Instrument.HALF + 1.5f) * Instrument.size * dp(1); if (Math.abs(off) > half + dp(18) || t < -0.04f || t > 1.04f) return null
        val k = if (off < 0) -half else half; val r = floatArrayOf(e[0] + nx * k, e[1] + ny * k, e[2] + nx * k, e[3] + ny * k)
        val back = Matrix(); if (!m.invert(back)) return null; back.mapPoints(r); return r
    }

    // ---- which pen, how thick, what colour ----

    /** The pen in hand; [form] instead of it while a shape is drawn or text is put down. */
    private var kind = PenTray.Kind.values().getOrElse(pref.getInt("tray_kind", 0)) { PenTray.Kind.PEN }
    private var form: Tool? = null
    private fun inkOf(k: PenTray.Kind) = when (k) {
        PenTray.Kind.MARKER -> markerColor
        PenTray.Kind.PENCIL -> pref.getInt(colorKey(k), if (night != null) 0xFFD1D1D6.toInt() else 0xFF424242.toInt())
        PenTray.Kind.FELT -> pref.getInt(colorKey(k), 0xFFE53935.toInt())
        else -> pref.getInt(colorKey(PenTray.Kind.PEN), night ?: MarkPainter.INK[0])
    }
    /** Whose colour and thickness are being chosen: shapes and text share the pen's. */
    private fun inked() = if (form != null || kind == PenTray.Kind.ERASER || kind == PenTray.Kind.LASSO) PenTray.Kind.PEN else kind
    private fun styleOf(k: PenTray.Kind) = when (k) {
        PenTray.Kind.PENCIL -> PenStyle.PENCIL.ordinal
        PenTray.Kind.FELT -> PenStyle.MARKER.ordinal
        // The pencil and the felt pen lie on the tray themselves.
        else -> pref.getInt("pen_style", 0).let { if (it == PenStyle.PENCIL.ordinal || it == PenStyle.MARKER.ordinal) 0 else it }
    }

    private fun paintsMarker() = page.selected?.let { it.tool == Tool.HIGHLIGHT || it.tool == Tool.TEXTMARK } ?: (inked() == PenTray.Kind.MARKER)
    private fun wells(): List<Int> {
        val base = if (paintsMarker()) listOf(0xFFFFEB3B, 0xFFFFC46B, 0xFFF8A5C2, 0xFFD7A8F0, 0xFF8FD3FF, 0xFF9BE7A8, 0xFFFF9E80) else listOf(if (night != null) 0xFFFFFFFF else 0xFF000000, if (night != null) 0xFF4DA3FF else 0xFF1E6BFF, 0xFFE53935, 0xFF2E9E4F, 0xFFFF9500, 0xFFAF52DE, if (night != null) 0xFFFFEB3B else 0xFF8E8E93)
        val now = (page.selected?.color ?: inkOf(inked())) or 0xFF000000.toInt(); val list = base.map { it.toInt() }
        // The colour in use is always there; one of the pilot's own takes the last place.
        return if (now in list) list else list.dropLast(1) + now
    }
    fun refreshTray() {
        val t = tray ?: return; t.kind = if (form == null && !stamping) kind else null; t.shape = form
        t.neon = styleOf(PenTray.Kind.PEN) == PenStyle.NEON.ordinal; t.color = (page.selected?.color ?: inkOf(inked())) or 0xFF000000.toInt(); t.straight = if (paintsMarker()) page.straightMarker else page.straighten; t.tools = plotter != null || calc != null || wind != null || deck.open; t.paint(); refreshUndo()
    }

    fun use(k: PenTray.Kind) {
        kind = k; form = null; stamping = false; val p = page; p.neonFade = false; p.tool = k.tool
        if (k.tool == Tool.PEN) p.penStyle = styleOf(k)
        if (k != PenTray.Kind.LASSO) { p.selected = null; p.clearGroup() }
        p.color = inkOf(inked()); p.size = pref.getFloat(sizeKey(), usualSize())
        pref.edit().putInt("tray_kind", k.ordinal).apply(); showPicked()
    }
    private fun useForm(t: Tool) { form = t; stamping = false; val p = page; p.neonFade = false; p.tool = t; p.selected = null; p.clearGroup(); p.color = inkOf(PenTray.Kind.PEN); p.size = pref.getFloat("size_pen", MarkPainter.widths(Tool.PEN)[1]); showPicked() }

    /** What can be done with what is picked: its thickness, and away with it. */
    fun showPicked() {
        val m = page.selected; val any = active && (m != null || page.hasGroup())
        val bar = pickedBar ?: LinearLayout(act).also { l -> pickedBar = l
            l.gravity = Gravity.CENTER_VERTICAL; l.background = Glass.pill(act, 22); l.elevation = dp(10).toFloat(); l.setPadding(dp(6), 0, dp(6), 0); l.layoutDirection = View.LAYOUT_DIRECTION_LTR
            pickedCount = Glass.text(act, "", 14f).apply { setPadding(dp(10), 0, dp(4), 0) }; l.addView(pickedCount)
            pickedSize = Glass.button(act, R.drawable.ic_tool_line, R.string.pen_size) { v -> Glass.pop(root, v, 280) { col, _ -> sizeRow(col) } }.also { l.addView(it, LinearLayout.LayoutParams(dp(44), dp(44))) }
            l.addView(Glass.button(act, R.drawable.ic_delete, R.string.pen_delete) { page.deleteSelected(); page.deleteGroup(); showPicked() }.apply { imageTintList = tint(EfbUi.BAD) }, LinearLayout.LayoutParams(dp(44), dp(44)))
            root.addView(l, FrameLayout.LayoutParams(-2, dp(46), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(14) })
        }
        bar.visibility = if (any) View.VISIBLE else View.GONE; (bar.layoutParams as FrameLayout.LayoutParams).let { it.topMargin = clear().top + if (tray?.edge == PenTray.Edge.TOP) tray!!.depth else dp(14); bar.layoutParams = it }
        pickedCount?.visibility = if (page.hasGroup()) View.VISIBLE else View.GONE; pickedCount?.text = "${page.groupSize}"
        pickedSize?.visibility = if (m != null && m.tool != Tool.TEXTMARK) View.VISIBLE else View.GONE
        refreshTray()
    }

    private fun toggleRow(col: LinearLayout, label: Int, on: Boolean, change: (Boolean) -> Unit) = col.addView(com.google.android.material.materialswitch.MaterialSwitch(act).apply {
        text = act.getString(label); isChecked = on; textSize = 15f; setTextColor(Glass.ink); setOnCheckedChangeListener { _, v -> change(v) } }, LinearLayout.LayoutParams(-1, dp(46)))

    /** The pen's own card: how thick, how clear, and how it behaves. */
    private fun penOptions(k: PenTray.Kind, at: View) {
        if (k == PenTray.Kind.ERASER || k == PenTray.Kind.LASSO) return
        val p = page
        Glass.pop(root, at, 290) { col, close ->
            col.addView(Glass.text(act, act.getString(k.label), 16f)); sizeRow(col)
            if (k == PenTray.Kind.PEN) {
                val row = LinearLayout(act).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(4)) }
                for (st in listOf(PenStyle.BALLPOINT, PenStyle.DOUBLE, PenStyle.DASHED, PenStyle.NEON)) row.addView(Glass.text(act, st.label.substringAfter(' '), 13f).apply { gravity = Gravity.CENTER; background = Glass.ripple(dp(12).toFloat(), styleOf(k) == st.ordinal)
                    setOnClickListener { pref.edit().putInt("pen_style", st.ordinal).apply(); close(); use(k) } }, LinearLayout.LayoutParams(0, dp(40), 1f))
                col.addView(row)
            }
            if (k == PenTray.Kind.MARKER) {
                col.addView(Glass.text(act, act.getString(R.string.pen_opacity), 13f, Glass.dim).apply { setPadding(0, dp(8), 0, 0) })
                col.addView(Slider(act).apply { valueFrom = 15f; valueTo = 90f; stepSize = 5f; value = (((markerColor ushr 24) and 0xFF) * 100f / 255f).let { Math.round(it / 5f) * 5f }.coerceIn(15f, 90f); setLabelFormatter { "${it.toInt()}%" }
                    addOnChangeListener { _, v, _ -> applyColor(((v / 100f * 255).toInt() shl 24) or (markerColor and 0xFFFFFF), true, null) } })
                toggleRow(col, R.string.pen_marker_straight_opt, p.straightMarker) { if (it != p.straightMarker) straight() }
                toggleRow(col, R.string.pen_marker_round_opt, p.roundMarker) { p.roundMarker = it; pref.edit().putBoolean("round_marker", it).apply() }
            } else toggleRow(col, R.string.pen_straight, p.straighten) { if (it != p.straighten) straight() }
        }
    }

    /** Five thicknesses to tap, and a slider for any between them; for what is picked, else for the pen in hand. */
    private fun sizeRow(col: LinearLayout) {
        val p = page; val picked = p.selected?.takeIf { it.tool != Tool.TEXTMARK }; val tool = picked?.tool ?: p.tool
        val (lo, hi) = MarkPainter.sizeRange(tool); fun at(k: Float) = (lo * Math.pow((hi / lo).toDouble(), k.toDouble())).toFloat()
        val now = (picked?.let { it.width / p.sizeK } ?: if (tool == Tool.TEXT) p.textSize else p.size).coerceIn(lo, hi); var k = (Math.log((now / lo).toDouble()) / Math.log((hi / lo).toDouble())).toFloat().coerceIn(0f, 1f)
        fun set(v: Float, keep: Boolean) { k = v; val size = at(v)
            if (picked != null) p.resizeSelected(size * p.sizeK, record = keep) else { if (tool == Tool.TEXT) p.textSize = size else p.size = size; if (keep) pref.edit().putFloat(sizeKey(), size).apply() } }
        val row = LinearLayout(act).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }; val steps = floatArrayOf(.12f, .35f, .55f, .75f, .95f); val cells = ArrayList<View>()
        lateinit var slider: Slider
        fun paint() = cells.forEachIndexed { i, c -> c.background = Glass.ripple(dp(12).toFloat(), kotlin.math.abs(steps[i] - k) < 0.09f) }
        for ((i, st) in steps.withIndex()) { val c = object : View(act) { val q = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND }
            override fun onDraw(c: android.graphics.Canvas) { q.color = Glass.ink; q.strokeWidth = Glass.dp(context, 1.5f + i * 2.6f).toFloat(); val m = width * .32f; c.drawLine(m, height - m, width - m, m, q) } }
            c.contentDescription = act.getString(R.string.pen_size) + " ${i + 1}"; c.setOnClickListener { set(st, true); slider.value = st * 100; paint() }; cells += c; row.addView(c, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(2), 0, dp(2), 0) }) }
        paint(); col.addView(row)
        slider = Slider(act).apply { valueFrom = 0f; valueTo = 100f; value = k * 100; setLabelFormatter { "${it.toInt()}" }
            addOnChangeListener { _, v, user -> if (user) { set(v / 100, false); paint() } }
            addOnSliderTouchListener(object : Slider.OnSliderTouchListener { override fun onStartTrackingTouch(slider: Slider) {}; override fun onStopTrackingTouch(slider: Slider) = set(slider.value / 100, true) }) }
        col.addView(slider)
    }

    // ---- sizes ----

    private fun sizeKey() = when { page.tool == Tool.TEXT -> "size_text"; inked() == PenTray.Kind.MARKER -> "size_marker"; else -> "size_" + inked().key }
    private fun usualSize() = when (inked()) { PenTray.Kind.MARKER -> MarkPainter.widths(Tool.HIGHLIGHT)[1]; PenTray.Kind.FELT -> 0.0075f; else -> MarkPainter.widths(Tool.PEN)[1] }

    // ---- colours ----

    private fun customColors(): List<Int> =
        VaultLock.prefs(act).getString("custom_colors", "")!!.split(',').mapNotNull { it.toIntOrNull() }

    private fun rememberColor(c: Int) {
        val list = (listOf(c) + customColors().filter { it != c }).take(12)
        VaultLock.prefs(act).edit().putString("custom_colors", list.joinToString(",")).apply()
    }

    private fun applyColor(c: Int, marker: Boolean, picked: Mark?) {
        val p = page
        if (picked != null) {
            p.recolorSelected(c)
        } else {
            // With the eraser or the lasso in hand, a colour means to write with it.
            if (form == null && (kind == PenTray.Kind.ERASER || kind == PenTray.Kind.LASSO)) use(PenTray.Kind.PEN)
            if (marker) markerColor = c
            pref.edit().putInt(if (marker) "marker_color" else colorKey(inked()), c).apply()
            p.color = c
        }
        refreshTray()
    }

    /** Any colour: the spectrum, fine sliders for hue, saturation and brightness, and the hex code. */
    private fun customColor(marker: Boolean, picked: Mark?, start: Int) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(start, hsv)
        val preview = View(act)
        val hex = EditText(act).apply {
            setSingleLine(); textSize = 15f; typeface = android.graphics.Typeface.MONOSPACE
            layoutDirection = View.LAYOUT_DIRECTION_LTR; textDirection = View.TEXT_DIRECTION_LTR
            filters = arrayOf(android.text.InputFilter.LengthFilter(7))
        }
        val sliders = ArrayList<com.google.android.material.slider.Slider>()
        var quiet = false
        fun paint(fromHex: Boolean = false) {
            val c = android.graphics.Color.HSVToColor(hsv)
            preview.background = GradientDrawable().apply { setColor(c); cornerRadius = dp(12).toFloat() }
            if (!fromHex) { quiet = true; hex.setText("#%06X".format(c and 0xFFFFFF)); quiet = false }
        }
        fun syncSliders() {
            quiet = true
            sliders.getOrNull(0)?.value = hsv[0].coerceIn(0f, 359f)
            sliders.getOrNull(1)?.value = (hsv[1] * 100).coerceIn(0f, 100f)
            sliders.getOrNull(2)?.value = (hsv[2] * 100).coerceIn(0f, 100f)
            quiet = false
        }
        fun slider(label: String, max: Float, value: Float, onChange: (Float) -> Unit) = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(act).apply { text = label; textSize = 12f; minWidth = dp(22) })
            val sl = com.google.android.material.slider.Slider(act).apply {
                valueFrom = 0f; valueTo = max; this.value = value.coerceIn(0f, max)
                addOnChangeListener { _, v, fromUser -> if (fromUser && !quiet) { onChange(v); paint() } }
            }
            sliders.add(sl)
            addView(sl, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val spectrum = SpectrumView(act).apply {
            onPick = { c -> android.graphics.Color.colorToHSV(c, hsv); syncSliders(); paint() }
        }
        val top = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(preview, LinearLayout.LayoutParams(dp(56), dp(40)).apply { marginEnd = dp(12) })
        top.addView(hex, LinearLayout.LayoutParams(0, -2, 1f))
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
            addView(spectrum, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            addView(top)
            addView(slider("H", 359f, hsv[0]) { hsv[0] = it })
            addView(slider("S", 100f, hsv[1] * 100) { hsv[1] = it / 100f })
            addView(slider("B", 100f, hsv[2] * 100) { hsv[2] = it / 100f })
        }
        hex.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                if (quiet) return
                val t = e.toString().trim().removePrefix("#")
                if (t.length == 6) t.toIntOrNull(16)?.let { android.graphics.Color.colorToHSV(0xFF000000.toInt() or it, hsv); syncSliders(); paint(fromHex = true) }
            }
        })
        paint()
        MaterialAlertDialogBuilder(act)
            .setTitle(R.string.pen_custom_color)
            .setView(android.widget.ScrollView(act).apply { addView(box) })
            .setPositiveButton(R.string.ok) { _, _ ->
                val c = android.graphics.Color.HSVToColor(hsv)
                rememberColor(c)
                applyColor(c, marker, picked)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** A grid of colours; with a mark picked, it recolours that mark. */
    private fun forgetColor(c: Int) =
        VaultLock.prefs(act).edit().putString("custom_colors", customColors().filter { it != c }.joinToString(",")).apply()

    /** All the colours, and the pilot's own. */
    private fun chooseColor(at: View) {
        val p = page
        val picked = p.selected
        val marker = if (picked != null) picked.tool == Tool.HIGHLIGHT || picked.tool == Tool.TEXTMARK else p.tool == Tool.HIGHLIGHT
        val current = picked?.color ?: p.color
        Glass.pop(root, at, 344) { col, close ->
        fun grid() = android.widget.GridLayout(act).apply { columnCount = 6; layoutDirection = View.LAYOUT_DIRECTION_LTR }
        fun swatch(g: android.widget.GridLayout, c: Int, mine: Boolean) {
            val cell = FrameLayout(act)
            cell.addView(View(act).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(dp(if (c == current) 4 else 1), if (c == current) 0xFF1E88E5.toInt() else 0x44000000)
                }
                setOnClickListener { close(); applyColor(c, marker, picked) }
            }, FrameLayout.LayoutParams(dp(40), dp(40)).apply { gravity = Gravity.CENTER })
            if (mine) {
                // Your own colours can go: the ✕ on each.
                cell.addView(TextView(act).apply {
                    text = "✕"; textSize = 10f; gravity = Gravity.CENTER; setTextColor(0xFFFFFFFF.toInt())
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFE53935.toInt()) }
                    setOnClickListener { forgetColor(c); g.removeView(cell) }
                }, FrameLayout.LayoutParams(dp(18), dp(18)).apply { gravity = Gravity.TOP or Gravity.END })
            }
            g.addView(cell, android.widget.GridLayout.LayoutParams().apply { width = dp(48); height = dp(48); setMargins(dp(2), dp(2), dp(2), dp(2)) })
        }
        val base = grid()
        for (c in (if (marker) MarkPainter.MARKER else MarkPainter.INK).toList()) swatch(base, c, false)
        col.addView(base)
        val mine = customColors().filter { it !in MarkPainter.MARKER && it !in MarkPainter.INK }
        if (mine.isNotEmpty()) {
            col.addView(TextView(act).apply { text = act.getString(R.string.pen_my_colors); textSize = 13f; setPadding(dp(4), dp(12), dp(4), dp(4)) })
            val g = grid()
            for (c in mine) swatch(g, c, true)
            col.addView(g)
        }
        col.addView(Glass.text(act, act.getString(R.string.pen_custom_color)).apply { gravity = Gravity.CENTER; background = Glass.ripple(dp(12).toFloat(), true); setOnClickListener { close(); customColor(marker, picked, current) } }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        }
    }

    private fun askText(x: Float, y: Float) {
        val input = EditText(act).apply {
            hint = act.getString(R.string.pen_text_hint)
            minLines = 2
        }
        val box = FrameLayout(act).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        val dialog = MaterialAlertDialogBuilder(act)
            .setTitle(R.string.pen_text)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                val t = input.text.toString().trimEnd()
                if (t.isNotBlank()) page.addText(x, y, t)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
        input.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }
}
