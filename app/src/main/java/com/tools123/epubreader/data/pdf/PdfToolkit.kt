package com.tools123.epubreader.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

class PdfToolException(val reason: Reason) : RuntimeException() {
    enum class Reason {
        BAD_PASSWORD,
        ALREADY_LOCKED,
        NOT_LOCKED,
        WATERMARK_EMPTY,
        SIGN_EMPTY,
    }
}

object PdfToolkit {

    fun pageCount(context: Context, pdf: File): Int {
        if (!pdf.isFile) return 0
        init(context)
        return PDDocument.load(pdf).use { it.numberOfPages }
    }

    fun merge(context: Context, sources: List<File>, target: File) {
        init(context)
        val opened = mutableListOf<PDDocument>()
        val out = PDDocument()
        try {
            for (source in sources) {
                val document = PDDocument.load(source)
                opened += document
                for (index in 0 until document.numberOfPages) {
                    out.importPage(document.getPage(index))
                }
            }
            write(out, target)
        } finally {
            runCatching { out.close() }
            opened.forEach { runCatching { it.close() } }
        }
    }

    fun extract(context: Context, source: File, pages: List<Int>, target: File) {
        init(context)
        PDDocument.load(source).use { document ->
            val out = PDDocument()
            try {
                for (page in pages) {
                    out.importPage(document.getPage(page - 1))
                }
                write(out, target)
            } finally {
                out.close()
            }
        }
    }

    fun rotateAll(context: Context, source: File, target: File) {
        init(context)
        PDDocument.load(source).use { document ->
            for (index in 0 until document.numberOfPages) {
                val page = document.getPage(index)
                page.rotation = (page.rotation + 90) % 360
            }
            write(document, target)
        }
    }

    fun encrypt(context: Context, source: File, password: String, target: File) {
        init(context)
        open(source, password = null).use { document ->
            if (document.isEncrypted) throw PdfToolException(PdfToolException.Reason.ALREADY_LOCKED)
            protect(document, password)
            write(document, target)
        }
    }

    fun decrypt(context: Context, source: File, password: String, target: File) {
        init(context)
        open(source, password).use { document ->
            if (!document.isEncrypted) throw PdfToolException(PdfToolException.Reason.NOT_LOCKED)
            removeProtection(document)
            write(document, target)
        }
    }

    fun watermark(context: Context, source: File, text: String, target: File) {
        init(context)
        open(source, password = null).use { document ->
            val trimmed = text.trim()
            if (trimmed.isEmpty()) {
                val present = (0 until document.numberOfPages).any { hasWatermark(document.getPage(it)) }
                if (!present) throw PdfToolException(PdfToolException.Reason.WATERMARK_EMPTY)
            }
            val cache = HashMap<String, PDImageXObject>()
            for (index in 0 until document.numberOfPages) {
                val page = document.getPage(index)
                val box = page.cropBox
                val key = "${box.width.roundToInt()}x${box.height.roundToInt()}|$trimmed"
                val image = cache.getOrPut(key) {
                    val bitmap = raster(trimmed, box.width, box.height)
                    try {
                        LosslessFactory.createFromImage(document, bitmap)
                    } finally {
                        bitmap.recycle()
                    }
                }
                val already = hasWatermark(page)
                putNamed(page, image)
                if (!already) appendDraw(document, page)
            }
            write(document, target)
        }
    }

    fun protect(document: PDDocument, password: String) {
        val access = AccessPermission().apply {
            setCanPrint(true)
            setCanModify(true)
            setCanExtractContent(true)
            setCanModifyAnnotations(true)
            setCanFillInForm(true)
            setCanExtractForAccessibility(true)
            setCanAssembleDocument(true)
            setCanPrintDegraded(true)
        }
        val policy = StandardProtectionPolicy(password, password, access)
        policy.encryptionKeyLength = 256
        policy.setPreferAES(true)
        document.protect(policy)
    }

    fun removeProtection(document: PDDocument) {
        document.isAllSecurityToBeRemoved = true
    }

    private fun open(source: File, password: String?): PDDocument = try {
        if (password.isNullOrEmpty()) PDDocument.load(source) else PDDocument.load(source, password)
    } catch (e: InvalidPasswordException) {
        throw PdfToolException(
            if (password.isNullOrEmpty()) PdfToolException.Reason.ALREADY_LOCKED
            else PdfToolException.Reason.BAD_PASSWORD,
        )
    }

    private fun hasWatermark(page: PDPage): Boolean {
        val xobjects = page.resources?.cosObject?.getCOSDictionary(COSName.XOBJECT) ?: return false
        return xobjects.containsKey(MARK)
    }

    private fun putNamed(page: PDPage, image: PDImageXObject) {
        val resources = page.resources ?: PDResources().also { page.resources = it }
        val xobjects = resources.cosObject.getCOSDictionary(COSName.XOBJECT) ?: COSDictionary().also {
            resources.cosObject.setItem(COSName.XOBJECT, it)
        }
        xobjects.setItem(MARK, image.cosObject)
    }

    private fun appendDraw(document: PDDocument, page: PDPage) {
        val box = page.cropBox
        val command = "q\n${fmt(box.width)} 0 0 ${fmt(box.height)} ${fmt(box.lowerLeftX)} ${fmt(box.lowerLeftY)} cm\n/EpubWm Do\nQ\n"
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
            stream.appendRawCommands(command)
        }
    }

    private fun raster(text: String, widthPt: Float, heightPt: Float): Bitmap {
        if (text.isEmpty()) return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val longSide = max(widthPt, heightPt).coerceAtLeast(1f)
        val scale = (1200f / longSide).coerceIn(0.8f, 3f)
        val width = (widthPt * scale).roundToInt().coerceIn(1, 1600)
        val height = (heightPt * scale).roundToInt().coerceIn(1, 2400)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(72, 90, 90, 90)
            textSize = (width / 14f).coerceIn(28f, 96f)
            textAlign = Paint.Align.CENTER
        }
        canvas.save()
        canvas.rotate(-32f, width / 2f, height / 2f)
        val step = paint.textSize * 2.6f
        var y = -height.toFloat()
        while (y < height * 2f) {
            canvas.drawText(text, width / 2f, y, paint)
            y += step
        }
        canvas.restore()
        return bitmap
    }

    private fun fmt(value: Float): String = String.format(Locale.US, "%.3f", value)

    private fun init(context: Context) {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    private fun write(document: PDDocument, target: File) {
        target.parentFile?.mkdirs()
        document.save(target)
    }

    private val MARK = COSName.getPDFName("EpubWm")
}
