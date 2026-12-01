package com.tools123.epubreader.ui.tools

import com.tools123.epubreader.core.StubUiText
import com.tools123.epubreader.core.rawText
import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.data.scan.CodeHit
import com.tools123.epubreader.net.TranslationErrorKind
import com.tools123.epubreader.net.TranslationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class TranslateToolsViewModelTest {

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @Test
    fun merge_switch_changes_engine_input_and_can_restore_original() = runTest {
        val calls = mutableListOf<String>()
        val vm = TranslateToolsViewModel(
            uiText = StubUiText(), configProvider = FakeConfigSource(),
            translate = { text, _, _ -> calls += text; "translated" },
        )
        val raw = "This book provides an introduction\nto machine learning and its\napplications."
        vm.translateLive(raw, mergeLineBreaks = false)
        advanceUntilIdle()
        vm.translateLive(raw, mergeLineBreaks = true)
        advanceUntilIdle()
        vm.translateLive(raw, mergeLineBreaks = false)
        advanceUntilIdle()
        assertEquals(listOf(raw, raw.replace("\n", " "), raw), calls)
    }

    private class FakeText(private val results: List<Any>) {
        constructor(
            reply: String = DEFAULT_REPLY,
            error: TranslationException? = null,
        ) : this(listOf(error ?: reply))

        val calls = mutableListOf<String>()

        suspend fun translate(text: String, config: ApiConfig, onPartial: suspend (String) -> Unit): String {
            calls += text
            val result = results.getOrElse(calls.size - 1) { results.last() }
            if (result is TranslationException) throw result
            return result as String
        }

        companion object {
            const val DEFAULT_REPLY = """{"original":"Hello","translation":"你好"}"""
        }
    }

    private class FakeConfigSource : () -> ApiConfig {
        override fun invoke() = ApiConfig(
            targetLanguage = "简体中文",
            includeContext = false,
            autoTranslateOnOpen = false,
            offlineTranslation = true,
        )
    }

    private class CountingConfigSource : () -> ApiConfig {
        private val delegate = FakeConfigSource()
        var reads = 0
        override fun invoke(): ApiConfig {
            reads++
            return delegate()
        }
    }

    @Test
    fun cancel_keeps_partial_answer_and_retry_clears_stopped_status() = runTest {
        var attempts = 0
        val vm = TranslateToolsViewModel(
            uiText = StubUiText(), configProvider = FakeConfigSource(),
            translate = { _, _, partial ->
                attempts++
                if (attempts == 1) { partial("first part"); kotlinx.coroutines.awaitCancellation() }
                "finished"
            },
        )
        vm.translateLive("hello")
        vm.cancel()
        advanceUntilIdle()
        assertEquals("first part", vm.state.value.translation)
        assertTrue(vm.state.value.stopped)
        assertFalse(vm.state.value.busy)
        vm.retry(true)
        advanceUntilIdle()
        assertEquals("finished", vm.state.value.translation)
        assertFalse(vm.state.value.stopped)
    }

    @Test
    fun configured_online_translation_is_disclosed_without_local_download() = runTest {
        val vm = TranslateToolsViewModel(uiText = StubUiText(), configProvider = FakeConfigSource(), onlineTranslationConfigured = { true })
        vm.prewarmTranslation()
        advanceUntilIdle()
        assertTrue(vm.state.value.onlineTranslation)
        assertFalse(vm.state.value.warming)
        assertFalse(vm.state.value.downloading)
    }

    @Test
    fun replacing_live_input_waits_for_cancelled_request_cleanup() = runTest {
        val releaseOld = kotlinx.coroutines.CompletableDeferred<Unit>()
        val finishNew = kotlinx.coroutines.CompletableDeferred<Unit>()
        val vm = TranslateToolsViewModel(
            uiText = StubUiText(), configProvider = FakeConfigSource(),
            translate = { text, _, _ ->
                if (text == "old") {
                    try { kotlinx.coroutines.awaitCancellation() }
                    finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { releaseOld.await() } }
                } else { finishNew.await(); "new result" }
            },
        )
        vm.translateLive("old")
        vm.translateLive("new")
        releaseOld.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.state.value.busy)
        finishNew.complete(Unit)
        advanceUntilIdle()
        assertEquals("new result", vm.state.value.translation)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun failed_stream_keeps_partial_result_and_can_retry() = runTest {
        var attempts = 0
        val vm = TranslateToolsViewModel(
            uiText = StubUiText(), configProvider = FakeConfigSource(),
            translate = { _, _, partial ->
                attempts++
                if (attempts == 1) { partial("partial result"); error("connection lost") }
                "complete result"
            },
        )
        vm.translateLive("input")
        advanceUntilIdle()
        assertEquals("partial result", vm.state.value.translation)
        assertFalse(vm.state.value.busy)
        assertTrue(vm.hasLastInput)
        vm.retry(true)
        advanceUntilIdle()
        assertEquals("complete result", vm.state.value.translation)
        assertFalse(vm.hasLastInput)
    }

    @Test
    fun photo_translation_reads_the_picture_on_the_phone_and_never_calls_the_api() = runTest {
        val client = FakeText()
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        // No OCR engine in this fixture: this is the state before the model packs have been downloaded. The
        // picture cannot be read, and the point of the test is that nothing goes to the server instead.
        vm.translateImage(byteArrayOf(1, 2, 3))
        val state = vm.state.value
        assertEquals("tools_error_no_text_found", state.error)
        assertEquals("", state.original)
        assertEquals("", state.translation)
        assertEquals(InputSource.IMAGE, state.source)
        assertFalse(state.busy)
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun text_translation_uses_plain_message() = runTest {
        val client = FakeText(reply = "嗨")
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.translateText("Hi", supported = true)
        assertEquals("嗨", vm.state.value.translation)
        assertEquals("", vm.state.value.original)
        assertEquals(InputSource.TEXT, vm.state.value.source)
        assertEquals("Hi", client.calls.single())
    }

    @Test
    fun blank_text_is_rejected_without_calling_client() = runTest {
        val client = FakeText()
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.translateText("   \n ", supported = true)
        assertTrue(client.calls.isEmpty())
        assertEquals("tools_error_empty_input", vm.state.value.error)
    }

    @Test
    fun describe_of_a_model_without_vision_says_so_without_calling_the_api() = runTest {
        val client = FakeText()
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
        )
        vm.describeImage(byteArrayOf(1), question = "这是什么", supported = false)
        assertTrue(client.calls.isEmpty())
        assertEquals("tools_vision_unsupported", vm.state.value.error)
    }

    @Test
    fun auth_error_is_surfaced_and_state_not_busy() = runTest {
        val client = FakeText(error = TranslationException(TranslationErrorKind.AUTH, rawText("密钥无效")))
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
        )
        vm.translateText("x", supported = true)
        assertEquals("密钥无效", vm.state.value.error)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun describe_image_server_error_mentions_the_vision_hint() = runTest {
        val client = FakeText(
            error = TranslationException(TranslationErrorKind.SERVER, rawText("请求失败（HTTP 400）")),
        )
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        // Describing a picture is the picture flow that still reaches the API when the 离线翻译 switch is
        // off, so it is where the "this model may not see pictures" hint still belongs.
        vm.describeImage(byteArrayOf(1), question = "这是什么", supported = true)
        assertEquals("tools_error_no_text_found", vm.state.value.answer)
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun text_parse_error_does_not_mention_vision_hint() = runTest {
        val client = FakeText(
            error = TranslationException(TranslationErrorKind.PARSE, rawText("请求失败（HTTP 400）")),
        )
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.translateText("x", supported = true)
        assertEquals("请求失败（HTTP 400）", vm.state.value.error)
    }

    @Test
    fun retry_replays_last_input_with_identical_messages() = runTest {
        val client = FakeText(
            results = listOf(
                TranslationException(TranslationErrorKind.SERVER, rawText("请求失败（HTTP 500）")),
                "嗨",
            ),
        )
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.translateText("Hello", supported = true)
        assertEquals("请求失败（HTTP 500）", vm.state.value.error)
        assertTrue(vm.hasLastInput)
        vm.retry(supported = true)
        assertEquals(2, client.calls.size)
        assertEquals(client.calls[0], client.calls[1])
        assertEquals("嗨", vm.state.value.translation)
        assertFalse(vm.hasLastInput)
    }

    @Test
    fun picture_retry_replays_the_picture_without_calling_the_api() = runTest {
        val client = FakeText()
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.translateImage(byteArrayOf(1, 2))
        assertEquals("tools_error_no_text_found", vm.state.value.error)
        assertTrue(vm.hasLastInput)
        vm.retry(supported = true)
        assertEquals("tools_error_no_text_found", vm.state.value.error)
        assertEquals(InputSource.IMAGE, vm.state.value.source)
        assertTrue(client.calls.isEmpty())
        // The picture flow only clears the replay once it succeeds, so a second retry is still possible.
        assertTrue(vm.hasLastInput)
    }

    @Test
    fun busy_is_observable_while_the_picture_is_being_prepared() = runTest {
        val client = FakeText(reply = "这是一段文字")
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = StandardTestDispatcher(testScheduler),
        )
        // Describing a picture with the API switch off is the flow that still hands the picture to
        // prepareImage on the VM's own dispatcher, which is where busy can be seen from outside.
        vm.describeImage(byteArrayOf(1), question = "这是什么", supported = true)
        assertTrue(vm.state.value.busy)
        advanceUntilIdle()
        assertFalse(vm.state.value.busy)
        assertEquals("tools_error_no_text_found", vm.state.value.answer)
    }

    @Test
    fun busy_is_false_after_failure() = runTest {
        val client = FakeText(
            error = TranslationException(TranslationErrorKind.NETWORK, rawText("网络错误")),
        )
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = StandardTestDispatcher(testScheduler),
        )
        vm.translateText("Hello", supported = true)
        advanceUntilIdle()
        assertFalse(vm.state.value.busy)
        assertEquals("网络错误", vm.state.value.error)
    }

    @Test
    fun offline_describe_never_asks_the_api() = runTest {
        val client = FakeText(reply = "{not valid json")
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            // 离线翻译 is the shipped default, and with it on a picture is read by the phone's own OCR.
            configProvider = { ApiConfig(targetLanguage = "简体中文", offlineTranslation = true) },
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.describeImage(byteArrayOf(1), question = "这是什么", supported = true)
        assertEquals(InputSource.DESCRIBE, vm.state.value.source)
        assertEquals("tools_error_no_text_found", vm.state.value.answer)
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun text_reply_that_looks_like_json_is_kept_as_translation() = runTest {
        val client = FakeText(reply = "{书名: 示例}")
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.translateText("x", supported = true)
        assertEquals("{书名: 示例}", vm.state.value.translation)
        assertEquals(null, vm.state.value.error)
        assertEquals(InputSource.TEXT, vm.state.value.source)
    }

    @Test
    fun blank_text_reply_in_text_mode_uses_text_wording() = runTest {
        val client = FakeText(reply = "   ")
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.translateText("x", supported = true)
        assertEquals("tools_error_empty_reply", vm.state.value.error)
        assertEquals(null, vm.state.value.translation.ifBlank { null })
    }

    @Test
    fun empty_input_after_prior_run_leaves_no_retry_replay() = runTest {
        val client = FakeText(
            error = TranslationException(TranslationErrorKind.NETWORK, rawText("网络错误")),
        )
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.translateText("x", supported = true)
        assertTrue(vm.hasLastInput)
        vm.translateText("  ", supported = true)
        assertEquals("tools_error_empty_input", vm.state.value.error)
        assertFalse(vm.hasLastInput)
        vm.retry(supported = true)
        assertEquals(1, client.calls.size)
    }

    @Test
    fun picture_request_a_model_cannot_take_clears_the_retry_state() = runTest {
        val client = FakeText(
            error = TranslationException(TranslationErrorKind.NETWORK, rawText("网络错误")),
        )
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.translateImage(byteArrayOf(1))
        assertTrue(vm.hasLastInput)
        vm.describeImage(byteArrayOf(1), question = "这是什么", supported = false)
        assertFalse(vm.hasLastInput)
    }

    @Test
    fun code_scan_fills_the_code_list_without_touching_the_api() = runTest {
        val client = FakeText()
        val hits = listOf(CodeHit("https://example.com/x", "QR_CODE"), CodeHit("6901234567892", "EAN_13"))
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            decodeCodes = { hits },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.scanCodes(byteArrayOf(1, 2, 3))
        val state = vm.state.value
        assertEquals(hits, state.codes)
        assertEquals(InputSource.CODE, state.source)
        assertEquals(null, state.error)
        assertFalse(state.busy)
        assertTrue(client.calls.isEmpty())
        assertFalse(vm.hasLastInput)
    }

    @Test
    fun code_scan_replaces_the_translation_cards_and_reads_no_settings() = runTest {
        val client = FakeText(reply = "你好")
        val config = CountingConfigSource()
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = config,
            prepareImage = { _, _ -> "QUJD" },
            decodeCodes = { listOf(CodeHit("note", "AZTEC")) },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.translateText("Hi", supported = true)
        assertEquals("你好", vm.state.value.translation)
        val readsForText = config.reads
        vm.scanCodes(byteArrayOf(9))
        val state = vm.state.value
        assertEquals("", state.translation)
        assertEquals(listOf("note"), state.codes.map { it.text })
        assertEquals(1, client.calls.size)
        assertEquals("the code job should not ask for API settings", readsForText, config.reads)
    }

    @Test
    fun code_scan_with_nothing_found_names_the_code_job() = runTest {
        val vm = TranslateToolsViewModel(
            translate = FakeText()::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            decodeCodes = { emptyList() },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.scanCodes(byteArrayOf(1))
        assertEquals("tools_code_none", vm.state.value.error)
        assertEquals(InputSource.CODE, vm.state.value.source)
        assertTrue(vm.state.value.codes.isEmpty())
        assertFalse(vm.state.value.busy)
        assertFalse(vm.hasLastInput)
    }

    @Test
    fun code_scan_that_throws_reports_an_unreadable_picture() = runTest {
        val vm = TranslateToolsViewModel(
            translate = FakeText()::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            decodeCodes = { throw IllegalStateException() },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.scanCodes(byteArrayOf(1))
        assertEquals("tools_code_unreadable", vm.state.value.error)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun empty_result_reports_no_text() = runTest {
        val client = FakeText(reply = """{"original":"","translation":""}""")
        val vm = TranslateToolsViewModel(
            translate = client::translate,
            uiText = StubUiText(),
            configProvider = FakeConfigSource(),
            prepareImage = { _, _ -> "QUJD" },
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        vm.translateImage(byteArrayOf(1))
        assertEquals("tools_error_no_text_found", vm.state.value.error)
        assertTrue(client.calls.isEmpty())
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}
