package com.tools123.epubreader.data.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import com.tools123.epubreader.data.epub.EpubWriter
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Find artwork in the rendered page so vector charts and tiled scan images stay together. */
internal object PdfFigures {
    data class Figure(val bounds: RectF, val image: EpubWriter.FileImage)

    fun extract(page: PdfRenderer.Page, pageNumber: Int, text: List<RectF>, directory: File): List<Figure> {
        val scale = 640f / maxOf(page.width, page.height)
        val width = (page.width * scale).roundToInt().coerceAtLeast(1)
        val height = (page.height * scale).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        try {
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        } finally { bitmap.recycle() }

        val textRows = BooleanArray(height)
        for (r in text) {
            val l = (r.left * width).toInt().coerceIn(0, width)
            val end = ceil(r.right * width).toInt().coerceIn(l, width)
            val top = (r.top * height).toInt().coerceIn(0, height)
            val bottom = ceil(r.bottom * height).toInt().coerceIn(top, height)
            for (y in top until bottom) {
                pixels.fill(Color.WHITE, y * width + l, y * width + end)
                textRows[y] = true
            }
        }
        val boxes = mutableListOf<Rect>()
        var band = Rect()
        var count = 0
        var gapHasText = false
        fun finishBand() {
            if (band.width() >= width * .055f && band.height() >= height * .022f &&
                count >= maxOf(24, width * height / 3000)) boxes += Rect(band)
            band = Rect()
            count = 0
        }
        for (y in 0 until height) {
            var l = width
            var right = -1
            var ink = 0
            for (x in 0 until width) {
                val c = pixels[y * width + x]
                if (minOf(Color.red(c), Color.green(c), Color.blue(c)) < 215) {
                    l = minOf(l, x)
                    right = x
                    ink++
                }
            }
            if (ink < 2) {
                if (textRows[y]) gapHasText = true
                continue
            }
            if (!band.isEmpty && (y - band.bottom > height * .023f || (gapHasText && y - band.bottom >= 3))) finishBand()
            band.union(l, y, right + 1, y + 1)
            count += ink
            gapHasText = false
        }
        finishBand()
        return boxes.mapIndexed { index, box ->
            box.inset(-2, -2)
            box.intersect(0, 0, width, height)
            val rect = RectF(box.left.toFloat() / width, box.top.toFloat() / height,
                box.right.toFloat() / width, box.bottom.toFloat() / height)
            val scaleOut = minOf(3.5f, 1800f / maxOf(rect.width() * page.width, rect.height() * page.height))
            val image = Bitmap.createBitmap(ceil(rect.width() * page.width * scaleOut).toInt().coerceAtLeast(1),
                ceil(rect.height() * page.height * scaleOut).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val file = File(directory, "p${pageNumber}-${index + 1}.png")
            try {
                image.eraseColor(Color.WHITE)
                val transform = Matrix().apply {
                    setScale(scaleOut, scaleOut)
                    postTranslate(-rect.left * page.width * scaleOut, -rect.top * page.height * scaleOut)
                }
                page.render(image, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                file.outputStream().buffered().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { image.recycle() }
            Figure(rect, EpubWriter.FileImage("images/${file.name}", "image/png", file))
        }
    }
}
