package com.saudi.privatevault

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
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
 * A natural human voice for the animated explanations: the narration is spoken by Gemini's
 * speech model (the same key as the assistant), in a calm, professional instructor's voice,
 * and kept on the device so each sentence is made only once and plays again offline.
 * When it can't be had, the caller falls back to the phone's own voice.
 */
object NeuralVoice {
    private val MODELS = listOf("gemini-2.5-flash-preview-tts", "gemini-2.5-flash-tts", "gemini-2.5-pro-preview-tts")
    private const val RATE = 24000
    @Volatile private var deadUntil = 0L

    private fun dir(ctx: Context) = File(ctx.filesDir, "voice").apply { mkdirs() }

    private fun keyOf(text: String, arabic: Boolean): String {
        val md = MessageDigest.getInstance("SHA-1").digest(("v1|$arabic|$text").toByteArray())
        return md.joinToString("") { "%02x".format(it) }
    }

    /** The sentence's sound if it was made before. */
    fun cached(ctx: Context, text: String, arabic: Boolean): File? =
        File(dir(ctx), keyOf(text, arabic) + ".pcm").takeIf { it.exists() && it.length() > 1000 }

    /** Makes the sentence's sound (raw 24 kHz 16-bit mono), or null. Runs on a background thread. */
    fun fetch(ctx: Context, text: String, arabic: Boolean): File? {
        cached(ctx, text, arabic)?.let { return it }
        if (System.currentTimeMillis() < deadUntil || !Gemini.hasKey(ctx) || text.isBlank()) return null
        val key = Gemini.key(ctx)
        val style = if (arabic) "اقرأ بصوت مدرّب طيران محترف وهادئ وواضح، بلهجة عربية مفهومة، والمصطلحات الإنجليزية بنطقها الصحيح: "
            else "Say this as a calm, confident, professional flight instructor teaching a student pilot, natural pace, clear diction: "
        val req = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", style + text)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig",
                    JSONObject().put("voiceName", if (arabic) "Kore" else "Charon")))))
        for (m in MODELS) {
            val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10000; c.readTimeout = 45000
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("x-goog-api-key", key)
                c.outputStream.use { it.write(req.toString().toByteArray()) }
                val code = c.responseCode
                if (code != 200) {
                    // No quota or no such model: try the next; quota gone for all, rest a while.
                    if (code == 429) { deadUntil = System.currentTimeMillis() + 10 * 60_000L; return null }
                    continue
                }
                val o = JSONObject(c.inputStream.bufferedReader().readText())
                val parts = o.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: continue
                for (i in 0 until parts.length()) {
                    val data = parts.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data") ?: continue
                    if (data.isEmpty()) continue
                    val bytes = Base64.decode(data, Base64.DEFAULT)
                    if (bytes.size < 1000) continue
                    val f = File(dir(ctx), keyOf(text, arabic) + ".pcm")
                    f.writeBytes(bytes)
                    return f
                }
            } catch (e: Exception) {
            } finally { c.disconnect() }
        }
        return null
    }

    /** How long a made sentence lasts, in ms. */
    fun durationMs(f: File) = f.length() / 2 * 1000 / RATE

    /** One sentence playing; [stop] ends it without calling back. */
    class Playing { @Volatile var stopped = false; fun stop() { stopped = true } }

    /** Plays the sound at [speed]; [done] on the main thread when it has finished (not when stopped). */
    fun play(f: File, speed: Float, done: () -> Unit): Playing {
        val pl = Playing()
        val main = Handler(Looper.getMainLooper())
        Thread {
            var track: AudioTrack? = null
            try {
                val bytes = f.readBytes()
                val minBuf = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(maxOf(minBuf * 4, 16384))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                try { if (speed != 1f) track.playbackParams = PlaybackParams().setSpeed(speed) } catch (e: Exception) { }
                track.play()
                var off = 0
                while (off < bytes.size && !pl.stopped) {
                    val n = minOf(8192, bytes.size - off)
                    val w = track.write(bytes, off, n)
                    if (w <= 0) break
                    off += w
                }
                val frames = bytes.size / 2
                var guard = 0
                while (!pl.stopped && track.playbackHeadPosition < frames && guard < 3000) { Thread.sleep(30); guard++ }
            } catch (e: Exception) {
            } finally {
                try { track?.stop() } catch (e: Exception) { }
                try { track?.release() } catch (e: Exception) { }
            }
            if (!pl.stopped) main.post { done() }
        }.start()
        return pl
    }
}
