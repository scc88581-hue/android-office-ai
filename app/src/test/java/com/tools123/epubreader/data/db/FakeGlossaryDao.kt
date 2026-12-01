package com.tools123.epubreader.data.db

class FakeGlossaryDao : GlossaryDao {

    val rows = mutableListOf<GlossaryEntity>()

    override suspend fun terms(bookId: String, targetLang: String): List<GlossaryEntity> =
        rows.filter { it.bookId == bookId && it.targetLang == targetLang }.sortedWith(
            compareByDescending<GlossaryEntity> { it.manual }.thenByDescending { it.seen },
        )

    override suspend fun find(bookId: String, targetLang: String, source: String): GlossaryEntity? =
        terms(bookId, targetLang).firstOrNull { it.source == source }

    override suspend fun upsertAll(items: List<GlossaryEntity>) {
        items.forEach { item ->
            rows.removeAll { it.bookId == item.bookId && it.targetLang == item.targetLang && it.source == item.source }
            rows += item
        }
    }

    override suspend fun deleteTerms(bookId: String, targetLang: String, sources: List<String>) {
        rows.removeAll { it.bookId == bookId && it.targetLang == targetLang && it.source in sources }
    }

    override suspend fun deleteByLanguage(bookId: String, targetLang: String) {
        rows.removeAll { it.bookId == bookId && it.targetLang == targetLang }
    }

    override suspend fun deleteByBook(bookId: String) {
        rows.removeAll { it.bookId == bookId }
    }
}
