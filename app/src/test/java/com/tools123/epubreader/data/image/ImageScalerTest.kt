package com.tools123.epubreader.data.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ImageScalerTest {

    @Test
    fun keeps_small_images_unchanged() {
        assertEquals(800 to 600, scaledSize(800, 600, 1600))
    }

    @Test
    fun keeps_images_at_exact_boundary_unchanged() {
        assertEquals(1600 to 900, scaledSize(1600, 900, 1600))
        assertEquals(1600 to 1600, scaledSize(1600, 1600, 1600))
    }

    @Test
    fun scales_landscape_by_long_edge() {
        assertEquals(1600 to 900, scaledSize(3200, 1800, 1600))
    }

    @Test
    fun scales_portrait_by_long_edge() {
        assertEquals(900 to 1600, scaledSize(1800, 3200, 1600))
    }

    @Test
    fun rounds_short_edge_instead_of_truncating() {
        assertEquals(1000 to 667, scaledSize(3000, 2000, 1000))
    }

    @Test
    fun never_returns_zero_dimension() {
        val (w, h) = scaledSize(4000, 1, 1600)
        assertEquals(1600, w)
        assertEquals(1, h)
    }

    @Test
    fun clamps_degenerate_zero_dimensions() {
        assertEquals(1 to 1, scaledSize(0, 0, 1600))
    }

    @Test
    fun clamps_negative_dimensions() {
        assertEquals(1 to 1, scaledSize(-40, -80, 1600))
    }

    @Test
    fun rejects_non_positive_max_dimension() {
        assertThrows(IllegalArgumentException::class.java) { scaledSize(800, 600, 0) }
        assertThrows(IllegalArgumentException::class.java) { scaledSize(800, 600, -1) }
    }
}
