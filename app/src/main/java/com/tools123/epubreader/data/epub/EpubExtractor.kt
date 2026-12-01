package com.tools123.epubreader.data.epub

import com.tools123.epubreader.R
import com.tools123.epubreader.core.text
import java.io.File
import java.util.zip.ZipInputStream

object EpubExtractor {

    private const val MAX_ENTRIES = 20000
    private const val MAX_TOTAL_BYTES = 400L * 1024 * 1024

    fun extract(epub: File, destDir: File) {
        val sourcePath = epub.canonicalFile.toPath()
        if (sourcePath.startsWith(destDir.canonicalFile.toPath())) {
            throw EpubException(text(R.string.error_epub_inside_target, epub.name))
        }
        destDir.deleteRecursively()
        destDir.mkdirs()
        val rootPath = destDir.canonicalFile.toPath()
        try {
            ZipInputStream(epub.inputStream().buffered()).use { zip ->
                var entry = zip.nextEntry
                var count = 0
                var totalBytes = 0L
                while (entry != null) {
                    count++
                    if (count > MAX_ENTRIES) throw EpubException(text(R.string.error_epub_too_many_entries))
                    val name = entry.name.replace('\\', '/')
                    if (!entry.isDirectory && name.isNotBlank() && !name.startsWith("__MACOSX")) {
                        if (name.startsWith("/") || (name.length > 1 && name[1] == ':')) {
                            throw EpubException(text(R.string.error_epub_bad_path, name))
                        }
                        val target = File(destDir, name).canonicalFile
                        if (!target.toPath().startsWith(rootPath)) {
                            throw EpubException(text(R.string.error_epub_bad_path, name))
                        }
                        target.parentFile?.mkdirs()
                        target.outputStream().use { out ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val read = zip.read(buffer)
                                if (read < 0) break
                                totalBytes += read
                                if (totalBytes > MAX_TOTAL_BYTES) {
                                    throw EpubException(text(R.string.error_epub_zip_bomb))
                                }
                                out.write(buffer, 0, read)
                            }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        } catch (e: EpubException) {
            destDir.deleteRecursively()
            throw e
        } catch (e: Exception) {
            destDir.deleteRecursively()
            throw EpubException(text(R.string.error_epub_extract, e.message.orEmpty()))
        }
    }
}
