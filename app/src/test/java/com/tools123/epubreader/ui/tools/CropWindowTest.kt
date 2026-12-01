package com.tools123.epubreader.ui.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class CropWindowTest {

    @Test
    fun full_frame_maps_to_the_whole_bitmap() {
        val pixels = cropPixels(100f, 100f, 100, 100, 1f, 0f, 0f, CropFractions(0f, 0f, 1f, 1f))
        assertEquals(0, pixels[0])
        assertEquals(0, pixels[1])
        assertEquals(100, pixels[2])
        assertEquals(100, pixels[3])
    }

    @Test
    fun zoom_keeps_the_window_on_the_visible_center() {
        val pixels = cropPixels(100f, 100f, 100, 100, 2f, 0f, 0f, CropFractions(0.25f, 0.25f, 0.75f, 0.75f))
        assertEquals(37, pixels[0])
        assertEquals(37, pixels[1])
        assertEquals(25, pixels[2])
        assertEquals(25, pixels[3])
    }

    @Test
    fun default_window_keeps_every_pixel_of_a_letterboxed_photo() {
        // A 900x220 photo in a square view is letterboxed; the default window must keep all of it.
        // An inset window used to cut 108 px off both sides and dropped the first and last
        // characters of every text line, which made on-device OCR return garbage.
        val pixels = cropPixels(100f, 100f, 900, 220, 1f, 0f, 0f, CropFractions())
        assertEquals(0, pixels[0])
        assertEquals(0, pixels[1])
        assertEquals(900, pixels[2])
        assertEquals(220, pixels[3])
    }
}
