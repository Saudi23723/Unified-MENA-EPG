package com.saudi.privatevault

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Where the study notes are kept: one big folder, and in it a folder for each folder the videos came from, on this
 * device or in the cloud. A PDF the pilot moved somewhere else stays there, and a folder can be renamed or moved.
 */
object NoteShelf {
    const val BIG = "Video study notes"
    private const val CLOUD = "laptop:"
    /** The folder the videos came from; [key] is empty for videos that are in none. */
    class Group(val key: String, val name: String)

    /** The cloud's list of files; the device test puts its own here. */
    @Volatile var cloud: (Context) -> LaptopClient.Index? = { c -> if (LaptopClient.isLinked(c)) try { LaptopClient.index(c) } catch (e: Exception) { null } else null }

    // ---- what is remembered: read and written on the screens' thread only ----

    private fun file(ctx: Context) = File(File(ctx.filesDir, "notes").apply { mkdirs() }, "shelf.json")
    private fun read(ctx: Context) = try { JSONObject(file(ctx).readText()) } catch (e: Exception) { JSONObject() }
    private fun write(ctx: Context, o: JSONObject) { val f = file(ctx); val t = File(f.path + ".new"); t.writeText(o.toString()); t.renameTo(f) }
    private fun JSONObject.part(k: String) = optJSONObject(k) ?: JSONObject().also { put(k, it) }

    /** The groups of these videos. One that can't be known now, with the cloud out of reach, is left out. Off the main thread. */
    fun groups(ctx: Context, jobs: List<VideoNotes.Job>): Map<String, Group> {
        val out = HashMap<String, Group>(); val ask = ArrayList<VideoNotes.Job>()
        VideoNotes.onMain { val known = read(ctx).part("of")
            for (j in jobs) {
                val o = known.optJSONObject(j.id); val here = VaultStore.item(j.id)
                if (j.id.startsWith(CLOUD)) { if (o != null) out[j.id] = Group(o.getString("key"), o.getString("name")) else ask += j }
                else out[j.id] = (if (here != null) here.folderId else j.folder).let { id -> VaultStore.folder(id)?.let { Group(it.id, it.name) } } ?: if (here == null && o != null) Group(o.getString("key"), o.getString("name")) else Group("", "")
            } }
        if (ask.isNotEmpty()) { val all = cloud(ctx)
            if (all != null) { val item = all.items.associateBy { it.id }; val folder = all.folders.associateBy { it.id }
                for (j in ask) out[j.id] = folder[item[j.id.removePrefix(CLOUD)]?.folderId]?.let { Group(CLOUD + it.id, it.name) } ?: ofSet(j) ?: Group("", "") } }
        VideoNotes.onMain { val s = read(ctx); val known = s.part("of"); for ((id, g) in out) known.put(id, JSONObject().put("key", g.key).put("name", g.name)); write(ctx, s) }
        for (j in ask) if (j.id !in out) ofSet(j)?.let { out[j.id] = it }
        return out
    }
    /** The folder whose notes are joined in one PDF. */
    fun ofSet(j: VideoNotes.Job): Group? = if ('|' !in j.set) null else Group((if (j.id.startsWith(CLOUD)) CLOUD else "") + j.set.substringBefore('|'), j.set.substringAfter('|'))

    /** The folder of a group, made when it is not there. */
    private fun folder(s: JSONObject, g: Group?): String {
        val big = VaultStore.folder(s.optString("big")) ?: VaultStore.childFolders(null).firstOrNull { it.name == BIG } ?: VaultStore.addFolder(BIG, null); s.put("big", big.id)
        if (g == null || g.key.isEmpty()) return big.id
        if (g.key in VaultStore.subtree(big.id)) return g.key
        val made = s.part("groups"); VaultStore.folder(made.optString(g.key))?.let { return it.id }
        val taken = made.keys().asSequence().map { made.getString(it) }.toSet(); val name = g.name.trim().ifEmpty { "Videos" }
        // Two folders of the same name stay two.
        val same = VaultStore.childFolders(big.id); val f = same.firstOrNull { it.name == name && it.id !in taken }
            ?: VaultStore.addFolder(generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { n -> same.none { it.name == n } }, big.id)
        made.put(g.key, f.id); return f.id
    }

    /** Where a new PDF goes: its group's folder, or where the pilot had put the one it takes the place of. On the main thread. */
    fun place(ctx: Context, was: VaultItem?, g: Group?): String {
        if (was != null && !ours(ctx, was)) return was.folderId.orEmpty()
        val s = read(ctx)
        return folder(s, g).also { write(ctx, s) }
    }
    /** Still where the app put it, so that the app may move it. On the main thread. */
    fun ours(ctx: Context, i: VaultItem): Boolean = read(ctx).part("put").let { !it.has(i.id) || it.getString(i.id) == i.folderId.orEmpty() }
    /** Remembers where the app itself put a PDF. On the main thread. */
    fun placed(ctx: Context, pdf: String, at: String?) { val s = read(ctx); s.part("put").put(pdf, at.orEmpty()); write(ctx, s) }

    @Volatile private var busy = false
    /** Files the notes that are ready, those made before there was a shelf among them. [moved]: on the main thread, when something was. */
    fun tidy(ctx: Context, moved: () -> Unit) {
        VideoNotes.load(ctx); val done = VideoNotes.jobs.filter { it.state == VideoNotes.State.DONE && it.pdf.isNotEmpty() }
        if (busy || done.isEmpty()) return; busy = true
        kotlin.concurrent.thread { try {
            // Before the shelf a PDF lay beside its video, or in no folder; found anywhere else, the pilot moved it.
            VideoNotes.onMain { val s = read(ctx); val put = s.part("put")
                fun look(id: String, from: String?) { val i = VaultStore.items.firstOrNull { it.id == id } ?: return; if (!put.has(id)) put.put(id, if (i.folderId == null || i.folderId == from) i.folderId.orEmpty() else "moved") }
                for (j in done) { look(j.pdf, j.folder); if (j.set.isNotEmpty()) look(VideoNotes.whole(ctx, j.set), j.folder) }; write(ctx, s) }
            val of = groups(ctx, done)
            VideoNotes.onMain { val s = read(ctx); val put = s.part("put"); var n = 0
                fun file(id: String, g: Group?) {
                    val i = VaultStore.items.firstOrNull { it.id == id } ?: return
                    // Only what is still where the app put it; with its group not known yet, one in no folder waits in the big one.
                    if (i.folderId.orEmpty() != put.optString(id) || (g == null && i.folderId != null)) return
                    val to = folder(s, g); if (i.folderId != to) { i.folderId = to; n++ }; put.put(id, to)
                }
                for (j in done) file(j.pdf, of[j.id])
                for (l in done.filter { it.set.isNotEmpty() }.distinctBy { it.set }) file(VideoNotes.whole(ctx, l.set), ofSet(l))
                write(ctx, s); if (n > 0) { VaultStore.save(); moved() }
            }
        } catch (e: Exception) { } finally { busy = false } }
    }
}
