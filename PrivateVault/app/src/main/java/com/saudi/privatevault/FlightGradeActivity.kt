package com.saudi.privatevault

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.slider.RangeSlider
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A recorded flight gone through for its maneuvers, each held against the limits of the ACS that GPS can see. */
class FlightGradeActivity : BaseActivity() {
    override val quickTools = false
    private lateinit var col: LinearLayout
    private fun dp(v: Int) = EfbUi.dp(this, v)
    private val day = SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.US)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val name = intent.getStringExtra(EXTRA_TRACK)
        col = EfbUi.screen(this, if (name == null) "Grade a flight" else "Flight check"); col.layoutDirection = View.LAYOUT_DIRECTION_LTR
        val side = if (resources.configuration.screenWidthDp >= 840) dp(32) else dp(14); col.setPadding(side, dp(8), side, dp(40))
        if (name == null) list() else flight(name)
    }

    private fun say(t: String, size: Float = 14f, c: Int = EfbUi.DIM) = col.addView(EfbUi.text(this, t, size, c).apply { setPadding(dp(4), dp(10), dp(4), dp(4)) })
    private fun head(t: String) = col.addView(EfbUi.text(this, t, 20f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; setPadding(dp(4), dp(26), dp(4), dp(8)) })

    private fun list() {
        say("The app finds steep turns, turns around a point, S-turns, rectangular courses and straight cruise in your GPS track, and holds them against the Private Pilot ACS. GPS sees altitude, track and groundspeed; it cannot see airspeed, bank or coordination, so this is a check of what it can see and not a grade from an examiner.")
        val wait = EfbUi.text(this, "Reading your flights…", 14f, EfbUi.DIM).apply { setPadding(dp(4), dp(20), 0, 0) }; col.addView(wait)
        Thread {
            val files = File(filesDir, "tracks").listFiles()?.filter { it.name.endsWith(".csv") }?.sortedByDescending { it.name }?.take(40).orEmpty()
            val l = files.map { it.name to Tracks.read(this, "tracks/${it.name}") }.filter { it.second.size >= 20 }
            runOnUiThread { if (isDestroyed) return@runOnUiThread; col.removeView(wait)
                if (l.isEmpty()) { say("No flights recorded yet. The app records a track by itself when it flies with the GPS on.", 15.5f, EfbUi.TEXT); return@runOnUiThread }
                head("Your flights"); val g = PrepUi.group(this)
                for ((i, x) in l.withIndex()) { if (i > 0) PrepUi.rule(this, g, 70); val p = x.second
                    g.addView(PrepUi.row(this, "🛩", 0xFF00A6A6.toInt(), day.format(Date(p.first().time)), "${(p.last().time - p.first().time) / 60000} min · up to ${"%,d".format(Locale.US, p.maxOf { it.altFt }.toInt())} ft") { open(this, x.first) }) }
                col.addView(g) }
        }.start()
        val kept = PrepStore.grades(this)
        if (kept.isNotEmpty()) { head("Kept checks"); val g = PrepUi.group(this)
            for ((i, k) in kept.take(20).withIndex()) { if (i > 0) PrepUi.rule(this, g, 70); val ok = k.optBoolean("pass")
                g.addView(PrepUi.row(this, if (ok) "✓" else "!", if (ok) EfbUi.GOOD else EfbUi.WARN, k.optString("title"), PrepUi.date(k.optLong("t")) + " · " + k.optString("sum"), if (ok) "In limits" else "Out", if (ok) EfbUi.GOOD else EfbUi.WARN) { open(this, k.optString("track")) }) }
            col.addView(g) }
    }

    private fun flight(name: String) {
        val wait = EfbUi.text(this, "Going through the flight…", 14f, EfbUi.DIM).apply { setPadding(dp(4), dp(20), 0, 0) }; col.addView(wait)
        Thread {
            val pts = Tracks.read(this, "tracks/$name"); val found = FlightGrade.find(pts)
            runOnUiThread { if (isDestroyed) return@runOnUiThread; col.removeView(wait)
                if (pts.size < 20) { say("This track is too short to go through."); return@runOnUiThread }
                col.addView(EfbUi.text(this, day.format(Date(pts.first().time)), 22f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM; setPadding(dp(4), dp(10), 0, 0) })
                val bad = found.count { !it.pass }
                say(if (found.isEmpty()) "No maneuver the app recognises in this flight. Pick a part of it yourself below." else "${PrepUi.s(found.size, "maneuver")} found, " + (if (bad == 0) "all inside the limits GPS can see." else "$bad outside a limit."), 15f)
                val here = found.toMutableList(); for (it in here) card(name, pts, it)
                mine(name, pts)
                say("Altitude is judged as change from where the maneuver began, so the GPS height itself need not be exact. The bank is worked out from groundspeed and rate of turn, and wind shifts it.") }
        }.start()
    }

    private fun card(name: String, pts: List<Tracks.Point>, it: FlightGrade.Item, at: Int = -1) {
        val c = PrepUi.rows(this).apply { background = EfbUi.cardBg(this@FlightGradeActivity, EfbUi.CARD, 18).apply { setStroke(0, 0) }; setPadding(dp(18), dp(16), dp(18), dp(16)); contentDescription = "check ${it.kind.name}" }
        val ok = it.pass; val tone = if (ok) EfbUi.GOOD else EfbUi.BAD
        c.addView(PrepUi.line(this).apply {
            addView(PrepUi.rows(this@FlightGradeActivity).apply {
                addView(EfbUi.text(this@FlightGradeActivity, it.kind.title, 19f, EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM })
                addView(EfbUi.text(this@FlightGradeActivity, "${PrepUi.clock(((pts[it.from].time - pts[0].time) / 1000).toInt())} into the flight, for ${PrepUi.clock(((pts[it.to].time - pts[it.from].time) / 1000).toInt())}  ·  ACS ${it.kind.acs}", 13f, EfbUi.DIM))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(EfbUi.text(this@FlightGradeActivity, if (ok) "In limits" else "Out of limits", 14f, 0xFFFFFFFF.toInt(), bold = true).apply { setPadding(dp(12), dp(6), dp(12), dp(6)); background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(tone) } })
        })
        c.addView(Chart(this, pts, it), LinearLayout.LayoutParams(-1, dp(190)).apply { topMargin = dp(14); bottomMargin = dp(6) })
        for (l in it.lines) c.addView(PrepUi.line(this).apply { setPadding(0, dp(7), 0, dp(7))
            addView(EfbUi.text(this@FlightGradeActivity, if (l.ok == true) "✓" else if (l.ok == false) "✕" else "·", 16f, if (l.ok == true) EfbUi.GOOD else if (l.ok == false) EfbUi.BAD else EfbUi.DIM, bold = true), LinearLayout.LayoutParams(dp(24), -2))
            addView(PrepUi.rows(this@FlightGradeActivity).apply { addView(EfbUi.text(this@FlightGradeActivity, l.what, 13f, EfbUi.DIM)); addView(EfbUi.text(this@FlightGradeActivity, l.got, 15.5f, if (l.ok == false) EfbUi.BAD else EfbUi.TEXT).apply { typeface = EfbUi.MEDIUM }) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(EfbUi.text(this@FlightGradeActivity, l.limit, 13f, EfbUi.DIM).apply { gravity = Gravity.END; maxWidth = dp(150) }) })
        c.addView(EfbUi.text(this, FlightGrade.advice(it), 14.5f, EfbUi.TEXT).apply { setPadding(0, dp(8), 0, dp(12)) })
        c.addView(PrepUi.Flow(this).apply {
            fun kept() = PrepStore.grades(this@FlightGradeActivity).any { g -> g.optString("track") == name && g.optString("kind") == it.kind.name && g.optInt("from") == it.from }
            val keep = PrepUi.chip(this@FlightGradeActivity, if (kept()) "✓  Kept" else "Keep this check", kept()) {}
            keep.setOnClickListener { _ -> if (!kept()) { PrepStore.arr(this@FlightGradeActivity, "grades").put(JSONObject().put("track", name).put("kind", it.kind.name).put("title", it.kind.title).put("acs", it.kind.acs).put("from", it.from).put("to", it.to)
                .put("pass", it.pass).put("t", pts[it.from].time).put("sum", it.lines.filter { l -> l.ok != null }.joinToString(", ") { l -> "${l.what.lowercase()} ${l.got}" })); PrepStore.save(this@FlightGradeActivity); keep.text = "✓  Kept"; PrepUi.lit(keep, true) } }
            addView(keep)
            addView(PrepUi.chip(this@FlightGradeActivity, "✍  Note", false) { PrepActivity.writeNote(this@FlightGradeActivity, it.kind.book) })
            it.kind.man?.let { m -> addView(PrepUi.chip(this@FlightGradeActivity, "🎧  Chair fly it", false) { ChairFlyActivity.open(this@FlightGradeActivity, m) }) }
        })
        val lp = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        if (at >= 0) col.addView(c, at, lp) else col.addView(c, lp)
    }

    /** Any part of the flight, picked by hand and held to the limits of the maneuver it was. */
    private fun mine(name: String, pts: List<Tracks.Point>) {
        head("Pick a part yourself")
        val c = PrepUi.rows(this).apply { background = EfbUi.cardBg(this@FlightGradeActivity, EfbUi.CARD, 18).apply { setStroke(0, 0) }; setPadding(dp(18), dp(16), dp(18), dp(16)) }
        val n = pts.size - 1f; var a = (n * 0.4f).toInt(); var b = (n * 0.6f).toInt(); var kind = FlightGrade.Kind.STEEP
        val whole = Chart(this, pts, null).apply { pick(a, b) }; val label = EfbUi.text(this, "", 14f, EfbUi.DIM)
        fun tell() { label.text = "${PrepUi.clock(((pts[a].time - pts[0].time) / 1000).toInt())} to ${PrepUi.clock(((pts[b].time - pts[0].time) / 1000).toInt())}"; whole.pick(a, b) }
        c.addView(whole, LinearLayout.LayoutParams(-1, dp(170)))
        c.addView(RangeSlider(this).apply { valueFrom = 0f; valueTo = n; values = listOf(a.toFloat(), b.toFloat()); setLabelFormatter { v -> PrepUi.clock(((pts[v.toInt().coerceIn(0, pts.size - 1)].time - pts[0].time) / 1000).toInt()) }
            addOnChangeListener { s, _, _ -> a = s.values[0].toInt(); b = s.values[1].toInt(); tell() } })
        c.addView(label); tell()
        val chips = ArrayList<TextView>(); val all = FlightGrade.Kind.values()
        c.addView(PrepUi.Flow(this).apply { for (k in all) addView(PrepUi.chip(this@FlightGradeActivity, k.title, k == kind) { kind = k; chips.forEachIndexed { i, v -> PrepUi.lit(v, all[i] == k) } }.also { chips.add(it) }) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        c.addView(PrepUi.button(this, "Check this part") { if (b - a < 5) android.widget.Toast.makeText(this, "Take a longer part", android.widget.Toast.LENGTH_SHORT).show()
            else card(name, pts, FlightGrade.judge(pts, a, b, kind), col.indexOfChild(c) + 1) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        col.addView(c)
    }

    /** The path from above, and the altitude against its band; without an item, the whole flight's altitude with the part picked. */
    private class Chart(ctx: Context, private val pts: List<Tracks.Point>, private val it: FlightGrade.Item?) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private var a = 0; private var b = 0
        fun pick(x: Int, y: Int) { a = x; b = y; invalidate() }
        override fun onDraw(c: Canvas) {
            val from = it?.from ?: 0; val to = it?.to ?: pts.size - 1
            var left = 0f
            if (it != null && it.kind != FlightGrade.Kind.LEVEL) { val s = minOf(height.toFloat(), width * 0.36f); plan(c, from, to, s); left = s + 18 * d }
            val l = left + 44 * d; val r = width - 8 * d; val t = 12 * d; val bt = height - 14 * d
            val lo0 = (from..to).minOf { pts[it].altFt }; val hi0 = (from..to).maxOf { pts[it].altFt }
            val lo = it?.let { minOf(lo0, it.entryAlt - it.band * 1.4) } ?: lo0; val hi = it?.let { maxOf(hi0, it.entryAlt + it.band * 1.4) } ?: maxOf(hi0, lo0 + 100)
            fun y(v: Double) = (bt - (v - lo) / (hi - lo) * (bt - t)).toFloat()
            val t0 = pts[from].time; val span = (pts[to].time - t0).coerceAtLeast(1)
            fun x(i: Int) = l + (r - l) * (pts[i].time - t0) / span
            p.textSize = 11.5f * d
            if (it != null) {
                p.style = Paint.Style.FILL; p.color = (EfbUi.GOOD and 0xFFFFFF) or 0x26000000; c.drawRect(l, y(it.entryAlt + it.band), r, y(it.entryAlt - it.band), p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * d; p.color = (EfbUi.GOOD and 0xFFFFFF) or 0x99000000.toInt(); p.pathEffect = DashPathEffect(floatArrayOf(5 * d, 5 * d), 0f)
                for (v in listOf(it.entryAlt + it.band, it.entryAlt - it.band)) c.drawLine(l, y(v), r, y(v), p)
                p.pathEffect = null; p.style = Paint.Style.FILL; p.color = EfbUi.DIM; p.textAlign = Paint.Align.RIGHT
                for ((v, s) in listOf(it.entryAlt + it.band to "+${it.band.toInt()}", it.entryAlt to "0", it.entryAlt - it.band to "−${it.band.toInt()}")) c.drawText(s, l - 7 * d, y(v) + 4 * d, p)
            } else {
                p.style = Paint.Style.FILL; p.color = (EfbUi.ACCENT and 0xFFFFFF) or 0x30000000; c.drawRect(x(a), t, x(b), bt, p)
                p.color = EfbUi.DIM; p.textAlign = Paint.Align.RIGHT; for (v in listOf(lo, hi)) c.drawText("%,d".format(Locale.US, Math.round(v)), l - 7 * d, y(v) + 4 * d, p)
            }
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.6f * d
            val step = maxOf(1, (to - from) / 1500)
            for (i in from + step..to step step) { val out = it != null && Math.abs(pts[i].altFt - it.entryAlt) > it.band; p.color = if (out) EfbUi.BAD else EfbUi.ACCENT; c.drawLine(x(i - step), y(pts[i - step].altFt), x(i), y(pts[i].altFt), p) }
        }
        private fun plan(c: Canvas, from: Int, to: Int, s: Float) {
            val k = Math.cos(Math.toRadians(pts[from].lat)); val xs = (from..to).map { pts[it].lon * k }; val ys = (from..to).map { pts[it].lat }
            val w = maxOf(xs.max() - xs.min(), ys.max() - ys.min(), 1e-6); val m = 14 * d; val g = (s - 2 * m) / w
            val ox = (s - (xs.max() - xs.min()) * g) / 2; val oy = (height - (ys.max() - ys.min()) * g) / 2
            p.style = Paint.Style.FILL; p.color = EfbUi.BAND; c.drawRoundRect(0f, 0f, s, height.toFloat(), 12 * d, 12 * d, p)
            val path = Path(); for (i in xs.indices) { val x = (ox + (xs[i] - xs.min()) * g).toFloat(); val y = (oy + (ys.max() - ys[i]) * g).toFloat(); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.6f * d; p.color = EfbUi.TEXT; c.drawPath(path, p)
            p.style = Paint.Style.FILL; p.color = EfbUi.GOOD; c.drawCircle((ox + (xs[0] - xs.min()) * g).toFloat(), (oy + (ys.max() - ys[0]) * g).toFloat(), 5 * d, p)
        }
    }

    companion object {
        private const val EXTRA_TRACK = "track"
        fun open(ctx: Context, track: String? = null) = ctx.startActivity(Intent(ctx, FlightGradeActivity::class.java).apply { if (track != null) putExtra(EXTRA_TRACK, track) })
    }
}
