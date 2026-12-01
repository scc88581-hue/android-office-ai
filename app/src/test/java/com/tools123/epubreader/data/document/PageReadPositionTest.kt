package com.tools123.epubreader.data.document

import org.junit.Assert.assertEquals
import org.junit.Test

class PageReadPositionTest {

    @Test
    fun a_chapter_opens_on_its_first_page() {
        assertEquals(0, PageReadPosition.pageFor(0, 0f, 3))
        assertEquals(3, PageReadPosition.pageFor(1, 0f, 3))
    }

    @Test
    fun a_stored_fraction_lands_on_the_page_inside_the_chapter() {
        assertEquals(4, PageReadPosition.pageFor(1, 1f / 3f, 3))
        assertEquals(5, PageReadPosition.pageFor(1, 2f / 3f, 3))
    }

    @Test
    fun a_visible_page_maps_back_to_its_chapter() {
        assertEquals(1, PageReadPosition.chapterFor(4, 3, 10))
        assertEquals(9, PageReadPosition.chapterFor(400, 3, 10))
        assertEquals(0, PageReadPosition.chapterFor(0, 3, 0))
        assertEquals(2f / 3f, PageReadPosition.ratioInChapter(5, 3), 0.0001f)
    }
}
