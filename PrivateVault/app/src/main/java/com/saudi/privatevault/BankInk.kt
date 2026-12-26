package com.saudi.privatevault

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import java.io.File

/**
 * What is written over the question bank's page. The sheet lies on the page itself: it goes along when the page is
 * scrolled or zoomed, and each question has its own, kept until the question is put in the book, where a picture of
 * the page with the writing on it goes with it.
 */
@Suppress("DEPRECATION")
@SuppressLint("ClickableViewAccessibility", "ViewConstructor")
class BankInk(private val act: Activity, private val frame: FrameLayout, private val web: WebView) {
    val sheet = AnnotatedPageView(act).apply { flat = true; pivotX = 0f; pivotY = 0f }
    private val dir = File(act.filesDir, "bankink")
    private val density = act.resources.displayMetrics.density
    /** Which question the sheet belongs to; empty while that is not known. */
    var key = ""; private set
    /** The page's scale when it is not zoomed: what is written is kept by the page's own width. */
    private var base = 0f
    /** How far a box inside the page was scrolled, in widths of the page. */
    private var inner = 0f
    /** Changed with every stroke, so it is known whether a picture taken is still of what is there. */
    var stamp = 0; private set

    init {
        frame.addView(sheet, FrameLayout.LayoutParams(-1, -1))
        web.setOnScrollChangeListener { _, _, _, _, _ -> follow() }
        web.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) base = 0f; frame.post { fit() } }
        web.addJavascriptInterface(object {
            @JavascriptInterface fun inner(y: Float) { act.runOnUiThread { if (!y.isNaN() && y >= 0 && y < 1000) { inner = y; follow() } } }
        }, "SbInk")
        sheet.passFinger = { pass(it) }
    }

    /** The sheet as wide as the page and as long, laid where the page is now. */
    fun fit() {
        if (web.width == 0) return
        val s = web.scale
        if (base <= 0f || s < base) base = s
        val long = maxOf(web.height, (web.contentHeight * base).toInt()).coerceAtMost(200_000)
        val lp = sheet.layoutParams as FrameLayout.LayoutParams
        if (lp.width != web.width || lp.height != long) { lp.width = web.width; lp.height = long; sheet.layoutParams = lp }
        follow()
    }
    private fun zoom() = if (base > 0f) web.scale / base else 1f
    fun follow() {
        val k = zoom(); sheet.scaleX = k; sheet.scaleY = k
        sheet.translationX = -web.scrollX.toFloat(); sheet.translationY = -web.scrollY - inner * k * web.width
    }

    fun changed() { stamp++; if (key.isEmpty()) return
        val f = File(dir, key); if (sheet.marks.isEmpty()) f.delete() else RegsInk.save(f, sheet.marks) }

    /** Another question is on the page: its own writing is laid over it. True when the sheet was changed. */
    fun turn(to: String): Boolean {
        val name = to.hashCode().toUInt().toString(16) + ".json"
        if (name == key) return false
        // Written before it was known which question this is: it is of this one.
        val early = key.isEmpty() && sheet.marks.isNotEmpty()
        key = name; inner = 0f
        if (early) { changed(); return false }
        sheet.selected = null; sheet.clearGroup()
        sheet.marks = File(dir, name).let { if (it.exists()) RegsInk.load(it, web.width.toFloat().coerceAtLeast(1f), density) else mutableListOf() }
        stamp++; sheet.invalidate(); return true
    }
    /** It went into the book. */
    fun clear() { sheet.selected = null; sheet.clearGroup(); sheet.marks.clear(); changed(); sheet.invalidate() }

    /** A picture of the page round what is written, and the writing on it; null where nothing is written. */
    fun picture(done: (Bitmap?) -> Unit) {
        val marks = sheet.marks
        if (marks.isEmpty() || web.width == 0) { done(null); return }
        sheet.selected = null; sheet.clearGroup()
        fun shoot() {
            fit()
            val w = web.width; val d = density; val box = RectF(MarkPainter.bounds(marks[0], w.toFloat(), w.toFloat()))
            for (m in marks) box.union(MarkPainter.bounds(m, w.toFloat(), w.toFloat()))
            // Enough of the page round it to tell what it was written about.
            val l = minOf(box.left - 24 * d, w * 0.02f).coerceAtLeast(0f); val r = maxOf(box.right + 24 * d, w * 0.78f).coerceAtMost(w.toFloat())
            var t = (box.top - 44 * d).coerceAtLeast(0f); var b = minOf(box.bottom + 32 * d, sheet.height.toFloat())
            if (b - t < 170 * d) { val more = (170 * d - (b - t)) / 2; t = (t - more).coerceAtLeast(0f); b += more }
            val off = inner * w; val high = web.height; val tall = (b - t).toInt().coerceIn(1, high * 4)
            val out = try { Bitmap.createBitmap((r - l).toInt().coerceAtLeast(1), tall, Bitmap.Config.ARGB_8888) } catch (e: Throwable) { done(null); return }
            val c = Canvas(out); c.drawColor(-1); val was = web.scrollY; val wasX = web.scrollX
            fun piece(at: Int) {
                if (at >= tall) { web.scrollTo(wasX, was); follow(); done(out); return }
                val y = (t + at - off).toInt()
                // On the screen already: taken as it stands. Otherwise the page is brought there first.
                val here = web.scrollY <= y && y + minOf(high, tall - at) <= web.scrollY + high
                if (!here) web.scrollTo(0, y.coerceAtLeast(0))
                frame.postDelayed({
                    follow(); val top = y - web.scrollY
                    if (top >= high - 2) { web.scrollTo(wasX, was); follow(); done(out); return@postDelayed }
                    c.save(); c.clipRect(0, at, out.width, minOf(tall, at + high - top.coerceAtLeast(0))); c.translate(-l, (at - top).toFloat()); draw(c); c.restore()
                    piece(at + (high - top).coerceAtLeast(1))
                }, if (here) 0L else 350L)
            }
            piece(0)
        }
        if (zoom() > 1.02f) { web.zoomBy((1f / zoom()).coerceIn(0.02f, 100f)); frame.postDelayed({ shoot() }, 500) } else shoot()
    }

    /** The page and what lies on it, as they are on the screen. */
    private fun draw(c: Canvas) {
        val was = web.layerType
        try { web.setLayerType(View.LAYER_TYPE_SOFTWARE, null); frame.draw(c) } catch (e: Throwable) { }
        finally { web.setLayerType(was, null) }
    }

    // ---- the finger that does not write moves the page ----

    private var sent = false
    private fun pass(e: MotionEvent) {
        val c = MotionEvent.obtain(e); c.transform(sheet.matrix)
        val a = e.actionMasked
        if (a == MotionEvent.ACTION_DOWN) sent = true
        else if (!sent && a != MotionEvent.ACTION_UP && a != MotionEvent.ACTION_CANCEL) {
            // It began as writing, and a second finger made it a scroll: the page is told of the first one now.
            val d = MotionEvent.obtain(e.eventTime, e.eventTime, MotionEvent.ACTION_DOWN, c.getX(0), c.getY(0), 0); web.dispatchTouchEvent(d); d.recycle(); sent = true
        }
        if (sent) web.dispatchTouchEvent(c)
        c.recycle()
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) sent = false
    }

    companion object {
        /** The word under a place on the page, its sentence and the whole of the box it stands in; {} where there is no word right there. */
        fun wordAt(x: Float, y: Float) = """(function(x, y){
            var v = window.visualViewport; if (v) { x += v.offsetLeft; y += v.offsetTop; }
            var r = document.caretRangeFromPoint ? document.caretRangeFromPoint(x, y) : null;
            if (!r || r.startContainer.nodeType !== 3) return '{}';
            var n = r.startContainer, t = n.data, a = Math.min(r.startOffset, t.length), b = a, L = /[A-Za-z'\u2019\-]/;
            while (a > 0 && L.test(t[a - 1])) a--;
            while (b < t.length && L.test(t[b])) b++;
            var w = t.slice(a, b); if (w.replace(/[^A-Za-z]/g, '').length < 2) return '{}';
            r.setStart(n, a); r.setEnd(n, b); var c = r.getClientRects(), over = false;
            for (var i = 0; i < c.length; i++) if (x >= c[i].left - 3 && x <= c[i].right + 3 && y >= c[i].top - 3 && y <= c[i].bottom + 3) over = true;
            if (!over) return '{}';
            // The box of words it stands in: up through bold, links and the like.
            var e = n.parentNode; while (e.parentNode && window.getComputedStyle(e).display.indexOf('inline') === 0) e = e.parentNode;
            var p = document.createRange(); p.selectNodeContents(e); p.setEnd(n, a);
            var all = e.textContent || '', at = p.toString().length, f = at, g = at + w.length, S = /[.!?\n]/;
            function stop(k){ return S.test(all[k]) && !(all[k] === '.' && /\d/.test(all[k + 1] || '') && /\d/.test(all[k - 1] || '')); }
            while (f > 0 && !stop(f - 1)) f--;
            while (g < all.length && !stop(g)) g++;
            function flat(s){ return s.replace(/\s+/g, ' ').trim(); }
            return JSON.stringify({ w: w.replace(/^['\u2019\-]+|['\u2019\-]+$/g, ''), s: flat(all.slice(f, g + 1)).slice(0, 700), b: flat(all).slice(0, 2500) });
        })($x, $y)"""

        /** Which question is on the page, its unit, and the page's heading; and the page told to say when a box in it is scrolled. */
        val WHERE = """(function(){
            if (!window.__sbInk){ window.__sbInk = 1; document.addEventListener('scroll', function(e){
                var t = e.target; if (!t || t === document || !t.getBoundingClientRect || !window.SbInk) return;
                if (t.getBoundingClientRect().width < window.innerWidth * 0.5) return;
                SbInk.inner(t.scrollTop / window.innerWidth); }, true); }
            function find(words, re, after){
                var r = document.evaluate("//text()[contains(.,'" + words + "')]", document, null, XPathResult.ORDERED_NODE_SNAPSHOT_TYPE, null);
                for (var i = 0; i < r.snapshotLength && i < 12; i++){
                    var e = r.snapshotItem(i).parentNode; if (/^(script|style)$/i.test(e.nodeName)) continue;
                    for (var k = 0; k < 4 && e; k++, e = e.parentNode){ var t = e.textContent || ''; if (t.length > 1500) break; var m = re.exec(t); if (m) return after ? tail(e) : m[1]; }
                }
                return '';
            }
            // The question's first words, from the box round its number that has them: they tell one question from another.
            function tail(e){ for (var k = 0; k < 6 && e; k++, e = e.parentNode){ var t = (e.textContent || '').replace(/\s+/g, ' '), i = t.indexOf('Question:'); if (t.length - i > 60) return t.slice(i, i + 110); } return ''; }
            var h = document.querySelector('h1,h2');
            return JSON.stringify({ n: find('Question:', /Question:\s*(\d+)/), u: find('Study Unit', /Study Unit\s+\d+:\s*([^|\n]{3,60}?)\s*(\||\n|$)/),
                t: find('Question:', /Question:\s*(\d+)/, true),
                h: h ? (h.textContent || '').trim().slice(0, 80) : '', l: location.href });
        })()"""
    }
}
