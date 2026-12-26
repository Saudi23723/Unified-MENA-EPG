package com.saudi.privatevault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import java.io.File
import java.util.concurrent.Executors

/**
 * The pictures of the home screen: covers and video frames large enough for its cards. Each is made once, off the
 * main thread, and kept beside the small previews; until it is there the small one stands in.
 */
object HomePictures {
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r).apply { priority = Thread.MIN_PRIORITY } }
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt().coerceAtMost(64 shl 20)) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    /** Files no picture could be made of, not tried again while the app is open. */
    private val without = java.util.Collections.synchronizedSet(HashSet<String>())

    fun has(item: VaultItem) = item.kind == Kind.VIDEO && !item.isLink || item.kind == Kind.PDF || item.kind == Kind.IMAGE

    /** Shows the picture of [item]; [none] runs when it has none, [made] when it was made only now (a document's pages are counted then). */
    fun into(v: ImageView, item: VaultItem, made: () -> Unit = {}, none: () -> Unit = {}) {
        v.tag = item.id; v.setImageDrawable(null)
        cache.get(item.id)?.let { v.setImageBitmap(it); return }
        if (!has(item) || item.id in without) { small(v, item, none); return }
        val ctx = v.context.applicationContext
        pool.execute {
            // Scrolled away before its turn came.
            if (v.tag != item.id) return@execute
            val big = VaultStore.bigThumbOf(item)
            val new = !big.exists()
            if (new) {
                BitmapFactory.decodeFile(VaultStore.thumbOf(item).path)?.let { s -> main.post { if (v.tag == item.id && v.drawable == null) v.setImageBitmap(s) } }
                make(ctx, item, big)
            }
            val b = if (big.exists()) BitmapFactory.decodeFile(big.path) else null
            if (b != null) { cache.put(item.id, b); main.post { if (v.tag == item.id) { v.setImageBitmap(b); if (new) made() } } }
            else { without += item.id; main.post { if (v.tag == item.id && v.drawable == null) small(v, item, none) } }
        }
    }

    private fun small(v: ImageView, item: VaultItem, none: () -> Unit) {
        val f = VaultStore.thumbOf(item)
        val b = if (f.exists()) BitmapFactory.decodeFile(f.path) else null
        if (b != null) v.setImageBitmap(b) else none()
    }

    fun forget(id: String) { cache.remove(id); without.remove(id) }

    private fun make(ctx: Context, item: VaultItem, to: File) {
        val b = try {
            when (item.kind) {
                Kind.VIDEO -> frame { it.setDataSource(VaultStore.fileOf(item).path) }
                Kind.PDF -> cover(ctx, VaultStore.fileOf(item), item.id)
                else -> VaultStore.decodeSampled(VaultStore.fileOf(item), 480)?.let { if (it.width > 900) Bitmap.createScaledBitmap(it, 900, 900 * it.height / it.width, true) else it }
            }
        } catch (e: Throwable) { null } ?: return
        val part = File(to.path + ".part")
        try { part.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 84, it) }; part.renameTo(to) } catch (e: Exception) { part.delete() }
    }

    /** A frame from inside the video: its first seconds are often black or a title. */
    private fun frame(open: (MediaMetadataRetriever) -> Unit): Bitmap? {
        val r = MediaMetadataRetriever()
        try {
            open(r)
            val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            fun at(t: Long): Bitmap? = if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 800, 800) else r.getFrameAtTime(t * 1000)
            var best: Bitmap? = null
            for (k in listOf(.12, .3, .5)) { val b = at((ms * k).toLong()) ?: continue; best = best ?: b; if (lively(b)) return b }
            return best
        } finally { r.release() }
    }

    /** Whether a picture shows something: not one flat colour. */
    fun lively(b: Bitmap): Boolean {
        val seen = HashSet<Int>()
        for (i in 1..14) for (j in 1..9) { val c = b.getPixel(b.width * i / 15, b.height * j / 10); seen += (Color.red(c) shr 4 shl 8) or (Color.green(c) shr 4 shl 4) or (Color.blue(c) shr 4) }
        return seen.size > 8
    }

    private fun cover(ctx: Context, f: File, id: String? = null): Bitmap? =
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                if (r.pageCount == 0) return null
                if (id != null) VaultLock.prefs(ctx).edit().putInt("pages_$id", r.pageCount).apply()
                r.openPage(0).use { p ->
                    val w = 520; val h = (w.toFloat() * p.height / p.width).toInt().coerceIn(1, 1600)
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                }
            }
        }

    // ---- files on the laptop or cloud ----

    /** Of their own, so a slow line holds up none of the tablet's pictures. */
    private val line = Executors.newFixedThreadPool(2) { r -> Thread(r).apply { priority = Thread.MIN_PRIORITY } }

    /**
     * The picture of a file on the laptop or cloud: one frame of a video, a small document's cover, an image. Only what is on
     * the screen is asked for, only where the network is not paid by the megabyte, and each once: it is kept after.
     */
    fun intoFar(v: ImageView, item: VaultItem, url: () -> String, none: () -> Unit) {
        val key = "far:" + item.id; v.tag = key; v.setImageDrawable(null)
        cache.get(key)?.let { v.setImageBitmap(it); return }
        val most = when (item.kind) { Kind.VIDEO -> Long.MAX_VALUE; Kind.PDF -> 25L shl 20; Kind.IMAGE -> 15L shl 20; else -> 0L }
        if (item.size > most || key in without) { none(); return }
        val ctx = v.context.applicationContext; val dir = File(ctx.cacheDir, "far_pictures"); val f = File(dir, item.id + ".jpg")
        fun put(b: Bitmap) { cache.put(key, b); main.post { if (v.tag == key) v.setImageBitmap(b) } }
        pool.execute {
            if (v.tag != key) return@execute
            (if (f.exists()) BitmapFactory.decodeFile(f.path) else null)?.let { put(it); return@execute }
            main.post { if (v.tag == key) none() }
            if ((ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).isActiveNetworkMetered) return@execute
            line.execute {
                if (v.tag != key || f.exists()) return@execute
                dir.mkdirs(); val whole = File(dir, item.id + ".tmp")
                val b = try {
                    if (item.kind == Kind.VIDEO) frame { it.setDataSource(url(), emptyMap()) }
                    else { LaptopClient.download(ctx, item.id, whole) {}; if (item.kind == Kind.PDF) cover(ctx, whole) else VaultStore.decodeSampled(whole, 480) }
                } catch (e: Throwable) { null } finally { whole.delete() }
                if (b == null) { without += key; return@execute }
                val part = File(f.path + ".part"); try { part.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }; part.renameTo(f) } catch (e: Exception) { part.delete() }
                put(b)
            }
        }
    }

    /** Asked for anew: what could not be fetched may be there now. */
    fun again() = without.removeAll { it.startsWith("far:") }

    // ---- the map's card ----

    private fun mapFile(ctx: Context) = File(ctx.filesDir, "home_map.jpg")
    private var mapPic: Bitmap? = null

    /** The map as it was left, for its card on the home screen. */
    fun keepMap(map: View) {
        if (map.width < 200 || map.height < 200) return
        val b = try {
            val k = 900f / map.width
            Bitmap.createBitmap(900, (map.height * k).toInt(), Bitmap.Config.RGB_565).also { val c = Canvas(it); c.scale(k, k); map.draw(c) }
        } catch (e: Throwable) { return }
        // A map left before its chart came is no picture of it.
        if (!lively(b)) return
        // The screen under it shows at once, before the file is written.
        mapPic = b
        val ctx = map.context.applicationContext
        pool.execute {
            val f = mapFile(ctx); val part = File(f.path + ".part")
            try { part.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 82, it) }; part.renameTo(f) } catch (e: Exception) { part.delete() }
        }
    }

    fun mapInto(v: ImageView) {
        mapPic?.let { v.setImageBitmap(it); return }
        val ctx = v.context.applicationContext
        pool.execute {
            val f = mapFile(ctx)
            val b = (if (f.exists()) BitmapFactory.decodeFile(f.path) else null) ?: BitmapFactory.decodeResource(ctx.resources, R.drawable.home_map) ?: return@execute
            main.post { if (mapPic == null) mapPic = b; v.setImageBitmap(mapPic) }
        }
    }
}
