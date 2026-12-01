package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.db.BookDao
import com.tools123.epubreader.data.db.ChapterDao
import com.tools123.epubreader.data.db.ProgressDao
import com.tools123.epubreader.data.db.ReadingSessionDao
import com.tools123.epubreader.data.stats.StatsCalculator
import java.time.LocalDate

class StatsRepository(
    private val sessionDao: ReadingSessionDao,
    private val bookDao: BookDao,
    private val chapterDao: ChapterDao,
    private val progressDao: ProgressDao,
) {
    suspend fun addTime(day: String, bookId: String, seconds: Long) {
        if (seconds <= 0) return
        sessionDao.increment(day, bookId, seconds)
    }

    suspend fun totalSeconds(): Long = sessionDao.totalSeconds() ?: 0L

    suspend fun last7Days(today: LocalDate): List<StatsCalculator.DailyReading> {
        val days = StatsCalculator.lastNDays(today, 7)
        return StatsCalculator.dailyTotals(days, sessionDao.secondsByDay(days.first(), days.last()))
    }

    suspend fun readBookCount(): Int = sessionDao.distinctBooks().size

    suspend fun finishedBookCount(): Int {
        val books = bookDao.all()
        var finished = 0
        for (book in books) {
            val last = chapterDao.lastHref(book.id)
            val progress = progressDao.byBook(book.id)
            if (StatsCalculator.isFinished(progress?.chapterHref, last, progress?.scrollRatio ?: 0f)) {
                finished++
            }
        }
        return finished
    }
}
