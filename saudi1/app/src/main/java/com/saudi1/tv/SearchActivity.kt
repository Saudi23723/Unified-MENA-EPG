package com.saudi1.tv

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One search for everything (like HotPlayer): from the 3rd letter the results show while typing —
 *  live channels, movies and series in three rows. */
@SuppressLint("NotifyDataSetChanged", "SetTextI18n")
class SearchActivity : BaseActivity() {
    private val d by lazy { resources.displayMetrics.density }
    private lateinit var box: EditText
    private lateinit var info: TextView
    private var job: Job? = null
    private val live = Row(0); private val movies = Row(1); private val series = Row(2); private val progs = Row(3)
    private var guides: List<Pair<Channel, List<Program>>> = emptyList()
    private var allMovies: List<VodItem>? = null
    private var allSeries: List<VodItem>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((40 * d).toInt(), (28 * d).toInt(), (40 * d).toInt(), (40 * d).toInt()) }
        box = EditText(this).apply {
            hint = "Search channels, movies and series…"; setSingleLine(); textSize = 22f
            setBackgroundResource(R.drawable.edit_bg); setPadding((20 * d).toInt(), 0, (20 * d).toInt(), 0)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ -> written(); true }
        }
        col.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (60 * d).toInt()))
        info = TextView(this).apply { textSize = 15f; setTextColor(getColor(R.color.text2)); setPadding((6 * d).toInt(), (10 * d).toInt(), 0, 0); text = "Type 3 letters or more" }
        col.addView(info)
        // movies / series lists load in the background while the viewer types
        val mode = intent.getStringExtra("mode") ?: ""
        listOf(live to "Live TV", progs to "TV Guide (programs)", movies to "Movies", series to "Series").let { rows ->
            (if (mode == "s") listOf(rows[3], rows[2], rows[0], rows[1]) else if (mode == "m") listOf(rows[2], rows[3], rows[0], rows[1]) else rows).forEach { (r, t) -> r.attach(col, t) }
        }
        setContentView(ScrollView(this).apply { addView(col); isFillViewport = true })
        box.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { onward = false; query(s.toString()) }
        })
        lifecycleScope.launch(Dispatchers.IO) {
            if (Api.groups.isEmpty()) try { Api.load(cached = true) } catch (_: Exception) { }
            // the app has only just been opened and its lists are still on the way: what is written is looked up again when they are here
            if (Api.groups.isEmpty()) launch {
                for (n in 0 until 20) { if (Api.groups.isNotEmpty()) break; delay(500) }
                if (Api.groups.isEmpty()) try { Api.load(cached = false) } catch (_: Exception) { }
                withContext(Dispatchers.Main) { if (box.text.length >= 3) query(box.text.toString()) }
            }
            // the copy on the device at once; a fresher one replaces it when the provider answers
            val again = { lifecycleScope.launch(Dispatchers.Default) { allMovies = Vod.quick(false) ?: allMovies; allSeries = Vod.quick(true) ?: allSeries
                index(); withContext(Dispatchers.Main) { if (box.text.length >= 3) query(box.text.toString()) } }; Unit }
            // a child finds only what is in his groups
            if (People.kid) { allMovies = People.titles(false); allSeries = People.titles(true) } else {
            allMovies = Vod.quick(false, again) ?: try { Vod.all(false) } catch (e: Exception) { emptyList() }
            allSeries = Vod.quick(true, again) ?: try { Vod.all(true) } catch (e: Exception) { emptyList() }
            }
            index()
            withContext(Dispatchers.Main) { if (box.text.length >= 3) query(box.text.toString()) }
            // the guide of the channels the viewer uses (favorites, last watched, the group open last): searched by program name
            val chans = (Api.groups.firstOrNull { it.id == Api.FAV }?.channels.orEmpty() + History.ids().mapNotNull { Api.byId[it] } +
                Api.group(Prefs.lastGroup)?.channels.orEmpty()).filter { it.id > 0 }.distinctBy { it.id }.take(80)
            val got = ArrayList<Pair<Channel, List<Program>>>()
            chans.chunked(8).forEach { part ->
                part.map { c -> async { c to Api.guide(c) } }.forEach { got.add(it.await()) }
                guides = got.toList()
                // the programs found so far show while the rest still load ("coppa" found nothing until all 80 were in)
                withContext(Dispatchers.Main) { if (box.text.length >= 3 && box.hasFocus()) query(box.text.toString()) }
            }
            withContext(Dispatchers.Main) { if (box.text.length >= 3) query(box.text.toString()) }
        }
        box.requestFocus()
    }

    private val phone by lazy { PhoneType(this, box) { written() } }
    /** Done, on the remote's keyboard or on the phone: to the first result, as soon as there is one */
    private var onward = false
    private fun written() { hideKeyboard(); onward = !toResults() }
    override fun onResume() { super.onResume(); phone.watch() }
    override fun onPause() { phone.stop(); super.onPause() }

    private fun hideKeyboard() = (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(box.windowToken, 0)

    /** to the first row that found something, on the one that was lit there last */
    private fun toResults(): Boolean {
        val r = listOf(live, progs, movies, series).sortedBy { it.order }.firstOrNull { it.items.isNotEmpty() } ?: return false
        r.rv.jump(r.rv.lit.coerceAtLeast(0)); return true
    }

    // every title made searchable once (accents and capitals taken off), not again for each letter typed
    @Volatile private var idxMovies: List<Pair<String, VodItem>> = emptyList()
    @Volatile private var idxSeries: List<Pair<String, VodItem>> = emptyList()
    private fun index() {
        idxMovies = (allMovies ?: emptyList()).sortedByDescending { it.added }.map { norm(it.name) to it }
        idxSeries = (allSeries ?: emptyList()).sortedByDescending { it.added }.map { norm(it.name) to it }
    }
    /** every channel the viewer can see: "All channels" holds only the playlist's own list, so the channels of a
     *  hidden group the viewer showed (Strong's Italian "PLATINUM TV": "IT: ITALIA 1 UHD") were never found
     *  (owner, 3 Dec 2026: searching "italia" found nothing) */
    private fun visibleChannels(): List<Channel> {
        val seen = HashSet<Int>(); val out = ArrayList<Channel>()
        (Api.groups.firstOrNull { it.id == Api.ALL }?.channels.orEmpty()).forEach { if (seen.add(it.id)) out.add(it) }
        Api.groups.filter { it.id != Api.ALL && it.id != Api.FAV }.forEach { g -> g.channels.forEach { if (seen.add(it.id)) out.add(it) } }
        return out
    }
    private val marks = Regex("\\p{M}")
    private fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKD).replace(marks, "").lowercase()

    private fun query(q0: String) {
        val q = norm(q0.trim())
        job?.cancel()
        if (q.length < 3) { listOf(live, progs, movies, series).forEach { it.set(emptyList()) }; info.text = "Type 3 letters or more"; return }
        job = lifecycleScope.launch {
            delay(250)
            val words = q.split(' ').filter { it.isNotEmpty() }
            fun hit(n: String) = norm(n).let { nn -> words.all { nn.contains(it) } }
            val (l, m, s) = withContext(Dispatchers.Default) {
                val ch = visibleChannels().filter { hit(it.name) }.take(200)
                fun has(nn: String) = words.all { nn.contains(it) }
                val mv = idxMovies.asSequence().filter { has(it.first) }.map { it.second }.take(200).toList()
                val se = idxSeries.asSequence().filter { has(it.first) }.map { it.second }.take(200).toList()
                Triple(ch.map { Item(it.name, it.logo, it, null, false) }, mv.map { Item(it.name, it.poster, null, it, false) }, se.map { Item(it.name, it.poster, null, it, true) })
            }
            val tf = Hours.f("EEE h:mm a")
            val now = System.currentTimeMillis() / 1000
            val pr = withContext(Dispatchers.Default) {
                guides.flatMap { (c, list) -> list.filter { it.stop > now && hit(it.title) }.map { c to it } }.sortedBy { it.second.start }.take(150)
                    .map { (c, p) -> Item(p.title, c.logo, c, null, false, (if (p.now(now)) "● Now  ·  " else tf.format(java.util.Date(p.start * 1000)) + "  ·  ") + c.name) }
            }
            live.set(l); progs.set(pr); movies.set(m); series.set(s)
            val loading = if (allMovies == null) "   ·   movies & series still loading…" else ""
            info.text = "${l.size} channels   ·   ${pr.size} programs   ·   ${m.size} movies   ·   ${s.size} series$loading"
            if (onward && box.hasFocus() && toResults()) onward = false
        }
    }

    private class Item(val name: String, val image: String, val channel: Channel?, val vod: VodItem?, val series: Boolean, val sub: String = "") {
        fun same(o: Item?) = o != null && name == o.name && channel?.id == o.channel?.id && vod?.id == o.vod?.id && series == o.series && sub == o.sub
    }

    private fun open(it: Item) {
        it.channel?.let { c ->
            startActivity(Intent(this, LiveActivity::class.java).putExtra("channel", c.id).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)); return
        }
        val v = it.vod ?: return
        startActivity(Intent(this, VodDetailActivity::class.java).putExtra("series", it.series).putExtra("id", v.id)
            .putExtra("name", v.name).putExtra("poster", v.poster).putExtra("ext", v.ext))
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        // ▼ from the search box goes to the first results row
        if (e.action == KeyEvent.ACTION_DOWN && e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && box.hasFocus()) {
            if (toResults()) { hideKeyboard(); return true }
        }
        return super.dispatchKeyEvent(e)
    }

    /** one horizontal row of results */
    private inner class Row(val kind: Int) {
        var items: List<Item> = emptyList()
        var order = 0
        lateinit var rv: RemoteList
        lateinit var title: TextView
        lateinit var name: String
        private val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = items.size
            override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder {
                val v = if (kind == 0 || kind == 3) LayoutInflater.from(p.context).inflate(R.layout.item_channel, p, false).apply {
                    layoutParams = RecyclerView.LayoutParams((330 * d).toInt(), (64 * d).toInt()).apply { marginEnd = (10 * d).toInt() }
                } else LayoutInflater.from(p.context).inflate(R.layout.item_poster, p, false).apply {
                    layoutParams = RecyclerView.LayoutParams((170 * d).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
                    findViewById<View>(R.id.poster).parent.let { (it as View).layoutParams.height = (240 * d).toInt() }
                }
                val h = object : RecyclerView.ViewHolder(v) {}
                v.setOnClickListener { items.getOrNull(h.bindingAdapterPosition)?.let { open(it) } }
                v.setOnFocusChangeListener { _, f -> v.findViewById<TextView>(R.id.name)?.isSelected = f }
                return h
            }
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
                val it = items[i]; val v = h.itemView
                v.findViewById<TextView>(R.id.name).text = it.name
                if (kind == 0 || kind == 3) {
                    v.findViewById<TextView>(R.id.num).text = if (kind == 3) "" else it.channel?.num?.toString() ?: ""
                    v.findViewById<TextView>(R.id.now).text = if (kind == 3) it.sub else Api.group(it.channel?.group)?.name ?: ""
                    // the channel's logo, or its name tile (no logo, or one that is not its own), as everywhere else
                    it.channel?.let { ch -> LogoBadge.into(v.findViewById(R.id.logo), ch) } ?: LogoBadge.into(v.findViewById(R.id.logo), it.image, it.name)
                } else {
                    val img = v.findViewById<ImageView>(R.id.poster)
                    if (it.image.isEmpty()) img.setImageResource(R.drawable.banner) else img.load(it.image) { size(240, 360); error(R.drawable.banner) }
                    v.findViewById<TextView>(R.id.rating).let { r ->
                        r.text = it.vod?.rating?.toDoubleOrNull()?.let { x -> "★ " + "%.1f".format(x) } ?: ""
                        r.visibility = if (r.text.isEmpty()) View.GONE else View.VISIBLE
                    }
                }
            }
        }

        fun attach(col: LinearLayout, t: String) {
            name = t; order = col.childCount
            title = TextView(this@SearchActivity).apply {
                textSize = 18f; setTypeface(typeface, Typeface.BOLD); setTextColor(getColor(R.color.accent))
                setPadding((6 * d).toInt(), (20 * d).toInt(), 0, (8 * d).toInt()); visibility = View.GONE
            }
            rv = RemoteList(this@SearchActivity).apply {
                across = true
                adapter = this@Row.adapter; visibility = View.GONE; clipToPadding = false; setPadding(0, 0, (200 * d).toInt(), 0)
            }
            col.addView(title); col.addView(rv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun set(l: List<Item>) {
            // the same words are searched again when the movies, the series or the guides have come in behind the screen:
            // what is lit stays lit (owner, 25 Dec 2026: the row went back to its start and nothing was lit)
            if (l.size != items.size || l.indices.any { !l[it].same(items[it]) }) {
                val lit = items.getOrNull(rv.lit).takeIf { rv.hasFocus() }
                val to = l.indexOfFirst { it.same(lit) }.coerceAtLeast(0)
                rv.keep({ to }) { items = l; adapter.notifyDataSetChanged() }
                if (!rv.hasFocus()) rv.scrollToPosition(0)
            }
            title.text = "$name   ${l.size}"
            title.visibility = if (l.isEmpty()) View.GONE else View.VISIBLE
            rv.visibility = title.visibility
        }
    }
}
