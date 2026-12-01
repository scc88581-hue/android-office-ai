package com.tools123.epubreader.ui.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnotationMappingTest {

    @Test
    fun bookmark_id_is_stable_for_same_position() {
        val a = AnnotationMapping.bookmarkId("b1", "c1.xhtml", "p3")
        val b = AnnotationMapping.bookmarkId("b1", "c1.xhtml", "p3")
        assertEquals(a, b)
        assertNotEquals(a, AnnotationMapping.bookmarkId("b1", "c1.xhtml", "p4"))
    }

    @Test
    fun generated_ids_are_unique() {
        val ids = List(50) { AnnotationMapping.newId() }
        assertEquals(50, ids.toSet().size)
        assertTrue(ids.all { it.isNotBlank() })
    }

    @Test
    fun bookmark_id_differs_per_book_and_chapter() {
        val base = AnnotationMapping.bookmarkId("b1", "c1.xhtml", "p3")
        assertNotEquals(base, AnnotationMapping.bookmarkId("b2", "c1.xhtml", "p3"))
        assertNotEquals(base, AnnotationMapping.bookmarkId("b1", "c2.xhtml", "p3"))
    }

    @Test
    fun bookmark_entity_uses_stable_id_and_is_a_bookmark() {
        val entity = AnnotationMapping.bookmark("b1", "c1.xhtml", "chapter title", 0)
        assertEquals(AnnotationMapping.bookmarkId("b1", "c1.xhtml", ""), entity.id)
        assertTrue(entity.isBookmark)
        assertNull(entity.startPid)
        assertEquals("chapter title", entity.selectedText)
        assertEquals("b1", entity.bookId)
        assertEquals("c1.xhtml", entity.chapterHref)
    }
}
