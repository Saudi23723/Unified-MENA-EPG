package com.saudi1.tv

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A movie (plot, Play / Resume) or a series (seasons, episodes). */
@SuppressLint("SetTextI18n")
class VodDetailActivity : BaseActivity() {
    private val d by lazy { resources.displayMetrics.density }
    private lateinit var right: LinearLayout
    private lateinit var episodesBox: LinearLayout
    private lateinit var seasonsBox: LinearLayout
    private var seasons: Map<String, List<Episode>> = emptyMap()
    private var series = false
    private var id = 0
    private var name = ""
    private var poster = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        series = intent.getBooleanExtra("series", false)
        id = intent.getIntExtra("id", 0); name = intent.getStringExtra("name") ?: ""; poster = intent.getStringExtra("poster") ?: ""
        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding((40 * d).toInt(), (34 * d).toInt(), (40 * d).toInt(), 0) }
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        if (poster.isNotEmpty()) img.load(poster) { size(480, 720) }
        root.addView(img, LinearLayout.LayoutParams((240 * d).toInt(), (360 * d).toInt()))
        val scroll = ScrollView(this)
        right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((34 * d).toInt(), 0, 0, (60 * d).toInt()) }
        scroll.addView(right)
        root.addView(scroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        setContentView(root)
        right.addView(TextView(this).apply { text = name; textSize = 30f; setTypeface(typeface, Typeface.BOLD) })
        lifecycleScope.launch {
            val info = withContext(Dispatchers.IO) { try { if (series) Vod.seriesInfo(id) else Vod.movieInfo(id) } catch (e: Exception) { null } }
            if (info == null) { line("Could not load the details. Press OK to try playing anyway.", 16f, R.color.text2); if (!series) buttons(null); return@launch }
            val i = info.optJSONObject("info") ?: JSONObject()
            val meta = listOf(i.optString("releasedate").ifEmpty { i.optString("releaseDate") }.take(4), i.optString("genre"),
                i.optString("duration"), i.optString("rating").takeIf { it.isNotEmpty() && it != "0" }?.let { "★ $it" } ?: "")
                .filter { it.isNotBlank() }.joinToString("   ·   ")
            if (meta.isNotEmpty()) line(meta, 16f, R.color.text2)
            val plot = i.optString("plot").ifEmpty { i.optString("description") }
            if (plot.isNotEmpty()) line(plot, 16f, R.color.text, 5)
            val cast = i.optString("cast").ifEmpty { i.optString("actors") }
            if (cast.isNotEmpty()) line("Cast: $cast", 14f, R.color.text2, 2)
            if (!series) buttons(info.optJSONObject("movie_data")) else seriesUi(info)
            if (series) {  // ★ for the series (movies have it next to Play)
                val ext = intent.getStringExtra("ext") ?: ""
                right.addView(favButton(i.optString("rating")), 2.coerceAtMost(right.childCount))
            }
        }
    }

    private fun line(t: String, size: Float, color: Int, max: Int = 1) {
        right.addView(TextView(this).apply {
            text = t; textSize = size; setTextColor(getColor(color)); maxLines = max; ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (10 * d).toInt(), 0, 0)
        })
    }

    private fun button(t: String, primary: Boolean, resume: Boolean = false, go: () -> Unit) = TextView(this).apply {
        text = t; textSize = 17f; gravity = Gravity.CENTER; isFocusable = true; isClickable = true
        setTypeface(typeface, Typeface.BOLD)
        setBackgroundResource(if (resume) R.drawable.resume_bg else if (primary) R.drawable.tile_bg else R.drawable.item_bg)
        setTextColor(getColorStateList(R.color.on_focus))
        setPadding((26 * d).toInt(), (12 * d).toInt(), (26 * d).toInt(), (12 * d).toInt())
        setOnClickListener { go() }
    }

    private fun buttons(data: JSONObject?) {
        val ext = data?.optString("container_extension")?.ifEmpty { null } ?: intent.getStringExtra("ext") ?: "mp4"
        val url = Vod.movieUrl(id, ext)
        val key = "m$id"
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (24 * d).toInt(), 0, 0) }
        val pos = Resume.get(key)
        val play = button(if (pos > 0) "▶  Resume from " + hms(pos) else "▶  Play", true, resume = pos > 0) { watch(url, name, key, if (pos > 0) pos else 0) }
        row.addView(play)
        if (pos > 0) { row.addView(View(this), LinearLayout.LayoutParams((14 * d).toInt(), 1)); row.addView(button("⟲  From the start", false) { watch(url, name, key, 0) }) }
        row.addView(View(this), LinearLayout.LayoutParams((14 * d).toInt(), 1))
        lateinit var dl: TextView
        fun dlText() = Downloads.get(key)?.let { if (it.done) "✓  Downloaded" else "⬇  Downloading…" } ?: "⬇  Download"
        dl = button(dlText(), false) {
            val it = Downloads.get(key)
            if (it == null) { askNotify(); Downloads.add(this, key, name, poster, url); toastS("Downloading — watch it later without internet") }
            else androidx.appcompat.app.AlertDialog.Builder(this).setTitle(name).setItems(arrayOf("🗑  Delete the download")) { _, _ -> Downloads.remove(this, key); dl.text = dlText() }.show()
            dl.text = dlText()
        }
        row.addView(dl)
        row.addView(View(this), LinearLayout.LayoutParams((14 * d).toInt(), 1))
        row.addView(favButton(""))
        right.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        play.requestFocus()
    }

    private fun seriesUi(info: JSONObject) {
        seasons = Vod.episodes(info)
        if (seasons.isEmpty()) { line("No episodes", 16f, R.color.text2); return }
        seasonsBox = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (22 * d).toInt(), 0, (10 * d).toInt()) }
        val hs = HorizontalScrollView(this).apply { addView(seasonsBox) }
        right.addView(hs)
        episodesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var firstBtn: View? = null
        seasons.keys.forEach { s ->
            val eps = seasons[s] ?: emptyList()
            val seen = eps.count { Resume.done("e${it.id}") }
            val b = button("Season $s" + (if (seen > 0) "  ·  ✓ $seen/${eps.size}" else ""), false) { showSeason(s) }
            seasonsBox.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = (10 * d).toInt() })
            if (firstBtn == null) firstBtn = b
        }
        // the season of the episode watched last, else the first
        right.addView(button("⬇  Download this season", false) {
            val s = App.prefs.getString("last_season_$id", null) ?: seasons.keys.first()
            askNotify()
            seasons[s]?.forEach { e -> Downloads.add(this, "e${e.id}", "$name · S$s E${e.num}", poster, Vod.episodeUrl(e.id, e.ext)) }
            toastS("Season $s: downloading ${seasons[s]?.size ?: 0} episodes"); showSeason(s)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (10 * d).toInt() })
        // the episode watched last (owner, 1 Dec 2026: "the selection goes to the last one"): Continue watching keeps
        // one line per series, the episode played last (or the next one when that one was finished)
        lastKey = Resume.list().firstOrNull { it.optInt("s") == id }?.optString("k")
        val lastSeason = lastKey?.let { k -> seasons.entries.firstOrNull { (_, eps) -> eps.any { "e${it.id}" == k } }?.key }
        val last = lastSeason ?: App.prefs.getString("last_season_$id", null)?.takeIf { it in seasons } ?: seasons.keys.first()
        right.addView(episodesBox)
        showSeason(last)
        // the episode to go on with gets the focus (owner, 27 Nov 2026): OK on it resumes at the minute it stopped
        (target ?: firstBtn)?.requestFocus()
    }
    /** the episode to go on with: the one left in the middle, else the one after the last watched, else the first */
    private var target: View? = null
    private var lastKey: String? = null

    private fun showSeason(s: String) {
        App.prefs.edit().putString("last_season_$id", s).apply()
        episodesBox.removeAllViews()
        var resumeRow: View? = null; var nextRow: View? = null; var afterDone = false; var firstRow: View? = null; var lastRow: View? = null
        for (e in seasons[s] ?: emptyList()) {
            val key = "e${e.id}"
            val pos = Resume.get(key)
            val done = Resume.done(key)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(if (pos > 0) R.drawable.resume_row_bg else R.drawable.item_bg); isFocusable = true; isClickable = true
                setPadding((16 * d).toInt(), (8 * d).toInt(), (16 * d).toInt(), (8 * d).toInt())
                setOnClickListener {
                    val p = Resume.get(key)
                    val go = { from: Long -> watch(Vod.episodeUrl(e.id, e.ext), "$name · S$s E${e.num}", key, from, nextAfter(s, e)) }
                    if (p <= 0) go(0)
                    else androidx.appcompat.app.AlertDialog.Builder(this@VodDetailActivity).setTitle("E${e.num}  ·  ${e.title}")
                        .setItems(arrayOf("▶  Resume from " + hms(p), "⟲  From the beginning")) { _, w -> go(if (w == 0) p else 0) }.show()
                }
                // hold OK / long press: download this episode (or delete the download)
                setOnLongClickListener {
                    if (Downloads.get(key) == null) { askNotify(); Downloads.add(this@VodDetailActivity, key, "$name · S$s E${e.num}", poster, Vod.episodeUrl(e.id, e.ext)); toastS("⬇ Downloading E${e.num}") }
                    else { Downloads.remove(this@VodDetailActivity, key); toastS("Download deleted") }
                    showSeason(s); true
                }
            }
            if (key == lastKey) lastRow = row
            if (pos > 0 && !done && resumeRow == null) resumeRow = row
            if (done) { afterDone = true; nextRow = null } else if (afterDone && nextRow == null) nextRow = row
            // watched / half watched / not yet (owner, 11 Nov 2026): a red ✓ for a finished episode, amber with a bar
            // for one left in the middle, a green dot for one not seen yet
            val durMs = Resume.dur(key).takeIf { it > 0 } ?: parseDur(e.duration)
            val (chipTxt, chipCol) = when {
                done -> "✓  Watched" to 0xFFDC2626.toInt()
                pos > 0 -> "▶  " + hms(pos) to 0xFFF59E0B.toInt()
                else -> "●  New" to 0xFF10B981.toInt()
            }
            row.orientation = LinearLayout.VERTICAL
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isDuplicateParentStateEnabled = true }
            line.addView(TextView(this).apply {
                text = chipTxt; textSize = 12f; setTypeface(typeface, Typeface.BOLD); setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20 * d; setColor(chipCol) }
                setPadding((10 * d).toInt(), (3 * d).toInt(), (10 * d).toInt(), (3 * d).toInt())
            }, LinearLayout.LayoutParams((104 * d).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = (12 * d).toInt() })
            line.addView(TextView(this).apply { text = "E${e.num}"; textSize = 16f; setTypeface(typeface, Typeface.BOLD); setTextColor(getColorStateList(R.color.on_focus)); isDuplicateParentStateEnabled = true },
                LinearLayout.LayoutParams((60 * d).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
            line.addView(TextView(this).apply {
                text = (Downloads.get(key)?.let { if (it.done) "⬇✓ " else "⬇… " } ?: "") + e.title + (if (e.duration.isNotEmpty()) "   ·   ${e.duration}" else "")
                textSize = 15f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setTextColor(getColorStateList(R.color.on_focus)); isDuplicateParentStateEnabled = true
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(line)
            if (pos > 0 && durMs > 0) {
                val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 1000; progress = (pos * 1000 / durMs).toInt().coerceIn(0, 1000)
                    progressTintList = android.content.res.ColorStateList.valueOf(0xFFF59E0B.toInt())
                    progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x33FFFFFF)
                }
                row.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (4 * d).toInt()).apply { topMargin = (6 * d).toInt() })
            }
            if (done) row.alpha = 0.72f
            if (firstRow == null) firstRow = row
            episodesBox.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (6 * d).toInt() })
        }
        target = lastRow ?: resumeRow ?: nextRow ?: firstRow
    }

    private fun favButton(rating: String): TextView {
        lateinit var b: TextView
        fun label() = if (VodFav.has(series, id)) "★  In Favorites" else "☆  Add to Favorites"
        b = button(label(), false) {
            val on = VodFav.toggle(series, id, name, poster, intent.getStringExtra("ext") ?: "", rating)
            b.text = label(); toastS(if (on) "★ Added to Favorites" else "Removed from Favorites")
        }
        return b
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
        if (series && seasons.isNotEmpty()) {
            lastKey = Resume.list().firstOrNull { it.optInt("s") == id }?.optString("k")
            App.prefs.getString("last_season_$id", null)?.let { showSeason(it); target?.post { target?.requestFocus() } }
        }
    }
}
