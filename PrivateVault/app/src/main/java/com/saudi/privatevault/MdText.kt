package com.saudi.privatevault

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan

/** The assistant's markdown as styled text, the same way the AI chat shows it. */
object MdText {
    /** Gemini's markdown, enough of it: headings, bold, and bullets. */
    fun render(src: String): CharSequence {
        val out = SpannableStringBuilder()
        for ((n, raw) in MathText.clean(src).lines().withIndex()) {
            if (n > 0) out.append('\n')
            var line = raw
            var heading = false
            Regex("^#{1,6}\\s+").find(line)?.let { line = line.substring(it.value.length); heading = true }
            Regex("^(\\s*)[*-]\\s+").find(line)?.let { line = it.groupValues[1] + "•  " + line.substring(it.value.length) }
            val start = out.length
            var i = 0
            while (i < line.length) {
                val b = line.indexOf("**", i)
                if (b < 0) { out.append(line.substring(i)); break }
                val e = line.indexOf("**", b + 2)
                if (e < 0) { out.append(line.substring(i)); break }
                out.append(line.substring(i, b))
                val s = out.length
                out.append(line.substring(b + 2, e))
                out.setSpan(StyleSpan(Typeface.BOLD), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                i = e + 2
            }
            // C_L, V_so: a short index small and low, as printed. A longer one is a word (W_excess):
            // it is written out after a space, never cut into a subscript and the rest of the word.
            var k = out.indexOf('_', start)
            while (k in start until out.length - 1) {
                var e = k + 1
                while (e < out.length && out[e].isLetterOrDigit()) e++
                val n = e - k - 1
                if (n in 1..3 && k > start && out[k - 1].isLetterOrDigit()) {
                    out.delete(k, k + 1)
                    out.setSpan(android.text.style.SubscriptSpan(), k, e - 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(RelativeSizeSpan(0.75f), k, e - 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else if (n > 3) out.replace(k, k + 1, " ")
                k = out.indexOf('_', k + 1)
            }
            if (heading) {
                out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(RelativeSizeSpan(1.15f), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return out
    }
}
