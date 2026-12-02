package com.saudi.privatevault

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * A short animated explanation of a question, made by the assistant and drawn by the app: a few
 * scenes, each a sentence spoken aloud while its drawing builds itself on a dark board — the
 * airplane, the arrows, the numbers — the way an instructor draws on a whiteboard while talking.
 */
object ExplainAnim {
    private val SYSTEM = "You are a flight instructor making a short whiteboard explainer for a student pilot. " +
        "Reply with ONLY a JSON object, no prose, no code fences. Never invent aircraft figures; use only the numbers given."

    fun prompt(ctx: Context, pageText: String): String {
        val lang = if (Gemini.english(ctx)) "English" else "simple Arabic (Levantine-friendly), keeping technical terms in English in brackets"
        return """Make a short animated whiteboard explanation (4 to 7 scenes, about 60–90 seconds spoken) of this test question:
what it asks, how to reason or calculate it step by step, why the correct answer is right, and why the tempting wrong one is wrong.
Narration ("say") in $lang, one or two short sentences per scene. On-screen words ("t", "cap") short, in English.
Draw with these items, coordinates 0..1 on a 16:9 board (x right, y down):
{"k":"text","x":0.1,"y":0.2,"t":"Pressure altitude","s":1.0}
{"k":"num","x":0.5,"y":0.5,"t":"2,991 ft"}   (a big highlighted number)
{"k":"line","a":[x1,y1,x2,y2]}  {"k":"arrow","a":[x1,y1,x2,y2],"t":"optional label"}
{"k":"rect","a":[x1,y1,x2,y2]}  {"k":"circle","c":[x,y,r]}
{"k":"plane","x":0.5,"y":0.5,"r":90,"s":1.0}  (r = heading in degrees, 0 = up)
{"k":"runway","x":0.5,"y":0.8,"r":90,"s":1.0}
{"k":"cloud","x":0.7,"y":0.2,"s":1.0}  {"k":"mountain","x":0.6,"y":0.8,"s":1.0}
{"k":"check","x":0.8,"y":0.3}  {"k":"cross","x":0.8,"y":0.3}
Colours optional: "c":"yellow|red|green|blue|white".
Format: {"title":"...","scenes":[{"cap":"short caption","say":"narration","draw":[...]}]}

$pageText"""
    }

    fun system() = SYSTEM

    /** The story from the assistant's reply, or null when it is not a usable one. */
    fun parse(raw: String?): JSONObject? {
        if (raw.isNullOrBlank()) return null
        val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try {
            val o = JSONObject(raw.substring(a, b + 1))
            if ((o.optJSONArray("scenes")?.length() ?: 0) == 0) null else o
        } catch (e: Exception) { null }
    }

    /** Makes the story for a page in the background; [done] gets it (or null) on the main thread. */
    fun make(ctx: Context, pageText: String, done: (JSONObject?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        if (!Gemini.hasKey(ctx)) { done(null); return }
        Thread {
            val ans = try { Gemini.chat(ctx, listOf(Gemini.Turn(true, prompt(ctx, pageText))), system = system()) { } } catch (e: Exception) { null }
            val story = parse(ans?.text)
            main.post { done(story) }
        }.start()
    }

    /** Plays the story full screen: the drawing builds while the narration is spoken, scene by scene. */
    @SuppressLint("SetTextI18n")
    fun play(act: Activity, story: JSONObject) {
        val scenes = story.optJSONArray("scenes") ?: return
        val d = act.resources.displayMetrics.density
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val box = FrameLayout(act).apply { setBackgroundColor(0xFF0E1A14.toInt()) }
        val board = Board(act)
        box.addView(board, FrameLayout.LayoutParams(-1, -1))
        val cap = TextView(act).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 18f; gravity = Gravity.CENTER
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
            setBackgroundColor(0xAA000000.toInt())
        }
        box.addView(cap, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        val title = TextView(act).apply {
            text = story.optString("title"); setTextColor(0xFFFFD60A.toInt()); textSize = 16f
            setPadding((16 * d).toInt(), (34 * d).toInt(), (80 * d).toInt(), 0)
        }
        box.addView(title, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val bar = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        fun btn(t: String, go: () -> Unit) = TextView(act).apply {
            text = t; textSize = 20f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            background = EfbUi.cardBg(act, 0x99000000.toInt(), 22)
            setOnClickListener { go() }
        }
        box.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, (28 * d).toInt(), (12 * d).toInt(), 0) })

        val main = Handler(Looper.getMainLooper())
        var tts: TextToSpeech? = null
        var at = -1
        var paused = false
        var spokenDone = false
        fun show(i: Int) {
            if (i >= scenes.length()) { cap.text = "✓"; return }
            at = i
            val sc = scenes.optJSONObject(i) ?: return
            cap.text = "${i + 1}/${scenes.length()}  ·  " + sc.optString("cap").ifEmpty { sc.optString("say") }
            board.start(sc.optJSONArray("draw") ?: JSONArray())
            spokenDone = false
            val say = sc.optString("say")
            val t = tts
            if (t != null && say.isNotEmpty()) t.speak(say, TextToSpeech.QUEUE_FLUSH, null, "s$i")
            else main.postDelayed({ if (at == i && !paused) show(i + 1) }, 5000)
        }
        tts = TextToSpeech(act) { st ->
            val t = tts ?: return@TextToSpeech
            if (st == TextToSpeech.SUCCESS) {
                t.language = if (Gemini.english(act)) Locale.US else Locale("ar")
                t.setSpeechRate(0.95f)
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    @Deprecated("Deprecated in Java") override fun onError(id: String?) { main.post { if (!paused) main.postDelayed({ show(at + 1) }, 800) } }
                    override fun onDone(id: String?) {
                        main.post {
                            val i = id?.removePrefix("s")?.toIntOrNull() ?: return@post
                            // The drawing finishes before the next scene, and the eye gets a moment on it.
                            if (i == at && !paused) main.postDelayed({ if (at == i && !paused) show(i + 1) }, maxOf(900L, board.remainingMs() + 600L))
                        }
                    }
                })
            }
            show(0)
        }
        bar.addView(btn("⏮") { tts?.stop(); show(maxOf(0, at - 1)) }, LinearLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt()).apply { marginEnd = (6 * d).toInt() })
        val pp = btn("⏸") {}
        pp.setOnClickListener {
            paused = !paused
            pp.text = if (paused) "▶" else "⏸"
            if (paused) tts?.stop() else show(at)
        }
        bar.addView(pp, LinearLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt()).apply { marginEnd = (6 * d).toInt() })
        bar.addView(btn("⏭") { tts?.stop(); show(at + 1) }, LinearLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt()).apply { marginEnd = (6 * d).toInt() })
        bar.addView(btn("✕") { dlg.dismiss() }, LinearLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt()))
        dlg.setOnDismissListener { tts?.stop(); tts?.shutdown(); main.removeCallbacksAndMessages(null) }
        dlg.setContentView(box)
        dlg.show()
    }

    /** The board: each item drawn in turn, lines growing from their start, words appearing. */
    private class Board(ctx: Context) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private var items = JSONArray()
        private var t0 = 0L
        private val per = 700L
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val f = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tx = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFakeBoldText = true }

        fun start(a: JSONArray) { items = a; t0 = SystemClock.uptimeMillis(); invalidate() }
        fun remainingMs(): Long = maxOf(0L, items.length() * per - (SystemClock.uptimeMillis() - t0))

        private fun colour(o: JSONObject) = when (o.optString("c")) {
            "red" -> 0xFFFF5A5F.toInt(); "green" -> 0xFF4CD964.toInt(); "blue" -> 0xFF64D2FF.toInt()
            "white" -> 0xFFFFFFFF.toInt(); "yellow" -> 0xFFFFD60A.toInt()
            else -> when (o.optString("k")) { "num" -> 0xFFFFD60A.toInt(); "arrow" -> 0xFF64D2FF.toInt(); "cross" -> 0xFFFF5A5F.toInt(); "check" -> 0xFF4CD964.toInt(); else -> 0xFFF2F2F2.toInt() }
        }

        override fun onDraw(c: Canvas) {
            // The board fitted 16:9 in the middle of the screen, under the title and above the caption.
            val w0 = width.toFloat(); val h0 = height * 0.78f
            val bw = minOf(w0, h0 * 16f / 9f); val bh = bw * 9f / 16f
            val ox = (w0 - bw) / 2; val oy = height * 0.11f + (h0 - bh) / 2
            fun X(v: Double) = (ox + v * bw).toFloat()
            fun Y(v: Double) = (oy + v * bh).toFloat()
            p.color = 0x22FFFFFF; p.strokeWidth = 1f
            c.drawRect(ox, oy, ox + bw, oy + bh, p)
            val el = SystemClock.uptimeMillis() - t0
            var live = false
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                val k = ((el - i * per).toFloat() / per).coerceIn(0f, 1f)
                if (k <= 0f) { live = true; continue }
                if (k < 1f) live = true
                val col = colour(o)
                p.color = col; p.strokeWidth = 3.5f * d; f.color = col; tx.color = col
                val s = o.optDouble("s", 1.0).toFloat()
                when (o.optString("k")) {
                    "text", "num" -> {
                        val t = o.optString("t")
                        tx.textSize = (if (o.optString("k") == "num") 34f else 20f) * d * s
                        val n = (t.length * k).toInt().coerceAtLeast(1)
                        c.drawText(t.take(n), X(o.optDouble("x")), Y(o.optDouble("y")), tx)
                    }
                    "line", "arrow" -> {
                        val a = o.optJSONArray("a") ?: continue
                        val x1 = X(a.optDouble(0)); val y1 = Y(a.optDouble(1)); val x2 = X(a.optDouble(2)); val y2 = Y(a.optDouble(3))
                        val ex = x1 + (x2 - x1) * k; val ey = y1 + (y2 - y1) * k
                        c.drawLine(x1, y1, ex, ey, p)
                        if (o.optString("k") == "arrow" && k >= 1f) {
                            val ang = Math.atan2((y2 - y1).toDouble(), (x2 - x1).toDouble()); val h = 14 * d
                            for (sg in doubleArrayOf(2.6, -2.6)) c.drawLine(x2, y2, (x2 + h * Math.cos(ang + sg)).toFloat(), (y2 + h * Math.sin(ang + sg)).toFloat(), p)
                            o.optString("t").takeIf { it.isNotEmpty() }?.let { tx.textSize = 15f * d; c.drawText(it, (x1 + x2) / 2 + 6 * d, (y1 + y2) / 2 - 6 * d, tx) }
                        }
                    }
                    "rect" -> {
                        val a = o.optJSONArray("a") ?: continue
                        val r = RectF(X(a.optDouble(0)), Y(a.optDouble(1)), X(a.optDouble(2)), Y(a.optDouble(3)))
                        val path = Path().apply { addRect(r, Path.Direction.CW) }
                        drawPart(c, path, k)
                    }
                    "circle" -> {
                        val a = o.optJSONArray("c") ?: continue
                        c.drawArc(RectF(X(a.optDouble(0)) - (a.optDouble(2) * bw).toFloat(), Y(a.optDouble(1)) - (a.optDouble(2) * bw).toFloat(),
                            X(a.optDouble(0)) + (a.optDouble(2) * bw).toFloat(), Y(a.optDouble(1)) + (a.optDouble(2) * bw).toFloat()), -90f, 360f * k, false, p)
                    }
                    "plane" -> drawPlane(c, X(o.optDouble("x")), Y(o.optDouble("y")), o.optDouble("r").toFloat(), 26 * d * s, col, k)
                    "runway" -> {
                        c.save(); c.translate(X(o.optDouble("x")), Y(o.optDouble("y"))); c.rotate(o.optDouble("r").toFloat())
                        val L = 90 * d * s * k; val W = 12 * d * s
                        f.color = 0xFF4A4A4A.toInt(); c.drawRect(-W / 2, -L / 2, W / 2, L / 2, f)
                        p.color = 0xFFFFFFFF.toInt(); p.strokeWidth = 1.5f * d
                        var yy = -L / 2 + 6 * d
                        while (yy < L / 2 - 6 * d) { c.drawLine(0f, yy, 0f, yy + 6 * d, p); yy += 12 * d }
                        c.restore()
                    }
                    "cloud" -> {
                        val cx = X(o.optDouble("x")); val cy = Y(o.optDouble("y")); val r = 16 * d * s
                        f.color = (col and 0x00FFFFFF) or ((0xCC * k).toInt() shl 24)
                        c.drawCircle(cx - r, cy, r, f); c.drawCircle(cx, cy - r * 0.6f, r * 1.2f, f); c.drawCircle(cx + r, cy, r, f)
                    }
                    "mountain" -> {
                        val cx = X(o.optDouble("x")); val cy = Y(o.optDouble("y")); val r = 50 * d * s
                        drawPart(c, Path().apply { moveTo(cx - r, cy); lineTo(cx, cy - r); lineTo(cx + r, cy) }, k)
                    }
                    "check" -> drawPart(c, Path().apply { val x = X(o.optDouble("x")); val y = Y(o.optDouble("y")); moveTo(x - 14 * d, y); lineTo(x - 4 * d, y + 10 * d); lineTo(x + 16 * d, y - 14 * d) }, k)
                    "cross" -> drawPart(c, Path().apply { val x = X(o.optDouble("x")); val y = Y(o.optDouble("y")); moveTo(x - 12 * d, y - 12 * d); lineTo(x + 12 * d, y + 12 * d); moveTo(x + 12 * d, y - 12 * d); lineTo(x - 12 * d, y + 12 * d) }, k)
                }
            }
            if (live) postInvalidateOnAnimation()
        }

        private fun drawPart(c: Canvas, path: Path, k: Float) {
            val pm = android.graphics.PathMeasure(path, false)
            val out = Path()
            do { pm.getSegment(0f, pm.length * k, out, true) } while (pm.nextContour())
            c.drawPath(out, p)
        }

        private fun drawPlane(c: Canvas, x: Float, y: Float, rot: Float, sz: Float, col: Int, k: Float) {
            val path = Path().apply {
                moveTo(0f, -sz); lineTo(sz * 0.18f, -sz * 0.2f); lineTo(sz, sz * 0.25f); lineTo(sz, sz * 0.45f); lineTo(sz * 0.18f, sz * 0.2f)
                lineTo(sz * 0.15f, sz * 0.7f); lineTo(sz * 0.45f, sz); lineTo(-sz * 0.45f, sz); lineTo(-sz * 0.15f, sz * 0.7f)
                lineTo(-sz * 0.18f, sz * 0.2f); lineTo(-sz, sz * 0.45f); lineTo(-sz, sz * 0.25f); lineTo(-sz * 0.18f, -sz * 0.2f); close()
            }
            c.save(); c.translate(x, y); c.rotate(rot); c.scale(0.4f + 0.6f * k, 0.4f + 0.6f * k)
            f.color = (col and 0x00FFFFFF) or ((0xFF * k).toInt() shl 24); c.drawPath(path, f)
            c.restore()
        }
    }
}
