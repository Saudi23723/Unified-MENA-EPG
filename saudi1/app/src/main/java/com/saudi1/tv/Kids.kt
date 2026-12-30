package com.saudi1.tv

/** What is for children, by its name (owner, 30 Dec 2026; the same rules as on the Samsung). Only words: nothing of Android here. */
object Kids {
    // a group for children by its name, and a channel for children in any group: the playlists have them spread over OSN, STC,
    // beIN and the countries (the same rules as on the Samsung)
    private val KG = Regex("(?:^|[^a-z])(?:kids?|kidz|child(?:ren)?|cartoons?|animations?|animasyon|toddlers?|disney(?!\\s*(?:\\+|plus))|nick(?:elodeon)?(?:\\s?jr)?|cbeebies|toons?|boomerang|çocuk|cocuk|çizgi|cizgi|enfants?|jeunesse|infantil|niños|kinder|bambini)(?![a-z])|أطفال|اطفال|للأطفال|كرتون|كارتون|سبيستون", RegexOption.IGNORE_CASE)
    private val KC = Regex("(?:^|[^a-z0-9])(?:kids?|kidz|children|cartoon(?:ito|s)?|cn(?=\\s*(?:arabic|english|ar|en|hd|fhd|4k|uhd|sd|$))|nick(?:elodeon|toons?)?(?:\\s*jr\\.?|\\s*junior)?(?!\\s*(?:music|news))|disney(?!\\s*(?:\\+|plus))|space\\s*toon|baraem|jeem|mbc\\s*3|boomerang|cbeebies|cbbc|karameesh|toyor|baby\\s*tv|baby\\s*first|duck\\s*tv|moonbug|tiny\\s*pop|pop\\s*max|gulli|tiji|canal\\s*j|minika|trt\\s*(?:cocuk|çocuk)|treehouse|teletoon|family\\s*jr|(?:rte|dea|sky)\\s*junior|peppa|cocomelon|masha|blippi|looney\\s*tunes|tom\\s*(?:and|&)\\s*jerry)(?![a-z])" +
        "|^(?:vip\\s+)?majid(?!\\s*al)(?![a-z])|^(?:قناة\\s+|أفلام\\s+|افلام\\s+|مسلسلات\\s+)?(?:ال)?(?:أطفال|اطفال|كرتون|براعم|سبيس\\s*تون|كراميش|طيور الجن)", RegexOption.IGNORE_CASE)
    private val EVENT = Regex("^(?!.*24/7).*(PPV|PAY PER VIEW|EVENT|PACKAGE|ESPN\\+|TSN\\+|SN\\+|PEACOCK|PARAMOUNT|CUP GAMES|NFL SPORTS|NBA PASS|DAZN|STAN\\b|SOCCER|\\bNBA\\b|\\bNFL\\b|\\bNHL\\b|\\bMLB\\b|\\bNCAA|MAX ESPN|\\bFLO\\b|FLOSPORT)", RegexOption.IGNORE_CASE)
    // the word is there, and yet it is not for them (a series for grown-ups, a channel that changes in the evening, a match)
    private val NOT = Regex("married|with children|wife and kids|cartoon president|cool kids|kids are al+ ?right|kids in the hall|darndest|adult\\s*swim|comedy\\s*central|\\bvs\\b", RegexOption.IGNORE_CASE)
    private const val SMALL = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ"
    /** a name as plain letters: the small capitals of the playlists' groups, the flags and the signs in front gone */
    fun flat(s: String): String {
        val b = StringBuilder(s.length)
        for (ch in s) {
            if (ch == 'ѕ') { b.append('S'); continue }
            val k = if (ch == 'x' || ch.code < 0x100) -1 else SMALL.indexOf(ch)
            b.append(if (k >= 0) 'A' + k else ch)
        }
        return java.text.Normalizer.normalize(b, java.text.Normalizer.Form.NFKC).replace(Regex("[\\x{1F000}-\\x{1FFFF}\\uFE0F\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]"), "").replace(Regex("\\s+"), " ").trimStart(' ', '|').trim()
    }
    fun group(name: String): Boolean { val n = flat(name); return KG.containsMatchIn(n) && !NOT.containsMatchIn(n) && !event(name) }
    fun channel(name: String): Boolean { val n = flat(name); return KC.containsMatchIn(n) && !NOT.containsMatchIn(n) }
    /** a group of matches (their channels change every day), unless it says itself that it is for children */
    fun event(name: String): Boolean { val n = flat(name); return EVENT.containsMatchIn(n) && !Regex("kid|toon", RegexOption.IGNORE_CASE).containsMatchIn(n) }
}
