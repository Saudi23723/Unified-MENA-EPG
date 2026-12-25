package com.saudi.privatevault

import org.json.JSONArray
import org.json.JSONObject

/**
 * What of the question bank is in the study book and what is still to be captured. The site lists every question
 * of the session down its side, and that list is what the book is held against. The numbers belong to the session,
 * not to the bank: a new session deals the questions out in another order, so where the list also gives the bank's
 * own code of a question (unit.subunit.question) the code is what counts.
 */
object PrepGaps {
    /** The site's list: how many questions, and the bank's code of each where it was shown ("" where not). */
    class Listing(val of: Int, val ids: List<String>, val src: String = "") {
        val coded = ids.count { it.isNotEmpty() } * 10 >= of * 9
        fun id(n: Int) = ids.getOrNull(n - 1).orEmpty()
        fun json(): JSONObject = JSONObject().put("of", of).put("ids", JSONArray(ids)).put("src", src)
    }
    /** A total typed in by hand, until the site's own list has been read. */
    const val HAND = "hand"
    fun listing(o: JSONObject?): Listing? = o?.optInt("of")?.takeIf { it > 1 }?.let { n ->
        val a = o.optJSONArray("ids"); Listing(n, List(n) { a?.optString(it).orEmpty() }, o.optString("src")) }

    /** Reads the list off the page; {"of":0} where there is none. */
    val JS = """(function(){
        var a = document.querySelectorAll('a[href*="goToNumber="]'), ids = [], top = 0, re = /(^|[^\d.])(\d{1,2}\.\d{1,2}\.\d{1,3})(?![\d.])/;
        for (var i = 0; i < a.length; i++){
            var m = /goToNumber=(\d+)/.exec(a[i].getAttribute('href') || ''), n = m ? +m[1] : 0;
            if (n < 1 || n > 9999) continue;
            if (n > top) top = n;
            if (ids[n - 1]) continue;
            var k = re.exec((a[i].textContent || '') + ' ' + (a[i].title || '')), p = a[i].parentNode;
            if (!k && p && p.querySelectorAll('a[href*="goToNumber="]').length <= 2) k = re.exec(p.textContent || '');
            ids[n - 1] = k ? k[2] : '';
        }
        for (var i = 0; i < top; i++) if (!ids[i]) ids[i] = '';
        return JSON.stringify({ of: top, ids: ids });
    })()"""

    /** Presses question [n] of the list. */
    fun goJs(n: Int) = """(function(){
        var a = document.querySelectorAll('a[href*="goToNumber="]');
        for (var i = 0; i < a.length; i++) if ((/goToNumber=(\d+)/.exec(a[i].getAttribute('href')) || [])[1] === '$n') { a[i].click(); return 'gone'; }
        return 'none';
    })()"""

    private fun unitOf(p: JSONObject) = Regex("""^Unit (\d+)""").find(p.optString("unit"))?.groupValues?.get(1).orEmpty()
    private fun number(p: JSONObject) = p.optString("n").toIntOrNull() ?: 0

    /** Whether the numbers in the book are of the same dealing as [l]: told by the units, which would hardly ever agree otherwise. */
    private fun sameDeal(saved: List<PrepBank.Q>, l: Listing): Boolean {
        var yes = 0; var no = 0
        for (q in saved) { val u = unitOf(q.p); val c = l.id(number(q.p)); if (u.isEmpty() || c.isEmpty() || q.p.has("bid")) continue
            if (c.substringBefore('.') == u) yes++ else no++ }
        return yes >= no * 4
    }

    /** Whether [now] is the list to count by: not a short practice session while the book is numbered far past it, nor another bank. */
    fun better(old: Listing?, now: Listing, saved: List<PrepBank.Q>): Boolean {
        if (now.of < 2) return false
        if (old == null || old.src == HAND) return now.of >= (saved.filter { !it.p.has("of") }.maxOfOrNull { number(it.p) } ?: 0)
        if (old.src.isNotEmpty() && now.src.isNotEmpty() && old.src != now.src) return false
        return now.of > old.of || now.of == old.of && (now.coded || !old.coded)
    }

    /** The bank's code of each question saved before codes were kept, by its key. */
    fun codes(saved: List<PrepBank.Q>, l: Listing, known: JSONObject): JSONObject {
        if (!l.coded || !sameDeal(saved, l)) return known
        for (q in saved) {
            if (q.p.optString("bid").isNotEmpty() || known.has(q.key) || q.p.has("of") && q.p.optInt("of") != l.of) continue
            val c = l.id(number(q.p)); val u = unitOf(q.p)
            if (c.isNotEmpty() && (u.isEmpty() || c.substringBefore('.') == u)) known.put(q.key, c)
        }
        return known
    }

    /** [loose]: questions in the book that could not be put against a number of the list. */
    class Gaps(val of: Int, val have: Int, val missing: List<Int>, val loose: List<PrepBank.Q>, val listed: Boolean)

    fun find(saved: List<PrepBank.Q>, l: Listing?, known: JSONObject = JSONObject()): Gaps {
        val top = l?.of ?: saved.maxOfOrNull { number(it.p) } ?: 0
        val got = BooleanArray(top + 1); val loose = ArrayList<PrepBank.Q>()
        val at = HashMap<String, Int>(); l?.ids?.forEachIndexed { i, c -> if (c.isNotEmpty()) at[c] = i + 1 }
        val deal = l == null || sameDeal(saved, l)
        for (q in saved) {
            val n = number(q.p); val c = q.p.optString("bid").ifEmpty { known.optString(q.key) }; val u = unitOf(q.p); val lc = l?.id(n).orEmpty()
            val pos = when {
                c.isNotEmpty() && at.isNotEmpty() -> at[c] ?: 0
                n !in 1..top || !deal || l != null && l.src != HAND && q.p.has("of") && q.p.optInt("of") != l.of -> 0
                u.isNotEmpty() && lc.isNotEmpty() && lc.substringBefore('.') != u -> 0
                else -> n
            }
            if (pos == 0 || got[pos]) loose.add(q) else got[pos] = true
        }
        val missing = (1..top).filter { !got[it] }
        return Gaps(top, top - missing.size, missing, loose, l != null)
    }

    /** 754, 755, 756, 760 as 754–756 and 760. */
    fun runs(l: List<Int>): List<IntRange> {
        val out = ArrayList<IntRange>()
        for (n in l) if (out.isNotEmpty() && out.last().last == n - 1) out[out.size - 1] = out.last().first..n else out.add(n..n)
        return out
    }
}
