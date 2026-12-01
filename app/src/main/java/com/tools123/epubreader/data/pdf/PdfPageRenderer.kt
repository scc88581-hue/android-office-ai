package com.tools123.epubreader.data.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PdfPointSize(val width: Int, val height: Int)

class PdfPageRenderer {

    fun pageCount(pdf: File): Int? {
        if (!pdf.isFile) return null
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            descriptor = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(descriptor)
            renderer.pageCount
        } catch (e: Exception) {
            null
        } finally {
            runCatching { renderer?.close() }
            runCatching { descriptor?.close() }
        }
    }

    fun pageSizes(pdf: File): List<PdfPointSize>? {
        if (!pdf.isFile) return null
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            descriptor = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(descriptor)
            (0 until renderer.pageCount).map { index ->
                val page = renderer.openPage(index)
                try {
                    PdfPointSize(page.width, page.height)
                } finally {
                    page.close()
                }
            }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { renderer?.close() }
            runCatching { descriptor?.close() }
        }
    }

    fun renderBitmap(pdf: File, pageNumber: Int, maxDimension: Int): Bitmap? {
        if (!pdf.isFile || pageNumber < 1 || maxDimension < 64) return null
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        var page: PdfRenderer.Page? = null
        return try {
            descriptor = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(descriptor)
            if (pageNumber > renderer.pageCount) return null
            page = renderer.openPage(pageNumber - 1)
            val longest = max(page.width, page.height)
            val scale = if (longest <= 0) 1f else min(maxDimension.toFloat() / longest, 4f)
            val width = max(1, (page.width * scale).roundToInt())
            val height = max(1, (page.height * scale).roundToInt())
            val drawn = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            drawn.eraseColor(Color.WHITE)
            page.render(drawn, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            drawn
        } catch (e: Exception) {
            null
        } finally {
            runCatching { page?.close() }
            runCatching { renderer?.close() }
            runCatching { descriptor?.close() }
        }
    }

    fun render(pdf: File, pageNumber: Int, maxDimension: Int, quality: Int = 82): ByteArray? {
        val drawn = renderBitmap(pdf, pageNumber, maxDimension) ?: return null
        return try {
            val out = ByteArrayOutputStream()
            drawn.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray()
        } catch (e: Exception) {
            null
        } finally {
            drawn.recycle()
        }
    }
}
