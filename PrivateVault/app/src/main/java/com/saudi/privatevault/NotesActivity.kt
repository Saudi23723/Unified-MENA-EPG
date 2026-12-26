package com.saudi.privatevault

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** The study notes being made of the videos, and those made: how far each one is, what stopped it, and its PDF. */
class NotesActivity : BaseActivity() {
    override val quickTools = false
    private lateinit var col: LinearLayout
    private var drawn = ""
    private fun dp(v: Int) = EfbUi.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        col = EfbUi.screen(this, "Video study notes"); col.layoutDirection = View.LAYOUT_DIRECTION_LTR
        val side = if (resources.configuration.screenWidthDp >= 840) dp(32) else dp(14); col.setPadding(side, dp(8), side, dp(40))
        if (b == null) { NoteShelf.tidy(this) { }; VideoNotes.renew(this) }
        if (Build.VERSION.SDK_INT >= 33 && VideoNotes.running && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 78)
    }
    override fun onUnlockedResume() { drawn = ""; col.removeCallbacks(tick); tick.run() }
    override fun onPause() { col.removeCallbacks(tick); super.onPause() }

    private val tick: Runnable = object : Runnable { override fun run() {
        VideoNotes.load(this@NotesActivity)
        val now = VideoNotes.running.toString() + VideoNotes.jobs.joinToString { "${it.id}${it.set}${it.state}${it.step}${it.pct}${it.pdf}" }
        if (now != drawn) { drawn = now; draw() }
        col.postDelayed(this, 700)
    } }

    private fun put(v: View, top: Int = 10) = col.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    private fun say(t: String) = EfbUi.text(this, t, 14f, EfbUi.DIM).apply { setPadding(dp(4), dp(8), dp(4), dp(4)) }
    private fun head(t: String) = col.addView(EfbUi.text(this, t, 20f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; setPadding(dp(4), dp(24), dp(4), dp(2)) })

    private fun draw() {
        col.removeAllViews()
        val all = VideoNotes.jobs.toList()
        if (all.isEmpty()) { put(say("Nothing here yet. In your files, open the ⋮ menu of a video or of a folder and choose “${getString(R.string.notes_pdf)}”.\n\nThe app writes down everything that is said, listens a second time to check it, and makes a PDF of the lesson: explained in English and Arabic, with FAA and Jeppesen figures, worked problems, terms and the airplanes in it.")); return }
        val run = all.firstOrNull { it.state == VideoNotes.State.RUN }; val wait = all.filter { it.state == VideoNotes.State.WAIT }; val bad = all.filter { it.state == VideoNotes.State.FAIL }; val done = all.filter { it.state == VideoNotes.State.DONE }.reversed()
        run?.let { j ->
            put(PrepUi.group(this).apply { setPadding(dp(18), dp(18), dp(18), dp(16))
                addView(PrepUi.line(this@NotesActivity).apply {
                    addView(PrepUi.Ring(this@NotesActivity, j.pct, "${j.pct}%", EfbUi.ACCENT), LinearLayout.LayoutParams(dp(84), dp(84)))
                    addView(PrepUi.rows(this@NotesActivity).apply {
                        addView(EfbUi.text(this@NotesActivity, VideoNotes.title(j.name), 17f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; maxLines = 2 })
                        addView(EfbUi.text(this@NotesActivity, j.step, 14f, EfbUi.DIM).apply { setPadding(0, dp(4), 0, 0) })
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(18) })
                })
                addView(EfbUi.text(this@NotesActivity, "You can leave this page or turn the screen off. It goes on by itself.", 13f, EfbUi.DIM).apply { setPadding(0, dp(12), 0, dp(10)) })
                addView(PrepUi.button(this@NotesActivity, "Stop, and keep what is done", EfbUi.TEXT, false) { VideoNotes.stop = true; toast("Stopping") })
            })
        }
        if (run == null && (wait.isNotEmpty() || bad.isNotEmpty())) {
            bad.firstOrNull()?.let { put(say(it.step)) }
            put(PrepUi.button(this, if (Gemini.hasKey(this)) "Go on" else "Add the Gemini key") {
                if (!Gemini.hasKey(this)) AiKey.ask(this) else VideoNotes.start(this, bad.map { VideoNotes.Job(it.id, it.name, it.uri, it.folder, it.set) }) })
        }
        fun list(t: String, l: List<VideoNotes.Job>, icon: String, colour: Int, sub: (VideoNotes.Job) -> String, go: (VideoNotes.Job) -> Unit) {
            if (l.isEmpty()) return; head(t); val g = PrepUi.group(this)
            l.forEachIndexed { i, j -> if (i > 0) PrepUi.rule(this, g, 70); g.addView(PrepUi.row(this, icon, colour, VideoNotes.title(j.name), sub(j)) { go(j) }) }
            put(g)
        }
        list("Stopped", bad, "!", EfbUi.BAD, { it.step }) { j -> choose(j, "Try again") { VideoNotes.start(this, listOf(VideoNotes.Job(j.id, j.name, j.uri, j.folder, j.set))) } }
        list("In line", wait, "⏳", EfbUi.WARN, { "Waiting its turn" }) { j -> choose(j, null) { } }
        val sets = done.map { it.set }.filter { it.isNotEmpty() }.distinct().mapNotNull { s -> VaultStore.items.firstOrNull { it.id == VideoNotes.whole(this, s) }?.let { s to it } }
        if (sets.isNotEmpty()) { head("Whole folders"); val g = PrepUi.group(this)
            sets.forEachIndexed { i, (s, f) -> if (i > 0) PrepUi.rule(this, g, 70); g.addView(PrepUi.row(this, "📚", 0xFF8E5CF7.toInt(), s.substringAfter('|'), PrepUi.s(all.count { it.set == s }, "video") + " in one PDF") { read(this, f.id) }) }
            put(g) }
        list("Ready", done, "📄", EfbUi.GOOD, { j -> if (VaultStore.items.any { it.id == j.pdf }) "Tap to open the PDF" else "The PDF was deleted: tap to print it again" }) { j ->
            if (VaultStore.items.any { it.id == j.pdf }) read(this, j.pdf) else VideoNotes.start(this, listOf(VideoNotes.Job(j.id, j.name, j.uri, j.folder, j.set))) }
        put(say("The writing is done by Google's Gemini with your key, and the app checks its sums and names. It is very good, but no computer hears everything right: words that were not clear are underlined in the PDF with their time in the video."), 18)
    }

    private fun toast(t: String) = android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()
    private fun choose(j: VideoNotes.Job, yes: String?, go: () -> Unit) = MaterialAlertDialogBuilder(this).setTitle(VideoNotes.title(j.name)).setMessage(j.step.ifEmpty { null })
        .apply { if (yes != null) setPositiveButton(yes) { _, _ -> go() } }.setNeutralButton("Remove from the list") { _, _ -> VideoNotes.remove(this, j); drawn = "" }.setNegativeButton("Close", null).show()

    companion object {
        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, NotesActivity::class.java))
        fun read(ctx: Context, pdf: String) = ctx.startActivity(Intent(ctx, PdfViewerActivity::class.java).putExtra(Viewers.EXTRA_ID, pdf))
        fun localJob(i: VaultItem, set: String = "") = VideoNotes.Job(i.id, i.name, Uri.fromFile(VaultStore.fileOf(i)).toString(), i.folderId, set)
        /** A video of the cloud vault: its address is made afresh each time, and its PDF goes in the device's own files. */
        fun cloudJob(i: VaultItem, set: String = "") = VideoNotes.Job("laptop:" + i.id, i.name, "", null, set)

        /** Notes of one video: opened when they are made already, else asked for and started. */
        fun one(a: Activity, j: VideoNotes.Job) {
            val was = VideoNotes.of(a, j.id)
            if (was != null && was.state in setOf(VideoNotes.State.RUN, VideoNotes.State.WAIT) && VideoNotes.running) { open(a); return }
            if (was != null && was.state == VideoNotes.State.DONE && VaultStore.items.any { it.id == was.pdf }) {
                MaterialAlertDialogBuilder(a).setTitle(VideoNotes.title(j.name)).setMessage("The study notes of this video are ready.")
                    .setPositiveButton("Open the PDF") { _, _ -> read(a, was.pdf) }.setNeutralButton("Make them again") { _, _ -> VideoNotes.forget(a, j.id); go(a, listOf(j)) }.setNegativeButton("Cancel", null).show(); return }
            sure(a, VideoNotes.title(j.name), listOf(j))
        }

        fun folder(a: Activity, name: String, id: String, list: List<VaultItem>) = many(a, name, list.filter { it.kind == Kind.VIDEO && !it.isLink }) { i, one -> localJob(i, if (one) "$id|$name" else "") }
        fun cloud(a: Activity, name: String, id: String, list: List<VaultItem>) = many(a, name, list) { i, one -> cloudJob(i, if (one) "$id|$name" else "") }

        private fun many(a: Activity, name: String, list: List<VaultItem>, job: (VaultItem, Boolean) -> VideoNotes.Job) {
            val l = list.sortedWith(compareBy(NaturalOrder) { it.name }); if (l.isEmpty()) return
            if (l.size == 1) { one(a, job(l[0], false)); return }
            MaterialAlertDialogBuilder(a).setTitle("$name · ${PrepUi.s(l.size, "video")}").setItems(arrayOf("A PDF for each video", "A PDF for each, and one PDF of them all")) { _, w -> sure(a, name, l.map { job(it, w == 1) }) }.setNegativeButton("Cancel", null).show()
        }

        private fun sure(a: Activity, title: String, l: List<VideoNotes.Job>) = MaterialAlertDialogBuilder(a).setTitle(title)
            .setMessage("The sound of ${if (l.size == 1) "this video" else "these ${l.size} videos"} and a few pictures from ${if (l.size == 1) "it" else "them"} are sent to Google's Gemini with your key, which writes the notes. A long video takes several minutes, and the free key has a daily limit: if it runs out, the work goes on from the same place later.")
            .setPositiveButton("Make the notes") { _, _ -> go(a, l) }.setNegativeButton("Cancel", null).show()

        private fun go(a: Activity, l: List<VideoNotes.Job>) {
            if (!Gemini.hasKey(a) && a is androidx.appcompat.app.AppCompatActivity) { AiKey.ask(a); return }
            VideoNotes.running = true; VideoNotes.start(a, l); open(a)
        }
    }
}
