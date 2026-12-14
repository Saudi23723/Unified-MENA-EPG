package com.saudi1.tv

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Records a live channel to a file on the device (phones / tablets, or a USB stick on the TV) until the chosen time.
 *
 *  Owner, 5 Dec 2026: "the recording is very bad, it keeps stopping the stream". Before, a recording opened its own
 *  second connection to the provider next to the one of the picture (many subscriptions allow one: the provider then
 *  cut one of them), and when the provider dropped the stream for a moment the recording simply ended. Now:
 *   - ONE connection: the channel being recorded is also handed to the app's own player from here (a small door on
 *     the device itself, 127.0.0.1), so watching the channel that records uses no second connection;
 *   - the provider dropping the stream is not the end: it is asked again at once, again and again, until the end time;
 *   - a planned recording starts by itself at its time with the app closed or the TV in standby (RecAlarm). */
class RecordService : Service() {
    @Volatile private var stopped = false
    @Volatile private var call: Call? = null
    private var server: ServerSocket? = null
    private val subs = CopyOnWriteArrayList<ArrayBlockingQueue<ByteArray>>()

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == "stop") { stopped = true; call?.cancel(); stopSelf(); return START_NOT_STICKY }
        val url = i?.getStringExtra("url") ?: return START_NOT_STICKY
        val title = i.getStringExtra("title") ?: "Recording"
        val until = i.getLongExtra("until", System.currentTimeMillis() + 3600_000)
        val chan = i.getIntExtra("channel", -1)
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("rec", "Recording", NotificationManager.IMPORTANCE_LOW))
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "rec") else Notification.Builder(this))
            .setSmallIcon(android.R.drawable.presence_video_online).setContentTitle("⏺ Recording").setContentText(title).setOngoing(true).build()
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(7, n)
        } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        // one recording at a time
        if (Recorder.current != null) return START_NOT_STICKY
        val f = File(Recordings.dir(this), SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.ENGLISH).format(Date()) + " · " + title.replace(Regex("[\\\\/:*?\"<>|]"), " ") + ".ts")
        Recorder.current = f.name
        // the recording goes on with the screen off / the TV in standby: the device and its Wi-Fi are kept awake
        val wake = try { (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "saudi1:rec").apply { acquire(until - System.currentTimeMillis() + 60_000) } } catch (e: Exception) { null }
        val wifi = try { (applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager).createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "saudi1:rec").apply { acquire() } } catch (e: Exception) { null }
        // the door for the app's own player: the channel that records plays from here, on the same connection
        try {
            val ss = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
            server = ss
            Thread({ while (!stopped) { val s = try { ss.accept() } catch (e: Exception) { null } ?: break; Thread({ serve(s) }, "rec-door").start() } }, "rec-accept").start()
            Recorder.port = ss.localPort
        } catch (e: Exception) { Recorder.port = 0 }
        Recorder.channelId = chan
        Recorder.changed()
        Thread({
            val http = App.http.newBuilder().readTimeout(20, TimeUnit.SECONDS).build()
            try {
                f.outputStream().buffered(256 * 1024).use { out ->
                    var fails = 0
                    while (!stopped && System.currentTimeMillis() < until) {
                        try {
                            val c = http.newCall(Request.Builder().url(url).build()); call = c
                            c.execute().use { r ->
                                if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                                val ins = r.body!!.byteStream()
                                val buf = ByteArray(64 * 1024)
                                while (!stopped && System.currentTimeMillis() < until) {
                                    val k = ins.read(buf); if (k < 0) break
                                    out.write(buf, 0, k); fan(buf, k)
                                    fails = 0
                                }
                            }
                        } catch (e: Exception) { if (stopped) break }
                        out.flush()
                        // the provider dropped it (or the internet did): asked again at once, a little later each time
                        if (!stopped && System.currentTimeMillis() < until) { fails++; try { Thread.sleep(minOf(500L * fails, 8000L)) } catch (e: InterruptedException) { break } }
                    }
                }
            } catch (_: Exception) { } finally {
                try { if (wake?.isHeld == true) wake.release() } catch (_: Exception) { }
                try { if (wifi?.isHeld == true) wifi.release() } catch (_: Exception) { }
                done()
                stopSelf()
            }
        }, "rec").start()
        return START_NOT_STICKY
    }

    /** what came from the provider, to every player watching this channel (one that does not keep up skips ahead) */
    private fun fan(buf: ByteArray, k: Int) {
        if (subs.isEmpty()) return
        val chunk = buf.copyOf(k)
        for (q in subs) if (!q.offer(chunk)) { q.clear(); q.offer(chunk) }
    }

    /** one player on the door: the stream as it comes, until the player goes or the recording ends */
    private fun serve(s: Socket) {
        val q = ArrayBlockingQueue<ByteArray>(256)
        try {
            s.soTimeout = 5000
            val ins = s.getInputStream()
            // the request: read up to the empty line (nothing in it matters)
            var last = 0; var n = 0
            while (n < 16 * 1024) { val b = ins.read(); if (b < 0) break; n++; last = (last shl 8 or b) and 0xFFFFFFFF.toInt(); if (last == 0x0D0A0D0A) break }
            val o = s.getOutputStream()
            o.write("HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n".toByteArray())
            o.flush()
            subs.add(q)
            while (!stopped) {
                val b = q.poll(2, TimeUnit.SECONDS) ?: continue
                o.write(b)
            }
        } catch (_: Exception) { } finally {
            subs.remove(q)
            try { s.close() } catch (_: Exception) { }
        }
    }

    private fun done() {
        if (Recorder.current == null) return
        Recorder.current = null; Recorder.port = 0; Recorder.channelId = -1
        try { server?.close() } catch (_: Exception) { }
        server = null
        Recorder.changed()
    }

    override fun onDestroy() { stopped = true; call?.cancel(); done(); super.onDestroy() }
}

object Recorder {
    @Volatile var current: String? = null
    /** the channel recording now (-1: none) and the device's own door to its stream (0: none) */
    @Volatile var channelId: Int = -1
    @Volatile var port: Int = 0
    /** Live TV is told when a recording starts or ends, to move its picture to / from the door */
    @Volatile var onChange: (() -> Unit)? = null
    fun changed() { try { onChange?.invoke() } catch (_: Exception) { } }
    /** the address the player uses for this channel while it records (null: the provider's own) */
    fun localFor(id: Int): String? = if (id == channelId && port > 0 && current != null) "http://127.0.0.1:$port/live.ts" else null

    fun start(ctx: Context, c: Channel, until: Long) = startUrl(ctx, Api.streamUrl(c), c.name, until, c.id)
    fun startUrl(ctx: Context, url: String, title: String, until: Long, channel: Int) {
        val i = Intent(ctx, RecordService::class.java).putExtra("url", url).putExtra("title", title).putExtra("until", until).putExtra("channel", channel)
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
    }
    fun stop(ctx: Context) = ctx.startService(Intent(ctx, RecordService::class.java).setAction("stop"))
}

/** Planned recordings start at their time by themselves, with the app closed or the TV in standby (owner, 4 Dec 2026:
 *  "record from our app with the TV off, and find the event ready when I turn it on"): an alarm of the system wakes
 *  the device a minute before, and the recording runs as before. Set again whenever the list of reminders changes and
 *  when the app starts (the system forgets alarms when the device restarts). */
object RecAlarm {
    private const val KEY = "rec_alarms"
    fun sync(ctx: Context = App.app) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val now = System.currentTimeMillis()
            val want = Reminders.all().filter { it.rec > 0 && it.rec * 1000 > now }
            // the alarms set before that are no longer wanted
            val had = (App.prefs.getStringSet(KEY, emptySet()) ?: emptySet()).mapNotNull { it.toIntOrNull() }
            val codes = want.map { code(it) }.toSet()
            for (c in had) if (c !in codes) am.cancel(pi(ctx, c, null))
            for (r in want) {
                val c = Api.byId[r.channel]
                val url = if (c != null) Api.streamUrl(c) else Api.streamUrl(Channel(r.channel, 0, r.channelName, "", "", ""))
                val at = maxOf(now + 2000, r.start * 1000 - 60_000)
                val p = pi(ctx, code(r), Intent(ctx, RecAlarmReceiver::class.java)
                    .putExtra("url", url).putExtra("title", r.channelName.ifEmpty { r.title }).putExtra("until", r.rec * 1000 + 120_000)
                    .putExtra("channel", r.channel).putExtra("start", r.start))
                if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
                else if (Build.VERSION.SDK_INT >= 23) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
                else am.setExact(AlarmManager.RTC_WAKEUP, at, p)
            }
            App.prefs.edit().putStringSet(KEY, codes.map { it.toString() }.toSet()).apply()
        } catch (e: Exception) { }
    }
    private fun code(r: Reminder) = (r.channel * 31 + r.start).toInt()
    private fun pi(ctx: Context, code: Int, i: Intent?): PendingIntent =
        PendingIntent.getBroadcast(ctx, code, i ?: Intent(ctx, RecAlarmReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

class RecAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) { RecAlarm.sync(ctx); return }
        val url = i.getStringExtra("url") ?: return
        val until = i.getLongExtra("until", 0)
        if (until <= System.currentTimeMillis()) return
        val ch = i.getIntExtra("channel", -1); val start = i.getLongExtra("start", 0)
        // the reminder is used up here (an open screen does not start the same recording again)
        Reminders.all().firstOrNull { it.channel == ch && it.start == start }?.let { Reminders.remove(it) }
        if (Recorder.current != null) return
        try { Recorder.startUrl(ctx, url, i.getStringExtra("title") ?: "Recording", until, ch) } catch (e: Exception) { }
    }
}

object Recordings {
    /** a USB stick when one is plugged in, else the device's own storage */
    fun dir(ctx: Context): File {
        val ext = ctx.getExternalFilesDirs(android.os.Environment.DIRECTORY_MOVIES).filterNotNull()
        val usb = ext.drop(1).firstOrNull { it.canWrite() }
        return (usb ?: ext.firstOrNull() ?: File(ctx.filesDir, "rec")).also { it.mkdirs() }
    }
    fun all(ctx: Context): List<File> =
        ctx.getExternalFilesDirs(android.os.Environment.DIRECTORY_MOVIES).filterNotNull().flatMap { it.listFiles()?.toList() ?: emptyList() }
            .filter { it.name.endsWith(".ts") }.sortedByDescending { it.lastModified() }
    fun free(ctx: Context): Long = dir(ctx).usableSpace
}
