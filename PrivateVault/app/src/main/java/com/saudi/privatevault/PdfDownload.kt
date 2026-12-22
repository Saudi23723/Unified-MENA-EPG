package com.saudi.privatevault

import java.io.File
import java.net.HttpURLConnection

/** Transfer sanity checks only; not a validation of aeronautical content. */
internal object PdfDownload {
    fun valid(file: File): Boolean = try {
        if (!file.isFile || file.length() < 5L) false
        else file.inputStream().use { input ->
            val data = ByteArray(1024)
            val n = input.read(data)
            n > 0 && String(data, 0, n, Charsets.US_ASCII).contains("%PDF-")
        }
    } catch (e: Exception) { false }

    fun save(c: HttpURLConnection, destination: File): File? {
        if (c.responseCode != 200) return null
        destination.parentFile?.mkdirs()
        val temp = File(destination.path + ".part")
        try {
            val expected = c.contentLengthLong
            c.inputStream.use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
            if (!valid(temp) || (expected >= 0L && temp.length() != expected)) return null
            if (!temp.renameTo(destination)) return null
            return destination.takeIf { valid(it) }
        } finally {
            temp.delete()
        }
    }
}
