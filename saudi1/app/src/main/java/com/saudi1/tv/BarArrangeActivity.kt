package com.saudi1.tv

import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The player's options bar, arranged like Arrange (owner, 16 Dec 2026: "from the settings, like the Arrange
 *  selection"): Live TV / Movies & Series on top, the bar's buttons in their order below.
 *  OK on a button: show / hide it. Hold OK: Move — it turns green and is carried with ▲▼, OK drops it there.
 *  Saved for this device (TvUi.arranged reads the same keys); Reset goes back to the app's order. */
class BarArrangeActivity : BaseActivity() {
    private val d by lazy { resources.displayMetrics.density }
    private var tab = 0                      // 0 Live TV, 1 Movies & Series
    private val screen get() = if (tab == 0) "live" else "vod"
    private var keys = mutableListOf<String>()
    private var hidden = mutableSetOf<String>()
    private var moving = -1
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private val tabs = ArrayList<TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = intent.getIntExtra("tab", 0)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(getColor(R.color.bg))
            setPadding((48 * d).toInt(), (32 * d).toInt(), (48 * d).toInt(), (24 * d).toInt())
        }
        root.addView(TextView(this).apply { text = "Customize the player bar"; textSize = 26f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        root.addView(TextView(this).apply {
            text = "OK: show / hide  ·  Hold OK: Move — ▲▼ carry it, OK to drop"; textSize = 14f; setTextColor(0x99FFFFFF.toInt())
            setPadding(0, (6 * d).toInt(), 0, (16 * d).toInt())
        })
        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Live TV", "Movies & Series").forEachIndexed { i, t ->
            val tv = TextView(this).apply {
                text = t; textSize = 17f; isFocusable = true; isClickable = true; gravity = Gravity.CENTER
                setPadding((22 * d).toInt(), (10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt())
                setOnClickListener { tab = i; load() }
                setOnFocusChangeListener { _, _ -> paintTabs() }
            }
            tabs += tv
            tabRow.addView(tv, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (12 * d).toInt() })
        }
        root.addView(tabRow)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, (14 * d).toInt(), 0, 0) }
        scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        load()
        tabs[tab].post { (list.getChildAt(0) ?: tabs[tab]).requestFocus() }
    }

    private fun paintTabs() {
        tabs.forEachIndexed { i, tv ->
            val f = tv.isFocused
            tv.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 30 * d; setColor(when { f -> getColor(R.color.accent); i == tab -> 0x40FFFFFF; else -> 0x14FFFFFF })
            }
            tv.setTextColor(if (f) 0xFF0A1430.toInt() else 0xFFFFFFFF.toInt())
        }
    }

    private fun load() {
        keys = TvUi.savedOrder(this, screen).toMutableList()
        hidden = TvUi.savedHidden(screen).toMutableSet()
        moving = -1
        paintTabs(); draw(0)
    }

    private fun save() = TvUi.saveBar(screen, keys, hidden)

    private fun draw(focus: Int) {
        list.removeAllViews()
        keys.forEachIndexed { i, k ->
            val shown = k !in hidden
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isFocusable = true; isClickable = true
                setPadding((18 * d).toInt(), (12 * d).toInt(), (18 * d).toInt(), (12 * d).toInt())
            }
            val num = TextView(this).apply { text = "${i + 1}"; textSize = 15f; setTextColor(0x80FFFFFF.toInt()); minWidth = (34 * d).toInt() }
            val name = TextView(this).apply { text = k; textSize = 18f; setTextColor(if (shown) 0xFFFFFFFF.toInt() else 0x80FFFFFF.toInt()) }
            val state = TextView(this).apply { text = if (i == moving) "▲▼  Moving" else if (shown) "Shown" else "✕  Hidden"; textSize = 14f; setTextColor(0xB3FFFFFF.toInt()) }
            row.addView(num); row.addView(name, LinearLayout.LayoutParams(0, -2, 1f)); row.addView(state)
            fun paint(f: Boolean) {
                val bg = when { i == moving -> getColor(R.color.accent); f -> 0xFFFFFFFF.toInt(); else -> 0x0FFFFFFF }
                row.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 12 * d; setColor(bg) }
                val dark = i == moving || f
                name.setTextColor(if (dark) 0xFF0A1430.toInt() else if (shown) 0xFFFFFFFF.toInt() else 0x80FFFFFF.toInt())
                state.setTextColor(if (dark) 0xCC0A1430.toInt() else 0xB3FFFFFF.toInt()); num.setTextColor(if (dark) 0x990A1430.toInt() else 0x80FFFFFF.toInt())
            }
            paint(false); row.setOnFocusChangeListener { _, f -> paint(f) }
            row.setOnClickListener {
                if (moving >= 0) { moving = -1; save(); draw(i) }
                else { if (shown) hidden += k else hidden -= k; save(); draw(i) }
            }
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (6 * d).toInt() })
        }
        // Reset
        val reset = TextView(this).apply {
            text = "↺   Reset to the app's order"; textSize = 17f; isFocusable = true; isClickable = true
            setPadding((18 * d).toInt(), (14 * d).toInt(), (18 * d).toInt(), (14 * d).toInt())
            setOnClickListener { TvUi.resetBar(screen); load() }
            setOnFocusChangeListener { v, f ->
                v.background = if (f) android.graphics.drawable.GradientDrawable().apply { cornerRadius = 12 * d; setColor(0xFFFFFFFF.toInt()) } else null
                setTextColor(if (f) 0xFF0A1430.toInt() else 0xFFFFFFFF.toInt())
            }
            setTextColor(0xFFFFFFFF.toInt())
        }
        list.addView(reset, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * d).toInt() })
        list.post { list.getChildAt(focus.coerceIn(0, list.childCount - 1))?.let { it.requestFocus(); scroll.smoothScrollTo(0, (it.top - (120 * d).toInt()).coerceAtLeast(0)) } }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val f = currentFocus
        val i = if (f != null && f.parent === list) list.indexOfChild(f) else -1
        val onKey = i in keys.indices
        // hold OK on a button: pick it up
        if (onKey && moving < 0 && (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER) && e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 1) {
            moving = i; draw(i); return true
        }
        if (onKey && moving >= 0 && (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER) && e.action == KeyEvent.ACTION_UP && e.eventTime - e.downTime >= 450) return true
        if (moving >= 0) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (e.action == KeyEvent.ACTION_DOWN) {
                        val to = (moving + if (e.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1).coerceIn(0, keys.size - 1)
                        if (to != moving) { val k = keys.removeAt(moving); keys.add(to, k); moving = to; draw(to) }
                    }
                    return true
                }
                KeyEvent.KEYCODE_BACK -> { if (e.action == KeyEvent.ACTION_UP) { val at = moving; moving = -1; save(); draw(at) }; return true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> return true
            }
        }
        // ▲ on the first button: the tabs
        if (e.keyCode == KeyEvent.KEYCODE_DPAD_UP && i == 0 && e.action == KeyEvent.ACTION_DOWN) { tabs[tab].requestFocus(); return true }
        return super.dispatchKeyEvent(e)
    }
}
