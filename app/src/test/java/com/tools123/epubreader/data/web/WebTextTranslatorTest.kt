package com.tools123.epubreader.data.web

import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.data.prefs.ApiConfig
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebTextTranslatorTest {

    @Test
    fun completed_answers_survive_restart_and_remap_ids() = runTest {
        val root = java.nio.file.Files.createTempDirectory("web-cache").toFile()
        try {
            val client = RecordingAsk { units -> units.associate { it.pid to "translated" } }
            val first = WebTextTranslator(client, cache = WebTranslationCache(root))
            val config = ApiConfig()
            first.translate(listOf(WebPiece("old", "Hello"), WebPiece("duplicate", "Hello")), config)
            assertEquals(1, client.calls.single().size)
            val second = WebTextTranslator(client, cache = WebTranslationCache(root))
            assertEquals(mapOf("new" to "translated"), second.translate(listOf(WebPiece("new", "Hello")), config))
            assertEquals(1, client.calls.size)
            second.translate(listOf(WebPiece("new", "Hello")), config.copy(targetLanguage = "French"))
            second.translate(listOf(WebPiece("new", "Hello")), config.copy(glossary = "Hello=Hi"))
            second.translate(listOf(WebPiece("new", "Hello", "different sentence")), config)
            assertEquals(4, client.calls.size)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun empty_answers_are_retried() = runTest {
        val client = RecordingAsk { mapOf("one" to "") }
        val translator = WebTextTranslator(client)
        val pieces = listOf(WebPiece("one", "Hello"))
        assertTrue(translator.translate(pieces, ApiConfig()).isEmpty())
        client.reply = { mapOf("one" to "translated") }
        assertEquals("translated", translator.translate(pieces, ApiConfig())["one"])
        assertEquals(2, client.calls.size)
    }

    @Test
    fun keeps_completed_stream_answers_but_retries_partial_after_failure() = runTest {
        var calls = 0
        val sink = object : WebAnswerSink {
            override fun partial(pieceId: String, text: String) = Unit
            override fun answered(answers: Map<String, String>) = Unit
            override fun finish() = Unit
            override fun fail(message: String) = Unit
        }
        val translator = WebTextTranslator(PageAsk { units, _, output ->
            calls++
            if (calls == 1) {
                output!!.answered(mapOf("a" to "finished"))
                output.partial("b", "unfinished")
                throw IllegalStateException("interrupted")
            }
            assertEquals(listOf("b"), units.map { it.pid })
            mapOf("b" to "second")
        })
        val pieces = listOf(WebPiece("a", "First"), WebPiece("b", "Second"))
        assertEquals(mapOf("a" to "finished"), translator.translate(pieces, ApiConfig(), sink))
        assertEquals(mapOf("a" to "finished", "b" to "second"), translator.translate(pieces, ApiConfig(), sink))
        assertEquals(2, calls)
    }

    private class RecordingAsk(
        var reply: (List<TranslateUnit>) -> Map<String, String> = { emptyMap() },
    ) : PageAsk {
        val calls = mutableListOf<List<TranslateUnit>>()
        var targets = mutableListOf<String>()

        override suspend fun ask(units: List<TranslateUnit>, config: ApiConfig, sink: WebAnswerSink?): Map<String, String> {
            calls += units
            targets += config.targetLanguage
            return reply(units)
        }
    }

    private val configured = ApiConfig(targetLanguage = "简体中文")

    @Test
    fun each_run_of_words_is_answered_under_the_id_the_page_gave_it() = runTest {
        val client = RecordingAsk {
            mapOf("w1" to "你好，世界", "w2" to "立即订阅")
        }
        val answer = WebTextTranslator(client).translate(
            listOf(WebPiece("w1", "Hello world"), WebPiece("w2", "Subscribe now")),
            configured,
        )
        assertEquals(mapOf("w1" to "你好，世界", "w2" to "立即订阅"), answer)
    }

    @Test
    fun a_page_s_words_are_asked_in_batches_the_model_can_take() = runTest {
        val client = RecordingAsk { units -> echoBack(units) }
        val pieces = (1..100).map { WebPiece("w$it", "news item $it") }
        val answer = WebTextTranslator(client).translate(pieces, configured)
        assertEquals(100, answer.size)
        assertTrue("the model was asked ${client.calls.size} times", client.calls.size in 2..10)
        client.calls.forEach { units ->
            assertTrue("a batch held ${units.size} runs", units.size in 1..30)
        }
    }

    @Test
    fun the_model_is_asked_for_one_chunk_at_a_time() = runTest {
        var running = 0
        var together = 0
        val client = object : PageAsk {
            val calls = mutableListOf<List<TranslateUnit>>()
            override suspend fun ask(units: List<TranslateUnit>, config: ApiConfig, sink: WebAnswerSink?): Map<String, String> {
                calls += units
                running++
                together = maxOf(together, running)
                yield()
                running--
                return echoBack(units)
            }
        }
        val pieces = (1..100).map { WebPiece("w$it", "news item $it") }

        val answer = WebTextTranslator(client).translate(pieces, configured)

        assertEquals(100, answer.size)
        assertTrue("the model was asked ${client.calls.size} times", client.calls.size > 1)
        assertEquals("chunks were being translated at the same time", 1, together)
    }

    @Test
    fun a_run_the_model_invented_is_not_put_into_the_page() = runTest {
        val client = RecordingAsk {
            mapOf("w1" to "你好", "w9" to "没有这一段")
        }
        val answer = WebTextTranslator(client).translate(listOf(WebPiece("w1", "Hello")), configured)
        assertEquals(mapOf("w1" to "你好"), answer)
    }

    @Test
    fun one_part_of_a_page_failing_leaves_the_rest_of_it_translated() = runTest {
        var asked = 0
        val client = RecordingAsk { units ->
            asked++
            if (asked == 1) throw IllegalStateException("the model did not answer")
            echoBack(units)
        }
        val pieces = (1..100).map { WebPiece("w$it", "news item $it") }
        val answer = WebTextTranslator(client).translate(pieces, configured)
        assertTrue(answer.isNotEmpty())
        assertTrue(answer.size < 100)
        assertEquals(100, pieces.size)
    }

    @Test
    fun a_page_whose_every_batch_fails_reports_the_reason() = runTest {
        val client = RecordingAsk { throw IllegalStateException("the model did not answer") }
        val pieces = (1..100).map { WebPiece("w$it", "news item $it") }
        var failure: Throwable? = null
        try {
            WebTextTranslator(client).translate(pieces, configured)
        } catch (e: Throwable) {
            failure = e
        }
        assertEquals("the model did not answer", failure?.message)
    }

    @Test
    fun words_that_are_only_spaces_cost_no_request() = runTest {
        val client = RecordingAsk()
        val answer = WebTextTranslator(client).translate(
            listOf(WebPiece("w1", "   "), WebPiece("w2", ""), WebPiece(" ", "x")),
            configured,
        )
        assertTrue(answer.isEmpty())
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun the_request_names_the_language_the_reader_reads_in() = runTest {
        val client = RecordingAsk { units -> echoBack(units) }
        val config = configured.copy(targetLanguage = "繁體中文")
        WebTextTranslator(client).translate(listOf(WebPiece("w1", "Hello world")), config)
        assertEquals("繁體中文", client.targets.single())
    }

    @Test
    fun the_sentence_a_run_was_cut_out_of_travels_with_it() = runTest {
        val client = RecordingAsk { units -> echoBack(units) }
        WebTextTranslator(client).translate(
            listOf(
                WebPiece("w1", "Welcome to", "Welcome to Wikipedia, the free encyclopedia."),
                WebPiece("w2", "the free encyclopedia", "Welcome to Wikipedia, the free encyclopedia."),
                WebPiece("w3", "Subscribe now"),
            ),
            configured,
        )
        val units = client.calls.flatten()
        assertEquals("Welcome to Wikipedia, the free encyclopedia.", units.first { it.pid == "w1" }.context)
        assertEquals("Welcome to Wikipedia, the free encyclopedia.", units.first { it.pid == "w2" }.context)
        assertEquals(null, units.first { it.pid == "w3" }.context)
    }

    private companion object {
        fun echoBack(units: List<TranslateUnit>): Map<String, String> =
            units.associate { it.pid to "译文-${it.pid}" }
    }
}
