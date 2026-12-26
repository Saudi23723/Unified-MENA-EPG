package com.saudi.privatevault

import java.time.LocalDate

/**
 * Which shelf a document stands on, told from its name and folder: the FAA's handbooks, the airports' pages, the
 * standards and rules, the study notes, and the rest. A book saved by the chapter is one book. Nothing is moved.
 */
object DocShelves {
    enum class Shelf(val title: Int) {
        HANDBOOKS(R.string.shelf_handbooks), AIRPORTS(R.string.shelf_airports), RULES(R.string.shelf_rules), NOTES(R.string.shelf_notes), MINE(R.string.shelf_mine)
    }

    /**
     * [key]: the same for all files of one book. [part]: what of the book this file is, empty when it is the whole.
     * [cover]: the FAA's cover kept in the app, by its short name. [edition]: the first day an airport's page is good.
     */
    class Book(val shelf: Shelf, val key: String, val title: String, val part: String = "", val cover: String? = null, val edition: LocalDate? = null, val region: Boolean = false) {
        val full get() = if (shelf == Shelf.HANDBOOKS && !title.contains("handbook", true)) "$title Handbook" else title
        /** The number of the chapter this file is. */
        val chapter get() = Regex("^chapter\\s*(\\d+)", RegexOption.IGNORE_CASE).find(part)?.groupValues?.get(1)
    }

    private class Known(val key: String, val title: String, words: String, val cover: String? = null) { val re = Regex(words, RegexOption.IGNORE_CASE) }
    private val books = listOf(
        Known("afh", "Airplane Flying", "airplane flying handbook|8083-3[a-z]?\\b", "afh"),
        Known("phak", "Aeronautical Knowledge", "(pilot.?s )?handbook of aeronautical knowledge|\\bphak\\b|8083-25[a-z]?\\b", "phak"),
        Known("ifh", "Instrument Flying", "instruments? flying handbook|8083-15[a-z]?\\b", "ifh"),
        Known("iph", "Instrument Procedures", "instruments? procedures? handbook|8083-16[a-z]?\\b", "iph"),
        Known("aih", "Aviation Instructor's", "(aviation )?instructor.?s.? handbook|8083-9[a-z]?\\b", "aih"),
        Known("awh", "Aviation Weather", "aviation weather handbook|8083-28[a-z]?\\b"),
        Known("aah", "Advanced Avionics", "(advanced )?avionics handbook|8083-6[a-z]?\\b"),
        Known("rmh", "Risk Management", "risk management handbook|8083-2[a-z]?\\b"),
        Known("wbh", "Weight and Balance", "weight (and|&|&amp;) balance handbook|8083-1[a-z]?\\b"),
    )
    private val rules = listOf(
        Known("acs-private", "Private Pilot ACS", "private pilot.*(\\bacs\\b|certification standards)"),
        Known("acs-instrument", "Instrument Rating ACS", "instrument.*(\\bacs\\b|certification standards)"),
        Known("acs-commercial", "Commercial Pilot ACS", "commercial.*(\\bacs\\b|certification standards)"),
        Known("acs-cfi", "Flight Instructor ACS", "instructor.*(\\bacs\\b|certification standards)"),
        Known("aim", "AIM", "aeronautical information manual|^aim\\b"),
        Known("pcg", "Pilot/Controller Glossary", "pilot.?controller glossary"),
        Known("akts", "Knowledge Test Supplement", "testing supplement"),
        Known("review", "Effective Flight Review", "effective flight review"),
        Known("tfr", "Avoiding TFRs", "avoiding tfrs?"),
    )
    private val AC = Regex("^AC[ _]?(\\d+-\\d+[A-Z]?)\\b", RegexOption.IGNORE_CASE)
    private val RULE = Regex("\\bACS\\b|\\bFAR\\b|\\bCFR\\b|(?i:certification standards|advisory circular|federal aviation regulation)")
    private val EDITION = Regex("(\\d{2})(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)(\\d{4})")
    private val MONTHS = "JAN FEB MAR APR MAY JUN JUL AUG SEP OCT NOV DEC".split(' ')
    private val NUMBER = Regex("[ ,(]*faa-[hs]-[\\w-]+\\)?", RegexOption.IGNORE_CASE)

    private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    private fun bare(file: String): String { val e = file.substringAfterLast('.', ""); return (if (e.length in 2..4 && !e.contains(' ')) file.dropLast(e.length + 1) else file).trim().ifEmpty { file } }

    /** [path]: the folders the file is in, "A / B". */
    fun of(file: String, path: String): Book {
        val name = bare(file); val base = name.substringBefore(" · ").trim(); val rest = name.substringAfter(" · ", "").trim()
        val top = path.substringBefore(" / ").trim()
        if (top == NoteShelf.BIG || top == Notebooks.FOLDER || Regex("study notes( \\(\\d+\\))?$", RegexOption.IGNORE_CASE).containsMatchIn(name))
            return Book(Shelf.NOTES, "n:$path/$file", name.replace(Regex("\\s*[-–·]\\s*study notes", RegexOption.IGNORE_CASE), "").trim().ifEmpty { name })
        if (top == SupplementShelf.FOLDER || name.contains("Chart Supplement")) {
            val day = EDITION.find(name)?.let { try { LocalDate.of(it.groupValues[3].toInt(), MONTHS.indexOf(it.groupValues[2]) + 1, it.groupValues[1].toInt()) } catch (e: Exception) { null } }
            val whole = base == "Chart Supplement"; val t = (if (whole) rest.substringBefore(" · ") else base).trim().ifEmpty { name }
            return Book(Shelf.AIRPORTS, "a:" + plain(t), t, edition = day, region = whole)
        }
        for (r in rules) if (r.re.containsMatchIn(name)) return Book(Shelf.RULES, r.key, r.title)
        AC.find(name)?.let { return Book(Shelf.RULES, "ac:" + it.groupValues[1].uppercase(), "AC " + it.groupValues[1].uppercase()) }
        // Saved from one book's page, a file can still be of another book: what the file itself says goes first.
        for (part in listOf(rest, base)) for (b in books) b.re.find(part)?.let { m ->
            val more = if (part === rest) rest.removeRange(m.range) else (base.removeRange(m.range) + " " + rest)
            return Book(Shelf.HANDBOOKS, b.key, b.title, tidy(more), b.cover)
        }
        if (name.contains("handbook", true)) {
            val t = base.replace(NUMBER, "").replace(Regex("\\s*handbook$", RegexOption.IGNORE_CASE), "").trim().ifEmpty { base }
            return Book(Shelf.HANDBOOKS, "h:" + plain(t), t, tidy(rest))
        }
        if (RULE.containsMatchIn(name)) return Book(Shelf.RULES, "r:" + plain(name), name)
        // What else was saved from the FAA's pages: a piece of a book there.
        if (top == EfbCheckActivity.REFERENCES) return Book(Shelf.HANDBOOKS, "h:" + plain(base), base, tidy(rest))
        return Book(Shelf.MINE, "m:$path/$file", name)
    }

    private fun tidy(s: String) = s.replace(NUMBER, "").replace(Regex("\\s*\\(\\s*\\)"), "").replace(Regex("\\s+"), " ").trim(' ', '·', '-', '–', ',', ':', '.')

    /** One place on a shelf: a file, or the files of one book. */
    class Group(val book: Book, val files: List<Pair<Entry.FileEntry, Book>>) {
        val one get() = files.singleOrNull()?.first
        /** The file that is the whole book. */
        val whole get() = files.firstOrNull { it.second.part.isEmpty() }?.first
    }

    fun groups(entries: List<Entry.FileEntry>): Map<Shelf, List<Group>> {
        val all = entries.map { it to of(it.item.name, VaultStore.pathOf(it.item.folderId)) }
        return Shelf.values().associateWith { s ->
            val g = all.filter { it.second.shelf == s }.groupBy { it.second.key }.values.map { l ->
                val f = l.sortedWith(compareByDescending<Pair<Entry.FileEntry, Book>> { it.second.edition?.toEpochDay() ?: 0L }.thenBy { it.second.part.isNotEmpty() }.thenBy(NaturalOrder) { it.second.part }); Group(f[0].second, f) }
            // The pilot's own files stay in the order chosen for them; the notes stand by the folder they are of.
            when (s) { Shelf.MINE -> g; Shelf.NOTES -> g.sortedWith(compareBy(NaturalOrder) { VaultStore.pathOf(it.files[0].first.item.folderId) + " / " + it.book.title })
                Shelf.AIRPORTS -> g.sortedWith(compareBy<Group> { it.book.region }.thenBy(NaturalOrder) { it.book.title }); else -> g.sortedWith(compareBy(NaturalOrder) { it.book.title }) }
        }.filterValues { it.isNotEmpty() }
    }

    /** The day an airport's page ends: they come every 56 days. */
    fun ends(b: Book): LocalDate? = b.edition?.plusDays(56)
}
