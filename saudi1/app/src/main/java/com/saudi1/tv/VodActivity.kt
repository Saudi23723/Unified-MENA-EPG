package com.saudi1.tv

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Movies or Series: groups on the left, posters on the right (one group loaded at a time: fast, little memory). */
@SuppressLint("NotifyDataSetChanged", "SetTextI18n")
class VodActivity : BaseActivity() {
    private var series = false
    private var cats: List<VodCat> = emptyList()
    private var items: List<VodItem> = emptyList()
    private var current = ""
    private var loadJob: Job? = null
    private lateinit var catsRv: RecyclerView
    // the TV grid (remote: one row at a time, the focused row stays at the same height); on a phone or tablet a
    // plain touch grid: the TV grid lays each column out on its own while a finger scrolls, so the posters slid
    // apart and left gaps (owner, 18 Nov 2026: "I move everything with my finger")
    private lateinit var grid: RecyclerView
    private val tvGrid get() = grid as? androidx.leanback.widget.VerticalGridView
    private val catAdapter = CatAdapter()
    private val gridAdapter = GridAdapter()

    companion object { const val RESUME = "__resume"; const val SEARCH = "__search"; const val FAV = "__fav"; const val DL = "__dl"; const val COLS = 4; const val WIDE = 3 }

    /** newest added by the provider first (like the provider's "last modified"), or A–Z, or by rating */
    private val sortNames = arrayOf("Latest added", "A – Z", "Top rated")
    private var sort: Int
        get() = App.prefs.getInt("vod_sort", 0)
        set(v) = App.prefs.edit().putInt("vod_sort", v).apply()

    private fun sorted(l: List<VodItem>): List<VodItem> = when (sort) {
        0 -> if (l.any { it.added > 0 }) l.sortedByDescending { it.added } else l
        1 -> l.sortedBy { it.name.lowercase() }
        else -> l.sortedByDescending { it.rating.toDoubleOrNull() ?: 0.0 }
    }

    private fun sortDialog() {
        AlertDialog.Builder(this).setTitle("Sort").setSingleChoiceItems(sortNames, sort) { d, w ->
            sort = w; d.dismiss(); findViewById<TextView>(R.id.vodSort).text = "⇅  " + sortNames[w]
            if (current != RESUME && current != SEARCH) cats.firstOrNull { it.id == current }?.let { open(it) }
        }.show()
    }

    private fun favKey() = VodFav.key(series)
    private fun favs(): List<org.json.JSONObject> = try {
        val a = org.json.JSONArray(App.prefs.getString(favKey(), "[]")); (0 until a.length()).map { a.getJSONObject(it) }
    } catch (e: Exception) { emptyList() }
    // read once, not for every poster drawn (reading the saved lists for each poster made the lists slow)
    private var favIds = HashSet<Int>()
    private var resumeOf = HashMap<String, LongArray>()
    /** Continue watching (owner, 8 Dec 2026: "not modern"): wide pictures, three in a row */
    private val cols get() = if (current == RESUME) WIDE else COLS
    /** an episode in Continue watching -> its series (the top of the screen and the wide picture are the series') */
    private var sidOf = HashMap<Int, Int>()
    private fun hid(it: VodItem) = if (series && current == RESUME) sidOf[it.id] ?: it.id else it.id
    /** the wide picture of each card in Continue watching (the episode's own picture, else the series' wide one) */
    private val wideArt = HashMap<String, String>()
    private fun refreshMarks() {
        favIds = favs().mapTo(HashSet()) { it.optInt("id") }
        val m = HashMap<String, LongArray>()
        for (r in Resume.list()) m[r.optString("k")] = longArrayOf(r.optLong("pos"), r.optLong("dur"))
        resumeOf = m
    }
    private fun isFav(id: Int) = id in favIds
    private fun toggleFav(it: VodItem) {
        val l = favs().toMutableList()
        val on = l.none { f -> f.optInt("id") == it.id }
        if (on) l.add(0, org.json.JSONObject().put("id", it.id).put("n", it.name).put("p", it.poster).put("e", it.ext).put("r", it.rating))
        else l.removeAll { f -> f.optInt("id") == it.id }
        App.prefs.edit().putString(favKey(), org.json.JSONArray(l).toString()).apply()
        refreshMarks()
        android.widget.Toast.makeText(this, if (on) "★ Added to Favorites" else "Removed from Favorites", android.widget.Toast.LENGTH_SHORT).show()
        if (current == FAV) open(cats.first { c -> c.id == FAV }) else gridAdapter.notifyItemChanged(items.indexOf(it))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_vod)
        series = intent.getBooleanExtra("series", false)
        findViewById<TextView>(R.id.title).text = if (series) "Series" else "Movies"
        catsRv = findViewById(R.id.cats); grid = findViewById(R.id.grid)
        // the screen paints its own background: the window's one under it was a whole extra screen to draw each frame
        window.setBackgroundDrawable(null)
        heroSetup()
        if (isTouch) {
            val old = grid; val parent = old.parent as ViewGroup; val i = parent.indexOfChild(old)
            grid = RecyclerView(this).apply {
                id = R.id.grid; layoutParams = old.layoutParams; clipToPadding = false
                setPadding(old.paddingLeft, old.paddingTop, old.paddingRight, old.paddingBottom)
                layoutManager = androidx.recyclerview.widget.GridLayoutManager(this@VodActivity, COLS)
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            parent.removeViewAt(i); parent.addView(grid, i)
        }
        // smooth ▲▼: the rows just off screen are always laid out, so the focus moves one row and the list glides
        // there (no jump to a far position); no change animations that make the focus hop while a list updates
        catsRv.layoutManager = object : LinearLayoutManager(this) {
            override fun calculateExtraLayoutSpace(st: RecyclerView.State, extra: IntArray) { val h = height; extra[0] = h / 2; extra[1] = h / 2 }
        }
        catsRv.adapter = catAdapter; catsRv.itemAnimator = null
        // Google TV's own grid: ▲▼ move the focus one row and the list glides so the focused row stays in view
        // at the same height; held keys move steadily (no jumps, no stalls)
        tvGrid?.apply {
            setNumColumns(COLS)
            // the focused row stays at the top of the posters, under the big title (TiviMate)
            windowAlignment = androidx.leanback.widget.BaseGridView.WINDOW_ALIGN_NO_EDGE
            windowAlignmentOffsetPercent = 0f; windowAlignmentOffset = (4 * resources.displayMetrics.density).toInt()
            itemAlignmentOffsetPercent = 0f
            focusScrollStrategy = androidx.leanback.widget.BaseGridView.FOCUS_SCROLL_ALIGNED
        }
        grid.adapter = gridAdapter; grid.itemAnimator = null
        // the focused poster grows a little: nothing around it cuts it off
        // the posters are drawn only inside their own area: drawn outside it, rows leaving the screen showed over the big
        // title (the "ghost" posters, owner 1 Dec 2026); the top padding leaves room for the focused one to grow
        grid.clipChildren = true; grid.clipToPadding = false; grid.overScrollMode = View.OVER_SCROLL_NEVER
        grid.setPadding(grid.paddingLeft, (12 * resources.displayMetrics.density).toInt(), grid.paddingRight, grid.paddingBottom)
        findViewById<TextView>(R.id.vodSort).apply {
            setTextColor(getColorStateList(R.color.tm_text)); setOnClickListener { sortDialog() }; text = "⇅  " + sortNames[sort]
            // ▼ from the sort button goes straight back to the posters (it stayed up there before)
            setOnKeyListener { _, k, e ->
                if (e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_DOWN && items.isNotEmpty()) {
                    val pos = sortCol.coerceAtMost(items.size - 1)
                    grid.scrollToPosition(0); grid.post { grid.layoutManager?.findViewByPosition(pos)?.requestFocus() ?: moveTo(pos) }; true
                } else if (e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_LEFT) { focusCats(); true } else false
            }
        }
        grid.setItemViewCacheSize(COLS * 4)
        // posters that leave the screen are kept ready (not built again) while the rows move
        grid.recycledViewPool.setMaxRecycledViews(0, COLS * 8); grid.setHasFixedSize(true)
        refreshMarks()
        val fixed = listOf(VodCat(SEARCH, "🔍  Search"), VodCat(RESUME, "▶  Continue watching"), VodCat(FAV, "★  Favorites"), VodCat(DL, "⬇  Downloads"))
        // the screen is there at once: Continue watching first, the groups from the device, the provider asked behind it
        cats = fixed; catAdapter.notifyDataSetChanged()
        // where the screen opens (owner, 27 Nov 2026): Favorites when there are any, else Continue watching when there
        // is something to go on with, else the first group (as soon as the groups are there)
        val hasResume = recentResume().isNotEmpty()
        // (owner, 9 Dec 2026, "A + C": Continue watching is the first thing seen when there is something to go on with)
        val startAt = if (hasResume) 1 else if (favs().isNotEmpty()) 2 else 1
        open(cats[startAt])
        catsRv.post { catsRv.findViewHolderForAdapterPosition(startAt)?.itemView?.requestFocus() }
        lifecycleScope.launch {
            val c = withContext(Dispatchers.IO) { try { Vod.cats(series) } catch (e: Exception) { null } }
            if (c == null) { android.widget.Toast.makeText(this@VodActivity, "Could not load the groups", android.widget.Toast.LENGTH_LONG).show(); return@launch }
            cats = fixed + Arrange.vod(series, c)
            catAdapter.notifyItemRangeInserted(4, cats.size - 4)
            // no favorites and nothing to continue: the first group
            if (items.isEmpty() && current == RESUME && c.isNotEmpty()) {
                val first = 4
                open(cats[first])
                (catsRv.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(first, 120)
                catsRv.post { catsRv.findViewHolderForAdapterPosition(first)?.itemView?.requestFocus() }
            }
            // the groups themselves checked with the provider now and then
            // (every 10 minutes, was 3 hours: owner, 5 Dec 2026 "new movie and series groups don't come at once")
            if (Vod.catsAge(series) > 5 * 60_000L) {
                val n = withContext(Dispatchers.IO) { try { Vod.cats(series, true) } catch (e: Exception) { null } }
                if (n != null && n.isNotEmpty() && (n.size != c.size || n.indices.any { n[it].id != c[it].id || n[it].name != c[it].name })) {
                    val focused = catsRv.focusedChild?.let { catsRv.getChildAdapterPosition(it) } ?: -1
                    cats = fixed + Arrange.vod(series, n); catAdapter.notifyDataSetChanged()
                    if (focused >= 0) catsRv.post { catsRv.findViewHolderForAdapterPosition(focused.coerceAtMost(cats.size - 1))?.itemView?.requestFocus() }
                }
            }
            // the whole catalogue read once behind the screen: every group then opens at once, and Favorites know the newest episode
            if (Vod.needsWarm(series)) {
                withContext(Dispatchers.IO) { try { Vod.all(series) } catch (e: Exception) { } }
                if (current == FAV && series && grid.focusedChild == null) open(cats.first { it.id == FAV })
            }
            // the favourite series' newest episodes are checked as soon as Series opens, behind the screen, so that by
            // the time Favorites is opened it is already newest first (owner, 21 Nov 2026: "الاجدد دائما بالاول")
            if (series && current != FAV) {
                val stale = favs().map { it.optInt("id") }.filter { it > 0 && !Vod.latestEpisodeFresh(it) }
                if (stale.isNotEmpty()) withContext(Dispatchers.IO) { for (id in stale) try { Vod.latestEpisodeAt(id) } catch (e: Exception) { } }
            }
        }
    }

    private var lastPos = -1
    private var sortCol = 0

    // ---- the big title at the top (TiviMate style): the focused movie or series, its picture fading in on the right ----
    private lateinit var heroArt: ImageView
    private lateinit var heroTitle: TextView
    private lateinit var heroRating: TextView
    private lateinit var heroLine: TextView
    private lateinit var heroCast: TextView
    private lateinit var heroPlot: TextView
    private var heroItem: VodItem? = null
    private var heroArtUrl = ""
    private val heroHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val heroRun = Runnable { heroLoad() }

    private fun heroSetup() {
        heroArt = findViewById(R.id.heroArt); heroTitle = findViewById(R.id.heroTitle); heroRating = findViewById(R.id.heroRating)
        heroLine = findViewById(R.id.heroLine); heroCast = findViewById(R.id.heroCast); heroPlot = findViewById(R.id.heroPlot)
        val dm = resources.displayMetrics
        val w = (dm.widthPixels * 0.70f).toInt(); val h = (dm.heightPixels * 0.62f).toInt()
        val bg = getColor(R.color.bg)
        val clear = bg and 0x00FFFFFF
        for (id in intArrayOf(R.id.heroArt, R.id.heroFadeL, R.id.heroFadeB)) findViewById<View>(id).layoutParams.apply { width = w; height = h }
        // the fades are painted into the picture now (EdgeFade): the two see-through layers are not drawn at all
        findViewById<View>(R.id.heroFadeL).visibility = View.GONE; findViewById<View>(R.id.heroFadeB).visibility = View.GONE
        heroArt.alpha = 1f
        findViewById<View>(R.id.heroFadeL).background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(bg, (bg and 0x00FFFFFF) or 0xB0000000.toInt(), clear, clear))
        findViewById<View>(R.id.heroFadeB).background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(clear, clear, (bg and 0x00FFFFFF) or 0x99000000.toInt(), bg))
        findViewById<View>(R.id.heroBox).layoutParams.height = (dm.heightPixels * 0.36f).toInt()
    }

    private fun hero(it: VodItem?) {
        if (it == null) {
            heroItem = null; heroTitle.text = ""; heroRating.visibility = View.GONE; heroLine.text = ""; heroCast.text = ""; heroPlot.text = ""
            heroArt.setImageDrawable(null); heroArtUrl = ""; return
        }
        if (heroItem?.id == it.id) return
        heroItem = it
        heroHandler.removeCallbacks(heroRun); heroJob?.cancel()
        // nothing at all is done while the remote moves: the top changes once the focus rests (a picture decoded and
        // faded in at every step was the lag, owner 1 Dec 2026)
        heroHandler.postDelayed(heroRun, if (VodInfo.heroPeek(series, hid(it)) != null) 140 else 200)
    }

    private fun heroShow(it: VodItem, h: VodInfo.Hero?) {
        heroTitle.text = Vod.shown(it.name)
        val r = VodInfo.rating(it.rating.ifEmpty { h?.rating ?: "" })
        heroRating.text = r; heroRating.visibility = if (r.isEmpty()) View.GONE else View.VISIBLE
        heroLine.text = h?.line?.ifEmpty { null } ?: it.year
        heroCast.text = h?.cast?.let { c -> if (c.startsWith("Cast:")) android.text.SpannableString(c).apply {
            setSpan(android.text.style.ForegroundColorSpan(0xFFB4BCCB.toInt()), 0, 5, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) } else c } ?: ""
        heroPlot.text = h?.plot ?: ""
        // the picture: the wide one when known, the poster at once otherwise (never an empty corner)
        if (current == RESUME) resumeHero(it, null)
        val art = (if (current == RESUME) wideArt[(if (series) "e" else "m") + it.id] else null) ?: h?.art?.ifEmpty { null } ?: it.poster
        if (art.isNotEmpty() && art != heroArtUrl) { heroArtUrl = art; heroArt.load(art) { crossfade(180); size(960, 540); transformations(EdgeFade(getColor(R.color.bg), 0.8f, 0.5f, 0x66)) } }
        // the story: two lines here, the whole of it on the title's own page (owner, 9 Dec 2026, like Netflix / Apple TV)
        if (current != RESUME) heroCast.text = if (heroPlot.text.isNotEmpty()) "OK  ·  details and the whole story" else ""
    }

    /** the top of Continue watching (owner, 9 Dec 2026 "A + C"): about the episode itself - the series' name, season
     *  and episode, how much is left and where it stopped, a line of how far it got, and the episode's own story */
    private fun resumeHero(it: VodItem, ep: Episode?) {
        val key = (if (series) "e" else "m") + it.id
        val r = resumeOf[key]; val pos = r?.get(0) ?: 0L; val dur = r?.get(1) ?: 0L
        val m = Regex("S(\\d+)\\s*E(\\d+)").find(it.name)
        heroTitle.text = Vod.shown(if (m != null) it.name.substringBefore(" · S") else it.name)
        val se = if (m != null) "S${m.groupValues[1]} · E${m.groupValues[2]}" + (ep?.title?.takeIf { t -> t.isNotBlank() && !t.contains(Regex("(?i)episode|حلقة|S\\d+\\s*E\\d+")) }?.let { t -> "  ·  $t" } ?: "") else ""
        heroRating.text = se; heroRating.visibility = if (se.isEmpty()) View.GONE else View.VISIBLE
        fun hms(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
        heroLine.text = when {
            pos <= 0 -> "▶  Next episode"
            dur > 0 -> fmtMin(((dur - pos) / 60_000).coerceAtLeast(1)) + " left   ·   stopped at " + hms(pos)
            else -> "stopped at " + hms(pos)
        }
        // a line of how far it got: red for what was watched, grey for what is left
        if (pos > 0 && dur > 0) {
            val n = 46; val done = ((pos * n) / dur).toInt().coerceIn(1, n)
            heroCast.text = android.text.SpannableString("━".repeat(n)).apply {
                setSpan(android.text.style.ForegroundColorSpan(0xFFE50914.toInt()), 0, done, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.ForegroundColorSpan(0x40FFFFFF), done, n, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        } else heroCast.text = ""
        ep?.plot?.takeIf { p -> p.isNotBlank() }?.let { p -> heroPlot.text = p }
        ep?.image?.takeIf { u -> u.startsWith("http") }?.let { u -> wideArt.putIfAbsent(key, u) }
    }

    private var heroJob: kotlinx.coroutines.Job? = null
    private fun heroLoad() {
        val it = heroItem ?: return
        perf?.note("top")
        val known = VodInfo.heroPeek(series, hid(it))
        heroShow(it, known)
        heroJob?.cancel()
        heroJob = lifecycleScope.launch {
            if (known == null) {
                val h = VodInfo.hero(series, hid(it), it.poster)
                if (heroItem?.id != it.id) return@launch
                if (h != null) heroShow(it, h)
            }
            // the whole details too (episodes...), so opening it shows everything at once (owner: "lag while loading")
            kotlinx.coroutines.delay(150)
            if (heroItem?.id == it.id) try {
                val j = VodInfo.peek(series, hid(it)) ?: VodInfo.get(series, hid(it))
                if (series && j != null && heroItem?.id == it.id) {
                    val se = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { VodInfo.episodes(hid(it), j) }
                    if (current == RESUME && heroItem?.id == it.id) se.values.flatten().firstOrNull { e -> e.id == it.id.toString() }?.let { e -> resumeHero(it, e) }
                    // the episode pictures of the season it opens on (owner, 1 Dec 2026: they took 2 s to show): fetched
                    // now, at the very size the episode cards ask for, so the page finds them in memory
                    val sid = hid(it)
                    val lastKey = Resume.list().firstOrNull { r -> r.optInt("s") == sid }?.optString("k")
                    val season = se.entries.firstOrNull { (_, l) -> l.any { e -> "e${e.id}" == lastKey } }?.key ?: se.keys.firstOrNull()
                    val list = se[season] ?: emptyList()
                    val at = list.indexOfFirst { e -> "e${e.id}" == lastKey }.coerceAtLeast(0)
                    val art = VodInfo.backdrop(j, it.poster)
                    list.drop((at - 1).coerceAtLeast(0)).take(8).map { e -> e.image.takeIf { u -> u.startsWith("http") } ?: art }.distinct()
                        .filter { u -> u.isNotEmpty() }.forEach { u ->
                            coil.Coil.imageLoader(this@VodActivity).enqueue(coil.request.ImageRequest.Builder(this@VodActivity).data(u).size(480, 270).build())
                        }
                }
            } catch (e: Exception) { }
            // the posters on each side are read only after the focus has rested a while, two at most
            kotlinx.coroutines.delay(700)
            val i = items.indexOfFirst { x -> x.id == it.id }
            if (i >= 0) for (n in listOf(i + 1, i - 1)) {
                val x = items.getOrNull(n) ?: continue
                if (heroItem?.id != it.id) return@launch
                if (VodInfo.heroPeek(series, hid(x)) == null) try { VodInfo.hero(series, hid(x), x.poster) } catch (e: Exception) { }
            }
        }
    }

    private var perf: Perf? = null
    /** while Movies / Series stay open, what another device of this customer adds keeps arriving (owner, 23 Dec 2026:
     *  a movie put in Favorites on the phone never showed on the TV that already had Movies open: it only asked the
     *  server when the screen opened) */
    private val pullTick = object : Runnable { override fun run() { Sync.soon(); heroHandler.postDelayed(this, 20_000L) } }
    /** Favorites say it themselves when the other devices could not be reached (owner, 24 Dec 2026) */
    private fun favTitle() {
        if (current != FAV) return
        findViewById<TextView>(R.id.catName).text = "★  Favorites" + if (!Sync.alone && (!Sync.ok || items.isEmpty())) "   ·   Sync " + Sync.status else ""
    }
    override fun onPause() { Sync.onNote = null; heroHandler.removeCallbacks(pullTick); perf?.stop(this); perf = null; Sync.onPulled = null; super.onPause() }

    override fun onDestroy() { heroHandler.removeCallbacksAndMessages(null); super.onDestroy() }

    override fun onResume() {
        super.onResume()
        perf = Perf.start(this, if (series) "Series" else "Movies")
        refreshMarks()
        // what another device of this customer watched / added shows here as soon as it arrives
        Sync.onPulled = { runOnUiThread { if (!isFinishing && !isDestroyed) {
            refreshMarks()
            if (current == RESUME || current == FAV) cats.firstOrNull { c -> c.id == current }?.let { open(it) }
        } } }
        Sync.onNote = { runOnUiThread { if (!isFinishing && !isDestroyed) favTitle() } }
        Sync.soon()
        heroHandler.removeCallbacks(pullTick); heroHandler.postDelayed(pullTick, 20_000L)
        if (current == RESUME || current == DL) open(cats.first { it.id == current })
        else if (lastPos >= 0) {
            // back from a movie: the focus stays on the poster that was opened (not the groups)
            val p = lastPos
            gridAdapter.notifyItemRangeChanged(0, items.size)
            grid.post { grid.layoutManager?.findViewByPosition(p)?.requestFocus() ?: moveTo(p) }
        }
    }

    private fun open(c: VodCat) {
        if (c.id == SEARCH) { search(); return }
        if (Parental.isLocked(c.id, c.name)) { Parental.ask(this) { open(c) }; return }
        val old = cats.indexOfFirst { it.id == current }
        current = c.id
        if (c.id != RESUME && c.id != FAV && c.id != DL) App.prefs.edit().putString("vod_cat_$series", c.id).apply()
        findViewById<TextView>(R.id.catName).text = if (c.id == RESUME) "▶  Continue watching   ·   OK resume   ·   hold OK for more" else c.name.removePrefix("▶  ")
        // the sort button and the count mean nothing in Continue watching (always the latest first)
        findViewById<View>(R.id.vodSort).visibility = if (c.id == RESUME) View.GONE else View.VISIBLE
        findViewById<View>(R.id.vodCount).visibility = if (c.id == RESUME) View.GONE else View.VISIBLE
        // only the two rows whose mark changes (a full refresh moved the focus while ▲▼)
        if (old >= 0) catAdapter.notifyItemChanged(old)
        cats.indexOfFirst { it.id == c.id }.takeIf { it >= 0 }?.let { catAdapter.notifyItemChanged(it) }
        loadJob?.cancel()
        // Favorites and Continue watching: the details of the first series are read behind the screen, so opening
        // one does not wait for the provider (owner, 2 Dec 2026)
        if (series && (c.id == FAV || c.id == RESUME)) lifecycleScope.launch {
            kotlinx.coroutines.delay(600)
            val ids = (if (c.id == RESUME) Resume.list().filter { r -> r.optString("k").startsWith("e") }.map { r -> r.optInt("s", 0) }
                       else favs().map { f -> f.optInt("id") }).filter { x -> x > 0 }.distinct().take(8)
            for (x in ids) { if (current != c.id) break; try { VodInfo.get(true, x) } catch (e: Exception) { } }
        }
        if (c.id == RESUME) {
            resumeItems(); show()
            loadJob = lifecycleScope.launch { tidyResume(); wideFill() }
            return
        }
        if (c.id == DL) {
            items = Downloads.all().filter { it.key.startsWith(if (series) "e" else "m") }.map {
                VodItem(it.key.drop(1).toIntOrNull() ?: 0, (if (it.done) "" else "⬇ ") + it.title, it.poster, it.key, if (it.done) "" else "…", "")
            }
            show(); return
        }
        if (c.id == FAV) {
            val raw = favs().map { VodItem(it.optInt("id"), it.optString("n"), it.optString("p"), it.optString("e"), it.optString("r"), "") }
            // series: the one with the newest episode comes first. Shown AT ONCE in the order the device already knows
            // (owner, 14 Nov 2026: "3-4 seconds of waiting"); only series not checked in the last 3 hours are asked again,
            // in the background, and the order moves only if it really changed and the viewer is still on the first poster
            val known = if (series) Vod.stamps(true) else emptyMap()
            fun at(x: VodItem) = maxOf(known[x.id] ?: 0L, Vod.latestEpisodeKnown(x.id))
            val f = if (series && raw.size > 1) raw.sortedByDescending { at(it) } else raw
            items = f; show(); favTitle()
            val stale = if (series && raw.size > 1) raw.filter { !Vod.latestEpisodeFresh(it.id) } else emptyList()
            if (stale.isNotEmpty()) loadJob = lifecycleScope.launch {
                withContext(Dispatchers.IO) { for (x in stale) Vod.latestEpisodeAt(x.id) }   // one after another, not to press the provider
                if (current != FAV) return@launch
                val o = raw.sortedByDescending { at(it) }
                // only while the viewer is not on the posters: rebuilding the grid under the focus threw it onto
                // the "Latest added" button (owner, 17 Nov 2026); otherwise the new order is there next time
                if (o.indices.any { o[it].id != items[it].id } && grid.focusedChild == null && !grid.hasFocus()) { items = o; show() }
            }
            return
        }
        loadJob = lifecycleScope.launch {
            // what the device has is shown at once; the provider is asked only when that is old (or there is nothing)
            val had = withContext(Dispatchers.IO) { Vod.cached(series, c.id)?.let { it.first to sorted(it.second) } }
            if (current != c.id) return@launch
            if (had != null) { items = had.second; show() } else { items = emptyList(); show() }
            if (had != null && had.first < 5 * 60_000L) return@launch   // was 30 min (owner, 8 Dec 2026: "they don't update fast")
            val l = withContext(Dispatchers.IO) { try { sorted(Vod.list(series, c.id)) } catch (e: Exception) { null } }
            if (current != c.id) return@launch
            if (l == null) { if (had == null) android.widget.Toast.makeText(this@VodActivity, "Could not load this group", android.widget.Toast.LENGTH_SHORT).show(); return@launch }
            val same = had != null && had.second.size == l.size && l.indices.all { l[it].id == had.second[it].id && l[it].name == had.second[it].name }
            // never under the hand: the new list waits for the next visit when the posters are being browsed
            if (!same && (had == null || grid.focusedChild == null)) { items = l; show() }
        }
    }

    /** like the big apps (owner, 9 Dec 2026): what was not watched for 30 days (a movie: 15 days) leaves the row (where
     *  it was left is kept: opened from its own page it goes on from there), and the row shows the 20 watched last */
    private fun recentResume(): List<org.json.JSONObject> {
        Resume.stamp()
        val cut = System.currentTimeMillis() - (if (series) 30L else 15L) * 86_400_000
        return Resume.list().filter { it.optString("k").startsWith(if (series) "e" else "m") && it.optLong("at", 0) > cut }.take(20)
    }

    private var badgeOf = HashMap<String, String>()
    private fun resumeItems() {
        val l = recentResume()
        badgeOf = HashMap(); for (r in l) { val k = r.optString("k"); if (r.optBoolean("new")) badgeOf[k] = "new" else if (r.optBoolean("last")) badgeOf[k] = if (r.optBoolean("fin")) "lastdone" else "last" }
        sidOf = HashMap(); for (r in l) { val id = r.optString("k").drop(1).toIntOrNull() ?: 0; if (r.optInt("s", 0) != 0) sidOf[id] = r.optInt("s") }
        items = l.map { VodItem(it.optString("k").drop(1).toIntOrNull() ?: 0, it.optString("t"), it.optString("p"), Resume.now(it.optString("u")), "", "") }
    }

    /** what was watched to the end goes (owner, 8 Dec 2026): a finished episode makes room for the next one not
     *  watched yet, and a series watched to its last episode leaves Continue watching; a movie watched to the end too.
     *  Nothing changes when the provider can't be asked (the card stays as it was). */
    private suspend fun tidyResume() {
        val c = if (series) "e" else "m"
        var changed = false
        for (r in Resume.stale(c)) {
            if (current != RESUME) return
            val k = r.optString("k"); val sid = r.optInt("s", 0)
            if (!series || sid == 0) { Resume.replace(k, null); changed = true; continue }
            val j = try { VodInfo.get(true, sid) } catch (e: Exception) { null } ?: continue
            // a series waiting at its last episode reads the episodes again (the kept list would never show a new one)
            val se = withContext(Dispatchers.Default) { if (r.optBoolean("last")) Vod.episodes(j) else VodInfo.episodes(sid, j) }
            val flat = se.flatMap { (s, l) -> l.map { s to it } }
            val i = flat.indexOfFirst { "e${it.second.id}" == k }
            if (i < 0) continue
            val rest = flat.drop(i + 1).dropWhile { Resume.done("e${it.second.id}") }
            // the last episode there is, watched: the card stays with LAST EPISODE until a new one comes (owner, 16 Dec 2026)
            if (rest.isEmpty()) { if (!r.optBoolean("last")) { Resume.replace(k, org.json.JSONObject(r.toString()).put("last", true).put("fin", true).put("pos", 0)); changed = true }; continue }
            val name = r.optString("t").substringBefore(" · S")
            val (s, e) = rest[0]
            val n = org.json.JSONArray()
            rest.drop(1).take(40).forEach { (s2, e2) -> n.put(org.json.JSONArray().put(Vod.episodeUrl(e2.id, e2.ext)).put("$name · S$s2 E${e2.num}").put("e${e2.id}")) }
            Resume.replace(k, org.json.JSONObject().put("k", "e${e.id}").put("t", "$name · S$s E${e.num}").put("p", r.optString("p"))
                .put("u", Vod.episodeUrl(e.id, e.ext)).put("pos", 0).put("dur", 0).put("s", sid).put("n", n).put("at", if (r.optBoolean("last")) System.currentTimeMillis() else r.optLong("at", System.currentTimeMillis()))
                .apply { if (r.optBoolean("last")) put("new", true) })
            changed = true
        }
        // an episode half watched that is the last one there is: LAST EPISODE on its card (and off again when more come)
        if (series) for (r in Resume.list()) {
            if (current != RESUME) return
            val k = r.optString("k"); val sid = r.optInt("s", 0)
            if (!k.startsWith("e") || sid == 0 || r.optBoolean("fin") || r.optLong("pos") <= 0) continue
            val nn = r.optJSONArray("n")
            val isLast = if (nn != null && nn.length() > 0) false else {
                val j = try { VodInfo.get(true, sid) } catch (e: Exception) { null } ?: continue
                val flat = withContext(Dispatchers.Default) { VodInfo.episodes(sid, j) }.values.flatten()
                flat.isNotEmpty() && "e${flat.last().id}" == k
            }
            if (isLast != r.optBoolean("last")) { Resume.replace(k, org.json.JSONObject(r.toString()).put("last", isLast)); changed = true }
        }
        // never under the hand: while the cards are being browsed the clean list waits for the next visit
        if (changed && current == RESUME && !grid.hasFocus()) { refreshMarks(); resumeItems(); show() }
    }

    /** the wide pictures, read one after another behind the screen (what the device has shows at once) */
    private suspend fun wideFill() {
        for ((i, x) in items.toList().withIndex()) {
            if (current != RESUME) return
            val key = (if (series) "e" else "m") + x.id
            if (wideArt.containsKey(key)) continue
            val id = hid(x)
            val art = try {
                val j = VodInfo.get(series, id) ?: continue
                val pic = if (series) withContext(Dispatchers.Default) { VodInfo.episodes(id, j) }.values.flatten()
                    .firstOrNull { "e${it.id}" == key }?.image?.takeIf { u -> u.startsWith("http") } else null
                pic ?: VodInfo.backdrop(j, x.poster)
            } catch (e: Exception) { continue }
            wideArt[key] = art
            if (current == RESUME && items.getOrNull(i)?.id == x.id && art != x.poster) gridAdapter.notifyItemChanged(i)
        }
    }

    private fun show() {
        tvGrid?.setNumColumns(cols); (grid.layoutManager as? GridLayoutManager)?.spanCount = cols
        fetchedTo = -1
        findViewById<TextView>(R.id.vodCount).text = items.size.toString()
        heroItem = null; hero(items.firstOrNull())
        // a new list is laid out from scratch: the TV grid kept the old rows' places and left a poster alone in
        // the wrong column with gaps around it (owner, 21 Nov 2026: Favorites)
        val hadFocus = grid.hasFocus()
        grid.swapAdapter(gridAdapter, true); grid.scrollToPosition(0)
        if (hadFocus && items.isNotEmpty()) grid.post { grid.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
    }

    private fun search() {
        startActivity(Intent(this, SearchActivity::class.java).putExtra("mode", if (series) "s" else "m"))
    }

    private var fromStart = false
    private fun play(it: VodItem) {
        if (current == DL) {
            val d = Downloads.get(it.ext) ?: return
            val f = Downloads.localFile(d.key)
            if (f == null) { android.widget.Toast.makeText(this, "Still downloading", android.widget.Toast.LENGTH_SHORT).show(); return }
            startActivity(Intent(this, PlayerActivity::class.java).putExtra("url", android.net.Uri.fromFile(f).toString()).putExtra("title", d.title)
                .putExtra("key", d.key).putExtra("poster", d.poster))
            return
        }
        if (current == RESUME) {
            val key = (if (series) "e" else "m") + it.id
            val r = Resume.entry(key)
            // a series whose episode was finished and whose next one is not known here: its page, on the next episode
            if (r != null && r.optBoolean("fin") && r.optInt("s", 0) != 0) {
                startActivity(Intent(this, VodDetailActivity::class.java).putExtra("t0", android.os.SystemClock.uptimeMillis()).putExtra("series", true)
                    .putExtra("id", r.optInt("s")).putExtra("name", it.name.substringBefore(" · S")).putExtra("poster", it.poster))
                return
            }
            val n = r?.optJSONArray("n")
            fun go(from: Long) {
                val i = Intent(this, PlayerActivity::class.java).putExtra("url", it.ext).putExtra("title", it.name)
                    .putExtra("key", key).putExtra("poster", it.poster).putExtra("from", from).putExtra("sid", r?.optInt("s", 0) ?: 0)
                if (n != null && n.length() > 0) {
                    val u = ArrayList<String>(); val t = ArrayList<String>(); val k = ArrayList<String>()
                    for (j in 0 until n.length()) n.optJSONArray(j)?.let { a -> u += Resume.now(a.optString(0)); t += a.optString(1); k += a.optString(2) }
                    i.putExtra("nextUrls", u).putExtra("nextTitles", t).putExtra("nextKeys", k)
                }
                startActivity(i)
            }
            // OK goes on from where it was left at once (owner, 9 Dec 2026 "A + C"); the beginning is in the hold-OK menu
            if (fromStart) { fromStart = false; go(0); return }
            val pos = Resume.get(key)
            go(if (pos < 60_000) 0 else pos)
            return
        }
        startActivity(Intent(this, VodDetailActivity::class.java).putExtra("t0", android.os.SystemClock.uptimeMillis()).putExtra("series", series).putExtra("id", it.id)
            .putExtra("name", it.name).putExtra("poster", it.poster).putExtra("ext", it.ext))
    }

    private fun fmtMin(m: Long) = if (m >= 60) "${m / 60}h ${m % 60}m" else "$m min"

    /** "★ 7.5" without String.format for every poster drawn */
    private fun ratingText(r: String): String {
        val v = r.toDoubleOrNull() ?: return ""
        val t = Math.round(v * 10).toInt(); return "★ " + (t / 10) + "." + (t % 10)
    }
    /** the wide card of Continue watching (owner, 8 Dec 2026: "not modern"): the picture across, the name and where
     *  it is on it, how much is left, and a thin line of how far it got */
    private fun bindWide(h: GridAdapter.H, it: VodItem) {
        val key = (if (series) "e" else "m") + it.id
        val r = resumeOf[key]; val pos = r?.get(0) ?: 0L; val dur = r?.get(1) ?: 0L
        val m = Regex("S(\\d+)\\s*E(\\d+)").find(it.name)
        h.name.text = Vod.shown(if (m != null) it.name.substringBefore(" · S") else it.name)
        h.rating.text = if (m != null) "S${m.groupValues[1]}  ·  E${m.groupValues[2]}" else ""
        h.rating.visibility = if (h.rating.text.isEmpty()) View.GONE else View.VISIBLE
        val next = pos <= 0
        h.left.text = when {
            next -> "▶  Next episode"
            dur > 0 -> fmtMin(((dur - pos) / 60_000).coerceAtLeast(1)) + " left"
            else -> fmtMin(pos / 60_000) + " watched"
        }
        h.left.setTextColor(if (next) 0xFF4ADE80.toInt() else 0xFFFFC83D.toInt())
        // the badge on the card (owner, 16 Dec 2026): LAST EPISODE in gold while nothing comes after it, then NEXT
        // EPISODE in green when the provider adds a new one (the gold goes)
        val b = badgeOf[key]
        h.badge?.let { t ->
            if (b == null) t.visibility = View.GONE
            else {
                val gold = b != "new"
                t.text = if (gold) "LAST EPISODE" else "NEXT EPISODE"
                t.setTextColor(if (gold) 0xFF1A1200.toInt() else 0xFF04180B.toInt())
                t.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 6 * resources.displayMetrics.density; setColor(if (gold) 0xFFE9B949.toInt() else 0xFF20C35A.toInt()) }
                t.visibility = View.VISIBLE
            }
        }
        if (b == "lastdone") { h.left.text = "✓  All watched · waiting for the next one"; h.left.setTextColor(0xB3FFFFFF.toInt()) }
        h.progress.visibility = if (!next && dur > 0) View.VISIBLE else View.GONE
        h.progress.progress = if (dur > 0) (pos * 1000 / dur).toInt().coerceIn(20, 1000) else 0
        val art = wideArt[key] ?: VodInfo.heroPeek(series, hid(it))?.art?.ifEmpty { null } ?: it.poster
        if (art.isEmpty()) h.poster.setImageResource(R.drawable.banner)
        else if (h.poster.tag != art) { h.poster.tag = art; h.poster.load(art) { size(ww, wh); crossfade(150); error(R.drawable.banner) } }
    }
    private val ww by lazy {
        val d = resources.displayMetrics.density
        val gw = if (grid.width > 0) grid.width else resources.displayMetrics.widthPixels - (308 * d).toInt()
        (gw - grid.paddingLeft - grid.paddingRight) / WIDE - (22 * d).toInt()
    }
    private val wh by lazy { ww * 9 / 16 }

    // the poster size, worked out once (not for every poster drawn)
    private val ph by lazy { posterH() }
    private val pw by lazy { ph * 2 / 3 }
    /** the posters of the two rows below the one drawn are fetched before they are needed: no grey squares while moving */
    private var fetchedTo = -1
    private fun prefetch(i: Int) {
        val to = (i + cols * 3).coerceAtMost(items.size - 1)
        if (to <= fetchedTo) return
        val il = coil.Coil.imageLoader(this)
        for (k in maxOf(fetchedTo + 1, i + 1)..to) {
            val u = items[k].poster; if (u.isEmpty()) continue
            il.enqueue(coil.request.ImageRequest.Builder(this).data(u).size(pw, ph).build())
        }
        fetchedTo = to
    }

    /** a real poster shape (2:3) for the width a column has (known before the first layout too) */
    private fun posterH(): Int {
        val d = resources.displayMetrics.density
        val gw = if (grid.width > 0) grid.width else resources.displayMetrics.widthPixels - (308 * d).toInt()
        val byWidth = ((gw - grid.paddingLeft - grid.paddingRight) / COLS - (20 * d).toInt()) * 3 / 2
        // one whole row under the big title and the top of the next one, never a row cut in half (owner, 1 Dec 2026:
        // "the page looks cut")
        val dm = resources.displayMetrics
        val gh = if (grid.height > 0) grid.height else (dm.heightPixels - (20 * d) - dm.heightPixels * 0.36f - 36 * d).toInt()
        val byHeight = (gh * 0.78f).toInt() - (34 + 20 + 6) .let { (it * d).toInt() }
        return minOf(byWidth, byHeight).coerceAtLeast((90 * d).toInt())
    }

    private var lastStep = 0L
    private val glide = android.view.animation.DecelerateInterpolator(1.4f)
    private fun moveTo(pos: Int) {
        val v = grid.layoutManager?.findViewByPosition(pos)
        if (v != null) v.requestFocus() else tvGrid?.setSelectedPositionSmooth(pos) ?: grid.smoothScrollToPosition(pos)
    }

    /** the end of the list goes round to the first row (same column): the focus is held on the posters
     *  until that row is built, so it never falls to the groups on the left */
    private fun wrapGrid(pos: Int) {
        tvGrid?.setSelectedPosition(pos) ?: grid.scrollToPosition(pos)
        fun tryFocus(n: Int) {
            val v = grid.findViewHolderForAdapterPosition(pos)?.itemView
            if (v != null) { v.requestFocus(); return }
            if (n < 10) grid.postDelayed({ tryFocus(n + 1) }, 25)
        }
        grid.post { tryFocus(0) }
    }

    private fun wrapCats(pos: Int) {
        (catsRv.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(pos, 0)
        catsRv.post { catsRv.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus() }
    }

    /** ▶ from the groups into the posters (owner, 9 Dec 2026: "I can't go right"): the first poster was taken only
     *  when it was drawn, so after scrolling down (or while a list was being laid out) ▶ did nothing. Now the poster on
     *  screen nearest the top is taken, else the grid goes to the first one and the focus follows once it is drawn. */
    private fun focusGrid() {
        val first = (0 until grid.childCount).map { grid.getChildAt(it) }.filter { it.isFocusable && it.isShown }
            .minByOrNull { grid.getChildAdapterPosition(it).let { p -> if (p < 0) Int.MAX_VALUE else p } }
        if (first != null && first.requestFocus()) return
        tvGrid?.setSelectedPosition(0) ?: grid.scrollToPosition(0)
        fun tryFocus(n: Int) {
            val v = grid.findViewHolderForAdapterPosition(0)?.itemView
            if (v != null && v.requestFocus()) return
            if (n < 20) grid.postDelayed({ tryFocus(n + 1) }, 25)
        }
        grid.post { tryFocus(0) }
    }

    private fun focusCats() {
        val i = cats.indexOfFirst { it.id == current }.coerceAtLeast(0)
        catsRv.layoutManager?.findViewByPosition(i)?.requestFocus() ?: run {
            catsRv.scrollToPosition(i); catsRv.post { catsRv.layoutManager?.findViewByPosition(i)?.requestFocus() }
        }
    }

    inner class CatAdapter : RecyclerView.Adapter<CatAdapter.H>() {
        inner class H(v: View) : RecyclerView.ViewHolder(v) { val name: TextView = v.findViewById(R.id.name); val count: TextView = v.findViewById(R.id.count) }
        override fun getItemCount() = cats.size
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = H(LayoutInflater.from(p.context).inflate(R.layout.item_group, p, false))
        override fun onBindViewHolder(h: H, i: Int) {
            val c = cats[i]
            h.itemView.setBackgroundResource(R.drawable.item_bg_vod)
            h.name.text = c.name; h.count.text = ""
            h.itemView.isActivated = c.id == current
            h.itemView.setOnClickListener { open(c) }
            h.itemView.setOnKeyListener { _, k, e ->
                if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val p = h.bindingAdapterPosition
                when {
                    k == KeyEvent.KEYCODE_DPAD_RIGHT && items.isNotEmpty() -> { focusGrid(); true }
                    // the end of the groups goes round to the first one, and ▲ on the first to the last (like Live TV)
                    k == KeyEvent.KEYCODE_DPAD_DOWN && p == cats.size - 1 -> { wrapCats(0); true }
                    k == KeyEvent.KEYCODE_DPAD_UP && p == 0 -> { wrapCats(cats.size - 1); true }
                    else -> false
                }
            }
        }
    }

    inner class GridAdapter : RecyclerView.Adapter<GridAdapter.H>() {
        inner class H(v: View) : RecyclerView.ViewHolder(v) {
            val poster: ImageView = v.findViewById(R.id.poster); val name: TextView = v.findViewById(R.id.name)
            val rating: TextView = v.findViewById(R.id.rating); val progress: ProgressBar = v.findViewById(R.id.progress)
            val left: TextView = v.findViewById(R.id.left); val shade: View = v.findViewById(R.id.shade)
            val badge: TextView? = v.findViewById(R.id.badge)
        }
        override fun getItemCount() = items.size
        override fun getItemViewType(i: Int) = if (current == RESUME) 1 else 0
        override fun onCreateViewHolder(p: ViewGroup, t: Int): H {
            val h = H(LayoutInflater.from(p.context).inflate(if (t == 1) R.layout.item_resume_wide else R.layout.item_poster_tm, p, false))
            // a poster a little taller than wide: two whole rows and the start of the third on the screen
            (h.poster.parent as View).layoutParams.height = if (t == 1) wh else ph
            if (t == 1) (h.poster.parent as View).clipToOutline = true
            h.itemView.setOnClickListener { lastPos = h.bindingAdapterPosition; items.getOrNull(h.bindingAdapterPosition)?.let { play(it) } }
            // hold OK: add to / remove from Favorites
            h.itemView.setOnLongClickListener {
                items.getOrNull(h.bindingAdapterPosition)?.let {
                    if (current == DL) AlertDialog.Builder(this@VodActivity).setTitle(it.name).setItems(arrayOf("🗑  Delete the download")) { _, _ ->
                        Downloads.remove(this@VodActivity, it.ext); open(cats.first { c -> c.id == DL })
                    }.show()
                    else if (current == RESUME) {
                        // hold OK (owner, 9 Dec 2026 "A + C"): go on · from the beginning · mark watched · the series · remove
                        val k = (if (series) "e" else "m") + it.id
                        val sid = Resume.entry(k)?.optInt("s", 0) ?: 0
                        val opts = ArrayList<Pair<String, () -> Unit>>()
                        opts += "▶  Resume" to { play(it) }
                        opts += "⟲  Start from the beginning" to { fromStart = true; play(it) }
                        opts += "✓  Mark watched" to {
                            Resume.finish(k); refreshMarks(); resumeItems(); show()
                            lifecycleScope.launch { tidyResume(); if (current == RESUME) { refreshMarks(); resumeItems(); show() } }
                        }
                        if (series && sid != 0) opts += "📺  Go to the series" to {
                            startActivity(Intent(this@VodActivity, VodDetailActivity::class.java).putExtra("t0", android.os.SystemClock.uptimeMillis()).putExtra("series", true)
                                .putExtra("id", sid).putExtra("name", it.name.substringBefore(" · S")).putExtra("poster", it.poster))
                        }
                        opts += "✕  Remove from Continue watching" to { Resume.remove(k); open(cats.first { c -> c.id == RESUME }) }
                        AlertDialog.Builder(this@VodActivity).setTitle(Vod.shown(it.name)).setItems(opts.map { o -> o.first }.toTypedArray()) { _, w -> opts[w].second() }.show()
                    }
                    else toggleFav(it)
                }; true
            }
            // the whole name scrolls on the focused poster
            // the focused poster stands out (owner, 1 Dec 2026: "I can't see which one I'm on"): a white frame, a bit bigger, on top
            h.itemView.setOnFocusChangeListener { v, f ->
                // no enlarging (owner, 1 Dec 2026: the selected card looked cut by its row): the white frame is inside the card
                if (f) items.getOrNull(h.bindingAdapterPosition)?.let { hero(it) }
            }
            // the focus stays in the posters: ▼ goes to the poster below (loading it first if needed), never back to the groups
            h.itemView.setOnKeyListener { _, k, e ->
                if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val p = h.bindingAdapterPosition; if (p < 0) return@setOnKeyListener false
                when (k) {
                    // the last row goes round to the first one (same column), like the lists
                    // ▼: the next row is the grid's own move; the last row goes round to the first row (same column)
                    KeyEvent.KEYCODE_DPAD_DOWN -> { if (p + cols < items.size) false else if (p / cols < (items.size - 1) / cols) { moveTo(items.size - 1); true } else { wrapGrid(p % cols); true } }
                    // the first row: ▲ goes up to the sort button only on a new press (holding ▲ stops on the posters)
                    KeyEvent.KEYCODE_DPAD_UP -> { if (p - cols >= 0) false else { if (e.repeatCount == 0) { sortCol = p % cols; findViewById<View>(R.id.vodSort).requestFocus() }; true } }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { if (p % cols < cols - 1 && p + 1 < items.size) false else true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> { if (p % cols > 0) false else { focusCats(); true } }
                    KeyEvent.KEYCODE_MENU -> { sortDialog(); true }
                    else -> false
                }
            }
            return h
        }
        override fun onBindViewHolder(h: H, i: Int) {
            val it = items[i]
            if (h.itemViewType == 1) { bindWide(h, it); return }
            // a poster reused for another title starts at its normal size (one left enlarged overlapped its neighbours)
            if (!h.itemView.isFocused) { h.itemView.animate().cancel(); h.itemView.scaleX = 1f; h.itemView.scaleY = 1f }
            h.name.text = (if (isFav(it.id)) "★ " else "") + Vod.shown(it.name)
            h.rating.text = VodInfo.rating(it.rating)
            h.rating.visibility = if (h.rating.text.isEmpty()) View.GONE else View.VISIBLE
            if (it.poster.isEmpty()) h.poster.setImageResource(R.drawable.banner) else h.poster.load(it.poster) { size(pw, ph); error(R.drawable.banner) }
            val key = (if (series) "e" else "m") + it.id
            val r = resumeOf[key]; val pos = r?.get(0) ?: 0L; val dur = r?.get(1) ?: 0L
            // where it stopped and how much is left, easy to see from the sofa (owner, 1 Dec 2026)
            val upNext = series && current == RESUME && pos <= 0
            val fin = upNext && Resume.entry(key)?.optBoolean("fin") == true
            val show = (pos > 0 && (!series || current == RESUME)) || upNext
            h.progress.visibility = if (show) View.VISIBLE else View.GONE
            h.progress.progress = if (dur > 0) (pos * 1000 / dur).toInt().coerceIn(30, 1000) else 0
            val leftMin = if (dur > pos) ((dur - pos) / 60_000).coerceAtLeast(1) else 0
            // Continue watching: the episode and what is left, in a clear box ("S2 E5 · 32 min left")
            val ep = if (current == RESUME) Regex("S\\d+\\s*E\\d+").find(it.name)?.value else null
            h.left.text = if (!show) "" else if (upNext) (if (fin) "✓  " + (ep ?: "") + " watched\n▶  Next episode" else "▶  Up next" + (ep?.let { e -> " · $e" } ?: ""))
                else (ep?.let { e -> "$e  ·  " } ?: "") + (if (dur <= 0) fmtMin(pos / 60_000) + " watched" else fmtMin(leftMin) + " left")
            // a finished one / the next one: a solid green pill, the poster a little dimmed, a full green line (owner, 2 Dec 2026)
            h.left.setBackgroundResource(if (upNext) R.drawable.tm_pill_next else R.drawable.tm_pill)
            h.left.textSize = if (upNext) 13f else 12f
            h.poster.alpha = if (fin) 0.7f else 1f
            if (upNext) { h.progress.visibility = if (fin) View.VISIBLE else View.GONE; h.progress.progress = 1000
                h.progress.progressTintList = android.content.res.ColorStateList.valueOf(0xFF22C55E.toInt()) }
            else h.progress.progressTintList = null
            h.left.visibility = if (show) View.VISIBLE else View.GONE
            h.shade.visibility = h.left.visibility
        }
    }
}
