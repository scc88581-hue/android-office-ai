package com.tools123.epubreader.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.Base64
import com.tools123.epubreader.ui.reader.CraftEngine
import com.tools123.epubreader.ui.reader.CraftTools
import com.tools123.epubreader.ui.reader.withReplyInput
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

internal object CraftDocumentTools {
    suspend fun pdf(context: Context, files: List<File>, target: File, operation: String, params: JSONObject = JSONObject()) {
        CraftTools.write(CraftTools.pdf(context, files, operation, params), target)
    }

    suspend fun text(context: Context, source: File): String = CraftTools.pdf(context, listOf(source), "text").getString("text")

    suspend fun count(context: Context, source: File): Int = CraftTools.pdf(context, listOf(source), "info").getInt("pages")

    suspend fun watermark(context: Context, source: File, target: File, text: String) {
        require(text.isNotBlank() && text.length <= 200) { "水印请输入 1–200 个字符" }
        val params = JSONObject().put("text", text)
        if (text.any { it.code > 255 }) {
            val bytes = withContext(Dispatchers.IO) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY; textSize = 64f }
                val width = (paint.measureText(text) + 24).roundToInt().coerceIn(1, 4096)
                val bitmap = Bitmap.createBitmap(width, 100, Bitmap.Config.ARGB_8888)
                try {
                    if (paint.measureText(text) > width - 24) paint.textSize *= (width - 24) / paint.measureText(text)
                    Canvas(bitmap).drawText(text, 12f, 72f, paint)
                    java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                } finally { bitmap.recycle() }
            }
            params.put("image", JSONObject().put("base64", Base64.encodeToString(bytes, Base64.NO_WRAP)))
        }
        pdf(context, listOf(source), target, "watermark", params)
    }

    suspend fun images(context: Context, pages: List<ImagePdfPage>, target: File) {
        val temporary = mutableListOf<File>()
        try {
            val files = withContext(Dispatchers.IO) {
                pages.map { page -> when (page) {
                    is ImagePdfPage.Local -> page.file
                    is ImagePdfPage.Content -> File.createTempFile("craft-image-", ".png", context.cacheDir).also { file ->
                        temporary += file
                        val bitmap = decodePdfImage { context.contentResolver.openInputStream(page.uri) }
                            ?: error("图片无法读取")
                        try { file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
                        finally { bitmap.recycle() }
                    }
                } }
            }
            pdf(context, files, target, "images")
        } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { temporary.forEach { it.delete() } } }
    }

    suspend fun sign(context: Context, source: File, target: File, marks: List<PdfStamp.Mark>) {
        val list = JSONArray()
        marks.forEach { mark -> list.put(JSONObject().put("page", mark.page).put("left", mark.left).put("bottom", mark.bottom)
            .put("width", mark.width).put("height", mark.height).put("base64", Base64.encodeToString(mark.png, Base64.NO_WRAP))) }
        pdf(context, listOf(source), target, "sign", JSONObject().put("marks", list))
    }

    suspend fun pageImages(context: Context, source: File, target: File, long: Boolean, dpi: Int = 144) = withContext(Dispatchers.IO) {
        val directory = requireNotNull(target.absoluteFile.parentFile)
        directory.mkdirs()
        val pending = File.createTempFile(".pdf-export-", ".part", directory)
        try {
            renderPages(context, source, pending, long, dpi)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            java.nio.file.Files.move(pending.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            Unit
        } finally {
            pending.delete()
        }
    }

    private suspend fun renderPages(context: Context, source: File, target: File, long: Boolean, dpi: Int) = CraftTools.use(context, CraftEngine.PDF) { active ->
        val info = CraftTools.request(active, listOf(source), "info")
        val count = info.getInt("pages")
        require(count > 0) { "PDF 没有页面" }
        if (!long) {
            withContext(Dispatchers.IO) { target.parentFile?.mkdirs() }
            val zip = withContext(Dispatchers.IO) { ZipOutputStream(target.outputStream()) }
            try {
                for (page in 0 until count) {
                    val result = CraftTools.request(active, listOf(source), "render", JSONObject().put("page", page).put("dpi", dpi))
                    withContext(Dispatchers.IO) {
                        zip.putNextEntry(ZipEntry("page-%03d.png".format(page + 1)))
                        result.withReplyInput { input -> input.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            } finally { withContext(Dispatchers.IO) { zip.close() } }
        } else {
            val sizes = info.getJSONArray("sizes")
            val heights = (0 until count).map { i -> sizes.getJSONArray(i).let { it.getDouble(1) / it.getDouble(0).coerceAtLeast(1.0) * 1400 } }
            val scale = minOf(1.0, 16000.0 / heights.sum().coerceAtLeast(1.0))
            val width = (1400 * scale).roundToInt().coerceAtLeast(1)
            require(width >= 720) { context.getString(com.tools123.epubreader.R.string.long_image_too_narrow) }
            val slices = heights.map { (it * scale).roundToInt().coerceAtLeast(1) }
            require(slices.sum() <= 18000) { "页数太多，请使用 PDF 转图片" }
            val bitmap = withContext(Dispatchers.IO) { Bitmap.createBitmap(width, slices.sum(), Bitmap.Config.ARGB_8888) }
            try {
                val canvas = Canvas(bitmap).apply { drawColor(Color.WHITE) }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                var y = 0f
                for (page in 0 until count) {
                    val result = CraftTools.request(active, listOf(source), "render", JSONObject().put("page", page).put("width", width))
                    withContext(Dispatchers.IO) {
                        val slice = result.withReplyInput { input -> BitmapFactory.decodeStream(input) } ?: error("页面渲染失败")
                        try { canvas.drawBitmap(slice, null, RectF(0f, y, width.toFloat(), y + slices[page]), paint) }
                        finally { slice.recycle() }
                    }
                    y += slices[page]
                }
                withContext(Dispatchers.IO) { target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) } }
            } finally { bitmap.recycle() }
        }
    }
}
