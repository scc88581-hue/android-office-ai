package com.tools123.epubreader.data.repo

import androidx.room.withTransaction
import com.tools123.epubreader.data.db.AppDatabase
import com.tools123.epubreader.data.web.WebTranslationCache
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

enum class TranslationSource { WEB, BOOK }
data class TranslationCacheItem(
    val id: String, val kind: TranslationSource, val origin: String, val originTitle: String,
    val source: String, val language: String, val createdAt: Long, val preview: String, val bytes: Long,
)

enum class TranslationTimeRange {
    HOUR, TWO_HOURS, FOUR_HOURS, TODAY, WEEK, MONTH;
    fun start(now: Instant, zone: ZoneId): Instant {
        val date = now.atZone(zone).toLocalDate()
        return when (this) {
            HOUR -> now.minusSeconds(3600)
            TWO_HOURS -> now.minusSeconds(7200)
            FOUR_HOURS -> now.minusSeconds(14400)
            TODAY -> date.atStartOfDay(zone).toInstant()
            WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(zone).toInstant()
            MONTH -> date.withDayOfMonth(1).atStartOfDay(zone).toInstant()
        }
    }
    fun matches(at: Long, now: Instant, zone: ZoneId): Boolean = at in start(now, zone).toEpochMilli()..now.toEpochMilli()
}

class TranslationCacheStore(private val web: WebTranslationCache, private val db: AppDatabase) {
    suspend fun records(): List<TranslationCacheItem> = (web.records().map {
        TranslationCacheItem("web:${it.key}", TranslationSource.WEB, it.url, it.url,
            it.source, it.language, it.createdAt, it.preview, it.bytes)
    } + db.translationCacheDao().records().map {
        TranslationCacheItem("book:${it.id}", TranslationSource.BOOK, it.bookId, it.bookTitle,
            it.chapterTitle, it.targetLang, it.createdAt, it.preview, it.bytes)
    }).sortedByDescending { it.createdAt }

    suspend fun delete(items: List<TranslationCacheItem>) {
        val bookIds = items.filter { it.kind == TranslationSource.BOOK }.map { it.id.removePrefix("book:").toLong() }
        db.withTransaction { bookIds.chunked(500).forEach { db.translationCacheDao().delete(it) } }
        web.delete(items.filter { it.kind == TranslationSource.WEB }.map { it.id.removePrefix("web:") })
    }
}
