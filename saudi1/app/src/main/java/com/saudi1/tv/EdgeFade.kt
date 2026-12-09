package com.saudi1.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import coil.size.Size
import coil.transform.Transformation

/** The big picture's soft edges (left and bottom fading into the screen) are painted into the picture itself, once,
 *  off the main thread. Measured on the owner's Google TV Streamer (1 Dec 2026): the screen was held back by the GPU
 *  (layout and drawing under 1 ms, the GPU 15 ms and more), and two full-size see-through fade layers over the
 *  picture were drawn again on every frame. Now the picture comes out finished and opaque: one layer instead of three. */
/** dim (owner, 9 Dec 2026: "the description is not clear"): the whole picture darkened a little (0-255), so the words on it read */
class EdgeFade(private val bg: Int, private val left: Float = 0.55f, private val bottom: Float = 0.45f, private val dim: Int = 0) : Transformation {
    override val cacheKey = "edgefade-$bg-$left-$bottom-$dim"
    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width; val h = input.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(bg)
        c.drawBitmap(input, 0f, 0f, null)
        if (dim > 0) c.drawColor((dim.coerceIn(0, 255) shl 24) or (bg and 0x00FFFFFF))
        val solid = bg or 0xFF000000.toInt(); val clear = bg and 0x00FFFFFF
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w * left, 0f, intArrayOf(solid, (bg and 0x00FFFFFF) or 0xB0000000.toInt(), clear), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w * left, h.toFloat(), p)
        p.shader = LinearGradient(0f, h * (1 - bottom), 0f, h.toFloat(), intArrayOf(clear, (bg and 0x00FFFFFF) or 0x99000000.toInt(), solid), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, h * (1 - bottom), w.toFloat(), h.toFloat(), p)
        return out
    }
}
