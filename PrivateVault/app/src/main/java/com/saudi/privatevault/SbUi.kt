package com.saudi.privatevault

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView

/** The look the study book's two screens share: dark cards, round keys. */
object SbUi {
    const val BACK = 0xFF0C0F14.toInt(); const val CARD = 0xFF171B22.toInt(); const val CELL = 0xFF1F252E.toInt()
    const val CHIP = 0xFF1B2029.toInt(); const val DIM = 0xFF8D96A3.toInt(); const val WORDS = 0xFFC9D0DA.toInt()
    const val BLUE = 0xFF2D7FF9.toInt(); const val GREEN = 0xFF28B463.toInt(); const val VIOLET = 0xFF7C5CF6.toInt(); const val EDGE = 0x14FFFFFF

    fun rounded(c: Context, colour: Int, r: Int, line: Int = 0) = GradientDrawable().apply { setColor(colour); cornerRadius = EfbUi.dp(c, r).toFloat(); if (line != 0) setStroke(maxOf(1, EfbUi.dp(c, 1)), line) }
    fun pressable(c: Context, colour: Int, r: Int) = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), rounded(c, colour, r), rounded(c, -1, r))
    fun key(c: Context, icon: Int, what: String, colour: Int = 0, r: Int = 17, pad: Int = 7, go: (View) -> Unit) = ImageButton(c).apply {
        setImageResource(icon); imageTintList = ColorStateList.valueOf(0xFFE8EAED.toInt()); contentDescription = what; tooltipText = what
        scaleType = ImageView.ScaleType.CENTER_INSIDE; background = pressable(c, colour, r); EfbUi.dp(c, pad).let { setPadding(it, it, it, it) }; setOnClickListener { go(it) }
    }
    fun chip(c: Context, t: CharSequence, colour: Int = CELL, ink: Int = 0xFFB4BDC9.toInt()) = EfbUi.text(c, t, 12.5f, ink, bold = true).apply {
        background = rounded(c, colour, 14); setPadding(EfbUi.dp(c, 11), EfbUi.dp(c, 5), EfbUi.dp(c, 11), EfbUi.dp(c, 6)); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }

    /** "TAKEOFF & LANDING" as it is read; a name the pilot wrote with small letters stays as it is. */
    fun subject(t: String) = if (t.any { it.isLowerCase() }) t else t.split(' ').joinToString(" ") { w ->
        if (w in SHORT) w else w.lowercase().replaceFirstChar { it.uppercase() } }
    private val SHORT = setOf("ATC", "FAA", "IFR", "VFR", "VOR", "GPS", "METAR", "TAF", "ILS", "ADS-B", "ACS", "CFI", "PPL", "FAR", "AIM", "VMC", "IMC", "CG", "NDB", "DME", "RNAV", "ADM", "CRM")

    /** Things one after another, on to the next line where they do not fit. */
    class Flow(c: Context, private val gap: Int) : ViewGroup(c) {
        private fun run(wide: Int, put: Boolean): Int {
            var x = 0; var y = 0; var high = 0
            for (i in 0 until childCount) { val v = getChildAt(i); val w = minOf(v.measuredWidth, wide)
                if (x > 0 && x + w > wide) { x = 0; y += high + gap; high = 0 }
                if (put) v.layout(x, y, x + w, y + v.measuredHeight)
                x += w + gap; high = maxOf(high, v.measuredHeight) }
            return y + high
        }
        override fun onMeasure(w: Int, h: Int) { val wide = MeasureSpec.getSize(w)
            for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(wide, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(wide, run(wide, false)) }
        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) { run(r - l, true) }
    }

    /** A picture as wide as there is room for and no taller than it can be read whole; its edges are the picture's own. */
    class Pic(c: Context, private val b: android.graphics.Bitmap, private val tall: Int) : ImageView(c) {
        init { setImageBitmap(b); scaleType = ScaleType.FIT_XY }
        override fun onMeasure(w: Int, h: Int) { var wide = MeasureSpec.getSize(w); var high = wide * b.height / b.width.coerceAtLeast(1)
            if (high > tall) { high = tall; wide = tall * b.width / b.height.coerceAtLeast(1) }; setMeasuredDimension(wide, high) }
    }
}
