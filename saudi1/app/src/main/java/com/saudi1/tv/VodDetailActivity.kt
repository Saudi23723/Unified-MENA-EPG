package com.saudi1.tv

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.launch
import org.json.JSONObject

/** A movie or a series in TiviMate's style (preview, owner 1 Dec 2026): the picture large on the right fading into
 *  the screen, the title, rating, year, seasons, genres, cast and plot on the left, one row of buttons
 *  (Play S4 E5 / Resume, Trailer, Favorites, History, Download) and, for a series, every episode of
 *  every season in one row of pictures; the season's name and "5 / 15" follow the focused episode. */
@SuppressLint("SetTextI18n", "NotifyDataSetChanged")
class VodDetailActivity : BaseActivity() {
    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Int) = (v * d).toInt()
    private var seasons: Map<String, List<Episode>> = emptyMap()
    private var eps: List<Pair<String, Episode>> = emptyList()
    private var series = false
    private var id = 0
    private var name = ""
    private var poster = ""
    private var art = ""
    private var info: JSONObject? = null

    private lateinit var artView: ImageView
    private lateinit var titleV: TextView
    private lateinit var ratingV: TextView
    private lateinit var lineV: TextView
    private lateinit var castV: TextView
    private lateinit var plotV: TextView
    private lateinit var buttons: LinearLayout
    private lateinit var seasonV: TextView
    private lateinit var countV: TextView
    private var epGrid: androidx.leanback.widget.HorizontalGridView? = null
    private var rowsV: RecyclerView? = null
    /** the TV's grids keep the selected card in place and pull the row back to it on every new layout (a picture
     *  coming in, a line of text changing): with a finger the episodes went back to the first one (owner, 2 Dec 2026:
     *  "it doesn't move to the end of the episodes, keeps going to the 1st one"). A touch screen gets plain lists. */
    private fun select(rv: RecyclerView, p: Int) {
        if (rv is androidx.leanback.widget.BaseGridView) { if (rv.selectedPosition != p) rv.selectedPosition = p }
        else (rv.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)?.scrollToPositionWithOffset(p, 0)
    }
    private val rowAdapter = RowAdapter()
    /** how long each started episode is (read once, not for every card drawn) */
    private var durs: Map<String, Long> = emptyMap()
    private fun readDurs() { durs = Resume.list().associate { it.optString("k") to it.optLong("dur") } }
    private var seasonKeys: List<String> = emptyList()
    private var seasonStart: List<Int> = emptyList()
    private var playBtn: TextView? = null
    private var histBtn: TextView? = null
    private var created = 0L; private var t0 = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        created = android.os.SystemClock.uptimeMillis(); t0 = intent.getLongExtra("t0", created)
        series = intent.getBooleanExtra("series", false)
        id = intent.getIntExtra("id", 0); name = intent.getStringExtra("name") ?: ""; poster = intent.getStringExtra("poster") ?: ""
        val dm = resources.displayMetrics
        val bg = getColor(R.color.bg); val clear = bg and 0x00FFFFFF
        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        val aw = (dm.widthPixels * 0.74f).toInt(); val ah = (dm.heightPixels * 0.80f).toInt()
        artView = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        root.addView(artView, FrameLayout.LayoutParams(aw, ah, Gravity.TOP or Gravity.END))
        // the soft edges are painted into the picture (EdgeFade): no see-through layers drawn over it every frame

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false; setPadding(dp(44), dp(30), 0, dp(18)) }
        val textW = (dm.widthPixels * 0.56f).toInt()
        titleV = TextView(this).apply {
            text = Vod.shown(name); textSize = 27f; setTypeface(typeface, Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt()); maxLines = 2
            ellipsize = TextUtils.TruncateAt.END; setShadowLayer(8f, 0f, 0f, 0xAA000000.toInt())
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }
        col.addView(titleV, LinearLayout.LayoutParams(textW + dp(120), ViewGroup.LayoutParams.WRAP_CONTENT))
        val meta = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, 0) }
        ratingV = TextView(this).apply { textSize = 13f; setTextColor(0xFFFFFFFF.toInt()); setBackgroundResource(R.drawable.tm_badge); setPadding(dp(5), 0, dp(5), 0); visibility = View.GONE }
        meta.addView(ratingV, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10) })
        lineV = TextView(this).apply { textSize = 15f; setTextColor(0xE6FFFFFF.toInt()); isSingleLine = true }
        meta.addView(lineV)
        col.addView(meta)
        castV = TextView(this).apply { textSize = 14f; setTextColor(0xE6FFFFFF.toInt()); isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(8), 0, 0) }
        col.addView(castV, LinearLayout.LayoutParams(textW, ViewGroup.LayoutParams.WRAP_CONTENT))
        plotV = TextView(this).apply {
            // the whole story here (owner, 9 Dec 2026): bigger, brighter, on a darkened picture; a series keeps room for its seasons
            // a series: 3 lines (owner, 16 Dec 2026: a long Arabic story pushed the episodes off the screen)
            textSize = 17f; setTextColor(0xFFF2F4F8.toInt()); maxLines = if (series) 3 else 12; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(10), 0, 0)
            setShadowLayer(6f, 0f, 1f, 0xE6000000.toInt())
            setLineSpacing(0f, 1.25f); textDirection = View.TEXT_DIRECTION_FIRST_STRONG; textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        }
        col.addView(plotV, LinearLayout.LayoutParams(textW, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (!series) col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f)) else col.addView(View(this), LinearLayout.LayoutParams(1, dp(16)))
        buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), dp(44), dp(4)) }
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(buttons) })
        if (series) {
            // every season its own row, one under the other (owner, 1 Dec 2026)
            seasonV = TextView(this); countV = TextView(this)
            rowsV = if (isTouch) RecyclerView(this).apply {
                clipToPadding = true; clipChildren = true; setPadding(0, 0, 0, dp(12))
                layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@VodDetailActivity)
                adapter = rowAdapter; itemAnimator = null; overScrollMode = View.OVER_SCROLL_NEVER
            } else androidx.leanback.widget.VerticalGridView(this).apply {
                // rows are drawn only inside this area (rows sliding past were drawn over the text above it)
                clipToPadding = true; clipChildren = true; setPadding(0, 0, 0, dp(12))
                windowAlignment = androidx.leanback.widget.BaseGridView.WINDOW_ALIGN_NO_EDGE
                windowAlignmentOffsetPercent = 0f; windowAlignmentOffset = 0; itemAlignmentOffsetPercent = 0f
                adapter = rowAdapter; itemAnimator = null; overScrollMode = View.OVER_SCROLL_NEVER
            }
            // a phone (owner, 2 Dec 2026: "the mobile version does not move around"): the page is too low for the
            // title, the buttons and the seasons together, so on a touch screen the whole page scrolls with the finger
            // and the seasons get a screen's height of their own under it
            col.addView(rowsV, if (isTouch) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (dm.heightPixels * 0.92f).toInt())
                               else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        } else col.addView(View(this), LinearLayout.LayoutParams(1, (dm.heightPixels * 0.18f).toInt()))
        if (isTouch) {
            val page = androidx.core.widget.NestedScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false }
            page.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            root.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        } else
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        window.setBackgroundDrawable(null)
        // how long from OK on the poster to the page on the screen (in the speed report)
        root.viewTreeObserver.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
            var done = false
            override fun onDraw() { if (!done) { done = true; val ms = android.os.SystemClock.uptimeMillis() - t0; root.post { perf?.note("open ${ms}ms"); root.viewTreeObserver.removeOnDrawListener(this) } } }
        })

        // what the list already knew shows at once
        // what the list already knew shows at once (owner, 2 Dec 2026: half a second of the bare poster before the
        // page): the picture, line, cast and plot the Series screen showed above its posters, from memory; the
        // buttons and episodes follow when the details come
        VodInfo.peek(series, id)?.let { fill(it) } ?: run {
            val h = VodInfo.heroPeek(series, id) ?: VodInfo.heroDisk(series, id)
            if (h != null) {
                lineV.text = h.line; castV.text = h.cast; plotV.text = h.plot
                ratingV.text = h.rating; ratingV.visibility = if (h.rating.isEmpty()) View.GONE else View.VISIBLE
                if (h.art.isNotEmpty()) { art = h.art; artView.load(h.art) { size(960, 540); transformations(EdgeFade(getColor(R.color.bg), 0.85f, 0.55f, 0xA0)) } }
            } else if (poster.isNotEmpty()) artView.load(poster) { size(960, 540); transformations(EdgeFade(getColor(R.color.bg), 0.85f, 0.55f, 0xA0)) }
        }
        lifecycleScope.launch {
            val j = VodInfo.get(series, id)
            if (j == null) {
                if (info == null) { plotV.text = "Could not load the details. Press OK to try playing anyway."; if (!series) movieButtons(null) }
                return@launch
            }
            if (info == null) fill(j)
        }
    }

    private fun fill(j: JSONObject) {
        info = j
        val i = VodInfo.info(j)
        val r = VodInfo.rating(i.optString("rating"))
        ratingV.text = r; ratingV.visibility = if (r.isEmpty()) View.GONE else View.VISIBLE
        lineV.text = VodInfo.line(j, series, "")
        castV.text = VodInfo.cast(j); plotV.text = VodInfo.plot(j)
        val a = VodInfo.backdrop(j, poster)
        // the very picture the Series screen already shows above its posters (same size, same fade): it comes from
        // memory and is on the page in the first frame, with no blend of two big pictures while the screen opens
        if (a.isNotEmpty() && a != art) { art = a; artView.load(a) { size(960, 540); transformations(EdgeFade(getColor(R.color.bg), 0.85f, 0.55f, 0xA0)) } }
        // the series' episodes are read off the screen's thread (owner, 1 Dec 2026: a short hang on opening a series):
        // the page shows at once, the rows come right after
        if (series) {
            val durNow = { Resume.list().associate { it.optString("k") to it.optLong("dur") } }
            val ready = VodInfo.episodesPeek(id)
            if (ready != null) seriesUi(ready, durNow())
            else lifecycleScope.launch {
                val se = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { VodInfo.episodes(id, j) }
                if (!isFinishing) seriesUi(se, durNow())
            }
            rowsV?.post { perf?.note("rows " + (android.os.SystemClock.uptimeMillis() - t0) + "ms") }
        } else movieButtons(j.optJSONObject("movie_data"))
    }

    // ---- buttons ----
    private fun button(t: String, go: () -> Unit) = TextView(this).apply {
        text = t; textSize = 15.5f; gravity = Gravity.CENTER; isFocusable = true; isClickable = true; isSingleLine = true
        setTypeface(typeface, Typeface.BOLD); setBackgroundResource(R.drawable.tm_btn); setTextColor(getColorStateList(R.color.tm_text))
        setPadding(dp(20), dp(9), dp(20), dp(9))
        setOnClickListener { go() }
        // ▼ from any button goes to the episode to go on with
        setOnKeyListener { _, k, e ->
            if (e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_DOWN && rowsV != null && eps.isNotEmpty()) { focusEpisode(targetIdx()); true } else false
        }
    }
    private fun add(b: TextView) { buttons.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(12) }) }

    private fun commonButtons(url: () -> String?) {
        val tr = VodInfo.trailer(info)
        if (tr.isNotEmpty()) add(button("▶  Trailer") {
            try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(tr))) } catch (e: Exception) { toastS("No app to play the trailer") }
        })
        lateinit var fav: TextView
        fun favLabel() = if (VodFav.has(series, id)) "★  Remove from Favorites" else "☆  Add to Favorites"
        fav = button(favLabel()) {
            val on = VodFav.toggle(series, id, name, poster, intent.getStringExtra("ext") ?: "", VodInfo.info(info).optString("rating"))
            fav.text = favLabel(); toastS(if (on) "★ Added to Favorites" else "Removed from Favorites")
        }
        add(fav)
        histBtn = button("Remove from History") {
            if (series) Resume.list().filter { it.optInt("s") == id || eps.any { (_, e) -> "e${e.id}" == it.optString("k") } }.forEach { Resume.remove(it.optString("k")) }
            else Resume.remove("m$id")
            toastS("Removed from History"); refresh()
        }
        add(histBtn!!)
    }

    private fun movieButtons(data: JSONObject?) {
        buttons.removeAllViews()
        val ext = data?.optString("container_extension")?.ifEmpty { null } ?: intent.getStringExtra("ext") ?: "mp4"
        val url = Vod.movieUrl(id, ext); val key = "m$id"
        playBtn = button("") { val p = Resume.get(key); watch(url, name, key, if (p > 0) p else 0) }
        add(playBtn!!)
        add(button("⟲  From the start") { watch(url, name, key, 0) }.also { it.tag = "start" })
        commonButtons { url }
        lateinit var dl: TextView
        fun dlText() = Downloads.get(key)?.let { if (it.done) "✓  Downloaded" else "⬇  Downloading…" } ?: "⬇  Download"
        dl = button(dlText()) {
            if (Downloads.get(key) == null) { askNotify(); Downloads.add(this, key, name, poster, url); toastS("Downloading — watch it later without internet") }
            else androidx.appcompat.app.AlertDialog.Builder(this).setTitle(name).setItems(arrayOf("🗑  Delete the download")) { _, _ -> Downloads.remove(this, key); dl.text = dlText() }.show()
            dl.text = dlText()
        }
        if (Downloads.enabled) add(dl)
        refresh()
        playBtn?.requestFocus()
    }

    private fun seriesUi(se: Map<String, List<Episode>>, dd: Map<String, Long>) {
        seasons = se; durs = dd
        eps = seasons.flatMap { (s, l) -> l.map { s to it } }
        seasonKeys = seasons.keys.toList()
        var acc = 0; seasonStart = seasonKeys.map { k -> acc.also { acc += seasons[k]?.size ?: 0 } }
        buttons.removeAllViews()
        if (eps.isEmpty()) { toastS("No episodes"); commonButtons { null }; return }
        playBtn = button("") { val t = targetIdx(); playEp(t, resume = true) }
        add(playBtn!!)
        // pick a season (owner, 1 Dec 2026): second button, the list of seasons; the pick goes straight down to its
        // first episode (Season 8 → S8 E1)
        if (seasonKeys.size > 1) add(button("Seasons  ▾") {
            val names = seasonKeys.mapIndexed { r, k -> "Season $k  ·  ${seasons[k]?.size ?: 0} episodes" }.toTypedArray()
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Seasons")
                .setSingleChoiceItems(names, rowOf(targetIdx())) { d, r -> d.dismiss(); focusEpisode(seasonStart.getOrNull(r) ?: 0) }.show()
        })
        commonButtons { eps.getOrNull(targetIdx())?.let { (_, e) -> Vod.episodeUrl(e.id, e.ext) } }
        if (Downloads.enabled) add(button("⬇  Download season") {
            val s = eps.getOrNull(targetIdx())?.first ?: return@button
            askNotify()
            seasons[s]?.forEach { e -> Downloads.add(this, "e${e.id}", "$name · S$s E${e.num}", poster, Vod.episodeUrl(e.id, e.ext)) }
            toastS("Season $s: downloading ${seasons[s]?.size ?: 0} episodes"); rowAdapter.notifyDataSetChanged()
        })
        rowAdapter.notifyDataSetChanged()
        refresh()
        val t = targetIdx()
        rowsV?.let { select(it, rowOf(t)) }
        playBtn?.requestFocus()
    }

    /** the episode to go on with: the one played last (or the one after it when finished), else one left in the
     *  middle, else the first */
    private fun targetIdx(): Int {
        if (eps.isEmpty()) return 0
        val lastKey = Resume.list().firstOrNull { it.optInt("s") == id }?.optString("k")
        val li = eps.indexOfFirst { "e${it.second.id}" == lastKey }
        if (li >= 0) return if (Resume.done(lastKey!!) && li + 1 < eps.size) li + 1 else li
        val mid = eps.indexOfFirst { val k = "e${it.second.id}"; Resume.get(k) > 0 && !Resume.done(k) }
        return if (mid >= 0) mid else 0
    }

    private fun label(i: Int) { }

    /** the season row an episode (index in the whole list) is in */
    private fun rowOf(i: Int): Int = seasonStart.indexOfLast { it <= i }.coerceAtLeast(0)

    private fun focusEpisode(i: Int) {
        val rv = rowsV ?: return
        val r = rowOf(i); val p = i - (seasonStart.getOrNull(r) ?: 0)
        select(rv, r)
        // ▼ lands on exactly the episode on the Play button (owner, 1 Dec 2026: it went to the last episode): the card
        // is focused only once it is on the screen, and it is checked
        fun go(n: Int) {
            val hg = (rv.findViewHolderForAdapterPosition(r) as? RowAdapter.H)?.grid
            if (hg == null) { if (n < 15) rv.postDelayed({ go(n + 1) }, 40); return }
            select(hg, p)
            val v = hg.findViewHolderForAdapterPosition(p)?.itemView
            if (v != null && v.isAttachedToWindow) { v.requestFocus(); if (v.isFocused || n >= 15) return }
            if (n < 15) hg.postDelayed({ go(n + 1) }, 40)
        }
        rv.post { go(0) }
    }

    /** one row per season: "Season 2" and "5 / 15" above its episodes */
    inner class RowAdapter : RecyclerView.Adapter<RowAdapter.H>() {
        inner class H(v: View, val title: TextView, val count: TextView, val grid: RecyclerView) : RecyclerView.ViewHolder(v)
        override fun getItemCount() = seasonKeys.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int): H {
            val box = LinearLayout(this@VodDetailActivity).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
            val head = LinearLayout(this@VodDetailActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), dp(44), dp(2)) }
            val title = TextView(this@VodDetailActivity).apply { textSize = 16.5f; setTypeface(typeface, Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt()) }
            val count = TextView(this@VodDetailActivity).apply { textSize = 15f; setTextColor(0xFFB4BCCB.toInt()) }
            head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); head.addView(count)
            box.addView(head, LinearLayout.LayoutParams(dm().widthPixels - dp(88), ViewGroup.LayoutParams.WRAP_CONTENT))
            val cardW = dp(262); val cardH = cardW * 9 / 16 + dp(3) + dp(36)
            val hg: RecyclerView = if (isTouch) RecyclerView(this@VodDetailActivity).apply {
                layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@VodDetailActivity, RecyclerView.HORIZONTAL, false)
                clipToPadding = false; clipChildren = false; setPadding(dp(10), dp(13), dp(44), dp(13)); itemAnimator = null
                overScrollMode = View.OVER_SCROLL_NEVER
                addItemDecoration(object : RecyclerView.ItemDecoration() {
                    override fun getItemOffsets(o: android.graphics.Rect, v: View, parent: RecyclerView, st: RecyclerView.State) { o.right = dp(16) }
                })
            } else androidx.leanback.widget.HorizontalGridView(this@VodDetailActivity).apply {
                setNumRows(1); setItemSpacing(dp(16)); clipToPadding = false; clipChildren = false; setPadding(dp(10), dp(13), dp(44), dp(13))
                windowAlignment = androidx.leanback.widget.BaseGridView.WINDOW_ALIGN_NO_EDGE
                windowAlignmentOffsetPercent = 0f; windowAlignmentOffset = 0; itemAlignmentOffsetPercent = 0f; itemAnimator = null
                // no stretch at the ends when dragged by finger (owner, 1 Dec 2026: the tablet smeared the episodes)
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            box.addView(hg, LinearLayout.LayoutParams(dm().widthPixels - dp(44), cardH + dp(34)))
            return H(box, title, count, hg)
        }
        override fun onBindViewHolder(h: H, r: Int) {
            val s = seasonKeys[r]; val n = seasons[s]?.size ?: 0
            val seen = seasons[s]?.count { Resume.done("e${it.id}") } ?: 0
            h.title.text = "Season $s" + if (seen > 0) "   ·   ✓ $seen / $n" else ""
            h.count.text = "$n episodes"
            h.grid.adapter = EpAdapter(seasonStart[r], n, r) { k -> h.count.text = "${k + 1} / $n" }
        }
    }
    private fun dm() = resources.displayMetrics

    /** the Play button and History follow what was watched (also when back from the player) */
    private fun refresh() {
        if (series) {
            val t = targetIdx(); val (s, e) = eps.getOrNull(t) ?: return
            val p = Resume.get("e${e.id}")
            playBtn?.text = (if (p > 0 && !Resume.done("e${e.id}")) "▶  Resume S$s E${e.num}" else "▶  Play S$s E${e.num}")
            histBtn?.visibility = if (Resume.list().any { it.optInt("s") == id }) View.VISIBLE else View.GONE
        } else {
            val p = Resume.get("m$id")
            playBtn?.text = if (p > 0) "▶  Resume " + hms(p) else "▶  Play"
            buttons.findViewWithTag<View>("start")?.visibility = if (p > 0) View.VISIBLE else View.GONE
            histBtn?.visibility = if (p > 0) View.VISIBLE else View.GONE
        }
    }

    private fun playEp(i: Int, resume: Boolean) {
        val (s, e) = eps.getOrNull(i) ?: return
        val key = "e${e.id}"
        val p = Resume.get(key)
        watch(Vod.episodeUrl(e.id, e.ext), "$name · S$s E${e.num}", key, if (resume && p > 0 && !Resume.done(key)) p else 0, nextAfter(s, e))
    }

    /** an episode marked watched / not watched by hand: its card, the season's "5 / 15" and the Play button follow */
    private fun markEp(i: Int, watched: Boolean) {
        val (_, e) = eps.getOrNull(i) ?: return
        Resume.mark("e${e.id}", watched)
        refreshEps(if (watched) "✓ E${e.num} watched" else "E${e.num} not watched", i)
    }
    /** the cards drawn again; the focus stays on the episode it was on */
    private fun refreshEps(msg: String, at: Int) { readDurs(); rowAdapter.notifyDataSetChanged(); refresh(); toastS(msg); if (!isTouch) focusEpisode(at) }

    // ---- the episodes: one row of pictures for every season ----
    inner class EpAdapter(private val start: Int, private val n: Int, private val row: Int, private val onFocus: (Int) -> Unit) : RecyclerView.Adapter<EpAdapter.H>() {
        inner class H(v: View, val img: ImageView, val bar: ProgressBar, val title: TextView, val mark: TextView, val state: TextView, val shade: View) : RecyclerView.ViewHolder(v)
        override fun getItemCount() = n
        override fun onCreateViewHolder(p: ViewGroup, t: Int): H {
            val w = dp(262); val ih = w * 9 / 16
            val card = LinearLayout(this@VodDetailActivity).apply {
                // no RecyclerView.LayoutParams here: the TV row needs its own kind (the app closed, 1 Dec 2026); the
                // card's width comes from the picture inside
                orientation = LinearLayout.VERTICAL; isFocusable = true; isClickable = true; setBackgroundResource(R.drawable.tm_card)
                val pad = dp(3); setPadding(pad, pad, pad, 0)
            }
            val box = FrameLayout(this@VodDetailActivity)
            val img = ImageView(this@VodDetailActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF182B55.toInt()) }
            box.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            // where the episode is, as streaming apps show it (owner, 1 Dec 2026): a soft shade at the bottom of the
            // picture with "32 min left" / "Watched", a thick line along the bottom edge (amber: under way, green: done)
            val shade = View(this@VodDetailActivity).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0x99000000.toInt(), 0xE6000000.toInt()))
            }
            box.addView(shade, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ih / 2, Gravity.BOTTOM))
            val state = TextView(this@VodDetailActivity).apply {
                textSize = 13f; setTypeface(typeface, Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt())
                background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(0xD9000000.toInt()) }; setPadding(dp(8), dp(3), dp(8), dp(3))
                compoundDrawablePadding = dp(4)
            }
            box.addView(state, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(8), 0, dp(8), dp(12)) })
            val mark = TextView(this@VodDetailActivity).apply {
                textSize = 11f; setTypeface(typeface, Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt()); setPadding(dp(7), dp(2), dp(7), dp(2))
            }
            box.addView(mark, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(dp(8), dp(8), dp(8), dp(8)) })
            val bar = ProgressBar(this@VodDetailActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000; progressDrawable = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.ep_progress)
            }
            box.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6), Gravity.BOTTOM))
            card.addView(box, LinearLayout.LayoutParams(w, ih))
            val title = TextView(this@VodDetailActivity).apply {
                textSize = 13.5f; setTypeface(typeface, Typeface.BOLD); setTextColor(getColorStateList(R.color.tm_text)); isDuplicateParentStateEnabled = true
                isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(10), 0)
            }
            card.addView(title, LinearLayout.LayoutParams(w, dp(36)))
            val h = H(card, img, bar, title, mark, state, shade)
            card.setOnFocusChangeListener { v, f ->
                // no enlarging (owner, 1 Dec 2026: the selected card looked cut by its row): the white frame is inside the card
                if (f && h.bindingAdapterPosition >= 0) onFocus(h.bindingAdapterPosition)
            }
            card.setOnClickListener {
                val i = start + h.bindingAdapterPosition; val (s, e) = eps.getOrNull(i) ?: return@setOnClickListener
                val key = "e${e.id}"; val p = Resume.get(key)
                if (p <= 0 || Resume.done(key)) playEp(i, false)
                else androidx.appcompat.app.AlertDialog.Builder(this@VodDetailActivity).setTitle("S$s E${e.num}  ·  ${e.title}")
                    .setItems(arrayOf("▶  Resume from " + hms(p), "⟲  From the beginning", "✓  Mark watched")) { _, w ->
                        if (w == 2) markEp(i, true) else playEp(i, w == 0) }.show()
            }
            // hold OK: the episode's choices (owner, 5 Dec 2026: "Mark watched"), and its download when downloads are on
            card.setOnLongClickListener {
                val i = start + h.bindingAdapterPosition; val (s, e) = eps.getOrNull(i) ?: return@setOnLongClickListener true
                val key = "e${e.id}"
                val done = Resume.done(key)
                val opts = ArrayList<Pair<String, () -> Unit>>()
                opts += (if (done) "○  Mark not watched" else "✓  Mark watched") to { markEp(i, !done) }
                if (!done && i > 0) opts += "✓  Mark watched up to here" to { for (k in 0..i) eps.getOrNull(k)?.let { (_, x) -> Resume.mark("e${x.id}", true) }; refreshEps("✓ Watched up to E${e.num}", i) }
                if (Downloads.enabled) opts += (if (Downloads.get(key) == null) "⬇  Download" else "✕  Delete the download") to {
                    if (Downloads.get(key) == null) { askNotify(); Downloads.add(this@VodDetailActivity, key, "$name · S$s E${e.num}", poster, Vod.episodeUrl(e.id, e.ext)); toastS("⬇ Downloading E${e.num}") }
                    else { Downloads.remove(this@VodDetailActivity, key); toastS("Download deleted") }
                    notifyItemChanged(i - start)
                }
                androidx.appcompat.app.AlertDialog.Builder(this@VodDetailActivity).setTitle("S$s E${e.num}  ·  ${e.title.ifBlank { name }}")
                    .setItems(opts.map { it.first }.toTypedArray()) { _, w -> opts[w].second() }.show()
                true
            }
            // ▲ back to the buttons (Play first)
            card.setOnKeyListener { _, k, e -> if (e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_UP && row == 0) { playBtn?.requestFocus(); true } else false }
            return h
        }
        override fun onBindViewHolder(h: H, i: Int) {
            val (_, e) = eps[start + i]
            if (!h.itemView.isFocused) { h.itemView.animate().cancel(); h.itemView.scaleX = 1f; h.itemView.scaleY = 1f }
            val key = "e${e.id}"
            h.title.text = "E${e.num}. " + e.title.ifBlank { name }
            val pic = e.image.takeIf { it.startsWith("http") } ?: art.ifEmpty { poster }
            if (pic.isNotEmpty()) h.img.load(pic) { size(480, 270) } else h.img.setImageDrawable(null)
            val pos = Resume.get(key); val done = Resume.done(key)
            val dur = durs[key]?.takeIf { it > 0 } ?: parseDur(e.duration)
            val started = pos > 0 && !done
            h.bar.visibility = if (done || (started && dur > 0)) View.VISIBLE else View.GONE
            h.bar.progress = if (done) 1000 else if (dur > 0) (pos * 1000 / dur).toInt().coerceIn(30, 1000) else 0
            h.bar.progressTintList = android.content.res.ColorStateList.valueOf(if (done) 0xFF22C55E.toInt() else 0xFFFFC83D.toInt())
            h.state.text = when {
                done -> "✓  Watched"
                started && dur > 0 -> { val left = ((dur - pos) / 60_000).coerceAtLeast(1); hms(pos) + " / " + hms(dur) + "  ·  " + (if (left >= 60) "${left / 60}h ${left % 60}m" else "$left min") + " left" }
                started -> "▶  " + hms(pos)
                else -> e.duration.takeIf { it.isNotBlank() }?.let { d -> parseDur(d).takeIf { it > 0 }?.let { "${it / 60_000} min" } } ?: ""
            }
            h.state.setTextColor(if (done) 0xFF4ADE80.toInt() else if (started) 0xFFFFC83D.toInt() else 0xFFFFFFFF.toInt())
            h.shade.visibility = if (h.state.text.isEmpty()) View.GONE else View.VISIBLE
            val dl = Downloads.get(key)
            h.mark.text = if (dl != null) (if (dl.done) "⬇ Saved" else "⬇ …") else ""
            h.mark.background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(0xCC0A1430.toInt()) }
            h.mark.visibility = if (h.mark.text.isEmpty()) View.GONE else View.VISIBLE
            h.img.alpha = if (done) 0.6f else 1f
        }
    }

    /** "00:42:10" / "42:10" / "45 min" -> milliseconds */
    private fun parseDur(t: String): Long {
        val p = t.trim().split(':').mapNotNull { it.trim().toLongOrNull() }
        return when {
            p.size == 3 -> (p[0] * 3600 + p[1] * 60 + p[2]) * 1000
            p.size == 2 -> (p[0] * 60 + p[1]) * 1000
            else -> (Regex("(\\d+)\\s*min").find(t)?.groupValues?.get(1)?.toLongOrNull() ?: 0) * 60_000
        }
    }

    private fun toastS(t: String) = android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()

    private fun askNotify() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 3)
    }

    private fun watch(url0: String, title: String, key: String, from: Long, next: List<Triple<String, String, String>> = emptyList()) {
        // a downloaded copy plays from the device (no internet needed)
        val url = Downloads.localFile(key)?.let { android.net.Uri.fromFile(it).toString() } ?: url0
        startActivity(Intent(this, PlayerActivity::class.java).putExtra("url", url).putExtra("title", title)
            .putExtra("key", key).putExtra("poster", poster).putExtra("from", from).putExtra("sid", if (key.startsWith("e")) id else 0)
            .putExtra("nextUrls", ArrayList(next.map { it.first })).putExtra("nextTitles", ArrayList(next.map { it.second }))
            .putExtra("nextKeys", ArrayList(next.map { it.third })))
    }

    /** the episodes after this one (rest of the season, then the next seasons): the player goes on by itself */
    private fun nextAfter(season: String, ep: Episode): List<Triple<String, String, String>> {
        val out = ArrayList<Triple<String, String, String>>()
        var on = false
        for ((s, list) in seasons) for (e in list) {
            if (on) out.add(Triple(Vod.episodeUrl(e.id, e.ext), "$name · S$s E${e.num}", "e${e.id}"))
            if (s == season && e.id == ep.id) on = true
            if (out.size >= 40) return out
        }
        return out
    }

    private fun hms(ms: Long): String { val t = ms / 1000; return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60) }

    private var perf: Perf? = null
    override fun onPause() { perf?.stop(this); perf = null; super.onPause() }
    override fun onResume() {
        super.onResume()
        perf = Perf.start(this, if (series) "Series details" else "Movie details")
        // back from the player: the marks, the bars and "Resume S4 E6" follow what was just watched
        if (eps.isNotEmpty()) {
            val had = rowsV?.hasFocus() == true
            readDurs()
            rowAdapter.notifyDataSetChanged()
            refresh()
            val t = targetIdx()
            if (had) focusEpisode(t) else rowsV?.let { select(it, rowOf(t)) }
        } else if (!series && info != null) refresh()
    }
}
