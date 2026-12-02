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
        T("palestine", "Palestine 🇵🇸", 0xFF0B0F0C.toInt(), 0xFF050605.toInt(), 0x30E4312B, 0x2A009639,
            0xFF1A201B.toInt(), 0xFFFFFFFF.toInt(), 0xFF111111.toInt(), 0xFF009639.toInt(),
            intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF009639.toInt(), 0xFFE4312B.toInt())),
        T("uae", "UAE 🇦🇪", 0xFF08110C.toInt(), 0xFF040806.toInt(), 0x30FF0000, 0x2A00843D,
            0xFF15221A.toInt(), 0xFFFFFFFF.toInt(), 0xFF0A0A0A.toInt(), 0xFF00843D.toInt(),
            intArrayOf(0xFFFF0000.toInt(), 0xFF00843D.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt())),
        T("usa", "USA 🇺🇸", 0xFF0A1430.toInt(), 0xFF050A1C.toInt(), 0x33B22234, 0x333C3B6E,
            0xFF13224A.toInt(), 0xFFFFFFFF.toInt(), 0xFF0A1430.toInt(), 0xFFB22234.toInt(),
            intArrayOf(0xFFB22234.toInt(), 0xFFFFFFFF.toInt(), 0xFF3C3B6E.toInt())),
        T("manutd", "Manchester United", 0xFF160505.toInt(), 0xFF0A0A0A.toInt(), 0x44DA291C, 0x22FBE122,
            0xFF2A0E0E.toInt(), 0xFFDA291C.toInt(), 0xFFFFFFFF.toInt(), 0xFFFBE122.toInt(),
            intArrayOf(0xFFDA291C.toInt(), 0xFF000000.toInt(), 0xFFFBE122.toInt())),
        T("f1", "Formula 1", 0xFF0F0F14.toInt(), 0xFF07070A.toInt(), 0x40E10600, 0x18FFFFFF,
            0xFF1F1F27.toInt(), 0xFFE10600.toInt(), 0xFFFFFFFF.toInt(), 0xFFE10600.toInt(),
            intArrayOf(0xFFE10600.toInt(), 0xFFFFFFFF.toInt(), 0xFF15151E.toInt())),
    )

    var key: String
        get() = App.prefs.getString("theme", "default") ?: "default"
        set(v) = App.prefs.edit().putString("theme", v).apply()
    val now: T get() = all.firstOrNull { it.key == key } ?: all[0]

    fun background(): Drawable {
        val t = now
        val base = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(t.bg1, t.bg2))
        fun glow(c: Int, x: Float, y: Float) = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT; colors = intArrayOf(c, c and 0x00FFFFFF)
            setGradientCenter(x, y); gradientRadius = 1100f
        }
        return LayerDrawable(arrayOf(base, glow(t.glow1, 0.08f, 0.05f), glow(t.glow2, 0.95f, 1f)))
    }

    /** the thin band of colours along the top (none for the default theme) */
    fun band(c: Context): android.view.View? {
        val t = now; if (t.band.isEmpty()) return null
        return android.widget.LinearLayout(c).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            for (col in t.band) addView(android.view.View(c).apply { setBackgroundColor(col) }, android.widget.LinearLayout.LayoutParams(0, -1, 1f))
        }
    }
}
