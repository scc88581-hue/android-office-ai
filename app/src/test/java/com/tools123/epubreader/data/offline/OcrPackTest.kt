package com.tools123.epubreader.data.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrPackTest {
    @Test
    fun dict_appends_one_space_when_the_file_has_none() {
        val chars = OcrDict.characters("你\n好\n")
        assertEquals(listOf("你", "好", " "), chars)
    }

    @Test
    fun dict_keeps_an_existing_space_line() {
        val chars = OcrDict.characters("A\n \nB\r\n")
        assertEquals(listOf("A", " ", "B"), chars)
    }

    @Test
    fun ctc_collapses_repeats_and_keeps_a_char_after_a_blank() {
        val dict = listOf("A", "B")
        val repeated = floatArrayOf(
            0.1f, 0.8f, 0.1f,
            0.1f, 0.8f, 0.1f,
        )
        assertEquals("A", OcrCtc.decode(repeated, 2, 3, true, dict).text)
        val split = floatArrayOf(
            0.1f, 0.8f, 0.1f,
            0.9f, 0.05f, 0.05f,
            0.1f, 0.2f, 0.7f,
        )
        val choice = OcrCtc.decode(split, 3, 3, true, dict)
        assertEquals("AB", choice.text)
        assertEquals(0.75f, choice.score, 0.001f)
    }

    @Test
    fun logits_are_turned_into_probabilities_before_decode() {
        val raw = floatArrayOf(0f, 4f, 0f)
        val probs = OcrCtc.probabilities(raw, 1, 3, true)
        val sum = probs.sum()
        assertEquals(1f, sum, 0.001f)
        assertTrue(probs[1] > 0.9f)
        assertEquals("A", OcrCtc.decode(probs, 1, 3, true, listOf("A", "B")).text)
    }

    @Test
    fun saturated_sigmoid_noise_is_not_sigmoided_again() {
        // The detection head ends in Sigmoid, yet runtimes still emit hair-negative values such as
        // -5.96e-8. Re-sigmoiding the map lifts the background to ~0.5 and merges every text line
        // into one box covering the whole image.
        val map = floatArrayOf(-5.9604645e-8f, 0f, 0.9995935f, 1f)
        assertTrue(OcrImage.isProbabilityMap(map))
        assertEquals(map.toList(), OcrCtc.probabilities(map, 1, 4, true).toList())
    }

    @Test
    fun logits_are_not_treated_as_a_probability_map() {
        assertTrue(!OcrImage.isProbabilityMap(floatArrayOf(-5.9f, 0f, 4f, 1f)))
        assertTrue(!OcrImage.isProbabilityMap(floatArrayOf(0f, 0.5f, 2.5f)))
    }

    @Test
    fun class_axis_is_the_dimension_closest_to_the_dict() {
        val (time, classes, timeMajor) = OcrCtc.layout(longArrayOf(1, 24, 11), 10)
        assertEquals(24, time)
        assertEquals(11, classes)
        assertTrue(timeMajor)
        val swapped = OcrCtc.layout(longArrayOf(1, 11, 24), 10)
        assertEquals(24, swapped.first)
        assertEquals(11, swapped.second)
        assertTrue(!swapped.third)
    }

    @Test
    fun script_choice_prefers_a_matching_pack_and_a_clearly_better_score() {
        assertEquals(OcrScript.KOREAN, OcrScripts.scriptOf("안녕"))
        assertEquals(OcrScript.CYRILLIC, OcrScripts.scriptOf("Привет"))
        assertEquals(OcrScript.ARABIC, OcrScripts.scriptOf("مرحبا"))
        assertEquals(OcrScript.THAI, OcrScripts.scriptOf("สวัสดี"))
        assertNull(OcrScripts.scriptOf("hello"))
        val primary = OcrLineChoice("hello", 0.4f)
        val korean = OcrLineChoice("안녕", 0.41f)
        assertEquals("안녕", OcrScripts.choose(primary, listOf(OcrScript.KOREAN to korean)).text)
        val weaker = OcrLineChoice("안녕", 0.2f)
        val clearer = OcrLineChoice("hello", 0.7f)
        assertEquals("hello", OcrScripts.choose(weaker, listOf(OcrScript.KOREAN to clearer)).text)
        assertEquals("hello", OcrScripts.choose(primary, listOf(OcrScript.KOREAN to OcrLineChoice("  ", 0.99f))).text)
    }

    @Test
    fun boxes_expand_and_group_into_reading_lines() {
        val map = Array(8) { FloatArray(8) }
        for (y in 1..3) {
            for (x in 1..3) map[y][x] = 0.9f
        }
        val boxes = OcrBoxes.fromMap(map, 0.2f, 0.45f)
        assertEquals(1, boxes.size)
        assertTrue(boxes[0].left < 1f)
        assertTrue(boxes[0].right > 4f)
        val wide = OcrImage.detSize(1000, 500)
        assertEquals(1472 to 736, wide)
        val panorama = OcrImage.detSize(100, 4000)
        assertEquals(32 to 1600, panorama)
        val lines = OcrBoxes.readingLines(
            listOf(
                OcrBox(20f, 0f, 30f, 10f),
                OcrBox(0f, 2f, 10f, 12f),
                OcrBox(0f, 40f, 10f, 50f),
            ),
        )
        assertEquals(2, lines.size)
        assertEquals(0f, lines[0][0].left, 0.01f)
        assertEquals(20f, lines[0][1].left, 0.01f)
    }
}
