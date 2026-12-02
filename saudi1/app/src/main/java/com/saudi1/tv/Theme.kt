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
        // remade (owner, 2 Dec 2026: "keep USA, Default and Jordan, remake the others"): built like the USA one he
        // likes — a deep background in the theme's colour, solid tiles of a darker shade, a white focus, an accent,
        // and a striped band across the top
        T("navy", "Midnight blue", 0xFF0A1A33.toInt(), 0xFF050B18.toInt(), 0x403B82F6, 0x3393C5FD,
            0xFF15294D.toInt(), 0xFFFFFFFF.toInt(), 0xFF0A1A33.toInt(), 0xFF4DA3FF.toInt(),
            intArrayOf(0xFF1E3A8A.toInt(), 0xFF3B82F6.toInt(), 0xFF93C5FD.toInt())),
        T("teal", "Teal", 0xFF062A2A.toInt(), 0xFF021212.toInt(), 0x4014B8A6, 0x2699F6E4,
            0xFF0E3B3B.toInt(), 0xFFFFFFFF.toInt(), 0xFF062A2A.toInt(), 0xFF2DD4BF.toInt(),
            intArrayOf(0xFF0F766E.toInt(), 0xFF14B8A6.toInt(), 0xFF99F6E4.toInt())),
        T("gold", "Black and gold", 0xFF15130E.toInt(), 0xFF080706.toInt(), 0x33E8C468, 0x1AE8C468,
            0xFF26221A.toInt(), 0xFFE8C468.toInt(), 0xFF1A1406.toInt(), 0xFFE8C468.toInt(),
            intArrayOf(0xFF8A6D2F.toInt(), 0xFFE8C468.toInt(), 0xFF8A6D2F.toInt())),
        // warm and earthy, like Black and gold (owner, 2 Dec 2026: "more like this")
        T("stone", "Stone", 0xFF24262A.toInt(), 0xFF0E0F11.toInt(), 0x26B0B6C0, 0x14FFFFFF,
            0xFF33363C.toInt(), 0xFFE8EAED.toInt(), 0xFF1F2124.toInt(), 0xFF9AA3AE.toInt(),
            intArrayOf(0xFF4A4F57.toInt(), 0xFF9AA3AE.toInt(), 0xFF4A4F57.toInt())),
        // for the night: very dark, no bright white, a soft muted focus that does not glare in a dark room
        T("nightblue", "Night blue", 0xFF0A0E16.toInt(), 0xFF040609.toInt(), 0x1A3B5B8C, 0x0D3B5B8C,
            0xFF121826.toInt(), 0xFF6F84A8.toInt(), 0xFF0A0E16.toInt(), 0xFF6F84A8.toInt(),
            intArrayOf(0xFF1C2638.toInt(), 0xFF3B4F70.toInt(), 0xFF1C2638.toInt())),
        // restrained, professional (owner, 2 Dec 2026: the bright ones crossed out)
        T("charcoal", "Charcoal", 0xFF1A1B1F.toInt(), 0xFF0B0B0D.toInt(), 0x1AFFFFFF, 0x0DFFFFFF,
            0xFF26282D.toInt(), 0xFFFFFFFF.toInt(), 0xFF16171A.toInt(), 0xFFD1D5DB.toInt(),
            intArrayOf(0xFF3F4248.toInt(), 0xFF9CA3AF.toInt(), 0xFF3F4248.toInt())),
        T("sand", "Sand", 0xFF2B2620.toInt(), 0xFF14110D.toInt(), 0x26C9B48A, 0x12EDE3D1,
            0xFF3A342B.toInt(), 0xFFEDE3D1.toInt(), 0xFF2B2620.toInt(), 0xFFC9B48A.toInt(),
            intArrayOf(0xFF5C5240.toInt(), 0xFFC9B48A.toInt(), 0xFF5C5240.toInt())),
        T("steel", "Steel blue", 0xFF141A2E.toInt(), 0xFF080B14.toInt(), 0x268FA8FF, 0x12DCE4FF,
            0xFF1F2740.toInt(), 0xFFDCE4FF.toInt(), 0xFF141A2E.toInt(), 0xFF8FA8FF.toInt(),
            intArrayOf(0xFF2B3656.toInt(), 0xFF8FA8FF.toInt(), 0xFF2B3656.toInt())),
        // for the night: near black, a soft grey focus that does not glare
        T("nightcharcoal", "Night charcoal", 0xFF0C0C0E.toInt(), 0xFF050506.toInt(), 0x0DFFFFFF, 0x08FFFFFF,
            0xFF161618.toInt(), 0xFF8A8F98.toInt(), 0xFF0C0C0E.toInt(), 0xFF8A8F98.toInt(),
            intArrayOf(0xFF1E1F22.toInt(), 0xFF4A4D53.toInt(), 0xFF1E1F22.toInt())),
    )

    /** the tiles' edge: the same faint white line in every theme (owner, 1 Dec 2026: no coloured edges) */
    fun edge(t: T): Int = 0x26FFFFFF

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
