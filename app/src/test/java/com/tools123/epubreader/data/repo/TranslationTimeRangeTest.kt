package com.tools123.epubreader.data.repo

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class TranslationTimeRangeTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2026-11-09T15:30:00Z")

    @Test fun hours_are_rolling_and_do_not_include_future_records() {
        listOf(TranslationTimeRange.HOUR to 1, TranslationTimeRange.TWO_HOURS to 2,
            TranslationTimeRange.FOUR_HOURS to 4).forEach { (range, hours) ->
            val boundary = now.minusSeconds(hours * 3600L).toEpochMilli()
            assertTrue(range.matches(boundary, now, zone))
            assertFalse(range.matches(boundary - 1, now, zone))
            assertFalse(range.matches(now.toEpochMilli() + 1, now, zone))
        }
    }

    @Test fun calendar_ranges_start_at_local_midnight_and_week_starts_on_monday() {
        assertEquals(Instant.parse("2026-11-08T16:00:00Z"), TranslationTimeRange.TODAY.start(now, zone))
        assertEquals(Instant.parse("2026-11-08T16:00:00Z"), TranslationTimeRange.WEEK.start(now, zone))
        assertEquals(Instant.parse("2026-10-31T16:00:00Z"), TranslationTimeRange.MONTH.start(now, zone))
        val sunday = Instant.parse("2026-11-15T12:00:00Z")
        assertEquals(TranslationTimeRange.WEEK.start(now, zone), TranslationTimeRange.WEEK.start(sunday, zone))
    }

    @Test fun calendar_day_handles_daylight_saving_without_assuming_24_hours() {
        val newYork = ZoneId.of("America/New_York")
        val afterChange = Instant.parse("2026-11-02T04:30:00Z")
        assertEquals(Instant.parse("2026-11-01T04:00:00Z"), TranslationTimeRange.TODAY.start(afterChange, newYork))
    }
}
