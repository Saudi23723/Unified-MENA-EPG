package com.saudi.privatevault

/** The arithmetic of looking for words inside books: what is asked of the index, and how well a page answers. */
object BookSearch {
    /** The words looked for: "91.155" is one word of two parts, which must stand together. */
    fun words(q: String): List<List<String>> = q.lowercase().split(Regex("\\s+")).map { w -> w.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() } }.filter { it.isNotEmpty() }.take(8)

    /** The question in the index's own language: every word, each also as the beginning of a longer one. */
    fun match(q: String): String = words(q).joinToString(" ") { p -> if (p.size == 1) p[0] + "*" else "\"" + p.joinToString(" ") + "*\"" }

    /** A page's words as they are kept: words cut at the end of a line are joined, and each run of spaces is one. */
    fun tidy(page: String): String = page.replace(Regex("(\\p{L})[-\u00AD]\\s*\\n\\s*(\\p{Ll})"), "$1$2").replace(Regex("[ \\t\\u00A0]+"), " ").replace(Regex(" ?\\n[ \\n]*"), "\n").trim()

    /** Where the words stand in a page: [from] to [to] of the text, and what they are there. */
    class Place(val from: Int, val to: Int, val exact: Boolean)

    /** A table of contents or an index names everything and explains nothing. */
    private val DOTS = Regex("\\.{4,}|(\\. ){4,}"); private val ENDS = Regex(",? \\d{1,3}(-\\d{1,3})?(, ?\\d{1,3}(-\\d{1,3})?)*$")
    fun listing(text: String): Boolean {
        if (DOTS.findAll(text).take(5).count() >= 5) return true
        val lines = text.lines().filter { it.isNotBlank() }; if (lines.size < 20) return false
        return lines.count { ENDS.containsMatchIn(it) } > lines.size * 0.45
    }

    /** A question ready to be put to many pages. */
    class Ask(q: String) {
        private val asked = words(q)
        private fun pattern(parts: List<String>) = parts.joinToString("[^\\p{L}\\p{N}]{1,3}") { Regex.escape(it) }
        /** All the words one after the other, as typed. */
        private val phrase = Regex("(?<![\\p{L}\\p{N}])" + asked.joinToString("[^\\p{L}\\p{N}]{1,3}") { pattern(it) }, RegexOption.IGNORE_CASE)
        private val each = asked.map { Regex("(?<![\\p{L}\\p{N}])" + pattern(it), RegexOption.IGNORE_CASE) }

        /** How well a page answers; 0 when a word is not on it. */
        fun score(text: String): Double {
            if (each.isEmpty()) return 0.0
            val n = each.map { it.findAll(text).take(12).count() }; if (n.any { it == 0 }) return 0.0
            val together = if (each.size == 1) n[0] else phrase.findAll(text).take(12).count()
            // A short line that is only these words, or little more, is a heading: the page is about them.
            val head = text.lines().any { l -> l.length in 2..60 && phrase.find(l)?.let { m -> l.trim().length - m.value.length <= 14 } == true }
            val s = together * 6.0 + n.min() + (if (head) 16 else 0)
            return if (listing(text)) s * 0.04 else s
        }

        /** The best place on the page to show: the words together, else where most of them are near each other. */
        fun place(text: String): Place? {
            phrase.find(text)?.let { return Place(it.range.first, it.range.last + 1, true) }
            val at = each.flatMap { r -> r.findAll(text).take(40).map { it.range } }.sortedBy { it.first }; if (at.isEmpty()) return null
            val best = at.maxBy { a -> each.count { r -> r.find(text, a.first)?.let { it.range.first - a.first < 160 } == true } }
            return Place(best.first, best.last + 1, false)
        }

        /** The line shown under a result, and which parts of it are the words looked for. */
        fun line(text: String, room: Int = 210): Pair<String, List<IntRange>> {
            val p = place(text) ?: return text.take(room).replace('\n', ' ') to emptyList()
            var a = maxOf(0, p.from - room / 3); var b = minOf(text.length, a + room)
            if (a > 0) a = (text.indexOfAny(charArrayOf(' ', '\n'), a) + 1).coerceIn(a, p.from)
            if (b < text.length) b = text.lastIndexOfAny(charArrayOf(' ', '\n'), b).coerceAtLeast(p.to)
            val s = (if (a > 0) "… " else "") + text.substring(a, b).replace('\n', ' ').trim() + if (b < text.length) " …" else ""
            val ph = phrase.findAll(s).map { it.range }.toList()
            return s to ph.ifEmpty { each.flatMap { r -> r.findAll(s).map { it.range } } }
        }

        /** What the reader is to light on the page: the words as they are printed there. */
        fun lit(text: String) = place(text)?.let { text.substring(it.from, it.to) }.orEmpty()
    }
}
