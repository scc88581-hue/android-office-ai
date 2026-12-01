package com.tools123.epubreader.data.stats

import com.tools123.epubreader.data.db.ReadingSessionEntity
import java.time.LocalDate
import java.time.format.DateTimeFormatter

object StatsCalculator {

    data class DailyReading(val day: String, val seconds: Long)

    private val formatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun lastNDays(today: LocalDate, n: Int): List<String> =
        (n - 1 downTo 0).map { today.minusDays(it.toLong()).format(formatter) }

    fun dailyTotals(days: List<String>, rows: List<ReadingSessionEntity>): List<DailyReading> {
        val wanted = days.toSet()
        val sums = rows.filter { it.day in wanted }.groupBy { it.day }.mapValues { (_, v) -> v.sumOf { it.seconds } }
        return days.map { day -> DailyReading(day, sums[day] ?: 0L) }
    }

    fun isFinished(progressHref: String?, lastChapterHref: String?, ratio: Float): Boolean =
        progressHref != null && lastChapterHref != null &&
            progressHref == lastChapterHref && ratio >= 0.95f

    fun durationParts(seconds: Long): Pair<Long, Long> {
        if (seconds <= 0) return 0L to 0L
        val minutes = seconds / 60
        if (minutes <= 0) return 0L to 1L
        return (minutes / 60) to (minutes % 60)
    }
}
