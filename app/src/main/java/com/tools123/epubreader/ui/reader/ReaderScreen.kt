package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.ui.i18n.uiText

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.waterfall
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.data.db.AnnotationEntity
import com.tools123.epubreader.data.db.ChapterEntity
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.pdf.PdfPages
import com.tools123.epubreader.data.prefs.TranslationMode
import com.tools123.epubreader.data.stats.ReadingSessionTracker
import com.tools123.epubreader.ui.design.Tools123CommandBar
import com.tools123.epubreader.ui.design.Tools123Dialog
import com.tools123.epubreader.ui.design.Tools123Field
import com.tools123.epubreader.ui.design.Tools123IconAction
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Menu
import com.tools123.epubreader.ui.design.Tools123MenuRow
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123Plate
import com.tools123.epubreader.ui.design.Tools123ProgressBar
import com.tools123.epubreader.ui.design.Tools123Spinner
import com.tools123.epubreader.ui.design.Tools123TextButton
import com.tools123.epubreader.ui.design.Tools123ToastHost
import com.tools123.epubreader.ui.design.Tools123TopBar
import com.tools123.epubreader.ui.design.designMetrics
import com.tools123.epubreader.ui.design.designRadius
import com.tools123.epubreader.ui.design.rememberTools123ToastState
import com.tools123.epubreader.ui.labelRes
import com.tools123.epubreader.ui.shortLabel
import com.tools123.epubreader.ui.notes.AnnotationMapping
import com.tools123.epubreader.ui.theme.AppPalette
import com.tools123.epubreader.ui.theme.ReaderColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class ReaderPanel { MENU, STYLE, TEXT }

@Composable
fun ReaderScreen(
    bookId: String,
    container: AppContainer,
    pendingJumpHref: String?,
    onJumpConsumed: () -> Unit,
    onBack: () -> Unit,
    onSearchHit: (String) -> Unit,
    onTranslateBook: () -> Unit = {},
    onEdit: () -> Unit = {},
) {
    val vm: ReaderViewModel = viewModel(
        factory = ReaderViewModel.factory(
            bookId = bookId,
            books = container.books,
            translations = container.translations,
            settings = container.settings,
            uiText = container.uiText,
            speech = container.speech,
            genres = container.genres,
        ),
    )
    val state by vm.state.collectAsState()
    val tocTranslation by vm.tocTranslation.state.collectAsState()
    val context = LocalContext.current
    val controller = remember(bookId) {
        ReaderWebViewController(
            booksRoot = container.booksRoot(),
            activeBookId = bookId,
            pageImage = { id, page -> container.pdfPages.pageImage(id, page, PdfPages.PAGE_DIMENSION) },
        )
    }
    SideEffect { controller.activeBookId = bookId }
    val template = remember(context) { ReaderTemplate.load(context) }
    val webLabels = remember(container.uiText) {
        mapOf(
            "translating" to container.uiText.get(R.string.reader_web_translating),
            "translation_failed" to container.uiText.get(R.string.reader_web_translation_failed),
        )
    }

    val scope = rememberCoroutineScope()
    val toast = rememberTools123ToastState()
    var chromeVisible by androidx.compose.runtime.saveable.rememberSaveable(bookId) { mutableStateOf(false) }
    var fullscreen by androidx.compose.runtime.saveable.rememberSaveable(bookId) { mutableStateOf(true) }
    var illustration by remember(bookId) { mutableStateOf<String?>(null) }
    illustration?.let { source ->
        BookIllustrationViewer(source, bookId, container.booksRoot()) { illustration = null }
    }
    var bookPage by remember(bookId) { mutableStateOf("") }
    var panel by androidx.compose.runtime.saveable.rememberSaveable(bookId) { mutableStateOf<ReaderPanel?>(null) }
    var selectedTocHref by remember(bookId) { mutableStateOf<String?>(null) }
    fun togglePanel(next: ReaderPanel) { panel = if (panel == next) null else next }
    val turnPrefs = remember(context) { context.getSharedPreferences("epub_txt_reader", Context.MODE_PRIVATE) }
    var preferredTurn by remember { mutableStateOf(PageTurnMode.entries.firstOrNull { it.name == turnPrefs.getString("turn", null) } ?: PageTurnMode.SCROLL) }
    val canChooseTurn = state.book?.documentFormat in setOf(BookFormat.EPUB, BookFormat.TXT)
    val verticalChapter = state.payload?.writingMode?.startsWith("vertical-") == true
    val turnMode = when {
        verticalChapter && preferredTurn == PageTurnMode.SCROLL -> PageTurnMode.SLIDE
        canChooseTurn -> preferredTurn
        else -> PageTurnMode.SCROLL
    }
    var turnMenu by remember { mutableStateOf(false) }
    var switchPosition by remember(bookId) { mutableStateOf<org.json.JSONObject?>(null) }
    var showModes by remember { mutableStateOf(false) }
    var drawerTab by androidx.compose.runtime.saveable.rememberSaveable(bookId) { mutableIntStateOf(0) }
    var showFileAi by remember { mutableStateOf(false) }
    var showFileInfo by remember { mutableStateOf(false) }
    val assistantFile = state.book?.filePath?.let(::File)?.takeIf {
        it.extension.lowercase() in com.tools123.epubreader.data.library.FileAiContent.textExtensions + setOf("docx", "xlsx", "pptx", "html")
    }
    if (showFileAi && assistantFile != null) com.tools123.epubreader.ui.shelf.FileAssistantDialog(assistantFile, onDismiss = { showFileAi = false })
    if (showFileInfo) androidx.compose.material3.AlertDialog(onDismissRequest = { showFileInfo = false }, title = { Text(uiText(com.tools123.epubreader.R.string.ui_file_details)) }, text = {
        androidx.compose.foundation.text.selection.SelectionContainer { Text(state.book?.let { "${it.title}\n\n${it.filePath}" }.orEmpty()) }
    }, confirmButton = { androidx.compose.material3.TextButton(onClick = { showFileInfo = false }) { Text(uiText(com.tools123.epubreader.R.string.action_close)) } })
    var showMore by remember { mutableStateOf(false) }
    var plainNotePosition by remember(bookId) { mutableStateOf<org.json.JSONObject?>(null) }
    var addPlainNote by remember { mutableStateOf(false) }
    var pendingScroll by remember { mutableStateOf<Float?>(null) }
    var searchRatio by remember { mutableStateOf<Float?>(null) }
    var pendingAnchor by remember { mutableStateOf<String?>(null) }
    var awaitingLoad by remember { mutableStateOf(false) }
    var pendingSelection by remember { mutableStateOf<ReaderEvent.Selection?>(null) }
    var noteDraft by remember { mutableStateOf<ReaderEvent.Selection?>(null) }
    var noteChapterHref by remember { mutableStateOf("") }
    var noteBody by remember { mutableStateOf("") }
    var questionExcerpt by remember(bookId) { mutableStateOf<String?>(null) }
    var selectionChapter by remember(bookId) { mutableStateOf<Int?>(null) }
    var wordMenu by remember { mutableStateOf<ReaderEvent.WordTap?>(null) }
    var wordResult by remember { mutableStateOf<String?>(null) }
    var wordBusy by remember { mutableStateOf(false) }
    var bookMarks by remember(bookId) { mutableStateOf(emptyList<com.tools123.epubreader.data.db.AnnotationEntity>()) }
    var menuPosition by remember(bookId) { mutableStateOf<org.json.JSONObject?>(null) }
    var pendingBookmark by remember(bookId) { mutableStateOf<org.json.JSONObject?>(null) }
    var noteVersion by remember { mutableIntStateOf(0) }
    var awaitingNote by remember { mutableStateOf(false) }
    // What the WebView currently shows per paragraph id. Streaming answers re-inject the same id
    // with longer text, so compare the text instead of only remembering the id.
    val injectedText = remember { HashMap<String, String>() }
    var loadingPids by remember { mutableStateOf(listOf<String>()) }

    val lifecycleOwner = LocalLifecycleOwner.current
    val tracker = remember(bookId) {
        ReadingSessionTracker(clock = System::currentTimeMillis)
    }

    LaunchedEffect(bookId) {
        while (isActive) {
            delay(READING_TIME_FLUSH_MILLIS)
            withContext(NonCancellable) {
                persistReadingTime(container, bookId, tracker.collect())
            }
        }
    }

    DisposableEffect(lifecycleOwner, tracker, bookId) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> tracker.start()
                Lifecycle.Event.ON_PAUSE -> {
                    vm.persistProgress()
                    persistReadingTimeDetached(container, bookId, tracker.stop())
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            tracker.start()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            persistReadingTimeDetached(container, bookId, tracker.stop())
            vm.stopReading()
            vm.leaveReadingWindow()
        }
    }

    val activity = remember(context) { context.findReaderActivity() }
    val pageColors = remember(state.style) { ReaderColors.resolve(state.style) }
    val paper = AppPalette.hexToColor(pageColors.bg)
    val darkControls = ReaderColors.contrastRatio(pageColors.bg, "#000000") >= ReaderColors.contrastRatio(pageColors.bg, "#ffffff")
    val pageInk = AppPalette.hexToColor(pageColors.fg)
    val toolbarInk = pageInk.copy(alpha = 0.8f)
    val darkStatusIcons = ReaderColors.relativeLuminance(pageColors.fg) < ReaderColors.relativeLuminance(pageColors.bg)
    val ink = if (ReaderColors.contrastRatio(pageColors.bg, pageColors.fg) >= 4.5) pageInk
        else if (darkControls) androidx.compose.ui.graphics.Color.Black else androidx.compose.ui.graphics.Color.White
    val controls = if (darkControls) androidx.compose.material3.lightColorScheme() else androidx.compose.material3.darkColorScheme()
    val paperScheme = controls.copy(
        background = paper, surface = paper, surfaceContainer = paper,
        surfaceContainerHigh = androidx.compose.ui.graphics.lerp(paper, ink, .08f),
        onBackground = ink, onSurface = ink, onSurfaceVariant = ink,
        outlineVariant = androidx.compose.ui.graphics.lerp(paper, ink, .18f),
        primary = if (ReaderColors.contrastRatio(pageColors.bg, if (darkControls) "#194877" else "#b2daff") >= 4.5)
            AppPalette.hexToColor(if (darkControls) "#194877" else "#b2daff") else ink,
    )
    DisposableEffect(activity) {
        val window = activity?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val lightStatus = bars?.isAppearanceLightStatusBars ?: false
        val lightNavigation = bars?.isAppearanceLightNavigationBars ?: false
        val navigationContrast = window?.isNavigationBarContrastEnforced ?: true
        onDispose {
            (activity as? com.tools123.epubreader.MainActivity)?.readerImmersive = false
            window?.let {
                val insets = WindowCompat.getInsetsController(it, it.decorView)
                insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                insets.isAppearanceLightStatusBars = lightStatus
                insets.isAppearanceLightNavigationBars = lightNavigation
                it.isNavigationBarContrastEnforced = navigationContrast
                insets.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    DisposableEffect(activity, chromeVisible, fullscreen, darkStatusIcons, darkControls) {
        val immersive = fullscreen && !chromeVisible
        (activity as? com.tools123.epubreader.MainActivity)?.readerImmersive = true
        activity?.window?.let { window ->
            val bars = WindowCompat.getInsetsController(window, window.decorView)
            bars.systemBarsBehavior = if (immersive)
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            else WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            bars.isAppearanceLightStatusBars = darkStatusIcons
            bars.isAppearanceLightNavigationBars = darkControls
            window.isNavigationBarContrastEnforced = false
            if (immersive) bars.hide(WindowInsetsCompat.Type.systemBars()) else bars.show(WindowInsetsCompat.Type.systemBars())

        }
        onDispose { }
    }

    DisposableEffect(activity, state.reading) {
        val window = activity?.window
        if (window != null) {
            if (state.reading) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    var pendingNote by remember(bookId) { mutableStateOf<Triple<String, String, Int>?>(null) }
    fun scrollToNote(href: String, pid: String, offset: Int) {
        val index = state.chapters.indexOfFirst { it.href == href }
        if (index >= 0 && pid.isNotEmpty()) controller.scrollToPid(ReaderChapterHtml.domPid(index, pid), offset)
        else controller.scrollToRatio(0f)
    }
    LaunchedEffect(pendingJumpHref, state.pagePath, state.chapters.isEmpty()) {
        val raw = pendingJumpHref?.takeIf { it.isNotBlank() }
        if (raw?.startsWith("@page:") == true) {
            if (state.pagePath != null) { raw.removePrefix("@page:").substringBefore("#").toIntOrNull()?.let(vm::jumpToPdfPage); onJumpConsumed() }
            else if (state.chapters.isEmpty()) vm.open(null)
            return@LaunchedEffect
        }
        if (raw?.contains("#bookmarkAt=") == true) {
            val href = raw.substringBefore("#bookmarkAt=")
            if (state.chapters.isEmpty()) {
                vm.open(href)
                return@LaunchedEffect
            }
            val index = state.chapters.indexOfFirst { it.href == href }
            val position = runCatching { org.json.JSONObject(raw.substringAfter("#bookmarkAt=")) }.getOrNull()
            if (index >= 0 && position != null) {
                position.put("index", index)
                if (index == state.currentIndex && !awaitingLoad && state.payload != null && controller.engineSession != null)
                    controller.restoreBookmark(position)
                else {
                    pendingBookmark = position
                    vm.goToChapter(index)
                }
            }
            onJumpConsumed()
            return@LaunchedEffect
        }
        if (raw?.contains("#noteAt=") == true) {
            val href = raw.substringBefore("#noteAt=")
            val location = raw.substringAfter("#noteAt=")
            val pid = location.substringBefore(',')
            val offset = location.substringAfter(',', "0").toIntOrNull() ?: 0
            if (state.chapters.isEmpty()) {
                vm.open(href)
                return@LaunchedEffect
            }
            val index = state.chapters.indexOfFirst { it.href == href }
            if (state.pagePath != null) {
                vm.goToChapter(index)
            } else if (index >= 0) {
                val changeMode = state.mode == TranslationMode.TRANSLATION && state.pagePath == null
                if (index != state.currentIndex || changeMode || awaitingLoad || state.payload == null) {
                    pendingNote = Triple(href, pid, offset)
                    if (changeMode) vm.switchMode(TranslationMode.ORIGINAL)
                    vm.goToChapter(index)
                } else scrollToNote(href, pid, offset)
            }
            onJumpConsumed()
            return@LaunchedEffect
        }
        val href = raw?.substringBefore("#searchRatio=")
        val ratio = raw?.substringAfter("#searchRatio=", "")?.toFloatOrNull()
        if (ratio != null) searchRatio = ratio.coerceIn(0f, 1f)
        if (state.chapters.isEmpty()) {
            vm.open(href)
            if (href != null) onJumpConsumed()
        } else if (href != null) {
            val index = state.chapters.indexOfFirst { it.href == href }
            if (index >= 0 && index != state.currentIndex) {
                pendingAnchor = null
                vm.goToChapter(index)
            }
            if (index == state.currentIndex) { controller.scrollToRatio(ratio ?: 0f); searchRatio = null }
            onJumpConsumed()
        }
    }

    LaunchedEffect(state.reloadToken, turnMode, state.mode) {
        val payload = state.payload ?: return@LaunchedEffect
        if (state.reloadToken <= 0) return@LaunchedEffect
        awaitingLoad = true
        bookPage = ""
        injectedText.clear()
        wordMenu = null
        pendingSelection = null
        awaitingNote = false
        loadingPids = emptyList()
        pendingScroll = searchRatio ?: state.pendingScrollRatio ?: vm.currentRatio().takeIf { it > 0f }
        val pagedChapter = ReaderPages.pageZoom(state.book?.documentFormat, payload.html)
        val href = state.chapters.getOrNull(state.currentIndex)?.href.orEmpty()
        val engineBook = state.book
        if (engineBook != null && engineBook.documentFormat in setOf(
                BookFormat.EPUB, BookFormat.MOBI, BookFormat.AZW3, BookFormat.TXT,
                BookFormat.MARKDOWN, BookFormat.JSON, BookFormat.HTML)) {
            controller.loadEngine(EbookEngineSession(bookId, state.chapters, template, state.style, state.mode,
                payload.language, webLabels, turnMode, payload.progression, verticalChapter) { index -> vm.engineChapter(index)
                }, switchPosition?.optInt("index", state.currentIndex) ?: state.currentIndex, pendingScroll ?: 0f, switchPosition)
            switchPosition = null
            pendingScroll = null
            controller.setMode(state.mode)
            controller.applyStyle(state.style)
            searchRatio = null
            vm.consumePendingScrollRatio()
            return@LaunchedEffect
        }
        controller.engineSession = null
        controller.load(
            ReaderTemplate.render(
                template = template,
                chapterBodyHtml = ReaderChapterHtml.wrap(state.currentIndex, href, payload.html),
                style = state.style,
                languageTag = payload.language,
                direction = payload.direction,
                targetLanguage = vm.targetLanguageTag,
                labels = webLabels,
                textSelect = ReaderPages.textSelect(state.book?.documentFormat, payload.html),
                pageZoom = pagedChapter,
                mode = jsMode(state.mode),
            ),
            payload.baseUrl,
        )
        controller.setMode(state.mode)
        controller.applyStyle(state.style)
        pendingScroll?.let { ratio ->
            controller.scrollToRatio(ratio)
            searchRatio = null
            vm.consumePendingScrollRatio()
        }
    }

    LaunchedEffect(state.retainedChapters) {
        state.retainedChapters?.let { controller.retainChapters(it.first, it.last) }
    }

    LaunchedEffect(state.seam?.token) {
        val seam = state.seam ?: return@LaunchedEffect
        val href = state.chapters.getOrNull(seam.index)?.href.orEmpty()
        val html = ReaderChapterHtml.wrap(seam.index, href, seam.html)
        if (seam.append) controller.appendChapter(html) else controller.prependChapter(html)
        val prefixed = seam.translations.mapKeys { (pid, _) -> ReaderChapterHtml.domPid(seam.index, pid) }
        if (prefixed.isNotEmpty()) {
            controller.injectAll(prefixed)
            injectedText.putAll(prefixed)
        }
        vm.consumeSeam()
    }

    LaunchedEffect(state.currentIndex, state.reloadToken) {
        val book = state.book ?: return@LaunchedEffect
        val payload = state.payload ?: return@LaunchedEffect
        if (!ReaderPages.pageZoom(book.documentFormat, payload.html)) return@LaunchedEffect
        val chapters = state.chapters
        val neighbours = listOf(state.currentIndex - 1, state.currentIndex + 1).filter { it in chapters.indices }
        if (neighbours.isEmpty()) return@LaunchedEffect
        val pages = neighbours.flatMap { container.books.chapterPages(book, chapters[it]) }
        if (pages.isEmpty()) return@LaunchedEffect
        delay(250)
        withContext(Dispatchers.IO) { container.pdfPages.warm(book.id, pages, PdfPages.PAGE_DIMENSION) }
    }

    LaunchedEffect(state.translationNotice) {
        state.translationNotice?.let { toast.show(it); vm.clearTranslationNotice() }
    }
    LaunchedEffect(state.neighborInjections) {
        if (state.neighborInjections.isNotEmpty()) controller.injectAll(state.neighborInjections)
    }
    LaunchedEffect(state.currentIndex, state.injections) {
        if (awaitingLoad) return@LaunchedEffect
        val missing = LinkedHashMap<String, String>()
        state.injections.forEach { (pid, text) ->
            val domPid = ReaderChapterHtml.domPid(state.currentIndex, pid)
            if (injectedText[domPid] != text) missing[domPid] = text
        }
        if (missing.isEmpty()) return@LaunchedEffect
        controller.injectAll(missing)
        injectedText.putAll(missing)
    }

    LaunchedEffect(state.tapVersion) {
        val tap = state.tapInjection ?: return@LaunchedEffect
        val domPid = ReaderChapterHtml.domPid(state.currentIndex, tap.first)
        controller.inject(domPid, tap.second, show = true)
        injectedText[domPid] = tap.second
    }

    LaunchedEffect(chromeVisible) { controller.setPageNumberVisible(chromeVisible) }
    LaunchedEffect(state.pagePath) {
        if (state.pagePath != null) {
            chromeVisible = true
            fullscreen = false
        }
    }
    LaunchedEffect(state.styleVersion) { controller.applyStyle(state.style) }

    LaunchedEffect(state.speechPid) {
        val pid = state.speechPid
        if (pid == null) controller.speakClear() else controller.speakMark(ReaderChapterHtml.domPid(state.currentIndex, pid))
    }

    val noteAddedMessage = stringResource(R.string.reader_note_added)
    val noteNotSavedMessage = stringResource(R.string.reader_highlight_not_saved)
    SideEffect {
        controller.onAddNote = {
            awaitingNote = true
            controller.requestSelection()
        }
    }
    LaunchedEffect(awaitingNote) {
        if (!awaitingNote) return@LaunchedEffect
        delay(1500)
        awaitingNote = false
    }
    LaunchedEffect(bookId, noteVersion) {
        bookMarks = withContext(Dispatchers.IO) {
            container.annotations.byBook(bookId).filter { it.isBookmark }
        }
    }
    LaunchedEffect(state.currentIndex, state.reloadToken, noteVersion, awaitingLoad) {
        if (awaitingLoad) return@LaunchedEffect
        val current = state.currentIndex
        val range = if (controller.engineSession == null) current..current else (current - 1)..(current + 1)
        for (index in range) {
            val href = state.chapters.getOrNull(index)?.href ?: continue
            val notes = withContext(Dispatchers.IO) { container.annotations.byChapter(bookId, href) }
            controller.applyNotes(index, notes.map { note ->
                note.copy(startPid = ReaderChapterHtml.domPid(index, note.startPid),
                    endPid = note.endPid?.let { ReaderChapterHtml.domPid(index, it) })
            })
        }
    }
    LaunchedEffect(pendingSelection) {
        val selection = pendingSelection ?: return@LaunchedEffect
        pendingSelection = null
        noteBody = ""
        noteChapterHref = state.chapters.getOrNull(selectionChapter ?: state.currentIndex)?.href.orEmpty()
        noteDraft = selection
        controller.clearSelection()
    }
    LaunchedEffect(state.windowMark) {
        // The view model hands over the pids exactly as the page spells them, so they can be passed to
        // the page as they are: the chapter prefix is what keeps a mark on the paragraph it belongs to.
        val leftBehind = loadingPids - state.windowPids.toSet()
        if (leftBehind.isNotEmpty()) controller.clearLoading(leftBehind.toList())
        loadingPids = state.windowPids
        if (state.mode != TranslationMode.ORIGINAL && state.windowPids.isNotEmpty()) {
            controller.showLoading(state.windowPids)
        }
    }
    LaunchedEffect(state.reloadToken, awaitingLoad) {
        if (awaitingLoad) return@LaunchedEffect
        kotlinx.coroutines.delay(700)
        controller.requestWindow()
    }

    LaunchedEffect(Unit) {
        controller.onEvent = { event ->
            when (event) {
                is ReaderEvent.BookPage -> bookPage = event.label
                is ReaderEvent.ScrollProgress -> vm.onScrollProgress(event.ratio)
                ReaderEvent.ChapterEnd -> vm.onChapterEnd()
                ReaderEvent.ChapterStart -> vm.onChapterStart()
                is ReaderEvent.ActiveChapter -> if (event.index >= 0) vm.focusChapter(event.index)
                is ReaderEvent.ParagraphTap -> {
                    val parsed = ReaderChapterHtml.parse(event.pid)
                    if (parsed != null) vm.focusChapter(parsed.first)
                    vm.onParagraphTap(parsed?.second ?: event.pid)
                }
                is ReaderEvent.VisiblePages -> {
                    vm.onVisiblePages(event.pids)
                }
                ReaderEvent.ScrollRush -> vm.onScrollRush()
                is ReaderEvent.WordTap -> {
                    val start = ReaderChapterHtml.parse(event.startPid)
                    val end = ReaderChapterHtml.parse(event.endPid)
                    selectionChapter = start?.first ?: vm.state.value.currentIndex
                    wordMenu = event.copy(
                        startPid = start?.second ?: event.startPid,
                        endPid = end?.second ?: event.endPid,
                    )
                    wordResult = null
                    wordBusy = false
                }
                ReaderEvent.ContentTap -> {
                    wordMenu = null
                    controller.clearHighlight()
                    panel = null
                    if (chromeVisible) {
                        chromeVisible = false
                        fullscreen = true
                    } else {
                        chromeVisible = true
                        fullscreen = false
                    }
                }
                ReaderEvent.SelectionDismissed -> {
                    wordMenu = null
                    wordResult = null
                    wordBusy = false
                }
                is ReaderEvent.Selection -> {
                    if (awaitingNote && event.text.isNotBlank()) {
                        awaitingNote = false
                        val start = ReaderChapterHtml.parse(event.startPid)
                        val end = ReaderChapterHtml.parse(event.endPid)
                        selectionChapter = start?.first ?: vm.state.value.currentIndex
                        pendingSelection = event.copy(
                            startPid = start?.second ?: event.startPid,
                            endPid = end?.second ?: event.endPid,
                        )
                    }
                }
                is ReaderEvent.CurrentPid -> Unit
                is ReaderEvent.ImageClick -> {
                    if (isBookIllustrationSource(event.source, bookId)) {
                        wordMenu = null
                        controller.clearHighlight()
                        illustration = event.source
                    }
                }
                is ReaderEvent.LinkClick -> {
                    val current = vm.state.value
                    when (val target = resolveLink(event.href, current.chapters, current.currentIndex)) {
                        is LinkTarget.ScrollToAnchor -> controller.scrollToAnchor(target.anchor)
                        is LinkTarget.OpenChapter -> {
                            pendingAnchor = target.anchor
                            vm.goToChapter(target.index)
                        }
                        LinkTarget.Ignore -> Unit
                    }
                }
                ReaderEvent.Ready -> {
                    awaitingLoad = false
                    controller.setMode(vm.state.value.mode)
                    controller.applyStyle(vm.state.value.style)
                    controller.setPageNumberVisible(chromeVisible)
                    // Cached translations must be in the DOM before restoring its scroll position.
                    // ReaderChapterHtml prefixes paragraph ids with the chapter index.
                    val readyState = vm.state.value
                    val readyTranslations = readyState.injections.mapKeys { (pid, _) ->
                        ReaderChapterHtml.domPid(readyState.currentIndex, pid)
                    }
                    val missing = readyTranslations.filter { (pid, text) -> injectedText[pid] != text }
                    if (missing.isNotEmpty()) {
                        controller.injectAll(missing)
                        injectedText.putAll(missing)
                    }
                    pendingScroll?.let { ratio ->
                        controller.scrollToRatio(ratio)
                        pendingScroll = null
                    }
                    pendingAnchor?.let { anchor ->
                        controller.scrollToAnchor(anchor)
                        pendingAnchor = null
                    }
                    pendingBookmark?.takeIf { it.optInt("index") == readyState.currentIndex }?.let {
                        controller.restoreBookmark(it)
                        pendingBookmark = null
                    }
                    pendingNote?.let { (href, pid, offset) ->
                        if (readyState.chapters.getOrNull(readyState.currentIndex)?.href == href) {
                            scrollToNote(href, pid, offset)
                            pendingNote = null
                        }
                    }
                    vm.onChapterReady()
                    vm.state.value.speechPid?.let { controller.speakMark(ReaderChapterHtml.domPid(vm.state.value.currentIndex, it)) }
                }
            }
        }
    }

    LaunchedEffect(panel) { vm.onTocVisibilityChanged(panel == ReaderPanel.MENU) }

    BackHandler(enabled = panel == null && wordMenu == null && state.pagePath == null) {
        if (chromeVisible) chromeVisible = false else onBack()
    }
    MaterialTheme(colorScheme = paperScheme) {
        val menuFade = tween<Float>(durationMillis = 160)
        val chapterNotLoadedMessage = stringResource(R.string.reader_chapter_not_loaded)
        val bookmarkAddedMessage = stringResource(R.string.reader_bookmark_added)
        val bookmarkChapter = state.chapters.getOrNull(menuPosition?.optInt("index", state.currentIndex) ?: state.currentIndex)
        val positionKey = menuPosition?.let { pos ->
            when {
                pos.has("page") -> "${pos.optString("mode")}:${pos.optInt("count")}:${pos.optInt("page")}"
                pos.has("pid") -> "${pos.optString("pid")}:${pos.optInt("offset")}:${pos.optBoolean("translated")}"
                else -> "ratio:${pos.optDouble("ratio", 0.0)}"
            }
        }.orEmpty()
        val matchedId = menuPosition?.optString("visibleBookmark")?.takeIf { id -> bookMarks.any { it.id == id } }
        val bookmarkId = matchedId ?: bookmarkChapter?.let { AnnotationMapping.bookmarkId(bookId, it.href, positionKey) }
        val currentChapterMarked = bookMarks.any { it.id == bookmarkId }
        val toggleBookmark = {
            val chapter = bookmarkChapter
            val position = menuPosition
            if (chapter == null || bookmarkId == null || (controller.engineSession != null && position == null)) {
                toast.show(chapterNotLoadedMessage)
            } else {
                scope.launch {
                    if (currentChapterMarked) {
                        container.annotations.delete(bookmarkId)
                        bookMarks = bookMarks.filterNot { it.id == bookmarkId }
                    } else {
                        val label = if (position != null && bookPage.isNotBlank()) "${chapter.title} · $bookPage" else chapter.title
                        val bookmark = AnnotationMapping.bookmark(bookId, chapter.href, label, System.currentTimeMillis())
                        val saved = bookmark.copy(id = bookmarkId, bookmarkPosition = position?.apply { remove("visibleBookmark") }?.toString())
                        container.annotations.save(saved)
                        bookMarks = bookMarks + saved
                        toast.show(bookmarkAddedMessage)
                    }
                }
            }
            Unit
        }
        val pageFile = state.pagePath?.let(::File)
        val chapter = state.chapters.getOrNull(state.currentIndex)
        val showRunningLabels = chapter != null && state.book?.documentFormat in
            setOf(BookFormat.EPUB, BookFormat.TXT, BookFormat.MOBI, BookFormat.AZW3, BookFormat.MARKDOWN, BookFormat.JSON, BookFormat.HTML)
        val runningLabelStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 16.sp)
        val edges = WindowInsets.waterfall.union(WindowInsets.displayCutout).asPaddingValues()
        val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
        val topGap = maxOf(16.dp, edges.calculateTopPadding())
        val bottomGap = maxOf(16.dp, edges.calculateBottomPadding())
        val startGap = maxOf(32.dp, edges.calculateStartPadding(direction))
        val endGap = maxOf(32.dp, edges.calculateEndPadding(direction))
        val labelHeight = with(LocalDensity.current) { runningLabelStyle.lineHeight.toDp() } + 3.dp
        val transientInsets = if (!fullscreen && !chromeVisible) Modifier.safeDrawingPadding() else Modifier
        Box(transientInsets.fillMaxSize().background(paper)) {
            ReaderWebView(controller, Modifier.fillMaxSize().padding(top = if (showRunningLabels) labelHeight + topGap else 0.dp,
                bottom = if (showRunningLabels) labelHeight + bottomGap else 0.dp))
            if (chromeVisible) {
                Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.safeDrawing).background(paper))
            }
            Tools123Page(
                modifier = Modifier,
                background = androidx.compose.ui.graphics.Color.Transparent,
                overlay = { Tools123ToastHost(toast) },
                topBar = {
                    if (chromeVisible && panel != ReaderPanel.MENU) {
                        Tools123TopBar(
                            modifier = Modifier.background(paper),
                            title = state.book?.title.orEmpty(),
                            titleColor = pageInk,
                            leadingContent = {
                                Tools123IconAction(
                                    icon = Tools123Icons.arrowBack,
                                    description = stringResource(R.string.action_back),
                                    tint = pageInk,
                                    onClick = onBack,
                                )
                            },
                            actionContent = {
                            Box {
                                Tools123IconAction(
                                    icon = Tools123Icons.dots,
                                    description = stringResource(R.string.reader_more_actions),
                                    tint = pageInk,
                                    onClick = {
                                        val anchors = org.json.JSONArray()
                                        bookMarks.forEach { mark ->
                                            mark.bookmarkPosition?.let { raw ->
                                                runCatching { org.json.JSONObject(raw) }.getOrNull()?.let { anchors.put(it.put("id", mark.id)) }
                                            }
                                        }
                                        controller.captureReadingPosition(anchors) { menuPosition = it; showMore = true }
                                    },
                                )
                                Tools123Menu(expanded = showMore, onDismiss = { showMore = false }) {
                                    if (assistantFile != null) Tools123MenuRow(label = uiText(com.tools123.epubreader.R.string.label_summarize_or_ask_about_this_file), onClick = { showMore = false; showFileAi = true })
                                    Tools123MenuRow(icon = Tools123Icons.info, label = uiText(com.tools123.epubreader.R.string.ui_file_details), onClick = { showMore = false; showFileInfo = true })
                                    // 自由截屏: drag an area of the page, then save, share or copy it.
                                    Tools123MenuRow(icon = Tools123Icons.crop, label = uiText(com.tools123.epubreader.R.string.shot_free), onClick = { showMore = false; com.tools123.epubreader.ui.shot.FreeShot.start() })
                                    Tools123MenuRow(icon = Tools123Icons.share, label = uiText(com.tools123.epubreader.R.string.label_share_file), onClick = {
                                        showMore = false
                                        runCatching {
                                            val file = File(requireNotNull(state.book).filePath)
                                            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                            val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
                                            context.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType(mime)
                                                .putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), uiText(com.tools123.epubreader.R.string.label_share_file)))
                                        }.onFailure { android.util.Log.e("Reader", "Share failed", it); toast.show(uiText(com.tools123.epubreader.R.string.label_could_not_share_this_file)) }
                                    })
                                    Tools123MenuRow(icon = Tools123Icons.chevronLeft, label = uiText(com.tools123.epubreader.R.string.reader_previous_chapter), onClick = { showMore = false; vm.previousChapter() }, enabled = state.currentIndex > 0)
                                    Tools123MenuRow(icon = Tools123Icons.chevronRight, label = uiText(com.tools123.epubreader.R.string.reader_next_chapter), onClick = { showMore = false; vm.nextChapter() }, enabled = state.currentIndex < state.chapters.lastIndex)
                                    Tools123MenuRow(icon = Tools123Icons.add, label = uiText(com.tools123.epubreader.R.string.reader_note_title), onClick = {
                                        showMore = false
                                        controller.captureReadingPosition { position -> plainNotePosition = position; addPlainNote = true }
                                    })
                                    if (state.book?.filePath?.substringAfterLast('.')?.lowercase() in setOf("txt", "md", "markdown")) {
                                        Tools123MenuRow(icon = Tools123Icons.pencil, label = uiText(com.tools123.epubreader.R.string.label_edit_text), onClick = { showMore = false; onEdit() })
                                    }
                                    Tools123MenuRow(
                                        icon = Tools123Icons.pencil,
                                        label = uiText(com.tools123.epubreader.R.string.label_notes),
                                        onClick = {
                                            showMore = false
                                            questionExcerpt = null
                                            drawerTab = 3
                                            panel = ReaderPanel.MENU
                                        },
                                    )
                                    Tools123MenuRow(
                                        icon = if (currentChapterMarked) {
                                            Tools123Icons.bookmarkFill
                                        } else {
                                            Tools123Icons.bookmark
                                        },
                                        label = stringResource(
                                            if (currentChapterMarked) {
                                                R.string.bookmarks_remove
                                            } else {
                                                R.string.reader_add_bookmark
                                            },
                                        ),
                                        onClick = {
                                            showMore = false
                                            toggleBookmark()
                                        },
                                    )
                                }
                            }
                            },
                        )
                    }
                },
                bottomBar = {
                    AnimatedVisibility(
                        visible = chromeVisible,
                        enter = fadeIn(menuFade),
                        exit = fadeOut(menuFade),
                    ) {
                        Tools123CommandBar(
                            arrangement = Arrangement.SpaceBetween,
                            height = 58.dp,
                        ) {
                            Tools123IconAction(Tools123Icons.listView, uiText(com.tools123.epubreader.R.string.label_menu), { questionExcerpt = null; drawerTab = 0; togglePanel(ReaderPanel.MENU) },
                                tint = if (panel == ReaderPanel.MENU) pageInk else toolbarInk)
                            Tools123IconAction(R.drawable.ic_conversation, uiText(com.tools123.epubreader.R.string.label_book_chat), {
                                questionExcerpt = null
                                drawerTab = 2
                                panel = ReaderPanel.MENU
                            }, tint = toolbarInk)
                            if (state.pagePath == null || state.book?.documentFormat?.supportsFullTranslation == true) Box {
                                Tools123IconAction(Tools123Icons.translate, uiText(com.tools123.epubreader.R.string.label_translation_and_reading_tools), { panel = null; showModes = true },
                                    tint = if (showModes) pageInk else toolbarInk)
                                Tools123Menu(expanded = showModes, onDismiss = { showModes = false }) {
                                    if (state.pagePath == null) TranslationMode.entries.forEach { mode ->
                                        Tools123MenuRow(label = stringResource(mode.labelRes), checked = state.mode == mode,
                                            onClick = {
                                                showModes = false
                                                if (mode != state.mode) controller.captureReadingPosition { position ->
                                                    if (vm.switchMode(mode)) switchPosition = position
                                                }
                                            })
                                    }
                                    if (state.book?.documentFormat?.supportsFullTranslation == true) Tools123MenuRow(
                                        label = stringResource(R.string.shelf_menu_translate_all),
                                        onClick = { showModes = false; onTranslateBook() },
                                    )
                                    if (state.pagePath == null && ReaderPages.offersChapterTranslate(state.book?.documentFormat)) Tools123MenuRow(
                                        label = if (state.translating) uiText(com.tools123.epubreader.R.string.label_stop_translation) else uiText(com.tools123.epubreader.R.string.label_translate_current_chapter),
                                        onClick = { showModes = false; if (state.translating) vm.cancelTranslation() else vm.translateChapter() })

                                }

                            }
                            if (state.pagePath == null) {
                                Tools123IconAction(Tools123Icons.sun, uiText(com.tools123.epubreader.R.string.reader_style), { togglePanel(ReaderPanel.STYLE) },
                                    tint = if (panel == ReaderPanel.STYLE) pageInk else toolbarInk)
                                Tools123IconAction(Tools123Icons.fontSize, uiText(com.tools123.epubreader.R.string.tools_source_text), { togglePanel(ReaderPanel.TEXT) },
                                    tint = if (panel == ReaderPanel.TEXT) pageInk else toolbarInk)
                            }

                        }
                    }
                },
            ) { _ ->
                Box(Modifier.fillMaxSize()) {
                    if (wordMenu != null) {
                        BackHandler {
                            wordMenu = null
                            if (noteDraft == null) controller.clearHighlight()
                        }
                    }
                    if (state.opening && pageFile == null && state.payload == null) {
                        Box(
                            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Tools123Spinner(size = 26.dp, stroke = 2.4.dp)
                                Text(
                                    stringResource(R.string.reader_opening),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 12.dp),
                                )
                            }
                        }
                    }
                    val translationPack by container.offlineModels.state.collectAsState()
                    val ocrPacks by container.ocrModels.state.collectAsState()
                    val ocrDefault = ocrPacks.packs[com.tools123.epubreader.data.offline.OcrPack.DEFAULT]
                    if (translationPack.downloading || ocrDefault?.downloading == true) {
                        val bytes = if (translationPack.downloading) translationPack.downloadedBytes else ocrDefault?.downloadedBytes ?: 0L
                        val total = if (translationPack.downloading) translationPack.totalBytes else ocrDefault?.totalBytes ?: 0L
                        Column(
                            Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .padding(horizontal = designMetrics().gutter)
                                .padding(top = 10.dp, bottom = 12.dp),
                        ) {
                            Text(
                                stringResource(R.string.tools_ai_pack_downloading),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                stringResource(R.string.tools_ai_pack_progress, packMegabytes(bytes), packMegabytes(total)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                            Tools123ProgressBar(
                                progress = if (total > 0L) bytes.toFloat() / total else 0f,
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                height = 3.dp,
                            )
                        }
                    }
                    wordMenu?.let { menu ->
                        val density = LocalDensity.current
                        val selectionConfig by container.settings.apiConfig.collectAsState(initial = null)
                        val targetLanguage = selectionConfig?.targetLanguage
                        var sameTargetLanguage by remember(menu.text, targetLanguage) { mutableStateOf<Boolean?>(null) }
                        var translateRequested by remember(menu.text, menu.startPid, menu.startOffset) { mutableStateOf(false) }
                        LaunchedEffect(translateRequested, sameTargetLanguage) {
                            if (!translateRequested || sameTargetLanguage == null) return@LaunchedEffect
                            translateRequested = false
                            if (sameTargetLanguage == false) {
                                wordBusy = true
                                wordResult = null
                                vm.translatePhrase(menu.text) { text, error ->
                                    if (wordMenu == menu) { wordBusy = false; wordResult = text ?: error }
                                }
                            }
                        }
                        LaunchedEffect(menu.text, targetLanguage) {
                            if (targetLanguage != null) {
                                sameTargetLanguage = container.languageCheck.keepsOriginal(menu.text, targetLanguage)
                            }
                        }
                        Popup(
                            popupPositionProvider = remember(menu.x, menu.y, density) {
                                object : androidx.compose.ui.window.PopupPositionProvider {
                                    override fun calculatePosition(
                                        anchorBounds: androidx.compose.ui.unit.IntRect,
                                        windowSize: androidx.compose.ui.unit.IntSize,
                                        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                                        popupContentSize: androidx.compose.ui.unit.IntSize,
                                    ): IntOffset = with(density) {
                                        val gap = 12.dp.roundToPx()
                                        val x = anchorBounds.left + menu.x.dp.roundToPx()
                                        val touchY = anchorBounds.top + menu.y.dp.roundToPx()
                                        val above = touchY - popupContentSize.height - gap
                                        val y = if (above >= anchorBounds.top) above else touchY + gap
                                        IntOffset(
                                            x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                                            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
                                        )
                                    }
                                }
                            },
                            onDismissRequest = {
                                wordMenu = null
                                if (noteDraft == null) controller.clearHighlight()
                            },
                            // The book owns outside taps and selection-handle gestures. Dismissing
                            // here races WebView's pointerdown/click and clears a handle mid-drag.
                            properties = PopupProperties(focusable = false, dismissOnClickOutside = false),
                        ) {
                            Tools123Plate(
                                modifier = Modifier.widthIn(max = 280.dp),
                                fill = MaterialTheme.colorScheme.surfaceContainerHigh,
                                outlined = true,
                            ) {
                                Column(Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) {
                                    if (sameTargetLanguage == null) Text(stringResource(R.string.reader_checking_language), style = MaterialTheme.typography.labelSmall)
                                    if (wordBusy) {
                                        Text(
                                            stringResource(R.string.reader_word_translating),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                    wordResult?.let { result ->
                                        Text(
                                            result,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                    Row {
                                        Tools123TextButton(
                                            label = stringResource(R.string.reader_menu_translate),
                                            enabled = sameTargetLanguage != true && !wordBusy && !translateRequested,
                                            onClick = { translateRequested = true },
                                        )
                                        Tools123TextButton(
                                            label = stringResource(
                                                if (menu.noteId.isBlank()) {
                                                    R.string.reader_menu_add_note
                                                } else {
                                                    R.string.reader_menu_remove_note
                                                },
                                            ),
                                            onClick = {
                                                val href = state.chapters
                                                    .getOrNull(selectionChapter ?: state.currentIndex)?.href.orEmpty()
                                                if (menu.noteId.isNotBlank()) {
                                                    scope.launch {
                                                        withContext(Dispatchers.IO) {
                                                            container.annotations.delete(menu.noteId)
                                                        }
                                                        noteVersion += 1
                                                        controller.clearHighlight()
                                                        wordMenu = null
                                                    }
                                                } else if (href.isNotBlank() && menu.text.isNotBlank()) {
                                                    noteBody = ""
                                                    noteChapterHref = href
                                                    noteDraft = ReaderEvent.Selection(
                                                        menu.startPid,
                                                        menu.startOffset,
                                                        menu.endPid.ifBlank { menu.startPid },
                                                        menu.endOffset,
                                                        menu.text,
                                                    )
                                                    wordMenu = null
                                                }
                                            },
                                        )
                                    }
                                    Row {
                                        Tools123TextButton(label = uiText(com.tools123.epubreader.R.string.label_ask_ai), onClick = {
                                            questionExcerpt = menu.text
                                            panel = ReaderPanel.MENU
                                            wordMenu = null
                                            controller.clearHighlight()
                                        })
                                        Tools123TextButton(
                                            label = stringResource(R.string.action_copy),
                                            onClick = {
                                                context.getSystemService(android.content.ClipboardManager::class.java)
                                                    .setPrimaryClip(android.content.ClipData.newPlainText("", menu.text))
                                                toast.show(context.getString(R.string.tools_copied))
                                            },
                                        )
                                        Tools123TextButton(
                                            label = stringResource(R.string.reader_menu_share),
                                            onClick = {
                                                val share = android.content.Intent(android.content.Intent.ACTION_SEND)
                                                    .setType("text/plain")
                                                    .putExtra(android.content.Intent.EXTRA_TEXT, menu.text)
                                                context.startActivity(android.content.Intent.createChooser(share, null))
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    noteDraft?.let { selection ->
                        Tools123Dialog(
                            onDismiss = {
                                noteDraft = null
                                controller.clearHighlight()
                            },
                            title = stringResource(R.string.reader_note_title),
                            confirmLabel = stringResource(R.string.action_save),
                            onConfirm = {
                                val href = noteChapterHref
                                val body = noteBody
                                noteDraft = null
                                controller.clearHighlight()
                                scope.launch {
                                    if (href.isBlank()) {
                                        toast.show(noteNotSavedMessage)
                                    } else {
                                        saveHighlight(container, bookId, href, selection, body)
                                        noteVersion += 1
                                        toast.show(noteAddedMessage)
                                    }
                                }
                            },
                            dismissLabel = stringResource(R.string.action_cancel),
                            onDialogDismiss = {
                                noteDraft = null
                                controller.clearHighlight()
                            },
                            content = {
                                Tools123Field(
                                    value = noteBody,
                                    onValueChange = { noteBody = it },
                                    label = stringResource(R.string.reader_note_hint),
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = false,
                                    minLines = 3,
                                )
                            },
                        )
                    }
                    if (showRunningLabels) {
                        val labelColor = pageInk.copy(alpha = 0.68f)
                        Text("${state.currentIndex + 1} · ${chapter?.title.orEmpty()}",
                            Modifier.align(Alignment.TopStart).fillMaxWidth().background(paper).padding(start = startGap, end = endGap, top = topGap, bottom = 3.dp),
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            color = labelColor, style = runningLabelStyle)
                        if (bookPage.isNotEmpty()) Text(bookPage,
                            Modifier.align(Alignment.BottomEnd).background(paper).padding(end = endGap, bottom = bottomGap, top = 3.dp),
                            color = labelColor, style = runningLabelStyle)
                    }
                    if (state.reading) {
                        Text(
                            text = stringResource(R.string.reader_reading_now),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .clip(designRadius().chip)
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    if (state.translating) {
                        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
                            val total = state.total
                            Tools123ProgressBar(
                                progress = if (total == 0) 0f else state.done.toFloat() / total,
                                modifier = Modifier.fillMaxWidth(),
                                height = 3.dp,
                            )
                            Text(
                                text = stringResource(
                                    R.string.reader_translating_progress,
                                    state.done,
                                    total,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .clip(designRadius().chip)
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    val activePanel = panel
                    if (chromeVisible && activePanel != null && activePanel != ReaderPanel.MENU) {
                        BackHandler { panel = null }
                        androidx.compose.material3.Surface(
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                            shadowElevation = 4.dp,
                        ) {
                                Box(Modifier.heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * .36f).dp)) {
                                    androidx.compose.runtime.key(activePanel) {
                                        StylePanel(state.style, activePanel == ReaderPanel.TEXT, onChange = vm::updateStyle) {
                                            if (canChooseTurn) Box {
                                                androidx.compose.material3.TextButton(onClick = { turnMenu = true }) { Text(stringResource(R.string.reader_turn_format, turnMode.label)) }
                                                Tools123Menu(expanded = turnMenu, onDismiss = { turnMenu = false }) {
                                                    PageTurnMode.entries.filterNot { verticalChapter && it == PageTurnMode.SCROLL }.forEach { choice ->
                                                        Tools123MenuRow(label = choice.label, checked = choice == turnMode, onClick = {
                                                            turnMenu = false
                                                            if (choice != turnMode) controller.captureReadingPosition { position ->
                                                                switchPosition = position
                                                                preferredTurn = choice
                                                                turnPrefs.edit().putString("turn", choice.name).apply()
                                                            }
                                                        })
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                        }
                    }
                }
            }
        }
        if (panel == ReaderPanel.MENU) {
            val openMark: (String) -> Unit = { location ->
                panel = null
                chromeVisible = false
                fullscreen = true
                onSearchHit(location)
            }
            ReaderDrawer(initialTab = if (questionExcerpt != null) 2 else drawerTab, chapterCount = state.toc.size,
                onDismiss = { panel = null; questionExcerpt = null },
                toc = {
                                    TocDrawerContent(
                                        bookTitle = state.book?.title.orEmpty(),
                                        translation = tocTranslation,
                                        canTranslate = state.book?.documentFormat?.let {
                                            it.isEbook || it == BookFormat.TXT || it == BookFormat.MARKDOWN || it == BookFormat.JSON
                                        } == true,
                                        onToggleTranslation = vm::toggleTocTranslation,
                                        chapters = state.toc,
                                        selectedHref = selectedTocHref,
                                        currentIndex = state.currentIndex,
                                        onSelect = { item ->
                                            val anchor = android.net.Uri.decode(item.href.substringAfter('#', "")).ifEmpty { null }
                                            selectedTocHref = item.href
                                            if (item.chapterIndex == state.currentIndex) {
                                                if (anchor != null) controller.scrollToAnchor(anchor) else controller.scrollToRatio(0f)
                                            } else {
                                                pendingAnchor = anchor
                                                vm.goToChapter(item.chapterIndex)
                                            }
                                            panel = null
                                            chromeVisible = false
                                            fullscreen = true
                                        },
                                    )
                },
                search = {
                    com.tools123.epubreader.ui.search.SearchScreen(bookId, container, onBack = null, onJump = {
                        panel = null
                        chromeVisible = false
                        onSearchHit(it)
                    })
                },
                ai = { ReaderQuestionContent(questionExcerpt, bookId, state.book?.title.orEmpty(), container) },
                notes = { com.tools123.epubreader.ui.notes.BookNotesList(bookId, container, onChanged = { noteVersion++ }, onJump = openMark) },
                bookmarks = { com.tools123.epubreader.ui.notes.BookNotesList(bookId, container, bookmarks = true, onChanged = { noteVersion++ }, onJump = openMark) })
        }
    }

    if (addPlainNote) {
        com.tools123.epubreader.ui.notes.NoteEditorDialog(onDismiss = { addPlainNote = false }, onSave = { title, body ->
            val position = plainNotePosition
            val index = position?.optInt("index", state.currentIndex) ?: state.currentIndex
            val href = state.chapters.getOrNull(index)?.href ?: error(uiText(com.tools123.epubreader.R.string.label_chapter_is_still_loading_try_again_shortly))
            val pid = position?.optString("pid")?.let { ReaderChapterHtml.parse(it)?.second }
            val offset = position?.optInt("offset") ?: 0
            container.annotations.save(AnnotationEntity(
                id = AnnotationMapping.newId(), bookId = bookId, chapterHref = href,
                startPid = pid, startOffset = offset, endPid = pid, endOffset = offset,
                selectedText = title, note = body, color = 0, isBookmark = false, createdAt = System.currentTimeMillis(),
            ))
            toast.show(uiText(com.tools123.epubreader.R.string.label_note_saved))
        })
    }

    state.error?.let { message ->
        Tools123Dialog(
            onDismiss = vm::consumeError,
            title = stringResource(R.string.reader_error_title),
            message = message,
            confirmLabel = stringResource(R.string.action_ok),
            onConfirm = vm::consumeError,
        )
    }
}

private const val READING_TIME_FLUSH_MILLIS = 30_000L

internal fun Context.findReaderActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

private val readingStatsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private suspend fun persistReadingTime(
    container: AppContainer,
    bookId: String,
    increments: List<Pair<String, Long>>,
) {
    for ((day, seconds) in increments) {
        try {
            container.stats.addTime(day, bookId, seconds)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
        }
    }
}

private fun persistReadingTimeDetached(
    container: AppContainer,
    bookId: String,
    increments: List<Pair<String, Long>>,
) {
    if (increments.isEmpty()) return
    readingStatsScope.launch { persistReadingTime(container, bookId, increments) }
}

private suspend fun saveHighlight(
    container: AppContainer,
    bookId: String,
    chapterHref: String,
    selection: ReaderEvent.Selection,
    note: String,
) {
    withContext(Dispatchers.IO) {
        container.annotations.save(
            AnnotationEntity(
                id = AnnotationMapping.newId(),
                bookId = bookId,
                chapterHref = chapterHref,
                startPid = selection.startPid,
                startOffset = selection.startOffset,
                endPid = selection.endPid,
                endOffset = selection.endOffset,
                selectedText = selection.text,
                note = note,
                color = 0,
                isBookmark = false,
                createdAt = System.currentTimeMillis(),
            ),
        )
    }
}

private sealed interface LinkTarget {
    data class ScrollToAnchor(val anchor: String) : LinkTarget
    data class OpenChapter(val index: Int, val anchor: String?) : LinkTarget
    data object Ignore : LinkTarget
}

private fun resolveLink(
    href: String,
    chapters: List<ChapterEntity>,
    currentIndex: Int,
): LinkTarget {
    val link = href.trim()
    if (link.isEmpty()) return LinkTarget.Ignore
    if (link.startsWith("javascript:", ignoreCase = true)) return LinkTarget.Ignore
    val hash = link.indexOf('#')
    val path = if (hash >= 0) link.substring(0, hash) else link
    val anchor = if (hash >= 0) link.substring(hash + 1) else ""
    if (path.isBlank()) {
        return if (anchor.isBlank()) LinkTarget.Ignore else LinkTarget.ScrollToAnchor(anchor)
    }
    val index = chapterIndexOf(chapters, path)
    if (index < 0) return LinkTarget.Ignore
    if (index == currentIndex) {
        return if (anchor.isBlank()) LinkTarget.Ignore else LinkTarget.ScrollToAnchor(anchor)
    }
    return LinkTarget.OpenChapter(index, anchor.ifBlank { null })
}

private fun packMegabytes(bytes: Long): String =
    if (bytes <= 0L) "--" else "%.1f MB".format(java.util.Locale.US, bytes / 1024.0 / 1024.0)

private fun chapterIndexOf(chapters: List<ChapterEntity>, path: String): Int {
    val target = path.substringBefore('?')
    if (target.isBlank()) return -1
    val exact = chapters.indexOfFirst { it.href == target }
    if (exact >= 0) return exact
    val name = target.substringAfterLast('/')
    if (name.isBlank()) return -1
    return chapters.indexOfFirst { it.href.substringAfterLast('/') == name }
}
