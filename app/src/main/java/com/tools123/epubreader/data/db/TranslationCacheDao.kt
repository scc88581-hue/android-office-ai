package com.tools123.epubreader.data.db

import androidx.room.Dao
import androidx.room.Query

data class BookTranslationCacheRow(
    val id: Long, val bookId: String, val bookTitle: String, val chapterTitle: String,
    val targetLang: String, val preview: String, val createdAt: Long, val bytes: Long,
)

@Dao
interface TranslationCacheDao {
    @Query("""SELECT t.id, t.bookId, COALESCE(b.title, t.bookId) AS bookTitle,
        COALESCE(c.title, t.chapterHref) AS chapterTitle, t.targetLang,
        substr(t.text, 1, 180) AS preview, t.createdAt, length(CAST(t.text AS BLOB)) AS bytes
        FROM translations t LEFT JOIN books b ON b.id = t.bookId
        LEFT JOIN chapters c ON c.bookId = t.bookId AND c.href = t.chapterHref
        WHERE t.model != 'same-language' AND trim(t.text) != '' ORDER BY t.createdAt DESC""")
    suspend fun records(): List<BookTranslationCacheRow>

    @Query("DELETE FROM translations WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)
}
