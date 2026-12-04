package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.withoutFoldedAiVersions
import com.tools123.epubreader.data.document.BookFormats
import com.tools123.epubreader.data.document.BookFormat
import org.json.JSONArray

enum class ReadingSourceKind { BOOK, FILE, ARCHIVE }
data class ReadingSource(val kind: ReadingSourceKind, val target: String, val title: String, val opened: Long)

internal fun readRecentSources(saved: String?): List<ReadingSource> {
    if (saved == null) return emptyList()
    val rows = runCatching { JSONArray(saved) }.getOrNull() ?: return emptyList()
    return (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        // Older versions mixed WEB rows with local documents in this array.
        val kind = ReadingSourceKind.entries.find { it.name == row.optString("kind") } ?: return@mapNotNull null
        val target = row.optString("target").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        ReadingSource(kind, target, row.optString("title", target), row.optLong("opened"))
    }
}

internal fun recentReading(books: List<BookEntity>, others: List<ReadingSource>, legacyClosed: String?): List<ReadingSource> =
    (books.withoutFoldedAiVersions().asSequence()
        .filter { supportedRecentFile(it.filePath, it.format) }
        .filter { it.lastOpenedAt > it.addedAt || it.id == legacyClosed }.map {
        ReadingSource(ReadingSourceKind.BOOK, it.id, it.title, it.lastOpenedAt)
    } + others.asSequence().filter { it.kind != ReadingSourceKind.FILE || supportedRecentFile(it.target, null) })
        .sortedByDescending { it.opened }
        .distinctBy { it.kind to it.target }.take(5).toList()

private fun supportedRecentFile(path: String, format: String?): Boolean =
    BookFormats.fromFileName(path) != null ||
        (!format.isNullOrBlank() && BookFormat.entries.any { it.storageExtension.equals(format, ignoreCase = true) })
