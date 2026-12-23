package com.saudi.privatevault

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** The three pens, used with real touches on a device: the figure kit, the study page and the map. */
@RunWith(AndroidJUnit4::class)
class PensOnDeviceTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = ins.targetContext
    private val dev = UiDevice.getInstance(ins)
    private val prefs get() = VaultLock.prefs(ctx)

    private fun shot(name: String) {
        val dir = File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }
        val b = ins.uiAutomation.takeScreenshot() ?: return
        val s = Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), b.width * 2 / 5, b.height * 2 / 5, true)
        File(dir, "$name.jpg").outputStream().use { s.compress(Bitmap.CompressFormat.JPEG, 60, it) }
    }
    private fun note(s: String) = File(File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }, "notes.txt").appendText(s + "\n")
    /** How long, untouched, until the white of the figure is really on the screen. */
    private fun painted(web: WebView, limit: Long): Long {
        val b = box(web); val t0 = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - t0 < limit) {
            val s = ins.uiAutomation.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false)
            if (s != null) { val c = s.getPixel(b.left + b.width() / 2 + 20, b.top + b.height() / 4); if (Color.red(c) > 200 || Color.blue(c) > 120) return SystemClock.uptimeMillis() - t0 }
            SystemClock.sleep(100)
        }
        return -1
    }
    private fun rest(ms: Long = 500) { ins.waitForIdleSync(); SystemClock.sleep(ms) }
    private fun <T> ui(f: () -> T): T { val r = AtomicReference<T>(); ins.runOnMainSync { r.set(f()) }; return r.get() }

    /** Fingers, each along its own line, in absolute screen places. */
    private fun fingers(vararg paths: Pair<FloatArray, FloatArray>, steps: Int = 8, hold: Long = 0) {
        val down = SystemClock.uptimeMillis()
        val props = Array(paths.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun at(k: Int) = Array(paths.size) { i -> MotionEvent.PointerCoords().apply {
            val (a, b) = paths[i]; x = a[0] + (b[0] - a[0]) * k / steps; y = a[1] + (b[1] - a[1]) * k / steps; pressure = 1f; size = 1f } }
        fun send(action: Int, n: Int, k: Int) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, n, props, at(k), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            ins.uiAutomation.injectInputEvent(e, true); e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, 1, 0)
        for (i in 1 until paths.size) send(MotionEvent.ACTION_POINTER_DOWN or (i shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), i + 1, 0)
        if (hold > 0) SystemClock.sleep(hold)
        for (k in 1..steps) { send(MotionEvent.ACTION_MOVE, paths.size, k); SystemClock.sleep(12) }
        for (i in paths.size - 1 downTo 1) send(MotionEvent.ACTION_POINTER_UP or (i shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), i + 1, steps)
        send(MotionEvent.ACTION_UP, 1, steps)
        rest(200)
    }
    private fun p(x: Number, y: Number) = floatArrayOf(x.toFloat(), y.toFloat())
    private fun drag(a: FloatArray, b: FloatArray) = fingers(a to b)
    private fun tap(at: FloatArray) = fingers(at to at, steps = 1)
    private fun tap(v: View) { val r = ui { Rect().also { r -> val o = IntArray(2); v.getLocationOnScreen(o); r.set(o[0], o[1], o[0] + v.width, o[1] + v.height) } }; tap(p(r.exactCenterX(), r.exactCenterY())) }

    private fun <T : View> find(root: View, ok: (View) -> Boolean): T? {
        @Suppress("UNCHECKED_CAST") if (ok(root)) return root as T
        if (root is ViewGroup) for (i in 0 until root.childCount) find<T>(root.getChildAt(i), ok)?.let { return it }
        return null
    }
    private fun <T : View> anywhere(ok: (View) -> Boolean): T? = ui { WindowInspector.getGlobalWindowViews().reversed().firstNotNullOfOrNull { find<T>(it, ok) } }
    private fun <T : View> await(what: String, ok: (View) -> Boolean): T {
        val end = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < end) { anywhere<T>(ok)?.let { return it }; SystemClock.sleep(150) }
        shot("missing_$what"); throw AssertionError("not on the screen: $what")
    }
    private fun box(v: View) = ui { val o = IntArray(2); v.getLocationOnScreen(o); Rect(o[0], o[1], o[0] + v.width, o[1] + v.height) }

    private fun js(web: WebView, code: String): Any? {
        val r = AtomicReference<String?>(); val l = CountDownLatch(1)
        ins.runOnMainSync { web.evaluateJavascript("(function(){return ($code)})()") { r.set(it); l.countDown() } }
        assertTrue("the page answers", l.await(8, TimeUnit.SECONDS))
        return JSONTokener(r.get() ?: "null").nextValue()
    }
    private fun num(web: WebView, code: String) = (js(web, code) as Number).toDouble()
    /** The screen place of a point given in the page's own pixels. */
    private fun at(web: WebView, x: Double, y: Double): FloatArray { val b = box(web); val k = b.width() / num(web, "innerWidth"); return p(b.left + x * k, b.top + y * k) }
    private fun press(web: WebView, sel: String) {
        val c = JSONArray(js(web, "(()=>{const r=document.querySelector('$sel').getBoundingClientRect();return JSON.stringify([r.x+r.width/2,r.y+r.height/2])})()") as String)
        tap(at(web, c.getDouble(0), c.getDouble(1))); rest(350)
    }

    @Before fun ready() {
        VaultLock.unlocked = true
        dev.executeShellCommand("settings put secure immersive_mode_confirmations confirmed")
        for (g in listOf("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "POST_NOTIFICATIONS")) dev.executeShellCommand("pm grant ${ctx.packageName} android.permission.$g")
        dev.setOrientationNatural(); rest()
        val dir = File(ctx.filesDir, "studybook").apply { mkdirs() }
        val bmp = Bitmap.createBitmap(1600, 1000, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(Color.WHITE); val q = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3355AA.toInt(); strokeWidth = 4f; textSize = 60f }
            for (i in 0..16) drawLine(i * 100f, 0f, i * 100f, 1000f, q); for (i in 0..10) drawLine(0f, i * 100f, 1600f, i * 100f, q); drawText("TEST FIGURE", 550f, 520f, q)
        }
        File(dir, "fig.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val page = JSONObject().put("kind", "qa").put("at", 1234567L).put("t", "TEST").put("q", "Refer to the figure. What is the course?").put("img", "fig.png")
        prefs.edit().putString("study_book_pages", JSONArray().put(page).toString()).putInt("study_book_at", 0).putBoolean("map_disclaimer_seen", true).commit()
    }
    @After fun after() { dev.setOrientationNatural(); dev.unfreezeRotation() }

    private fun <A : android.app.Activity> open(c: Class<A>): A {
        @Suppress("UNCHECKED_CAST")
        val a = ins.startActivitySync(Intent(ctx, c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as A
        rest(1500); return a
    }

    @Test fun figure() {
        val act = open(StudyBookReaderActivity::class.java)
        val img = await<View>("figure") { it is android.widget.ImageView && it.height > 300 && it.isClickable }
        ui { img.performClick() }
        val web = await<WebView>("kit") { it is WebView && it.isShown && it.width > 0 }
        val ms = painted(web, 15000); note("first opening: figure on the screen after $ms ms"); shot("fig1_open")
        note("scale " + js(web, "JSON.stringify([view,innerWidth,innerHeight,document.visibilityState])"))
        assertTrue("the figure shows without a touch", ms >= 0)
        assertTrue("the figure fills the screen", num(web, "W*view.s/innerWidth") > 0.6)
        val w = num(web, "innerWidth"); val h = num(web, "innerHeight")
        fun pt(x: Double, y: Double) = at(web, w * x, h * y)
        // At its natural size it lies still: a finger does not carry it off, and it gets no smaller.
        val still = js(web, "JSON.stringify(view)")
        drag(pt(.5, .4), pt(.8, .7)); assertEquals("lies still", still, js(web, "JSON.stringify(view)"))
        fingers(pt(.25, .4) to pt(.45, .4), pt(.75, .4) to pt(.55, .4)); assertEquals("no smaller", still, js(web, "JSON.stringify(view)"))
        press(web, "[data-m=pen]"); assertEquals(true, js(web, "tray.classList.contains(\"open\")")); shot("fig2_pens")
        drag(pt(.25, .45), pt(.7, .5)); assertEquals(1.0, num(web, "strokes.length"), 0.0)
        assertEquals("the tray makes way", false, js(web, "tray.classList.contains(\"open\")"))
        press(web, "[data-m=pen]"); press(web, "[data-m=pen]"); if (js(web, "tray.classList.contains(\"open\")") != true) press(web, "[data-m=pen]")
        press(web, "#tools button[data-k=point]")
        assertEquals("choosing a tool closes the tray", false, js(web, "tray.classList.contains(\"open\")"))
        fingers(pt(.4, .5) to pt(.3, .5), pt(.6, .5) to pt(.7, .5)); assertEquals("a zoom leaves no point", 1.0, num(web, "strokes.length"), 0.0)
        tap(pt(.5, .4)); assertEquals(2.0, num(web, "strokes.length"), 0.0)
        press(web, "[data-m=ins]"); shot("fig3_instruments"); press(web, "#insTray [data-i=wind]"); rest(); shot("fig4_wind")
        assertEquals("block", js(web, "getComputedStyle(document.getElementById(\"insBar\")).display"))
        press(web, "[data-m=e6b]"); rest(600)
        // A number typed: the field stays above the keyboard.
        press(web, "#sheet input"); rest(2000); shot("fig5_keyboard")
        val field = num(web, "document.activeElement.getBoundingClientRect().bottom"); val inner = num(web, "innerHeight")
        assertTrue("the field is on the screen ($field of $inner)", field <= inner + 1)
        dev.pressBack(); rest(800)
        js(web, "document.getElementById(\"sheet\").classList.remove(\"open\")")
        // Turned on its side: still open, nothing lost.
        dev.setOrientationLeft(); rest(2500); shot("fig6_turned")
        assertTrue("still open", ui { web.isShown }); assertEquals(2.0, num(web, "strokes.length"), 0.0)
        dev.setOrientationNatural(); rest(2000)
        val x = await<View>("close") { it is android.widget.TextView && it.text == "✕" && it.isShown }
        tap(x); rest(1500)
        assertTrue("closed", !ui { web.isShown }); assertTrue(!act.isFinishing)
        val kept = JSONArray(prefs.getString("study_book_pages", "[]")).getJSONObject(0).optJSONObject("kink")?.optJSONObject("fig.png")
        assertNotNull("kept with the page", kept); assertEquals(2, kept!!.getJSONArray("strokes").length())
        ui { img.performClick() }
        val again = await<WebView>("kit again") { it is WebView && it !== web && it.isShown && it.width > 0 }
        val ms2 = painted(again, 8000); note("second opening: $ms2 ms"); shot("fig7_again")
        assertTrue("shows again", ms2 >= 0)
        ui { act.finish() }
    }

    @Test fun page() {
        val act = open(StudyBookReaderActivity::class.java)
        val draw = await<View>("draw") { it is android.widget.TextView && it.text.toString() == "✎ Draw" && it.isShown }
        tap(draw); rest()
        val tools = await<View>("tools") { it.contentDescription == "Tools" && it.isShown }
        tap(tools); rest(); shot("page1_tray")
        val sheet = ui { (tools.parent.parent as View) }; val b = box(sheet)
        fun strokes() = ui { act.javaClass.getDeclaredMethod("save").apply { isAccessible = true }.invoke(act)
            JSONArray(prefs.getString("study_book_pages", "[]")).getJSONObject(0).optJSONArray("ink")?.length() ?: 0 }
        drag(p(b.left + b.width() * .2, b.top + b.height() * .12), p(b.left + b.width() * .7, b.top + b.height() * .12)); shot("page2_line")
        assertEquals(1, strokes())
        // The tray opens on the first tap, also after the page has been drawn again.
        dev.setOrientationLeft(); rest(2500); shot("page3_turned")
        assertEquals("kept through the turn", 1, strokes())
        val t2 = await<View>("tools again") { it.contentDescription == "Tools" && it.isShown }
        val n0 = ui { (t2.parent.parent as ViewGroup).childCount }; tap(t2); rest(); shot("page4_tray")
        assertEquals("the tray opened", n0 + 1, ui { (t2.parent.parent as ViewGroup).childCount })
        ui { act.finish() }
    }

    @Test fun map() {
        val act = open(MapActivity::class.java); rest(2500)
        while (act.window.decorView.let { ui { !it.hasWindowFocus() } }) { shot("map0_dialog"); dev.pressBack(); rest(800); if (act.isFinishing) break }
        assertTrue(!act.isFinishing)
        for ((tag, x, y) in listOf(Triple("mid", 0f, 0f), Triple("topright", 9999f, -9999f), Triple("low", 0f, 9999f))) {
            prefs.edit().putFloat("ink_x", x).putFloat("ink_y", y).commit()
            ui { InkSheet.toggle(act) }; rest(800)
            val tools = await<View>("map tools") { it.contentDescription == "Tools" && it.isShown }
            val was = box(tools); tap(tools); rest(); shot("map_$tag")
            assertEquals("the bar stays where it is ($tag)", was, box(tools))
            val tray = await<View>("tray") { it.tag == "ink_tray" && it.isShown }
            val tb = box(tray); val all = box(act.window.decorView)
            assertTrue("the tray is on the screen ($tag): $tb", tb.height() > 200 && all.contains(tb))
            assertTrue("and clear of the bar ($tag)", !Rect.intersects(tb, box(ui { tools.parent as View })))
            val pen = await<View>("pen") { it.contentDescription == "pen" && it.isShown }; tap(pen)
            tap(tools); rest(300); assertTrue(ui { tray.isShown })
            val far = if (tag == "low") .25 else .8
            drag(p(all.width() * .1, all.height() * far), p(all.width() * .35, all.height() * (far + .04)))
            assertTrue("drawing closes the tray ($tag)", !ui { tray.isShown })
            tap(tools); rest(300)
            dev.setOrientationLeft(); rest(2000); shot("map_${tag}_turned")
            val tb2 = box(tray); assertTrue("on the screen when turned: $tb2", box(act.window.decorView).contains(tb2))
            assertTrue(box(act.window.decorView).contains(box(ui { tools.parent as View })))
            dev.setOrientationNatural(); rest(1500)
            ui { InkSheet.toggle(act) }; rest(400)
        }
        ui { act.finish() }
    }
}
