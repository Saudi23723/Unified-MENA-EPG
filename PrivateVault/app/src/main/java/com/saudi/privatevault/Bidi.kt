package com.saudi.privatevault

import android.text.SpannableStringBuilder

/**
 * Arabic text with English, numbers and formulas in it, set so each reads the right way round.
 * Every run that is not Arabic — a term, a reference such as (14 CFR 91.171), a frequency
 * (108.0 MHz), a reading (0° FROM), ±4 degrees, a formula — is isolated left-to-right, brackets
 * and all, so the brackets stay with what they hold and the numbers keep their order.
 */
object Bidi {
    private const val LRI = '⁦'
    private const val PDI = '⁩'
    /** A run starts at a bracket, a Latin letter, a digit or a sign that belongs to a number, and goes on until Arabic. */
    private val RUN = Regex("[(\\[]*[A-Za-z0-9±+\\-−°$#][^\\u0600-\\u06FF\\n\\u2066\\u2069]*")
    private const val TRAIL = " .,،:;؛!?…-–—"

    /** The ranges to isolate in [t], each [start, end). */
    private fun runs(t: CharSequence): List<IntRange> {
        val out = ArrayList<IntRange>()
        for (m in RUN.findAll(t)) {
            var a = m.range.first; var b = m.range.last + 1
            // Not trailing spaces or full stops: they belong to the Arabic sentence.
            while (b > a && t[b - 1] in TRAIL) b--
            // A bracket opened and not closed inside the run stays outside it (the Arabic it opens on), and the same for a closing one.
            var open = 0; var close = 0
            for (i in a until b) { if (t[i] == '(') open++ else if (t[i] == ')') close++ }
            while (open > close && b > a && t[b - 1] == '(') { b--; open--; while (b > a && t[b - 1] in TRAIL) b-- }
            while (open > close && b > a && t[a] == '(') { a++; open-- }
            if (close > open && b > a && t[b - 1] == ')') {
                // ")" closing an Arabic bracket opened earlier: leave it to the Arabic.
                var depth = 0; var ok = false
                for (i in a until b - 1) { if (t[i] == '(') depth++ else if (t[i] == ')') depth-- }
                if (depth <= 0) { b--; ok = true }
                if (ok) while (b > a && t[b - 1] in TRAIL) b--
            }
            if (b <= a) continue
            // A lone number or sign between Arabic words needs nothing.
            val core = t.subSequence(a, b)
            if (core.all { it.isDigit() } && core.length <= 4) continue
            out.add(a until b)
        }
        return out
    }

    fun text(t: String): String {
        if (t.none { it in '؀'..'ۿ' }) return t
        val sb = StringBuilder(t)
        for (r in runs(t).asReversed()) { sb.insert(r.last + 1, PDI); sb.insert(r.first, LRI) }
        return sb.toString()
    }

    fun spans(sb: SpannableStringBuilder): SpannableStringBuilder {
        if (sb.none { it in '؀'..'ۿ' }) return sb
        for (r in runs(sb.toString()).asReversed()) { sb.insert(r.last + 1, PDI.toString()); sb.insert(r.first, LRI.toString()) }
        return sb
    }
}
