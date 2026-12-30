package com.saudi1.tv

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/** A channel that plays goes from the live screen into Multiview, and out of it again, with its player: nothing is asked from
 *  the provider a second time and nothing loads again (owner, 29 Dec 2026, as on the Samsung). [still] is its last picture,
 *  shown for the moment the player needs to move from one screen to the other. [standard] = the live screen's own kind of player. */
object Handover {
    class Show(val player: ExoPlayer, val channel: Channel, val still: Bitmap?, val standard: Boolean, private val view: PlayerView) {
        /** the picture goes over to [to] in one move: there is no moment without a place to draw it */
        fun onto(to: PlayerView) = PlayerView.switchTargetView(player, view, to)
    }

    /** Settings › Live TV › Smooth Multiview */
    var on: Boolean
        get() = App.prefs.getBoolean("mv_smooth", true)
        set(v) = App.prefs.edit().putBoolean("mv_smooth", v).remove("mv_in_bad").remove("mv_out_bad").apply()
    /** a video chip that does not take its picture along from one screen to the other (sound, and a black picture) is found out
     *  the first time: the channel is started again there, as it always was, and this device does it that way from then on */
    val into get() = on && !App.prefs.getBoolean("mv_in_bad", false)
    val out get() = on && !App.prefs.getBoolean("mv_out_bad", false)
    fun bad(key: String) { android.util.Log.w("SAUDI", "multiview: the picture did not come along ($key)"); App.prefs.edit().putBoolean(key, true).apply() }
    /** the picture after the move ([mv_dark]: tools/list_test.py only) */
    fun lost(b: Bitmap?) = App.prefs.getBoolean("mv_dark", false) || dark(b)
    /** nothing on this picture but black (or nothing at all) */
    fun dark(b: Bitmap?): Boolean {
        if (b == null) return true
        val s = if (b.width > 32) Bitmap.createScaledBitmap(b, 32, 18, true) else b
        for (y in 0 until s.height) for (x in 0 until s.width) { val c = s.getPixel(x, y); if (maxOf(c shr 16 and 255, c shr 8 and 255, c and 255) > 20) return false }
        return true
    }

    private val main = Handler(Looper.getMainLooper())
    private var lying: Show? = null
    /** Multiview opens a channel on the live screen: that one does not start its old channel first */
    @JvmStatic var coming = false

    fun put(s: Show) {
        drop(); lying = s
        // nobody took it (the app went Home meanwhile): it must not go on playing somewhere unseen
        main.postDelayed({ if (lying === s) drop() }, 6000)
    }
    fun take(): Show? { val s = lying; lying = null; return s }
    private fun drop() { val s = lying ?: return; lying = null; try { s.player.release() } catch (e: Exception) { } }
}
