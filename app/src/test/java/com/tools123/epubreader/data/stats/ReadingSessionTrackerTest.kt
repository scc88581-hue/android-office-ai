package com.tools123.epubreader.data.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ReadingSessionTrackerTest {

    private var now = 0L
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun tracker(injectedZone: ZoneId = zone) = ReadingSessionTracker(
        clock = { now },
        zone = injectedZone,
    )

    private fun instantAt(day: LocalDate, hour: Int, minute: Int): Long =
        day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun dayAt(hour: Int, minute: Int): Long =
        instantAt(LocalDate.of(2026, 10, 23), hour, minute)

    @Test
    fun accumulates_only_while_running() {
        val t = tracker()
        now = dayAt(10, 0)
        t.start()
        now = dayAt(10, 1)
        assertEquals(listOf("2026-10-23" to 60L), t.collect())
        now = dayAt(10, 5)
        assertEquals(listOf("2026-10-23" to 240L), t.collect())
        assertEquals(emptyList<Pair<String, Long>>(), t.stop())
        assertFalse(t.isRunning)
        now = dayAt(10, 10)
        assertEquals(emptyList<Pair<String, Long>>(), t.collect())
    }

    @Test
    fun stop_returns_remaining_delta_once() {
        val t = tracker()
        now = dayAt(9, 0)
        t.start()
        now = dayAt(9, 0) + 90_000
        assertEquals(listOf("2026-10-23" to 90L), t.stop())
        assertEquals(emptyList<Pair<String, Long>>(), t.stop())
        assertFalse(t.isRunning)
    }

    @Test
    fun resume_after_stop_continues() {
        val t = tracker()
        now = dayAt(9, 0)
        t.start()
        now = dayAt(9, 0) + 30_000
        t.stop()
        now = dayAt(9, 10)
        t.start()
        now = dayAt(9, 10) + 30_000
        assertEquals(listOf("2026-10-23" to 30L), t.collect())
    }

    @Test
    fun splits_across_midnight_exactly() {
        val t = tracker()
        now = dayAt(23, 59)
        t.start()
        now = dayAt(23, 59) + 120_000
        assertEquals(
            listOf("2026-10-23" to 60L, "2026-10-24" to 60L),
            t.stop(),
        )
    }

    @Test
    fun start_while_running_is_idempotent() {
        val t = tracker()
        now = dayAt(8, 0)
        t.start()
        now = dayAt(8, 0) + 10_000
        t.start()
        now = dayAt(8, 0) + 40_000
        assertEquals(listOf("2026-10-23" to 40L), t.collect())
        assertTrue(t.isRunning)
    }

    @Test
    fun day_boundaries_follow_injected_zone() {
        val start = Instant.parse("2026-10-23T14:59:00Z").toEpochMilli()

        val tokyo = tracker(ZoneId.of("Asia/Tokyo"))
        now = start
        tokyo.start()
        now = start + 120_000
        assertEquals(
            listOf("2026-10-23" to 60L, "2026-10-24" to 60L),
            tokyo.stop(),
        )

        val utc = tracker(ZoneId.of("UTC"))
        now = start
        utc.start()
        now = start + 120_000
        assertEquals(listOf("2026-10-23" to 120L), utc.stop())
    }

    @Test
    fun splits_on_the_previous_day_for_negative_offsets() {
        val honolulu = tracker(ZoneId.of("Pacific/Honolulu"))
        val start = Instant.parse("2026-10-23T09:59:00Z").toEpochMilli()
        now = start
        honolulu.start()
        now = start + 120_000
        assertEquals(
            listOf("2026-10-22" to 60L, "2026-10-23" to 60L),
            honolulu.stop(),
        )
    }

    @Test
    fun handles_dst_fallback_day() {
        val newYork = ZoneId.of("America/New_York")
        val t = tracker(newYork)
        now = LocalDate.of(2026, 11, 1).atTime(1, 30).atZone(newYork).toInstant().toEpochMilli()
        t.start()
        now += 3_600_000
        assertEquals(listOf("2026-11-01" to 3600L), t.stop())
    }

    @Test
    fun accepts_explicit_now_argument() {
        val t = tracker()
        t.start(dayAt(7, 0))
        assertEquals(listOf("2026-10-23" to 5L), t.collect(dayAt(7, 0) + 5_000))
        assertEquals(emptyList<Pair<String, Long>>(), t.stop(dayAt(7, 0) + 5_500))
    }

    @Test
    fun carries_sub_second_remainders() {
        val t = tracker()
        now = dayAt(9, 0)
        t.start()
        now += 600
        assertEquals(emptyList<Pair<String, Long>>(), t.collect())
        now += 600
        assertEquals(listOf("2026-10-23" to 1L), t.collect())
    }

    @Test
    fun stop_drains_remainders_collected_earlier() {
        val t = tracker()
        now = dayAt(9, 0)
        t.start()
        now += 900
        assertEquals(emptyList<Pair<String, Long>>(), t.collect())
        now += 900
        assertEquals(listOf("2026-10-23" to 1L), t.collect())
        now += 200
        assertEquals(listOf("2026-10-23" to 1L), t.stop())
        assertEquals(emptyList<Pair<String, Long>>(), t.stop())
    }

    @Test
    fun ignores_clock_going_backwards() {
        val t = tracker()
        now = dayAt(9, 0)
        t.start()
        now = dayAt(9, 0) + 60_000
        assertEquals(listOf("2026-10-23" to 60L), t.collect())
        now = dayAt(9, 0) + 30_000
        assertEquals(emptyList<Pair<String, Long>>(), t.collect())
        now = dayAt(9, 0) + 90_000
        assertEquals(listOf("2026-10-23" to 30L), t.collect())
    }

    @Test
    fun splits_a_session_longer_than_two_days() {
        val t = tracker()
        now = dayAt(10, 0)
        t.start()
        now += 50 * 3_600_000L
        assertEquals(
            listOf(
                "2026-10-23" to 50_400L,
                "2026-10-24" to 86_400L,
                "2026-10-25" to 43_200L,
            ),
            t.stop(),
        )
    }
}
