package com.saudi.privatevault

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow

/** The small bubble over a word: its Arabic as it is used in its sentence, and the rest of what it stands in, to translate in full. */
object WordPop {
    /** Words already looked up, with the Arabic of each. */
    val known = HashMap<String, String>()

    /** The bubble by a place on the screen. [more]: the keys under the word, and what each of them translates. */
    fun show(act: Activity, anchor: View, word: String, sentence: String, more: List<Pair<String, () -> String?>>, rx: Float, ry: Float): PopupWindow {
        fun dp(v: Int) = EfbUi.dp(act, v)
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL; background = EfbUi.cardBg(act, 0xFF1E2630.toInt(), 12)
            setPadding(dp(12), dp(8), dp(12), dp(8)); elevation = dp(10).toFloat()
        }
        box.addView(EfbUi.text(act, word, 13f, 0xFF9FB3C8.toInt()))
        val ar = EfbUi.text(act, "…", 18f, 0xFFFFFFFF.toInt()).apply { textDirection = View.TEXT_DIRECTION_RTL; maxWidth = dp(280) }
        box.addView(ar)
        val pop = PopupWindow(box, -2, -2, false).apply { isOutsideTouchable = true }
        val keys = LinearLayout(act).apply { setPadding(0, dp(6), 0, 0) }
        for ((i, m) in more.withIndex()) keys.addView(EfbUi.text(act, m.first, 12.5f, -1, bold = true).apply {
            gravity = Gravity.CENTER; background = EfbUi.cardBg(act, if (i == 0) 0xFF2A3B4D.toInt() else 0xFF2D5FB8.toInt(), 9); setPadding(dp(11), dp(8), dp(11), dp(8))
            setOnClickListener { pop.dismiss(); m.second()?.takeIf { it.isNotBlank() }?.let { Translate.show(act, it) } }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        box.addView(keys)
        pop.showAtLocation(anchor, Gravity.NO_GRAVITY, (rx - dp(70)).toInt().coerceAtLeast(dp(8)), (ry - dp(130)).toInt().coerceAtLeast(dp(8)))
        val key = word.lowercase()
        known[key]?.let { ar.text = it; return pop }
        if (!Gemini.hasKey(act)) { ar.text = "Needs the Gemini key"; return pop }
        Thread {
            val r = try {
                Gemini.chat(act, listOf(Gemini.Turn(true, "Word: $word\nSentence: ${sentence.take(300)}")),
                    system = "Give the Arabic meaning of the English word as it is used in this aviation sentence. " +
                        "Output one short line only: the standard Arabic aviation term (one to five words); if it is an " +
                        "abbreviation, the Arabic of what it stands for. No English, no explanation, no punctuation at the end.") { }
            } catch (e: Exception) { null }
            act.runOnUiThread {
                val t = r?.text?.trim()?.lines()?.firstOrNull()?.trim()
                if (!t.isNullOrEmpty()) { known[key] = t; ar.text = t } else ar.text = "⚠ " + (r?.problem ?: "no connection")
            }
        }.start()
        return pop
    }
}
