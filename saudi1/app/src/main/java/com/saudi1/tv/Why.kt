package com.saudi1.tv

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** A channel or a film that does not start (owner, 29 Dec 2026: "is this from you or from the provider?"; the same as on the
 *  Samsung): the app looks for the reason itself, writes it on the picture in plain words, and tries again by itself: three
 *  times, each a little later (a provider that is asked too often shuts the door). OK, or a tap, tries at once. */
class Why(private val a: BaseActivity) {
    private companion object { val WAIT = intArrayOf(10, 20, 40) }

    /** what stands on the picture */
    val box = TextView(a).apply {
        val d = resources.displayMetrics.density
        gravity = Gravity.CENTER; setTextColor(0xFFFFFFFF.toInt()); textSize = 22f; setLineSpacing(0f, 1.2f); visibility = View.GONE
        setPadding((40 * d).toInt(), (20 * d).toInt(), (40 * d).toInt(), (20 * d).toInt()); isFocusable = false
        setOnClickListener { now() }
    }
    private var turn = 0            // how often this channel / film was given up already
    private var left = 0
    private var auto = false
    private var live = false
    private var line = ""
    private var word = ""
    private var job: Job? = null
    private var again: (() -> Unit)? = null
    val on get() = again != null
    /** nothing was given up yet since the last picture: the first time is told to the admin site, the next ones are not */
    val first get() = turn == 0
    private val here = if (a.isTouch) "this device" else "this TV"

    /** the message goes (the count of the tries stays) */
    fun off() { job?.cancel(); job = null; again = null; box.visibility = View.GONE; box.isClickable = false }
    /** a picture came, or something else was chosen: nothing is counted any more */
    fun clear() { if (on || turn > 0) { off(); turn = 0 } }
    /** OK: at once; false = there is no message */
    fun now(): Boolean { val g = again ?: return false; off(); g(); return true }

    /** [e] what the player said; [own] an address that is not the provider's (the listing screens) */
    fun start(e: PlaybackException, live: Boolean, own: Boolean, go: () -> Unit) {
        off(); this.live = live; again = go; line = ""; word = short(e)
        val n = turn++
        auto = n < WAIT.size; left = WAIT.getOrElse(n) { 0 }
        draw(); box.visibility = View.VISIBLE; box.isClickable = true
        job = a.lifecycleScope.launch {
            delay(1500)         // the place at the provider is given back first
            val (text, more) = withContext(Dispatchers.IO) { try { reason(e, live, own) } catch (x: Throwable) { Pair("", true) } }
            line = text.ifEmpty { if (live) "This channel did not start" else "This video did not start" }
            if (!more) auto = false
            draw()
            while (auto) {
                delay(1000)
                if (!a.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) continue
                if (--left <= 0) { job = null; now(); return@launch }
                draw()
            }
        }
    }

    private fun draw() {
        val s = SpannableStringBuilder()
        fun put(t: String, size: Float, color: Int, bold: Boolean = false) {
            if (s.isNotEmpty()) s.append("\n")
            val from = s.length; s.append(t)
            s.setSpan(RelativeSizeSpan(size), from, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.setSpan(ForegroundColorSpan(color), from, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (bold) s.setSpan(StyleSpan(Typeface.BOLD), from, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        put(line.ifEmpty { if (live) "This channel did not start" else "This video did not start" }, 1f, 0xFFFFFFFF.toInt(), true)
        val key = if (a.isTouch) "Tap" else "OK"
        put(when { line.isEmpty() -> "Looking for the reason…"; auto -> "Trying again in $left s   ·   $key = now"; else -> "$key = try again" }, 0.78f, 0xFFD5DAE3.toInt())
        if (word.isNotEmpty()) put(word, 0.55f, 0xFF8C95A5.toInt())
        box.text = s
    }

    private fun chain(e: Throwable) = generateSequence(e) { it.cause }.take(8)
    private fun code(e: Throwable) = chain(e).filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode ?: 0
    /** the player's own word, small under the reason: "HTTP 502", "timeout" ... */
    private fun short(e: PlaybackException): String = code(e).let { if (it > 0) "HTTP $it" else e.errorCodeName.removePrefix("ERROR_CODE_").replace('_', ' ').lowercase() }

    private fun http(ms: Long) = App.http.newBuilder().callTimeout(ms, TimeUnit.MILLISECONDS).build()
    private fun answers(u: String, ms: Long): Boolean = try { http(ms).newCall(Request.Builder().url(u).build()).execute().use { true } } catch (e: Exception) { false }

    /** the reason, and whether trying again could change anything */
    private fun reason(e: PlaybackException, live: Boolean, own: Boolean): Pair<String, Boolean> {
        val code = code(e)
        fun net(t: String) = Pair(if (code > 0 || answers(Device.SITE + "/api/epg-ask", 7000)) t else "No internet on $here", true)
        if (own) return if (code > 0) Pair("This channel sends nothing right now", true) else net("This channel is not answering")
        // the file itself is what the device cannot read: the provider did its part
        val file = e.errorCode in 3000..5999
        // where the provider is, as far as this device knows it; then the account as the provider itself has it
        val base = NewGroups.origin() ?: Vod.direct()
        val i = base?.let { account(it) }
        if (i == null && base != null && code == 0 && !file) return net("The provider is not answering")
        if (i != null) {
            val s = i.optString("status").ifEmpty { "Active" }; val ends = i.optString("exp_date").toLongOrNull() ?: 0L
            val most = i.optString("max_connections").toIntOrNull() ?: 0; val used = i.optString("active_cons").toIntOrNull() ?: 0
            val good = s.equals("Active", true)
            if (i.optString("auth") == "0") return Pair("The provider does not accept this login", false)
            if (!good || ends > 0 && ends * 1000 < System.currentTimeMillis()) return Pair("The provider says: this login is " + if (good) "expired" else s.lowercase(), false)
            if (most > 0 && used >= most) return Pair("This login is in use on another device  ($used\u00A0of\u00A0$most)", true)
        }
        return when {
            code == 404 || code == 410 -> if (live) Pair("This channel is off at the provider right now", true) else Pair("The provider does not have this video any more", false)
            code >= 500 -> Pair("The provider’s video server is down  ($code)", true)
            code >= 300 -> Pair("The provider refused this ${if (live) "channel" else "video"}  ($code)", true)
            file -> unread(live)
            else -> net("The provider’s video server is not answering")
        }
    }
    private fun unread(live: Boolean) = if (live) Pair("The provider sends no picture on this channel right now", true)
        else Pair("${here.replaceFirstChar { it.uppercase() }} cannot play this file", false)

    /** null = no answer */
    private fun account(base: String): JSONObject? = try {
        val enc = { t: String -> java.net.URLEncoder.encode(t, "UTF-8") }
        http(9000).newCall(Request.Builder().url("$base/player_api.php?username=${enc(Prefs.user)}&password=${enc(Prefs.pass)}").build()).execute().use { r ->
            if (!r.isSuccessful) null else JSONObject(r.body!!.string()).optJSONObject("user_info") }
    } catch (e: Exception) { null }
}
