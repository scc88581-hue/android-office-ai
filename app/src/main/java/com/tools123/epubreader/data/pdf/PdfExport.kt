package com.tools123.epubreader.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import com.tools123.epubreader.data.document.PdfLayout
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

object PdfExport {

    fun writeText(target: File, text: String) {
        val document = PdfDocument()
        try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 12f
            }
            PdfLayout.pages(text).forEachIndexed { index, lines ->
                val info = PdfDocument.PageInfo.Builder(595, 842, index + 1).create()
                val page = document.startPage(info)
                var y = 36f
                for (line in lines) {
                    page.canvas.drawText(line, 36f, y, paint)
                    y += 18f
                }
                document.finishPage(page)
            }
            target.parentFile?.mkdirs()
            target.outputStream().use { document.writeTo(it) }
        } finally {
            runCatching { document.close() }
        }
    }

    fun writeImageFiles(files: List<File>, target: File) {
        val document = PdfDocument()
        try {
            var drawn = 0
            files.forEachIndexed { index, file ->
                val bitmap = decodePdfImage { file.takeIf(File::isFile)?.inputStream() } ?: return@forEachIndexed
                try {
                    drawPage(document, bitmap, index)
                    drawn += 1
                } finally {
                    bitmap.recycle()
                }
            }
            if (drawn == 0) throw IllegalArgumentException("no image")
            target.parentFile?.mkdirs()
            target.outputStream().use { document.writeTo(it) }
        } finally {
            runCatching { document.close() }
        }
    }

    fun writeImages(context: Context, uris: List<Uri>, target: File) {
        writePages(context, uris.map { ImagePdfPage.Content(it) }, target)
    }

    fun writePages(context: Context, pages: List<ImagePdfPage>, target: File) {
        val document = PdfDocument()
        try {
            var drawn = 0
            for (page in pages) {
                val bitmap = when (page) {
                    is ImagePdfPage.Content -> decode(context, page.uri)
                    is ImagePdfPage.Local -> decodePdfImage { page.file.takeIf(File::isFile)?.inputStream() }
                } ?: continue
                try {
                    drawPage(document, bitmap, drawn)
                    drawn += 1
                } finally {
                    bitmap.recycle()
                }
            }
            if (drawn == 0) throw IllegalArgumentException("no image")
            target.parentFile?.mkdirs()
            target.outputStream().use { document.writeTo(it) }
        } finally {
            runCatching { document.close() }
        }
    }

    fun pageImagesZip(pdf: File, target: File, renderer: PdfPageRenderer = PdfPageRenderer()): Int {
        val count = renderer.pageCount(pdf) ?: return 0
        target.parentFile?.mkdirs()
        var written = 0
        ZipOutputStream(target.outputStream()).use { zip ->
            for (page in 1..count) {
                val jpeg = renderer.render(pdf, page, 1400) ?: continue
                zip.putNextEntry(ZipEntry("page-%03d.jpg".format(page)))
                zip.write(jpeg)
                zip.closeEntry()
                written += 1
            }
        }
        return written
    }

    fun longImage(pdf: File, target: File, renderer: PdfPageRenderer = PdfPageRenderer()): Boolean {
        val sizes = renderer.pageSizes(pdf) ?: return false
        if (sizes.isEmpty()) return false
        val targetWidth = 1600
        val heights = sizes.map { size ->
            (size.height.toFloat() / size.width.coerceAtLeast(1) * targetWidth).roundToInt().coerceAtLeast(1)
        }
        val scale = min(1f, 18000f / heights.sum().coerceAtLeast(1))
        val outWidth = (targetWidth * scale).roundToInt().coerceAtLeast(1)
        if (outWidth < 720) return false
        val outHeight = heights.sumOf { height -> (height * scale).roundToInt().coerceAtLeast(1) }
        val stacked = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(stacked)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(Color.WHITE)
        var y = 0f
        try {
            sizes.forEachIndexed { index, _ ->
                val sliceHeight = (heights[index] * scale).roundToInt().coerceAtLeast(1)
                val page = renderer.renderBitmap(pdf, index + 1, outWidth)
                if (page != null) {
                    canvas.drawBitmap(page, null, RectF(0f, y, outWidth.toFloat(), y + sliceHeight), paint)
                    page.recycle()
                }
                y += sliceHeight
            }
            target.parentFile?.mkdirs()
            target.outputStream().use { stacked.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            return true
        } catch (e: Exception) {
            return false
        } finally {
            stacked.recycle()
        }
    }

    private fun drawPage(document: PdfDocument, bitmap: Bitmap, index: Int) {
        val width = 595
        val height = (width * (bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1))).roundToInt().coerceAtLeast(1)
        val info = PdfDocument.PageInfo.Builder(width, height, index + 1).create()
        val page = document.startPage(info)
        page.canvas.drawBitmap(bitmap, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), null)
        document.finishPage(page)
    }

    private fun decode(context: Context, uri: Uri): Bitmap? =
        decodePdfImage { context.contentResolver.openInputStream(uri) }
}

// Bound decoded pixels before allocating a bitmap, including for compressed panoramas.
internal fun pdfImageSample(width: Int, height: Int): Int {
    require(width > 0 && height > 0)
    var sample = 1
    while (true) {
        val w = (width.toLong() + sample - 1) / sample
        val h = (height.toLong() + sample - 1) / sample
        if (w * h <= 4_194_304 && maxOf(w, h) <= 8192) return sample
        sample *= 2
    }
}

internal fun decodePdfImage(open: () -> InputStream?): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = pdfImageSample(bounds.outWidth, bounds.outHeight)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return open()?.use { BitmapFactory.decodeStream(it, null, options) }
}
