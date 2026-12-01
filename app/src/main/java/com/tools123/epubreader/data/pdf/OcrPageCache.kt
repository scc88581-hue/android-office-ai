package com.tools123.epubreader.data.pdf

import android.graphics.RectF
import com.tools123.epubreader.data.ocr.DocumentOcr.PdfLine
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** A page is committed only after its text and coordinates have reached disk. */
internal class OcrPageCache private constructor(private val directory: File) {
    private fun page(index: Int) = File(directory, "$index.json")

    fun pages(): List<Int> = directory.list().orEmpty()
        .filter { it.endsWith(".json") }.mapNotNull { it.removeSuffix(".json").toIntOrNull() }.sorted()

    fun read(index: Int): List<PdfLine>? {
        val file = page(index)
        if (!file.exists()) return null
        return try {
            val data = JSONArray(file.readText())
            List(data.length()) { i ->
                val row = data.getJSONArray(i)
                PdfLine(RectF(row.getDouble(0).toFloat(), row.getDouble(1).toFloat(),
                    row.getDouble(2).toFloat(), row.getDouble(3).toFloat()), row.getString(4))
            }
        } catch (_: org.json.JSONException) {
            null // Re-recognize a damaged page without losing other pages.
        }
    }

    fun save(index: Int, lines: List<PdfLine>) {
        val data = JSONArray()
        for ((r, text) in lines) data.put(JSONArray(listOf(r.left, r.top, r.right, r.bottom, text)))
        val pending = File(directory, "page.tmp")
        FileOutputStream(pending).use {
            it.write(data.toString().toByteArray())
            it.fd.sync()
        }
        Files.move(pending.toPath(), page(index).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        private val locks = Array(32) { Mutex() }

        suspend fun <T> use(root: File, source: File, remote: Boolean = false, taskId: String? = null, work: suspend (OcrPageCache) -> T): T {
            val digest = MessageDigest.getInstance("SHA-256")
            val job = currentCoroutineContext()
            source.inputStream().buffered().use { input ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    job.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            val bytes = digest.digest()
            val key = bytes.joinToString("") { "%02x".format(it) }
            return locks[bytes.first().toInt() and 31].withLock {
                val dir = File(root, if (remote) if (taskId == null) "pdf-ocr/server-v1/$key" else "pdf-ocr/server-v2/$key/$taskId" else "pdf-ocr/v1/$key")
                check(dir.isDirectory || dir.mkdirs())
                work(OcrPageCache(dir)).also { dir.deleteRecursively() }
            }
        }
    }
}
