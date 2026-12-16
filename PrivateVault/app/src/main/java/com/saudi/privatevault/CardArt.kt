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

    private fun ask(ctx: Context, text: String): ByteArray? {
        val key = Gemini.key(ctx); if (key.isEmpty()) { lastProblem = "no Gemini key"; return null }
        val prefs = VaultLock.prefs(ctx)
        val order = MODELS.toMutableList()
        prefs.getString("gemini_art_model2", null)?.let { if (order.remove(it)) order.add(0, it) }
        val errors = ArrayList<String>()
        for (model in order) for (withShape in listOf(true, false)) {
            val cfg = JSONObject().put("responseModalities", JSONArray().put("TEXT").put("IMAGE"))
            if (withShape) cfg.put("imageConfig", JSONObject().put("aspectRatio", "16:9"))
            val req = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
                .put("generationConfig", cfg)
            val c = URL(FMT.format(model)).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10000; c.readTimeout = 75000
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("x-goog-api-key", key)
                c.outputStream.use { it.write(req.toString().toByteArray()) }
                val code = c.responseCode
                if (code == 200) {
                    val o = JSONObject(c.inputStream.bufferedReader().readText())
                    val parts = o.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    if (parts != null) for (i in 0 until parts.length()) {
                        val pt = parts.optJSONObject(i) ?: continue
                        val inl = pt.optJSONObject("inlineData") ?: pt.optJSONObject("inline_data") ?: continue
                        val data = inl.optString("data"); if (data.isEmpty()) continue
                        prefs.edit().putString("gemini_art_model2", model).apply()
                        return Base64.decode(data, Base64.DEFAULT)
                    }
                    errors.add("$model: no picture in the reply"); break
                }
                val msg = try { JSONObject(c.errorStream?.bufferedReader()?.readText() ?: "").optJSONObject("error")?.optString("message") ?: "" } catch (e: Exception) { "" }
                errors.add("$model: HTTP $code ${msg.take(140)}")
                // A setting the model does not take: the same model without it. Anything else: the next model.
                if (!(code == 400 && withShape)) break
            } catch (e: Exception) {
                errors.add("$model: ${e.javaClass.simpleName}"); break
            } finally { c.disconnect() }
        }
        lastProblem = errors.lastOrNull() ?: "no picture"
        return null
    }
}
