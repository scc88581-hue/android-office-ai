package com.tools123.epubreader.data.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlin.math.abs

/** Classifies painted page images, including images inside forms, without decoding their pixels. */
internal class PdfOcrPageIndex(private val prepare: (Int) -> Unit, private val ensureActive: () -> Unit) : PDFTextStripper() {
    val textPages = mutableSetOf<Int>()
    private val mixed = mutableMapOf<Int, List<RectF>>()
    private var pageArea = 0f
    private var imageArea = 0f
    private var glyphs = mutableListOf<RectF>()
    private var visibleText = false

    fun isMixed(page: Int) = mixed.containsKey(page)

    override fun startPage(page: PDPage) {
        prepare(currentPageNo - 1)
        visibleText = false
        glyphs = mutableListOf()
        imageArea = 0f
        pageArea = page.cropBox.width * page.cropBox.height
        super.startPage(page)
    }

    override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
        val resource = operands.firstOrNull() as? COSName
        if (operator.name == "BI" || (operator.name == "Do" && resource != null && resources?.isImageXObject(resource) == true)) {
            val m = graphicsState.currentTransformationMatrix
            imageArea += abs(m.scaleX * m.scaleY - m.shearX * m.shearY)
        }
        super.processOperator(operator, operands)
    }

    override fun processTextPosition(position: TextPosition) {
        ensureActive()
        if (position.unicode?.any { !it.isWhitespace() } != true) return
        val mode = graphicsState.textState.renderingMode
        if (mode.isFill || mode.isStroke) visibleText = true
        val w = position.widthDirAdj
        val h = position.heightDir
        if (w <= 0 || h <= 0) return
        val x = position.x
        val y = position.y
        val rotated = position.rotation % 180 != 0
        val pw = if (rotated) position.pageHeight else position.pageWidth
        val ph = if (rotated) position.pageWidth else position.pageHeight
        if (pw <= 0 || ph <= 0) return
        val rect = when (Math.floorMod(position.rotation - position.dir.toInt(), 360)) {
            90 -> RectF(x - .2f * h, y, x + h, y + w)
            180 -> RectF(x - w, y - .2f * h, x, y + h)
            270 -> RectF(x - h, y - w, x + .2f * h, y)
            else -> RectF(x, y - h, x + w, y + .2f * h)
        }
        rect.set(rect.left / pw, rect.top / ph, rect.right / pw, rect.bottom / ph)
        // Coalesce neighbours on the same baseline without masking the whitespace between columns.
        val prev = glyphs.lastOrNull()
        if (prev != null && abs(prev.top - rect.top) < .0008f && abs(prev.bottom - rect.bottom) < .0008f
            && rect.left >= prev.left && rect.left <= prev.right + .002f) {
            prev.union(rect)
        } else {
            glyphs.add(rect)
        }
    }

    override fun endPage(page: PDPage) {
        if (visibleText) {
            val index = currentPageNo - 1
            textPages += index
            // Page numbers, headers and captions are common over full-page scans. Ignore tiny
            // logos on otherwise digital pages; tiled scans contribute their combined area.
            if (pageArea > 0f && imageArea >= pageArea * .12f) mixed[index] = glyphs
        }
        super.endPage(page)
    }

    /** Only mask the detector's disposable rendering. The original PDF streams remain intact. */
    fun maskExisting(index: Int, bitmap: Bitmap) {
        val boxes = mixed[index] ?: return
        val canvas = Canvas(bitmap)
        val paint = Paint().apply { color = Color.WHITE }
        for (r in boxes) canvas.drawRect(r.left * bitmap.width - 1, r.top * bitmap.height - 1,
            r.right * bitmap.width + 1, r.bottom * bitmap.height + 1, paint)
    }
}
