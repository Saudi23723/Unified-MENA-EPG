package com.saudi.privatevault

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The FAA's own charts (GeoTIFF from aeronav.faa.gov, made into WebP tiles
 * each edition by the vfr-charts workflow) kept on the phone: drawn over the
 * chart service where they cover, with their edition shown. Fetched from the
 * linked cloud vault when it holds them, else from GitHub.
 */
object OfficialCharts {
    private const val GITHUB = "https://github.com/Saudi23723/Unified-MENA-EPG/releases/download/vfr-charts/"

    fun dir(ctx: Context) = File(ctx.filesDir, "charts").apply { mkdirs() }

    fun manifest(ctx: Context): JSONObject? = try { JSONObject(File(dir(ctx), "manifest.json").readText()) } catch (e: Exception) { null }

    /** The edition held, or null. */
    fun edition(ctx: Context): String? = manifest(ctx)?.optString("edition")?.takeIf { it.isNotEmpty() }

    /** The build of the tiles the app wants: 2 has the sheets' white margins made clear. */
    private const val REV = 5   // 5: only the map of each sheet, its seams (parallels and meridians) and edge rules cleared

    fun rev(ctx: Context) = manifest(ctx)?.optInt("rev", 1) ?: 0

    private fun safeName(name: String) = name.matches(Regex("[A-Za-z0-9._-]+")) && name.endsWith(".mbtiles")
    private fun pending(ctx: Context) = File(dir(ctx), ".update_pending")

    /** Expected edition and local file sizes; not an independent verification of coverage or chart content. */
    fun current(ctx: Context): Boolean {
        if (pending(ctx).exists()) return false
        val m = manifest(ctx) ?: return false
        if (m.optString("edition") != ChartUpdates.cycleStart(56).toString() || m.optInt("rev", 1) < REV) return false
        val charts = m.optJSONArray("charts") ?: return false
        if (charts.length() == 0) return false
        return (0 until charts.length()).all { i ->
            val ch = charts.optJSONObject(i) ?: return@all false
            val name = ch.optString("file")
            val size = ch.optLong("size")
            safeName(name) && size > 0 && File(dir(ctx), name).let { it.isFile && it.length() == size }
        }
    }

    /** The official file for a chart layer ("sectional" or "tac"), when held. */
    fun fileFor(ctx: Context, layer: String): File? {
        val prefix = when (layer) { "sectional" -> "sec_"; "tac" -> "tac_"; else -> return null }
        val charts = manifest(ctx)?.optJSONArray("charts") ?: return null
        for (i in 0 until charts.length()) {
            val ch = charts.optJSONObject(i) ?: continue
            val name = ch.optString("file")
            if (!safeName(name)) continue
            val f = File(dir(ctx), name)
            if (name.startsWith(prefix) && ch.optLong("size") > 0 && f.isFile && f.length() == ch.optLong("size")) return f
        }
        return null
    }

    private fun open(ctx: Context, name: String): HttpURLConnection? {
        // The linked cloud first (the phone may not reach GitHub), then GitHub.
        LaptopClient.vaultConnection(ctx, "charts/$name")?.let { c ->
            try { if (c.responseCode == 200) return c } catch (e: Exception) {}
            c.disconnect()
        }
        val c = URL(GITHUB + name).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 120000
        c.instanceFollowRedirects = true
        return try { if (c.responseCode == 200) c else { c.disconnect(); null } } catch (e: Exception) { null }
    }

    /**
     * Brings the edition in force onto the phone; [progress] gets (chart title, percent).
     * Returns the edition held after, or null when nothing could be fetched. Off the main thread.
     */
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    fun update(ctx: Context, progress: (String, Int) -> Unit = { _, _ -> }): String? {
        if (!busy.compareAndSet(false, true)) return edition(ctx)
        try { return fetch(ctx, progress) } finally { busy.set(false) }
    }

    private fun fetch(ctx: Context, progress: (String, Int) -> Unit): String? {
        val m = open(ctx, "manifest.json")?.let { c -> try { JSONObject(c.inputStream.bufferedReader().readText()) } finally { c.disconnect() } }
            ?: return edition(ctx)
        val charts = m.optJSONArray("charts") ?: return edition(ctx)
        if (charts.length() == 0) return edition(ctx)
        val names = HashSet<String>()
        for (i in 0 until charts.length()) {
            val ch = charts.optJSONObject(i) ?: return edition(ctx)
            val name = ch.optString("file")
            if (!safeName(name) || ch.optLong("size") <= 0L || !names.add(name)) return edition(ctx)
        }
        val same = !pending(ctx).exists() && m.optString("edition") == edition(ctx) && m.optInt("rev", 1) == rev(ctx)
        pending(ctx).writeText("incomplete")
        for (i in 0 until charts.length()) {
            val ch = charts.getJSONObject(i)
            val file = File(dir(ctx), ch.optString("file"))
            if (same && file.length() == ch.optLong("size")) continue
            val c = open(ctx, file.name) ?: return edition(ctx)
            val part = File(file.path + ".part")
            try {
                val total = c.contentLengthLong.takeIf { it > 0 } ?: ch.optLong("size")
                c.inputStream.use { inp ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(256 * 1024)
                        var done = 0L
                        var last = -1
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val pct = if (total > 0) (done * 100 / total).toInt() else 0
                            if (pct != last) { last = pct; progress(ch.optString("title"), pct) }
                        }
                    }
                }
            } finally {
                c.disconnect()
            }
            if (ch.optLong("size") > 0 && part.length() != ch.optLong("size")) { part.delete(); return edition(ctx) }
            if (!part.renameTo(file) || file.length() != ch.optLong("size")) { part.delete(); return edition(ctx) }
        }
        val manifestPart = File(dir(ctx), "manifest.json.part")
        manifestPart.writeText(m.toString())
        if (!manifestPart.renameTo(File(dir(ctx), "manifest.json"))) return edition(ctx)
        pending(ctx).delete()
        // Files of an older edition with other names go.
        val keep = (0 until charts.length()).map { charts.getJSONObject(it).optString("file") }.toSet() + "manifest.json"
        dir(ctx).listFiles()?.forEach { if (safeName(it.name) && it.name !in keep) it.delete() }
        return m.optString("edition")
    }

    fun describe(ctx: Context): String {
        val m = manifest(ctx) ?: return "—"
        val charts = m.optJSONArray("charts")
        val names = (0 until (charts?.length() ?: 0)).joinToString(", ") { charts!!.getJSONObject(it).optString("title") }
        val mb = dir(ctx).listFiles()?.filter { it.name.endsWith(".mbtiles") }?.sumOf { it.length() }?.div(1024 * 1024) ?: 0
        return (if (current(ctx)) "" else "Unverified/incomplete · ") + "$names · edition ${m.optString("edition")} → ${m.optString("expires")} · $mb MB"
    }
}
