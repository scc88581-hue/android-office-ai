package com.tools123.epubreader.data.repo

import android.content.Context
import androidx.room.withTransaction
import com.tools123.epubreader.R
import com.tools123.epubreader.core.ResourceUiText
import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.core.text
import com.tools123.epubreader.data.db.AppDatabase
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.ChapterEntity
import com.tools123.epubreader.data.db.ProgressEntity
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.document.BookFormats
import com.tools123.epubreader.data.document.DocumentChapterWriter
import com.tools123.epubreader.data.document.PdfChapters
import com.tools123.epubreader.data.document.PdfPagePlan
import com.tools123.epubreader.data.document.StoredChapter
import com.tools123.epubreader.data.document.office.DocxLayout
import com.tools123.epubreader.data.document.office.PptxLayout
import com.tools123.epubreader.data.document.office.XlsxLayout
import com.tools123.epubreader.data.epub.ChapterPrep
import com.tools123.epubreader.data.epub.EpubException
import com.tools123.epubreader.data.epub.ContainerParser
import com.tools123.epubreader.data.epub.OpfParser
import com.tools123.epubreader.data.epub.TocParser
import com.tools123.epubreader.data.pdf.OfficePdf
import com.tools123.epubreader.data.pdf.PdfPages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class ChapterPayload(
    val html: String,
    val baseUrl: String,
    val units: List<TranslateUnit>,
    val language: String = "und",
    val direction: String? = null,
    val writingMode: String? = null,
    val progression: String = "ltr",
)

data class ReadingTocItem(val title: String, val href: String, val level: Int, val chapterIndex: Int, val hasError: Boolean)

class BookRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val identifyLanguage: suspend (String) -> String = { "und" },
) {
    private val trash = com.tools123.epubreader.data.library.TrashStore.get(context)
    private val uiText = ResourceUiText(context)
    private val progressions = android.util.LruCache<String, String>(32)
    private val wordPageLock = Mutex()
    private val readingHistory = context.getSharedPreferences("continue_reading", Context.MODE_PRIVATE)
    val legacyClosedBookId = readingHistory.getString("closed_book_id", null)
    private val otherHistory = kotlinx.coroutines.flow.MutableStateFlow(loadOtherHistory())
    val recentSources = otherHistory.asStateFlow()

    private fun loadOtherHistory(): List<ReadingSource> {
        val saved = readingHistory.getString("other_sources", null)
        if (saved == null) {
            val web = WebReadingTarget.from(readingHistory.getString("web_url", "").orEmpty(), readingHistory.getString("web_title", "").orEmpty())
            return if (web == null) emptyList() else listOf(ReadingSource(ReadingSourceKind.WEB, web.url, web.title, System.currentTimeMillis())).also(::persistSources)
        }
        return runCatching {
            val array = org.json.JSONArray(saved)
            List(array.length()) { i ->
                val row = array.getJSONObject(i)
                ReadingSource(ReadingSourceKind.valueOf(row.getString("kind")), row.getString("target"), row.getString("title"), row.getLong("opened"))
            }
        }.getOrDefault(emptyList())
    }

    private fun persistSources(sources: List<ReadingSource>) {
        val array = org.json.JSONArray()
        sources.forEach { source -> array.put(org.json.JSONObject().put("kind", source.kind.name)
            .put("target", source.target).put("title", source.title).put("opened", source.opened)) }
        readingHistory.edit().putString("other_sources", array.toString()).apply()
    }

    @Synchronized fun rememberSource(kind: ReadingSourceKind, target: String, title: String) {
        val updated = (listOf(ReadingSource(kind, target, title, System.currentTimeMillis())) +
            otherHistory.value.filterNot { it.kind == kind && (kind == ReadingSourceKind.WEB || it.target == target) }).take(5)
        persistSources(updated)
        otherHistory.value = updated
    }

    fun rememberWebPage(url: String, title: String) {
        val web = WebReadingTarget.from(url, title) ?: return
        rememberSource(ReadingSourceKind.WEB, web.url, web.title)
    }

    fun readerClosed(book: BookEntity) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO).launch {
            com.tools123.epubreader.Tools123ReaderApp.instance.container.zipArchives.touchBook(book.id)
        }
    }

    suspend fun books(): List<BookEntity> = withContext(Dispatchers.IO) {
        val hidden=com.tools123.epubreader.data.library.DocumentTrash.get(context).hiddenBooks()
        db.bookDao().all().filterNot { trash.contains("book", it.id) || it.id in hidden }
    }

    suspend fun trashed(): List<BookEntity> = db.bookDao().all().filter { trash.contains("book", it.id) }
    suspend fun restore(id: String) = withContext(Dispatchers.IO) {
        val physical=com.tools123.epubreader.data.library.DocumentTrash.get(context)
        for(row in physical.rows().filter { id in it.books }) {
            val (_,restored)=physical.restore(row.id)
            if(db.bookDao().byId(id)?.filePath==row.original) db.bookDao().sourcePath(id,restored.path)
        }
        trash.restore("book", id)
    }
    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        db.bookDao().byId(id)?.let { book ->
            com.tools123.epubreader.data.library.DocumentTrash.get(context).moveBook(book)
        }
    }

    private val legacySourceLock = Mutex()

    internal fun workDirectory(id: String) = File(context.filesDir, "books/$id")

    suspend fun book(id: String): BookEntity? = withContext(Dispatchers.IO) {
        val current = db.bookDao().byId(id) ?: return@withContext null
        val path = File(current.filePath)
        if (path.parentFile != workDirectory(id) || !path.name.startsWith("book.") || !path.isFile || trash.contains("book", id)) {
            LibrarySources.restoreInput(context, current)
            return@withContext current
        }
        legacySourceLock.withLock {
            val latest = db.bookDao().byId(id) ?: return@withLock null
            if (latest.filePath != path.path || !path.isFile) return@withLock latest
            val prefs = context.getSharedPreferences("opened_device_files", Context.MODE_PRIVATE)
            val devicePath = prefs.all.entries.firstOrNull { it.value == id }?.key
                ?.substringBeforeLast('|')?.substringBeforeLast('|')?.let(::File)
            val origin = com.tools123.epubreader.data.library.DocumentTrash.get(context).origin(latest) ?: devicePath
            val match = origin?.takeIf { it.canonicalFile != path.canonicalFile && it.isFile && it.canRead() && it.length() == path.length() &&
                com.tools123.epubreader.data.library.sha256(it) == com.tools123.epubreader.data.library.sha256(path) }
            // Preserve an edited or otherwise unique legacy edition before unlinking its private source.
            val source = match ?: try {
                LibrarySources.publish(context, path, latest.title.replace('/', '_') + "." + path.extension)
            } catch (failure: Exception) {
                android.util.Log.w("Library", "Could not move legacy document to shared storage", failure)
                return@withLock latest
            }
            db.bookDao().sourcePath(id, source.absolutePath)
            IndexedEpub.relocate(workDirectory(id), source)
            if (source.canonicalFile != path.canonicalFile) path.delete()
            latest.copy(filePath = source.absolutePath)
        }
    }

    suspend fun open(id: String) {
        withContext(Dispatchers.IO) { com.tools123.epubreader.Tools123ReaderApp.instance.container.zipArchives.touchBook(id) }
        db.bookDao().touchOpened(id, System.currentTimeMillis())

    }

    suspend fun chapters(bookId: String): List<ChapterEntity> = withContext(Dispatchers.IO) {
        val current = db.chapterDao().byBook(bookId)
        val book = db.bookDao().byId(bookId)
            ?: return@withContext current
        if (book.documentFormat != BookFormat.DOCX || hasRenderedPageChapter(book, current)) {
            return@withContext current
        }
        wordPageLock.withLock {
            val latest = db.chapterDao().byBook(bookId)
            if (hasRenderedPageChapter(book, latest)) {
                latest
            } else {
                runCatching { ensureLegacyWordPages(book) }.getOrNull() ?: latest
            }
        }
    }

    suspend fun readingPdf(book: BookEntity): File? = withContext(Dispatchers.IO) {
        when (book.documentFormat) {
            BookFormat.PDF -> File(book.filePath).takeIf { it.isFile && it.length() > 0L }
            BookFormat.DOCX -> {
                val ready = layoutPdf(book)
                if (ready != null && File(ready.parentFile, OFFICE_READING_MARKER).exists()) officeReadingPdf(book)
                else ready?.takeIf { it.isFile && it.length() > 0L } ?: officeReadingPdf(book)
            }
            BookFormat.XLSX, BookFormat.PPTX -> officeReadingPdf(book)
            else -> null
        }
    }

    private fun layoutPdf(book: BookEntity): File? {
        val parent = workDirectory(book.id)
        return File(parent, BookFormats.sourceName(BookFormat.PDF))
    }

    private fun officeReadingPdf(book: BookEntity): File? {
        val source = File(book.filePath)
        val pdf = layoutPdf(book) ?: return null
        if (!source.isFile) return null
        val marker = File(pdf.parentFile, OFFICE_READING_MARKER)
        val signature = "full:${book.documentFormat?.name}:${source.lastModified()}:${source.length()}"
        if (pdf.isFile && pdf.length() > 0L && marker.isFile && marker.readText() == signature) return pdf
        val pages = try {
            when (book.documentFormat) {
                BookFormat.DOCX -> DocxLayout.read(source)
                BookFormat.XLSX -> XlsxLayout.read(source)
                BookFormat.PPTX -> PptxLayout.read(source)
                else -> return null
            }
        } catch (_: Exception) {
            return null
        }
        if (pages.isEmpty()) return null
        return try {
            OfficePdf.write(pdf, pages)
            marker.writeText(signature)
            pdf.takeIf { it.isFile && it.length() > 0L }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun chapter(bookId: String, href: String): ChapterEntity? =
        db.chapterDao().byHref(bookId, href)

    suspend fun progress(bookId: String): ProgressEntity? = db.progressDao().byBook(bookId)

    suspend fun saveProgress(bookId: String, chapterHref: String, ratio: Float) {
        db.progressDao().upsert(
            ProgressEntity(bookId, chapterHref, ratio, System.currentTimeMillis())
        )
    }

    suspend fun setPinned(bookId: String, pinned: Boolean) = db.bookDao().setPinned(bookId, pinned)

    suspend fun rename(bookId: String, title: String) = db.bookDao().setTitle(bookId, title)

    suspend fun permanentlyDelete(id: String) = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
        check(trash.contains("book", id)) { "请先移入回收站" }
        com.tools123.epubreader.data.library.DocumentTrash.get(context).bin.detachBook(id)
        db.bookChatDao().clear(id)
        context.getSharedPreferences("pdf_reading_pages", Context.MODE_PRIVATE).edit().remove(id).remove(id + ".top").apply()
        withContext(Dispatchers.IO) {
            val root = File(context.filesDir, "books").canonicalFile
            val directory = File(root, id).canonicalFile
            check(directory.parentFile == root) { "无效文件路径" }
            check(!directory.exists() || directory.deleteRecursively()) { "无法删除文件，请重试" }
        }
        db.withTransaction {
            db.chapterDao().deleteByBook(id)
            db.progressDao().delete(id)
            db.translationDao().deleteByBook(id)
            db.annotationDao().deleteByBook(id)
            db.readingSessionDao().deleteByBook(id)
            db.glossaryDao().deleteByBook(id)
            db.bookDao().delete(id)
        }
        withContext(Dispatchers.IO) { trash.restore("book", id) }
    }

    suspend fun deleteMany(ids: List<String>) {
        ids.forEach { delete(it) }
    }

    /** AI versions of a source document, newest first. */
    suspend fun aiVersions(originId: String): List<BookEntity> = withContext(Dispatchers.IO) {
        db.bookDao().aiVersions(originId)
    }

    suspend fun markAiVersion(id: String, originId: String) = withContext(Dispatchers.IO) {
        db.bookDao().setOrigin(id, originId)
    }

    /**
     * Folds a freshly imported rebuild into [existing] so one source document owns one AI version:
     * the new file and chapters replace the old ones under the same book id. The copy keeps its
     * identity, and the source document is never touched. The superseded files are removed.
     */
    suspend fun adoptRebuild(existing: BookEntity, fresh: BookEntity): BookEntity =
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
        val root = File(context.filesDir, "books").canonicalFile
        val target = File(root, existing.id).canonicalFile
        val incoming = File(root, fresh.id).canonicalFile
        require(target.parentFile == root && incoming.parentFile == root && target != incoming)
        require(incoming.isDirectory && File(fresh.filePath).isFile) { "Rebuilt copy is missing" }
        require(target.isDirectory) { "AI version folder is missing" }
        val chapters = db.chapterDao().byBook(fresh.id)
        val sourceName = File(fresh.filePath).name
        val backup = File(root, ".rebuild-backup-${java.util.UUID.randomUUID()}")
        // Keep the complete previous edition until both the filesystem and database commit.
        Files.move(target.toPath(), backup.toPath())
        var installed = false
        try {
            Files.move(incoming.toPath(), target.toPath())
            installed = true
            val cover = fresh.coverPath?.let { File(target, File(it).name) }?.takeIf { it.isFile }
            val updated = existing.copy(filePath = if (File(fresh.filePath).parentFile == incoming) File(target, sourceName).absolutePath else fresh.filePath,
                coverPath = cover?.absolutePath, chapterCount = chapters.size, format = fresh.format)
            db.withTransaction {
                db.chapterDao().deleteByBook(existing.id)
                db.translationDao().deleteByBook(existing.id)
                db.progressDao().delete(existing.id)
                db.chapterDao().insertAll(chapters.map { it.copy(id = 0, bookId = existing.id) })
                db.bookDao().upsert(updated)
                db.chapterDao().deleteByBook(fresh.id)
                db.bookDao().delete(fresh.id)
            }
            backup.deleteRecursively()
            updated
        } catch (failure: Throwable) {
            // A failed database transaction must not leave its rows pointing at different content.
            if (installed) Files.move(target.toPath(), incoming.toPath())
            Files.move(backup.toPath(), target.toPath())
            throw failure
        }
    }

    suspend fun toc(book: BookEntity, chapters: List<ChapterEntity>): List<ReadingTocItem> = withContext(Dispatchers.IO) {
        val fallback = chapters.mapIndexed { index, chapter ->
            ReadingTocItem(chapter.title, chapter.href, chapter.tocLevel, index, chapter.hasError)
        }
        if (book.documentFormat != BookFormat.EPUB) return@withContext fallback
        val root = File(context.filesDir, "books/${book.id}/extracted")
        val indices = chapters.mapIndexed { index, chapter -> chapter.href to index }.toMap()
        try {
            val opf = OpfParser.parse(root, ContainerParser.findOpfPath(root))
            TocParser.parse(root, opf).mapNotNull { entry ->
                val index = indices[entry.href.substringBefore('#')] ?: return@mapNotNull null
                ReadingTocItem(entry.title ?: chapters[index].title, entry.href, entry.level, index, chapters[index].hasError)
            }.ifEmpty { fallback }
        } catch (_: Exception) {
            fallback
        }
    }

    suspend fun chapterPayload(book: BookEntity, chapter: ChapterEntity): ChapterPayload =
        withContext(Dispatchers.IO) {
            val root = File(context.filesDir, "books/${book.id}/extracted")
            val file = resolveChapterFile(root, chapter.href)
                ?: throw EpubException(text(R.string.error_chapter_file_missing, chapter.href))
            if (!file.isFile) throw EpubException(text(R.string.error_chapter_file_missing, chapter.href))
            val raw = ChapterTextReader.read(file)
            val declared = com.tools123.epubreader.core.ContentLanguage.tag(book.language)
            fun prepare(language: String?) = ChapterPrep.prepare(raw, language) { href ->
                val linked = resolveChapterFile(root, File(File(chapter.href).parent, href).path)
                if (linked != null && linked.isFile &&
                    linked.extension.equals("css", true) && linked.length() <= 512_000) linked.readText() else null
            }
            var prepared = prepare(declared)
            val progression = progressions.get(book.id) ?: run {
                val value = if (book.documentFormat == BookFormat.EPUB) runCatching {
                    OpfParser.parse(root, ContainerParser.findOpfPath(root)).progression
                }.getOrDefault("ltr") else "ltr"
                progressions.put(book.id, value)
                value
            }
            val language = prepared.language ?: declared
                    ?: prepared.plainText.take(1000).takeIf { sample -> sample.any(Char::isLetter) }?.let { identifyLanguage(it) } ?: "und"
            if (language.substringBefore('-') == "ja" && prepared.language == null && declared == null &&
                ("《" in raw || "［＃" in raw)) prepared = prepare("ja")
            ChapterPayload(
                html = prepared.html,
                language = language,
                direction = prepared.direction,
                writingMode = prepared.writingMode,
                progression = progression,
                baseUrl = chapterBaseUrl(book.id, chapter.href),
                units = extractUnits(
                    prepared.html,
                    chapterLanguage = language,
                    picturePages = book.documentFormat == BookFormat.PDF ||
                        (book.documentFormat == BookFormat.DOCX && isRenderedPageHtml(prepared.html)),
                ),
            )
        }

    suspend fun chapterPages(book: BookEntity, chapter: ChapterEntity): List<Int> = withContext(Dispatchers.IO) {
        if (book.documentFormat != BookFormat.PDF && book.documentFormat != BookFormat.DOCX) {
            return@withContext emptyList()
        }
        val root = File(context.filesDir, "books/${book.id}/extracted")
        val file = resolveChapterFile(root, chapter.href) ?: return@withContext emptyList()
        if (!file.isFile) return@withContext emptyList()
        val pages = Jsoup.parseBodyFragment(ChapterTextReader.read(file))
            .select("img[src]")
            .mapNotNull { element -> PdfPages.pageOf(pictureReference(element) ?: "") }
        pages.distinct()
    }

    private fun hasRenderedPageChapter(book: BookEntity, chapters: List<ChapterEntity>): Boolean {
        val first = chapters.firstOrNull() ?: return false
        val root = File(context.filesDir, "books/${book.id}/extracted")
        val file = resolveChapterFile(root, first.href) ?: return false
        if (!file.isFile) return false
        return isRenderedPageHtml(ChapterTextReader.read(file))
    }

    private fun ensureLegacyWordPages(book: BookEntity): List<ChapterEntity>? {
        val source = File(book.filePath)
        val bookDir = workDirectory(book.id)
        if (!source.isFile) return null
        val extracted = File(bookDir, "extracted")
        val paged = File(extracted, LEGACY_WORD_PAGE_DIRECTORY)
        val marker = File(paged, LEGACY_WORD_PAGE_MARKER)
        val pdf = File(bookDir, BookFormats.sourceName(BookFormat.PDF))
        val signature = "full:${source.lastModified()}:${source.length()}"
        val cachedCount = marker.takeIf { it.isFile }
            ?.readText(Charsets.UTF_8)
            ?.takeIf { it.startsWith("$signature|") }
            ?.substringAfter('|')
            ?.toIntOrNull()
        if (cachedCount != null && pdf.isFile) {
            cachedWordPages(book.id, paged, cachedCount)?.let { return it }
        }

        val pages = DocxLayout.read(source)
        if (pages.isEmpty()) return null
        OfficePdf.write(pdf, pages)
        val plan = PdfPagePlan.plan(pages.size, limit = pages.size)
        val stored = DocumentChapterWriter.write(
            extractedDir = extracted,
            chapters = PdfChapters.toConvertedChapters(plan, uiText),
            uiText = uiText,
            directoryName = LEGACY_WORD_PAGE_DIRECTORY,
        )
        marker.parentFile?.mkdirs()
        marker.writeText("$signature|${pages.size}", Charsets.UTF_8)
        return stored.toPageRows(book.id)
    }

    private fun cachedWordPages(
        bookId: String,
        directory: File,
        pageCount: Int,
    ): List<ChapterEntity>? {
        if (pageCount <= 0) return null
        val files = directory.listFiles()
            ?.filter { it.isFile && it.name.matches(PAGE_FILE) }
            ?.sortedBy { it.name }
            ?: return null
        if (files.isEmpty()) return null
        val plan = PdfPagePlan.plan(pageCount, limit = pageCount)
        if (plan.chapters.size != files.size) return null
        return files.mapIndexed { index, file ->
            ChapterEntity(
                bookId = bookId,
                href = "$LEGACY_WORD_PAGE_DIRECTORY/${file.name}",
                spineIndex = index,
                title = PdfChapters.chapterTitle(
                    plan.chapters[index].pages.first(),
                    plan.chapters[index].pages.last(),
                    uiText,
                ),
                tocLevel = 0,
                plainText = Jsoup.parseBodyFragment(ChapterTextReader.read(file)).text(),
            )
        }
    }

    private fun isRenderedPageHtml(html: String): Boolean =
        Jsoup.parseBodyFragment(html).select("img.pdf-page").isNotEmpty()

    private fun List<StoredChapter>.toPageRows(bookId: String): List<ChapterEntity> =
        mapIndexed { index, chapter ->
            ChapterEntity(
                bookId = bookId,
                href = chapter.href,
                spineIndex = index,
                title = chapter.title,
                tocLevel = 0,
                plainText = chapter.plainText,
            )
        }

    companion object {

        private const val APP_ASSET_ORIGIN = "https://appassets.androidplatform.net/book"
        private const val LEGACY_WORD_PAGE_DIRECTORY = "paged"
        private const val LEGACY_WORD_PAGE_MARKER = ".word-pages-v1"
        private const val OFFICE_READING_MARKER = ".office-reading-pdf"
        private val PAGE_FILE = Regex("^ch-\\d{4}\\.xhtml$")

        internal fun resolveChapterFile(root: File, href: String): File? {
            if (href.isBlank()) return null
            val base = runCatching { root.canonicalFile }.getOrElse { return null }
            val file = runCatching { File(base, href).canonicalFile }.getOrElse { return null }
            val basePath = base.toPath()
            val filePath = file.toPath()
            if (filePath == basePath || !filePath.startsWith(basePath)) return null
            return IndexedEpub.resource(base, href) ?: file
        }

        fun chapterBaseUrl(bookId: String, href: String): String {
            val directory = href.substringBeforeLast('/', "")
            val prefix = if (directory.isEmpty()) "" else "$directory/"
            return "$APP_ASSET_ORIGIN/$bookId/extracted/$prefix"
        }

        internal fun extractUnits(preparedHtml: String, picturePages: Boolean = false, chapterLanguage: String? = null): List<TranslateUnit> =
            Jsoup.parseBodyFragment(preparedHtml)
                .select("[data-pid]")
                .mapNotNull { element ->
                    val pid = element.attr("data-pid")
                    if (pid.isBlank()) return@mapNotNull null
                    val text = ChapterPrep.proseText(element).trim()
                    val language = com.tools123.epubreader.core.ContentLanguage.tag(element.closest("[lang]")?.attr("lang"))
                    if (picturePages) {
                        val reference = pictureReference(element) ?: return@mapNotNull null
                        TranslateUnit(pid, text, reference)
                    } else if (text.isBlank()) {
                        null
                    } else {
                        TranslateUnit(pid, text, language = language ?: chapterLanguage)
                    }
                }

        internal fun pictureReference(element: org.jsoup.nodes.Element): String? {
            val image = element.selectFirst("img[src]") ?: return null
            val src = image.attr("src").trim()
            if (src.isBlank() || src.startsWith("data:")) return null
            return PdfPages.normalizePath(src)
        }
    }
}
