package com.tools123.epubreader.data.pdf

import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.SystemClock
import com.tools123.epubreader.data.document.office.OfficeBox
import com.tools123.epubreader.data.document.office.OfficeGlyphs
import com.tools123.epubreader.data.document.office.OfficePage
import com.tools123.epubreader.data.document.office.OfficePicture
import java.io.File
import kotlin.math.roundToInt

object OfficePdf {

    /**
     * `phase` is handed the name and the elapsed milliseconds of each stage, so a bench can tell an
     * expensive page apart from an expensive text run. It costs one clock read per stage.
     */
    fun write(target: File, pages: List<OfficePage>, phase: (String, Long) -> Unit = { _, _ -> }) {
        val document = PdfDocument()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bounds = RectF()
        var startPageMs = 0L
        var drawMs = 0L
        var finishPageMs = 0L
        pages.forEachIndexed { index, page ->
            var took = SystemClock.elapsedRealtime()
            val info = PdfDocument.PageInfo.Builder(
                page.width.roundToInt().coerceIn(1, 14400),
                page.height.roundToInt().coerceIn(1, 14400),
                index + 1,
            ).create()
            val pdfPage = document.startPage(info)
            startPageMs += SystemClock.elapsedRealtime() - took
            val canvas = pdfPage.canvas
            took = SystemClock.elapsedRealtime()
            canvas.drawColor(Color.WHITE)
            for (mark in page.marks) draw(canvas, paint, mark, bounds)
            drawMs += SystemClock.elapsedRealtime() - took
            took = SystemClock.elapsedRealtime()
            document.finishPage(pdfPage)
            finishPageMs += SystemClock.elapsedRealtime() - took
        }
        target.parentFile?.mkdirs()
        var took = SystemClock.elapsedRealtime()
        target.outputStream().use { document.writeTo(it) }
        phase("writeTo", SystemClock.elapsedRealtime() - took)
        document.close()
        phase("startPage", startPageMs)
        phase("draw", drawMs)
        phase("finishPage", finishPageMs)
    }

    /**
     * The four faces of the default family, asked for once each. A document draws its text in thousands
     * of runs, and `Typeface.create` hands back a new object every time.
     */
    private val faces = HashMap<Int, Typeface>()

    private fun face(style: Int): Typeface =
        faces.getOrPut(style) { Typeface.create(Typeface.DEFAULT, style) }

    private fun draw(canvas: Canvas, paint: Paint, mark: Any, bounds: RectF) {
        when (mark) {
            is OfficeBox -> turned(canvas, mark.rotation, mark.pivotX, mark.pivotY) {
                if (mark.fill != null) {
                    paint.style = Paint.Style.FILL
                    paint.color = mark.fill
                    canvas.drawRect(mark.x, mark.y, mark.x + mark.width, mark.y + mark.height, paint)
                }
                if (mark.stroke != null) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 0.6f
                    paint.color = mark.stroke
                    canvas.drawRect(mark.x, mark.y, mark.x + mark.width, mark.y + mark.height, paint)
                }
            }
            is OfficePicture -> turned(canvas, mark.rotation, mark.pivotX, mark.pivotY) {
                val bitmap = BitmapFactory.decodeByteArray(mark.bytes, 0, mark.bytes.size) ?: return@turned
                bounds.set(mark.x, mark.y, mark.x + mark.width, mark.y + mark.height)
                try {
                    canvas.drawBitmap(bitmap, null, bounds, paint)
                } finally {
                    bitmap.recycle()
                }
            }
            is OfficeGlyphs -> {
                if (mark.text.isEmpty()) return
                val style = when {
                    mark.bold && mark.italic -> Typeface.BOLD_ITALIC
                    mark.bold -> Typeface.BOLD
                    mark.italic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                }
                paint.style = Paint.Style.FILL
                paint.typeface = face(style)
                paint.textSize = mark.size
                paint.color = mark.color
                val clip = mark.clipLeft != null && mark.clipTop != null && mark.clipRight != null && mark.clipBottom != null
                turned(canvas, mark.rotation, mark.pivotX, mark.pivotY) {
                    if (clip) {
                        canvas.save()
                        canvas.clipRect(mark.clipLeft!!, mark.clipTop!!, mark.clipRight!!, mark.clipBottom!!)
                    }
                    canvas.drawText(mark.text, mark.x, mark.baseline, paint)
                    if (clip) canvas.restore()
                }
            }
        }
    }

    private fun turned(canvas: Canvas, rotation: Float, pivotX: Float, pivotY: Float, block: () -> Unit) {
        if (rotation == 0f) {
            block()
            return
        }
        canvas.save()
        canvas.rotate(rotation, pivotX, pivotY)
        try {
            block()
        } finally {
            canvas.restore()
        }
    }
}
