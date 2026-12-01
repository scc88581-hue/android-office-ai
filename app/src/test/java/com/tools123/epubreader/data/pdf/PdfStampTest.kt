package com.tools123.epubreader.data.pdf

import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfStampTest {

    private val wide = PDRectangle(200f, 100f)

    private fun mark(left: Float, bottom: Float, width: Float, height: Float) =
        PdfStamp.Mark(page = 0, left = left, bottom = bottom, width = width, height = height, png = byteArrayOf(1))

    @Test
    fun an_unrotated_page_keeps_the_visible_place() {
        val placed = PdfStamp.rect(wide, 0, mark(left = 0.5f, bottom = 0.25f, width = 0.2f, height = 0.5f))
        assertEquals(100f, placed.x, 0.01f)
        assertEquals(25f, placed.y, 0.01f)
        assertEquals(40f, placed.width, 0.01f)
        assertEquals(50f, placed.height, 0.01f)
    }

    @Test
    fun a_quarter_turn_swaps_the_sides_and_keeps_the_visible_corner() {
        // The page shows 100 wide by 200 tall once turned, so a mark measured against the visible page
        // has to come out sideways in user space yet stay at the same visible spot.
        val placed = PdfStamp.rect(wide, 90, mark(left = 0.5f, bottom = 0.25f, width = 0.2f, height = 0.5f))
        assertEquals(50f, placed.x, 0.01f)
        assertEquals(50f, placed.y, 0.01f)
        assertEquals(100f, placed.width, 0.01f)
        assertEquals(20f, placed.height, 0.01f)
    }

    @Test
    fun a_half_turn_mirrors_both_axes() {
        val placed = PdfStamp.rect(wide, 180, mark(left = 0.5f, bottom = 0.25f, width = 0.2f, height = 0.5f))
        assertEquals(60f, placed.x, 0.01f)
        assertEquals(25f, placed.y, 0.01f)
        assertEquals(40f, placed.width, 0.01f)
        assertEquals(50f, placed.height, 0.01f)
    }

    @Test
    fun the_three_quarter_turn_is_the_mirror_of_a_quarter_turn() {
        val placed = PdfStamp.rect(wide, 270, mark(left = 0.5f, bottom = 0.25f, width = 0.2f, height = 0.5f))
        assertEquals(50f, placed.x, 0.01f)
        assertEquals(30f, placed.y, 0.01f)
        assertEquals(100f, placed.width, 0.01f)
        assertEquals(20f, placed.height, 0.01f)
    }

    @Test
    fun a_page_turned_backwards_is_read_as_the_same_turn() {
        val forward = PdfStamp.rect(wide, 90, mark(0.1f, 0.2f, 0.3f, 0.4f))
        val backward = PdfStamp.rect(wide, -270, mark(0.1f, 0.2f, 0.3f, 0.4f))
        assertEquals(forward.x, backward.x, 0.001f)
        assertEquals(forward.y, backward.y, 0.001f)
        assertEquals(forward.width, backward.width, 0.001f)
        assertEquals(forward.height, backward.height, 0.001f)
    }

    @Test
    fun a_crop_box_that_sits_off_the_origin_moves_the_mark_with_it() {
        // This PDFBox reads the four arguments as lower left, then width and height: a 120 x 130 crop box
        // sitting at (30,40). The mark is placed against that box, so it rides along when the box moves.
        val offset = PDRectangle(30f, 40f, 120f, 130f)
        assertEquals(30f, offset.lowerLeftX, 0.01f)
        assertEquals(40f, offset.lowerLeftY, 0.01f)
        assertEquals(120f, offset.width, 0.01f)
        assertEquals(130f, offset.height, 0.01f)
        val placed = PdfStamp.rect(offset, 0, mark(0.5f, 0.25f, 0.2f, 0.5f))
        assertEquals(30f + 60f, placed.x, 0.01f)
        assertEquals(40f + 32.5f, placed.y, 0.01f)
        assertEquals(24f, placed.width, 0.01f)
        assertEquals(65f, placed.height, 0.01f)
        // Nothing sticks out of the page the reader is signing.
        assertTrue(placed.x >= offset.lowerLeftX)
        assertTrue(placed.x + placed.width <= offset.lowerLeftX + offset.width)
        assertTrue(placed.y >= offset.lowerLeftY)
        assertTrue(placed.y + placed.height <= offset.lowerLeftY + offset.height)
    }

    @Test
    fun a_mark_that_reaches_past_the_page_is_pulled_back_onto_it() {
        val placed = PdfStamp.rect(wide, 0, mark(left = 1.4f, bottom = -0.6f, width = 2f, height = 0.5f))
        assertEquals(200f, placed.x, 0.01f)
        assertEquals(0f, placed.y, 0.01f)
        assertEquals(200f, placed.width, 0.01f)
        assertEquals(50f, placed.height, 0.01f)
    }
}
