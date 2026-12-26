package com.saudi.privatevault

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The study book: a place to read a question bank on the web and keep what matters from it.
 *
 * The page you were last on comes back when you return, signed in as you left it. Highlight a
 * question, press Capture, write your own explanation under it in your own words, and it becomes a
 * page of your book — filed by itself under the subject it is about.
 *
 * The book reads one page at a time, and where a page is about something the app can show you
 * flying — a stall, a steep turn, a short field landing — it offers the animated maneuver and the
 * handbook to go with it, so the explanation is never only words.
 */
class StudyBookActivity : BaseActivity(), PenHost {
    override val alwaysDark = true

    private lateinit var web: WebView
    private val VIDEO_URL = Regex("\\.(mp4|m4v|webm|mov|m3u8|mpd)(\\?|$)|/videos?/|vimeo|wistia|brightcove|kaltura|jwplayer|mediadelivery|bunnycdn", RegexOption.IGNORE_CASE)
    private lateinit var clipper: ClipFrame
    /** All of the screen: the page under it, and the bar, the pens and the captured question floating over it. */
    private lateinit var stage: android.widget.FrameLayout
    private lateinit var ink: BankInk
    private lateinit var pens: PenCase
    private lateinit var dock: Dock
    private lateinit var panel: LinearLayout
    private lateinit var got: LinearLayout
    private lateinit var clipBox: LinearLayout
    private lateinit var note: AnnotatedPageView
    private lateinit var where: TextView
    private lateinit var known: TextView
    /** The picture taken for the page being written, if one has been taken. */
    private var clipFile: String? = null
    /** Every figure and table found on the page and copied off it. */
    private val figures = ArrayList<String>()
    /** For each picture kept, the place of its figure in the page's reading order. */
    private val figAt = HashMap<String, Int>()
    /** What was read off the page, in the shape the page had it in. */
    private var pending: JSONObject? = null
    private lateinit var question: EditText
    private lateinit var mine: EditText
    private val prefs by lazy { VaultLock.prefs(this) }
    private fun dp(v: Int) = EfbUi.dp(this, v)

    /** The phone's own back steps back through the page, and leaves once there is nowhere back to. */
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when {
            pens.active -> penning(false)
            panel.visibility == View.VISIBLE -> showPanel(false)
            else -> stepBack { super.onBackPressed() }
        }
    }

    /**
     * One step back inside the bank: an open figure viewer is closed first (it floats over the
     * question page and is not a page of its own, so the page's history can't close it), then the
     * page's history; only when there is neither does [atStart] run.
     */
    private fun stepBack(atStart: () -> Unit) {
        web.evaluateJavascript(backCloseJs) { r ->
            if (unJs(r) == "closed") return@evaluateJavascript
            if (web.canGoBack()) web.goBack() else atStart()
        }
    }

    // The page rests while the book or another screen is in front of it, and is let go when the
    // study book closes, instead of each visit leaving one more page running in memory.
    override fun onResume() { super.onResume(); if (::web.isInitialized) web.onResume() }
    override fun onPause() { wordPop?.dismiss(); restWait.removeCallbacksAndMessages(null); if (::web.isInitialized) web.onPause(); super.onPause() }
    override fun onDestroy() {
        if (::web.isInitialized) try {
            web.stopLoading(); (web.parent as? android.view.ViewGroup)?.removeView(web); web.destroy()
        } catch (e: Exception) { }
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = 0xFF0C0F14.toInt()
        window.navigationBarColor = 0xFF0C0F14.toInt()
        stage = android.widget.FrameLayout(this).apply { setBackgroundColor(BACK); layoutDirection = View.LAYOUT_DIRECTION_LTR }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        stage.addView(root, android.widget.FrameLayout.LayoutParams(-1, -1))
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(7), dp(10), dp(7)) }
        // The arrow leaves the study book. The bank opens an image viewer as another page in its own
        // history, so a back button that only steps back through that history can never get out
        // of it — which is what happened. Stepping back inside the page has its own button.
        head.addView(round(R.drawable.ic_back, "Leave the study book") { finish() }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(8) })
        head.addView(round(R.drawable.ic_undo, "Back one page") {
            // Never leaves the study book: that is what the arrow is for.
            stepBack { Toast.makeText(this, "Nothing to go back to. The arrow leaves the study book", Toast.LENGTH_SHORT).show() }
        }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(14) })
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(EfbUi.text(this, "Study Book", 17f, -1, bold = true))
        where = EfbUi.text(this, "", 12.5f, DIM).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; visibility = View.GONE }
        names.addView(where)
        head.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        known = EfbUi.text(this, "", 12.5f, 0xFFC3CBD6.toInt(), bold = true).apply { background = rounded(CHIP, 15); setPadding(dp(12), dp(6), dp(12), dp(7)); visibility = View.GONE }
        head.addView(known, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })
        arabic = round(R.drawable.ic_translate, "Arabic of the word under the pen") { translating(!prefs.getBoolean("sb_translate", false), say = true) }
        head.addView(arabic, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(8) })
        head.addView(round(R.drawable.ic_globe, "Open another page") { askSite() }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(8) })
        head.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = pressable(CHIP, 21); setPadding(dp(16), 0, dp(18), 0); contentDescription = "Read the book"
            addView(android.widget.ImageView(context).apply { setImageResource(R.drawable.ic_home_study); imageTintList = android.content.res.ColorStateList.valueOf(0xFFA98BFF.toInt()) }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(9) })
            addView(EfbUi.text(context, "Book", 14.5f, -1, bold = true)); setOnClickListener { readBook() }
        }, LinearLayout.LayoutParams(-2, dp(42)))
        root.addView(head)

        clipper = ClipFrame(this)
        web = WebView(this)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true); builtInZoomControls = true; displayZoomControls = false
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.webViewClient = object : WebViewClient() {
            // An address of "…/undefined" is the bank's own script going wrong, never a page.
            // Every video request the page makes is noted, so a player's file can be found and fetched.
            override fun shouldInterceptRequest(v: WebView?, req: android.webkit.WebResourceRequest?): android.webkit.WebResourceResponse? {
                val u = req?.url?.toString() ?: return null
                if (VIDEO_URL.containsMatchIn(u))
                    synchronized(mediaSeen) { if (u !in mediaSeen) mediaSeen.add(u) }
                return null
            }
            override fun shouldOverrideUrlLoading(v: WebView?, req: android.webkit.WebResourceRequest?): Boolean {
                val u = req?.url?.toString() ?: return false
                if (u.endsWith("/undefined")) return true
                return false
            }
            // The page's drawing process ran out of memory or died (the bank's question list is
            // nearly two thousand pictures). Unanswered, Android closes the whole app with it; so
            // the screen is opened again on the page it was on.
            override fun onRenderProcessGone(v: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                try { (v?.parent as? android.view.ViewGroup)?.removeView(v); v?.destroy() } catch (e: Exception) { }
                if (!isFinishing) {
                    Toast.makeText(this@StudyBookActivity, "The page ran out of memory — opening it again", Toast.LENGTH_SHORT).show()
                    intent.removeExtra(EXTRA_GRAB_URL)
                    recreate()
                }
                return true
            }
            override fun onScaleChanged(v: WebView?, old: Float, now: Float) { if (::ink.isInitialized) ink.follow() }
            override fun onPageFinished(v: WebView?, url: String?) {
                if (!url.isNullOrEmpty()) prefs.edit().putString("study_last_url", url).apply()
                // The sign-in typed on this site is remembered, and the login form filled with it.
                web.evaluateJavascript(SitePasswords.hookJs(SitePasswords.load(this@StudyBookActivity, url)), null)
                web.postDelayed({ if (!isDestroyed) look() }, 300)
                web.postDelayed({ if (!isDestroyed) { readList(); look() } }, 1200)
            }
        }
        web.addJavascriptInterface(SitePasswords.Bridge(applicationContext, web), "SbLogin")
        clipper.addView(web, android.widget.FrameLayout.LayoutParams(-1, -1))
        clipper.outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(18).toFloat()) }
        clipper.clipToOutline = true; clipper.setBackgroundColor(-1)
        root.addView(clipper, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(dp(10), 0, dp(10), dp(10)) })
        ink = BankInk(this, clipper, web)
        // The pen resting over a word brings its Arabic; so does a long press, where there is no pen.
        web.setOnHoverListener { _, e ->
            if (e.getToolType(0) == android.view.MotionEvent.TOOL_TYPE_STYLUS && prefs.getBoolean("sb_translate", false)) penOver(e)
            false
        }
        web.setOnLongClickListener { if (prefs.getBoolean("sb_translate", false)) { askWord(pressAt[0], pressAt[1], pressAt[2], pressAt[3]) { }; true } else false }
        // After a touch the page may be another question.
        web.setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) { pressAt = floatArrayOf(e.x, e.y, e.rawX, e.rawY); restWait.removeCallbacksAndMessages(null) }
            if (e.actionMasked == android.view.MotionEvent.ACTION_UP) for (t in longArrayOf(500, 1500, 3500)) { web.removeCallbacks(lookSoon[t]!!); web.postDelayed(lookSoon[t]!!, t) }; false }

        buildPanel()
        dock = Dock(); stage.addView(dock, android.widget.FrameLayout.LayoutParams(-2, dp(62), Gravity.TOP or Gravity.LEFT))
        pens = PenCase(this, stage, ink.sheet, "bank_").apply {
            under = root
            clear = { android.graphics.Rect(0, clipper.top, if (panelShown() && wide()) panel.width + dp(10) else 0, if (panelShown() && !wide()) panel.height + dp(10) else 0) }
            onDone = { penning(false) }
            onDocked = { stage.post { placeDock() } }
            keep { ink.changed() }
        }
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) stage.post { placeDock() } }
        val outer = android.widget.FrameLayout(this).apply { setBackgroundColor(BACK); addView(stage, android.widget.FrameLayout.LayoutParams(-1, -1)) }
        setContentView(outer)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(outer) { _, ins ->
            val bars = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            // While something is typed about the question, its card stands on the keyboard.
            val keys = (ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom - bars.bottom).coerceAtLeast(0)
            outer.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            (panel.layoutParams as android.widget.FrameLayout.LayoutParams).let { if (it.bottomMargin != keys + dp(10)) { it.bottomMargin = keys + dp(10); panel.layoutParams = it } }
            ins
        }
        translating(prefs.getBoolean("sb_translate", false), say = false)
        web.loadUrl(prefs.getString("study_last_url", HOME) ?: HOME)
        // Sent here from the book to save a video for watching offline: fetched in the background
        // with the signed-in session this screen holds.
        intent.getIntExtra(EXTRA_GOTO, 0).let { if (it > 0) Toast.makeText(this, "Opening question $it. If the site asks, sign in and open your session first.", Toast.LENGTH_LONG).show() }
        intent.getStringExtra(EXTRA_GRAB_URL)?.let { u ->
            val n = intent.getStringExtra(EXTRA_GRAB_NAME) ?: "Video.mp4"
            Toast.makeText(this, "📥 Saving the video for offline… (about 30 s)", Toast.LENGTH_LONG).show()
            web.postDelayed({ fetchVideo(u, n) }, 2500)
        }
    }

    /** The site's own list of the session's questions, as last read: which are in the book is told against it. */
    private var list: PrepGaps.Listing? = null

    /** Reads that list off the page, and goes to the question this screen was opened for once the list is there. */
    private fun readList() {
        web.evaluateJavascript(PrepGaps.JS) { raw ->
            val now = try { PrepGaps.listing(JSONObject(unJs(raw))) } catch (e: Exception) { null } ?: return@evaluateJavascript
            val src = android.net.Uri.parse(web.url ?: "").let { (it.host.orEmpty() + it.path.orEmpty()).trimEnd('/') }
            val l = PrepGaps.Listing(now.of, now.ids, src)
            val same = list?.let { it.of == l.of && it.src == l.src && it.ids == l.ids } == true
            list = l
            if (!same) { val app = applicationContext; Thread { PrepStore.listed(app, l) }.start() }
            val asked = intent.getIntExtra(EXTRA_GOTO, 0); if (asked < 1) return@evaluateJavascript
            // Where the bank's code of it is known, its number in the list as it is now, in case the session is another one.
            val n = l.ids.indexOf(intent.getStringExtra(EXTRA_GOTO_ID).orEmpty().ifEmpty { "-" }).let { if (it >= 0) it + 1 else asked }; intent.removeExtra(EXTRA_GOTO)
            web.evaluateJavascript(PrepGaps.goJs(n)) { r ->
                Toast.makeText(this, if (unJs(r) == "gone") "Question $n" else "Question $n is not in this session's list", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun box(hint: String, ink: Int) = EditText(this).apply {
        this.hint = hint
        textSize = 13.5f
        setTextColor(ink); setHintTextColor(0xFF6E7681.toInt())
        background = rounded(CELL, 14)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        gravity = Gravity.TOP or Gravity.START
        inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    }

    /**
     * A figure or a table cannot be highlighted: selecting text leaves the picture behind, and the
     * light-gun signal table, the airspace diagram and every chart excerpt are exactly the things
     * worth keeping. So they are taken as a picture instead — frame the part of the page that
     * matters by dragging a box over it, and that rectangle is cut out and kept with the note.
     */
    private fun startClip() {
        clipper.arm { l, t, w, h -> takeClip(l, t, w, h) }
    }

    private fun takeClip(l: Int, t: Int, w: Int, h: Int) {
        if (w < 24 || h < 24) { Toast.makeText(this, "Too small — drag a bigger box", Toast.LENGTH_SHORT).show(); return }
        try {
            val full = pageShot() ?: run { Toast.makeText(this, "Could not take that picture", Toast.LENGTH_SHORT).show(); return }
            val x = l.coerceIn(0, full.width - 1)
            val y = t.coerceIn(0, full.height - 1)
            val cw = w.coerceAtMost(full.width - x)
            val ch = h.coerceAtMost(full.height - y)
            val cut = android.graphics.Bitmap.createBitmap(full, x, y, cw, ch)
            full.recycle()
            val dir = java.io.File(filesDir, "studybook")
            dir.mkdirs()
            val out = java.io.File(dir, "clip_" + System.currentTimeMillis() + ".png")
            out.outputStream().use { cut.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            cut.recycle()
            confirmClip(out)
        } catch (e: Throwable) {
            Toast.makeText(this, "Could not take that picture", Toast.LENGTH_SHORT).show()
        }
    }

    /** Where each figure of this capture came from, so one figure is not kept twice. */
    private val keptSrc = HashSet<String>()

    private fun dropFigures() {
        for (n in figures) java.io.File(java.io.File(filesDir, "studybook"), n).delete()
        figures.clear(); figAt.clear()
        synchronized(keptSrc) { keptSrc.clear() }
    }

    /** The cut shown at the size it really is, to keep or to take again. */
    private fun confirmClip(out: java.io.File) {
        val bmp = android.graphics.BitmapFactory.decodeFile(out.path)
        if (bmp == null) { out.delete(); Toast.makeText(this, "Could not take that picture", Toast.LENGTH_SHORT).show(); return }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(EfbUi.BG); setPadding(dp(14), dp(14), dp(14), dp(4))
        }
        box.addView(EfbUi.text(this, "%d × %d".format(bmp.width, bmp.height), 11.5f, 0xFF8E9BA8.toInt()))
        box.addView(android.widget.ImageView(this).apply {
            setImageBitmap(bmp)
            adjustViewBounds = true
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            background = EfbUi.cardBg(this@StudyBookActivity, 0xFFFFFFFF.toInt(), 8)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        MaterialAlertDialogBuilder(this).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Keep it") { _, _ ->
                clipFile?.let { old -> java.io.File(java.io.File(filesDir, "studybook"), old).delete() }
                clipFile = out.name
                showClip()
            }
            .setNeutralButton("Try again") { _, _ -> out.delete(); startClip() }
            .setNegativeButton(R.string.cancel) { _, _ -> out.delete() }
            .show()
    }

    /** The picture waiting to go onto the page, with the way to drop it again. */
    private fun showClip() {
        clipBox.removeAllViews()
        val name = clipFile ?: return
        val f = java.io.File(java.io.File(filesDir, "studybook"), name)
        if (!f.exists()) { clipFile = null; return }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(CELL, 14); setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(EfbUi.text(this, "Figure for this page", 13f, DIM, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(small(R.drawable.ic_close, "Drop the figure") { f.delete(); clipFile = null; showClip() }, LinearLayout.LayoutParams(dp(34), dp(34)))
        row.addView(head)
        row.addView(android.widget.ImageView(this).apply {
            setImageBitmap(android.graphics.BitmapFactory.decodeFile(f.path))
            adjustViewBounds = true
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            background = EfbUi.cardBg(this@StudyBookActivity, 0xFFFFFFFF.toInt(), 6)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            maxHeight = dp(150)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        clipBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        showPanel(true)
    }

    /**
     * The page read as it stands, with nothing to highlight first. Whatever is selected is used if
     * anything is; otherwise the whole page is taken, and either way it is read into its own shape
     * — a question with its choices and its answer, or a passage of the book — so the book can set
     * it out properly instead of keeping a block of prose.
     */
    private fun capture() {
        if (shooting) return
        busy(true); Glass.closePop(stage); if (pens.active) penning(false)
        // What is written on the page is taken first: reading the page opens the other choices, and moves it.
        shootInk { read() }
    }

    private fun read() {
        // The page is asked for two things at once: everything it says, and where every picture,
        // table, drawing and chart on it sits. Nothing has to be highlighted and no box has to be
        // dragged — a lesson page is taken whole, the words read into their shape and every figure
        // on it copied off it as it stands.
        val js = """(function(){
            // Tables are NOT skipped. This bank lays the question, its choices and the answer's
            // explanation inside tables, so walking past every table threw away the very thing
            // being captured and left only the numbers down the side of the page.
            var SKIP = {script:1,style:1,button:1,input:1,select:1,textarea:1,noscript:1,svg:1};
            var JUNK = {'Back':1,'Forward':1,'Contents':1,'Print':1,'Done':1,'Hide':1,'Next':1,'Previous':1,
                        'Grade':1,'Discard':1,'Pause':1,'Calculator':1,'Question Properties':1,'Image Viewer':1,
                        'Session Tools':1,'Tools':1,'Session':1,'Mark For Review':1,'How Can We Help?':1,
                        'Main Page':1,'Personal Classroom':1,'Logout':1,'Question Filters':1,'Unanswered':1,
                        'Marked':1,'Incorrect':1,'No filters enabled':1,'Study Session':1,'Questions:':1,
                        'Correct First Try':1,'Currently Correct':1,'Contact Gleim':1,'Opens in new window':1,
                        'Skip to Main Content':1,'eBook':1,'Private Pilot':1,'Study Unit':1,'Subunit':1,
                        'ACS Code:':1,'Question':1,'Study Session':1,'Image Viewer':1,
                        'Privacy Policy':1,'Loading complete':1,'Continue':1,'Please click continue to open the image viewer.':1,'Employment':1,'Terms and Conditions of Service':1};
            var out = [];
            var pts = [];
            // A table of figures is kept as a table — its rows and cells as words — not as a picture
            // of the screen. A picture of it had to be cut from wherever the page happened to be
            // scrolled to, and came back as the wrong part of the page or a blank box.
            function tbl(t){
                var rows = [], wide = 0;
                for (var r = 0; r < t.rows.length && rows.length < 40; r++){
                    var cs = t.rows[r].cells, row = [];
                    for (var c = 0; c < cs.length && c < 12; c++){
                        var cell = cs[c];
                        var tx = (cell.innerText || '').replace(/\s+/g, ' ').trim();
                        var st = window.getComputedStyle ? window.getComputedStyle(cell) : null;
                        var u = /underline/.test(st ? st.textDecorationLine || st.textDecoration || '' : '') ||
                                !!cell.querySelector('u') || (st && parseFloat(st.borderTopWidth) > 0 && st.borderTopStyle !== 'none');
                        row.push({ t: tx, s: cell.colSpan || 1, u: u ? 1 : 0, b: (cell.tagName.toLowerCase() === 'th' || (st && +st.fontWeight >= 600)) ? 1 : 0 });
                    }
                    var any = false; for (var c = 0; c < row.length; c++) if (row[c].t) any = true;
                    if (!any) continue;
                    rows.push(row);
                    out.push(row.map(function(x){ return x.t; }).join(' ').trim());
                }
                return rows;
            }
            // Only what the page actually shows: a bank's page carries directions, skip links,
            // spacers and an index of every question in it, none of it ever on the screen.
            function shown(el){
                if (!el.getClientRects || el.getClientRects().length === 0) return false;
                if (el.getAttribute && el.getAttribute('aria-hidden') === 'true') return false;
                var st = window.getComputedStyle ? window.getComputedStyle(el) : null;
                if (!st) return true;
                if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                return true;
            }
            // A point keeps three things: how deep it sits, its marker, and its words. The depth
            // is what the book needs to set it out as a book does — the marker alone, flattened to
            // the left margin, reads as a jumble of letters and numbers with no shape to it.
            function push(t, depth, marker){
                t = (t || '').replace(/\s+/g, ' ').replace(/\s*\|\s*/g, ' ').trim();
                if (!t || JUNK[t]) return;
                if (/^(Copyright|Terms and Conditions|Phone:|Fax:|Elapsed Time|Average Time|©)/.test(t)) return;
                if (/^\(?\d{3}\)?[ -]?\d{3}-\d{4}$/.test(t)) return;
                if (/^Source(\s+\d+)+$/.test(t)) return;
                if (/^\d+\s*\(\d+\.\d+\.\d+\)$/.test(t)) return;
                if (t.length < 2) return;
                pts.push({ d: depth || 0, m: marker || '', t: t });
                out.push((marker ? marker + ' ' : '') + t);
            }
            // A list keeps its shape: 1. then a. then i., each one step in, as the book prints it.
            function mark(depth, n){
                if (depth === 0) return n + '.';
                if (depth === 1) return String.fromCharCode(96 + ((n - 1) % 26) + 1) + '.';
                var r = ['i','ii','iii','iv','v','vi','vii','viii','ix','x'];
                return (r[n - 1] || n) + '.';
            }

            function list(el, depth){
                var ordered = el.tagName.toLowerCase() === 'ol';
                // A long list whose items are bare numbers is the index of the bank's questions
                // running down the side of the page, not anything the lesson says.
                var kids = 0, bare = 0;
                for (var q = 0; q < el.children.length; q++){
                    var li0 = el.children[q];
                    if (li0.tagName.toLowerCase() !== 'li') continue;
                    kids++;
                    var t0 = (li0.innerText || '').trim();
                    if (t0.length <= 6 && /^[\d.\s()]*$/.test(t0)) bare++;
                }
                if (kids >= 12 && bare * 2 >= kids) return;
                var n = 1;
                for (var i = 0; i < el.children.length; i++){
                    var li = el.children[i];
                    if (li.tagName.toLowerCase() !== 'li' || !shown(li)) continue;
                    // A point is read in the order the page has it: its words, a figure or a table
                    // where the page puts one, and whatever words follow it, carried on one step in.
                    // Gathering the words of the point first and leaving the rest for later is what
                    // sent every figure inside a point to the end of the page.
                    var m = ordered ? mark(depth, n++) : '\u2022', used = false, own = '';
                    var flush = function(){
                        if (own.replace(/\s+/g, '').length > 0){ push(own, used ? depth + 1 : depth, used ? '' : m); used = true; }
                        own = '';
                    };
                    var inl = function(node){
                        for (var k = 0; k < node.childNodes.length; k++){
                            var c = node.childNodes[k];
                            if (c.nodeType === 3){ own += c.textContent; continue; }
                            if (c.nodeType !== 1) continue;
                            var ct = c.tagName.toLowerCase();
                            if (SKIP[ct] && ct !== 'svg') continue;
                            if (c.getAttribute('data-sb-k') !== null){
                                flush(); used = true;
                                pts.push({ f: +c.getAttribute('data-sb-k') });
                                if (ct === 'img' || ct === 'svg' || ct === 'canvas' || ct === 'table') continue;
                            }
                            if (!shown(c)) continue;
                            if (ct === 'ol' || ct === 'ul'){ flush(); used = true; list(c, depth + 1); continue; }
                            if (ct === 'svg') continue;
                            if (ct === 'table'){
                                flush(); used = true;
                                if (dataTable(c)){ pts.push({ tb: tbl(c) }); continue; }
                                // A table that only lays the page out is read a row to a line.
                                for (var r = 0; r < (c.rows ? c.rows.length : 0); r++){
                                    var row = c.rows[r];
                                    var inr = row.querySelectorAll('[data-sb-k]');
                                    var rls = rowLines(row);
                                    for (var q2 = 0; q2 < rls.length; q2++) if (rls[q2]) push(rls[q2], depth + 1, '');
                                    for (var q = 0; q < inr.length; q++) pts.push({ f: +inr[q].getAttribute('data-sb-k') });
                                }
                                continue;
                            }
                            if (c.querySelector && c.querySelector('[data-sb-k],ol,ul,table')){
                                var blk = /^(div|p|center|section|figure|blockquote|h\d)$/.test(ct);
                                if (blk) flush();
                                inl(c);
                                if (blk) flush();
                            } else {
                                var blk2 = /^(div|p|center|section|figure|blockquote|h\d|br)$/.test(ct);
                                if (blk2) flush();
                                own += ' ' + (c.innerText || '') + ' ';
                                if (blk2 && used) flush();
                            }
                        }
                    };
                    inl(li);
                    flush();
                }
            }
            function dataTable(t){
                if (t.querySelector('table,input,button,select,textarea,iframe,form')) return false;
                var rows = t.rows ? t.rows.length : 0;
                if (rows < 3) return false;
                // A grid, not a box of prose: three columns across as well as three rows down, and short
                // entries in them. The box a question and its choices sit in is two columns of paragraphs,
                // and it belongs in the words, not in the pictures.
                var cols = 0, cells = t.querySelectorAll('td,th'), total = 0;
                for (var i = 0; i < rows; i++) if (t.rows[i].cells.length > cols) cols = t.rows[i].cells.length;
                if (cols < 3 || cells.length < 9) return false;
                for (var i = 0; i < cells.length; i++) total += (cells[i].innerText || '').length;
                if (total / cells.length > 90) return false;
                var im = t.querySelectorAll('img');
                for (var i = 0; i < im.length; i++){
                    var ir = im[i].getBoundingClientRect();
                    if (ir.width > 120 || ir.height > 90) return false;
                }
                return true;
            }
            // A row whose cells each hold a column of lines (the bank writes a worked schedule as
            // "Empty weight / Pilot / Fuel / Oil" in one cell and their figures in the next) is read
            // across, line by line, so each item keeps its own figures instead of running together.
            function rowLines(row){
                // A row holding the choices themselves: each choice and each reason keeps the line it has on the page.
                var own = (row.innerText || '').split(/\n/).map(function(x){ return x.replace(/\s+/g, ' ').trim(); }).filter(function(x){ return x.length > 0; });
                if (own.filter(function(x){ return /^[A-E][.)](\s|$)/.test(x); }).length > 1){
                    var kept = [];
                    for (var i = 0; i < own.length; i++){
                        if (!kept.length || /^[A-E][.)](\s|$)/.test(own[i]) || /^Answer\s*\([A-E]\)\s*is/i.test(own[i])) kept.push(own[i]);
                        else kept[kept.length - 1] += ' ' + own[i];
                    }
                    return kept;
                }
                var cs = row.cells || [], cols = [], n = 0;
                for (var i = 0; i < cs.length; i++){
                    var ls = (cs[i].innerText || '').split(/\n/).map(function(x){ return x.replace(/\s+/g, ' ').trim(); })
                        .filter(function(x){ return x.length > 0; });
                    cols.push(ls); if (ls.length > n) n = ls.length;
                }
                var full = 0; for (var i = 0; i < cols.length; i++) if (cols[i].length === n) full++;
                if (n < 2 || full < 2) return [(row.innerText || '').replace(/\s+/g, ' ').trim()];
                var res = [];
                for (var k = 0; k < n; k++){
                    var bits = [];
                    for (var i = 0; i < cols.length; i++){
                        var c = cols[i];
                        var v = c.length === n ? c[k] : (k === 0 ? c.join(' ') : '');
                        if (v) bits.push(v);
                    }
                    if (bits.length) res.push(bits.join('   '));
                }
                return res;
            }
            function walk(el){
                var tag = el.tagName ? el.tagName.toLowerCase() : '';
                // A figure is a place in the reading: marked where it stands, between the words.
                if (el.getAttribute && el.getAttribute('data-sb-k') !== null){
                    pts.push({ f: +el.getAttribute('data-sb-k') });
                    if (tag === 'img' || tag === 'svg' || tag === 'canvas' || tag === 'table') return;
                }
                if (SKIP[tag]) return;
                // A table of data is kept as a picture, so its text is not written out as well.
                if (tag === 'table' && dataTable(el)){ pts.push({ tb: tbl(el) }); return; }
                // A row of a table is one line. This bank writes a choice as two cells — "A." in
                // one and its words in the next — and a question as "Question: 10" in one cell and
                // the question in another. Read cell by cell they fall onto separate lines and
                // stop being a choice or a question at all; read row by row they read as written.
                // A row holding a table of figures (a question's weights and moments) is read with the
                // table a row to a line, not run together into one line of numbers.
                if (tag === 'tr' && el.querySelector('table')){
                    var inTb = el.querySelectorAll('table'), hasData = false;
                    for (var q = 0; q < inTb.length; q++) if (dataTable(inTb[q])) { hasData = true; break; }
                    if (hasData){
                        var cur = '';
                        var seg = function(n){
                            for (var k = 0; k < n.childNodes.length; k++){
                                var c = n.childNodes[k];
                                if (c.nodeType === 3){ cur += c.textContent; continue; }
                                if (c.nodeType !== 1) continue;
                                var ct = c.tagName.toLowerCase();
                                if (SKIP[ct] || !shown(c)) continue;
                                if (ct === 'table' && dataTable(c)){
                                    push(cur, 0, ''); cur = '';
                                    for (var r = 0; r < c.rows.length; r++){
                                        var cs = c.rows[r].cells, bits = [];
                                        for (var z = 0; z < cs.length; z++){ var tx = (cs[z].innerText || '').replace(/\s+/g, ' ').trim(); if (tx) bits.push(tx); }
                                        if (bits.length) push(bits.join('   '), 0, '');
                                    }
                                    continue;
                                }
                                if (c.querySelector('table')){ var blk = /^(div|p|center|table|tbody|tr)$/.test(ct); if (blk) { push(cur, 0, ''); cur = ''; } seg(c); if (blk) { push(cur, 0, ''); cur = ''; } }
                                else cur += ' ' + (c.innerText || '') + ' ';
                            }
                        };
                        seg(el); push(cur, 0, '');
                        var inr2 = el.querySelectorAll('[data-sb-k]');
                        for (var q = 0; q < inr2.length; q++) pts.push({ f: +inr2[q].getAttribute('data-sb-k') });
                        return;
                    }
                }
                if (tag === 'tr'){
                    var rt = (el.innerText || '').replace(/\s+/g, ' ').trim();
                    if (rt.length > 0 && rt.length < 600){
                        var rls = rowLines(el);
                        for (var q = 0; q < rls.length; q++) push(rls[q], 0, '');
                        var inr = el.querySelectorAll ? el.querySelectorAll('[data-sb-k]') : [];
                        for (var q = 0; q < inr.length; q++) pts.push({ f: +inr[q].getAttribute('data-sb-k') });
                        return;
                    }
                }
                if (!shown(el)) return;
                if (out.length > 500) return;
                // The list of every question in the bank sits beside the lesson, each entry
                // reading "5 (3.7.69)" on the screen and "Source 3 7 69" in the text behind it.
                //
                // Counting those marks alone is not enough to call a box the index: the box that
                // holds the lesson holds the list beside it too, so counting threw the question
                // away along with the index and left only the heading above them. A box is the
                // index only when it is almost nothing else — when its marks account for very
                // nearly all of its text.
                if (el.children && el.children.length > 0){
                    var it = el.innerText || '';
                    if (it.length < 20000){
                        var marks = (it.match(/\(\d+\.\d+\.\d+\)/g) || []).length +
                                    (it.match(/Source\s+\d+\s+\d+\s+\d+/g) || []).length;
                        if (marks >= 6 && it.length / marks < 25) return;
                    }
                }
                if (tag === 'ol' || tag === 'ul'){ list(el, 0); return; }
                if (!el.children || el.children.length === 0){ push(el.innerText || el.textContent, 0, ''); return; }
                for (var k = 0; k < el.childNodes.length; k++){
                    var c = el.childNodes[k];
                    if (c.nodeType === 3) push(c.textContent, 0, '');
                    else if (c.nodeType === 1) walk(c);
                }
            }

        // The figures of the page, in the order the page has them, by one rule shared by the text
        // reading and the picture taking, so the n-th figure in one is the n-th in the other.
        function sbFigs(){
            var all = document.querySelectorAll('img,svg,canvas');
            var list = [];
            for (var k = 0; k < all.length; k++){
                var e = all[k];
                if (!shown(e)) continue;
                var r = e.getBoundingClientRect();
                var tg = e.tagName.toLowerCase();
                if (tg === 'img'){
                    // The site's own word-mark and the furniture round the page are not figures.
                    var idn = ((e.currentSrc || e.src || '') + ' ' + (e.getAttribute('data-src') || '') + ' ' + (e.alt || '') + ' ' +
                               (typeof e.className === 'string' ? e.className : '') + ' ' + (e.id || '')).toLowerCase();
                    if (/logo|brand|masthead|sprite|icon|avatar|gleim\.(png|gif|svg|jpg)|header/.test(idn)) continue;
                    if (e.closest && e.closest('header,nav,footer')) continue;
                    // A wide, short strip is the site's banner — unless it is a figure's thumbnail,
                    // which sits by its caption ("Figure 38. Airplane Landing Distance Table").
                    var capd = false;
                    for (var up = e.parentElement, lv = 0; up && lv < 4; up = up.parentElement, lv++){
                        var ut = up.innerText || '';
                        if (ut.length < 300 && /(figure|fig\.|exhibit)\s*\d+/i.test(ut)) { capd = true; break; }
                    }
                    if (!capd && /(figure|fig\.|exhibit)\s*\d+/i.test((e.alt || '') + ' ' + (e.title || ''))) capd = true;
                    if (!capd && r.height < 120 && r.width / Math.max(1, r.height) > 2.4) continue;
                }
                if (tg === 'img' || tg === 'svg' || tg === 'canvas'){ if (r.width < 60 || r.height < 45) continue; }
                else if (r.width < 120 || r.height < 70) continue;
                if (tg === 'table' && !dataTable(e)) continue;
                list.push(e);
                if (list.length >= 12) break;
            }
            return list;
        }
            var FL = sbFigs();
            var olds = document.querySelectorAll('[data-sb-k]');
            for (var q = 0; q < olds.length; q++) olds[q].removeAttribute('data-sb-k');
            for (var q = 0; q < FL.length; q++) FL[q].setAttribute('data-sb-k', String(q));
            var sel = window.getSelection().toString();
            if (sel && sel.trim().length > 20) out.push(sel);
            else if (document.body) walk(document.body);

            // A table of data is a figure. A table used to lay the page out is not: this bank is
            // built out of those, and one of them wraps the toolbar and the top of the lesson —
            // which is the picture that kept coming back instead of the diagram.
            function dataTable(t){
                if (t.querySelector('table,input,button,select,textarea,iframe,form')) return false;
                var rows = t.rows ? t.rows.length : 0;
                if (rows < 3) return false;
                // A grid, not a box of prose: three columns across as well as three rows down, and short
                // entries in them. The box a question and its choices sit in is two columns of paragraphs,
                // and it belongs in the words, not in the pictures.
                var cols = 0, cells = t.querySelectorAll('td,th'), total = 0;
                for (var i = 0; i < rows; i++) if (t.rows[i].cells.length > cols) cols = t.rows[i].cells.length;
                if (cols < 3 || cells.length < 9) return false;
                for (var i = 0; i < cells.length; i++) total += (cells[i].innerText || '').length;
                if (total / cells.length > 90) return false;
                var im = t.querySelectorAll('img');
                for (var i = 0; i < im.length; i++){
                    var ir = im[i].getBoundingClientRect();
                    if (ir.width > 120 || ir.height > 90) return false;
                }
                return true;
            }
            // Which kind of page this is, asked of the page itself rather than guessed from its
            // words. A question is sat in a session, with its Mark For Review and its timer; a
            // lesson is a numbered section of the book, with Back, Forward, Contents and Print.
            var all = (document.body ? document.body.innerText : '') || '';
            var looksQa = /Mark For Review|Average Time Per Question|Answer\s*\(?[A-E]\)?\s*is\s*(correct|incorrect)|Question:\s*\d/i.test(all);
            var looksLesson = /eBook\s*[-–]\s*Contents|^\s*\d+\.\d+\s+[A-Z]/m.test(all);
            var kind = looksQa ? 'qa' : (looksLesson ? 'note' : '');
            var vw = window.innerWidth || 1, vh = window.innerHeight || 1;
            var sy = window.pageYOffset || document.documentElement.scrollTop || 0;
            // The page's own rendered text, kept beside the walked text. The walk gives a lesson
            // its numbering and its shape, which plain text has not got; plain text gives whatever
            // the walk's own rules have turned away. Whichever of the two actually holds the
            // question is the one used, instead of trusting either to be right every time.
            var res = { text: out.join('\n').slice(0, 20000), plain: all.slice(0, 20000),
                        pts: pts.slice(0, 400), kind: kind, vw: vw, vh: vh,
                        scrollY: sy, docH: Math.max(document.body.scrollHeight, document.documentElement.scrollHeight),
                        figs: [] };
            var els = document.querySelectorAll('img,table,svg,canvas');
            for (var i = 0; i < els.length; i++){
                var e = els[i];
                if (!shown(e)) continue;
                var r = e.getBoundingClientRect();
                if (r.width < 90 || r.height < 60) continue;
                if (e.tagName.toLowerCase() === 'table' && !dataTable(e)) continue;
                // Where it sits on the whole page, not just on the screen, so it can be scrolled to.
                res.figs.push({ x: r.left / vw, y: (r.top + sy), w: r.width / vw, h: r.height, ch: r.height / vh });
                if (res.figs.length >= 10) break;
            }
            return JSON.stringify(res);
        })()"""
        // Pictures further down a page are often not loaded until scrolled to, and until then they
        // have no size and no picture, so they were missed. They are all asked for first, and the
        // page read a moment later.
        val eager = """(function(){
            var im = document.querySelectorAll('img'); var n = 0;
            for (var i = 0; i < im.length; i++){
                var e = im[i];
                try { e.loading = 'eager'; } catch (x) {}
                var ds = e.getAttribute('data-src') || e.getAttribute('data-original') || e.getAttribute('data-lazy-src');
                if (ds && (!e.src || /data:|blank|placeholder|spacer/i.test(e.src))) { e.src = ds; n++; }
                if (!e.complete) n++;
            }
            return n;
        })()"""
        web.evaluateJavascript(eager) { loading ->
        val wait = if ((unJs(loading).toIntOrNull() ?: 0) > 0) 1500L else 0L
        web.postDelayed({
        web.evaluateJavascript(js) { raw ->
            val o = try { JSONObject(unJs(raw)) } catch (e: Exception) { null }
            val text = o?.optString("text").orEmpty()
            // The walk can turn a whole page away for the list of links beside it; its plain words are still there.
            if (text.isBlank() && o?.optString("plain").isNullOrBlank()) {
                Toast.makeText(this, "Nothing on this page to read", Toast.LENGTH_SHORT).show()
                busy(false); return@evaluateJavascript
            }
            // The page's own Copy / Share bar is left standing by a selection; put it away.
            web.evaluateJavascript("window.getSelection().removeAllRanges();", null)
            web.clearFocus()
            // A fresh capture starts with nothing of the last one still attached to it: without
            // this, taking one page and then another without keeping the first gave the second
            // page the first page's figures as well.
            dropFigures()
            val hint = o?.optString("kind").orEmpty()
            var parsed = StudyParse.parse(text, hint)
            // Whichever reading actually found the question and its choices is the one kept.
            fun choices(p: JSONObject) = p.optJSONArray("ch")?.length() ?: 0
            if (choices(parsed) < 2) {
                val plain = o?.optString("plain").orEmpty()
                if (plain.isNotBlank()) {
                    val alt = StudyParse.parse(plain, hint)
                    if (choices(alt) > choices(parsed)) parsed = alt
                }
            }
            synchronized(diag) { diag.setLength(0) }
            keepShape(parsed) {
            // A lesson keeps the shape the page had it in, each point with its depth and marker.
            if (parsed.optString("kind") != "qa") o?.optJSONArray("pts")?.let { parsed.put("plist", it) }
            pending = parsed
            question.setText(if (parsed.optString("kind") == "qa") InlineArt.dress(this, parsed.optString("q"), parsed.optJSONArray("inl"), question.textSize)
                else parsed.optString("head").ifEmpty { parsed.optString("q") })
            showPending()
            note("capture " + (web.url ?: "") + " figs=" + (o?.optJSONArray("figs")?.length() ?: 0) + " kind=" + hint)
            // What was read off the page, word for word, so a wrong question or choice can be traced to its cause.
            note("--- WALKED TEXT\n" + text.take(6000))
            note("--- PLAIN TEXT\n" + o?.optString("plain").orEmpty().take(6000))
            grabbing = true; blockedUrl = ""
            web.evaluateJavascript(hookJs, null)
            grabFigures(o) { n0 ->
              grabLinkedFigures { n1 ->
                grabbing = false
                web.evaluateJavascript(unhookJs, null)
                explainChoices(parsed) {
                val n = n0 + n1
                busy(false); showPending()
                Toast.makeText(this, StudyParse.describe(parsed) +
                    (if (n > 0) " · $n figure" + (if (n > 1) "s" else "") else ""),
                    Toast.LENGTH_LONG).show()
                }
              }
            }
            }
        }
        }, wait)
        }
    }

    /**
     * The figures a question only links to: "Figure 37", "Refer to Figure…", a link or button that
     * opens the figure in a viewer or another window, with no picture on the page itself. Each such
     * link is found and opened behind the scenes as the pilot would tap it: where it leads to an
     * address (a picture, or a page holding one), that address is fetched signed in and its largest
     * picture kept; where it opens a viewer in the page, the largest picture that appears is taken and
     * the viewer closed. Nothing needs tapping by hand.
     */
    private val linkFigJs = """(function(){
        var re = /(figure|fig\.|exhibit)\s*[0-9A-Z]*|^image viewer$/i;
        var out = [];
        var els = document.querySelectorAll('a,button,[onclick],[role=link],[role=button]');
        for (var i = 0; i < els.length && out.length < 6; i++){
            var e = els[i];
            if (!e.getClientRects || e.getClientRects().length === 0) continue;
            var t = (e.innerText || e.getAttribute('title') || e.getAttribute('aria-label') || '').trim();
            var h = e.getAttribute('href') || '';
            var oc = e.getAttribute('onclick') || '';
            var fig = (t.length < 40 && re.test(t)) || (t.length < 90 && /^(figure|fig\.|exhibit)\s*\d+/i.test(t)) || /\.(png|jpe?g|gif|webp)(\?|#|$)/i.test(h) || /fig|image|exhibit/i.test(h + ' ' + oc);
            if (!fig || /session tools/i.test(t)) continue;
            e.setAttribute('data-sb-fig', String(out.length));
            var abs = '';
            try { if (h && !/^javascript:/i.test(h) && h !== '#') abs = new URL(h, location.href).href; } catch (x) {}
            // The thumbnail inside the link, so the clear copy can be told from the site's furniture.
            // Only a link's own picture is a thumbnail; a button's picture is its icon.
            var th = '', ti = (e.tagName.toLowerCase() === 'a' && e.querySelector) ? e.querySelector('img') : null;
            if (ti){ try { th = new URL(ti.getAttribute('src') || ti.src, location.href).href; } catch (x) {} }
            out.push({ i: out.length, t: t.slice(0, 30), u: abs, th: th, fig: /(figure|fig\.|exhibit)\s*\d+/i.test(t + ' ' + (ti ? ti.alt : '')) });
        }
        return JSON.stringify(out);
    })()"""

    private fun clickFigJs(i: Int) = """(function(){
        var e = document.querySelector('[data-sb-fig="$i"]');
        if (!e) return '';
        // The window the tap opens is caught by the stand-in put in place for the whole capture.
        window.__sbOpened = '';
        try { e.click(); } catch (x) {}
        var got = window.__sbOpened || '';
        window.__sbOpened = '';
        return got;
    })()"""

    /**
     * The figure button: when a picture is open on the screen (the Image Viewer, a figure opened from
     * its link) it is taken whole at its full size, straight from the page; only when there is none is
     * the frame offered to draw round part of the screen.
     */
    private fun takeShownFigure() {
        val dir = java.io.File(filesDir, "studybook").apply { mkdirs() }
        web.evaluateJavascript(bigJs(0)) { braw ->
            val b = try { JSONObject(unJs(braw)) } catch (e: Exception) { null }
            if (b?.optBoolean("found") != true) { startClip(); return@evaluateJavascript }
            val bd = b.optString("data"); val bu = b.optString("url")
            lifecycleScope.launch {
                val name = withContext(Dispatchers.IO) { bestPicture(dir, 200 + figures.size, "", "", "", bd, bu) }
                if (name != null && name !in figures) { figures.add(name); showPending(); showPanel(true)
                    Toast.makeText(this@StudyBookActivity, "Figure taken, full size", Toast.LENGTH_SHORT).show() }
                else startClip()
            }
        }
    }

    private fun grabLinkedFigures(done: (Int) -> Unit) {
        val dir = java.io.File(filesDir, "studybook").apply { mkdirs() }
        web.evaluateJavascript(linkFigJs) { raw ->
            val arr0 = try { org.json.JSONArray(unJs(raw)) } catch (e: Exception) { org.json.JSONArray() }
            // The toolbar's Image Viewer opens the whole question page again, whose only picture is the
            // thumbnail: kept, it came back as a second, blurred copy of the figure. It is tried only
            // when the page names no figure of its own.
            val named = (0 until arr0.length()).any { arr0.optJSONObject(it)?.optBoolean("fig") == true }
            val arr = org.json.JSONArray()
            for (k in 0 until arr0.length()) {
                val o = arr0.optJSONObject(k) ?: continue
                if (named && !o.optBoolean("fig") && o.optString("t").trim().equals("Image Viewer", true)) continue
                arr.put(o)
            }
            note("figure links: " + arr.toString())
            if (arr.length() == 0) { done(0); return@evaluateJavascript }
            var made = 0
            fun step(k: Int) {
                if (k >= arr.length()) { done(made); return }
                val it = arr.optJSONObject(k) ?: run { step(k + 1); return }
                val thumb = it.optString("th")
                val named = it.optBoolean("fig")
                fun keep(link: String, bigData: String, bigUrl: String) {
                    lifecycleScope.launch {
                        val name = withContext(Dispatchers.IO) { bestPicture(dir, 100 + k, "", thumb, link, bigData, bigUrl, named) }
                        if (name != null && name !in figures) { figures.add(name); made++ }
                        step(k + 1)
                    }
                }
                val href = it.optString("u")
                if (href.startsWith("http")) { keep(href, "", ""); return }
                // Marked afresh each time: a figure that opened a page of its own came back to a
                // reloaded question page, without the marks put on the links before.
                web.evaluateJavascript(linkFigJs) { _ -> web.evaluateJavascript(clickFigJs(it.optInt("i"))) { opened ->
                    val u = unJs(opened)
                    note("link $k tapped, opened=$u url now=${web.url}")
                    if (u.startsWith("http")) { keep(u, "", ""); return@evaluateJavascript }
                    afterTap(0) { op, bd, bu -> keep(op, bd, bu) }
                } }
            }
            step(0)
        }
    }

    /**
     * The better of two copies of a picture: the one the page drew on the screen, and the one at
     * the address the page gives for it. A figure beside a question is printed as a thumbnail, so
     * the copy from the screen carries the thumbnail's blur; the file behind the link is the
     * original. Whichever comes back with more pixels in it is the one kept, so a page that gives
     * no better address loses nothing.
     */
    private fun bestPicture(dir: java.io.File, i: Int, data: String, url: String, link: String = "",
                            bigData: String = "", bigUrl: String = "", named: Boolean = false): String? {
        // Every copy is looked at, and only a copy that is a picture of this figure is let in: not
        // blank, not a wide strip of lettering, and — where the page's own thumbnail is known —
        // the same shape as it. The page a link leads to carries the site's own banners and icons
        // as well as the figure, and taking the widest of those threw the figure away with it.
        fun dims(bytes: ByteArray): Pair<Int, Int> {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            return o.outWidth to o.outHeight
        }
        fun blank(bytes: ByteArray): Boolean = try {
            val sm = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 })
            if (sm == null) true else {
                var mn = 255; var mx = 0
                for (yy in 0 until sm.height step 2) for (xx in 0 until sm.width step 2) {
                    val c = sm.getPixel(xx, yy); val l = ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10
                    if (l < mn) mn = l; if (l > mx) mx = l
                }
                sm.recycle(); mx - mn < 18
            }
        } catch (e: Throwable) { false }
        // A wide figure (a table of distances) is let in from the viewer, which shows only the
        // figure; from anywhere else a wide strip is the site's banner.
        fun fit(bytes: ByteArray?, wide: Float = 3.5f): Boolean {
            if (bytes == null || bytes.size < 200) return false
            val (w, h) = dims(bytes)
            if (w <= 0 || h <= 0) return false
            if (w.toFloat() / h > wide) return false
            return !blank(bytes)
        }
        fun b64(d: String) = try { android.util.Base64.decode(d.substringAfter("base64,"), android.util.Base64.DEFAULT) } catch (e: Throwable) { null }
        // The thumbnail the page shows: the figure for certain, if not the sharpest copy of it.
        var best: ByteArray? = null
        var bestW = 0
        val own = ArrayList<ByteArray>()
        if (data.startsWith("data:image")) b64(data)?.let { own.add(it) }
        if (url.startsWith("http")) fetchBytes(url)?.let { own.add(it) }
        for (o in own) if (fit(o, 9f)) { val w = dims(o).first; if (w > bestW) { bestW = w; best = o } }
        val shape = best?.let { val (w, h) = dims(it); w.toFloat() / h }
        // A figure the page names ("Figure 38. …") may be as wide as a table of distances is.
        var src = ""
        var bestSrc = ""
        // Every address a copy of this figure came from, with its size: the same picture is often
        // reached two ways at once (the viewer's copy and the file behind it), and either address
        // must mark it as kept.
        val seen = ArrayList<Triple<String, Int, Int>>()
        fun consider(bytes: ByteArray?, wide: Float = if (named) 9f else 3.5f) {
            if (bytes != null && src.isNotEmpty()) dims(bytes).let { (w0, h0) -> if (w0 > 0) seen.add(Triple(src, w0, h0)) }
            if (!fit(bytes, if (shape != null) 9f else wide)) return
            val (w, h) = dims(bytes!!)
            if (shape != null && kotlin.math.abs((w.toFloat() / h) / shape - 1f) > (if (named) 0.6f else 0.3f)) return
            if (w > bestW) { bestW = w; best = bytes; bestSrc = src }
        }
        val furniture = Regex("logo|icon|banner|header|sprite|button|spacer|avatar", RegexOption.IGNORE_CASE)
        val viewerOk = !furniture.containsMatchIn(bigUrl)
        if (bigData.startsWith("data:image") && viewerOk) { src = bigUrl; consider(b64(bigData), 9f) }
        if (bigUrl.startsWith("http") && bigUrl != url && viewerOk) { src = bigUrl; consider(fetchBytes(bigUrl), 9f) }
        // What the picture's link opens, fetched behind the scenes as the signed-in page would: a
        // picture is taken as it is; a page is searched for its pictures, its furniture left out.
        if (link.startsWith("http") && link != url) {
            val got = fetchBytes(link)
            note("picture $i: link gave " + (got?.let { b -> dims(b).let { d -> if (d.first > 0) "image ${d.first}x${d.second}" else "page ${b.size} bytes" } } ?: "nothing"))
            if (got != null) {
                if (dims(got).first > 0) { src = link; consider(got) } else {
                    val html = try { String(got, Charsets.UTF_8) } catch (e: Throwable) { "" }
                    val cands = LinkedHashSet<String>()
                    Regex("<meta[^>]+property=[\"']og:image[\"'][^>]+content=[\"']([^\"']+)", RegexOption.IGNORE_CASE).findAll(html).forEach { cands.add(it.groupValues[1]) }
                    Regex("<img[^>]+?(?:data-src|data-large|data-full|src)=[\"']([^\"']+)", RegexOption.IGNORE_CASE).findAll(html).forEach { cands.add(it.groupValues[1]) }
                    Regex("[\"']([^\"'\\s<>]+\\.(?:png|jpe?g|webp|gif)(?:\\?[^\"'\\s<>]*)?)[\"']", RegexOption.IGNORE_CASE).findAll(html).forEach { cands.add(it.groupValues[1]) }
                    for (c in cands.filterNot { Regex("logo|icon|banner|header|sprite|button|spacer|avatar|page=thumb", RegexOption.IGNORE_CASE).containsMatchIn(it) }.take(12)) {
                        val abs = try { java.net.URL(java.net.URL(link), c.replace("&amp;", "&")).toString() } catch (e: Throwable) { continue }
                        if (abs.startsWith("http")) { val cb = fetchBytes(abs); note("  candidate $abs -> " + (cb?.let { b -> dims(b).let { d -> "${d.first}x${d.second}" } } ?: "nothing")); src = abs; consider(cb) }
                    }
                }
            }
        }
        note("picture $i: thumb=${own.size} shape=$shape link=$link bigUrl=$bigUrl -> " + (best?.let { dims(it).let { d -> "${d.first}x${d.second}" } } ?: "NOTHING kept"))
        val bytes = best ?: return null
        // The same figure reached twice — by its thumbnail's tap and by its "Figure 23" link — is
        // kept once: the address its clear copy came from is remembered for the capture.
        run {
            val (bw, bh) = dims(bytes)
            val keys = (seen.filter { it.second == bw && it.third == bh }.map { it.first } + bestSrc)
                .filter { it.isNotEmpty() }.map { it.substringBefore("&q=") }.toSet()
            synchronized(keptSrc) {
                keys.firstOrNull { it in keptSrc }?.let { note("picture $i: same as one already kept ($it)"); return null }
                keptSrc.addAll(keys)
            }
        }
        // An icon (the toolbar's Image Viewer button, 32×32) is not a figure.
        dims(bytes).let { (w, h) -> if (w * h < 6000) { note("picture $i: too small, dropped"); return null } }
        val ob = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, ob)
        // The same figure reached two ways — the thumbnail on the page and the clear one its viewer
        // opened — is one figure, not two: the sharper copy is kept in its place.
        val hNew = looksHash(bytes)
        if (hNew != 0L) synchronized(figures) {
            for (n in figures) {
                val f = java.io.File(dir, n)
                val old = try { f.readBytes() } catch (e: Throwable) { continue }
                val hOld = looksHash(old)
                note("picture $i: looks-distance to $n = ${java.lang.Long.bitCount(hNew xor hOld)}")
                if (hOld == 0L || java.lang.Long.bitCount(hNew xor hOld) > 10) continue
                val ow = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(old, 0, old.size, ow)
                if (ob.outWidth > ow.outWidth) try { f.writeBytes(bytes) } catch (e: Throwable) { }
                return null
            }
        }
        val md = java.security.MessageDigest.getInstance("MD5")
        val hash = md.digest(bytes).joinToString("") { "%02x".format(it) }
        synchronized(figures) {
            for (n in figures) {
                val f = java.io.File(dir, n)
                if (f.length() == bytes.size.toLong() && java.security.MessageDigest.getInstance("MD5").digest(f.readBytes()).joinToString("") { "%02x".format(it) } == hash) return null
            }
        }
        val out = java.io.File(dir, "fig_" + System.currentTimeMillis() + "_" + i + ".png")
        return try { out.writeBytes(bytes); out.name } catch (e: Throwable) { null }
    }

    /** What a picture looks like, in 64 bits: an 8×8 shrink of it, each square lighter or darker than the mean. */
    private fun looksHash(bytes: ByteArray): Long = try {
        val b = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 })
        if (b == null) 0L else {
            val sm = android.graphics.Bitmap.createScaledBitmap(b, 8, 8, true)
            val l = IntArray(64) { val c = sm.getPixel(it % 8, it / 8); ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10 }
            val mean = l.average()
            var h = 0L
            for (k in 0 until 64) if (l[k] > mean) h = h or (1L shl k)
            if (sm !== b) sm.recycle(); b.recycle()
            h
        }
    } catch (e: Throwable) { 0L }

    /** The picture's own file, asked for as the page itself would ask — signed in, and from the page. */
    private fun fetchBytes(url: String): ByteArray? = try {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        c.setRequestProperty("User-Agent", android.webkit.WebSettings.getDefaultUserAgent(this))
        c.setRequestProperty("Referer", prefs.getString("study_last_url", "") ?: "")
        android.webkit.CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
        try { if (c.responseCode != 200) null else c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
    } catch (e: Throwable) { null }

    /**
     * A picture of the page as it is on the screen.
     *
     * A WebView draws itself on the graphics card, and a view drawn that way hands back an empty
     * canvas when it is asked to draw into one — which is why figures came back as blank grey
     * boxes. Asked to draw itself in software for the moment it takes, it hands back what is
     * really there.
     */
    private fun pageShot(): android.graphics.Bitmap? {
        val was = web.layerType
        return try {
            web.setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
            val bmp = android.graphics.Bitmap.createBitmap(
                web.width.coerceAtLeast(1), web.height.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
            web.draw(android.graphics.Canvas(bmp))
            bmp
        } catch (e: Throwable) { null }
        // Always back to drawing on the graphics card: left drawing in software after a failed
        // picture, every scroll of the page afterwards was slow.
        finally { web.setLayerType(was, null) }
    }

    /** The JavaScript that finds the figures and brings one of them, by number, into reach. */
    private fun figureJs(i: Int, action: String = "info") = """(function(idx, action){
        function shown(el){
            if (!el.getClientRects || el.getClientRects().length === 0) return false;
            if (el.getAttribute && el.getAttribute('aria-hidden') === 'true') return false;
            var st = window.getComputedStyle ? window.getComputedStyle(el) : null;
            if (!st) return true;
            return !(st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0');
        }
        function dataTable(t){
            if (t.querySelector('table,input,button,select,textarea,iframe,form')) return false;
            var rows = t.rows ? t.rows.length : 0;
            if (rows < 3) return false;
            // A grid, not a box of prose: three columns across as well as three rows down, and short
            // entries in them. The box a question and its choices sit in is two columns of paragraphs,
            // and it belongs in the words, not in the pictures.
            var cols = 0, cells = t.querySelectorAll('td,th'), total = 0;
            for (var i = 0; i < rows; i++) if (t.rows[i].cells.length > cols) cols = t.rows[i].cells.length;
            if (cols < 3 || cells.length < 9) return false;
            for (var i = 0; i < cells.length; i++) total += (cells[i].innerText || '').length;
            if (total / cells.length > 90) return false;
            var im = t.querySelectorAll('img');
            for (var i = 0; i < im.length; i++){
                var ir = im[i].getBoundingClientRect();
                if (ir.width > 120 || ir.height > 90) return false;
            }
            return true;
        }

        // The figures of the page, in the order the page has them, by one rule shared by the text
        // reading and the picture taking, so the n-th figure in one is the n-th in the other.
        function sbFigs(){
            var all = document.querySelectorAll('img,svg,canvas');
            var list = [];
            for (var k = 0; k < all.length; k++){
                var e = all[k];
                if (!shown(e)) continue;
                var r = e.getBoundingClientRect();
                var tg = e.tagName.toLowerCase();
                if (tg === 'img'){
                    // The site's own word-mark and the furniture round the page are not figures.
                    var idn = ((e.currentSrc || e.src || '') + ' ' + (e.getAttribute('data-src') || '') + ' ' + (e.alt || '') + ' ' +
                               (typeof e.className === 'string' ? e.className : '') + ' ' + (e.id || '')).toLowerCase();
                    if (/logo|brand|masthead|sprite|icon|avatar|gleim\.(png|gif|svg|jpg)|header/.test(idn)) continue;
                    if (e.closest && e.closest('header,nav,footer')) continue;
                    // A wide, short strip is the site's banner — unless it is a figure's thumbnail,
                    // which sits by its caption ("Figure 38. Airplane Landing Distance Table").
                    var capd = false;
                    for (var up = e.parentElement, lv = 0; up && lv < 4; up = up.parentElement, lv++){
                        var ut = up.innerText || '';
                        if (ut.length < 300 && /(figure|fig\.|exhibit)\s*\d+/i.test(ut)) { capd = true; break; }
                    }
                    if (!capd && /(figure|fig\.|exhibit)\s*\d+/i.test((e.alt || '') + ' ' + (e.title || ''))) capd = true;
                    if (!capd && r.height < 120 && r.width / Math.max(1, r.height) > 2.4) continue;
                }
                if (tg === 'img' || tg === 'svg' || tg === 'canvas'){ if (r.width < 60 || r.height < 45) continue; }
                else if (r.width < 120 || r.height < 70) continue;
                if (tg === 'table' && !dataTable(e)) continue;
                list.push(e);
                if (list.length >= 12) break;
            }
            return list;
        }
        var vw = window.innerWidth || 1, vh = window.innerHeight || 1;
        var list = sbFigs();
        if (idx >= list.length) return JSON.stringify({ n: list.length, done: true });
        var e = list[idx];
        // Opening the picture as the pilot would: a tap on it, or on the link it sits in, which on
        // this bank opens its Image Viewer with the clear picture.
        if (action === 'click'){
            var tw = e.naturalWidth || 0;
            var target = (e.closest && e.closest('a,[onclick]')) || (e.getAttribute && e.getAttribute('onclick') ? e : null);
            // A picture that opens nothing is not tapped: a tap on it did nothing useful and the
            // "close" that followed it hit the lesson's own Done button and shut the lesson.
            if (!target || e.tagName.toLowerCase() !== 'img') return JSON.stringify({ n: list.length, clicked: false, tw: tw });
            var pre = document.querySelectorAll('img');
            for (var q = 0; q < pre.length; q++) pre[q].setAttribute('data-sb-pre', '1');
            try { target.scrollIntoView({ block: 'center', behavior: 'instant' }); } catch (x) {}
            try { target.click(); } catch (x) { try { e.click(); } catch (y) {} }
            return JSON.stringify({ n: list.length, clicked: true, tw: tw });
        }
        // Brings it into view through whatever scrolls it — the window, or a box inside the page
        // with a scrollbar of its own, which is how this bank lays its lessons out.
        // Straight there, not gliding: a page that scrolls smoothly would still be moving when it
        // was measured, and the rectangle would point at whatever was passing.
        try { e.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' }); }
        catch (x) { try { e.scrollIntoView(); } catch (y) {} }
        // Where the full-size picture lives, if the page says. A figure beside a question is
        // printed as a small thumbnail; copying what is on the screen copies the thumbnail and
        // its blur with it. The page usually knows a bigger one: the link the thumbnail sits in,
        // a large source named on it, or the last and biggest of its srcset.
        var url = '', link = '';
        if (e.tagName.toLowerCase() === 'img'){
            var a2 = e.closest ? e.closest('a') : null;
            // The link the picture sits in, whatever it leads to: on this bank a figure is a blurred
            // thumbnail and its link opens the clear one, often through a page, not straight to a file.
            if (a2){
                link = a2.getAttribute('data-full') || a2.getAttribute('data-src') || a2.getAttribute('data-href') ||
                       a2.getAttribute('data-image') || a2.getAttribute('data-large') || '';
                if (!link && a2.href && /^https?:/i.test(a2.href)) link = a2.href;
                try { if (link) link = new URL(link, location.href).href; } catch (x) { }
            }
            if (a2 && a2.href && /\.(png|jpe?g|gif|webp)(\?|#|$)/i.test(a2.href)) url = a2.href;
            if (!url) url = e.getAttribute('data-large') || e.getAttribute('data-src') || e.getAttribute('data-original') || '';
            if (!url && e.srcset){
                var cands = e.srcset.split(',');
                var last = (cands[cands.length - 1] || '').trim().split(/\s+/)[0];
                if (last) url = last;
            }
            if (!url) url = e.currentSrc || e.src || '';
            try { url = new URL(url, location.href).href; } catch (x) { }
        }
        // A picture can also be copied exactly, pixel for pixel, as it stands.
        var data = '';
        if (e.tagName.toLowerCase() === 'img'){
            try {
                var c = document.createElement('canvas');
                c.width = e.naturalWidth || e.width; c.height = e.naturalHeight || e.height;
                if (c.width > 8 && c.height > 8){
                    c.getContext('2d').drawImage(e, 0, 0, c.width, c.height);
                    data = c.toDataURL('image/png');
                }
            } catch (x) { data = ''; }
        }
        var r2 = e.getBoundingClientRect();
        return JSON.stringify({ n: list.length, x: r2.left / vw, y: r2.top / vh,
                                w: r2.width / vw, h: r2.height / vh, data: data, url: url, link: link });
    })($i, "$action")"""

    /** The largest picture now on the screen, bigger than the thumbnail it came from: the clear one the viewer opened. */
    private fun bigJs(minW: Int) = """(function(minW){
        var best = null, area = 0;
        var im = document.querySelectorAll('img');
        for (var i = 0; i < im.length; i++){
            var e = im[i];
            if (!e.getClientRects || e.getClientRects().length === 0) continue;
            var w = e.naturalWidth || 0, h = e.naturalHeight || 0;
            if (w <= minW || w < 200 || h < 120) continue;
            // Only a picture the tap brought up, not another figure already on the page.
            if (e.getAttribute('data-sb-pre') === '1') continue;
            if (w * h > area){ area = w * h; best = e; }
        }
        if (!best) return JSON.stringify({ found: false });
        var data = '';
        try {
            var c = document.createElement('canvas'); c.width = best.naturalWidth; c.height = best.naturalHeight;
            c.getContext('2d').drawImage(best, 0, 0); data = c.toDataURL('image/png');
        } catch (x) { data = ''; }
        var url = best.currentSrc || best.src || '';
        try { url = new URL(url, location.href).href; } catch (x) {}
        return JSON.stringify({ found: true, url: url, data: data });
    })($minW)"""

    /**
     * While figures are being taken, a window the page tries to open is caught and its address kept
     * instead, and nothing is let take the page away from the question. This bank opens its Image
     * Viewer that way, and left alone it sent the page to an error page ("…/undefined").
     */
    private val hookJs = """(function(){
        window.__sbOpened = '';
        if (!window.__sbOw){ window.__sbOw = window.open || 1;
            // A stand-in for the window, so the bank's own script carries on as if it had opened:
            // where it sends that window afterwards is caught too.
            window.open = function(u){
                var keep = function(v){ try { window.__sbOpened = new URL(v, location.href).href; } catch (x) { window.__sbOpened = String(v || ''); } };
                if (u) keep(u);
                var loc = {}; Object.defineProperty(loc, 'href', { get: function(){ return window.__sbOpened || ''; }, set: keep });
                loc.assign = keep; loc.replace = keep;
                var w = { closed: false, opener: window, focus: function(){}, blur: function(){}, close: function(){ w.closed = true; },
                          document: { write: function(){}, writeln: function(){}, open: function(){}, close: function(){}, body: null },
                          addEventListener: function(){}, removeEventListener: function(){}, postMessage: function(){} };
                Object.defineProperty(w, 'location', { get: function(){ return loc; }, set: keep });
                return w;
            }; }
        return 'ok';
    })()"""
    private val unhookJs = """(function(){ if (window.__sbOw){ if (window.__sbOw !== 1) window.open = window.__sbOw; window.__sbOw = null; } return 'ok'; })()"""
    /** The bank's "Loading complete — click Continue to open the image viewer" box, answered. */
    private val continueJs = """(function(){
        var els = document.querySelectorAll('button,a,input[type=button],input[type=submit],[role=button],div,span');
        for (var i = 0; i < els.length; i++){
            var e = els[i];
            if (!e.getClientRects || e.getClientRects().length === 0) continue;
            var t = ((e.innerText || e.value || '') + '').trim();
            if (t !== 'Continue') continue;
            var box = e.parentElement, ok = false;
            for (var k = 0; k < 6 && box; k++, box = box.parentElement) if (/image viewer|loading complete/i.test(box.innerText || '')) { ok = true; break; }
            if (!ok) continue;
            try { e.click(); return 'clicked'; } catch (x) {}
        }
        return 'none';
    })()"""

    @Volatile private var grabbing = false
    @Volatile private var blockedUrl = ""

    /**
     * After a figure is tapped: the bank's Continue box answered if it shows, then whatever it opened
     * read — the address of the window it tried to open, or the largest new picture on the screen —
     * and the viewer closed again.
     */
    private fun afterTap(minW: Int, cb: (String, String, String) -> Unit) {
        val before = web.url
        fun good(u: String) = u.startsWith("http") && !u.endsWith("/undefined")
        // The viewer read where it is: on a page of its own (the tap went to one, or the window the
        // bank tried to open was opened here), its largest picture is taken and the question page
        // gone back to; in the page, the largest new picture is taken and the viewer closed.
        fun read(opened: String) {
            val away = web.url != before
            web.evaluateJavascript(bigJs(if (away) 0 else minW)) { braw ->
                val b = try { JSONObject(unJs(braw)) } catch (e: Exception) { null }
                val bd = if (b?.optBoolean("found") == true) b.optString("data") else ""
                val bu = if (b?.optBoolean("found") == true) b.optString("url") else ""
                note("viewer read: away=$away url=${web.url} big=${b?.optBoolean("found")} bigUrl=$bu bigData=${bd.length}")
                if (away && web.canGoBack()) {
                    val there = web.url ?: ""
                    web.goBack()
                    web.postDelayed({ web.evaluateJavascript(hookJs, null); cb(opened.ifEmpty { there }, bd, bu) }, 1800)
                } else web.evaluateJavascript(closeJs) { _ -> web.postDelayed({ cb(opened, bd, bu) }, 300) }
            }
        }
        web.postDelayed({
            web.evaluateJavascript(continueJs) { c ->
                note("after tap: continue=" + unJs(c) + " url=" + web.url)
                val wait = if (unJs(c) == "clicked") 1600L else 0L
                web.postDelayed({
                    web.evaluateJavascript("(function(){ var u = window.__sbOpened || ''; window.__sbOpened = ''; return u; })()") { o ->
                        note("window opened: " + unJs(o))
                        val opened = unJs(o).let { if (good(it)) it else "" }
                        if (opened.isNotEmpty() && web.url == before) {
                            // The window the viewer would have opened, opened here instead.
                            web.loadUrl(opened)
                            web.postDelayed({ read(opened) }, 2600)
                        } else read(opened)
                    }
                }, wait)
            }
        }, 1400)
    }

    /** Finds given words on the page and gives them back with the page's own lines and columns (studyshape.js). */
    private val shapeJs by lazy { try { assets.open("studyshape.js").bufferedReader().use { it.readText() } } catch (e: Exception) { "" } }
    private fun tabs(t: String) = t.replace('\u2409', '\t')
    private fun squeeze(t: String) = t.filterNot { it.isWhitespace() || it == '\u00a0' || it == '|' || InlineArt.has(it) }
    private val videoLine = Regex("\\s*Click here to watch a video explanation\\.?", RegexOption.IGNORE_CASE)

    /**
     * The question, its choices and their reasons set out as the page has them: a list of what is given
     * stays a list, each thing beside its figure, with the blank lines between. The words are the ones
     * already read; what cannot be found again word for word stays as it was read.
     */
    private fun keepShape(p: JSONObject, done: () -> Unit) {
        if (p.optString("kind") != "qa" || shapeJs.isEmpty()) { done(); return }
        val ask = JSONArray(); val put = ArrayList<(String) -> Unit>()
        fun want(t: String, f: (String) -> Unit) { if (t.length > 1) { ask.put(t); put.add(f) } }
        want(p.optString("q")) { p.put("q", it) }
        want(p.optString("why")) { p.put("why", it).put("wx", 1) }
        p.optJSONArray("ch")?.let { ch -> for (k in 0 until ch.length()) { val c = ch.optJSONObject(k) ?: continue
            want(c.optString("t")) { c.put("t", it) }
            want(c.optString("why")) { c.put("why", it).put("wx", 1) }
        } }
        web.evaluateJavascript(shapeJs.trim() + "(" + ask.toString() + ")") { raw ->
            val o = try { JSONObject(unJs(raw)) } catch (e: Exception) { note("layout: " + e.message); null }
            withPictures(o?.optJSONArray("im")) { im ->
            try {
                val r = o?.optJSONArray("t") ?: JSONArray()
                for (i in put.indices) r.optString(i).let { if (it.isNotEmpty()) put[i](InlineArt.keep(p, videoLine.replace(tabs(it), "").trim('\n'), im)) }
                note("little pictures: " + im.length() + " kept " + (p.optJSONArray("inl")?.length() ?: 0))
                note("layout kept: " + (0 until r.length()).count { r.optString(it).isNotEmpty() } + " of " + ask.length() + "\n" + p.optString("q"))
            } catch (e: Exception) { note("layout: " + e.message) }
            done()
            }
        }
    }

    /** The little pictures of a text, each with its data: one the page would not hand over is asked for as the page asks. */
    private fun withPictures(im: JSONArray?, then: (JSONArray) -> Unit) {
        val a = im ?: JSONArray()
        val need = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("d").isEmpty() && it.optString("u").startsWith("http") }
        if (need.isEmpty()) { then(a); return }
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { for (o in need) fetchBytes(o.optString("u"))?.takeIf { it.size < 90_000 }?.let { o.put("d", android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP)) } }
            then(a)
        }
    }

    /** The answer's explanation now on the page: which letter it is for, right or wrong, and what it says. */
    private val whyJs by lazy { """(function(){
        var re = /^\s*Answer\s*\(([A-E])\)\s*is\s*(correct|incorrect)/i;
        var els = document.querySelectorAll('div,td,p,span,section');
        var best = null, len = 1e9;
        for (var i = 0; i < els.length; i++){
            var e = els[i];
            if (!e.getClientRects || e.getClientRects().length === 0) continue;
            var t = (e.innerText || '').trim();
            if (!re.test(t) || t.length >= len) continue;
            // The box with the explanation in it, not just the line saying which answer it is.
            var bd = t.replace(re, '').replace(/^\s*\.?\s*(\([^)]{0,60}\))?\s*/, '').trim();
            if (bd.length < 15) continue;
            best = e; len = t.length;
        }
        if (!best) return JSON.stringify({ l: '' });
        var t = (best.innerText || '').trim(), m = t.match(re);
        var body = t.replace(re, '').replace(/^\s*\.?\s*(\([^)]{0,60}\))?\s*/, '').replace(/\s+/g, ' ').trim();
        // A video explaining this answer: the "watch a video explanation" link on the screen. Only one
        // explanation is open at a time, so the link showing now is this answer's, wherever the page
        // put it in its markup.
        var vid = '', raw = '';
        var all = document.querySelectorAll('body *');
        var link = null;
        for (var i = 0; i < all.length; i++){
            var e = all[i];
            if (!e.getClientRects || e.getClientRects().length === 0) continue;
            if (!/watch a video/i.test(e.textContent || '')) continue;
            var deeper = false;
            for (var q = 0; q < e.children.length; q++) if (/watch a video/i.test(e.children[q].textContent || '')) { deeper = true; break; }
            if (!deeper) { link = e; break; }
        }
        if (link){
            var a = (link.closest && link.closest('a,[onclick],button')) || link;
            var attrs = [];
            for (var k = 0; k < a.attributes.length; k++) attrs.push(a.attributes[k].name + '=' + a.attributes[k].value);
            raw = a.tagName.toLowerCase() + ' ' + attrs.join(' ').slice(0, 600);
            var cand = a.getAttribute('href') || a.getAttribute('data-src') || a.getAttribute('data-url') || a.getAttribute('data-video') || '';
            if (!cand || /^javascript:|^#/.test(cand)){
                var mm = (a.getAttribute('onclick') || '').match(/['"]((?:https?:)?\/?[^'"]*(?:video|vid|\.mp4|m3u8|vimeo|wistia|youtube)[^'"]*)['"]/i);
                cand = mm ? mm[1] : '';
            }
            if (cand){ try { vid = new URL(cand, location.href).href; } catch (x) { vid = cand; } }
            else vid = 'js:';
        }
        var as = '';
        var im = [];
        try { var sh = JSON.parse((${shapeJs.trim().ifEmpty { "function(){ return '{}'; }" }})([body])); as = sh.t[0] || ''; im = as ? sh.im : []; } catch (x) {}
        return JSON.stringify({ l: m[1].toUpperCase(), ok: /^correct$/i.test(m[2]), t: body, x: as, im: im, v: vid, vr: raw });
    })()""" }

    /** The answer button for a letter (A, B, C at the foot of the question), tapped. */
    private fun letterJs(l: String) = """(function(L){
        var els = document.querySelectorAll('button,input[type=button],input[type=submit],a,[role=button],[onclick],td,div,span');
        var pick = null, rank = 9;
        for (var i = 0; i < els.length; i++){
            var e = els[i];
            if (!e.getClientRects || e.getClientRects().length === 0) continue;
            var t = ((e.innerText || e.value || '') + '').trim();
            if (t !== L) continue;
            var r = e.getBoundingClientRect();
            if (r.width < 10 || r.height < 10 || r.width > 120 || r.height > 90) continue;
            var tg = e.tagName.toLowerCase();
            var k = (tg === 'button' || tg === 'input') ? 0 : (tg === 'a' || e.getAttribute('onclick') || e.getAttribute('role') === 'button') ? 1 : 2;
            if (k < rank){ rank = k; pick = e; }
        }
        if (!pick) return 'none';
        try { pick.click(); return 'clicked'; } catch (x) { return 'none'; }
    })('$l')"""

    /**
     * Why every other choice is wrong, as the bank explains it on a tap of its letter. Only on a
     * question already answered — the explanation is on the page already, so nothing is answered
     * on the pilot's behalf — and the answer that was showing is tapped again at the end, so the
     * page is left as it was found.
     */
    private fun explainChoices(p: JSONObject, done: () -> Unit) {
        val ch = p.optJSONArray("ch")
        if (p.optString("kind") != "qa" || ch == null || ch.length() < 2) { note("explanations: not a question page"); done(); return }
        web.evaluateJavascript(whyJs) { raw0 ->
            val w0 = try { JSONObject(unJs(raw0)) } catch (e: Exception) { null }
            note("explanation showing: " + (w0?.let { "(${it.optString("l")}) video=${it.optString("v")} [${it.optString("vr")}]" } ?: "none"))
            val start = w0?.optString("l").orEmpty()
            if (start.isEmpty()) { done(); return@evaluateJavascript }
            var videoDone = false
            /** True when the answer's video is only reachable by tapping its link on the page. */
            fun put(l: String, ok: Boolean, t: String, w: JSONObject? = null): Boolean {
                var needTap = false
                if (t.isBlank()) return false
                for (k in 0 until ch.length()) {
                    val c = ch.optJSONObject(k) ?: continue
                    if (!c.optString("l").equals(l, true)) continue
                    if (c.optString("why").isEmpty()) c.put("why", t.replace(Regex("\\s*Click here to watch a video explanation\\.?", RegexOption.IGNORE_CASE), ""))
                    // As the page sets it out, when these are the same words.
                    val x = videoLine.replace(tabs(w?.optString("x").orEmpty()), "").trim('\n')
                    if (x.isNotEmpty() && !c.has("wx") && squeeze(videoLine.replace(t, "")) == squeeze(c.optString("why"))) {
                        c.put("wx", 1)
                        withPictures(w?.optJSONArray("im")) { im -> c.put("why", InlineArt.keep(p, x, im)) }
                    }
                    if (!c.has("ok")) c.put("ok", ok)
                    // Its video, fetched onto the phone under the question's name.
                    val v = w?.optString("v").orEmpty()
                    if (v.isNotEmpty()) {
                        note("video for $l: $v  [${w?.optString("vr")}]")
                        val name = videoName(p)
                        c.put("vid", v).put("vidName", name)
                        if (!videoDone && v.startsWith("http") && !v.startsWith(prefs.getString("study_last_url", "") ?: "\u0000")) { videoDone = true; fetchVideo(v, name) }
                        else if (!videoDone) needTap = true
                    }
                }
                return needTap
            }
            /** Taps the video link as the pilot would, catches where it leads, and fetches the video from there. */
            fun tapVideo(then: () -> Unit) {
                videoDone = true
                val name = videoName(p)
                web.evaluateJavascript(hookJs, null)
                synchronized(mediaSeen) { mediaSeen.clear() }
                web.evaluateJavascript(tapVideoJs) { r ->
                    note("video link tapped: " + unJs(r))
                    // The player opens paused: it is started, so it asks for its video and the address shows.
                    web.postDelayed({ web.evaluateJavascript(playJs) { pr -> note("player started: " + unJs(pr)) } }, 2200)
                    web.postDelayed({
                        web.evaluateJavascript(findVideoJs) { f ->
                            val seen = synchronized(mediaSeen) { mediaSeen.toList() }
                            note("media the page asked for: " + seen.joinToString("  "))
                            val file = seen.lastOrNull { Regex("\\.(mp4|m4v|webm|mov)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(it) }
                            val u = file ?: unJs(f).takeIf { it.startsWith("http") } ?: seen.lastOrNull().orEmpty()
                            note("video found after the tap: $u")
                            web.evaluateJavascript(unhookJs, null)
                            if (u.startsWith("http")) {
                                for (k in 0 until ch.length()) ch.optJSONObject(k)?.let { c -> if (c.optString("vid").isNotEmpty()) c.put("vid", u).put("vidName", name) }
                                fetchVideo(u, name)
                            }
                            web.evaluateJavascript(stopJs, null)
                            web.evaluateJavascript(closeJs) { _ -> web.postDelayed({ then() }, 600) }
                        }
                    }, 6500)
                }
            }
            val tap0 = put(start, w0!!.optBoolean("ok"), w0.optString("t"), w0)
            val letters = (0 until ch.length()).map { ch.optJSONObject(it)?.optString("l").orEmpty().trim().trimEnd('.') }
                .filter { it.length == 1 && !it.equals(start, true) }
            fun step(k: Int) {
                if (k >= letters.size) {
                    web.evaluateJavascript(letterJs(start)) { _ -> web.postDelayed({ showPending(); done() }, 900) }
                    return
                }
                web.evaluateJavascript(letterJs(letters[k].uppercase())) { c ->
                    if (unJs(c) != "clicked") { step(k + 1); return@evaluateJavascript }
                    web.postDelayed({
                        web.evaluateJavascript(whyJs) { r ->
                            val w = try { JSONObject(unJs(r)) } catch (e: Exception) { null }
                            note("after tapping ${letters[k]}: " + (w?.let { "(${it.optString("l")}) video=${it.optString("v")} [${it.optString("vr")}]" } ?: "none"))
                            val tap = w != null && w.optString("l").equals(letters[k], true) && put(letters[k], w.optBoolean("ok"), w.optString("t"), w)
                            if (tap) tapVideo { step(k + 1) } else step(k + 1)
                        }
                    }, 1300)
                }
            }
            if (tap0) tapVideo { step(0) } else step(0)
        }
    }

    /** Taps the "watch a video explanation" link in the explanation now on the page. */
    private val tapVideoJs = """(function(){
        var all = document.querySelectorAll('body *');
        for (var i = 0; i < all.length; i++){
            var e = all[i];
            if (!e.getClientRects || e.getClientRects().length === 0) continue;
            if (!/watch a video/i.test(e.textContent || '')) continue;
            var deeper = false;
            for (var q = 0; q < e.children.length; q++) if (/watch a video/i.test(e.children[q].textContent || '')) { deeper = true; break; }
            if (deeper) continue;
            var a = (e.closest && e.closest('a,[onclick],button')) || e;
            try {
                a.click();
                return a.tagName + ' ' + (a.getAttribute('href') || '') + ' ' + (a.getAttribute('onclick') || '').slice(0, 200) + ' ' + (a.getAttribute('target') || '');
            } catch (x) { return 'click failed ' + x; }
        }
        return 'none';
    })()"""

    /** Every video the page asks the network for while a video link is being followed. */
    private val mediaSeen = ArrayList<String>()

    /** Starts the player the link opened: its play button, or the video itself, muted. */
    private val playJs = """(function(){
        var out = [];
        var vv = document.querySelectorAll('video');
        for (var i = 0; i < vv.length; i++){ try { vv[i].muted = true; var pr = vv[i].play(); if (pr && pr.catch) pr.catch(function(){}); out.push('video'); } catch (x) {} }
        var bs = document.querySelectorAll('button,[role=button],[aria-label],div,span');
        for (var i = 0; i < bs.length; i++){
            var e = bs[i];
            if (!e.getClientRects || e.getClientRects().length === 0) continue;
            var idn = ((e.getAttribute('aria-label') || '') + ' ' + (e.getAttribute('title') || '') + ' ' + (typeof e.className === 'string' ? e.className : '')).toLowerCase();
            if (!/(^|[ _-])play([ _-]|$)|big-play|play-button|playbutton|vjs-big-play|plyr__control--overlaid/.test(idn)) continue;
            try { e.click(); out.push('button ' + idn.slice(0, 40)); break; } catch (x) {}
        }
        return out.join(', ') || 'nothing to start';
    })()"""

    /** Stops whatever video is playing, before the player is closed. */
    private val stopJs = """(function(){ var vv = document.querySelectorAll('video'); for (var i = 0; i < vv.length; i++) try { vv[i].pause(); } catch (x) {} return 'ok'; })()"""

    /** Where the tap led: the window it tried to open, or the video, its source or its player now on the page. */
    private val findVideoJs = """(function(){
        if (window.__sbOpened) return window.__sbOpened;
        var best = '';
        var vs = document.querySelectorAll('video,source,iframe,embed,object');
        for (var i = vs.length - 1; i >= 0 && !best; i--){
            var e = vs[i];
            var u = e.currentSrc || e.src || e.getAttribute('data') || e.getAttribute('data-src') || '';
            if (!u || /^blob:/.test(u)) continue;
            if (e.tagName === 'IFRAME' && !/video|vimeo|wistia|youtube|player|mp4|m3u8|kaltura|brightcove|jwplayer/i.test(u)) continue;
            try { best = new URL(u, location.href).href; } catch (x) { best = u; }
        }
        if (!best && window.performance && performance.getEntriesByType){
            var rs = performance.getEntriesByType('resource');
            for (var i = rs.length - 1; i >= 0 && !best; i--) if (/\.(mp4|m4v|webm|mov)(\?|$)/i.test(rs[i].name)) best = rs[i].name;
            for (var i = rs.length - 1; i >= 0 && !best; i--) if (/\.(m3u8|mpd)(\?|$)/i.test(rs[i].name)) best = rs[i].name;
        }
        if (!best){
            var vv = document.querySelectorAll('video');
            for (var i = 0; i < vv.length; i++) if (vv[i].currentSrc && /^blob:/.test(vv[i].currentSrc)) best = 'blob (streamed in pieces)';
        }
        return best;
    })()"""

    /** What the last capture did, step by step, for the report. */
    private val diag = StringBuilder()
    private fun note(t: String) = synchronized(diag) {
        if (diag.length < 60000) diag.append(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())).append("  ").append(t).append('\n')
    }

    private val reportJs = """(function(){
        var out = [];
        function cut(v, n){ v = String(v == null ? '' : v); return v.length > n ? v.slice(0, n) + '…' : v; }
        function desc(e){
            if (!e || !e.tagName) return '';
            var a = e.tagName.toLowerCase();
            if (e.id) a += '#' + e.id;
            if (typeof e.className === 'string' && e.className) a += '.' + e.className.trim().split(/\s+/).join('.');
            ['href','onclick','src','data-src','data-full','data-href','target','role','title'].forEach(function(k){
                var v = e.getAttribute && e.getAttribute(k); if (v) a += ' ' + k + '="' + cut(v, 240) + '"';
            });
            return a;
        }
        out.push('URL ' + location.href);
        out.push('UA ' + navigator.userAgent);
        out.push('frames ' + window.frames.length);
        var im = document.querySelectorAll('img');
        out.push('--- IMAGES ' + im.length);
        for (var i = 0; i < im.length && i < 40; i++){
            var e = im[i], r = e.getBoundingClientRect();
            out.push('img ' + i + ' shown=' + (e.getClientRects().length > 0) + ' box=' + Math.round(r.width) + 'x' + Math.round(r.height) +
                     ' natural=' + e.naturalWidth + 'x' + e.naturalHeight + ' alt="' + cut(e.alt, 80) + '" ' + desc(e));
            for (var up = e.parentElement, lv = 0; up && lv < 4; up = up.parentElement, lv++) out.push('    ^' + lv + ' ' + desc(up));
        }
        out.push('--- CLICKABLE FIGURE THINGS');
        var cl = document.querySelectorAll('a,button,[onclick],[role=button],input');
        for (var i = 0, n = 0; i < cl.length && n < 40; i++){
            var e = cl[i], t = (e.innerText || e.value || '').trim();
            var h = (e.getAttribute('href') || '') + ' ' + (e.getAttribute('onclick') || '');
            if (!/figure|fig\.|image|viewer|exhibit|continue/i.test(t + ' ' + h)) continue;
            n++; out.push('el text="' + cut(t, 80) + '" ' + desc(e));
        }
        out.push('--- VIDEO THINGS');
        var vv = document.querySelectorAll('*');
        for (var i = 0, n = 0; i < vv.length && n < 30; i++){
            var e = vv[i];
            var idn = ((typeof e.className === 'string' ? e.className : '') + ' ' + (e.id || '') + ' ' + (e.getAttribute && (e.getAttribute('href') || '') + ' ' + (e.getAttribute('onclick') || '') + ' ' + (e.getAttribute('src') || ''))).toLowerCase();
            var tg = e.tagName.toLowerCase();
            if (!(tg === 'iframe' || tg === 'video' || tg === 'source' || /video|vimeo|wistia|youtube|\.mp4|m3u8/.test(idn) ||
                  (e.children && e.children.length === 0 && /watch a video/i.test(e.innerText || '')))) continue;
            n++;
            var attrs = [];
            for (var k = 0; k < e.attributes.length; k++) attrs.push(e.attributes[k].name + '="' + cut(e.attributes[k].value, 200) + '"');
            out.push('vid ' + tg + ' shown=' + (e.getClientRects().length > 0) + ' text="' + cut((e.innerText || '').trim(), 60) + '" ' + attrs.join(' '));
        }
        out.push('--- PAGE FUNCTIONS (viewer)');
        var seen = 0;
        try { for (var k in window){
            if (seen > 25) break;
            if (!/image|viewer|fig|popup|open|exhibit|continue|video/i.test(k)) continue;
            var f; try { f = window[k]; } catch (x) { continue; }
            if (typeof f !== 'function') continue;
            var src = ''; try { src = Function.prototype.toString.call(f); } catch (x) {}
            if (/\[native code\]/.test(src)) continue;
            seen++; out.push('fn ' + k + ' = ' + cut(src, 1500));
        } } catch (x) { out.push('fn error ' + x); }
        var sc = document.querySelectorAll('script[src]');
        out.push('--- SCRIPTS');
        for (var i = 0; i < sc.length && i < 30; i++) out.push('script ' + sc[i].getAttribute('src'));
        return out.join('\n');
    })()"""

    /** The page's build and the last capture's steps, written to a file and handed to the share sheet. */
    private fun report() {
        web.evaluateJavascript(reportJs) { raw ->
            val page = try { org.json.JSONTokener(raw ?: "\"\"").nextValue() as? String ?: "" } catch (e: Exception) { unJs(raw) }
            val text = "STUDY BOOK REPORT\n\n" + page + "\n\n--- LAST CAPTURE\n" + synchronized(diag) { diag.toString() } +
                "\n\n--- WHAT WAS KEPT\n" + (pending?.let { p -> JSONObject(p.toString()).apply { remove("figs") }.toString(2).take(8000) } ?: "nothing")
            val dir = java.io.File(cacheDir, "exports").apply { mkdirs() }
            val f = java.io.File(dir, "studybook_report.txt").apply { writeText(text) }
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", f)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Study Book report"))
        }
    }

    /**
     * The video explaining an answer, onto the phone, into the vault's "Study Book videos" folder,
     * named after the question. The link is fetched signed in, as the page would; a page rather than
     * a video is searched for the video it plays. A video the site only streams in protected pieces
     * is not taken: its link is kept and opens it instead.
     */
    /** Videos being fetched now, so a question's one video is fetched once however many choices link it. */
    private val fetching = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun httpOpen(u: String): java.net.HttpURLConnection {
        val c = java.net.URL(u).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 60000; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", android.webkit.WebSettings.getDefaultUserAgent(applicationContext))
        c.setRequestProperty("Referer", prefs.getString("study_last_url", "") ?: "")
        android.webkit.CookieManager.getInstance().getCookie(u)?.let { c.setRequestProperty("Cookie", it) }
        return c
    }

    private val videoRe = Regex("\\.(mp4|m4v|mov|webm)(\\?|$)", RegexOption.IGNORE_CASE)

    private fun fetchVideo(url: String, name: String) {
        // A short copy kept before (the black lead-in) is taken out, so the real video replaces it.
        VaultStore.items.filter { it.name == name && VaultStore.fileOf(it).length() < 200_000 }.forEach { VaultStore.deleteItem(it) }
        if (VaultStore.items.any { it.name == name }) return
        if (!fetching.add(name)) return
        Thread {
            var target: java.io.File? = null
            var page: String? = null
            try {
                var u = url
                for (hop in 0..2) {
                    val c = httpOpen(u)
                    val type = (c.contentType ?: "").lowercase()
                    if (c.responseCode != 200) { note("video: HTTP ${c.responseCode} for $u"); c.disconnect(); break }
                    if (type.startsWith("video/") || videoRe.containsMatchIn(u) && !type.contains("html")) {
                        val f = VaultStore.downloadTarget(name)
                        c.inputStream.use { inp -> f.outputStream().use { inp.copyTo(it, 1 shl 16) } }
                        c.disconnect()
                        if (f.length() > 50_000) target = f else f.delete()
                        break
                    }
                    if (type.contains("mpegurl")) { c.disconnect(); target = hls(u, name); break }
                    val html = c.inputStream.use { it.readBytes().take(4_000_000).toByteArray() }.toString(Charsets.UTF_8)
                    c.disconnect()
                    val next = Regex("<(?:source|video)[^>]+src=[\"']([^\"']+)", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
                        ?: Regex("[\"']([^\"'\\s<>]+\\.(?:mp4|m4v|webm|m3u8)(?:\\?[^\"'\\s<>]*)?)[\"']", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
                    // A page whose player finds its video only when it runs: played behind the scenes.
                    if (next == null) { page = u; break }
                    u = java.net.URL(java.net.URL(u), next.replace("\\/", "/").replace("&amp;", "&")).toString()
                }
            } catch (e: Exception) { note("video: ${e.message}") }
            val f = target
            if (f != null) runOnUiThread { keepVideo(f, name) }
            else if (page != null) runOnUiThread { playBehind(page, name) }
            else fetching.remove(name)
        }.start()
    }

    /**
     * Everything taken from Gleim lives in one folder named "Gleim". Videos kept before in the old
     * "Study Book videos" folder are moved into it, and the old folder taken away.
     */
    private fun gleimFolder(): Folder {
        val g = VaultStore.folders.firstOrNull { it.name == "Gleim" && it.parentId == null } ?: VaultStore.addFolder("Gleim", null)
        VaultStore.folders.filter { it.name == "Study Book videos" && it.parentId == null }.forEach { old ->
            VaultStore.items.filter { it.folderId == old.id }.forEach { it.folderId = g.id }
            VaultStore.save()
            if (VaultStore.items.none { it.folderId == old.id }) VaultStore.deleteFolder(old.id)
        }
        return g
    }

    /** Puts a fetched video in the vault's "Gleim" folder, under the question's name. */
    private fun keepVideo(f: java.io.File, name: String) {
        fetching.remove(name)
        if (VaultStore.items.any { it.name == name }) { f.delete(); return }
        val folder = gleimFolder()
        val mime = if (f.name.endsWith(".ts")) "video/mp2t" else "video/mp4"
        val item = VaultStore.adopt(f, name, mime, folder.id)
        Thread { try { VaultStore.makeThumb(item) } catch (e: Exception) { } }.start()
        note("video saved: $name (${f.length() / 1024} KB)")
        Toast.makeText(this, "🎬 Video saved on the phone: $name", Toast.LENGTH_LONG).show()
    }

    /**
     * The video page opened out of sight and its player started, as the pilot would start it: the
     * file it asks the network for is the video, and that file is fetched. Nothing is shown and the
     * question page is not touched.
     */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun playBehind(url: String, name: String) {
        note("video: playing its page behind the scenes: $url")
        val seen = java.util.Collections.synchronizedList(ArrayList<String>())
        val wv = WebView(this)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.mediaPlaybackRequiresUserGesture = false
        wv.webChromeClient = android.webkit.WebChromeClient()
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView?, req: android.webkit.WebResourceRequest?): android.webkit.WebResourceResponse? {
                val u = req?.url?.toString() ?: return null
                if (Regex("\\.(mp4|m4v|webm|mov|m3u8|m4a|aac|mp3)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(u) && u !in seen) seen.add(u)
                return null
            }
        }
        val holder = window.decorView as android.view.ViewGroup
        holder.addView(wv, android.view.ViewGroup.LayoutParams(dp(320), dp(180)))
        wv.alpha = 0.01f
        wv.translationX = -dp(400).toFloat()
        wv.loadUrl(url)
        var tries = 0
        fun finish(found: String?) {
            try { wv.evaluateJavascript(stopJs, null) } catch (e: Exception) { }
            holder.removeView(wv); wv.destroy()
            if (found == null) { note("video: its player asked for no video file — kept as a link to watch online"); fetching.remove(name); return }
            note("video: the player asked for $found")
            Thread {
                val f = try {
                    if (found.contains(".m3u8", true)) hls(found, name)
                    else {
                        val c = httpOpen(found)
                        if (c.responseCode != 200) { note("video: HTTP ${c.responseCode}"); c.disconnect(); null }
                        else {
                            val t = VaultStore.downloadTarget(name)
                            c.inputStream.use { inp -> t.outputStream().use { inp.copyTo(it, 1 shl 16) } }
                            c.disconnect()
                            // A few seconds of black is not the lesson.
                            if (t.length() > 200_000) t else { note("video: only ${t.length() / 1024} KB — not the lesson, not kept"); t.delete(); null }
                        }
                    }
                } catch (e: Exception) { note("video: ${e.message}"); null }
                if (f != null) runOnUiThread { keepVideo(f, name) } else fetching.remove(name)
            }.start()
        }
        fun poll() {
            tries++
            if (tries == 2 || tries == 5) wv.evaluateJavascript(playJs) { r -> note("video page: started " + unJs(r)) }
            // The player is let run a while before anything is taken: the first file it asks for is
            // often a few seconds of black (a lead-in), not the lesson. The biggest file wins.
            if (tries >= 10 && synchronized(seen) { seen.isNotEmpty() }) {
                val cands = synchronized(seen) { seen.toList() }
                try { wv.evaluateJavascript(stopJs, null) } catch (e: Exception) { }
                holder.removeView(wv); wv.destroy()
                Thread {
                    val f = try { chooseAndSave(cands, name) } catch (e: Exception) { note("video: ${e.message}"); null }
                    if (f != null) runOnUiThread { keepVideo(f, name) } else fetching.remove(name)
                }.start()
                return
            }
            if (tries >= 16) {
                // Last look: the video element's own address.
                wv.evaluateJavascript(findVideoJs) { r -> val u = unJs(r); finish(u.takeIf { it.startsWith("http") }) }
                return
            }
            wv.postDelayed({ poll() }, 1500)
        }
        wv.postDelayed({ poll() }, 2500)
    }

    private fun headers(): Map<String, String> {
        val h = HashMap<String, String>()
        h["User-Agent"] = android.webkit.WebSettings.getDefaultUserAgent(applicationContext)
        h["Referer"] = prefs.getString("study_last_url", "") ?: ""
        return h
    }

    /** What a file holds: a picture track, a sound track, or both, read from its first bytes. */
    private fun tracksOf(u: String): Pair<Boolean, Boolean> = try {
        val ex = android.media.MediaExtractor()
        val h = headers().toMutableMap()
        android.webkit.CookieManager.getInstance().getCookie(u)?.let { h["Cookie"] = it }
        if (u.startsWith("http")) ex.setDataSource(u, h) else ex.setDataSource(u)
        var v = false; var a = false
        for (i in 0 until ex.trackCount) {
            val m = ex.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME) ?: ""
            if (m.startsWith("video/")) v = true
            if (m.startsWith("audio/")) a = true
        }
        ex.release()
        v to a
    } catch (e: Exception) { false to false }

    private fun download(u: String, to: java.io.File): Boolean {
        val c = httpOpen(u)
        try {
            if (c.responseCode != 200) { note("video: HTTP ${c.responseCode} for $u"); return false }
            c.inputStream.use { inp -> to.outputStream().use { inp.copyTo(it, 1 shl 16) } }
            return to.length() > 0
        } finally { c.disconnect() }
    }

    /**
     * The lesson from what the player asked for. Players often send the picture and the sound as
     * two files: both are fetched and joined into one video, so it plays with its sound. A file that
     * already holds both is taken as it is; a short lead-in is never taken.
     */
    private fun chooseAndSave(cands: List<String>, name: String): java.io.File? {
        val files = cands.filter { !it.contains(".m3u8", true) }
        var bestBoth: String? = null; var bestBothLen = -1L
        var bestV: String? = null; var bestVLen = -1L
        var bestA: String? = null; var bestALen = -1L
        for (c in files) {
            val len = try { val h = httpOpen(c); h.requestMethod = "HEAD"; val l = h.contentLengthLong; h.disconnect(); l } catch (e: Exception) { -1L }
            val (v, a) = tracksOf(c)
            note("video candidate: $c  (${if (len >= 0) "${len / 1024} KB" else "size ?"}, picture=$v, sound=$a)")
            if (v && a && len > bestBothLen) { bestBothLen = len; bestBoth = c }
            else if (v && !a && len > bestVLen) { bestVLen = len; bestV = c }
            else if (a && !v && len > bestALen) { bestALen = len; bestA = c }
        }
        if (bestBoth != null && bestBothLen > 1_500_000) {
            val t = VaultStore.downloadTarget(name)
            if (download(bestBoth, t) && t.length() > 1_500_000) return t
            t.delete()
        }
        if (bestV != null && bestVLen > 1_500_000) {
            val vf = java.io.File(cacheDir, "sb_v.mp4"); val af = java.io.File(cacheDir, "sb_a.mp4")
            if (!download(bestV, vf)) return null
            val t = VaultStore.downloadTarget(name)
            if (bestA != null && download(bestA, af) && mux(vf, af, t)) { note("video: picture and sound joined"); vf.delete(); af.delete(); return t }
            note("video: no separate sound found — saved without sound")
            vf.copyTo(t, true); vf.delete(); af.delete()
            return t
        }
        cands.firstOrNull { it.contains(".m3u8", true) }?.let { return hls(it, name) }
        note("video: nothing long enough to be the lesson")
        return null
    }

    /** Joins a picture-only file and a sound-only file into one MP4, copying the tracks as they are. */
    private fun mux(videoF: java.io.File, audioF: java.io.File, out: java.io.File): Boolean = try {
        val vEx = android.media.MediaExtractor().apply { setDataSource(videoF.path) }
        val aEx = android.media.MediaExtractor().apply { setDataSource(audioF.path) }
        fun pick(ex: android.media.MediaExtractor, kind: String) = (0 until ex.trackCount).firstOrNull {
            (ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME) ?: "").startsWith(kind) }
        val vi = pick(vEx, "video/"); val ai = pick(aEx, "audio/")
        if (vi == null || ai == null) { vEx.release(); aEx.release(); false } else {
            val m = android.media.MediaMuxer(out.path, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val vt = m.addTrack(vEx.getTrackFormat(vi)); val at = m.addTrack(aEx.getTrackFormat(ai))
            m.start()
            val buf = java.nio.ByteBuffer.allocate(4 * 1024 * 1024)
            val info = android.media.MediaCodec.BufferInfo()
            for ((ex, ti, tt) in listOf(Triple(vEx, vi, vt), Triple(aEx, ai, at))) {
                ex.selectTrack(ti)
                while (true) {
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) break
                    info.offset = 0; info.size = n; info.presentationTimeUs = ex.sampleTime
                    info.flags = if ((ex.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC) != 0) android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    m.writeSampleData(tt, buf, info)
                    ex.advance()
                }
            }
            m.stop(); m.release(); vEx.release(); aEx.release()
            out.length() > 50_000
        }
    } catch (e: Exception) { note("video: joining failed: ${e.message}"); false }

    /**
     * A video sent in pieces (HLS): the best quality's pieces fetched in order into one file the
     * player plays. A stream sent encrypted is left alone and kept as a link.
     */
    private fun hls(url: String, name: String): java.io.File? {
        fun get(u: String): String { val c = httpOpen(u); try { return c.inputStream.bufferedReader().readText() } finally { c.disconnect() } }
        var u = url
        var list = get(u)
        // Sound sent as its own stream beside the picture.
        val audioList = if (list.contains("#EXT-X-STREAM-INF"))
            Regex("#EXT-X-MEDIA:[^\\n]*TYPE=AUDIO[^\\n]*URI=\"([^\"]+)\"").find(list)?.groupValues?.get(1)?.let { java.net.URL(java.net.URL(u), it).toString() }
            else null
        if (list.contains("#EXT-X-STREAM-INF")) {
            val lines = list.lines()
            var best = -1L; var pick: String? = null
            for (i in lines.indices) if (lines[i].startsWith("#EXT-X-STREAM-INF")) {
                val bw = Regex("BANDWIDTH=(\\d+)").find(lines[i])?.groupValues?.get(1)?.toLongOrNull() ?: 0
                val next = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: continue
                if (bw > best) { best = bw; pick = next }
            }
            u = java.net.URL(java.net.URL(u), pick ?: return null).toString()
            list = get(u)
        }
        if (Regex("#EXT-X-KEY:METHOD=(?!NONE)").containsMatchIn(list)) { note("video: the stream is encrypted — kept as a link to watch online"); return null }
        val base = java.net.URL(u)
        val init = Regex("#EXT-X-MAP:URI=\"([^\"]+)\"").find(list)?.groupValues?.get(1)
        val segs = list.lines().filter { it.isNotBlank() && !it.startsWith("#") }
        if (segs.isEmpty()) return null
        val out = VaultStore.downloadTarget(if (init == null) name.removeSuffix(".mp4") + ".ts" else name)
        out.outputStream().use { o ->
            fun pull(seg: String) { val c = httpOpen(java.net.URL(base, seg).toString()); try { c.inputStream.use { it.copyTo(o, 1 shl 16) } } finally { c.disconnect() } }
            init?.let { pull(it) }
            for (sg in segs) pull(sg)
        }
        note("video: ${segs.size} pieces joined")
        // A lesson with slides is small: what counts is that the whole of it came, not its size.
        if (segs.size < 3 || out.length() < 50_000) { note("video: only ${segs.size} pieces, ${out.length() / 1024} KB — not kept"); out.delete(); return null }
        if (audioList != null && !tracksOf(out.path).second) {
            val af = java.io.File(cacheDir, "sb_a.ts")
            val al = get(audioList)
            val ab = java.net.URL(audioList)
            val am = Regex("#EXT-X-MAP:URI=\"([^\"]+)\"").find(al)?.groupValues?.get(1)
            af.outputStream().use { o ->
                fun pull(seg: String) { val c = httpOpen(java.net.URL(ab, seg).toString()); try { c.inputStream.use { it.copyTo(o, 1 shl 16) } } finally { c.disconnect() } }
                am?.let { pull(it) }
                for (sg in al.lines().filter { it.isNotBlank() && !it.startsWith("#") }) pull(sg)
            }
            val joined = VaultStore.downloadTarget(name)
            if (mux(out, af, joined)) { note("video: picture and sound joined"); out.delete(); af.delete(); return joined }
            joined.delete(); af.delete()
        }
        return out
    }

    /** Closes the picture viewer the tap opened, the way its own close button would. */
    /**
     * Closes the bank's figure viewer for the back buttons, and touches nothing else. Unlike
     * [closeJs] it never presses Done or Escape: the quiz's own Done sits in a bar fixed to the
     * screen, and pressing it ends the quiz ("Please wait while we process all changes to your
     * quiz"). Only a close button inside a visible box that is plainly a viewer is pressed.
     */
    private val backCloseJs = """(function(){
        function shown(e){ if (!e.getClientRects || e.getClientRects().length === 0) return false; var r = e.getBoundingClientRect(); var cs = window.getComputedStyle(e); return r.width > 0 && r.height > 0 && cs.visibility !== 'hidden' && cs.display !== 'none'; }
        var boxes = document.querySelectorAll('[role=dialog],[class*=viewer],[class*=Viewer],[id*=viewer],[id*=Viewer],[class*=lightbox],[class*=modal],[class*=Modal]');
        for (var b = 0; b < boxes.length; b++){
            var box = boxes[b];
            if (!shown(box)) continue;
            var r = box.getBoundingClientRect();
            if (r.width < 150 || r.height < 150) continue;
            var txt = (box.innerText || '');
            if (/please wait|submit|grade|finish|end (the )?(quiz|test|session)/i.test(txt) && !/image viewer|figure/i.test(txt)) continue;
            var els = box.querySelectorAll('button,a,span,div,img,[role=button]');
            for (var i = 0; i < els.length; i++){
                var e = els[i];
                if (!shown(e)) continue;
                var t = (e.innerText || '').trim(), tl = t.toLowerCase();
                var al = (e.getAttribute('aria-label') || '').toLowerCase(), ti = (e.getAttribute('title') || '').toLowerCase(), alt = (e.getAttribute('alt') || '').toLowerCase();
                if (tl === 'close' || tl === 'x' || t === '×' || t === '✕' || al === 'close' || ti === 'close' || alt === 'close' || al.indexOf('close viewer') >= 0){
                    try { e.click(); return 'closed'; } catch (x) {}
                }
            }
        }
        return 'none';
    })()"""

    private val closeJs = """(function(){
        try { document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', keyCode: 27, bubbles: true })); } catch (x) {}
        var els = document.querySelectorAll('button,a,span,div,[role=button]');
        for (var i = 0; i < els.length; i++){
            var e = els[i];
            if (!e.getClientRects || e.getClientRects().length === 0) continue;
            var t = (e.innerText || '').trim(), al = (e.getAttribute('aria-label') || '').toLowerCase(), ti = (e.getAttribute('title') || '').toLowerCase();
            if (!(t === 'Done' || t === 'Close' || t === '×' || t === '✕' || al.indexOf('close') >= 0 || ti.indexOf('close') >= 0)) continue;
            // Only a viewer's own close button: one inside a dialog or a box floating over the page.
            // The lesson's Done button at the foot of the page shuts the lesson, not a viewer.
            var inDlg = false;
            for (var a = e; a && a !== document.body; a = a.parentElement){
                var cs = window.getComputedStyle(a);
                if (a.getAttribute('role') === 'dialog' || /modal|dialog|viewer|lightbox|popup/i.test((typeof a.className === 'string' ? a.className : '') + ' ' + (a.id || '')) || cs.position === 'fixed'){ inDlg = true; break; }
            }
            if (!inDlg) continue;
            try { e.click(); return 'closed'; } catch (x) {}
        }
        return 'none';
    })()"""

    /**
     * Every figure on the page, copied off it one at a time.
     *
     * A picture is copied exactly — the page draws it into a canvas of its own and hands back the
     * pixels, so there is no cutting out and nothing to line up. A table has no such trick, so the
     * page brings it into view through whatever scrolls it, says where it is on the screen now,
     * and that rectangle is cut from a drawing of the screen. Asking the page to scroll is what
     * makes this work at all: the lesson sits in a box with a scrollbar of its own, and scrolling
     * the window outside it moves nothing, which is why the figures came back blank.
     */
    private fun grabFigures(o: JSONObject?, done: (Int) -> Unit) {
        val dir = java.io.File(filesDir, "studybook")
        dir.mkdirs()
        var made = 0
        fun step(i: Int) {
            if (i >= 10) { done(made); return }
            web.evaluateJavascript(figureJs(i)) { raw ->
                val r = try { JSONObject(unJs(raw)) } catch (e: Exception) { null }
                if (r == null || r.optBoolean("done")) { done(made); return@evaluateJavascript }
                val data = r.optString("data")
                val url = r.optString("url")
                val link = r.optString("link")
                note("fig $i n=${r.optInt("n")} data=${r.optString("data").length} url=$url link=$link")
                if (data.startsWith("data:image") || url.startsWith("http")) {
                    // Every copy is weighed and the largest kept: the one on the page, its file, what
                    // its link leads to, and the one the Image Viewer shows when the picture is tapped.
                    fun keep(bigData: String, bigUrl: String, opened: String = "") {
                        lifecycleScope.launch {
                            val keptName = withContext(Dispatchers.IO) { bestPicture(dir, i, data, url, opened.ifEmpty { link }, bigData, bigUrl) }
                            if (keptName != null) { figures.add(keptName); figAt[keptName] = i; made++ }
                            step(i + 1)
                        }
                    }
                    web.evaluateJavascript(figureJs(i, "click")) { craw ->
                        val cj = try { JSONObject(unJs(craw)) } catch (e: Exception) { null }
                        val tw = cj?.optInt("tw") ?: 0
                        note("fig $i tap clicked=${cj?.optBoolean("clicked")} tw=$tw")
                        if (cj?.optBoolean("clicked") != true) { keep("", ""); return@evaluateJavascript }
                        afterTap(tw) { opened, bd, bu -> keep(bd, bu, opened) }
                    }
                    return@evaluateJavascript
                }
                web.postDelayed({
                    try {
                        val full = pageShot() ?: run { step(i + 1); return@postDelayed }
                        val x = (r.optDouble("x") * full.width).toInt().coerceIn(0, full.width - 1)
                        val y = (r.optDouble("y") * full.height).toInt().coerceIn(0, full.height - 1)
                        val w = (r.optDouble("w") * full.width).toInt().coerceAtMost(full.width - x)
                        val h = (r.optDouble("h") * full.height).toInt().coerceAtMost(full.height - y)
                        if (w >= 60 && h >= 40) {
                            val cut = android.graphics.Bitmap.createBitmap(full, x, y, w, h)
                            // A crop of a part of the page not drawn yet is one flat colour: not a figure.
                            var mn = 255; var mx = 0
                            for (yy in 0 until h step 6) for (xx in 0 until w step 6) {
                                val c = cut.getPixel(xx, yy); val l = ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10
                                if (l < mn) mn = l; if (l > mx) mx = l
                            }
                            if (mx - mn < 18) { cut.recycle(); full.recycle(); step(i + 1); return@postDelayed }
                            val out = java.io.File(dir, "fig_" + System.currentTimeMillis() + "_" + i + ".png")
                            out.outputStream().use { cut.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                            cut.recycle()
                            figures.add(out.name); figAt[out.name] = i
                            made++
                        }
                        full.recycle()
                    } catch (e: Throwable) { }
                    step(i + 1)
                }, 260)
            }
        }
        step(0)
    }





    /** The JavaScript string the WebView hands back, as plain text. */
    private fun unJs(raw: String?): String {
        var t = (raw ?: "").trim()
        if (t == "null") return ""
        if (t.startsWith("\"") && t.endsWith("\"") && t.length >= 2) t = t.substring(1, t.length - 1)
        return t.replace("\\u003C", "<").replace("\\n", "\n").replace("\\r", "")
            .replace("\\t", " ").replace("\\\"", "\"").replace("\\\\", "\\").trim()
    }

    /** What was read, named, so it can be checked before it is kept. */
    // ---- the look ----

    private val BACK = 0xFF0C0F14.toInt(); private val CARD = 0xFF171B22.toInt(); private val CELL = 0xFF1F252E.toInt()
    private val CHIP = 0xFF1B2029.toInt(); private val DIM = 0xFF8D96A3.toInt(); private val BLUE = 0xFF2D7FF9.toInt(); private val GREEN = 0xFF28B463.toInt()
    private fun rounded(c: Int, r: Int, line: Int = 0) = android.graphics.drawable.GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat(); if (line != 0) setStroke(maxOf(1, dp(1)), line) }
    private fun pressable(c: Int, r: Int) = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), rounded(c, r), null)
    private fun small(icon: Int, what: String, colour: Int = 0, r: Int = 17, pad: Int = 7, go: (View) -> Unit) = android.widget.ImageButton(this).apply {
        setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(0xFFE8EAED.toInt()); contentDescription = what; tooltipText = what
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE; background = pressable(colour, r); setPadding(dp(pad), dp(pad), dp(pad), dp(pad)); setOnClickListener { go(it) }
    }
    private fun round(icon: Int, what: String, go: (View) -> Unit) = small(icon, what, CHIP, 21, 11, go)

    // ---- which question is on the page ----

    private val lookSoon by lazy { listOf(500L, 1500L, 3500L).associateWith { Runnable { if (!isDestroyed) look() } } }
    private var asked = -1

    private fun look() {
        web.evaluateJavascript(BankInk.WHERE) { raw ->
            if (isDestroyed) return@evaluateJavascript
            val o = try { JSONObject(org.json.JSONTokener(raw ?: "null").nextValue() as String) } catch (e: Exception) { return@evaluateJavascript }
            ink.fit(); val n = o.optString("n").toIntOrNull() ?: 0
            // Reading a page opens its other choices and its pictures: the question stays the one it was.
            if (!busy && ink.turn(if (n > 0) "$n|" + o.optString("t") else o.optString("l") + "|" + o.optString("h"))) pens.forget()
            where.text = if (n > 0) "Question $n" + o.optString("u").let { if (it.isEmpty()) "" else "  ·  $it" } else o.optString("h")
            where.visibility = if (where.text.isEmpty()) View.GONE else View.VISIBLE
            tellKnown(n)
        }
    }

    /** Whether the question on the page is in the book, told by the site's list; nothing is said where that cannot be known. */
    private fun tellKnown(n: Int) {
        asked = n; val l = list
        if (n < 1 || l == null || n > l.of) { known.visibility = View.GONE; return }
        val app = applicationContext
        Thread {
            val counted = PrepStore.listing(app); val same = counted != null && counted.of == l.of && counted.ids == l.ids
            val missing = same && n in PrepStore.gaps(app, PrepStore.bank(app)).missing
            runOnUiThread { if (!isDestroyed && asked == n) {
                known.visibility = if (same) View.VISIBLE else View.GONE
                known.text = android.text.SpannableString(if (missing) "●  Not in your book yet" else "✓  In your book").apply { setSpan(android.text.style.ForegroundColorSpan(if (missing) 0xFFFFB340.toInt() else 0xFF4ADE80.toInt()), 0, 1, 0) }
            } }
        }.start()
    }

    // ---- the Arabic of a word ----

    private lateinit var arabic: android.widget.ImageButton
    private var pressAt = FloatArray(4)
    private var wordPop: android.widget.PopupWindow? = null
    private val restWait = android.os.Handler(android.os.Looper.getMainLooper())
    /** Where the pen came to rest, and the word last shown there: it is not shown again until the pen has left it. */
    private var restAt: FloatArray? = null
    private var shownWord = ""

    /** The same switch as in the book. */
    private fun translating(on: Boolean, say: Boolean) {
        prefs.edit().putBoolean("sb_translate", on).apply(); arabic.isSelected = on; arabic.background = pressable(if (on) GREEN else CHIP, 21)
        if (!on) { wordPop?.dismiss(); restWait.removeCallbacksAndMessages(null) }
        if (say) Toast.makeText(this, if (on) "Arabic on: rest the pen over a word, or press and hold it" else "Arabic off", Toast.LENGTH_SHORT).show()
    }

    private fun penOver(e: android.view.MotionEvent) {
        if (e.actionMasked == android.view.MotionEvent.ACTION_HOVER_EXIT) { restWait.removeCallbacksAndMessages(null); restAt = null; return }
        val was = restAt; if (was != null && Math.hypot((e.x - was[0]).toDouble(), (e.y - was[1]).toDouble()) < dp(6)) return
        val at = floatArrayOf(e.x, e.y, e.rawX, e.rawY); restAt = at
        restWait.removeCallbacksAndMessages(null)
        restWait.postDelayed({ askWord(at[0], at[1], at[2], at[3]) { word -> val again = word == shownWord && wordPop?.isShowing == true; shownWord = word; !again } }, 450)
    }

    /** The word at a place of the page. [wanted] may turn it down. */
    private fun askWord(x: Float, y: Float, rx: Float, ry: Float, wanted: (String) -> Any) {
        @Suppress("DEPRECATION") val k = web.scale.takeIf { it > 0f } ?: return
        web.evaluateJavascript(BankInk.wordAt(x / k, y / k)) { raw ->
            val o = try { org.json.JSONTokener(raw ?: "null").nextValue().let { JSONObject(it as? String ?: "{}") } } catch (e: Exception) { JSONObject() }
            val w = o.optString("w"); if (w.isEmpty() || isDestroyed || isFinishing || wanted(w) == false) return@evaluateJavascript
            wordPop?.dismiss()
            wordPop = WordPop.show(this, web, w, o.optString("s"), listOf("Sentence" to { o.optString("s") }, "All of it" to { o.optString("b") }), rx, ry)
        }
    }

    // ---- what is written on the page ----

    /** The picture of the page with what was written on it, and the state of the writing it was taken at. */
    private var inkPic: String? = null
    private var inkAt = -1
    private var shooting = false

    private fun keepPicture(b: android.graphics.Bitmap, name: String): String? = try {
        val dir = java.io.File(filesDir, "studybook").apply { mkdirs() }
        java.io.File(dir, name).outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }; name
    } catch (e: Exception) { null } finally { b.recycle() }

    private fun shootInk(then: () -> Unit) {
        inkPic?.let { java.io.File(java.io.File(filesDir, "studybook"), it).delete() }; inkPic = null; inkAt = ink.stamp
        if (ink.sheet.marks.isEmpty()) { then(); return }
        shooting = true
        ink.picture { b -> shooting = false; if (b != null) inkPic = keepPicture(b, "ink_" + System.currentTimeMillis() + ".png"); if (!isDestroyed) then() }
    }

    /** The explanation written by hand, as a picture, cut under its last line. */
    private fun noteShot(): String? {
        val w = note.width; if (note.marks.isEmpty() || w == 0) return null
        note.selected = null; note.clearGroup()
        val low = note.marks.maxOf { MarkPainter.bounds(it, w.toFloat(), w.toFloat()).bottom }
        val b = android.graphics.Bitmap.createBitmap(w, (low + dp(14)).toInt().coerceIn(dp(40), maxOf(dp(40), note.height)), android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b); c.drawColor(CELL); note.draw(c)
        return keepPicture(b, "note_" + System.currentTimeMillis() + ".png")
    }

    /** The pens taken out, or put away. */
    private fun penning(on: Boolean) {
        if (on == pens.active) return
        if (on) { ink.fit(); pens.open() } else pens.close()
        QuickTools.show(this, !on); refreshDock()
    }
    override fun pens(): Boolean { if (pens.active) pens.tray?.fold(false) else penning(true); return true }

    // ---- the bar over the page ----

    private var busy = false
    private val unbusy = Runnable { busy(false) }
    private fun busy(on: Boolean) { busy = on; stage.removeCallbacks(unbusy); if (on) stage.postDelayed(unbusy, 60_000); refreshDock(); spin.visibility = if (on) View.VISIBLE else View.GONE; if (!on) look() }

    /** Capture, the pens and the rest, on a bar that can be dragged out of the way of what is under it. */
    @SuppressLint("ClickableViewAccessibility")
    private inner class Dock : LinearLayout(this@StudyBookActivity) {
        val word = EfbUi.text(context, "Capture", 16f, -1, bold = true)
        val take = LinearLayout(context).apply {
            gravity = Gravity.CENTER; setPadding(dp(20), 0, dp(24), 0); contentDescription = "Capture"
            addView(android.widget.ImageView(context).apply { setImageResource(R.drawable.ic_capture) }, LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) }); addView(word)
            setOnClickListener { capture() }
        }
        val pen = small(R.drawable.ic_fab_pencil, "Write on the page", 0, 25, 13) { penning(true) }
        val card = small(R.drawable.ic_home_notes, "Show what was captured", 0, 25, 13) { showPanel(true) }.apply { imageTintList = android.content.res.ColorStateList.valueOf(0xFF4ADE80.toInt()) }
        val more = small(R.drawable.ic_more, "More", 0, 25, 13) { v -> more(v) }
        private var sx = 0f; private var sy = 0f; private var ox = 0f; private var oy = 0f
        init {
            gravity = Gravity.CENTER; background = rounded(0xF522262E.toInt(), 31, 0x24FFFFFF); elevation = dp(10).toFloat(); setPadding(dp(6), dp(6), dp(6), dp(6)); isClickable = true
            addView(take, LayoutParams(-2, dp(50))); for (v in listOf(pen, card, more)) addView(v, LayoutParams(dp(50), dp(50)).apply { marginStart = dp(4) })
        }
        override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean {
            if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) { sx = e.rawX; sy = e.rawY; ox = x; oy = y }
            return e.actionMasked == android.view.MotionEvent.ACTION_MOVE && !pens.active && Math.hypot((e.rawX - sx).toDouble(), (e.rawY - sy).toDouble()) > dp(12)
        }
        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = x; oy = y }
                android.view.MotionEvent.ACTION_MOVE -> if (!pens.active) { val r = room(); x = (ox + e.rawX - sx).coerceIn(r.left.toFloat(), maxOf(r.left, r.right - width).toFloat()); y = (oy + e.rawY - sy).coerceIn(r.top.toFloat(), maxOf(r.top, r.bottom - height).toFloat()) }
                android.view.MotionEvent.ACTION_UP -> if (!pens.active && Math.hypot((e.rawX - sx).toDouble(), (e.rawY - sy).toDouble()) > dp(12)) { val r = room()
                    prefs.edit().putString("bank_dock", "${(x - r.left) / (r.width() - width).coerceAtLeast(1)},${(y - r.top) / (r.height() - height).coerceAtLeast(1)}").apply() }
            }
            return true
        }
    }

    /** Where the bar may lie: over the page, clear of the captured question. */
    private fun room(): android.graphics.Rect {
        val m = dp(14); val r = android.graphics.Rect(clipper.left + m, clipper.top + m, clipper.right - m, clipper.bottom - m)
        if (panelShown()) if (wide()) r.right = panel.left - m else r.bottom = panel.top - m
        return r
    }

    private fun refreshDock() {
        val shown = panelShown()
        dock.word.text = if (busy) "Reading…" else if (shown) "Capture again" else "Capture"
        dock.take.background = pressable(if (shown || busy) 0xFF3A4250.toInt() else BLUE, 25)
        dock.pen.visibility = if (pens.active) View.GONE else View.VISIBLE; dock.more.visibility = dock.pen.visibility
        dock.card.visibility = if (!shown && !pens.active && (pending != null || figures.isNotEmpty() || clipFile != null)) View.VISIBLE else View.GONE
        dock.visibility = if (shown && pens.active) View.GONE else View.VISIBLE
        stage.post { placeDock() }
    }

    private fun placeDock() {
        if (stage.width == 0 || isDestroyed) return
        layPanel()
        dock.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(dp(62), View.MeasureSpec.EXACTLY))
        val w = dock.measuredWidth; val h = dp(62); val r = room(); var x = r.centerX() - w / 2f; var y = (r.bottom - h).toFloat(); val t = pens.tray
        if (pens.active && t != null && !t.small && t.edge == PenTray.Edge.BOTTOM && t.width > 0) {
            // Beside the pens where there is room for it, else over them.
            val right = t.left + t.width + dp(8)
            if (right + w <= r.right + dp(8)) { x = right.toFloat(); y = t.top + (t.height - h) / 2f + dp(4) } else y = (t.top - h - dp(8)).toFloat()
        } else if (!pens.active) prefs.getString("bank_dock", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 2 }?.let {
            x = r.left + it[0].coerceIn(0f, 1f) * (r.width() - w).coerceAtLeast(0); y = r.top + it[1].coerceIn(0f, 1f) * (r.height() - h).coerceAtLeast(0) }
        dock.x = x.coerceAtLeast(0f); dock.y = y.coerceAtLeast(0f)
    }

    private fun more(at: View) = Glass.pop(stage, at, 290) { col, close ->
        fun row(t: String, go: () -> Unit) = col.addView(Glass.text(this, t).apply { background = Glass.ripple(dp(12).toFloat()); setPadding(dp(8), 0, dp(8), 0); setOnClickListener { close(); go() } }, LinearLayout.LayoutParams(-1, dp(48)))
        row("Take a figure from the page") { takeShownFigure() }
        if (pending != null || clipFile != null || figures.isNotEmpty()) row("Drop what was captured") { drop() }
        // How the page is built and what the last capture did, as a file to send for a fix: no
        // password, no cookies — the page's pictures, its figure links and the viewer's own script.
        row("Send a report of this page") { report() }
    }

    // ---- the captured question, beside the page ----

    private lateinit var spin: View
    private lateinit var title: TextView
    private lateinit var add: LinearLayout
    private lateinit var addWord: TextView
    private lateinit var byPen: android.widget.ImageButton
    private lateinit var byKeys: android.widget.ImageButton
    private fun wide() = stage.width > stage.height && stage.width >= dp(840)
    private fun panelShown() = panel.visibility == View.VISIBLE

    @SuppressLint("ClickableViewAccessibility")
    private fun buildPanel() {
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rounded(CARD, 20, 0x1CFFFFFF); elevation = dp(8).toFloat(); isClickable = true; visibility = View.GONE; setPadding(dp(18), dp(12), dp(18), dp(16)) }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        title = EfbUi.text(this, "Captured", 17f, -1, bold = true); head.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        spin = android.widget.ProgressBar(this).apply { isIndeterminate = true; visibility = View.GONE }; head.addView(spin, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) })
        head.addView(small(R.drawable.ic_close, "Close", 0, 20, 10) { showPanel(false) }, LinearLayout.LayoutParams(dp(40), dp(40)))
        panel.addView(head)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        question = box("The question", -1).apply { background = null; textSize = 15.5f; typeface = EfbUi.MEDIUM; setPadding(0, dp(6), 0, dp(6)); setLineSpacing(0f, 1.15f) }
        got = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; clipBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(question, LinearLayout.LayoutParams(-1, -2)); col.addView(got); col.addView(clipBox)
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(EfbUi.text(this, "My explanation", 13f, DIM, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        val two = LinearLayout(this).apply { background = rounded(CELL, 17); setPadding(dp(3), dp(3), dp(3), dp(3)) }
        byPen = small(R.drawable.ic_fab_pencil, "Write by hand", 0, 14, 6) { byHand(true) }; byKeys = small(R.drawable.ic_oral_keys, "Type", 0, 14, 6) { byHand(false) }
        for (b in listOf(byPen, byKeys)) two.addView(b, LinearLayout.LayoutParams(dp(44), dp(30))); bar.addView(two)
        col.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16); bottomMargin = dp(8) })
        mine = box("Why this answer, and what to remember", 0xFFA5D6A7.toInt()).apply { textSize = 15f; minHeight = dp(150) }
        col.addView(mine, LinearLayout.LayoutParams(-1, -2))
        note = AnnotatedPageView(this).apply { flat = true; visibility = View.GONE; background = Ruled(); contentDescription = "Write your explanation"
            onEdit = { e -> pens.did(PenCase.Step({ e.back(marks); invalidate() }, { e.again(marks); invalidate() })) }
            // The pens on the tray write here too, white where they are black.
            setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) { if (!pens.active) penning(true); samePen() }; false } }
        col.addView(note, LinearLayout.LayoutParams(-1, dp(210)))
        panel.addView(ScrollView(this).apply { isFillViewport = true; isVerticalFadingEdgeEnabled = true; addView(col) }, LinearLayout.LayoutParams(-1, 0, 1f))
        addWord = EfbUi.text(this, "Add to my book", 16f, -1, bold = true)
        add = LinearLayout(this).apply { gravity = Gravity.CENTER; background = pressable(GREEN, 25); contentDescription = "Add to my book"; setOnClickListener { addPage() }
            addView(android.widget.ImageView(context).apply { setImageResource(R.drawable.ic_add); imageTintList = android.content.res.ColorStateList.valueOf(-1) }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) }); addView(addWord) }
        panel.addView(add, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(12) })
        stage.addView(panel, android.widget.FrameLayout.LayoutParams(dp(400), -1, Gravity.RIGHT).apply { setMargins(dp(10), dp(56), dp(10), dp(10)) })
        byHand(prefs.getBoolean("bank_by_hand", false), first = true)
    }

    /** Beside the page on a wide screen, over its lower part on a tall one. */
    private fun layPanel() {
        val lp = panel.layoutParams as android.widget.FrameLayout.LayoutParams; val w = if (wide()) dp(400) else -1; val h = if (wide()) -1 else (stage.height * 0.58f).toInt()
        val top = if (wide()) clipper.top else 0; val g = if (wide()) Gravity.RIGHT else Gravity.BOTTOM
        if (lp.width != w || lp.height != h || lp.topMargin != top || lp.gravity != g) { lp.width = w; lp.height = h; lp.topMargin = top; lp.gravity = g; panel.layoutParams = lp }
    }

    private fun showPanel(on: Boolean) {
        if (on == panelShown()) { refreshDock(); return }
        if (!on) (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(stage.windowToken, 0)
        layPanel(); panel.visibility = if (on) View.VISIBLE else View.GONE
        if (on) { panel.alpha = 0f; panel.translationX = if (wide()) dp(40).toFloat() else 0f; panel.translationY = if (wide()) 0f else dp(40).toFloat(); panel.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(180).start() }
        stage.post { if (!isDestroyed && pens.active) pens.dock(); refreshDock() }
    }

    private fun byHand(on: Boolean, first: Boolean = false) {
        note.visibility = if (on) View.VISIBLE else View.GONE; mine.visibility = if (on) View.GONE else View.VISIBLE
        byPen.background = pressable(if (on) 0xFF3A4250.toInt() else 0, 14); byKeys.background = pressable(if (on) 0 else 0xFF3A4250.toInt(), 14)
        if (first) return
        prefs.edit().putBoolean("bank_by_hand", on).apply(); penning(on)
        if (on) (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(stage.windowToken, 0)
    }

    private fun samePen() {
        val a = ink.sheet; val b = note; if (b.width == 0) return
        b.tool = a.tool; b.penStyle = a.penStyle; b.straighten = a.straighten; b.straightMarker = a.straightMarker; b.roundMarker = a.roundMarker; b.fingerDraws = a.fingerDraws; b.neonFade = a.neonFade
        // As thick on the glass as on the page.
        b.size = a.size * minOf(a.width.toFloat(), dp(620).toFloat()) / b.width
        val c = a.color; val light = (0.3f * android.graphics.Color.red(c) + 0.59f * android.graphics.Color.green(c) + 0.11f * android.graphics.Color.blue(c)) / 255f
        b.color = if (light < 0.28f) (c and 0xFF000000.toInt()) or 0xFFFFFF else c
    }

    /** The ruled paper of the handwritten explanation. */
    private inner class Ruled : android.graphics.drawable.Drawable() {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        override fun draw(c: android.graphics.Canvas) {
            val r = dp(14).toFloat(); p.color = CELL; c.drawRoundRect(android.graphics.RectF(bounds), r, r, p)
            p.color = 0x16FFFFFF; var y = dp(38); while (y < bounds.height() - dp(8)) { c.drawRect(dp(12).toFloat(), y.toFloat(), bounds.width() - dp(12).toFloat(), y + maxOf(1f, dp(1).toFloat()), p); y += dp(34) }
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(f: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /** What was captured is let go of; what was written on the page stays on it. */
    private fun drop() { pending = null; dropFigures(); clipFile?.let { java.io.File(java.io.File(filesDir, "studybook"), it).delete() }; clipFile = null; question.setText(""); showClip(); showPending(); showPanel(false) }

    /** It is in the book: the card is put away and the page is clean for the next question. */
    private fun kept() {
        question.setText(""); mine.setText(""); clipFile = null; showClip()
        pending = null; figures.clear(); showPending()
        inkPic = null; ink.clear(); note.selected = null; note.marks.clear(); note.invalidate(); pens.forget(); penning(false)
        showPanel(false); tellKnown(asked)
    }

    /** The question as it was read: its choices with the right one marked, and its figures. */
    private fun showPending() {
        got.removeAllViews()
        val o = pending
        if (o == null && figures.isEmpty()) { refreshDock(); return }
        title.text = if (o == null) "Figure" else o.optString("n").let { if (o.optString("kind") == "qa" && it.isNotEmpty()) "Question $it" else "Captured" }
        val ch = o?.optJSONArray("ch"); val ans = o?.optString("ans").orEmpty(); val inl = o?.optJSONArray("inl")
        if (o != null && (ch == null || ch.length() == 0)) got.addView(EfbUi.text(this, StudyParse.describe(o), 13f, 0xFF7BE495.toInt(), bold = true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        for (i in 0 until (ch?.length() ?: 0)) {
            val c = ch!!.optJSONObject(i) ?: continue; val l = c.optString("l")
            val judged = c.has("ok") || ans.isNotEmpty(); val right = judged && if (c.has("ok")) c.optBoolean("ok") else l.equals(ans, true)
            got.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; background = if (right) rounded(0xFF12351F.toInt(), 13, 0x662FA358) else rounded(CELL, 13); setPadding(dp(13), dp(10), dp(12), dp(10))
                addView(EfbUi.text(context, l, 14.5f, if (right) 0xFFD8F5E1.toInt() else 0xFFC9D0DA.toInt(), bold = true), LinearLayout.LayoutParams(dp(24), -2))
                addView(EfbUi.text(context, "", 14.5f, if (right) 0xFFD8F5E1.toInt() else 0xFFC9D0DA.toInt()).apply { text = InlineArt.dress(context, StudyParse.choiceOnly(c.optString("t")), inl, textSize) }, LinearLayout.LayoutParams(0, -2, 1f))
                if (right) addView(android.widget.ImageView(context).apply { setImageResource(R.drawable.ic_check); imageTintList = android.content.res.ColorStateList.valueOf(0xFF4ADE80.toInt()) }, LinearLayout.LayoutParams(dp(19), dp(19)).apply { marginStart = dp(8) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
        }
        // The figures found, side by side, so it is plain what was copied off the page.
        val strip = LinearLayout(this)
        for (name in listOfNotNull(inkPic) + figures) {
            val f = java.io.File(java.io.File(filesDir, "studybook"), name); if (!f.exists()) continue
            val b = android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }) ?: continue
            strip.addView(android.widget.ImageView(this).apply { setImageBitmap(b); adjustViewBounds = true; scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; background = rounded(-1, 8); setPadding(dp(3), dp(3), dp(3), dp(3)) },
                LinearLayout.LayoutParams(-2, dp(84)).apply { marginEnd = dp(8) })
        }
        if (strip.childCount > 0) got.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        if (o != null) showPanel(true) else refreshDock()
        // A question already in the book is brought up to date there, not added again.
        addWord.text = "Add to my book"
        if (o != null) { val book = prefs.getString(KEY, "[]"); val p = JSONObject(o.toString()); Thread {
            val twin = try { PrepBank.find(JSONArray(book), p) >= 0 } catch (e: Exception) { false }
            runOnUiThread { if (!isDestroyed && pending === o && twin) addWord.text = "Update it in my book" } }.start() }
    }

    private fun askSite() {
        val e = EditText(this).apply {
            setText(prefs.getString("study_last_url", HOME)); setSingleLine()
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        MaterialAlertDialogBuilder(this).setTitle("Open a page").setView(e)
            .setPositiveButton(R.string.ok) { _, _ ->
                var u = e.text.toString().trim()
                if (u.isNotEmpty()) {
                    if (!u.startsWith("http")) u = "https://$u"
                    web.loadUrl(u)
                }
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun addPage() {
        // Something was written on the page since its picture was taken.
        if (ink.sheet.marks.isNotEmpty() && ink.stamp != inkAt) { if (!shooting) shootInk { addPage() }; return }
        val q = question.text.toString().trim()
        val o = pending
        if (q.isEmpty() && clipFile == null && o == null && figures.isEmpty() && inkPic == null) {
            Toast.makeText(this, "Nothing for a page yet. Press Capture first", Toast.LENGTH_SHORT).show(); return
        }
        // The page keeps the shape it was read in, with the pilot's own wording of the question if
        // they changed it, their explanation, and the figure if one was framed.
        val page = o ?: JSONObject().put("kind", "note")
        page.put("q", q.ifEmpty { page.optString("q").ifEmpty { "(a figure)" } })
            .put("e", mine.text.toString().trim())
            .put("img", clipFile ?: JSONObject.NULL)
            .put("imgs", JSONArray().apply { for (n in figures) put(n) })
            .put("figk", JSONObject().apply { for (n in figures) figAt[n]?.let { put(n, it) } })
            .put("u", prefs.getString("study_last_url", "") ?: "")
            .put("at", System.currentTimeMillis())
        listOfNotNull(inkPic, noteShot()).let { if (it.isNotEmpty()) page.put("mine", JSONArray(it)) }
        // Which question of the bank it is, by the site's list: its number there holds for this session only.
        if (page.optString("kind") == "qa") list?.let { l -> page.put("of", l.of); l.id(page.optString("n").toIntOrNull() ?: 0).let { if (it.isNotEmpty()) page.put("bid", it) } }
        val pages = load()
        // Already in the book: that page is brought up to date in its place, and what was drawn and written on it stays.
        val twin = PrepBank.find(pages, page)
        if (twin >= 0) {
            val old = pages.getJSONObject(twin)
            val now = PrepBank.merge(old, page) { PrepActivity.shape(this, it) }
            pages.put(twin, now)
            prefs.edit().putString(KEY, pages.toString()).apply()
            PrepStore.rename(this, PrepBank.keyOf(old), PrepBank.keyOf(now))
            CardPrep.queue(this, now.optLong("at"))
            kept()
            Toast.makeText(this, "Already in the book: question ${now.optString("n")} updated in its place, your notes and drawings kept", Toast.LENGTH_LONG).show()
            StudyBookSync.soon(this)
            return
        }
        val detected = topicOf(q.replace(Regex("\\s+"), " ") + " " + page.optString("head") + " " + page.optString("why") + " " + page.optString("acs") + " " + mine.text.toString())
        // Whether this page carries on from the one before it: the same numbered section (1.1 and
        // 1.1 again, or a heading-less part of it), a figure on its own, or the same unit and
        // subunit of the bank. If so it stays with that page's subject instead of being filed anew.
        val prev = if (pages.length() > 0) pages.optJSONObject(pages.length() - 1) else null
        val same = prev != null && continues(prev, page)
        val topic = if (same && prev != null) prev.optString("t", detected) else detected
        page.put("t", topic)
        if (same && prev != null && page.optString("head").isEmpty() && prev.optString("head").isNotEmpty() && page.optString("kind") != "qa")
            page.put("head", prev.optString("head"))
        pages.put(page)
        prefs.edit().putString(KEY, pages.toString()).apply()
        // Studied and drawn as sketch cards in the background, ready when the page is opened.
        CardPrep.queue(this, page.optLong("at"))
        if (same) Toast.makeText(this, "Same topic as the page before — kept under $topic", Toast.LENGTH_SHORT).show()
        kept()
        Toast.makeText(this, "Page ${pages.length()} · filed under $topic", Toast.LENGTH_SHORT).show()
        StudyBookSync.soon(this)
    }

    /** Whether [now] is more of the same subject as [prev], the page added just before it. */
    private fun continues(prev: JSONObject, now: JSONObject): Boolean {
        val sec = Regex("^\\s*(\\d+)\\.(\\d+)")
        val a = sec.find(prev.optString("head"))
        val b = sec.find(now.optString("head"))
        if (a != null && b != null) return a.groupValues[1] == b.groupValues[1] && a.groupValues[2] == b.groupValues[2]
        // A lesson part with no heading of its own, or only a figure, taken right after: the same lesson.
        val recent = System.currentTimeMillis() - prev.optLong("at") < 30 * 60_000L
        val bare = now.optString("head").isEmpty() && (now.optString("q").let { it.isEmpty() || it == "(a figure)" } || now.optString("kind") == "note")
        if (bare && recent && prev.optString("kind") == now.optString("kind", "note")) return true
        // Questions from the same unit and subunit of the bank.
        val u1 = prev.optString("unit"); val u2 = now.optString("unit")
        val s1 = prev.optString("sub"); val s2 = now.optString("sub")
        if (u1.isNotEmpty() && u1 == u2 && s1.isNotEmpty() && s1 == s2) return true
        return false
    }

    private fun load(): JSONArray =
        try { JSONArray(prefs.getString(KEY, "[]")) } catch (e: Exception) { JSONArray() }

    // ---- the book ----

    private fun readBook() {
        if (load().length() == 0) {
            MaterialAlertDialogBuilder(this).setTitle("\ud83d\udcd6 The book is empty")
                .setMessage("Open a question, press Capture, write your explanation beside it, " +
                    "and press Add to my book. Every page you add is kept in the book, filed by subject, and can be " +
                    "drawn on in colour and put in whatever order you want to read it in.")
                .setPositiveButton(R.string.ok, null).show()
            return
        }
        StudyBookReaderActivity.open(this)
    }

    companion object {
        private const val KEY = "study_book_pages"
        private const val KEY_AT = "study_book_at"
        private const val HOME = "https://www.gleim.com/aviation/"

        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, StudyBookActivity::class.java))
        const val EXTRA_GRAB_URL = "grab_url"
        const val EXTRA_GRAB_NAME = "grab_name"
        private const val EXTRA_GOTO = "goto"
        private const val EXTRA_GOTO_ID = "goto_id"
        /** The bank opened at question [n] of its list ([code]: the bank's own code of it, where known). */
        fun goTo(ctx: Context, n: Int, code: String) = ctx.startActivity(Intent(ctx, StudyBookActivity::class.java).putExtra(EXTRA_GOTO, n).putExtra(EXTRA_GOTO_ID, code))

        /** A video's name in the vault: the question it explains (one video per question, whichever choice links it). */
        fun videoName(p: JSONObject): String {
            val q = InlineArt.plain(p.optString("q"), null).replace(Regex("[\\s/\\\\:*?\"<>|]+"), " ").trim().take(60)
            val n = p.optString("n").let { if (it.isEmpty()) "" else "Q$it " }
            return "${n}– $q.mp4"
        }

        /** What a question is about, read off the words in it, so the book files itself. */
        fun topicOf(text: String): String {
            val t = text.lowercase()
            fun any(vararg w: String) = w.any { t.contains(it) }
            return when {
                any("stall", "spin", "slow flight", "angle of attack") -> "STALLS"
                any("crosswind", "wind correction", "slip", "gust") -> "CROSSWIND"
                any("takeoff", "take-off", "landing", "go-around", "go around", "flare", "short-field", "soft-field") -> "TAKEOFF & LANDING"
                any("traffic pattern", "downwind", "base leg", "ctaf", "unicom", "tower", "light signal") -> "PATTERN & RADIO"
                any("airspace", "class b", "class c", "class d", "class e", "class g", "tfr", "moa", "vfr minimum") -> "AIRSPACE"
                any("metar", "taf", "weather", "front", "fog", "icing", "thunderstorm", "turbulence", "airmet", "sigmet") -> "WEATHER"
                any("vor", "radial", "gps", "dme", "heading", "course", "navigation", "pilotage", "dead reckoning") -> "NAVIGATION"
                any("weight", "balance", "cg", "center of gravity", "moment", "arm", "load factor") -> "WEIGHT & BALANCE"
                any("density altitude", "performance", "takeoff distance", "climb rate", "koch") -> "PERFORMANCE"
                any("engine", "carburetor", "magneto", "oil", "fuel", "propeller", "alternator", "electrical") -> "SYSTEMS"
                any("61.", "91.", "far ", "regulation", "medical", "logbook", "currency", "endorsement") -> "REGULATIONS"
                any("emergency", "fire", "failure", "ditching", "forced landing", "121.5", "7700") -> "EMERGENCIES"
                any("hypoxia", "vertigo", "illusion", "aeromedical", "scuba", "carbon monoxide") -> "AEROMEDICAL"
                any("flight control", "aileron", "elevator", "stabilator", "rudder", "trim tab", "flaps", "axes of",
                    "pitch", "roll", "yaw", "lift", "drag", "thrust", "aerodynamic", "airfoil", "stability", "torque", "p-factor") -> "AERODYNAMICS"
                else -> "GENERAL"
            }
        }

        /** The animated maneuver that belongs with a subject, where there is one. */
        fun maneuverFor(topic: String): String? = when (topic) {
            "STALLS" -> "slow"
            "CROSSWIND" -> "xwind_ldg"
            "TAKEOFF & LANDING" -> "normal_ldg"
            "PATTERN & RADIO" -> "pattern"
            "EMERGENCIES" -> "emer"
            "PERFORMANCE" -> "short_to"
            else -> null
        }
    }
}
