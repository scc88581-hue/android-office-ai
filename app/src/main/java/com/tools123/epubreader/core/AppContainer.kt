package com.tools123.epubreader.core

import android.content.Context
import com.tools123.epubreader.data.db.AppDatabase
import com.tools123.epubreader.data.prefs.SettingsStore
import com.tools123.epubreader.data.offline.OcrModelManager
import com.tools123.epubreader.data.offline.OfflineModelManager
import com.tools123.epubreader.data.offline.OfflineOcr
import com.tools123.epubreader.data.offline.OfflineTranslationEngine
import com.tools123.epubreader.data.pdf.PdfPageRenderer
import com.tools123.epubreader.data.pdf.PdfPageSource
import com.tools123.epubreader.data.pdf.PdfPages
import com.tools123.epubreader.data.repo.AnnotationRepository
import com.tools123.epubreader.data.repo.BookEditor
import com.tools123.epubreader.data.repo.BookImporter
import com.tools123.epubreader.data.library.LibraryScanner
import com.tools123.epubreader.data.repo.BookGenreStore
import com.tools123.epubreader.data.repo.BookRepository
import com.tools123.epubreader.data.repo.BookTaskStore
import com.tools123.epubreader.data.repo.BookTasks
import com.tools123.epubreader.data.repo.FullBookTranslator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.tools123.epubreader.data.repo.FileConversions
import com.tools123.epubreader.data.repo.GlossaryRepository
import com.tools123.epubreader.data.repo.SearchRepository
import com.tools123.epubreader.data.repo.StatsRepository
import com.tools123.epubreader.data.repo.TranslationExporter
import com.tools123.epubreader.data.repo.EngineTranslator
import com.tools123.epubreader.data.repo.TranslationRepository
import com.tools123.epubreader.data.speech.SpeechHub
import com.tools123.epubreader.data.web.WebTextTranslator
import java.io.File

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val uiText: UiText = ResourceUiText(appContext)
    val db: AppDatabase = AppDatabase.build(appContext)
    val settings = SettingsStore(appContext)
    val appearance = com.tools123.epubreader.data.prefs.AppearanceSettings(appContext)
    val chatHistory = com.tools123.epubreader.data.offline.ChatHistoryStore(appContext)
    val onlineAi = com.tools123.epubreader.net.OnlineAiRouter(com.tools123.epubreader.net.OnlineAiSettings(appContext))
    val offlineModels = OfflineModelManager(appContext)
    val offlineTranslation = OfflineTranslationEngine(offlineModels, onlineAi)
    val ocrModels = OcrModelManager(appContext)
    val offlineOcr = OfflineOcr(ocrModels)
    val customModels = com.tools123.epubreader.data.offline.CustomModels(appContext, this)
    private val bookRoot = File(appContext.filesDir, "books")
    private val pdfRenderer = PdfPageRenderer()
    val pdfPages = PdfPageSource(bookRoot, pdfRenderer, sourcePdf = { id ->
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) { db.bookDao().byId(id) }?.takeIf { it.format == "PDF" }?.let { File(it.filePath) }
    })
    val zipArchives = com.tools123.epubreader.data.document.ZipArchiveStore(File(appContext.filesDir, "zip-archives"))
    internal val languageCheck = LocalLanguageCheck()
    val books = BookRepository(appContext, db, languageCheck::readingLanguage)
    val glossary = GlossaryRepository(db.glossaryDao())
    val translations = TranslationRepository(
        dao = db.translationDao(),
        local = EngineTranslator(offlineTranslation, offlineOcr),
        sameLanguage = languageCheck::keepsOriginal,
        glossary = glossary,
        pageImage = { bookId, reference ->
            PdfPages.pageOf(reference)?.let { page ->
                pdfPages.pageImage(bookId, page, PdfPages.PAGE_DIMENSION)
            }
        },
    )
    val annotations = AnnotationRepository(db.annotationDao())
    val search = SearchRepository(db.chapterDao(), com.tools123.epubreader.data.repo.PdfSearchSource(appContext, books), uiText)
    val webTranslationCache = com.tools123.epubreader.data.web.WebTranslationCache(File(appContext.filesDir, "web-translations"))
    val translationCacheStore = com.tools123.epubreader.data.repo.TranslationCacheStore(webTranslationCache, db)
    val webTranslator = WebTextTranslator(offlineTranslation, cache = webTranslationCache)
    val stats = StatsRepository(
        db.readingSessionDao(),
        db.bookDao(),
        db.chapterDao(),
        db.progressDao(),
    )
    val genres = BookGenreStore(File(appContext.filesDir, "book-genre"))
    val taskHistory = com.tools123.epubreader.data.repo.TaskHistoryStore(File(appContext.filesDir, "task-history.json"))
    val exporter = TranslationExporter(appContext, books, translations, uiText)
    val bookTasks = BookTasks(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        books = books,
        settings = settings,
        translator = FullBookTranslator(books, translations),
        onlineRoute = { onlineAi.configured(com.tools123.epubreader.net.AiCapability.TRANSLATION) },
        genres = genres,
        store = BookTaskStore(File(appContext.filesDir, "book-tasks.tsv")),
        history = taskHistory,
        describe = { uiText.get(it) },
        resultText = exporter::saveCompletedBook,
    )
    val importer = BookImporter(appContext, db, pdfRenderer)
    val editor = BookEditor(appContext, books, importer)
    val conversions = FileConversions(appContext, importer, db.bookDao())
    val speech = SpeechHub(appContext)
    init {
        runCatching { taskHistory.importExisting(bookTasks.tasks.value.values) }
            .onFailure { android.util.Log.e("TaskHistory", "Cannot migrate prior tasks", it) }
    }
    val scanner = LibraryScanner(appContext, importer, books)
    fun booksRoot(): File = bookRoot

}
