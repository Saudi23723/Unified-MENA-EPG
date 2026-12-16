package com.saudi.privatevault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The card's picture, painted by Gemini's image model from the illustrator's brief the card carries:
 * a real illustration (people, aircraft, weather, charts, cockpits, in depth and light), not lines
 * drawn by the app. Kept on the phone, one file per brief, so it is painted once.
 */
object CardArt {
    private const val FMT = "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent"
    /** The best painter first; the quicker one when that is not open to the key. */
    private val MODELS = listOf("gemini-2.5-flash-image", "gemini-2.5-flash-image-preview", "gemini-3-pro-image-preview", "gemini-2.0-flash-preview-image-generation")
    @Volatile var lastProblem = ""

    private const val STYLE = "Create ONE professional aviation textbook illustration, 16:9 landscape. Style: polished, semi-realistic " +
        "3D-rendered illustration with depth, soft lighting and shadows, rich but clean colours, like the best modern flight-training " +
        "manuals and Jeppesen / FAA handbook art — never a childish doodle, never clip-art. Every technical detail must be correct " +
        "for real aviation (real aircraft shapes, real instrument faces and readings, real FAA marking and sign colours, real chart " +
        "symbols, real weather physics). Composition: one clear focal subject that teaches the idea at a glance, generous space, " +
        "nothing cluttered. TEXT: only the labels listed in the brief, spelled EXACTLY as given, in a large clean sans-serif font, " +
        "each with a thin leader line to what it names; no other words, no title, no watermark. If the brief lists no labels, put no text " +
        "at all.\n\nTHE BRIEF:\n"

    private fun dir(ctx: Context) = File(ctx.filesDir, "card_art").apply { mkdirs() }

    private fun nameOf(brief: String): String {
        val h = MessageDigest.getInstance("SHA-1").digest(brief.toByteArray()).joinToString("") { "%02x".format(it) }
        return h.take(24) + ".png"
    }

    /** The card's painted picture on the phone, if it has been painted. */
    fun file(ctx: Context, card: JSONObject): File? {
        val n = card.optString("img"); if (n.isBlank()) return null
        return File(dir(ctx), n).takeIf { it.exists() && it.length() > 0 }
    }

    fun brief(card: JSONObject) = card.optString("art").trim()

    /** Paints the card's picture now (not on the main thread); true when the card has one afterwards. */
    fun paint(ctx: Context, card: JSONObject, again: Boolean = false): Boolean {
        val brief = brief(card); if (brief.isEmpty()) return false
        val name = nameOf(brief + if (again) "#" + System.currentTimeMillis() else "")
        val f = File(dir(ctx), name)
        if (f.exists() && f.length() > 0 && !again) { card.put("img", name); return true }
        val bytes = ask(ctx, STYLE + brief) ?: return false
        f.writeBytes(bytes)
        card.put("img", name)
        return true
    }

    /** The picture for this brief, painted elsewhere (in the background): taken on by this card. */
    fun adopt(ctx: Context, card: JSONObject): Boolean {
        val b = brief(card); if (b.isEmpty()) return false
        val n = nameOf(b)
        if (File(dir(ctx), n).let { it.exists() && it.length() > 0 }) { card.put("img", n); return true }
        return false
    }

    private val main = Handler(Looper.getMainLooper())
    /** Briefs being painted now, with who is waiting for each. */
    private val busy = HashMap<String, MutableList<(Boolean) -> Unit>>()

    fun painting(card: JSONObject) = synchronized(busy) { busy.containsKey(brief(card)) }

    /** Paints the card's picture in the background; [done] is told on the main thread. One painting per brief at a time. */
    fun paintAsync(ctx: Context, card: JSONObject, again: Boolean = false, done: (Boolean) -> Unit) {
        val b = brief(card); if (b.isEmpty()) { done(false); return }
        synchronized(busy) { busy[b]?.let { it.add(done); return }; busy[b] = mutableListOf(done) }
        Thread {
            val ok = try { paint(ctx, card, again) } catch (e: Exception) { false }
            val waiting = synchronized(busy) { busy.remove(b) } ?: mutableListOf()
            main.post { for (w in waiting) w(ok) }
        }.start()
    }

    /** Every card of a deck painted that is not yet (not on the main thread). */
    fun paintAll(ctx: Context, deck: JSONObject) {
        val cards = deck.optJSONArray("cards") ?: return
        // Three at a time, so a deck is ready in the time of a couple of pictures.
        val pool = java.util.concurrent.Executors.newFixedThreadPool(3)
        for (i in 0 until cards.length()) {
            val c = cards.optJSONObject(i) ?: continue
            if (file(ctx, c) != null || adopt(ctx, c)) continue
            val b = brief(c); if (b.isEmpty()) continue
            // Taken only when no one else is painting this brief already.
            val mine = synchronized(busy) { if (busy.containsKey(b)) false else { busy[b] = mutableListOf(); true } }
            if (!mine) continue
            pool.execute {
                val ok = try { paint(ctx, c) } catch (e: Exception) { false }
                val waiting = synchronized(busy) { busy.remove(b) } ?: mutableListOf()
                main.post { for (w in waiting) w(ok) }
            }
        }
        pool.shutdown()
        try { pool.awaitTermination(10, java.util.concurrent.TimeUnit.MINUTES) } catch (e: Exception) { }
    }

    fun load(f: File, maxW: Int): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1; while (o.outWidth / (s * 2) >= maxW) s *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    } catch (e: Throwable) { null }

    /** The image models this key can really use, asked of Google once a day: Gemini painters first, then Imagen. */
    private fun painters(ctx: Context, key: String): List<String> {
        val prefs = VaultLock.prefs(ctx)
        val at = prefs.getLong("art_models_at", 0)
        val kept = prefs.getString("art_models", null)
        if (kept != null && System.currentTimeMillis() - at < 24 * 3600_000L) return kept.split(",").filter { it.isNotBlank() }
        val found = ArrayList<String>()
        try {
            val c = URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000").openConnection() as HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 20000
            c.setRequestProperty("x-goog-api-key", key)
            if (c.responseCode == 200) {
                val arr = JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val name = m.optString("name").removePrefix("models/")
                    val how = m.optJSONArray("supportedGenerationMethods")?.toString() ?: ""
                    if (name.contains("imagen") && how.contains("predict")) found.add("imagen:$name")
                    else if (name.contains("image") && how.contains("generateContent")) found.add(name)
                }
            }
            c.disconnect()
        } catch (e: Exception) { }
        // The quick Gemini painter first, then the others, Imagen last.
        found.sortBy { n -> when { n.contains("flash-image") && !n.contains("preview") -> 0; n.contains("flash-image") -> 1
            n.startsWith("imagen:") -> 4; n.contains("pro-image") -> 2; else -> 3 } }
        val list = if (found.isNotEmpty()) found else MODELS
        prefs.edit().putString("art_models", list.joinToString(",")).putLong("art_models_at", System.currentTimeMillis()).apply()
        return list
    }

    private fun post(url: String, key: String?, body: JSONObject): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000; c.readTimeout = 75000
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            if (key != null) c.setRequestProperty("x-goog-api-key", key)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code == 200) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
            return code to text
        } finally { c.disconnect() }
    }

    private fun errorOf(code: Int, text: String): String {
        val msg = try { JSONObject(text).optJSONObject("error")?.optString("message") ?: "" } catch (e: Exception) { "" }
        return when (code) {
            429 -> "this Gemini key has no image quota (image models need billing on the Google AI Studio key)"
            403 -> "this Gemini key is not allowed to make images"
            else -> "HTTP $code ${msg.take(120)}"
        }
    }

    private fun ask(ctx: Context, text: String): ByteArray? {
        val key = Gemini.key(ctx)
        val prefs = VaultLock.prefs(ctx)
        val errors = ArrayList<String>()
        if (key.isNotEmpty()) {
            val order = painters(ctx, key).toMutableList()
            prefs.getString("gemini_art_model2", null)?.let { if (order.remove(it)) order.add(0, it) }
            for (model in order) {
                try {
                    if (model.startsWith("imagen:")) {
                        val name = model.removePrefix("imagen:")
                        val req = JSONObject().put("instances", JSONArray().put(JSONObject().put("prompt", text.take(3800))))
                            .put("parameters", JSONObject().put("sampleCount", 1).put("aspectRatio", "16:9"))
                        val (code, body) = post("https://generativelanguage.googleapis.com/v1beta/models/$name:predict", key, req)
                        if (code == 200) {
                            val data = JSONObject(body).optJSONArray("predictions")?.optJSONObject(0)?.optString("bytesBase64Encoded").orEmpty()
                            if (data.isNotEmpty()) { prefs.edit().putString("gemini_art_model2", model).apply(); return Base64.decode(data, Base64.DEFAULT) }
                            errors.add("$name: no picture"); continue
                        }
                        errors.add(errorOf(code, body)); continue
                    }
                    for (withShape in listOf(true, false)) {
                        val cfg = JSONObject().put("responseModalities", JSONArray().put("TEXT").put("IMAGE"))
                        if (withShape) cfg.put("imageConfig", JSONObject().put("aspectRatio", "16:9"))
                        val req = JSONObject()
                            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
                            .put("generationConfig", cfg)
                        val (code, body) = post(FMT.format(model), key, req)
                        if (code == 200) {
                            val parts = JSONObject(body).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                            if (parts != null) for (i in 0 until parts.length()) {
                                val pt = parts.optJSONObject(i) ?: continue
                                val inl = pt.optJSONObject("inlineData") ?: pt.optJSONObject("inline_data") ?: continue
                                val data = inl.optString("data"); if (data.isEmpty()) continue
                                prefs.edit().putString("gemini_art_model2", model).apply()
                                return Base64.decode(data, Base64.DEFAULT)
                            }
                            errors.add("$model: no picture in the reply"); break
                        }
                        if (code == 404) break
                        errors.add(errorOf(code, body))
                        if (!(code == 400 && withShape)) break
                    }
                } catch (e: Exception) { errors.add("$model: ${e.javaClass.simpleName}") }
            }
        }
        // No Gemini painter open to this key: a free painter with no key, from the same brief.
        try {
            val p = java.net.URLEncoder.encode(text.replace(Regex("\\s+"), " ").take(1800), "UTF-8").replace("+", "%20")
            val c = URL("https://image.pollinations.ai/prompt/$p?width=1280&height=720&nologo=true&model=flux&seed=" +
                (System.currentTimeMillis() % 100000)).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15000; c.readTimeout = 90000
                if (c.responseCode == 200 && (c.contentType ?: "").startsWith("image")) {
                    val bytes = c.inputStream.readBytes()
                    if (bytes.size > 1000) return bytes
                }
                errors.add("free painter: HTTP ${c.responseCode}")
            } finally { c.disconnect() }
        } catch (e: Exception) { errors.add("free painter: ${e.javaClass.simpleName}") }
        lastProblem = errors.firstOrNull { !it.startsWith("free painter") } ?: errors.lastOrNull() ?: "no picture"
        return null
    }
}
