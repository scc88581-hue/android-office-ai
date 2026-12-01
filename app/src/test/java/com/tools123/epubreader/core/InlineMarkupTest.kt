package com.tools123.epubreader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineMarkupTest {

    @Test
    fun opening_tags_are_read_in_the_order_the_book_wrote_them() {
        assertEquals(
            listOf("em", "sup"),
            InlineMarkup.tags("Moby <em>Dick</em>, chapter 3<sup>2</sup>"),
        )
        assertEquals(emptyList<String>(), InlineMarkup.tags("no marks at all"))
    }

    @Test
    fun an_angle_bracket_in_a_sentence_is_not_a_tag() {
        assertFalse(InlineMarkup.hasMarkup("if a < b then stop"))
        assertTrue(InlineMarkup.hasMarkup("if <em>a</em> then stop"))
    }

    @Test
    fun a_model_that_brought_the_tags_back_keeps_them() {
        val source = "He <em>whispered</em> the title<sup>1</sup>"
        assertEquals(
            "他<em>低语</em>了那个书名<sup>1</sup>",
            InlineMarkup.repair(source, "他<em>低语</em>了那个书名<sup>1</sup>"),
        )
    }

    @Test
    fun a_model_that_escaped_its_tags_has_them_let_back_through() {
        assertEquals(
            "他<em>低语</em>",
            InlineMarkup.repair("He <em>whispered</em>", "他&lt;em&gt;低语&lt;/em&gt;"),
        )
    }

    @Test
    fun a_model_that_lost_a_tag_answers_in_plain_words() {
        assertEquals(
            "他低语了书名",
            InlineMarkup.repair("He <em>whispered</em> the title", "他低语了书名"),
        )
    }

    @Test
    fun a_model_that_reordered_the_tags_answers_in_plain_words() {
        assertEquals(
            "乙 与 甲",
            InlineMarkup.repair("<em>甲</em> 与 <strong>乙</strong>", "<strong>乙</strong> 与 <em>甲</em>"),
        )
    }

    @Test
    fun a_stray_block_tag_never_reaches_the_page() {
        assertEquals(
            "他说",
            InlineMarkup.repair("He <em>said</em>", "<div>他说</div>"),
        )
        assertFalse(InlineMarkup.onlyKeptTags("<div>x</div>"))
        assertTrue(InlineMarkup.onlyKeptTags("x<em>y</em><br>"))
    }

    @Test
    fun a_paragraph_that_was_never_marked_up_stays_plain() {
        assertEquals("他说", InlineMarkup.repair("He said", "他说"))
        assertEquals("他说", InlineMarkup.repair("He said", "<b>他说</b>"))
    }

    @Test
    fun stripping_turns_a_line_break_into_a_line_break() {
        assertEquals("一行\n两行", InlineMarkup.strip("一行<br>两行"))
        assertEquals("一行\n两行", InlineMarkup.strip("一行<br/>两行"))
    }

    @Test
    fun plain_text_is_escaped_so_a_tag_cannot_be_built_out_of_a_sentence() {
        assertEquals("a &lt; b &amp; c", InlineMarkup.escapePlainText("a < b & c"))
    }
}
