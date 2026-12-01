package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.db.AnnotationDao
import com.tools123.epubreader.data.db.AnnotationEntity

class AnnotationRepository(private val dao: AnnotationDao) {

    suspend fun save(annotation: AnnotationEntity) = dao.upsert(annotation)

    suspend fun byChapter(bookId: String, chapterHref: String): List<AnnotationEntity> =
        dao.byChapter(bookId, chapterHref)

    suspend fun byBook(bookId: String): List<AnnotationEntity> = dao.byBook(bookId)

    suspend fun bookmarks(): List<AnnotationEntity> = dao.bookmarks()

    suspend fun notes(): List<AnnotationEntity> = dao.notes()

    suspend fun delete(id: String) = dao.delete(id)

    suspend fun deleteAll(ids: List<String>) {
        ids.chunked(400).forEach { chunk -> dao.deleteIds(chunk) }
    }
}
