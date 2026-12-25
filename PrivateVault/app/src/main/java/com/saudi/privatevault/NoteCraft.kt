package com.saudi.privatevault

/** The FAA's list of aircraft type designators (Order JO 7360.1K), so an airplane named in a video is written as it is really called. */
class NoteCraft(text: String) {
    class Type(val code: String, val kind: String, val engine: String, val makes: List<Pair<String, String>>) {
        /** "Fixed-wing, 1 piston engine": from the order's own code, "1P/S". */
        val what: String get() {
            val m = Regex("^(\\d)([PTJER])").find(engine) ?: return kind
            val n = m.groupValues[1]; val e = when (m.groupValues[2]) { "P" -> "piston"; "T" -> "turbine"; "J" -> "jet"; "E" -> "electric"; else -> "rocket" }
            return "$kind, $n $e engine" + if (n == "1") "" else "s"
        }
    }
    class Hit(val type: Type, val make: String, val model: String)

    private val types = text.lineSequence().mapNotNull { l ->
        val p = l.split('|', limit = 4); if (p.size < 4) null
        else Type(p[0], p[1], p[2], p[3].split(';').map { it.substringBefore(", ") to it.substringAfter(", ", "") })
    }.toList()

    private fun words(s: String) = s.uppercase().replace(Regex("(?<=[A-Z])-(?=\\d)"), "").replace("BEECHCRAFT", "BEECH").split(Regex("[^A-Z0-9]+")).filter { it.isNotEmpty() }

    /**
     * The type this name means, or null when the order does not hold it or the name could be several.
     * The maker (when it is said) and every number in the name have to be there; nothing is guessed.
     */
    fun find(name: String): Hit? {
        val w = words(name); if (w.isEmpty()) return null
        types.firstOrNull { w.size == 1 && it.code == w[0] }?.let { t -> return Hit(t, title(t.makes[0].first), t.makes[0].second) }
        // "Skyhawk" on its own is the Cessna here, not the Navy's jet; and a 172S is a 172 to the order.
        val alias = if (w.size == 1) ALIAS[w[0]] ?: w else w
        return search(alias) ?: alias.map { it.replace(Regex("^(\\d{3})[A-Z]{1,2}$"), "$1") }.takeIf { it != alias }?.let(::search)
    }

    private fun search(alias: List<String>): Hit? {
        var best: Hit? = null; var top = 0; var tie = false
        for (t in types) for ((make, model) in t.makes) {
            val mk = words(make); val md = words(model)
            val left = alias.filter { it !in mk }
            if (left.isEmpty()) continue
            if (!left.all { x -> md.any { it == x || (x.any(Char::isDigit) && x.length >= 3 && it.trimStart('A', 'P', 'R', 'S', 'D') == x) } }) continue
            var s = 100 - (md.size - left.size) * 4 + (if (left.size < alias.size) 30 else 0) + (if (md == left) 20 else 0)
            if (left.size == alias.size && left.none { x -> x.any(Char::isDigit) } && left.joinToString("").length < 5) s -= 60
            if (s > top) { top = s; best = Hit(t, title(make), model); tie = false } else if (s == top && best?.type?.code != t.code) tie = true
        }
        return best?.takeIf { top >= 70 && !tie }
    }

    private fun title(s: String) = s.split(' ').joinToString(" ") { if (it.length <= 3) it else it.lowercase().replaceFirstChar(Char::uppercase) }

    companion object {
        private val ALIAS = mapOf("SKYHAWK" to listOf("CESSNA", "172", "SKYHAWK"), "SKYLANE" to listOf("CESSNA", "182", "SKYLANE"), "CARDINAL" to listOf("CESSNA", "177", "CARDINAL"))
        /** What a student's videos talk about most, given to the listener so that it spells them right. */
        const val COMMON = "Cessna 150, 152, 162 Skycatcher, 172 Skyhawk, 177 Cardinal, 182 Skylane, 206 Stationair, 208 Caravan, 210 Centurion, 310; " +
            "Piper Cub, Cherokee, Warrior, Archer, Arrow, Cherokee Six, Saratoga, Seneca, Seminole, Tomahawk, Malibu; Beechcraft Bonanza, Baron, Duchess, Musketeer, King Air; " +
            "Cirrus SR20, SR22; Diamond DA20, DA40, DA42; Evektor SportStar; Mooney M20; Grumman Tiger; Citabria, Decathlon, Extra 300; Pitts; Robinson R22, R44; Garmin G1000, G5, GTN 650, GNS 430; ForeFlight"
    }
}
