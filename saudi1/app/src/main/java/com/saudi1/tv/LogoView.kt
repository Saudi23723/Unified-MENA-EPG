package com.saudi1.tv

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.AttributeSet

/** A row's logo, in a box of a fixed size. Android lays the whole screen out again each time a picture of another size
 *  comes into a view; in a list that moves that is every logo of every row (owner, 25 Dec 2026: lag in the channel
 *  list). The box never changes, so here only the picture is drawn. */
class LogoView @JvmOverloads constructor(c: Context, a: AttributeSet? = null, s: Int = 0) : androidx.appcompat.widget.AppCompatImageView(c, a, s) {
    private var quiet = false
    override fun setImageDrawable(d: Drawable?) {
        quiet = width > 0 && height > 0
        try { super.setImageDrawable(d) } finally { quiet = false }
    }
    override fun requestLayout() { if (!quiet) super.requestLayout() }
}
