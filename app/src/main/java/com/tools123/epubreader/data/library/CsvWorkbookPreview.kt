package com.tools123.epubreader.data.library

import com.tools123.epubreader.data.document.OfficeWriters
import com.tools123.epubreader.data.document.SourceTextCodec
import java.io.File

internal class CsvPreviewLimitExceeded : IllegalArgumentException("CSV exceeds the preview limit")

internal object CsvWorkbookPreview {
    private val active = mutableSetOf<File>()

    private fun directory(cache: File) = File(cache, "csv-previews")

    @Synchronized fun cleanOrphans(cache: File) {
        directory(cache).listFiles()?.filter { it !in active && it.isFile && it.extension == "xlsx" }?.forEach { it.delete() }
    }

    @Synchronized private fun reserve(cache: File): File {
        val dir = directory(cache)
        check(dir.isDirectory || dir.mkdirs())
        return File.createTempFile("preview-", ".xlsx", dir).also { active.add(it) }
    }

    fun checkSize(source: File) {
        if (source.length() > 8_000_000) throw CsvPreviewLimitExceeded()
    }

    fun create(cache: File, source: File): File {
        checkSize(source)
        val text = SourceTextCodec.decode(source.readBytes(), allowDeclaration = false)
        val rows = ConversionDocuments.parseDelimited(text, ',', maxCells = 200_000)
        val output = reserve(cache)
        try {
            OfficeWriters.writeXlsx(output, rows)
            return output
        } catch (e: Throwable) {
            release(output)
            throw e
        }
    }

    @Synchronized fun release(file: File) {
        if (active.remove(file)) file.delete()
    }
}
