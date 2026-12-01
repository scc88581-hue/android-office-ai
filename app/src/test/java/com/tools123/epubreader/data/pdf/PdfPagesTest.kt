package com.tools123.epubreader.data.pdf

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfPagesTest {

    @Test
    fun ranges_keep_order_and_skip_duplicates() {
        assertEquals(listOf(1, 2, 3, 5), PdfPages.parse("1-3, 5, 2", 10))
    }

    @Test
    fun pages_outside_the_file_are_left_out() {
        assertEquals(listOf(2), PdfPages.parse("0, 2, 9", 3))
        assertEquals(emptyList<Int>(), PdfPages.parse("a-b", 4))
        assertEquals(emptyList<Int>(), PdfPages.parse("1-2", 0))
    }

    @Test
    fun a_reversed_range_still_walks_upward() {
        assertEquals(listOf(2, 3, 4), PdfPages.parse("4-2", 8))
    }
}
