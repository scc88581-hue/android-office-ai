package com.tools123.epubreader.data.document

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfLayoutTest {

    @Test
    fun a_long_line_wraps_at_the_character_limit() {
        val line = "a".repeat(PdfLayout.CHARACTERS_PER_LINE + 2)
        val wrapped = PdfLayout.wrap(line)
        assertEquals(2, wrapped.size)
        assertEquals(PdfLayout.CHARACTERS_PER_LINE, wrapped[0].length)
        assertEquals(2, wrapped[1].length)
    }

    @Test
    fun pages_split_after_the_line_budget() {
        val text = List(PdfLayout.LINES_PER_PAGE + 1) { "line" }.joinToString("\n")
        val pages = PdfLayout.pages(text)
        assertEquals(2, pages.size)
        assertEquals(PdfLayout.LINES_PER_PAGE, pages[0].size)
        assertEquals(listOf("line"), pages[1])
    }

    @Test
    fun blank_text_is_one_empty_page() {
        assertEquals(listOf(listOf("")), PdfLayout.pages(""))
    }
}
