package com.tools123.epubreader.data.pdf

import com.tools123.epubreader.R
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import com.tools123.epubreader.data.ocr.DocumentOcr
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.roundToInt

/** Rebuilds scanned text as visible PDF text and preserves the remaining artwork. */
internal object ChinesePdfOcr {
    suspend fun <T> write(context: Context, source: File, output: File, onPreview: (PdfOcrPreview) -> Unit, progress: (PdfProgress) -> Unit, publish: suspend (File) -> T): T {
        return OcrPageCache.use(context.noBackupFilesDir, source, false, null) { cache ->
            onPreview(PdfOcrPreview(source, cache))
            assemble(context, source, output, cache, progress)
            publish(output)
        }
    }

    private suspend fun assemble(context: Context, source: File, output: File, cache: OcrPageCache, progress: (PdfProgress) -> Unit) {
        val job = currentCoroutineContext()
        PDFBoxResourceLoader.init(context)
        PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            require(!doc.isEncrypted && doc.signatureDictionaries.isEmpty()) { "Signed or encrypted PDF" }
            val pages = PdfOcrPageIndex({ index ->
                job.ensureActive()
                progress(PdfProgress(R.string.pdf_stage_prepare, index, doc.numberOfPages))
            }, job::ensureActive)
            pages.getText(doc)
            var hasText = pages.textPages.isNotEmpty()
            val fonts by lazy { PdfOcrFonts(context, doc) }
            ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    check(doc.numberOfPages == renderer.pageCount)
                    val total = renderer.pageCount
                    val scanned = (0 until total).filter { it !in pages.textPages || pages.isMixed(it) }
                    val cached = scanned.filter { job.ensureActive(); cache.read(it) != null }.toSet()
                    var completed = total - scanned.size + cached.size
                    progress(PdfProgress(R.string.tools_pdf_chinese_ocr, completed, total))
                    suspend fun applyPage(index: Int, recognize: (suspend (Bitmap) -> List<DocumentOcr.PdfLine>)?) {
                        job.ensureActive()
                        renderer.openPage(index).use { page ->
                            val scale = 1600f / maxOf(page.width, page.height)
                            val bitmap = Bitmap.createBitmap((page.width * scale).roundToInt().coerceAtLeast(1),
                                (page.height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                            try {
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                pages.maskExisting(index, bitmap)
                                val lines = if (recognize == null) checkNotNull(cache.read(index)) else
                                    recognize(bitmap).also { cache.save(index, it) }
                                if (lines.isNotEmpty() && writeLines(doc, doc.getPage(index), fonts, lines, bitmap, pages.isMixed(index))) hasText = true
                            } finally { bitmap.recycle() }
                        }
                    }
                    val missing = scanned.filterNot(cached::contains)
                    suspend fun processMissing(recognize: suspend (Bitmap) -> List<DocumentOcr.PdfLine>) {
                        for (index in missing) {
                            applyPage(index, recognize)
                            progress(PdfProgress(R.string.tools_pdf_chinese_ocr, ++completed, total))
                        }
                    }
                    if (missing.isNotEmpty()) {
                        DocumentOcr(context, { bytes, size ->
                            if (size > 0) progress(PdfProgress(R.string.tools_model_downloading_note, bytes = bytes))
                        }, job::ensureActive).withPdfRecognizer { recognize -> processMissing { recognize(it) } }
                    }
                    val pending = cached.toList()
                    if (pending.isNotEmpty()) progress(PdfProgress(R.string.pdf_stage_assemble, 0, pending.size))
                    for ((n, index) in pending.withIndex()) {
                        applyPage(index, null)
                        progress(PdfProgress(R.string.pdf_stage_assemble, n + 1, pending.size))
                    }
                }
            }
            job.ensureActive()
            check(hasText) { context.getString(R.string.document_ocr_failed) }
            writePdfExport(output, R.string.pdf_stage_save, progress) { doc.save(it) }
        }
    }

    private data class Line(val box: RectF, val text: String, val runs: List<PdfOcrFonts.Run>?, val emWidth: Float)

    private fun writeLines(doc: PDDocument, page: PDPage, fonts: PdfOcrFonts, lines: List<DocumentOcr.PdfLine>,
                           bitmap: Bitmap, mixed: Boolean): Boolean {
        val planned = lines.mapNotNull { (bounds, text) ->
            if (text.isBlank() || !bounds.left.isFinite() || !bounds.top.isFinite() ||
                !bounds.right.isFinite() || !bounds.bottom.isFinite()) return@mapNotNull null
            val rect = RectF(bounds)
            if (!rect.intersect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())) return@mapNotNull null
            val runs = if (mixed) null else fonts.visibleRuns(text)
            val width = runs?.sumOf { (font, part) -> font.getStringWidth(part).toDouble() / 1000 }?.toFloat()
            if (runs != null && width != null && width > 0f && width.isFinite()) Line(rect, text, runs, width)
            else Line(rect, text, null, text.codePointCount(0, text.length).toFloat())
        }
        if (planned.isEmpty()) return false
        val box = page.cropBox
        val rotation = Math.floorMod(page.rotation, 360)
        val sideways = rotation == 90 || rotation == 270
        val viewWidth = if (sideways) box.height else box.width
        val viewHeight = if (sideways) box.width else box.height
        val sx = viewWidth / bitmap.width
        val sy = viewHeight / bitmap.height
        val toPage = when (rotation) {
            90 -> Matrix(0f, 1f, -1f, 0f, box.upperRightX, box.lowerLeftY)
            180 -> Matrix(-1f, 0f, 0f, -1f, box.upperRightX, box.upperRightY)
            270 -> Matrix(0f, -1f, 1f, 0f, box.lowerLeftX, box.upperRightY)
            else -> Matrix.getTranslateInstance(box.lowerLeftX, box.lowerLeftY)
        }
        val keepOriginal = mixed || planned.all { it.runs == null }
        val colors = IntArray(planned.size)
        if (!keepOriginal) {
            val canvas = Canvas(bitmap)
            val paint = Paint()
            // Detection bounds are already in rendered pixels. Expanding by half a line
            // can erase a table rule or an illustration outside the recognised line.
            val erase = planned.map { it.box }
            planned.indices.filter { planned[it].runs != null }.forEach { colors[it] = lineBackground(bitmap, erase[it]) }
            canvas.save()
            planned.indices.filter { planned[it].runs == null }.forEach { canvas.clipOutRect(erase[it]) }
            planned.forEachIndexed { index, line ->
                if (line.runs != null) {
                    paint.color = colors[index]
                    canvas.drawRect(erase[index], paint)
                }
            }
            canvas.restore()
            page.resources = PDResources()
        }
        val mode = if (keepOriginal) PDPageContentStream.AppendMode.APPEND else PDPageContentStream.AppendMode.OVERWRITE
        PDPageContentStream(doc, page, mode, true, keepOriginal).use { stream ->
            stream.transform(toPage)
            if (!keepOriginal) writeArtwork(doc, stream, bitmap, sx, sy)
            stream.beginText()
            planned.forEachIndexed { index, (rect, text, runs, width) ->
                val size = rect.height() * sy * 1.40f
                stream.setTextMatrix(Matrix(rect.width() * sx / (width * size), 0f, 0f, 1f,
                    rect.left * sx, viewHeight - rect.centerY() * sy - size * 0.35f))
                if (runs == null) {
                    stream.setRenderingMode(RenderingMode.NEITHER)
                    fonts.writeSearchText(stream, text, size)
                } else {
                    val color = colors[index]
                    val light = Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114
                    stream.setNonStrokingColor(if (light > 128000) 0f else 1f)
                    stream.setRenderingMode(RenderingMode.FILL)
                    for ((font, part) in runs) {
                        stream.setFont(font, size)
                        stream.showText(part)
                    }
                }
            }
            stream.endText()
        }
        return true
    }

    private fun lineBackground(bitmap: Bitmap, rect: RectF): Int {
        val samples = ArrayList<Int>(18)
        for (i in 0..8) {
            val x = (rect.left + rect.width() * i / 8).roundToInt().coerceIn(0, bitmap.width - 1)
            for (y in listOf(rect.top, rect.bottom)) {
                samples += bitmap.getPixel(x, y.roundToInt().coerceIn(0, bitmap.height - 1))
            }
        }
        return Color.rgb(samples.map(Color::red).sorted()[9], samples.map(Color::green).sorted()[9],
            samples.map(Color::blue).sorted()[9])
    }

    /** Keep diagrams, photos and unrecognised marks at their page coordinates. Skip blank paper. */
    private fun writeArtwork(doc: PDDocument, stream: PDPageContentStream, bitmap: Bitmap, sx: Float, sy: Float) {
        val width = bitmap.width
        val pixels = IntArray(width * 128)
        for (top in 0 until bitmap.height step 128) {
            val rows = minOf(128, bitmap.height - top)
            bitmap.getPixels(pixels, 0, width, 0, top, width, rows)
            var left = width
            var right = -1
            var firstRow = rows
            var lastRow = -1
            for (y in 0 until rows) for (x in 0 until width) {
                val c = pixels[y * width + x]
                if (Color.red(c) < 249 || Color.green(c) < 249 || Color.blue(c) < 249) {
                    left = minOf(left, x)
                    right = maxOf(right, x)
                    firstRow = minOf(firstRow, y)
                    lastRow = y
                }
            }
            if (right < left) continue
            val piece = Bitmap.createBitmap(bitmap, left, top + firstRow, right - left + 1, lastRow - firstRow + 1)
            try {
                val image = LosslessFactory.createFromImage(doc, piece)
                stream.drawImage(image, left * sx, (bitmap.height - top - lastRow - 1) * sy,
                    piece.width * sx, piece.height * sy)
            } finally {
                if (piece !== bitmap) piece.recycle()
            }
        }
    }
}
