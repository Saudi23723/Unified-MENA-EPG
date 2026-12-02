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
        // the modern set (owner, 1 Dec 2026: "different, professional and modern"): a deep two-colour background with
        // big soft glows, see-through glass tiles, a bright focus and a smooth band; no coloured edges
        T("neon", "Neon", 0xFF0B0A24.toInt(), 0xFF1A0B2E.toInt(), 0x6622D3EE, 0x66E879F9,
            0x1FFFFFFF, 0xFFFFFFFF.toInt(), 0xFF120B2E.toInt(), 0xFF22D3EE.toInt(),
            intArrayOf(0xFF22D3EE.toInt(), 0xFFA855F7.toInt(), 0xFFE879F9.toInt()), true),
        T("ocean", "Ocean", 0xFF03263B.toInt(), 0xFF020F1A.toInt(), 0x660EA5E9, 0x5514B8A6,
            0x1FFFFFFF, 0xFFE0F7FF.toInt(), 0xFF032536.toInt(), 0xFF38BDF8.toInt(),
            intArrayOf(0xFF0284C7.toInt(), 0xFF0EA5E9.toInt(), 0xFF2DD4BF.toInt()), true),
        T("ember", "Ember", 0xFF2A0C06.toInt(), 0xFF100404.toInt(), 0x66F97316, 0x55E11D48,
            0x1FFFFFFF, 0xFFFFF1E6.toInt(), 0xFF2A0C06.toInt(), 0xFFFB923C.toInt(),
            intArrayOf(0xFFFBBF24.toInt(), 0xFFF97316.toInt(), 0xFFE11D48.toInt()), true),
        T("gold", "Royal gold", 0xFF1B1036.toInt(), 0xFF09061A.toInt(), 0x667C3AED, 0x40F5C542,
            0x1FFFFFFF, 0xFFF5C542.toInt(), 0xFF1A1206.toInt(), 0xFFF5C542.toInt(),
            intArrayOf(0xFF6D28D9.toInt(), 0xFFA78BFA.toInt(), 0xFFF5C542.toInt()), true),
        T("emerald", "Emerald", 0xFF06281C.toInt(), 0xFF02100B.toInt(), 0x6610B981, 0x40A3E635,
            0x1FFFFFFF, 0xFFE7FFF3.toInt(), 0xFF052A1D.toInt(), 0xFF34D399.toInt(),
            intArrayOf(0xFF047857.toInt(), 0xFF10B981.toInt(), 0xFFA3E635.toInt()), true),
        T("carbon", "Graphite", 0xFF1E1F24.toInt(), 0xFF0B0B0D.toInt(), 0x24FFFFFF, 0x1AFFFFFF,
            0x1AFFFFFF, 0xFFFFFFFF.toInt(), 0xFF111214.toInt(), 0xFFE5E7EB.toInt(),
            intArrayOf(0xFF6B7280.toInt(), 0xFFE5E7EB.toInt(), 0xFF6B7280.toInt()), true),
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
