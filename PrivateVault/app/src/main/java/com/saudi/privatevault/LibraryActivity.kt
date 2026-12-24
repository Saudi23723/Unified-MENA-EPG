package com.saudi.privatevault

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * The pilot's library from the FAA itself: the AIM, the FARs (Parts 1, 61,
 * 91 and NTSB 830), the Private Pilot ACS and the handbooks. A PDF is found
 * on the FAA's own page each time (its address changes with each edition),
 * downloaded once into «📚 References», and read with the pens and Gemini.
 * The FARs open as the official eCFR, always current.
 */
class LibraryActivity : BaseActivity() {

    private lateinit var col: LinearLayout
    private fun dp(v: Int) = EfbUi.dp(this, v)

    /** A book: its file name, the FAA page that links it, and how its link is named there. */
    private class Book(val icon: String, val title: String, val sub: String, val file: String?, val page: String, val pattern: String?, val asset: String? = null)

    private val books = listOf(
        Book("🎓", "Checkride & Knowledge Test Prep", "Everything to know, by ACS area, with flash cards", null, "cr:", null),
        Book("📘", "Jeppesen · Private Pilot Maneuvers", "40 maneuvers: figures, clear steps, FAA standards, search", null, "jepp:", null),
        Book("🛩", "Private Pilot Maneuvers", "Every maneuver animated · SportStar speeds · ACS standards", null, "man:", null),
        Book("🗓", "Private Pilot Syllabus", "22 lessons in three stages, ticked off with dates and notes · 61.109", null, "syl:", null),
        Book("📄", "AC 91-78A · Use of Electronic Flight Bags", "FAA, 23 Feb 2024 · in the app", "AC 91-78A · Use of Electronic Flight Bags.pdf", "", null, "library/AC_91-78A_EFB.pdf"),
        Book("📨", "AC 00-46F · Aviation Safety Reporting Program", "NASA ASRS · FAA, 2 Apr 2021 · in the app", "AC 00-46F · Aviation Safety Reporting Program.pdf", "", null, "library/AC_00-46F_ASRS.pdf"),
        Book("🧑‍✈️", "Conducting an Effective Flight Review", "FAA guide for 61.56 · in the app", "Conducting an Effective Flight Review.pdf", "", null, "library/Effective_Flight_Review.pdf"),
        Book("⛔", "Tips for Avoiding TFRs", "NORAD · plan, talk, squawk · in the app", "Tips for Avoiding TFRs (NORAD).pdf", "", null, "library/TFR_Tips_NORAD.pdf"),
        Book("📘", "AIM · Aeronautical Information Manual", "Procedures, ATC, weather, airspace (FAA, current)", "AIM · Aeronautical Information Manual.pdf",
            "https://www.faa.gov/air_traffic/publications/", "aim[^\"'<>]*basic[^\"'<>]*\\.pdf|aim_[^\"'<>]*\\.pdf"),
        Book("📗", "Pilot/Controller Glossary", "Every ATC word and phrase", "Pilot Controller Glossary.pdf",
            "https://www.faa.gov/air_traffic/publications/", "pcg[^\"'<>]*\\.pdf"),
        Book("📚", "All of 14 CFR", "Every part, by chapter, with search", null, "cfr:14", null),
        Book("📚", "49 CFR · NTSB & TSA", "The aviation chapters (VIII, XII)", null, "cfr:49", null),
        Book("⚖️", "14 CFR Part 61", "Certification: pilots and instructors (eCFR, current)", null, "https://www.ecfr.gov/current/title-14/part-61", null),
        Book("⚖️", "14 CFR Part 91", "General operating and flight rules (eCFR, current)", null, "https://www.ecfr.gov/current/title-14/part-91", null),
        Book("⚖️", "14 CFR Part 1", "Definitions and abbreviations (eCFR, current)", null, "https://www.ecfr.gov/current/title-14/part-1", null),
        Book("⚖️", "49 CFR Part 830 · NTSB", "Accident and incident reporting (eCFR, current)", null, "https://www.ecfr.gov/current/title-49/part-830", null),
        Book("🔧", "14 CFR Part 43", "Maintenance; Appendix A: preventive maintenance a pilot may do", null, "https://www.ecfr.gov/current/title-14/part-43", null),
        Book("📣", "14 CFR Part 39", "Airworthiness Directives", null, "https://www.ecfr.gov/current/title-14/part-39", null),
        Book("🩺", "14 CFR Part 67", "Medical standards and certification", null, "https://www.ecfr.gov/current/title-14/part-67", null),
        Book("🩺", "14 CFR Part 68", "BasicMed", null, "https://www.ecfr.gov/current/title-14/part-68", null),
        Book("🗺", "14 CFR Part 71", "Airspace designations (Class A–E, airways)", null, "https://www.ecfr.gov/current/title-14/part-71", null),
        Book("⛔", "14 CFR Part 73", "Special use airspace (restricted, prohibited)", null, "https://www.ecfr.gov/current/title-14/part-73", null),
        Book("🛡", "14 CFR Part 99", "Security control of air traffic (ADIZ)", null, "https://www.ecfr.gov/current/title-14/part-99", null),
        Book("🏫", "14 CFR Part 141", "Pilot schools (structured courses)", null, "https://www.ecfr.gov/current/title-14/part-141", null),
        Book("🛂", "49 CFR Part 1552 · TSA", "Flight training security: non-US citizens", null, "https://www.ecfr.gov/current/title-49/part-1552", null),
        Book("🎓", "Private Pilot ACS (Airplane)", "What the checkride tests, task by task", "Private Pilot ACS Airplane.pdf",
            "https://www.faa.gov/training_testing/testing/acs", "private[^\"'<>]*airplane[^\"'<>]*acs[^\"'<>]*\\.pdf|private_airplane[^\"'<>]*\\.pdf"),
        Book("📕", "Pilot's Handbook of Aeronautical Knowledge", "FAA-H-8083-25", "PHAK FAA-H-8083-25.pdf",
            "https://www.faa.gov/regulations_policies/handbooks_manuals/aviation/phak", "faa-h-8083-25[a-z]?\\.pdf"),
        Book("📙", "Airplane Flying Handbook", "FAA-H-8083-3", "Airplane Flying Handbook FAA-H-8083-3.pdf",
            "https://www.faa.gov/regulations_policies/handbooks_manuals/aviation/airplane_handbook", "faa-h-8083-3[a-z]?\\.pdf"),
        Book("📝", "Airman Knowledge Testing Supplement", "Private Pilot written test figures (FAA, 176 MB, downloaded once)", "Airman Knowledge Testing Supplement Private.pdf",
            "https://www.faa.gov/sites/faa.gov/files/training_testing/testing/supplements/sport_rec_private_akts.pdf", null),
        Book("🗺", "Aeronautical Chart User's Guide", "Every symbol on the sectional and the TAC", null,
            "hb:https://www.faa.gov/air_traffic/flight_info/aeronav/digital_products/aero_guide/", null),
        Book("📚", "All FAA handbooks & manuals", "Risk Management, Weight & Balance, Instructor's… chapter by chapter", null,
            "hb:https://www.faa.gov/regulations_policies/handbooks_manuals/aviation", null),
        Book("🌤", "Aviation Weather Handbook", "FAA-H-8083-28", "Aviation Weather Handbook FAA-H-8083-28.pdf",
            "https://www.faa.gov/regulations_policies/handbooks_manuals/aviation", "faa-h-8083-28[a-z]?\\.pdf"),
        Book("🧭", "Instrument Flying Handbook", "FAA-H-8083-15", "Instrument Flying Handbook FAA-H-8083-15.pdf",
            "https://www.faa.gov/regulations_policies/handbooks_manuals/aviation", "faa-h-8083-15[a-z]?\\.pdf"),
        Book("📐", "Instrument Procedures Handbook", "FAA-H-8083-16", "Instrument Procedures Handbook FAA-H-8083-16.pdf",
            "https://www.faa.gov/regulations_policies/handbooks_manuals/aviation", "faa-h-8083-16[a-z]?\\.pdf"),
        Book("📘", "FAA Chart Supplement", "The whole regional book: every airport's page, bound and kept offline", null, "cs:", null),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        col = EfbUi.screen(this, getString(R.string.lib_title))
        col.addView(EfbUi.text(this, getString(R.string.lib_intro), 13f, EfbUi.DIM).apply { setPadding(dp(4), dp(4), dp(4), dp(10)) })
        myBooks()
        col.addView(EfbUi.text(this, getString(R.string.lib_faa).uppercase(), 12f, EfbUi.DIM, bold = true).apply { letterSpacing = 0.08f; setPadding(dp(6), dp(18), dp(6), dp(6)) })
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = EfbUi.cardBg(this@LibraryActivity, EfbUi.CARD, 16).apply { setStroke(0, 0) } }
        for ((i, b) in books.withIndex()) {
            if (i > 0) card.addView(android.view.View(this).apply { setBackgroundColor(EfbUi.CARD_LINE) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(56) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(12), dp(12)) }
            row.addView(EfbUi.text(this, b.icon, 20f), LinearLayout.LayoutParams(dp(34), -2))
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), 0, 0, 0) }
            t.addView(EfbUi.ltr(EfbUi.text(this, b.title, 15.5f, EfbUi.TEXT, bold = true)))
            val sub = EfbUi.ltr(EfbUi.text(this, b.sub + if (b.file != null && held(b) != null) "  ·  ✓ " + getString(R.string.lib_saved) else "", 12.5f, EfbUi.DIM))
            t.addView(sub)
            row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            row.setBackgroundResource(R.drawable.item_focus_bg)
            row.setOnClickListener { open(b, sub) }
            card.addView(row)
        }
        col.addView(card)
        EfbUi.stagger(col)
    }

    private val pick = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val item = withContext(Dispatchers.IO) { try { VaultStore.copyIn(this@LibraryActivity, uri, refs()) } catch (e: Exception) { null } }
            if (item == null) { Toast.makeText(this@LibraryActivity, R.string.open_failed, Toast.LENGTH_LONG).show(); return@launch }
            recreate()
            read(item)
        }
    }

    /** The pilot's own study books (the Private Pilot guide, school handouts…), first, with a button to add one. */
    private fun myBooks() {
        col.addView(EfbUi.text(this, getString(R.string.lib_mine).uppercase(), 12f, EfbUi.DIM, bold = true).apply { letterSpacing = 0.08f; setPadding(dp(6), dp(8), dp(6), dp(6)) })
        val builtIn = books.mapNotNull { it.file }.toSet()
        val mine = VaultStore.itemsIn(refs()).filter { it.name !in builtIn && it.kind == Kind.PDF }.sortedBy { it.name.lowercase() }
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = EfbUi.cardBg(this@LibraryActivity, EfbUi.CARD, 16).apply { setStroke(0, 0) } }
        for ((i, book) in mine.withIndex()) {
            if (i > 0) card.addView(android.view.View(this).apply { setBackgroundColor(EfbUi.CARD_LINE) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(56) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(12), dp(12)) }
            row.addView(EfbUi.text(this, "📒", 20f), LinearLayout.LayoutParams(dp(34), -2))
            row.addView(EfbUi.ltr(EfbUi.text(this, book.name.removeSuffix(".pdf"), 15.5f, EfbUi.TEXT, bold = true)).apply { setPadding(dp(8), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            row.setBackgroundResource(R.drawable.item_focus_bg)
            row.setOnClickListener { read(book) }
            card.addView(row)
        }
        val add = EfbUi.text(this, "➕ " + getString(R.string.lib_add), 15.5f, EfbUi.ACCENT, bold = true).apply { setPadding(dp(16), dp(14), dp(16), dp(14)) }
        if (mine.isNotEmpty()) card.addView(android.view.View(this).apply { setBackgroundColor(EfbUi.CARD_LINE) }, LinearLayout.LayoutParams(-1, 1))
        add.setOnClickListener { VaultLock.keepUnlockedOnce = true; pick.launch(arrayOf("application/pdf")) }
        card.addView(add)
        col.addView(card)
    }

    private fun refs(): String =
        (VaultStore.childFolders(null).firstOrNull { it.name == EfbCheckActivity.REFERENCES } ?: VaultStore.addFolder(EfbCheckActivity.REFERENCES, null)).id

    private fun held(b: Book) = VaultStore.itemsIn(refs()).firstOrNull { it.name == b.file }

    private fun read(item: VaultItem) = startActivity(Intent(this, PdfViewerActivity::class.java).putExtra(Viewers.EXTRA_ID, item.id))

    /** The Chart Supplement's index: an airport's identifier opens the book at the page its entry starts. */
    private fun findInSupplement(book: VaultItem, sub: TextView) {
        sub.text = "Reading the book's index…"
        lifecycleScope.launch {
            val idx = withContext(Dispatchers.IO) {
                try { ChartSupplementBook.index(this@LibraryActivity, book) { done, all -> runOnUiThread { sub.text = "Indexing the book: page $done of $all" } } }
                catch (e: Throwable) { emptyMap() }
            }
            sub.text = if (idx.isEmpty()) "The index could not be made from this book." else "✓ Index: ${idx.size} airports"
            if (idx.isEmpty()) return@launch
            val input = android.widget.EditText(this@LibraryActivity).apply { hint = "Identifier, e.g. KBVU or BVU, or a name" }
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this@LibraryActivity).setTitle("Find an airport").setView(input)
                .setPositiveButton("Find") { _, _ ->
                    val q = input.text.toString().trim().uppercase()
                    val hits = idx.entries.filter { it.key == q || it.key == "K$q" || (q.length >= 3 && it.value.second.contains(q)) }
                        .distinctBy { it.value.first }.take(30)
                    when {
                        hits.isEmpty() -> Toast.makeText(this@LibraryActivity, "Not in this volume: $q", Toast.LENGTH_LONG).show()
                        hits.size == 1 -> openAt(book, hits[0].value.first)
                        else -> com.google.android.material.dialog.MaterialAlertDialogBuilder(this@LibraryActivity).setTitle(q)
                            .setItems(hits.map { "${it.key}  ${it.value.second}  · p.${it.value.first + 1}" }.toTypedArray()) { _, i -> openAt(book, hits[i].value.first) }.show()
                    }
                }.setNegativeButton(R.string.cancel, null).show()
        }
    }

    private fun openAt(item: VaultItem, page: Int) =
        startActivity(Intent(this, PdfViewerActivity::class.java).putExtra(Viewers.EXTRA_ID, item.id).putExtra("start_page", page))

    /** The Chart Supplement, a region at a time: chosen, fetched page by page, and bound into one book. */
    private fun supplementBook(sub: TextView) {
        val folder = VaultStore.childFolders(null).firstOrNull { it.name == SupplementShelf.FOLDER }
        val have = folder?.let { f -> VaultStore.itemsIn(f.id).filter { it.name.startsWith("Chart Supplement · ") } }.orEmpty()
        val labels = ChartSupplementBook.REGIONS.map { (k, name) ->
            val mine = have.firstOrNull { it.name.startsWith("Chart Supplement · $k · ") }
            "$k   $name" + (mine?.let { "\n✓ already here" } ?: "")
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("📘 Chart Supplement")
            .setMessage("The FAA publishes it only as hundreds of separate pages. Pick a volume and the app will fetch them all and bind them into one book — about 30 MB, once every 56 days.")
            .setItems(labels.toTypedArray()) { _, i ->
                val region = ChartSupplementBook.REGIONS[i].first
                have.firstOrNull { it.name.startsWith("Chart Supplement · $region · ") }?.let { book ->
                    com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle(book.name)
                        .setItems(arrayOf("📖 Read the book", "🔎 Find an airport (index)")) { _, k ->
                            if (k == 0) read(book) else findInSupplement(book, sub)
                        }.show()
                    return@setItems
                }
                sub.text = "Starting…"
                lifecycleScope.launch {
                    val item = withContext(Dispatchers.IO) {
                        ChartSupplementBook.build(this@LibraryActivity, region) { done, all, what ->
                            runOnUiThread { sub.text = if (all > 0) "$what  (${done * 100 / maxOf(all, 1)}%)" else what }
                        }
                    }
                    if (item == null) { sub.text = "Could not build it — check the connection and try again."; return@launch }
                    sub.text = "✓ ${item.name}"
                    read(item)
                }
            }.setNegativeButton(R.string.cancel, null).show()
    }

    private fun open(b: Book, sub: TextView) {
        if (b.page == "cr:") { startActivity(Intent(this, CheckrideActivity::class.java)); return }
        if (b.page == "jepp:") { JeppBookActivity.open(this); return }
        if (b.page == "man:") { ManeuversActivity.open(this); return }
        if (b.page == "syl:") { SyllabusActivity.open(this); return }
        if (b.page == "cs:") { supplementBook(sub); return }
        if (b.page.startsWith("cfr:")) { CfrBrowseActivity.open(this, b.page.removePrefix("cfr:").toInt()); return }
        if (b.page.startsWith("hb:")) { HandbookActivity.open(this, b.title, b.page.removePrefix("hb:")); return }
        if (b.file == null) {
            // The FARs in the app's own reader (the eCFR's official text).
            Regex("title-(\\d+)/part-([0-9A-Za-z]+)").find(b.page)?.let { m -> RegsActivity.open(this, m.groupValues[1].toInt(), m.groupValues[2]); return }
            WebActivity.open(this, b.title, b.page); return
        }
        held(b)?.let { read(it); return }
        // An FAA handbook: its chapters, from the FAA page, read here one by one.
        if (b.page.contains("/handbooks_manuals/aviation/")) { HandbookActivity.open(this, b.title, b.page); return }
        // Shipped with the app: copied into References once, then read like any book.
        b.asset?.let { name ->
            val target = VaultStore.downloadTarget(b.file)
            try { assets.open(name).use { inp -> target.outputStream().use { inp.copyTo(it) } } } catch (e: Exception) { return }
            read(VaultStore.adopt(target, b.file, "application/pdf", refs()))
            return
        }
        sub.text = getString(R.string.lib_finding)
        lifecycleScope.launch {
            val item = withContext(Dispatchers.IO) {
                try {
                    val link = find(b) ?: return@withContext null
                    val target = VaultStore.downloadTarget(b.file)
                    val c = URL(link).openConnection() as HttpURLConnection
                    c.connectTimeout = 20000; c.readTimeout = 120000
                    c.setRequestProperty("User-Agent", UA)
                    try {
                        if (c.responseCode != 200) return@withContext null
                        val total = c.contentLengthLong
                        c.inputStream.use { inp ->
                            target.outputStream().use { out ->
                                val buf = ByteArray(256 * 1024); var done = 0L; var last = -1
                                while (true) {
                                    val n = inp.read(buf); if (n < 0) break
                                    out.write(buf, 0, n); done += n
                                    val pct = if (total > 0) (done * 100 / total).toInt() else (done / (1024 * 1024)).toInt()
                                    if (pct != last) { last = pct; runOnUiThread { sub.text = if (total > 0) "⬇ $pct%" else "⬇ $pct MB" } }
                                }
                            }
                        }
                    } finally { c.disconnect() }
                    if (target.length() < 20000) { target.delete(); null } else VaultStore.adopt(target, b.file, "application/pdf", refs())
                } catch (e: Exception) { null }
            }
            if (item != null) { sub.text = b.sub + "  ·  ✓ " + getString(R.string.lib_saved); read(item) }
            else {
                // The FAA moved it: its page's PDFs, listed and read here in the app.
                sub.text = b.sub
                HandbookActivity.open(this@LibraryActivity, b.title,
                    if (b.page.lowercase().endsWith(".pdf")) b.page.substringBefore("/sites/").let { "$it/training_testing/testing/supplements" } else b.page)
            }
        }
    }

    /** The book's PDF link on its FAA page today. */
    private fun find(b: Book): String? {
        // A direct link to the PDF itself.
        if (b.page.lowercase().endsWith(".pdf")) return b.page
        val c = URL(b.page).openConnection() as HttpURLConnection
        c.connectTimeout = 20000; c.readTimeout = 30000
        c.setRequestProperty("User-Agent", UA)
        val html = try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
        val hrefs = Regex("href=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(html).map { it.groupValues[1] }.toList()
        val re = Regex(b.pattern ?: return null, RegexOption.IGNORE_CASE)
        val hit = hrefs.firstOrNull { re.containsMatchIn(it.substringAfterLast('/')) } ?: hrefs.firstOrNull { re.containsMatchIn(it) } ?: return null
        return URL(URL(b.page), hit).toString()
    }

    companion object {
        private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"
    }
}
