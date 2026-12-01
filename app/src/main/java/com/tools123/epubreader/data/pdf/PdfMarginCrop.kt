package com.tools123.epubreader.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

internal object PdfMarginCrop {
    suspend fun write(context: Context, source: File, target: File, progress: (Int, Int) -> Unit) {
        PDFBoxResourceLoader.init(context)
        PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            require(!doc.isEncrypted && doc.signatureDictionaries.isEmpty()) {
                "Signed or encrypted PDFs cannot be cropped."
            }
            ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    check(renderer.pageCount == doc.numberOfPages)
                    for (i in 0 until renderer.pageCount) {
                        currentCoroutineContext().ensureActive()
                        renderer.openPage(i).use { rendered -> crop(rendered, doc.getPage(i)) }
                        progress(i + 1, renderer.pageCount)
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            doc.save(target)
        }
    }

    private fun crop(rendered: PdfRenderer.Page, page: PDPage) {
        val box = page.cropBox
        val rotation = Math.floorMod(page.rotation, 360)
        if (rotation !in setOf(0, 90, 180, 270)) return
        val sideways = rotation == 90 || rotation == 270
        val w = if (sideways) box.height else box.width
        val h = if (sideways) box.width else box.height
        if (abs(rendered.width - w) > 1 || abs(rendered.height - h) > 1) return
        val scale = 850f / maxOf(w, h)
        val width = (w * scale).roundToInt().coerceIn(1, 850)
        val height = (h * scale).roundToInt().coerceIn(1, 850)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        try {
            bitmap.eraseColor(Color.WHITE)
            rendered.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        } finally {
            bitmap.recycle()
        }
        var left = width
        var right = -1
        var top = height
        var bottom = -1
        for (y in 0 until height) for (x in 0 until width) {
            val pixel = pixels[y * width + x]
            if (minOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel)) < 235) {
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = maxOf(bottom, y)
            }
        }
        if (right < left || bottom < top) return
        // Keep a paper margin and limit zoom on sparse pages such as chapter titles.
        fun inset(fraction: Float) = (fraction - 0.025f).coerceIn(0f, 0.22f)
        val l = inset(left.toFloat() / width)
        val r = inset((width - right - 1f) / width)
        val t = inset(top.toFloat() / height)
        val b = inset((height - bottom - 1f) / height)
        val sides = when (rotation) {
            90 -> floatArrayOf(t, l, b, r)
            180 -> floatArrayOf(r, t, l, b)
            270 -> floatArrayOf(b, r, t, l)
            else -> floatArrayOf(l, b, r, t)
        }
        var x0 = box.lowerLeftX + sides[0] * box.width
        var y0 = box.lowerLeftY + sides[1] * box.height
        var x1 = box.upperRightX - sides[2] * box.width
        var y1 = box.upperRightY - sides[3] * box.height
        for (annotation in page.annotations) {
            val rect = annotation.rectangle ?: continue
            x0 = minOf(x0, rect.lowerLeftX.coerceIn(box.lowerLeftX, box.upperRightX))
            y0 = minOf(y0, rect.lowerLeftY.coerceIn(box.lowerLeftY, box.upperRightY))
            x1 = maxOf(x1, rect.upperRightX.coerceIn(box.lowerLeftX, box.upperRightX))
            y1 = maxOf(y1, rect.upperRightY.coerceIn(box.lowerLeftY, box.upperRightY))
        }
        if (x1 > x0 && y1 > y0 && (x1 - x0 < box.width || y1 - y0 < box.height)) {
            page.cropBox = PDRectangle(x0, y0, x1 - x0, y1 - y0)
        }
    }
}
