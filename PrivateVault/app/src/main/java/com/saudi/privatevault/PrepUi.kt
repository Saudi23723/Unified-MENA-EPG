package com.saudi.privatevault

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/** The pieces the test-prep pages are made of. */
object PrepUi {
    val LEVEL get() = intArrayOf(EfbUi.BAD, EfbUi.WARN, EfbUi.GOOD)
    /** Red, yellow or green for a score: under 60, under 80, and from 80. */
    fun score(pct: Int) = if (pct >= 80) EfbUi.GOOD else if (pct >= 60) EfbUi.WARN else EfbUi.BAD
    private fun soft(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)

    /** "TAKEOFF & LANDING" as a title. */
    fun topic(t: String) = t.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    fun rows(ctx: Context) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun line(ctx: Context) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    fun group(ctx: Context) = rows(ctx).apply { background = EfbUi.cardBg(ctx, EfbUi.CARD, 16).apply { setStroke(0, 0) }; clipToOutline = true }
    fun rule(ctx: Context, into: LinearLayout, start: Int = 16) = into.addView(View(ctx).apply { setBackgroundColor(EfbUi.CARD_LINE) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = EfbUi.dp(ctx, start) })

    fun button(ctx: Context, label: String, colour: Int = EfbUi.ACCENT, filled: Boolean = true, go: () -> Unit) = TextView(ctx).apply {
        text = label; textSize = 15.5f; typeface = EfbUi.MEDIUM; gravity = Gravity.CENTER; minHeight = EfbUi.dp(ctx, 50)
        setTextColor(if (filled) 0xFFFFFFFF.toInt() else colour); setPadding(EfbUi.dp(ctx, 18), EfbUi.dp(ctx, 10), EfbUi.dp(ctx, 18), EfbUi.dp(ctx, 10))
        background = GradientDrawable().apply { cornerRadius = EfbUi.dp(ctx, 14).toFloat(); if (filled) setColor(colour) else { setColor(soft(colour, 0x1F)) } }
        EfbUi.pressable(this, go)
    }

    /** A choice among a few: lit when it is on. */
    fun chip(ctx: Context, label: String, on: Boolean, go: () -> Unit) = TextView(ctx).apply {
        text = label; textSize = 14f; typeface = EfbUi.MEDIUM; gravity = Gravity.CENTER; minHeight = EfbUi.dp(ctx, 42)
        setPadding(EfbUi.dp(ctx, 15), EfbUi.dp(ctx, 8), EfbUi.dp(ctx, 15), EfbUi.dp(ctx, 8)); lit(this, on)
        setOnClickListener { go() }
    }
    fun lit(v: TextView, on: Boolean) {
        v.isSelected = on
        v.setTextColor(if (on) 0xFFFFFFFF.toInt() else EfbUi.TEXT)
        v.background = GradientDrawable().apply { cornerRadius = EfbUi.dp(v.context, 21).toFloat(); setColor(if (on) EfbUi.ACCENT else EfbUi.BAND) }
    }

    /** Views laid out in lines as wide as the page, each as wide as it needs. */
    class Flow(ctx: Context, private val gap: Int = EfbUi.dp(ctx, 8)) : android.view.ViewGroup(ctx) {
        override fun onMeasure(ws: Int, hs: Int) {
            val w = MeasureSpec.getSize(ws); var x = 0; var y = 0; var tall = 0
            for (i in 0 until childCount) { val c = getChildAt(i); if (c.visibility == View.GONE) continue
                c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
                if (x > 0 && x + c.measuredWidth > w) { x = 0; y += tall + gap; tall = 0 }
                x += c.measuredWidth + gap; tall = maxOf(tall, c.measuredHeight) }
            setMeasuredDimension(w, y + tall)
        }
        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l; var x = 0; var y = 0; var tall = 0
            for (i in 0 until childCount) { val c = getChildAt(i); if (c.visibility == View.GONE) continue
                if (x > 0 && x + c.measuredWidth > w) { x = 0; y += tall + gap; tall = 0 }
                c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight); x += c.measuredWidth + gap; tall = maxOf(tall, c.measuredHeight) }
        }
    }

    /** A row of a group: an icon on its colour, a title, what it is, and what stands at the end of it. */
    fun row(ctx: Context, icon: String, colour: Int, title: String, sub: String, end: String = "›", endColour: Int = EfbUi.DIM, go: () -> Unit) = line(ctx).apply {
        fun dp(v: Int) = EfbUi.dp(ctx, v)
        setPadding(dp(14), dp(12), dp(14), dp(12)); setBackgroundResource(R.drawable.item_focus_bg); minimumHeight = dp(62)
        addView(EfbUi.text(ctx, icon, 19f).apply { gravity = Gravity.CENTER
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(soft(colour, 0x30)) } }, LinearLayout.LayoutParams(dp(42), dp(42)))
        addView(rows(ctx).apply {
            addView(EfbUi.text(ctx, title, 16f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM })
            if (sub.isNotEmpty()) addView(EfbUi.text(ctx, sub, 13f, EfbUi.DIM).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14); marginEnd = dp(10) })
        addView(EfbUi.text(ctx, end, if (end == "›") 24f else 14f, if (end == "›") EfbUi.DIM else endColour, bold = end != "›"))
        setOnClickListener { go() }
    }

    /** A tall tile for the front page. */
    fun tile(ctx: Context, icon: String, colour: Int, title: String, sub: String, go: () -> Unit) = rows(ctx).apply {
        fun dp(v: Int) = EfbUi.dp(ctx, v)
        background = EfbUi.cardBg(ctx, EfbUi.CARD, 18).apply { setStroke(0, 0) }; setPadding(dp(16), dp(16), dp(14), dp(16)); minimumHeight = dp(136)
        addView(EfbUi.text(ctx, icon, 22f).apply { gravity = Gravity.CENTER
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(soft(colour, 0x33)) } }, LinearLayout.LayoutParams(dp(46), dp(46)))
        addView(EfbUi.text(ctx, title, 16.5f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; setPadding(0, dp(12), 0, dp(2)) })
        addView(EfbUi.text(ctx, sub, 13f, EfbUi.DIM).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; tag = "sub" })
        contentDescription = title
        EfbUi.pressable(this, go)
    }

    /** Tiles side by side, as many as the page has room for. */
    fun tiles(ctx: Context, into: LinearLayout, list: List<View>) {
        val cols = if (ctx.resources.configuration.screenWidthDp >= 840) 4 else if (ctx.resources.configuration.screenWidthDp >= 600) 3 else 2
        val gap = EfbUi.dp(ctx, 10)
        for (part in list.chunked(cols)) {
            val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until cols) r.addView(part.getOrNull(k) ?: View(ctx), LinearLayout.LayoutParams(0, if (k < part.size) -1 else 1, 1f).apply { if (k > 0) marginStart = gap })
            into.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
        }
    }

    /** A named bar: how much of it is right, and how much has been asked at all. */
    fun bar(ctx: Context, name: String, right: Int, asked: Int, of: Int, go: () -> Unit) = rows(ctx).apply {
        fun dp(v: Int) = EfbUi.dp(ctx, v)
        val pct = PrepBank.percent(right, asked); val c = if (asked == 0) EfbUi.DIM else score(pct)
        setPadding(dp(16), dp(13), dp(16), dp(13)); setBackgroundResource(R.drawable.item_focus_bg)
        addView(line(ctx).apply {
            addView(EfbUi.text(ctx, name, 15.5f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(EfbUi.text(ctx, if (asked == 0) "—" else "$pct%", 17f, c, bold = true))
        })
        addView(Strip(ctx, right.toFloat() / of.coerceAtLeast(1), asked.toFloat() / of.coerceAtLeast(1), c), LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(9); bottomMargin = dp(7) })
        addView(EfbUi.text(ctx, if (asked == 0) "$of questions, none answered yet" else "$right right of $asked answered, $of in the book", 12.5f, EfbUi.DIM))
        setOnClickListener { go() }
    }

    class Strip(ctx: Context, private val a: Float, private val b: Float, private val c: Int) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(k: Canvas) {
            val r = height / 2f
            p.color = EfbUi.BAND; k.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
            for ((v, col) in listOf(b to soft(c, 0x55), a to c)) if (v > 0) { p.color = col; k.drawRoundRect(0f, 0f, maxOf(width * v.coerceAtMost(1f), height.toFloat()), height.toFloat(), r, r, p) }
        }
    }

    /** A ring filled to [to] of a hundred, its number in the middle. */
    class Ring(ctx: Context, private val to: Int, private val big: String, private val colour: Int, private val ink: Int = EfbUi.TEXT, private val ground: Int = EfbUi.BAND) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = RectF(); private var at = 0f
        init { animate().setUpdateListener { v -> at = v.animatedFraction; invalidate() }.alpha(1f).setDuration(700).setInterpolator(DecelerateInterpolator()).start(); alpha = 0.999f }
        override fun onDraw(c: Canvas) {
            val w = minOf(width, height).toFloat(); val t = w * 0.1f
            r.set(width / 2f - w / 2 + t / 2, height / 2f - w / 2 + t / 2, width / 2f + w / 2 - t / 2, height / 2f + w / 2 - t / 2)
            p.style = Paint.Style.STROKE; p.strokeWidth = t; p.strokeCap = Paint.Cap.ROUND
            p.color = ground; c.drawArc(r, 0f, 360f, false, p)
            if (to > 0) { p.color = colour; c.drawArc(r, -90f, 3.6f * to.coerceAtMost(100) * at, false, p) }
            p.style = Paint.Style.FILL; p.color = ink; p.textAlign = Paint.Align.CENTER; p.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            p.textSize = w * (if (big.length > 4) 0.2f else 0.27f); c.drawText(big, width / 2f, height / 2f - (p.ascent() + p.descent()) / 2, p)
        }
    }

    fun dot(ctx: Context, level: Int, size: Int = 14) = View(ctx).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(LEVEL[level]) }; layoutParams = LinearLayout.LayoutParams(EfbUi.dp(ctx, size), EfbUi.dp(ctx, size)) }

    fun clock(s: Int) = if (s >= 3600) "%d:%02d:%02d".format(java.util.Locale.US, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(java.util.Locale.US, s / 60, s % 60)
    fun date(t: Long): String = java.text.SimpleDateFormat("d MMM", java.util.Locale.US).format(java.util.Date(t))
    fun s(n: Int, one: String, many: String = one + "s") = if (n == 1) "1 $one" else "$n $many"
}
