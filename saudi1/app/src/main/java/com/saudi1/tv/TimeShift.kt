package com.saudi1.tv

import android.net.Uri
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/** Timeshift of a live channel on the device itself (owner, 16 Dec 2026: pause the match, go back, LIVE again).
 *
 *  ONE connection to the provider, as always: this reads the channel's stream and the player plays what it wrote,
 *  never the provider directly. The stream is cut into short pieces (2–6 s, each starting on a key picture where the
 *  channel marks it) written to a folder in the app's cache, with a list of them (live.m3u8) that the player reads as
 *  HLS: so it can pause, go back and come to the end again ("LIVE"). The oldest pieces go when the window (30–60 min)
 *  or the space allowed (a share of what is free) is full. Everything is deleted when the channel changes.
 *  A dropped stream is asked for again by itself; the gap is marked so the player goes on after it. */
class TimeShift(private val src: String, val dir: File, private val maxMs: Long, private val budgetBytes: Long) {
    @Volatile private var stopped = false
    @Volatile private var call: okhttp3.Call? = null
    private class Seg(val seq: Long, val file: File, val ms: Long, val bytes: Long, val disc: Boolean)
    private val segs = ArrayDeque<Seg>()
    private val lock = Any()
    private var seq = 0L
    private var discSeq = 0L
    @Volatile var count = 0; private set
    @Volatile var failed = false; private set
    val playlist = File(dir, "live.m3u8")
    val uri: Uri get() = Uri.fromFile(playlist)
    /** two pieces written: the player can start */
    val ready get() = count >= 2
    val bufferedMs: Long get() = synchronized(lock) { segs.sumOf { it.ms } }

    fun start(): TimeShift {
        dir.deleteRecursively(); dir.mkdirs()
        Thread({ loop() }, "timeshift").apply { isDaemon = true; priority = Thread.NORM_PRIORITY }.start()
        return this
    }

    fun stop() {
        stopped = true
        try { call?.cancel() } catch (e: Exception) {}
        // the player may still be reading the last piece for a moment
        val d = dir
        Thread({ try { Thread.sleep(3000); d.deleteRecursively() } catch (e: Throwable) {} }, "timeshift-clean").apply { isDaemon = true }.start()
    }

    private fun loop() {
        var tries = 0; var gap = false
        while (!stopped) {
            try {
                val c = App.http.newCall(Request.Builder().url(src).build()); call = c
                c.execute().use { r ->
                    if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                    tries = 0
                    pump(r.body!!.byteStream(), gap)
                }
            } catch (e: Throwable) { if (stopped) break; android.util.Log.w("SAUDI", "timeshift: ${e.javaClass.simpleName} ${e.message}") }
            if (stopped) break
            gap = true; tries++
            if (tries > 30 && count == 0) { failed = true; break }
            try { Thread.sleep(minOf(5000L, 400L * tries)) } catch (e: InterruptedException) { break }
        }
    }

    // ---- the transport stream, 188-byte packets ----
    private var pat: ByteArray? = null
    private var pmt: ByteArray? = null
    private var pmtPid = -1
    private var clockPid = -1          // the video (else the first sound) whose time stamps measure the pieces
    private var isVideo = false

    private fun pump(ins: InputStream, gapFirst: Boolean) {
        val buf = ByteArray(188 * 700); var have = 0
        var out: BufferedOutputStream? = null; var file: File? = null
        var bytes = 0L; var firstPts = -1L; var lastPts = -1L; var wallStart = 0L; var disc = gapFirst
        fun close(endPts: Long) {
            val o = out ?: return
            try { o.close() } catch (e: Exception) {}
            val wall = android.os.SystemClock.elapsedRealtime() - wallStart
            var ms = if (firstPts >= 0 && endPts > firstPts) (endPts - firstPts) / 90 else wall
            if (ms <= 0 || ms > 20_000) ms = wall.coerceIn(500, 6000)
            add(file!!, ms, bytes, disc)
            out = null; disc = false
        }
        fun open(pts: Long) {
            val f = File(dir, "s${seq}.ts")
            file = f; out = BufferedOutputStream(FileOutputStream(f), 64 * 1024); bytes = 0
            firstPts = pts; wallStart = android.os.SystemClock.elapsedRealtime()
            // each piece starts with the stream's tables, so the player can begin at any piece
            pat?.let { out!!.write(it); bytes += 188 }
            pmt?.let { out!!.write(it); bytes += 188 }
        }
        try {
            while (!stopped) {
                val n = ins.read(buf, have, buf.size - have)
                if (n < 0) break
                have += n
                var p = 0
                while (have - p >= 188) {
                    if (buf[p] != SYNC || (have - p >= 376 && buf[p + 188] != SYNC)) { p++; continue }
                    val pid = ((buf[p + 1].toInt() and 0x1F) shl 8) or (buf[p + 2].toInt() and 0xFF)
                    val pusi = buf[p + 1].toInt() and 0x40 != 0
                    val afc = (buf[p + 3].toInt() shr 4) and 3
                    val adLen = if (afc and 2 != 0) buf[p + 4].toInt() and 0xFF else -1
                    val payload = p + 4 + (if (afc and 2 != 0) 1 + adLen else 0)
                    if (pid == 0 && pusi) { pat = buf.copyOfRange(p, p + 188); readPat(buf, payload, p + 188) }
                    else if (pid == pmtPid && pusi) { pmt = buf.copyOfRange(p, p + 188); readPmt(buf, payload, p + 188) }
                    var pts = -1L
                    if (pid == clockPid && pusi && afc and 1 != 0) pts = readPts(buf, payload, p + 188)
                    val key = pid == clockPid && afc and 2 != 0 && adLen > 0 && (buf[p + 5].toInt() and 0x40) != 0
                    if (pts >= 0) {
                        if (out == null) open(pts)
                        else {
                            val since = if (firstPts >= 0) (pts - firstPts) / 90 else android.os.SystemClock.elapsedRealtime() - wallStart
                            val cut = if (isVideo) (since >= 2000 && key) || since >= 6000 else since >= 4000
                            if (cut || since < 0) { close(pts); open(pts) }
                        }
                        lastPts = pts
                    } else if (out == null && clockPid < 0 && pat != null && android.os.SystemClock.elapsedRealtime() - wallStart > 6000) {
                        // no time stamps found at all: pieces by the clock
                        open(-1)
                    }
                    out?.let { it.write(buf, p, 188); bytes += 188 }
                    if (out != null && firstPts < 0 && android.os.SystemClock.elapsedRealtime() - wallStart >= 4000) { close(-1); open(-1) }
                    p += 188
                }
                System.arraycopy(buf, p, buf, 0, have - p); have -= p
            }
        } finally {
            close(if (lastPts > firstPts) lastPts else -1)
        }
    }

    private fun readPat(b: ByteArray, pl: Int, end: Int) {
        if (pl >= end) return
        val t = pl + 1 + (b[pl].toInt() and 0xFF)
        if (t + 8 > end) return
        val len = ((b[t + 1].toInt() and 0x0F) shl 8) or (b[t + 2].toInt() and 0xFF)
        var x = t + 8; val stop = minOf(t + 3 + len - 4, end - 4)
        while (x + 4 <= stop) {
            val prog = ((b[x].toInt() and 0xFF) shl 8) or (b[x + 1].toInt() and 0xFF)
            if (prog != 0) { pmtPid = ((b[x + 2].toInt() and 0x1F) shl 8) or (b[x + 3].toInt() and 0xFF); return }
            x += 4
        }
    }

    private fun readPmt(b: ByteArray, pl: Int, end: Int) {
        if (pl >= end) return
        val t = pl + 1 + (b[pl].toInt() and 0xFF)
        if (t + 12 > end) return
        val len = ((b[t + 1].toInt() and 0x0F) shl 8) or (b[t + 2].toInt() and 0xFF)
        val pil = ((b[t + 10].toInt() and 0x0F) shl 8) or (b[t + 11].toInt() and 0xFF)
        var x = t + 12 + pil; val stop = minOf(t + 3 + len - 4, end)
        var video = -1; var audio = -1
        while (x + 5 <= stop) {
            val type = b[x].toInt() and 0xFF
            val pid = ((b[x + 1].toInt() and 0x1F) shl 8) or (b[x + 2].toInt() and 0xFF)
            val il = ((b[x + 3].toInt() and 0x0F) shl 8) or (b[x + 4].toInt() and 0xFF)
            if (video < 0 && type in VIDEO) video = pid
            if (audio < 0 && type in AUDIO) audio = pid
            x += 5 + il
        }
        if (video >= 0) { clockPid = video; isVideo = true } else if (audio >= 0 && clockPid < 0) { clockPid = audio; isVideo = false }
    }

    /** the PES header's time stamp (90 kHz), or −1 */
    private fun readPts(b: ByteArray, pl: Int, end: Int): Long {
        if (pl + 14 > end) return -1
        if (b[pl].toInt() != 0 || b[pl + 1].toInt() != 0 || b[pl + 2].toInt() != 1) return -1
        if (b[pl + 7].toInt() and 0x80 == 0) return -1
        val q = pl + 9
        return ((b[q].toLong() and 0x0E) shl 29) or ((b[q + 1].toLong() and 0xFF) shl 22) or ((b[q + 2].toLong() and 0xFE) shl 14) or
            ((b[q + 3].toLong() and 0xFF) shl 7) or ((b[q + 4].toLong() and 0xFE) shr 1)
    }

    private fun add(f: File, ms: Long, bytes: Long, disc: Boolean) {
        if (bytes <= 376) { f.delete(); return }
        synchronized(lock) {
            segs.addLast(Seg(seq++, f, ms, bytes, disc))
            var total = segs.sumOf { it.ms }; var size = segs.sumOf { it.bytes }
            while (segs.size > 4 && (total > maxMs || size > budgetBytes)) {
                val s = segs.removeFirst(); total -= s.ms; size -= s.bytes
                if (segs.firstOrNull()?.disc == true) discSeq++
                s.file.delete()
            }
            write()
        }
        count++
    }

    private fun write() {
        if (segs.isEmpty()) return
        val target = (segs.maxOf { it.ms } + 999) / 1000 + 1
        val sb = StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:").append(target)
            .append("\n#EXT-X-MEDIA-SEQUENCE:").append(segs.first().seq)
            .append("\n#EXT-X-DISCONTINUITY-SEQUENCE:").append(discSeq).append('\n')
        segs.forEachIndexed { i, s ->
            if (s.disc && i > 0) sb.append("#EXT-X-DISCONTINUITY\n")
            sb.append("#EXTINF:").append(String.format(java.util.Locale.ENGLISH, "%.3f", s.ms / 1000.0)).append(",\n").append(s.file.name).append('\n')
        }
        val tmp = File(dir, "live.tmp")
        try { tmp.writeText(sb.toString()); if (!tmp.renameTo(playlist)) { playlist.delete(); tmp.renameTo(playlist) } } catch (e: Exception) {}
    }

    companion object {
        private const val SYNC = 0x47.toByte()
        private val VIDEO = setOf(0x01, 0x02, 0x10, 0x1B, 0x24, 0x42, 0xEA)
        private val AUDIO = setOf(0x03, 0x04, 0x0F, 0x11, 0x81, 0x82, 0x87)

        /** the window for this device: up to an hour, never more than 40 % of the free space (and 6 GB) */
        fun open(ctx: android.content.Context, src: String): TimeShift {
            val dir = File(ctx.cacheDir, "timeshift")
            val free = try { ctx.cacheDir.usableSpace } catch (e: Exception) { 0L }
            val budget = minOf((free * 0.4).toLong(), 6L * 1024 * 1024 * 1024).coerceAtLeast(150L * 1024 * 1024)
            return TimeShift(src, dir, 60 * 60_000L, budget).start()
        }
    }
}
