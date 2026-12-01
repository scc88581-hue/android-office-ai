package com.tools123.epubreader.data.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import kotlin.math.roundToInt

class PdfOcrPreview internal constructor(internal val source: File, private val cache: OcrPageCache) {
    internal fun pages() = cache.pages()

    internal fun load(index: Int): Pair<Bitmap, String>? {
        val lines = cache.read(index) ?: return null
        val image = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer -> renderer.openPage(index).use { page ->
                val scale = 960f / maxOf(page.width, page.height)
                Bitmap.createBitmap((page.width * scale).roundToInt().coerceAtLeast(1),
                    (page.height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.WHITE)
                    page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            } }
        }
        return image to lines.joinToString("\n") { it.text }
    }
}
