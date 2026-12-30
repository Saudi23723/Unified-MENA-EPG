package com.saudi1.tv

/** A text of the app in Arabic (owner, 30 Dec 2026: "do them all"; the same words as on the Samsung, ios/ar.json, made by
 *  tools/lang). Looked up as the app writes it: the whole text; a rule for the ones with a number or a name in them; else its
 *  pieces, one by one. What is not known stays as it is. Only words: nothing of Android here. */
class Words(private val map: Map<String, String>, rules: List<Pair<String, String>>) {
    private val rule = rules.mapNotNull { (r, to) -> try { Regex(r) to to } catch (e: Exception) { null } }
    val size get() = map.size
    /** what had no Arabic, for the tests; null = nobody asks */
    @Volatile var miss: MutableSet<String>? = null
    private val kept = object : LinkedHashMap<String, String>(512, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 4000
    }

    @Synchronized fun tr(t: String): String {
        if (t.isEmpty()) return t
        kept[t]?.let { return it }
        return look(t).also { kept[t] = it }
    }

    private fun look(t: String): String {
        val s0 = t.trim { it <= ' ' || it == '\u00A0' }
        if (s0.none { it in 'A'..'Z' || it in 'a'..'z' }) return t
        val at = t.indexOf(s0); val pre = t.substring(0, at); val post = t.substring(at + s0.length); val s = s0.replace('\u00A0', ' ')
        map[s]?.let { return pre + it + post }
        FRONT.find(s)?.let { m -> map[m.groupValues[2]]?.let { return pre + m.groupValues[1] + it + post } }
        for ((r, to) in rule) { val m = r.find(s) ?: continue; return pre + GAP.replace(to) { g -> val v = m.groupValues.getOrElse(g.groupValues[2].toInt()) { "" }; (if (g.groupValues[1].isNotEmpty()) look(v) else v) } + post }
        fun parts(r: Regex): String? {
            val seps = r.findAll(s).toList(); if (seps.isEmpty()) return null
            val b = StringBuilder(); var from = 0; var any = false
            for (x in seps.map { it.range.first to it.range.last + 1 } + listOf(s.length to s.length)) {
                val p = s.substring(from, x.first); val q = if (p.isEmpty()) p else look(p); if (q != p) any = true
                b.append(q).append(s, x.first, x.second); from = x.second
            }
            return if (any) b.toString() else null
        }
        (parts(LINES) ?: parts(DOTS) ?: parts(DASH))?.let { return pre + it + post }
        // a sign in front or behind ("▶  Next episode", "Loading…")
        FRONT.find(s)?.let { m -> val q = look(m.groupValues[2]); if (q != m.groupValues[2]) return pre + m.groupValues[1] + q + post }
        BACK.find(s)?.let { m -> val q = look(m.groupValues[1]); if (q != m.groupValues[1]) return pre + q + m.groupValues[2].replace('?', '؟') + post }
        // "Dimming: Off", "Movies (3)"
        COLON.find(s)?.let { m -> val q = look(m.groupValues[1]); if (q != m.groupValues[1]) return pre + q + m.groupValues[2] + look(m.groupValues[3]) + post }
        ROUND.find(s)?.let { m -> val q = look(m.groupValues[1]); if (q != m.groupValues[1]) return pre + q + m.groupValues[2] + "(" + look(m.groupValues[3]) + ")" + post }
        miss?.add(s)
        return t
    }

    private companion object {
        val GAP = Regex("\\$(~?)(\\d)"); val LINES = Regex("\\n+"); val DOTS = Regex("\\s+·\\s+|\\s{3,}"); val DASH = Regex("\\s+—\\s+")
        val FRONT = Regex("^([^\\p{L}\\p{N}]+)([\\s\\S]+)$"); val BACK = Regex("^([\\s\\S]*[\\p{L}\\p{N})])([^\\p{L}\\p{N})]+)$")
        val COLON = Regex("^([^:]+)(:\\s+)([\\s\\S]+)$"); val ROUND = Regex("^(.+?)(\\s+)\\(([^()]+)\\)$")
    }
}
