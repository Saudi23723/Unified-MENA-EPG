package com.saudi1.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** "Who is watching?" (owner, 30 Dec 2026; as on the Samsung since 1.18): the people in a row, each with his colour. It comes when
 *  the app opens (Settings › Profiles › Ask who is watching), and from the face beside the app's name on Home.
 *  Extra "next": where it goes on ("live", "last"); nothing: back to Home. */
class WhoActivity : BaseActivity() {
    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Float) = (v * d).roundToInt()
    private lateinit var row: LinearLayout
    private var at = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { background = Theme.background() }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; clipChildren = false; clipToPadding = false }
        col.addView(TextView(this).apply { text = "Who is watching?"; textSize = 30f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER })
        row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false; setPadding(dp(24f), dp(18f), dp(24f), dp(18f)) }
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isFocusable = false; clipChildren = false; clipToPadding = false; addView(row) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(24f); gravity = Gravity.CENTER_HORIZONTAL })
        col.addView(TextView(this).apply { text = if (isTouch) "Long press   ·   name, color, remove" else "Hold OK   ·   name, color, remove"; textSize = 13f; setTextColor(0xFF5E6880.toInt()); gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(22f); gravity = Gravity.CENTER_HORIZONTAL })
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        at = savedInstanceState?.getInt("at") ?: People.all().indexOfFirst { it.id == People.me.ifEmpty { "0" } }.coerceAtLeast(0)
        draw()
    }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("at", at) }

    private fun draw() {
        row.removeAllViews(); val l = People.all()
        l.forEachIndexed { i, p -> row.addView(one(Faces.view(this, p, dp(96f)), p.name, p.n.isNotEmpty(), i, { choose(p) }, { People.grown(this) { Faces.edit(this, p) { draw() } } })) }
        if (l.size < People.MAX) row.addView(one(TextView(this).apply {
            text = "+"; textSize = 44f; setTextColor(0xFFFFFFFF.toInt()); setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER; includeFontPadding = false
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x1AFFFFFF) }; layoutParams = LinearLayout.LayoutParams(dp(96f), dp(96f)) },
            "Add", false, l.size, { People.grown(this) { Faces.add(this) { n -> at = n; draw() } } }, { }))
        at = at.coerceIn(0, row.childCount - 1); val k = at; row.post { row.getChildAt(k)?.requestFocus() }
    }

    private fun one(face: View, name: String, own: Boolean, i: Int, go: () -> Unit, hold: () -> Unit): View {
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isFocusable = true; isClickable = true; clipChildren = false; clipToPadding = false; setPadding(dp(8f), dp(8f), dp(8f), dp(8f)) }
        if (android.os.Build.VERSION.SDK_INT >= 26) v.defaultFocusHighlightEnabled = false
        v.addView(face)
        val t = TextView(this).apply { text = name; textSize = 16f; setTextColor(0xFFAEB8CA.toInt()); setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }.raw(own)
        v.addView(t, LinearLayout.LayoutParams(dp(116f), -2).apply { topMargin = dp(12f) })
        val ring = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0); setStroke(dp(3.5f), 0xFFF4F6FB.toInt()) }
        v.setOnFocusChangeListener { _, f ->
            if (f) at = i
            face.foreground = if (f) ring else null; t.setTextColor(if (f) 0xFFFFFFFF.toInt() else 0xFFAEB8CA.toInt())
            face.animate().scaleX(if (f) 1.07f else 1f).scaleY(if (f) 1.07f else 1f).setDuration(ms(160)).start()
        }
        v.setOnClickListener { at = i; go() }; v.setOnLongClickListener { at = i; hold(); true }
        v.layoutParams = LinearLayout.LayoutParams(-2, -2)
        return v
    }

    private fun choose(p: Person) {
        val go = { People.use(p); on() }
        if (p.id == People.me.ifEmpty { "0" }) go() else People.grown(this) { go() }
    }
    private fun on() {
        when (intent.getStringExtra("next")) {
            "live" -> startActivity(Intent(this, LiveActivity::class.java))
            "last" -> if (App.prefs.contains("last_channel")) startActivity(Intent(this, LiveActivity::class.java).putExtra("channel", Prefs.lastChannel))
        }
        finish()
    }
    // Back: it goes on as the one who was watching
    @Deprecated("Deprecated in Java") override fun onBackPressed() = on()
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_MENU && e.action == KeyEvent.ACTION_UP) { row.focusedChild?.performLongClick(); return true }
        return super.dispatchKeyEvent(e)
    }
}

/** a person's face (his letter on his colour, a smile for a child), and the questions about him */
object Faces {
    fun view(c: Context, p: Person, px: Int): View {
        val col = People.COL[((p.c % People.COL.size) + People.COL.size) % People.COL.size]
        val bg = GradientDrawable(GradientDrawable.Orientation.TL_BR, col).apply { shape = GradientDrawable.OVAL }
        val lp = LinearLayout.LayoutParams(px, px)
        if (p.kid) return ImageView(c).apply { background = bg; setImageResource(R.drawable.hp_ic_kid); imageTintList = android.content.res.ColorStateList.valueOf(0xFF0B1222.toInt()); val m = px / 5; setPadding(m, m, m, m); layoutParams = lp }
        val n = p.n.ifEmpty { Ar.tr(p.name) }.let { if (it.length > 3 && it.startsWith("ال")) it.substring(2) else it }
        return TextView(c).apply {
            text = n.take(1).uppercase(); setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px * 0.44f); setTextColor(0xFF0B1222.toInt()); setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER; includeFontPadding = false
            background = bg; layoutParams = lp
        }.raw()
    }

    private fun name(a: Activity, title: String, was: String, ok: (String) -> Unit) {
        val e = EditText(a).apply { setText(was); setSingleLine(); filters = arrayOf(InputFilter.LengthFilter(16)); selectAll(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
        Dlg(a).setTitle(title).setView(e).setPositiveButton("Save") { _, _ -> val n = e.text.toString().trim(); if (n.isNotEmpty()) ok(n) }.setNegativeButton("Cancel", null).show()
        e.requestFocus()
    }

    /** a new one: for a grown-up, or for children (they need a PIN first, or they could leave their page) */
    fun add(a: Activity, done: (Int) -> Unit) {
        if (People.all().size >= People.MAX) { Toasts.makeText(a, "Six profiles are the most", android.widget.Toast.LENGTH_LONG).show(); return }
        Dlg(a).setTitle("New profile").setItems(arrayOf("For a grown-up", "For children")) { _, w ->
            val kid = w == 1
            val go = { name(a, if (kid) "The child's name" else "The name", "") { n ->
                if (People.add(n, kid) != null) Toasts.makeText(a, if (kid) "✓  Children see only what is for children. Settings  ›  Profiles: choose more" else "✓  Added", android.widget.Toast.LENGTH_LONG).show()
                done(People.all().size - 1)
            } }
            if (!kid || Parental.on) go() else {
                Toasts.makeText(a, "First a PIN, so that children cannot leave their page", android.widget.Toast.LENGTH_LONG).show()
                newPin(a) { go() }
            }
        }.show()
    }

    fun newPin(a: Activity, ok: () -> Unit) {
        val e = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(4)); hint = "4 digits"; gravity = Gravity.CENTER; textSize = 26f
        }
        Dlg(a).setTitle("New PIN (4 digits)").setView(e).setPositiveButton("Save") { _, _ ->
            val p = e.text.toString()
            if (p.length == 4) { Parental.pin = p; Parental.unlocked = false; ok() } else Toasts.makeText(a, "4 digits", android.widget.Toast.LENGTH_SHORT).show()
        }.setNegativeButton("Cancel", null).show()
        e.requestFocus()
    }

    fun edit(a: Activity, p: Person, done: () -> Unit) {
        val rows = ArrayList<Pair<String, () -> Unit>>()
        rows += "Rename" to { name(a, "The name", p.n) { n -> People.change(p.with(n = n.take(16))); done() } }
        rows += "Color" to { People.change(p.with(c = (p.c + 1) % People.COL.size)); done() }
        if (p.kid) rows += "What children may see" to { choose(a) }
        if (p.id != "0") rows += "Remove" to {
            Dlg(a).setTitle("Remove this profile?").setPositiveButton("Remove") { _, _ -> People.remove(p); Toasts.makeText(a, "Removed", android.widget.Toast.LENGTH_SHORT).show(); done() }
                .setNegativeButton("Cancel", null).show().getButton(android.content.DialogInterface.BUTTON_NEGATIVE)?.requestFocus()
            Unit
        }
        Dlg(a).setTitle(p.name).setItems(rows.map { it.first }.toTypedArray()) { _, w -> rows[w].second() }.show()
    }

    /** what children may see: the playlist's groups, ticked by their names until a grown-up says otherwise */
    fun choose(a: Activity) {
        Dlg(a).setTitle("What children may see").setItems(arrayOf("Live TV", "Movies", "Series")) { _, w ->
            val kind = "lms"[w].toString(); val h = android.os.Handler(android.os.Looper.getMainLooper())
            Toasts.makeText(a, "Loading…", android.widget.Toast.LENGTH_SHORT).show()
            Thread {
                val l: List<Pair<String, String>> = try {
                    if (w == 0) { if (Api.shown().isEmpty()) Api.load(true) || Api.load(false); Api.shown().filter { it.id != Api.FAV && it.id != Api.ALL && it.id != Api.SEARCH && it.id != Api.DASH }.map { it.id to it.name } }
                    else Arrange.vod(w == 2, Vod.cats(w == 2)).map { it.id to it.name }
                } catch (e: Exception) { emptyList() }
                h.post {
                    if (a.isFinishing || a.isDestroyed) return@post
                    if (l.isEmpty()) { Toasts.makeText(a, "Could not load the groups", android.widget.Toast.LENGTH_LONG).show(); return@post }
                    val was = l.map { People.ok(it.first, it.second, kind) }; val chk = was.toBooleanArray()
                    Dlg(a).setTitle("What children may see").setMultiChoiceItems(l.map { it.second }.toTypedArray(), chk) { _, i, on -> chk[i] = on }
                        .setPositiveButton("Save") { _, _ ->
                            l.forEachIndexed { i, g -> if (chk[i] != was[i]) { if (Parental.isAdult(g.second)) Toasts.makeText(a, "Adult groups are always locked", android.widget.Toast.LENGTH_LONG).show() else People.allow(g.first, kind, chk[i]) } }
                        }.setNegativeButton("Cancel", null).show()
                }
            }.start()
        }.show()
    }
}

/** for a grown-up: a child is asked for the PIN, each time */
fun People.grown(a: Activity, go: () -> Unit) { if (!kid || !Parental.on) go() else Parental.ask(a, "🔒  For grown-ups: enter the PIN", true, go) }
