package com.saudi1.tv

import android.app.Activity
import android.os.Build
import android.view.FrameMetrics
import android.view.Window

/** Measures how smooth a screen really is on the viewer's TV (owner, 1 Dec 2026: "stop guessing, fix it"): every
 *  frame Android draws is timed, by stage. When the screen is left, a short report goes to the app's health page
 *  (only when frames were slow): how many frames, how many slow, the worst, and where the time went. Preview only. */
class Perf private constructor(private val name: String) {
    private var frames = 0; private var slow = 0; private var verySlow = 0; private var worst = 0L
    private val sum = LongArray(7)   // input, animation, layout+measure, draw, sync, gpu command, swap
    private var listener: Any? = null
    private val notes = HashMap<String, Int>()

    fun note(what: String) { notes[what] = (notes[what] ?: 0) + 1 }

    companion object {
        fun start(a: Activity, name: String): Perf? {
            if (Build.VERSION.SDK_INT < 24) return null
            val p = Perf(name)
            val l = Window.OnFrameMetricsAvailableListener { _, m, _ ->
                val total = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000
                p.frames++
                if (total > 34) {
                    p.slow++; if (total > 100) p.verySlow++
                    if (total > p.worst) p.worst = total
                    p.sum[0] += m.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) / 1000
                    p.sum[1] += m.getMetric(FrameMetrics.ANIMATION_DURATION) / 1000
                    p.sum[2] += m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) / 1000
                    p.sum[3] += m.getMetric(FrameMetrics.DRAW_DURATION) / 1000
                    p.sum[4] += m.getMetric(FrameMetrics.SYNC_DURATION) / 1000
                    p.sum[5] += m.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) / 1000
                    p.sum[6] += m.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION) / 1000
                }
            }
            try { a.window.addOnFrameMetricsAvailableListener(l, android.os.Handler(android.os.Looper.getMainLooper())) } catch (e: Exception) { return null }
            p.listener = l
            return p
        }
    }

    fun stop(a: Activity) {
        if (Build.VERSION.SDK_INT < 24) return
        try { (listener as? Window.OnFrameMetricsAvailableListener)?.let { a.window.removeOnFrameMetricsAvailableListener(it) } } catch (e: Exception) { }
        if ((frames < 60 || slow < 5) && notes.isEmpty()) return
        fun ms(i: Int) = if (slow > 0) "%.1f".format(sum[i] / 1000.0 / slow) else "0"
        val dm = a.resources.displayMetrics
        val info = "PERF $name · frames $frames · slow(>34ms) $slow · very slow(>100ms) $verySlow · worst ${worst}ms\n" +
            "avg of slow frames (ms): input ${ms(0)} · animation ${ms(1)} · layout ${ms(2)} · draw ${ms(3)} · sync ${ms(4)} · gpu cmd ${ms(5)} · swap ${ms(6)}\n" +
            "screen ${dm.widthPixels}x${dm.heightPixels} @${dm.densityDpi} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n" +
            "events: " + notes.entries.joinToString(" · ") { "${it.key} ${it.value}" }
        android.util.Log.w("SAUDI", info)
        Health.report("freeze", info)
    }
}
