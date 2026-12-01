package com.tools123.epubreader.ui.browser

import com.tools123.epubreader.data.web.WebPiece
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The contract between the app and the page script that translates a web page.
 *
 * The page script is built from the vendored Interline translator (`browser-translate/`), with that
 * extension's translation service replaced by this app's bridge. Both halves of the contract are
 * checked here: the names the script may call, the names the app calls back, and what the app reads
 * out of a batch.
 */
class BrowserPageTest {

    private val script: String by lazy {
        val stream = BrowserPageTest::class.java.classLoader!!.getResourceAsStream(BrowserScript.ASSET)
        requireNotNull(stream) { "${BrowserScript.ASSET} missing from test resources" }
        stream.bufferedReader().use { it.readText() }
    }

    @Test fun skipped_plain_text_is_returned_without_model_work() {
        assertEquals(mapOf("1" to "123", "2" to "I", "4" to "…"), WebPieces.skippedOriginals("""["123","I","Hello","…"]"""))
    }

    @Test
    fun the_page_asks_through_the_bridge_the_app_opens() {
        assertTrue(script.contains(BRIDGE_NAME))
        assertTrue(script.contains(".requestBatch("))
        assertTrue(script.contains(".cancelBatch("))
    }

    @Test
    fun the_page_answers_through_the_names_the_app_calls() {
        assertTrue("the app answers only through the global it published", script.contains("window.InterlineTr"))
        // Every control call from Kotlin is written against BrowserScript.GLOBAL: if the entry ever
        // publishes a different name, the toggle would do nothing at all and stay quiet about it.
        assertEquals(1, Regex(Regex.escape(BrowserScript.GLOBAL) + "=").findAll(script).count())
        // The bundle is minified, so each entry point is looked for as a whole word.
        listOf(
            "start",
            "stop",
            "setDisplayMode",
            "seg",
            "segDone",
            "batchDone",
            "batchError",
        ).forEach { name ->
            assertTrue("$name missing from the page script", Regex("\\b$name\\b").containsMatchIn(script))
        }
    }

    @Test
    fun the_page_script_needs_nothing_an_extension_gives_it() {
        listOf("chrome.", "browser.runtime", "webext", "dexie", "ai-sdk", "paraglide", "proxy-service")
            .forEach { forbidden ->
                assertFalse("$forbidden would ask for the extension around it", script.contains(forbidden))
            }
    }

    @Test
    fun the_page_script_never_writes_the_page_through_a_whole_element() {
        listOf("document.write", "document.writeIn").forEach { forbidden ->
            assertFalse("$forbidden would throw the page's own markup away", script.contains(forbidden))
        }
    }

    @Test
    fun the_translation_is_marked_so_it_can_be_told_from_the_page_s_words() {
        // Every 译文 node, spinner and error marker carries the translator's own attribute, which is how
        // switching translation off hands the page back exactly as it was.
        assertTrue(script.contains("data-omni"))
    }

    @Test
    fun the_page_script_watches_the_page_instead_of_reading_it_once() {
        assertTrue(script.contains("IntersectionObserver"))
        assertTrue(script.contains("MutationObserver"))
    }

    @Test
    fun the_page_is_told_what_the_reader_reads_in() {
        val options = Json.parseToJsonElement(WebTranslateConfig(target = "ja-JP", errorText = "Translation failed").toJson())
            .jsonObject
        assertEquals("ja-JP", options["target"]?.jsonPrimitive?.content)
        assertEquals(WebTranslateConfig.SOURCE_AUTO, options["source"]?.jsonPrimitive?.content)
        assertEquals(WebTranslateConfig.DISPLAY_TRANSLATION, options["displayMode"]?.jsonPrimitive?.content)
        assertEquals("Translation failed", options["errorText"]?.jsonPrimitive?.content)
        assertEquals("blend", options["bilingualStyle"]?.jsonPrimitive?.content)
        assertEquals(
            "the page's own formatting is left to a text model",
            "false",
            options["richText"]?.jsonPrimitive?.content,
        )
        assertEquals(
            "a whole-page overview is not asked of the phone's model",
            "false",
            options["pageContext"]?.jsonPrimitive?.content,
        )
        assertTrue(options["skipLanguages"]?.jsonArray?.isEmpty() == true)
    }

    @Test
    fun a_run_of_words_is_read_out_of_the_shape_the_page_sends() {
        val items = """["Hello world","Subscribe now"]"""
        assertEquals(
            listOf(WebPiece("1", "Hello world"), WebPiece("2", "Subscribe now")),
            WebPieces.parseBatch(items, null),
        )
    }

    @Test
    fun each_run_of_words_keeps_the_place_it_has_in_the_batch() {
        // A word-run the app will not take is left out on its own, and the ones after it keep their
        // places, so an answer still lands on the words it was asked for.
        val items = """["Hello","12,500","Bonjour le monde"]"""
        assertEquals(
            listOf(WebPiece("1", "Hello"), WebPiece("3", "Bonjour le monde")),
            WebPieces.parseBatch(items, null),
        )
    }

    @Test
    fun the_spaces_around_a_run_of_words_are_taken_off() {
        assertEquals(
            listOf(WebPiece("1", "Saved for later")),
            WebPieces.parseBatch("""["   Saved for later   "]""", null),
        )
    }

    @Test
    fun the_page_a_run_of_words_came_from_travels_with_it() {
        val page = WebPage(title = "Dracula | Standard Ebooks", host = "standardebooks.org")
        val pieces = WebPieces.parseBatch("""["Chapter I"]""", page)
        assertEquals("Dracula | Standard Ebooks · standardebooks.org", pieces.single().context)
    }

    @Test
    fun the_page_behind_a_batch_is_read_out_of_what_the_page_describes_it_with() {
        assertEquals(
            WebPage("The Great Gatsby", "gutenberg.org"),
            WebPieces.parsePage("""{"title":"The Great Gatsby","host":"gutenberg.org","count":2}"""),
        )
        assertEquals(WebPage(null, null), WebPieces.parsePage("""{"count":2}"""))
        assertEquals(null, WebPieces.parsePage("not json"))
        assertEquals(null, WebPieces.parsePage(null))
        assertEquals(null, WebPieces.parsePage("""["title"]"""))
    }

    @Test
    fun a_page_with_no_title_still_names_its_site() {
        assertEquals("example.org", WebPage(title = null, host = "example.org").background())
        assertEquals("", WebPage(null, null).background())
    }

    @Test
    fun a_background_longer_than_the_bridge_will_send_is_cut_down() {
        val page = WebPage(title = "t".repeat(WebPieces.MAX_CONTEXT_CHARS + 200), host = "example.org")
        val pieces = WebPieces.parseBatch("""["news"]""", page)
        assertEquals(1, pieces.size)
        assertEquals(WebPieces.MAX_CONTEXT_CHARS, pieces.single().context?.length)
    }

    @Test
    fun a_word_or_a_number_is_not_a_run_of_words() {
        assertTrue(WebPieces.parseBatch("""["§","12,500","a"]""", null).isEmpty())
    }

    @Test
    fun words_written_in_another_alphabet_are_runs_of_words() {
        assertEquals(
            listOf(WebPiece("1", "你好世界"), WebPiece("2", "Bonjour le monde")),
            WebPieces.parseBatch("""["你好世界","Bonjour le monde"]""", null),
        )
    }

    @Test
    fun a_run_of_words_too_long_for_one_model_call_is_left_out() {
        val items = """["${"a".repeat(WebPieces.MAX_ITEM_CHARS + 1)}","short one"]"""
        assertEquals(listOf(WebPiece("2", "short one")), WebPieces.parseBatch(items, null))
    }

    @Test
    fun a_page_cannot_ask_for_more_words_than_the_bridge_will_take() {
        val items = (1..400).joinToString(prefix = "[", postfix = "]") { "\"news item $it\"" }
        val pieces = WebPieces.parseBatch(items, null)
        assertEquals(WebPieces.MAX_ITEMS, pieces.size)
        assertEquals("1", pieces.first().id)
        assertEquals(WebPieces.MAX_ITEMS.toString(), pieces.last().id)
    }

    @Test
    fun a_page_cannot_ask_for_more_words_than_the_bridge_will_answer_at_once() {
        val each = "y".repeat(900)
        val items = (1..40).joinToString(prefix = "[", postfix = "]") { "\"$each\"" }
        val pieces = WebPieces.parseBatch(items, null)
        assertTrue(pieces.isNotEmpty())
        val total = pieces.sumOf { it.source.length }
        assertTrue("the pieces asked for total $total", total <= WebPieces.MAX_TOTAL_CHARS)
    }

    @Test
    fun a_page_that_sends_something_other_than_words_asks_for_nothing() {
        listOf(null, "", "   ", "not json", "{}", """{"id":"w1","text":"Hello"}""", "[1,2]", "[null]")
            .forEach { items -> assertTrue(WebPieces.parseBatch(items, null).isEmpty()) }
    }

    @Test
    fun a_page_cannot_call_the_bridge_in_a_loop() {
        val window = RequestWindow(limit = 3, windowMs = 1_000)
        assertTrue(window.allow(10_000))
        assertTrue(window.allow(10_100))
        assertTrue(window.allow(10_200))
        assertFalse(window.allow(10_300))
        assertFalse(window.allow(10_999))
        assertTrue(window.allow(11_100))
    }

    @Test
    fun a_word_being_written_is_shown_one_piece_at_a_time() {
        // The model reports the whole of a word-run each time it writes more; the page appends.
        assertEquals("德", streamDelta(null, "德"))
        assertEquals("意志", streamDelta("德", "德意志"))
        assertEquals("朗", streamDelta("德意志", "德意志朗"))
    }

    @Test
    fun nothing_is_sent_when_a_word_has_not_grown() {
        assertEquals(null, streamDelta("德意志", "德意志"))
        assertEquals(null, streamDelta(null, ""))
    }

    @Test
    fun a_word_the_model_took_back_waits_for_its_final_answer() {
        assertEquals(null, streamDelta("德意志", "德一志"))
    }

    @Test
    fun a_word_run_is_made_final_once() {
        // The on-device engine answers a run as soon as it is decoded, and the batch hands the same
        // run over again at the end; the page renders each run once.
        val settled = mutableSetOf<String>()
        assertEquals(mapOf("3" to "搜索"), finalAnswers(settled, mapOf("3" to "搜索")))
        assertEquals(mapOf("4" to "目录"), finalAnswers(settled, mapOf("3" to "搜索", "4" to "目录")))
        assertEquals(emptyMap<String, String>(), finalAnswers(settled, mapOf("3" to "搜索", "4" to "目录")))
    }
}
