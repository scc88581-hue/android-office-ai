package com.tools123.epubreader.data.stats

import com.tools123.epubreader.data.db.ReadingSessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class StatsCalculatorTest {

    @Test
    fun last_days_are_ascending_and_include_today() {
        val days = StatsCalculator.lastNDays(LocalDate.of(2026, 10, 23), 7)
        assertEquals(
            listOf(
                "2026-10-17", "2026-10-18", "2026-10-19", "2026-10-20",
                "2026-10-21", "2026-10-22", "2026-10-23",
            ),
            days,
        )
    }

    @Test
    fun daily_totals_zero_fill_missing_days() {
        val days = StatsCalculator.lastNDays(LocalDate.of(2026, 10, 23), 3)
        val rows = listOf(
            ReadingSessionEntity("2026-10-23", "b1", 120),
            ReadingSessionEntity("2026-10-23", "b2", 60),
            ReadingSessionEntity("2026-10-21", "b1", 30),
        )
        val totals = StatsCalculator.dailyTotals(days, rows)
        assertEquals(listOf(30L, 0L, 180L), totals.map { it.seconds })
        assertEquals(days, totals.map { it.day })
    }

    @Test
    fun ignores_rows_outside_range() {
        val days = StatsCalculator.lastNDays(LocalDate.of(2026, 10, 23), 2)
        val rows = listOf(ReadingSessionEntity("2026-01-01", "b1", 999))
        assertEquals(listOf(0L, 0L), StatsCalculator.dailyTotals(days, rows).map { it.seconds })
    }

    @Test
    fun single_session_today_is_counted_once() {
        val days = StatsCalculator.lastNDays(LocalDate.of(2026, 10, 23), 1)
        val rows = listOf(ReadingSessionEntity("2026-10-23", "b1", 100))
        val totals = StatsCalculator.dailyTotals(days, rows)
        assertEquals(1, totals.size)
        assertEquals("2026-10-23", totals.single().day)
        assertEquals(100L, totals.single().seconds)
    }

    @Test
    fun finished_requires_last_chapter_and_ninety_five_percent() {
        assertTrue(StatsCalculator.isFinished("c9.xhtml", "c9.xhtml", 0.95f))
        assertTrue(StatsCalculator.isFinished("c9.xhtml", "c9.xhtml", 1f))
        assertFalse(StatsCalculator.isFinished("c9.xhtml", "c9.xhtml", 0.949f))
        assertFalse(StatsCalculator.isFinished("c8.xhtml", "c9.xhtml", 1f))
        assertFalse(StatsCalculator.isFinished(null, "c9.xhtml", 1f))
        assertFalse(StatsCalculator.isFinished("c9.xhtml", null, 1f))
    }

    @Test
    fun splits_duration_into_hours_and_minutes() {
        assertEquals(0L to 0L, StatsCalculator.durationParts(0))
        assertEquals(0L to 45L, StatsCalculator.durationParts(45 * 60))
        assertEquals(1L to 0L, StatsCalculator.durationParts(3600))
        assertEquals(2L to 5L, StatsCalculator.durationParts(2 * 3600 + 5 * 60))
        assertEquals(0L to 1L, StatsCalculator.durationParts(30))
        assertEquals(0L to 1L, StatsCalculator.durationParts(59))
    }
}
