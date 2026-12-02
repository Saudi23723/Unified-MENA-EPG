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
        T("purple", "Royal purple", 0xFF1A0F2E.toInt(), 0xFF0B0616.toInt(), 0x408B5CF6, 0x30C4B5FD,
            0xFF2A1A4A.toInt(), 0xFFFFFFFF.toInt(), 0xFF1A0F2E.toInt(), 0xFFA78BFA.toInt(),
            intArrayOf(0xFF5B21B6.toInt(), 0xFF8B5CF6.toInt(), 0xFFC4B5FD.toInt())),
        T("crimson", "Crimson", 0xFF2A070C.toInt(), 0xFF120306.toInt(), 0x40E11D48, 0x26FDA4AF,
            0xFF3D0F17.toInt(), 0xFFFFFFFF.toInt(), 0xFF2A070C.toInt(), 0xFFF43F5E.toInt(),
            intArrayOf(0xFF9F1239.toInt(), 0xFFE11D48.toInt(), 0xFFFDA4AF.toInt())),
        T("forest", "Forest", 0xFF0B2418.toInt(), 0xFF04100A.toInt(), 0x4016A34A, 0x2686EFAC,
            0xFF143826.toInt(), 0xFFFFFFFF.toInt(), 0xFF0B2418.toInt(), 0xFF22C55E.toInt(),
            intArrayOf(0xFF14532D.toInt(), 0xFF16A34A.toInt(), 0xFF86EFAC.toInt())),
        T("teal", "Teal", 0xFF062A2A.toInt(), 0xFF021212.toInt(), 0x4014B8A6, 0x2699F6E4,
            0xFF0E3B3B.toInt(), 0xFFFFFFFF.toInt(), 0xFF062A2A.toInt(), 0xFF2DD4BF.toInt(),
            intArrayOf(0xFF0F766E.toInt(), 0xFF14B8A6.toInt(), 0xFF99F6E4.toInt())),
        T("gold", "Black and gold", 0xFF15130E.toInt(), 0xFF080706.toInt(), 0x33E8C468, 0x1AE8C468,
            0xFF26221A.toInt(), 0xFFE8C468.toInt(), 0xFF1A1406.toInt(), 0xFFE8C468.toInt(),
            intArrayOf(0xFF8A6D2F.toInt(), 0xFFE8C468.toInt(), 0xFF8A6D2F.toInt())),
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
