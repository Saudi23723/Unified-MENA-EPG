package com.saudi1.tv

import android.content.Context

enum class HomeStyle(val label: String) {
    PREMIUM("Premium"), CINEMA("Cinema"), PRO("Classic Pro"), ORIGINAL("Original");
    fun save() = App.prefs.edit().putString("home_style_v1", name).apply()

    companion object {
        fun current(context: Context): HomeStyle {
            val stored = App.prefs.getString("home_style_v1", null)
            values().firstOrNull { it.name == stored }?.let { return it }
            // the home screen stays the one everyone knows until the viewer picks another in Settings (owner: "don't change the home screen")
            return ORIGINAL
        }
    }
}
