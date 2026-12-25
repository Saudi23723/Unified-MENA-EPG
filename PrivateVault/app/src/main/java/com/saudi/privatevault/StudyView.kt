package com.saudi.privatevault

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import org.json.JSONArray

/** A captured question's words as views, laid out as its page had them: used by the book and by the tests made from it. */
object StudyView {
    /** Text with the lines, blank lines and columns its page gave it, each thing beside its figure. */
    fun exact(ctx: Context, into: LinearLayout, text: String, size: Float, colour: Int, left: Int, art: JSONArray?, bold: Boolean = false) {
        fun dressed(t: String, size: Float) = InlineArt.dress(ctx, t, art, size * ctx.resources.displayMetrics.scaledDensity)
        if (!text.contains('\t')) { into.addView(EfbUi.text(ctx, dressed(text, size), size, colour, bold = bold).apply { if (left > 0) setPadding(left, EfbUi.dp(ctx, 2), 0, EfbUi.dp(ctx, 2)) }); return }
        for (b in StudyText.exact(text)) {
            if (b is StudyText.Lines) {
                into.addView(EfbUi.text(ctx, dressed(b.text, size), size, colour, bold = bold).apply { setPadding(left, EfbUi.dp(ctx, 2), 0, EfbUi.dp(ctx, 2)) })
                continue
            }
            val g = b as StudyText.Grid
            val table = android.widget.TableLayout(ctx)
            // Only a column of words gives way when the row is wider than the page: the figures stay whole.
            var gives = false
            for (c in 0 until g.cols) if (g.rows.indices.any { g.cell(it, c).length > 24 }) { table.setColumnShrinkable(c, true); gives = true }
            for (r in g.rows.indices) table.addView(android.widget.TableRow(ctx).apply {
                for (c in 0 until g.cols) addView(EfbUi.text(ctx, dressed(g.cell(r, c), size), size, colour, bold = bold).apply {
                    setPadding(0, EfbUi.dp(ctx, 3), if (c < g.cols - 1) EfbUi.dp(ctx, 32) else 0, EfbUi.dp(ctx, 3))
                    gravity = if (g.figures(c)) Gravity.END else Gravity.START
                })
            })
            val lp = LinearLayout.LayoutParams(-1, -2).apply { setMargins(left, EfbUi.dp(ctx, 8), 0, EfbUi.dp(ctx, 8)) }
            if (gives) into.addView(table, lp)
            else into.addView(android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(table) }, lp)
        }
    }

    /**
     * An explanation as the book prints it. The page's text breaks a line wherever a link or a
     * number sits in a sentence ("…empty weight in" / "Fig. 67" / "is given as…"); those pieces
     * are put back into their sentence. And the schedule worked out under it — a label and its
     * figures, row after row — is set as a table with its numbers lined up, as on the page,
     * instead of running down the left as loose lines.
     */
    fun rich(ctx: Context, into: LinearLayout, raw: String, size: Float, colour: Int, left: Int) {
        val text = raw.replace(Regex("\\s*Click here to watch a video explanation\\.?", RegexOption.IGNORE_CASE), "")
        for (b in StudyText.blocks(text)) {
            if (b is StudyText.Para) {
                into.addView(EfbUi.text(ctx, b.text, size, colour).apply { setPadding(left, EfbUi.dp(ctx, 2), 0, EfbUi.dp(ctx, 2)) })
                continue
            }
            val t = b as StudyText.Table
            val table = android.widget.TableLayout(ctx).apply {
                setPadding(EfbUi.dp(ctx, 10), EfbUi.dp(ctx, 6), EfbUi.dp(ctx, 10), EfbUi.dp(ctx, 6))
                setColumnStretchable(0, true)
            }
            val cols = t.cols
            if (t.head.isNotEmpty()) {
                val tr = android.widget.TableRow(ctx)
                tr.addView(EfbUi.text(ctx, "", size, colour))
                val h = t.head.takeLast(cols)
                for (k in 0 until cols) tr.addView(EfbUi.text(ctx, h.getOrElse(k - (cols - h.size)) { "" }, size - 1f, colour, bold = true).apply {
                    gravity = Gravity.END; setPadding(EfbUi.dp(ctx, 14), 0, 0, EfbUi.dp(ctx, 3))
                    paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG })
                table.addView(tr)
            }
            for ((ri, r) in t.rows.withIndex()) {
                val tr = android.widget.TableRow(ctx)
                val total = r.label.isEmpty() && ri == t.rows.size - 1
                tr.addView(EfbUi.text(ctx, if (total) "Total" else r.label, size, colour, bold = total))
                val nums = r.nums
                for (k in 0 until cols) {
                    val v = nums.getOrElse(k - (cols - nums.size)) { "" }
                    tr.addView(EfbUi.text(ctx, v, size, colour, bold = total).apply {
                        gravity = Gravity.END; setPadding(EfbUi.dp(ctx, 14), if (total) EfbUi.dp(ctx, 4) else 0, 0, 0)
                        typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, if (total) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                    })
                }
                if (total) table.addView(android.view.View(ctx).apply { setBackgroundColor(colour and 0x00FFFFFF or 0x66000000) },
                    android.widget.TableLayout.LayoutParams(-1, EfbUi.dp(ctx, 1)).apply { topMargin = EfbUi.dp(ctx, 3) })
                table.addView(tr)
            }
            val box = android.widget.HorizontalScrollView(ctx).apply {
                isFillViewport = true
                addView(table)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0x22000000); cornerRadius = EfbUi.dp(ctx, 8).toFloat(); setStroke(EfbUi.dp(ctx, 1), colour and 0x00FFFFFF or 0x44000000) }
            }
            into.addView(box, LinearLayout.LayoutParams(-1, -2).apply { setMargins(left, EfbUi.dp(ctx, 6), 0, EfbUi.dp(ctx, 6)) })
        }
    }
}
