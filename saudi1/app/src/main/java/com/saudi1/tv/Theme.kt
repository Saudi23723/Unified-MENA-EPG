package com.saudi1.tv

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable

/** Home themes (owner, 1 Dec 2026): Settings › Theme. Each one: the background (two colours and two soft glows),
 *  the tiles' colour at rest, the colour of the focused tile and its text, the accent, and a thin band of the
 *  flag / team colours along the top of Home. Default stays as it was. */
object Theme {
    class T(val key: String, val name: String, val bg1: Int, val bg2: Int, val glow1: Int, val glow2: Int,
            val tile: Int, val focus: Int, val ink: Int, val accent: Int, val band: IntArray = intArrayOf(), val smooth: Boolean = false)

    val all = listOf(
        T("default", "SAUDI.TV (default)", 0xFF0A1430.toInt(), 0xFF070A12.toInt(), 0x264F7FE0, 0x223C3B6E,
            0xFF13224A.toInt(), 0xFFF4F6FB.toInt(), 0xFF0A1430.toInt(), 0xFF4F7FE0.toInt(),
            intArrayOf(0xFFB22234.toInt(), 0xFFFFFFFF.toInt(), 0xFF3C3B6E.toInt())),  // USA calm: the flag's stripes along the bottom of Home
        // the other themes removed (owner, 2 Dec 2026: "remove all themes, keep only the default one"): a theme saved
        // on a device falls back to this one (now: the first in the list)
    )

    /** the tiles' edge: the same faint white line in every theme (owner, 1 Dec 2026: no coloured edges) */
    fun edge(t: T): Int = 0x26FFFFFF

    var key: String
        get() = (App.prefs.getString("theme", "default") ?: "default").takeIf { k -> all.any { it.key == k } } ?: "default"
        set(v) = App.prefs.edit().putString("theme", v).apply()
    val now: T get() = all.firstOrNull { it.key == key } ?: all[0]

    fun background(t: T = now, radius: Float = 1100f): Drawable {
        val base = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(t.bg1, t.bg2))
        fun glow(c: Int, x: Float, y: Float) = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT; colors = intArrayOf(c, c and 0x00FFFFFF)
            setGradientCenter(x, y); gradientRadius = radius
        }
        return LayerDrawable(arrayOf(base, glow(t.glow1, 0.08f, 0.05f), glow(t.glow2, 0.95f, 1f)))
    }

    /** the thin band of colours along the top (none for the default theme) */
    fun band(c: Context, t: T = now): android.view.View? {
        if (t.band.isEmpty()) return null
        if (t.smooth) return android.view.View(c).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, t.band) }
        return android.widget.LinearLayout(c).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            for (col in t.band) addView(android.view.View(c).apply { setBackgroundColor(col) }, android.widget.LinearLayout.LayoutParams(0, -1, 1f))
        }
    }

    /** SAUDI★TV (owner, 18 Dec 2026): the letters white, a small red star in place of the dot, sitting a little low */
    fun logo(): CharSequence {
        val t = android.text.SpannableString("SAUDI\u2605TV")
        t.setSpan(android.text.style.ForegroundColorSpan(0xFFD02A40.toInt()), 5, 6, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        t.setSpan(android.text.style.RelativeSizeSpan(0.62f), 5, 6, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        t.setSpan(object : android.text.style.MetricAffectingSpan() {
            override fun updateDrawState(tp: android.text.TextPaint) { tp.baselineShift -= (tp.textSize * 0.04f).toInt() }
            override fun updateMeasureState(tp: android.text.TextPaint) { tp.baselineShift -= (tp.textSize * 0.04f).toInt() }
        }, 5, 6, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return t
    }
}
