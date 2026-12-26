package com.saudi1.tv

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE

/** The window in front always hears the remote. Android 9 only (Fire TV sticks with Fire OS 7, TVs and boxes with Android
 *  TV 9): a key that reaches a window before its first drawing - the release of MENU while the window it opened is still
 *  being put together, ▼ pressed again while a screen opens - leaves that window deaf. Android has told it that it is in
 *  front and forgets it on the first pass (ViewRootImpl: mHasWindowFocus = false), and from then on every key is thrown
 *  away, Back too, until the app is left with Home. Google put it right in Android 10. So here, while a screen of the app
 *  is in front, a look every fifth of a second: when none of the app's windows hears, the top one is taken out of the
 *  focus for a moment and given it back, and Android tells it once more (25 Dec 2026, found by the test of the guide). */
object Front : Application.ActivityLifecycleCallbacks {
    private val h = Handler(Looper.getMainLooper())
    private var front: Activity? = null
    private var deaf: View? = null
    private var since = 0L
    private var rest = 0L
    private var tries = 0

    fun watch(app: Application) { if (Build.VERSION.SDK_INT == 28) app.registerActivityLifecycleCallbacks(this) }

    /** every window of the app, the one opened last at the end */
    @Suppress("UNCHECKED_CAST")
    private val windows: List<View>? by lazy {
        try {
            val c = Class.forName("android.view.WindowManagerGlobal")
            c.getDeclaredField("mViews").apply { isAccessible = true }.get(c.getDeclaredMethod("getInstance").invoke(null)) as List<View>
        } catch (e: Throwable) { null }
    }

    private val look = object : Runnable {
        override fun run() {
            val a = front ?: return
            h.postDelayed(this, 200)
            val now = SystemClock.uptimeMillis(); if (now < rest) return
            val all = try { (windows ?: listOf(a.window.decorView)).filter { it.visibility == View.VISIBLE && it.isAttachedToWindow && takesKeys(it) } } catch (e: Exception) { return }
            if (all.any { it.hasWindowFocus() }) { deaf = null; tries = 0; return }
            val top = all.lastOrNull()?.takeIf { it.isLaidOut }
            if (top !== deaf) { deaf = top; since = now; return }
            // something of the TV itself may be over the app: then nothing here hears, and that is right; a few times and no more
            if (top == null || now - since < 180 || tries >= 5) return
            tries++; rest = now + 350
            android.util.Log.w("SAUDI", "the window in front did not hear the remote: told again (${a.javaClass.simpleName}, $tries)")
            focusable(a, top, false); h.postDelayed({ focusable(a, top, true) }, 100)
        }
    }

    private fun takesKeys(w: View): Boolean { val p = w.layoutParams as? WindowManager.LayoutParams; return p != null && p.flags and FLAG_NOT_FOCUSABLE == 0 }

    private fun focusable(a: Activity, w: View, on: Boolean) {
        try {
            val p = w.layoutParams as WindowManager.LayoutParams
            p.flags = if (on) p.flags and FLAG_NOT_FOCUSABLE.inv() else p.flags or FLAG_NOT_FOCUSABLE
            if (w.isAttachedToWindow) a.windowManager.updateViewLayout(w, p)
        } catch (e: Exception) { }
    }

    override fun onActivityResumed(a: Activity) { front = a; deaf = null; tries = 0; rest = 0; h.removeCallbacks(look); h.postDelayed(look, 200) }
    override fun onActivityPaused(a: Activity) { if (front === a) { front = null; deaf = null; h.removeCallbacks(look) } }
    override fun onActivityCreated(a: Activity, b: Bundle?) {}
    override fun onActivityStarted(a: Activity) {}
    override fun onActivityStopped(a: Activity) {}
    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
    override fun onActivityDestroyed(a: Activity) {}
}
