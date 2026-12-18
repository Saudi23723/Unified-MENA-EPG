package com.saudi1.tv

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The welcome every time the app opens (owner, 11 Nov 2026: "welcome him in a beautiful, professional way, every time").
 *  In the spirit of Apple TV / Netflix / Disney+: a dark stage with a slow breathing glow, the wordmark settling in,
 *  then the viewer's own name, the time of day and what was on last. About three seconds; any button goes straight in.
 *  The name is the one the owner gives the device on the admin site ("Laith Chromecast" → Laith). */
object Welcome {
    private val ease = PathInterpolator(0.2f, 0f, 0f, 1f)

    /** the welcome on screen now (one at a time): closed at once when Home is left (owner, 25 Nov 2026: a welcome
     *  from 9:41 nobody answered was still there at 9:48, coming back from Live TV, and a new one opened over it) */
    private var closeNow: (() -> Unit)? = null
    fun dismiss() { closeNow?.invoke() }

    fun show(a: Activity, onDone: () -> Unit) {
        dismiss()
        val root = a.window.decorView as? ViewGroup ?: run { onDone(); return }
        val d = a.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val w = a.resources.displayMetrics.widthPixels.toFloat()
        // phones and tablets: the words made smaller to fit the screen (a TV is 960 dp wide)
        val k = (w / d / 960f).coerceIn(0.55f, 1f)

        val stage = FrameLayout(a).apply {
            setBackgroundColor(0xFF04060B.toInt()); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
        }
        // two soft glows, green and blue, breathing slowly behind the words
        fun glow(c: Int, size: Float, gx: Int, gy: Int) = View(a).apply {
            background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT; gradientRadius = size / 2
                colors = intArrayOf(c, c and 0x00FFFFFF)
            }
            alpha = 0f
            stage.addView(this, FrameLayout.LayoutParams(size.toInt(), size.toInt(), Gravity.NO_GRAVITY).apply { leftMargin = gx; topMargin = gy })
        }
        val g1 = glow(0x664F7FE0, w * 0.75f, (-w * 0.12f).toInt(), (-w * 0.18f).toInt())
        val g2 = glow(0x553B82F6, w * 0.65f, (w * 0.45f).toInt(), (w * 0.05f).toInt())
        // the flag's stars, faint, over the top left, fading out (USA calm, owner 18 Dec 2026)
        val stars = object : View(a) {
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
            val path = android.graphics.Path()
            override fun onDraw(c: android.graphics.Canvas) {
                val cw = width * 0.44f; val ch = height * 0.6f; val dx = cw / 12f; val dy = ch / 10f
                for (r in 0 until 9) for (k2 in 0 until (if (r % 2 == 0) 6 else 5)) {
                    val x = dx * (1 + 2 * k2 + r % 2); val y = dy * (1 + r)
                    val f = (1f - Math.hypot((x / (cw * 1.1f)).toDouble(), (y / (ch * 1.1f)).toDouble()).toFloat()).coerceAtLeast(0f)
                    if (f <= 0f) continue
                    p.alpha = (255 * 0.32f * Math.pow(f.toDouble(), 1.1).toFloat()).toInt()
                    path.reset(); val rad = dy * 0.4f
                    for (i in 0 until 10) { val an = -Math.PI / 2 + i * Math.PI / 5; val rr = if (i % 2 == 0) rad else rad * 0.382f
                        val px = x + rr * Math.cos(an).toFloat(); val py = y + rr * Math.sin(an).toFloat(); if (i == 0) path.moveTo(px, py) else path.lineTo(px, py) }
                    path.close(); c.drawPath(path, p)
                }
            }
        }
        stars.alpha = 0f
        stage.addView(stars, FrameLayout.LayoutParams(-1, -1))
        // and its stripes along the bottom
        val stripes = Theme.band(a)
        if (stripes != null) stage.addView(stripes, FrameLayout.LayoutParams(-1, dp(4f), Gravity.BOTTOM))

        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(16f), 0, dp(16f), 0) }
        stage.addView(col, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))

        val logo = TextView(a).apply {
            text = Theme.logo()
            textSize = 30f * k; setTextColor(0xFFFFFFFF.toInt()); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.6f; alpha = 0f; gravity = Gravity.CENTER
        }
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val part = when (hour) { in 5..11 -> "GOOD MORNING"; in 12..16 -> "GOOD AFTERNOON"; in 17..21 -> "GOOD EVENING"; else -> "GOOD NIGHT" }
        val tag = TextView(a).apply {
            text = part; textSize = 15f * k.coerceAtLeast(0.8f); letterSpacing = 0.45f; setTextColor(0x99FFFFFF.toInt()); alpha = 0f; gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        // the welcome name the owner typed for this device on the admin site; without one, the first word of the device's name
        val who = Device.welcome.trim().takeIf { it.isNotEmpty() }
            ?: Device.name.trim().substringBefore(' ').takeIf { it.length in 2..20 && !it.all { c -> c.isDigit() } }
        val first = !App.prefs.getBoolean("welcomed", false)
        val head = if (who == null) "Welcome" else "Welcome $who"
        val name = TextView(a).apply {
            text = SpannableString(head).apply { if (who != null) setSpan(ForegroundColorSpan(0xFF4F7FE0.toInt()), head.length - who.length, head.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            textSize = 56f * k; setTextColor(0xFFFFFFFF.toInt()); typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            alpha = 0f; translationY = dp(28f).toFloat(); gravity = Gravity.CENTER
        }
        val now = Date()
        val last = Api.byId[Prefs.lastChannel]?.takeIf { it.id > 0 && it.group != Api.DASH }?.name
        // "connecting to your entertainment experience" (owner, 11 Nov 2026), then ready once the channels are in
        val info = TextView(a).apply {
            text = "Connecting to your entertainment experience"
            textSize = 21f * k.coerceAtLeast(0.75f); setTextColor(0xCCFFFFFF.toInt()); alpha = 0f; gravity = Gravity.CENTER; letterSpacing = 0.02f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        val date = TextView(a).apply {
            text = SimpleDateFormat("EEEE d MMMM  ·  h:mm a", Locale.ENGLISH).format(now) + (if (last != null) "   ·   Last watched: $last" else "")
            textSize = 15f * k.coerceAtLeast(0.8f); setTextColor(0x80FFFFFF.toInt()); alpha = 0f; gravity = Gravity.CENTER
        }
        col.addView(logo)
        col.addView(tag, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(46f) })
        col.addView(name, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10f) })
        col.addView(info, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(18f) })
        col.addView(date, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(34f) })

        // a fine line along the bottom fills while the welcome is on
        val bar = View(a).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0x004F7FE0, 0xFF4F7FE0.toInt(), 0x004F7FE0))
            alpha = 0.95f
        }
        stage.addView(bar, FrameLayout.LayoutParams((w * 0.3f).toInt(), dp(3f), Gravity.BOTTOM))
        val hint = TextView(a).apply {
            text = if (a.isTouch) "Tap to start" else "Press OK to start"; textSize = 16f; letterSpacing = 0.12f; setTextColor(0xFFFFFFFF.toInt()); alpha = 0f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = GradientDrawable().apply { cornerRadius = dp(24f).toFloat(); setStroke(dp(1.5f), 0x66FFFFFF) }
            setPadding(dp(26f), dp(10f), dp(26f), dp(10f))
        }
        // under the date in the same column, so on a phone (short screen) it can never sit on the date (owner, 18 Dec 2026)
        col.addView(hint, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(30f) })

        root.addView(stage, ViewGroup.LayoutParams(-1, -1))
        stage.requestFocus()

        var gone = false
        val anims = ArrayList<android.animation.Animator>()
        fun finish() {
            if (gone) return; gone = true
            closeNow = null
            anims.forEach { it.cancel() }
            App.prefs.edit().putBoolean("welcomed", true).apply()
            stage.animate().alpha(0f).scaleX(1.04f).scaleY(1.04f).setDuration(450).setInterpolator(ease)
                .withEndAction { root.removeView(stage) }.start()
            onDone()
        }
        closeNow = { if (!gone) { gone = true; closeNow = null; anims.forEach { it.cancel() }; stage.animate().cancel(); root.removeView(stage); onDone() } }
        stage.setOnKeyListener { _, k, e -> if (e.action == KeyEvent.ACTION_UP && k != KeyEvent.KEYCODE_UNKNOWN) finish(); true }
        stage.setOnClickListener { finish() }

        // the timeline
        g1.animate().alpha(1f).setDuration(1400).setInterpolator(DecelerateInterpolator()).start()
        stars.animate().alpha(1f).setDuration(1600).setInterpolator(DecelerateInterpolator()).start()
        g2.animate().alpha(1f).setDuration(1400).setStartDelay(250).setInterpolator(DecelerateInterpolator()).start()
        listOf(g1, g2).forEachIndexed { i, g ->
            anims += ObjectAnimator.ofFloat(g, View.SCALE_X, 1f, 1.12f).apply { duration = 3400L + i * 600; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start() }
            anims += ObjectAnimator.ofFloat(g, View.SCALE_Y, 1f, 1.12f).apply { duration = 3400L + i * 600; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start() }
        }
        logo.animate().alpha(1f).setDuration(900).setInterpolator(ease).start()
        anims += ObjectAnimator.ofFloat(logo, "letterSpacing", 0.6f, 0.12f).apply { duration = 1300; interpolator = ease; start() }
        tag.animate().alpha(1f).setStartDelay(650).setDuration(700).setInterpolator(ease).start()
        name.animate().alpha(1f).translationY(0f).setStartDelay(850).setDuration(900).setInterpolator(ease).start()
        info.animate().alpha(1f).setStartDelay(1300).setDuration(800).setInterpolator(ease).start()
        date.animate().alpha(1f).setStartDelay(1700).setDuration(800).setInterpolator(ease).start()
        // a light sweeping along the bottom while it connects
        anims += ObjectAnimator.ofFloat(bar, View.TRANSLATION_X, -w * 0.3f, w).apply {
            duration = 1600; repeatCount = ValueAnimator.INFINITE; interpolator = android.view.animation.AccelerateDecelerateInterpolator(); start()
        }
        // the dots after "connecting" while the channels come in; then ready, and it waits for the viewer (owner: "until the user clicks")
        val t0 = System.currentTimeMillis()
        val tick = object : Runnable {
            var n = 0
            override fun run() {
                if (gone) return
                val ready = System.currentTimeMillis() - t0 > 2600 && (Api.groups.isNotEmpty() || System.currentTimeMillis() - t0 > 9000)
                if (!ready) {
                    n = (n + 1) % 4
                    info.text = "Connecting to your entertainment experience" + ".".repeat(n)
                    stage.postDelayed(this, 450)
                } else {
                    info.animate().alpha(0f).setDuration(220).withEndAction {
                        info.text = "✓  Your entertainment is ready"; info.setTextColor(0xFF4F7FE0.toInt())
                        info.animate().alpha(1f).setDuration(380).start()
                    }.start()
                    bar.animate().cancel(); anims.forEach { if (it is ObjectAnimator && it.target === bar) it.cancel() }
                    bar.translationX = 0f; bar.layoutParams = bar.layoutParams.apply { width = -1 }
                    hint.animate().alpha(1f).setDuration(500).start()
                    // the button breathes gently, waiting
                    anims += ObjectAnimator.ofFloat(hint, View.ALPHA, 1f, 0.45f).apply {
                        duration = 1300; startDelay = 600; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start()
                    }
                }
            }
        }
        stage.postDelayed(tick, 900)
    }
}
