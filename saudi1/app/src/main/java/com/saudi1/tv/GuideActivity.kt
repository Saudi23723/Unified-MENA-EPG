package com.saudi1.tv

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** TV Guide grid (like TiviMate): channels down, time across, 4 hours on screen; OK = watch / remind me.
 *  ▲▼ go to the next channel and stay in the same hour. (Owner, 25 Dec 2026: with ▼ kept pressed the light ran back up,
 *  eight rows at a time and up to the title: the rows coming had nothing in them yet, so it was put anywhere. Now every
 *  row has something to light from its first moment, the next row is always the next one (RemoteList), and the guides of
 *  the channels around the lit one are read ahead, so the rows come in filled.) */
@SuppressLint("SetTextI18n", "NotifyDataSetChanged")
class GuideActivity : BaseActivity() {
    private val span = 4 * 3600L
    private var from = 0L
    private var group: Group? = null
    private var chans: List<Channel> = emptyList()      // this screen's own copy of the group's channels
    private lateinit var rows: RemoteList
    private lateinit var ruler: LinearLayout
    private lateinit var info: TextView
    private lateinit var titleV: TextView
    private val time = Hours.f("h:mm")
    private val day = SimpleDateFormat("EEE d MMM", Locale.ENGLISH)
    private var pxPerSec = 0f
    private val adapter = RowAdapter()
    private var aim = 0L            // the moment he is looking at: ▲▼ light each channel's program of that moment
    private var byRow = false       // the light comes from another row: the moment stays

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((18 * d).toInt(), (14 * d).toInt(), (18 * d).toInt(), 0) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = TextView(this).apply { textSize = 22f; setTypeface(typeface, Typeface.BOLD) }
        titleV = title
        info = TextView(this).apply { textSize = 15f; setTextColor(getColor(R.color.text2)); maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        top.addView(title, LinearLayout.LayoutParams((300 * d).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
        top.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(top)
        val rulerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        rulerRow.addView(View(this), LinearLayout.LayoutParams((230 * d).toInt(), 1))
        ruler = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        rulerRow.addView(ruler, LinearLayout.LayoutParams(0, (34 * d).toInt(), 1f))
        root.addView(rulerRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (10 * d).toInt() })
        rows = RemoteList(this).apply {
            light = { lightAt(it as RowAdapter.H) }; onLit = { ahead() }
            adapter = this@GuideActivity.adapter
        }
        root.addView(rows, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        aim = System.currentTimeMillis() / 1000
        from = aim / 1800 * 1800
        title.setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (6 * d).toInt())
        title.setBackgroundResource(R.drawable.item_bg); title.isFocusable = true; title.isClickable = true
        title.setTextColor(getColorStateList(R.color.on_focus))
        title.setOnClickListener { pickGroup() }
        info.setPadding((18 * d).toInt(), 0, 0, 0)
        // the width is known now (full screen): one layout pass instead of two when the guide opens
        pxPerSec = (resources.displayMetrics.widthPixels - 36 * d - 230 * d) / span
        drawRuler()
        val g = Api.groups.firstOrNull { it.id == Prefs.lastGroup && it.channels.isNotEmpty() }
            ?: Api.groups.firstOrNull { it.id != Api.FAV && it.id != Api.ALL && it.id != Api.SEARCH && it.channels.isNotEmpty() }
        // open on the channel that is playing (else the first)
        open(g, g?.channels?.indexOfFirst { it.id == Prefs.lastChannel }?.coerceAtLeast(0) ?: 0)
    }

    private fun open(g: Group?, pos: Int) {
        group = g; chans = g?.channels?.toList() ?: emptyList()
        titleV.text = "▾  " + (g?.name ?: "TV Guide")
        asked.clear()
        adapter.notifyDataSetChanged()
        if (chans.isNotEmpty()) rows.jump(pos)
        ahead(pos)
    }

    private fun pickGroup() {
        val gs = Api.groups.filter { it.channels.isNotEmpty() }
        Dlg(this).setTitle("Group").setItems(gs.map { it.name }.toTypedArray()) { _, w -> open(gs[w], 0) }.show()
    }

    private fun drawRuler() {
        ruler.removeAllViews()
        for (i in 0 until 8) {
            val t = from + i * 1800
            ruler.addView(TextView(this).apply {
                text = if (i == 0) day.format(Date(t * 1000)) + "  " + time.format(Date(t * 1000)) else time.format(Date(t * 1000))
                textSize = 14f; setTextColor(getColor(R.color.text2)); gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
    }

    /** the screen's four hours moved; every row is filled again where it stands and the light stays on its channel */
    private fun shift(by: Long) {
        val min = (System.currentTimeMillis() / 1000 - 2 * 3600) / 1800 * 1800
        from = (from + by).coerceAtLeast(min)
        aim = aim.coerceIn(from, from + span - 1)
        drawRuler()
        shown().forEach { again(it) }
    }
    private fun shown() = (0 until rows.childCount).mapNotNull { rows.getChildViewHolder(rows.getChildAt(it)) as? RowAdapter.H }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (!overlayOpen && e.action == KeyEvent.ACTION_DOWN) {
            val f = currentFocus
            if (f is Cell) {
                val row = f.parent as? ViewGroup
                val idx = row?.indexOfChild(f) ?: -1
                if (e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && row != null) {
                    // past the last one: two hours on, to the program after it
                    if (idx < row.childCount - 1) row.getChildAt(idx + 1).requestFocus() else { aim = f.p.stop; shift(2 * 3600) }
                    return true
                }
                if (e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && row != null) {
                    if (idx > 0) { row.getChildAt(idx - 1).requestFocus(); return true }
                    if (from > System.currentTimeMillis() / 1000 - 2 * 3600) { aim = maxOf(f.p.start, from) - 1; shift(-2 * 3600); return true }
                }
            }
            if (e.keyCode == KeyEvent.KEYCODE_MENU) { pickGroup(); return true }
            // ⏪ / ⏩ on the remote: a day back / forward
            if (e.keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) { aim += 24 * 3600; shift(24 * 3600); return true }
            if (e.keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) { aim -= 24 * 3600; shift(-24 * 3600); return true }
        }
        return super.dispatchKeyEvent(e)
    }

    // ---- the guides, read ahead: the lit channel first, then the ones beside it, six at a time ----
    private val asked = HashSet<Int>()
    private val got = HashMap<Int, List<Program>>()
    private var busy = 0
    private val near = (0..24).flatMap { if (it in 1..8) listOf(it, -it) else listOf(it) }
    private fun ahead(at: Int = rows.lit) {
        while (busy < 6) {
            val c = near.firstNotNullOfOrNull { d -> chans.getOrNull(at.coerceAtLeast(0) + d)?.takeIf { it.id !in asked } } ?: return
            asked.add(c.id); busy++
            lifecycleScope.launch {
                val l = withContext(Dispatchers.IO) { Api.guide(c) }
                busy--; got[c.id] = l
                shown().filter { it.c?.id == c.id }.forEach { again(it) }
                ahead()
            }
        }
    }

    inner class RowAdapter : RecyclerView.Adapter<RowAdapter.H>() {
        inner class H(v: View) : RecyclerView.ViewHolder(v) {
            val logo: ImageView = v.findViewById(R.id.logo); val name: TextView = v.findViewById(R.id.name)
            val num: TextView = v.findViewById(R.id.num); val cells: FrameLayout = v.findViewById(R.id.cells)
            var c: Channel? = null
            var at = 0L                             // the hours it was filled for
            var has: List<Program>? = null          // the guide it was filled with
        }
        override fun getItemCount() = chans.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = H(LayoutInflater.from(p.context).inflate(R.layout.item_guide_row, p, false))
        override fun onBindViewHolder(h: H, i: Int) {
            val c = chans[i]
            h.num.text = c.num.toString(); h.name.text = c.name
            LogoBadge.into(h.logo, c)
            h.c = c; again(h)
        }
        // a row kept aside while it was off the screen: the hours or its guide may have changed since
        override fun onViewAttachedToWindow(h: H) { if (h.at != from || h.has !== guideOf(h.c)) again(h) }
    }

    /** null = not known yet */
    private fun guideOf(c: Channel?): List<Program>? = c?.let { got[it.id] ?: Api.guideHeld(it).ifEmpty { null } }

    /** one program of a row */
    private inner class Cell : androidx.appcompat.widget.AppCompatTextView(this@GuideActivity) {
        var c: Channel? = null
        var p = Program(0, 0, "", "")
        var back = 0
    }

    private fun cell() = Cell().apply {
        val d = resources.displayMetrics.density
        textSize = 15f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL
        setPadding((10 * d).toInt(), 0, (8 * d).toInt(), 0)
        isFocusable = true; isClickable = true
        setTextColor(getColorStateList(R.color.on_focus))
        setOnFocusChangeListener { _, f -> if (f) { if (!byRow) aim = maxOf(p.start, from); tell(this) } }
        setOnClickListener { press(this) }
    }

    private fun tell(x: Cell) {
        val c = x.c ?: return; val p = x.p
        info.text = if (p.title == WAIT) c.name else "${c.name}   ·   ${time.format(Date(p.start * 1000))} – ${time.format(Date(p.stop * 1000))}   ${p.title}\n${p.desc}"
    }

    private fun press(x: Cell) {
        val c = x.c ?: return; val p = x.p
        if (p.now() || p.title == NONE || p.title == WAIT || p.title.isEmpty()) {
            Prefs.lastGroup = group?.id ?: Prefs.lastGroup
            startActivity(Intent(this, LiveActivity::class.java).putExtra("channel", c.id))
        } else if (Api.keeps(c, p.start)) {       // it has ended, and the provider keeps it
            Dlg(this).setTitle("${p.title}   ·   ${c.name}").setItems(arrayOf("Watch it from the start", "Watch the channel now")) { _, w ->
                if (w == 0) openFromStart(c, p) else { Prefs.lastGroup = group?.id ?: Prefs.lastGroup; startActivity(Intent(this, LiveActivity::class.java).putExtra("channel", c.id)) }
            }.show()
        } else if (p.start > System.currentTimeMillis() / 1000) {
            planDialog(c, p.start, p.stop, p.title) { if (x.p === p) x.text = Reminders.mark(c.id, p.start) + p.title }
        }
    }

    /** the row's program at the moment he is looking at */
    private fun lightAt(h: RowAdapter.H): Boolean {
        val all = (0 until h.cells.childCount).mapNotNull { h.cells.getChildAt(it) as? Cell }
        val x = all.firstOrNull { aim < it.p.stop } ?: all.lastOrNull() ?: return false
        if (x.isFocused) { tell(x); return true }
        byRow = true
        return try { x.requestFocus() } finally { byRow = false }
    }

    /** the row filled for the hours on the screen: its programs, or one cell to stand on while they are read */
    private fun again(h: RowAdapter.H) {
        val c = h.c ?: return; val list = guideOf(c); val box = h.cells
        h.at = from; h.has = list
        val d = resources.displayMetrics.density
        val to = from + span; val now = System.currentTimeMillis() / 1000
        val ps = (list ?: emptyList()).filter { it.stop > from && it.start < to }
            .ifEmpty { listOf(Program(from, to, if (list == null) WAIT else if (list.isEmpty()) NONE else "", "")) }
        val marks = Reminders.all().filter { it.channel == c.id }
        val lit = box.hasFocus()
        // the cells are used again (a row had all of them made new each time it came by)
        ps.forEachIndexed { k, p ->
            val x = box.getChildAt(k) as? Cell ?: cell().also { box.addView(it) }
            x.c = c; x.p = p
            x.text = (marks.firstOrNull { it.start == p.start }?.let { if (it.rec > 0) "⏺ " else "⏰ " } ?: "") + p.title
            val back = if (p.now(now) && p.title != NONE && p.title != WAIT) R.drawable.cell_now else R.drawable.item_bg
            if (x.back != back) { x.back = back; x.setBackgroundResource(back) }
            val s = maxOf(p.start, from); val e = minOf(p.stop, to)
            val w = ((e - s) * pxPerSec).toInt().coerceAtLeast((8 * d).toInt()) - (3 * d).toInt(); val left = ((s - from) * pxPerSec).toInt()
            val lp = x.layoutParams as? FrameLayout.LayoutParams
            if (lp == null || lp.width != w || lp.leftMargin != left) x.layoutParams = FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT).apply { leftMargin = left }
        }
        if (lit) {
            // the light first, then the cells left over go: it never leaves the row
            val keep = (0 until ps.size).map { box.getChildAt(it) as Cell }
            (keep.firstOrNull { aim < it.p.stop } ?: keep.last()).let { x -> if (x.isFocused) tell(x) else { byRow = true; x.requestFocus(); byRow = false } }
        }
        if (box.childCount > ps.size) box.removeViews(ps.size, box.childCount - ps.size)
    }

    private companion object { const val WAIT = "…"; const val NONE = "No guide" }
}
