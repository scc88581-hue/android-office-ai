package com.tools123.epubreader.data.document

import org.junit.Assert.assertEquals
import org.junit.Test

class EditorTextTest {

    @Test
    fun chapters_round_trip_through_headings() {
        val source = listOf(
            "One" to "First line",
            "Two" to "Second line",
        )
        val text = EditorText.fromChapters(source)
        assertEquals(source, EditorText.toChapters(text))
    }

    @Test
    fun text_before_a_heading_is_the_first_chapter() {
        val chapters = EditorText.toChapters("Hello\n# Next\nBody")
        assertEquals("Chapter" to "Hello", chapters[0])
        assertEquals("Next" to "Body", chapters[1])
    }
}
