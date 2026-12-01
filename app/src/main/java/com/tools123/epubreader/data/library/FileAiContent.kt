package com.tools123.epubreader.data.library

import com.tools123.epubreader.data.document.SourceTextCodec
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

data class FileAiSnapshot(val text: String, val fingerprint: String, val editable: Boolean)

object FileAiContent {
    val textExtensions = setOf("txt", "text", "md", "markdown", "json", "csv", "tsv", "log")
    const val MAX_BYTES = 12 * 1024 * 1024
    const val MAX_CHARS = 40_000
    fun bytes(file: File): ByteArray {
        require(file.isFile) { "文件不存在或不可读取" }
        require(file.length() <= MAX_BYTES) { "当前 AI 文件处理支持不超过 12 MB 的文件" }
        val bytes = file.inputStream().use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (output.size() <= MAX_BYTES) {
                val count = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES + 1 - output.size()))
                if (count < 0) break
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        require(bytes.size <= MAX_BYTES) { "文件过大" }
        return bytes
    }
    fun fingerprint(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    fun text(file: File, bytes: ByteArray): FileAiSnapshot {
        require(file.extension.lowercase() in textExtensions) { "暂不支持此文件类型的文本编辑" }
        val text = SourceTextCodec.decode(bytes)
        require(!text.contains('\u0000')) { "文件包含二进制内容，不能作为文本处理" }
        validateLength(text)
        return FileAiSnapshot(text, fingerprint(bytes), true)
    }
    fun validateLength(text: String) {
        require(text.isNotBlank()) { "文件中没有可提取的文字" }
        require(text.length <= MAX_CHARS) { "文件正文超过 40,000 字符，请拆分后处理；未发送任何文件内容" }
    }
    fun validateOfficeArchive(file: File) {
        java.util.zip.ZipFile(file).use { zip ->
            val entries = zip.entries()
            val buffer = ByteArray(8192)
            var total = 0L
            var count = 0
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                require(++count <= 4096) { "Office 文件条目过多，暂不支持处理" }
                if (entry.isDirectory) continue
                require(entry.size <= 16L * 1024 * 1024) { "Office 文件中的单项内容过大" }
                var size = 0L
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        size += read; total += read
                        require(size <= 16L * 1024 * 1024 && total <= 64L * 1024 * 1024) { "Office 文件解压后过大，暂不支持处理" }
                    }
                }
            }
        }
    }
    fun saveCopy(original: File, snapshot: FileAiSnapshot, answer: String): File {
        require(snapshot.editable) { "此文件不支持文本回写" }
        require(fingerprint(bytes(original)) == snapshot.fingerprint) { "原文件已改变，请重新读取后生成修改" }
        require(answer.isNotBlank() && answer.length <= MAX_CHARS * 2) { "修改结果为空或过长" }
        if (original.extension.equals("json", true)) Json.parseToJsonElement(answer)
        val copy = File.createTempFile(original.nameWithoutExtension.take(50).padEnd(3, '_') + "-AI-", ".${original.extension}", original.parentFile)
        try { copy.writeText(answer, Charsets.UTF_8) } catch (e: Exception) { copy.delete(); throw e }
        return copy
    }
}
