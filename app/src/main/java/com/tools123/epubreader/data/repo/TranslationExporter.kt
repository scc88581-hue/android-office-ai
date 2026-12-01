package com.tools123.epubreader.data.repo

import android.content.Context
import android.net.Uri
import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.core.text
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.ChapterEntity
import com.tools123.epubreader.data.epub.EpubWriter
import com.tools123.epubreader.data.prefs.ApiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class ExportParagraph(val text: String, val translated: Boolean)

data class ExportChapter(val title: String, val paragraphs: List<ExportParagraph>)

enum class ExportKind { TEXT, EPUB_PARALLEL, EPUB_TRANSLATION }

data class EpubChapterResult(
    val chapter: EpubWriter.Chapter,
    val translated: Int,
    val untranslated: Int,
    val imagesCarried: Int,
    val imagesDropped: Int,
)

private data class ChapterSource(val title: String, val language: String, val units: List<TranslateUnit>, val cached: Map<String, String>)

class TranslationExporter(
    private val context: Context,
    private val books: BookRepository,
    private val translations: TranslationRepository,
    private val uiText: UiText,
) {

    data class Prepared(
        val kind: ExportKind,
        val content: String,
        val bytes: ByteArray?,
        val translated: Int,
        val untranslated: Int,
        val imagesCarried: Int = 0,
        val imagesDropped: Int = 0,
    )

    suspend fun prepare(bookId: String, config: ApiConfig, kind: ExportKind = ExportKind.TEXT): Prepared {
        val book = books.book(bookId)
            ?: throw LocalizedException(text(R.string.reader_error_book_missing))
        val sources = chapterSources(book, config)
        return when (kind) {
            ExportKind.TEXT -> textDocument(book, sources, config)
            else -> epubDocument(book, sources, config, kind)
        }
    }

    suspend fun saveCompletedBook(bookId: String, config: ApiConfig): String = withContext(Dispatchers.IO) {
        val book = books.book(bookId) ?: throw LocalizedException(text(R.string.reader_error_book_missing))
        val sources = chapterSources(book, config)
        val languageId = java.util.UUID.nameUUIDFromBytes(config.targetLanguage.toByteArray(Charsets.UTF_8))
        val directory = File(context.filesDir, "books/$bookId/translations/$languageId")
        directory.mkdirs()
        for ((kind, filename) in listOf(ExportKind.EPUB_TRANSLATION to "translated.epub",
            ExportKind.EPUB_PARALLEL to "parallel.epub")) {
            val bytes = requireNotNull(epubDocument(book, sources, config, kind).bytes)
            val file = android.util.AtomicFile(File(directory, filename))
            val stream = file.startWrite()
            try {
                stream.write(bytes)
                file.finishWrite(stream)
            } catch (error: Throwable) {
                file.failWrite(stream)
                throw error
            }
        }
        textDocument(book, sources, config).content
    }

    private suspend fun chapterSources(book: BookEntity, config: ApiConfig): List<ChapterSource> =
        books.chapters(book.id).map { chapter ->
            val payload = books.chapterPayload(book, chapter)
            val units = payload.units
            ChapterSource(
                title = chapter.title,
                language = payload.language,
                units = units,
                cached = if (units.isEmpty()) {
                    emptyMap()
                } else {
                    translations.cachedMap(
                        chapter.bookId,
                        chapter.href,
                        config,
                        units,
                    )
                },
            )
        }

    private fun textDocument(book: BookEntity, sources: List<ChapterSource>, config: ApiConfig): Prepared {
        val exportChapters = sources.map { source ->
            ExportChapter(source.title, source.units.mapNotNull { unit ->
                val translation = source.cached[unit.pid]
                when {
                    !translation.isNullOrBlank() -> ExportParagraph(translation, translated = true)
                    unit.imageRef != null -> null
                    else -> ExportParagraph(unit.text, translated = false)
                }
            })
        }
        val translated = exportChapters.sumOf { chapter -> chapter.paragraphs.count { it.translated } }
        val untranslated = exportChapters.sumOf { chapter -> chapter.paragraphs.count { !it.translated } }

        val header = buildList {
            add(book.title)
            book.author?.let { add(uiText.get(R.string.shelf_export_by, it)) }
            add(uiText.get(R.string.shelf_export_language, config.targetLanguage))
            if (untranslated > 0) {
                add(uiText.get(R.string.shelf_export_missing_note, untranslated))
            }
        }
        return Prepared(ExportKind.TEXT, assemble(header, exportChapters), null, translated, untranslated)
    }

    private fun epubDocument(book: BookEntity, sources: List<ChapterSource>, config: ApiConfig, kind: ExportKind): Prepared {
        val extracted = File(context.filesDir, "books/${book.id}/extracted")
        val pictures = LinkedHashMap<String, EpubWriter.Image>()
        var translated = 0
        var untranslated = 0
        var carried = 0
        var dropped = 0

        val target = com.tools123.epubreader.core.ContentLanguage.target(config.targetLanguage)
        val chapters = sources.map { source ->
            val result = epubChapter(source.title, source.units, source.cached, kind, source.language, target) { reference ->
                pictures[reference] ?: readPicture(extracted, reference, pictures.size)?.also { pictures[reference] = it }
            }
            translated += result.translated
            untranslated += result.untranslated
            carried += result.imagesCarried
            dropped += result.imagesDropped
            result.chapter
        }

        val description = buildList {
            add(uiText.get(R.string.shelf_export_language, config.targetLanguage))
            if (untranslated > 0) {
                add(uiText.get(R.string.shelf_export_missing_note, untranslated))
            }
        }.joinToString(" ")

        val bytes = EpubWriter.write(
            EpubWriter.Book(
                identifier = book.id,
                title = book.title,
                author = book.author,
                language = if (kind == ExportKind.EPUB_TRANSLATION) target else book.language,
                description = description,
                chapters = chapters,
                images = pictures.values.toList(),
            )
        )
        return Prepared(kind, "", bytes, translated, untranslated, carried, dropped)
    }

    private fun readPicture(extracted: File, reference: String, index: Int): EpubWriter.Image? {
        val file = BookRepository.resolveChapterFile(extracted, reference) ?: return null
        if (!file.isFile) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null
        val extension = file.extension.lowercase()
        val mediaType = IMAGE_TYPES[extension] ?: return null
        return EpubWriter.Image(href = "images/${index + 1}.$extension", mediaType = mediaType, bytes = bytes)
    }

    suspend fun write(uri: Uri, prepared: Prepared) = withContext(Dispatchers.IO) {
        val stream = try {
            context.contentResolver.openOutputStream(uri)
        } catch (e: Throwable) {
            null
        }
        if (stream == null) throw LocalizedException(text(R.string.shelf_error_export_unwritable))
        try {
            stream.use { it.write(prepared.bytes ?: prepared.content.toByteArray(Charsets.UTF_8)) }
        } catch (e: Throwable) {
            throw LocalizedException(text(R.string.shelf_error_export_unwritable), e)
        }
    }

    companion object {
        const val MIME_TYPE = "text/plain"

        private val IMAGE_TYPES = mapOf(
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "png" to "image/png",
            "gif" to "image/gif",
            "webp" to "image/webp",
            "bmp" to "image/bmp",
            "tif" to "image/tiff",
            "tiff" to "image/tiff",
        )

        fun mimeOf(kind: ExportKind): String = if (kind == ExportKind.TEXT) MIME_TYPE else EpubWriter.MIME_TYPE

        fun extensionOf(kind: ExportKind): String = if (kind == ExportKind.TEXT) "txt" else "epub"

        fun epubChapter(
            title: String,
            units: List<TranslateUnit>,
            cached: Map<String, String>,
            kind: ExportKind,
            pagePicture: (String) -> EpubWriter.Image?,
        ): EpubChapterResult = epubChapter(title, units, cached, kind, null, null, pagePicture)


        fun epubChapter(
            title: String,
            units: List<TranslateUnit>,
            cached: Map<String, String>,
            kind: ExportKind,
            sourceLanguage: String?,
            targetLanguage: String?,
            pagePicture: (String) -> EpubWriter.Image?,
        ): EpubChapterResult {
            val paragraphs = mutableListOf<EpubWriter.Paragraph>()
            var translated = 0
            var untranslated = 0
            var carried = 0
            var dropped = 0

            units.forEach { unit ->
                val translation = cached[unit.pid]?.takeIf { it.isNotBlank() }
                val picture = unit.imageRef?.takeIf { it.isNotBlank() }
                if (picture != null) {
                    val image = pagePicture(picture)
                    if (image == null) {
                        dropped++
                    } else {
                        carried++
                        paragraphs += EpubWriter.Paragraph(
                            text = "",
                            cssClass = EpubWriter.CLASS_PAGE,
                            imageHref = image.href,
                        )
                    }
                }
                val bookWroteWords = unit.imageRef == null && unit.text.isNotBlank()

                if (kind == ExportKind.EPUB_PARALLEL) {
                    if (bookWroteWords) {
                        paragraphs += EpubWriter.Paragraph(unit.text, EpubWriter.CLASS_SOURCE, language = unit.language ?: sourceLanguage)
                        if (translation == null) untranslated++
                    }
                    if (translation != null) {
                        paragraphs += EpubWriter.Paragraph("-----")
                        paragraphs += EpubWriter.Paragraph(translation, EpubWriter.CLASS_TRANSLATION, language = targetLanguage)
                        paragraphs += EpubWriter.Paragraph("-----")
                        translated++
                    }
                } else {
                    if (translation != null) {
                        paragraphs += EpubWriter.Paragraph(translation, EpubWriter.CLASS_TRANSLATION, language = targetLanguage)
                        translated++
                    } else if (bookWroteWords) {
                        paragraphs += EpubWriter.Paragraph(unit.text, EpubWriter.CLASS_SOURCE, language = unit.language ?: sourceLanguage)
                        untranslated++
                    }
                }
            }
            return EpubChapterResult(
                EpubWriter.Chapter(title, paragraphs),
                translated,
                untranslated,
                carried,
                dropped,
            )
        }

        private const val RULE = "----------------------------------------"

        fun assemble(header: List<String>, chapters: List<ExportChapter>): String =
            buildString {
                header.filter { it.isNotBlank() }.forEach { appendLine(it) }
                chapters.forEach { chapter ->
                    appendLine()
                    appendLine(RULE)
                    appendLine(chapter.title)
                    appendLine(RULE)
                    if (chapter.paragraphs.isEmpty()) {
                        appendLine()
                    } else {
                        chapter.paragraphs.forEach { paragraph ->
                            appendLine(paragraph.text)
                            appendLine()
                        }
                    }
                }
            }.trim()

        fun fileNameOf(title: String, language: String, extension: String = "txt"): String {
            val base = listOf(title, language)
                .map { part ->
                    part.replace(Regex("[\\\\/:*?\"<>|\\[\\]{}]"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                }
                .filter { it.isNotEmpty() }
                .joinToString("-")
                .take(80)
                .ifBlank { "translation" }
            return "$base.${extension.removePrefix(".").ifBlank { "txt" }}"
        }
    }
}
