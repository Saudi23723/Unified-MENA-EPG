package com.saudi.privatevault

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Study notes out of a video: its sound is written down piece by piece and listened to a second time, the lesson is
 * made of that with the app's own figures, terms and airplane list, checked again, every sum worked out by the app,
 * and printed as a PDF beside the video. The same words become the video's captions. Every step is kept as it is
 * done, so notes that were stopped go on from where they were.
 */
object VideoNotes {
    enum class State { WAIT, RUN, DONE, FAIL }
    /** [uri]: where the video plays from. [folder]: the folder it is in. [set]: the name of the one PDF it belongs to, or "". */
    class Job(val id: String, val name: String, val uri: String, val folder: String?, @Volatile var set: String = "") {
        @Volatile var state = State.WAIT; @Volatile var step = ""; @Volatile var pct = 0
        /** The PDF, as an item of the vault. */
        @Volatile var pdf = ""
        fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("uri", uri).put("folder", folder ?: "").put("set", set).put("state", state.name).put("step", step).put("pdf", pdf)
    }
    /** What stopped the work, in words for the pilot. [all]: the next video would stop on it too. */
    class Stop(m: String, val all: Boolean = false) : Exception(m)

    val jobs = CopyOnWriteArrayList<Job>()
    private var loaded = false
    @Volatile var stop = false
    @Volatile var running = false
    /** Where the questions go; the device test puts its own here. */
    @Volatile var host = "https://generativelanguage.googleapis.com"
    private const val PIECE = 480.0

    fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")
    private fun home(ctx: Context) = File(ctx.filesDir, "notes").apply { mkdirs() }
    private fun dir(ctx: Context, id: String) = File(home(ctx), safe(id)).apply { mkdirs() }

    @Synchronized fun load(ctx: Context) {
        if (loaded) return; loaded = true
        try { val a = JSONArray(File(home(ctx), "jobs.json").readText())
            for (i in 0 until a.length()) a.getJSONObject(i).let { o -> jobs += Job(o.getString("id"), o.getString("name"), o.getString("uri"), o.optString("folder").ifEmpty { null }, o.optString("set")).apply {
                state = State.valueOf(o.getString("state")).let { if (it == State.RUN) State.WAIT else it }; step = if (state == State.WAIT) "" else o.optString("step"); pdf = o.optString("pdf") } }
        } catch (e: Exception) { }
    }
    @Synchronized fun save(ctx: Context) { try { val f = File(home(ctx), "jobs.json"); val t = File(f.path + ".new"); t.writeText(JSONArray().apply { jobs.forEach { put(it.json()) } }.toString()); t.renameTo(f) } catch (e: Exception) { } }

    fun of(ctx: Context, id: String): Job? { load(ctx); return jobs.lastOrNull { it.id == id } }

    /** Puts these videos in line and starts; one that is in line already stays as it is. */
    /** Which design a PDF was printed in; one of an older design is printed again from what is kept, without asking for the lesson anew. */
    private const val LOOK = 2
    fun renew(ctx: Context) {
        load(ctx); if (running) return
        val old = jobs.filter { j -> val d = dir(ctx, j.id); j.state == State.DONE && File(d, "sheet.json").exists() && File(d, "look.txt").let { !it.exists() || it.readText().trim() != "$LOOK" }
            // One that has been written on or marked stays as it is.
            && VaultStore.item(j.pdf)?.let { DocumentMarks.forItem(ctx, it.id).let { m -> m.bookmarks.isEmpty() && m.pages.values.all { p -> p.isEmpty() } } } == true }
        if (old.isNotEmpty() && Gemini.hasKey(ctx)) start(ctx, old.map { Job(it.id, it.name, it.uri, it.folder, it.set).apply { pdf = it.pdf } })
    }

    fun start(ctx: Context, list: List<Job>) {
        load(ctx)
        // A video is in the list once, and stays part of its folder's PDF when it is made again alone.
        for (j in list) { val was = jobs.firstOrNull { it.id == j.id }
            if (was != null && j.set.isEmpty()) j.set = was.set
            if (was != null && was.state in setOf(State.WAIT, State.RUN)) { was.set = j.set; continue }
            if (was != null) jobs.remove(was); jobs += j }
        save(ctx); stop = false; out.clear(); NotesService.start(ctx)
    }
    /** Forgets all but which PDF was made, so that the new one takes its place. */
    fun forget(ctx: Context, id: String) { val d = dir(ctx, id); val pdf = File(d, "pdf.txt").takeIf { it.exists() }?.readText(); d.deleteRecursively(); if (pdf != null) File(dir(ctx, id), "pdf.txt").writeText(pdf) }
    fun remove(ctx: Context, j: Job) { jobs.remove(j); if (j.state != State.DONE) forget(ctx, j.id); save(ctx) }

    /** Works through the line until it is empty; off the main thread. */
    fun work(ctx: Context, tell: () -> Unit) {
        load(ctx); running = true
        try {
            while (!stop) {
                val j = jobs.firstOrNull { it.state == State.WAIT } ?: break
                j.state = State.RUN; j.pct = 0; tell()
                try { make(ctx, j) { s, p -> j.step = s; j.pct = p; tell() }; j.state = State.DONE; j.step = ""; j.pct = 100 }
                catch (e: Stop) { j.state = if (stop) State.WAIT else State.FAIL; j.step = if (stop) "" else e.message ?: ""
                    // No key, no quota or no internet stops them all; the rest wait instead of failing one after the other.
                    if (e.all) { stop = true } }
                catch (e: Exception) { j.state = if (stop) State.WAIT else State.FAIL; j.step = if (stop) "" else "Something went wrong: ${e.javaClass.simpleName} ${e.message?.take(120) ?: ""}" }
                catch (e: OutOfMemoryError) { j.state = State.FAIL; j.step = "The device ran out of memory. Close other apps and try again." }
                // A new printing that did not work leaves the PDF there was.
                if (j.state == State.FAIL && VaultStore.item(j.pdf) != null) { j.state = State.DONE; j.step = "" }
                save(ctx); if (j.set.isNotEmpty()) together(ctx, j.set, tell); tell()
            }
        } finally { running = false; save(ctx) }
    }

    /** The vault's list belongs to the screens' thread. */
    internal fun <T> onMain(f: () -> T): T { val task = java.util.concurrent.FutureTask { f() }; Handler(Looper.getMainLooper()).post(task); return task.get() }

    // ---- one video ----

    private fun asset(ctx: Context, f: String) = ctx.assets.open("notes/$f").bufferedReader().use { it.readText() }
    private fun src(ctx: Context, j: Job): Uri = Uri.parse(if (j.id.startsWith("laptop:")) LaptopClient.fileUrl(ctx, j.id.removePrefix("laptop:")) else j.uri)
    private fun hold() { if (stop) throw Stop("Stopped") }

    private fun make(ctx: Context, j: Job, say: (String, Int) -> Unit) {
        if (Gemini.key(ctx).isEmpty()) throw Stop("Add your Gemini key first", true)
        val d = dir(ctx, j.id); val linesF = File(d, "lines.json"); val showsF = File(d, "shows.json"); val sheetF = File(d, "sheet.json"); val quiet = File(d, "quiet.txt")
        val lines: List<NoteLine>; val long: Double; val shows = ArrayList<Pair<Double, String>>()
        // What an earlier try kept without any words in it is no answer: the video is listened to again.
        if (linesF.exists() && !sheetF.exists() && try { spoken(NoteText.read(JSONArray(linesF.readText()))) < 60 } catch (e: Exception) { true }) { linesF.delete(); showsF.delete(); quiet.writeText("1") }
        if (!linesF.exists()) {
            say("Taking the sound out of the video", 2)
            val audio = File(d, "sound.m4a"); room = d
            if (!File(d, "sound.ok").exists()) { sound(ctx, src(ctx, j), audio, 0, -1); File(d, "sound.ok").writeText("1") }
            long = seconds(ctx, Uri.fromFile(audio)); if (long < 1) throw Stop("This video has no sound to write down")
            listen(ctx, j, d, audio, long, if (quiet.exists()) 150.0 else PIECE, say)
            lines = NoteText.read(JSONArray(linesF.readText())); audio.delete(); File(d, "sound.ok").delete()
        } else { lines = NoteText.read(JSONArray(linesF.readText())); long = File(d, "long.txt").readText().toDouble() }
        if (spoken(lines) < 60) {
            // Nothing is kept of it, neither here nor for the player, and the next try listens in shorter pieces.
            linesF.delete(); showsF.delete(); quiet.writeText("1"); OfflineCaptions.fileOf(ctx, j.id).let { f -> if (File(f.path + ".pro").exists()) for (x in listOf("", ".done", ".pro")) File(f.path + x).delete() }
            throw Stop(if (lines.any { it.en.startsWith("[Gemini") }) "Google held back the words of this video, as it does with some published material. Nothing is wrong with the video."
                else "Gemini heard no words in this video. If people speak in it, tap to go on: it listens again in shorter pieces.") }
        captions(ctx, j.id, lines)
        try { JSONArray(showsF.readText()).let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { shows += it.getDouble("t") to it.getString("what") } } } catch (e: Exception) { }
        hold()
        room = d; val s = if (sheetF.exists()) JSONObject(sheetF.readText()) else study(ctx, j, lines, long, shows, say).also { sheetF.writeText(it.toString()) }
        hold()
        // A lesson that came without a single picture gets them asked for by themselves, once.
        val looked = File(d, "figs.ok"); val secs = s.optJSONArray("sections") ?: JSONArray()
        if (!looked.exists()) { if ((0 until secs.length()).none { (secs.optJSONObject(it)?.optString("fig").orEmpty()).isNotBlank() }) { say("Choosing the pictures", 91)
            try { ask(ctx, listOf(text(NoteText.pictures(s, asset(ctx, "figures.txt")))), Ear.CHECK)?.let { NoteText.place(s, it, NoteSheet.figures(asset(ctx, "figures.txt")).keys); sheetF.writeText(s.toString()); looked.writeText("1") } } catch (e: Stop) { hold() } catch (e: Shy) { } } else looked.writeText("1") }
        say("Printing the PDF", 94)
        val figs = NoteSheet.figures(asset(ctx, "figures.txt")); val craft = NoteCraft(asset(ctx, "aircraft.txt")); val tasks = PrepReady.TASKS.associate { it.acs to it.title }
        val mm = open(ctx, src(ctx, j))
        val html = try { NoteSheet.html(s, lines, title(j.name), long, NoteSheet.Parts({ figs[it] }, { t -> val kept = File(d, "frame_${(t * 10).toInt()}.jpg"); (if (kept.exists()) kept.readBytes() else mm?.let { m -> frame(m, t, 960, 82) }?.also { kept.writeBytes(it) })?.let { "data:image/jpeg;base64," + Base64.encodeToString(it, Base64.NO_WRAP) } },
            { AvGlossary.exact(it) }, { craft.find(it) }, { tasks[it] }), File(d, "lite.txt").exists()) } finally { mm?.release() }
        val out = VaultStore.downloadTarget("notes.pdf")
        try { NotePrinter.print(ctx, html, s.optString("title").ifBlank { title(j.name) }, out) } catch (e: Exception) { out.delete(); throw e }
        val shelf = NoteShelf.groups(ctx, listOf(j))[j.id]
        j.pdf = keep(j.pdf.ifEmpty { File(d, "pdf.txt").takeIf { it.exists() }?.readText().orEmpty() }, out, title(j.name) + " - Study notes.pdf", ctx, shelf)
        File(d, "pdf.txt").writeText(j.pdf); File(d, "look.txt").writeText("$LOOK")
    }

    fun title(name: String) = name.replace(Regex("\\.(mp4|mkv|mov|webm|avi|m4v|3gp|ts|mp3|m4a)$", RegexOption.IGNORE_CASE), "").replace('_', ' ').trim()

    /** The PDF goes in the vault; made again, it takes the place of the one before. */
    private fun keep(was: String, f: File, name: String, ctx: Context, group: NoteShelf.Group?): String {
        return onMain {
            val old = VaultStore.items.firstOrNull { it.id == was }; val at = NoteShelf.place(ctx, old, group).ifEmpty { null }; val ours = old == null || NoteShelf.ours(ctx, old)
            old?.let { VaultStore.deleteItem(it) }
            VaultStore.adopt(f, name, "application/pdf", at?.takeIf { x -> VaultStore.folder(x) != null }).id.also { if (ours) NoteShelf.placed(ctx, it, at) else NoteShelf.placed(ctx, it, "moved") }
        }
    }

    private fun listen(ctx: Context, j: Job, d: File, audio: File, long: Double, most: Double, say: (String, Int) -> Unit) {
        val all = ArrayList<NoteLine>(); val shows = JSONArray(); val part = File(d, "part.json"); var at = 0.0
        try { JSONObject(part.readText()).let { o -> at = o.getDouble("at"); all += NoteText.read(o.getJSONArray("lines")); o.getJSONArray("shows").let { a -> for (i in 0 until a.length()) shows.put(a.get(i)) } } } catch (e: Exception) { }
        val terms = AvGlossary.names().joinToString(", ")
        val mm = open(ctx, src(ctx, j))
        try {
            var piece = most
            while (at < long - 0.5) {
                hold()
                val len = minOf(piece, long - at); val pct = { x: Double -> (5 + 65 * (at + len * x) / long).toInt() }; val where = "${NoteSheet.clock(at)} of ${NoteSheet.clock(long)}"
                say("Writing down what is said · $where", pct(0.05))
                val f = File(d, "piece.m4a"); f.delete(); sound(ctx, Uri.fromFile(audio), f, (at * 1000).toLong(), ((at + len) * 1000).toLong())
                // Rich sound weighs more than one question may carry.
                if (f.length() > 13_000_000 && piece > 61) { piece /= 2; continue }
                val data = JSONObject().put("inline_data", JSONObject().put("mime_type", "audio/mp4").put("data", Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)))
                var gap = ""
                val a0 = try { ask(ctx, listOf(data, text(NoteText.first(terms))), Ear.DRAFT)?.let { NoteText.lines(it, at, len) } } catch (e: Shy) { gap = e.message.orEmpty(); emptyList() }
                // Too much said for one answer: the piece is halved.
                if (a0 == null) { if (piece <= 61) throw Stop("The answer for $where was not complete. Try again."); piece /= 2; continue }
                // "Nobody speaks" is believed only when the better model says so too.
                val a = if (a0.isEmpty() && gap.isEmpty()) (try { ask(ctx, listOf(data, text(NoteText.first(terms))), Ear.CHECK)?.let { NoteText.lines(it, at, len) } } catch (e: Shy) { gap = e.message.orEmpty(); null }).orEmpty() else a0
                if (gap.isNotEmpty()) { all += NoteLine(at, at + len, "[Gemini held this part back ($gap): play the video here]", ""); at += len; part.writeText(JSONObject().put("at", at).put("lines", NoteText.json(all)).put("shows", shows).toString()); continue }
                hold(); say("Listening again to check it · $where", pct(0.5))
                val pics = ArrayList<JSONObject>()
                if (mm != null && a.isNotEmpty()) for (i in 0 until 8) { val t = len * (i + 0.5) / 8; frame(mm, at + t, 640, 68)?.let { pics += text("Picture at ${NoteSheet.clock(t)}:"); pics += JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", Base64.encodeToString(it, Base64.NO_WRAP))) } }
                val o = if (a.isEmpty()) JSONObject() else try { ask(ctx, listOf(data) + pics + text(NoteText.second(a, at)), Ear.CHECK) } catch (e: Shy) { JSONObject() }
                if (o == null) { if (piece <= 61) throw Stop("The answer for $where was not complete. Try again."); piece /= 2; continue }
                f.delete()
                var b = NoteText.lines(o, at, len); if (b.isEmpty()) b = a else NoteText.doubt(a, b)
                o.optJSONArray("shows")?.let { x -> for (i in 0 until x.length()) x.optJSONObject(i)?.let { p -> val t = NoteText.secs(p.opt("t")); if (!t.isNaN() && t <= len) shows.put(JSONObject().put("t", at + t).put("what", p.optString("what"))) } }
                // A sentence cut by the end of the piece is left for the next one, which begins with it.
                val last = at + len >= long - 0.5; val cut = b.lastOrNull()
                val keep = if (!last && b.size > 1 && cut!!.e > at + len - 2 && cut.t > at + len * 0.5) b.dropLast(1) else b
                all += keep; at = if (keep.size < b.size) cut!!.t else at + len
                part.writeText(JSONObject().put("at", at).put("lines", NoteText.json(all)).put("shows", shows).toString())
            }
        } finally { mm?.release() }
        File(d, "shows.json").writeText(shows.toString()); File(d, "long.txt").writeText("$long"); File(d, "lines.json").writeText(NoteText.json(all).toString()); part.delete()
    }

    private fun study(ctx: Context, j: Job, lines: List<NoteLine>, long: Double, shows: List<Pair<Double, String>>, say: (String, Int) -> Unit): JSONObject {
        say("Making the lesson", 72)
        val tasks = PrepReady.TASKS.joinToString("; ") { "${it.acs} ${it.title}" }
        // The lesson is kept before it is checked: a share that runs out in between costs no second lesson.
        val draft = room?.let { File(it, "draft.json") }
        val s = (try { draft?.takeIf { it.exists() }?.let { JSONObject(it.readText()) } ?: ask(ctx, listOf(text(NoteText.sheet(title(j.name), long, lines, shows, asset(ctx, "figures.txt"), tasks, AvGlossary.names().joinToString(", ")))), Ear.THINK) } catch (e: Shy) { throw Stop("Google held the lesson back (${e.message}). The captions are made and kept.") })?.takeIf { (it.optJSONArray("sections")?.length() ?: 0) > 0 }
            ?: throw Stop("The lesson came back incomplete. Try again: what was written down is kept.")
        draft?.writeText(s.toString()); hold(); say("Checking the facts and the sums", 84)
        var fixed = 0
        for (turn in 0..1) {
            val sums = NoteSheet.wrong(s); if (turn == 1 && sums.isEmpty()) break
            val r = try { ask(ctx, listOf(text(NoteText.review(s, lines, sums))), Ear.THINK) } catch (e: Shy) { null } catch (e: Stop) { if (e.all) throw e; null }
            r?.optJSONArray("fixes")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { if (NoteText.patch(s, it.optString("path"), it.opt("now"))) fixed++ } }
            hold()
        }
        NoteSheet.drop(s); draft?.delete()
        return NoteText.settle(s)
    }

    /** Several videos' notes in one PDF, in their order, once they are all done. */
    private fun together(ctx: Context, set: String, tell: () -> Unit) {
        val list = jobs.filter { it.set == set }; if (list.any { it.state != State.DONE } || list.size < 2) return
        try {
            val out = VaultStore.downloadTarget("notes.pdf"); val name = set.substringAfter('|')
            NotePrinter.join(ctx, onMain { list.sortedWith(compareBy(NaturalOrder) { it.name }).mapNotNull { j -> VaultStore.items.firstOrNull { it.id == j.pdf }?.let { title(j.name) to VaultStore.fileOf(it) } } }, out)
            val mark = File(home(ctx), "set_" + safe(set) + ".txt")
            mark.writeText(keep(if (mark.exists()) mark.readText() else "", out, "$name - All study notes.pdf", ctx, NoteShelf.ofSet(list[0])))
        } catch (e: Exception) { }
        tell()
    }
    fun whole(ctx: Context, set: String): String = try { File(home(ctx), "set_" + safe(set) + ".txt").readText() } catch (e: Exception) { "" }

    // ---- the captions ----

    /** The words become the captions of the video, in place of what the device heard by itself. */
    private fun spoken(l: List<NoteLine>) = l.filterNot { it.en.startsWith("[Gemini") }.sumOf { it.en.length }
    private fun captions(ctx: Context, id: String, l: List<NoteLine>) {
        try { val f = OfflineCaptions.fileOf(ctx, id)
            f.writeText(NoteText.cues(l).toString()); File(f.path + ".done").writeText("1"); File(f.path + ".pro").writeText("1") } catch (e: Exception) { }
    }

    // ---- sound and pictures ----

    /** The sound alone, from [from] to [to] in milliseconds (-1: to the end). */
    @OptIn(UnstableApi::class)
    private fun sound(ctx: Context, src: Uri, out: File, from: Long, to: Long) {
        val done = CountDownLatch(1); var err: Exception? = null; var t: Transformer? = null; val main = Handler(Looper.getMainLooper())
        out.delete()
        main.post {
            try {
                t = Transformer.Builder(ctx).setAudioMimeType(MimeTypes.AUDIO_AAC).addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) { done.countDown() }
                    override fun onError(composition: Composition, result: ExportResult, exception: ExportException) { err = exception; done.countDown() }
                }).build()
                val m = MediaItem.Builder().setUri(src)
                if (from > 0 || to > 0) m.setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(from).apply { if (to > 0) setEndPositionMs(to) }.build())
                t!!.start(EditedMediaItem.Builder(m.build()).setRemoveVideo(true).build(), out.path)
            } catch (e: Exception) { err = e; done.countDown() }
        }
        while (!done.await(500, TimeUnit.MILLISECONDS)) if (stop) { main.post { try { t?.cancel() } catch (e: Exception) { } }; out.delete(); throw Stop("Stopped") }
        if (err != null || out.length() == 0L) { out.delete(); throw Stop("The sound of this video could not be read" + (err?.let { " (${it.message?.take(80)})" } ?: "")) }
    }

    private fun open(ctx: Context, u: Uri): MediaMetadataRetriever? = try { MediaMetadataRetriever().apply { if (u.scheme == "http" || u.scheme == "https") setDataSource(u.toString(), HashMap()) else setDataSource(ctx, u) } } catch (e: Exception) { null }
    private fun seconds(ctx: Context, u: Uri): Double { val m = open(ctx, u) ?: return 0.0; return try { (m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0 } finally { m.release() } }

    private fun frame(m: MediaMetadataRetriever, t: Double, wide: Int, q: Int): ByteArray? = try {
        val us = (t * 1_000_000).toLong(); val w = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0; val h = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        if (w == 0 || h == 0) null else {
            val k = minOf(1.0, wide.toDouble() / maxOf(w, h)); val side = (maxOf(w, h) * k).toInt()
            val b = if (Build.VERSION.SDK_INT >= 27) m.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side)
                else m.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { Bitmap.createScaledBitmap(it, (it.width * k).toInt().coerceAtLeast(1), (it.height * k).toInt().coerceAtLeast(1), true) }
            b?.let { val o = ByteArrayOutputStream(); it.compress(Bitmap.CompressFormat.JPEG, q, o); it.recycle(); o.toByteArray() }
        }
    } catch (e: Exception) { null }

    // ---- asking ----

    private fun text(s: String) = JSONObject().put("text", s)

    /**
     * One question, answered in JSON; null when the answer was cut off or was no JSON. The models are
     * asked in the order that suits the work ([Ear]), the next one when one is busy or its share for the day is used.
     */
    private enum class Ear { DRAFT, CHECK, THINK }
    /** Models that will not answer again today, and why; asked again when the pilot taps to go on. */
    private val out = java.util.concurrent.ConcurrentHashMap<String, NoteText.No>()
    /** The folder of the video being worked on. */
    @Volatile private var room: File? = null
    private val FLASH = listOf("gemini-flash-latest", "gemini-2.5-flash"); private val LITE = listOf("gemini-flash-lite-latest", "gemini-2.5-flash-lite"); private val PRO = listOf("gemini-pro-latest", "gemini-2.5-pro")
    private fun ask(ctx: Context, parts: List<JSONObject>, ear: Ear): JSONObject? {
        val key = Gemini.key(ctx); val no = LinkedHashMap<String, NoteText.No>(); var net = false; var said = ""; var cut = false; var shy = ""
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray(parts))))
            .put("generationConfig", JSONObject().put("temperature", if (ear == Ear.THINK) 0.3 else 0.0).put("maxOutputTokens", 65536).put("responseMimeType", "application/json")).toString().toByteArray()
        // Each model has its own share of the day, and Flash has a small one: the first draft is the lighter model's.
        for (model in when (ear) { Ear.DRAFT -> LITE + FLASH; Ear.CHECK -> FLASH + LITE; Ear.THINK -> PRO + FLASH + LITE }) {
            out[model]?.let { no[model] = it }; if (out.containsKey(model)) continue
            var tries = 0
            while (tries++ < 4) {
                hold()
                val c = URL("$host/v1beta/models/$model:streamGenerateContent?alt=sse").openConnection() as HttpURLConnection
                try {
                    c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 240000
                    c.setRequestProperty("x-goog-api-key", key); c.setRequestProperty("Content-Type", "application/json"); c.setFixedLengthStreamingMode(body.size)
                    c.outputStream.use { it.write(body) }
                    val code = c.responseCode
                    if (code == 200) {
                        val sb = StringBuilder(); var end = ""
                        c.inputStream.bufferedReader().useLines { for (l in it) { hold(); if (!l.startsWith("data:")) continue
                            val o = try { JSONObject(l.substring(5).trim()) } catch (e: Exception) { continue }
                            o.optJSONObject("promptFeedback")?.optString("blockReason")?.takeIf { f -> f.isNotEmpty() }?.let { f -> end = f }
                            val x = o.optJSONArray("candidates")?.optJSONObject(0) ?: continue; x.optString("finishReason").takeIf { f -> f.isNotEmpty() }?.let { f -> end = f }
                            x.optJSONObject("content")?.optJSONArray("parts")?.let { p -> for (i in 0 until p.length()) p.optJSONObject(i)?.let { y -> if (!y.optBoolean("thought")) sb.append(y.optString("text")) } } } }
                        if (end == "MAX_TOKENS") return null
                        NoteText.obj(sb.toString())?.takeIf { end.isEmpty() || end == "STOP" }?.let { if (ear != Ear.DRAFT && model in LITE) room?.let { d -> File(d, "lite.txt").writeText("1") }; return it }
                        // Google holds back an answer on purpose: asking the same model again only spends the share.
                        if (end.isNotEmpty() && end != "STOP") { shy = end; break }
                        cut = true; if (tries < 2) continue; break
                    }
                    val msg = try { c.errorStream?.bufferedReader()?.readText().orEmpty() } catch (e: Exception) { "" }
                    val (why, wait) = NoteText.refusal(code, msg); no[model] = why
                    if (why == NoteText.No.MINUTE && tries < 4) { nap(wait + 2); continue }
                    if (why == NoteText.No.BUSY && tries < 3) { nap(4 * tries); continue }
                    if (why == NoteText.No.OTHER) said = "HTTP $code " + (try { JSONObject(msg).optJSONObject("error")?.optString("message")?.take(160) } catch (e: Exception) { null } ?: "")
                    if (why in setOf(NoteText.No.DAY, NoteText.No.NONE, NoteText.No.GONE)) out[model] = why
                    break
                } catch (e: java.io.IOException) { if (tries < 3) nap(3 * tries) else { net = true; break } } finally { c.disconnect() }
            }
        }
        if (cut) return null
        if (shy.isNotEmpty()) throw Shy(shy)
        throw Stop(NoteText.stopped(no, net, said), NoteText.No.OTHER !in no.values)
    }
    /** Google held the answer back ([message] is its word for why), as it may with words that are published elsewhere. */
    private class Shy(m: String) : Exception(m)

    private fun nap(s: Int) { for (i in 0 until s * 4) { hold(); Thread.sleep(250) } }
}
