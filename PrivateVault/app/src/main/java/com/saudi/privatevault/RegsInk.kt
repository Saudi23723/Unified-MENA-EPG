package com.saudi.privatevault

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What is written over a section of the regulations: marks whose points are fractions of the page's width, both ways. */
object RegsInk {
    /** The marks of a section; one written before the new pens is read as it was drawn, on a page [width] pixels wide. */
    fun load(file: File, width: Float, density: Float): MutableList<Mark> = try {
        val t = file.readText().trim()
        if (t.startsWith("[")) {
            val a = JSONArray(t); val list = ArrayList<Mark>()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i); val p = o.getJSONArray("p"); val pts = FloatArray(p.length()) { p.getDouble(it).toFloat() }
                if (pts.size < 2) continue
                when (o.getString("t")) {
                    "PEN" -> list += Mark(Tool.PEN, o.getInt("c"), 2.6f * density / width, pts)
                    "HIGHLIGHT" -> list += Mark(Tool.HIGHLIGHT, 0x66000000 or (o.getInt("c") and 0xFFFFFF), 16 * density / width, pts, round = true)
                }
            }
            list
        } else { val a = JSONObject(t).getJSONArray("marks"); (0 until a.length()).mapNotNullTo(ArrayList()) { Mark.fromJson(a.getJSONObject(it)) } }
    } catch (e: Exception) {
        ArrayList()
    }

    fun save(file: File, marks: List<Mark>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp"); tmp.writeText(JSONObject().put("v", 2).put("marks", JSONArray(marks.map { it.toJson() })).toString())
        if (!tmp.renameTo(file)) file.writeText(tmp.readText())
    }
}
