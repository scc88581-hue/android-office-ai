package com.tools123.epubreader.ui.reader

import android.content.Context
import android.graphics.fonts.Font
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.WebResourceResponse
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest

internal object ReaderFonts {
    private val fontId = Regex("[0-9a-f]{64}\\.(ttf|otf)")
    fun validId(id: String) = fontId.matches(id)
    private fun directory(context: Context) = File(context.filesDir, "reader-fonts")
    private fun labels(context: Context) = context.getSharedPreferences("reader-font-labels", Context.MODE_PRIVATE)

    fun list(context: Context): Map<String, String> = labels(context).all.entries
        .filter { validId(it.key) && File(directory(context), it.key).isFile }
        .sortedBy { it.value.toString().lowercase() }
        .associate { it.key to it.value.toString() }

    fun import(context: Context, uri: Uri): String {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }.orEmpty()
        val folder = directory(context).apply { mkdirs() }
        val temp = File.createTempFile("import-", ".tmp", folder)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            DigestInputStream(requireNotNull(resolver.openInputStream(uri)), digest).use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            val signature = temp.inputStream().use { java.io.DataInputStream(it).readInt() }
            val extension = when (signature) {
                0x00010000, 0x74727565 -> "ttf"
                0x4f54544f -> "otf"
                else -> error("请选择 TTF 或 OTF 字体文件")
            }
            Font.Builder(temp).build()
            val id = digest.digest().joinToString("") { "%02x".format(it) } + "." + extension
            val target = File(folder, id)
            if (!target.exists()) java.nio.file.Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            labels(context).edit().putString(id, name.substringBeforeLast('.').ifBlank { "自定义字体" }).apply()
            return id
        } finally { temp.delete() }
    }

    fun remove(context: Context, id: String) {
        require(validId(id))
        val file = File(directory(context), id)
        check(!file.exists() || file.delete())
        labels(context).edit().remove(id).apply()
    }

    fun response(context: Context, id: String): WebResourceResponse? {
        if (!validId(id)) return null
        val file = File(directory(context), id)
        if (!file.isFile) return null
        return WebResourceResponse("font/" + id.substringAfterLast('.'), null, 200, "OK",
            mapOf("Access-Control-Allow-Origin" to "*"), file.inputStream())
    }
}
