package com.saudi1.tv

import android.content.Intent
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/** Updates (owner, 25 Nov 2026: "tell the customer by itself when a new version is out"). Settings › Check for update
 *  as before, and the Home screen checks by itself (at most every 6 hours) and offers the new version:
 *  Update now / Later (Later = asked again the next day). */
object Updater {
    private const val BASE = "https://github.com/Saudi23723/Unified-MENA-EPG/releases/download/saudi1/"

    /** newest build number on the release; -1 = could not check */
    suspend fun newest(): Int = withContext(Dispatchers.IO) {
        try {
            App.http.newCall(Request.Builder().url(BASE + "version.txt?t=" + System.currentTimeMillis() / 60000).build()).execute()
                .use { it.body!!.string().trim().substringAfter("build ").toIntOrNull() ?: 0 }
        } catch (e: Exception) { -1 }
    }

    @Volatile private var busy = false

    /** download the newest app and hand it to Android's installer. One press is enough (owner, 26 Nov 2026: "it says
     *  Downloading and nothing happens, I have to press again"): the download shows its progress and keeps the screen,
     *  a second press while it runs does nothing, a version already downloaded is not downloaded again, and the
     *  installer opens as soon as the screen is in front (Android refuses it from behind). */
    fun install(a: AppCompatActivity, build: Int) {
        if (busy) return
        busy = true
        val f = File(a.cacheDir, "update_$build.apk")
        val bar = android.widget.ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = true }
        val msg = android.widget.TextView(a).apply { text = "Downloading…"; textSize = 16f }
        val box = android.widget.LinearLayout(a).apply {
            orientation = android.widget.LinearLayout.VERTICAL; val p = (24 * a.resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, 0); addView(msg); addView(bar)
        }
        val dlg = AlertDialog.Builder(a).setTitle("Version 1.0.$build").setView(box).setCancelable(false).show()
        a.lifecycleScope.launch {
            try {
                // the file is checked before the installer sees it: a copy cut short on the way gave "There was a
                // problem parsing the package" on a customer's device (owner, 1 Dec 2026); a bad copy is fetched again
                fun good() = f.isFile && try {
                    @Suppress("DEPRECATION") val pi = a.packageManager.getPackageArchiveInfo(f.path, 0)
                    pi != null && pi.packageName == a.packageName
                } catch (e: Exception) { false }
                val ok = withContext(Dispatchers.IO) {
                    val done = App.prefs.getLong("upd_len_$build", -1)
                    if (f.isFile && f.length() == done && done > 0 && good()) return@withContext true
                    var tries = 0; var res = false
                    while (tries++ < 3 && !res) res = fetch(a, f, bar, msg, build) && good()
                    if (!res) f.delete()
                    res
                }
                try { dlg.dismiss() } catch (e: Exception) { }
                if (!ok) { android.widget.Toast.makeText(a, "Download failed — check the internet and try again", android.widget.Toast.LENGTH_LONG).show(); return@launch }
                // Android's own install session first: the app hands the bytes over itself, so an installer that
                // cannot read the file from the app (a TCL TV gave "There was a problem parsing the package", owner,
                // 1 Dec 2026) is never asked to; the old way stays as the fallback
                a.lifecycle.withResumed { if (!session(a, f)) view(a, f) }
            } finally { busy = false; try { dlg.dismiss() } catch (e: Exception) { } }
        }
    }

    fun view(c: android.content.Context, f: File) {
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", f)
        c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun session(a: AppCompatActivity, f: File): Boolean = try {
        val pi = a.packageManager.packageInstaller
        // the app opens itself again once the new version is in (ReopenReceiver); written now, before Android closes it
        App.prefs.edit().putBoolean("reopen_after_update", true).commit()
        val params = android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setSize(f.length())
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("base.apk", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            val back = Intent(a, UpdateReceiver::class.java).putExtra("apk", f.path)
            val fl = android.app.PendingIntent.FLAG_UPDATE_CURRENT or (if (android.os.Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0)
            s.commit(android.app.PendingIntent.getBroadcast(a, id, back, fl).intentSender)
        }
        true
    } catch (e: Exception) { android.util.Log.w("SAUDI", "install session: $e"); false }

    private suspend fun fetch(a: AppCompatActivity, f: File, bar: android.widget.ProgressBar, msg: android.widget.TextView, build: Int): Boolean {
        return withContext(Dispatchers.IO) {
                    a.cacheDir.listFiles()?.filter { it.name.startsWith("update") && it.name.endsWith(".apk") }?.forEach { it.delete() }
                    try {
                        App.http.newCall(Request.Builder().url(BASE + "SAUDI1.apk").build()).execute().use { r ->
                            if (!r.isSuccessful) return@use false
                            val body = r.body!!; val total = body.contentLength()
                            var got = 0L; var shown = -1
                            f.outputStream().use { o -> body.byteStream().use { i ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = i.read(buf); if (n < 0) break
                                    o.write(buf, 0, n); got += n
                                    val pc = if (total > 0) (got * 100 / total).toInt() else -1
                                    if (pc != shown) { shown = pc; withContext(Dispatchers.Main) {
                                        if (pc >= 0) { bar.isIndeterminate = false; bar.progress = pc; msg.text = "Downloading…  $pc%" }
                                        else msg.text = "Downloading…  ${got / 1048576} MB"
                                    } }
                                }
                            } }
                            if (total > 0 && got != total) false
                            else { App.prefs.edit().putLong("upd_len_$build", f.length()).apply(); true }
                        }
                    } catch (e: Exception) { false }
        }
    }

    // ---- by itself (owner, 29 Dec 2026: "the update comes by itself when you open the app", as on the Samsung). Android 12
    // and newer lets an app put its own new version in without a question (setRequireUserAction). It is fetched while
    // the app is open and put in once the viewer has left the app, because Android closes an app to update it: nothing he
    // watches, records or downloads is ever cut, and the next time he opens the app it is the new one. Everywhere else (an
    // older Android, a device that still wants its question, mobile data) the question on Home stays as it always was.
    val canAlone get() = android.os.Build.VERSION.SDK_INT >= 31
    var auto: Boolean
        get() = App.prefs.getBoolean("auto_update", true)
        set(v) = App.prefs.edit().putBoolean("auto_update", v).apply()
    @Volatile private var looked = 0L
    @Volatile private var fetching = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private fun alone(a: AppCompatActivity, n: Int): Boolean {
        if (!canAlone || !auto || App.prefs.getInt("upd_asks", 0) == n || !App.app.packageManager.canRequestPackageInstalls()) return false
        val cm = a.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        return !(a.isTouch && cm?.isActiveNetworkMetered == true)      // a phone on mobile data is asked first
    }

    /** the newest version written into Android's own install session, ready to be put in */
    private fun fetchAlone(n: Int) {
        if (fetching || busy || waits() == n) return
        fetching = true
        Thread({
            try {
                val f = File(App.app.cacheDir, "update_$n.apk")
                @Suppress("DEPRECATION") fun good() = f.isFile && try { App.app.packageManager.getPackageArchiveInfo(f.path, 0).let { it != null && it.packageName == App.app.packageName && it.versionCode == n } } catch (e: Exception) { false }
                var tries = 0
                while (!good() && tries++ < 3) try {
                    App.http.newCall(Request.Builder().url(BASE + "SAUDI1.apk?n=$n").build()).execute().use { r ->
                        if (r.isSuccessful) f.outputStream().use { o -> r.body!!.byteStream().use { i -> gently(i, o) } } }
                } catch (e: Exception) { android.util.Log.w("SAUDI", "update by itself, download: $e") }
                if (!good()) { f.delete(); return@Thread }
                val pi = App.app.packageManager.packageInstaller
                pi.mySessions.forEach { try { pi.abandonSession(it.sessionId) } catch (e: Exception) { } }
                val params = android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setSize(f.length()); params.setAppPackageName(App.app.packageName)
                if (android.os.Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(android.content.pm.PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                val id = pi.createSession(params)
                pi.openSession(id).use { s -> s.openWrite("base.apk", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) } }
                App.prefs.edit().putInt("upd_session", id).putInt("upd_waits", n).commit()
                f.delete()
                android.util.Log.w("SAUDI", "update by itself: 1.0.$n is ready, put in when the app is left")
                main.post { if (BaseActivity.away) left() }
            } catch (e: Throwable) { android.util.Log.w("SAUDI", "update by itself: $e") } finally { fetching = false }
        }, "update").start()
    }
    /** while something plays, about 2 Mbit/s of the line and no more: the picture never waits for the update */
    private fun gently(i: java.io.InputStream, o: java.io.OutputStream) {
        val buf = ByteArray(32 * 1024)
        while (true) { val n = i.read(buf); if (n < 0) break; o.write(buf, 0, n); if (BaseActivity.watching) Thread.sleep(120) }
    }
    /** the version that waits in its session; 0 = none */
    private fun waits(): Int {
        val n = App.prefs.getInt("upd_waits", 0); if (n <= BuildConfig.VERSION_CODE) return 0
        return if (try { App.app.packageManager.packageInstaller.getSessionInfo(App.prefs.getInt("upd_session", -1)) != null } catch (e: Exception) { false }) n else 0
    }

    /** the last screen of the app went away / one is back (BaseActivity) */
    private val go = Runnable { putIn() }
    fun left() { main.removeCallbacks(go); if (canAlone && auto && App.prefs.getInt("upd_waits", 0) > BuildConfig.VERSION_CODE) main.postDelayed(go, 4000) }
    fun back() { main.removeCallbacks(go) }

    private fun putIn() {
        val soon = System.currentTimeMillis() / 1000 + 180
        if (!BaseActivity.away || Recorder.current != null || Downloads.active != null || Vpn.up || Reminders.all().any { it.rec > 0 && it.start < soon }) return
        val n = waits(); if (n == 0) return
        try {
            val id = App.prefs.getInt("upd_session", -1)
            // the app is not opened again by itself: the viewer is somewhere else by now
            App.prefs.edit().putBoolean("reopen_after_update", false).putInt("upd_was", BuildConfig.VERSION_CODE).commit()
            val back = Intent(App.app, UpdateReceiver::class.java).putExtra("alone", n).putExtra("session", id)
            val fl = android.app.PendingIntent.FLAG_UPDATE_CURRENT or (if (android.os.Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0)
            App.app.packageManager.packageInstaller.openSession(id).use { it.commit(android.app.PendingIntent.getBroadcast(App.app, id, back, fl).intentSender) }
        } catch (e: Exception) { android.util.Log.w("SAUDI", "update by itself, putting in: $e"); refused(n, -1) }
    }
    /** this device wants its question after all: it is asked on Home the next time, as before */
    fun refused(n: Int, session: Int) {
        App.prefs.edit().putInt("upd_asks", n).remove("upd_waits").remove("upd_was").commit()
        if (session >= 0) try { App.app.packageManager.packageInstaller.abandonSession(session) } catch (e: Exception) { }
    }

    /** Home screen: a quiet check; a newer version = a small question */
    /** asked once each time the app is opened (owner, 22 Dec 2026: "show the update as soon as I open the app") */
    @Volatile private var askedThisRun = false
    fun offer(a: AppCompatActivity) {
        val p = App.prefs; val now = System.currentTimeMillis()
        val was = p.getInt("upd_was", 0)
        if (was > 0) {
            p.edit().remove("upd_was").apply()
            if (was < BuildConfig.VERSION_CODE) { p.edit().remove("upd_waits").remove("upd_session").apply()
                android.widget.Toast.makeText(a, "SAUDI.TV is up to date  ·  1.0.${BuildConfig.VERSION_CODE}", android.widget.Toast.LENGTH_LONG).show() }
        }
        // the question comes once each run of the app; the update by itself looks again every half hour the app is opened
        val quiet = askedThisRun
        if (quiet && (!canAlone || !auto || now - looked < 30 * 60_000L)) return
        looked = now
        a.lifecycleScope.launch {
            val n = newest()
            if (n < 0) return@launch
            p.edit().putLong("upd_checked", now).apply()
            if (n <= BuildConfig.VERSION_CODE) { askedThisRun = true; return@launch }
            if (alone(a, n)) { askedThisRun = true; fetchAlone(n); return@launch }
            if (quiet) return@launch
            // only on Home in front, never over the welcome or another screen
            if (a.isFinishing || a.isDestroyed || !a.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                p.edit().putLong("upd_checked", 0).apply(); return@launch }
            askedThisRun = true
            AlertDialog.Builder(a).setTitle("New version 1.0.$n")
                .setMessage("A new version of SAUDI.TV is ready.")
                // the download and the installer run from Settings, in front (from Home, Android blocked the
                // installer when Home had gone behind another screen: "Update now" did nothing, 26 Nov 2026)
                .setPositiveButton("Update now") { _, _ -> a.startActivity(Intent(a, SettingsActivity::class.java).putExtra("update_now", true)) }
                .setNegativeButton("Later") { _, _ -> p.edit().putInt("upd_later", n).putLong("upd_later_at", System.currentTimeMillis()).apply() }
                .show()
        }
    }
}
