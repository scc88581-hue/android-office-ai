package com.tools123.epubreader.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.tools123.epubreader.data.document.BookFormat

@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val id: String,
    val title: String,
    val author: String?,
    val language: String?,
    val coverPath: String?,
    val filePath: String,
    val chapterCount: Int,
    val addedAt: Long,
    val lastOpenedAt: Long,
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
    @ColumnInfo(defaultValue = "epub") val format: String = "epub",
    /** For an AI version, the id of the document it was rebuilt from; null for a source document. */
    val originId: String? = null,
)

val BookEntity.documentFormat: BookFormat?
    get() = BookFormat.entries.firstOrNull { it.name.equals(format, ignoreCase = true) }

/**
 * Folds AI versions into the document they were rebuilt from. A copy whose source is gone
 * (e.g. the source was deleted and the copy kept) still counts as a document of its own.
 */
fun List<BookEntity>.withoutFoldedAiVersions(): List<BookEntity> {
    val origins = mapTo(HashSet()) { it.id }
    return filterNot { it.originId != null && it.originId in origins }
}

@Entity(tableName = "chapters", indices = [Index(value = ["bookId", "href"], unique = true)])
data class ChapterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: String,
    val href: String,
    val spineIndex: Int,
    val title: String,
    val tocLevel: Int,
    val plainText: String,
    val hasError: Boolean = false,
)

@Entity(tableName = "progress")
data class ProgressEntity(
    @PrimaryKey val bookId: String,
    val chapterHref: String,
    val scrollRatio: Float,
    val updatedAt: Long,
)

@Entity(
    tableName = "translations",
    indices = [Index(value = ["bookId", "chapterHref", "pid", "targetLang", "model", "srcHash"], unique = true)],
)
data class TranslationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: String,
    val chapterHref: String,
    val pid: String,
    val targetLang: String,
    val model: String,
    val srcHash: String,
    val text: String,
    val createdAt: Long,
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
)

@Entity(
    tableName = "glossary",
    indices = [Index(value = ["bookId", "targetLang", "source"], unique = true)],
)
data class GlossaryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: String,
    val targetLang: String,
    val source: String,
    val target: String,
    @ColumnInfo(defaultValue = "0") val manual: Boolean = false,
    @ColumnInfo(defaultValue = "1") val seen: Int = 1,
    val updatedAt: Long,
)

@Entity(tableName = "annotations")
data class AnnotationEntity(
    @PrimaryKey val id: String,
    val bookId: String,
    val chapterHref: String,
    val startPid: String?,
    val startOffset: Int,
    val endPid: String?,
    val endOffset: Int,
    val selectedText: String,
    val note: String,
    val color: Int,
    val isBookmark: Boolean,
    val createdAt: Long,
    val bookmarkPosition: String? = null,
)
