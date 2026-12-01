package com.tools123.epubreader.data.epub

import com.tools123.epubreader.core.BlockKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.jsoup.Jsoup

class MarkedTextTest {

    private fun unit(html: String): MarkedUnit =
        MarkedText.of(Jsoup.parseBodyFragment(html).selectFirst("[data-pid]")!!)

    @Test
    fun the_plain_words_stay_the_identity_of_the_paragraph() {
        val marked = unit("<p data-pid=\"p0\">He <em>whispered</em> the name of <i>Moby Dick</i>.</p>")
        assertEquals("He whispered the name of Moby Dick.", marked.plain)
        assertEquals("He <em>whispered</em> the name of <i>Moby Dick</i>.", marked.markup)
    }

    @Test
    fun a_paragraph_without_marks_has_no_markup_to_send() {
        val marked = unit("<p data-pid=\"p0\">A plain sentence.</p>")
        assertEquals("A plain sentence.", marked.plain)
        assertNull(marked.markup)
    }

    @Test
    fun a_link_keeps_its_words_and_loses_its_target() {
        val marked = unit("<p data-pid=\"p0\">See the <a href=\"notes.xhtml#x\">second ledger</a>.</p>")
        assertEquals("See the second ledger.", marked.plain)
        assertNull(marked.markup)
    }

    @Test
    fun a_line_break_survives_and_is_counted() {
        val marked = unit("<p data-pid=\"p0\">The hall<BR>was cold<br>and dark.</p>")
        assertEquals(2, marked.breaks)
        assertEquals("The hall<br>was cold<br>and dark.", marked.markup)
        assertEquals(BlockKind.POETRY, marked.kind)
    }

    @Test
    fun an_angle_bracket_that_belongs_to_a_sentence_is_not_turned_into_a_tag() {
        val marked = unit("<p data-pid=\"p0\">if a &lt; b then <em>stop</em></p>")
        assertEquals("if a < b then stop", marked.plain)
        assertEquals("if a &lt; b then <em>stop</em>", marked.markup)
    }

    @Test
    fun a_span_keeps_its_words_and_loses_its_class() {
        val marked = unit("<p data-pid=\"p0\"><span class=\"drop\">One <strong>two</strong> three</span></p>")
        assertEquals("<span>One <strong>two</strong> three</span>", marked.markup)
        assertEquals("One two three", marked.plain)
    }

    @Test
    fun the_shape_and_the_authors_own_class_name_the_block() {
        assertEquals(BlockKind.CODE, unit("<pre data-pid=\"p0\">fun f() = 1</pre>").kind)
        assertEquals(BlockKind.HEADING, unit("<h3 data-pid=\"p0\">The Terrace</h3>").kind)
        assertEquals(BlockKind.POETRY, unit("<div class=\"verse\" data-pid=\"p0\">a line</div>").kind)
        assertEquals(BlockKind.FOOTNOTE, unit("<div class=\"footnote\" data-pid=\"p0\">See below.</div>").kind)
        assertEquals(BlockKind.DIALOGUE, unit("<p data-pid=\"p0\">“Come in,” he said.</p>").kind)
        assertEquals(BlockKind.PROSE, unit("<p data-pid=\"p0\">The hall was cold and the lamps went out.</p>").kind)
    }

    @Test
    fun a_picture_page_keeps_no_markup_of_its_own() {
        val marked = unit("<p data-pid=\"p0\"><img src=\"pages/page-0001.jpg\" alt=\"7\"/> 7</p>")
        assertEquals("7", marked.plain)
        assertTrue(marked.markup == null)
    }
}
