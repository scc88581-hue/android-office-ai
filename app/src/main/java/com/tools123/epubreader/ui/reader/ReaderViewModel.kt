package com.tools123.epubreader.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tools123.epubreader.R
import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.core.reason
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.ChapterEntity
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.document.PageReadPosition
import com.tools123.epubreader.data.document.PdfPagePlan
import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.data.prefs.PlaybackSettings
import com.tools123.epubreader.data.prefs.ReadingStyle
import com.tools123.epubreader.data.prefs.SettingsStore
import com.tools123.epubreader.data.prefs.TranslationMode
import com.tools123.epubreader.data.repo.BookGenreStore
import com.tools123.epubreader.data.repo.BookRepository
import com.tools123.epubreader.data.repo.ChapterPayload
import com.tools123.epubreader.data.repo.TranslationEvent
import com.tools123.epubreader.data.repo.TranslationRepository
import com.tools123.epubreader.data.speech.SpeechHub
import com.tools123.epubreader.data.speech.SpeechPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

object ReaderNavigation {
    fun next(current: Int, size: Int): Int = if (size <= 0) 0 else (current + 1).coerceAtMost(size - 1)
    fun previous(current: Int): Int = (current - 1).coerceAtLeast(0)
    fun clampRatio(value: Float): Float = value.coerceIn(0f, 1f)
    fun shouldAdvance(ratio: Float): Boolean = ratio >= 0.99f
}

object ReaderProgressRules {
    fun shouldPersist(
        currentHref: String,
        storedHref: String?,
        newRatio: Float,
        storedRatio: Float,
    ): Boolean {
        if (currentHref.isBlank()) return false
        if (storedHref != currentHref) return true
        return newRatio >= storedRatio
    }
}

object ReaderDefaults {
    val mode: TranslationMode = TranslationMode.PARALLEL
}

object ReaderPages {
    fun followsPages(format: BookFormat?): Boolean =
        format?.isEbook == true || format in setOf(BookFormat.TXT, BookFormat.MARKDOWN, BookFormat.JSON, BookFormat.HTML)

    fun pageZoom(format: BookFormat?): Boolean =
        format == BookFormat.PDF || format == BookFormat.DOCX

    fun pageZoom(format: BookFormat?, chapterHtml: String?): Boolean =
        pageZoom(format) && (format != BookFormat.DOCX || chapterHtml?.contains("img class=\"pdf-page\"") == true)

    fun textSelect(format: BookFormat?, chapterHtml: String?): Boolean =
        followsPages(format) || (format == BookFormat.DOCX && !pageZoom(format, chapterHtml))

    fun offersChapterTranslate(format: BookFormat?): Boolean =
        format != null && !followsPages(format) && !pageZoom(format)
}

object ReaderContextMap {
    fun of(units: List<TranslateUnit>): Map<String, String> =
        units.indices.associate { index ->
            val before = units.getOrNull(index - 1)?.text.orEmpty()
            val after = units.getOrNull(index + 1)?.text.orEmpty()
            units[index].pid to listOf(before, after).filter { it.isNotBlank() }.joinToString("\n")
        }
}

data class ReaderUiState(
    val book: BookEntity? = null,
    val chapters: List<ChapterEntity> = emptyList(),
    val toc: List<com.tools123.epubreader.data.repo.ReadingTocItem> = emptyList(),
    val currentIndex: Int = 0,
    val payload: ChapterPayload? = null,
    val mode: TranslationMode = ReaderDefaults.mode,
    val style: ReadingStyle = ReadingStyle(),
    val translating: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val error: String? = null,
    val neighborInjections: Map<String, String> = emptyMap(),
    val translationNotice: String? = null,
    val injections: Map<String, String> = emptyMap(),
    val tapInjection: Pair<String, String>? = null,
    val tapVersion: Int = 0,
    val modeVersion: Int = 0,
    val styleVersion: Int = 0,
    val reloadToken: Int = 0,
    val pendingScrollRatio: Float? = null,
    val reading: Boolean = false,
    val speechPid: String? = null,
    val playback: PlaybackSettings = PlaybackSettings(),
    val windowPids: List<String> = emptyList(),
    val windowMark: Int = 0,
    val seam: ChapterSeam? = null,
    val pagePath: String? = null,
    val pageJump: Int = 0,
    val retainedChapters: IntRange? = null,
    val searchPage: Int? = null,
    val opening: Boolean = false,
)

data class ChapterSeam(
    val index: Int,
    val html: String,
    val append: Boolean,
    val token: Int,
    val translations: Map<String, String> = emptyMap(),
)

class ReaderViewModel(
    private val bookId: String,
    private val books: BookRepository,
    private val translations: TranslationRepository,
    private val settings: SettingsStore,
    private val uiText: UiText,
    private val speech: SpeechHub,
    private val genres: BookGenreStore,
) : ViewModel() {

    private val _state = MutableStateFlow(ReaderUiState())
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    internal val tocTranslation = TocTranslation(viewModelScope)

    private var tocOpen = false
    private var resumeChapterTranslation = false
    private val tocHasPriority: Boolean get() = tocOpen && tocTranslation.state.value.enabled

    fun onTocVisibilityChanged(open: Boolean) {
        tocOpen = open
        if (tocHasPriority) {
            pauseBodyForToc()
            tocTranslation.resume()
        } else {
            tocTranslation.pause()
            resumeBodyAfterToc()
        }
    }

    private fun pauseBodyForToc() {
        resumeChapterTranslation = resumeChapterTranslation || _state.value.translating
        cancelTranslation()
        val unfinished = if (windowJob?.isActive == true) windowKey.mapNotNull { ReaderChapterHtml.parse(it)?.second }.toSet() else emptySet()
        windowToken++
        windowJob?.cancel()
        windowJob = null
        translations.cancelBackgroundReading(bookId)
        if (unfinished.isNotEmpty()) {
            _state.value = _state.value.copy(injections = _state.value.injections - unfinished)
            translationCache.remove(_state.value.currentIndex)
        }
        windowKey = emptyList()
        windowSettled = false
        tapJobs.forEach { it.cancel() }
        tapJobs.clear()
        _state.value = _state.value.copy(windowPids = emptyList(), windowMark = _state.value.windowMark + 1)
    }

    private fun resumeBodyAfterToc() {
        if (resumeChapterTranslation) {
            resumeChapterTranslation = false
            translateChapter(requestDownload = false)
        } else if (lastWindowPids.isNotEmpty()) onVisiblePages(lastWindowPids)
    }

    fun toggleTocTranslation() {
        if (tocTranslation.state.value.enabled) {
            tocTranslation.cancel()
            resumeBodyAfterToc()
            return
        }
        if (!translations.available(config)) {
            translations.offerDownload(config)
            tocTranslation.error("翻译服务暂不可用。")
            return
        }
        val snapshot = config
        pauseBodyForToc()
        tocTranslation.start(
            _state.value.toc.map { it.href to it.title },
            reason = { uiText.reason(it, R.string.reader_error_translate) },
        ) { href, title ->
            translations.translateOne(
                bookId = bookId,
                chapterHref = "toc://titles",
                unit = TranslateUnit(href, title),
                config = snapshot,
            )
        }
    }

    private var translationJob: Job? = null
    private val sessionOrder = progressOrder.incrementAndGet()
    private var saveJob: Job? = null
    private var openJob: Job? = null
    private val tapJobs = java.util.concurrent.CopyOnWriteArrayList<Job>()
    private var config: ApiConfig = ApiConfig()
    val targetLanguageTag: String get() = com.tools123.epubreader.core.ContentLanguage.target(config.targetLanguage)
    private var lastScrollHref: String? = null
    private var lastRatio: Float = 0f
    private var translationGeneration: Int = 0
    private var loadGeneration: Int = 0
    private var observing: Boolean = false
    private var readingJob: Job? = null
    private var readingPlayer: SpeechPlayer? = null
    private var acceptScroll = false
    private var chapterTurn = false
    private val chapterCache = HashMap<Int, ChapterPayload>()
    private val translationCache = HashMap<Int, Map<String, String>>()
    private var documentHead = -1
    private var documentTail = -1
    private var seamToken = 0
    private var extendJob: Job? = null

    fun open(startHref: String? = null) {
        if (openJob?.isActive == true) return
        openJob = viewModelScope.launch {
            _state.value = _state.value.copy(opening = true, error = null)
            try {
                config = settings.apiConfig.first()
                val preferredMode = settings.translationMode.first()
                val mode = if (translations.available(config)) preferredMode else TranslationMode.ORIGINAL
                val style = settings.readingStyle.first()
                val book = books.book(bookId) ?: run {
                    _state.value = _state.value.copy(opening = false, error = uiText.get(R.string.reader_error_book_missing))
                    return@launch
                }
                books.open(bookId)
                val chapters = books.chapters(bookId)
                val progress = books.progress(bookId)
                val startIndex = startHref
                    ?.takeIf { it.isNotBlank() }
                    ?.let { href -> chapters.indexOfFirst { it.href == href } }
                    ?.takeIf { it >= 0 }
                val progressIndex = chapters.indexOfFirst { it.href == progress?.chapterHref }
                    .let { if (it >= 0) it else 0 }
                val index = startIndex ?: progressIndex
                _state.value = _state.value.copy(
                    book = book,
                    chapters = chapters,
                    toc = books.toc(book, chapters),
                    currentIndex = index,
                    mode = mode,
                    style = style,
                    opening = false,
                )
                val ratio = if (startIndex != null) 0f else ReaderNavigation.clampRatio(progress?.scrollRatio ?: 0f)
                lastRatio = ratio
                observeSettings()
                loadChapter(index, ratio)
                ensureGenre(book)
            } catch (e: CancellationException) {
                _state.value = _state.value.copy(opening = false)
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(opening = false, error = uiText.reason(e, R.string.reader_error_open))
            }
        }
    }

    private fun observeSettings() {
        if (observing) return
        observing = true
        viewModelScope.launch {
            try {
                settings.translationMode.collect { preferred ->
                    val mode = if (translations.available(config)) preferred else TranslationMode.ORIGINAL
                    val current = _state.value
                    if (current.mode != mode) {
                        _state.value = current.copy(mode = mode, modeVersion = current.modeVersion + 1)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = uiText.reason(e, R.string.reader_error_settings_read))
            }
        }
        viewModelScope.launch {
            try {
                settings.readingStyle.collect { style ->
                    val current = _state.value
                    if (current.style != style) {
                        _state.value = current.copy(
                            style = style,
                            styleVersion = current.styleVersion + 1,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = uiText.reason(e, R.string.reader_error_settings_read))
            }
        }
        viewModelScope.launch {
            try {
                settings.playbackSettings.collect { playback ->
                    if (_state.value.playback != playback) {
                        _state.value = _state.value.copy(playback = playback)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = uiText.reason(e, R.string.reader_error_settings_read))
            }
        }
    }

    private var windowJob: Job? = null
    private var windowToken = 0
    private var windowKey: List<String> = emptyList()
    private var lastWindowPids: List<String> = emptyList()
    private var windowSettled = false
    private var genre: String = ""

    /**
     * Paragraphs the repository answers with the original text, keyed by chapter index because a
     * scrolled document holds several chapters whose pids repeat. They never get an injection, so
     * their loading placeholder is dropped as soon as the repository answers.
     */
    private val keptPids = HashMap<Int, HashSet<String>>()

    /**
     * Takes the loading placeholder off paragraphs that will never receive a translation. The pids
     * carry the chapter prefix the page uses, so a scrolled document keeps the mark on the paragraph
     * it belongs to.
     */
    private fun dropWindowPids(domPids: List<String>) {
        val current = _state.value.windowPids
        val answered = domPids.toSet()
        val remaining = current.filterNot { it in answered }
        if (remaining.size == current.size) return
        _state.value = _state.value.copy(
            windowPids = remaining,
            windowMark = _state.value.windowMark + 1,
        )
    }

    private fun ensureGenre(book: BookEntity) {
        if (!translations.available(config)) return
        if (book.documentFormat?.isEbook != true) return
        viewModelScope.launch {
            try {
                val stored = withContext(Dispatchers.IO) { genres.read(bookId) }
                if (stored.isNotBlank()) {
                    genre = stored
                    return@launch
                }
                val sample = _state.value.chapters.firstOrNull()?.plainText.orEmpty().take(100)
                if (sample.isBlank()) return@launch
                val label = translations.classifyGenre(sample, config)
                if (label.isBlank()) return@launch
                withContext(Dispatchers.IO) { genres.write(bookId, label) }
                genre = label
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun loadChapter(index: Int, ratio: Float) {
        val generation = ++loadGeneration
        acceptScroll = false
        windowKey = emptyList()
        windowSettled = false
        lastWindowPids = emptyList()
        windowToken++
        keptPids.clear()
        windowJob?.cancel()
        val chapter = _state.value.chapters.getOrNull(index) ?: run {
            chapterTurn = false
            return
        }
        val book = _state.value.book ?: run {
            chapterTurn = false
            return
        }
        try {
                val payload = books.chapterPayload(book, chapter)
                val stored = books.progress(bookId)
                val clamped = ReaderNavigation.clampRatio(ratio)
                val cached = translations.cachedMap(bookId, chapter.href, config, payload.units)
                val visible = payload.units
                    .filter { cached.containsKey(it.pid) }
                    .associate { it.pid to cached.getValue(it.pid) }
                if (generation != loadGeneration) return
                chapterCache.clear()
                translationCache.clear()
                chapterCache[index] = payload
                translationCache[index] = visible
                documentHead = index
                documentTail = index
                extendJob?.cancel()
                _state.value = _state.value.copy(
                    currentIndex = index,
                    payload = payload,
                    total = payload.units.size,
                    done = visible.size,
                    injections = visible,
                    error = null,
                    reloadToken = _state.value.reloadToken + 1,
                    pendingScrollRatio = if (clamped > 0f) {
                        clamped
                    } else {
                        null
                    },
                    seam = null,
                    neighborInjections = emptyMap(),
                    retainedChapters = null,
                )
                lastRatio = clamped
                if (
                    ReaderProgressRules.shouldPersist(
                        currentHref = chapter.href,
                        storedHref = stored?.chapterHref,
                        newRatio = clamped,
                        storedRatio = stored?.scrollRatio ?: 0f,
                    )
                ) {
                    saveProgress(chapter.href, clamped)
                }
                if (config.autoTranslateOnOpen && ReaderPages.offersChapterTranslate(book.documentFormat)) {
                    translateChapter(requestDownload = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (generation == loadGeneration) {
                    _state.value = _state.value.copy(error = uiText.reason(e, R.string.reader_error_chapter_load))
                }
            } finally {
                chapterTurn = false
            }
    }

    fun jumpToPdfPage(page: Int) {
        _state.value = _state.value.copy(searchPage = page.coerceAtLeast(0), pageJump = _state.value.pageJump + 1)
    }

    fun goToChapter(index: Int) {
        if (index !in _state.value.chapters.indices) return
        if (_state.value.pagePath != null) {
            if (index == _state.value.currentIndex) return
            val href = _state.value.chapters[index].href
            _state.value = _state.value.copy(currentIndex = index, searchPage = null, pageJump = _state.value.pageJump + 1)
            lastRatio = 0f
            viewModelScope.launch {
                try {
                    saveProgress(href, 0f)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
            return
        }
        if (index == _state.value.currentIndex) return
        if (readingJob?.isActive == true) stopReading()
        cancelTranslation()
        tapJobs.forEach { it.cancel() }
        tapJobs.clear()
        saveJob?.cancel()
        val href = currentHref()
        val ratio = lastRatio
        viewModelScope.launch {
            try {
                saveProgress(href, ratio)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            loadChapter(index, 0f)
        }
    }

    fun nextChapter() =
        goToChapter(ReaderNavigation.next(_state.value.currentIndex, _state.value.chapters.size))

    fun previousChapter() = goToChapter(ReaderNavigation.previous(_state.value.currentIndex))

    private var localHintShown = false
    private fun needsOnlineReader(explicit: Boolean): Boolean {
        if (translations.onlineReading()) return false
        if (explicit || !localHintShown) {
            localHintShown = true
            com.tools123.epubreader.data.offline.AiPolicy.notice("请先完成全文翻译，或使用在线 API 进行段落翻译")
        }
        return true
    }

    fun translateChapter() = translateChapter(requestDownload = true)

    private fun translateChapter(requestDownload: Boolean) {
        if (needsOnlineReader(requestDownload)) return
        if (tocHasPriority) return
        if (!translations.available(config)) {
            if (requestDownload) translations.offerDownload(config)
            return
        }
        val payload = _state.value.payload ?: return
        val href = currentHref()
        if (href.isBlank() || _state.value.translating) return
        val generation = ++translationGeneration
        val unitPids = payload.units.mapTo(HashSet()) { it.pid }
        _state.value = _state.value.copy(
            translating = true,
            error = null,
            done = _state.value.injections.keys.count { it in unitPids },
            total = payload.units.size,
        )
        translationJob?.cancel()
        translationJob = viewModelScope.launch {
            try {
                translations
                    .translateChapter(bookId, href, payload.units, config, ReaderContextMap.of(payload.units))
                    .collect { event ->
                        if (generation != translationGeneration) return@collect
                        when (event) {
                            is TranslationEvent.BatchCompleted -> _state.value = _state.value.copy(
                                done = event.done,
                                total = event.total,
                                injections = _state.value.injections + event.translations,
                            )
                            is TranslationEvent.UnitPartial -> Unit // Only completed translations replace source text.
                            is TranslationEvent.KeptOriginal -> _state.value = _state.value.copy(
                                done = _state.value.done + event.pids.size,
                            )
                            is TranslationEvent.UnitFailed -> _state.value = _state.value.copy(
                                translationNotice = uiText.get(event.text),
                            )
                            is TranslationEvent.Failed -> _state.value =
                                _state.value.copy(translationNotice = uiText.get(event.text))
                            TranslationEvent.Completed -> _state.value =
                                _state.value.copy(translating = false)
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == translationGeneration) {
                    _state.value = _state.value.copy(translationNotice = uiText.reason(e, R.string.reader_error_translate))
                }
            } finally {
                if (generation == translationGeneration) {
                    _state.value = _state.value.copy(translating = false)
                }
            }
        }
    }

    fun cancelTranslation() {
        translationGeneration++
        translationJob?.cancel()
        translationJob = null
        _state.value = _state.value.copy(translating = false)
    }

    fun leaveReadingWindow() {
        val unfinished = windowKey.mapNotNull(ReaderChapterHtml::parse)
        val current = _state.value.currentIndex
        val incomplete = unfinished.filter { (chapter, pid) ->
            chapter == current && pid !in translationCache[chapter].orEmpty()
        }.map { it.second }.toSet()
        windowToken++
        windowJob?.cancel()
        windowJob = null
        windowKey = emptyList()
        windowSettled = false
        lastWindowPids = emptyList()
        translations.cancelBackgroundReading(bookId)
        _state.value = _state.value.copy(injections = _state.value.injections - incomplete,
            windowPids = emptyList(), windowMark = _state.value.windowMark + 1)
    }

    fun onScrollRush() {
        if (tocHasPriority) return
        // Discard the old viewport, but let the active paragraph finish.
        lastWindowPids = emptyList()
    }

    fun clearTranslationNotice() { _state.value = _state.value.copy(translationNotice = null) }

    fun onVisiblePages(pids: List<String>) {
        if (tocHasPriority) { lastWindowPids = pids; return }
        if (!translations.available(config)) return
        if (!acceptScroll) return
        lastWindowPids = pids
        val book = _state.value.book ?: return
        if (!ReaderPages.followsPages(book.documentFormat)) return
        if (_state.value.mode == TranslationMode.ORIGINAL) return
        if (windowJob?.isActive == true) return
        val current = _state.value.currentIndex
        val next = pids.firstNotNullOfOrNull { dom ->
            val (index, pid) = ReaderChapterHtml.parse(dom) ?: (current to dom)
            val known = if (index == current) _state.value.injections else translationCache[index].orEmpty()
            if (pid in known || pid in keptPids[index].orEmpty()) return@firstNotNullOfOrNull null
            val payload = chapterCache[index] ?: _state.value.payload?.takeIf { index == current }
            val unit = payload?.units?.find { it.pid == pid } ?: return@firstNotNullOfOrNull null
            if (windowSettled && windowKey == listOf(ReaderChapterHtml.domPid(index, pid))) null else index to unit
        } ?: return
        if (needsOnlineReader(false)) return
        val (chapterIndex, unit) = next
        val units = listOf(unit)
        val key = listOf(unit.pid)
        val href = _state.value.chapters.getOrNull(chapterIndex)?.href ?: return
        windowKey = listOf(ReaderChapterHtml.domPid(chapterIndex, unit.pid))
        windowSettled = false
        val generation = ++windowToken
        val loaded = loadGeneration
        val bookGenre = genre
        val domPids = key.map { ReaderChapterHtml.domPid(chapterIndex, it) }
        _state.value = _state.value.copy(windowPids = domPids, windowMark = _state.value.windowMark + 1)
        windowJob = viewModelScope.launch {
            try {
                translations.translateChapter(
                    bookId,
                    href,
                    units,
                    config,
                    emptyMap(),
                    bookGenre,
                    sticky = true,
                ).collect { event ->
                    if (generation != windowToken || loaded != loadGeneration) return@collect
                    if (event is TranslationEvent.BatchCompleted) {
                        translationCache[chapterIndex] = translationCache[chapterIndex].orEmpty() + event.translations
                    }
                    // The reader moved on to another chapter while this paragraph was in flight. Its
                    // answer still reaches the cache, but it must not be written into the chapter that
                    // is on screen now: paragraphs of every chapter are numbered from the start.
                    if (event is TranslationEvent.UnitFailed || event is TranslationEvent.Failed) {
                        // Automatic retries on every viewport report would keep charging for the same failure.
                        keptPids.getOrPut(chapterIndex) { HashSet() }.addAll(key)
                    }
                    if (_state.value.currentIndex != chapterIndex) {
                        when (event) {
                            is TranslationEvent.BatchCompleted -> _state.value = _state.value.copy(neighborInjections =
                                event.translations.mapKeys { ReaderChapterHtml.domPid(chapterIndex, it.key) })
                            is TranslationEvent.KeptOriginal -> keptPids.getOrPut(chapterIndex) { HashSet() }.addAll(event.pids)
                            is TranslationEvent.Failed -> _state.value = _state.value.copy(translationNotice = uiText.get(event.text))
                            else -> Unit
                        }
                        return@collect
                    }
                    when (event) {
                        is TranslationEvent.BatchCompleted -> _state.value = _state.value.copy(
                            injections = _state.value.injections + event.translations,
                        )
                        is TranslationEvent.UnitPartial -> Unit // Only completed translations replace source text.
                        is TranslationEvent.KeptOriginal -> {
                            keptPids.getOrPut(chapterIndex) { HashSet() }.addAll(event.pids)
                            dropWindowPids(domPids)
                        }
                        is TranslationEvent.UnitFailed -> _state.value = _state.value.copy(
                            translationNotice = uiText.get(event.text),
                        )
                        is TranslationEvent.Failed -> _state.value = _state.value.copy(
                            translationNotice = uiText.get(event.text),
                            windowPids = emptyList(),
                            windowMark = _state.value.windowMark + 1,
                        )
                        else -> Unit
                    }
                }
                if (generation == windowToken) windowSettled = true
            } catch (e: CancellationException) {
                if (generation == windowToken) {
                    windowSettled = false
                    windowKey = emptyList()
                }
                throw e
            } catch (e: Exception) {
                if (generation == windowToken && loaded == loadGeneration) {
                    windowSettled = true
                    _state.value = _state.value.copy(
                        translationNotice = uiText.reason(e, R.string.reader_error_translate),
                        windowPids = emptyList(),
                        windowMark = _state.value.windowMark + 1,
                    )
                }
            } finally {
                if (generation == windowToken) dropWindowPids(domPids)
            }
        }
    }

    fun translatePhrase(text: String, onResult: (String?, String?) -> Unit) {
        if (!translations.available(config)) {
            if (text.isNotBlank()) translations.offerDownload(config)
            onResult(null, "翻译服务暂不可用。")
            return
        }
        val phrase = text.trim()
        if (phrase.isEmpty()) {
            onResult(null, null)
            return
        }
        val href = currentHref().ifBlank { "phrase" }
        viewModelScope.launch {
            try {
                val value = translations.translateOne(
                    bookId = bookId,
                    chapterHref = href,
                    unit = TranslateUnit("phrase", phrase),
                    config = config,
                )
                onResult(value, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onResult(null, uiText.reason(e, R.string.reader_error_translate))
            }
        }
    }

    fun onParagraphTap(pid: String) {
        if (tocHasPriority) return
        if (!translations.onlineReading()) {
            val cached = _state.value.injections[pid]
            if (cached != null) _state.value = _state.value.copy(tapInjection = pid to cached, tapVersion = _state.value.tapVersion + 1)
            else needsOnlineReader(true)
            return
        }
        if (!translations.available(config)) {
            if (pid.isNotBlank()) translations.offerDownload(config)
            return
        }
        if (pid.isBlank()) return
        val payload = _state.value.payload ?: return
        val unit = payload.units.firstOrNull { it.pid == pid } ?: return
        val href = currentHref()
        if (href.isBlank()) return
        val generation = loadGeneration
        val job = viewModelScope.launch {
            try {
                val text = translations.translateOne(
                    bookId = bookId,
                    chapterHref = href,
                    unit = unit,
                    config = config,
                    genre = genre,
                )
                if (generation == loadGeneration) {
                    _state.value = _state.value.copy(
                        injections = _state.value.injections + (pid to text),
                        tapInjection = pid to text,
                        tapVersion = _state.value.tapVersion + 1,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == loadGeneration) {
                    _state.value = _state.value.copy(
                        translationNotice = uiText.reason(e, R.string.reader_error_translate),
                    )
                }
            }
        }
        tapJobs += job
        job.invokeOnCompletion { tapJobs.remove(job) }
    }

    fun retry(pid: String) = onParagraphTap(pid)

    fun onChapterEnd() = extendDocument(forward = true)

    internal suspend fun engineChapter(index: Int): EngineChapter = withContext(Dispatchers.Main) {
        val book = requireNotNull(_state.value.book)
        val chapter = _state.value.chapters[index]
        val payload = chapterCache[index] ?: books.chapterPayload(book, chapter).also { chapterCache[index] = it }
        val cached = translationCache[index] ?: translations.cachedMap(bookId, chapter.href, config, payload.units)
            .also { translationCache[index] = it }
        // The renderer has its own loaded-document window. Keep a small payload cache for translation/TTS.
        if (chapterCache.size > 12) {
            val remove = chapterCache.keys.filter { it != index && it != _state.value.currentIndex }
                .sortedByDescending { kotlin.math.abs(it - index) }.take(chapterCache.size - 12)
            remove.forEach { chapterCache.remove(it); translationCache.remove(it) }
        }
        EngineChapter(payload, cached, payload.language, targetLanguageTag)
    }

    fun onChapterStart() = extendDocument(forward = false)

    fun focusChapter(index: Int) {
        if (index == _state.value.currentIndex) return
        val payload = chapterCache[index] ?: return
        // The reader moved to another chapter. The paragraph that is still in flight keeps filling the
        // repository cache, but its placeholder belongs to the chapter the reader left, so the page
        // drops it and the next report starts the paragraph the reader is actually on.
        windowKey = emptyList()
        windowSettled = false
        _state.value = _state.value.copy(
            currentIndex = index,
            payload = payload,
            injections = translationCache[index].orEmpty(),
            total = payload.units.size,
            done = translationCache[index]?.size ?: 0,
            error = null,
            windowPids = emptyList(),
            windowMark = _state.value.windowMark + 1,
        )
        trimChapterWindow()
    }

    fun consumeSeam() {
        if (_state.value.seam != null) _state.value = _state.value.copy(seam = null)
    }

    private fun trimChapterWindow() {
        if (_state.value.seam != null || readingJob?.isActive == true) return
        val index = _state.value.currentIndex
        if (documentHead < 0 || index !in documentHead..documentTail) return
        val first = maxOf(documentHead, index - 2)
        val last = minOf(documentTail, index + 2)
        if (first == documentHead && last == documentTail) return
        documentHead = first
        documentTail = last
        chapterCache.keys.retainAll((first..last).toSet())
        translationCache.keys.retainAll((first..last).toSet())
        _state.value = _state.value.copy(retainedChapters = first..last)
    }

    private fun extendDocument(forward: Boolean) {
        if (chapterTurn || readingJob?.isActive == true || !acceptScroll) return
        if (documentHead < 0) return
        val target = if (forward) documentTail + 1 else documentHead - 1
        if (target !in _state.value.chapters.indices) return
        if (target in documentHead..documentTail) return
        if (_state.value.seam != null) return
        if (extendJob?.isActive == true) return
        val book = _state.value.book ?: return
        val chapter = _state.value.chapters[target]
        extendJob = viewModelScope.launch {
            try {
                val payload = chapterCache[target] ?: books.chapterPayload(book, chapter).also { chapterCache[target] = it }
                if (!translationCache.containsKey(target)) {
                    translationCache[target] = translations.cachedMap(bookId, chapter.href, config, payload.units)
                }
                if (forward) documentTail = target else documentHead = target
                val token = ++seamToken
                _state.value = _state.value.copy(
                    seam = ChapterSeam(
                        index = target,
                        html = payload.html,
                        append = forward,
                        token = token,
                        translations = translationCache[target].orEmpty(),
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(translationNotice = uiText.reason(e, R.string.reader_error_chapter_load))
            }
        }
    }

    fun notePdfPage(page: Int) {
        val chapters = _state.value.chapters
        if (_state.value.pagePath == null || chapters.isEmpty()) return
        val size = PdfPagePlan.PAGES_PER_CHAPTER
        val index = PageReadPosition.chapterFor(page, size, chapters.size)
        val ratio = PageReadPosition.ratioInChapter(page, size)
        val href = chapters[index].href
        val moved = index != _state.value.currentIndex
        if (moved) {
            _state.value = _state.value.copy(currentIndex = index)
        }
        if (!moved && ratio == lastRatio) return
        lastRatio = ratio
        saveJob?.cancel()
        val order = progressOrder.incrementAndGet()
        saveJob = viewModelScope.launch {
            delay(800)
            saveProgress(href, ratio, order)
        }
    }

    fun onScrollProgress(ratio: Float) {
        if (!acceptScroll) return
        val clamped = ReaderNavigation.clampRatio(ratio)
        val href = currentHref()
        val chapterChanged = href != lastScrollHref
        if (clamped == lastRatio && !chapterChanged) return
        lastScrollHref = href
        lastRatio = clamped
        saveJob?.cancel()
        val order = progressOrder.incrementAndGet()
        saveJob = viewModelScope.launch {
            if (!chapterChanged) delay(800)
            saveProgress(href, clamped, order)
        }
    }

    fun currentRatio(): Float = lastRatio

    fun onChapterReady() {
        acceptScroll = true
    }

    private suspend fun saveProgress(href: String, ratio: Float, order: Long = progressOrder.incrementAndGet()) {
        if (href.isBlank()) return
        try {
            progressLock.withLock {
                val previous = savedOrder[bookId]
                if (previous == null || sessionOrder > previous.first || (sessionOrder == previous.first && order > previous.second)) {
                    books.saveProgress(bookId, href, ReaderNavigation.clampRatio(ratio))
                    savedOrder[bookId] = sessionOrder to order
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _state.value = _state.value.copy(error = uiText.reason(e, R.string.reader_error_save_progress))
        }
    }

    fun onSelection(selection: ReaderEvent.Selection) = Unit

    fun switchMode(mode: TranslationMode): Boolean {
        if (mode != TranslationMode.ORIGINAL && !translations.available(config)) {
            translations.offerDownload(config)
            return false
        }
        viewModelScope.launch {
            try {
                settings.setTranslationMode(mode)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = uiText.reason(e, R.string.reader_error_save_settings))
            }
        }
        _state.value = _state.value.copy(mode = mode, modeVersion = _state.value.modeVersion + 1)
        return true
    }

    fun updateStyle(style: ReadingStyle) {
        viewModelScope.launch {
            try {
                settings.setReadingStyle(style)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = uiText.reason(e, R.string.reader_error_save_settings))
            }
        }
        _state.value = _state.value.copy(style = style, styleVersion = _state.value.styleVersion + 1)
    }

    fun consumeInjections() {
        _state.value = _state.value.copy(injections = emptyMap())
    }

    fun consumeError() {
        _state.value = _state.value.copy(error = null)
    }

    fun consumeReload() {
        _state.value = _state.value.copy(reloadToken = 0)
    }

    fun consumePendingScrollRatio() {
        if (_state.value.pendingScrollRatio != null) {
            _state.value = _state.value.copy(pendingScrollRatio = null)
        }
    }

    private fun currentHref(): String =
        _state.value.chapters.getOrNull(_state.value.currentIndex)?.href.orEmpty()

    fun startReading(startPid: String) {
        if (readingJob?.isActive == true) return
        val payload = _state.value.payload ?: run {
            if (_state.value.pagePath != null) {
                _state.value = _state.value.copy(error = uiText.get(noSpeechMessage()))
            }
            return
        }
        val speakable = speakableUnits(payload.units)
        if (speakable.isEmpty()) {
            _state.value = _state.value.copy(error = uiText.get(noSpeechMessage()))
            return
        }
        val languageTag = _state.value.payload?.language ?: "und"
        val api = config.normalized()
        readingJob = viewModelScope.launch {
            val player = speech.playerFor(
                settings.speechSettings.first(),
                api,
                settings.playbackSettings.first(),
            )
            readingPlayer = player
            try {
                var units = speakable
                var chapterIndex = _state.value.currentIndex
                var nextPid = startPid
                while (true) {
                    val first = units.indexOfFirst { it.pid == nextPid }.coerceAtLeast(0)
                    val remaining = units.drop(first)
                    val spokenLanguage = remaining.mapNotNull { it.language }.distinct().let { tags ->
                        when (tags.size) { 0 -> languageTag; 1 -> tags.first(); else -> "und" }
                    }
                    player.prepare(spokenLanguage)?.let { problem ->
                        _state.value = _state.value.copy(error = uiText.get(problem))
                        return@launch
                    }
                    val failure = player.speakSequence(remaining.map { it.text }) { index ->
                        _state.value = _state.value.copy(reading = true, speechPid = remaining[index].pid)
                    }
                    if (failure != null) {
                        _state.value = _state.value.copy(error = uiText.get(failure))
                        return@launch
                    }
                    val following = chapterIndex + 1
                    if (following > _state.value.chapters.lastIndex) break
                    if (!isActive) break
                    val leavingHref = currentHref()
                    val leavingRatio = lastRatio
                    saveProgress(leavingHref, leavingRatio)
                    cancelTranslation()
                    tapJobs.forEach { it.cancel() }
                    tapJobs.clear()
                    loadChapter(following, 0f)
                    if (!isActive) break
                    val loaded = withTimeoutOrNull(SPEECH_CHAPTER_LOAD_MILLIS) {
                        state.first { it.payload != null && it.currentIndex == following }.payload
                    } ?: run {
                        _state.value = _state.value.copy(error = _state.value.error ?: uiText.get(R.string.reader_error_chapter_load))
                        null
                    }
                    if (loaded == null) break
                    chapterIndex = following
                    nextPid = ""
                    units = speakableUnits(loaded.units)
                    if (units.isEmpty()) continue
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = _state.value.copy(
                    error = uiText.reason(e, R.string.error_speech_playback_failed),
                )
            } finally {
                speech.endSession(player)
                readingPlayer = null
                _state.value = _state.value.copy(reading = false, speechPid = null)
            }
        }
    }

    fun stopReading() {
        if (readingJob == null) return
        readingJob?.cancel()
        readingJob = null
        readingPlayer?.stop()
        _state.value = _state.value.copy(reading = false, speechPid = null)
    }

    private fun speakableUnits(units: List<TranslateUnit>): List<TranslateUnit> =
        units.filter { it.imageRef == null && it.text.isNotBlank() }

    private fun noSpeechMessage(): Int =
        if (_state.value.book?.documentFormat == BookFormat.PDF) {
            R.string.reader_speech_image_pages
        } else {
            R.string.reader_speech_no_text
        }

    override fun onCleared() {
        translations.cancelBackgroundReading(bookId)
        com.tools123.epubreader.data.offline.AiPolicy.auto(false, "reader:$bookId")
        translationJob?.cancel()
        saveJob?.cancel()
        stopReading()
        persistProgress()
        super.onCleared()
    }

    fun persistProgress() {
        // During chapter loading the new href and the old scroll position do not belong together.
        if (!acceptScroll && _state.value.pagePath == null) return
        val href = currentHref()
        if (href.isBlank()) return
        val ratio = ReaderNavigation.clampRatio(lastRatio)
        val order = progressOrder.incrementAndGet()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            saveProgress(href, ratio, order)
        }
    }

    companion object {
        private val progressLock = kotlinx.coroutines.sync.Mutex()
        private val progressOrder = java.util.concurrent.atomic.AtomicLong()
        private val savedOrder = mutableMapOf<String, Pair<Long, Long>>()
        private const val SPEECH_CHAPTER_LOAD_MILLIS = 15_000L

        fun factory(
            bookId: String,
            books: BookRepository,
            translations: TranslationRepository,
            settings: SettingsStore,
            uiText: UiText,
            speech: SpeechHub,
            genres: BookGenreStore,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ReaderViewModel(bookId, books, translations, settings, uiText, speech, genres) as T
        }
    }
}
