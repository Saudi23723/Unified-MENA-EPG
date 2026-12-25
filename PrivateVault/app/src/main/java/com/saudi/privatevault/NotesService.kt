package com.saudi.privatevault

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Keeps the study notes being made while another app is open or the screen is off. */
class NotesService : Service() {
    companion object {
        private const val CHANNEL = "notes"
        fun start(ctx: Context) { try { ctx.startForegroundService(Intent(ctx, NotesService::class.java)) } catch (e: Exception) { } }
    }

    private var worker: Thread? = null
    private var wake: PowerManager.WakeLock? = null
    override fun onBind(intent: Intent?): IBinder? = null

    private fun note(title: String, text: String, pct: Int, going: Boolean): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Study notes", NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.mipmap.ic_launcher).setContentTitle(title).setContentText(text).setOnlyAlertOnce(true).setOngoing(going).setAutoCancel(!going)
            .setContentIntent(PendingIntent.getActivity(this, 3, Intent(this, NotesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
            .apply { if (going) setProgress(100, pct, pct == 0) }.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val n = note("Study notes", "Starting", 0, true)
            if (Build.VERSION.SDK_INT >= 29) startForeground(9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(9, n)
        } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        if (worker?.isAlive == true) return START_NOT_STICKY
        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vault:notes").apply { acquire(6 * 3600_000L) }
        worker = Thread {
            val nm = getSystemService(NotificationManager::class.java); var last = ""
            VideoNotes.work(applicationContext) {
                val j = VideoNotes.jobs.firstOrNull { it.state == VideoNotes.State.RUN }
                if (j != null) { val s = "${j.step}|${j.pct}"; if (s != last) { last = s; nm.notify(9, note(VideoNotes.title(j.name), j.step, j.pct, true)) } }
            }
            val done = VideoNotes.jobs.count { it.state == VideoNotes.State.DONE }; val bad = VideoNotes.jobs.firstOrNull { it.state == VideoNotes.State.FAIL }
            stopForeground(STOP_FOREGROUND_REMOVE)
            if (!VideoNotes.stop || bad != null) nm.notify(10, note(if (bad != null) "Study notes stopped" else "Study notes are ready", bad?.step ?: PrepUi.s(done, "PDF") + " in your files", 0, false))
            stopSelf()
        }.apply { start() }
        return START_NOT_STICKY
    }

    /** Android gives this kind of work six hours a day; what is done is kept, and the rest waits. */
    override fun onTimeout(startId: Int, fgsType: Int) { VideoNotes.stop = true; stopSelf() }

    override fun onDestroy() { VideoNotes.stop = true; try { wake?.takeIf { it.isHeld }?.release() } catch (e: Exception) { }; super.onDestroy() }
}
