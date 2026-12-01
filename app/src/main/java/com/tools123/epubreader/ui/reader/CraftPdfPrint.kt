package com.tools123.epubreader.ui.reader

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.LayerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.util.Matrix
import com.tools123.epubreader.R
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The snapshot already includes printable annotations, form appearances and PDF print restrictions. */
internal class CraftPdfPrint private constructor(
    private val source: File, private val title: String, private val count: Int, private val failure: String,
) : PrintDocumentAdapter() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var attributes: PrintAttributes

    override fun onLayout(oldAttributes: PrintAttributes?, newAttributes: PrintAttributes, signal: CancellationSignal,
                          callback: LayoutResultCallback, extras: Bundle?) {
        attributes = newAttributes
        if (signal.isCanceled) callback.onLayoutCancelled()
        else callback.onLayoutFinished(PrintDocumentInfo.Builder(title).setPageCount(count)
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), oldAttributes != newAttributes)
    }

    override fun onWrite(pages: Array<out PageRange>, destination: ParcelFileDescriptor, signal: CancellationSignal,
                         callback: WriteResultCallback) {
        val settings = attributes
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ParcelFileDescriptor.AutoCloseOutputStream(destination).use { stream ->
                        signal.throwIfCanceled()
                        PDDocument.load(source, MemoryUsageSetting.setupTempFileOnly()).use { input ->
                            PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { output ->
                                val paper = requireNotNull(settings.mediaSize)
                                val w = paper.widthMils * .072f
                                val h = paper.heightMils * .072f
                                val margins = settings.minMargins ?: PrintAttributes.Margins.NO_MARGINS
                                val usableW = w - (margins.leftMils + margins.rightMils) * .072f
                                val usableH = h - (margins.topMils + margins.bottomMils) * .072f
                                require(usableW > 0 && usableH > 0)
                                val layers = LayerUtility(output)
                                val mono = settings.colorMode == PrintAttributes.COLOR_MODE_MONOCHROME
                                val renderer = if (mono) PdfRenderer(ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)) else null
                                try {
                                    for (index in 0 until count) {
                                        if (pages.none { index in it.start..it.end }) continue
                                        signal.throwIfCanceled()
                                        val box = input.getPage(index).cropBox
                                        val scale = min(usableW / box.width, usableH / box.height)
                                        val width = box.width * scale
                                        val height = box.height * scale
                                        val x = margins.leftMils * .072f + (usableW - width) / 2
                                        val y = margins.bottomMils * .072f + (usableH - height) / 2
                                        val page = PDPage(PDRectangle(w, h))
                                        output.addPage(page)
                                        PDPageContentStream(output, page).use { content ->
                                            if (renderer == null) {
                                                content.transform(Matrix(scale, 0f, 0f, scale, x, y))
                                                content.drawForm(layers.importPageAsForm(input, index))
                                            } else renderer.openPage(index).use { original ->
                                                val dpi = settings.resolution?.horizontalDpi ?: 300
                                                val factor = min(dpi.coerceIn(72, 300) / 72f, 3072f / maxOf(width, height))
                                                val bitmap = Bitmap.createBitmap((width * factor).roundToInt().coerceAtLeast(1),
                                                    (height * factor).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                                                try {
                                                    bitmap.eraseColor(Color.WHITE)
                                                    original.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                                    val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) }
                                                    // Apply the filter while copying into the grayscale image.
                                                    val gray = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                                                    try {
                                                        Canvas(gray).drawBitmap(bitmap, 0f, 0f, paint)
                                                        content.drawImage(LosslessFactory.createFromImage(output, gray), x, y, width, height)
                                                    } finally { gray.recycle() }
                                                } finally { bitmap.recycle() }
                                            }
                                        }
                                    }
                                } finally { renderer?.close() }
                                require(output.numberOfPages > 0)
                                signal.throwIfCanceled()
                                output.save(stream)
                            }
                        }
                    }
                }
                if (signal.isCanceled) callback.onWriteCancelled() else callback.onWriteFinished(pages)
            } catch (_: OperationCanceledException) { callback.onWriteCancelled() }
            catch (e: Exception) {
                if (signal.isCanceled) callback.onWriteCancelled() else {
                    Log.w("CraftPrint", "Writing print job failed", e)
                    callback.onWriteFailed(failure)
                }
            }
        }
    }

    override fun onFinish() {
        scope.cancel()
        source.delete()
        super.onFinish()
    }

    companion object {
        suspend fun start(activity: Activity, name: String, snapshot: JSONObject) {
            var owned: File? = null
            try {
                val pages = withContext(Dispatchers.IO) {
                    PDFBoxResourceLoader.init(activity.applicationContext)
                    val file = File.createTempFile("pdf-print-", ".pdf", activity.cacheDir)
                    owned = file
                    snapshot.withReplyInput { input -> file.outputStream().use { input.copyTo(it) } }
                    PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { it.numberOfPages }
                }
                require(pages > 0)
                val title = if (name.endsWith(".pdf", true)) name else "$name.pdf"
                val adapter = CraftPdfPrint(requireNotNull(owned), title, pages, activity.getString(R.string.ui_print_failed_try_again))
                activity.getSystemService(PrintManager::class.java).print(title, adapter, null)
                owned = null // The framework now owns the adapter and its snapshot.
            } finally { owned?.delete() }
        }
    }
}
