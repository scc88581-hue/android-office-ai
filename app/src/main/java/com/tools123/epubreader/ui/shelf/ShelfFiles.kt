package com.tools123.epubreader.ui.shelf

import androidx.annotation.DrawableRes
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.db.withoutFoldedAiVersions
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.data.repo.BookTask
import com.tools123.epubreader.data.repo.Conversion
import java.io.File

enum class ShelfSort(val labelRes: Int) {
    RECENT(com.tools123.epubreader.R.string.sort_opened),
    MODIFIED(com.tools123.epubreader.R.string.sort_newest), MODIFIED_ASC(com.tools123.epubreader.R.string.sort_oldest),
    SIZE(com.tools123.epubreader.R.string.sort_largest), SIZE_ASC(com.tools123.epubreader.R.string.sort_smallest),
    NAME(com.tools123.epubreader.R.string.sort_az), NAME_DESC(com.tools123.epubreader.R.string.sort_za)
}

enum class ShelfFilter {
    RECENT, FAVORITES,
    ALL,
    EPUB,
    TXT,
    HTML,
    MARKDOWN,
    PDF,
    WORD,
    EXCEL,
    PPT,
}

data class LibraryEntry(
    val id: String,
    val title: String,
    val at: Long,
    val bytes: Long?,
    val coverPath: String?,
    val modified: Long = at,
    val book: BookEntity? = null,
)

object ShelfFiles {

    /** Creation of the library entry, independent of reading time and the imported copy's mtime. */
    fun recentlyAdded(rows: List<LibraryEntry>, now: Long): List<LibraryEntry> = rows.filter {
        val created = it.book?.addedAt ?: 0L
        created > 0L && created <= now && created > now - 24 * 60 * 60 * 1000L
    }.sortedWith(compareByDescending<LibraryEntry> { it.book?.addedAt ?: 0L }
        .thenBy { it.title.lowercase() })

    fun filterRows(rows: List<LibraryEntry>, filter: ShelfFilter?): List<LibraryEntry> =
        if (filter == null) rows else rows.filter {
            matches(it.book?.documentFormat, filter)
        }

    fun visible(
        books: List<BookEntity>,
        filter: ShelfFilter,
        sort: ShelfSort = ShelfSort.MODIFIED,
        hiddenLanguages: Set<String> = emptySet(),
    ): List<LibraryEntry> {
        // An AI version is folded into its source document's card; it only appears on its own
        // when the source is gone (deleted while the copy was kept).
        val rows = books.withoutFoldedAiVersions().filter {
            matches(it.documentFormat, filter) && !isTranslationExport(it.title, hiddenLanguages)
        }.map { book ->
            val file = File(book.filePath)
            LibraryEntry(
                id = book.id,
                title = book.title,
                at = if (book.lastOpenedAt > 0) book.lastOpenedAt else book.addedAt,
                bytes = file.takeIf { it.isFile }?.length(),
                coverPath = book.coverPath,
                modified = file.takeIf { it.isFile }?.lastModified() ?: book.addedAt,
                book = book,
            )
        }
        return when (sort) {
            ShelfSort.RECENT -> rows.sortedWith(compareByDescending<LibraryEntry> { it.at }.thenBy { it.title.lowercase() })
            ShelfSort.MODIFIED -> rows.sortedWith(
                compareByDescending<LibraryEntry> { it.modified }.thenBy { it.title.lowercase() },
            )
            ShelfSort.MODIFIED_ASC -> rows.sortedWith(compareBy<LibraryEntry> { it.modified }.thenBy { it.title.lowercase() })
            ShelfSort.NAME_DESC -> rows.sortedByDescending { it.title.lowercase() }
            ShelfSort.SIZE_ASC -> rows.sortedWith(compareBy<LibraryEntry> { it.bytes ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
            ShelfSort.NAME -> rows.sortedBy { it.title.lowercase() }
            ShelfSort.SIZE -> rows.sortedWith(
                compareByDescending<LibraryEntry> { it.bytes ?: -1L }.thenBy { it.title.lowercase() },
            )
        }
    }

    /**
     * A translated copy is saved as “title-language”, so a file whose title ends with a language this
     * app knows about is a translation and the shelf leaves it out. The list keeps the source file.
     */
    fun isTranslationExport(title: String, languages: Set<String>): Boolean {
        val clean = title.trim()
        val cut = clean.lastIndexOf('-')
        if (cut <= 0 || cut == clean.lastIndex) return false
        val tail = clean.substring(cut + 1).trim()
        return tail.isNotEmpty() && languages.any { it.equals(tail, ignoreCase = true) }
    }

    /** Every language a translated file could carry the name of. */
    fun translationLanguages(tasks: Collection<BookTask>, configured: String): Set<String> =
        (LanguageChoices.all.map { it.stored } + listOf(configured) + tasks.map { it.language })
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    /** Tasks of books the shelf still holds; a deleted book leaves its task behind in storage. */
    fun liveTasks(tasks: Collection<BookTask>, books: List<BookEntity>): List<BookTask> {
        val kept = books.mapTo(mutableSetOf()) { it.id }
        return tasks.filter { it.bookId in kept }
    }

    fun matches(format: BookFormat?, filter: ShelfFilter): Boolean = when (filter) {
        ShelfFilter.ALL, ShelfFilter.RECENT, ShelfFilter.FAVORITES -> format != null
        ShelfFilter.EPUB -> format?.isEbook == true
        ShelfFilter.TXT -> format in setOf(BookFormat.TXT, BookFormat.MARKDOWN, BookFormat.JSON)
        ShelfFilter.HTML -> format == BookFormat.HTML
        ShelfFilter.MARKDOWN -> format == BookFormat.MARKDOWN
        ShelfFilter.PDF -> format == BookFormat.PDF
        ShelfFilter.WORD -> format?.isWordDocument == true
        ShelfFilter.EXCEL -> (format == BookFormat.XLSX || format == BookFormat.CSV)
        ShelfFilter.PPT -> format == BookFormat.PPTX
    }

    fun editable(format: BookFormat?): Boolean = format in EDITABLE

    /**
     * The flat mark a cover or a sheet shows for a format. The shelf list itself uses the pictorial
     * `file_type_*` artwork; this is the one-colour fallback for a plate, so it follows the chrome set.
     */
    @DrawableRes
    fun coverIcon(format: BookFormat?): Int = when (format) {
        BookFormat.EPUB, BookFormat.MOBI, BookFormat.AZW3 -> Tools123Icons.bookFill
        BookFormat.ZIP -> Tools123Icons.compress
        BookFormat.TXT -> Tools123Icons.doc
        BookFormat.MARKDOWN -> Tools123Icons.markdown
        BookFormat.PDF -> Tools123Icons.docGrid
        BookFormat.DOC, BookFormat.DOCX -> Tools123Icons.notePage
        BookFormat.CSV, BookFormat.XLSX -> Tools123Icons.stats
        BookFormat.PPTX -> Tools123Icons.slides
        BookFormat.HTML -> Tools123Icons.htmlTag
        BookFormat.JSON -> Tools123Icons.code
        null -> Tools123Icons.emptyBox
    }

    fun conversions(format: BookFormat?): List<Conversion> = when (format) {
        BookFormat.DOCX -> listOf(Conversion.WORD_TO_PDF)
        BookFormat.PDF -> listOf(Conversion.PDF_TO_WORD, Conversion.PDF_TO_IMAGES, Conversion.PDF_TO_LONG_IMAGE)
        else -> emptyList()
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit += 1
        }
        val pattern = if (value < 10) "%.1f %s" else "%.0f %s"
        return String.format(java.util.Locale.US, pattern, value, units[unit])
    }

    private val EDITABLE = setOf(
        BookFormat.EPUB,
        BookFormat.TXT,
        BookFormat.MARKDOWN,
        BookFormat.PDF,
    )
}

/** Directories remain navigable while the current folder's files are filtered. */
internal fun matchesDeviceType(name: String, filter: ShelfFilter?): Boolean {
    if (filter == null) return true
    return ShelfFiles.matches(com.tools123.epubreader.data.document.BookFormats.fromFileName(name), filter)
}
