package com.saudi.privatevault

/**
 * An explanation's text, put back into its shape: sentences the page broke at a link or a number
 * joined again, and a worked schedule (a label and its figures, row after row) found as a table.
 */
object StudyText {
    sealed class Block
    /** Text kept exactly as its page set it out: lines as they stand, or rows of cells side by side. */
    class Lines(val text: String) : Block()
    class Grid(val rows: List<List<String>>) : Block() {
        val cols = rows.maxOf { it.size }
        fun cell(r: Int, c: Int) = rows[r].getOrElse(c) { "" }
        /** A column of nothing but figures is lined up on its right, as figures are. */
        fun figures(c: Int) = rows.indices.map { cell(it, c) }.filter { it.isNotEmpty() }
            .let { v -> v.count { NUMBER.matches(it) } >= 2 && v.drop(1).all { NUMBER.matches(it) } }
    }
    private val NUMBER = Regex("[-−–+]?\\$?[\\d,]*\\.?\\d+%?")

    /** Text with its page's own lines and columns (a tab goes to the next column), in the order it is read. */
    fun exact(text: String): List<Block> {
        val out = ArrayList<Block>(); val lines = ArrayList<String>(); val rows = ArrayList<List<String>>()
        fun flush() {
            if (lines.isNotEmpty()) { lines.joinToString("\n").trim('\n').let { if (it.isNotBlank()) out.add(Lines(it)) }; lines.clear() }
            if (rows.isNotEmpty()) { out.add(Grid(ArrayList(rows))); rows.clear() }
        }
        for (l in text.split('\n')) {
            if (l.contains('\t')) { if (lines.isNotEmpty()) flush(); rows.add(l.split('\t').map { it.trim() }) }
            else { if (rows.isNotEmpty()) flush(); lines.add(l.trimEnd()) }
        }
        flush()
        return out
    }
    class Para(val text: String) : Block()
    class Row(val label: String, val nums: List<String>)
    class Table(val head: List<String>, val rows: List<Row>, val cols: Int) : Block()

    private val marker = Regex("^(\\d{1,2}|[a-z]|[ivx]{1,4})[.)]$")
    private val num = Regex("^[-−–]?\\$?[\\d,]*\\.?\\d+%?$|^-{2,}$|^—$|^\\?$")

    /** A line that is a row of figures: words, then one to four numbers to its end. */
    fun row(line: String): Row? {
        val toks = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (toks.isEmpty()) return null
        var k = toks.size
        while (k > 0 && num.matches(toks[k - 1])) k--
        val n = toks.size - k
        if (n == 0 || n > 4) return null
        val label = toks.subList(0, k).joinToString(" ")
        // A sentence that happens to end in a number is not a row.
        if (label.length > 45 || label.endsWith(".") && !label.endsWith(".)")) return null
        if (Regex("\\b(is|are|was|the|of|to|by|and)$", RegexOption.IGNORE_CASE).containsMatchIn(label)) return null
        return Row(label, toks.subList(k, toks.size))
    }

    private fun isNum(t: String) = num.matches(t.trim())

    /**
     * A schedule the page broke apart put back into rows: several items run onto one line
     * ("Empty weight 1,350 51.5 Pilot and front seat passenger 380 14.2") cut into one row each, and an
     * item whose figures fell onto lines of their own ("Oil" / "15" / "-0.2") joined back to them.
     */
    private fun mend(lines: List<String>): List<String> {
        val out = ArrayList<String>()
        for (l in lines) {
            val toks = l.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val rows = ArrayList<Pair<MutableList<String>, MutableList<String>>>()
            var ok = toks.size >= 4
            for (t in toks) {
                if (isNum(t)) { if (rows.isEmpty()) { ok = false; break }; rows.last().second.add(t) }
                else if (rows.isEmpty() || rows.last().second.isNotEmpty()) rows.add(mutableListOf(t) to mutableListOf())
                else rows.last().first.add(t)
            }
            if (ok && rows.size >= 2 && rows.all { it.second.size in 1..4 && it.first.joinToString(" ").length <= 45 } &&
                rows.map { it.second.size }.toSet().size == 1) {
                for (r in rows) out.add(r.first.joinToString(" ") + " " + r.second.joinToString(" "))
            } else out.add(l)
        }
        val res = ArrayList<String>()
        var i = 0
        while (i < out.size) {
            val l = out[i]
            var j = i + 1
            while (j < out.size && j - i <= 4 && isNum(out[j])) j++
            if (j > i + 1 && l.length <= 45 && !isNum(l) && row(l) == null && !Regex("[.:!?]$").containsMatchIn(l)) {
                res.add(l + " " + out.subList(i + 1, j).joinToString(" ")); i = j
            } else if (j > i + 2 && isNum(l)) {
                // Figures alone on their lines under the items: the total row.
                res.add(out.subList(i, j).joinToString(" ")); i = j
            } else { res.add(l); i++ }
        }
        return res
    }

    fun blocks(text: String): List<Block> {
        val lines = mend(text.split('\n').map { it.trim() }.filter { it.isNotEmpty() })
        val out = ArrayList<Block>()
        var i = 0
        val para = StringBuilder()
        fun flush() { if (para.isNotEmpty()) { out.add(Para(para.toString())); para.setLength(0) } }
        while (i < lines.size) {
            // A run of three or more rows is a table; the short line just above it is its heading.
            var j = i
            val rows = ArrayList<Row>()
            while (j < lines.size) { val r = row(lines[j]) ?: break; rows.add(r); j++ }
            if (rows.size >= 3) {
                var head = emptyList<String>()
                // The heading went into the paragraph before; take it back out.
                val last = para.toString().substringAfterLast('\n')
                val prev = if (i > 0) lines[i - 1] else ""
                val shortHead = prev.split(Regex("\\s+")).size <= 5
                if (prev.isNotEmpty() && prev.length <= 40 && !Regex("[:!?]$").containsMatchIn(prev) &&
                    (shortHead || !prev.endsWith(".")) && last.endsWith(prev) && row(prev) == null) {
                    val cols0 = rows.maxOf { it.nums.size }
                    val w = prev.split(Regex("\\s+"))
                    // "Weight Moment/1000 lb.-in." over two columns: the last heading takes the words left over.
                    head = if (w.size > cols0 && cols0 > 0) w.take(cols0 - 1) + w.drop(cols0 - 1).joinToString(" ") else w
                    val cut = para.length - prev.length
                    para.setLength(cut.coerceAtLeast(0))
                    while (para.isNotEmpty() && (para.last() == ' ' || para.last() == '\n')) para.setLength(para.length - 1)
                }
                flush()
                val cols = rows.maxOf { it.nums.size }
                out.add(Table(head, rows, cols))
                i = j
                continue
            }
            // A number standing alone on its line ("1.", "2.", "a.") belongs to the step after it:
            // the page puts the marker and the words in two cells.
            val l0 = lines[i]
            if (marker.matches(l0) && i + 1 < lines.size && row(lines[i + 1]) == null && !marker.matches(lines[i + 1])) {
                if (para.isNotEmpty()) para.append('\n')
                para.append(l0).append(' ').append(lines[i + 1])
                i += 2
                continue
            }
            val l = l0
            if (para.isEmpty()) para.append(l)
            else {
                val p = para.toString()
                // A numbered step ("2. Approved separation…") always starts its own line.
                val joins = !Regex("^(\\d{1,2}|[a-z]|[ivx]{1,4})[.)]\\s").containsMatchIn(l) &&
                    (!Regex("[.:!?)]$").containsMatchIn(p) || l.first().isLowerCase() || l.first() in "(.,;")
                if (joins) para.append(if (l.first() in ".,;)") "" else " ").append(l)
                else para.append('\n').append(l)
            }
            i++
        }
        flush()
        return out
    }
}
