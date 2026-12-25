package com.saudi.privatevault

import java.util.Locale
import kotlin.math.abs

/**
 * Works out the sums written in a study sheet, so that no number in a worked problem is taken on trust:
 * + − × ÷ ^, brackets, roots, and the trigonometry of a flight computer, in degrees.
 */
object NoteMath {
    class Wrong(m: String) : Exception(m)

    fun eval(expr: String): Double {
        val v = P(expr.replace('×', '*').replace('·', '*').replace('÷', '/').replace('−', '-').replace('–', '-').replace("²", "^2").replace("³", "^3")
            .replace("√", "sqrt").replace("π", "pi").replace("°", "").replace(Regex("(?<=\\d),(?=\\d{3}(\\D|$))"), "")).all()
        if (v.isNaN() || v.isInfinite()) throw Wrong("no value")
        return v
    }

    fun of(expr: String): Double? = try { eval(expr) } catch (e: Wrong) { null }

    /** The two say the same thing, allowing for the rounding a pilot would do by hand. */
    fun same(a: Double, b: Double): Boolean = abs(a - b) <= maxOf(0.011, abs(a) * 0.012)

    /** 1,234 or 57.4: no more digits than anyone would read off an instrument. */
    fun show(v: Double): String {
        val a = abs(v); val d = when { a >= 100 -> 0; a >= 10 -> 1; else -> 2 }
        val s = String.format(Locale.US, "%,.${d}f", v)
        return (if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s).let { if (it == "-0") "0" else it }
    }

    private class P(val s: String) {
        var i = 0
        fun all(): Double { val v = sum(); sp(); if (i < s.length) throw Wrong("“${s[i]}” at $i"); return v }
        private fun sp() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun eat(c: Char): Boolean { sp(); if (i < s.length && s[i] == c) { i++; return true }; return false }
        private fun sum(): Double { var v = product(); while (true) v = if (eat('+')) v + product() else if (eat('-')) v - product() else return v }
        private fun product(): Double { var v = signed(); while (true) v = if (eat('*')) v * signed() else if (eat('/')) v / signed() else return v }
        private fun signed(): Double = if (eat('-')) -signed() else if (eat('+')) signed() else power()
        private fun power(): Double { val b = atom(); return if (eat('^')) Math.pow(b, signed()) else b }
        private fun atom(): Double {
            sp()
            if (eat('(')) { val v = sum(); if (!eat(')')) throw Wrong("bracket"); return v }
            if (i < s.length && (s[i].isDigit() || s[i] == '.')) {
                val f = i; while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                return s.substring(f, i).toDoubleOrNull() ?: throw Wrong(s.substring(f, i))
            }
            val f = i; while (i < s.length && s[i].isLetter()) i++
            val name = s.substring(f, i).lowercase()
            if (name == "pi") return Math.PI
            if (name.isEmpty()) throw Wrong("end")
            if (!eat('(')) throw Wrong(name)
            val a = arrayListOf(sum()); while (eat(',')) a += sum()
            if (!eat(')')) throw Wrong("bracket")
            return when (name) {
                "sqrt" -> Math.sqrt(a[0]); "abs" -> abs(a[0]); "round" -> Math.round(a[0]).toDouble()
                "min" -> a.minOf { it }; "max" -> a.maxOf { it }
                "sin" -> Math.sin(Math.toRadians(a[0])); "cos" -> Math.cos(Math.toRadians(a[0])); "tan" -> Math.tan(Math.toRadians(a[0]))
                "asin" -> Math.toDegrees(Math.asin(a[0])); "acos" -> Math.toDegrees(Math.acos(a[0]))
                "atan" -> Math.toDegrees(Math.atan(a[0]))
                else -> throw Wrong(name)
            }
        }
    }
}
