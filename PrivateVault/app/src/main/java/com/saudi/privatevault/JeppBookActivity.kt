package com.saudi.privatevault

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * The private pilot maneuvers as a book of the app's own: the figures of the pilot's Jeppesen book
 * with text written for the app from the FAA handbooks. A contents page by chapter; for each
 * maneuver the idea behind it (English and Arabic), steps numbered like the figure, tables, common
 * errors and the official ACS elements; a search, adjustable type, and the last place remembered.
 */
class JeppBookActivity : BaseActivity() {
    companion object {
        const val EXTRA_NO = "no"
        private var book: JSONObject? = null

        fun load(ctx: Context): JSONObject = book ?: JSONObject(ctx.assets.open("jepp/book.json").bufferedReader().use { it.readText() }).also { book = it }

        fun open(a: Activity, no: Int? = null) =
            a.startActivity(Intent(a, JeppBookActivity::class.java).apply { if (no != null) putExtra(EXTRA_NO, no) })

        /** Every maneuver with its chapter, in the book's order. */
        fun maneuvers(ctx: Context): List<Pair<JSONObject, JSONObject>> {
            val out = ArrayList<Pair<JSONObject, JSONObject>>()
            val chs = load(ctx).getJSONArray("chapters")
            for (i in 0 until chs.length()) {
                val c = chs.getJSONObject(i); val ms = c.getJSONArray("maneuvers")
                for (k in 0 until ms.length()) out += c to ms.getJSONObject(k)
            }
            return out
        }
    }

    private lateinit var col: LinearLayout
    private fun dp(v: Int) = EfbUi.dp(this, v)
    private val prefs get() = VaultLock.prefs(this)
    private var scale: Float
        get() = prefs.getFloat("jepp_scale", 1f)
        set(v) { prefs.edit().putFloat("jepp_scale", v.coerceIn(0.8f, 1.5f)).apply() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val no = intent.getIntExtra(EXTRA_NO, -1)
        when {
            no == 0 -> preface()
            no > 0 -> maneuver(no)
            else -> contents()
        }
    }

    override fun onResume() {
        super.onResume()
        if (intent.getIntExtra(EXTRA_NO, -1) < 0 && ::col.isInitialized) { col.removeAllViews(); fillContents() }
    }

    // ---------------------------------------------------------------- contents

    private fun contents() {
        col = EfbUi.screen(this, "Private Pilot Maneuvers")
        col.layoutDirection = View.LAYOUT_DIRECTION_LTR
        fillContents()
        EfbUi.stagger(col)
    }

    private fun fillContents() {
        val b = load(this)
        // The cover, as a card.
        val cover = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF0B3D91.toInt(), 0xFF1565C0.toInt(), 0xFF4FA3E0.toInt())).apply { cornerRadius = dp(14).toFloat() }
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        cover.addView(EfbUi.text(this, "FIGURES: YOUR JEPPESEN BOOK  ·  TEXT: FAA SOURCES", 11f, 0xCCFFFFFF.toInt(), bold = true).apply { letterSpacing = 0.08f })
        cover.addView(EfbUi.text(this, "Private Pilot\nManeuvers", 28f, 0xFFFFFFFF.toInt(), bold = true).apply { setPadding(0, dp(8), 0, dp(6)); setLineSpacing(0f, 0.95f) })
        val all = maneuvers(this)
        val read = all.count { prefs.getBoolean("jepp_read_" + it.second.getInt("no"), false) }
        cover.addView(EfbUi.text(this, "${b.getJSONArray("chapters").length()} chapters · ${all.size} maneuvers · $read read", 13f, 0xDDFFFFFF.toInt()))
        val last = prefs.getInt("jepp_last", 0)
        if (last > 0) all.firstOrNull { it.second.getInt("no") == last }?.let { (_, m) ->
            val go = TextView(this).apply {
                text = "▶  Continue · ${m.getInt("no")}. ${m.getString("title")}"; textSize = 14f; typeface = EfbUi.MEDIUM
                setTextColor(0xFF0B3D91.toInt()); setPadding(dp(14), dp(9), dp(14), dp(9))
                background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(0xFFFFFFFF.toInt()) }
            }
            EfbUi.pressable(go) { open(this, last) }
            cover.addView(go, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) })
        }
        col.addView(cover, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // Search the whole book.
        val search = EditText(this).apply {
            hint = "🔍  Search the book"; textSize = 15f; setSingleLine()
            setTextColor(EfbUi.TEXT); setHintTextColor(EfbUi.DIM)
            background = EfbUi.cardBg(this@JeppBookActivity); setPadding(dp(14), dp(11), dp(14), dp(11))
        }
        col.addView(search, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(results)
        val toc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(toc)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s.toString().trim()
                results.removeAllViews()
                toc.visibility = if (q.length >= 3) View.GONE else View.VISIBLE
                if (q.length >= 3) find(q, results)
            }
        })

        // Preface, then the chapters.
        toc.addView(EfbUi.section(this, "Front matter"))
        val front = groupCard()
        front.addView(row("📄", "About this book", "What each maneuver has, and the sources", false) { open(this, 0) })
        toc.addView(front)
        val chs = b.getJSONArray("chapters")
        for (i in 0 until chs.length()) {
            val c = chs.getJSONObject(i)
            toc.addView(EfbUi.section(this, "Chapter ${c.getInt("n")} · ${c.getString("title")}"))
            val intro = c.getJSONArray("intro")
            if (intro.length() > 0) {
                val t = EfbUi.text(this, intro.getJSONObject(0).getString("x"), 13f, EfbUi.DIM).apply {
                    maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(16), 0, dp(16), dp(8))
                    setOnClickListener { maxLines = if (maxLines == 3) 40 else 3 }
                }
                toc.addView(t)
            }
            val card = groupCard()
            val ms = c.getJSONArray("maneuvers")
            for (k in 0 until ms.length()) {
                val m = ms.getJSONObject(k); val n = m.getInt("no")
                if (k > 0) card.addView(View(this).apply { setBackgroundColor(EfbUi.CARD_LINE) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(60) })
                val hasAnim = ManeuverBook.FOR.containsValue(n)
                card.addView(row("$n", m.getString("title"), "Maneuver $n" + (if (n > ManeuverBook.PRINTED) "  ·  added by the app" else "") + if (hasAnim) "  ·  ▶ animated" else "", prefs.getBoolean("jepp_read_$n", false)) { open(this, n) })
            }
            toc.addView(card)
        }
    }

    private fun groupCard() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = EfbUi.cardBg(this@JeppBookActivity) }

    private fun row(badge: String, title: String, sub: String, done: Boolean, click: () -> Unit): View {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(11), dp(12), dp(11)) }
        r.addView(TextView(this).apply {
            text = badge; textSize = 13f; typeface = EfbUi.MEDIUM; gravity = Gravity.CENTER
            setTextColor(if (done) 0xFFFFFFFF.toInt() else EfbUi.ACCENT)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; if (done) setColor(EfbUi.GOOD) else setStroke(dp(1), EfbUi.ACCENT) }
        }, LinearLayout.LayoutParams(dp(34), dp(34)))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(6), 0) }
        t.addView(EfbUi.text(this, title, 15.5f, EfbUi.TEXT, bold = true))
        t.addView(EfbUi.text(this, sub, 12f, EfbUi.DIM))
        r.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(EfbUi.text(this, "›", 22f, EfbUi.DIM))
        r.setBackgroundResource(R.drawable.item_focus_bg)
        r.setOnClickListener { click() }
        return r
    }

    private fun find(q: String, into: LinearLayout) {
        val ql = q.lowercase()
        var hits = 0
        val card = groupCard()
        for ((c, m) in maneuvers(this)) {
            val bl = m.getJSONArray("blocks")
            for (i in 0 until bl.length()) {
                val o = bl.getJSONObject(i)
                val x = plain(o); val at = x.lowercase().indexOf(ql)
                if (at < 0) continue
                val from = maxOf(0, at - 50); val to = minOf(x.length, at + q.length + 70)
                val snip = (if (from > 0) "…" else "") + x.substring(from, to) + if (to < x.length) "…" else ""
                val sp = SpannableString(snip)
                val s0 = snip.lowercase().indexOf(ql)
                if (s0 >= 0) sp.setSpan(StyleSpan(Typeface.BOLD), s0, s0 + q.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (hits > 0) card.addView(View(this).apply { setBackgroundColor(EfbUi.CARD_LINE) }, LinearLayout.LayoutParams(-1, 1))
                val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)) }
                r.addView(EfbUi.text(this, "${m.getInt("no")} · ${m.getString("title")}", 12f, EfbUi.ACCENT, bold = true))
                r.addView(EfbUi.text(this, sp, 14f, EfbUi.TEXT))
                r.setBackgroundResource(R.drawable.item_focus_bg)
                val n = m.getInt("no")
                r.setOnClickListener { startActivity(Intent(this, JeppBookActivity::class.java).putExtra(EXTRA_NO, n).putExtra("q", q)) }
                card.addView(r)
                if (++hits >= 60) break
            }
            if (hits >= 60) break
        }
        into.addView(EfbUi.section(this, if (hits == 0) "No results" else "$hits results"))
        if (hits > 0) into.addView(card)
    }

    // ---------------------------------------------------------------- reading

    private fun preface() {
        col = EfbUi.screen(this, "About this book") { bar -> sizeMenu(bar) }
        col.layoutDirection = View.LAYOUT_DIRECTION_LTR
        render(load(this).getJSONArray("preface"), null)
    }

    private fun maneuver(no: Int) {
        val all = maneuvers(this)
        val i = all.indexOfFirst { it.second.getInt("no") == no }
        if (i < 0) { finish(); return }
        val (c, m) = all[i]
        prefs.edit().putInt("jepp_last", no).apply()
        col = EfbUi.screen(this, "Maneuver $no") { bar -> sizeMenu(bar) }
        col.layoutDirection = View.LAYOUT_DIRECTION_LTR

        col.addView(EfbUi.text(this, "CHAPTER ${c.getInt("n")} · ${c.getString("title").uppercase()}", 11.5f, EfbUi.ACCENT, bold = true).apply {
            letterSpacing = 0.07f; setPadding(dp(2), dp(16), dp(2), 0)
        })
        col.addView(EfbUi.text(this, "$no — ${m.getString("title")}", 26f * scale, EfbUi.TEXT, bold = true).apply { setPadding(dp(2), dp(6), dp(2), dp(4)) })

        // The animation, when the app has one for it.
        ManeuverBook.FOR.entries.firstOrNull { it.value == no }?.key?.let { id ->
            Maneuvers.byId(id)?.let { mm ->
                val f = FrameLayout(this).apply { background = EfbUi.cardBg(this@JeppBookActivity, 0xFF0E1712.toInt(), 14); clipToOutline = true }
                f.addView(ManeuverAnimationView(this).apply { anim = mm.anim() }, FrameLayout.LayoutParams(-1, -1))
                col.addView(f, LinearLayout.LayoutParams(-1, dp(220)).apply { topMargin = dp(12) })
                val go = TextView(this).apply {
                    text = "Speeds, ACS standards and errors for the SportStar  ›"; textSize = 13.5f; typeface = EfbUi.MEDIUM
                    setTextColor(EfbUi.ACCENT); setPadding(dp(2), dp(8), dp(2), dp(4))
                }
                EfbUi.pressable(go) { ManeuversActivity.open(this, id) }
                col.addView(go)
            }
        }

        val at = col.childCount; var card: View? = null
        val chair = ManeuverBook.FOR.entries.firstOrNull { it.value == no }?.key ?: "b$no".takeIf { m.getJSONArray("blocks").let { b -> (0 until b.length()).any { b.getJSONObject(it).optString("t") == "s" } } }
        fun notes() { card?.let { col.removeView(it) }; card = PrepActivity.maneuverCard(this, no, chair) { notes() }.also { col.addView(it, at) } }
        notes()

        render(m.getJSONArray("blocks"), intent.getStringExtra("q"))

        // Read, and the neighbours.
        val key = "jepp_read_$no"
        val mark = com.google.android.material.button.MaterialButton(this).apply {
            fun label() { text = if (prefs.getBoolean(key, false)) "✓  Read — tap to clear" else "Mark as read" }
            label()
            setOnClickListener { prefs.edit().putBoolean(key, !prefs.getBoolean(key, false)).apply(); label() }
        }
        col.addView(mark, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) })
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        fun navCard(head: String, title: String, to: Int, lp: LinearLayout.LayoutParams) {
            val v = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = EfbUi.cardBg(this@JeppBookActivity); setPadding(dp(14), dp(10), dp(14), dp(12))
                addView(EfbUi.text(this@JeppBookActivity, head, 11.5f, EfbUi.ACCENT, bold = true))
                addView(EfbUi.text(this@JeppBookActivity, title, 13.5f, EfbUi.TEXT).apply { maxLines = 2 })
            }
            EfbUi.pressable(v) { finish(); open(this, to) }
            nav.addView(v, lp)
        }
        all.getOrNull(i - 1)?.let { (_, p) -> navCard("‹  Previous", "${p.getInt("no")}. ${p.getString("title")}", p.getInt("no"), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }) }
            ?: nav.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        all.getOrNull(i + 1)?.let { (_, n) -> navCard("Next  ›", "${n.getInt("no")}. ${n.getString("title")}", n.getInt("no"), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) }) }
            ?: nav.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        col.addView(nav)
        col.addView(EfbUi.text(this, (if (no > ManeuverBook.PRINTED) "" else "Figures from your copy of Jeppesen's Private Pilot Maneuvers. ") + "Text written for the app from the FAA Airplane Flying Handbook, Instrument Flying Handbook, AIM and ACS (FAA-S-ACS-6C). Your AFM/POH and your instructor come first.", 11f, EfbUi.DIM).apply { setPadding(dp(4), dp(16), dp(4), 0) })
    }

    private fun sizeMenu(bar: com.google.android.material.appbar.MaterialToolbar) {
        bar.menu.add("A−").setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        bar.menu.add("A+").setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        bar.setOnMenuItemClickListener { item ->
            scale += if (item.title == "A+") 0.1f else -0.1f
            recreate(); true
        }
    }

    /** The blocks of a section: headings, paragraphs, numbered steps, notes and figures. */
    private fun render(blocks: JSONArray, highlight: String?) {
        var step = 0
        var firstHit: View? = null
        for (i in 0 until blocks.length()) {
            val o = blocks.getJSONObject(i)
            val x = o.getString("x")
            val v: View = when (o.getString("t")) {
                "h" -> { step = 0; EfbUi.text(this, x, 17.5f * scale, EfbUi.ACCENT, bold = true).apply { setPadding(dp(2), dp(22), dp(2), dp(2)) } }
                "s" -> {
                    step++
                    val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; background = EfbUi.cardBg(this@JeppBookActivity); setPadding(dp(14), dp(13), dp(14), dp(13)) }
                    r.addView(TextView(this).apply {
                        text = "$step"; textSize = 13f; typeface = EfbUi.MEDIUM; gravity = Gravity.CENTER; setTextColor(0xFFFFFFFF.toInt())
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(EfbUi.ACCENT) }
                    }, LinearLayout.LayoutParams(dp(26), dp(26)))
                    r.addView(bodyText(lead(x), 15.5f, highlight).apply { setPadding(dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
                    r.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
                    r
                }
                "n" -> {
                    val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) } }
                    r.addView(View(this).apply { setBackgroundColor(EfbUi.ACCENT) }, LinearLayout.LayoutParams(dp(3), -1))
                    r.addView(bodyText(x, 14f, highlight, EfbUi.DIM).apply { setPadding(dp(12), dp(4), dp(4), dp(4)) }, LinearLayout.LayoutParams(0, -2, 1f))
                    r
                }
                "f" -> LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(figure(x, o.optInt("w", 900), o.optInt("h", 540), o.optString("c")))
                    if (o.has("c")) addView(bodyText(o.getString("c"), 12.5f, highlight, EfbUi.DIM).apply { setPadding(dp(4), dp(6), dp(4), 0) })
                }
                "w" -> idea("THE IDEA", x, highlight, false)
                "r" -> idea("الشرح بالعربي", x, highlight, true)
                "b" -> LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(2), dp(4), dp(2), 0)
                    val l = o.getJSONArray("i")
                    for (k in 0 until l.length()) addView(marked("•", EfbUi.ACCENT, bodyText(l.getString(k), 15.5f, highlight)))
                }
                "t" -> table(o.getJSONArray("i"), highlight)
                "e" -> errors(o.getJSONArray("i"), highlight)
                "a" -> standards(o, highlight)
                else -> bodyText(x, 16f, highlight).apply { setPadding(dp(2), dp(10), dp(2), 0) }
            }
            col.addView(v)
            if (firstHit == null && highlight != null && plain(o).contains(highlight, true)) firstHit = v
        }
        firstHit?.let { hit -> col.post { (col.parent as? android.widget.ScrollView)?.smoothScrollTo(0, maxOf(0, hit.top - dp(60))) } }
    }

    /** The opening sentence of a step in bold, as the book sets it. */
    private fun lead(x: String): CharSequence {
        val end = x.indexOf(". ")
        if (end !in 3..90) return x
        return SpannableString(x).apply { setSpan(StyleSpan(Typeface.BOLD), 0, end + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }

    private fun bodyText(x: CharSequence, size: Float, highlight: String?, color: Int = EfbUi.TEXT): TextView {
        val s = SpannableString(x)
        if (highlight != null && highlight.isNotEmpty()) {
            var at = x.toString().indexOf(highlight, ignoreCase = true)
            while (at >= 0) {
                s.setSpan(android.text.style.BackgroundColorSpan(0x66FFD60A), at, at + highlight.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                at = x.toString().indexOf(highlight, at + highlight.length, ignoreCase = true)
            }
        }
        return EfbUi.text(this, s, size * scale, color).apply { setLineSpacing(0f, 1.28f) }
    }

    /** Everything a block says, for the search. */
    private fun plain(o: JSONObject): String {
        val out = StringBuilder(if (o.getString("t") == "f") "" else o.optString("x"))
        fun add(v: Any?) {
            when (v) {
                is JSONArray -> for (k in 0 until v.length()) add(v.get(k))
                is String -> { if (out.isNotEmpty()) out.append(" · "); out.append(v) }
            }
        }
        for (key in arrayOf("c", "o", "i", "s", "k", "r")) if (o.has(key)) add(o.get(key))
        return out.toString().replace("\u2066", "").replace("\u2069", "")
    }

    private fun marked(mark: String, color: Int, text: View, top: Int = 5) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(top), 0, 0)
        addView(EfbUi.text(this@JeppBookActivity, mark, 15f * scale, color, bold = true), LinearLayout.LayoutParams((dp(22) * scale).toInt(), -2))
        addView(text, LinearLayout.LayoutParams(0, -2, 1f))
    }

    /** Why the maneuver works, in a card of its own. */
    private fun idea(head: String, x: String, highlight: String?, arabic: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = EfbUi.cardBg(this@JeppBookActivity, (EfbUi.ACCENT and 0x00FFFFFF) or 0x1C000000, 14)
        setPadding(dp(16), dp(13), dp(16), dp(15))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
        if (arabic) layoutDirection = View.LAYOUT_DIRECTION_RTL
        addView(EfbUi.text(this@JeppBookActivity, head, 12f * scale, EfbUi.ACCENT, bold = true).apply { if (!arabic) letterSpacing = 0.07f else textDirection = View.TEXT_DIRECTION_RTL }, LinearLayout.LayoutParams(-1, -2))
        addView(bodyText(x, 15.5f, highlight).apply {
            setPadding(0, dp(5), 0, 0)
            if (arabic) { textDirection = View.TEXT_DIRECTION_RTL; textAlignment = View.TEXT_ALIGNMENT_VIEW_START; setLineSpacing(0f, 1.4f) }
        }, LinearLayout.LayoutParams(-1, -2))
    }

    /** A small table: the first row is its heading. */
    private fun table(rows: JSONArray, highlight: String?): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = EfbUi.cardBg(this@JeppBookActivity); clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
        }
        // Each column is as wide as what it holds asks for, within reason.
        val n = rows.getJSONArray(0).length()
        val weight = FloatArray(n) { c ->
            var longest = 0; var word = 0
            for (k in 0 until rows.length()) {
                val cell = rows.getJSONArray(k).getString(c)
                longest = maxOf(longest, cell.length); word = maxOf(word, cell.split(' ').maxOf { it.length })
            }
            maxOf(longest.coerceAtMost(44) * 0.55f + 4f, word * 1.25f)
        }
        for (k in 0 until rows.length()) {
            val cells = rows.getJSONArray(k)
            if (k > 1) box.addView(View(this).apply { setBackgroundColor(EfbUi.CARD_LINE) }, LinearLayout.LayoutParams(-1, 1))
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(dp(12), dp(9), dp(4), dp(9)); isBaselineAligned = false
                if (k == 0) setBackgroundColor(EfbUi.BAND)
            }
            for (c in 0 until n) line.addView(
                (if (k == 0) EfbUi.text(this, cells.getString(c), 12.5f * scale, EfbUi.DIM, bold = true)
                else bodyText(cells.getString(c), 13.5f, highlight, EfbUi.TEXT).apply { setLineSpacing(0f, 1.15f); if (c == 0) typeface = EfbUi.MEDIUM }).apply { setPadding(0, 0, dp(8), 0) },
                LinearLayout.LayoutParams(0, -2, weight[c]))
            box.addView(line)
        }
        return box
    }

    /** The usual mistakes, each with what to do instead. */
    private fun errors(l: JSONArray, highlight: String?) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(EfbUi.section(this@JeppBookActivity, "Common errors"))
        val card = groupCard().apply { setPadding(dp(14), dp(4), dp(14), dp(14)) }
        for (k in 0 until l.length()) {
            val e = l.getJSONArray(k)
            card.addView(marked("✕", EfbUi.BAD, bodyText(e.getString(0), 14.5f, highlight).apply { typeface = EfbUi.MEDIUM }, 12))
            card.addView(marked("✓", EfbUi.GOOD, bodyText(e.getString(1), 14.5f, highlight, EfbUi.DIM), 2))
        }
        addView(card)
    }

    /** One ACS task in the FAA's words: the skills shown, knowledge and risk a tap away. */
    private fun standards(o: JSONObject, highlight: String?) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(EfbUi.section(this@JeppBookActivity, "FAA standards · ${o.getString("x")}"))
        val card = groupCard().apply { setPadding(dp(14), dp(12), dp(14), dp(12)) }
        card.addView(EfbUi.text(this@JeppBookActivity, o.getString("c"), 15f * scale, EfbUi.TEXT, bold = true))
        card.addView(bodyText(o.getString("o"), 13f, highlight, EfbUi.DIM).apply { setPadding(0, dp(3), 0, dp(2)) })
        fun part(name: String, key: String, open: Boolean) {
            val l = o.getJSONArray(key)
            if (l.length() == 0) return
            val body = LinearLayout(this@JeppBookActivity).apply { orientation = LinearLayout.VERTICAL }
            for (k in 0 until l.length()) {
                val e = l.getJSONArray(k)
                body.addView(LinearLayout(this@JeppBookActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0)
                    addView(EfbUi.text(this@JeppBookActivity, e.getString(0), 12f * scale, EfbUi.ACCENT, bold = true), LinearLayout.LayoutParams((dp(42) * scale).toInt(), -2))
                    addView(bodyText(e.getString(1), 13.5f, highlight).apply { setLineSpacing(0f, 1.15f) }, LinearLayout.LayoutParams(0, -2, 1f))
                })
            }
            val hit = highlight != null && l.toString().contains(highlight, true)
            body.visibility = if (open || hit) View.VISIBLE else View.GONE
            val head = EfbUi.text(this@JeppBookActivity, "", 13.5f * scale, EfbUi.ACCENT, bold = true).apply { setPadding(0, dp(11), 0, dp(3)) }
            fun label() { head.text = (if (body.visibility == View.VISIBLE) "▾  " else "▸  ") + "$name (${l.length()})" }
            label()
            head.setOnClickListener { body.visibility = if (body.visibility == View.VISIBLE) View.GONE else View.VISIBLE; label() }
            card.addView(head, LinearLayout.LayoutParams(-1, -2)); card.addView(body)
        }
        part("Skills", "s", true); part("Knowledge", "k", o.getJSONArray("s").length() == 0); part("Risk management", "r", false)
        addView(card)
    }

    private fun figure(name: String, w: Int, h: Int, caption: String): View {
        // The place is kept at the file's own shape from the start, so nothing jumps when the picture
        // arrives; a small picture is shown at its own size rather than blown up until it blurs.
        val img = object : ImageView(this) {
            override fun onMeasure(ws: Int, hs: Int) {
                val room = MeasureSpec.getSize(ws)
                val wide = minOf(room, (w * 1.15f * resources.displayMetrics.density).toInt())
                setMeasuredDimension(wide, wide * h / w)
            }
        }.apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = EfbUi.cardBg(this@JeppBookActivity, 0xFFFFFFFF.toInt(), 12); clipToOutline = true
            contentDescription = caption
        }
        img.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14); gravity = Gravity.CENTER_HORIZONTAL }
        Thread {
            val bm = try { assets.open("jepp/$name").use { BitmapFactory.decodeStream(it) } } catch (e: Exception) { null }
            runOnUiThread { if (bm != null) img.setImageBitmap(bm) }
        }.start()
        img.setOnClickListener { zoom(name) }
        return img
    }

    /** A figure alone, full screen, to pinch and pan. */
    private fun zoom(name: String) {
        val d = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val f = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        val z = ZoomImageView(this)
        f.addView(z, FrameLayout.LayoutParams(-1, -1))
        f.addView(TextView(this).apply {
            text = "✕"; textSize = 20f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x99000000.toInt()) }
            setOnClickListener { d.dismiss() }
        }, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.TOP or Gravity.END).apply { setMargins(dp(12), dp(40), dp(14), 0) })
        d.setContentView(f); d.show()
        Thread {
            val bm = try { assets.open("jepp/$name").use { BitmapFactory.decodeStream(it) } } catch (e: Exception) { null }
            runOnUiThread { if (bm != null) { z.setImageBitmap(bm); z.fit() } }
        }.start()
    }
}
