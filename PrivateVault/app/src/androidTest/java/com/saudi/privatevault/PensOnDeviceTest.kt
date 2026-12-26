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
import org.junit.Assert.assertFalse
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
    private fun fingers(vararg paths: Pair<FloatArray, FloatArray>, steps: Int = 8, hold: Long = 0, tool: Int = MotionEvent.TOOL_TYPE_FINGER) {
        val down = SystemClock.uptimeMillis()
        val props = Array(paths.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = tool } }
        fun at(k: Int) = Array(paths.size) { i -> MotionEvent.PointerCoords().apply {
            val (a, b) = paths[i]; x = a[0] + (b[0] - a[0]) * k / steps; y = a[1] + (b[1] - a[1]) * k / steps; pressure = 1f; size = 1f } }
        fun send(action: Int, n: Int, k: Int) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, n, props, at(k), 0, 0, 1f, 1f, 0, 0, if (tool == MotionEvent.TOOL_TYPE_FINGER) InputDevice.SOURCE_TOUCHSCREEN else InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN, 0)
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
    /** The pen turned over, its eraser end on the glass. */
    private fun rub(a: FloatArray, b: FloatArray) = fingers(a to b, tool = MotionEvent.TOOL_TYPE_ERASER)
    private fun tap(at: FloatArray) = fingers(at to at, steps = 1)
    /** A zero, begun and ended at the same place. */
    private fun ring(cx: Float, cy: Float, r: Float) = (0..40).map { val t = -1.2 - it / 40.0 * 2 * Math.PI; p(cx + r * .75 * Math.cos(t), cy + r * Math.sin(t)) }
    /** The pen along a way of its own, in absolute screen places. */
    private fun pen(way: List<FloatArray>) {
        val down = SystemClock.uptimeMillis()
        for ((k, q) in way.withIndex() + IndexedValue(-1, way.last())) {
            val e = stylus(down, if (k == 0) MotionEvent.ACTION_DOWN else if (k < 0) MotionEvent.ACTION_UP else MotionEvent.ACTION_MOVE, q); ins.uiAutomation.injectInputEvent(e, true); e.recycle(); SystemClock.sleep(6)
        }
        rest(200)
    }
    private fun stylus(down: Long, action: Int, q: FloatArray) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1,
        arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS }), arrayOf(MotionEvent.PointerCoords().apply { x = q[0]; y = q[1]; pressure = 1f; size = 1f }),
        0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN, 0)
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
    /** Until the view has kept its place for a second: the device may still be bringing in its own task bar, which moves the whole window. */
    private fun settled(v: View): Rect {
        var was = box(v); var since = SystemClock.uptimeMillis(); val end = since + 15000
        while (SystemClock.uptimeMillis() < end) {
            SystemClock.sleep(100); val now = box(v)
            if (now != was) { was = now; since = SystemClock.uptimeMillis() } else if (now.width() > 0 && SystemClock.uptimeMillis() - since > 1000) break
        }
        return was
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

    /** The device's own "… isn't responding" notice about its home screen covers the app and takes its touches. */
    private fun clearNotice() {
        for (k in 1..4) {
            val wait = dev.findObject(androidx.test.uiautomator.By.res("android", "aerr_wait")) ?: return
            note("system notice closed"); try { wait.click() } catch (e: Exception) { }
            SystemClock.sleep(1000)
        }
    }

    @Before fun ready() {
        clearNotice()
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
        rest(1500); clearNotice(); return a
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
        // The open hand held on the line picks it up: moved, then made shorter by its end; a tap elsewhere puts it down.
        press(web, "[data-m=hand]"); val s0 = js(web, "JSON.stringify([strokes[0].pts[0],strokes[0].pts[strokes[0].pts.length-1]])") as String
        fun end(i: Int) = p(num(web, "stage.getBoundingClientRect().left+view.x+strokes[0].pts[$i?strokes[0].pts.length-1:0].x*view.s"), num(web, "stage.getBoundingClientRect().top+view.y+strokes[0].pts[$i?strokes[0].pts.length-1:0].y*view.s"))
        fun mid() = end(0).let { a -> end(1).let { b -> pt((a[0] + b[0]) / 2.0 / w, (a[1] + b[1]) / 2.0 / h) } }
        val m0 = mid(); fingers(m0 to p(m0[0], m0[1] + 200), hold = 700); shot("fig2b_held")
        assertEquals("picked up", true, js(web, "!!sel")); assertTrue("moved", js(web, "JSON.stringify([strokes[0].pts[0],strokes[0].pts[strokes[0].pts.length-1]])") != s0)
        val l0 = num(web, "Math.hypot(strokes[0].pts[0].x-strokes[0].pts[strokes[0].pts.length-1].x,strokes[0].pts[0].y-strokes[0].pts[strokes[0].pts.length-1].y)")
        val e1 = end(1).let { pt(it[0].toDouble() / w, it[1].toDouble() / h) }; drag(e1, p(e1[0] - 400, e1[1])); shot("fig2c_shorter")
        val l1 = num(web, "Math.hypot(strokes[0].pts[0].x-strokes[0].pts[strokes[0].pts.length-1].x,strokes[0].pts[0].y-strokes[0].pts[strokes[0].pts.length-1].y)")
        note("held line $l0 -> $l1"); assertTrue("shorter", l1 < l0 * .9)
        tap(pt(.5, .12)); assertEquals("put down", false, js(web, "!!sel")); assertEquals(1.0, num(web, "strokes.length"), 0.0)
        press(web, "[data-m=pen]"); press(web, "[data-m=pen]"); if (js(web, "tray.classList.contains(\"open\")") != true) press(web, "[data-m=pen]")
        press(web, "#tools button[data-k=point]")
        assertEquals("choosing a tool closes the tray", false, js(web, "tray.classList.contains(\"open\")"))
        fingers(pt(.4, .5) to pt(.3, .5), pt(.6, .5) to pt(.7, .5)); assertEquals("a zoom leaves no point", 1.0, num(web, "strokes.length"), 0.0)
        tap(pt(.5, .4)); assertEquals(2.0, num(web, "strokes.length"), 0.0)
        js(web, "pen.tool=\"pen\""); tap(pt(.3, .3)); shot("fig2d_dot"); assertEquals("the pen's dot", 3.0, num(web, "strokes.length"), 0.0)
        // A zero ends where it began: it is a zero, not a dot, with the figure as it opens and close up.
        for (z in listOf(1, 3)) {
            js(web, "view.s*=$z,view.x-=($z-1)*innerWidth/2,view.y-=($z-1)*innerHeight/2,applyView()")
            val c = pt(.62, .32); pen(ring(c[0], c[1], 45f)); shot("fig2e_zero$z"); assertEquals("a zero at $z", 4.0, num(web, "strokes.length"), 0.0)
            assertTrue("a whole zero at $z", js(web, "(()=>{const q=strokes[3].pts,x=q.map(o=>o.x),y=q.map(o=>o.y);return q.length>15&&!strokes[3].straight&&(Math.max(...y)-Math.min(...y))*view.s>20&&(Math.max(...x)-Math.min(...x))*view.s>15})()") == true)
            js(web, "strokes.pop(),view.x+=($z-1)*innerWidth/2,view.y+=($z-1)*innerHeight/2,view.s/=$z,applyView(),redraw()")
        }
        // A line, and the pen turned over across it: gone, with the writing pen still chosen, and with the hand.
        js(web, "strokes.push({tool:'line',color:'#d81b1b',size:4,pts:[toChart(innerWidth*.2,innerHeight*.6),toChart(innerWidth*.8,innerHeight*.6)]}),redraw()"); assertEquals(4.0, num(web, "strokes.length"), 0.0)
        rub(pt(.5, .56), pt(.5, .64)); assertEquals("rubbed out by the pen's end", 3.0, num(web, "strokes.length"), 0.0); note("eraser end: ${js(web, "pen.tool")}")
        press(web, "[data-m=ins]"); shot("fig3_instruments"); press(web, "#insTray [data-i=wind]"); rest(); shot("fig4_wind")
        assertEquals("block", js(web, "getComputedStyle(document.getElementById(\"insBar\")).display"))
        // The app's own flight computer over the figure.
        press(web, "[data-m=ins]"); press(web, "#insTray [data-i=fc]"); val fc = await<FlightComputer>("flight computer") { it is FlightComputer && it.isShown }; settled(fc)
        turnTo70(fc, "fig4b_computer"); tap(p(box(fc).left + ui { fc.closeAt() }[0], box(fc).top + ui { fc.closeAt() }[1])); rest(300); assertTrue("closed by its ✕", anywhere<FlightComputer> { it is FlightComputer && it.isShown } == null)
        press(web, "[data-m=e6b]"); rest(600)
        // A number typed: the field stays above the keyboard.
        press(web, "#sheet input"); rest(2000); shot("fig5_keyboard")
        val field = num(web, "document.activeElement.getBoundingClientRect().bottom"); val inner = num(web, "innerHeight")
        assertTrue("the field is on the screen ($field of $inner)", field <= inner + 1)
        dev.pressBack(); rest(800)
        js(web, "document.getElementById(\"sheet\").classList.remove(\"open\")")
        // The calculator: pushed smaller by its corner, it stays that size and works.
        press(web, "[data-m=calc]"); rest(400); val w0 = num(web, "sheet.getBoundingClientRect().width")
        fun spot(css: String): FloatArray { val b = box(web); val k = b.width() / num(web, "innerWidth")
            return p(b.left + num(web, "(()=>{const r=document.querySelector('$css').getBoundingClientRect();return r.left+r.width/2})()") * k, b.top + num(web, "(()=>{const r=document.querySelector('$css').getBoundingClientRect();return r.top+r.height/2})()") * k) }
        val c0 = spot("#shSize"); shot("fig5b_calc"); drag(c0, p(c0[0] - box(web).width() * .12, c0[1] - box(web).width() * .12)); shot("fig5c_calc_small")
        assertTrue("the calculator got smaller", num(web, "sheet.getBoundingClientRect().width") < w0 * .9)
        js(web, "sheet.classList.remove(\"open\")")
        // Turned on its side: still open, nothing lost.
        dev.setOrientationLeft(); rest(2500); shot("fig6_turned")
        assertTrue("still open", ui { web.isShown }); assertEquals(3.0, num(web, "strokes.length"), 0.0)
        dev.setOrientationNatural(); rest(2000)
        val x = await<View>("close") { it is android.widget.TextView && it.text == "✕" && it.isShown }
        tap(x); rest(1500)
        assertTrue("closed", !ui { web.isShown }); assertTrue(!act.isFinishing)
        val kept = JSONArray(prefs.getString("study_book_pages", "[]")).getJSONObject(0).optJSONObject("kink")?.optJSONObject("fig.png")
        assertNotNull("kept with the page", kept); assertEquals("the dot is kept too", 3, kept!!.getJSONArray("strokes").length())
        ui { img.performClick() }
        val again = await<WebView>("kit again") { it is WebView && it !== web && it.isShown && it.width > 0 }
        val ms2 = painted(again, 8000); note("second opening: $ms2 ms"); shot("fig7_again")
        assertTrue("shows again", ms2 >= 0)
        ui { act.finish() }
    }

    /** A zero written with every pen of the app is a zero: ink all the way round and none in the middle. */
    @Test fun zero() {
        val den = ctx.resources.displayMetrics.density; val bad = ArrayList<String>(); val sheet = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888); var n = 0
        fun check(name: String, w: Int, h: Int, touch: (MotionEvent) -> Unit, draw: (Canvas) -> Unit) {
            for ((k, r) in listOf(18f, 60f).withIndex()) try {
                fun look() = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> ui { draw(Canvas(b)) } }
                val cx = w * (if (k == 0) .3f else .65f); val cy = h * .45f; val way = ring(cx, cy, r * den); val was = look(); val down = SystemClock.uptimeMillis()
                ui { for ((i, q) in way.withIndex() + IndexedValue(-1, way.last())) { val e = stylus(down, if (i == 0) MotionEvent.ACTION_DOWN else if (i < 0) MotionEvent.ACTION_UP else MotionEvent.ACTION_MOVE, q); touch(e); e.recycle() } }
                val now = look()
                fun inked(q: FloatArray) = (-3..3).any { dx -> (-3..3).any { dy -> val x = (q[0] + dx).toInt(); val y = (q[1] + dy).toInt(); now.getPixel(x, y) != was.getPixel(x, y) } }
                val round = way.count { inked(it) }; val mid = inked(p(cx, cy))
                note("zero $name r$r: $round of ${way.size} round, middle ${if (mid) "inked" else "clear"}"); if (round < way.size - 2 || mid) bad.add("$name r$r")
                if (n < 16) { val s = (r * den * 1.3f).toInt(); Canvas(sheet).drawBitmap(now, Rect(cx.toInt() - s, cy.toInt() - s, cx.toInt() + s, cy.toInt() + s), Rect(n % 4 * 250 + 4, n / 4 * 250 + 4, n % 4 * 250 + 246, n / 4 * 250 + 246), null); n++ }
            } catch (e: Throwable) { bad.add("$name r$r: $e"); note("zero $name: ${android.util.Log.getStackTraceString(e).take(900)}") }
        }
        fun view(name: String, make: () -> View) {
            val v = try { ui { make().apply { measure(View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)); layout(0, 0, 1400, 1000) } } }
                catch (e: Throwable) { bad.add("$name: $e"); return }
            check(name, 1400, 1000, { v.onTouchEvent(it) }, { v.draw(it) })
        }
        fun live(name: String, v: View) = check(name, v.width, v.height, { v.onTouchEvent(it) }, { v.draw(it) })
        val act = open(StudyBookReaderActivity::class.java)
        view("notes") { NoteCanvas(ctx, NoteBook.create(ctx, NoteBook.Style.BLANK, "t")) }
        view("notes highlighter") { NoteCanvas(ctx, NoteBook.create(ctx, NoteBook.Style.BLANK, "t")).apply { tool = NotePad.Tool.HIGHLIGHTER } }
        view("neon") { NeonLayer(ctx, false) }
        view("rules and airport") { AnnotatedPageView(ctx).apply { flat = true; tool = Tool.PEN } }
        view("rules and airport highlighter") { AnnotatedPageView(ctx).apply { flat = true; tool = Tool.HIGHLIGHT; straightMarker = false; size = 0.012f } }
        view("signature") { SignaturePad(act) }
        for (t in listOf(InkSheet.Tool.PEN, InkSheet.Tool.PENCIL, InkSheet.Tool.MARKER, InkSheet.Tool.NEON)) view("sheet and map $t") { InkSheet(ctx).apply { tool = t } }
        view("PDF") { AnnotatedPageView(ctx).apply { setImageBitmap(Bitmap.createBitmap(1400, 1000, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }); tool = Tool.PEN } }
        view("cards") { val c = Class.forName("com.saudi.privatevault.SketchCards\$InkLayer"); (c.getDeclaredConstructor(android.content.Context::class.java).apply { isAccessible = true }.newInstance(ctx) as View)
            .also { v -> c.getDeclaredField("tool").apply { isAccessible = true }.setInt(v, 1); c.getDeclaredField("on").apply { isAccessible = true }.setBoolean(v, true) } }
        val map = ui { org.osmdroid.views.MapView(ctx).apply { layout(0, 0, 1400, 1000); controller.setZoom(9.0); controller.setCenter(org.osmdroid.util.GeoPoint(36.0, -115.0)) } }
        val over = ui { MapDrawOverlay(map).apply { tool = MapDrawOverlay.MapTool.PEN } }
        check("map drawings", 1400, 1000, { over.onTouchEvent(it, map) }, { over.draw(it, map, false) })
        live("study page", await<AnnotatedPageView>("study page", named("The page to write on")).also { v -> ui { v.tool = Tool.PEN; v.penStyle = 0; v.straighten = false } })
        ui { act.finish() }
        val pad = open(ScratchPadActivity::class.java); live("scratchpad", await("pad") { it.javaClass.name.endsWith("ScratchPadActivity\$Pad") && it.width > 0 }); ui { pad.finish() }
        File(File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }, "zero_all.jpg").outputStream().use { Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888).also { b -> Canvas(b).run { drawColor(0xFF445566.toInt()); drawBitmap(sheet, 0f, 0f, null) } }.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        assertTrue("not a zero: $bad", bad.isEmpty())
    }

    /** A question captured off a page of a bank keeps its page's lines and columns, in the question, the reasons and the book. */
    @Test fun capture() {
        prefs.edit().putString("study_last_url", "about:blank").putString("study_book_pages", "[]").commit()
        val act = bankPage()
        fun <T> field(n: String): T? = ui { @Suppress("UNCHECKED_CAST") (act.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(act) as T?) }
        val web = field<WebView>("web")!!
        val given = listOf("Distance between A and B" to "70 NM", "Forecast wind" to "310° at 15 kt.", "Pressure altitude" to "8,000 ft.", "Ambient temperature" to "−10°C", "True course" to "270°")
        val a = "On a cross-country flight, point A is crossed at 1500 hours and the plan is to reach point B at 1530 hours. Use the following information to determine the indicated airspeed required to reach point B on schedule."
        val z = "The required indicated airspeed would be approximately"
        val html = "<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width'></head><body style='font:16px sans-serif'><table><tr><td valign=top width=90>" +
            (1..12).joinToString("") { "<div>$it (3.7.${it + 60})</div>" } + "</td><td><table><tr><td valign=top width=120>Question: 738</td><td>$a<table style='margin:12px 0'>" +
            given.joinToString("") { "<tr><td width=250>${it.first}</td><td>${it.second}</td></tr>" } + "</table>$z</td></tr></table><table style='margin-top:30px'>" +
            "<tr><td>A.</td><td>137 knots.</td></tr><tr><td></td><td><div id=xA>Answer (A) is <b>correct</b>. (FAA-H-8083-25 Chap 16)<br>First determine the moments of everything on board:<table>" +
            listOf("" to listOf("Weight", "Moment"), "Empty weight" to listOf("1,350", "51.5"), "Pilot" to listOf("380", "14.2")).joinToString("") { r -> "<tr><td width=200>${r.first}</td>" + r.second.joinToString("") { "<td width=90 align=right>$it</td>" } + "</tr>" } +
            "</table>Then find the true airspeed.</div></td></tr><tr><td>B.</td><td>152 knots.</td></tr><tr><td></td><td><div id=xB style='display:none'>Answer (B) is <b>incorrect</b>.<br>This is your required true airspeed, not indicated airspeed.</div></td></tr>" +
            "<tr><td>C.</td><td>126 knots.</td></tr></table>Mark For Review</td></tr></table><script>function s(l){xA.style.display=l=='A'?'':'none';xB.style.display=l=='B'?'':'none'}</script><button onclick=\"s('A')\">A</button> <button onclick=\"s('B')\">B</button></body></html>"
        // The first web page on a device that has only just started can take many seconds to come up, and the screen's own
        // first page (blank here) may come up after it and take its place: then it is asked for again.
        val up = AtomicReference(""); for (i in 0 until 90) { if (i % 24 == 0) ui { web.loadDataWithBaseURL("https://bank.test/q", html, "text/html", "utf-8", null) }; ui { web.evaluateJavascript("document.body ? document.body.innerText.length : 0") { up.set(it) } }; SystemClock.sleep(500); if ((up.get().toIntOrNull() ?: 0) > 200) break }
        note("page of the bank: ${up.get()} letters"); rest(1500); shot("cap1_page")
        ui { act.javaClass.getDeclaredMethod("capture").apply { isAccessible = true }.invoke(act) }
        fun why(k: Int) = field<org.json.JSONObject>("pending")?.optJSONArray("ch")?.optJSONObject(k)?.optString("why").orEmpty()
        for (i in 0 until 60) { if (why(1).isNotEmpty()) break; SystemClock.sleep(300) }; rest(3000); shot("cap2_read")
        val got = field<org.json.JSONObject>("pending") ?: throw AssertionError("nothing was read off the page"); note("captured: $got")
        assertEquals("the question as its page has it", a + "\n\n" + given.joinToString("\n") { it.first + "\t" + it.second } + "\n\n" + z, got.getString("q"))
        assertEquals("the reason too", "First determine the moments of everything on board:\n\tWeight\tMoment\nEmpty weight\t1,350\t51.5\nPilot\t380\t14.2\nThen find the true airspeed.", why(0))
        assertEquals("This is your required true airspeed, not indicated airspeed.", why(1))
        ui { act.javaClass.getDeclaredMethod("addPage").apply { isAccessible = true }.invoke(act) }; rest()
        val kept = JSONArray(prefs.getString("study_book_pages", "[]")); assertEquals(1, kept.length()); assertEquals(got.getString("q"), kept.getJSONObject(0).getString("q"))
        ui { act.finish() }
        val book = open(StudyBookReaderActivity::class.java); rest(1500); shot("cap3_book")
        val name = await<View>("a name") { it is android.widget.TextView && it.text.toString() == "Forecast wind" && it.isShown }; val value = await<View>("its figure") { it is android.widget.TextView && it.text.toString() == "310° at 15 kt." && it.isShown }
        val next = await<View>("the next") { it is android.widget.TextView && it.text.toString() == "Pressure altitude" && it.isShown }
        assertTrue("the figure under its name", box(value).top >= box(name).bottom - 4 && Math.abs(box(value).left - box(name).left) < 4); assertTrue("each in a box of its own", box(next).top != box(name).top || box(next).left > box(name).right)
        ui { book.finish() }; rest(2500)   // it writes the book once more as it goes
        littlePicture(); rest(2500); shortReason()
    }

    /** The bank's page: written on, its words turned into Arabic, captured beside the page, explained by hand and kept with the writing on it. */
    @Test fun bank() {
        File(ctx.filesDir, "bankink").deleteRecursively(); File(ctx.filesDir, "studybook").listFiles()?.forEach { if (it.name.startsWith("ink_") || it.name.startsWith("note_")) it.delete() }
        prefs.edit().putString("study_last_url", "about:blank").putString("study_book_pages", "[]").putBoolean("finger_draws", false).putInt("tray_kind", 0).putBoolean("pen_straight", false).putInt("pen_color", 0xFFE53935.toInt())
            .putBoolean("sb_translate", false).putBoolean("bank_by_hand", false).remove("bank_dock").remove("bank_tray_wide").remove("bank_tray_tall").commit()
        val act = bankPage()
        fun field(n: String): Any? = ui { act.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(act) }
        val web = field("web") as WebView; val sheet = (field("ink") as BankInk).sheet
        fun html(n: Int, q: String, a: String) = "<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width'></head><body style='font:16px sans-serif;margin:0;border-top:5px solid #7ec0ee'><table width=100%><tr><td valign=top style='padding:14px 24px'>Study Unit 7: Aviation Weather | Subunit 11: Temperature Inversions | ACS Code: PA.I.C.K3c<br>Source: FAA-H-8083-28 Chap 5<hr>" +
            "<table><tr><td valign=top width=120>Question: $n</td><td id=q>$q</td></tr></table><br><table><tr><td>A.</td><td id=a>$a</td></tr><tr><td></td><td><div id=xA style='border:3px solid #999;background:#cfe6f7;padding:6px'>Answer (A) is <b>correct</b>. (FAA-H-8083-28 Chap 5)<br>An inversion often develops near the ground on clear, cool nights when wind is light. The ground loses heat and cools the air near the ground.</div></td></tr>" +
            "<tr><td>B.</td><td>the movement of colder air under warm air, or the movement of warm air over cold air.</td></tr><tr><td></td><td><div id=xB style='display:none'>Answer (B) is <b>incorrect</b>.<br>That describes a front.</div></td></tr><tr><td>C.</td><td>warm air being lifted rapidly aloft in the vicinity of mountainous terrain.</td></tr></table>" +
            "Mark For Review<div style='height:1400px'></div>The foot of the page</td><td valign=top width=130 style='border-left:1px solid #99c'>" + (780..840).joinToString("") { "<div>$it (3.7.$it)</div>" } + "</td></tr></table></body></html>"
        fun load(h: String, want: String) { for (i in 0 until 90) { if (i % 24 == 0) ui { web.loadDataWithBaseURL("https://bank.test/q", h, "text/html", "utf-8", null) }; SystemClock.sleep(500); if ((js(web, "document.body ? document.body.innerText : ''") as? String)?.contains(want) == true) break }; rest(2600) }
        val first = html(785, "The most frequent type of ground or surface-based temperature inversion is that which is produced by", "terrestrial radiation on a clear, relatively still night.")
        load(first, "Question: 785"); await<View>("which question", says("Question 785")); await<View>("its unit", says("Aviation Weather")); shot("b01_page")
        fun middle(sel: String, along: Double = 0.5) = at(web, num(web, "(function(){var r=$sel.getBoundingClientRect();return r.left+r.width*$along})()"), num(web, "(function(){var r=$sel.getBoundingClientRect();return r.top+r.height/2})()"))

        // The pen writes; the finger moves the page, and what is written goes with it.
        touch("the pens", named("Write on the page")); await<View>("the tray") { it is PenTray && it.isShown }; rest(700); shot("b02_pens")
        ink(middle("q", .1), middle("q", .8)); rest(500); assertEquals("one line written", 1, ui { sheet.marks.size })
        val was = ui { val o = IntArray(2); sheet.getLocationOnScreen(o); o[1] }; val b = box(web)
        drag(p(b.left + b.width() * .4, b.top + b.height() * .7), p(b.left + b.width() * .4, b.top + b.height() * .45)); rest(1500)
        val down = ui { web.scrollY }; assertTrue("the finger scrolled the page: $down", down > 40); assertEquals("the ink went with it", 1, ui { sheet.marks.size })
        assertTrue("by as much", Math.abs(ui { val o = IntArray(2); sheet.getLocationOnScreen(o); o[1] } - (was - down)) <= 2); shot("b03_scrolled")
        ui { web.scrollTo(0, 0) }; rest(500)
        // Held, the line is taken up and moved, as everywhere else.
        val line = ui { sheet.marks[0].points.copyOf() }; ink(middle("q", .45), middle("q", .45).let { p(it[0], it[1] + 60) }, hold = 900); rest(500)
        assertEquals("still one", 1, ui { sheet.marks.size }); assertTrue("moved", ui { sheet.marks[0].points[1] } > line[1] + 0.005f); shot("b04_moved")
        touch("back", key(R.string.pen_undo)); assertEquals(line[1], ui { sheet.marks[0].points[1] }, 0.001f)
        // Another question has a sheet of its own; coming back, the writing is there again.
        load(html(786, "What is a characteristic of stable air and nothing else at all here?", "Stratiform clouds."), "Question: 786"); assertEquals("a clean sheet", 0, ui { sheet.marks.size })
        load(first, "Question: 785"); assertEquals("kept with its question", 1, ui { sheet.marks.size })

        // Captured: beside the page, with the right choice marked.
        touch("capture", named("Capture")); await<View>("the card", words("Question 785")); await<View>("a choice", says("terrestrial radiation"))
        for (i in 0 until 80) { if (field("busy") == false) break; SystemClock.sleep(500) }; rest(900); shot("b05_captured")
        val pic = field("inkPic") as? String ?: throw AssertionError("no picture of the writing")
        val bmp = android.graphics.BitmapFactory.decodeFile(File(File(ctx.filesDir, "studybook"), pic).path); var red = 0; var dark = 0
        for (y in 0 until bmp.height step 2) for (x in 0 until bmp.width step 2) { val c = bmp.getPixel(x, y); val r = c shr 16 and 255; val g = c shr 8 and 255; if (r > 190 && g < 110) red++; if (r < 70 && g < 70) dark++ }
        note("the picture ${bmp.width}x${bmp.height}: $red red, $dark dark"); assertTrue("the writing is on it", red > 60); assertTrue("and the words of the page", dark > 200)
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, File(File(ctx.getExternalFilesDir(null), "shots"), "b06_picture.jpg").outputStream())
        // The explanation by hand.
        touch("by hand", named("Write by hand")); val pad = await<AnnotatedPageView>("the paper", named("Write your explanation")); ui { pad.requestRectangleOnScreen(Rect(0, 0, pad.width, pad.height), true) }; rest(700)
        val r = box(pad); for (k in 0 until 3) pen((0..30).map { p(r.left + r.width() * (.1 + it * .02), r.top + r.height() * (.2 + k * .16) + 12 * Math.sin(it * .9)) }); rest(600)
        assertEquals("three lines by hand", 3, ui { pad.marks.size }); assertEquals("none of them on the page", 1, ui { sheet.marks.size }); shot("b07_by_hand")
        touch("into the book", named("Add to my book")); rest(1800); shot("b08_added")
        val kept = JSONArray(prefs.getString("study_book_pages", "[]")); assertEquals(1, kept.length()); val hand = PrepBank.handOf(kept.getJSONObject(0)); note("kept: ${kept.getJSONObject(0)}")
        assertEquals("both pictures kept: $hand", listOf("ink", "note"), hand.map { it.substringBefore('_') }); assertEquals("the page is clean again", 0, ui { sheet.marks.size }); assertTrue(hand.all { File(File(ctx.filesDir, "studybook"), it).length() > 500 })

        // The Arabic of the word under the pen.
        WordPop.known["radiation"] = "إشعاع"; WordPop.known["movement"] = "حركة"
        fun hover(q: FloatArray) { val o = box(web); val t = SystemClock.uptimeMillis(); for ((i, a) in listOf(MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE).withIndex()) ui { stylus(t, a, p(q[0] - o.left + i, q[1] - o.top)).let { e -> e.source = android.view.InputDevice.SOURCE_STYLUS; web.dispatchGenericMotionEvent(e); e.recycle() } } }
        val word = at(web, num(web, "(function(){var n=a.firstChild,r=document.createRange();r.setStart(n,12);r.setEnd(n,21);var c=r.getBoundingClientRect();return c.left+c.width/2})()"), num(web, "a.getBoundingClientRect().top+a.getBoundingClientRect().height/2"))
        hover(word); rest(1500); assertTrue("nothing while it is off", anywhere<View>(says("إشعاع")) == null)
        touch("Arabic on", named("Arabic of the word under the pen")); hover(word); await<View>("its Arabic", says("إشعاع")); rest(700); shot("b09_arabic")
        (field("wordPop") as android.widget.PopupWindow).let { w -> ui { w.dismiss() } }
        // Pressed and held, for whom has no pen.
        val q = at(web, num(web, "(function(){var n=a.firstChild,r=document.createRange();r.setStart(n,0);r.setEnd(n,11);return r.getBoundingClientRect().left+20})()"), num(web, "a.getBoundingClientRect().top+a.getBoundingClientRect().height/2"))
        WordPop.known["terrestrial"] = "أرضي"; fingers(q to q, steps = 1, hold = 1200); await<View>("the held word", says("أرضي")); shot("b10_held")
        (field("wordPop") as android.widget.PopupWindow).let { w -> ui { w.dismiss() } }; prefs.edit().putBoolean("sb_translate", false).commit()
        ui { act.finish() }; val book = open(StudyBookReaderActivity::class.java); rest(1500); shot("b11_book"); ui { book.finish() }; rest(1500)
    }

    /** Question 752: all the choices in one row of the page, a short reason under B, and C right after it. */
    /** The bank's screen with its web view answering: on a device only just started the first one may never come up, and is opened again. */
    private fun bankPage(): StudyBookActivity {
        for (k in 1..4) {
            val act = open(StudyBookActivity::class.java); val web = ui { act.javaClass.getDeclaredField("web").apply { isAccessible = true }.get(act) as WebView }; val said = AtomicReference("")
            for (i in 0 until 70) { ui { web.evaluateJavascript("1+1") { said.set(it) } }; SystemClock.sleep(500); if (said.get() == "2") return act }
            note("the web view did not come up, time $k"); if (k < 4) { ui { act.finish() }; rest(2500) } else return act
        }
        throw AssertionError()
    }
    private fun shortReason() {
        prefs.edit().putString("study_last_url", "about:blank").putString("study_book_pages", "[]").commit()
        val act = bankPage()
        fun field(n: String): Any? = ui { act.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(act) }
        fun call(n: String) = ui { act.javaClass.getDeclaredMethod(n).apply { isAccessible = true }.invoke(act) }
        val web = field("web") as WebView
        val why = mapOf("A" to "The airplane would require a groundspeed of 120 knots to travel 15.00 NM in 7.5 minutes.", "C" to "The airplane would require a groundspeed of 116 knots to travel 14.50 NM in 7.5 minutes.",
            "B" to "To determine the distance traveled in 7.5 minutes at 114 knots, first determine the distance traveled per minute (114 ÷ 60 = 1.9). Find 7.5 minutes on the inner scale, above which is 14.25 miles.")
        val said = mapOf("A" to "15.00 NM", "B" to "14.25 NM.", "C" to "14.50 NM.")
        val html = "<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width'></head><body style='font:16px sans-serif'><table><tr><td valign=top width=90>" +
            (1..12).joinToString("") { "<div>$it (3.7.${it + 60})</div>" } + "</td><td valign=top><table><tr><td valign=top width=120>Question: 752</td><td>How far will an aircraft travel in 7.5 minutes with a ground speed of 114 knots?</td></tr></table><table><tr><td>" +
            said.keys.joinToString("") { "<table><tr><td valign=top>$it.</td><td>${said[it]}<div id=x$it style='border:3px solid #888;margin:20px${if (it == "B") "" else ";display:none"}'>Answer ($it) is <b>${if (it == "B") "correct" else "incorrect"}</b>. (FAA-H-8083-25 Chap 16)<br>${why[it]}</div></td></tr></table>" } +
            "</td></tr></table>Mark For Review<div>How Can We Help " + "with the page you are reading today, ".repeat(20) + "</div><button onclick=\"s('A')\">A</button> <button onclick=\"s('B')\">B</button> <button onclick=\"s('C')\">C</button></td></tr></table><script>function s(l){for(var k of 'ABC')document.getElementById('x'+k).style.display=l==k?'':'none'}</script></body></html>"
        ui { web.loadDataWithBaseURL("https://bank.test/q", html, "text/html", "utf-8", null) }
        val up = AtomicReference(""); for (i in 0 until 90) { ui { web.evaluateJavascript("document.body ? document.body.innerText.length : 0") { up.set(it) } }; SystemClock.sleep(500); if ((up.get().toIntOrNull() ?: 0) > 200) break }
        rest(1500); shot("cap7_page"); call("capture")
        fun ch() = (field("pending") as? org.json.JSONObject)?.optJSONArray("ch")
        for (i in 0 until 60) { if (ch()?.optJSONObject(2)?.optString("why").orEmpty().isNotEmpty()) break; SystemClock.sleep(300) }; rest(3000)
        note("captured 752: ${field("pending")}"); assertEquals("three choices", 3, ch()?.length() ?: 0)
        for ((i, l) in listOf("A", "B", "C").withIndex()) { val c = ch()!!.getJSONObject(i); assertEquals(l, c.optString("l")); assertEquals("the words of $l", said[l], c.optString("t")); assertEquals("the reason of $l", why[l], c.optString("why")); assertEquals("$l judged", l == "B", c.optBoolean("ok")) }
        call("addPage"); rest()
        // The way the update before this one kept it: C inside the reason of B.
        val pages = JSONArray(prefs.getString("study_book_pages", "[]")); assertEquals(1, pages.length())
        pages.getJSONObject(0).getJSONArray("ch").apply { getJSONObject(1).put("why", why["B"] + "\n\nC.\t14.50 NM.").put("wx", 1); remove(2) }
        prefs.edit().putString("study_book_pages", pages.toString()).commit(); ui { act.finish() }
        val book = open(StudyBookReaderActivity::class.java); rest(1500); shot("cap8_mended")
        for (t in said.values) await<View>(t) { it is android.widget.TextView && it.text.toString() == t && it.isShown }
        await<View>("the reason of B alone") { it is android.widget.TextView && it.text.toString() == why["B"] && it.isShown }
        ui { book.finish() }
    }

    /** Question 747: the reason sits in the choice's own cell, with an altitude printed as a picture in the middle of its sentence. */
    private fun littlePicture() {
        prefs.edit().putString("study_last_url", "about:blank").putString("study_book_pages", "[]").commit()
        val act = bankPage()
        fun field(n: String): Any? = ui { act.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(act) }
        fun call(n: String) = ui { act.javaClass.getDeclaredMethod(n).apply { isAccessible = true }.invoke(act) }
        val web = field("web") as WebView
        val pic = java.io.ByteArrayOutputStream().also { o -> Bitmap.createBitmap(80, 88, Bitmap.Config.ARGB_8888).also { b -> Canvas(b).run { drawColor(0xFFFFFFFF.toInt())
            val k = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 36f; textAlign = android.graphics.Paint.Align.CENTER }
            drawText("110", 40f, 36f, k); drawRect(4f, 42f, 76f, 46f, k); drawText("30", 40f, 80f, k) } }.compress(Bitmap.CompressFormat.PNG, 100, o) }
        val one = "Dallas Executive Airport (Fig. 25, Area 3) has a segmented blue circle around it depicting Class D airspace. Dallas Executive Airport also underlies Class B airspace as depicted by solid blue lines. The altitudes of the Class B airspace are shown as"
        val two = "to the southeast of the airport. The bottom number denotes the floor of the Class B airspace to be 3,000 feet MSL."
        val html = "<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width'></head><body style='font:16px sans-serif'><table><tr><td valign=top width=90>" +
            (1..12).joinToString("") { "<div>$it (3.7.${it + 60})</div>" } + "</td><td><table><tr><td valign=top width=120>Question: 747</td><td>(Refer to Area 3.) The floor of Class B airspace at DALLAS EXECUTIVE (RBD) airport is</td></tr></table>" +
            "<table><tr><td valign=top>A.</td><td>3,000 feet MSL.<div style='border:3px solid #888;margin:20px'>Answer (A) is <b>correct</b>. (SEC and 14 CFR 71.9)<br>$one <img style='vertical-align:middle;margin:0 8px' width=40 height=44 src='data:image/png;base64," +
            android.util.Base64.encodeToString(pic.toByteArray(), android.util.Base64.NO_WRAP) + "'> $two</div></td></tr><tr><td>B.</td><td>3,100 feet MSL.</td></tr><tr><td>C.</td><td>at the surface.</td></tr></table>Mark For Review</td></tr></table></body></html>"
        ui { web.loadDataWithBaseURL("https://bank.test/q", html, "text/html", "utf-8", null) }
        val up = AtomicReference(""); for (i in 0 until 90) { ui { web.evaluateJavascript("document.body ? document.body.innerText.length : 0") { up.set(it) } }; SystemClock.sleep(500); if ((up.get().toIntOrNull() ?: 0) > 200) break }
        rest(1500); shot("cap4_page"); call("capture")
        fun a() = (field("pending") as? org.json.JSONObject)?.optJSONArray("ch")?.optJSONObject(0)
        for (i in 0 until 60) { if (a()?.optString("why").orEmpty().any { InlineArt.has(it) }) break; SystemClock.sleep(300) }; rest(3000); shot("cap5_read")
        val got = field("pending") as? org.json.JSONObject ?: throw AssertionError("nothing was read off the page"); note("captured 747: " + got.toString().take(1500))
        assertEquals("the choice alone", "3,000 feet MSL.", a()!!.optString("t")); assertEquals("one sentence, its picture in it", "$one [small picture] $two", InlineArt.plain(a()!!.optString("why"), got.optJSONArray("inl")))
        assertEquals("one picture", 1, got.optJSONArray("inl")?.length() ?: 0)
        call("addPage"); rest()
        // A page kept before the reason was told apart from its choice is shown right too.
        val pages = JSONArray(prefs.getString("study_book_pages", "[]")); assertEquals(1, pages.length())
        pages.getJSONObject(0).getJSONArray("ch").getJSONObject(1).put("t", "3,100 feet MSL. Answer (B) is incorrect. An old page.")
        prefs.edit().putString("study_book_pages", pages.toString()).commit(); ui { act.finish() }
        val book = open(StudyBookReaderActivity::class.java); rest(1500); shot("cap6_book")
        for (t in listOf("3,000 feet MSL.", "3,100 feet MSL.")) await<View>(t) { it is android.widget.TextView && it.text.toString() == t && it.isShown }
        await<View>("the sentence with its picture") { it is android.widget.TextView && it.isShown && it.text.toString().let { t -> t.startsWith(one) && t.endsWith(two) && t.any { c -> InlineArt.has(c) } } }
        ui { book.finish() }
    }

    /** Every maneuver of the book opens and draws; a few are photographed, and the animated ones play. */
    @Test fun book() {
        prefs.edit().putBoolean("map_disclaimer_seen", true).commit()
        val all = JeppBookActivity.maneuvers(ctx).map { it.second.getInt("no") }
        assertEquals((1..40).toList(), all)
        assertEquals(all, ManeuverBook.ENTRIES.map { it.no })
        // These pages play an animation, so the app is never idle: started without waiting for that, and waited for by what is on the screen.
        fun start(i: Intent) = ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        fun column(what: String, title: String): android.widget.ScrollView {
            await<View>(what) { it is android.widget.TextView && it.text.toString().startsWith(title) && it.isShown }
            return await("$what scroll") { it is android.widget.ScrollView && it.isShown && it.height > 0 && it.getChildAt(0).height > 0 }
        }
        for (no in all) {
            start(Intent(ctx, JeppBookActivity::class.java).putExtra(JeppBookActivity.EXTRA_NO, no))
            val scroll = column("maneuver $no", "$no — ")
            assertTrue("maneuver $no has a page", ui { scroll.getChildAt(0).height } > 1500)
            if (no in listOf(9, 15, 21, 25, 32, 35)) {
                SystemClock.sleep(1500)
                val step = ui { scroll.height * 9 / 10 }
                for (k in 0..2) { ui { scroll.scrollTo(0, step * k) }; SystemClock.sleep(500); shot("book%02d_%d".format(no, k)) }
                ui { scroll.scrollTo(0, scroll.getChildAt(0).height) }; SystemClock.sleep(500); shot("book%02d_end".format(no))
            }
        }
        start(Intent(ctx, JeppBookActivity::class.java)); column("contents", "Private Pilot"); SystemClock.sleep(800); shot("book_contents")
        for (m in Maneuvers.ALL) { val an = m.anim(); for (k in 0..40) an.at(k / 40f) }
        for (id in listOf("climb", "emer_desc", "unusual_high", "unusual_low")) {
            start(Intent(ctx, ManeuversActivity::class.java).putExtra(ManeuversActivity.EXTRA_ID, id))
            val m = Maneuvers.byId(id)!!; await<View>(id) { it is android.widget.TextView && it.text.toString() == m.line && it.isShown }
            SystemClock.sleep(5000); shot("anim_$id")
        }
        start(Intent(ctx, ManeuversActivity::class.java)); await<View>("list") { it is android.widget.TextView && it.text.toString() == Maneuvers.byId("climb")!!.title }
        SystemClock.sleep(1500); shot("maneuvers_list")
        // The flight computer on the E6B page, both sides of it.
        start(Intent(ctx, E6bActivity::class.java)); tap(await<View>("computer") { it is android.widget.TextView && it.text.toString().startsWith("Flight computer") && it.isShown })
        val fc = await<FlightComputer>("flight computer") { it is FlightComputer && it.isShown }; settled(fc); turnTo70(fc, "e6b_computer")
        tap(p(box(fc).left + ui { fc.windAt() }[0], box(fc).top + ui { fc.windAt() }[1])); rest(); shot("e6b_wind"); assertTrue("the wind side behind it", anywhere<WindSide> { it is WindSide && it.isShown } != null)
        note("book: ${all.size} maneuvers opened, ${Maneuvers.ALL.size} animated")
    }

    private fun turnTo70(fc: FlightComputer, name: String) {
        val o = box(fc); fun place(deg: Double, part: Float) = ui { fc.place(deg, part) }.let { p(o.left + it[0], o.top + it[1]) }
        // Round in two goes, as a hand does.
        val from = FlightDisc.angle(70.0) + ui { fc.turn }; val way = ((-from + 180) % 360 + 360) % 360 - 180
        drag(place(from, .7f), place(from + way / 2, .7f)); drag(place(from + way / 2, .7f), place(from + way, .7f)); tap(place(0.0, .9f)); rest(300); shot(name)
        note("70 under the 10: arrow ${ui { fc.arrow() }}, ${ui { fc.atLine() }}"); assertEquals("speed under the arrow", 85.7, ui { fc.arrow() }.toDouble(), 1.5)
        assertTrue("the red line reads both scales", ui { fc.atLine() }?.contains("over") == true)
    }

    /** The book's page: its parts side by side, written on by one tray, and the writing on its words when the tablet is turned or another explanation is opened. */
    @Test fun page() {
        fun choice(l: String, t: String, why: String, ok: Boolean) = JSONObject().put("l", l).put("t", t).put("why", why).put("ok", ok).apply { if (!ok) put("vid", "https://bank.test/v$l").put("vidName", "v$l.mp4") }
        val first = JSONObject().put("kind", "qa").put("at", 1234567L).put("n", "778").put("t", "TAKEOFF & LANDING").put("unit", "Study Unit 5: Airplane Performance").put("sub", "Subunit 9: Landing Distance").put("acs", "PA.I.F.K1").put("src", "FAA-H-8083-25 Chap 11")
            .put("q", "(Refer to Figure 38.) Determine the approximate landing ground roll distance.\nPressure altitude\tSea level\nHeadwind\t4 kts\nTemperature\tStd").put("img", "fig.png")
            .put("ch", JSONArray().put(choice("A", "356 feet.", "This would be the ground roll with an 8-kt., not a 4-kt., headwind.", false)).put(choice("B", "401 feet.", "At sea level, the ground roll is 445 feet. The headwind of 4 kt. means that the landing distance is reduced by 10%. The result is 401 ft. (445 ft. x 90%).", true)).put(choice("C", "490 feet.", "Ground roll is reduced, not increased, to account for headwind.", false)))
            .put("ai", "## The answer\n**B** is correct: 445 x 0.90 = **401 ft**.\n\n## Key point\nHeadwind shortens the roll.").put("aiv", 3).put("solve", "1. Sea level column, ground roll: **445 ft**\n2. Temperature is standard, so nothing to change\n3. Headwind 4 kts = one step of 10%: 445 x 0.90 = **401 ft**\n4. Compare it with the choices: it is B")
        // Written on with the earlier pens: a line, a highlight, a box, a right angle and joined points.
        fun old(c: Long, w: Double, k: Int, vararg p: Double) = JSONObject().put("c", c.toInt()).put("w", w).put("p", JSONArray().apply { p.forEach { put(it) } }).apply { if (k > 0) put("k", k) }
        val second = JSONObject().put("kind", "qa").put("at", 1234568L).put("n", "779").put("t", "TAKEOFF & LANDING").put("unit", "Study Unit 5: Airplane Performance").put("q", "A question written on with the earlier pens.").put("ans", "A")
            .put("ch", JSONArray().put(JSONObject().put("l", "A").put("t", "The first.")).put(JSONObject().put("l", "B").put("t", "The second.")))
            .put("ink", JSONArray().put(old(0xFFFF375F, 3.5, 0, .05, .2, .5, .2)).put(old(0x66FFD60A, 18.0, 0, .05, .13, .5, .13)).put(old(0xFF30D158, 3.5, 0, .6, .1, .8, .1, .8, .2, .6, .2, .6, .1)).put(old(0xFF64D2FF, 3.5, 2, .6, .25, .8, .25, .8, .35)).put(old(0xFFBF5AF2, 3.5, 1, .1, .4, .3, .45, .5, .4)))
        val third = JSONObject().put("kind", "note").put("at", 1234569L).put("t", "WEATHER").put("unit", "Study Unit 8: Aviation Weather").put("head", "8.2 Temperature inversions").put("plist", JSONArray().put(JSONObject().put("d", 0).put("m", "1.").put("t", "An inversion is a layer in which it gets warmer with height.")).put(JSONObject().put("d", 1).put("m", "a.").put("t", "It forms on clear, still nights.")))
        val many = JSONArray().put(first).put(second).put(third); for (i in 0 until 60) many.put(question(i))
        prefs.edit().putString("study_book_pages", many.toString()).putString("study_tab", "all").putBoolean("study_book_auto", false).putInt("study_book_at", 0).putBoolean("finger_draws", false).putInt("tray_kind", 0).putBoolean("pen_straight", false).putInt("pen_night_color", 0xFFFF453A.toInt())
            .putBoolean("sb_translate", false).remove("book_tray_wide").remove("book_tray_tall").commit()
        val act = open(StudyBookReaderActivity::class.java); dev.setOrientationLeft(); rest(2500); if (ui { act.resources.configuration.let { it.screenWidthDp < it.screenHeightDp } }) { dev.setOrientationNatural(); rest(2500) }
        fun turned(wide: Boolean) { for (left in listOf(true, false)) { if (left) dev.setOrientationLeft() else dev.setOrientationNatural(); rest(2500); if (ui { act.resources.configuration.let { it.screenWidthDp > it.screenHeightDp } } == wide) return } }
        val sheet = await<AnnotatedPageView>("the sheet", named("The page to write on"))
        fun saved(i: Int): JSONObject { ui { act.javaClass.getDeclaredMethod("save").apply { isAccessible = true }.invoke(act) }; return JSONArray(prefs.getString("study_book_pages", "[]")).getJSONObject(i) }
        fun on(part: String, i: Int = 0) = saved(i).optJSONObject("pen")?.optJSONObject(part)?.optJSONArray("m")?.length() ?: 0
        await<View>("the question", says("Question 778")); await<View>("a value of its own", words("Sea level")); await<View>("its explanation", says("Headwind shortens")); shot("page01_wide")

        // The pen on the question, on the figure and on the explanation, each kept with its part.
        touch("the pens", named("Write on the page")); await<View>("the tray") { it is PenTray && it.isShown }; rest(700); shot("page02_pens")
        val right = await<View>("a choice", says("401 feet.")); fun under(v: View) = box(v).let { b -> p(b.left + 4, b.bottom - 6) to p(b.left + minOf(b.width(), 260), b.bottom - 6) }
        under(right).let { ink(it.first, it.second) }; rest(400); assertEquals("on the question", 1, on("q"))
        val fig = await<View>("figure") { it is SbUi.Pic && it.isShown }; val f = settled(fig); ink(p(f.left + f.width() * .3, f.top + f.height() * .3), p(f.left + f.width() * .6, f.top + f.height() * .3)); rest(400); assertEquals("on the figure", 1, on("f:fig.png"))
        val told = await<View>("the words", says("Headwind shortens")); settled(told); val t = box(told); if (t.bottom - 60 < box(ui { sheet.parent.parent as View }).bottom - 200) { ink(p(t.left + 30, t.bottom - 60), p(t.left + 300, t.bottom - 60)); rest(400); assertEquals("on the explanation", 1, on("ai")) }
        shot("page03_written"); note("pen: " + saved(0).optJSONObject("pen"))

        // Turned, the words keep their lines and the ink stays on them.
        fun gapTo(v: View, k: Int): FloatArray { val b = box(v).let { b -> var e = 1f; ui { var u: View? = v; while (u != null) { e *= u.scaleX; u = u.parent as? View } }; Rect(b.left, b.top, b.left + (b.width() * e).toInt(), b.top + (b.height() * e).toInt()) }; val s = box(sheet); val m = ui { sheet.marks[k].points.copyOf() }; val w = s.width().toFloat(); return floatArrayOf((s.left + m[0] * w - b.left) / b.width(), (s.top + m[1] * w - b.top) / b.height()) }
        val g0 = gapTo(right, 0); val f0 = gapTo(fig, 1); turned(false); shot("page04_tall")
        val right2 = await<View>("the choice again", says("401 feet.")); val g1 = gapTo(right2, 0); note("line under the choice: ${g0.toList()} then ${g1.toList()}")
        val fig2 = await<View>("the figure again") { it is SbUi.Pic && it.isShown }; val f1 = gapTo(fig2, 1)
        assertEquals("still under its words", g0[1], g1[1], 0.12f); assertEquals("where they begin", g0[0], g1[0], 0.05f); assertEquals("on the figure, across", f0[0], f1[0], 0.02f); assertEquals("and down", f0[1], f1[1], 0.02f)
        turned(true); assertEquals("nothing lost", listOf(1, 1), listOf(on("q"), on("f:fig.png")))

        // Another explanation in its place: what was written on the first goes with it, and comes back with it.
        val n = ui { sheet.marks.size }; val ai = on("ai"); touch("put away", key(R.string.pen_done)); touch("step by step", named("Step by step")); await<View>("the steps", says("one step of 10%")); rest(500); shot("page05_steps"); assertEquals("its ink went with it", n - ai, ui { sheet.marks.size })
        touch("simple", named("Simple")); await<View>("the first again", says("Headwind shortens")); rest(500); assertEquals("and is back", n, ui { sheet.marks.size })

        // Points joined, and a right angle, among the shapes.
        touch("the pens", named("Write on the page")); rest(500); val q = box(await<View>("the question", says("Determine the approximate"))); fun at(x: Double, y: Double) = p(q.left + q.width() * x, q.top + q.height() * y + 30)
        val before = on("q"); touch("shapes", key(R.string.pen_shapes)); touch("join", key(R.string.pen_join)); for ((x, y) in listOf(.1 to .1, .35 to .9, .6 to .2)) { val a = at(x, y); ink(a, a); rest(250) }
        fun last(): JSONObject = saved(0).getJSONObject("pen").getJSONObject("q").getJSONArray("m").let { it.getJSONObject(it.length() - 1) }
        shot("page06_joined"); assertEquals("one line of points", before + 1, on("q")); assertEquals("POLY", last().getString("t")); assertEquals(6, last().getJSONArray("p").length())
        touch("one back", key(R.string.pen_undo)); assertEquals("one point back", 4, last().getJSONArray("p").length()); touch("again", key(R.string.pen_redo)); assertEquals(6, last().getJSONArray("p").length())
        at(.6, .2).let { ink(it, it) }; rest(300); assertEquals("ended, no new point", 6, last().getJSONArray("p").length())
        touch("shapes", key(R.string.pen_shapes)); touch("right angle", key(R.string.pen_corner)); ink(at(.7, .1), at(.9, .9)); rest(400); assertEquals("CORNER", last().getString("t")); last().getJSONArray("p").let { a -> assertEquals(6, a.length()); assertEquals(a.getDouble(1), a.getDouble(3), 1e-6); assertEquals(a.getDouble(2), a.getDouble(4), 1e-6) }; shot("page07_corner")
        // The pen turned over rubs out.
        val c = at(.9, .5); rub(p(c[0] - 60, c[1]), p(c[0] + 60, c[1])); rest(400); assertEquals("rubbed out", before + 1, on("q")); assertTrue("its frame with it", ui { sheet.selected } == null)
        // A tap of the finger still presses what is under the sheet: the video's card.
        tap(await<View>("video", named("Video of A"))); await<View>("its choices", words("Watch online")); shot("page08_video"); dev.pressBack(); rest(600)
        if (anywhere<View>(words("Watch online")) != null) { tap(p(box(sheet).left + 20, 300)); rest(500) }
        if (anywhere<View> { it is PenTray && it.isShown } != null) touch("put away", key(R.string.pen_done))

        // A page written on with the earlier pens: as it was laid out, its ink in its place.
        touch("next", named("The next page")); await<View>("the older page", says("written on with the earlier pens")); rest(700); shot("page09_older"); val kinds = ui { sheet.marks.map { it.tool.name } }; note("older ink: $kinds")
        assertEquals(listOf("PEN", "HIGHLIGHT", "RECT", "CORNER", "POLY"), kinds); assertEquals("its place", .2f, ui { sheet.marks[0].points[1] }, 0.001f); assertEquals("kept as it was", 5, saved(1).getJSONArray("ink").length()); assertEquals(5, on("page", 1))
        touch("next", named("The next page")); await<View>("the lesson", says("Temperature inversions")); shot("page10_lesson")
        // The note grows under what is written in it.
        touch("the pens", named("Write on the page")); val nt = settled(await<View>("my note", words("My note"))); if (nt.bottom + 200 < box(ui { sheet.parent.parent as View }).bottom - 160) { ink(p(nt.left + 10, nt.bottom + 70), p(nt.left + 400, nt.bottom + 70)); rest(500); assertEquals("on the note", 1, on("note", 2)); shot("page11_note") }
        touch("put away", key(R.string.pen_done))

        // The contents: by subject, and by a number.
        touch("contents", named("Contents")); val find = await<android.widget.EditText>("search") { it is android.widget.EditText && it.hint == "Number or word" }; rest(700); shot("page12_contents")
        ui { find.setText("745") }; rest(700); shot("page13_found"); touch("the question", says("number 745")); await<View>("opened", says("Question 745"))
        touch("the tab", named("Lessons")); await<View>("one lesson", named("Page 1 / 1")); touch("more", named("More")); shot("page14_more"); ui { act.finish() }; rest(800)
        prefs.edit().putString("study_tab", "all").putBoolean("study_book_auto", true).commit()
    }

    @Test fun map() {
        val act = open(MapActivity::class.java); rest(2500)
        for (k in 1..5) { if (act.isFinishing || act.window.decorView.let { ui { it.hasWindowFocus() } }) break; shot("map0_dialog"); dev.pressBack(); rest(800); clearNotice() }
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
            // On the chart itself: below it is the strip of numbers.
            val far = if (tag == "low") .25 else .64
            drag(p(all.width() * .08, all.height() * far), p(all.width() * .28, all.height() * (far + .03)))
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

    /** What is written on the chart is on the ground: real miles and courses, and it goes where the chart goes. */
    @Test fun chart() {
        val old = File(ctx.filesDir, "map_ink.json"); old.delete()
        File(ctx.filesDir, "aviation/navaids").apply { mkdirs() }.let { File(it, "35_-115.json").writeText(
            """[{"id":"BLD","type":"VORTAC","name":"BOULDER CITY","lat":35.9958,"lon":-114.8636,"freq":116.7,"mag_dec":"15E"}]""") }
        prefs.edit().putFloat("map_lat", 35.93f).putFloat("map_lon", -114.95f).putFloat("map_zoom", 10.5f).putBoolean("track_up_on", false)
            .putFloat("ink_x", 0f).putFloat("ink_y", 0f).putFloat("fc_scale", 1f).putBoolean("ink_numbers", true).commit()
        val act = open(MapActivity::class.java); rest(2500)
        for (k in 1..5) { if (act.isFinishing || ui { act.window.decorView.hasWindowFocus() }) break; dev.pressBack(); rest(800); clearNotice() }
        assertTrue(!act.isFinishing)
        val ink = act.mapInk!!; val g = ink.ground!!
        val map = await<org.osmdroid.views.MapView>("the chart") { it is org.osmdroid.views.MapView && it.isShown }
        val all = box(ink)
        fun at(x: Double, y: Double) = p(all.left + all.width() * x, all.top + all.height() * y)
        fun geo(q: FloatArray) = ui { g.now().geo(q[0] - all.left, q[1] - all.top) }
        fun count() = JSONArray(ui { ink.exportGround() }).length()
        fun pick(name: String) {
            tap(await<View>("map tools") { it.contentDescription == "Tools" && it.isShown }); rest(300)
            val t = await<View>(name) { it.contentDescription == name && it.isShown }; tap(t); rest(300)
        }
        ui { InkSheet.toggle(act) }; rest(800)
        shot("chart0")
        assertTrue("no straightedge and no airplane on the chart", anywhere<View> { (it.contentDescription == "plane" || it.contentDescription == "ruler") } == null)

        pick("measure")
        val a = at(.25, .55); val b = at(.7, .35); val ga = geo(a); val gb = geo(b)
        drag(a, b); rest(300); shot("chart1_measure")
        val nm = Nav.distanceNm(ga.latitude, ga.longitude, gb.latitude, gb.longitude)
        val said = ui { ink.said }; note("measure: $said, the chart says %.2f".format(nm))
        // An end may settle on an airport within a fingertip: 13 dp at each end at the most.
        val slack = 28 * act.resources.displayMetrics.density / ui { g.pxPerNm(g.now(), ga.latitude, ga.longitude) }
        assertTrue("real miles: $said for $nm", said.contains(" NM") && Math.abs(said.substringBefore(" NM").toDouble() - nm) <= slack)
        assertEquals(1, count())

        // Two fingers with a tool in the hand: the chart zooms, nothing is written, and the line stays on its ground.
        val ground = ui { ink.exportGround() }; val z = ui { map.zoomLevelDouble }
        fingers(at(.42, .5) to at(.25, .5), at(.55, .5) to at(.72, .5), steps = 40); rest(900); shot("chart2_zoomed")
        note("zoom $z -> ${ui { map.zoomLevelDouble }}")
        assertTrue("two fingers zoom the chart", ui { map.zoomLevelDouble } > z + .3)
        assertEquals("the line is where it was on the ground", ground, ui { ink.exportGround() }); assertEquals("the same miles", said, ui { ink.said })
        fingers(at(.72, .5) to at(.55, .5), at(.25, .5) to at(.42, .5), steps = 40); rest(900)
        ui { map.controller.setZoom(10.5); map.controller.setCenter(org.osmdroid.util.GeoPoint(35.93, -114.95)) }; rest(600)
        // Turned chart: the same ground, the same reading.
        ui { map.mapOrientation = 40f; map.invalidate() }; rest(600); shot("chart3_turned"); assertEquals(said, ui { ink.said })
        val q = at(.4, .4); val gq = geo(q); val back = ui { g.now().screen(gq.latitude, gq.longitude) }
        assertTrue("there and back on a turned chart", Math.hypot((back[0] + all.left - q[0]).toDouble(), (back[1] + all.top - q[1]).toDouble()) < 2)
        ui { map.mapOrientation = 0f; map.invalidate() }; rest(600)

        // A long press picks a line up, with the tool in the hand and with the open hand: moved, longer, put down, taken back.
        fun marks0() = JSONArray(ui { ink.exportGround() })
        fun g0() = marks0().getJSONObject(0).getJSONArray("g").toString()
        fun ends() = marks0().getJSONObject(0).getJSONArray("g").let { q -> ui { InkGround.geoOf(q.getDouble(0), q.getDouble(1)).let { a -> g.now().screen(a.latitude, a.longitude) } + InkGround.geoOf(q.getDouble(2), q.getDouble(3)).let { a -> g.now().screen(a.latitude, a.longitude) } } }
        fun part(k: Double) = ends().let { v -> p(all.left + v[0] + (v[2] - v[0]) * k, all.top + v[1] + (v[3] - v[1]) * k) }
        val was0 = g0(); val c1 = part(.3); fingers(c1 to p(c1[0] + 150, c1[1] + 260), hold = 700); shot("chart3b_held")
        assertTrue("picked up with the tool", ui { ink.holding }); assertEquals("nothing new written", 1, count()); assertTrue("moved", g0() != was0)
        val long0 = ends().let { Math.hypot((it[2] - it[0]).toDouble(), (it[3] - it[1]).toDouble()) }
        val e2 = part(1.0); drag(e2, p(e2[0] - 420, e2[1] + 60)); shot("chart3c_shorter")
        val long1 = ends().let { Math.hypot((it[2] - it[0]).toDouble(), (it[3] - it[1]).toDouble()) }
        note("held line $long0 -> $long1, ${ui { ink.said }}"); assertTrue("shorter", long1 < long0 * .8)
        tap(at(.85, .7)); assertTrue("put down", !ui { ink.holding }); assertEquals("a tap to put it down writes nothing", 1, count())
        ui { ink.undo(); ink.undo() }; assertEquals("both taken back", was0, g0())
        val tools = await<View>("map tools") { it.contentDescription == "Tools" && it.isShown }; val palm = await<View>("hand") { it.contentDescription == "hand" && it.isShown }
        tap(palm); rest(300); shot("chart3d_hand"); assertTrue("only the hand is lit", ui { palm.isSelected && !tools.isSelected })
        val c2 = ui { map.mapCenter.longitude }; val h1 = part(.3); fingers(h1 to p(h1[0] + 40, h1[1] + 260), hold = 700); shot("chart3e_hand_held")
        assertTrue("picked up with the hand", ui { ink.holding }); assertTrue("moved by the hand", g0() != was0); assertEquals("the chart stood still", c2, ui { map.mapCenter.longitude }, 1e-6)
        tap(at(.85, .7)); assertTrue(!ui { ink.holding }); rest(700); shot("chart3f_down")
        assertTrue("the tap that puts it down opens nothing", ui { act.window.decorView.hasWindowFocus() }); ui { ink.undo() }; assertEquals(was0, g0())
        // Without the hold the same finger moves the chart.
        // Several times over, to and fro: it must never be missed.
        for (k in 1..6) {
            val from = ui { map.mapCenter.longitude }; val way = if (k % 2 == 1) 300 else -300
            val h2 = part(.3); fingers(h2 to p(h2[0] + way, h2[1]), steps = 30); rest(700); if (k == 1) shot("chart3f_quick")
            val to = ui { map.mapCenter.longitude }; note("quick $k: held ${ui { ink.holding }}, line moved ${g0() != was0}, centre $from -> $to")
            assertTrue("a quick finger moves the chart, time $k", (from - to) * way > 1); assertEquals(was0, g0())
        }
        tap(tools); rest(300); assertTrue("one tap gives the tool back", ui { tools.isSelected && !palm.isSelected }); assertEquals(InkSheet.Tool.MEASURE, ui { ink.tool })
        ui { map.controller.setCenter(org.osmdroid.util.GeoPoint(35.93, -114.95)) }; rest(600)

        pick("radial")
        for (i in 0 until 40) { if (ui { g.now().screen(35.9958, -114.8636).let { v -> g.vorNear(g.now(), v[0], v[1]) } } != null) break; rest(150) }
        val v = ui { g.now().screen(35.9958, -114.8636) }; val vor = p(all.left + v[0], all.top + v[1]); val end = at(.35, .3); val ge = geo(end)
        drag(vor, end); rest(300); shot("chart4_radial")
        val r = ((Nav.bearingTrue(35.9958, -114.8636, ge.latitude, ge.longitude) - 15 + 360) % 360)
        note("radial: ${ui { ink.said }}, worked out %.1f".format(r))
        assertEquals("BLD R-%s · %.1f NM".format(Nav.deg(r).dropLast(1), Nav.distanceNm(35.9958, -114.8636, ge.latitude, ge.longitude)), ui { ink.said })

        pick("circle"); tap(at(.3, .68)); rest(300); shot("chart5_circle"); assertEquals("5.0 NM", ui { ink.said })
        pick("off"); drag(at(.2, .75), at(.8, .25)); rest(200); tap(at(.42, .48)); rest(300); shot("chart6_off")
        note("off: ${ui { ink.said }}"); assertTrue(ui { ink.said }.contains("left · Turn") && ui { ink.said }.contains("right →"))
        assertEquals(4, count())
        pick("pen"); tap(at(.6, .6)); rest(300); shot("chart6b_dot"); assertEquals("the pen's dot", 5, count())
        rub(at(.6, .58), at(.6, .62)); rest(300); assertEquals("the dot rubbed out", 4, count()); tap(at(.6, .6)); rest(300); assertEquals(5, count())
        ui { ink.undo() }; assertEquals(4, count())
        // The right angle among the shapes, and the slide rule over the chart.
        tap(await<View>("map tools") { it.contentDescription == "Tools" && it.isShown }); rest(300); tap(await<View>("shapes") { it.contentDescription == "shape" && it.isShown }); rest(300); shot("chart6c_shapes")
        tap(await<View>("right angle") { it.contentDescription == "shape corner" && it.isShown }); rest(300); drag(at(.55, .55), at(.8, .7)); rest(300); shot("chart6d_corner"); assertEquals(5, count()); ui { ink.undo() }; assertEquals(4, count())
        tap(await<View>("map tools") { it.contentDescription == "Tools" && it.isShown }); rest(300); tap(await<View>("disc") { it.contentDescription == "disc" && it.isShown }); rest(500)
        val fc = await<FlightComputer>("flight computer") { it is FlightComputer && it.isShown }; turnTo70(fc, "chart6e_disc"); assertEquals(4, count())
        tap(await<View>("map tools") { it.contentDescription == "Tools" && it.isShown }); rest(300); tap(await<View>("disc") { it.contentDescription == "disc" && it.isShown }); rest(300)
        assertTrue("the slide rule is away", anywhere<FlightComputer> { it is FlightComputer && it.isShown } == null)

        tap(await<View>("map tools") { it.contentDescription == "Tools" && it.isShown }); rest(300)
        tap(await<View>("Plotter") { it is android.widget.TextView && it.text == "Plotter" && it.isShown }); rest(500); shot("chart7_plotter")
        val pl = await<PlotterSheet>("plotter on the chart") { it is PlotterSheet }; val read = ui { pl.reading() }; note("plotter: $read")
        ui { map.controller.setZoom(9.8) }; rest(700); assertEquals("the plotter lies on the ground", read, ui { pl.reading() })
        ui { map.controller.setZoom(10.5) }; rest(500)
        // Two fingers on it stretch it; + makes it bigger, and that is kept.
        val span = { ui { Math.hypot((pl.ends()[2] - pl.ends()[0]).toDouble(), (pl.ends()[3] - pl.ends()[1]).toDouble()) } }
        val l0 = span(); val e0 = ui { pl.ends() }
        fun on(k: Double) = p(all.left + e0[0] + (e0[2] - e0[0]) * k, all.top + e0[1] + (e0[3] - e0[1]) * k)
        fingers(on(.35) to on(.2), on(.65) to on(.8), steps = 20); rest(300); shot("chart7b_plotter_stretched")
        note("plotter stretched $l0 -> ${span()}"); assertTrue("two fingers stretch the plotter", span() > l0 * 1.5)
        val s0 = Instrument.size
        repeat(3) { tap(await<View>("Bigger") { it.contentDescription == "Bigger" && it.isShown }); rest(150) }
        shot("chart7c_bigger"); assertTrue("instruments got bigger", Instrument.size > s0 * 1.3f); assertEquals(Instrument.size, prefs.getFloat("ins_size", 0f), .001f)
        ui { Instrument.resize(act, s0 / Instrument.size) }; rest(300)
        tap(await<View>("map tools") { it.contentDescription == "Tools" && it.isShown }); rest(300)
        tap(await<View>("Computer") { it is android.widget.TextView && it.text == "Computer" && it.isShown }); rest(500)
        val size = await<View>("Size") { it.contentDescription == "Size" && it.isShown }; val card = ui { size.parent as View }; val sb = box(size)
        shot("chart8_computer"); drag(p(sb.exactCenterX(), sb.exactCenterY()), p(sb.exactCenterX() + 200, sb.exactCenterY() + 200)); shot("chart9_computer_big")
        assertTrue("the computer got bigger", ui { card.scaleX } > 1.1f)

        // Put away: the writing stays on the chart and the finger moves it; opened again tomorrow, it is still there.
        ui { InkSheet.toggle(act) }; rest(500); shot("chart10_away")
        assertEquals(InkSheet.Tool.HAND, ui { ink.tool }); assertEquals(4, count())
        val c0 = ui { map.mapCenter.longitude }; drag(at(.7, .6), at(.4, .6)); rest(500); assertTrue("one finger moves the chart", ui { map.mapCenter.longitude } > c0)
        val ruler = await<View>("ruler button") { it.contentDescription == "Ruler" && it.isShown }; tap(ruler); rest(200)
        drag(at(.3, .3), at(.75, .45)); rest(400); shot("chart11_ruler")
        // The ruler slides by its middle, keeping what it measures; a tap on it puts it away.
        val before = await<android.widget.TextView>("ruler reading") { it is android.widget.TextView && it.isShown && Regex("[\\d.]+ nm").matches(it.text) }.let { t -> ui { t.text.toString() } }
        note("ruler: $before"); val mc = ui { map.mapCenter.longitude }
        drag(at(.525, .375), at(.525, .55)); rest(400); shot("chart11b_slid"); assertEquals("the chart stood still", mc, ui { map.mapCenter.longitude }, 1e-9)
        assertTrue("still there", anywhere<View> { it is android.widget.TextView && it.isShown && Regex("[\\d.]+ nm").matches(it.text) } != null)
        tap(at(.525, .55)); rest(600); assertTrue("a tap puts it away", anywhere<View> { it is android.widget.TextView && it.isShown && Regex("[\\d.]+ nm").matches(it.text) } == null)
        ui { act.finish() }; rest(1200)
        val again = open(MapActivity::class.java); rest(2500); shot("chart12_again")
        assertEquals("kept for next time", 4, JSONArray(ui { again.mapInk!!.exportGround() }).length())
        ui { again.mapInk!!.clear(); again.finish() }; rest(500)
    }

    // ---------------------------------------------------------------- test prep

    private fun words(t: String) = { v: View -> v is android.widget.TextView && v.text.toString() == t && v.isShown }
    private fun says(t: String) = { v: View -> v is android.widget.TextView && v.text.toString().contains(t) && v.isShown }
    private fun named(t: String) = { v: View -> v.contentDescription?.toString() == t && v.isShown }
    /** Pressed as a finger does, wherever on the page it is. */
    private fun touch(what: String, ok: (View) -> Boolean) { val v = await<View>(what, ok); ui { v.requestRectangleOnScreen(Rect(0, 0, v.width, v.height), true) }; rest(350); tap(v); rest(450) }
    private fun now(): android.app.Activity = ui { androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).first() }
    private fun <A : android.app.Activity> comes(c: Class<A>): A { for (i in 0 until 60) { val a = try { now() } catch (e: Exception) { null }; if (a != null && c.isInstance(a)) { rest(900); return c.cast(a)!! }; SystemClock.sleep(200) }; shot("missing_${c.simpleName}"); throw AssertionError("never opened: ${c.simpleName}") }

    private val subjects = listOf("AIRSPACE" to "PA.I.E.K2", "WEATHER" to "PA.I.C.K3", "REGULATIONS" to "PA.I.A.K1", "PERFORMANCE" to "PA.I.F.K2", "SYSTEMS" to "PA.I.G.K1")
    private fun question(i: Int) = JSONObject().put("kind", "qa").put("at", 50000L + i).put("n", "${700 + i}").put("t", subjects[i % 5].first).put("acs", subjects[i % 5].second)
        .put("q", "Made-up question number ${700 + i}: when a pilot plans the flight number $i, what must be looked at first, and in what order does the rest follow?" + if (i % 6 == 0) " (Refer to the figure.)" else "")
        .put("ch", JSONArray().also { a -> for ((k, l) in listOf("A", "B", "C").withIndex()) a.put(JSONObject().put("l", l).put("t", "Choice $l of question ${700 + i}, written out as long as a real one.").put("ok", k == i % 3)
            .put("why", "The reason for $l: this is " + (if (k == i % 3) "correct" else "wrong") + ", as the handbook explains.")) })
        .put("ans", "ABC".substring(i % 3, i % 3 + 1)).also { if (i % 6 == 0) it.put("img", "fig.png") }

    @Test fun prep() {
        File(ctx.filesDir, "prep.json").delete(); PrepStore.forget()
        val twin = question(3).put("at", 60000L)
        prefs.edit().putString("study_book_pages", JSONArray().also { a -> for (i in 0 until 66) a.put(question(i)); a.getJSONObject(3).put("e", "my own note"); a.put(twin) }.toString()).commit()
        val hub = open(PrepActivity::class.java); await<View>("the hub") { it.contentDescription == "Take a full test" }; rest(1500); shot("p01_hub")
        now().let { hub -> ui { (find<android.widget.ScrollView>(hub.window.decorView) { it is android.widget.ScrollView })!!.fullScroll(View.FOCUS_DOWN) } }; rest(700); shot("p02_hub_end")
        // A full test.
        touch("full test", named("Take a full test")); var act: android.app.Activity = comes(PrepExamActivity::class.java); shot("p03_question")
        val run = PrepStore.running(ctx)!!; val keys = run.getJSONArray("keys"); assertEquals(60, keys.length()); assertEquals(7200, run.getInt("limit"))
        val by = PrepStore.bank(ctx).byKey; val qs = (0 until 60).map { by[keys.getString(it)]!! }
        fun goTo(i: Int) { ui { act.javaClass.getDeclaredMethod("go", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(act, i) }; rest(250) }
        assertTrue("nothing told in a real test", anywhere<View>(says("The reason for")) == null)
        touch("choice", named("choice " + qs[0].right)); assertEquals(qs[0].right, run.getJSONObject("ans").getString("0"))
        assertTrue("still nothing told", anywhere<View>(says("The reason for")) == null); shot("p04_chosen")
        // The pens over the question: drawn, left, and found again.
        touch("pens", named("Pens and instruments")); val stage = ui { act.javaClass.getDeclaredField("stage").apply { isAccessible = true }.get(act) as android.widget.FrameLayout }
        val b = settled(stage); drag(p(b.left + b.width() * .3, b.top + b.height() * .55), p(b.left + b.width() * .6, b.top + b.height() * .6)); rest(); shot("p05_pens")
        fun marks() = ui { InkSheet.sheetIn(stage)?.exportMarks(android.graphics.Matrix())?.optJSONArray("m")?.length() ?: 0 }
        assertEquals("one line drawn", 1, marks()); touch("next", says("Next")); assertEquals("a clean page", 0, marks()); touch("back", says("Back")); rest(); assertEquals("the line is back", 1, marks()); shot("p06_ink_kept")
        ui { InkSheet.showBar(stage, false) }
        val f = qs.indexOfFirst { it.figures.isNotEmpty() }; goTo(f); rest(900); shot("p07_figure")
        touch("figure", named("figure")); val web = await<View>("the kit") { it is WebView && it.isShown }; rest(3500); shot("p08_kit"); dev.pressBack(); rest(1500)
        assertTrue("the kit is closed", anywhere<View> { it === web && it.isShown } == null)
        if (f != 0) goTo(0); dev.setOrientationRight(); rest(3000); shot("p09_turned"); assertEquals("the upright page has its own writing", 0, marks()); dev.setOrientationNatural(); rest(3000); assertEquals("turned back, the line is there", 1, marks()); if (f != 0) goTo(f)
        // Left in the middle, and gone on with.
        touch("close", named("Close")); val again = comes(PrepActivity::class.java); shot("p10_go_on"); touch("go on", says("Go on:")); act = comes(PrepExamActivity::class.java)
        assertEquals("where it was", f, PrepStore.running(ctx)!!.getInt("pos"))
        for (i in 1 until 60) if (i != 59) PrepStore.running(ctx)!!.getJSONObject("ans").put("$i", if (i % 5 == 0) "ABC".first { it.toString() != qs[i].right }.toString() else qs[i].right)
        goTo(59); touch("all", named("All questions")); shot("p11_all"); touch("close all") { it is android.widget.Button && it.text.toString().equals("Close", true) && it.isShown }
        touch("finish", words("Finish")); rest(500); shot("p12_sure"); touch("sure") { it is android.widget.Button && it.text.toString().equals("Finish", true) && it.isShown }
        val res = comes(PrepActivity::class.java); rest(900); shot("p13_result")
        val e = PrepStore.exams(ctx).first(); note("test: ${e.getInt("right")} of ${e.getInt("total")}"); assertEquals(60, e.getInt("total")); assertEquals(48, e.getInt("right")); await<View>("passed", words("Passed"))
        ui { (find<android.widget.ScrollView>(res.window.decorView) { it is android.widget.ScrollView })!!.fullScroll(View.FOCUS_DOWN) }; rest(700); shot("p14_result_end")
        touch("missed", says("missed, with the reasons")); val look = comes(PrepExamActivity::class.java); await<View>("a reason", says("The reason for")); shot("p15_missed"); ui { look.finish() }; rest()
        assertEquals("the missed ones come back", 11, PrepStore.open(ctx, PrepStore.bank(ctx)).size)
        // The other pages.
        fun page(n: String): PrepActivity { ctx.startActivity(Intent(ctx, PrepActivity::class.java).putExtra("page", n).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); rest(1500); return comes(PrepActivity::class.java).also { shot("p2_$n") } }
        page("weak"); page("topics"); touch("a subject", says("Weather  ")); touch("start", says("Start:")); act = comes(PrepExamActivity::class.java)
        val q0 = PrepStore.bank(ctx).byKey[PrepStore.running(ctx)!!.getJSONArray("keys").getString(0)]!!; assertEquals("WEATHER", q0.topic)
        touch("a wrong one", named("choice " + "ABC".first { it.toString() != q0.right })); await<View>("told at once", says("The reason for ${q0.right}")); shot("p16_practice"); ui { act.finish() }; rest()
        val find = page("search"); val field = await<android.widget.EditText>("the field") { it is android.widget.EditText && it.isShown }
        ui { field.setText("724") }; rest(1200); shot("p17_found"); touch("the question", says("Made-up question number 724")); val book = comes(StudyBookReaderActivity::class.java); await<View>("its page", says("number 724")); shot("p18_in_book"); ui { book.finish(); find.finish() }; rest(2500)
        page("results"); page("tools"); val fg = box(await<View>("a figure", named("figure"))); val dpx = ctx.resources.displayMetrics.density
        assertTrue("a figure's card is as tall as its picture: ${fg.height() / dpx} dp", fg.height() / dpx in 140f..170f)
        touch("the figure", named("figure")); await<View>("the kit again") { it is WebView && it.isShown }; rest(3000); shot("p2_tools_open"); dev.pressBack(); rest(1500)
        touch("the sheet", words("Open a blank sheet")); await<View>("the sheet's kit") { it is WebView && it.isShown }; rest(3000); shot("p2_sheet"); dev.pressBack(); rest(1500)
        // Captured again: the same page, brought up to date, its note kept.
        val was = JSONArray(prefs.getString("study_book_pages", "[]")).length()
        val cap = open(StudyBookActivity::class.java)
        val newer = question(10).put("at", 70000L); newer.getJSONArray("ch").getJSONObject(0).put("why", "A newer reason.")
        ui { cap.javaClass.getDeclaredField("pending").apply { isAccessible = true }.set(cap, newer); cap.javaClass.getDeclaredMethod("addPage").apply { isAccessible = true }.invoke(cap) }; rest(800); shot("p19_again")
        val after = JSONArray(prefs.getString("study_book_pages", "[]")); assertEquals("no second page", was, after.length())
        val kept = (0 until after.length()).map { after.getJSONObject(it) }.first { it.optString("n") == "710" }; assertEquals(50010L, kept.getLong("at")); assertEquals("A newer reason.", kept.getJSONArray("ch").getJSONObject(0).getString("why"))
        ui { cap.finish() }; rest(1500)
        // The two older copies joined.
        val pages = JSONArray(prefs.getString("study_book_pages", "[]")); val sets = PrepBank.copies(pages); assertEquals(1, sets.size)
        ui { PrepActivity.joinCopies(ctx, pages, sets) }; val one = JSONArray(prefs.getString("study_book_pages", "[]")); assertEquals(was - 1, one.length())
        assertEquals("its note stays", "my own note", (0 until one.length()).map { one.getJSONObject(it) }.single { it.optString("n") == "703" }.optString("e"))
        // By day.
        fun theme(t: String) { prefs.edit().putString("theme_mode", t).commit(); ui { EfbUi.applyTheme(ctx) } }
        try { theme("light"); page("hub"); shot("p30_day"); page("weak"); shot("p31_day_weak"); val e2 = PrepStore.exams(ctx).first { it.optString("kind") == "real" }.optLong("at"); PrepExamActivity.look(now(), e2, false, 5); comes(PrepExamActivity::class.java); shot("p32_day_question") } finally { theme("dark") }
    }

    /** The book held against the site's own list: 751 saved of 920, which are missing, and going to one of them. */
    @Test fun gaps() {
        File(ctx.filesDir, "prep.json").delete(); PrepStore.forget()
        val subs = listOf("Airplanes and Aerodynamics", "Airplane Instruments", "Airports, ATC, and Airspace", "Federal Aviation Regulations")
        fun code(n: Int) = "${n % 11 + 1}.${n / 90 + 1}.${n % 90 + 1}"
        fun kept(n: Int) = question(n).let { q -> q.put("n", "$n").put("q", q.getString("q").replace("question number ${700 + n}", "question number $n")) }.put("unit", "Unit ${n % 11 + 1} · ${subs[n % 4].let { if (n % 11 < 4) subs[n % 11] else it }}")
        val dark = kept(20).apply { put("ans", ""); getJSONArray("ch").let { a -> for (k in 0 until a.length()) a.getJSONObject(k).remove("ok") } }
        prefs.edit().putString("study_last_url", "about:blank").putString("study_book_pages", JSONArray().also { a -> for (n in 1..753) if (n != 44 && n != 45) a.put(if (n == 20) dark else kept(n)) }.toString()).commit()
        val hub = open(PrepActivity::class.java); await<View>("no total yet", says("751 questions captured")); rest(1200); shot("g01_no_list"); touch("the page", named("What's missing")); comes(PrepActivity::class.java)
        await<View>("a skipped one", named("missing 44")); rest(); shot("g02_no_list_page")
        // The bank's page, opened at question 754.
        StudyBookActivity.goTo(now(), 754, code(754)); val cap = comes(StudyBookActivity::class.java)
        fun field(n: String): Any? = ui { cap.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(cap) }
        fun call(n: String) = ui { cap.javaClass.getDeclaredMethod(n).apply { isAccessible = true }.invoke(cap) }
        val web = field("web") as WebView
        val html = "<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width'></head><body style='font:16px sans-serif'><table><tr><td valign=top>Study Unit 7: Aviation Weather | Subunit 9: Fog | ACS Code: PA.I.C.K3<br>Source: AWS<br><br>Question: <span id=n>716</span> When the temperature and the dew point come together at dusk, what is to be expected?" +
            "<br><br>A. Fog.<br><div>Answer (A) is <b>correct</b>. (AWS)<br>Air cooled to its dew point lets go of its water as fog.</div>B. Hail.<br>C. Clear skies.<br>Mark For Review</td><td valign=top width=140><nav>" +
            (1..920).joinToString("") { n -> "?queNumCheck=716&amp;goToNumber=$n&amp;moveButton=GoTo".let { h -> "<div><a class='goTo question' href='$h' onclick='return go($n)'>&#9679;</a><a class='goTo question' href='$h' onclick='return go($n)'>$n (${code(n)})</a></div>" } } +
            "</nav></td></tr></table><script>function go(k){n.textContent=k;return false}</script></body></html>"
        ui { web.loadDataWithBaseURL("https://bank.test/testprep/faa/ppkt?action=study", html, "text/html", "utf-8", null) }
        val at = AtomicReference(""); for (i in 0 until 120) { ui { web.evaluateJavascript("document.getElementById('n') ? document.getElementById('n').textContent : ''") { at.set(it) } }; SystemClock.sleep(500); if (at.get().contains("754")) break }
        assertTrue("gone to the question asked for: ${at.get()}", at.get().contains("754")); rest(1500); shot("g03_bank")
        for (i in 0 until 40) { if (PrepStore.listing(ctx) != null) break; SystemClock.sleep(250) }
        val l = PrepStore.listing(ctx)!!; assertEquals(920, l.of); assertEquals(code(754), l.id(754)); note("the list read: ${l.of}, from ${l.src}")
        PrepStore.gaps(ctx, PrepStore.bank(ctx)).let { assertEquals(751, it.have); assertEquals(listOf(44, 45) + (754..920), it.missing); assertEquals(0, it.loose.size) }
        call("capture"); fun got() = field("pending") as? JSONObject
        for (i in 0 until 60) { if (got() != null) break; SystemClock.sleep(300) }; rest(9000); note("captured: ${got()}"); assertEquals("754", got()!!.optString("n"))
        call("addPage"); rest(800); val last = JSONArray(prefs.getString("study_book_pages", "[]")).let { it.getJSONObject(it.length() - 1) }; assertEquals(code(754), last.optString("bid")); assertEquals(920, last.optInt("of"))
        ui { cap.finish() }; rest(1500)
        val page = comes(PrepActivity::class.java); await<View>("one fewer", words("168 to go")); await<View>("the next one", says("Capture the next one: 44")); rest(900); shot("g04_missing")
        assertTrue("754 is no longer missing", anywhere<View>(named("missing 754")) == null)
        ui { (find<android.widget.ScrollView>(page.window.decorView) { it is android.widget.ScrollView })!!.fullScroll(View.FOCUS_DOWN) }; rest(700); shot("g05_missing_end"); await<View>("the one with no answer", says("Made-up question number 20:"))
        ui { page.finish() }; comes(PrepActivity::class.java); await<View>("the hub counts", words("752 of 920 questions captured")); rest(900); shot("g06_hub")
        prefs.edit().putString("theme_mode", "light").commit(); ui { EfbUi.applyTheme(ctx) }
        try { ctx.startActivity(Intent(ctx, PrepActivity::class.java).putExtra("page", "gaps").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); rest(2500); shot("g07_day") }
        finally { prefs.edit().putString("theme_mode", "dark").commit(); ui { EfbUi.applyTheme(ctx) } }
    }

    @Test fun fly() {
        File(ctx.filesDir, "prep.json").delete(); PrepStore.forget()
        prefs.edit().putString("study_book_pages", JSONArray().also { a -> for (i in 0 until 30) a.put(question(i)) }.toString()).commit()
        for (i in 0 until 12) PrepStore.answer(ctx, PrepStore.bank(ctx).qs[i].key, i % 4 != 0)
        PrepStore.addNote(ctx, 24, "Look outside, and more back pressure passing 30 degrees of bank."); SystemClock.sleep(5); PrepStore.addNote(ctx, 0, "راجع الراديو قبل الدرس الجاي")
        // Two steep turns, the second one sinking.
        val t0 = 1760000000000L; val rows = StringBuilder("time,lat,lon,alt_ft,gs_kt,track\n"); var x = 0.0; var y = 0.0; var h = 0.0; var alt = 3500.0; var t = 0
        fun go(sec: Int, rate: Double, climb: Double) { for (s in 0 until sec * 10) { h += rate / 10; x += 46.3 * Math.sin(Math.toRadians(h)) / 10; y += 46.3 * Math.cos(Math.toRadians(h)) / 10; alt += climb / 600; t++
            if (t % 10 == 0) rows.append("${t0 + t * 100},${36 + y / 110574},${-115 + x / 90060},${Math.round(alt)},90,${Math.round((h % 360 + 360) % 360)}\n") } }
        val w = Math.toDegrees(9.80665 / 46.3); go(60, 0.0, 0.0); go(30, 360.0 / 30, 0.0); go(60, 0.0, 0.0); go(30, -360.0 / 30, -600.0); go(90, 0.0, 0.0); note("turning at ${360.0 / 30} a second, 45 degrees of bank would be $w")
        File(File(ctx.filesDir, "tracks").apply { mkdirs() }, "$t0.csv").writeText(rows.toString())
        val list = open(FlightGradeActivity::class.java); await<View>("the flight", says("min · up to")); rest(); shot("f01_flights"); touch("the flight", says("min · up to"))
        await<View>("a steep turn", named("check STEEP")); val fl = comes(FlightGradeActivity::class.java); rest(1200); shot("f02_check"); await<View>("in limits", words("In limits")); await<View>("out of limits", words("Out of limits"))
        val sc = ui { find<android.widget.ScrollView>(fl.window.decorView) { it is android.widget.ScrollView }!! }
        touch("keep", words("Keep this check")); assertEquals(1, PrepStore.grades(ctx).size); ui { sc.scrollBy(0, sc.height) }; rest(700); shot("f03_second"); ui { sc.fullScroll(View.FOCUS_DOWN) }; rest(700); shot("f04_by_hand")
        touch("a part", words("Check this part")); rest(700); shot("f05_part"); ui { fl.finish(); list.finish() }; rest()
        fun page(n: String): PrepActivity { ctx.startActivity(Intent(ctx, PrepActivity::class.java).putExtra("page", n).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); rest(1500); return comes(PrepActivity::class.java).also { shot("f1_$n") } }
        page("hub"); page("notes"); touch("fixed", named("Fixed")); rest(900); assertEquals(1, PrepStore.notes(ctx, openOnly = true).size); shot("f12_fixed")
        page("ready"); touch("steep turns", named("PA.V.A")); shot("f13_task"); touch("flown", says("Flown to the ACS standard with my")); rest(900); assertTrue(PrepReady.signed(ctx, PrepReady.TASKS.first { it.acs == "PA.V.A" }) > 0)
        // From the chair: the steps move on by themselves, with the voice or without one.
        val chairs = open(ChairFlyActivity::class.java); shot("f14_chairs"); ui { chairs.finish() }; prefs.edit().putInt("chair_wait", 3).commit()
        ctx.startActivity(Intent(ctx, ChairFlyActivity::class.java).putExtra("id", "steep").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); rest(1500)
        val chair = comes(ChairFlyActivity::class.java); rest(1500); shot("f15_chair")
        fun step() = ui { chair.javaClass.getDeclaredField("at").apply { isAccessible = true }.getInt(chair) }
        touch("skip", named("Next step")); touch("skip", named("Next step")); assertEquals(2, step()); val from = SystemClock.uptimeMillis(); touch("play", named("Play"))   // counted from before the tap: the wait after it can outlast the step
        while (step() < 3 && SystemClock.uptimeMillis() - from < 60000) SystemClock.sleep(200); note("a step took ${SystemClock.uptimeMillis() - from} ms, voice ${ui { chair.javaClass.getDeclaredField("heard").apply { isAccessible = true }.get(chair) }}"); assertEquals("on to the next step", 3, step()); assertTrue("time to hear or read it", SystemClock.uptimeMillis() - from > 6000); shot("f16_step")
        touch("pause", named("Pause")); val last = ui { (chair.javaClass.getDeclaredField("flight").apply { isAccessible = true }.get(chair)).let { fl2 -> (fl2.javaClass.getDeclaredMethod("getSays").apply { isAccessible = true }.invoke(fl2) as List<*>).size } }
        ui { chair.javaClass.getDeclaredField("at").apply { isAccessible = true }.setInt(chair, last - 1) }; touch("play", named("Play")); val f2 = SystemClock.uptimeMillis()
        while (PrepStore.chair(ctx, "steep") == null && SystemClock.uptimeMillis() - f2 < 60000) SystemClock.sleep(200); rest(); shot("f17_done"); assertEquals(1, PrepStore.chair(ctx, "steep")!!.getInt("n"))
        dev.setOrientationRight(); rest(3000); shot("f18_chair_turned"); dev.setOrientationNatural(); rest(2000); now().let { a -> ui { a.finish() } }
        // On the maneuver's own page, and the front page.
        ctx.startActivity(Intent(ctx, ManeuversActivity::class.java).putExtra(ManeuversActivity.EXTRA_ID, "steep").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); rest(1200); val m = comes(ManeuversActivity::class.java); await<View>("its note", says("Look outside")); shot("f19_maneuver"); ui { m.finish() }
        val home = open(EfbHomeActivity::class.java); rest(1500); val card = await<View>("the way in") { it.tag == "prep" }; ui { card.requestRectangleOnScreen(Rect(0, 0, card.width, card.height), true) }; rest(500); anywhere<View>(words("Later"))?.let { tap(it); rest(700) }; shot("f20_home"); tap(card); comes(PrepActivity::class.java)
    }

    /** A stand-in for Gemini on the device itself: it answers as the real one is asked to, and is out of its daily share once. */
    private class Teacher(val sheet: String) : Thread() {
        val sock = java.net.ServerSocket(0, 20, java.net.InetAddress.getByName("127.0.0.1")); val seen = java.util.concurrent.CopyOnWriteArrayList<String>(); @Volatile var poor = true; @Volatile var thin = false; val asked = java.util.concurrent.CopyOnWriteArrayList<String>(); @Volatile var pics = 0; @Volatile var sound = 0
        override fun run() { while (!sock.isClosed) try { sock.accept().use { s -> one(s) } } catch (e: Exception) { } }
        private fun one(s: java.net.Socket) {
            val i = java.io.DataInputStream(s.getInputStream().buffered()); @Suppress("DEPRECATION") val head = i.readLine() ?: return; var n = 0; while (true) { @Suppress("DEPRECATION") val l = i.readLine() ?: break; if (l.isEmpty()) break; if (l.startsWith("Content-Length:", true)) n = l.substringAfter(':').trim().toInt() }
            val body = ByteArray(n).also { i.readFully(it) }.toString(Charsets.UTF_8); val parts = JSONObject(body).getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
            val ask = (0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("text") }
            val kind = when { ask.startsWith("This is a piece of the sound") -> "first"; ask.contains("Below is a first draft") -> "second"; ask.startsWith("You are a careful flight instructor") -> "sheet"; ask.startsWith("You are checking") -> "review"; ask.startsWith("These are the sections") -> "pictures"; else -> "?" }
            fun say(code: Int, b: String) { val x = b.toByteArray(); s.getOutputStream().run { write("HTTP/1.1 $code X\r\nContent-Type: text/event-stream\r\nContent-Length: ${x.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(x); flush() } }
            if (head.contains("-pro")) { say(429, "{\"error\":{\"code\":429,\"message\":\"limit: 0, model: pro GenerateRequestsPerDayPerProject\"}}"); return }
            // The better model's share is used up, the lighter one's is not.
            asked += head.substringAfter("models/").substringBefore(":"); if (thin && !head.contains("lite")) { say(429, "{\"error\":{\"code\":429,\"message\":\"limit: 20 PerDay\"}}"); return }
            // The day's share runs out at the second piece, until tomorrow.
            if (kind == "first" && poor && seen.count { it == "first" } >= 1) { say(429, "{\"error\":{\"code\":429,\"message\":\"PerDay\"}}"); return }
            seen += kind
            fun lines(ar: Boolean) = JSONArray().also { a -> val say = listOf("In a turn the lift leans over with the wings." to "بالـ turn قوة الـ Lift بتميل مع الـ wings.", "At 45 degrees of bank the load factor is 1.41." to "على 45° من الـ bank الـ load factor بصير 1.41.", "In the Skyhawk, enter at ${if (ar) 95 else 90} knots." to "بالـ Skyhawk ادخل على 95 kt.")
                for (k in 0 until (if (seen.count { it == "first" } > 1) 11 else 68)) a.put(JSONObject().put("t", "%d:%02d".format(k * 7 / 60, k * 7 % 60)).put("e", "%d:%02d".format((k * 7 + 6) / 60, (k * 7 + 6) % 60)).put("en", say[k % 3].first + " Part $k.").apply { if (ar) put("ar", say[k % 3].second) }) }
            val answer = when (kind) {
                "first" -> { if ((0 until parts.length()).any { parts.getJSONObject(it).optJSONObject("inline_data")?.optString("mime_type") == "audio/mp4" }) sound++
                    // Not always in the shape asked for: once a bare list, once "nobody speaks", from the lighter model.
                    when (seen.count { it == "first" }) { 2 -> lines(false).toString(); 3 -> "{\"lines\":[]}"; else -> JSONObject().put("lines", lines(false)).toString() } }
                "pictures" -> "[{\"section\":0,\"fig\":\"P5-34\"},{\"section\":1,\"fig\":\"none\"}]"
                "second" -> { pics = maxOf(pics, (0 until parts.length()).count { parts.getJSONObject(it).optJSONObject("inline_data")?.optString("mime_type") == "image/jpeg" }); JSONObject().put("lines", lines(true)).put("shows", JSONArray().put(JSONObject().put("t", "1:30").put("what", "load factor chart"))).toString() }
                "sheet" -> sheet
                else -> "{\"fixes\":[{\"path\":\"sections[0].h\",\"now\":\"What makes an airplane turn\",\"why\":\"\"},{\"path\":\"problems[2].steps[0].value\",\"now\":100}]}" }
            // In pieces, as it streams.
            say(200, answer.chunked(3000).joinToString("") { "data: " + JSONObject().put("candidates", JSONArray().put(JSONObject().put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", it)))))) + "\n\n" } + "data: {\"candidates\":[{\"finishReason\":\"STOP\"}]}\n\n")
        }
    }

    /** Study notes of a video, from its menu to the printed PDF and the captions, with a stand-in for Gemini. */
    @Test fun notes() {
        fun asset(n: String) = ins.context.assets.open(n).use { it.readBytes() }
        File(ctx.filesDir, "notes").deleteRecursively(); val t = Teacher(String(asset("sheet.json"))); t.start(); VideoNotes.host = "http://127.0.0.1:${t.sock.localPort}"; prefs.edit().putString("gemini_key", "made-up-key").commit()
        val items = ui { val f = VaultStore.addFolder("Turns", null); listOf("1 Turns and load factor.mp4", "2 Overbanking.mp4").map { n -> VaultStore.adopt(VaultStore.downloadTarget(n).apply { writeBytes(asset("clip.mp4")) }, n, "video/mp4", f.id) } }
        val hub = open(PrepActivity::class.java); rest(900); ui { NotesActivity.one(hub, NotesActivity.localJob(items[0])) }; rest(700); shot("n01_ask")
        tap(await<View>("start", { v -> v is android.widget.TextView && v.text.toString().equals("Make the notes", true) && v.isShown })); comes(NotesActivity::class.java); rest(1200); shot("n02_working")
        fun job() = VideoNotes.jobs.first { it.id == items[0].id }
        fun wait(s: VideoNotes.State, secs: Int) { for (i in 0 until secs * 2) { if (job().state == s) return; SystemClock.sleep(500) }; shot("n_stuck"); throw AssertionError("${job().state} ${job().step} instead of $s; asked ${t.seen}") }
        wait(VideoNotes.State.FAIL, 120); rest(1200); shot("n03_share_used"); assertTrue(job().step, job().step.contains("free share")); assertEquals(listOf("first", "second"), t.seen.toList())
        assertEquals("the first draft is the lighter model's", "gemini-flash-lite-latest", t.asked[0]); assertEquals("the check is the better one's", "gemini-flash-latest", t.asked[1]); t.poor = false; t.thin = true; tap(await<View>("go on", words("Go on"))); wait(VideoNotes.State.DONE, 180); rest(1500); shot("n04_ready")
        note("asked: ${t.seen}, pictures ${t.pics}, sound ${t.sound}"); assertEquals(listOf("first", "second", "first", "second", "sheet", "review"), t.seen.toList().take(6)); assertEquals(8, t.pics); assertEquals(2, t.sound)
        val pdf = VaultStore.fileOf(VaultStore.item(job().pdf)!!); assertEquals("${NoteShelf.BIG} / Turns", ui { VaultStore.pathOf(VaultStore.item(job().pdf)!!.folderId) })
        val said = com.tom_roush.pdfbox.pdmodel.PDDocument.load(pdf).use { d -> note("pages ${d.numberOfPages}, ${pdf.length() / 1024} KB"); com.tom_roush.pdfbox.text.PDFTextStripper().getText(d).replace(Regex("\\s+"), " ") }
        for (w in listOf("What makes an airplane turn", "Worked problems", "68.6 seconds", "Skyhawk", "C172", "Everything that was said", "FAA-H-8083-25C, Figure 5-53", "From the video at 6:40", "lighter", "1 / ")) assertTrue("in the PDF: $w", said.contains(w))
        android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(pdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY)).use { r -> for (i in 0 until minOf(r.pageCount, 5)) r.openPage(i).use { p ->
            val b = Bitmap.createBitmap(900, 900 * p.height / p.width, Bitmap.Config.ARGB_8888); b.eraseColor(-1); p.render(b, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_PRINT); File(File(ctx.getExternalFilesDir(null), "shots"), "n1${i}_page.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 72, it) } } }
        // The number heard two ways is marked, and the player shows the new captions at once.
        val lines = NoteText.read(JSONArray(File(ctx.filesDir, "notes/${items[0].id}/lines.json").readText())); assertTrue(lines.any { "95" in it.unsure }); assertTrue("both pieces", lines.last().t > 500); assertEquals("in order", lines.map { it.t }.sorted(), lines.map { it.t })
        ctx.startActivity(Intent(ctx, VideoPlayerActivity::class.java).putExtra(Viewers.EXTRA_ID, items[0].id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); comes(VideoPlayerActivity::class.java)
        await<View>("the caption", says("the lift leans over")); shot("n20_captions"); now().let { a -> ui { a.finish() } }
        // Both of the folder in one PDF.
        ctx.startActivity(Intent(ctx, NotesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); val list = comes(NotesActivity::class.java); rest(700)
        val set = items[0].folderId + "|Turns"; VideoNotes.start(ctx, items.map { NotesActivity.localJob(it, set) })
        for (i in 0 until 400) { if (VideoNotes.whole(ctx, set).isNotEmpty()) break; SystemClock.sleep(500) }; rest(1500); shot("n30_folder")
        val all = VaultStore.item(VideoNotes.whole(ctx, set)) ?: throw AssertionError("no PDF of the folder: ${VideoNotes.jobs.map { it.state.name + it.step }}")
        fun count(f: File) = com.tom_roush.pdfbox.pdmodel.PDDocument.load(f).use { it.numberOfPages }
        assertEquals(VideoNotes.jobs.filter { it.set == set }.sumOf { count(VaultStore.fileOf(VaultStore.item(it.pdf)!!)) }, count(VaultStore.fileOf(all)))
        val turns = VaultStore.folder(all.folderId) ?: throw AssertionError("the joined PDF is in no folder"); assertEquals("Turns", turns.name); assertEquals("in the big folder", NoteShelf.BIG, VaultStore.folder(turns.parentId)?.name)
        for (j in VideoNotes.jobs) assertEquals("with its group: ${j.name}", turns.id, VaultStore.item(j.pdf)!!.folderId)
        note("models: ${t.asked}"); assertTrue("a used share is not asked again: ${t.asked}", t.asked.count { it == "gemini-flash-latest" } <= 4)
        assertEquals("each video once", 2, VideoNotes.jobs.size)
        ui { NotesActivity.read(list, all.id) }; rest(3500); shot("n31_pdf")
        // Notes printed in the older design, and without a picture, come anew from what is kept.
        val d = File(ctx.filesDir, "notes/${items[1].id}"); val was = VideoNotes.jobs.first { it.id == items[1].id }.pdf; val before = t.seen.size
        File(d, "sheet.json").let { f -> val o = JSONObject(f.readText()); val a = o.getJSONArray("sections"); for (i in 0 until a.length()) a.getJSONObject(i).put("fig", ""); f.writeText(o.toString()) }; File(d, "look.txt").delete(); File(d, "figs.ok").delete()
        ui { VideoNotes.renew(ctx) }; fun two() = VideoNotes.jobs.first { it.id == items[1].id }
        for (i in 0 until 160) { if (two().pdf != was && two().pdf.isNotEmpty() && two().state == VideoNotes.State.DONE) break; SystemClock.sleep(500) }
        assertTrue("printed anew: ${two().state} ${two().step}", two().pdf != was); assertEquals("only the pictures were asked for", listOf("pictures"), t.seen.drop(before)); assertTrue("the old one is gone", VaultStore.item(was) == null)
        assertTrue("its picture", com.tom_roush.pdfbox.pdmodel.PDDocument.load(VaultStore.fileOf(VaultStore.item(two().pdf)!!)).use { x -> com.tom_roush.pdfbox.text.PDFTextStripper().getText(x) }.contains("Figure 5-34")); t.sock.close()
    }

    /** The notes lie in one big folder, a folder in it for each folder of videos; those made before are filed too. */
    @Test fun shelf() {
        File(ctx.filesDir, "notes").deleteRecursively(); VideoNotes.jobs.clear(); val was = NoteShelf.cloud
        fun pdf(n: String, at: String?) = ui { VaultStore.adopt(VaultStore.downloadTarget("$n - Study notes.pdf").apply { writeText("%PDF-1.4") }, "$n - Study notes.pdf", "application/pdf", at) }
        fun done(id: String, n: String, at: String?, item: VaultItem, set: String = "") { VideoNotes.load(ctx); VideoNotes.jobs += VideoNotes.Job(id, "$n.mp4", "", at, set).apply { state = VideoNotes.State.DONE; pdf = item.id } }
        val own = ui { VaultStore.addFolder("Landings", null) }; val mine = ui { VaultStore.addFolder("My favourites", null) }
        val clip = ui { VaultStore.adopt(VaultStore.downloadTarget("Flare.mp4").apply { writeText("x") }, "Flare.mp4", "video/mp4", own.id) }
        val five = pdf("5- Training Airplanes", null); val six = pdf("6- The Flight Deck", null); val seven = pdf("7- Stalls", null); val flare = pdf("Flare", own.id); val kept = pdf("8- Engines", mine.id); val loose = pdf("9- Loose", null)
        done("laptop:c5", "5- Training Airplanes", null, five); done("laptop:c6", "6- The Flight Deck", null, six); done("laptop:c7", "7- Stalls", null, seven); done(clip.id, "Flare", own.id, flare); done("laptop:c8", "8- Engines", null, kept); done("laptop:c9", "9- Loose", null, loose)
        fun name(i: VaultItem) = ui { VaultStore.pathOf(i.folderId) }
        fun tidy() { var n = 0; ui { NoteShelf.tidy(ctx) { n++ } }; for (k in 0 until 40) { SystemClock.sleep(100); if (n > 0) break }; rest(300) }
        // The cloud out of reach: they wait in the big folder, and go to their groups once it answers.
        NoteShelf.cloud = { null }; tidy(); assertEquals(NoteShelf.BIG, name(five)); assertEquals("${NoteShelf.BIG} / Landings", name(flare)); assertEquals("moved by the pilot", "My favourites", name(kept))
        fun f(id: String, n: String, p: String?) = Folder(id, n, p, 0)
        fun v(id: String, at: String?) = VaultItem(id, id, "", "video/mp4", 1, 0, at)
        NoteShelf.cloud = { LaptopClient.Index("cloud", listOf(f("a", "Sportys Private Pilot", null), f("b", "Maneuvers", "a"), f("d", "Landings", "a")), listOf(v("c5", "a"), v("c6", "a"), v("c7", "b"), v("c8", "a"), v("c9", null)), emptySet()) }
        tidy(); val g = "${NoteShelf.BIG} / Sportys Private Pilot"; assertEquals(g, name(five)); assertEquals(g, name(six)); assertEquals("${NoteShelf.BIG} / Maneuvers", name(seven)); assertEquals("in no folder", NoteShelf.BIG, name(loose)); assertEquals("My favourites", name(kept)); assertEquals("${NoteShelf.BIG} / Landings", name(flare))
        // Renamed and moved by the pilot, it stays so, and nothing is made twice.
        ui { VaultStore.folder(five.folderId)!!.name = "Sportys"; six.folderId = mine.id; VaultStore.save() }; val n = VaultStore.folders.size; tidy(); assertEquals("${NoteShelf.BIG} / Sportys", name(five)); assertEquals("My favourites", name(six)); assertEquals("no new folders", n, VaultStore.folders.size)
        // Another folder of the same name keeps its own.
        val x = pdf("Crosswind", null); done("laptop:c10", "Crosswind", null, x); NoteShelf.cloud = { LaptopClient.Index("cloud", listOf(f("d", "Landings", "a")), listOf(v("c10", "d")), emptySet()) }; tidy(); assertEquals("${NoteShelf.BIG} / Landings (2)", name(x))
        NoteShelf.cloud = was; ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); rest(5000); anywhere<View>(words("Later"))?.let { tap(it); rest(800) }; shot("s01_files")
        anywhere<View>(words(NoteShelf.BIG))?.let { tap(it); rest(1200); shot("s02_big") }; anywhere<View>(words("Sportys"))?.let { tap(it); rest(1200); shot("s03_group") }
        VideoNotes.jobs.clear(); VideoNotes.save(ctx)
    }

    /** A document read as an open book: two pages at a time, turned with the finger. */
    @Test fun reader() {
        prefs.edit().remove("book_view").commit()
        fun make(name: String, n: Int) = VaultStore.downloadTarget(name).let { f -> val d = android.graphics.pdf.PdfDocument(); val pen = Paint().apply { textSize = 90f; color = Color.BLACK }; val small = Paint().apply { textSize = 13f }
            for (i in 1..n) { val g = d.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(420, 595, i).create()); g.canvas.drawText("$i", 180f, 200f, pen); for (k in 0..18) g.canvas.drawText("Line $k of page $i, long enough to look like a real one.", 40f, 260f + k * 16, small); d.finishPage(g) }
            f.outputStream().use { d.writeTo(it) }; d.close(); ui { VaultStore.adopt(f, name, "application/pdf", null) } }
        fun openPdf(id: String): PdfViewerActivity { ctx.startActivity(Intent(ctx, PdfViewerActivity::class.java).putExtra(Viewers.EXTRA_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); rest(1500); return now() as PdfViewerActivity }
        fun label(t: String) = { v: View -> v.id == R.id.pageNumber && (v as android.widget.TextView).text.toString() == t }
        val notes = make("Turns - Study notes.pdf", 7); val was = openPdf(notes.id); val book = await<BookView>("the book", { it is BookView && it.isShown }); rest(2500)
        assertEquals("two pages lie open", 2, book.per); await<View>("its pages", label("Pages 1–2 of 7")); val b = settled(book); shot("r01_book")
        // How many frames a second while the pages are moved, and whether anything keeps drawing when nothing moves.
        fun frames(ms: Long): Int { var n = 0; val l = android.view.ViewTreeObserver.OnDrawListener { n++ }; ui { book.viewTreeObserver.addOnDrawListener(l) }; SystemClock.sleep(ms); ui { book.viewTreeObserver.removeOnDrawListener(l) }; return n }
        rest(3000); val idle = frames(2000); note("reader: $idle frames in two idle seconds"); shot("r01b_alone"); assertTrue("the reader stays as it is when the bars go", now() === was); assertTrue("nothing keeps drawing: $idle", idle < 12)
        val y = b.exactCenterY(); val w = b.width()
        // Held half way, both the page that goes and the one that comes are on the screen.
        val down = SystemClock.uptimeMillis(); fun send(a: Int, x: Float) { val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), a, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }; ins.uiAutomation.injectInputEvent(e, true); e.recycle() }
        send(MotionEvent.ACTION_DOWN, b.left + w * .8f); for (k in 1..12) { send(MotionEvent.ACTION_MOVE, b.left + w * (.8f - k * .04f)); SystemClock.sleep(14) }; SystemClock.sleep(300); shot("r02_turning"); val up = SystemClock.uptimeMillis(); send(MotionEvent.ACTION_UP, b.left + w * .32f)
        while (book.first != 2 && SystemClock.uptimeMillis() - up < 8000) SystemClock.sleep(20); note("reader: turned after ${SystemClock.uptimeMillis() - up} ms"); rest(1200)
        assertEquals("the next two", 2, book.first); await<View>("their numbers", label("Pages 3–4 of 7")); shot("r03_next")
        drag(p(b.left + w * .5, y), p(b.left + w * .45, y)); rest(700); assertEquals("a small pull lets it fall back", 2, book.first)
        drag(p(b.left + w * .3, y), p(b.left + w * .8, y)); rest(900); assertEquals("back", 0, book.first)
        drag(p(b.left + w * .3, y), p(b.left + w * .8, y)); rest(900); assertEquals("it ends at the cover", 0, book.first)
        drag(p(b.left + w * .5, b.top + b.height() * .7), p(b.left + w * .5, b.top + b.height() * .3)); rest(900); assertEquals("upwards turns too", 2, book.first)
        // Closer with two fingers, then moved about without turning, then whole again.
        fingers(p(b.left + w * .45, y) to p(b.left + w * .3, y), p(b.left + w * .55, y) to p(b.left + w * .7, y)); rest(900); assertTrue("closer", ui { book.zoomed() }); shot("r04_closer")
        drag(p(b.left + w * .7, y), p(b.left + w * .4, y)); rest(500); assertEquals("it moves and does not turn", 2, book.first)
        tap(p(b.left + w * .5, y)); SystemClock.sleep(60); tap(p(b.left + w * .5, y)); rest(700)
        ui { book.fit() }; for (k in 1..3) { drag(p(b.left + w * .8, y), p(b.left + w * .3, y)); rest(900) }; assertEquals("the last page", 6, book.first); shot("r05_last")
        // The bars: nothing of the pages is hidden under them, and a finger along the small pages goes to any of them.
        val act = now() as PdfViewerActivity; ui { act.javaClass.getDeclaredMethod("go", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(act, 2) }; rest(1200); assertEquals(2, book.first)
        fun <T> field(a: Any, n: String): T { @Suppress("UNCHECKED_CAST") return a.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(a) as T }
        fun call(a: Any, n: String) = ui { a.javaClass.getDeclaredMethod(n).apply { isAccessible = true }.invoke(a) }
        fun set(a: Any, on: Boolean) = ui { a.javaClass.getDeclaredMethod("setChrome", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, on) }
        // A place on the open paper, as parts of its width and height, wherever it lies on the screen.
        fun on(a: PdfViewerActivity, fx: Double, fy: Double) = ui { val v = (if (a.findViewById<View>(R.id.page).isShown) a.findViewById<View>(R.id.page) else field<BookView>(a, "book")) as ZoomImageView
            val r = v.paperRect()!!; val o = IntArray(2); v.getLocationOnScreen(o); val k = a.findViewById<View>(R.id.desk).scaleX; p(o[0] + k * (r.left + fx * r.width()), o[1] + k * (r.top + fy * r.height())) }
        fun key(text: Int) = { v: View -> v.isShown && v.contentDescription == ctx.getString(text) }
        set(act, true); rest(3500); shot("r06_bars")
        val bar = ui { Rect().also { act.findViewById<View>(R.id.topBar).getGlobalVisibleRect(it) } }; val top = on(act, .5, .0)[1]; val foot = on(act, .5, 1.0)[1]; val h = ui { act.window.decorView.height }
        assertTrue("the paper is clear of the bars: $top $foot in ${bar.bottom}..$h", top >= bar.bottom - 2 && foot < h - 60 * ui { act.resources.displayMetrics.density })
        val strip = act.findViewById<Filmstrip>(R.id.strip); val sr = ui { Rect().also { r -> val o = IntArray(2); strip.getLocationOnScreen(o); r.set(o[0], o[1], o[0] + strip.width, o[1] + strip.height) } }; val pill = field<android.graphics.RectF>(strip, "pill")
        val t0 = SystemClock.uptimeMillis(); fun slide(a: Int, x: Float) { val e = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), a, sr.left + x, sr.top + pill.centerY(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }; ins.uiAutomation.injectInputEvent(e, true); e.recycle() }
        slide(MotionEvent.ACTION_DOWN, pill.left + 40); for (k in 1..8) { slide(MotionEvent.ACTION_MOVE, pill.left + pill.width() * k / 10f); SystemClock.sleep(20) }; slide(MotionEvent.ACTION_MOVE, pill.right - 24); SystemClock.sleep(700); shot("r07_along"); slide(MotionEvent.ACTION_UP, pill.right - 24); rest(1200)
        assertEquals("the page under the finger", 6, book.first); ui { act.onBackPressedDispatcher.onBackPressed() }; rest(1200); assertEquals("Back returns", 2, book.first)
        // Words are chosen right on the two pages.
        set(act, false); rest(600); val word = on(act, .5 + .5 * .28, .565); fingers(word to word, steps = 1, hold = 900); rest(1500); shot("r08_words")
        assertTrue("words picked on the open pages", field<Boolean>(act, "desk")); await<View>("still two pages", label("Pages 3–4 of 7")); ins.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); rest(1200)
        assertTrue("and the book again", ui { book.isShown })
        // The pens write on both pages without leaving them.
        set(act, true); rest(500); tap(await<View>("the pencil", key(R.string.pen_write))); rest(1500); val tray = await<PenTray>("the pens", { it is PenTray && it.isShown }); shot("r09_pens")
        await<View>("still two pages", label("Pages 3–4 of 7")); val sheet = act.findViewById<AnnotatedPageView>(R.id.page); assertEquals("both are on the sheet", 2, ui { sheet.per })
        val marks = field<DocumentMarks>(act, "marks"); fun count(i: Int) = ui { marks.on(i).size }
        fun wave(x: Double, fy: Double) = pen((0..10).map { on(act, x + it * .02, fy + .02 * Math.sin(it * .9)) })
        tap(await<View>("the pen", key(R.string.pen_pen))); rest(300); ui { Glass.closePop(act.findViewById(R.id.root)) }
        wave(.12, .2); rest(400); wave(.62, .2); rest(400); assertEquals("the left page has its line", 1, count(2)); assertEquals("the right page has its line", 1, count(3))
        tap(await<View>("undo", key(R.string.pen_undo))); rest(300); assertEquals("the last one goes", 0, count(3)); assertEquals(1, count(2)); tap(await<View>("redo", key(R.string.pen_redo))); rest(300); assertEquals(1, count(3))
        val marker = await<View>("the highlighter", key(R.string.pen_highlight)); tap(marker); rest(400); pen(listOf(on(act, .06, .447), on(act, .2, .447), on(act, .42, .447))); rest(400); assertEquals("a highlight on the left", 2, count(2)); shot("r10_written")
        tap(marker); rest(700); shot("r11_marker_card"); ui { Glass.closePop(act.findViewById(R.id.root)) }; tap(await<View>("shapes", key(R.string.pen_shapes))); rest(700); shot("r12_shapes"); tap(await<View>("a box", key(R.string.pen_rect))); rest(400)
        pen(listOf(on(act, .6, .28), on(act, .7, .33), on(act, .85, .38))); rest(400); assertEquals("a box on the right", 2, count(3))
        tap(await<View>("the lasso", key(R.string.pen_select))); rest(300); on(act, .12, .2).let { pen(listOf(it, it)) }; rest(600); shot("r13_picked")
        await<View>("onward", key(R.string.next_page)).let { v -> val l = v.parent as View; val o = ui { IntArray(2).also { l.getLocationOnScreen(it) } }; tap(p(o[0] + l.width - l.height / 2, o[1] + l.height / 2)) }; rest(1500); assertEquals("the pens stay while the pages turn", 4, book.first); assertTrue(ui { tray.isShown }); tap(await<View>("back", key(R.string.prev_page))); rest(1200); assertEquals(2, book.first)
        // Dragged to the foot of the screen, and it stays there.
        val grip = await<View>("the grip", key(R.string.pen_move)); val g = ui { IntArray(2).also { grip.getLocationOnScreen(it) } }; drag(p(g[0] + grip.width / 2, g[1] + grip.height / 2), p(b.exactCenterX(), b.bottom - 20)); rest(900); assertEquals("at the foot", PenTray.Edge.BOTTOM, tray.edge); shot("r14_foot")
        tap(await<View>("done", key(R.string.pen_done))); rest(1500); assertTrue("the book again", ui { book.isShown }); shot("r15_book_written"); prefs.edit().remove("tray_wide").commit()
        // Held upright there is one page, and the pens lie at its foot.
        ui { act.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }; rest(4500); val tall = now() as PdfViewerActivity; shot("r16_upright"); call(tall, "startWriting"); rest(1200); shot("r17_upright_pens"); call(tall, "stopWriting"); rest(600)
        // Any other document opens as it always did, until its book button is pressed. By day.
        prefs.edit().putString("theme_mode", "light").commit(); ui { EfbUi.applyTheme(ctx) }; rest(1500)
        val other = make("Handbook.pdf", 5); val a2 = openPdf(other.id); rest(600); await<View>("one page of the handbook", label("Page 1 of 5")); shot("r18_other")
        call(a2, "startWriting"); rest(1200); shot("r19_other_pens"); call(a2, "stopWriting"); rest(800)
        call(a2, "toggleBook"); rest(1800); await<View>("the handbook open", label("Pages 1–2 of 5")); shot("r20_other_book"); prefs.edit().remove("book_view").putString("theme_mode", "dark").commit(); ui { EfbUi.applyTheme(ctx) }
    }

    private fun key(text: Int) = { v: View -> v.isShown && v.contentDescription == ctx.getString(text) }
    private fun ink(a: FloatArray, b: FloatArray, hold: Long = 0) = fingers(a to b, steps = 14, hold = hold, tool = MotionEvent.TOOL_TYPE_STYLUS)
    private fun tile(name: Int) { tap(await<View>("instruments", key(R.string.pen_tools))); rest(600); tap(await<View>("tile", key(name))); rest(700) }

    /** The reader's pens: straight lines, what is held down on, the instruments over the page, and the tray folded away. */
    @Test fun hold() {
        prefs.edit().remove("book_view").remove("pen_straight").remove("tray_spot").putInt("pen_style", 0).commit()
        val f = VaultStore.downloadTarget("Lines - Study notes.pdf"); val d = android.graphics.pdf.PdfDocument(); val small = Paint().apply { textSize = 13f }
        for (i in 1..4) { val g = d.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(420, 595, i).create()); for (k in 0..30) g.canvas.drawText("Line $k of page $i, long enough to look like a real one.", 40f, 60f + k * 16, small); d.finishPage(g) }
        f.outputStream().use { d.writeTo(it) }; d.close(); val id = ui { VaultStore.adopt(f, "Lines - Study notes.pdf", "application/pdf", null) }.id
        ctx.startActivity(Intent(ctx, PdfViewerActivity::class.java).putExtra(Viewers.EXTRA_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); val act = comes(PdfViewerActivity::class.java); rest(2500)
        ui { act.javaClass.getDeclaredMethod("startWriting").apply { isAccessible = true }.invoke(act) }; rest(1500)
        val sheet = act.findViewById<AnnotatedPageView>(R.id.page); val desk = act.findViewById<View>(R.id.desk); val tray = await<PenTray>("the pens", { it is PenTray && it.isShown })
        fun on(fx: Double, fy: Double) = ui { val r = sheet.paperRect()!!; val o = IntArray(2); sheet.getLocationOnScreen(o); val k = desk.scaleX; p(o[0] + k * (r.left + fx * r.width()), o[1] + k * (r.top + fy * r.height())) }
        fun marks() = ui { sheet.marks.toList() }
        // What is written on both open pages together.
        val doc = act.javaClass.getDeclaredField("marks").apply { isAccessible = true }.get(act) as DocumentMarks
        fun total() = ui { doc.count() }
        fun last() = marks().last()
        fun pts() = last().points.copyOf()
        tap(await<View>("the pen", key(R.string.pen_pen))); rest(300); ui { Glass.closePop(act.findViewById(R.id.root)) }
        // One key, and every stroke is a straight line.
        tap(await<View>("straight", key(R.string.pen_straight))); rest(300)
        pen((0..12).map { on(.08 + it * .028, .2 + .012 * Math.sin(it * 1.1)) }); rest(300); val n0 = marks().size
        assertEquals("a straight line", 4, pts().size); shot("h01_line")
        // Held down on, it is picked up and goes along; its end is pulled; a tap beside puts it down and writes nothing.
        val a = pts(); ink(on(.25, .2), on(.25, .3), hold = 650); rest(300); val c = pts(); shot("h02_moved")
        assertEquals("nothing new", n0, marks().size); assertTrue("it moved down: ${a.toList()} ${c.toList()}", c[1] > a[1] + .07f && c[3] > a[3] + .07f); assertNotNull(ui { sheet.selected })
        fun scr(x: Float, y: Float) = on(x / 2.0, y.toDouble())
        ink(scr(c[2], c[3]), on(.34, .4)); rest(300); val e = pts(); shot("h03_end"); assertTrue("one end pulled: ${c.toList()} ${e.toList()}", e[3] > c[3] + .06f && Math.abs(e[0] - c[0]) < .01f && Math.abs(e[1] - c[1]) < .01f)
        on(.2, .6).let { pen(listOf(it, it)) }; rest(300); assertEquals("the tap beside writes nothing", n0, marks().size); assertEquals("and puts it down", null, ui { sheet.selected })
        ink(on(.1, .5), on(.4, .505)); rest(300); assertEquals("and the pen writes on", n0 + 1, marks().size); pts().let { assertTrue("all but level is level: ${it.toList()}", it[1] == it[3]) }
        // The finger picks up too, and the highlighter's marks as well.
        tap(await<View>("the highlighter", key(R.string.pen_highlight))); rest(300); ui { Glass.closePop(act.findViewById(R.id.root)) }
        ink(on(.08, .62), on(.4, .62)); rest(300); val h = pts(); assertEquals(4, h.size); ink(on(.2, .62), on(.2, .7), hold = 650); rest(300); assertTrue("the highlight moved", pts()[1] > h[1] + .05f); shot("h04_highlight")
        on(.2, .85).let { pen(listOf(it, it)) }; rest(300)
        // Handwriting, whole, by its corner.
        tap(await<View>("the pen", key(R.string.pen_pen))); rest(300); tap(await<View>("straight", key(R.string.pen_straight))); rest(300)
        pen((0..20).map { on(.1 + it * .008, .8 + .02 * Math.sin(it * .9)) }); rest(300); val w = pts(); assertTrue("free again", w.size > 8)
        val start = on(.1, .8); ink(start, start, hold = 650); rest(300); assertNotNull("handwriting is picked up", ui { sheet.selected }); val q = pts(); fun wide(v: FloatArray) = v.filterIndexed { i, _ -> i % 2 == 0 }.let { it.max() - it.min() }
        val r = q.filterIndexed { i, _ -> i % 2 == 0 }.max(); val bt = q.filterIndexed { i, _ -> i % 2 == 1 }.max(); ink(scr(r, bt), on(.4, .88)); rest(300); shot("h05_hand"); assertTrue("and grows: ${wide(q)} ${wide(pts())}", wide(pts()) > wide(q) * 1.2f)
        on(.2, .7 - .15).let { pen(listOf(it, it)) }; rest(300)
        // Two lines at once.
        prefs.edit().putInt("pen_style", PenStyle.DOUBLE.ordinal).commit(); tap(await<View>("pencil", key(R.string.pen_pencil))); tap(await<View>("the pen", key(R.string.pen_pen))); rest(300)
        pen((0..12).map { on(.58 + it * .025, .3 + .008 * Math.sin(it * 1.1)) }); rest(300); assertEquals("a double line", 4, pts().size); assertEquals(PenStyle.DOUBLE.ordinal, last().pen); shot("h06_double")
        prefs.edit().putInt("pen_style", 0).commit(); tap(await<View>("pencil", key(R.string.pen_pencil))); tap(await<View>("the pen", key(R.string.pen_pen))); rest(300)
        // The instruments lie on the page: same tray, same size of page.
        val k0 = ui { desk.scaleX }; tap(await<View>("instruments", key(R.string.pen_tools))); rest(700); shot("h07_card"); tap(await<View>("ruler", key(R.string.tool_ruler))); rest(900); shot("h08_ruler")
        assertEquals("the page keeps its size", k0, ui { desk.scaleX }, 0.0001f); assertTrue("the same pens", ui { tray.isShown }); assertEquals("no second palette", null, anywhere<View> { it is InkSheet })
        val plot = await<PlotterSheet>("the ruler", { it is PlotterSheet && it.isShown }); val b0 = box(plot); val en = ui { plot.ends() }
        val n1 = total(); val ox = b0.left; val oy = b0.top; val dx = en[2] - en[0]; val dy = en[3] - en[1]; val l = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat(); val off = 26 * act.resources.displayMetrics.density
        fun by(t: Float, o: Float) = p(ox + en[0] + dx * t - dy / l * o, oy + en[1] + dy * t + dx / l * o)
        pen((0..12).map { by(.55f + it * .03f, off + (if (it % 2 == 0) 5 else -5)) }); rest(300); assertEquals("a line along it", n1 + 1, total()); assertEquals(4, pts().size); shot("h09_along")
        // Along it also where the fold cuts the line short.
        val g = pts(); val pr = ui { sheet.paperRect()!! }; val run = (g[3] - g[1]) * pr.height() / ((g[2] - g[0]) * pr.width() / 2)
        assertTrue("it runs as the ruler does: $run and ${dy / dx}", Math.abs(run - dy / dx) < .04f)
        drag(by(.5f, 0f), by(.5f, -140f)); rest(300); assertTrue("the finger moves the ruler", ui { plot.ends() }[1] != en[1]); assertEquals(n1 + 1, total())
        tile(R.string.tool_calc); shot("h10_calc"); tile(R.string.tool_calc); tile(R.string.tool_disc); shot("h11_disc"); tile(R.string.tool_disc); tile(R.string.tool_wind); shot("h12_wind"); tile(R.string.tool_wind); tile(R.string.tool_ruler); assertEquals("put away", null, anywhere<View> { it is PlotterSheet })
        // Folded away, the pen writes on.
        tap(await<View>("shrink", key(R.string.pen_fold))); rest(900); shot("h13_small"); val dp = act.resources.displayMetrics.density; assertTrue("small: ${box(tray)}", box(tray).height() < 70 * dp && box(tray).width() < 70 * dp)
        val n2 = total(); pen((0..12).map { on(.6 + it * .02, .7 + .02 * Math.sin(it * .9)) }); rest(300); assertEquals("it still writes", n2 + 1, total())
        val was = box(tray); drag(p(was.exactCenterX(), was.exactCenterY()), p(box(act.window.decorView).width() - 200, 500)); rest(500); assertTrue("it lies where it is put", box(tray).left > was.left + 300); shot("h14_dragged"); assertTrue(ui { tray.small })
        tap(tray); rest(900); assertTrue("back whole", box(tray).height() > 300 * dp || box(tray).width() > 300 * dp); shot("h15_back")
        prefs.edit().remove("tray_spot").commit(); ui { act.finish() }
    }

    /** The regulations: the same pens, what was written before kept, and the pen's eraser. */
    @Test fun fars() {
        prefs.edit().remove("pen_straight").putInt("pen_style", 0).commit()
        File(ctx.filesDir, "regs/ink").deleteRecursively(); File(ctx.filesDir, "regs/ink").mkdirs()
        val body = (1..26).joinToString("") { "<P>(${'a' + (it - 1)}) Made-up paragraph number $it, long enough that it runs over more than one line of the screen so that the page has to be moved to be read to its end.</P>" }
        File(ctx.filesDir, "regs/t14-p61.xml").writeText("<DIV5 N=\"61\"><HEAD>PART 61</HEAD><DIV6 N=\"A\"><HEAD>Subpart A</HEAD><DIV8 N=\"61.56\"><HEAD>§ 61.56 Flight review.</HEAD>$body</DIV8><DIV8 N=\"61.57\"><HEAD>§ 61.57 Recent flight experience.</HEAD>$body</DIV8></DIV6></DIV5>"); File(ctx.filesDir, "regs/t14-p61.xml.date").writeText("2026-12-01")
        val ink = File(ctx.filesDir, "regs/ink/t14-p61-61.56.json"); ink.writeText("""[{"t":"PEN","c":-11689985,"p":[0.1,0.1,0.2,0.12,0.4,0.1]},{"t":"HIGHLIGHT","c":-5317,"p":[0.1,0.03,0.5,0.03]}]""")
        ctx.startActivity(Intent(ctx, RegsActivity::class.java).putExtra("title", 14).putExtra("part", "61").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); val act = comes(RegsActivity::class.java); rest(1200)
        fun words(t: String) = { v: View -> v.isShown && v is android.widget.TextView && v.text.contains(t) }
        tap(await<View>("section", words("61.56"))); rest(1200); shot("f01_section")
        val sheet = await<AnnotatedPageView>("the sheet", { it is AnnotatedPageView }); assertEquals("the old ink is there", 2, ui { sheet.marks.size })
        // With no pens out: the page moves under the finger, and the pen's eraser rubs out.
        val scroll = ui { var v: View = sheet; while (v !is android.widget.ScrollView) v = v.parent as View; v }; val all = box(act.window.decorView); val s0 = box(sheet)
        fun at(fx: Double, fy: Double) = ui { val o = IntArray(2); sheet.getLocationOnScreen(o); p(o[0] + sheet.width * fx, o[1] + sheet.width * fy) }
        rub(at(.2, .02), at(.2, .04)); rest(300); assertEquals("the eraser works by itself", 1, ui { sheet.marks.size }); assertTrue("kept", ink.readText().contains("\"v\":2"))
        drag(p(all.exactCenterX(), all.height() * .6), p(all.exactCenterX(), all.height() * .4)); rest(700); assertTrue("it scrolls", ui { scroll.scrollY } > 50); ui { scroll.scrollTo(0, 0) }; rest(300)
        tap(await<View>("the pencil", key(R.string.pen_write))); rest(1000); val tray = await<PenTray>("the pens", { it is PenTray && it.isShown }); shot("f02_pens")
        tap(await<View>("the pen", key(R.string.pen_pen))); rest(300); ui { Glass.closePop(act.findViewById(android.R.id.content)) }
        pen((0..14).map { at(.15 + it * .02, .2 + .012 * Math.sin(it * .9)) }); rest(300); assertEquals("written", 2, ui { sheet.marks.size })
        tap(await<View>("the highlighter", key(R.string.pen_highlight))); rest(300); ink(at(.1, .3), at(.5, .3)); rest(300); assertEquals(3, ui { sheet.marks.size }); shot("f03_written")
        val y0 = ui { sheet.marks.last().points[1] }; ink(at(.3, .3), at(.3, .36), hold = 650); rest(300); assertTrue("held and moved", ui { sheet.marks.last().points[1] } > y0 + .03f); shot("f04_moved")
        at(.7, .2).let { pen(listOf(it, it)) }; rest(300); rub(at(.29, .15), at(.29, .25)); rest(300); assertEquals("the eraser end", 2, ui { sheet.marks.size })
        tap(await<View>("undo", key(R.string.pen_undo))); rest(300); assertEquals("and back", 3, ui { sheet.marks.size })
        fingers(p(all.width() * .45, all.height() * .6) to p(all.width() * .45, all.height() * .35), p(all.width() * .55, all.height() * .6) to p(all.width() * .55, all.height() * .35)); rest(700); assertTrue("two fingers move the page", ui { scroll.scrollY } > 50); assertEquals(3, ui { sheet.marks.size }); shot("f05_scrolled"); ui { scroll.scrollTo(0, 0) }; rest(400)
        tile(R.string.tool_ruler); shot("f06_ruler"); tile(R.string.tool_ruler)
        tap(await<View>("shrink", key(R.string.pen_fold))); rest(700); shot("f07_small"); tap(tray); rest(700)
        tap(await<View>("done", key(R.string.pen_done))); rest(700); shot("f08_done"); assertTrue(!ui { tray.isShown })
        // Another section and back: it is all there.
        tap(await<View>("contents", words("‹ " + ctx.getString(R.string.regs_contents)))); rest(800); tap(await<View>("section", words("61.56"))); rest(1000); assertEquals("kept", 3, await<AnnotatedPageView>("the sheet again", { it is AnnotatedPageView }).marks.size); shot("f09_again")
        ui { act.finish() }
    }

    /** The airport's picture held still: the same pens, the real distance on the ground, and the aeroplane. */
    @Test fun airport() {
        prefs.edit().remove("pen_straight").putInt("pen_style", 0).commit()
        ctx.startActivity(Intent(ctx, AirportDiagramActivity::class.java).putExtra("ident", "BVU").putExtra("icao", "KBVU").putExtra("name", "BOULDER CITY MUNI").putExtra("lat", 35.9475).putExtra("lon", -114.8611).putExtra("elev", 2201).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); val act = comes(AirportDiagramActivity::class.java); rest(4000)
        fun words(t: String) = { v: View -> v.isShown && v is android.widget.TextView && v.text.contains(t) }
        tap(await<View>("pause", words("Pause"))); rest(1500); val sheet = await<AnnotatedPageView>("the sheet", { it is AnnotatedPageView && it.isShown }); val tray = await<PenTray>("the pens", { it is PenTray && it.isShown }); shot("a01_paused")
        val s = box(sheet)
        fun at(x: Double, y: Double) = p(s.left + s.width() * x, s.top + s.height() * y)
        fun n() = ui { sheet.marks.size }
        tap(await<View>("the pen", key(R.string.pen_pen))); rest(300); ui { find<View>(act.window.decorView) { it.tag == "glass_pop" }?.let { (it.parent as ViewGroup).removeView(it) } }
        pen((0..14).map { at(.3 + it * .02, .4 + .02 * Math.sin(it * .9)) }); rest(300); assertEquals(1, n())
        tap(await<View>("straight", key(R.string.pen_straight))); rest(200); ink(at(.3, .5), at(.6, .52)); rest(300); assertEquals(2, n()); assertEquals(4, ui { sheet.marks.last().points.size })
        val map = await<org.osmdroid.views.MapView>("the map") { it is org.osmdroid.views.MapView && it.isShown }; val c0 = ui { map.mapCenter.latitude }
        tile(R.string.tool_ruler); shot("a02_ruler"); val plot = await<PlotterSheet>("the ruler", { it is PlotterSheet && it.isShown }); val said = ui { plot.reading().first }; note("airport ruler: $said"); assertTrue(said, said.contains("ft") && said.contains(" m"))
        val e = ui { plot.ends() }; val far = ui { val o = IntArray(2); map.getLocationOnScreen(o); val a = map.projection.fromPixels((e[0]).toInt(), (e[1]).toInt()) as org.osmdroid.util.GeoPoint; val b = map.projection.fromPixels((e[2]).toInt(), (e[3]).toInt()) as org.osmdroid.util.GeoPoint; a.distanceToAsDouble(b) }
        val ft = Regex("([\\d,]+) ft").find(said)!!.groupValues[1].replace(",", "").toDouble(); assertTrue("the real distance: $ft and ${far * 3.28084}", Math.abs(ft / (far * 3.28084) - 1) < .02)
        tile(R.string.tool_ruler); tile(R.string.tool_plane); drag(at(.5, .6), at(.6, .55)); rest(400); shot("a03_plane"); val planes = await<PlaneStamps>("planes", { it is PlaneStamps }); fun stamps() = ui { (PlaneStamps::class.java.getDeclaredField("all").apply { isAccessible = true }.get(planes) as List<*>).size }
        assertEquals("an aeroplane", 1, stamps()); assertEquals("nothing drawn by it", 2, n()); tap(await<View>("undo", key(R.string.pen_undo))); rest(300); assertEquals(0, stamps()); tap(await<View>("redo", key(R.string.pen_redo))); rest(300); assertEquals(1, stamps())
        tap(await<View>("the pen", key(R.string.pen_pen))); rest(300); ui { find<View>(act.window.decorView) { it.tag == "glass_pop" }?.let { (it.parent as ViewGroup).removeView(it) } }
        rub(at(.48, .6), at(.52, .6)); rest(300); assertEquals("rubbed out", 0, stamps()); rub(at(.4, .47), at(.4, .55)); rest(300); assertEquals(1, n())
        tap(await<View>("shrink", key(R.string.pen_fold))); rest(700); shot("a04_small"); tap(tray); rest(700); assertEquals("the view held still", c0, ui { map.mapCenter.latitude }, 1e-9)
        tap(await<View>("done", key(R.string.pen_done))); rest(1000); shot("a05_plays"); assertEquals("gone when it plays", null, anywhere<View> { it is AnnotatedPageView }); ui { act.finish() }
    }

    /** A phone full of chart tiles on the day after a new edition: the map opens at once, and keeps them. */
    @Test fun opens() {
        val db = File(ctx.filesDir, "osmdroid/tiles/cache.db").apply { parentFile!!.mkdirs() }
        ui { org.osmdroid.config.Configuration.getInstance().apply { osmdroidBasePath = File(ctx.filesDir, "osmdroid"); osmdroidTileCache = File(ctx.filesDir, "osmdroid/tiles") } }
        org.osmdroid.tileprovider.modules.SqlTileWriter().onDetach(); org.osmdroid.tileprovider.modules.SqlTileWriter()
        val n = 4000; val old = System.currentTimeMillis() + 6L * 86400000; val junk = ByteArray(60000).also { java.util.Random(1).nextBytes(it) }
        fun sql(f: File) = android.database.sqlite.SQLiteDatabase.openDatabase(f.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE)
        sql(db).use { d -> d.beginTransaction(); for (i in 0 until n) d.insert("tiles", null, android.content.ContentValues().apply { put("key", 5_000_000L + i); put("provider", if (i % 2 == 0) "sectional" else "tac"); put("tile", junk); put("expires", old) }); d.setTransactionSuccessful(); d.endTransaction() }
        // What the old way cost, on a copy.
        val copy = File(ctx.cacheDir, "copy.db"); db.copyTo(copy, true); val t = SystemClock.uptimeMillis(); sql(copy).use { it.delete("tiles", "provider IN ('sectional','tac')", null) }; note("opens: throwing $n tiles away took ${SystemClock.uptimeMillis() - t} ms"); copy.delete()
        prefs.edit().putString("faa_tiles_ed", "2026-10-29").commit()
        val t0 = SystemClock.uptimeMillis(); ctx.startActivity(Intent(ctx, MapActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); while (anywhere<View> { it is org.osmdroid.views.MapView && it.isShown && it.width > 0 } == null) { SystemClock.sleep(20); assertTrue(SystemClock.uptimeMillis() - t0 < 30000) }
        val first = SystemClock.uptimeMillis() - t0; var worst = 0L; for (k in 1..30) { val a = SystemClock.uptimeMillis(); ui { }; worst = maxOf(worst, SystemClock.uptimeMillis() - a); SystemClock.sleep(50) }; note("opens: the map after $first ms, longest wait afterwards $worst ms"); shot("o01_open")
        val end = SystemClock.uptimeMillis() + 90000; while (prefs.getString("faa_tiles_ed", null) == "2026-10-29" && SystemClock.uptimeMillis() < end) SystemClock.sleep(300); note("opens: marked after ${SystemClock.uptimeMillis() - t0} ms"); assertEquals(ChartUpdates.vfrEdition(), prefs.getString("faa_tiles_ed", null))
        sql(db).use { d ->
            fun c(w: String) = d.rawQuery("SELECT COUNT(*) FROM tiles WHERE key >= 5000000 AND key < ${5_000_000 + n} AND $w", null).use { it.moveToFirst(); it.getInt(0) }
            assertEquals("all still there", n, c("1")); assertEquals("and marked", n, c("expires < ${System.currentTimeMillis()}"))
            d.rawQuery("SELECT tile FROM tiles WHERE key = 5000007", null).use { it.moveToFirst(); assertTrue("whole", it.getBlob(0).contentEquals(junk)) }; d.delete("tiles", "key >= 5000000 AND key < ${5_000_000 + n}", null) }
        assertTrue("the map opened in $first ms", first < 12000)
    }

    /** A short film of its own: coloured ground, a moving bar, so a frame of it is a picture. */
    private fun film(name: String, at: String?, hue: Float): VaultItem {
        val f = VaultStore.downloadTarget(name); val w = 640; val h = 360
        val fmt = android.media.MediaFormat.createVideoFormat("video/avc", w, h).apply { setInteger("color-format", android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible); setInteger("bitrate", 800000); setInteger("frame-rate", 10); setInteger("i-frame-interval", 1) }
        val c = android.media.MediaCodec.createEncoderByType("video/avc"); c.configure(fmt, null, null, android.media.MediaCodec.CONFIGURE_FLAG_ENCODE); c.start()
        val mux = android.media.MediaMuxer(f.path, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); var track = -1; val info = android.media.MediaCodec.BufferInfo(); var sent = 0; val n = 60; var end = false
        while (!end) {
            if (sent <= n) { val i = c.dequeueInputBuffer(10000); if (i >= 0) { if (sent < n) { val img = c.getInputImage(i)!!
                for ((k, p) in img.planes.withIndex()) { val b = p.buffer; val pw = if (k == 0) w else w / 2; val ph = if (k == 0) h else h / 2
                    for (y in 0 until ph) for (x in 0 until pw) b.put(y * p.rowStride + x * p.pixelStride, (if (k == 0) 40 + 150 * y / ph + (if (x / 40 == sent % 16) 50 else 0) else if (k == 1) 128 + (90 * Math.cos(hue.toDouble() + x * 2.0 / pw)).toInt() else 128 + (90 * Math.sin(hue.toDouble() + y * 2.0 / ph)).toInt()).toByte()) }
                c.queueInputBuffer(i, 0, w * h * 3 / 2, sent * 100000L, 0) } else c.queueInputBuffer(i, 0, 0, sent * 100000L, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM); sent++ } }
            val o = c.dequeueOutputBuffer(info, 10000)
            if (o == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(c.outputFormat); mux.start() }
            else if (o >= 0) { if (info.size > 0 && info.flags and android.media.MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) mux.writeSampleData(track, c.getOutputBuffer(o)!!, info); if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) end = true; c.releaseOutputBuffer(o, false) }
        }
        c.stop(); c.release(); mux.stop(); mux.release(); return ui { VaultStore.adopt(f, name, "video/mp4", at) }
    }

    /** The first screen: the places at its side, the map, what to go on with, and everything as cards. */
    @Test fun front() {
        ui { VaultStore.items.toList().forEach { VaultStore.deleteItem(it) }; VaultStore.folders.toList().forEach { VaultStore.deleteFolder(it.id) } }; File(ctx.filesDir, "home_map.jpg").delete()
        fun book(name: String, at: String?, c: Int, title: String, n: Int = 40) = VaultStore.downloadTarget(name).let { f -> val d = android.graphics.pdf.PdfDocument(); val big = Paint().apply { textSize = 46f; color = Color.WHITE; isFakeBoldText = true; isAntiAlias = true }
            for (i in 1..n) { val g = d.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(612, 792, i).create()); if (i == 1) { g.canvas.drawColor(c); title.split(' ').forEachIndexed { k, w -> g.canvas.drawText(w, 50f, 130f + 54 * k, big) }; g.canvas.drawCircle(420f, 560f, 130f, Paint().apply { color = 0x44FFFFFF }) } else g.canvas.drawText("$i", 200f, 200f, Paint().apply { textSize = 60f }); d.finishPage(g) }
            f.outputStream().use { d.writeTo(it) }; d.close(); ui { VaultStore.adopt(f, name, "application/pdf", at) } }
        val gleim = ui { VaultStore.addFolder("Gleim", null) }; val more = ui { VaultStore.addFolder(NoteShelf.BIG, null) }; val sup = ui { VaultStore.addFolder("📘 Chart Supplement", null) }; ui { VaultStore.addFolder("📚 References", null); VaultStore.addFolder("📝 Notes", null) }
        val films = listOf("1- Night operations.mp4", "2- Preflight inspection.mp4", "3- Weather charts and what they say about tomorrow.mp4", "4- Airspace.mp4").mapIndexed { i, n -> film(n, gleim.id, i * 1.3f) }
        for (i in 1..3) book("$i- Lesson - Study notes.pdf", more.id, 0xFF37474F.toInt(), "Lesson $i", 3); book("Southwest.pdf", sup.id, 0xFF1E6B52.toInt(), "South West", 3)
        val a = book("Advanced Avionics Handbook .pdf", null, 0xFF0D47A1.toInt(), "Advanced Avionics Handbook"); val b = book("Instrument Flying Handbook .pdf", null, 0xFFE07A10.toInt(), "Instrument Flying Handbook", 60)
        for ((n, c) in listOf("Instruments Procedures Handbook .pdf" to 0xFF5D4E37.toInt(), "Airplane Flying Handbook.pdf" to 0xFF2A6FB0.toInt(), "Pilot's Handbook of Aeronautical Knowledge.pdf" to 0xFF8E2430.toInt(), "Risk Management.pdf" to 0xFF3C3C6E.toInt())) book(n, null, c, n.dropLast(4), 4)
        ui { VaultStore.adopt(VaultStore.downloadTarget("Panel.jpg").apply { outputStream().use { o -> Bitmap.createBitmap(900, 700, Bitmap.Config.ARGB_8888).also { m -> Canvas(m).apply { drawColor(0xFF24506B.toInt()); for (k in 0..8) drawCircle(100f * k, 350f, 60f, Paint().apply { color = 0xFFEEBB44.toInt() - k * 0x101008 }) } }.compress(Bitmap.CompressFormat.JPEG, 80, o) } }, "Panel.jpg", "image/jpeg", null) }
        ui { VaultStore.adopt(VaultStore.downloadTarget("Weights.xlsx").apply { writeText("x") }, "Weights.xlsx", "application/octet-stream", null) }
        val now = System.currentTimeMillis(); prefs.edit().putLong("pos_${films[0].id}", 1_500_000).putLong("dur_${films[0].id}", 2_700_000).putLong("at_${films[0].id}", now).putLong("pos_${films[3].id}", 60_000).putLong("dur_${films[3].id}", 600_000).putLong("at_${films[3].id}", now - 9000)
            .putBoolean("done_${films[1].id}", true).putInt("pdf_${a.id}", 11).putLong("at_${a.id}", now - 5000).putInt("pdf_${b.id}", 24).putLong("at_${b.id}", now).commit()
        fun start(): MainActivity { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); rest(4500); anywhere<View>(words("Later"))?.let { tap(it); rest(800) }; return now() as MainActivity }
        fun tagged(t: String) = { v: View -> v.isShown && v.tag == t }
        fun called(t: String) = { v: View -> v.isShown && v.contentDescription == t }
        fun shown(t: String) = anywhere<View>(words(t)) != null
        fun back() { ins.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); rest(1200) }
        val act = start(); rest(2500); shot("n01_home")
        val map = box(await<View>("the map", tagged("home_map"))); val film = box(await<View>("the film", tagged("home_film"))); assertTrue("beside each other: $map $film", film.left >= map.right && film.top == map.top && map.width() > 200)
        assertTrue("the last film", shown("1- Night operations")); assertTrue("20 minutes and a part of it left", shown("21 min left")); assertTrue("the page of the book", shown("Page 25 of 60")); assertTrue(shown("Page 12 of 40"))
        assertTrue("a sign of its own", shown("📘") && shown("Chart Supplement")); assertTrue("how much is watched", shown("1 of 4 watched")); assertTrue("without its ending", shown("Advanced Avionics Handbook"))
        // Along the page and back; what is under the finger opens.
        val list = act.findViewById<View>(R.id.list) ?: await("the list", { it.id == R.id.list }); val l = box(list)
        drag(p(l.exactCenterX(), l.bottom - 200), p(l.exactCenterX(), l.top + 120)); rest(1500); shot("n02_along"); assertTrue("the picture and the other files", shown("Panel") && shown("Weights.xlsx"))
        fun top() = ui { (list as androidx.recyclerview.widget.RecyclerView).computeVerticalScrollOffset() }
        val y = top(); assertTrue("moved", y > 0)
        // A folder, its films with how far they are, and back where one was.
        ui { (list as androidx.recyclerview.widget.RecyclerView).scrollToPosition(0) }; rest(600); tap(await<View>("the folder", words("Gleim"))); rest(3500); shot("n03_folder")
        assertTrue("its head", shown("1 of 4 watched · 2 in progress")); assertTrue("one is watched", shown("✓ Watched")); assertTrue("the notes key", anywhere<View>(called("Study notes")) != null); back(); assertTrue("home again", anywhere<View>(tagged("home_map")) != null)
        // The kinds at the side; Back goes to everything.
        tap(await<View>("videos", called("Videos"))); rest(1500); shot("n04_videos"); assertTrue(shown("4- Airspace")); assertTrue("no map now", anywhere<View>(tagged("home_map")) == null); back(); assertTrue(anywhere<View>(tagged("home_map")) != null)
        tap(await<View>("documents", called("Documents"))); rest(2500); shot("n05_documents"); back()
        // Looking for a file.
        val f = await<android.widget.EditText>("the search", { it is android.widget.EditText && it.isShown }); ui { f.setText("night") }; rest(1200); shot("n06_search"); assertTrue("found in its folder", shown("1- Night operations")); ui { f.setText("zzzz") }; rest(3000); assertTrue(shown("No results")); back(); if (anywhere<View>(tagged("home_map")) == null) back(); assertTrue("the search is over", anywhere<View>(tagged("home_map")) != null && ui { f.text.isEmpty() })
        // The menus: settings, a folder's, a file's, and what can be added.
        tap(await<View>("settings", called("Settings"))); rest(900); shot("n07_settings"); assertTrue(shown("Change PIN")); back()
        box(await<View>("a folder", words("Gleim"))).let { r -> val q = p(r.exactCenterX(), r.exactCenterY()); fingers(q to q, steps = 1, hold = 900) }; rest(900); shot("n08_menu"); assertTrue(shown("Rename")); back()
        tap(await<View>("add", called("Add"))); rest(900); shot("n09_add"); back()
        // What is in the cards of the top opens at once: the book, and the map, whose card then shows it as it was left.
        tap(await<View>("the book", tagged("home_book"))); rest(3000); assertTrue("the reader", now() is PdfViewerActivity); back(); if (now() !is MainActivity) back(); assertTrue(now() is MainActivity)
        val t0 = SystemClock.uptimeMillis(); tap(await<View>("the map", tagged("home_map"))); while (now() !is MapActivity && SystemClock.uptimeMillis() - t0 < 15000) SystemClock.sleep(50); note("front: the map after ${SystemClock.uptimeMillis() - t0} ms"); assertTrue(now() is MapActivity); rest(7000); shot("n10_map")
        ui { val m = now0().javaClass.getDeclaredField("map").apply { isAccessible = true }.get(now0()) as View; val s = SystemClock.uptimeMillis(); HomePictures.keepMap(m); note("front: the map's picture took ${SystemClock.uptimeMillis() - s} ms") }; rest(1500); note("front: picture of the map kept: ${File(ctx.filesDir, "home_map.jpg").length()} bytes")
        ui { now0().finish() }; rest(1500); if (now() !is MainActivity) start(); rest(1200); shot("n11_map_card")
        // Upright, by day, in Arabic's direction and on a phone.
        ui { act0().requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }; rest(4000); shot("n12_upright"); await<View>("the map upright", tagged("home_map")); ui { act0().requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }; rest(3000)
        prefs.edit().putString("theme_mode", "light").commit(); ui { EfbUi.applyTheme(ctx) }; rest(1000); start(); shot("n13_day"); prefs.edit().putString("theme_mode", "dark").commit(); ui { EfbUi.applyTheme(ctx) }; rest(1000)
        val dev = UiDevice.getInstance(ins); try { dev.executeShellCommand("wm size 1080x2280"); dev.executeShellCommand("wm density 420"); rest(6000); start(); rest(1500); shot("n14_phone"); await<View>("the map on a phone", tagged("home_map")) } finally { dev.executeShellCommand("wm size reset"); dev.executeShellCommand("wm density reset") }
        rest(3000)
    }

    /** The documents on their shelves: by what they are, a book's chapters as one book, copies seen, the airports by their letters. */
    @Test fun docs() {
        ui { VaultStore.items.toList().forEach { VaultStore.deleteItem(it) }; VaultStore.folders.toList().forEach { VaultStore.deleteFolder(it.id) } }
        fun book(name: String, at: String?, c: Int, title: String, n: Int = 12) = VaultStore.downloadTarget(name).let { f -> val d = android.graphics.pdf.PdfDocument(); val big = Paint().apply { textSize = 46f; color = if (c == Color.WHITE) Color.DKGRAY else Color.WHITE; isFakeBoldText = true; isAntiAlias = true }
            for (i in 1..n) { val g = d.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(612, 792, i).create()); if (i == 1) { g.canvas.drawColor(c); title.split(' ').forEachIndexed { k, w -> g.canvas.drawText(w, 50f, 130f + 54 * k, big) } }; d.finishPage(g) }
            f.outputStream().use { d.writeTo(it) }; d.close(); ui { VaultStore.adopt(f, name, "application/pdf", at) } }
        val refs = ui { VaultStore.addFolder(EfbCheckActivity.REFERENCES, null) }.id; val sup = ui { VaultStore.addFolder(SupplementShelf.FOLDER, null) }.id; val big = ui { VaultStore.addFolder(NoteShelf.BIG, null) }.id; val a = ui { VaultStore.addFolder("Sportys", big) }.id; val b = ui { VaultStore.addFolder("Maneuvers", big) }.id
        val ed = OfflinePack.csEdition(); val w = Color.WHITE
        val ch = listOf("2 Ground Operations", "3 Basic Flight Maneuvers", "4 Energy Management").map { book("Airplane Flying Handbook · Chapter $it.pdf", refs, w, "Chapter") }; book("Aviation Weather Handbook · Chapter 3 Hazards.pdf", refs, w, "Hazards")
        val ifh = book("Instrument Flying Handbook .pdf", null, 0xFFE07A10.toInt(), "Instrument Flying Handbook", 60); book("Instruments Procedures Handbook .pdf", null, 0xFF5D4E37.toInt(), "Procedures"); book("Pilot's Handbook of Aeronautical Knowledge.pdf", null, 0xFF8E2430.toInt(), "PHAK"); book("PHAK FAA-H-8083-25.pdf", refs, 0xFF8E2430.toInt(), "PHAK")
        for (n in listOf("Private Pilot ACS Airplane", "Pilot Controller Glossary", "AC 91-78A · Use of Electronic Flight Bags", "Conducting an Effective Flight Review", "Tips for Avoiding TFRs (NORAD)", "AIM · Aeronautical Information Manual")) book("$n.pdf", refs, w, n, 5)
        for (n in listOf("LAS", "HND", "BVU")) book("$n · Chart Supplement · $ed.pdf", sup, w, n, 2); book("Chart Supplement · Southwest · $ed.pdf", sup, 0xFF1E6B52.toInt(), "Southwest", 3); book("VGT · Chart Supplement · 05SEP2024.pdf", sup, w, "VGT", 1)
        for (i in 1..9) book("$i- Lesson $i - Study notes.pdf", if (i < 6) a else b, 0xFF37474F.toInt(), "Lesson $i", 2); book("My lease.pdf", null, 0xFF3C3C6E.toInt(), "Lease", 1); ui { VaultStore.adopt(VaultStore.downloadTarget("Weights.xlsx").apply { writeText("x") }, "Weights.xlsx", "application/octet-stream", null) }
        val at = System.currentTimeMillis(); prefs.edit().putInt("pdf_${ifh.id}", 21).putLong("at_${ifh.id}", at).putInt("pdf_${ch[1].id}", 8).putInt("pages_${ch[1].id}", 12).putLong("at_${ch[1].id}", at - 5000).commit()
        File(ctx.filesDir, "aviation").mkdirs(); File(ctx.filesDir, "aviation/airports_us.json").writeText("""[{"id":"LAS","icao":"KLAS","n":"HARRY REID INTL","c":"LAS VEGAS","e":2181,"y":36.08,"x":-115.15},{"id":"HND","icao":"KHND","n":"HENDERSON EXEC","c":"LAS VEGAS","e":2492,"y":35.97,"x":-115.13},{"id":"BVU","icao":"KBVU","n":"BOULDER CITY MUNI","c":"BOULDER CITY","e":2201,"y":35.94,"x":-114.86}]""")
        fun shown(t: String) = anywhere<View>(words(t)) != null
        fun tagged(t: String) = { v: View -> v.isShown && v.tag == t }
        fun back() { ins.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); rest(1200) }
        fun start() { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); rest(4500); anywhere<View>(words("Later"))?.let { tap(it); rest(800) }; tap(await<View>("documents") { it.isShown && it.contentDescription == "Documents" }); rest(3500) }
        start(); shot("d01_shelves")
        assertTrue("what is being read", shown("Reading now") && shown("Page 22 of 60") && shown("Chapter 3 · Page 9 of 12")); assertTrue("its chapters as one", shown("3 chapters") && shown("Chapters 2, 3, 4")); assertTrue("two of the same", shown("2 copies"))
        fun list() = await<androidx.recyclerview.widget.RecyclerView>("the list") { it.id == R.id.list }
        val books = list(); val l = box(books); drag(p(l.exactCenterX(), l.bottom - 160), p(l.exactCenterX(), l.top + 200)); rest(1200); shot("d02_along"); ui { books.scrollToPosition(0) }; rest(500)
        // A book in chapters opens to them, one of them to the reader, and Back comes the same way.
        tap(await<View>("the book in chapters", tagged("book_afh"))); rest(1200); shot("d03_chapters"); assertTrue(shown("Airplane Flying Handbook") && shown("Chapter 3 Basic Flight Maneuvers")); tap(await<View>("the chapter", words("Chapter 3 Basic Flight Maneuvers"))); rest(3000); assertTrue(now() is PdfViewerActivity); back(); if (now() !is MainActivity) back(); assertTrue("still in the book", shown("Chapter 4 Energy Management")); back(); assertTrue("the shelves", shown("Reading now"))
        for ((k, n) in listOf("AIRPORTS" to "d04_airports", "RULES" to "d05_rules", "NOTES" to "d06_notes", "MINE" to "d07_mine")) { tap(await<View>(k, tagged("shelf_$k"))); rest(1800); shot(n)
            when (k) { "AIRPORTS" -> { assertTrue("the airports by name", shown("Henderson Exec") && shown("LAS") && shown("The whole book")); assertTrue("an old page is said to be old", anywhere<View> { it is android.widget.TextView && it.isShown && it.text.startsWith("Out of date") } != null) }
                "RULES" -> assertTrue(shown("AC 91-78A") && shown("Private Pilot ACS") && shown("AIM")); "NOTES" -> assertTrue("by folder", shown("Sportys") && shown("Maneuvers")); else -> assertTrue(shown("My lease") && shown("Weights.xlsx")) } }
        back(); assertTrue("all the shelves", shown("Reading now")); back(); assertTrue("home", anywhere<View>(tagged("home_map")) != null)
        prefs.edit().putString("theme_mode", "light").commit(); ui { EfbUi.applyTheme(ctx) }; rest(1000); start(); shot("d08_day"); prefs.edit().putString("theme_mode", "dark").commit(); ui { EfbUi.applyTheme(ctx) }; rest(1000)
    }

    /** The videos and the pictures by where they came from: Gleim's by their questions' subjects, a course by its folders, screenshots by the month. */
    @Test fun media() {
        ui { VaultStore.items.toList().forEach { VaultStore.deleteItem(it) }; VaultStore.folders.toList().forEach { VaultStore.deleteFolder(it.id) } }
        val was = prefs.getString("study_book_pages", null); val asked = JSONArray(); val gleim = ui { VaultStore.addFolder("Gleim", null) }.id
        val clip = film("seed.mp4", null, 1f); val bytes = VaultStore.fileOf(clip).readBytes(); ui { VaultStore.deleteItem(clip) }
        fun video(name: String, at: String?) = VaultStore.downloadTarget(name).let { f -> f.writeBytes(bytes); ui { VaultStore.adopt(f, name, "video/mp4", at) } }
        val films = listOf(Triple("235", "Determine the pressure altitude with an indicated altitude of 1,380 feet MSL", "PERFORMANCE"), Triple("238", "What is the maximum amount of baggage that can be carried when the airplane is loaded", "WEIGHT & BALANCE"), Triple("244", "If an aircraft is loaded 90 pounds over maximum certificated gross weight", "WEIGHT & BALANCE"),
            Triple("247", "Determine the total distance required to land. OAT = Std Pressure altitude", "PERFORMANCE"), Triple("251", "What is the magnetic heading for a flight from Priest River", "NAVIGATION"), Triple("304", "Determine the magnetic heading for a flight from Fort Worth", "NAVIGATION"), Triple("410", "Which cloud has the greatest turbulence?", "WEATHER"), Triple("500", "Something no rule could place", "GENERAL")).map { (n, q, t) ->
            val page = JSONObject().put("kind", "qa").put("n", n).put("q", q).put("t", t).put("at", 1).put("ch", JSONArray().put(JSONObject().put("l", "A").put("t", "One").put("ok", true)).put(JSONObject().put("l", "B").put("t", "Two"))); asked.put(page); video(StudyBookActivity.videoName(page), gleim) }
        assertTrue("named as on the tablet: ${films[0].name}", films[0].name.startsWith("Q235 – Determine the pressure altitude"))
        val course = ui { VaultStore.addFolder("Private Pilot Course", null) }.id; val a = ui { VaultStore.addFolder("1 Aerodynamics", course) }.id; val b = ui { VaultStore.addFolder("2 Weather", course) }.id
        for (i in 1..8) video("$i- Lesson $i.mp4", if (i < 5) a else b); video("Welcome.mp4", course); video("My first solo.mp4", null)
        fun picture(name: String, at: String?, c: Int) = VaultStore.downloadTarget(name).let { f -> f.outputStream().use { o -> Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(c); compress(Bitmap.CompressFormat.JPEG, 80, o) } }; ui { VaultStore.adopt(f, name, "image/jpeg", at) } }
        for (d in listOf("20261224_101500", "20261226_052800", "20261103_090000")) picture("Screenshot_${d}_Chrome.jpg", null, 0xFF24506B.toInt()); picture("20261226_132838.jpg", null, 0xFF7A5B2B.toInt()); picture("Panel.jpg", null, 0xFF2B7A4B.toInt()); val charts = ui { VaultStore.addFolder("Charts", null) }.id; picture("KBVU pattern.jpg", charts, 0xFF6A3B22.toInt())
        prefs.edit().putString("study_book_pages", asked.toString()).putBoolean("done_${films[0].id}", true).putBoolean("done_${films[1].id}", true).putLong("pos_${films[3].id}", 300_000).putLong("dur_${films[3].id}", 360_000).putLong("at_${films[3].id}", 9).commit()
        fun shown(t: String) = anywhere<View>(words(t)) != null
        fun tagged(t: String) = { v: View -> v.isShown && v.tag == t }
        fun called(t: String) = { v: View -> v.isShown && v.contentDescription == t }
        fun back() { ins.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); rest(1200) }
        fun key(t: String) { tap(await<View>("the key $t", { v -> v.isShown && v is android.widget.TextView && v.text.toString() == t && (v.tag as? String)?.startsWith("source_") == true })); rest(2500) }
        try {
            ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); rest(4500); anywhere<View>(words("Later"))?.let { tap(it); rest(800) }
            tap(await<View>("videos", called("Videos"))); rest(3500); shot("m01_videos"); assertTrue("the places they came from", shown("Gleim") && shown("Private Pilot Course") && shown("My videos")); assertTrue("to go on with", anywhere<View>(tagged("home_film")) != null); assertTrue("how much is watched", shown("2 of 8 watched"))
            val page = await<androidx.recyclerview.widget.RecyclerView>("the list") { it.id == R.id.list }; val l = box(page)
            fun along() { drag(p(l.exactCenterX(), l.bottom - 160), p(l.exactCenterX(), l.top + 160)); rest(1200) }
            along(); shot("m02_along"); ui { page.scrollToPosition(0) }; rest(800)
            key("Gleim"); shot("m03_gleim"); assertTrue("by subject", shown("Navigation") && shown("Performance")); ui { page.scrollToPosition(page.adapter!!.itemCount - 1) }; rest(1500); shot("m04_gleim_end"); assertTrue("the rest", shown("Weight & Balance") || shown("Other")); assertTrue("one of its kind says its subject", anywhere<View> { it is android.widget.TextView && it.isShown && it.text.startsWith("Weather · ") } != null)
            ui { page.scrollToPosition(0) }; rest(800); key("Private Pilot Course"); shot("m05_course"); assertTrue("by its folders", shown("1 Aerodynamics") && shown("1- Lesson 1"))
            ui { page.scrollToPosition(0) }; rest(800); key("My videos"); assertTrue(shown("My first solo") && !shown("1- Lesson 1")); back(); assertTrue("all the places", shown("Gleim") && anywhere<View>(tagged("home_film")) != null); back(); assertTrue("home", anywhere<View>(tagged("home_map")) != null)
            tap(await<View>("images", called("Images"))); rest(3000); shot("m06_images"); assertTrue("the pictures' places", shown("Charts") && shown("Screenshots") && shown("Camera") && shown("My images")); key("Screenshots"); shot("m07_shots"); assertTrue("by the month", shown("December 2026") && shown("November 2026")); back(); assertTrue(shown("Charts")); back()
            // None kept yet: said how one gets here.
            ui { VaultStore.items.filter { it.kind == Kind.IMAGE }.forEach { VaultStore.deleteItem(it) } }; tap(await<View>("images", called("Images"))); rest(1500); shot("m08_none"); assertTrue(anywhere<View> { it is android.widget.TextView && it.isShown && it.text.startsWith("No images yet.") } != null); back()
        } finally { prefs.edit().apply { if (was == null) remove("study_book_pages") else putString("study_book_pages", was) }.commit() }
    }

    /** Words looked for inside all the books at once: read in the background, found by page, lit in the reader, and the place one was reading at kept. */
    @Test fun words() {
        ui { VaultStore.items.toList().forEach { VaultStore.deleteItem(it) }; VaultStore.folders.toList().forEach { VaultStore.deleteFolder(it.id) } }; ctx.deleteDatabase("book_words.db")
        val pen = Paint().apply { textSize = 13f; isAntiAlias = true }; val title = Paint().apply { textSize = 24f; isFakeBoldText = true; isAntiAlias = true }
        fun book(name: String, n: Int, page: (Int) -> Pair<String, List<String>>) = VaultStore.downloadTarget(name).let { f -> val d = android.graphics.pdf.PdfDocument()
            for (i in 1..n) { val g = d.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(612, 792, i).create()); val (h, l) = page(i); if (h.isNotEmpty()) g.canvas.drawText(h, 50f, 80f, title); l.forEachIndexed { k, t -> g.canvas.drawText(t, 50f, 120f + 20 * k, pen) }; d.finishPage(g) }
            f.outputStream().use { d.writeTo(it) }; d.close(); ui { VaultStore.adopt(f, name, "application/pdf", null) } }
        val plain = List(20) { "The airplane is flown with small and smooth movements, line $it of this page." }
        val big = book("Pilot's Handbook of Aeronautical Knowledge.pdf", 150) { i -> when (i) {
            3 -> "Contents" to List(12) { "Carburetor ice ........ 7-${it + 8}" }
            12 -> "" to listOf("Many things are checked before takeoff.", "Among them is the heater, as carburetor ice may form on the ground too.") + plain
            140 -> "Carburetor Ice" to listOf("As mentioned earlier, one disadvantage of the float-type carburetor is its icing", "tendency. Carburetor ice occurs due to the effect of fuel vaporization and the", "decrease in air pressure in the venturi.") + plain
            else -> "Page $i" to plain } }
        book("Sportys Day 4.pdf", 4) { i -> "" to if (i == 2) listOf("Carb heat melts carburetor ice.", "Basic VFR minimums are in 91.155 of the rules.") else plain }
        book("Scanned form.pdf", 2) { "" to emptyList() }
        prefs.edit().putInt("pdf_${big.id}", 57).putLong("update_checked", System.currentTimeMillis()).commit()
        fun shown(t: String) = anywhere<View>(words(t)) != null
        fun tagged(t: String) = { v: View -> v.isShown && v.tag == t }
        fun back() { ins.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); rest(1200) }
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); rest(4000); anywhere<View>(words("Later"))?.let { tap(it); rest(800) }
        val field = await<android.widget.EditText>("the search") { it is android.widget.EditText && it.isShown }; ui { field.requestFocus(); field.setText("carburetor ice") }; rest(1500); shot("w01_reading")
        val t0 = SystemClock.elapsedRealtime(); while (!BookWords.state(ctx).done && SystemClock.elapsedRealtime() - t0 < 90_000) rest(500); val st = BookWords.state(ctx); note("words: read ${st.read} of ${st.all}, ${st.blank} without words, in ${SystemClock.elapsedRealtime() - t0} ms"); assertTrue("all read", st.done); assertEquals("the scanned one", 1, st.blank)
        val t1 = SystemClock.elapsedRealtime(); val f = BookWords.find(ctx, "carburetor ice"); note("words: found in ${SystemClock.elapsedRealtime() - t1} ms: " + f.joinToString { b -> b.item.name + " " + b.hits.joinToString("/") { "${it.page + 1}" } })
        assertEquals("both books", 2, f.size); assertEquals("the page about it first, the contents last", listOf(140, 12, 3), f.first { it.item.id == big.id }.hits.map { it.page + 1 }); assertEquals("a rule's number", 2, BookWords.find(ctx, "91.155").single().hits.single().page + 1); assertTrue(BookWords.find(ctx, "propeller governor").isEmpty())
        rest(2500); (ctx.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).let { m -> ui { m.hideSoftInputFromWindow(field.windowToken, 0) } }; rest(1500); shot("w02_found")
        assertTrue("the choice", shown("Inside books 4") && shown("Files 0")); assertTrue("what cannot be searched is said", shown("1 file is pictures only and cannot be searched")); assertTrue(shown("p. 140") && shown("p. 12"))
        tap(await<View>("the page", tagged("line_139"))); rest(5000); shot("w03_lit"); val r = now(); assertTrue("the reader", r is PdfViewerActivity); val v = await<AnnotatedPageView>("the page itself") { it is AnnotatedPageView && it.isShown }; assertTrue("the words are lit", ui { v.find }.equals("Carburetor Ice", true))
        back(); assertTrue("back at what was found", now() is MainActivity && shown("p. 140")); assertEquals("the place in the book is kept", 57, prefs.getInt("pdf_${big.id}", -1))
        // A name of a file and words in a book, together; and only one of them.
        ui { field.setText("sportys") }; rest(2500); shot("w04_name"); ui { field.setText("91.155") }; rest(2500); tap(await<View>("inside only", tagged("where_books"))); rest(1200); shot("w05_rule"); assertTrue(shown("p. 2")); ui { field.setText("propeller governor") }; rest(2500); shot("w06_none"); ui { field.setText("") }; rest(1500); assertTrue("home again", anywhere<View>(tagged("home_map")) != null)
        prefs.edit().putString("theme_mode", "light").commit(); ui { EfbUi.applyTheme(ctx) }; rest(1500); val again = await<android.widget.EditText>("the search") { it is android.widget.EditText && it.isShown }; ui { again.setText("carburetor ice") }; rest(3000); shot("w07_day"); prefs.edit().putString("theme_mode", "dark").commit(); ui { EfbUi.applyTheme(ctx) }; rest(1000)
    }

    /** A stand-in for Gemini as the examiner: what it is asked, whether a recording came with it, and an answer of the shape asked for. */
    private class Examiner(val answer: (Int) -> String) : Thread() {
        val sock = java.net.ServerSocket(0, 20, java.net.InetAddress.getByName("127.0.0.1")); val asked = java.util.concurrent.CopyOnWriteArrayList<String>(); @Volatile var sound = 0
        override fun run() { while (!sock.isClosed) try { sock.accept().use { one(it) } } catch (e: Exception) { } }
        private fun one(s: java.net.Socket) {
            val i = java.io.DataInputStream(s.getInputStream().buffered()); @Suppress("DEPRECATION") val head = i.readLine() ?: return; var n = 0; while (true) { @Suppress("DEPRECATION") val l = i.readLine() ?: break; if (l.isEmpty()) break; if (l.startsWith("Content-Length:", true)) n = l.substringAfter(':').trim().toInt() }
            val o = JSONObject(ByteArray(n).also { i.readFully(it) }.toString(Charsets.UTF_8)); val parts = o.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
            fun say(code: Int, b: String) { val x = b.toByteArray(); s.getOutputStream().run { write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${x.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(x); flush() } }
            // It does not know the way of thinking asked for, once.
            if (asked.isEmpty() && o.getJSONObject("generationConfig").has("thinkingConfig")) { asked += "thinking"; say(400, "{\"error\":{\"code\":400,\"message\":\"Thinking level is not supported\"}}"); return }
            for (k in 0 until parts.length()) parts.getJSONObject(k).optJSONObject("inline_data")?.let { if (it.optString("mime_type") == "audio/mp4" && it.optString("data").length > 500) sound++ }
            asked += head + parts.getJSONObject(0).optString("text"); SystemClock.sleep(1500)
            say(200, JSONObject().put("candidates", JSONArray().put(JSONObject().put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", answer(asked.size - 1))))))).toString())
        }
    }

    /** The oral exam: asked, answered by typing and by voice, a second question for what was left out, the whole answer after it, and without a key or the internet too. */
    @Test fun oral() {
        assertEquals("each subject is asked about", OralBank.GROUPS.map { it.first }.toSet(), OralBank.ALL.map { it.group }.toSet()); assertTrue(OralBank.ALL.all { it.has.size >= 3 && PrepReady.TASKS.any { t -> t.acs == it.acs } }); assertEquals(OralBank.GROUPS.size, Oral.full(ctx).size)
        val key = prefs.getString("gemini_key", null); val lang = prefs.getString("ai_lang", null); prefs.edit().remove("gemini_key").putString("ai_lang", "ar").commit(); PrepStore.obj(ctx, "oral").let { o -> o.keys().asSequence().toList().forEach { o.remove(it) } }
        fun shown(t: String) = anywhere<View>(words(t)) != null
        fun called(t: String) = { v: View -> v.isShown && v.contentDescription == t }
        fun has(t: String) = anywhere<View> { it is android.widget.TextView && it.isShown && it.text.contains(t) } != null
        fun back() { ins.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); rest(1200) }
        fun open(acs: String?) { ctx.startActivity(Intent(ctx, OralExamActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).apply { if (acs != null) putExtra("acs", acs) }); rest(2500); anywhere<View>(words("Later"))?.let { tap(it); rest(800) } }
        val e = Examiner { n -> when (n) {
            1 -> "```json\n{\"heard\":\"I call the NTSB right away, and I write a report in 30 days.\",\"points\":[true,false,false,false],\"wrong\":[\"الـ written report خلال 10 days، مش 30.\"],\"say\":\"You know whom to call.\",\"follow\":\"What makes it an accident, and what do you do with the wreckage?\",\"note\":\"\"}\n```"
            2 -> "{\"heard\":\"Substantial damage. I leave it as it is. Ten days.\",\"points\":[false,true,true,true],\"wrong\":[],\"say\":\"Good.\",\"follow\":\"\",\"note\":\"الـ NTSB بتتبلّغ immediately، والـ written report خلال 10 days.\"}"
            else -> "{\"heard\":\"\",\"points\":[true,true,true,true],\"wrong\":[],\"say\":\"\",\"follow\":\"\",\"note\":\"\"}" } }; e.start()
        try {
            // Without a key: asked aloud, and the pilot ticks what they said.
            open(null); shot("o01_menu"); assertTrue(shown("The examiner asks, you answer aloud") && shown("Let the examiner hear you") && shown("Certificates and currency"))
            tap(await<View>("start", called("Start the oral"))); rest(2500); shot("o02_asked"); assertTrue(has("Question 1 of 14")); tap(await<View>("answer", called("Answer"))); rest(1200); shot("o03_self"); assertTrue(shown("Say your answer aloud, then tick what you said."))
            tap(await<View>("a point") { it.isShown && it.contentDescription?.endsWith(": left out") == true }); rest(600); tap(await<View>("next", words("Next question"))); rest(1500); assertTrue(has("Question 2 of 14")); assertEquals("the first is kept", 1, PrepStore.obj(ctx, "oral").length()); back(); assertTrue("back to choosing", shown("By subject"))
            // With one: typed first, something left out and something wrong.
            prefs.edit().putString("gemini_key", "test").commit(); Oral.host = "http://127.0.0.1:${e.sock.localPort}"
            open("PA.IX.C"); tap(await<View>("type", called("Type the answer"))); rest(1500); val f = await<android.widget.EditText>("the answer") { it is android.widget.EditText && it.isShown }; ui { f.setText("I call the NTSB right away, and I write a report in 30 days.") }; rest(500); shot("o04_typed"); tap(await<View>("done", words("That is my answer"))); rest(700); shot("o05_thinking"); assertTrue(has("The examiner is thinking"))
            rest(3500); shot("o06_more"); assertTrue("the second question", shown("What makes it an accident, and what do you do with the wreckage?") && has("1 of 4 points said so far")); assertTrue("asked again without the thinking", e.asked[0] == "thinking" && e.asked[1].contains("The NTSB, immediately, by the operator") && e.asked[1].contains("simple Arabic"))
            // Then by voice.
            ins.uiAutomation.grantRuntimePermission(ctx.packageName, android.Manifest.permission.RECORD_AUDIO); rest(500); tap(await<View>("answer", called("Answer"))); rest(2500); shot("o07_hearing"); val on = anywhere<View>(called("I have finished")); note("oral: the microphone ${if (on != null) "listens" else "is not there"}"); assertTrue("it listens", on != null)
            tap(on!!); rest(4500); shot("o08_result"); note("oral: recordings ${e.sound}"); assertEquals("the recording was sent", 1, e.sound); assertTrue("what was said before is known", e.asked[2].contains("by the operator  [already said earlier]")); assertTrue("all said, one thing wrong", has("4 of 4 points") && shown("Not right") && shown("Almost there") && shown("Remember"))
            assertFalse("the recording is gone", File(ctx.cacheDir, "oral.m4a").exists()); assertEquals(75, PrepStore.obj(ctx, "oral").getJSONObject("emer_ntsb").getInt("pct"))
            tap(await<View>("the end", words("How it went"))); rest(1200); shot("o09_report"); assertTrue(shown("0 of 1 answered well") && shown("Ask me these again"))
            // Nothing said; then nobody there to listen.
            tap(await<View>("again", words("Ask me these again"))); rest(1500); tap(await<View>("answer", called("Answer"))); rest(1800); tap(await<View>("finished", called("I have finished"))); rest(4500); assertTrue("not heard is not judged", anywhere<View>(called("Answer")) != null && has("Question 1 of 1")); e.sock.close(); tap(await<View>("type", called("Type the answer"))); rest(1200); val g = await<android.widget.EditText>("the answer") { it is android.widget.EditText && it.isShown }; ui { g.setText("The NTSB") }; tap(await<View>("done", words("That is my answer"))); rest(3500); shot("o10_offline"); assertTrue(has("There is no connection to Gemini."))
            open(null); shot("o11_menu_after"); assertTrue(shown("Ask me again what I missed"))
            ctx.startActivity(Intent(ctx, PrepActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); rest(3500); shot("o12_prep"); assertTrue("found from test prep", anywhere<View>(called("Oral exam")) != null)
        } finally { Oral.host = "https://generativelanguage.googleapis.com"; try { e.sock.close() } catch (x: Exception) { }; prefs.edit().apply { if (key == null) remove("gemini_key") else putString("gemini_key", key); if (lang == null) remove("ai_lang") else putString("ai_lang", lang) }.commit() }
    }

    /** A stand-in for the vault on the laptop or cloud: its list, and its files, in parts when asked in parts. */
    private class Far(val list: () -> String, val file: (String) -> ByteArray?) : Thread() {
        val sock = java.net.ServerSocket(0, 20, java.net.InetAddress.getByName("127.0.0.1")); val asked = java.util.concurrent.CopyOnWriteArrayList<String>(); @Volatile var down = false
        override fun run() { while (!sock.isClosed) try { val s = sock.accept(); Thread { try { s.use { one(it) } } catch (e: Exception) { } }.start() } catch (e: Exception) { } }
        private fun one(s: java.net.Socket) {
            val r = s.getInputStream().bufferedReader(); val path = (r.readLine() ?: return).split(' ')[1].substringBefore('?'); var from = -1L; var to = -1L
            while (true) { val l = r.readLine() ?: break; if (l.isEmpty()) break; Regex("range: bytes=(\\d+)-(\\d*)", RegexOption.IGNORE_CASE).find(l)?.let { from = it.groupValues[1].toLong(); to = it.groupValues[2].toLongOrNull() ?: -1L } }
            if (down) return
            asked += path; val o = s.getOutputStream()
            fun say(code: Int, type: String, b: ByteArray, more: String = "") { o.write("HTTP/1.1 $code X\r\nContent-Type: $type\r\nContent-Length: ${b.size}\r\nAccept-Ranges: bytes\r\n${more}Connection: close\r\n\r\n".toByteArray()); o.write(b); o.flush() }
            when { path == "/api/status" -> say(200, "application/json", "{\"name\":\"instance-1\"}".toByteArray()); path == "/api/index" -> say(200, "application/json", list().toByteArray())
                path.startsWith("/api/file/") -> { val b = file(path.substringAfterLast('/')); if (b == null) say(404, "text/plain", ByteArray(0)) else if (from < 0) say(200, "application/octet-stream", b) else { val e = if (to < 0) b.size - 1 else minOf(to.toInt(), b.size - 1); say(206, "application/octet-stream", b.copyOfRange(from.toInt(), e + 1), "Content-Range: bytes $from-$e/${b.size}\r\n") } }
                else -> say(404, "text/plain", ByteArray(0)) }
        }
    }

    /** The laptop's and cloud's files on the same screen as the tablet's own. */
    @Test fun cloud() {
        ui { VaultStore.items.toList().forEach { VaultStore.deleteItem(it) }; VaultStore.folders.toList().forEach { VaultStore.deleteFolder(it.id) } }; File(ctx.cacheDir, "far_pictures").deleteRecursively()
        val clips = (0..2).map { film("t$it.mp4", null, it * 1.4f) }.map { v -> VaultStore.fileOf(v).readBytes().also { ui { VaultStore.deleteItem(v) } } }
        val pdf = java.io.ByteArrayOutputStream().also { o -> android.graphics.pdf.PdfDocument().apply { val g = startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(612, 792, 1).create()); g.canvas.drawColor(0xFF1E6B52.toInt()); g.canvas.drawText("Study guide", 60f, 160f, Paint().apply { textSize = 70f; color = Color.WHITE }); finishPage(g); writeTo(o); close() } }.toByteArray()
        val folders = JSONArray(); val items = JSONArray(); val sizes = HashMap<String, ByteArray>()
        fun dir(id: String, name: String, up: String? = null) { folders.put(JSONObject().put("id", id).put("name", name).put("parent", up ?: JSONObject.NULL).put("created", 1)) }
        fun put(id: String, name: String, at: String?, mime: String, b: ByteArray) { items.put(JSONObject().put("id", id).put("name", name).put("mime", mime).put("size", b.size).put("added", 1000).put("folder", at ?: JSONObject.NULL)); sizes[id] = b }
        dir("aoa", "AOA COURSE"); dir("ppc", "Private Pilot Course"); dir("vpp", "Visual Pilot Prep"); dir("ph", "الهاتف"); dir("aoa1", "1 Aerodynamics", "aoa"); dir("aoa2", "2 Weather", "aoa")
        for (k in 0 until 60) put("v$k", "${k + 1}- Lesson ${k + 1}.mp4", if (k < 40) "aoa1" else "aoa2", "video/mp4", clips[k % 3]); for (k in 0 until 700) put("w$k", "Part ${k + 1}.mp4", "ppc", "video/mp4", clips[k % 3]); put("z", "Loose lesson.mp4", "aoa", "video/mp4", clips[0]); put("g", "private study guide.pdf", null, "application/pdf", pdf)
        val far = Far({ JSONObject().put("folders", folders).put("items", items).toString() }) { sizes[it] }.apply { start() }
        prefs.edit().putString("laptop_url", "http://127.0.0.1:${far.sock.localPort}").putString("laptop_token", "t").putLong("pos_laptop:v2", 90_000).putLong("dur_laptop:v2", 600_000).putLong("at_laptop:v2", 5).putBoolean("done_laptop:v0", true).putBoolean("done_laptop:v1", true).commit()
        fun shown(t: String) = anywhere<View>(words(t)) != null
        fun called(t: String) = { v: View -> v.isShown && v.contentDescription == t }
        fun back() { ins.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); rest(1200) }
        try {
            ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); rest(4500); anywhere<View>(words("Later"))?.let { tap(it); rest(800) }
            tap(await<View>("the laptop", called("Laptop and cloud"))); rest(4000); assertTrue(now() is LaptopActivity); shot("c01_cloud")
            assertTrue("its folders", shown("AOA COURSE") && shown("Visual Pilot Prep")); assertTrue("watched", shown("2 of 61 watched")); assertTrue("the guide", shown("private study guide")); assertTrue("how it is linked", shown("💻 Laptop")); assertTrue("to go on with", anywhere<View> { it.tag == "home_film" && it.isShown } != null)
            tap(await<View>("the course", words("AOA COURSE"))); rest(1500); shot("c02_course"); assertTrue(shown("1 Aerodynamics") && shown("Loose lesson")); tap(await<View>("the part", words("1 Aerodynamics"))); rest(7000); shot("c03_part"); assertTrue("one after another", shown("1- Lesson 1") && shown("3- Lesson 3")); assertTrue("left", shown("9 min left"))
            val got = File(ctx.cacheDir, "far_pictures").listFiles()!!.count { it.name.endsWith(".jpg") }; note("cloud: $got pictures, asked ${far.asked.count { it.startsWith("/api/file/") }} times for parts"); assertTrue("frames of the videos on the screen", got in 4..30)
            back(); assertTrue(shown("Loose lesson")); back(); assertTrue(shown("Visual Pilot Prep"))
            val t = SystemClock.uptimeMillis(); tap(await<View>("videos", called("Videos"))); rest(400); note("cloud: 761 videos listed, ${SystemClock.uptimeMillis() - t} ms with the pause"); rest(2500); shot("c04_videos"); assertTrue("each course a shelf", anywhere<View> { it.isShown && it.tag == "source_ppc" } != null); back(); assertTrue(shown("AOA COURSE"))
            val f = await<android.widget.EditText>("the search", { it is android.widget.EditText && it.isShown }); ui { f.setText("lesson 42") }; rest(1500); shot("c05_search"); assertTrue(shown("42- Lesson 42")); back(); if (!shown("AOA COURSE")) back()
            tap(await<View>("settings", called("Settings"))); rest(900); shot("c06_settings"); assertTrue(shown("Refresh")); back(); box(await<View>("a folder", words("AOA COURSE"))).let { r -> val q = p(r.exactCenterX(), r.exactCenterY()); fingers(q to q, steps = 1, hold = 900) }; rest(900); shot("c07_menu"); back()
            tap(await<View>("the guide", words("private study guide"))); rest(4000); assertTrue("read", now() is PdfViewerActivity); back(); if (now() !is LaptopActivity) back()
            // Not answering: said so, on the screen.
            far.down = true; ui { now0().finish() }; rest(1500); tap(await<View>("the laptop", called("Laptop and cloud"))); rest(9000); shot("c08_down"); far.down = false; anywhere<View>(words("Cancel"))?.let { tap(it); rest(800) }
            tap(await<View>("home", called("Home"))); rest(1800); assertTrue("the tablet's own again", now() is MainActivity)
        } finally { far.sock.close(); prefs.edit().remove("laptop_url").remove("laptop_token").commit() }
    }
    private fun now0(): android.app.Activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).first()
    private fun act0() = now0()
}
