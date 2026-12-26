package com.saudi.privatevault

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * The videos and the pictures by where they came from: the folder they were put in (Gleim, a course), or, for pictures
 * in no folder, the tablet's screenshots, its camera, and the rest. Told from names and folders; nothing is moved.
 */
object MediaShelves {
    const val LOOSE = "loose"; const val SHOTS = "shots"; const val CAMERA = "camera"
    /** [key]: a folder's id, or one of the three above. [name]: the folder's name, empty for those three. */
    class Source(val key: String, val name: String, val items: List<Entry.FileEntry>)
    /** What lies together inside a source; [name] is empty for what belongs to none. */
    class Part(val name: String, val items: List<Entry.FileEntry>, val month: YearMonth? = null)

    private val SHOT = Regex("^(screen ?shot|screen_?shot|screen ?capture|لقطة)", RegexOption.IGNORE_CASE)
    private val PHOTO = Regex("^((img|pxl|dsc|dscn|mvimg|p)[_-]?\\d{4,}|20\\d{6}_\\d{6})", RegexOption.IGNORE_CASE)
    private val DAY = Regex("(?<!\\d)(20\\d\\d)[-_.]?(0[1-9]|1[0-2])[-_.]?(0[1-9]|[12]\\d|3[01])(?!\\d)")

    /** The outermost folder over [id], and the names of those between: "" when the file lies in it. */
    private fun place(id: String?, by: Map<String, Folder>): Pair<Folder, String>? {
        var f = by[id ?: return null] ?: return null; val names = ArrayList<String>()
        while (names.size < 40) { val up = f.parentId?.let { by[it] } ?: break; names.add(0, f.name); f = up }
        return f to names.joinToString(" / ")
    }

    fun sources(entries: List<Entry.FileEntry>, folders: List<Folder>, pictures: Boolean): List<Source> {
        val by = folders.associateBy { it.id }
        val all = entries.groupBy { e -> place(e.item.folderId, by)?.first?.id ?: if (!pictures) LOOSE else if (SHOT.containsMatchIn(e.item.name)) SHOTS else if (PHOTO.containsMatchIn(e.item.name)) CAMERA else LOOSE }
        val own = listOf(SHOTS, CAMERA, LOOSE)
        return all.filterKeys { it !in own }.map { (k, l) -> Source(k, by.getValue(k).name, l) }.sortedWith(compareBy(NaturalOrder) { it.name }) + own.mapNotNull { k -> all[k]?.let { Source(k, "", if (k == LOOSE) it else newest(it)) } }
    }

    /** The day in a picture's name, as the tablet writes it there; else the day it was added. */
    fun day(i: VaultItem): LocalDate = DAY.find(i.name)?.destructured?.let { (y, m, d) -> try { LocalDate.of(y.toInt(), m.toInt(), d.toInt()) } catch (e: Exception) { null } } ?: Instant.ofEpochMilli(i.added).atZone(ZoneId.systemDefault()).toLocalDate()
    private fun newest(l: List<Entry.FileEntry>) = l.sortedWith(compareByDescending<Entry.FileEntry> { day(it.item) }.thenByDescending { it.item.name })

    /** A folder's files by the folders inside it; what lies in none of them comes last. */
    fun inside(s: Source, folders: List<Folder>): List<Part> { val by = folders.associateBy { it.id }
        return s.items.groupBy { place(it.item.folderId, by)?.second ?: "" }.map { (n, l) -> Part(n, l) }.sortedWith(compareBy<Part> { it.name.isEmpty() }.thenBy(NaturalOrder) { it.name }) }

    fun months(s: Source): List<Part> = newest(s.items).groupBy { YearMonth.from(day(it.item)) }.map { (m, l) -> Part("", l, m) }

    /** By what they are about. A subject with one video only would be a shelf of one: those stand together at the end, each with its subject told. */
    fun subjects(s: Source, of: (VaultItem) -> String): List<Part> {
        val g = s.items.groupBy { of(it.item) }; val (many, few) = g.entries.partition { it.key.isNotEmpty() && it.value.size > 1 }
        // No subject with several: they stay in the order they had.
        if (many.isEmpty()) return listOf(Part("", s.items.map { e -> Entry.FileEntry(e.item, of(e.item).ifEmpty { null }) }))
        val rest = few.sortedWith(compareBy<Map.Entry<String, List<Entry.FileEntry>>> { it.key.isEmpty() }.thenBy(NaturalOrder) { it.key }).flatMap { (t, l) -> l.map { Entry.FileEntry(it.item, t.ifEmpty { null }) } }
        return many.map { (t, l) -> Part(t, l.map { Entry.FileEntry(it.item, null) }) }.sortedWith(compareBy(NaturalOrder) { it.name }) + if (rest.isEmpty()) emptyList() else listOf(Part("", rest))
    }

    /** What each Gleim video is about: under its file's name, and under its question's number where only one subject has it. */
    fun topics(saved: List<PrepBank.Q>): Map<String, String> {
        val out = HashMap<String, String>(); val told = saved.filter { it.topic != "GENERAL" }
        for (q in told) out[StudyBookActivity.videoName(q.p)] = q.topic
        told.filter { it.n.isNotEmpty() }.groupBy { it.n }.forEach { (n, l) -> l.map { it.topic }.distinct().singleOrNull()?.let { out["Q$n"] = it } }
        return out
    }
    fun topic(i: VaultItem, known: Map<String, String>): String =
        known[i.name] ?: Regex("^Q\\d+(?= )").find(i.name)?.let { known[it.value] } ?: StudyBookActivity.topicOf(i.name.substringBeforeLast('.')).takeIf { it != "GENERAL" } ?: ""
}
