package com.saudi.privatevault

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Random

/**
 * Test prep, a place of its own beside the study book: a full test or practice out of the questions captured, what was
 * missed coming back until it stays, where the weak spots are, finding a question, the maneuvers flown from the chair
 * and graded from the GPS track, the instructor's notes, and how ready every task of the checkride is.
 */
class PrepActivity : BaseActivity() {
    override val quickTools = false
    private lateinit var col: LinearLayout
    private var book: PrepStore.Book? = null
    private val page get() = intent.getStringExtra(EXTRA_PAGE) ?: "hub"
    private fun dp(v: Int) = EfbUi.dp(this, v)
    private var first = true

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        col = EfbUi.screen(this, when (page) { "topics" -> "Practice by subject"; "weak" -> "Weak spots"; "search" -> "Find a question"; "ready" -> "Checkride readiness"
            "notes" -> "Instructor's notes"; "results" -> "My tests"; "result" -> "Result"; "tools" -> "Pens and instruments"; "gaps" -> "What's missing"; else -> "Test prep" })
        col.layoutDirection = View.LAYOUT_DIRECTION_LTR
        val side = if (resources.configuration.screenWidthDp >= 840) dp(32) else dp(14); col.setPadding(side, dp(8), side, dp(40))
    }

    override fun onUnlockedResume() {
        PrepStore.load(this) { bk -> if (!isFinishing && !isDestroyed) { val was = book; book = bk
            // The search keeps what was typed; everything else is drawn afresh.
            if (page == "search" && was != null) return@load
            col.removeAllViews(); draw(bk); if (first) { first = false; EfbUi.stagger(col) } } }
    }

    private fun draw(b: PrepStore.Book) { when (page) {
        "topics" -> topics(b); "weak" -> weak(b); "search" -> search(b); "ready" -> ready(b); "notes" -> notes(); "results" -> results(); "result" -> result(); "tools" -> tools(b); "gaps" -> gaps(b); else -> hub(b) } }

    private fun say(t: String, size: Float = 14f, colour: Int = EfbUi.DIM) = EfbUi.text(this, t, size, colour).apply { setPadding(dp(4), dp(8), dp(4), dp(4)) }
    private fun put(v: View, top: Int = 10) = col.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    private fun head(t: String) = col.addView(EfbUi.text(this, t, 20f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; setPadding(dp(4), dp(28), dp(4), dp(2)) })

    // ---------------------------------------------------------------- the front page

    private fun hub(b: PrepStore.Book) {
        val due = PrepStore.due(this, b); val states = PrepReady.all(this, b); val green = states.count { it.level == PrepReady.GREEN }
        val know = b.qs.count { PrepStore.knows(this, it) }; val last = PrepStore.exams(this).firstOrNull { it.optString("kind") == "real" }
        val hero = PrepUi.rows(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF0B1A33.toInt(), 0xFF153A6B.toInt(), 0xFF1F6FC4.toInt())).apply { cornerRadius = dp(22).toFloat() }
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        val rings = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val size = if (resources.configuration.screenWidthDp >= 600) 118 else 84
        val lastPct = last?.let { PrepBank.percent(it.optInt("right"), it.optInt("total")) }
        for ((pct, big, name) in listOf(
            Triple(PrepBank.percent(know, b.qs.size), "$know", "of ${PrepUi.s(b.qs.size, "question")}\nanswered right"),
            Triple(lastPct ?: 0, lastPct?.toString() ?: "—", if (last == null) "no full test\ntaken yet" else "last full test,\n70 to pass"),
            Triple(PrepBank.percent(green, states.size), "$green", "of ${states.size} checkride\ntasks ready"))) {
            rings.addView(PrepUi.rows(this).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(PrepUi.Ring(this@PrepActivity, pct, big, 0xFF7FD0FF.toInt(), 0xFFFFFFFF.toInt(), 0x33FFFFFF), LinearLayout.LayoutParams(dp(size), dp(size)))
                addView(EfbUi.text(this@PrepActivity, name, 13f, 0xE6FFFFFF.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, dp(9), 0, 0) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        hero.addView(rings)
        PrepStore.running(this)?.let { r ->
            val n = r.optJSONArray("keys")?.length() ?: 0; val left = r.optInt("limit") - r.optInt("used")
            hero.addView(PrepUi.button(this, "Go on: question ${r.optInt("pos") + 1} of $n" + if (r.optString("kind") == "real") "  ·  ${PrepUi.clock(maxOf(0, left))} left" else "", 0xFFFF9F0A.toInt()) { PrepExamActivity.resume(this) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        }
        val full = minOf(PrepBank.REAL_COUNT, b.qs.size)
        hero.addView(PrepUi.button(this, "Take a full test", 0xFF2D8CFF.toInt()) { real(b) }.apply { contentDescription = "Take a full test" }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(if (PrepStore.running(this@PrepActivity) != null) 10 else 20) })
        hero.addView(EfbUi.text(this, (if (full < PrepBank.REAL_COUNT) "$full questions for now, 2 hours, 70 to pass. The FAA's private pilot test has ${PrepBank.REAL_COUNT}." else "$full questions, 2 hours, 70 to pass, as the FAA's private pilot test.") + " The questions are drawn from your study book.", 13f, 0xCCFFFFFF.toInt()).apply { setPadding(dp(2), dp(10), dp(2), 0) })
        put(hero, 6)
        // The other half of the checkride: said aloud.
        val oral = PrepUi.group(this); val well = Oral.good(this, OralBank.ALL)
        oral.addView(PrepUi.row(this, "🎙", 0xFF3B62C9.toInt(), "Oral exam", if (well == 0) "An examiner asks aloud, you answer aloud, and see what you left out" else "$well of ${OralBank.ALL.size} questions answered well") { OralExamActivity.open(this) }.apply { contentDescription = "Oral exam" })
        put(oral, 14)
        if (b.qs.isEmpty()) { put(say("Your study book has no question with a known answer yet. Capture questions in the study book and they appear here by themselves.", 15f, EfbUi.TEXT)) }

        // How much of the bank is in the book.
        if (b.saved.isNotEmpty() || PrepStore.listing(this) != null) {
            val g = PrepStore.gaps(this, b); val box = PrepUi.group(this)
            val left = g.missing.size
            box.addView(PrepUi.row(this, if (g.listed && left == 0) "✓" else "📥", EfbUi.GOOD, if (g.listed) "${g.have} of ${g.of} questions captured" else "${PrepUi.s(b.saved.size, "question")} captured",
                if (!g.listed) "Open the bank once and its total shows here" else if (left == 0) "You have the whole list" else "$left to go. Tap to see which") { open(this, "gaps") }.apply { contentDescription = "What's missing" })
            if (g.listed) box.addView(PrepUi.Strip(this, g.have.toFloat() / g.of, 0f, EfbUi.GOOD), LinearLayout.LayoutParams(-1, dp(8)).apply { setMargins(dp(16), 0, dp(16), dp(16)) })
            put(box, 14)
        }

        // What the instructor said last, before the next lesson.
        val open = PrepStore.notes(this, openOnly = true)
        if (open.isNotEmpty()) {
            head("Before your next lesson")
            val g = PrepUi.group(this)
            for ((i, n) in open.take(4).withIndex()) { if (i > 0) PrepUi.rule(this, g); g.addView(noteRow(n)) }
            if (open.size > 4) { PrepUi.rule(this, g); g.addView(EfbUi.text(this, "All ${open.size} notes", 15f, EfbUi.ACCENT).apply { typeface = EfbUi.MEDIUM; setPadding(dp(16), dp(14), dp(16), dp(14)); setOnClickListener { open(this@PrepActivity, "notes") } }) }
            put(g, 8)
        }

        head("Questions")
        val openQ = PrepStore.open(this, b)
        val worst = PrepStore.marks(this, b) { it.topic }.filter { it.asked >= 3 }.minByOrNull { it.pct }
        PrepUi.tiles(this, col, listOf(
            PrepUi.tile(this, "🔁", 0xFFFF9F0A.toInt(), "Review", if (due.isNotEmpty()) "${PrepUi.s(due.size, "question")} due today" else if (openQ.isNotEmpty()) "Nothing due today, ${openQ.size} to come" else "What you miss comes back here") { review(b, due, openQ) },
            PrepUi.tile(this, "📚", 0xFF2D8CFF.toInt(), "By subject", "Pick subjects, answers told at once") { open(this, "topics") },
            PrepUi.tile(this, "📉", 0xFFFF453A.toInt(), "Weak spots", if (worst == null) "Shows after a few answers" else "${PrepUi.topic(worst.name)}, ${worst.pct}%") { open(this, "weak") },
            PrepUi.tile(this, "🔍", 0xFF34C759.toInt(), "Find a question", "By its number or a word") { open(this, "search") }))
        head("Maneuvers")
        PrepUi.tiles(this, col, listOf(
            PrepUi.tile(this, "🎧", 0xFF5E5CE6.toInt(), "Chair flying", "The steps read aloud while you move") { ChairFlyActivity.open(this) },
            PrepUi.tile(this, "🛩", 0xFF00A6A6.toInt(), "Grade a flight", "Your GPS track against the ACS") { FlightGradeActivity.open(this) },
            PrepUi.tile(this, "✍", 0xFFFFB020.toInt(), "Instructor's notes", if (open.isEmpty()) "Kept with each maneuver" else "${open.size} open") { open(this, "notes") },
            PrepUi.tile(this, "🎓", 0xFF8E5CF7.toInt(), "Checkride readiness", "$green ready, ${states.count { it.level == PrepReady.YELLOW }} close, ${states.count { it.level == PrepReady.RED }} not yet") { open(this, "ready") }))
        head("Tools")
        val g = PrepUi.group(this)
        g.addView(PrepUi.row(this, "📐", 0xFF2D8CFF.toInt(), "Pens and instruments", "Ruler, plotter, protractor, dividers, compass, wind and calculator, on any figure or a blank sheet") { open(this, "tools") })
        PrepUi.rule(this, g, 70)
        g.addView(PrepUi.row(this, "🎬", 0xFFFF375F.toInt(), "Video study notes", "Your videos written down and made into PDF lessons") { NotesActivity.open(this) })
        PrepUi.rule(this, g, 70)
        g.addView(PrepUi.row(this, "📊", 0xFF34C759.toInt(), "My tests", PrepStore.exams(this).size.let { if (it == 0) "None yet" else PrepUi.s(it, "test") + " kept" }) { open(this, "results") })
        if (b.twice > 0) { PrepUi.rule(this, g, 70); g.addView(PrepUi.row(this, "⧉", 0xFFFF9F0A.toInt(), "Saved twice", "${PrepUi.s(b.twice, "older copy", "older copies")} in the study book, to be joined with the newer one") { join() }) }
        put(g)
        if (b.unknown > 0) put(say("${PrepUi.s(b.unknown, "question")} in the study book ${if (b.unknown == 1) "has" else "have"} no known answer, so ${if (b.unknown == 1) "it is" else "they are"} left out. Capture ${if (b.unknown == 1) "it" else "them"} again with the answer showing."))
    }

    private fun fresh(go: () -> Unit) {
        if (PrepStore.running(this) == null) { go(); return }
        MaterialAlertDialogBuilder(this).setTitle("A test is still open").setMessage("Starting another one closes it without a result.")
            .setPositiveButton("Start the new one") { _, _ -> go() }.setNegativeButton("Go on with it") { _, _ -> PrepExamActivity.resume(this) }.setNeutralButton("Cancel", null).show()
    }

    private fun real(b: PrepStore.Book) { if (b.qs.isEmpty()) return
        fresh { PrepExamActivity.start(this, "real", "Full test", PrepBank.draw(b.qs, PrepBank.REAL_COUNT, Random()) { PrepStore.asked(this, it) }, PrepBank.REAL_SECONDS) } }

    private fun review(b: PrepStore.Book, due: List<PrepBank.Q>, open: List<PrepBank.Q>) {
        if (due.isNotEmpty()) { fresh { PrepExamActivity.start(this, "review", "Review", due.take(50)) }; return }
        MaterialAlertDialogBuilder(this).setTitle(if (open.isEmpty()) "Nothing to review" else "Nothing due today")
            .setMessage("A question you miss comes back the next day, then after 3, 7 and 16 days, each time you get it right. Miss it again and it starts over." +
                if (open.isEmpty()) "" else "\n\nWaiting now: ${open.size}. Practicing them early does not move their dates.")
            .setPositiveButton("OK", null).also { if (open.isNotEmpty()) it.setNegativeButton("Practice them now") { _, _ -> fresh { PrepExamActivity.start(this, "review", "Missed questions", open.take(50)) } } }.show()
    }

    /** The older copies of a question put together with its newest capture; asked first, since pages leave the book. */
    private fun join() {
        val prefs = VaultLock.prefs(this); val pages = try { JSONArray(prefs.getString(KEY, "[]")) } catch (e: Exception) { return }
        val sets = PrepBank.copies(pages); if (sets.isEmpty()) return
        val names = sets.take(12).joinToString("\n") { s -> pages.getJSONObject(s[0]).let { p -> (if (p.optString("n").isNotEmpty()) "${p.optString("n")}.  " else "") + InlineArt.plain(p.optString("q"), p.optJSONArray("inl")).replace(Regex("\\s+"), " ").take(60) + "…  (${s.size}×)" } }
        MaterialAlertDialogBuilder(this).setTitle("Join ${PrepUi.s(sets.size, "question")}?")
            .setMessage("Each keeps one page, with the newest capture's words, choices and figures. Notes and drawings from the oldest page stay; a note only on another copy is added to it.\n\n$names" + if (sets.size > 12) "\n…" else "")
            .setPositiveButton("Join") { _, _ ->
                val gone = joinCopies(this, pages, sets)
                android.widget.Toast.makeText(this, "${PrepUi.s(gone, "copy", "copies")} joined", android.widget.Toast.LENGTH_SHORT).show(); onUnlockedResume()
            }.setNegativeButton("Cancel", null).show()
    }

    // ---------------------------------------------------------------- the book against the bank's list

    private fun gaps(b: PrepStore.Book) {
        val l = PrepStore.listing(this); val g = PrepStore.gaps(this, b); val left = g.missing.size
        val top = PrepUi.rows(this).apply { background = EfbUi.cardBg(this@PrepActivity, EfbUi.CARD, 22).apply { setStroke(0, 0) }; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(20), dp(24), dp(20), dp(22)) }
        fun mid(t: String, size: Float, c: Int, bold: Boolean = false) = top.addView(EfbUi.text(this, t, size, c, bold = bold).apply { gravity = Gravity.CENTER; setPadding(0, dp(if (bold) 14 else 4), 0, 0) }, LinearLayout.LayoutParams(-1, -2))
        if (g.listed) {
            top.addView(PrepUi.Ring(this, g.have * 100 / g.of, "${g.have}", EfbUi.GOOD), LinearLayout.LayoutParams(dp(150), dp(150)))
            mid(if (left == 0) "You have all ${g.of}" else "$left to go", 24f, EfbUi.TEXT, true); mid("${g.have} of the ${g.of} questions in the bank's list are in your study book", 15f, EfbUi.DIM)
        } else {
            mid("${PrepUi.s(b.saved.size, "question")} captured", 24f, EfbUi.TEXT, true)
            mid("The total is not known yet. Open the bank in the study book with your session on the screen, and its list is read by itself.", 15f, EfbUi.DIM)
        }
        put(top, 8)
        if (!g.listed) put(PrepUi.button(this, "Open the bank") { startActivity(Intent(this, StudyBookActivity::class.java)) }, 14)
        else if (left > 0) put(PrepUi.button(this, "Capture the next one: ${g.missing[0]}") { StudyBookActivity.goTo(this, g.missing[0], l!!.id(g.missing[0])) }, 14)
        if (g.loose.isNotEmpty()) put(say("${PrepUi.s(g.loose.size, "saved question")} could not be matched to a number in the list" + (if (left > 0) ", so some of the numbers below may already be in your book." else ".") +
            " This happens when questions come from another session, because each session has its own order."))

        if (left > 0) {
            head(if (g.listed) "Not captured yet" else "Skipped so far")
            put(say(if (g.listed) "Tap a number to open the bank at that question." else "Numbers missing below ${g.of}, the highest you have. Tap one to open the bank at it."), 2)
            val coded = l?.coded == true
            fun chips(nums: List<Int>) = PrepUi.Flow(this).apply { for (r in PrepGaps.runs(nums)) addView(PrepUi.chip(this@PrepActivity, if (r.first == r.last) "${r.first}" else "${r.first}–${r.last}", false) { StudyBookActivity.goTo(this@PrepActivity, r.first, l?.id(r.first).orEmpty()) }.apply { contentDescription = "missing ${r.first}" }) }
            // By study unit where the list says which question is of which.
            if (coded) {
                val names = b.saved.mapNotNull { q -> Regex("^Unit (\\d+) · (.+)").find(q.p.optString("unit"))?.let { it.groupValues[1] to it.groupValues[2] } }.toMap()
                val all = l!!.ids.groupingBy { it.substringBefore('.') }.eachCount()
                for ((u, nums) in g.missing.groupBy { l.id(it).substringBefore('.') }.entries.sortedBy { it.key.toIntOrNull() ?: 99 }) {
                    put(EfbUi.text(this, (if (u.isEmpty()) "Other" else "Unit $u" + (names[u]?.let { ": $it" } ?: "")) + "  ·  ${nums.size} of ${all[u] ?: 0}", 15f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; setPadding(dp(4), dp(10), dp(4), 0) }, 8)
                    put(chips(nums), 8)
                }
            } else put(chips(g.missing), 10)
        }

        val dark = b.saved.filter { !it.askable }
        if (dark.isNotEmpty()) {
            head("Saved without an answer")
            put(say("Capture these again to have them in your tests. Tap one to see its page."), 2)
            val box = PrepUi.group(this)
            for ((i, q) in dark.take(40).withIndex()) { if (i > 0) PrepUi.rule(this, box, 70)
                box.addView(PrepUi.row(this, q.n.ifEmpty { "?" }, 0xFFFF9F0A.toInt(), InlineArt.plain(q.text, q.p.optJSONArray("inl")).replace(Regex("\\s+"), " ").trim().take(120), PrepUi.topic(q.topic)) { StudyBookReaderActivity.openPage(this, q.at) }.apply {
                    (getChildAt(0) as TextView).apply { textSize = if (text.length > 2) 13f else 16f; setTextColor(EfbUi.TEXT) } }) }
            put(box, 10); if (dark.size > 40) put(say("The first 40 of ${dark.size}."))
        }
        put(PrepUi.button(this, if (g.listed) "The total is not right" else "I know the total", EfbUi.ACCENT, false) { total(g) }, 26)
    }

    /** The total typed in, for when the site's list could not be read or a different one was. */
    private fun total(g: PrepGaps.Gaps) {
        val f = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "Number of questions"; setTextColor(EfbUi.TEXT); setHintTextColor(EfbUi.DIM); if (g.listed) setText("${g.of}"); contentDescription = "total" }
        val box = PrepUi.rows(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(f) }
        MaterialAlertDialogBuilder(this).setTitle("How many questions?").setMessage("The last number in the list beside the question, on the bank's own page. The next time that list is read, it takes the place of what you type.").setView(box)
            .setPositiveButton("Save") { _, _ -> val n = f.text.toString().toIntOrNull() ?: 0; if (n in 2..9999) { PrepStore.total(this, n); onUnlockedResume() } }
            .setNegativeButton("Cancel", null).also { if (g.listed) it.setNeutralButton("Read it again") { _, _ -> PrepStore.total(this, 0); onUnlockedResume() } }.show()
    }

    // ---------------------------------------------------------------- practice by subject

    private var chosen = LinkedHashSet<String>()
    private var amount = 20

    private fun topics(b: PrepStore.Book) {
        val marks = PrepStore.marks(this, b) { it.topic }.sortedByDescending { it.qs.size }
        put(say("Each answer is told at once, with its reason. Questions you have answered least come first."))
        val flow = PrepUi.Flow(this)
        lateinit var go: TextView
        fun count() = marks.filter { it.name in chosen }.sumOf { it.qs.size }
        fun label() { val n = count(); go.text = if (n == 0) "Pick a subject" else "Start: ${PrepUi.s(minOf(amount, n), "question")}"; go.alpha = if (n == 0) 0.4f else 1f }
        for (m in marks) flow.addView(PrepUi.chip(this, "${PrepUi.topic(m.name)}  ${m.qs.size}", m.name in chosen) {}.apply { setOnClickListener { if (!chosen.remove(m.name)) chosen.add(m.name); PrepUi.lit(this, m.name in chosen); label() } })
        put(flow, 14)
        head("How many")
        val how = PrepUi.Flow(this); val sizes = listOf(10, 20, 40, 9999); val chips = ArrayList<TextView>()
        for (n in sizes) chips.add(PrepUi.chip(this, if (n == 9999) "All" else "$n", n == amount) { amount = n; chips.forEachIndexed { i, c -> PrepUi.lit(c, sizes[i] == n) }; label() }.also { how.addView(it) })
        put(how, 12)
        go = PrepUi.button(this, "") { val pool = marks.filter { it.name in chosen }.flatMap { it.qs }
            if (pool.isNotEmpty()) fresh { PrepExamActivity.start(this, "topic", if (chosen.size == 1) PrepUi.topic(chosen.first()) else "${chosen.size} subjects", PrepBank.draw(pool, amount, Random()) { PrepStore.asked(this, it) }) } }
        put(go, 24); label()
    }

    // ---------------------------------------------------------------- weak spots

    private fun weak(b: PrepStore.Book) {
        val acs = VaultLock.prefs(this).getBoolean("prep_weak_acs", false)
        val names = PrepReady.TASKS.associate { it.acs to it.title }
        val marks = PrepStore.marks(this, b) { if (acs) PrepReady.taskOf(it) else it.topic }.sortedWith(compareBy({ if (it.asked == 0) 1 else 0 }, { it.pct }, { -it.qs.size }))
        put(PrepUi.Flow(this).apply { for ((t, v) in listOf("By subject" to false, "By ACS task" to true)) addView(PrepUi.chip(this@PrepActivity, t, acs == v) { VaultLock.prefs(this@PrepActivity).edit().putBoolean("prep_weak_acs", v).apply(); col.removeAllViews(); weak(b) }) }, 12)
        val low = marks.filter { it.asked >= 3 && it.pct < 80 }.take(3)
        if (low.isNotEmpty()) put(PrepUi.button(this, "Practice the weakest: 20 questions") {
            val pool = low.flatMap { it.qs }.sortedBy { if (PrepStore.asked(this, it) > 0 && !PrepStore.knows(this, it)) 0 else 1 }
            fresh { PrepExamActivity.start(this, "weak", "Weak spots", (pool.filter { PrepStore.asked(this, it) > 0 && !PrepStore.knows(this, it) }.take(12) + PrepBank.draw(pool, 40, Random()) { PrepStore.asked(this, it) }).distinctBy { it.key }.take(20)) }
        }, 14)
        else put(say(if (marks.all { it.asked == 0 }) "Answer a few questions and your weakest subject comes to the top." else "Nothing under 80% among what you have answered."))
        val g = PrepUi.group(this)
        for ((i, m) in marks.withIndex()) {
            if (i > 0) PrepUi.rule(this, g)
            val name = if (acs) (names[m.name]?.let { "$it  (${m.name})" } ?: m.name.ifEmpty { "Other codes" }) else PrepUi.topic(m.name)
            g.addView(PrepUi.bar(this, name, m.right, m.asked, m.qs.size) { fresh { PrepExamActivity.start(this, "topic", name, PrepBank.draw(m.qs, 20, Random()) { q -> PrepStore.asked(this, q) }) } })
        }
        put(g, 14); put(say("A subject's score is how many of its questions you got right the last time each was asked. Tap one to practice it."))
    }

    // ---------------------------------------------------------------- find

    private fun search(b: PrepStore.Book) {
        val list = PrepUi.rows(this); val count = say("")
        val field = EditText(this).apply {
            hint = "Question number, or words"; textSize = 18f; setSingleLine(); setTextColor(EfbUi.TEXT); setHintTextColor(EfbUi.DIM); contentDescription = "search"
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(EfbUi.CARD) }; setPadding(dp(18), dp(15), dp(18), dp(15))
            inputType = InputType.TYPE_CLASS_TEXT; imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        fun show(t: String) {
            list.removeAllViews()
            val hits = PrepBank.search((book ?: b).pages, t)
            count.text = if (t.isBlank()) "Searches the questions, choices, reasons, your notes and the lessons." else if (hits.isEmpty()) "Nothing in the book has that." else if (hits.size >= 80) "The first 80" else "${hits.size} found"
            if (hits.isEmpty()) return
            val g = PrepUi.group(this)
            for ((i, h) in hits.withIndex()) { if (i > 0) PrepUi.rule(this, g, 70)
                val p = h.p; val q = p.optString("kind") == "qa"
                g.addView(PrepUi.row(this, p.optString("n").ifEmpty { if (q) "?" else "📘" }, if (q) EfbUi.ACCENT else 0xFFFFD60A.toInt(),
                    InlineArt.plain(p.optString("q").ifEmpty { p.optString("head") }, p.optJSONArray("inl")).replace(Regex("\\s+"), " ").trim().take(140),
                    listOf(PrepUi.topic(p.optString("t")), p.optString("sub")).filter { it.isNotEmpty() }.joinToString(" · ")) { StudyBookReaderActivity.openPage(this, p.optLong("at")) }.apply {
                    ((getChildAt(0) as TextView)).apply { textSize = if (text.length > 2) 13f else 16f; setTextColor(EfbUi.TEXT) }; ((getChildAt(1) as LinearLayout).getChildAt(0) as TextView).maxLines = 3 }) }
            list.addView(g)
        }
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        field.addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { h.removeCallbacksAndMessages(null); h.postDelayed({ show(s.toString()) }, 160) } })
        put(field, 12); put(count, 2); put(list, 6); show("")
        field.requestFocus(); window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    // ---------------------------------------------------------------- results

    private fun kindName(e: JSONObject) = when (e.optString("kind")) { "real" -> "Full test"; else -> e.optString("title") }

    private fun results() {
        val l = PrepStore.exams(this)
        if (l.isEmpty()) { put(say("Your tests are kept here once you finish one.", 15f)); return }
        val full = l.filter { it.optString("kind") == "real" }.take(12).reversed()
        if (full.size > 1) { head("Full tests"); put(Trend(this, full.map { PrepBank.percent(it.optInt("right"), it.optInt("total")) }).apply { background = EfbUi.cardBg(this@PrepActivity, EfbUi.CARD, 16).apply { setStroke(0, 0) } }, 8); col.getChildAt(col.childCount - 1).layoutParams.height = dp(170) }
        val g = PrepUi.group(this)
        for ((i, e) in l.withIndex()) { if (i > 0) PrepUi.rule(this, g, 70)
            val pct = PrepBank.percent(e.optInt("right"), e.optInt("total"))
            g.addView(PrepUi.row(this, if (e.optString("kind") == "real") "🎯" else "✎", PrepUi.score(pct), kindName(e), "${PrepUi.date(e.optLong("at"))} · ${e.optInt("right")} of ${e.optInt("total")} · ${PrepUi.clock(e.optInt("secs"))}", "$pct", PrepUi.score(pct)) { open(this, "result", e.optLong("at")) }) }
        put(g, 14)
    }

    /** The full tests one after another, with the line of 70. */
    private class Trend(ctx: Context, private val v: List<Int>) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val d = resources.displayMetrics.density
        override fun onDraw(c: Canvas) {
            val l = 40 * d; val r = width - 24 * d; val t = 24 * d; val b = height - 24 * d
            fun y(s: Int) = b - (b - t) * s / 100f
            p.textSize = 12 * d; p.strokeWidth = 1.5f * d
            p.color = EfbUi.GOOD; p.pathEffect = android.graphics.DashPathEffect(floatArrayOf(6 * d, 5 * d), 0f); c.drawLine(l, y(PrepBank.PASS), r, y(PrepBank.PASS), p); p.pathEffect = null
            c.drawText("70", 14 * d, y(PrepBank.PASS) + 4 * d, p)
            fun x(i: Int) = if (v.size == 1) (l + r) / 2 else l + 14 * d + (r - l - 28 * d) * i / (v.size - 1)
            p.color = EfbUi.ACCENT; p.strokeWidth = 3 * d; p.strokeCap = Paint.Cap.ROUND
            for (i in 1 until v.size) c.drawLine(x(i - 1), y(v[i - 1]), x(i), y(v[i]), p)
            p.textAlign = Paint.Align.CENTER
            for (i in v.indices) { p.color = PrepUi.score(v[i]); c.drawCircle(x(i), y(v[i]), 5 * d, p); p.color = EfbUi.TEXT; c.drawText("${v[i]}", x(i), y(v[i]) - 11 * d, p) }
            p.textAlign = Paint.Align.LEFT
        }
    }

    private fun result() {
        val e = PrepStore.exams(this).firstOrNull { it.optLong("at") == intent.getLongExtra(EXTRA_EXAM, 0) } ?: run { finish(); return }
        val right = e.optInt("right"); val total = e.optInt("total"); val pct = PrepBank.percent(right, total); val real = e.optString("kind") == "real"
        val qs = e.optJSONArray("qs")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList(); val missed = qs.filter { !it.optBoolean("ok") }
        val top = PrepUi.rows(this).apply { background = EfbUi.cardBg(this@PrepActivity, EfbUi.CARD, 22).apply { setStroke(0, 0) }; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(20), dp(26), dp(20), dp(24)) }
        val c = if (real) (if (pct >= PrepBank.PASS) EfbUi.GOOD else EfbUi.BAD) else PrepUi.score(pct)
        top.addView(PrepUi.Ring(this, pct, "$pct", c), LinearLayout.LayoutParams(dp(176), dp(176)))
        top.addView(EfbUi.text(this, if (!real) "$right of $total right" else if (pct >= PrepBank.PASS) "Passed" else "Not yet: 70 to pass", 24f, EfbUi.TEXT, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(2)) }, LinearLayout.LayoutParams(-1, -2))
        top.addView(EfbUi.text(this, (if (real) "$right of $total right, in " else "${kindName(e)}, ") + PrepUi.clock(e.optInt("secs")), 15f, EfbUi.DIM).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
        put(top, 8)
        val acts = PrepUi.rows(this)
        if (missed.isNotEmpty()) acts.addView(PrepUi.button(this, "See the ${missed.size} missed, with the reasons") { PrepExamActivity.look(this, e.optLong("at"), true) }, LinearLayout.LayoutParams(-1, -2))
        acts.addView(PrepUi.button(this, "Look through all $total", EfbUi.ACCENT, false) { PrepExamActivity.look(this, e.optLong("at"), false) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        put(acts, 14)
        if (missed.any { it.optString("a").isNotEmpty() }) put(say("The ones you got wrong come back in Review tomorrow."))
        head("By subject")
        val g = PrepUi.group(this)
        for ((i, x) in qs.groupBy { it.optString("t") }.entries.sortedBy { (_, l) -> l.count { it.optBoolean("ok") } * 100 / l.size }.withIndex()) { if (i > 0) PrepUi.rule(this, g)
            val l = x.value; g.addView(PrepUi.bar(this, PrepUi.topic(x.key), l.count { it.optBoolean("ok") }, l.size, l.size) {}.apply { isClickable = false; (getChildAt(2) as TextView).text = "${l.count { it.optBoolean("ok") }} of ${l.size}" }) }
        put(g, 8)
        val codes = missed.map { it.optString("c") }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount()
        if (codes.isNotEmpty()) {
            head("ACS codes to study")
            put(say("The real test report lists the codes you missed in the same way, and the examiner asks about them."))
            put(PrepUi.Flow(this).apply { for ((k, n) in codes) addView(EfbUi.text(this@PrepActivity, k + if (n > 1) "  ×$n" else "", 13.5f, EfbUi.TEXT, bold = true).apply { setPadding(dp(12), dp(7), dp(12), dp(7)); background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(EfbUi.BAND) } }) }, 8)
        }
    }

    // ---------------------------------------------------------------- the checkride, task by task

    private fun ready(b: PrepStore.Book) {
        val all = PrepReady.all(this, b).associateBy { it.task.acs }
        val n = IntArray(3); all.values.forEach { n[it.level]++ }
        put(LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL
            for ((i, l) in listOf(2 to "Ready", 1 to "Close", 0 to "Not yet").withIndex()) addView(PrepUi.rows(this@PrepActivity).apply {
                gravity = Gravity.CENTER; background = EfbUi.cardBg(this@PrepActivity, EfbUi.CARD, 16).apply { setStroke(0, 0) }; setPadding(dp(8), dp(14), dp(8), dp(14))
                addView(EfbUi.text(this@PrepActivity, "${n[l.first]}", 30f, PrepUi.LEVEL[l.first], bold = true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2)); addView(EfbUi.text(this@PrepActivity, l.second, 13.5f, EfbUi.DIM).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(10) }) }, 8)
        put(say("From your answers, your practice and your instructor's notes. A maneuver turns green only when you mark it as flown to the standard with your instructor. This is a study aid: your instructor decides when you are ready."))
        for ((area, tasks) in PrepReady.AREAS) {
            head(area)
            val g = PrepUi.group(this)
            for ((i, t) in tasks.withIndex()) { val s = all[t.acs] ?: continue; if (i > 0) PrepUi.rule(this, g, 44)
                g.addView(PrepUi.line(this).apply { setPadding(dp(16), dp(13), dp(14), dp(13)); setBackgroundResource(R.drawable.item_focus_bg); contentDescription = t.acs
                    addView(PrepUi.dot(this@PrepActivity, s.level))
                    addView(PrepUi.rows(this@PrepActivity).apply { addView(EfbUi.text(this@PrepActivity, t.title, 15.5f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM }); addView(EfbUi.text(this@PrepActivity, s.why.firstOrNull() ?: "", 13f, EfbUi.DIM)) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14); marginEnd = dp(8) })
                    addView(EfbUi.text(this@PrepActivity, t.acs, 12f, EfbUi.DIM)); setOnClickListener { task(s) } }) }
            put(g, 8)
        }
    }

    private fun task(s: PrepReady.State) {
        val t = s.task; val on = PrepReady.signed(this, t) > 0
        val box = PrepUi.rows(this).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR; setPadding(dp(22), dp(6), dp(22), dp(4)) }
        lateinit var dlg: androidx.appcompat.app.AlertDialog
        for (w in s.why) box.addView(PrepUi.line(this).apply { gravity = Gravity.TOP; setPadding(0, dp(5), 0, dp(5)); addView(EfbUi.text(this@PrepActivity, "•", 15f, EfbUi.DIM), LinearLayout.LayoutParams(dp(16), -2)); addView(EfbUi.text(this@PrepActivity, w, 15f, EfbUi.TEXT), LinearLayout.LayoutParams(0, -2, 1f)) })
        fun act(l: String, filled: Boolean = false, go: () -> Unit) = box.addView(PrepUi.button(this, l, EfbUi.ACCENT, filled) { dlg.dismiss(); go() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        if (s.qs.isNotEmpty()) act("Practice its questions (${minOf(20, s.qs.size)})", true) { fresh { PrepExamActivity.start(this, "topic", t.title, PrepBank.draw(s.qs, 20, Random()) { PrepStore.asked(this, it) }) } }
        if (OralBank.ALL.any { it.acs == t.acs }) act("🎙  Ask me about it, as the examiner would") { OralExamActivity.open(this, t.acs) }
        for (m in t.man) act("🎧  Chair fly: ${Maneuvers.byId(m)?.title}") { ChairFlyActivity.open(this, m) }
        for (n in t.book) act("📖  ${PrepStore.title(n)}") { JeppBookActivity.open(this, n) }
        if (!t.flown || t.acs.startsWith("PA.I.")) act("🎓  Checkride notes") { startActivity(Intent(this, CheckrideActivity::class.java)) }
        if (t.flown || s.qs.isEmpty()) act(if (on) "Take the mark back" else if (t.flown) "✓  Flown to the ACS standard with my instructor" else "✓  I explained it without notes") { PrepReady.sign(this, t, !on); onUnlockedResume() }
        dlg = MaterialAlertDialogBuilder(this).setTitle(t.title).setView(android.widget.ScrollView(this).apply { addView(box) }).setPositiveButton("Close", null).show()
    }

    // ---------------------------------------------------------------- the instructor's notes

    private fun noteRow(n: JSONObject, where: Boolean = true) = PrepUi.line(this).apply {
        val done = n.optBoolean("done"); setPadding(dp(14), dp(12), dp(14), dp(12))
        addView(EfbUi.text(this@PrepActivity, if (done) "✓" else "", 15f, 0xFFFFFFFF.toInt(), bold = true).apply { gravity = Gravity.CENTER; contentDescription = if (done) "Open again" else "Fixed"
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (done) EfbUi.GOOD else 0); setStroke(dp(2), if (done) EfbUi.GOOD else EfbUi.DIM) }
            setOnClickListener { n.put("done", !done); PrepStore.save(this@PrepActivity); onUnlockedResume() } }, LinearLayout.LayoutParams(dp(30), dp(30)))
        addView(PrepUi.rows(this@PrepActivity).apply {
            addView(EfbUi.text(this@PrepActivity, n.optString("t"), 15.5f, if (done) EfbUi.DIM else EfbUi.TEXT).apply { textDirection = View.TEXT_DIRECTION_FIRST_STRONG })
            addView(EfbUi.text(this@PrepActivity, (if (where) PrepStore.title(n.optInt("m")) + " · " else "") + PrepUi.date(n.optLong("at")), 13f, EfbUi.DIM))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        setOnLongClickListener { MaterialAlertDialogBuilder(this@PrepActivity).setMessage("Delete this note?").setPositiveButton("Delete") { _, _ -> PrepStore.dropNote(this@PrepActivity, n.optLong("id")); onUnlockedResume() }.setNegativeButton("Cancel", null).show(); true }
    }

    private fun notes() {
        put(say("Write what your instructor told you after each lesson. The open ones show before the next lesson and on the maneuver's own page. Tap the circle when one is fixed."))
        put(PrepUi.button(this, "Add a note") { pickManeuver(this) { m -> writeNote(this, m) { onUnlockedResume() } } }, 12)
        val all = PrepStore.notes(this)
        for ((name, l) in listOf("Open" to all.filter { !it.optBoolean("done") }, "Fixed" to all.filter { it.optBoolean("done") })) {
            if (l.isEmpty()) continue
            head("$name (${l.size})")
            val g = PrepUi.group(this); for ((i, n) in l.withIndex()) { if (i > 0) PrepUi.rule(this, g, 58); g.addView(noteRow(n)) }; put(g, 8)
        }
    }

    // ---------------------------------------------------------------- pens and instruments

    private fun tools(b: PrepStore.Book) {
        put(say("Everything the figure kit has, away from a test: pens, ruler, plotter, protractor, dividers, compass, wind triangle, E6B and calculator. What you draw here is kept here and does not touch the study book."))
        put(PrepUi.button(this, "Open a blank sheet") { work(blank()) }, 12)
        val figs = b.pages.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.flatMap { PrepBank.figuresOf(it) }.distinct().map { File(File(filesDir, "studybook"), it) }.filter { it.exists() }
        if (figs.isEmpty()) { put(say("Figures you capture in the study book appear here.")); return }
        head("Figures from your study book (${figs.size})")
        val cells = figs.take(60).map { f -> PrepUi.rows(this).apply { background = EfbUi.cardBg(this@PrepActivity, 0xFFFFFFFF.toInt(), 14); clipToOutline = true; contentDescription = "figure"
            val v = ImageView(this@PrepActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }; addView(v, LinearLayout.LayoutParams(-1, dp(150)))
            Thread { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); o.inSampleSize = maxOf(1, maxOf(o.outWidth, o.outHeight) / 700); o.inJustDecodeBounds = false
                val bmp = BitmapFactory.decodeFile(f.path, o); runOnUiThread { v.setImageBitmap(bmp) } }.start()
            EfbUi.pressable(this) { work(f) } } }
        PrepUi.tiles(this, col, cells)
        if (figs.size > 60) put(say("The first 60 of ${figs.size}."))
    }

    private var keepWork: (() -> Unit)? = null
    private fun work(f: File) {
        val all = PrepStore.obj(this, "sheets")
        keepWork = FigureKit.open(this, f, all.optJSONObject(f.name), { keepWork = null }) { o -> if (FigureKit.written(o)) all.put(f.name, o) else all.remove(f.name); PrepStore.save(this) }
    }
    override fun onPause() { super.onPause(); keepWork?.invoke() }

    /** Squared paper to work on. */
    private fun blank(): File {
        val f = File(File(filesDir, "prep").apply { mkdirs() }, "sheet.png"); if (f.exists() && f.length() > 0) return f
        val bmp = Bitmap.createBitmap(1560, 1980, Bitmap.Config.ARGB_8888); val c = Canvas(bmp); c.drawColor(0xFFFFFFFF.toInt()); val p = Paint()
        for (i in 0..1980 step 30) { p.color = if (i % 150 == 0) 0xFFB9CBE0.toInt() else 0xFFE3EBF4.toInt(); p.strokeWidth = if (i % 150 == 0) 2f else 1f
            c.drawLine(0f, i.toFloat(), 1560f, i.toFloat(), p); if (i <= 1560) c.drawLine(i.toFloat(), 0f, i.toFloat(), 1980f, p) }
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }; bmp.recycle(); return f
    }

    companion object {
        private const val KEY = "study_book_pages"
        const val EXTRA_PAGE = "page"; const val EXTRA_EXAM = "exam"
        fun open(ctx: Context, page: String = "hub", exam: Long = 0) = ctx.startActivity(Intent(ctx, PrepActivity::class.java).putExtra(EXTRA_PAGE, page).putExtra(EXTRA_EXAM, exam))

        /** How tall a figure of the book is for its width, to know the same picture captured again. */
        fun shape(ctx: Context, name: String): Double { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(File(File(ctx.filesDir, "studybook"), name).path, o); return if (o.outWidth > 0) o.outHeight.toDouble() / o.outWidth else 0.0 }

        /** The copies in [sets] joined, each into its oldest page; how many pages left the book. */
        fun joinCopies(ctx: Context, pages: JSONArray, sets: List<List<Int>>): Int {
            val gone = HashSet<Int>(); val ids = HashSet<String>()
            for (s in sets) {
                var p = pages.getJSONObject(s[0]); val was = PrepBank.keyOf(p)
                for (i in s.drop(1)) { val o = pages.getJSONObject(i); val k = PrepBank.keyOf(o); p = PrepBank.merge(p, o) { shape(ctx, it) }
                    // A drawing made only on the later copy goes on with the question.
                    for (d in listOf("ink", "pen", "kink", "fink")) if (!p.has(d) && o.has(d)) p.put(d, o.get(d))
                    PrepStore.rename(ctx, k, PrepBank.keyOf(p)); gone.add(i); ids.add(StudyBookSync.idOf(o)) }
                PrepStore.rename(ctx, was, PrepBank.keyOf(p)); pages.put(s[0], p)
            }
            val out = JSONArray(); for (i in 0 until pages.length()) if (i !in gone) out.put(pages.get(i))
            val prefs = VaultLock.prefs(ctx)
            prefs.edit().putString(KEY, out.toString()).putStringSet("sb_deleted", prefs.getStringSet("sb_deleted", emptySet())!! + ids).apply()
            StudyBookSync.soon(ctx); return gone.size
        }

        fun pickManeuver(ctx: Context, done: (Int) -> Unit) {
            val l = listOf(0) + ManeuverBook.ENTRIES.map { it.no }
            MaterialAlertDialogBuilder(ctx).setTitle("About which maneuver?").setItems(l.map { PrepStore.title(it) }.toTypedArray()) { _, i -> done(l[i]) }.setNegativeButton("Cancel", null).show()
        }
        fun writeNote(ctx: Context, m: Int, done: () -> Unit = {}) {
            fun dp(v: Int) = EfbUi.dp(ctx, v)
            val f = EditText(ctx).apply { hint = "What did your instructor say?"; minLines = 3; maxLines = 8; textSize = 17f; gravity = Gravity.TOP or Gravity.START; textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
            val d = MaterialAlertDialogBuilder(ctx).setTitle(PrepStore.title(m)).setView(android.widget.FrameLayout(ctx).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(f) })
                .setPositiveButton("Keep") { _, _ -> if (f.text.isNotBlank()) { PrepStore.addNote(ctx, m, f.text.toString()); done() } }.setNegativeButton("Cancel", null).create()
            d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE); d.show(); f.requestFocus()
        }

        /** The open notes of a maneuver for its own page, and the ways from there; null when it has none and [always] is false. */
        fun maneuverCard(ctx: Context, m: Int, chair: String?, redraw: () -> Unit): View {
            fun dp(v: Int) = EfbUi.dp(ctx, v)
            val c = EfbUi.card(ctx); val l = PrepStore.notes(ctx, m, true)
            c.addView(EfbUi.text(ctx, "Instructor's notes", 15f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM })
            if (l.isEmpty()) c.addView(EfbUi.text(ctx, "None open", 13.5f, EfbUi.DIM))
            for (n in l) c.addView(EfbUi.text(ctx, "•  " + n.optString("t"), 15f, EfbUi.TEXT).apply { textDirection = View.TEXT_DIRECTION_FIRST_STRONG; setPadding(0, dp(7), 0, 0) })
            c.addView(PrepUi.Flow(ctx).apply {
                addView(PrepUi.chip(ctx, "✍  Add a note", false) { writeNote(ctx, m, redraw) })
                if (l.isNotEmpty()) addView(PrepUi.chip(ctx, "All notes", false) { open(ctx, "notes") })
                if (chair != null) addView(PrepUi.chip(ctx, "🎧  Chair fly it", false) { ChairFlyActivity.open(ctx, chair) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            return c
        }
    }
}
