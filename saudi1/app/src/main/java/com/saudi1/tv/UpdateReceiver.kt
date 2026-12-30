package com.saudi1.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

/** The answer of Android's install session (Updater.session): the "Install?" question is shown, and when the session
 *  fails for any reason but the viewer saying no, the old installer is opened with the same file. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        // the update by itself (Updater.putIn): nobody is in the app, so nothing may come up on the screen here
        val alone = i.getIntExtra("alone", 0)
        if (alone > 0) {
            if (st != PackageInstaller.STATUS_SUCCESS) { android.util.Log.w("SAUDI", "update by itself: $st ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}"); Updater.refused(alone, i.getIntExtra("session", -1)) }
            return
        }
        try {
            when (st) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> { }
                else -> {
                    android.util.Log.w("SAUDI", "install session $st: ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                    val f = i.getStringExtra("apk")?.let { java.io.File(it) }
                    if (f != null && f.isFile) Updater.view(c, f)
                }
            }
        } catch (e: Exception) { android.util.Log.w("SAUDI", "install answer: $e") }
    }
}
