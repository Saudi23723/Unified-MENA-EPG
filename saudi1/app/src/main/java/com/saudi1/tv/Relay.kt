package com.saudi1.tv

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor

/** Through our own server (owner, 17 Dec 2026: "I choose on the admin site which device goes through the server").
 *  When the admin site switches a device on, every picture the player asks for (live channels, films, episodes,
 *  HLS parts) goes to the relay server, which fetches it from the provider and passes it straight on. Nothing else
 *  of the app goes there: guides, lists and the admin site stay as they are. Off = exactly as before. */
object Relay {
    /** the relay's address from the admin site ("" = off) */
    @Volatile var base: String = App.prefs.getString("relay_base", "") ?: ""
        set(v) { field = v; App.prefs.edit().putString("relay_base", v).apply() }
    val on get() = base.isNotBlank()

    private fun b64(s: String) = android.util.Base64.encodeToString(s.toByteArray(), android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)

    /** the player's own connection only */
    val interceptor = Interceptor { chain ->
        val req = chain.request()
        val b = base.toHttpUrlOrNull()
        val code = Device.code
        if (b == null || code.isBlank() || req.url.host == b.host) return@Interceptor chain.proceed(req)
        val u = req.url.toString()
        val name = req.url.pathSegments.lastOrNull()?.takeIf { it.isNotBlank() } ?: "s"
        val to = b.newBuilder().addPathSegment("s").addPathSegment(code).addPathSegment(b64(u)).addPathSegment(name).build()
        // the server could not get it (a provider that refuses server addresses answers 511): this picture comes
        // straight from the provider as before, and for the next 10 minutes everything does (17 Dec 2026)
        if (System.currentTimeMillis() < offUntil) return@Interceptor chain.proceed(req)
        val r = try { chain.proceed(req.newBuilder().url(to).build()) } catch (e: java.io.IOException) { null }
        if (r != null && r.code < 400) return@Interceptor r
        r?.close()
        offUntil = System.currentTimeMillis() + 10 * 60_000L
        android.util.Log.w("SAUDI", "relay: ${r?.code ?: "no answer"}, straight from the provider")
        chain.proceed(req)
    }
    @Volatile private var offUntil = 0L
}
