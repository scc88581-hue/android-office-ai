package com.tools123.epubreader.data.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImagePdfOrderTest {

    @Test
    fun move_swaps_with_a_neighbour_and_ignores_the_ends() {
        assertEquals(listOf("b", "a", "c"), ImagePdfOrder.move(listOf("a", "b", "c"), 0, 1))
        assertEquals(listOf("b", "a", "c"), ImagePdfOrder.move(listOf("a", "b", "c"), 1, -1))
        assertEquals(listOf("a", "b"), ImagePdfOrder.move(listOf("a", "b"), 0, -1))
        assertEquals(listOf("a", "b"), ImagePdfOrder.move(listOf("a", "b"), 1, 1))
    }

    @Test
    fun drag_lands_on_the_nearest_row_and_relocate_moves_the_item() {
        assertEquals(2, ImagePdfOrder.dropIndex(0, 4, offsetY = 150f, itemSpan = 76f))
        assertEquals(0, ImagePdfOrder.dropIndex(2, 4, offsetY = -200f, itemSpan = 76f))
        assertEquals(3, ImagePdfOrder.dropIndex(3, 4, offsetY = 400f, itemSpan = 76f))
        assertEquals(listOf("b", "c", "a"), ImagePdfOrder.relocate(listOf("a", "b", "c"), 0, 2))
        assertEquals(listOf("a", "b"), ImagePdfOrder.relocate(listOf("a", "b"), 0, 5))
    }

    @Test
    fun base_name_strips_the_extension_and_rejects_a_blank() {
        assertEquals("笔记", ImagePdfOrder.baseName("  笔记.pdf "))
        assertEquals("a_b", ImagePdfOrder.baseName("a/b"))
        assertNull(ImagePdfOrder.baseName("   "))
        assertNull(ImagePdfOrder.baseName(".pdf"))
    }
}
