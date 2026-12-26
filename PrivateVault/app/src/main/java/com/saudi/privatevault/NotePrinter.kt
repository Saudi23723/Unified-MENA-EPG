package com.saudi.privatevault

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.NotePdf
import android.print.PrintAttributes
import android.webkit.WebView
import android.webkit.WebViewClient
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitWidthDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A page of the notes to a PDF with the pages of a book (A5), its pages numbered; and several of them to one. Off the main thread. */
object NotePrinter {
    @SuppressLint("SetJavaScriptEnabled")
    fun print(ctx: Context, html: String, title: String, out: File) {
        val done = CountDownLatch(1); var err: String? = null; var web: WebView? = null; val main = Handler(Looper.getMainLooper())
        val fd = ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
        fun end(e: String?) { err = e; done.countDown() }
        main.post {
            try {
                val w = WebView(ctx.applicationContext); web = w; w.settings.javaScriptEnabled = true
                w.layout(0, 0, 800, 1132)
                fun go() = try {
                    // Margins in thousandths of an inch: 10 mm at the top and sides, a little more below for the number.
                    val how = PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A5).setResolution(PrintAttributes.Resolution("pdf", "pdf", 300, 300))
                        .setMinMargins(PrintAttributes.Margins(395, 395, 395, 490)).setColorMode(PrintAttributes.COLOR_MODE_COLOR).build()
                    NotePdf.write(w.createPrintDocumentAdapter(title), how, fd) { end(it) }
                } catch (e: Throwable) { end("${e.javaClass.simpleName} ${e.message}") }
                w.webViewClient = object : WebViewClient() {
                    private var once = false
                    override fun onPageFinished(v: WebView, url: String?) {
                        if (once) return; once = true
                        // Printed only when every picture and the typeface are in.
                        v.evaluateJavascript("window.ok=0;Promise.all([document.fonts.ready].concat([].map.call(document.images,function(i){return i.complete?0:new Promise(function(r){i.onload=i.onerror=r})}))).then(function(){window.ok=1});0", null)
                        fun look(n: Int) { v.evaluateJavascript("window.ok") { if (it == "1" || n > 60) main.postDelayed({ go() }, 200) else main.postDelayed({ look(n + 1) }, 250) } }
                        look(0)
                    }
                }
                w.loadDataWithBaseURL("file:///android_asset/notes/notes.html", html, "text/html", "utf-8", null)
            } catch (e: Throwable) { end("${e.javaClass.simpleName} ${e.message}") }
        }
        val ok = done.await(4, TimeUnit.MINUTES); main.post { web?.destroy() }
        try { fd.close() } catch (e: Exception) { }
        if (!ok || err != null || out.length() < 1000) throw VideoNotes.Stop("The PDF could not be printed (${err ?: "it took too long"})")
        number(ctx, out)
    }

    private fun number(ctx: Context, f: File) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        val t = File(f.path + ".n")
        try {
            PDDocument.load(f, MemoryUsageSetting.setupTempFileOnly()).use { d ->
                val n = d.numberOfPages; if (n == 0) throw IllegalStateException("no pages")
                for (i in 0 until n) { val p = d.getPage(i); val s = "${i + 1} / $n"; val font = PDType1Font.HELVETICA; val w = font.getStringWidth(s) / 1000 * 8
                    PDPageContentStream(d, p, PDPageContentStream.AppendMode.APPEND, true, true).use { c -> c.beginText(); c.setFont(font, 8f); c.setNonStrokingColor(0.42f, 0.48f, 0.56f); c.newLineAtOffset(p.mediaBox.width - 38 - w, 20f); c.showText(s); c.endText() } }
                d.save(t)
            }
            if (t.length() > 1000 && t.renameTo(f)) return
        } catch (e: Exception) { }
        // Without its numbers it is still the whole of the notes.
        t.delete()
    }

    /** One after the other in one file, with a table of contents the reader opens at the side. */
    fun join(ctx: Context, parts: List<Pair<String, File>>, out: File) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        val at = ArrayList<Pair<String, Int>>(); var n = 0
        val m = PDFMergerUtility(); m.destinationFileName = out.path
        for ((name, f) in parts) { at += name to n; n += PDDocument.load(f, MemoryUsageSetting.setupTempFileOnly()).use { it.numberOfPages }; m.addSource(f) }
        m.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
        val t = File(out.path + ".n")
        PDDocument.load(out, MemoryUsageSetting.setupTempFileOnly()).use { d ->
            val o = PDDocumentOutline(); d.documentCatalog.documentOutline = o
            for ((name, p) in at) o.addLast(PDOutlineItem().apply { title = name; destination = PDPageFitWidthDestination().apply { page = d.getPage(p) } })
            d.save(t)
        }
        if (!t.renameTo(out)) t.delete()
    }
}
