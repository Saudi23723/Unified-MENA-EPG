package com.saudi1.tv

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** A list the remote walks through: channels, groups, the TV guide, Arrange, Search (owner, 25 Dec 2026: "they complained: in
 *  the channels list, when you keep moving down ... I do not want such faults again").
 *
 *  Left to itself, Android looks for "the nearest thing below" at every press. With ▼ kept pressed the next row is
 *  often not there yet, so it took another one: the TV guide ran back up to its title, a list that was filled again
 *  lost its light. Here ▲▼ mean one thing: the next row, whether it is on the screen yet or not. The lit row stays in
 *  the middle and the list glides under it, so what comes is seen before it is reached; nothing around the list is laid
 *  out again for a step (that was the lag); a held key stops at the end; the light never leaves the list by itself.
 *
 *  tools/list_test.py keeps ▼ pressed in every one of these lists on an Android TV before a version goes to anyone. */
class RemoteList @JvmOverloads constructor(c: Context, a: AttributeSet? = null, s: Int = androidx.recyclerview.R.attr.recyclerViewStyle) : RecyclerView(c, a, s) {
    /** a list that goes to the right (Search's results, episodes): ◀▶ walk through it instead of ▲▼ */
    var across = false
        set(v) { field = v; (layoutManager as LinearLayoutManager).orientation = if (v) HORIZONTAL else VERTICAL; setHasFixedSize(!v) }
    /** a new press of ▼ on the last row goes round to the first, ▲ on the first to the last */
    var round = false
    /** lights a row: the row itself, or the part of it that takes the light (a program in the TV guide) */
    var light: (RecyclerView.ViewHolder) -> Boolean = { it.itemView.requestFocus() }
    /** told each time another row is lit */
    var onLit: ((Int) -> Unit)? = null
    /** the lit row's place (or the last one that was lit) */
    var lit = NO_POSITION
        private set

    private val curve = DecelerateInterpolator(1.4f)
    private var aim = NO_POSITION       // the row that is lit as soon as it is there
    private var tries = 0
    private var walking = false         // the light moves by a step of the remote inside the list

    init {
        layoutManager = object : LinearLayoutManager(c) {
            // the list is moved from here only (centre()); Android's own "bring it on the screen" pulled against it
            override fun onRequestChildFocus(parent: RecyclerView, state: RecyclerView.State, child: View, focused: View?) = true
            override fun requestChildRectangleOnScreen(parent: RecyclerView, child: View, rect: Rect, immediate: Boolean, focusedChildVisible: Boolean) = false
        }
        itemAnimator = null
        // its own size never follows its rows: a row that changes (★, ▶ Playing) is laid out alone, not the whole screen
        setHasFixedSize(true)
        setItemViewCacheSize(8); recycledViewPool.setMaxRecycledViews(0, 24)
        // while the rows are being made the list itself holds the light: nothing of that shows
        if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
    }

    private val rows get() = adapter?.itemCount ?: 0
    private fun at(): Int = focusedChild?.let { getChildAdapterPosition(it) } ?: NO_POSITION

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val on = if (across) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_DOWN
        val back = if (across) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_UP
        val d = when (e.keyCode) { on -> 1; back -> -1; else -> 0 }
        val n = rows
        if (d == 0 || e.action != KeyEvent.ACTION_DOWN || n == 0 || !hasFocus()) return super.dispatchKeyEvent(e)
        if (aim != NO_POSITION) { jump((aim + d).coerceIn(0, n - 1)); return true }         // on its way already: one further
        val now = at()
        if (now == NO_POSITION) { jump(lit); return true }                                  // the rows were just made again
        val to = now + d
        if (to in 0 until n) { step(now, to); return true }
        if (e.repeatCount > 0) return true                                                  // held: it stops at the end
        if (round && n > 1) { jump(if (d > 0) 0 else n - 1); return true }
        return super.dispatchKeyEvent(e)                                                    // a new press there: the screen's own way out
    }

    /** the row beside the lit one; when it is not on the screen yet it is brought in here and now, by itself */
    private fun step(now: Int, to: Int) {
        var h = findViewHolderForAdapterPosition(to)
        if (h == null) {
            val f = focusedChild ?: return jump(to); val lm = layoutManager ?: return
            val m = f.layoutParams as MarginLayoutParams
            val row = if (across) lm.getDecoratedMeasuredWidth(f) + m.leftMargin + m.rightMargin else lm.getDecoratedMeasuredHeight(f) + m.topMargin + m.bottomMargin
            stopScroll()
            move(if (to > now) row else -row)
            h = findViewHolderForAdapterPosition(to)
        }
        walking = true
        val done = try { h != null && light(h) } finally { walking = false }
        if (!done) jump(to)
    }
    private fun move(d: Int) { if (across) scrollBy(d, 0) else scrollBy(0, d) }

    /** straight to a row, wherever it is; the list keeps the light until the row is there */
    fun jump(to0: Int) {
        val n = rows
        stopScroll(); removeCallbacks(reach)
        hold()
        if (n == 0) { aim = NO_POSITION; return }
        val to = to0.coerceIn(0, n - 1)
        aim = to; tries = 0
        (layoutManager as LinearLayoutManager).scrollToPositionWithOffset(to, middle())
        post(reach)
    }
    private val reach = object : Runnable {
        override fun run() {
            val to = aim; if (to == NO_POSITION) return
            val h = findViewHolderForAdapterPosition(to)
            if (h == null && tries++ < 60) { postDelayed(this, 16); return }
            aim = NO_POSITION; descendantFocusability = FOCUS_AFTER_DESCENDANTS
            // exactly in the middle, at once: the size of a row is only known now
            if (h != null) offset(h.itemView).let { if (it != 0) move(it) }
            // another list (a menu, the groups) took the light meanwhile: it keeps it, this one only knows its place;
            // the same on a finger's screen, where nothing is lit
            if (h == null || !hasFocus() || !light(h)) lit = to
        }
    }

    /** [fill] gives the list its rows again; the light stays in the list and goes to the row at [place] of the new
     *  ones (asked after [fill]; below 0 = the place it had). Moved with a finger, nothing is lit and the list stays
     *  where the finger left it. */
    fun keep(place: () -> Int = { NO_POSITION }, fill: () -> Unit) {
        val had = hasFocus() && !isInTouchMode; val was = if (aim != NO_POSITION) aim else at().takeIf { it != NO_POSITION } ?: lit
        if (had) hold()
        fill()
        val to = place().let { if (it < 0) was else it }
        if (had) jump(to) else if (to >= 0) lit = to.coerceAtMost((rows - 1).coerceAtLeast(0))
    }

    /** the light on the list itself, not on a row: rows that go take nothing with them */
    private fun hold() {
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        if (!isFocused) requestFocus()
    }

    private fun middle(): Int {
        val first = getChildAt(0)
        if (across) return ((width - paddingLeft - paddingRight - (first?.width ?: 0)) / 2).coerceAtLeast(0)
        val h = if (height > 0) height else (parent as? View)?.height ?: 0
        val row = first?.height?.takeIf { it > 0 } ?: (52 * resources.displayMetrics.density).toInt()
        return ((h - paddingTop - paddingBottom - row) / 2).coerceAtLeast(0)
    }

    private fun offset(v: View) = if (across) (v.left + v.right) / 2 - (paddingLeft + width - paddingRight) / 2
        else (v.top + v.bottom) / 2 - (paddingTop + height - paddingBottom) / 2

    /** the lit row glides to the middle of the list (at the two ends it goes on alone) */
    private fun centre(v: View) {
        val d = offset(v); if (d == 0) return
        val way = if (d > 0) 1 else -1
        if (across) { if (canScrollHorizontally(way)) smoothScrollBy(d, 0, curve, GLIDE) }
        else if (canScrollVertically(way)) smoothScrollBy(0, d, curve, GLIDE)
    }

    override fun requestChildFocus(child: View, focused: View?) {
        super.requestChildFocus(child, focused)
        val p = getChildAdapterPosition(child)
        if (p != NO_POSITION && p != lit) { lit = p; onLit?.invoke(p) }
        if (isInTouchMode) return
        // coming in from another row (Search): what is lit is on the screen already, the row stays where it is
        if (across && !walking && child.left >= 0 && child.right <= width) return
        if (isComputingLayout || isLayoutRequested) post { focusedChild?.let { centre(it) } } else centre(child)
    }

    /** the light comes in from outside: back on the row it left, when that one is on the screen */
    override fun onRequestFocusInDescendants(direction: Int, r: Rect?): Boolean {
        val h = if (lit == NO_POSITION || isComputingLayout) null else findViewHolderForAdapterPosition(lit)
        return (h != null && light(h)) || super.onRequestFocusInDescendants(direction, r)
    }

    private companion object { const val GLIDE = 130 }
}
