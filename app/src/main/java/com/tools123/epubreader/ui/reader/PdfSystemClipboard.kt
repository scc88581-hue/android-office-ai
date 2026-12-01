package com.tools123.epubreader.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File

internal object PdfSystemClipboard {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private const val MAX_PIXELS = 16_000_000L

    fun request(context: Context, action: String, data: String): String? {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        return when (action) {
            "writeText" -> {
                require(data.isNotEmpty())
                clipboard.setPrimaryClip(ClipData.newPlainText("PDF", data))
                "ok"
            }
            "hasImage" -> {
                val description = clipboard.primaryClipDescription
                if (description != null && (description.hasMimeType("image/*") || description.hasMimeType("text/uri-list"))) "yes" else "no"
            }
            "writeImage" -> {
                require(data.length <= 4 * ((MAX_BYTES + 2) / 3))
                val bytes = Base64.decode(data, Base64.NO_WRAP)
                require(bytes.size in 1..MAX_BYTES)
                val ext = when (imageInfo(bytes).outMimeType) {
                    "image/jpeg" -> ".jpg"
                    "image/png" -> ".png"
                    else -> return null
                }
                val dir = File(context.cacheDir, "pdf-clipboard").apply { mkdirs() }
                val file = File.createTempFile("image-", ext, dir)
                try {
                    file.writeBytes(bytes)
                    val resolver = context.contentResolver
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                    clipboard.setPrimaryClip(ClipData.newUri(resolver, "PDF", uri))
                } catch (e: Exception) {
                    file.delete()
                    throw e
                }
                val expired = System.currentTimeMillis() - 86_400_000
                dir.listFiles()?.filter { it != file && it.lastModified() < expired }?.forEach { it.delete() }
                "ok"
            }
            "readText" -> clipboard.primaryClip?.let { clip ->
                (0 until clip.itemCount).firstNotNullOfOrNull { clip.getItemAt(it).text }?.toString()
            }
            "readImage" -> (clipboard.primaryClip?.let { clip -> (0 until clip.itemCount).firstNotNullOfOrNull { readItem(context, clip, it) as? Payload.Picture } })?.let {
                Base64.encodeToString(it.bytes, Base64.NO_WRAP)
            }
            else -> null
        }
    }

    sealed interface Payload {
        data class Picture(val bytes: ByteArray) : Payload
        data class Text(val value: String) : Payload
    }

    fun mayPaste(description: android.content.ClipDescription?) = description != null &&
        (description.hasMimeType("image/*") || description.hasMimeType("text/*") || description.hasMimeType("application/octet-stream") || description.hasMimeType("application/vnd.adobe.xfdf"))

    fun readAll(context: Context, clip: ClipData): List<Payload> {
        require(clip.itemCount in 1..1000)
        var total = 0L
        return List(clip.itemCount) { index ->
            val item = requireNotNull(readItem(context, clip, index)) { "Unsupported clipboard item" }
            total += when (item) {
                is Payload.Picture -> item.bytes.size.toLong()
                is Payload.Text -> item.value.length * 2L
            }
            require(total <= 64L * 1024 * 1024) { "Clipboard selection exceeds 64 MiB" }
            item
        }
    }

    private fun readItem(context: Context, clip: ClipData, index: Int): Payload? {
        val item = clip.getItemAt(index)
        val uri = item.uri
        if (uri?.scheme == "content") {
            if (clip.description.hasMimeType("application/vnd.adobe.xfdf")) {
                val xfdf = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                        val buffer = CharArray(8192)
                        buildString {
                            while (true) {
                                val n = reader.read(buffer)
                                if (n < 0) break
                                require(length + n <= 1024 * 1024)
                                append(buffer, 0, n)
                            }
                        }
                    }
                }.getOrNull()
                if (xfdf != null && xfdf.take(400).contains("<xfdf") && xfdf.contains("<annots")) return Payload.Text(xfdf)
            }
            val bytes = runCatching { imageBytes(context, uri) }.getOrNull()
            if (bytes != null) return Payload.Picture(bytes)
        }
        val value = item.text?.toString()?.takeIf { it.isNotEmpty() }
            ?: item.htmlText?.let { android.text.Html.fromHtml(it, android.text.Html.FROM_HTML_MODE_COMPACT).toString() }
            ?: uri?.takeIf { it.scheme == "https" || it.scheme == "http" }?.toString()
        return value?.takeIf { it.isNotEmpty() }?.let { Payload.Text(it) }
    }

    fun imageBytes(context: Context, uri: android.net.Uri): ByteArray? {
        if (uri.scheme != "content") return null
        val resolver = context.contentResolver
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(32 * 1024)
            val out = ByteArrayOutputStream()
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(count <= MAX_BYTES - out.size())
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        } ?: return null
        val info = imageInfo(bytes)
        require(info.outWidth.toLong() * info.outHeight <= MAX_PIXELS)
        val encoded = when (info.outMimeType) {
            "image/png", "image/jpeg" -> bytes
            else -> {
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
                try {
                    val out = ByteArrayOutputStream()
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) || out.size() > MAX_BYTES) return null
                    out.toByteArray()
                } finally { bitmap.recycle() }
            }
        }
        return encoded
    }

    private fun imageInfo(bytes: ByteArray) = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
        require(outWidth > 0 && outHeight > 0)
    }
}
