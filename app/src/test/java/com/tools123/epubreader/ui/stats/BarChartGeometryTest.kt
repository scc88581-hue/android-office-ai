package com.tools123.epubreader.ui.stats

import org.junit.Assert.assertEquals
import org.junit.Test

class BarChartGeometryTest {

    @Test
    fun empty_input_yields_empty_output() {
        assertEquals(emptyList<Float>(), BarChartGeometry.barHeights(emptyList(), 100f))
    }

    @Test
    fun scales_proportionally_to_max() {
        val heights = BarChartGeometry.barHeights(listOf(0L, 50L, 100L), 200f)
        assertEquals(2f, heights[0], 0.001f)
        assertEquals(100f, heights[1], 0.001f)
        assertEquals(200f, heights[2], 0.001f)
    }

    @Test
    fun all_zero_values_get_min_visible_height() {
        assertEquals(listOf(2f, 2f), BarChartGeometry.barHeights(listOf(0L, 0L), 100f))
    }

    @Test
    fun clamps_to_max_height() {
        assertEquals(200f, BarChartGeometry.barHeights(listOf(10L, 999L), 200f)[1], 0.001f)
    }

    @Test
    fun negative_value_gets_min_visible_height() {
        assertEquals(2f, BarChartGeometry.barHeights(listOf(-50L, 100L), 200f)[0], 0.001f)
    }

    @Test
    fun tiny_non_zero_value_gets_min_visible_height_not_sub_pixel() {
        assertEquals(2f, BarChartGeometry.barHeights(listOf(1000L, 1L), 200f)[1], 0.001f)
    }
}
