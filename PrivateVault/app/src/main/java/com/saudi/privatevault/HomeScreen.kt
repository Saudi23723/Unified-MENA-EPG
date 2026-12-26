package com.saudi.privatevault

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Parcelable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.roundToInt

/** How far a video or a document has come, from what its viewer kept. */
object Seen {
    /** 0 not begun, 1 part of it, 2 all of it. */
    class Video(val state: Int, val pos: Long, val dur: Long)
    fun video(ctx: Context, id: String): Video {
        val p = VaultLock.prefs(ctx); val pos = p.getLong("pos_$id", 0L); val dur = p.getLong("dur_$id", 0L)
        return Video(if (pos > 5000) 1 else if (p.getBoolean("done_$id", false)) 2 else 0, pos, dur)
    }
    fun page(ctx: Context, id: String) = VaultLock.prefs(ctx).getInt("pdf_$id", 0)
    fun pages(ctx: Context, id: String) = VaultLock.prefs(ctx).getInt("pages_$id", 0)
    private fun at(ctx: Context, id: String) = VaultLock.prefs(ctx).getLong("at_$id", 0L)

    /** The video to go on with: the one watched last. */
    fun lastVideo(ctx: Context) = VaultStore.items.filter { it.kind == Kind.VIDEO && video(ctx, it.id).state == 1 }
        .sortedWith(compareByDescending<VaultItem> { at(ctx, it.id) }.thenBy(NaturalOrder) { it.name }).firstOrNull()

    /** The documents being read, the last one first. */
    fun lastBooks(ctx: Context, n: Int): List<VaultItem> {
        val last = VaultLock.prefs(ctx).getString("last_book", null)
        return VaultStore.items.filter { it.kind == Kind.PDF && page(ctx, it.id) > 0 }
            .sortedWith(compareByDescending<VaultItem> { at(ctx, it.id) }.thenByDescending { it.id == last }.thenBy(NaturalOrder) { it.name }).take(n)
    }
}

/** Where the files on a [HomeScreen] come from: the tablet's own vault, or the one on the laptop or cloud. */
open class HomeFiles {
    open val folders: List<Folder> get() = VaultStore.folders
    open val items: List<VaultItem> get() = VaultStore.items
    open fun subtree(id: String): Set<String?> = VaultStore.subtree(id).toSet()
    open fun pathOf(id: String?): String = VaultStore.pathOf(id)
    /** What the viewers keep a file's place under. */
    open fun key(id: String) = id
    open fun picture(v: ImageView, item: VaultItem, made: () -> Unit, none: () -> Unit) = HomePictures.into(v, item, made, none)
    /** Set for the laptop and cloud: how it is linked, under the name. */
    open val away: String? = null
}

/**
 * The first screen of the app: a list of places at the side, the flight map and what was being watched and read at the
 * top, and the folders, videos and books as cards under them. On a narrow screen the places lie along the top.
 */
class HomeScreen(private val act: Activity, private val on: Hooks, private val files: HomeFiles = HomeFiles()) {
    private val far = files.away != null
    interface Hooks {
        fun open(e: Entry)
        fun menu(e: Entry, anchor: View)
        fun changed()
        fun add()
        fun settings(anchor: View)
        fun lock()
        fun sort()
        fun up()
        fun notes(f: Folder)
        fun go(to: Class<out Activity>)
        /** Opens a document at a page (counted from 0) with [find] lit on it. */
        fun page(item: VaultItem, page: Int, find: String) {}
    }

    sealed class Row {
        object Hero : Row()
        class Top(val folder: Folder) : Row()
        class Head(val title: Int, val sort: Boolean) : Row()
        class Card(val entry: Entry) : Row()
        class Empty(val text: Int) : Row()
        // The documents on their shelves.
        class Keys(val all: List<Key>) : Row()
        class Now(val items: List<VaultItem>) : Row()
        /** [all]: how many there are when not all are shown, and [go] shows them. [small]: a part of the shelf over it. */
        class ShelfHead(val title: String, val note: String = "", val all: Int = 0, val sort: Boolean = false, val small: Boolean = false, val go: () -> Unit = {}) : Row()
        // What the books say about the words looked for.
        class Book(val found: BookWords.Found) : Row()
        class Line(val item: VaultItem, val hit: BookWords.Hit) : Row()
        // The videos being watched.
        class Films(val items: List<VaultItem>) : Row()
        class Shelved(val group: DocShelves.Group) : Row()
        class Stack(val group: DocShelves.Group) : Row()
        class Part(val entry: Entry.FileEntry, val book: DocShelves.Book) : Row()
    }

    /** One of the keys over the shelves: all of them, or one. */
    class Key(val name: String, val tag: String, val at: Boolean, val go: () -> Unit)

    val root = FrameLayout(act)
    /** Which files are shown: one of the filter chips' ids. */
    var filter = R.id.chip_all
        private set
    var query = ""
        private set

    private var key = ""
    private val places = HashMap<String, Parcelable?>()
    private var rows: List<Row> = emptyList()
    private lateinit var list: RecyclerView
    private lateinit var grid: GridLayoutManager
    private lateinit var field: EditText
    private val adapter = Cards()
    /** The documents: the one shelf looked at, and the book whose files are laid out. */
    private var shelf: DocShelves.Shelf? = null
    private var stack: String? = null
    /** The videos and pictures: the one place they came from that is looked at. */
    private var source: String? = null
    /** While something is looked for: "files", "books", or both; what the books answered, to which words; the one book whose pages are all shown. */
    private var where: String? = null
    private var found: List<BookWords.Found> = emptyList(); private var foundFor = ""; private var bookState: BookWords.State? = null; private var bookOpen: String? = null; private var asking = 0

    // ---- colours: a dark desk, or a light one by day ----
    private val ground get() = EfbUi.pick(0xFF0D0F12.toInt(), 0xFFF1F3F6.toInt())
    private val side get() = EfbUi.pick(0xFF14171B.toInt(), 0xFFFFFFFF.toInt())
    private val card get() = EfbUi.pick(0xFF181B20.toInt(), 0xFFFFFFFF.toInt())
    private val well get() = EfbUi.pick(0xFF22262C.toInt(), 0xFFE6EAEF.toInt())
    private val lit get() = EfbUi.pick(0xFF262C34.toInt(), 0xFFE3ECFA.toInt())
    private val ink get() = EfbUi.pick(0xFFF1F3F5.toInt(), 0xFF14181D.toInt())
    private val soft get() = EfbUi.pick(0xFFC3C9D0.toInt(), 0xFF3D4650.toInt())
    private val dim get() = EfbUi.pick(0xFF98A1AB.toInt(), 0xFF626C77.toInt())
    private val line get() = EfbUi.pick(0xFF262A30.toInt(), 0xFFDDE2E8.toInt())
    private val blue = 0xFF2B6FD6.toInt()
    private val going get() = EfbUi.pick(0xFF79AEFC.toInt(), 0xFF2B6FD6.toInt())
    /** For the folders' signs: one after the other. */
    private val paint = intArrayOf(0xFFFF9F43.toInt(), 0xFF5AA2FF.toInt(), 0xFF3FD0C9.toInt(), 0xFFB69CFF.toInt(), 0xFF8FD16A.toInt(), 0xFFFF8FA3.toInt())

    private fun dp(v: Number) = (v.toFloat() * act.resources.displayMetrics.density).roundToInt()
    private val screen get() = act.resources.configuration.screenWidthDp
    private val wide get() = screen >= 900
    private val rail get() = !wide && screen >= 640
    /** The width the cards have, in dp. */
    private val room get() = screen - (if (wide) 236 else if (rail) 80 else 0) - 2 * EDGE
    private val folderCols get() = (room / 185f).roundToInt().coerceIn(2, 8)
    private val videoCols get() = (room / 300f).roundToInt().coerceIn(2, 6)
    private val airCols get() = (room / 240f).roundToInt().coerceIn(2, 6)
    private val coverCols get() = (room / 178f).roundToInt().coerceIn(2, 9)

    // ---- the frame ----

    /** Builds the screen for the width it has now. */
    fun build() {
        if (::list.isInitialized) places[key] = grid.onSaveInstanceState()
        root.removeAllViews(); root.setBackgroundColor(ground); root.isFocusableInTouchMode = true
        field = searchField()
        list = RecyclerView(act).apply {
            clipToPadding = false; itemAnimator = null; id = R.id.list
            grid = GridLayoutManager(act, lcm(lcm(lcm(folderCols, videoCols), coverCols), airCols)).apply {
                spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                    override fun getSpanSize(position: Int): Int { val n = grid.spanCount; return when (this@HomeScreen.adapter.getItemViewType(position)) { DIR -> n / folderCols; VIDEO -> n / videoCols; COVER, PICTURE, BOOK -> n / coverCols; AIR -> n / airCols; else -> n } }
                }
            }
            layoutManager = grid; adapter = this@HomeScreen.adapter
            addItemDecoration(object : RecyclerView.ItemDecoration() {
                override fun getItemOffsets(out: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) = out.set(dp(GAP), 0, dp(GAP), dp(if (parent.getChildViewHolder(view).itemViewType in intArrayOf(HEAD, TOP)) 0 else 2 * GAP + 2))
            })
        }
        val main = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val bar: View?
        if (wide || rail) {
            bar = sideBar()
            val across = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            across.addView(bar, LinearLayout.LayoutParams(dp(if (wide) 236 else 80), -1)); across.addView(main, LinearLayout.LayoutParams(0, -1, 1f)); root.addView(across, FrameLayout.LayoutParams(-1, -1))
            if (rail) main.addView(field, LinearLayout.LayoutParams(-1, dp(46)).apply { setMargins(dp(EDGE), dp(12), dp(EDGE), dp(4)) })
        } else { bar = null; main.addView(topBar()); root.addView(main, FrameLayout.LayoutParams(-1, -1)) }
        main.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { _, i ->
            val s = i.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout()); val k = i.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
            root.setPadding(s.left, 0, s.right, 0); bar?.setPadding(0, s.top, 0, s.bottom)
            main.setPadding(0, s.top, 0, 0)
            list.setPadding(dp(EDGE - GAP), dp(if (wide) 10 else 14), dp(EDGE - GAP), maxOf(s.bottom, k) + dp(28))
            i
        }
        root.requestApplyInsets()
        if (key.isNotEmpty()) { adapter.notifyDataSetChanged(); places[key]?.let { grid.onRestoreInstanceState(it) } }
        mark()
    }

    private class Place(val id: Int, val icon: Int, val name: Int, val go: () -> Unit)
    private fun kinds() = listOf(Place(R.id.chip_all, R.drawable.ic_home_all, R.string.filter_all) { pick(R.id.chip_all) }, Place(R.id.chip_video, R.drawable.ic_home_video, R.string.filter_video) { pick(R.id.chip_video) },
        Place(R.id.chip_docs, R.drawable.ic_home_docs, R.string.filter_docs) { pick(R.id.chip_docs) }, Place(R.id.chip_images, R.drawable.ic_home_images, R.string.filter_images) { pick(R.id.chip_images) })
    private fun rooms() = listOf(Place(0, R.drawable.ic_home_map, R.string.map_open) { on.go(MapActivity::class.java) }, Place(0, R.drawable.ic_home_flight, R.string.home_flight) { on.go(EfbHomeActivity::class.java) },
        Place(0, R.drawable.ic_home_study, R.string.home_studybook) { on.go(StudyBookActivity::class.java) }, Place(0, R.drawable.ic_home_prep, R.string.prep_title) { on.go(PrepActivity::class.java) },
        Place(0, R.drawable.ic_home_laptop, R.string.laptop) { on.go(LaptopActivity::class.java) }).let { l ->
            // On the laptop's files the way back to the tablet's comes first.
            if (far) listOf(Place(0, R.drawable.ic_home_home, R.string.root) { on.go(MainActivity::class.java) }) + l.dropLast(1) else l }

    private val marks = ArrayList<Pair<Int, View>>()
    /** The kind of files shown is lit at the side. */
    private fun mark() { for ((id, v) in marks) { v.isSelected = id == filter; v.background = press(if (id == filter) lit else null, 12) } }

    private fun pick(id: Int) { filter = id; shelf = null; stack = null; source = null; mark(); on.changed() }
    fun showAll() { shelf = null; stack = null; source = null; filter = R.id.chip_all; mark() }

    private fun entry(p: Place): View = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = if (rail) Gravity.CENTER else Gravity.CENTER_VERTICAL; setPadding(if (rail) 0 else dp(12), 0, if (rail) 0 else dp(8), 0)
        background = press(null, 12); contentDescription = act.getString(p.name); if (rail) tooltipText = contentDescription
        addView(icon(p.icon, soft), LinearLayout.LayoutParams(dp(if (rail) 24 else 22), dp(if (rail) 24 else 22)))
        if (!rail) addView(text(act.getString(p.name), 15f, soft, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(13) })
        setOnClickListener { p.go() }
        if (p.id != 0) marks += p.id to this
    }

    private fun addKey(): View = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = press(blue, 14); val name = act.getString(if (far) R.string.send_phone_short else R.string.add); contentDescription = name
        addView(icon(if (far) R.drawable.ic_upload else R.drawable.ic_add, WHITE), LinearLayout.LayoutParams(dp(22), dp(22)))
        if (!rail) addView(text(name, 15f, WHITE, true).apply { maxLines = 1 }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        setOnClickListener { on.add() }
    }

    private fun sideBar(): View {
        marks.clear()
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(10)) }
        val h = dp(44)
        if (wide) {
            col.addView(text(act.getString(if (far) R.string.laptop else R.string.app_name), 19f, ink, true).apply { typeface = BOLD; setPadding(dp(12), 0, 0, if (far) 0 else dp(14)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            if (far) col.addView(text(files.away ?: "", 13f, dim).apply { setPadding(dp(12), dp(1), 0, dp(12)); maxLines = 1 }.also { link = it })
            col.addView(field, LinearLayout.LayoutParams(-1, dp(42)))
        }
        col.addView(addKey(), LinearLayout.LayoutParams(-1, h).apply { topMargin = dp(if (wide) 10 else 0); bottomMargin = dp(12) })
        for (p in kinds()) col.addView(entry(p), LinearLayout.LayoutParams(-1, h))
        col.addView(View(act).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(10), dp(10), dp(10), dp(10)) })
        for (p in rooms()) col.addView(entry(p), LinearLayout.LayoutParams(-1, h))
        col.addView(View(act), LinearLayout.LayoutParams(-1, 0, 1f))
        lateinit var set: View
        set = entry(Place(0, R.drawable.ic_home_settings, R.string.home_settings) { on.settings(set) }); col.addView(set, LinearLayout.LayoutParams(-1, h))
        col.addView(entry(Place(0, R.drawable.ic_home_lock, R.string.lock_now) { on.lock() }), LinearLayout.LayoutParams(-1, h))
        return ScrollView(act).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; setBackgroundColor(side); addView(col, ViewGroup.LayoutParams(-1, -2)) }
    }

    /** On a phone: the search and settings, and the places in a row that slides. */
    private fun topBar(): View {
        marks.clear()
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, 0) }
        val first = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(EDGE), 0, dp(8), 0) }
        first.addView(field, LinearLayout.LayoutParams(0, dp(44), 1f)); first.addView(key(R.drawable.ic_home_settings, R.string.home_settings) { on.settings(it) }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(EDGE), dp(8), dp(EDGE), dp(4)) }
        row.addView(addKey().apply { setPadding(dp(14), 0, dp(16), 0) }, LinearLayout.LayoutParams(-2, dp(40)).apply { marginEnd = dp(6) })
        for (p in kinds() + rooms() + Place(0, R.drawable.ic_home_lock, R.string.lock_now) { on.lock() }) row.addView(LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(11), 0, dp(13), 0); background = press(null, 12)
            addView(icon(p.icon, soft), LinearLayout.LayoutParams(dp(20), dp(20))); addView(text(act.getString(p.name), 14f, soft, true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(7) })
            setOnClickListener { p.go() }; if (p.id != 0) marks += p.id to this
        }, LinearLayout.LayoutParams(-2, dp(40)))
        col.addView(first); col.addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        return col
    }

    private var link: TextView? = null
    /** Says anew how the laptop or cloud is linked. */
    fun linked() { link?.text = files.away ?: "" }

    private fun searchField() = EditText(act).apply {
        setText(query); hint = act.getString(R.string.search); setHintTextColor(dim); setTextColor(ink); textSize = 15f; setSingleLine(); gravity = Gravity.CENTER_VERTICAL
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN; background = shape(well, 12); setPadding(dp(12), 0, dp(10), 0)
        val look = act.getDrawable(R.drawable.ic_search)?.mutate()?.apply { setTint(dim); setBounds(0, 0, dp(20), dp(20)) }
        val wipe = act.getDrawable(R.drawable.ic_close)?.mutate()?.apply { setTint(dim); setBounds(0, 0, dp(18), dp(18)) }
        fun signs() = setCompoundDrawablesRelative(look, null, if (text.isEmpty()) null else wipe, null)
        compoundDrawablePadding = dp(9); signs()
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { val q = s?.toString() ?: ""; signs(); if (q != query) { query = q; bookOpen = null; if (q.isBlank()) { where = null; found = emptyList(); foundFor = "" }; on.changed() } }
        })
        setOnEditorActionListener { _, _, _ -> hideKeys(); true }
        // The small cross at the end of the field.
        setOnTouchListener { v, e -> val rtl = v.layoutDirection == View.LAYOUT_DIRECTION_RTL; val end = if (rtl) e.x < dp(40) else e.x > v.width - dp(40)
            if (end && query.isNotEmpty()) { if (e.actionMasked == android.view.MotionEvent.ACTION_UP) { setText(""); hideKeys() }; true } else false }
    }

    private fun hideKeys() { field.clearFocus(); (act.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(field.windowToken, 0) }

    fun clearSearch() { query = ""; field.setText(""); hideKeys() }

    /** Back: first out of a search, then out of a kind of files. */
    fun back(): Boolean {
        if (query.isNotEmpty()) { clearSearch(); return true }
        if (stack != null) { stack = null; return true }
        if (shelf != null) { shelf = null; return true }
        if (source != null) { source = null; return true }
        if (filter != R.id.chip_all) { showAll(); return true }
        return false
    }
    val deeper get() = query.isNotEmpty() || filter != R.id.chip_all

    // ---- what is on it ----

    /** Lays out [entries], the folders first; [folder] is the one that is open. */
    fun show(folder: Folder?, entries: List<Entry>, nothing: Int = R.string.empty) {
        counted.clear()
        val shelves = !far && folder == null && filter == R.id.chip_docs && query.isBlank() && entries.isNotEmpty()
        val media = folder == null && (filter == R.id.chip_video || filter == R.id.chip_images) && query.isBlank() && entries.isNotEmpty()
        val now = "${folder?.id}|$filter|${query.isNotBlank()}" + if (shelves) "|$shelf|$stack" else if (media) "|$source" else ""
        val out = ArrayList<Row>(); val plain = folder == null && !deeper
        if (plain && (!far || lately().isNotEmpty())) out += Row.Hero
        if (folder != null && query.isBlank()) out += Row.Top(folder)
        val dirs = entries.filterIsInstance<Entry.FolderEntry>(); val files = entries.filterIsInstance<Entry.FileEntry>()
        val groups = listOf(R.string.filter_video to files.filter { it.item.kind == Kind.VIDEO }, R.string.filter_docs to files.filter { it.item.kind == Kind.PDF },
            R.string.filter_images to files.filter { it.item.kind == Kind.IMAGE }, R.string.home_other to files.filter { it.item.kind !in setOf(Kind.VIDEO, Kind.PDF, Kind.IMAGE) }).filter { it.second.isNotEmpty() }
        if (shelves) shelve(files, out) else if (media) bySource(files, out)
        else {
        val heads = plain || groups.size + (if (dirs.isEmpty()) 0 else 1) > 1
        if (dirs.isNotEmpty()) { if (heads) out += Row.Head(R.string.home_folders, false); dirs.mapTo(out) { Row.Card(it) } }
        for ((k, g) in groups.withIndex()) { if (heads) out += Row.Head(g.first, k == 0 && (folder == null || query.isNotBlank())); g.second.mapTo(out) { Row.Card(it) } }
        }
        if (inBooks) { val rest = ArrayList(out); out.clear(); booksSay(entries.size, out, rest) }
        else if (entries.isEmpty()) out += Row.Empty(if (query.isNotBlank()) R.string.empty_search else if (!far && folder == null && filter == R.id.chip_images) R.string.media_no_images else nothing)
        val moved = now != key
        if (moved && key.isNotEmpty()) places[key] = grid.onSaveInstanceState()
        key = now; rows = out; adapter.notifyDataSetChanged()
        // A folder opened starts at its top; going back returns to where the list was.
        if (moved) { val was = places.remove(now); if (was != null && folder == null) grid.onRestoreInstanceState(was) else grid.scrollToPositionWithOffset(0, 0) }
    }

    /** The documents by what they are: what is being read, then a shelf of each kind. */
    private fun shelve(entries: List<Entry.FileEntry>, out: ArrayList<Row>) {
        val all = DocShelves.groups(entries)
        stack?.let { k -> val g = all.values.flatten().firstOrNull { it.book.key == k }
            if (g != null && g.files.size > 1) { out += Row.Stack(g); g.files.mapTo(out) { Row.Part(it.first, it.second) }; return }; stack = null }
        if (shelf !in all) shelf = null
        out += Row.Keys(listOf(Key(act.getString(R.string.filter_all), "shelf_ALL", shelf == null) { shelf = null }) + all.keys.map { s -> Key(act.getString(s.title), "shelf_" + s.name, shelf == s) { shelf = s } })
        if (shelf == null) Seen.lastBooks(act, if (room >= 780) 3 else 2).takeIf { it.isNotEmpty() }?.let { out += Row.ShelfHead(act.getString(R.string.shelf_now)); out += Row.Now(it) }
        for ((s, groups) in all) {
            if (shelf != null && s != shelf) continue
            val most = if (shelf != null) Int.MAX_VALUE else when (s) { DocShelves.Shelf.AIRPORTS -> airCols * 2; DocShelves.Shelf.NOTES -> coverCols; else -> coverCols * 2 }
            // One shelf looked at: its name is on its key already, and the notes stand by their folders.
            var under: String? = null
            if (s != DocShelves.Shelf.NOTES || shelf == null) out += Row.ShelfHead(act.getString(s.title), if (s == DocShelves.Shelf.AIRPORTS) valid(groups) else "", if (groups.size > most) groups.size else 0, s == DocShelves.Shelf.MINE) { shelf = s }
            for (g in groups.take(most)) {
                if (s == DocShelves.Shelf.NOTES && shelf != null) { val f = VaultStore.folder(g.files[0].first.item.folderId)?.name ?: act.getString(s.title); if (f != under) { under = f; out += Row.ShelfHead(f) } }
                val e = g.one
                // What is no PDF has no cover: a line of its own.
                out += if (s != DocShelves.Shelf.AIRPORTS && e != null && e.item.kind != Kind.PDF) Row.Card(e) else Row.Shelved(g)
            }
        }
    }

    /** The videos or the pictures by where they came from; one place looked at, or the only one, is laid out in its parts. */
    private fun bySource(entries: List<Entry.FileEntry>, out: ArrayList<Row>) {
        val pictures = filter == R.id.chip_images; val folders = files.folders; val all = MediaShelves.sources(entries, folders, pictures)
        fun name(s: MediaShelves.Source) = s.name.ifEmpty { act.getString(when (s.key) { MediaShelves.SHOTS -> R.string.media_shots; MediaShelves.CAMERA -> R.string.media_camera; else -> if (pictures) R.string.media_my_images else R.string.media_my_videos }) }
        fun seen(l: List<Entry.FileEntry>): String { val v = l.filter { it.item.kind == Kind.VIDEO }.map { Seen.video(act, files.key(it.item.id)).state }; return if (v.any { it > 0 }) act.getString(R.string.home_seen, v.count { it == 2 }, v.size) else "" }
        if (all.none { it.key == source }) source = null
        if (all.size > 1) out += Row.Keys(listOf(Key(act.getString(R.string.filter_all), "source_ALL", source == null) { source = null }) + all.map { s -> Key(name(s), "source_" + s.key, source == s.key) { source = s.key } })
        if (!pictures && source == null) lately().takeIf { it.isNotEmpty() }?.let { out += Row.Films(it) }
        val one = all.firstOrNull { it.key == source } ?: all.singleOrNull()
        if (one == null) { val most = 2 * if (pictures) coverCols else videoCols
            for (s in all) { out += Row.ShelfHead(name(s), seen(s.items), if (s.items.size > most) s.items.size else 0) { source = s.key }; s.items.take(most).mapTo(out) { Row.Card(Entry.FileEntry(it.item, null)) } }
            return }
        val gleim = !far && !pictures && one.name == "Gleim"; if (gleim) readTopics()
        val parts = when { gleim -> topics?.let { t -> MediaShelves.subjects(one) { i -> MediaShelves.topic(i, t).let { if (it.isEmpty()) it else PrepUi.topic(it) } } } ?: listOf(MediaShelves.Part("", one.items.map { Entry.FileEntry(it.item, null) }))
            one.name.isNotEmpty() -> MediaShelves.inside(one, folders); pictures -> MediaShelves.months(one); else -> listOf(MediaShelves.Part("", one.items)) }
        out += Row.ShelfHead(name(one), seen(one.items), sort = one.key != MediaShelves.SHOTS && one.key != MediaShelves.CAMERA)
        for (p in parts) {
            if (parts.size > 1 || p.month != null) out += Row.ShelfHead(p.month?.let { act.getString(R.string.media_month, it.format(java.time.format.DateTimeFormatter.ofPattern("LLLL", act.resources.configuration.locales[0])), it.year) } ?: p.name.ifEmpty { act.getString(R.string.media_other) }, seen(p.items), small = true)
            p.items.mapTo(out) { Row.Card(if (gleim) it else Entry.FileEntry(it.item, null)) }
        }
    }

    /** What the Gleim videos are about, from their questions in the study book; read aside, as the book can be large. */
    private var topics: Map<String, String>? = null; private var topicsOf: PrepStore.Book? = null; private var readingTopics = false
    private fun readTopics() {
        if (readingTopics) return; readingTopics = true
        PrepStore.load(act) { b -> if (b === topicsOf) { readingTopics = false; return@load }
            Thread { val t = try { MediaShelves.topics(b.saved) } catch (e: Exception) { emptyMap() }
                act.runOnUiThread { readingTopics = false; topicsOf = b; if (t != topics) { topics = t; if (!act.isDestroyed && filter == R.id.chip_video) on.changed() } } }.start() }
    }

    private fun day(d: java.time.LocalDate): String { val l = act.resources.configuration.locales[0]; return d.format(java.time.format.DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(l, if (d.year == java.time.LocalDate.now().year || d.isAfter(java.time.LocalDate.now())) "dMMM" else "dMMMy"), l)) }
    private fun over(b: DocShelves.Book) = DocShelves.ends(b)?.isAfter(java.time.LocalDate.now()) == false
    /** The day the airports' pages end, when all are of one edition. */
    private fun valid(g: List<DocShelves.Group>): String = g.mapNotNull { DocShelves.ends(it.book) }.distinct().singleOrNull()?.takeIf { it.isAfter(java.time.LocalDate.now()) }?.let { act.getString(R.string.shelf_valid, day(it)) } ?: ""

    /** What is said under a book: its chapters, or the page one is on, or how many it has. */
    private fun about(g: DocShelves.Group): String {
        val e = g.one; if (e != null) return listOfNotNull(part(g.book).ifEmpty { null }, progress(e.item)).joinToString(" · ")
        val c = g.files.mapNotNull { it.second.chapter }.distinct()
        return if (c.size == g.files.size) act.getString(R.string.shelf_chapter_list, c.joinToString(", ")) else g.files.map { part(it.second) }.filter { it.isNotEmpty() }.distinct().joinToString(", ").ifEmpty { Formatter.formatShortFileSize(act, g.files.sumOf { it.first.item.size }) }
    }
    private fun part(b: DocShelves.Book) = b.chapter?.let { act.getString(R.string.shelf_chapter, it) } ?: b.part
    private fun progress(i: VaultItem): String { val at = Seen.page(act, i.id) + 1; val of = Seen.pages(act, i.id)
        return if (at > 1) (if (of >= at) act.getString(R.string.home_page_of, at, of) else act.getString(R.string.home_page, at)) else if (of > 1) act.getString(R.string.shelf_pages, of) else Formatter.formatShortFileSize(act, i.size) }

    fun forget(id: String) = HomePictures.forget(id)

    // ---- the words inside the books ----

    private val inBooks get() = !far && query.trim().length >= 2 && (filter == R.id.chip_all || filter == R.id.chip_docs)
    /** Asks the books; the answer comes a moment later, and again as more of them have been read. */
    private fun askBooks(q: String, again: Boolean = false) {
        val n = ++asking; if (!again) BookWords.start(act, true)
        BookWords.onRead = { if (!act.isDestroyed && inBooks && query.trim() == q) askBooks(q, true) }
        root.postDelayed({ if (n == asking) Thread {
            val f = BookWords.find(act.applicationContext, q); val st = BookWords.state(act.applicationContext)
            act.runOnUiThread { if (n == asking && query.trim() == q && !act.isDestroyed) { found = f; bookState = st; foundFor = q; on.changed() } }
        }.start() }, if (foundFor.isEmpty()) 250 else 120)
    }
    private fun booksSay(files: Int, out: ArrayList<Row>, rest: List<Row>) {
        val q = query.trim(); if (foundFor != q) askBooks(q)
        val ready = foundFor == q; val pages = if (ready) found.sumOf { it.pages } else 0
        if (where == "books" && ready && found.isEmpty() && files > 0 && bookState?.done == true) where = null
        out += Row.Keys(listOf(Key(act.getString(R.string.filter_all), "where_ALL", where == null) { where = null }, Key(act.getString(R.string.find_files, files), "where_files", where == "files") { where = "files" },
            Key(if (ready) act.getString(R.string.find_inside, pages) else act.getString(R.string.find_inside_wait), "where_books", where == "books") { where = "books" }))
        if (where != "books") { if (rest.isNotEmpty()) out += rest else if (where == "files") out += Row.Empty(R.string.empty_search) }
        if (where == "files") return
        val st = bookState; val note = if (!ready || st == null) "" else if (!st.done) act.getString(R.string.find_reading, st.read, st.all) else if (st.blank > 0) act.resources.getQuantityString(R.plurals.find_blank, st.blank, st.blank) else ""
        if (ready && found.isEmpty()) { if (st?.done == false) out += Row.ShelfHead(act.getString(R.string.find_in_books), note) else if (rest.isEmpty() || where == "books") out += Row.Empty(R.string.empty_search); return }
        if (found.isEmpty() || !ready) return
        out += Row.ShelfHead(act.getString(R.string.find_in_books), note)
        for (f in found.take(if (where == "books") 60 else 12)) { out += Row.Book(f); val open = bookOpen == f.item.id || found.size == 1; f.hits.take(if (open) 40 else 3).mapTo(out) { Row.Line(f.item, it) } }
    }
    private fun bookHead(f: BookWords.Found) = LinearLayout(act).apply {
        val b = DocShelves.of(f.item.name, VaultStore.pathOf(f.item.folderId)); gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, dp(8)); tag = "found_" + f.item.id
        addView(Framed(0f, 5).apply { addView(ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP; val c = if (b.part.isNotEmpty()) cover(b.cover) else null; if (c != null) setImageResource(c) else files.picture(this, f.item, {}) { setImageDrawable(tinted(R.drawable.ic_home_docs, dim)) } }, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(dp(34), dp(44)))
        addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL
            addView(text(listOf(b.full, part(b)).filter { it.isNotEmpty() }.joinToString(" · "), 16f, ink, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            addView(text(act.resources.getQuantityString(R.plurals.find_pages, f.pages, f.pages), 13f, dim)) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        val open = bookOpen == f.item.id
        if (f.hits.size > 3 && found.size > 1) addView(text(act.getString(if (open) R.string.find_less else R.string.shelf_all, f.pages), 14f, going, true).apply { gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), 0); background = press(null, 11); setOnClickListener { bookOpen = if (open) null else f.item.id; on.changed() } }, LinearLayout.LayoutParams(-2, dp(38)).apply { marginStart = dp(8) })
    }
    /** A page of a book: its number, and the line the words are in, lit. */
    private fun foundLine(i: VaultItem, h: BookWords.Hit) = LinearLayout(act).apply {
        background = press(card, 14); setPadding(dp(14), dp(12), dp(16), dp(12)); isBaselineAligned = false; layoutParams = FrameLayout.LayoutParams(-1, -2); layoutDirection = View.LAYOUT_DIRECTION_LTR; tag = "line_${h.page}"
        addView(text(act.getString(R.string.find_page, h.page + 1), 13f, going, true).apply { gravity = Gravity.CENTER; background = shape(well, 9); setPadding(dp(10), dp(5), dp(10), dp(5)) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(14) })
        val s = android.text.SpannableString(h.line); val glow = EfbUi.pick(0x66FFC53D, 0x80FFD54F.toInt())
        for (r in h.lit) { if (r.last >= s.length) continue; s.setSpan(android.text.style.BackgroundColorSpan(glow), r.first, r.last + 1, 0); s.setSpan(android.text.style.StyleSpan(Typeface.BOLD), r.first, r.last + 1, 0); s.setSpan(android.text.style.ForegroundColorSpan(ink), r.first, r.last + 1, 0) }
        addView(text(s, 14.5f, soft).apply { setPadding(0, dp(3), 0, dp(3)); maxLines = 4; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 1.15f); textDirection = View.TEXT_DIRECTION_FIRST_STRONG }, LinearLayout.LayoutParams(0, -2, 1f))
        setOnClickListener { hideKeys(); on.page(i, h.page, h.find) }
    }

    private inner class Holder(v: View) : RecyclerView.ViewHolder(v)
    private inner class Cards : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = rows.size
        override fun getItemViewType(position: Int) = when (val r = rows[position]) {
            is Row.Hero -> HERO; is Row.Top -> TOP; is Row.Head -> HEAD; is Row.Empty -> EMPTY; is Row.Keys -> TOP; is Row.Films -> NOW; is Row.Book -> HEAD; is Row.Line -> LINE; is Row.Now -> NOW; is Row.ShelfHead -> HEAD; is Row.Stack -> TOP; is Row.Part -> PLAIN
            is Row.Shelved -> if (r.group.book.shelf == DocShelves.Shelf.AIRPORTS) AIR else BOOK
            is Row.Card -> when (r.entry) { is Entry.FolderEntry -> DIR; is Entry.FileEntry -> when (r.entry.item.kind) { Kind.VIDEO -> VIDEO; Kind.PDF -> COVER; Kind.IMAGE -> PICTURE; else -> PLAIN } }
        }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(when (viewType) {
            DIR -> DirCard(); VIDEO -> FileCard(9f / 16f, 18); COVER -> FileCard(1f / .775f, 8); PICTURE -> FileCard(1f, 14); BOOK -> BookCard()
            else -> FrameLayout(act)
        }.apply { layoutParams = RecyclerView.LayoutParams(-1, -2) })
        override fun onBindViewHolder(h: Holder, position: Int) {
            val v = h.itemView
            when (val r = rows[position]) {
                is Row.Card -> { when (v) { is DirCard -> v.bind(r.entry as Entry.FolderEntry); is FileCard -> v.bind(r.entry as Entry.FileEntry); is FrameLayout -> { v.removeAllViews(); v.addView(plainRow(r.entry as Entry.FileEntry)) } } }
                is Row.Shelved -> if (v is BookCard) v.bind(r.group) else { v as FrameLayout; v.removeAllViews(); v.addView(airport(r.group)) }
                else -> { v as FrameLayout; v.removeAllViews(); v.addView(when (r) { is Row.Hero -> hero(); is Row.Top -> top(r.folder); is Row.Head -> head(r); is Row.Keys -> shelfKeys(r.all); is Row.Films -> films(r.items); is Row.Book -> bookHead(r.found); is Row.Line -> foundLine(r.item, r.hit); is Row.Now -> reading(r.items); is Row.ShelfHead -> shelfHead(r); is Row.Stack -> stackTop(r.group); is Row.Part -> partRow(r.entry, r.book); is Row.Empty -> text(act.getString(r.text), 16f, dim).apply { gravity = Gravity.CENTER; setPadding(dp(24), dp(70), dp(24), dp(40)) }; else -> View(act) }, FrameLayout.LayoutParams(-1, -2)) }
            }
        }
    }

    // ---- the top of the first page: the map, and what to go on with ----

    /** The laptop's videos that were being watched, the last one first. */
    private fun lately(): List<VaultItem> {
        val p = VaultLock.prefs(act)
        return files.items.filter { it.kind == Kind.VIDEO && p.getLong("pos_${files.key(it.id)}", 0L) > 5000 }.sortedWith(compareByDescending<VaultItem> { p.getLong("at_${files.key(it.id)}", 0L) }.thenBy(NaturalOrder) { it.name }).take(if (room >= 780) 3 else 2)
    }

    private fun films(films: List<VaultItem>) = LinearLayout(act).apply {
            val n = if (room >= 780) 3 else if (room >= 540) 2 else 1; orientation = if (n == 1) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            for ((i, f) in films.withIndex()) addView(filmCard(f), if (n == 1) LinearLayout.LayoutParams(-1, dp(190)).apply { if (i > 0) topMargin = dp(2 * GAP) } else LinearLayout.LayoutParams(0, dp(208), 1f).apply { if (i > 0) marginStart = dp(2 * GAP) })
            if (n > films.size && n > 1) addView(View(act), LinearLayout.LayoutParams(0, 1, (n - films.size).toFloat()).apply { marginStart = dp(2 * GAP * (n - films.size)) })
        }

    private fun hero(): View {
        if (far) return films(lately())
        val film = Seen.lastVideo(act); val roomy = room >= 780; val books = Seen.lastBooks(act, 2)
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        fun row(h: Int, vararg v: Pair<View, Float>) = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL
            for ((i, p) in v.withIndex()) addView(p.first, LinearLayout.LayoutParams(0, -1, p.second).apply { if (i > 0) marginStart = dp(2 * GAP) }) }.also { box.addView(it, LinearLayout.LayoutParams(-1, dp(h)).apply { if (box.childCount > 0) topMargin = dp(2 * GAP) }) }
        if (roomy) {
            val shelf = if (books.isEmpty()) null else LinearLayout(act).apply { orientation = LinearLayout.VERTICAL
                for ((i, b) in books.withIndex()) addView(bookCard(b), LinearLayout.LayoutParams(-1, 0, 1f).apply { if (i > 0) topMargin = dp(2 * GAP) }) }
            row(236, *listOfNotNull(mapCard() to 1.25f, film?.let { filmCard(it) to 1.25f }, shelf?.let { it to 1f }).toTypedArray())
        } else if (room >= 540) {
            row(208, *listOfNotNull(mapCard() to 1f, film?.let { filmCard(it) to 1f }).toTypedArray()); if (books.isNotEmpty()) row(112, *books.map { bookCard(it) to 1f }.toTypedArray())
        } else { row(180, mapCard() to 1f); film?.let { row(190, filmCard(it) to 1f) }; for (b in books) row(108, bookCard(b) to 1f) }
        return box
    }

    private fun pictureCard(name: Int) = FrameLayout(act).apply {
        background = shape(card, 20); clipToOutline = true; contentDescription = act.getString(name)
        foreground = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, shape(WHITE, 20))
    }
    private fun shade() = View(act).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0x33000000, 0xE60B0D10.toInt())) }

    private fun mapCard() = pictureCard(R.string.map_open).apply {
        tag = "home_map"
        addView(ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP; HomePictures.mapInto(this) }, FrameLayout.LayoutParams(-1, -1)); addView(shade(), FrameLayout.LayoutParams(-1, -1))
        addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL
            addView(icon(R.drawable.ic_home_map, WHITE), LinearLayout.LayoutParams(dp(26), dp(26))); addView(text(act.getString(R.string.map_open), 21f, WHITE, true).apply { typeface = BOLD }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(18), 0, dp(18), dp(16)) })
        setOnClickListener { on.go(MapActivity::class.java) }
    }

    private fun filmCard(item: VaultItem) = pictureCard(R.string.home_watching).apply {
        tag = "home_film"; val s = Seen.video(act, files.key(item.id)); background = shape(0xFF1B2028.toInt(), 20)
        addView(ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP; files.picture(this, item, {}) {} }, FrameLayout.LayoutParams(-1, -1)); addView(shade(), FrameLayout.LayoutParams(-1, -1))
        val words = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL
            addView(text(act.getString(R.string.home_watching), 13f, 0xFFD5DAE0.toInt()))
            addView(text(title(item), 18f, WHITE, true).apply { typeface = BOLD; maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            if (s.dur > s.pos) addView(text(act.getString(R.string.home_left, ((s.dur - s.pos) / 60000 + 1).toInt()), 13f, 0xFFD5DAE0.toInt()))
        }
        val foot = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL
            addView(LinearLayout(act).apply { gravity = Gravity.BOTTOM
                addView(words, LinearLayout.LayoutParams(0, -2, 1f))
                addView(ImageView(act).apply { setImageResource(R.drawable.ic_home_play); imageTintList = ColorStateList.valueOf(0xFF0D0F12.toInt()); background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(WHITE) }; val p = dp(9); setPadding(p, p, p, p) }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(10) })
            })
            if (s.dur > 0) addView(Bar(s.pos.toFloat() / s.dur, WHITE, 0x55FFFFFF), LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(11) })
        }
        addView(foot, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(18), 0, dp(18), dp(16)) })
        val e = Entry.FileEntry(item, null); setOnClickListener { on.open(e) }; setOnLongClickListener { on.menu(e, it); true }
    }

    private fun bookCard(item: VaultItem, book: DocShelves.Book? = null) = LinearLayout(act).apply {
        tag = "home_book"; gravity = Gravity.CENTER_VERTICAL; background = press(card, 18); setPadding(dp(12), dp(10), dp(14), dp(10))
        val words = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        fun write() = words.run { removeAllViews()
            val page = Seen.page(act, item.id) + 1; val of = Seen.pages(act, item.id)
            addView(text(book?.full ?: title(item), 14.5f, ink, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            addView(text((book?.let { part(it) }?.takeIf { it.isNotEmpty() }?.let { "$it · " } ?: "") + if (of >= page) act.getString(R.string.home_page_of, page, of) else act.getString(R.string.home_page, page), 13f, dim).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.START; setPadding(0, dp(2), 0, 0) })
            if (of >= page) addView(Bar(page.toFloat() / of, going, line), LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(8) })
        }
        write()
        addView(Framed(0f, 6).apply { addView(ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP; val c = if (book != null && book.part.isNotEmpty()) cover(book.cover) else null; if (c != null) setImageResource(c) else files.picture(this, item, { write() }) { setImageDrawable(tinted(R.drawable.ic_home_docs, dim)) } }, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(dp(66), dp(86)))
        addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        val e = Entry.FileEntry(item, null); setOnClickListener { on.open(e) }; setOnLongClickListener { on.menu(e, it); true }
    }

    // ---- the cards ----

    /** Its videos: how many, how many watched, how many begun. */
    private fun watched(id: String): Triple<Int, Int, Int> = counted.getOrPut(id) { val ids = files.subtree(id); val s = files.items.filter { it.folderId in ids && it.kind == Kind.VIDEO }.map { Seen.video(act, files.key(it.id)).state }; Triple(s.size, s.count { it == 2 }, s.count { it == 1 }) }
    private val counted = HashMap<String, Triple<Int, Int, Int>>()

    private inner class DirCard : LinearLayout(act) {
        private val sign = TextView(act).apply { gravity = Gravity.CENTER; textSize = 20f; setTextColor(ink) }; private val pic = ImageView(act); private val ring = Ring()
        private val name = text("", 15f, ink, true); private val info = text("", 13f, dim); private val more = key(R.drawable.ic_more, R.string.details) {}
        init {
            orientation = VERTICAL; background = press(card, 18); setPadding(dp(14), dp(12), dp(6), dp(14))
            addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL
                addView(FrameLayout(act).apply { addView(sign, FrameLayout.LayoutParams(-1, -1)); addView(pic, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)) }, LayoutParams(dp(42), dp(42)))
                addView(View(act), LayoutParams(0, 1, 1f)); addView(ring, LayoutParams(dp(30), dp(30))); addView(more, LayoutParams(dp(40), dp(44)))
            })
            for (t in listOf(name, info)) t.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            addView(name, LayoutParams(-1, -2).apply { topMargin = dp(8); marginEnd = dp(6) }); addView(info, LayoutParams(-1, -2).apply { topMargin = dp(1); marginEnd = dp(6) })
        }
        fun bind(e: Entry.FolderEntry) {
            val f = e.folder; val (mark, plain) = emblem(f.name); val (all, done, some) = watched(f.id)
            val c = paint[(files.folders.indexOfFirst { it.id == f.id }).coerceAtLeast(0) % paint.size]
            sign.text = mark; pic.visibility = if (mark.isEmpty()) View.VISIBLE else View.GONE; (sign.parent as View).background = shape(c and 0x00FFFFFF or 0x2E000000, 12)
            pic.setImageDrawable(tinted(if (f.name == NoteShelf.BIG || f.parentId?.let { p -> files.folders.firstOrNull { it.id == p }?.name } == NoteShelf.BIG) R.drawable.ic_home_notes else if (all > 0) R.drawable.ic_home_school else R.drawable.ic_home_folder, if (EfbUi.light) dark(c) else c))
            name.text = plain; val count = if (all > 0 && done + some > 0) act.getString(R.string.home_seen, done, all) else act.getString(R.string.items_count, e.count)
            info.text = if (e.path.isNullOrEmpty()) count else "${e.path} · $count"
            ring.visibility = if (all > 0 && done + some > 0) View.VISIBLE else View.GONE; ring.part = done.toFloat() / maxOf(1, all); ring.color = c; ring.invalidate()
            contentDescription = f.name; setOnClickListener { on.open(e) }; setOnLongClickListener { on.menu(e, more); true }; more.setOnClickListener { on.menu(e, more) }
        }
    }

    private inner class FileCard(ratio: Float, round: Int) : LinearLayout(act) {
        private val pic = ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP }; private val sign = ImageView(act); private val bar = Bar(0f, WHITE, 0x66FFFFFF); private val foot = View(act).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0, 0x99000000.toInt())) }
        private val tick = ImageView(act).apply { setImageResource(R.drawable.ic_check); imageTintList = ColorStateList.valueOf(WHITE); background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF2FB866.toInt()) }; val p = dp(6); setPadding(p, p, p, p) }
        private val name = text("", 14.5f, ink, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }; private val info = text("", 13f, dim).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }; private val more = key(R.drawable.ic_more, R.string.details) {}
        init {
            orientation = VERTICAL
            addView(Framed(ratio, round).apply { foreground = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, shape(WHITE, round))
                addView(sign, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER)); addView(pic, FrameLayout.LayoutParams(-1, -1)); addView(foot, FrameLayout.LayoutParams(-1, dp(44), Gravity.BOTTOM)); addView(bar, FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(12)) })
                addView(tick, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP or Gravity.END).apply { setMargins(dp(10), dp(10), dp(10), 0) }) }, LayoutParams(-1, -2))
            addView(LinearLayout(act).apply { addView(LinearLayout(act).apply { orientation = VERTICAL; addView(name); addView(info) }, LayoutParams(0, -2, 1f).apply { topMargin = dp(9) }); addView(more, LayoutParams(dp(36), dp(44))) }, LayoutParams(-1, -2))
        }
        fun bind(e: Entry.FileEntry) {
            val it = e.item; name.text = title(it)
            sign.setImageDrawable(tinted(when (it.kind) { Kind.VIDEO -> R.drawable.ic_home_video; Kind.IMAGE -> R.drawable.ic_home_images; else -> R.drawable.ic_home_docs }, dim)); files.picture(pic, it, {}) {}
            val s = if (it.kind == Kind.VIDEO) Seen.video(act, files.key(it.id)) else null
            val some = s != null && s.state == 1 && s.dur > 0; for (v in listOf(bar, foot)) v.visibility = if (some) View.VISIBLE else View.GONE; if (some) bar.set(s!!.pos.toFloat() / s.dur); tick.visibility = if (s?.state == 2) View.VISIBLE else View.GONE
            val size = if (it.isLink) act.getString(R.string.link_label) else Formatter.formatShortFileSize(act, it.size)
            val line = when { s != null && some -> act.getString(R.string.home_left, ((s.dur - s.pos).coerceAtLeast(0) / 60000 + 1).toInt()); s?.state == 2 -> act.getString(R.string.video_watched); it.kind == Kind.PDF && Seen.page(act, files.key(it.id)) > 0 -> act.getString(R.string.home_page, Seen.page(act, files.key(it.id)) + 1); else -> size }
            info.text = if (e.path != null) "${e.path.ifEmpty { act.getString(R.string.root) }} · $line" else line
            contentDescription = it.name; setOnClickListener { on.open(e) }; setOnLongClickListener { on.menu(e, more); true }; more.setOnClickListener { on.menu(e, more) }
        }
    }

    private fun plainRow(e: Entry.FileEntry) = LinearLayout(act).apply {
        gravity = Gravity.CENTER_VERTICAL; background = press(card, 14); setPadding(dp(14), dp(8), dp(4), dp(8)); layoutParams = FrameLayout.LayoutParams(-1, -2)
        addView(ImageView(act).apply { setImageDrawable(tinted(if (e.item.kind == Kind.AUDIO) R.drawable.ic_audio else R.drawable.ic_home_docs, going)) }, LinearLayout.LayoutParams(dp(26), dp(26)))
        addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; addView(text(e.item.name, 15f, ink, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }); val size = Formatter.formatShortFileSize(act, e.item.size); addView(text(if (e.path.isNullOrEmpty()) size else "${e.path} · $size", 13f, dim).apply { maxLines = 1 }) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        val more = key(R.drawable.ic_more, R.string.details) { on.menu(e, it) }; addView(more, LinearLayout.LayoutParams(dp(44), dp(44)))
        contentDescription = e.item.name; setOnClickListener { on.open(e) }; setOnLongClickListener { on.menu(e, more); true }
    }

    private fun head(r: Row.Head) = LinearLayout(act).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8)); minimumHeight = dp(44)
        addView(text(act.getString(r.title), 18f, ink, true).apply { typeface = BOLD }, LinearLayout.LayoutParams(0, -2, 1f)); if (r.sort) addView(pill(R.drawable.ic_home_sort, R.string.sort) { on.sort() }, LinearLayout.LayoutParams(-2, dp(38)))
    }

    /** The head of an open folder: the way back, its name, and how much of it is watched. */
    private fun top(f: Folder) = LinearLayout(act).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(14)); val (all, done, some) = watched(f.id)
        addView(key(R.drawable.ic_back, R.string.root) { on.up() }.apply { contentDescription = "home_up"; imageTintList = ColorStateList.valueOf(soft) }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginStart = -dp(8); marginEnd = dp(8) })
        addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL
            val path = files.pathOf(f.parentId); if (path.isNotEmpty()) addView(text(path, 13f, dim).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.START })
            addView(text(f.name, if (room >= 540) 26f else 21f, ink, true).apply { typeface = BOLD; maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            if (all > 0) addView(LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, 0)
                addView(Bar(done.toFloat() / all, paint[0], line), LinearLayout.LayoutParams(dp(if (room >= 540) 180 else 80), dp(5)).apply { marginEnd = dp(12) })
                addView(text(act.getString(R.string.home_seen, done, all) + if (some > 0) " · " + act.getString(R.string.home_going, some) else "", 13.5f, dim).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val ids = files.subtree(f.id); val narrow = room < 540
        if (files.items.any { it.folderId in ids && it.kind == Kind.VIDEO && !it.isLink }) addView(pill(R.drawable.ic_home_pdf, R.string.home_notes, narrow) { on.notes(f) }, LinearLayout.LayoutParams(-2, dp(42)).apply { marginStart = dp(10) })
        addView(pill(R.drawable.ic_home_sort, R.string.sort, narrow) { on.sort() }, LinearLayout.LayoutParams(-2, dp(42)).apply { marginStart = dp(10) })
    }

    // ---- the documents' shelves ----

    private fun shelfKeys(all: List<Key>) = HorizontalScrollView(act).apply {
        isHorizontalScrollBarEnabled = false; clipToPadding = false; setPadding(0, 0, 0, dp(12))
        addView(LinearLayout(act).apply {
            for (s in all) { val at = s.at
                addView(text(s.name, 14f, if (at) ground else soft, true).apply { gravity = Gravity.CENTER; setPadding(dp(15), 0, dp(15), 0); background = press(if (at) ink else card, 11); isSelected = at; tag = s.tag
                    setOnClickListener { s.go(); on.changed() } }, LinearLayout.LayoutParams(-2, dp(40)).apply { marginEnd = dp(8) }) }
        })
    }

    private fun shelfHead(r: Row.ShelfHead) = LinearLayout(act).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(6)); minimumHeight = dp(44)
        addView(text(r.title, if (r.small) 15.5f else 18f, if (r.small) soft else ink, true).apply { if (!r.small) typeface = BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
        if (r.note.isNotEmpty() && room >= 540) addView(text(r.note, 13f, dim))
        if (r.sort) addView(pill(R.drawable.ic_home_sort, R.string.sort) { on.sort() }, LinearLayout.LayoutParams(-2, dp(38)).apply { marginStart = dp(10) })
        if (r.all > 0) addView(text(act.getString(R.string.shelf_all, r.all), 14f, going, true).apply { gravity = Gravity.CENTER; setPadding(dp(12), 0, dp(12), 0); background = press(null, 11); setOnClickListener { r.go(); on.changed() } }, LinearLayout.LayoutParams(-2, dp(38)).apply { marginStart = dp(8) })
    }

    private fun reading(l: List<VaultItem>) = LinearLayout(act).apply {
        val n = if (room >= 780) 3 else if (room >= 540) 2 else 1; orientation = if (n == 1) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        for ((i, b) in l.withIndex()) addView(bookCard(b, DocShelves.of(b.name, VaultStore.pathOf(b.folderId))), if (n == 1) LinearLayout.LayoutParams(-1, dp(108)).apply { if (i > 0) topMargin = dp(2 * GAP) } else LinearLayout.LayoutParams(0, dp(108), 1f).apply { if (i > 0) marginStart = dp(2 * GAP) })
        if (n > l.size && n > 1) addView(View(act), LinearLayout.LayoutParams(0, 1, (n - l.size).toFloat()).apply { marginStart = dp(2 * GAP * (n - l.size)) })
    }

    /** An airport: its letters large, its name, and whether its page is still good. */
    private fun airport(g: DocShelves.Group) = LinearLayout(act).apply {
        val b = g.book; val e = g.files[0].first; val old = over(b)
        gravity = Gravity.CENTER_VERTICAL; background = press(card, 18); setPadding(dp(16), dp(12), dp(14), dp(12)); layoutParams = FrameLayout.LayoutParams(-1, -2); tag = "air_" + b.title
        addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL
            addView(text(b.title, 22f, ink, true).apply { typeface = BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textDirection = View.TEXT_DIRECTION_LTR })
            addView(text(when { old -> act.getString(R.string.shelf_old, day(DocShelves.ends(b)!!)); b.region -> act.getString(R.string.shelf_book); else -> airports[b.title] ?: title(e.item) }, 13f, if (old) paint[0] else dim).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }) }, LinearLayout.LayoutParams(0, -2, 1f))
        if (b.edition != null && !old) addView(icon(R.drawable.ic_check, 0xFF2FB866.toInt()), LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(8) })
        contentDescription = e.item.name; setOnClickListener { on.open(e) }; setOnLongClickListener { on.menu(e, it); true }
        if (airports.isEmpty() && !asked) { asked = true
            Thread { val m = try { AviationData.airports(act.applicationContext).flatMap { a -> listOf(a.ident, a.icao).filter { it.isNotEmpty() }.map { it to spoken(a.name) } }.toMap() } catch (x: Exception) { emptyMap() }
                act.runOnUiThread { if (m.isNotEmpty()) { airports = m; if (filter == R.id.chip_docs) adapter.notifyDataSetChanged() } } }.start() }
    }
    private var airports: Map<String, String> = emptyMap(); private var asked = false
    /** "HENDERSON EXEC" as a name is written. */
    private fun spoken(s: String) = if (s.any { it.isLowerCase() }) s else s.lowercase().split(' ').joinToString(" ") { w -> w.split('/').joinToString("/") { it.replaceFirstChar { c -> c.uppercase() } } }

    /** The head of a book whose files are laid out. */
    private fun stackTop(g: DocShelves.Group) = LinearLayout(act).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(14))
        addView(key(R.drawable.ic_back, R.string.root) { back(); on.changed() }.apply { contentDescription = "home_up"; imageTintList = ColorStateList.valueOf(soft) }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginStart = -dp(8); marginEnd = dp(8) })
        addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL
            addView(text(g.book.full, if (room >= 540) 26f else 21f, ink, true).apply { typeface = BOLD; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }); addView(text(count(g), 13.5f, dim)) }, LinearLayout.LayoutParams(0, -2, 1f))
    }
    private fun count(g: DocShelves.Group) = act.getString(if (g.files.all { it.second.chapter != null }) R.string.shelf_chapters else if (g.files.all { it.second.part.isEmpty() }) R.string.shelf_copies else R.string.shelf_files, g.files.size)

    private fun partRow(e: Entry.FileEntry, b: DocShelves.Book) = LinearLayout(act).apply {
        gravity = Gravity.CENTER_VERTICAL; background = press(card, 14); setPadding(dp(16), dp(10), dp(4), dp(10)); layoutParams = FrameLayout.LayoutParams(-1, -2)
        addView(icon(if (b.part.isEmpty()) R.drawable.ic_home_study else R.drawable.ic_home_docs, going), LinearLayout.LayoutParams(dp(24), dp(24)))
        addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL
            addView(text(b.part.ifEmpty { act.getString(R.string.shelf_book) }, 15.5f, ink, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            addView(text(listOfNotNull(progress(e.item), Formatter.formatShortFileSize(act, e.item.size), e.path?.ifEmpty { null }).distinct().joinToString(" · "), 13f, dim).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) })
        val more = key(R.drawable.ic_more, R.string.details) { on.menu(e, it) }; addView(more, LinearLayout.LayoutParams(dp(44), dp(44)))
        contentDescription = e.item.name; setOnClickListener { on.open(e) }; setOnLongClickListener { on.menu(e, more); true }
    }

    /** The FAA's covers of the handbooks most read: a chapter's own first page is only text. */
    private fun cover(short: String?): Int? = when (short) { "afh" -> R.drawable.cover_afh; "phak" -> R.drawable.cover_phak; "ifh" -> R.drawable.cover_ifh; "iph" -> R.drawable.cover_iph; "aih" -> R.drawable.cover_aih; else -> null }

    /** A book on its shelf; one in several files shows the edges of the others behind it, and how many. */
    private inner class BookCard : LinearLayout(act) {
        private val pic = ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val label = text("", 17f, WHITE, true).apply { typeface = BOLD; setPadding(dp(14), dp(18), dp(12), dp(12)); maxLines = 7; ellipsize = TextUtils.TruncateAt.END }
        private val badge = text("", 12.5f, WHITE, true).apply { setPadding(dp(9), dp(4), dp(9), dp(4)); background = shape(0xE60D0F12.toInt(), 8); maxLines = 1 }
        private val behind = View(act).apply { background = shape(EfbUi.pick(0xFF3A4754.toInt(), 0xFFB9C4D0.toInt()), 8) }; private val behind2 = View(act).apply { background = shape(EfbUi.pick(0xFF2A333D.toInt(), 0xFFD3DBE4.toInt()), 8) }
        private val name = text("", 14.5f, ink, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }; private val info = text("", 13f, dim).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }; private val more = key(R.drawable.ic_more, R.string.details) {}
        init {
            orientation = VERTICAL
            addView(FrameLayout(act).apply {
                addView(behind2, FrameLayout.LayoutParams(-1, dp(40)).apply { setMargins(dp(16), 0, dp(16), 0) }); addView(behind, FrameLayout.LayoutParams(-1, dp(40)).apply { setMargins(dp(8), dp(5), dp(8), 0) })
                addView(Framed(1f / .775f, 8).apply { foreground = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, shape(WHITE, 8))
                    addView(label, FrameLayout.LayoutParams(-1, -1)); addView(pic, FrameLayout.LayoutParams(-1, -1)); addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(dp(8), dp(8), dp(8), dp(8)) })
                }, FrameLayout.LayoutParams(-1, -2).apply { topMargin = dp(11) })
            }, LayoutParams(-1, -2))
            addView(LinearLayout(act).apply { addView(LinearLayout(act).apply { orientation = VERTICAL; addView(name); addView(info) }, LayoutParams(0, -2, 1f).apply { topMargin = dp(9) }); addView(more, LayoutParams(dp(36), dp(44))) }, LayoutParams(-1, -2))
        }
        fun bind(g: DocShelves.Group) {
            val b = g.book; val e = g.one; val own = g.whole?.takeIf { it.item.kind == Kind.PDF } ?: if (b.shelf != DocShelves.Shelf.HANDBOOKS) g.files[0].first else null
            tag = "book_" + b.key; name.text = b.title; info.text = about(g)
            for (v in listOf(behind, behind2, badge)) v.visibility = if (e == null) View.VISIBLE else View.GONE; badge.text = if (e == null) count(g) else ""
            more.visibility = if (e == null) View.GONE else View.VISIBLE
            label.text = b.full; label.setBackgroundColor(intArrayOf(0xFF12406B.toInt(), 0xFF1E5B52.toInt(), 0xFF6A3B22.toInt(), 0xFF4A3A78.toInt(), 0xFF7A2B36.toInt(), 0xFF37474F.toInt())[Math.floorMod(b.title.hashCode(), 6)])
            val c = cover(b.cover)
            if (own != null) HomePictures.into(pic, own.item, { info.text = about(g) }) else { pic.tag = null; if (c != null) pic.setImageResource(c) else pic.setImageDrawable(null) }
            contentDescription = e?.item?.name ?: b.full
            setOnClickListener { if (e != null) on.open(e) else { stack = b.key; on.changed() } }; setOnLongClickListener { if (e != null) on.menu(e, more); e != null }; more.setOnClickListener { if (e != null) on.menu(e, more) }
        }
    }

    // ---- small parts ----

    private fun lcm(a: Int, b: Int): Int { var x = a; var y = b; while (y != 0) { val t = x % y; x = y; y = t }; return a / x * b }
    private fun dark(c: Int) = android.graphics.Color.rgb((android.graphics.Color.red(c) * .62f).toInt(), (android.graphics.Color.green(c) * .62f).toInt(), (android.graphics.Color.blue(c) * .62f).toInt())
    /** "📘 Chart Supplement": its own sign, and the name after it. */
    private fun emblem(name: String): Pair<String, String> {
        val t = name.trim(); if (t.isEmpty()) return "" to name
        val c = t.codePointAt(0); if (c < 0x2190 || Character.isLetterOrDigit(c)) return "" to t
        val cut = t.indexOf(' '); return if (cut in 1..8 && cut < t.length - 1) t.substring(0, cut) to t.substring(cut + 1).trim() else "" to t
    }
    /** The file's name without its ending. */
    private fun title(i: VaultItem): String { val e = i.name.substringAfterLast('.', ""); return (if (e.length in 2..4 && !e.contains(' ')) i.name.dropLast(e.length + 1) else i.name).trim().ifEmpty { i.name } }

    private fun shape(c: Int, r: Int) = GradientDrawable().apply { cornerRadius = dp(r).toFloat(); setColor(c) }
    private fun press(c: Int?, r: Int) = RippleDrawable(ColorStateList.valueOf(EfbUi.pick(0x22FFFFFF, 0x18000000)), c?.let { shape(it, r) }, shape(WHITE, r))
    private fun tinted(d: Int, c: Int) = act.getDrawable(d)?.mutate()?.apply { setTint(c) }
    private fun icon(d: Int, c: Int) = ImageView(act).apply { setImageResource(d); imageTintList = ColorStateList.valueOf(c) }
    private fun text(t: CharSequence, size: Float, color: Int, strong: Boolean = false) = TextView(act).apply { text = t; textSize = size; setTextColor(color); if (strong) typeface = EfbUi.MEDIUM; textAlignment = View.TEXT_ALIGNMENT_VIEW_START }
    private fun key(d: Int, name: Int, go: (View) -> Unit) = ImageButton(act).apply { setImageResource(d); imageTintList = ColorStateList.valueOf(dim); contentDescription = act.getString(name); scaleType = ImageView.ScaleType.CENTER; background = press(null, 22); setPadding(0, 0, 0, 0); setOnClickListener { go(it) } }
    private fun pill(d: Int, name: Int, bare: Boolean = false, go: () -> Unit) = LinearLayout(act).apply {
        gravity = Gravity.CENTER; background = press(well, 12); setPadding(dp(12), 0, dp(if (bare) 12 else 15), 0); contentDescription = act.getString(name)
        addView(icon(d, soft), LinearLayout.LayoutParams(dp(20), dp(20))); if (!bare) addView(text(act.getString(name), 14f, ink, true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) }); setOnClickListener { go() }
    }

    /** A box as high as [ratio] of its width (0: as it is told), with round corners. */
    private inner class Framed(private val ratio: Float, round: Int) : FrameLayout(act) {
        init { background = shape(well, round); clipToOutline = true }
        override fun onMeasure(w: Int, h: Int) = if (ratio <= 0) super.onMeasure(w, h) else super.onMeasure(w, MeasureSpec.makeMeasureSpec((MeasureSpec.getSize(w) * ratio).toInt(), MeasureSpec.EXACTLY))
    }
    private inner class Bar(private var part: Float, private val ink: Int, private val under: Int) : View(act) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun set(v: Float) { part = v; invalidate() }
        override fun onDraw(c: Canvas) { val h = height.toFloat(); val w = width.toFloat(); p.color = under; c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p); if (part <= 0) return
            val x = (w * part.coerceIn(0f, 1f)).coerceAtLeast(h); p.color = ink; if (layoutDirection == LAYOUT_DIRECTION_RTL) c.drawRoundRect(w - x, 0f, w, h, h / 2, h / 2, p) else c.drawRoundRect(0f, 0f, x, h, h / 2, h / 2, p) }
    }
    private inner class Ring : View(act) {
        var part = 0f; var color = 0
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        override fun onDraw(c: Canvas) { val s = dp(3.5f).toFloat(); p.strokeWidth = s; val r = RectF(s, s, width - s, height - s); p.color = line; c.drawOval(r, p); if (part > 0) { p.color = this.color; c.drawArc(r, -90f, 360f * part, false, p) } }
    }

    // Last, when everything above is there.
    init { build() }

    private companion object {
        const val EDGE = 24; const val GAP = 7; const val WHITE = 0xFFFFFFFF.toInt()
        const val HERO = 0; const val LINE = 13; const val TOP = 1; const val HEAD = 2; const val DIR = 3; const val VIDEO = 4; const val COVER = 5; const val PICTURE = 6; const val PLAIN = 7; const val EMPTY = 8; const val NOW = 10; const val BOOK = 11; const val AIR = 12
        val BOLD: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
}
