package com.tools123.epubreader.ui.browser

import com.tools123.epubreader.data.prefs.BrowserSitePreferences
import com.tools123.epubreader.data.prefs.SiteTranslationPreference
import com.tools123.epubreader.data.prefs.SiteTranslationMode

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.core.reason
import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.data.prefs.NavChanges
import com.tools123.epubreader.data.prefs.NavRecents
import com.tools123.epubreader.data.prefs.NavSection
import com.tools123.epubreader.data.prefs.NavStore
import com.tools123.epubreader.data.web.WebAnswerSink
import com.tools123.epubreader.data.web.WebTextTranslator
import com.tools123.epubreader.net.TranslationErrorKind
import com.tools123.epubreader.net.TranslationException
import com.tools123.epubreader.ui.shelf.LanguageChoices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class LoadCall(val url: String, val id: Int)

data class BrowserUiState(
    val address: String = "",
    val url: String = "",
    val title: String = "",
    val sitePreference: SiteTranslationPreference = SiteTranslationPreference(),
    val targetLanguage: String = "",
    val loading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val translateOn: Boolean = true,
    val navVisible: Boolean = true,
    val aiVisible: Boolean = true,
    val translated: Int = 0,
    val translationRequest: Int = 0,
    val waiting: Int = 0,
    /** What the page script translates with: the reader's language, and what the page shows on failure. */
    val translationReady: Boolean = false,
    val webConfig: WebTranslateConfig = WebTranslateConfig(),
    val load: LoadCall? = null,
    val error: String? = null,
)

class BrowserViewModel(
    private val uiText: UiText,
    private val configProvider: suspend () -> ApiConfig,
    private val translator: WebTextTranslator,
    private val navStore: NavStore,
    private val rememberWebPage: (String, String) -> Unit = { _, _ -> },
    startInWeb: Boolean = false,
    private val taskProfile: String? = null,
    private val translationAllowed: (Boolean) -> Boolean = { true },
) : ViewModel() {

    private var retainedController: BrowserWebViewController? = null
    private var sitePreferences = BrowserSitePreferences()
    private var siteRulesLoaded = false
    private var manualGeneration: Long? = null
    private var explicitStartPending = false
    private var settingsSequence = 0L
    private var browserVisible = false
    /** The reader's global choice, not this page's: persists until the menu flips it back. */
    private var translatePref = true
    private var displayPref = WebTranslateConfig.DISPLAY_TRANSLATION

    fun onBrowserOpened() {
        browserVisible = true
        rememberVisiblePage()
    }

    fun pageController(context: android.content.Context): BrowserWebViewController =
        retainedController ?: BrowserWebViewController(BrowserScript.load(context.applicationContext), taskProfile).also { controller ->
            retainedController = controller
            controller.onState = ::onPageState
            controller.onBatch = ::onBatch
            controller.onBatchCancel = ::cancelBatch
            controller.onLoadFailed = ::onLoadFailed
        }

    fun releaseParkedPage() {
        if (retainedController?.releaseParkedView() == true) cancelBatches()
    }

    override fun onCleared() {
        if (taskProfile == null) com.tools123.epubreader.data.offline.AiPolicy.auto(false)
        cancelBatches()
        retainedController?.destroy()
        retainedController = null
    }

    private val _state = MutableStateFlow(BrowserUiState(aiVisible = !startInWeb, translateOn = taskProfile == null))
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()

    private val _navItems = MutableStateFlow(NavCatalog.items(NavChanges()))
    val navItems: StateFlow<List<NavItem>> = _navItems.asStateFlow()

    private var changes = NavChanges()

    private val _recentSites = MutableStateFlow<List<NavItem>>(emptyList())
    val recentSites: StateFlow<List<NavItem>> = _recentSites.asStateFlow()

    private var recents = NavRecents()

    init {
        if (taskProfile == null) viewModelScope.launch {
            navStore.navChanges.collect { saved ->
                changes = saved
                _navItems.value = NavCatalog.items(saved)
            }
        }
        if (taskProfile == null) viewModelScope.launch {
            navStore.navRecents.collect { saved ->
                recents = saved
                _recentSites.value = saved.sites.map(NavCatalog::recentItem)
            }
        }
        refreshSettings()
    }

    private var loadSeq = 0

    private var generation = 0L

    /** One job per batch of page words, so leaving a page stops the model part-way through a batch. */
    private val batchJobs = mutableMapOf<String, Job>()

    /**
     * The batches the page is still waiting on, by id. A batch taken out of here is words nobody wants
     * any more, so it is stopped before any of it reaches the model.
     */
    private val askedFor = mutableMapOf<String, Long>()
    private var requestSequence = 0L

    /**
     * Holds the model for one batch of page words at a time.
     *
     * The page script keeps a couple of batches in flight, and the phone answers them with one model:
     * running them together just splits that model between them, so the words the reader is looking at
     * arrive later than they would one batch at a time.
     */
    private val translateGate = Mutex()
    init { viewModelScope.launch { navStore.browserSitePreferences.collect {
        sitePreferences = it
        siteRulesLoaded = true
        refreshSettings(applySiteRule = true)
    } } }

    init { if (taskProfile == null) viewModelScope.launch { navStore.browserTranslateOn.collect { on ->
        // Our own writes echo back here; the state already reflects them.
        if (on == translatePref) return@collect
        translatePref = on
        if (siteRulesLoaded) applyTranslatePreference()
    } } }

    init { if (taskProfile == null) viewModelScope.launch { navStore.browserDisplayMode.collect { stored ->
        val mode = stored.takeIf { it in DISPLAY_MODES } ?: WebTranslateConfig.DISPLAY_TRANSLATION
        if (mode == displayPref) return@collect
        displayPref = mode
        applyDisplayMode(mode)
    } } }

    init { if (taskProfile == null) viewModelScope.launch {
        state.map { it.translateOn }.distinctUntilChanged().collect {
            com.tools123.epubreader.data.offline.AiPolicy.auto(it)
        }
    } }

    fun editAddress(value: String) {
        _state.value = _state.value.copy(address = value)
    }

    fun openTypedAddress() {
        val target = BrowserSites.resolve(_state.value.address) ?: return
        open(target)
    }

    fun capturePageForChat(done: (org.json.JSONObject?) -> Unit) {
        val current = state.value
        if (current.navVisible || current.aiVisible || !BrowserNavigation.isWebUrl(current.url)) {
            done(null)
            return
        }
        val fallback = org.json.JSONObject().put("url", current.url).put("title", current.title).put("text", "")
        val view = retainedController?.webView
        if (view == null || current.error != null) { done(fallback); return }
        // Take the URL and rendered text together, including same-document navigation.
        view.evaluateJavascript("""(()=>{const el=document.querySelector('article,main,[role="main"]')||document.body;
            return {url:location.href,title:document.title,text:(el?.innerText||'').slice(0,24000)}})()""") { raw ->
            val page = runCatching { org.json.JSONObject(raw) }.getOrNull()
            done(page?.takeIf { BrowserNavigation.isWebUrl(it.optString("url")) } ?: fallback)
        }
    }

    fun openShortcut(url: String) = open(url)

    fun toggleAiNavigation() {
        cancelBatches()
        _state.value = _state.value.copy(aiVisible = !_state.value.aiVisible)
        rememberVisiblePage()
    }

    fun rememberVisiblePage() {
        if (taskProfile != null) return
        val current = _state.value
        if (browserVisible && !current.aiVisible && !current.navVisible && !current.loading && current.error == null &&
            BrowserNavigation.isWebUrl(current.url)) rememberWebPage(current.url, current.title)
    }

    /** Returns false only when the AI page has reached the Files boundary. */
    fun navigateBack(goBackInPage: () -> Boolean): Boolean {
        val current = _state.value
        if (current.aiVisible) return false
        if (current.navVisible) {
            cancelBatches()
            _state.value = current.copy(aiVisible = true)
        } else if (!goBackInPage()) {
            openNavigation()
        }
        return true
    }

    fun openNavigation() {
        generation++
        cancelBatches()
        retainedController?.closePage()
        _state.value = _state.value.copy(aiVisible = false, navVisible = true, loading = false, error = null,
            address = "", url = "", title = "", canGoBack = false, canGoForward = false, load = null,
            translated = 0, waiting = 0)
    }

    fun addSite(name: String, address: String, section: NavSection): Boolean {
        val taken = _navItems.value.filter { it.section != NavSection.FAVORITES }.map { BrowserSites.hostOf(it.url).lowercase() }.toSet()
        val site = NavCatalog.customSite(name, address, section, taken) ?: return false
        if (_navItems.value.any { it.id == site.id }) return false
        writeChanges { it.copy(added = it.added + site) }
        return true
    }

    suspend fun bookmarkPage(title: String, url: String): Boolean {
        val host = android.net.Uri.parse(url).host ?: return false
        val site = com.tools123.epubreader.data.prefs.NavSite("bookmark:$url", title.ifBlank { host }, url, NavSection.FAVORITES)
        var added = false
        navStore.updateNavChanges { current ->
            added = current.added.none { it.id == site.id }
            if (added) current.copy(added = current.added + site) else current
        }
        return added
    }

    fun removeSites(items: List<NavItem>) {
        val ids = items.map { it.id }.toSet()
        val builtins = items.filter { it.builtin }.map { it.id }
        writeChanges { current ->
            current.copy(added = current.added.filterNot { it.id in ids },
                removed = (current.removed + builtins).distinct())
        }
    }

    fun restoreNavigation() = writeChanges { current ->
        NavChanges(added = current.added.filter { it.section == NavSection.FAVORITES })
    }

    private fun writeChanges(transform: (NavChanges) -> NavChanges) {
        changes = transform(changes)
        _navItems.value = NavCatalog.items(changes)
        viewModelScope.launch { navStore.updateNavChanges(transform) }
    }

    private fun recordUsage(url: String) { if (taskProfile == null) writeRecents(recents.used(url)) }

    fun removeRecent(item: NavItem) = writeRecents(recents.cleared(item.url))

    private fun writeRecents(next: NavRecents) {
        if (next == recents) return
        recents = next
        _recentSites.value = next.sites.map(NavCatalog::recentItem)
        viewModelScope.launch { navStore.setNavRecents(next) }
    }

    fun setTranslateOn(value: Boolean) {
        if (value && !translationAllowed(true)) {
            disableDeniedTranslation()
            return
        }
        manualGeneration = generation.takeIf { value }
        com.tools123.epubreader.data.offline.AiPolicy.auto(value)
        if (!_state.value.translateOn && !value) return
        if (taskProfile == null) {
            translatePref = value
            viewModelScope.launch { navStore.setBrowserTranslateOn(value) }
        }
        if (value) {
            refreshSettings()
        } else {
            cancelBatches()
        }
        _state.value = _state.value.copy(translateOn = value)
    }

    private fun disableDeniedTranslation() {
        manualGeneration = null
        explicitStartPending = false
        cancelBatches()
        retainedController?.stopTranslate()
        _state.value = _state.value.copy(translateOn = false, error = null)
    }

    private fun autoEnabled(mode: SiteTranslationMode): Boolean =
        mode != SiteTranslationMode.NEVER && (mode == SiteTranslationMode.ALWAYS || translatePref) &&
            translationAllowed(false)

    /** A global choice: the next browser page, and the next app run, keep it. */
    private fun applyTranslatePreference() {
        val enabled = autoEnabled(_state.value.sitePreference.mode)
        if (enabled == _state.value.translateOn) return
        if (!enabled) cancelBatches()
        _state.value = _state.value.copy(translateOn = enabled)
    }

    private fun applyDisplayMode(mode: String) {
        if (_state.value.webConfig.displayMode == mode) return
        _state.value = _state.value.copy(webConfig = _state.value.webConfig.copy(displayMode = mode))
        retainedController?.setDisplayMode(mode)
    }

    private fun persistDisplayMode(mode: String) {
        displayPref = mode
        if (taskProfile == null) viewModelScope.launch { navStore.setBrowserDisplayMode(mode) }
    }

    fun retryFailed() {
        _state.value = _state.value.copy(error = null)
        if (!_state.value.translateOn) setTranslateOn(true)
        else retainedController?.retryFailed()
    }

    fun translateScope(scope: String) {
        require(scope == "screen" || scope == "page")
        persistDisplayMode(WebTranslateConfig.DISPLAY_TRANSLATION)
        _state.value = _state.value.copy(webConfig = _state.value.webConfig.copy(scope = scope,
            displayMode = WebTranslateConfig.DISPLAY_TRANSLATION))
        setTranslateOn(true)
        if (!_state.value.translateOn) return
        if (_state.value.translationReady) retainedController?.startTranslate(_state.value.webConfig) else explicitStartPending = true
    }

    fun setDisplayMode(mode: String) {
        require(mode in DISPLAY_MODES)
        persistDisplayMode(mode)
        _state.value = _state.value.copy(webConfig = _state.value.webConfig.copy(displayMode = mode))
        retainedController?.setDisplayMode(mode)
    }

    fun toggleTranslate() = setTranslateOn(!_state.value.translateOn)

    /**
     * Reads the reader's translation settings again. A page is translated with what was true when it
     * was opened, which is what keeps one page in one language while it is being read.
     */
    fun setSitePreference(preference: SiteTranslationPreference) {
        val url = _state.value.url.ifBlank { _state.value.load?.url.orEmpty() }
        val enabling = preference.mode == SiteTranslationMode.ALWAYS && sitePreferences.forUrl(url).mode != SiteTranslationMode.ALWAYS
        if (enabling && !translationAllowed(true)) {
            disableDeniedTranslation()
            return
        }
        if (enabling) manualGeneration = generation
        sitePreferences = sitePreferences.with(url, preference)
        val saved = sitePreferences
        cancelBatches()
        refreshSettings(applySiteRule = true)
        viewModelScope.launch { navStore.setBrowserSitePreferences(saved) }
    }

    private fun refreshSettings(applySiteRule: Boolean = false) {
        if (!siteRulesLoaded) return
        val current = _state.value
        val url = current.url.ifBlank { current.load?.url.orEmpty() }
        val preference = sitePreferences.forUrl(url)
        if (applySiteRule) {
            retainedController?.stopTranslate()
            val enabled = when {
                preference.mode == SiteTranslationMode.NEVER -> false
                manualGeneration == generation -> translationAllowed(true)
                taskProfile != null -> current.translateOn && translationAllowed(false)
                else -> autoEnabled(preference.mode)
            }
            if (!enabled) cancelBatches()
            _state.value = _state.value.copy(sitePreference = preference, translateOn = enabled, translationReady = false)
        }
        val sequence = ++settingsSequence
        viewModelScope.launch {
            val global = runCatching { configProvider() }.getOrNull() ?: return@launch
            if (sequence != settingsSequence) return@launch
            val config = sitePreferences.config(url, global)
            val next = WebTranslateConfig(
                displayMode = _state.value.webConfig.displayMode,
                scope = _state.value.webConfig.scope,
                // A language tag rather than the name the settings keep: the page script judges a
                // word-run by its language, and leaves words in the reader's own language alone.
                target = LanguageChoices.tagFor(config.targetLanguage),
                // 带样式翻译 keeps the page's own links and emphasis by carrying {{1}} placeholders
                // through the answer. A text model does that; the phone's own small model drops them.
                richText = false,
                errorText = uiText.get(R.string.browser_gloss_failed),
            )
            _state.value = _state.value.copy(sitePreference = preference, targetLanguage = config.targetLanguage, webConfig = next, translationReady = true)
            if (explicitStartPending) {
                explicitStartPending = false
                if (_state.value.translateOn) retainedController?.startTranslate(next)
            }
        }
    }

    fun consumeError() {
        _state.value = _state.value.copy(error = null)
    }

    fun onPageState(next: PageState) {
        val current = _state.value
        val url = next.url.ifBlank { current.url }
        val moved = url != current.url
        if (moved) {
            generation++
            // The page those words came from is gone, so a batch still being translated has nowhere
            // to be put down.
            cancelBatches()
        }
        val typedDraft = current.address.isNotBlank() &&
            current.address != current.url &&
            current.address != current.load?.url
        _state.value = _state.value.copy(
            url = url,
            address = if (typedDraft) current.address else url,
            title = next.title.ifBlank { current.title },
            loading = next.loading,
            canGoBack = next.canGoBack,
            canGoForward = next.canGoForward,
            translated = if (moved) 0 else current.translated,
            waiting = if (moved) 0 else current.waiting,
        )
        if (moved) refreshSettings(applySiteRule = true)
        if (!next.loading && url.isNotBlank()) recordUsage(url)
        if (moved || current.loading || current.title != next.title) rememberVisiblePage()
    }

    fun onLoadFailed(detail: String) {
        _state.value = _state.value.copy(
            loading = false,
            error = uiText.get(R.string.browser_error_load, detail.ifBlank { uiText.get(R.string.unknown_error) }),
        )
    }

    /**
     * Translates one batch of page words, answering the page while it goes.
     *
     * [answer] is the only way back into that part of the page. It goes quiet by itself once the page
     * has moved on, and the job is cancelled then, so words nobody is waiting for cost no more of the
     * phone's model than they already have.
     *
     * The page dispatches one segment at a time. Keep [translateGate] as a second safeguard
     * so a stale bridge callback cannot run two translations against the same model.
     */
    fun onBatch(batch: WebBatch, answer: WebAnswerSink) {
        if (batch.pieces.isEmpty()) {
            answer.finish()
            return
        }
        if (!_state.value.translationReady || !_state.value.translateOn) {
            answer.fail(uiText.get(R.string.browser_error_translate))
            return
        }
        val page = generation
        val pageUrl = _state.value.url
        val preferences = sitePreferences
        val size = batch.pieces.size
        batchJobs.values.removeAll { !it.isActive }
        val token = ++requestSequence
        batchJobs.remove(batch.requestId)?.cancel()
        askedFor[batch.requestId] = token
        _state.value = _state.value.copy(waiting = _state.value.waiting + size, translationRequest = _state.value.translationRequest + 1, error = null)
        batchJobs[batch.requestId] = viewModelScope.launch {
            val answered = try {
                translateGate.withLock {
                    // Checked again here because waiting for the model is where a batch can be dropped:
                    // the page moved on, or the browser was closed, while this batch queued its turn.
                    if (askedFor[batch.requestId] != token) {
                        throw CancellationException("the page stopped wanting this batch")
                    }
                    kotlinx.coroutines.withTimeout(240_000L) {
                        kotlinx.coroutines.withContext(com.tools123.epubreader.net.BrowserTranslationRequest) {
                            translator.translate(batch.pieces, preferences.config(pageUrl, configProvider()), answer, sourceUrl = pageUrl)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                finishWaiting(batch.requestId, token, size)
                if (page == generation) _state.value = _state.value.copy(error = "此段翻译超时，已保留完成内容；可重试失败段落")
                answer.fail("此段翻译超时，请重试")
                return@launch
            } catch (e: CancellationException) {
                finishWaiting(batch.requestId, token, size)
                // A retained WebView still owns the pending promise when another screen opens.
                if (page == generation) answer.fail("翻译已取消")
                throw e
            } catch (e: com.tools123.epubreader.net.BrowserTranslationAccessDenied) {
                finishWaiting(batch.requestId, token, size)
                if (page == generation) {
                    disableDeniedTranslation()
                }
                answer.fail(uiText.get(R.string.browser_error_translate))
                return@launch
            } catch (t: Throwable) {
                finishWaiting(batch.requestId, token, size)
                reportFailure(t, page)
                answer.fail(uiText.get(R.string.browser_error_translate))
                return@launch
            }
            finishWaiting(batch.requestId, token, size)
            if (page == generation) {
                if (answered.isNotEmpty()) manualGeneration = null
                _state.value = _state.value.copy(translated = _state.value.translated + answered.size)
            }
            // Ends the batch either way, so the page puts its 译文 where they are and stops waiting
            // where the model had nothing to say.
            answer.finish()
        }
    }

    /** The page stopped wanting this batch: stop paying the model for it. */
    fun cancelBatch(requestId: String) {
        batchJobs.remove(requestId)?.cancel()
    }

    private fun cancelBatches() {
        // Taken off the list the page wants first, so a batch queued for the model stops at that check
        // rather than being handed the model on its way out.
        askedFor.clear()
        batchJobs.values.forEach(Job::cancel)
        batchJobs.clear()
        _state.value = _state.value.copy(waiting = 0)
    }

    /** Suspend translation work while another App page is visible; retain the document itself. */
    fun onBrowserClosed() {
        manualGeneration = null
        explicitStartPending = false
        browserVisible = false
        cancelBatches()
    }

    private fun open(url: String) {
        generation++
        cancelBatches()
        recordUsage(url)
        _state.value = _state.value.copy(
            address = url,
            url = url,
            title = "",
            loading = true,
            error = null,
            navVisible = false,
            aiVisible = false,
            translated = 0,
            waiting = 0,
            load = LoadCall(url, ++loadSeq),
        )
        refreshSettings(applySiteRule = true)
    }

    private fun finishWaiting(requestId: String, token: Long, count: Int) {
        if (askedFor[requestId] != token) return
        askedFor.remove(requestId)
        _state.value = _state.value.copy(waiting = (_state.value.waiting - count).coerceAtLeast(0))
    }

    private fun reportFailure(t: Throwable, page: Long) {
        if (page != generation) return
        val notConfigured = (t as? TranslationException)?.kind == TranslationErrorKind.NOT_CONFIGURED
        _state.value = _state.value.copy(
            translateOn = if (notConfigured) false else _state.value.translateOn,
            error = if (notConfigured) {
                uiText.get(R.string.error_api_not_configured_guide)
            } else {
                uiText.reason(t, R.string.browser_error_translate)
            },
        )
    }

    companion object {
        private val DISPLAY_MODES = setOf(WebTranslateConfig.DISPLAY_ORIGINAL, WebTranslateConfig.DISPLAY_TRANSLATION, WebTranslateConfig.DISPLAY_BILINGUAL)
        fun factory(container: AppContainer, startInWeb: Boolean = false, taskProfile: String? = null): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = BrowserViewModel(
                    uiText = container.uiText,
                    startInWeb = startInWeb,
                    taskProfile = taskProfile,
                    configProvider = { container.settings.apiConfig.first() },
                    translator = container.webTranslator,
                    translationAllowed = container.onlineAi::browserTranslationAllowed,
                    navStore = container.settings,
                    rememberWebPage = container.books::rememberWebPage,
                ) as T
            }
    }
}
