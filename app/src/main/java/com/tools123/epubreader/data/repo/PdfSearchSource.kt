package com.tools123.epubreader.data.repo

import android.content.Context
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.document.BookFormat
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException

class PdfSearchSource(private val context: Context, private val books: BookRepository) {
    suspend fun pages(bookId: String, progress: (String) -> Unit, startPage: Int = 0, visit: (Int, String, (Int) -> Float) -> Boolean): Boolean {
        val book = books.book(bookId) ?: return false
        if (book.documentFormat !in setOf(BookFormat.PDF, BookFormat.DOCX)) return false
        val file = books.readingPdf(book) ?: return false
        PDFBoxResourceLoader.init(context)
        val dir = File(context.cacheDir, "search-text-v3/$bookId/${file.length()}-${file.lastModified()}").apply { mkdirs() }
        var unreadable = 0
        var scanned = 0
        PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { document ->

            for (page in startPage until document.numberOfPages) {
                currentCoroutineContext().ensureActive()
                progress(context.getString(com.tools123.epubreader.R.string.search_pdf_progress, page + 1, document.numberOfPages))
                val cached = File(dir, "$page.json")
                val data = try {
                    val saved = if (cached.isFile) runCatching { org.json.JSONObject(cached.readText()) }.getOrNull() else null
                    saved ?: run {
                        val writer = java.io.StringWriter()
                        val lines = org.json.JSONArray()
                        val stripper = object : PDFTextStripper() {
                            override fun writeString(text: String, positions: MutableList<com.tom_roush.pdfbox.text.TextPosition>) {
                                positions.firstOrNull()?.let { first ->
                                    val y = (first.yDirAdj / first.pageHeight.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    lines.put(org.json.JSONArray().put(writer.buffer.length).put(y.toDouble()))
                                }
                                super.writeString(text, positions)
                            }
                        }
                        stripper.sortByPosition = true
                        stripper.startPage = page + 1
                        stripper.endPage = page + 1
                        stripper.writeText(document, writer)
                        val value = org.json.JSONObject().put("text", writer.toString()).put("lines", lines)
                        currentCoroutineContext().ensureActive()
                        val temporary = File(dir, "$page.tmp-${System.nanoTime()}")
                        temporary.writeText(value.toString())
                        if (!temporary.renameTo(cached)) temporary.delete()
                        value
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { unreadable++; continue }
                val text = data.getString("text")
                val lines = data.getJSONArray("lines")
                val containsImage = runCatching {
                    document.getPage(page).resources?.let { resources ->
                        resources.xObjectNames.any { name -> resources.getXObject(name) is com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject }
                    } ?: false
                }.getOrDefault(false)
                if (text.isBlank() || containsImage) scanned++
                if (text.isBlank()) continue
                if (!visit(page, text) { offset ->
                        val utf16 = text.offsetByCodePoints(0, offset)
                        var low = 0
                        var high = lines.length()
                        while (low < high) {
                            val mid = (low + high) ushr 1
                            if (lines.getJSONArray(mid).getInt(0) <= utf16) low = mid + 1 else high = mid
                        }
                        if (low == 0) 0f else (lines.getJSONArray(low - 1).getDouble(1).toFloat() - 0.04f).coerceAtLeast(0f)
                    }) break
            }
        }
        progress(context.getString(com.tools123.epubreader.R.string.search_pdf_complete, scanned, unreadable))
        return true
    }
}
