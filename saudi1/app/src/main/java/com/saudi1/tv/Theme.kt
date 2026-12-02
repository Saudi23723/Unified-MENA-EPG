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
            val tile: Int, val focus: Int, val ink: Int, val accent: Int, val band: IntArray = intArrayOf())

    val all = listOf(
        T("default", "SAUDI.TV (default)", 0xFF0B1222.toInt(), 0xFF070A12.toInt(), 0x2610B981, 0x228B5CF6,
            0xFF16284A.toInt(), 0xFFF4F6FB.toInt(), 0xFF0D1A30.toInt(), 0xFF00D68F.toInt()),
        T("jordan", "Jordan 🇯🇴", 0xFF0E0E0E.toInt(), 0xFF050505.toInt(), 0x33CE1126, 0x26007A3D,
            0xFF1C1C1C.toInt(), 0xFFFFFFFF.toInt(), 0xFF111111.toInt(), 0xFFCE1126.toInt(),
            intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF007A3D.toInt(), 0xFFCE1126.toInt())),
        T("usa", "USA 🇺🇸", 0xFF0A1430.toInt(), 0xFF050A1C.toInt(), 0x33B22234, 0x333C3B6E,
            0xFF13224A.toInt(), 0xFFFFFFFF.toInt(), 0xFF0A1430.toInt(), 0xFFB22234.toInt(),
            intArrayOf(0xFFB22234.toInt(), 0xFFFFFFFF.toInt(), 0xFF3C3B6E.toInt())),
        // modern ones (owner, 1 Dec 2026: "nice, modern and clear"), shown by their colours, not by name
        T("midnight", "Midnight", 0xFF0A0F1F.toInt(), 0xFF04060D.toInt(), 0x3322D3EE, 0x336366F1,
            0xFF141C33.toInt(), 0xFFF1F5FF.toInt(), 0xFF0A0F1F.toInt(), 0xFF22D3EE.toInt()),
        T("graphite", "Graphite", 0xFF141416.toInt(), 0xFF09090A.toInt(), 0x14FFFFFF, 0x26F59E0B,
            0xFF202024.toInt(), 0xFFF5F5F5.toInt(), 0xFF111111.toInt(), 0xFFF59E0B.toInt()),
        T("aurora", "Aurora", 0xFF06141A.toInt(), 0xFF050A12.toInt(), 0x3814B8A6, 0x33A855F7,
            0xFF0F2530.toInt(), 0xFF5EEAD4.toInt(), 0xFF04201C.toInt(), 0xFF5EEAD4.toInt()),
        T("sunset", "Sunset", 0xFF1A0B12.toInt(), 0xFF0B0608.toInt(), 0x40F97316, 0x33DB2777,
            0xFF2A1420.toInt(), 0xFFFDBA74.toInt(), 0xFF2A0F05.toInt(), 0xFFF97316.toInt()),
        T("royal", "Royal", 0xFF120A24.toInt(), 0xFF07040F.toInt(), 0x408B5CF6, 0x26F472B6,
            0xFF221640.toInt(), 0xFFC4B5FD.toInt(), 0xFF1A0B3A.toInt(), 0xFFA78BFA.toInt()),
        T("emerald", "Emerald", 0xFF06140E.toInt(), 0xFF030806.toInt(), 0x3310B981, 0x2234D399,
            0xFF0E2A1E.toInt(), 0xFF6EE7B7.toInt(), 0xFF042016.toInt(), 0xFF10B981.toInt()),
    )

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
        return android.widget.LinearLayout(c).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            for (col in t.band) addView(android.view.View(c).apply { setBackgroundColor(col) }, android.widget.LinearLayout.LayoutParams(0, -1, 1f))
        }
    }
}
