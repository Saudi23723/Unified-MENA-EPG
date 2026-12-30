package com.saudi1.tv

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.KeyEvent
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/** The welcome as a film, every time the app opens (owner, 28 Dec 2026, made for the Samsung; here too since 29 Dec): two
 *  streams of light become SAUDI.TV and "Created by Saif Saudi" is written under it. The film has no name and no button in
 *  it: the viewer's own name comes over it at its moment, and the button says what this device does (OK, or a tap). Any key goes in at
 *  once. A device that does not show it within two seconds gets the drawn welcome of before (Welcome), which Settings ›
 *  App › Welcome also brings back. */
object WelcomeFilm {
    /** Settings › App › Welcome */
    var on: Boolean
        get() = App.prefs.getString("welcome_kind", "film") != "drawn"
        set(v) = App.prefs.edit().putString("welcome_kind", if (v) "film" else "drawn").apply()
    var sound: Boolean
        get() = App.prefs.getBoolean("welcome_sound", true)
        set(v) = App.prefs.edit().putBoolean("welcome_sound", v).apply()

    private const val NAMED = 2700L     // the name comes
    private const val READY = 3900L     // the button comes
    private val ease = PathInterpolator(0.165f, 0.84f, 0.44f, 1f)

    /** [who] the viewer's name or null; [missed] the film did not come; [done] the viewer goes in. Gives back how to take it away at once */
    fun show(a: Activity, root: ViewGroup, who: String?, missed: () -> Unit, done: () -> Unit): () -> Unit {
        val sw = root.width.takeIf { it > 0 } ?: a.resources.displayMetrics.widthPixels
        val sh = root.height.takeIf { it > 0 } ?: a.resources.displayMetrics.heightPixels
        // the whole film on any screen: its edges are almost black, so nothing shows where a phone is wider
        val k = minOf(sw / 1920f, sh / 1080f)
        fun px(v: Float) = Math.round(v * k)
        val stage = FrameLayout(a).apply { setBackgroundColor(0xFF000000.toInt()); isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false }
        val sheet = FrameLayout(a).apply { clipChildren = false }
        stage.addView(sheet, FrameLayout.LayoutParams(px(1920f), px(1080f), Gravity.CENTER))
        val tv = TextureView(a); sheet.addView(tv, FrameLayout.LayoutParams(-1, -1))
        // a long phone: the light runs out softly at both ends of the film
        if (sw > px(1960f)) for (left in listOf(true, false)) sheet.addView(View(a).apply {
            background = GradientDrawable(if (left) GradientDrawable.Orientation.LEFT_RIGHT else GradientDrawable.Orientation.RIGHT_LEFT, intArrayOf(0xFF000000.toInt(), 0x00000000)) },
            FrameLayout.LayoutParams(px(230f), -1, if (left) Gravity.LEFT else Gravity.RIGHT))
        fun font(id: Int): Typeface = try { ResourcesCompat.getFont(a, id) } catch (e: Exception) { null } ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        fun words(t: String, size: Float, color: Int, face: Typeface, space: Float) = TextView(a).apply {
            text = t; setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * k); setTextColor(color); typeface = face; letterSpacing = space / size; includeFontPadding = false; maxLines = 1 }
        val light = font(R.font.outfit_light); val medium = font(R.font.outfit_medium)

        // the name: "Welcome HASAN"
        val hello = words("Welcome", 110f, 0xFFEFEFEF.toInt(), light, 1f).apply { setShadowLayer(px(16f).toFloat().coerceAtLeast(1f), 0f, 0f, 0x57FFFFFF) }
        val name = who?.let { words(it, 110f, 0xFF69E2CF.toInt(), medium, 3f).apply { setShadowLayer(px(24f).toFloat().coerceAtLeast(1f), 0f, 0f, 0x4769E2CF) } }
        val line = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false; clipToPadding = false; layoutDirection = View.LAYOUT_DIRECTION_LTR
            addView(hello); name?.let { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(35f) }) } }
        val wide = hello.paint.measureText("Welcome") + (name?.let { it.paint.measureText(it.text.toString()) + px(35f) } ?: 0f)
        if (wide > px(1640f)) listOfNotNull(hello, name).forEach { it.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 110f * k * px(1640f) / wide) }
        sheet.addView(line, FrameLayout.LayoutParams(-1, px(140f)).apply { topMargin = px(585f) })
        val named = listOfNotNull(hello, name).onEach { it.alpha = 0f; it.translationY = px(42f).toFloat() }

        // the button
        val button = words(if (a.isTouch) "Tap to start" else "Press OK to start", 31f, 0xFFFFFFFF.toInt(), medium, 4f).apply {
            gravity = Gravity.CENTER; alpha = 0f; background = GradientDrawable().apply { cornerRadius = px(43f).toFloat(); setStroke(px(3f).coerceAtLeast(1), 0xFF9AA5AE.toInt()) } }
        sheet.addView(button, FrameLayout.LayoutParams(px(418f), px(86f)).apply { leftMargin = px(751f); topMargin = px(805f) })

        val p = ExoPlayer.Builder(a).build()
        var gone = false; var seen = false; var said = false; var asked = false
        lateinit var tick: Runnable
        fun close() { gone = true; stage.removeCallbacks(tick); try { p.release() } catch (e: Exception) { }; root.removeView(stage) }
        tick = object : Runnable {
            var t = 0L
            override fun run() {
                if (gone) return
                t += 40
                if (!seen && t > 2000) { close(); missed(); return }
                val at = p.currentPosition
                if (!said && at >= NAMED) { said = true; named.forEachIndexed { i, v -> v.animate().alpha(1f).translationY(0f).setStartDelay(i * 150L).setDuration(800).setInterpolator(ease).start() } }
                if (!asked && at >= READY) { asked = true
                    button.animate().alpha(1f).setDuration(600).withEndAction { breathe(button) { gone } }.start() }
                stage.postDelayed(this, 40)
            }
        }
        p.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), false)
        // a phone on silent stays silent
        val quiet = a.isTouch && (a.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager)?.ringerMode?.let { it != android.media.AudioManager.RINGER_MODE_NORMAL } == true
        p.volume = if (sound && !quiet) 1f else 0f
        p.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() { seen = true }
            override fun onPlayerError(e: PlaybackException) { android.util.Log.w("SAUDI", "welcome film: ${e.errorCodeName}"); if (!gone && !seen) { close(); missed() } }
        })
        p.setVideoTextureView(tv)
        p.setMediaItem(MediaItem.fromUri(Uri.parse("android.resource://" + a.packageName + "/" + R.raw.welcome))); p.prepare(); p.playWhenReady = true
        fun enter() {
            if (gone) return; gone = true
            stage.removeCallbacks(tick); p.volume = 0f
            stage.animate().alpha(0f).setDuration(320).withEndAction { try { p.release() } catch (e: Exception) { }; root.removeView(stage) }.start()
            done()
        }
        stage.setOnKeyListener { _, key, e -> if (e.action == KeyEvent.ACTION_UP && key != KeyEvent.KEYCODE_UNKNOWN) enter(); true }
        stage.setOnClickListener { enter() }
        root.addView(stage, ViewGroup.LayoutParams(-1, -1)); stage.requestFocus(); stage.post(tick)
        return { if (!gone) { stage.animate().cancel(); close(); done() } }
    }

    /** the button breathes gently while it waits */
    private fun breathe(v: View, over: () -> Boolean) {
        if (over()) return
        v.animate().alpha(0.5f).setDuration(1200).withEndAction { if (!over()) v.animate().alpha(1f).setDuration(1200).withEndAction { breathe(v, over) }.start() }.start()
    }
}
