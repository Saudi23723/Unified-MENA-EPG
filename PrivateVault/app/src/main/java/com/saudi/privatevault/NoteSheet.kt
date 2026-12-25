package com.saudi.privatevault

import org.json.JSONArray
import org.json.JSONObject

/** One line of what was said: when, the words, the same in Arabic, and the words the listener was not sure of. */
class NoteLine(val t: Double, val e: Double, var en: String, var ar: String, val unsure: MutableList<String> = ArrayList())

/** Puts a study sheet together as a page to print: the lesson, its figures, the sums worked again, the terms, the airplanes, and what was said. */
object NoteSheet {
    class Fig(val id: String, val caption: String, val ratio: Double) {
        val jepp get() = id.endsWith(".jpg")
        val src get() = if (jepp) "../jepp/$id" else "fig/$id.webp"
        val from get() = if (jepp) "Jeppesen, Private Pilot Maneuvers" else (if (id[0] == 'P') "FAA-H-8083-25C" else "FAA-H-8083-3C") + ", Figure ${id.drop(1)}"
    }
    class Parts(
        val fig: (String) -> Fig?,
        /** A picture out of the video at this second, as a data address, or null. */
        val frame: (Double) -> String? = { null },
        val term: (String) -> Triple<String, String, String>? = { null },
        val craft: (String) -> NoteCraft.Hit? = { null },
        val task: (String) -> String? = { null },
    )

    fun figures(text: String): Map<String, Fig> = text.lineSequence().mapNotNull { l -> val p = l.split('|'); if (p.size < 3) null else Fig(p[0], p[1], p[2].toDoubleOrNull() ?: 1.4) }.associateBy { it.id }

    fun clock(s: Double): String { val n = s.toInt().coerceAtLeast(0); return if (n >= 3600) "%d:%02d:%02d".format(java.util.Locale.US, n / 3600, n / 60 % 60, n % 60) else "%d:%02d".format(java.util.Locale.US, n / 60, n % 60) }
    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private val LTR = Regex("[+±−-]?[A-Za-z0-9½¼¾](?:[A-Za-z0-9 .,:/°%'’&+±×÷=²³_−–-]|\\([A-Za-z0-9 .+±°%-]{1,24}\\))*")

    /** Bold and the yellow pen, on text already made safe. */
    private fun marks(s: String) = s.replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>").replace(Regex("==(.+?)=="), "<mark>$1</mark>").replace("**", "").replace("==", "")
    fun en(s: String) = marks(esc(s.trim())).replace("\n", "<br>")

    /** Arabic with every English word, number, sign and degree held in its own left-to-right place. */
    fun ar(s: String): String {
        val sb = StringBuilder(); val t = s.trim()
        // The marks are kept out of the runs, so a bold English word stays whole.
        for (piece in Regex("\\*\\*|==|[^*=]+|[*=]").findAll(t).map { it.value }) {
            if (piece == "**" || piece == "==") { sb.append(piece); continue }
            var at = 0
            for (m in LTR.findAll(piece)) {
                var v = m.value; while (v.isNotEmpty() && (v.last() in " .,:/'’&=+±×÷−–-(")) v = v.dropLast(1)
                if (v.isEmpty()) continue
                sb.append(esc(piece.substring(at, m.range.first))).append("<bdi dir=ltr>").append(esc(v)).append("</bdi>"); at = m.range.first + v.length
            }
            sb.append(esc(piece.substring(at)))
        }
        return marks(sb.toString()).replace("\n", "<br>")
    }

    private fun list(o: JSONObject, k: String): List<JSONObject> = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
    private fun strings(a: JSONArray?): List<String> = a?.let { (0 until it.length()).map { i -> it.optString(i) }.filter { s -> s.isNotBlank() && s != "null" } } ?: emptyList()

    // ---- the sums ----

    private val SUM = Regex("(?<![A-Za-z\\d.])((?:\\(|√\\(?)?\\s*\\d[\\d.,]*(?:\\s*[+×*/÷−x-]\\s*\\(?\\s*\\d[\\d.,]*\\s*\\)?)+)\\s*(=|≈)\\s*(\\d[\\d,]*(?:\\.\\d+)?)")

    /** Every sum in the sheet that does not come out as written: where it stands, what it says, what it really is. */
    fun wrong(s: JSONObject): List<String> {
        val bad = ArrayList<String>()
        fun text(where: String, t: String) { for (m in SUM.findAll(t)) {
            val v = NoteMath.of(m.groupValues[1].replace('x', '*').trim().trimEnd(',')) ?: continue; val w = NoteMath.of(m.groupValues[3]) ?: continue
            if (!NoteMath.same(v, w)) bad += "$where: “${m.value.trim()}” but it is ${NoteMath.show(v)}"
        } }
        fun walk(where: String, o: Any?) { when (o) {
            is JSONObject -> for (k in o.keys()) if (k != "expr") walk("$where.$k", o.opt(k))
            is JSONArray -> for (i in 0 until o.length()) walk("$where[$i]", o.opt(i))
            is String -> text(where, o)
        } }
        walk("", s)
        list(s, "problems").forEachIndexed { i, p -> list(p, "steps").forEachIndexed { j, st ->
            val v = NoteMath.of(st.optString("expr"))
            if (v == null) bad += ".problems[$i].steps[$j]: cannot work out “${st.optString("expr")}”"
            else if (!NoteMath.same(v, st.optDouble("value"))) bad += ".problems[$i].steps[$j]: “${st.optString("expr")}” is ${NoteMath.show(v)}, not ${st.opt("value")}"
        } }
        return bad
    }

    /** What still does not add up after a second look is left out rather than shown wrong; how many were dropped. */
    fun drop(s: JSONObject): Int {
        var n = 0
        s.optJSONArray("problems")?.let { a -> val keep = JSONArray()
            for (i in 0 until a.length()) { val p = a.optJSONObject(i) ?: continue
                if (wrong(JSONObject().put("problems", JSONArray().put(p))).isEmpty() && list(p, "steps").isNotEmpty()) keep.put(p) else n++ }
            s.put("problems", keep) }
        // A sum inside the text: the number after the = is put right.
        fun mend(t: String) = SUM.replace(t) { m -> val v = NoteMath.of(m.groupValues[1].replace('x', '*').trim()); val w = NoteMath.of(m.groupValues[3])
            if (v == null || w == null || NoteMath.same(v, w)) m.value else m.value.dropLast(m.groupValues[3].length) + NoteMath.show(v) }
        fun walk(o: Any?) { when (o) {
            is JSONObject -> for (k in o.keys().asSequence().toList()) { val x = o.opt(k); if (x is String) { if (k != "expr") o.put(k, mend(x)) } else walk(x) }
            is JSONArray -> for (i in 0 until o.length()) { val x = o.opt(i); if (x is String) o.put(i, mend(x)) else walk(x) }
        } }
        walk(s); return n
    }

    private fun pretty(expr: String) = expr.replace("*", " × ").replace("/", " ÷ ").replace("+", " + ").replace(Regex("(?<=[\\d)])\\s*-\\s*"), " − ").replace("sqrt", "√").replace(Regex("\\b(a?(?:sin|cos|tan))\\(([\\d.]+)\\)"), "$1 $2°").replace(Regex(" {2,}"), " ").trim()

    // ---- the page ----

    fun html(s: JSONObject, lines: List<NoteLine>, name: String, long: Double, p: Parts, lite: Boolean = false): String {
        val b = StringBuilder(); val used = HashSet<String>()
        fun chip(t: Double) = if (t.isNaN() || t < 0 || (long > 0 && t > long + 5)) "" else " <span class=t>▶ ${clock(t)}</span>"
        fun arBox(t: String) = if (t.isBlank() || t == "null") "" else "<div class=ar dir=rtl>${ar(t)}</div>"
        b.append("<!doctype html><html><head><meta charset=utf-8><style>").append(CSS).append("</style></head><body>")
        b.append("<div class=hero>")
        s.optString("level").takeIf { it.isNotBlank() }?.let { b.append("<span class=tag>${esc(it)}</span>") }
        for (c in strings(s.optJSONArray("acs"))) p.task(c)?.let { b.append("<span class=tag>ACS ${esc(c)} · ${esc(it)}</span>") }
        if (long > 0) b.append("<span class=tag>▶ ${clock(long)}</span>")
        b.append("<h1>${esc(s.optString("title").ifBlank { name })}</h1><p>${en(s.optString("goal"))}</p>")
        s.optString("goalAr").takeIf { it.isNotBlank() }?.let { b.append("<p dir=rtl class=har>${ar(it)}</p>") }
        b.append("</div>")
        list(s, "numbers").take(4).takeIf { it.size >= 2 }?.let { n -> b.append("<div class=n style='grid-template-columns:repeat(${n.size},1fr)'>"); for (x in n) b.append("<div><b>${esc(x.optString("v"))}</b>${esc(x.optString("what"))}</div>"); b.append("</div>") }

        for (x in list(s, "sections")) {
            val f = p.fig(x.optString("fig"))?.takeIf { used.add(it.id) }
            val shot = if (f == null) x.optDouble("frame", -1.0).takeIf { it >= 0 }?.let { t -> p.frame(t)?.let { it to t } } else null
            val words = StringBuilder()
            x.optString("en").split(Regex("\n\\s*\n|\n")).filter { it.isNotBlank() }.forEach { words.append("<p>${en(it)}</p>") }
            x.optString("formula").takeIf { it.isNotBlank() && it != "null" }?.let { words.append("<div class=f>${esc(it)}</div>") }
            strings(x.optJSONArray("steps")).takeIf { it.isNotEmpty() }?.let { st -> words.append("<ol>"); st.forEach { words.append("<li>${en(it)}</li>") }; words.append("</ol>") }
            val table = x.optJSONObject("table")?.let { t ->
                val h = strings(t.optJSONArray("head")); val rows = t.optJSONArray("rows")
                if (h.isEmpty() || rows == null || rows.length() == 0) "" else "<table><tr>" + h.joinToString("") { "<th>${en(it)}</th>" } + "</tr>" +
                    (0 until rows.length()).mapNotNull { rows.optJSONArray(it) }.joinToString("") { r -> "<tr>" + (0 until r.length()).joinToString("") { "<td>${en(r.optString(it))}</td>" } + "</tr>" } + "</table>"
            } ?: ""
            val wide = shot != null || (f != null && f.ratio >= 2.1)
            val pic = when { f != null -> "<figure${if (f.ratio < 0.75) " class=tall" else ""}><img src=\"${f.src}\"><figcaption>${esc(f.from)}. ${esc(f.caption.trimEnd('.'))}.</figcaption></figure>"
                shot != null -> "<figure><img src=\"${shot.first}\"><figcaption>From the video at ${clock(shot.second)}</figcaption></figure>"; else -> "" }
            // A short idea stays on one page with its picture.
            val short = words.length < 900 && table.isEmpty() && !words.contains("<ol>")
            b.append("<section${if (short) " class=k" else ""}><h2>${esc(x.optString("h"))}${chip(x.optDouble("t"))}</h2>")
            if (pic.isEmpty()) b.append(words) else if (wide) b.append(words).append(pic) else b.append("<div class=two><div>").append(words).append("</div>").append(pic).append("</div>")
            b.append(table).append(arBox(x.optString("ar"))).append("</section>")
        }

        list(s, "problems").takeIf { it.isNotEmpty() }?.let { ps ->
            b.append("<section><h2>Worked problems</h2><p class=cap>The app worked out every line of these again itself.</p>")
            ps.forEachIndexed { i, x -> b.append("<div class=pb><p><b class=no>${i + 1}</b>${en(x.optString("q"))}${chip(x.optDouble("t"))}</p>")
                val st = list(x, "steps")
                st.forEachIndexed { j, y -> val v = NoteMath.of(y.optString("expr")) ?: return@forEachIndexed
                    b.append("<div class=st><span>${en(y.optString("say"))}</span><span class=ex>${esc(pretty(y.optString("expr")))} = <b${if (j == st.size - 1) " class=an" else ""}>${NoteMath.show(v)}${unit(y.optString("unit"))}</b></span></div>") }
                b.append(arBox(x.optString("ar"))).append("</div>") }
            b.append("</section>")
        }
        list(s, "careful").takeIf { it.isNotEmpty() }?.let { cs -> b.append("<section><h2>Check this with your instructor</h2>")
            for (x in cs) b.append("<div class=w><p><b>In the video:</b> ${en(x.optString("said"))}${chip(x.optDouble("t"))}</p><p><b>The FAA says:</b> ${en(x.optString("right"))} <span class=src>${esc(x.optString("src"))}</span></p></div>")
            b.append("</section>") }
        list(s, "check").takeIf { it.isNotEmpty() }?.let { q -> b.append("<section><h2>Check yourself</h2>"); q.forEachIndexed { i, x -> b.append("<div class=q><b>${i + 1}.</b> ${en(x.optString("q"))}</div>") }; b.append("</section>") }
        s.optString("remember").takeIf { it.isNotBlank() && it != "null" }?.let { b.append("<section><h2>Remember it</h2>${arBox(it)}</section>") }

        list(s, "terms").takeIf { it.isNotEmpty() }?.let { ts -> b.append("<section><h2>Terms</h2><table class=g>")
            val seen = HashSet<String>()
            for (x in ts) { val k = p.term(x.optString("en")); val n = k?.first ?: x.optString("en"); if (n.isBlank() || !seen.add(n.lowercase())) continue
                b.append("<tr><td><b>${esc(n)}</b></td><td>${en(k?.third ?: x.optString("def"))}</td><td dir=rtl class=ta>${ar(k?.second ?: x.optString("ar"))}</td></tr>") }
            b.append("</table></section>") }
        list(s, "aircraft").takeIf { it.isNotEmpty() }?.let { cs -> b.append("<section><h2>Airplanes in this video</h2><table class=g><tr><th>Airplane</th><th>FAA type</th><th>What was said about it</th></tr>")
            for (x in cs) { val h = p.craft(x.optString("name"))
                b.append("<tr><td><b>${esc(h?.let { "${it.make} ${it.model}" } ?: x.optString("name"))}</b></td><td>${h?.let { "<b class=code>${esc(it.type.code)}</b> ${esc(it.type.what)}" } ?: "No single FAA type by this name"}</td><td>${en(x.optString("said"))}${chip(x.optDouble("t"))}</td></tr>") }
            b.append("</table><p class=cap>Types from FAA Order JO 7360.1K. For speeds, weights and limits, use the POH of the airplane you fly.</p></section>") }
        list(s, "check").takeIf { it.isNotEmpty() }?.let { q -> b.append("<section class=as><h2>Answers</h2>"); q.forEachIndexed { i, x -> b.append("<p><b>${i + 1}.</b> ${en(x.optString("a"))}</p>") }; b.append("</section>") }

        if (lines.isNotEmpty()) {
            val doubt = lines.count { it.unsure.isNotEmpty() }
            b.append("<section class=tr><h2>Everything that was said</h2><p class=cap>${if (doubt == 0) "The sound was listened to twice." else "The sound was listened to twice. Words <u>underlined like this</u> were not clear: play the video at that time to be sure."}${if (lite) " Google's lighter model wrote part of these notes, because the day's share of the better one was used: check them with more care." else ""}</p>")
            for (g in group(lines)) b.append("<div class=l><span class=t>${clock(g[0].t)}</span><div>${g.joinToString(" ") { said(it) }}</div><div dir=rtl class=la>${g.joinToString(" ") { ar(it.ar) }}</div></div>")
            b.append("</section>")
        }
        return b.append("</body></html>").toString()
    }

    private fun unit(u: String) = if (u.isBlank() || u == "null") "" else if (u[0] in "°%") esc(u) else " " + esc(u)

    private fun said(l: NoteLine): String {
        var t = esc(l.en)
        for (u in l.unsure.distinct()) if (u.isNotBlank()) t = Regex("(?<![\\w>])" + Regex.escape(esc(u)) + "(?![\\w<])", RegexOption.IGNORE_CASE).replace(t) { "<u>${it.value}</u>" }
        return t
    }

    /** Lines gathered into pieces of about half a minute, ending where a sentence does. */
    fun group(lines: List<NoteLine>): List<List<NoteLine>> {
        val out = ArrayList<List<NoteLine>>(); var g = ArrayList<NoteLine>()
        for (l in lines) { g.add(l); val d = l.e - g[0].t
            if ((d >= 22 && l.en.trimEnd().lastOrNull() in setOf('.', '?', '!', '…')) || d >= 45) { out.add(g); g = ArrayList() } }
        if (g.isNotEmpty()) out.add(g); return out
    }

    private val CSS = listOf(400, 600, 700).joinToString("") { w -> "@font-face{font-family:Plex;font-weight:$w;src:url(arabic$w.woff2);unicode-range:U+0600-06FF,U+0750-077F,U+FB50-FDFF,U+FE70-FEFF}@font-face{font-family:Plex;font-weight:$w;src:url(latin$w.woff2)}" } + """
@page{size:A4;margin:13mm 14mm 15mm}*{box-sizing:border-box}body{margin:0;font:10.6pt/1.5 Plex,sans-serif;color:#16202c;-webkit-print-color-adjust:exact}
h1{font-size:28pt;line-height:1.1;margin:0;font-weight:700;letter-spacing:-.02em}h2{font-size:16pt;margin:0 0 2.5mm;font-weight:700;color:#0d3b78;line-height:1.25;break-after:avoid}
.hero{padding:9mm 10mm 8mm;border-radius:5mm;margin-bottom:6mm;background:linear-gradient(120deg,#0b1a33,#153a6b 60%,#1f6fc4);color:#fff}.hero p{margin:3mm 0 0;font-size:11.5pt;color:#dbe8f7}.har{line-height:1.7}
.tag{display:inline-block;font-size:9pt;font-weight:600;background:#ffffff26;border-radius:20px;padding:1mm 3.5mm;margin:0 2mm 3mm 0}
.t{font-size:8.6pt;font-weight:600;color:#8a4b00;background:#ffe9c7;border-radius:20px;padding:.5mm 2.6mm;white-space:nowrap;vertical-align:middle}
.ar{font-size:11pt;line-height:1.75;color:#24405f;background:#eef5fd;border-radius:3mm;padding:2.6mm 4mm;margin:2.5mm 0 0;break-inside:avoid}
.two{display:grid;grid-template-columns:1fr 1fr;gap:7mm;align-items:start}figure{margin:0 0 1mm;break-inside:avoid}img{display:block;width:100%;border-radius:2.5mm}.two img{width:auto;max-width:100%;max-height:78mm;margin:0 auto}.k{break-inside:avoid}.tall img,.two .tall img{width:auto;max-width:100%;max-height:105mm;margin:0 auto}figcaption,.cap{font-size:8.3pt;color:#5d6b7e;margin-top:1.2mm}
.n{display:grid;gap:3mm;margin:0 0 6mm;break-inside:avoid}.n div{background:#f3f6fa;border-radius:3mm;padding:3mm 3.5mm;font-size:9pt;color:#5a6a7e}.n b{display:block;font-size:15pt;line-height:1.25;color:#0d3b78}
section{margin-bottom:6.5mm}p{margin:0 0 2mm;orphans:3;widows:3}mark{background:#fff08a;color:inherit;padding:.2mm .8mm;border-radius:1mm;-webkit-box-decoration-break:clone}
ol{margin:0;padding:0;list-style:none;counter-reset:s}ol li{counter-increment:s;position:relative;padding:0 0 2.6mm 10mm;break-inside:avoid}ol li:before{content:counter(s);position:absolute;left:0;top:.2mm;width:6.4mm;height:6.4mm;border-radius:50%;background:#1c5fb8;color:#fff;font-weight:600;font-size:9.5pt;text-align:center;line-height:6.4mm}
.f{font-size:12.5pt;font-weight:600;color:#0d3b78;background:#f3f6fa;border-radius:3mm;padding:2.6mm 4mm;margin:1mm 0 3mm;break-inside:avoid}
table{border-collapse:collapse;width:100%;margin:1mm 0 2mm}td,th{padding:1.9mm 2.6mm;text-align:left;border-bottom:1px solid #dfe6ee;vertical-align:top}th{color:#5a6a7e;font-size:9pt;font-weight:600}tr{break-inside:avoid}.g td{font-size:9.8pt}.g td:first-child{width:27%}td.ta{text-align:right;line-height:1.7;width:26%}.code{color:#1a7f42}
.pb{border:1px solid #d5e0ec;border-radius:3mm;padding:3.5mm 4.5mm;margin-bottom:3.5mm;break-inside:avoid}.no{display:inline-block;width:6mm;height:6mm;line-height:6mm;text-align:center;border-radius:50%;background:#1c5fb8;color:#fff;font-size:9pt;margin-right:2.4mm}
.st{display:grid;grid-template-columns:1fr auto;gap:5mm;padding:1.5mm 0;border-top:1px solid #edf1f6;font-size:10pt}.ex{font-weight:600;text-align:right}.an{color:#1a7f42;font-size:12pt}
.w{background:#fdeeec;border-radius:3mm;padding:3.2mm 4.5mm 1.6mm;margin-bottom:3mm;break-inside:avoid}.src{color:#8a4a42;font-size:8.8pt}
.q{background:#fff7ea;border-radius:3mm;padding:3mm 4.5mm;margin-bottom:2.6mm;break-inside:avoid}.q b{color:#8a4b00}.as p{font-size:9.8pt;margin-bottom:1.2mm}
.tr{break-before:page}.l{display:grid;grid-template-columns:15mm 1fr 1fr;gap:4mm;padding:1.8mm 0;border-top:1px solid #edf1f6;font-size:9pt;line-height:1.5;break-inside:avoid}.l .t{align-self:start;justify-self:start;font-size:8pt}.la{line-height:1.75;color:#24405f}u{text-decoration:underline dotted #d0342c 1.5px;text-underline-offset:2px}
"""
}
