package com.saudi.privatevault

import android.app.Activity
import android.app.Dialog
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * A figure full screen in the chart kit (assets/chartkit.html): pinch and pan, pens, shapes, points,
 * a route with each leg's length and course, the ruler to draw along, protractor, dividers, compass,
 * plotter, the wind triangle and the wind side of the flight computer, the E6B and a calculator.
 */
object FigureKit {
    /** Whether anything was drawn or a scale set. */
    fun written(o: JSONObject) = (o.optJSONArray("strokes")?.length() ?: 0) > 0 || o.optDouble("pxPerNM", 0.0) > 0

    /**
     * Opens [f] with what was written on it before ([saved]). [keep] gets the writing when it closes, and [closed]
     * is told. Gives back a way to have the writing handed over at once (the app put away), or null if the
     * picture cannot be read.
     */
    fun open(act: Activity, f: File, saved: JSONObject?, closed: () -> Unit = {}, keep: (JSONObject) -> Unit): (() -> Unit)? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        fun dp(v: Int) = EfbUi.dp(act, v)
        val latest = AtomicReference<String?>(null)
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val box = FrameLayout(act).apply { setBackgroundColor(0xFF0B0E13.toInt()) }
        val deck = FlightDeck(act)
        val rubbing = AtomicBoolean(false)
        val web = WebView(act).apply {
            setBackgroundColor(0xFF0B0E13.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            webViewClient = object : WebViewClient() {
                // The page's process ended by the system (memory): what was drawn is kept and the figure closes, not the app.
                override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                    dlg.dismiss(); return true
                }
            }
            addJavascriptInterface(object {
                @JavascriptInterface
                fun init(): String = JSONObject().put("src", Uri.fromFile(f).toString())
                    .put("w", opts.outWidth).put("h", opts.outHeight).put("saved", saved ?: JSONObject()).toString()
                @JavascriptInterface
                fun save(state: String) { latest.set(state) }
                // The page cannot tell the pen's eraser end from its point: it asks.
                @JavascriptInterface
                fun rubbing(): Boolean = rubbing.get()
                // The flight computer, over the figure and under the ✕.
                @JavascriptInterface
                fun computer() { act.runOnUiThread { if (dlg.isShowing) deck.toggle(box, 1) } }
            }, "Kit")
            // Noted before the page hears of the touch.
            setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) rubbing.set(Stylus.erasing(e)); false }
            loadUrl("file:///android_asset/chartkit.html")
        }
        box.addView(web, FrameLayout.LayoutParams(-1, -1))
        fun hand(state: String?) { keep(try { JSONObject(state ?: return) } catch (e: Exception) { return }) }
        var closing = false
        fun close() {
            if (closing) return
            closing = true
            var done = false
            fun end(state: String?) { if (done) return; done = true; hand(state); if (dlg.isShowing) dlg.dismiss() }
            // The last strokes, even ones drawn since the kit last handed its state over; and closed anyway if it does not answer.
            web.evaluateJavascript("window.kitState?kitState():null") { r ->
                end((try { JSONTokener(r).nextValue() as? String } catch (e: Exception) { null }) ?: latest.get())
            }
            web.postDelayed({ end(latest.get()) }, 900)
        }
        box.addView(TextView(act).apply {
            text = "✕"; textSize = 20f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            background = EfbUi.cardBg(act, 0xCC151A22.toInt(), 22)
            setOnClickListener { close() }
        }, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(20), dp(14), 0) })
        dlg.setOnKeyListener { _, code, ev ->
            if (code == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) { close(); true }
            else code == KeyEvent.KEYCODE_BACK
        }
        dlg.setOnDismissListener { closed(); if (!closing) hand(latest.get()); box.removeView(web); web.destroy() }
        dlg.setContentView(box)
        // Clear of the gesture bar, and above the keyboard while a number is typed.
        dlg.window?.let { w ->
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            WindowCompat.setDecorFitsSystemWindows(w, false)
        }
        ViewCompat.setOnApplyWindowInsetsListener(box) { _, ins ->
            val nav = ins.getInsets(WindowInsetsCompat.Type.navigationBars())
            val ime = ins.getInsets(WindowInsetsCompat.Type.ime()).bottom
            box.setPadding(nav.left, 0, nav.right, maxOf(nav.bottom, ime))
            WindowInsetsCompat.CONSUMED
        }
        dlg.show()
        return { hand(latest.get()) }
    }
}
