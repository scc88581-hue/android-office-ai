package com.tools123.epubreader.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.File

/**
 * Draws a signature onto the pages of an existing PDF without touching what is already on them.
 *
 * A mark says where the signature sits on the page as the reader sees it, as fractions of that page, so
 * the caller never needs the page size or its rotation. The stamp rides on top of the page in a second
 * content stream, which keeps the words underneath selectable.
 */
object PdfStamp {

    data class Mark(
        /** Zero based page index. */
        val page: Int,
        /** Left edge as a fraction of the visible page width. */
        val left: Float,
        /** Bottom edge as a fraction of the visible page height, measured from the visible bottom. */
        val bottom: Float,
        /** Width as a fraction of the visible page width. */
        val width: Float,
        /** Height as a fraction of the visible page height. */
        val height: Float,
        /** PNG bytes with alpha: the signature the reader drew. */
        val png: ByteArray,
    )

    /** A box in the page's own user space: lower left corner, width, height. */
    data class Box(val x: Float, val y: Float, val width: Float, val height: Float)

    /** True when the file opens as a PDF, which the picker uses to reject a damaged file early. */
    fun readable(source: File): Boolean = pageCount(source) > 0

    fun pageCount(source: File): Int =
        runCatching { PDDocument.load(source).use { it.numberOfPages } }.getOrDefault(0)

    /**
     * Writes [source] with the signatures applied into [target]. The source is never opened for writing,
     * so a run that fails halfway leaves the reader's file untouched.
     */
    fun sign(context: Context, source: File, target: File, marks: List<Mark>) {
        PDFBoxResourceLoader.init(context.applicationContext)
        val pages = pageCount(source)
        val kept = marks.filter { it.page in 0 until pages && it.png.isNotEmpty() && it.width > 0f && it.height > 0f }
        if (kept.isEmpty()) throw PdfToolException(PdfToolException.Reason.SIGN_EMPTY)
        PDDocument.load(source).use { document ->
            try {
                // Two marks with the same drawing share one embedded image. Marks are data classes, so
                // the key covers the drawing itself, and a second signature stays a second image.
                val images = HashMap<Mark, PDImageXObject>()
                kept.groupBy { it.page }.forEach { (index, pageMarks) ->
                    draw(document, document.getPage(index), pageMarks, images)
                }
                target.parentFile?.mkdirs()
                document.save(target)
            } finally {
                runCatching { document.close() }
            }
        }
    }

    private fun imageFor(document: PDDocument, cache: MutableMap<Mark, PDImageXObject>, mark: Mark): PDImageXObject =
        cache.getOrPut(mark) {
            val bitmap: Bitmap = BitmapFactory.decodeByteArray(mark.png, 0, mark.png.size)
                ?: throw PdfToolException(PdfToolException.Reason.SIGN_EMPTY)
            try {
                LosslessFactory.createFromImage(document, bitmap)
            } finally {
                bitmap.recycle()
            }
        }

    private fun draw(document: PDDocument, page: PDPage, marks: List<Mark>, cache: MutableMap<Mark, PDImageXObject>) {
        val box = page.cropBox
        val turn = normalize(page.rotation)
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
            for (mark in marks) {
                val image = imageFor(document, cache, mark)
                val placed = rect(box, turn, mark)
                stream.drawImage(image, placed.x, placed.y, placed.width, placed.height)
            }
        }
    }

    /**
     * Where a mark lands in the page's user space once its rotation is taken into account.
     *
     * A page turned by a quarter turn shows the same rectangle sideways, so the visible width and
     * height swap, and a fraction measured from the visible bottom has to end up at the visible bottom
     * after the turn rather than at the unrotated one. Fractions are read against the page the reader
     * sees, which is what makes the caller free of both the page size and the rotation.
     */
    internal fun rect(box: PDRectangle, rotation: Int, mark: Mark): Box {
        val turn = normalize(rotation)
        val visibleWidth = if (turn == 90 || turn == 270) box.height else box.width
        val visibleHeight = if (turn == 90 || turn == 270) box.width else box.height
        val left = clampFraction(mark.left) * visibleWidth
        val bottom = clampFraction(mark.bottom) * visibleHeight
        val width = clampFraction(mark.width) * visibleWidth
        val height = clampFraction(mark.height) * visibleHeight
        val originX = box.lowerLeftX
        val originY = box.lowerLeftY
        return when (turn) {
            // The visible page runs down the user space height, so a visible bottom is a user space
            // distance from the far side of the page.
            90 -> Box(
                x = originX + box.width - (bottom + height),
                y = originY + left,
                width = height,
                height = width,
            )
            180 -> Box(
                x = originX + box.width - (left + width),
                y = originY + box.height - (bottom + height),
                width = width,
                height = height,
            )
            270 -> Box(
                x = originX + bottom,
                y = originY + box.height - (left + width),
                width = height,
                height = width,
            )
            else -> Box(
                x = originX + left,
                y = originY + bottom,
                width = width,
                height = height,
            )
        }
    }

    /** A fraction outside the page is pulled back onto it rather than dropped. */
    private fun clampFraction(value: Float): Float = value.coerceIn(0f, 1f)

    private fun normalize(rotation: Int): Int = ((rotation % 360) + 360) % 360
}
