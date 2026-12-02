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
        T("default", "SAUDI.TV (default)", 0xFF0B1222.toInt(), 0xFF070A12.toInt(), 0x2610B981, 0x228B5CF6,
            0xFF16284A.toInt(), 0xFFF4F6FB.toInt(), 0xFF0D1A30.toInt(), 0xFF00D68F.toInt()),
        T("jordan", "Jordan 🇯🇴", 0xFF0E0E0E.toInt(), 0xFF050505.toInt(), 0x33CE1126, 0x26007A3D,
            0xFF1C1C1C.toInt(), 0xFFFFFFFF.toInt(), 0xFF111111.toInt(), 0xFFCE1126.toInt(),
            intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF007A3D.toInt(), 0xFFCE1126.toInt())),
        T("usa", "USA 🇺🇸", 0xFF0A1430.toInt(), 0xFF050A1C.toInt(), 0x33B22234, 0x333C3B6E,
            0xFF13224A.toInt(), 0xFFFFFFFF.toInt(), 0xFF0A1430.toInt(), 0xFFB22234.toInt(),
            intArrayOf(0xFFB22234.toInt(), 0xFFFFFFFF.toInt(), 0xFF3C3B6E.toInt())),
        // reimagined (owner, 1 Dec 2026: "beautiful, powerful and modern, like the USA one"): each one has its own
        // band across the top (a smooth blend), strong glows, tiles in its colour and its accent on the logo and bars
        T("neon", "Neon", 0xFF070B1A.toInt(), 0xFF0B0620.toInt(), 0x5522D3EE, 0x55E879F9,
            0xFF121A33.toInt(), 0xFFE0F7FF.toInt(), 0xFF06101F.toInt(), 0xFF22D3EE.toInt(),
            intArrayOf(0xFF22D3EE.toInt(), 0xFFA855F7.toInt(), 0xFFE879F9.toInt()), true),
        T("ember", "Ember", 0xFF160806.toInt(), 0xFF0A0404.toInt(), 0x55F97316, 0x40EF4444,
            0xFF2A120C.toInt(), 0xFFFFEDD5.toInt(), 0xFF2A0F05.toInt(), 0xFFFB923C.toInt(),
            intArrayOf(0xFFF59E0B.toInt(), 0xFFF97316.toInt(), 0xFFEF4444.toInt()), true),
        T("ocean", "Ocean", 0xFF041420.toInt(), 0xFF020A12.toInt(), 0x500EA5E9, 0x4014B8A6,
            0xFF0B2433.toInt(), 0xFFE0F2FE.toInt(), 0xFF04202E.toInt(), 0xFF38BDF8.toInt(),
            intArrayOf(0xFF0EA5E9.toInt(), 0xFF14B8A6.toInt(), 0xFF5EEAD4.toInt()), true),
        T("gold", "Royal gold", 0xFF0E0A1F.toInt(), 0xFF06040E.toInt(), 0x507C3AED, 0x30F5C542,
            0xFF1C1538.toInt(), 0xFFF5C542.toInt(), 0xFF1A1206.toInt(), 0xFFF5C542.toInt(),
            intArrayOf(0xFF7C3AED.toInt(), 0xFFC084FC.toInt(), 0xFFF5C542.toInt()), true),
        T("emerald", "Emerald", 0xFF04140D.toInt(), 0xFF020906.toInt(), 0x5010B981, 0x26A3E635,
            0xFF0B2A1D.toInt(), 0xFFD1FAE5.toInt(), 0xFF042016.toInt(), 0xFF34D399.toInt(),
            intArrayOf(0xFF059669.toInt(), 0xFF34D399.toInt(), 0xFFA3E635.toInt()), true),
        T("carbon", "Carbon red", 0xFF0E0E11.toInt(), 0xFF050506.toInt(), 0x45E11D48, 0x12FFFFFF,
            0xFF1C1C21.toInt(), 0xFFFFFFFF.toInt(), 0xFF111111.toInt(), 0xFFE11D48.toInt(),
            intArrayOf(0xFF9F1239.toInt(), 0xFFE11D48.toInt(), 0xFFFB7185.toInt()), true),
    )

    /** the thin edge of the tiles: the theme's accent, faint (the default keeps its white edge) */
    fun edge(t: T): Int = if (t.key == "default") 0x26FFFFFF else (t.accent and 0x00FFFFFF) or 0x40000000

    var key: String
        get() = App.prefs.getString("theme", "default") ?: "default"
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
}
