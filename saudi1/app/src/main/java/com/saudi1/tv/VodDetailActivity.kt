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
 *  (Play S4 E5 / Resume, Trailer, Favorites, History, Download, external player) and, for a series, every episode of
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
    private var playBtn: TextView? = null
    private var histBtn: TextView? = null
    private val epAdapter = EpAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        series = intent.getBooleanExtra("series", false)
        id = intent.getIntExtra("id", 0); name = intent.getStringExtra("name") ?: ""; poster = intent.getStringExtra("poster") ?: ""
        val dm = resources.displayMetrics
        val bg = getColor(R.color.bg); val clear = bg and 0x00FFFFFF
        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        val aw = (dm.widthPixels * 0.74f).toInt(); val ah = (dm.heightPixels * 0.80f).toInt()
        artView = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        root.addView(artView, FrameLayout.LayoutParams(aw, ah, Gravity.TOP or Gravity.END))
        root.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(bg, clear or 0xB0000000.toInt(), clear, clear)) },
            FrameLayout.LayoutParams(aw, ah, Gravity.TOP or Gravity.END))
        root.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(clear, clear, clear or 0xA0000000.toInt(), bg)) },
            FrameLayout.LayoutParams(aw, ah, Gravity.TOP or Gravity.END))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(44), dp(30), 0, dp(18)) }
        val textW = (dm.widthPixels * 0.56f).toInt()
        titleV = TextView(this).apply {
            text = Vod.shown(name); textSize = 28f; setTypeface(typeface, Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt()); maxLines = 2
            ellipsize = TextUtils.TruncateAt.END; setShadowLayer(8f, 0f, 0f, 0xAA000000.toInt())
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }
        col.addView(titleV, LinearLayout.LayoutParams(textW + dp(120), ViewGroup.LayoutParams.WRAP_CONTENT))
        val meta = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, 0) }
        ratingV = TextView(this).apply { textSize = 12f; setTextColor(0xFFFFFFFF.toInt()); setBackgroundResource(R.drawable.tm_badge); setPadding(dp(5), 0, dp(5), 0); visibility = View.GONE }
        meta.addView(ratingV, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10) })
        lineV = TextView(this).apply { textSize = 14f; setTextColor(0xE6FFFFFF.toInt()); isSingleLine = true }
        meta.addView(lineV)
        col.addView(meta)
        castV = TextView(this).apply { textSize = 13f; setTextColor(0xE6FFFFFF.toInt()); isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(8), 0, 0) }
        col.addView(castV, LinearLayout.LayoutParams(textW, ViewGroup.LayoutParams.WRAP_CONTENT))
        plotV = TextView(this).apply {
            textSize = 14f; setTextColor(0xD9FFFFFF.toInt()); maxLines = 3; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(8), 0, 0)
            setLineSpacing(0f, 1.12f); textDirection = View.TEXT_DIRECTION_FIRST_STRONG; textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        }
        col.addView(plotV, LinearLayout.LayoutParams(textW, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), dp(44), dp(4)) }
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(buttons) })
        if (series) {
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(14), dp(44), dp(6)) }
            seasonV = TextView(this).apply { textSize = 16f; setTypeface(typeface, Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt()) }
            countV = TextView(this).apply { textSize = 14f; setTextColor(0xFFB4BCCB.toInt()) }
            head.addView(seasonV, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); head.addView(countV)
            col.addView(head)
            val cardW = dp(236); val cardH = cardW * 9 / 16 + dp(34)
            epGrid = androidx.leanback.widget.HorizontalGridView(this).apply {
                setNumRows(1); setItemSpacing(dp(14)); clipToPadding = false; clipChildren = false; setPadding(dp(8), dp(10), dp(44), dp(10))
                windowAlignment = androidx.leanback.widget.BaseGridView.WINDOW_ALIGN_NO_EDGE
                windowAlignmentOffsetPercent = 0f; windowAlignmentOffset = 0; itemAlignmentOffsetPercent = 0f
                adapter = epAdapter; itemAnimator = null
            }
            col.addView(epGrid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cardH + dp(26)))
        } else col.addView(View(this), LinearLayout.LayoutParams(1, (dm.heightPixels * 0.18f).toInt()))
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)

        // what the list already knew shows at once
        VodInfo.peek(series, id)?.let { fill(it) } ?: run { if (poster.isNotEmpty()) artView.load(poster) { size(1280, 720) } }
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
        if (a.isNotEmpty() && a != art) { art = a; artView.load(a) { crossfade(250); size(1280, 720) } }
        if (series) seriesUi(j) else movieButtons(j.optJSONObject("movie_data"))
    }

    // ---- buttons ----
    private fun button(t: String, go: () -> Unit) = TextView(this).apply {
        text = t; textSize = 14f; gravity = Gravity.CENTER; isFocusable = true; isClickable = true; isSingleLine = true
        setTypeface(typeface, Typeface.BOLD); setBackgroundResource(R.drawable.tm_btn); setTextColor(getColorStateList(R.color.tm_text))
        setPadding(dp(18), dp(9), dp(18), dp(9))
        setOnClickListener { go() }
        // ▼ from any button goes to the episode to go on with
        setOnKeyListener { _, k, e ->
            if (e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_DOWN && epGrid != null && eps.isNotEmpty()) { focusEpisode(targetIdx()); true } else false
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
        histBtn = button("🗑  Remove from History") {
            if (series) Resume.list().filter { it.optInt("s") == id || eps.any { (_, e) -> "e${e.id}" == it.optString("k") } }.forEach { Resume.remove(it.optString("k")) }
            else Resume.remove("m$id")
            toastS("Removed from History"); refresh()
        }
        add(histBtn!!)
        add(button("⧉  Open in external player") {
            val u = url() ?: return@button
            try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse(u), "video/*")) } catch (e: Exception) { toastS("No other player on this TV") }
        })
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
        add(dl)
        refresh()
        playBtn?.requestFocus()
    }

    private fun seriesUi(j: JSONObject) {
        seasons = Vod.episodes(j)
        eps = seasons.flatMap { (s, l) -> l.map { s to it } }
        buttons.removeAllViews()
        if (eps.isEmpty()) { seasonV.text = "No episodes"; commonButtons { null }; return }
        playBtn = button("") { val t = targetIdx(); playEp(t, resume = true) }
        add(playBtn!!)
        commonButtons { eps.getOrNull(targetIdx())?.let { (_, e) -> Vod.episodeUrl(e.id, e.ext) } }
        add(button("⬇  Download season") {
            val s = eps.getOrNull(targetIdx())?.first ?: return@button
            askNotify()
            seasons[s]?.forEach { e -> Downloads.add(this, "e${e.id}", "$name · S$s E${e.num}", poster, Vod.episodeUrl(e.id, e.ext)) }
            toastS("Season $s: downloading ${seasons[s]?.size ?: 0} episodes"); epAdapter.notifyDataSetChanged()
        })
        epAdapter.notifyDataSetChanged()
        refresh()
        val t = targetIdx()
        epGrid?.selectedPosition = t; label(t)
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

    private fun label(i: Int) {
        val (s, e) = eps.getOrNull(i) ?: return
        seasonV.text = "Season $s"
        val l = seasons[s] ?: emptyList()
        countV.text = "${l.indexOf(e) + 1} / ${l.size}"
    }

    private fun focusEpisode(i: Int) {
        val g = epGrid ?: return
        g.selectedPosition = i
        g.post { g.findViewHolderForAdapterPosition(i)?.itemView?.requestFocus() ?: g.requestFocus() }
    }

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

    // ---- the episodes: one row of pictures for every season ----
    inner class EpAdapter : RecyclerView.Adapter<EpAdapter.H>() {
        inner class H(v: View, val img: ImageView, val bar: ProgressBar, val title: TextView, val mark: TextView) : RecyclerView.ViewHolder(v)
        override fun getItemCount() = eps.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int): H {
            val w = dp(236); val ih = w * 9 / 16
            val card = LinearLayout(this@VodDetailActivity).apply {
                // no RecyclerView.LayoutParams here: the TV row needs its own kind (the app closed, 1 Dec 2026); the
                // card's width comes from the picture inside
                orientation = LinearLayout.VERTICAL; isFocusable = true; isClickable = true; setBackgroundResource(R.drawable.tm_card)
                val pad = dp(3); setPadding(pad, pad, pad, 0)
            }
            val box = FrameLayout(this@VodDetailActivity)
            val img = ImageView(this@VodDetailActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF1B2130.toInt()) }
            box.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val mark = TextView(this@VodDetailActivity).apply { textSize = 11f; setTypeface(typeface, Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt()); setBackgroundResource(R.drawable.tm_badge); setPadding(dp(5), 0, dp(5), 0) }
            box.addView(mark, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            val bar = ProgressBar(this@VodDetailActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(0xFFFFC83D.toInt())
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x55FFFFFF)
            }
            box.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4), Gravity.BOTTOM).apply { setMargins(dp(8), 0, dp(8), dp(6)) })
            card.addView(box, LinearLayout.LayoutParams(w, ih))
            val title = TextView(this@VodDetailActivity).apply {
                textSize = 13f; setTypeface(typeface, Typeface.BOLD); setTextColor(getColorStateList(R.color.tm_text)); isDuplicateParentStateEnabled = true
                isSingleLine = true; ellipsize = TextUtils.TruncateAt.MARQUEE; marqueeRepeatLimit = -1; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(10), 0)
            }
            card.addView(title, LinearLayout.LayoutParams(w, dp(34)))
            val h = H(card, img, bar, title, mark)
            card.setOnFocusChangeListener { v, f ->
                title.isSelected = f
                v.animate().scaleX(if (f) 1.06f else 1f).scaleY(if (f) 1.06f else 1f).translationZ(if (f) 12f else 0f).setDuration(130).start()
                if (f) label(h.bindingAdapterPosition)
            }
            card.setOnClickListener {
                val i = h.bindingAdapterPosition; val (s, e) = eps.getOrNull(i) ?: return@setOnClickListener
                val key = "e${e.id}"; val p = Resume.get(key)
                if (p <= 0 || Resume.done(key)) playEp(i, false)
                else androidx.appcompat.app.AlertDialog.Builder(this@VodDetailActivity).setTitle("S$s E${e.num}  ·  ${e.title}")
                    .setItems(arrayOf("▶  Resume from " + hms(p), "⟲  From the beginning")) { _, w -> playEp(i, w == 0) }.show()
            }
            // hold OK: download this episode (or delete the download)
            card.setOnLongClickListener {
                val i = h.bindingAdapterPosition; val (s, e) = eps.getOrNull(i) ?: return@setOnLongClickListener true
                val key = "e${e.id}"
                if (Downloads.get(key) == null) { askNotify(); Downloads.add(this@VodDetailActivity, key, "$name · S$s E${e.num}", poster, Vod.episodeUrl(e.id, e.ext)); toastS("⬇ Downloading E${e.num}") }
                else { Downloads.remove(this@VodDetailActivity, key); toastS("Download deleted") }
                notifyItemChanged(i); true
            }
            // ▲ back to the buttons (Play first)
            card.setOnKeyListener { _, k, e -> if (e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_UP) { playBtn?.requestFocus(); true } else false }
            return h
        }
        override fun onBindViewHolder(h: H, i: Int) {
            val (_, e) = eps[i]
            val key = "e${e.id}"
            h.title.text = "E${e.num}. " + e.title.ifBlank { name }
            val pic = e.image.takeIf { it.startsWith("http") } ?: art.ifEmpty { poster }
            if (pic.isNotEmpty()) h.img.load(pic) { size(480, 270); crossfade(150) } else h.img.setImageDrawable(null)
            val pos = Resume.get(key); val done = Resume.done(key)
            val dur = Resume.dur(key).takeIf { it > 0 } ?: parseDur(e.duration)
            h.bar.visibility = if (pos > 0 && dur > 0 && !done) View.VISIBLE else View.GONE
            h.bar.progress = if (dur > 0) (pos * 1000 / dur).toInt().coerceIn(0, 1000) else 0
            val dl = Downloads.get(key)
            h.mark.text = when { done -> "✓"; dl != null -> if (dl.done) "⬇✓" else "⬇…"; else -> "" }
            h.mark.visibility = if (h.mark.text.isEmpty()) View.GONE else View.VISIBLE
            h.itemView.alpha = if (done) 0.75f else 1f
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

    override fun onResume() {
        super.onResume()
        // back from the player: the marks, the bars and "Resume S4 E6" follow what was just watched
        if (eps.isNotEmpty()) {
            epAdapter.notifyDataSetChanged()
            val had = epGrid?.hasFocus() == true
            refresh()
            val t = targetIdx(); label(t)
            if (had) focusEpisode(t) else epGrid?.selectedPosition = t
        } else if (!series && info != null) refresh()
    }
}
