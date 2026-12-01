package com.tools123.epubreader.ui.browser

import com.tools123.epubreader.core.StubUiText
import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.data.prefs.NavChanges
import com.tools123.epubreader.data.prefs.NavRecents
import com.tools123.epubreader.data.prefs.NavSection
import com.tools123.epubreader.data.prefs.NavSite
import com.tools123.epubreader.data.prefs.NavStore
import com.tools123.epubreader.data.prefs.RecentSite
import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.data.web.PageAsk
import com.tools123.epubreader.data.web.WebAnswerSink
import com.tools123.epubreader.data.web.WebPiece
import com.tools123.epubreader.data.web.WebTextTranslator
import com.tools123.epubreader.ui.tools.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserViewModelTest {

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private class RecordingAsk(
        var reply: (List<TranslateUnit>) -> Map<String, String> = { units -> units.associate { it.pid to "你好" } },
    ) : PageAsk {
        val calls = mutableListOf<List<TranslateUnit>>()

        override suspend fun ask(units: List<TranslateUnit>, config: ApiConfig, sink: WebAnswerSink?): Map<String, String> {
            calls += units
            return reply(units)
        }
    }

    /** Stands in for the page: what a batch was answered with, and how it ended. */
    private class RecordingSink : WebAnswerSink {
        val answered = mutableListOf<String>()
        val streamed = mutableListOf<String>()
        var ended: String? = null

        override fun partial(pieceId: String, text: String) {
            streamed += "$pieceId=$text"
        }

        override fun answered(answers: Map<String, String>) {
            answered += answers.keys
        }

        override fun finish() {
            ended = "finish"
        }

        override fun fail(message: String) {
            ended = "fail: $message"
        }
    }

    /** A batch the way the page sends one: words in a list, with their places as their names. */
    private fun batch(vararg words: String, requestId: String = "b1") = WebBatch(
        requestId,
        words.mapIndexed { index, word -> WebPiece((index + 1).toString(), word) },
    )

    private val configured = ApiConfig(offlineTranslation = true)

    @Test fun browsing_with_no_translation_access_stays_off_after_explicit_start() = runTest {
        val vm = BrowserViewModel(uiText = StubUiText(), configProvider = { configured },
            translator = WebTextTranslator(RecordingAsk()), navStore = FakeNavStore(),
            translationAllowed = { false })
        runCurrent()
        vm.openShortcut("https://example.org/book")
        runCurrent()
        assertFalse(vm.state.value.translateOn)
        vm.translateScope("page")
        assertFalse(vm.state.value.translateOn)
        vm.onPageState(page("https://example.org/next"))
        runCurrent()
        assertFalse(vm.state.value.translateOn)
    }

    @Test fun hosted_denial_stops_batches_after_manual_retry() = runTest {
        val ask = RecordingAsk { throw com.tools123.epubreader.net.BrowserTranslationAccessDenied() }
        val vm = BrowserViewModel(uiText = StubUiText(), configProvider = { configured },
            translator = WebTextTranslator(ask), navStore = FakeNavStore())
        runCurrent()
        vm.openShortcut("https://example.org/book")
        runCurrent()
        vm.onBatch(batch("First"), RecordingSink())
        runCurrent()
        assertFalse(vm.state.value.translateOn)
        vm.toggleTranslate()
        runCurrent()
        vm.onBatch(batch("Second"), RecordingSink())
        runCurrent()
        assertFalse(vm.state.value.translateOn)
    }

    @Test fun website_rules_restore_per_host_and_language_reaches_native_translation() = runTest {
        var language = ""
        val ask = object : PageAsk {
            override suspend fun ask(units: List<TranslateUnit>, config: ApiConfig, sink: WebAnswerSink?): Map<String, String> {
                language = config.targetLanguage
                return units.associate { it.pid to "translated" }
            }
        }
        val vm = browser(client = ask)
        runCurrent()
        vm.openShortcut("https://example.org/book")
        runCurrent()
        vm.setSitePreference(com.tools123.epubreader.data.prefs.SiteTranslationPreference("日语", com.tools123.epubreader.data.prefs.SiteTranslationMode.NEVER))
        runCurrent()
        assertFalse(vm.state.value.translateOn)
        assertEquals("ja-JP", vm.state.value.webConfig.target)
        vm.openShortcut("https://other.org/book")
        runCurrent()
        assertTrue(vm.state.value.translateOn)
        assertEquals(configured.targetLanguage, vm.state.value.targetLanguage)
        vm.openShortcut("https://example.org/chapter2")
        runCurrent()
        assertFalse(vm.state.value.translateOn)
        vm.setSitePreference(com.tools123.epubreader.data.prefs.SiteTranslationPreference("日语", com.tools123.epubreader.data.prefs.SiteTranslationMode.ALWAYS))
        runCurrent()
        vm.onBatch(batch("Hello"), RecordingSink())
        runCurrent()
        assertEquals("日语", language)
    }

    @Test fun same_host_redirect_preserves_never_rule_while_config_is_loading() = runTest {
        val gate = CompletableDeferred<Unit>()
        val vm = BrowserViewModel(uiText = StubUiText(), configProvider = { gate.await(); configured },
            translator = WebTextTranslator(RecordingAsk()), navStore = FakeNavStore())
        runCurrent()
        vm.openShortcut("https://example.org/")
        vm.setSitePreference(com.tools123.epubreader.data.prefs.SiteTranslationPreference(
            mode = com.tools123.epubreader.data.prefs.SiteTranslationMode.NEVER))
        vm.openShortcut("https://other.org/")
        assertTrue(vm.state.value.translateOn)
        vm.openShortcut("https://example.org/")
        vm.onPageState(page("https://example.org/en"))
        gate.complete(Unit)
        runCurrent()
        assertTrue(vm.state.value.translationReady)
        assertFalse(vm.state.value.translateOn)
    }

    @Test fun only_visible_loaded_web_pages_update_continue_reading() = runTest {
        val remembered = mutableListOf<Pair<String, String>>()
        val vm = browser(rememberPage = { url, title -> remembered += url to title })
        val url = "https://example.org/book/chapter?q=1#part2"
        vm.onBrowserOpened()
        vm.openShortcut(url)
        val page = PageState(url, "Chapter", true, false, false)
        vm.onPageState(page)
        assertTrue(remembered.isEmpty())
        vm.onPageState(page.copy(loading = false))
        assertEquals(listOf(url to "Chapter"), remembered)
        vm.toggleAiNavigation()
        vm.onPageState(page.copy(loading = false, title = "Hidden"))
        assertEquals(1, remembered.size)
        vm.openNavigation()
        vm.onPageState(page.copy(loading = false))
        assertEquals(1, remembered.size)
        vm.openShortcut(url)
        vm.onBrowserClosed()
        vm.onPageState(page.copy(loading = false))
        assertEquals(1, remembered.size)
        vm.onBrowserOpened()
        assertEquals(2, remembered.size)
    }

    @Test fun backGoesThroughWebHistoryNavigationAiThenFiles() = runTest {
        val vm = browser()
        vm.openShortcut("https://example.org/chapter")
        var historySteps = 0
        assertTrue(vm.navigateBack { historySteps++; true })
        assertEquals(1, historySteps)
        assertFalse(vm.state.value.navVisible)
        assertTrue(vm.navigateBack { false })
        assertTrue(vm.state.value.navVisible)
        assertFalse(vm.state.value.aiVisible)
        assertTrue(vm.navigateBack { error("Navigation must not visit hidden history") })
        assertTrue(vm.state.value.aiVisible)
        assertFalse(vm.navigateBack { error("AI must not visit hidden history") })
    }

    @Test fun aiNeverReturnsToHiddenWebHistory() = runTest {
        val vm = browser()
        vm.openShortcut("https://example.org/chapter")
        vm.toggleAiNavigation()
        assertFalse(vm.navigateBack { error("Hidden web history must stay untouched") })
    }

    private fun browser(
        client: PageAsk = RecordingAsk(),
        config: ApiConfig = configured,
        store: NavStore = FakeNavStore(),
        rememberPage: (String, String) -> Unit = { _, _ -> },
    ) = BrowserViewModel(
        uiText = StubUiText(),
        configProvider = { config },
        translator = WebTextTranslator(client),
        navStore = store,
        rememberWebPage = rememberPage,
    )

    private class FakeNavStore(
        initial: NavChanges = NavChanges(),
        initialRecents: NavRecents = NavRecents(),
    ) : NavStore {
        val saved = MutableStateFlow(initial)
        val savedRecents = MutableStateFlow(initialRecents)
        override val navChanges = saved
        override suspend fun updateNavChanges(transform: (NavChanges) -> NavChanges) {
            saved.value = transform(saved.value)
        }

        override val navRecents = savedRecents
        override suspend fun setNavRecents(value: NavRecents) {
            savedRecents.value = value
        }
    }

    private fun page(url: String, title: String = "", loading: Boolean = false, back: Boolean = false) =
        PageState(url = url, title = title, loading = loading, canGoBack = back, canGoForward = false)

    @Test fun cancelled_old_request_cannot_decrement_reused_request_id() {
        val old = CompletableDeferred<Unit>()
        val fresh = CompletableDeferred<Unit>()
        var calls = 0
        val vm = browser(object : PageAsk {
            override suspend fun ask(units: List<TranslateUnit>, config: ApiConfig, sink: WebAnswerSink?): Map<String, String> {
                if (++calls == 1) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { old.await() }
                else fresh.await()
                return units.associate { it.pid to "你好" }
            }
        })
        val oldSink = RecordingSink()
        vm.onBatch(batch("Old", requestId = "b1"), oldSink)
        vm.onBrowserClosed()
        vm.onBatch(batch("New", requestId = "b1"), RecordingSink())
        assertEquals(1, vm.state.value.waiting)
        old.complete(Unit)
        assertEquals(1, vm.state.value.waiting)
        assertTrue(oldSink.answered.isEmpty())
        fresh.complete(Unit)
        assertEquals(0, vm.state.value.waiting)
        assertEquals(1, vm.state.value.translated)
    }

    @Test
    fun the_tab_opens_on_the_navigation_page_with_no_site_loaded() {
        val vm = browser()
        assertTrue("the page of sites is what the tab shows first", vm.state.value.navVisible)
        assertEquals(null, vm.state.value.load)
        assertEquals("", vm.state.value.url)
        assertEquals("", vm.state.value.address)
        assertTrue(vm.state.value.translateOn)
        assertTrue(vm.navItems.value.isNotEmpty())
    }

    @Test
    fun ai_switch_preserves_site_and_pending_navigation() {
        val vm = browser()
        vm.openShortcut("https://example.com/article")
        vm.onPageState(page("https://example.com/article", title = "Article", loading = true, back = true))
        val before = vm.state.value
        vm.toggleAiNavigation()
        assertTrue(vm.state.value.aiVisible)
        assertFalse(vm.state.value.navVisible)
        vm.toggleAiNavigation()
        assertEquals(before, vm.state.value)
        vm.openNavigation()
        vm.toggleAiNavigation()
        vm.toggleAiNavigation()
        assertTrue(vm.state.value.navVisible)
        assertEquals("", vm.state.value.url)
    }

    @Test
    fun a_site_on_the_navigation_page_is_opened_and_takes_the_front() {
        val vm = browser()
        val site = vm.navItems.value.first { it.section == NavSection.BOOKS }
        vm.openShortcut(site.url)
        assertEquals(site.url, vm.state.value.load?.url)
        assertEquals(site.url, vm.state.value.address)
        assertFalse(vm.state.value.navVisible)
    }

    @Test
    fun home_closes_the_site_and_clears_navigation_history() {
        val vm = browser()
        vm.openShortcut("https://standardebooks.org/")
        vm.onPageState(page("https://standardebooks.org/ebooks", title = "Standard Ebooks", back = true))
        vm.openNavigation()
        assertTrue(vm.state.value.navVisible)
        assertEquals("", vm.state.value.url)
        assertEquals("", vm.state.value.address)
        assertFalse(vm.state.value.canGoBack)
        assertFalse(vm.state.value.canGoForward)
        assertEquals(null, vm.state.value.load)
    }

    @Test
    fun a_site_the_reader_adds_is_on_the_page_and_written_down() {
        val store = FakeNavStore()
        val vm = browser(store = store)
        assertTrue(vm.addSite("", "blog.example.org/books", NavSection.BOOKS))

        val added = vm.navItems.value.filterNot { it.builtin }
        assertEquals(1, added.size)
        assertEquals("blog.example.org", added.first().id)
        assertEquals("blog.example.org", added.first().name)
        assertEquals(NavSection.BOOKS, added.first().section)
        assertEquals(listOf("blog.example.org"), store.saved.value.added.map { it.id })
    }

    @Test
    fun the_same_site_is_not_put_on_the_page_twice() {
        val vm = browser()
        val before = vm.navItems.value.count { !it.builtin }
        assertTrue(vm.addSite("我的读书博客", "example.org", NavSection.SOCIAL))
        assertFalse("the same site under another name is the same site", vm.addSite("again", "https://example.org/", NavSection.NEWS))
        assertFalse("a phrase is not a site", vm.addSite("middle earth", "middle earth", NavSection.BOOKS))
        assertEquals(before + 1, vm.navItems.value.count { !it.builtin })
    }

    @Test
    fun taking_a_site_off_the_page_keeps_it_off_until_the_page_is_put_back() {
        val store = FakeNavStore()
        val vm = browser(store = store)
        val site = vm.navItems.value.first { it.builtin && it.section == NavSection.NEWS }

        val second = vm.navItems.value.first { it.builtin && it.section == site.section && it.id != site.id }
        vm.removeSites(listOf(site, second))
        assertTrue(vm.navItems.value.none { it.id == second.id })
        assertTrue(store.saved.value.removed.contains(second.id))
        assertTrue(vm.navItems.value.none { it.id == site.id })
        assertTrue(store.saved.value.removed.contains(site.id))

        vm.restoreNavigation()
        assertTrue(vm.navItems.value.any { it.id == site.id })
        assertTrue(store.saved.value.untouched)
    }

    @Test
    fun the_page_starts_with_what_the_reader_had_already_changed() {
        val changed = NavChanges(
            added = listOf(NavSite("blog.example.org", "读书博客", "https://blog.example.org", NavSection.BOOKS)),
            removed = listOf("cnn"),
        )
        val vm = browser(store = FakeNavStore(changed))
        assertTrue(vm.navItems.value.any { it.id == "blog.example.org" })
        assertTrue(vm.navItems.value.none { it.id == "cnn" })
    }

    @Test
    fun a_site_that_was_opened_leads_the_page_until_another_one_is_used() {
        val store = FakeNavStore()
        val vm = browser(store = store)
        assertTrue(vm.recentSites.value.isEmpty())

        vm.openShortcut("https://standardebooks.org/ebooks/bram-stoker/dracula")
        assertEquals(listOf("standardebooks.org"), vm.recentSites.value.map { it.id })
        assertEquals("https://standardebooks.org/", vm.recentSites.value.first().url)

        vm.openShortcut("https://www.gutenberg.org/browse/scores/top")
        vm.openShortcut("https://standardebooks.org/")
        assertEquals(
            listOf("standardebooks.org", "www.gutenberg.org"),
            vm.recentSites.value.map { it.id },
        )
        assertEquals(2, store.savedRecents.value.sites.size)
    }

    @Test
    fun a_page_answering_with_an_address_of_its_own_names_the_site_that_was_used() {
        val vm = browser()
        vm.onPageState(page("https://reading.example.org/chapter-two", title = "第二章"))
        assertEquals(listOf("reading.example.org"), vm.recentSites.value.map { it.id })
        assertEquals("reading.example.org", vm.recentSites.value.first().name)

        vm.openShortcut("https://openlibrary.org/")
        vm.onPageState(page("https://openlibrary.org/search", loading = true))
        assertEquals(listOf("openlibrary.org", "reading.example.org"), vm.recentSites.value.map { it.id })
    }

    @Test
    fun only_the_sites_used_most_lately_are_kept() {
        val vm = browser()
        (1..10).forEach { vm.openShortcut("https://site$it.example.org/") }

        assertEquals(NavRecents.LIMIT, vm.recentSites.value.size)
        assertEquals("site10.example.org", vm.recentSites.value.first().id)
        assertTrue(vm.recentSites.value.none { it.id.startsWith("site1.") || it.id == "site2.example.org" })
    }

    @Test
    fun a_site_used_lately_is_let_go_while_the_page_is_being_changed() {
        val store = FakeNavStore()
        val vm = browser(store = store)
        vm.openShortcut("https://reading.example.org/library")
        val used = vm.recentSites.value.first()

        vm.removeRecent(used)
        assertTrue(vm.recentSites.value.isEmpty())
        assertTrue(store.savedRecents.value.sites.isEmpty())
    }

    @Test
    fun the_page_starts_with_the_sites_the_reader_had_already_used() {
        val used = NavRecents(
            sites = listOf(
                RecentSite("reading.example.org", "https://reading.example.org/"),
                RecentSite("blog.example.org", "https://blog.example.org/"),
            ),
        )
        val vm = browser(store = FakeNavStore(initialRecents = used))
        assertEquals(listOf("reading.example.org", "blog.example.org"), vm.recentSites.value.map { it.id })

        vm.openShortcut("https://blog.example.org/post")
        assertEquals("blog.example.org", vm.recentSites.value.first().id)
    }

    @Test
    fun a_few_words_in_the_bar_are_looked_up() {
        val vm = browser()
        vm.editAddress("middle-earth history")
        vm.openTypedAddress()
        assertTrue(vm.state.value.load!!.url.startsWith(BrowserSites.SEARCH_URL))
    }

    @Test
    fun tapping_a_shortcut_asks_for_that_page() {
        val vm = browser()
        vm.openShortcut("https://www.bbc.com/")
        assertEquals("https://www.bbc.com/", vm.state.value.load?.url)
        assertEquals("https://www.bbc.com/", vm.state.value.address)
    }

    @Test
    fun the_same_shortcut_twice_opens_the_page_again() {
        val vm = browser()
        vm.openShortcut("https://www.bbc.com/")
        val first = vm.state.value.load!!
        vm.openShortcut("https://www.bbc.com/")
        val second = vm.state.value.load!!
        assertEquals(first.url, second.url)
        assertTrue("the second request has the same count: $second", second.id != first.id)
    }

    @Test
    fun a_page_that_jumps_elsewhere_takes_the_bar() {
        val vm = browser()
        vm.openShortcut("bbc.com")
        vm.onPageState(page("https://www.bbc.com/news", title = "BBC News", back = true))
        assertEquals("https://www.bbc.com/news", vm.state.value.address)
        assertEquals("https://www.bbc.com/news", vm.state.value.url)
        assertTrue(vm.state.value.canGoBack)
    }

    @Test
    fun a_word_the_reader_is_typing_is_left_in_the_bar() {
        val vm = browser()
        vm.onPageState(page("https://www.bbc.com/news"))
        vm.editAddress("托尔金")
        vm.onPageState(page("https://www.bbc.com/news", title = "BBC News", loading = true))
        assertEquals("托尔金", vm.state.value.address)
        assertEquals("https://www.bbc.com/news", vm.state.value.url)
        assertEquals("BBC News", vm.state.value.title)
        assertTrue(vm.state.value.loading)
    }

    @Test
    fun answers_go_back_to_the_page_that_asked_and_are_counted() {
        val client = RecordingAsk { mapOf("1" to "你好，世界", "2" to "订阅") }
        val vm = browser(client)
        val sink = RecordingSink()

        vm.onBatch(batch("Hello world", "Subscribe"), sink)

        assertEquals(listOf("1", "2"), sink.answered)
        assertEquals("finish", sink.ended)
        assertEquals(2, vm.state.value.translated)
        assertEquals(0, vm.state.value.waiting)
    }

    @Test
    fun a_word_the_model_left_unanswered_is_ended_with_the_rest_of_its_batch() {
        val vm = browser(RecordingAsk { mapOf("1" to "你好") })
        val sink = RecordingSink()

        vm.onBatch(batch("Hello", "Goodbye"), sink)

        assertEquals(listOf("1"), sink.answered)
        assertEquals("finish", sink.ended)
        assertEquals(1, vm.state.value.translated)
        assertEquals(0, vm.state.value.waiting)
    }

    @Test
    fun a_batch_of_a_page_the_reader_left_is_stopped_rather_than_answered() {
        val release = CompletableDeferred<Unit>()
        val vm = browser(object : PageAsk {
            override suspend fun ask(units: List<TranslateUnit>, config: ApiConfig, sink: WebAnswerSink?): Map<String, String> {
                release.await()
                return units.associate { it.pid to "你好" }
            }
        })
        val sink = RecordingSink()

        vm.onBatch(batch("Hello"), sink)
        assertEquals(1, vm.state.value.waiting)
        vm.openShortcut("https://www.bbc.com/")
        release.complete(Unit)

        assertTrue(sink.answered.isEmpty())
        assertEquals("the batch of the page that was left never ended into a page", null, sink.ended)
        assertEquals(0, vm.state.value.translated)
        assertEquals(0, vm.state.value.waiting)
    }

    @Test
    fun the_batches_a_page_asks_for_are_translated_one_at_a_time() {
        var running = 0
        var together = 0
        val release = CompletableDeferred<Unit>()
        val vm = browser(object : PageAsk {
            override suspend fun ask(units: List<TranslateUnit>, config: ApiConfig, sink: WebAnswerSink?): Map<String, String> {
                running++
                together = maxOf(together, running)
                release.await()
                running--
                return units.associate { it.pid to "你好" }
            }
        })

        vm.onBatch(batch("Hello", requestId = "b1"), RecordingSink())
        vm.onBatch(batch("Goodbye", requestId = "b2"), RecordingSink())

        assertEquals(2, vm.state.value.waiting)
        assertEquals("a second batch was at the model while the first was still there", 1, together)

        release.complete(Unit)
        assertEquals(1, together)
        assertEquals(2, vm.state.value.translated)
        assertEquals(0, vm.state.value.waiting)
    }

    @Test
    fun closing_the_browser_stops_the_words_still_being_translated() {
        val release = CompletableDeferred<Unit>()
        var asked = 0
        val vm = browser(object : PageAsk {
            override suspend fun ask(units: List<TranslateUnit>, config: ApiConfig, sink: WebAnswerSink?): Map<String, String> {
                asked++
                release.await()
                return units.associate { it.pid to "你好" }
            }
        })
        val first = RecordingSink()
        val second = RecordingSink()

        vm.onBatch(batch("Hello", requestId = "b1"), first)
        vm.onBatch(batch("Goodbye", requestId = "b2"), second)
        assertEquals(2, vm.state.value.waiting)

        vm.onBrowserClosed()
        release.complete(Unit)

        assertTrue(first.answered.isEmpty())
        assertTrue(second.answered.isEmpty())
        assertTrue("retained page must release the cancelled request", first.ended?.startsWith("fail:") == true)
        assertTrue(second.ended?.startsWith("fail:") == true)
        assertEquals(0, vm.state.value.waiting)
        assertEquals(0, vm.state.value.translated)
        assertTrue("the browser is still set to translate when it is opened again", vm.state.value.translateOn)

        vm.onBatch(batch("Hello", requestId = "b3"), RecordingSink())
        assertEquals(2, asked)
        assertEquals(1, vm.state.value.translated)
    }

    @Test
    fun moving_to_another_page_starts_the_count_over() {
        val client = RecordingAsk()
        val vm = browser(client)
        vm.onBatch(batch("Hello"), RecordingSink())
        assertEquals(1, vm.state.value.translated)
        vm.onPageState(page("https://www.wikipedia.org/"))
        assertEquals(0, vm.state.value.translated)
        assertEquals(0, vm.state.value.waiting)
    }

    @Test
    fun a_page_that_could_not_be_opened_says_so() {
        val vm = browser()
        vm.onPageState(page("https://no.such.site", loading = true))
        vm.onLoadFailed("net::ERR_NAME_NOT_RESOLVED")
        assertEquals("browser_error_load(net::ERR_NAME_NOT_RESOLVED)", vm.state.value.error)
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun a_page_translates_on_device_without_an_endpoint() {
        val client = RecordingAsk()
        val vm = browser(client, ApiConfig())
        val sink = RecordingSink()

        vm.onBatch(batch("Hello"), sink)

        assertEquals(null, vm.state.value.error)
        assertTrue(vm.state.value.translateOn)
        assertEquals("finish", sink.ended)
        assertTrue(client.calls.isNotEmpty())
    }

    @Test
    fun a_page_the_reader_switched_off_asks_for_nothing() {
        val client = RecordingAsk()
        val vm = browser(client)
        vm.setTranslateOn(false)
        vm.onBatch(batch("Hello"), RecordingSink())
        assertTrue(client.calls.isEmpty())
        vm.toggleTranslate()
        assertTrue(vm.state.value.translateOn)
        vm.onBatch(batch("Hello"), RecordingSink())
        assertTrue(client.calls.isNotEmpty())
    }

    @Test
    fun a_page_whose_words_cannot_be_translated_says_so_and_keeps_reading_available() {
        val client = RecordingAsk { throw IllegalStateException("the model did not answer") }
        val vm = browser(client)
        val sink = RecordingSink()

        vm.onBatch(batch("Hello", "Goodbye"), sink)

        assertEquals("the model did not answer", vm.state.value.error)
        assertEquals("fail: browser_error_translate", sink.ended)
        assertEquals(0, vm.state.value.waiting)
        assertTrue(vm.state.value.translateOn)
        vm.consumeError()
        assertEquals(null, vm.state.value.error)
    }

    @Test fun timeoutReleasesQueueAndNextBatchCanFinish() = runTest {
        var first = true
        val vm = browser(object : PageAsk {
            override suspend fun ask(units: List<TranslateUnit>, config: ApiConfig, sink: WebAnswerSink?): Map<String, String> {
                if (first) { first = false; CompletableDeferred<Unit>().await() }
                return units.associate { it.pid to "translated" }
            }
        })
        val stalled = RecordingSink()
        vm.onBatch(batch("stalled", requestId = "slow"), stalled)
        advanceTimeBy(240_001L); runCurrent()
        assertTrue(stalled.ended?.startsWith("fail:") == true)
        assertEquals(0, vm.state.value.waiting)
        val next = RecordingSink()
        vm.onBatch(batch("next", requestId = "next"), next)
        runCurrent()
        assertEquals("finish", next.ended)
        assertEquals(listOf("1"), next.answered.distinct())
    }
}

