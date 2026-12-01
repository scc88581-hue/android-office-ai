package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.withoutFoldedAiVersions
import com.tools123.epubreader.data.document.BookFormats
import com.tools123.epubreader.data.document.BookFormat

data class WebReadingTarget(val url: String, val title: String) {
    companion object {
        fun from(url: String, title: String): WebReadingTarget? = runCatching {
            val uri = java.net.URI(url)
            if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank()) null
            else WebReadingTarget(url, title.trim().ifBlank { uri.host })
        }.getOrNull()
    }
}

enum class ReadingSourceKind { BOOK, WEB, FILE, ARCHIVE }
data class ReadingSource(val kind: ReadingSourceKind, val target: String, val title: String, val opened: Long)

internal fun recentReading(books: List<BookEntity>, others: List<ReadingSource>, legacyClosed: String?): List<ReadingSource> =
    (books.withoutFoldedAiVersions().asSequence()
        .filter { supportedRecentFile(it.filePath, it.format) }
        .filter { it.lastOpenedAt > it.addedAt || it.id == legacyClosed }.map {
        ReadingSource(ReadingSourceKind.BOOK, it.id, it.title, it.lastOpenedAt)
    } + others.asSequence().filter { it.kind != ReadingSourceKind.FILE || supportedRecentFile(it.target, null) })
        .sortedByDescending { it.opened }
        .distinctBy { it.kind to if (it.kind == ReadingSourceKind.WEB) "" else it.target }.take(5).toList()

private fun supportedRecentFile(path: String, format: String?): Boolean =
    BookFormats.fromFileName(path) != null ||
        (!format.isNullOrBlank() && BookFormat.entries.any { it.storageExtension.equals(format, ignoreCase = true) })
