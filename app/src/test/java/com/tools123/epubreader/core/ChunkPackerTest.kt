package com.tools123.epubreader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ChunkPackerTest {

    private fun units(vararg texts: String) =
        texts.mapIndexed { i, t -> TranslateUnit("p$i", t) }

    @Test
    fun drops_blank_units_and_trims_text() {
        val packed = ChunkPacker().pack(units("  hello  ", "   ", "", "world"))
        assertEquals(1, packed.size)
        assertEquals(listOf("hello", "world"), packed[0].map { it.text })
    }

    @Test
    fun splits_when_max_chars_exceeded() {
        val packed = ChunkPacker(maxChars = 10, maxUnits = 10)
            .pack(units("123456", "123456", "123456"))
        assertEquals(listOf(listOf("p0", "p1"), listOf("p2")), packed.map { c -> c.map { it.pid } })
    }

    @Test
    fun splits_when_max_units_exceeded() {
        val packed = ChunkPacker(maxChars = 1000, maxUnits = 2).pack(units("a", "b", "c"))
        assertEquals(listOf(listOf("p0", "p1"), listOf("p2")), packed.map { c -> c.map { it.pid } })
    }

    @Test
    fun oversized_single_unit_gets_its_own_chunk() {
        val packed = ChunkPacker(maxChars = 5, maxUnits = 10).pack(units("1234567890", "x"))
        assertEquals(listOf(listOf("p0"), listOf("p1")), packed.map { c -> c.map { it.pid } })
    }

    @Test
    fun empty_input_yields_no_chunks() {
        assertTrue(ChunkPacker().pack(emptyList()).isEmpty())
    }

    @Test
    fun fully_blank_input_yields_no_chunks() {
        val packed = ChunkPacker()
            .pack(listOf(TranslateUnit("p0", "  "), TranslateUnit("p1", "")))
        assertTrue(packed.isEmpty())
    }

    @Test
    fun soft_bound_allows_one_chunk_to_exceed_max_chars_by_a_unit() {
        val packed = ChunkPacker(maxChars = 3).pack(units("abc", "def"))
        assertEquals(1, packed.size)
        assertEquals(listOf("p0", "p1"), packed[0].map { it.pid })
        assertEquals(6, packed[0].sumOf { it.text.length })
    }

    @Test
    fun rejects_non_positive_limits() {
        assertThrows(IllegalArgumentException::class.java) { ChunkPacker(maxChars = 0) }
        assertThrows(IllegalArgumentException::class.java) { ChunkPacker(maxUnits = 0) }
    }
}
