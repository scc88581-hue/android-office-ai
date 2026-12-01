package com.tools123.epubreader.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Query("UPDATE books SET filePath = :path WHERE id = :id")
    suspend fun sourcePath(id: String, path: String)

    @Query("SELECT id, lastOpenedAt FROM books")
    fun observeOpened(): Flow<List<BookOpenStamp>>

    @Upsert
    suspend fun upsert(book: BookEntity)

    @Query("SELECT * FROM books ORDER BY pinned DESC, lastOpenedAt DESC, addedAt DESC")
    suspend fun all(): List<BookEntity>

    @Query("SELECT * FROM books WHERE filePath = :path LIMIT 1")
    suspend fun byPath(path: String): BookEntity?

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun byId(id: String): BookEntity?

    @Query("UPDATE books SET lastOpenedAt = :at WHERE id = :id")
    suspend fun touchOpened(id: String, at: Long)

    @Query("UPDATE books SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean)

    @Query("UPDATE books SET title = :title WHERE id = :id")
    suspend fun setTitle(id: String, title: String)

    @Query("UPDATE books SET chapterCount = :count WHERE id = :id")
    suspend fun setChapterCount(id: String, count: Int)

    @Query("DELETE FROM books WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM books WHERE originId = :originId ORDER BY addedAt DESC")
    suspend fun aiVersions(originId: String): List<BookEntity>

    @Query("UPDATE books SET originId = :originId WHERE id = :id")
    suspend fun setOrigin(id: String, originId: String?)
}

data class BookOpenStamp(val id: String, val lastOpenedAt: Long)

data class SearchChapterInfo(val href: String, val title: String, val textLength: Int)

@Dao
interface ChapterDao {
    @Query("SELECT href, title, length(plainText) AS textLength FROM chapters WHERE bookId = :bookId ORDER BY spineIndex ASC")
    suspend fun searchChapters(bookId: String): List<SearchChapterInfo>

    @Query("SELECT substr(plainText, :start, :length) FROM chapters WHERE bookId = :bookId AND href = :href")
    suspend fun searchChunk(bookId: String, href: String, start: Int, length: Int): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<ChapterEntity>)

    @Query("SELECT href FROM chapters WHERE bookId = :bookId ORDER BY spineIndex DESC LIMIT 1")
    suspend fun lastHref(bookId: String): String?

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY spineIndex ASC")
    suspend fun byBook(bookId: String): List<ChapterEntity>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId AND href = :href")
    suspend fun byHref(bookId: String, href: String): ChapterEntity?

    @Query(
        "SELECT * FROM chapters WHERE bookId = :bookId AND plainText LIKE :like ESCAPE '\\' " +
            "ORDER BY spineIndex ASC LIMIT :limit OFFSET :offset"
    )
    suspend fun search(bookId: String, like: String, limit: Int, offset: Int): List<ChapterEntity>

    @Query("DELETE FROM chapters WHERE bookId = :bookId")
    suspend fun deleteByBook(bookId: String)
}

@Dao
interface ProgressDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(p: ProgressEntity)

    @Query("SELECT * FROM progress WHERE bookId = :bookId")
    suspend fun byBook(bookId: String): ProgressEntity?

    @Query("DELETE FROM progress WHERE bookId = :bookId")
    suspend fun delete(bookId: String)
}

@Dao
interface TranslationDao {
    @Query(
        "SELECT * FROM translations WHERE bookId = :bookId AND chapterHref = :chapterHref " +
            "AND targetLang = :targetLang AND model IN (:models)"
    )
    suspend fun chapter(
        bookId: String,
        chapterHref: String,
        targetLang: String,
        models: List<String>,
    ): List<TranslationEntity>

    @Query(
        "SELECT * FROM translations WHERE bookId = :bookId AND chapterHref = :chapterHref " +
            "AND targetLang = :targetLang"
    )
    suspend fun chapterAnyModel(
        bookId: String,
        chapterHref: String,
        targetLang: String,
    ): List<TranslationEntity>

    @Query(
        "SELECT * FROM translations WHERE bookId = :bookId AND chapterHref = :chapterHref " +
            "AND targetLang = :targetLang AND pinned = 1"
    )
    suspend fun pinnedChapter(
        bookId: String,
        chapterHref: String,
        targetLang: String,
    ): List<TranslationEntity>

    @Query(
        "SELECT pid FROM translations WHERE bookId = :bookId AND chapterHref = :chapterHref " +
            "AND targetLang = :targetLang AND pinned = 1"
    )
    suspend fun pinnedPids(
        bookId: String,
        chapterHref: String,
        targetLang: String,
    ): List<String>

    @Query(
        "SELECT * FROM translations WHERE bookId = :bookId AND chapterHref = :chapterHref AND pid = :pid " +
            "AND targetLang = :targetLang AND model = :model AND srcHash = :srcHash LIMIT 1"
    )
    suspend fun find(
        bookId: String,
        chapterHref: String,
        pid: String,
        targetLang: String,
        model: String,
        srcHash: String,
    ): TranslationEntity?

    @Query(
        "SELECT * FROM translations WHERE bookId = :bookId AND chapterHref = :chapterHref AND pid = :pid " +
            "AND targetLang = :targetLang AND model = :model ORDER BY pinned DESC LIMIT 1"
    )
    suspend fun findFor(
        bookId: String,
        chapterHref: String,
        pid: String,
        targetLang: String,
        model: String,
    ): TranslationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<TranslationEntity>)

    @Query(
        "DELETE FROM translations WHERE bookId = :bookId AND chapterHref = :chapterHref AND pid = :pid " +
            "AND targetLang = :targetLang AND model = :model AND srcHash != :keepHash AND pinned = 0"
    )
    suspend fun deleteOtherHashes(
        bookId: String,
        chapterHref: String,
        pid: String,
        targetLang: String,
        model: String,
        keepHash: String,
    )

    @Query(
        "DELETE FROM translations WHERE bookId = :bookId AND chapterHref = :chapterHref AND pid = :pid " +
            "AND targetLang = :targetLang AND model != :keepModel AND pinned = 0"
    )
    suspend fun deleteOtherModels(
        bookId: String,
        chapterHref: String,
        pid: String,
        targetLang: String,
        keepModel: String,
    )

    @Query(
        "DELETE FROM translations WHERE bookId = :bookId AND chapterHref = :chapterHref AND pid = :pid " +
            "AND targetLang = :targetLang"
    )
    suspend fun dropParagraph(
        bookId: String,
        chapterHref: String,
        pid: String,
        targetLang: String,
    )

    @Query("UPDATE translations SET pinned = :pinned WHERE bookId = :bookId AND chapterHref = :chapterHref AND pid = :pid AND targetLang = :targetLang")
    suspend fun setPinned(
        bookId: String,
        chapterHref: String,
        pid: String,
        targetLang: String,
        pinned: Boolean,
    )

    @Query("DELETE FROM translations WHERE bookId = :bookId")
    suspend fun deleteByBook(bookId: String)

    @Query(
        "SELECT targetLang, COUNT(DISTINCT chapterHref || CHAR(31) || pid) AS total FROM translations " +
            "WHERE bookId = :bookId AND model IN (:models) GROUP BY targetLang"
    )
    suspend fun countsByLanguage(bookId: String, models: List<String>): List<LanguageCount>

    @Query(
        "SELECT targetLang, COUNT(DISTINCT chapterHref || CHAR(31) || pid) AS total FROM translations " +
            "WHERE bookId = :bookId GROUP BY targetLang"
    )
    suspend fun countsByLanguageAnyModel(bookId: String): List<LanguageCount>

    @Query("SELECT COUNT(DISTINCT chapterHref || CHAR(31) || pid) FROM translations WHERE bookId = :bookId AND targetLang = :targetLang AND pinned = 1")
    suspend fun pinnedCount(bookId: String, targetLang: String): Int
}

@Dao
interface GlossaryDao {
    @Query(
        "SELECT * FROM glossary WHERE bookId = :bookId AND targetLang = :targetLang " +
            "ORDER BY manual DESC, seen DESC, source ASC"
    )
    suspend fun terms(bookId: String, targetLang: String): List<GlossaryEntity>

    @Query(
        "SELECT * FROM glossary WHERE bookId = :bookId AND targetLang = :targetLang AND source = :source LIMIT 1"
    )
    suspend fun find(bookId: String, targetLang: String, source: String): GlossaryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<GlossaryEntity>)

    @Query("DELETE FROM glossary WHERE bookId = :bookId AND targetLang = :targetLang AND source IN (:sources)")
    suspend fun deleteTerms(bookId: String, targetLang: String, sources: List<String>)

    @Query("DELETE FROM glossary WHERE bookId = :bookId AND targetLang = :targetLang")
    suspend fun deleteByLanguage(bookId: String, targetLang: String)

    @Query("DELETE FROM glossary WHERE bookId = :bookId")
    suspend fun deleteByBook(bookId: String)
}

data class LanguageCount(val targetLang: String, val total: Int)

@Dao
interface AnnotationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(a: AnnotationEntity)

    @Query("SELECT * FROM annotations WHERE bookId = :bookId AND chapterHref = :chapterHref ORDER BY createdAt ASC")
    suspend fun byChapter(bookId: String, chapterHref: String): List<AnnotationEntity>

    @Query("SELECT * FROM annotations WHERE bookId = :bookId ORDER BY createdAt DESC")
    suspend fun byBook(bookId: String): List<AnnotationEntity>

    @Query("SELECT * FROM annotations WHERE isBookmark = 1 ORDER BY createdAt DESC")
    suspend fun bookmarks(): List<AnnotationEntity>

    @Query("SELECT * FROM annotations WHERE isBookmark = 0 ORDER BY createdAt DESC")
    suspend fun notes(): List<AnnotationEntity>

    @Query("DELETE FROM annotations WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM annotations WHERE id IN (:ids)")
    suspend fun deleteIds(ids: List<String>)

    @Query("DELETE FROM annotations WHERE bookId = :bookId")
    suspend fun deleteByBook(bookId: String)
}

@Dao
interface ReadingSessionDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(session: ReadingSessionEntity)

    @Query("UPDATE reading_sessions SET seconds = seconds + :delta WHERE day = :day AND bookId = :bookId")
    suspend fun addSeconds(day: String, bookId: String, delta: Long)

    @Query("SELECT SUM(seconds) FROM reading_sessions")
    suspend fun totalSeconds(): Long?

    @Query("SELECT * FROM reading_sessions WHERE day >= :fromDay AND day <= :toDay")
    suspend fun secondsByDay(fromDay: String, toDay: String): List<ReadingSessionEntity>

    @Query("SELECT DISTINCT bookId FROM reading_sessions")
    suspend fun distinctBooks(): List<String>

    @Query("DELETE FROM reading_sessions WHERE bookId = :bookId")
    suspend fun deleteByBook(bookId: String)

    @Transaction
    suspend fun increment(day: String, bookId: String, delta: Long) {
        insertIgnore(ReadingSessionEntity(day, bookId, 0))
        addSeconds(day, bookId, delta)
    }
}
