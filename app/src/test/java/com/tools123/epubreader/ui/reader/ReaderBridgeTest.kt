package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.data.prefs.ReadingStyle
import com.tools123.epubreader.data.prefs.TranslationMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderBridgeTest {

    private val events = mutableListOf<ReaderEvent>()
    private val bridge = ReaderBridge { events += it }

    private val template: String by lazy {
        val stream = ReaderBridgeTest::class.java.classLoader!!.getResourceAsStream("reader.html")
        requireNotNull(stream) { "reader.html missing from test resources" }
        stream.bufferedReader().use { it.readText() }
    }

    @Test
    fun chapterBookmarkClosesBeforeTheTitleAndBodyInHtml() {
        val chapter = """<h2><a id="letter4"/>Letter 4</h2><p data-pid="p1">Body <a href="#letter4">Back</a></p>"""
        val html = ReaderChapterHtml.wrap(4, "letter.xhtml", chapter)
        val dom = org.jsoup.Jsoup.parseBodyFragment(html)
        assertEquals("", dom.getElementById("letter4")!!.text())
        assertEquals("Back", dom.select("a[href]").text())
        assertEquals("Body Back", dom.select("[data-pid]").text())
        assertEquals("i4:p1", dom.select("[data-pid]").attr("data-pid"))
    }

    @Test
    fun forwards_paragraph_tap() {
        bridge.onParagraphTap("p3")
        assertEquals(listOf<ReaderEvent>(ReaderEvent.ParagraphTap("p3")), events)
    }

    @Test
    fun forwards_content_tap() {
        bridge.onReady("")
        bridge.onContentTap("")
        assertEquals(listOf<ReaderEvent>(ReaderEvent.Ready, ReaderEvent.ContentTap), events)
    }

    @Test
    fun parses_scroll_ratio_string() {
        bridge.onScrollProgress("0.4321")
        assertEquals(0.4321f, (events.single() as ReaderEvent.ScrollProgress).ratio, 0.0001f)
    }

    @Test
    fun parses_selection_payload() {
        val payload = """{"startPid":"p1","startOffset":2,"endPid":"p2","endOffset":5,"text":"选中文字"}"""
        val selection = SelectionParser.parse(payload)
        assertEquals("p1", selection.startPid)
        assertEquals(2, selection.startOffset)
        assertEquals("p2", selection.endPid)
        assertEquals(5, selection.endOffset)
        assertEquals("选中文字", selection.text)
    }

    @Test
    fun invalid_selection_payload_yields_empty_text() {
        assertTrue(SelectionParser.parse("not-json").text.isEmpty())
        assertTrue(SelectionParser.parse(null).text.isEmpty())
        assertTrue(SelectionParser.parse("   ").text.isEmpty())
    }

    @Test
    fun selection_payload_without_offsets_defaults_to_zero() {
        val selection = SelectionParser.parse("""{"startPid":"p1","endPid":"p2","text":"abc"}""")
        assertEquals("p1", selection.startPid)
        assertEquals(0, selection.startOffset)
        assertEquals("p2", selection.endPid)
        assertEquals(0, selection.endOffset)
        assertEquals("abc", selection.text)
    }

    @Test
    fun render_embeds_body_and_style_variables() {
        assertTrue(template.contains("<!--CONTENT-->"))
        val html = ReaderTemplate.render(
            template,
            """<p data-pid="p0">hi</p>""",
            ReadingStyle(),
            "en",
            mapOf("translating" to "Translating"),
        )
        assertTrue(html.contains("""<p data-pid="p0">hi</p>"""))
        assertTrue(html.contains("ReaderBridge"))
        assertTrue(html.contains("--fs:18px"))
        assertTrue(html.contains("--lh:1.6"))
        assertTrue(html.contains("--bg:#fdf6e3"))
        assertTrue(html.contains("<html lang=\"en\"") && html.contains("style=\"--fs:18px"))
        assertTrue(html.contains("var UI = {\"translating\":\"Translating\"};"))
        assertTrue(!html.contains("<!--CONTENT-->"))
    }

    @Test
    fun render_uses_theme_palette() {
        val dark = ReaderTemplate.render(
            template,
            "x",
            ReadingStyle(fontSizeSp = 22, theme = com.tools123.epubreader.data.prefs.ReaderTheme.DARK),
            "zh-Hans",
            emptyMap(),
        )
        assertTrue(dark.contains("--fs:22px"))
        assertTrue(dark.contains("--bg:#202020"))
        assertTrue(dark.contains("--fg:#a6a6a6"))
        assertTrue(dark.contains("<html lang=\"zh-Hans\""))
        assertTrue(dark.contains("var UI = {};"))
    }

    @Test
    fun render_boots_the_page_in_the_reading_mode_the_reader_is_in() {
        val original = ReaderTemplate.render(
            template,
            """<p data-pid="p0">hi</p>""",
            ReadingStyle(),
            "en",
            emptyMap(),
            textSelect = false,
            pageZoom = true,
            mode = "original",
        )
        assertTrue(original.contains("""var mode = "original";"""))
        assertTrue(original.contains("var pageZoom = true;"))
        assertTrue(original.contains("var textSelect = false;"))
        val parallel = ReaderTemplate.render(template, "x", ReadingStyle(), "en", emptyMap())
        assertTrue(parallel.contains("""var mode = "parallel";"""))
        assertTrue(parallel.contains("var pageZoom = false;"))
    }

    @Test
    fun js_mode_mapping_matches_reader_shell() {
        assertEquals("parallel", jsMode(TranslationMode.PARALLEL))
        assertEquals("original", jsMode(TranslationMode.ORIGINAL))
        assertEquals("translation", jsMode(TranslationMode.TRANSLATION))
        assertEquals(TranslationMode.PARALLEL, TranslationMode.fromStored("TAP"))
        assertEquals(TranslationMode.TRANSLATION, TranslationMode.fromStored("REPLACE"))
        assertTrue(ReaderPages.followsPages(com.tools123.epubreader.data.document.BookFormat.EPUB))
        assertTrue(ReaderPages.followsPages(com.tools123.epubreader.data.document.BookFormat.TXT))
        assertTrue(ReaderPages.followsPages(com.tools123.epubreader.data.document.BookFormat.MARKDOWN))
        assertTrue(ReaderPages.followsPages(com.tools123.epubreader.data.document.BookFormat.JSON))
        assertTrue(ReaderPages.pageZoom(com.tools123.epubreader.data.document.BookFormat.PDF))
        assertTrue(ReaderPages.pageZoom(com.tools123.epubreader.data.document.BookFormat.DOCX))
        assertFalse(ReaderPages.pageZoom(com.tools123.epubreader.data.document.BookFormat.EPUB))
        val oldWord = "<p data-pid=\"p0\">old Word</p>"
        val pagedWord = "<p class=\"pdf-page\"><img class=\"pdf-page\"/></p>"
        assertFalse(ReaderPages.pageZoom(com.tools123.epubreader.data.document.BookFormat.DOCX, oldWord))
        assertTrue(ReaderPages.pageZoom(com.tools123.epubreader.data.document.BookFormat.DOCX, pagedWord))
        assertTrue(ReaderPages.textSelect(com.tools123.epubreader.data.document.BookFormat.DOCX, oldWord))
        assertFalse(ReaderPages.textSelect(com.tools123.epubreader.data.document.BookFormat.DOCX, pagedWord))
        assertFalse(ReaderPages.offersChapterTranslate(com.tools123.epubreader.data.document.BookFormat.PDF))
        assertFalse(ReaderPages.offersChapterTranslate(com.tools123.epubreader.data.document.BookFormat.DOCX))
        val pages = VisiblePagesParser.parse("""["p1","p2"]""")
        assertEquals(listOf("p1", "p2"), pages.pids)
    }

    @Test
    fun js_map_literal_escapes_quotes_newlines_backslashes_and_emoji() {
        val map = linkedMapOf(
            "p1" to "He said \"hi\"\nthen C:\\path\\to",
            "p2" to "译文 🚀 已完成",
        )
        val literal = jsMapLiteral(map)

        assertTrue(literal.startsWith("{"))
        assertTrue(literal.endsWith("}"))
        val parsed = Json.parseToJsonElement(literal) as JsonObject
        assertEquals(map.getValue("p1"), parsed.getValue("p1").jsonPrimitive.content)
        assertEquals(map.getValue("p2"), parsed.getValue("p2").jsonPrimitive.content)
    }

    @Test
    fun js_map_literal_handles_empty_map_and_control_chars() {
        assertEquals("{}", jsMapLiteral(emptyMap()))
        val tricky = "tab\there\u0001cr\r"
        val parsed = Json.parseToJsonElement(jsMapLiteral(mapOf("p0" to tricky))) as JsonObject
        assertEquals(tricky, parsed.getValue("p0").jsonPrimitive.content)
    }
}
