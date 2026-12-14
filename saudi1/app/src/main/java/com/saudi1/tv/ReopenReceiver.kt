package com.saudi1.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Right after the app is updated, open it again (owner, 2 Dec 2026: the update closed the app and left the TV's home
 *  screen). Android closes an app to update it; some Android versions (10 and later) may still refuse to let an app open
 *  itself from the background, then it simply stays closed as before. */
class ReopenReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!App.prefs.getBoolean("reopen_after_update", false)) return
        App.prefs.edit().putBoolean("reopen_after_update", false).apply()
        try {
            c.startActivity(Intent(c, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        } catch (e: Exception) { }
    }
}
