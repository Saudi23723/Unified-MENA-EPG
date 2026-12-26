package com.saudi.privatevault

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The floating look of the reader: rounded see-through bars over the page, light or dark with the device. */
object Glass {
    val light get() = EfbUi.pick(0, 1) == 1
    val ink get() = if (light) 0xFF1C1C1E.toInt() else 0xFFFFFFFF.toInt()
    val dim get() = if (light) 0xFF6C6C70.toInt() else 0xFFAEAEB2.toInt()
    val fill get() = if (light) 0xF5FBFBFD.toInt() else 0xF02C2C2E.toInt()
    val edge get() = if (light) 0x1F000000 else 0x2EFFFFFF
    val press get() = if (light) 0x1A000000 else 0x26FFFFFF
    val lit get() = if (light) 0x14000000 else 0x33FFFFFF
    const val ACCENT = 0xFF0A84FF.toInt()
    /** What the pages lie on. */
    val desk get() = if (light) 0xFFE5E5EA.toInt() else 0xFF161618.toInt()

    fun dp(c: Context, v: Number) = (v.toFloat() * c.resources.displayMetrics.density).toInt()

    fun pill(c: Context, radius: Number, color: Int = fill) = GradientDrawable().apply { cornerRadius = dp(c, radius).toFloat(); setColor(color); setStroke(maxOf(1, dp(c, 0.8f)), edge) }
    fun round(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    fun ripple(radiusPx: Float, on: Boolean = false) = RippleDrawable(ColorStateList.valueOf(press),
        if (on) GradientDrawable().apply { cornerRadius = radiusPx; setColor(lit) } else null, GradientDrawable().apply { cornerRadius = radiusPx; setColor(-1) })

    fun button(c: Context, icon: Int, label: Int, size: Int = 44, pad: Int = 11, go: (View) -> Unit) = ImageButton(c).apply {
        setImageResource(icon); contentDescription = c.getString(label); tooltipText = c.getString(label); imageTintList = ColorStateList.valueOf(ink)
        scaleType = ImageView.ScaleType.CENTER_INSIDE; background = ripple(dp(c, size) / 2f); val p = dp(c, pad); setPadding(p, p, p, p); setOnClickListener { go(it) }
    }

    /** Paper lying on the desk: a soft shadow round a page. [k]: how large the canvas is drawn on the screen. */
    fun shadow(c: Canvas, r: RectF, k: Float, d: Float) {
        val s = d / k.coerceAtLeast(0.01f)
// Only the thin edge outside the paper is painted: this runs on every frame of a page being turned.
        for (i in 7 downTo 1) { val g = i * 1.6f * s; val l = r.left - g; val t = r.top - g * 0.4f; val e = r.right + g; val f = r.bottom + g * 1.4f
            c.drawRect(l, t, e, r.top, soft); c.drawRect(l, r.bottom, e, f, soft); c.drawRect(l, r.top, r.left, r.bottom, soft); c.drawRect(r.right, r.top, e, r.bottom, soft) }
    }
    private val soft = Paint().apply { color = 0x09000000 }

    private const val POP = "glass_pop"
    fun closePop(root: FrameLayout) { root.findViewWithTag<View>(POP)?.let { root.removeView(it) } }

    /** A small card beside what was touched; a tap anywhere else puts it away. */
    fun pop(root: FrameLayout, anchor: View, width: Int, closed: () -> Unit = {}, build: (LinearLayout, close: () -> Unit) -> Unit) {
        closePop(root); val c = root.context
        val shade = FrameLayout(c).apply { tag = POP; elevation = dp(c, 24).toFloat(); isClickable = true; layoutDirection = View.LAYOUT_DIRECTION_LTR; clipChildren = false }
        val close = { root.removeView(shade); closed() }
        shade.setOnClickListener { close() }
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12)) }
        val card = android.widget.ScrollView(c).apply { background = pill(c, 22, fill or 0xFF000000.toInt()); elevation = dp(c, 12).toFloat(); isClickable = true; clipToOutline = true; isVerticalScrollBarEnabled = false; addView(col) }
        build(col, close)
        shade.addView(card, FrameLayout.LayoutParams(dp(c, width), -2)); card.visibility = View.INVISIBLE
        root.addView(shade, FrameLayout.LayoutParams(-1, -1))
        card.post {
            val a = IntArray(2); anchor.getLocationInWindow(a); val o = IntArray(2); root.getLocationInWindow(o); val g = dp(c, 14)
            val x = a[0] - o[0]; val y = a[1] - o[1]; val w = card.width; val h = card.height
            // Clear of the whole bar the touched key is on: beside a standing one, above or below a lying one.
            var bar: View = anchor; while (bar.parent is View && bar.parent !== root) bar = bar.parent as View
            val t = IntArray(2); bar.getLocationInWindow(t); val bx = t[0] - o[0]; val by = t[1] - o[1]
            val side = bar.height > bar.width
            val left = if (side) (if (bx < root.width / 2) bx + bar.width + g / 2 else bx - w - g / 2) else x + anchor.width / 2 - w / 2
            val up = if (side) y + anchor.height / 2 - h / 2 else if (by < root.height / 2) by + bar.height + g / 2 else by - h - g / 2
            card.translationX = left.coerceIn(g / 2, maxOf(g / 2, root.width - w - g / 2)).toFloat(); card.translationY = up.coerceIn(g / 2, maxOf(g / 2, root.height - h - g / 2)).toFloat()
            card.visibility = View.VISIBLE; card.alpha = 0f; card.scaleX = 0.94f; card.scaleY = 0.94f
            card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(140).start()
        }
    }

    fun text(c: Context, t: CharSequence, size: Float = 15f, color: Int = ink) = TextView(c).apply { text = t; textSize = size; setTextColor(color); typeface = EfbUi.MEDIUM; gravity = Gravity.CENTER_VERTICAL }
}
