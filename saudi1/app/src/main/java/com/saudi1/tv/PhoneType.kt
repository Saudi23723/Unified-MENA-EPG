package com.saudi1.tv

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** Typing from the phone (owner, 30 Dec 2026, as on the Samsung): while a box is being written in on a TV, a code to scan stands in
 *  the corner; what is written on the phone's page stands in the box at once, and "Done" there is Done here. The site gives the
 *  code to this device only, for ten minutes. No connection to the site: no code, and the box is as it always was. */
class PhoneType(private val a: Activity, private val box: EditText, private val done: () -> Unit) {
    private val site = (App.raw.getString("type_site", "") ?: "").ifEmpty { Device.SITE }      // another one only in the tests
    private val main = Handler(Looper.getMainLooper())
    private var view: LinearLayout? = null
    @Volatile private var on = false
    private var k = ""; private var s = ""; private var n = 0; private var at = 0L; private var turn = 0
    private val d = a.resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    fun start() {
        if (on || a.isTouch || Device.code.isBlank()) return
        on = true; val my = ++turn
        Thread {
            val r = try {
                App.http.newCall(Request.Builder().url(site + "/api/type").post(JSONObject().put("code", Device.code).put("v", box.text.toString()).toString().toRequestBody("application/json".toMediaType())).build())
                    .execute().use { if (it.isSuccessful) JSONObject(it.body!!.string()) else null }
            } catch (e: Exception) { null }
            if (r != null && r.has("qr")) main.post { if (on && my == turn && !a.isFinishing && !a.isDestroyed) { k = r.optString("k"); s = r.optString("s"); n = 0; at = System.currentTimeMillis(); show(r); tick(my) } }
        }.start()
    }

    private fun show(r: JSONObject) {
        val q = r.getJSONArray("qr"); val m = q.length(); val size = m + 8; val k = (dp(124f) / size).coerceAtLeast(3)       // whole points only: a sharp picture
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); bmp.eraseColor(0xFFFFFFFF.toInt())
        for (y in 0 until m) { val l = q.getString(y); for (x in 0 until m) if (l[x] == '1') bmp.setPixel(x + 4, y + 4, 0xFF0B1222.toInt()) }
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(12f), dp(12f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = 16 * d; setColor(0xF20E1626.toInt()); setStroke(dp(1f), 0x26FFFFFF) } }
        val big = android.graphics.drawable.BitmapDrawable(a.resources, Bitmap.createScaledBitmap(bmp, size * k, size * k, false))
        col.addView(ImageView(a).apply { setImageDrawable(big); clipToOutline = true; background = GradientDrawable().apply { cornerRadius = 8 * d; setColor(0xFFFFFFFF.toInt()) } }, LinearLayout.LayoutParams(size * k, size * k))
        col.addView(TextView(a).apply { text = "Or type on your phone"; textSize = 12.5f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8f) })
        col.addView(TextView(a).apply { text = r.optString("u").removePrefix("https://"); textSize = 11f; setTextColor(0xFFAEB8CA.toInt()); gravity = Gravity.CENTER }.raw())
        (a.window.decorView as ViewGroup).addView(col, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(84f), dp(24f), 0) })
        col.alpha = 0f; col.animate().alpha(1f).setDuration(ms(180)).start(); view = col
    }

    private fun tick(my: Int) {
        if (!on || my != turn) return
        val age = System.currentTimeMillis() - at; if (age > 595_000) { stop(); return }
        main.postDelayed({
            if (!on || my != turn) return@postDelayed
            Thread {
                var code = 0; val r = try { App.http.newCall(Request.Builder().url(site + "/api/type?k=$k&s=$s&t=" + System.currentTimeMillis()).build()).execute().use { code = it.code; if (it.isSuccessful) JSONObject(it.body!!.string()) else null } } catch (e: Exception) { null }
                main.post {
                    if (!on || my != turn) return@post
                    if (code == 404) { stop(); return@post }
                    if (r != null && r.optInt("n") > n) {
                        n = r.optInt("n"); at = System.currentTimeMillis(); val t = r.optString("v")
                        if (box.text.toString() != t) { box.setText(t); box.setSelection(box.text.length) }
                        if (r.optInt("e") == 1) { stop(); done(); return@post }
                    }
                    tick(my)
                }
            }.start()
        }, if (age > 90_000) 2500 else 900)
    }

    fun stop() {
        if (!on) return
        on = false; turn++; view?.let { (it.parent as? ViewGroup)?.removeView(it) }; view = null
        if (k.isNotEmpty()) { val u = site + "/api/type?off=1&k=$k&s=$s"; Thread { try { App.http.newCall(Request.Builder().url(u).build()).execute().close() } catch (e: Exception) { } }.start() }
        k = ""; s = ""
    }

    /** the code stands there as long as the box has the focus and the screen is open */
    private var watching = false
    fun watch(): PhoneType {
        if (!watching) { watching = true; val was = box.onFocusChangeListener; box.setOnFocusChangeListener { v, f -> was?.onFocusChange(v, f); if (f) start() else stop() } }
        if (box.hasFocus()) start()
        return this
    }
}
