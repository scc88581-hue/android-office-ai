package com.tools123.epubreader.data.repo

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.ensureActive
import android.provider.OpenableColumns
import androidx.room.withTransaction
import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.ResourceUiText
import com.tools123.epubreader.core.Txt
import com.tools123.epubreader.core.text
import com.tools123.epubreader.data.db.AppDatabase
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.ChapterEntity
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.document.KindleConverter
import com.tools123.epubreader.data.document.BookFormats
import com.tools123.epubreader.data.library.MediaIndex
import com.tools123.epubreader.data.document.DocumentChapterWriter
import com.tools123.epubreader.data.document.DocumentConverter
import com.tools123.epubreader.data.document.PdfChapters
import com.tools123.epubreader.data.document.PdfPagePlan
import com.tools123.epubreader.data.document.StoredChapter
import com.tools123.epubreader.data.epub.EpubExtractor
import com.tools123.epubreader.data.pdf.PdfPageRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal fun moveReplacing(source: File, target: File) {
    if (source.renameTo(target)) return
    source.copyTo(target, overwrite = true)
    source.delete()
}

data class ImportOutcome(val book: BookEntity, val note: Txt?)

class BookImporter(
    private val context: Context,
    private val db: AppDatabase,
    private val pdfPages: PdfPageRenderer = PdfPageRenderer(),
) {
    private companion object { val importLock = kotlinx.coroutines.sync.Mutex() }
    private val uiText = ResourceUiText(context)

    suspend fun importFromUri(uri: Uri, sourceName: String? = null, onCopy: (Long, Long) -> Unit = { _, _ -> }, onProgress: (Float) -> Unit = {}): ImportOutcome =
        withContext(Dispatchers.IO) {
            val name = sourceName ?: displayName(uri)
            val local = LibrarySources.local(context, uri)
            importLock.withLock {
                if (local != null) return@withLock indexFile(local, name, onCopy, onProgress)
                val cached = LibrarySources.uriCache(context, uri, name)
                cached.parentFile!!.mkdirs()
                val tmp = File.createTempFile("read-", ".part", cached.parentFile)
                try {
                    val resolver = context.contentResolver
                    val total = runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
                    resolver.openInputStream(uri)?.use { copySource(it, tmp, total, onCopy) }
                        ?: throw LocalizedException(text(R.string.error_pick_unreadable))
                    check(tmp.length() > 0 && tmp.renameTo(cached))
                    LibrarySources.remember(context, uri, cached)
                    indexFile(cached, name, onCopy, onProgress)
                } finally { tmp.delete() }
            }
        }

    private suspend fun copySource(input: java.io.InputStream, target: File, total: Long, progress: (Long, Long) -> Unit) {
        val context = kotlinx.coroutines.currentCoroutineContext()
        target.outputStream().buffered().use { output ->
            val buffer = ByteArray(64 * 1024)
            var copied = 0L
            var last = 0L
            progress(0, total)
            while (true) {
                context.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                copied += count
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - last >= 150) { progress(copied, total); last = now }
            }
            progress(copied, total)
        }
    }

    suspend fun importFromFile(file: File, displayName: String, onCopy: (Long, Long) -> Unit = { _, _ -> }): ImportOutcome =
        withContext(Dispatchers.IO) {
            importLock.withLock { indexFile(file.canonicalFile, displayName, onCopy) {} }
        }

    private suspend fun indexFile(file: File, displayName: String, onCopy: (Long, Long) -> Unit, onProgress: (Float) -> Unit): ImportOutcome {
        val indexable = !file.canonicalFile.toPath().startsWith(context.cacheDir.canonicalFile.toPath()) ||
            file.parentFile?.canonicalFile == File(context.cacheDir, "document-inputs").canonicalFile
        if (indexable) db.bookDao().byPath(file.path)?.takeUnless {
            com.tools123.epubreader.data.library.TrashStore.get(context).contains("book", it.id)
        }?.let { return ImportOutcome(it, null) }
        val bookId = UUID.randomUUID().toString()
        val bookDir = File(context.filesDir, "books/$bookId")
        bookDir.mkdirs()
        try {
            var format = BookFormats.detect(displayName, readHead(file))
                ?: throw LocalizedException(text(R.string.error_format_unsupported, displayName))
            val archiveRoot = generateSequence(file.parentFile) { it.parentFile }.firstOrNull {
                it.name == "content" && it.parentFile?.parentFile?.canonicalFile == File(context.filesDir, "zip-archives").canonicalFile
            }
            val incoming = if (format == BookFormat.HTML && archiveRoot != null) {
                val staging = File(bookDir, "zip-source")
                archiveRoot.copyRecursively(staging, overwrite = true)
                val selected = File(staging, file.relativeTo(archiveRoot).path)
                val unpacked = com.tools123.epubreader.data.document.ZipBook.htmlBook(staging, selected, displayName)
                format = unpacked.format
                unpacked.file
            } else if (format == BookFormat.ZIP) {
                val unpacked = com.tools123.epubreader.data.document.ZipBook.unpack(file, File(bookDir, "zip-source"))
                format = unpacked.format
                unpacked.file
            } else file
            val sourceFile = if (incoming == file && indexable) file else LibrarySources.publish(context, incoming, if (incoming == file) displayName else MediaIndex.documentTitle(displayName) + "." + format.storageExtension)
            onCopy(sourceFile.length(), sourceFile.length())
            onProgress(0.3f)
            val title = MediaIndex.documentTitle(if (incoming == file && !indexable) sourceFile.name else displayName)
            return when (format) {
                BookFormat.EPUB -> importEpub(bookId, bookDir, sourceFile, onProgress = onProgress)
                BookFormat.MOBI, BookFormat.AZW3 -> importKindle(bookId, bookDir, sourceFile, format, onProgress)
                BookFormat.PDF -> importPdf(bookId, bookDir, sourceFile, format, title, onProgress)
                else -> importDocument(bookId, bookDir, sourceFile, format, title, onProgress)
            }
        } catch (e: Throwable) {
            runCatching { bookDir.deleteRecursively() }
            throw e
        } finally {
            File(bookDir, "zip-source").deleteRecursively()
            File(bookDir, "zip-book.epub").delete()
        }
    }

    suspend fun reload(book: BookEntity) = withContext(Dispatchers.IO) {
        val format = book.documentFormat
            ?: throw LocalizedException(text(R.string.error_format_unsupported, book.title))
        val source = File(book.filePath)
        val bookDir = File(context.filesDir, "books/${book.id}")
        if (format.isEbook) throw LocalizedException(text(R.string.error_format_unsupported, book.title))
        File(bookDir, "extracted").deleteRecursively()
        val stored = when (format) {
            BookFormat.EPUB -> throw LocalizedException(text(R.string.error_format_unsupported, book.title))
            BookFormat.PDF -> pdfChapters(bookDir, source)
            else -> documentChapters(bookDir, source, format)
        }
        replaceChapters(book.id, stored)
    }

    suspend fun replaceChapters(bookId: String, chapters: List<StoredChapter>) = withContext(Dispatchers.IO) {
        db.withTransaction {
            db.chapterDao().deleteByBook(bookId)
            db.translationDao().deleteByBook(bookId)
            db.progressDao().delete(bookId)
            db.chapterDao().insertAll(
                chapters.mapIndexed { index, chapter ->
                    ChapterEntity(
                        bookId = bookId,
                        href = chapter.href,
                        spineIndex = index,
                        title = chapter.title,
                        tocLevel = 0,
                        plainText = chapter.plainText,
                    )
                },
            )
            db.bookDao().setChapterCount(bookId, chapters.size)
        }
    }

    private fun documentChapters(bookDir: File, source: File, format: BookFormat): List<StoredChapter> {
        val extracted = File(bookDir, "extracted").apply { mkdirs() }
        val converted = DocumentConverter.convert(format, source, extracted, uiText)
        return DocumentChapterWriter.write(extracted, converted.chapters, uiText)
    }

    private fun readablePdfPages(file: File): Int? {
        pdfPages.pageCount(file)?.let { return it }
        if (!file.isFile || !file.canRead()) throw LocalizedException(text(R.string.craft_read_failed))
        try {
            com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context)
            com.tom_roush.pdfbox.pdmodel.PDDocument.load(file, com.tom_roush.pdfbox.io.MemoryUsageSetting.setupTempFileOnly()).use {
                return it.numberOfPages
            }
        } catch (e: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
            return null // PDFCraft requests the open password when the reader starts.
        } catch (e: java.io.IOException) {
            throw LocalizedException(text(R.string.craft_format), e)
        }
    }

    private fun pdfChapters(bookDir: File, source: File): List<StoredChapter> {
        val pageCount = readablePdfPages(source) ?: return emptyList()
        val plan = PdfPagePlan.plan(pageCount)
        if (plan.chapters.isEmpty()) throw LocalizedException(text(R.string.error_pdf_no_pages))
        val extracted = File(bookDir, "extracted").apply { mkdirs() }
        return DocumentChapterWriter.write(extracted, PdfChapters.toConvertedChapters(plan, uiText), uiText)
    }

    private suspend fun importKindle(
        bookId: String, bookDir: File, sourceFile: File, format: BookFormat,
        onProgress: (Float) -> Unit,
    ): ImportOutcome {
        val converted = KindleConverter.convert(context, sourceFile)
        try {
            return importEpub(bookId, bookDir, converted, format, sourceFile, onProgress)
        } finally {
            converted.delete()
        }
    }

    private suspend fun importEpub(
        bookId: String,
        bookDir: File,
        sourceFile: File,
        format: BookFormat = BookFormat.EPUB,
        originalFile: File = sourceFile,
        onProgress: (Float) -> Unit,
    ): ImportOutcome {
        val extracted = File(bookDir, "extracted")
        EpubExtractor.extract(sourceFile, extracted)
        onProgress(0.6f)

        val parsed = EpubBookBuilder.build(extracted, uiText)
        val imported = if (format == BookFormat.MOBI || format == BookFormat.AZW3) KindleChapters.split(extracted, parsed) else parsed
        val coverPath = imported.coverFile?.let { source ->
            runCatching {
                val extension = source.extension.ifBlank { "jpg" }
                val target = File(bookDir, "cover.$extension")
                source.copyTo(target, overwrite = true)
                target.absolutePath
            }.getOrNull()
        }
        onProgress(0.85f)

        val stored = imported.chapters.map { chapter ->
            StoredChapter(href = chapter.href, title = chapter.title, plainText = chapter.plainText)
        }
        if (format == BookFormat.EPUB) IndexedEpub.compact(extracted, originalFile, File(context.cacheDir, "epub-resources/$bookId"))
        val book = insertBook(
            bookId = bookId,
            title = imported.title,
            author = imported.author,
            language = imported.language,
            coverPath = coverPath,
            format = format,
            filePath = originalFile,
            chapters = stored,
            errorByHref = imported.chapters.filter { it.hasError }.map { it.href }.toSet(),
            tocLevelByHref = imported.chapters.associate { it.href to it.tocLevel },
        )
        onProgress(1f)
        return ImportOutcome(book, null)
    }

    private suspend fun importPdf(
        bookId: String,
        bookDir: File,
        sourceFile: File,
        format: BookFormat,
        displayTitle: String,
        onProgress: (Float) -> Unit,
    ): ImportOutcome {
        val pageCount = readablePdfPages(sourceFile)
        val plan = PdfPagePlan.plan(pageCount ?: 0)
        if (pageCount != null && plan.chapters.isEmpty()) throw LocalizedException(text(R.string.error_pdf_no_pages))
        onProgress(0.45f)

        val extracted = File(bookDir, "extracted").apply { mkdirs() }
        val stored = DocumentChapterWriter.write(
            extracted,
            PdfChapters.toConvertedChapters(plan, uiText),
            uiText,
        )
        val coverPath = if (pageCount == null) null else runCatching {
            pdfPages.render(sourceFile, 1, 480, 80)?.let { bytes ->
                File(bookDir, "cover.jpg").apply { writeBytes(bytes) }.absolutePath
            }
        }.getOrNull()
        onProgress(0.9f)

        val book = insertBook(
            bookId = bookId,
            title = displayTitle.ifBlank { uiText.get(R.string.book_untitled) },
            author = null,
            language = null,
            coverPath = coverPath,
            format = format,
            filePath = sourceFile,
            chapters = stored,
        )
        onProgress(1f)
        val note = if (plan.pagesSkipped > 0) {
            text(R.string.shelf_import_pdf_truncated, plan.pagesImported, plan.pagesSkipped)
        } else {
            null
        }
        return ImportOutcome(book, note)
    }

    private suspend fun importDocument(
        bookId: String,
        bookDir: File,
        sourceFile: File,
        format: BookFormat,
        displayTitle: String,
        onProgress: (Float) -> Unit,
    ): ImportOutcome {
        if (format.usesOfficeViewer) {
            // Preserve original layout: Viewer opens the original file, without HTML/PDF conversion.
            val book = insertBook(
                bookId = bookId, title = displayTitle, author = null, language = null,
                coverPath = null, format = format, filePath = sourceFile, chapters = emptyList(),
            )
            onProgress(1f)
            return ImportOutcome(book, null)
        }
        val extracted = File(bookDir, "extracted").apply { mkdirs() }
        val converted = DocumentConverter.convert(format, sourceFile, extracted, uiText, displayTitle)
        onProgress(0.6f)

        val stored = DocumentChapterWriter.write(extracted, converted.chapters, uiText)
        onProgress(0.9f)

        val book = insertBook(
            bookId = bookId,
            title = converted.title,
            author = converted.author,
            language = converted.language,
            coverPath = null,
            format = format,
            filePath = sourceFile,
            chapters = stored,
        )
        onProgress(1f)
        return ImportOutcome(book, null)
    }

    private suspend fun insertBook(
        bookId: String,
        title: String,
        author: String?,
        language: String?,
        coverPath: String?,
        format: BookFormat,
        filePath: File,
        chapters: List<StoredChapter>,
        errorByHref: Set<String> = emptySet(),
        tocLevelByHref: Map<String, Int> = emptyMap(),
    ): BookEntity {
        val now = System.currentTimeMillis()
        val book = BookEntity(
            id = bookId,
            title = title,
            author = author,
            language = language,
            coverPath = coverPath,
            filePath = filePath.absolutePath,
            chapterCount = chapters.size,
            addedAt = now,
            lastOpenedAt = now,
            format = format.name,
        )
        db.withTransaction {
            db.bookDao().upsert(book)
            db.chapterDao().insertAll(
                chapters.mapIndexed { index, chapter ->
                    ChapterEntity(
                        bookId = bookId,
                        href = chapter.href,
                        spineIndex = index,
                        title = chapter.title,
                        tocLevel = tocLevelByHref[chapter.href] ?: 0,
                        plainText = chapter.plainText,
                        hasError = chapter.href in errorByHref,
                    )
                }
            )
        }
        return book
    }

    private fun displayName(uri: Uri): String {
        val fromProvider = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && cursor.columnCount > 0) cursor.getString(0) else null
            }
        }.getOrNull()
        return fromProvider?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.removeSuffix(":")
            ?: ""
    }

    private fun readHead(file: File, size: Int = 8192): ByteArray {
        val buffer = ByteArray(size)
        file.inputStream().use { input ->
            var read = 0
            while (read < size) {
                val step = input.read(buffer, read, size - read)
                if (step < 0) break
                read += step
            }
            return if (read == size) buffer else buffer.copyOf(read)
        }
    }
}
