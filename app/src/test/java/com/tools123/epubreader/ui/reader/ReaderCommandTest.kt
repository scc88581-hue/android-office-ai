package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.data.prefs.TranslationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderCommandTest {

    private fun unit(pid: String, text: String) = TranslateUnit(pid, text)

    @Test
    fun chapter_index_navigation_clamps_at_bounds() {
        assertEquals(1, ReaderNavigation.next(0, 3))
        assertEquals(2, ReaderNavigation.next(2, 3))
        assertEquals(0, ReaderNavigation.previous(0))
        assertEquals(1, ReaderNavigation.previous(2))
        assertEquals(0, ReaderNavigation.next(0, 0))
    }

    @Test
    fun progress_ratio_is_clamped() {
        assertEquals(0f, ReaderNavigation.clampRatio(-1f), 0f)
        assertEquals(1f, ReaderNavigation.clampRatio(3f), 0f)
        assertEquals(0.5f, ReaderNavigation.clampRatio(0.5f), 0f)
    }

    @Test
    fun initial_mode_defaults_to_parallel() {
        assertEquals(TranslationMode.PARALLEL, ReaderDefaults.mode)
    }

    @Test
    fun chapter_auto_advance_only_when_at_end() {
        assertTrue(ReaderNavigation.shouldAdvance(0.995f))
        assertFalse(ReaderNavigation.shouldAdvance(0.9f))
    }

    @Test
    fun context_map_is_empty_for_no_units() {
        assertEquals(emptyMap<String, String>(), ReaderContextMap.of(emptyList()))
    }

    @Test
    fun context_map_first_unit_has_only_after() {
        val units = listOf(unit("p0", "A"), unit("p1", "B"))
        assertEquals("B", ReaderContextMap.of(units)["p0"])
    }

    @Test
    fun context_map_last_unit_has_only_before() {
        val units = listOf(unit("p0", "A"), unit("p1", "B"))
        assertEquals("A", ReaderContextMap.of(units)["p1"])
    }

    @Test
    fun context_map_blank_neighbours_are_filtered() {
        val units = listOf(unit("p0", "A"), unit("p1", "   "), unit("p2", "C"))
        val map = ReaderContextMap.of(units)
        assertEquals("A\nC", map["p1"])
        assertEquals("", map["p0"])
        assertEquals("", map["p2"])
    }

    @Test
    fun context_map_has_an_entry_per_unit() {
        val units = listOf(unit("p0", "A"), unit("p1", "B"), unit("p2", "C"))
        assertEquals(units.size, ReaderContextMap.of(units).size)
    }
}
