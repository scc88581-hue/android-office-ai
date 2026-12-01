package com.tools123.epubreader.data.repo

import com.tools123.epubreader.core.TermPair
import com.tools123.epubreader.core.TermScan
import com.tools123.epubreader.data.db.GlossaryDao
import com.tools123.epubreader.data.db.GlossaryEntity

class GlossaryRepository(
    private val dao: GlossaryDao,
    private val now: () -> Long = System::currentTimeMillis,
) {

    val promptLimit: Int = 120

    suspend fun terms(bookId: String, targetLang: String): List<GlossaryEntity> = dao.terms(bookId, targetLang)

    suspend fun count(bookId: String, targetLang: String): Int = dao.terms(bookId, targetLang).size

    suspend fun promptLines(bookId: String, targetLang: String, limit: Int = promptLimit): List<String> =
        dao.terms(bookId, targetLang)
            .take(limit)
            .map { "${it.source} = ${it.target}" }

    suspend fun find(bookId: String, targetLang: String, source: String): GlossaryEntity? =
        dao.find(bookId, targetLang, source)

    suspend fun setManual(bookId: String, targetLang: String, source: String, target: String): Boolean {
        val pair = TermPair(source.trim(), target.trim())
        if (!TermScan.isUseful(pair)) return false
        dao.upsertAll(
            listOf(
                GlossaryEntity(
                    id = dao.find(bookId, targetLang, pair.source)?.id ?: 0,
                    bookId = bookId,
                    targetLang = targetLang,
                    source = pair.source,
                    target = pair.target,
                    manual = true,
                    seen = Int.MAX_VALUE / 2,
                    updatedAt = now(),
                )
            )
        )
        return true
    }

    suspend fun learn(bookId: String, targetLang: String, pairs: List<TermPair>): Int {
        if (pairs.isEmpty()) return 0
        val rows = mutableListOf<GlossaryEntity>()
        var added = 0
        pairs.forEach { pair ->
            if (!TermScan.isUseful(pair)) return@forEach
            val existing = dao.find(bookId, targetLang, pair.source)
            when {
                existing == null -> {
                    added += 1
                    rows += GlossaryEntity(
                        bookId = bookId,
                        targetLang = targetLang,
                        source = pair.source,
                        target = pair.target,
                        manual = false,
                        seen = 1,
                        updatedAt = now(),
                    )
                }
                existing.manual -> Unit
                existing.target == pair.target -> rows += existing.copy(seen = existing.seen + 1, updatedAt = now())
                else -> Unit
            }
        }
        if (rows.isNotEmpty()) dao.upsertAll(rows)
        return added
    }

    suspend fun remove(bookId: String, targetLang: String, sources: List<String>) =
        dao.deleteTerms(bookId, targetLang, sources)

    suspend fun clear(bookId: String, targetLang: String) = dao.deleteByLanguage(bookId, targetLang)
}
