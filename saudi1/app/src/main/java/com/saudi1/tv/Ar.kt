package com.saudi1.tv

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.widget.EditText
import android.widget.TextView
import org.json.JSONObject
import java.io.File

/** The whole app in Arabic (owner, 30 Dec 2026, as on the Samsung since 1.18). The screens go on writing English; whatever a
 *  window is about to draw is put in Arabic first (Words), so no screen had to change and English stays exactly as it was. Names of
 *  channels, films, programmes and people are never touched ([raw]). Only when it is chosen in Settings: else nothing here runs. */
object Ar {
    @Volatile var on = false
        private set
    @Volatile private var words: Words? = null
    private fun file() = File(App.app.filesDir, "ar.json")

    fun start() { on = App.raw.getString("ui_lang", "") == "ar"; if (on) { load(); newest() } }
    /** the other language; the screens draw themselves again (Home and Settings look at [on]) */
    fun flip() { on = !on; App.raw.edit().putString("ui_lang", if (on) "ar" else "en").apply(); People.again(); if (on) { load(); newest() } }

    private fun parse(t: String): Words? = try {
        val o = JSONObject(t); val m = o.getJSONObject("map"); val p = o.getJSONArray("pat"); val map = HashMap<String, String>()
        for (k in m.keys()) map[k] = m.getString(k)
        Words(map, (0 until p.length()).map { p.getJSONArray(it) }.map { it.getString(0) to it.getString(1) }).takeIf { it.size > 200 }
    } catch (e: Exception) { null }
    private fun load() {
        if (words != null) return
        // the words that came with the app; newer ones from the repository when the device has them
        val own = try { App.app.resources.openRawResource(R.raw.ar).use { it.readBytes().toString(Charsets.UTF_8) } } catch (e: Exception) { "" }
        val f = file(); val kept = try { if (f.isFile && App.raw.getInt("ar_ver", 0) == BuildConfig.VERSION_CODE) f.readText() else "" } catch (e: Exception) { "" }
        words = (if (kept.isNotEmpty()) parse(kept) else null) ?: parse(own)
        // only in the tests: what a screen still says in English goes to the log
        if (App.raw.getBoolean("ar_miss", false)) words?.miss = object : LinkedHashSet<String>() { override fun add(element: String) = super.add(element).also { if (it) android.util.Log.w("SAUDI", "ar miss: " + element.replace('\n', ' ')) } }
    }
    private fun newest() {
        if (System.currentTimeMillis() - App.raw.getLong("ar_at", 0) < 86400_000L) return
        Thread {
            try {
                val t = App.http.newCall(okhttp3.Request.Builder().url("https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/ios/ar.json").build()).execute().use { if (it.isSuccessful) it.body!!.string() else "" }
                val w = parse(t) ?: return@Thread
                file().writeText(t); App.raw.edit().putLong("ar_at", System.currentTimeMillis()).putInt("ar_ver", BuildConfig.VERSION_CODE).apply(); words = w
            } catch (e: Exception) { }
        }.start()
    }

    fun tr(t: String): String = if (!on) t else words?.tr(t) ?: t

    /** a window that is open now: what is written in it, now and later, comes in Arabic */
    fun watch(w: Window?) {
        val root = w?.decorView ?: return
        if (!on || root.getTag(R.id.ar_watch) != null) return
        root.setTag(R.id.ar_watch, true)
        // the frame before the Arabic is never shown: it is drawn once more, twice at the most (a screen that goes on writing
        // is drawn as it is)
        var again = 0
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!on) return true
                val changed = try { walk(root) } catch (e: Exception) { false }
                if (changed && again < 2) { again++; return false }
                again = 0; return true
            }
        })
    }

    private fun walk(v: View): Boolean {
        if (v.visibility != View.VISIBLE) return false
        if (v.getTag(R.id.raw) != null || v.tag == "raw") { if (v is TextView && v.getTag(R.id.ar_dir) != null) back(v); return false }
        if (v is TextView) return text(v)
        if (v !is ViewGroup) return false
        var any = false
        for (i in 0 until v.childCount) if (walk(v.getChildAt(i))) any = true
        return any
    }

    private fun text(v: TextView): Boolean {
        if (v is EditText) {        // what is typed is the viewer's; only the grey text inside is the app's
            val h = v.hint?.toString() ?: return false; val q = tr(h); if (q == h) return false
            v.hint = q; return true
        }
        val t = v.text ?: return false
        if (v.getTag(R.id.ar_seen) === t) return false
        // a text with colours of its own (the name of the app) stays; a plain one written into such a place does not
        if (t is android.text.Spanned && t.getSpans(0, t.length, Any::class.java).any { it is android.text.style.CharacterStyle }) { v.setTag(R.id.ar_seen, t); return false }
        val s = t.toString(); val q = tr(s)
        if (q == s) { back(v); v.setTag(R.id.ar_seen, v.text); return false }
        // an Arabic line runs from the right, and stands on the side where the English one stood. The app does not turn its
        // screens round (supportsRtl is off, or a device in Arabic would mirror them), and Android then takes no direction
        // from us: it goes by the first letter, so a line that begins with a Latin word ("OK على مجموعة") gets a mark in front,
        // and the side is a fixed one. Rows of a list ([side]) stay on the right,
        // as the provider's own Arabic groups under them do
        if (v.getTag(R.id.ar_dir) == null) v.setTag(R.id.ar_dir, v.gravity)
        val g = v.gravity; val m = Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK
        if (v.getTag(R.id.ar_side) == null) { if (g and m == Gravity.START) v.gravity = (g and m.inv()) or Gravity.LEFT else if (g and m == Gravity.END) v.gravity = (g and m.inv()) or Gravity.RIGHT }
        v.text = if ('\n' in q) q.split('\n').joinToString("\n") { mark(it) } else mark(q); v.setTag(R.id.ar_seen, v.text)
        // measured again for its own width: a label as wide as its column kept the room of the shorter English one ("دليل البرا…")
        v.requestLayout()
        return true
    }
    private fun back(v: TextView) { (v.getTag(R.id.ar_dir) as? Int)?.let { v.gravity = it; v.setTag(R.id.ar_dir, null) } }
    private fun mark(t: String): String {
        for (c in t) when (Character.getDirectionality(c)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return t
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return "\u200F" + t
        }
        return t
    }
}

/** a name (a channel, a film, a programme, a person): never put in Arabic */
fun <T : View> T.raw(on: Boolean = true): T { setTag(R.id.raw, if (on) true else null); return this }

/** a row of a list: an Arabic line stands on the right there, as Arabic names do */
fun <T : View> T.side(): T { setTag(R.id.ar_side, true); return this }

/** the short messages at the bottom, in the viewer's language */
object Toasts {
    fun makeText(c: Context, t: CharSequence, d: Int): android.widget.Toast = android.widget.Toast.makeText(c, Ar.tr(t.toString()), d)
}

/** every question the app asks (AlertDialog), in the viewer's language */
class Dlg(c: Context) : androidx.appcompat.app.AlertDialog.Builder(c) {
    override fun show(): androidx.appcompat.app.AlertDialog = super.show().also { Ar.watch(it.window) }
}
