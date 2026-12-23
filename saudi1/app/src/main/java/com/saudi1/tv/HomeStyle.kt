package com.saudi1.tv

import android.content.Context

enum class HomeStyle(val label: String) {
    PREMIUM("Premium"), CINEMA("Cinema"), PRO("Classic Pro"), ORIGINAL("Original");
    fun save() = App.prefs.edit().putString("home_style_v1", name).apply()

    companion object {
        // the new layouts are off (owner, 22 Dec 2026): Home is the Original for everyone
        fun current(context: Context): HomeStyle = ORIGINAL
    }
}
