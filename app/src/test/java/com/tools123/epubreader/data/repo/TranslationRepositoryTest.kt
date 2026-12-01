package com.tools123.epubreader.data.repo

import com.tools123.epubreader.core.ChunkPacker
import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.core.rawText
import com.tools123.epubreader.core.sha1Hex
import com.tools123.epubreader.data.db.FakeGlossaryDao
import com.tools123.epubreader.data.db.LanguageCount
import com.tools123.epubreader.data.db.TranslationDao
import com.tools123.epubreader.data.db.TranslationEntity
import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.net.TranslationErrorKind
import com.tools123.epubreader.net.TranslationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationRepositoryTest {

    private class FakeDao : TranslationDao {
        val rows = mutableListOf<TranslationEntity>()

        override suspend fun chapter(
            bookId: String,
            chapterHref: String,
            targetLang: String,
            models: List<String>,
        ): List<TranslationEntity> = rows.filter {
            it.bookId == bookId && it.chapterHref == chapterHref &&
                it.targetLang == targetLang && it.model in models
        }

        override suspend fun find(
            bookId: String,
            chapterHref: String,
            pid: String,
            targetLang: String,
            model: String,
            srcHash: String,
        ): TranslationEntity? = rows.firstOrNull {
            it.bookId == bookId && it.chapterHref == chapterHref && it.pid == pid &&
                it.targetLang == targetLang && it.model == model && it.srcHash == srcHash
        }

        override suspend fun upsertAll(items: List<TranslationEntity>) {
            items.forEach { item ->
                rows.removeAll {
                    it.bookId == item.bookId && it.chapterHref == item.chapterHref &&
                        it.pid == item.pid && it.targetLang == item.targetLang &&
                        it.model == item.model && it.srcHash == item.srcHash
                }
                rows += item
            }
        }

        override suspend fun deleteByBook(bookId: String) {
            rows.removeAll { it.bookId == bookId }
        }

        override suspend fun countsByLanguage(bookId: String, models: List<String>): List<LanguageCount> =
            rows.filter { it.bookId == bookId && it.model in models }
                .groupBy { it.targetLang }
                .map { (lang, group) ->
                    LanguageCount(lang, group.map { it.chapterHref to it.pid }.distinct().size)
                }

        override suspend fun deleteOtherModels(
            bookId: String,
            chapterHref: String,
            pid: String,
            targetLang: String,
            keepModel: String,
        ) {
            rows.removeAll {
                it.bookId == bookId && it.chapterHref == chapterHref && it.pid == pid &&
                    it.targetLang == targetLang && it.model != keepModel
            }
        }

        override suspend fun deleteOtherHashes(
            bookId: String,
            chapterHref: String,
            pid: String,
            targetLang: String,
            model: String,
            keepHash: String,
        ) {
            rows.removeAll {
                it.bookId == bookId && it.chapterHref == chapterHref && it.pid == pid &&
                    it.targetLang == targetLang && it.model == model && it.srcHash != keepHash && !it.pinned
            }
        }

        override suspend fun chapterAnyModel(
            bookId: String,
            chapterHref: String,
            targetLang: String,
        ): List<TranslationEntity> = rows.filter {
            it.bookId == bookId && it.chapterHref == chapterHref && it.targetLang == targetLang
        }

        override suspend fun pinnedChapter(
            bookId: String,
            chapterHref: String,
            targetLang: String,
        ): List<TranslationEntity> = rows.filter {
            it.bookId == bookId && it.chapterHref == chapterHref && it.targetLang == targetLang && it.pinned
        }

        override suspend fun pinnedPids(bookId: String, chapterHref: String, targetLang: String): List<String> =
            pinnedChapter(bookId, chapterHref, targetLang).map { it.pid }

        override suspend fun findFor(
            bookId: String,
            chapterHref: String,
            pid: String,
            targetLang: String,
            model: String,
        ): TranslationEntity? = rows.filter {
            it.bookId == bookId && it.chapterHref == chapterHref && it.pid == pid &&
                it.targetLang == targetLang && it.model == model
        }.maxByOrNull { if (it.pinned) 1 else 0 }

        override suspend fun dropParagraph(bookId: String, chapterHref: String, pid: String, targetLang: String) {
            rows.removeAll {
                it.bookId == bookId && it.chapterHref == chapterHref && it.pid == pid && it.targetLang == targetLang
            }
        }

        override suspend fun setPinned(
            bookId: String,
            chapterHref: String,
            pid: String,
            targetLang: String,
            pinned: Boolean,
        ) {
            rows.replaceAll { row ->
                if (row.bookId == bookId && row.chapterHref == chapterHref &&
                    row.pid == pid && row.targetLang == targetLang
                ) {
                    row.copy(pinned = pinned)
                } else {
                    row
                }
            }
        }

        override suspend fun pinnedCount(bookId: String, targetLang: String): Int = rows.count {
            it.bookId == bookId && it.targetLang == targetLang && it.pinned
        }

        override suspend fun countsByLanguageAnyModel(bookId: String): List<LanguageCount> =
            rows.filter { it.bookId == bookId }
                .groupBy { it.targetLang }
                .map { (lang, group) ->
                    LanguageCount(lang, group.map { it.chapterHref to it.pid }.distinct().size)
                }
    }

    private class FakeModel(
        private val failFirstChunk: Boolean = false,
        private val dropIds: Set<String> = emptySet(),
        private val numberText: Boolean = false,
        private val cannedAnswer: String? = null,
        private val boom: Throwable? = null,
        private val hang: Boolean = false,
    ) : LocalTranslator {
        var calls = 0
        val asked = mutableListOf<List<String>>()
        var lastContext: String? = null
        var lastGlossary: String = ""

        override suspend fun translate(source: String, targetLanguage: String, context: String?, glossary: String): String {
            note(listOf("one"), context, glossary)
            if (hang) kotlinx.coroutines.awaitCancellation()
            boom?.let { throw it }
            if (failFirstChunk && calls == 1) {
                throw TranslationException(TranslationErrorKind.SERVER, rawText("boom"))
            }
            return textFor("p0")
        }

        override suspend fun translateBatch(
            units: List<Pair<String, String>>,
            targetLanguage: String,
            context: String?,
            glossary: String,
            onPartial: suspend (String, String) -> Unit,
        ): Map<String, String> {
            note(units.map { it.first }, context, glossary)
            if (hang) kotlinx.coroutines.awaitCancellation()
            boom?.let { throw it }
            if (failFirstChunk && calls == 1) {
                throw TranslationException(TranslationErrorKind.SERVER, rawText("boom"))
            }
            return units.filter { it.first !in dropIds }.associate { (id, _) -> id to textFor(id) }
        }

        override suspend fun recognize(bytes: ByteArray): String = "HELLO"

        private fun note(ids: List<String>, context: String?, glossary: String) {
            calls++
            asked += ids
            lastContext = context
            lastGlossary = glossary
        }

        private fun textFor(id: String): String {
            val suffix = if (numberText) "#$calls" else ""
            val canned = cannedAnswer
            if (canned != null) {
                val match = Regex(""""id":"$id","text":"([^"]*)"""").find(canned)
                if (match != null) return match.groupValues[1]
                if (!canned.trimStart().startsWith("[")) return canned
            }
            return "T($id)$suffix"
        }
    }

    private val config = ApiConfig(
        targetLanguage = "简体中文",
        includeContext = false,
        autoTranslateOnOpen = false,
        offlineTranslation = true,
        reuseTranslations = false,
    )

    @Test
    fun directoryPriorityCanCancelDetachedReadingInference() = runTest {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val engine = object : LocalTranslator {
            override suspend fun translate(source: String, targetLanguage: String, context: String?, glossary: String) = ""
            override suspend fun translateBatch(units: List<Pair<String, String>>, targetLanguage: String,
                context: String?, glossary: String, onPartial: suspend (String, String) -> Unit): Map<String, String> {
                started.complete(Unit)
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            }
        }
        val dao = FakeDao()
        val repo = TranslationRepository(dao, engine)
        val collector = launch { repo.translateChapter("book", "chapter", listOf(TranslateUnit("p0", "Hello")),
            config, sticky = true).toList() }
        started.await()
        collector.cancel()
        assertFalse(cancelled.isCompleted)
        repo.cancelBackgroundReading("book")
        cancelled.await()
        collector.join()
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun translate_chapter_caches_every_unit_and_reports_progress() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(dao, FakeModel(), now = { 1L })
        val units = listOf(TranslateUnit("p0", "a"), TranslateUnit("p1", "b"))
        val events = repo.translateChapter("b1", "c1.xhtml", units, config).toList()

        assertEquals(2, dao.rows.size)
        assertEquals(setOf("p0", "p1"), dao.rows.map { it.pid }.toSet())
        val completed = events.filterIsInstance<TranslationEvent.BatchCompleted>()
        assertEquals(setOf("p0", "p1"), completed.flatMap { it.translations.keys }.toSet())
        assertTrue(events.last() is TranslationEvent.Completed)
    }

    @Test
    fun translate_one_uses_cache_on_second_call() = runTest {
        val dao = FakeDao()
        val client = FakeModel()
        val repo = TranslationRepository(dao, client)
        val unit = TranslateUnit("p0", "hello")
        val first = repo.translateOne("b1", "c1.xhtml", unit, config)
        val second = repo.translateOne("b1", "c1.xhtml", unit, config)
        assertEquals(first, second)
        assertEquals(1, client.calls)
    }

    @Test
    fun translate_one_omits_context_when_include_context_is_disabled() = runTest {
        val model = FakeModel()
        val repo = TranslationRepository(FakeDao(), model)
        repo.translateOne(
            "b1",
            "c1.xhtml",
            TranslateUnit("p0", "hello"),
            config.copy(includeContext = false),
            context = "前一段上下文",
        )
        assertEquals(null, model.lastContext)
    }

    @Test
    fun translate_one_includes_context_when_include_context_is_enabled() = runTest {
        val model = FakeModel()
        val repo = TranslationRepository(FakeDao(), model)
        repo.translateOne(
            "b1",
            "c1.xhtml",
            TranslateUnit("p0", "hello"),
            config.copy(includeContext = true),
            context = "前一段上下文",
        )
        assertEquals("前一段上下文", model.lastContext)
    }

    @Test
    fun cache_misses_when_source_text_changes() = runTest {
        val dao = FakeDao()
        val client = FakeModel()
        val repo = TranslationRepository(dao, client)
        repo.translateOne("b1", "c1.xhtml", TranslateUnit("p0", "v1"), config)
        repo.translateOne("b1", "c1.xhtml", TranslateUnit("p0", "v2"), config)
        assertEquals(2, client.calls)
        assertEquals(listOf(sha1Hex("v2")), dao.rows.map { it.srcHash })
    }

    @Test
    fun retranslating_changed_text_replaces_the_stale_cache_row() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(dao, FakeModel(numberText = true), now = { 1L })
        repo.translateOne("b1", "c1.xhtml", TranslateUnit("p0", "v1"), config)
        repo.translateOne("b1", "c1.xhtml", TranslateUnit("p0", "v2"), config)
        assertEquals(1, dao.rows.size)
        assertEquals(sha1Hex("v2"), dao.rows.single().srcHash)
        assertEquals(
            mapOf("p0" to "T(p0)#2"),
            repo.cachedMap("b1", "c1.xhtml", config),
        )
    }

    @Test
    fun chapter_failure_on_one_batch_keeps_other_batches() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(
            dao,
            FakeModel(failFirstChunk = true),
            packer = ChunkPacker(maxChars = 1, maxUnits = 1),
        )
        val units = listOf(TranslateUnit("p0", "aaa"), TranslateUnit("p1", "bbb"))
        val events = repo.translateChapter("b1", "c1.xhtml", units, config).toList()
        assertTrue(events.any { it is TranslationEvent.Failed })
        assertEquals(1, dao.rows.size)
        val lastBatch = events.filterIsInstance<TranslationEvent.BatchCompleted>().last()
        assertEquals(2, lastBatch.done)
        assertEquals(2, lastBatch.total)
    }

    @Test
    fun unconfigured_config_emits_failed_then_completed() = runTest {
        val repo = TranslationRepository(FakeDao())
        val events = repo
            .translateChapter("b1", "c.html", listOf(TranslateUnit("p0", "x")), config)
            .toList()
        assertEquals(2, events.size)
        assertTrue(events[0] is TranslationEvent.Failed)
        assertTrue(events[1] is TranslationEvent.Completed)
    }

    @Test
    fun unexpected_throwable_is_reported_and_still_completes() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(
            dao,
            FakeModel(boom = IllegalStateException("disk full")),
        )
        val events = repo
            .translateChapter("b1", "c.html", listOf(TranslateUnit("p0", "x")), config)
            .toList()
        assertTrue(events.any { it is TranslationEvent.UnitFailed && it.pid == "p0" })
        assertTrue(events.any { it is TranslationEvent.Failed && it.text == rawText("disk full") })
        assertTrue(events.last() is TranslationEvent.Completed)
        val batch = events.filterIsInstance<TranslationEvent.BatchCompleted>().single()
        assertEquals(1, batch.done)
        assertEquals(1, batch.total)
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun second_chapter_run_uses_cache_and_makes_no_client_calls() = runTest {
        val dao = FakeDao()
        val client = FakeModel()
        val repo = TranslationRepository(dao, client)
        val units = listOf(TranslateUnit("p0", "a"), TranslateUnit("p1", "b"))
        repo.translateChapter("b1", "c1.xhtml", units, config).toList()
        val callsAfterFirst = client.calls
        assertEquals(1, callsAfterFirst)

        val events = repo.translateChapter("b1", "c1.xhtml", units, config).toList()
        assertEquals(callsAfterFirst, client.calls)
        val batch = events.filterIsInstance<TranslationEvent.BatchCompleted>().single()
        assertEquals(2, batch.done)
        assertEquals(2, batch.total)
        assertEquals(setOf("p0", "p1"), batch.translations.keys)
        assertTrue(events.last() is TranslationEvent.Completed)
    }

    @Test
    fun missing_pid_in_response_emits_unit_failed() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(dao, FakeModel(dropIds = setOf("p1")))
        val units = listOf(TranslateUnit("p0", "a"), TranslateUnit("p1", "b"))
        val events = repo.translateChapter("b1", "c1.xhtml", units, config).toList()

        assertTrue(events.any { it is TranslationEvent.UnitFailed && it.pid == "p1" })
        assertTrue(events.none { it is TranslationEvent.UnitFailed && it.pid == "p0" })
        assertEquals(listOf("p0"), dao.rows.map { it.pid })
        val batch = events.filterIsInstance<TranslationEvent.BatchCompleted>().single()
        assertEquals(2, batch.done)
        assertEquals(2, batch.total)
        assertTrue(events.last() is TranslationEvent.Completed)
    }

    @Test
    fun blank_units_are_excluded_from_total() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(dao, FakeModel())
        val units = listOf(
            TranslateUnit("p0", "a"),
            TranslateUnit("p1", "   "),
            TranslateUnit("p2", "b"),
        )
        val events = repo.translateChapter("b1", "c1.xhtml", units, config).toList()

        val batch = events.filterIsInstance<TranslationEvent.BatchCompleted>().single()
        assertEquals(2, batch.total)
        assertEquals(2, batch.done)
        assertEquals(setOf("p0", "p2"), dao.rows.map { it.pid }.toSet())
        assertTrue(events.none { it is TranslationEvent.UnitFailed })
        assertTrue(events.last() is TranslationEvent.Completed)
    }

    @Test
    fun cancellation_propagates_instead_of_failing_event() = runTest {
        val dao = FakeDao()
        val started = CompletableDeferred<Unit>()
        val repo = TranslationRepository(
            dao,
            object : LocalTranslator {
                override suspend fun translate(source: String, targetLanguage: String, context: String?, glossary: String): String {
                    started.complete(Unit)
                    awaitCancellation()
                }

                override suspend fun translateBatch(
                    units: List<Pair<String, String>>,
                    targetLanguage: String,
                    context: String?,
                    glossary: String,
                    onPartial: suspend (String, String) -> Unit,
                ): Map<String, String> {
                    started.complete(Unit)
                    awaitCancellation()
                }
            },
        )
        val events = mutableListOf<TranslationEvent>()
        val job = launch {
            repo.translateChapter("b1", "c1.xhtml", listOf(TranslateUnit("p0", "x")), config)
                .collect { events += it }
        }
        started.await()
        job.cancel()
        job.join()

        assertTrue(job.isCancelled)
        assertTrue(events.none { it is TranslationEvent.Failed })
        assertTrue(events.none { it is TranslationEvent.Completed })
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun cached_map_returns_only_matching_rows() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(dao, FakeModel(), now = { 1L })
        dao.upsertAll(
            listOf(
                TranslationEntity(
                    bookId = "b1", chapterHref = "c", pid = "p0", targetLang = "en",
                    model = "m", srcHash = "h", text = "A", createdAt = 1,
                ),
                TranslationEntity(
                    bookId = "b1", chapterHref = "c", pid = "p1", targetLang = "ja",
                    model = "m", srcHash = "h", text = "B", createdAt = 1,
                ),
            )
        )
        val languageConfig = ApiConfig(targetLanguage = "en")
        assertEquals(mapOf("p0" to "A"), repo.cachedMap("b1", "c", languageConfig))
    }

    @Test
    fun picture_page_is_cached_under_the_image_model_of_its_own_endpoint() = runTest {
        val dao = FakeDao()
        val client = FakeModel()
        val repo = TranslationRepository(
            dao,
            client,
            now = { 1L },
            pageImage = { _, reference -> if (reference == "pages/page-0007.jpg") byteArrayOf(1, 2, 3) else null },
        )
        val units = listOf(
            TranslateUnit("p0", "a written paragraph"),
            TranslateUnit("p1", "7", imageRef = "pages/page-0007.jpg"),
        )
        repo.translateChapter("b1", "c1.xhtml", units, config).toList()

        assertEquals(
            mapOf("p0" to TranslationRepository.OFFLINE_MODEL, "p1" to TranslationRepository.OFFLINE_MODEL),
            dao.rows.associate { it.pid to it.model },
        )
        assertEquals(
            setOf("p0", "p1"),
            repo.cachedMap("b1", "c1.xhtml", config).keys,
        )
    }

    @Test
    fun cached_map_does_not_serve_a_text_row_written_by_another_model() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(dao, FakeModel(), now = { 1L })
        val paragraph = TranslateUnit("p0", "a written paragraph")
        dao.upsertAll(
            listOf(
                TranslationEntity(
                    bookId = "b1",
                    chapterHref = "c",
                    pid = "p0",
                    targetLang = "简体中文",
                    model = "vision-m",
                    srcHash = sha1Hex(paragraph.text),
                    text = "old",
                    createdAt = 1,
                ),
            ),
        )
        assertTrue(
            repo.cachedMap("b1", "c", config, listOf(paragraph)).isEmpty(),
        )
    }

    @Test
    fun rows_from_a_model_the_settings_no_longer_name_are_left_alone() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(dao, FakeModel(), now = { 1L })
        dao.upsertAll(
            listOf(
                TranslationEntity(
                    bookId = "b1", chapterHref = "c", pid = "p0", targetLang = "简体中文",
                    model = "an-old-model", srcHash = sha1Hex("v"), text = "old", createdAt = 1,
                ),
            )
        )
        assertTrue(repo.cachedMap("b1", "c", config).isEmpty())
        assertTrue(repo.countsByLanguage("b1", config).isEmpty())
    }

    @Test
    fun a_paragraph_already_in_the_target_language_is_kept_without_a_request() = runTest {
        val dao = FakeDao()
        val client = FakeModel()
        val repo = TranslationRepository(dao, client, now = { 1L })
        val units = listOf(
            TranslateUnit("p0", "这一句本来就是中文"),
            TranslateUnit("p1", "Hello world"),
        )
        val events = repo.translateChapter("b1", "c1.xhtml", units, config).toList()

        assertEquals(1, client.calls)
        assertTrue(events.any { it is TranslationEvent.KeptOriginal && it.pids == listOf("p0") })
        assertEquals(
            mapOf(
                "p0" to TranslationRepository.SAME_LANGUAGE_MODEL,
                "p1" to TranslationRepository.OFFLINE_MODEL,
            ),
            dao.rows.associate { it.pid to it.model },
        )
        assertEquals(setOf("p0", "p1"), repo.settledPids("b1", "c1.xhtml", config, units))
        assertEquals(setOf("p1"), repo.cachedMap("b1", "c1.xhtml", config).keys)
    }

    @Test
    fun a_kept_paragraph_costs_nothing_on_the_next_run() = runTest {
        val dao = FakeDao()
        val client = FakeModel()
        val repo = TranslationRepository(dao, client, now = { 1L })
        val units = listOf(TranslateUnit("p0", "这一句本来就是中文"))
        repo.translateChapter("b1", "c1.xhtml", units, config).toList()
        val events = repo.translateChapter("b1", "c1.xhtml", units, config).toList()

        assertEquals(0, client.calls)
        assertTrue(events.none { it is TranslationEvent.UnitFailed })
        assertTrue(events.last() is TranslationEvent.Completed)
    }

    @Test
    fun translate_one_keeps_a_paragraph_that_needs_no_words() = runTest {
        val dao = FakeDao()
        val client = FakeModel()
        val repo = TranslationRepository(dao, client, now = { 1L })
        val kept = repo.translateOne("b1", "c1.xhtml", TranslateUnit("p0", "这个数字表 1 2 3"), config)

        assertEquals("", kept)
        assertEquals(0, client.calls)
        assertEquals(
            TranslationRepository.SAME_LANGUAGE_MODEL,
            dao.rows.single().model,
        )
    }

    @Test
    fun a_pinned_paragraph_is_left_out_of_the_next_batch() = runTest {
        val dao = FakeDao()
        val client = FakeModel()
        val repo = TranslationRepository(dao, client, now = { 1L })
        val units = listOf(TranslateUnit("p0", "first sentence"), TranslateUnit("p1", "second sentence"))
        repo.translateChapter("b1", "c1.xhtml", units, config).toList()
        assertTrue(repo.saveTranslation("b1", "c1.xhtml", units[0], config, "我改过的译文", pinned = true))

        val again = listOf(units[0], TranslateUnit("p1", "second sentence changed"))
        val events = repo.translateChapter("b1", "c1.xhtml", again, config).toList()

        assertEquals(2, client.calls)
        val asked = client.asked.last()
        assertFalse(asked.contains("p0"))
        assertTrue(asked.contains("p1"))
        assertEquals(
            "我改过的译文",
            dao.rows.first { it.pid == "p0" }.text,
        )
        assertTrue(dao.rows.first { it.pid == "p0" }.pinned)
        assertTrue(events.none { it is TranslationEvent.UnitFailed && it.pid == "p0" })
    }

    @Test
    fun a_pinned_paragraph_answers_after_the_model_changes() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(dao, FakeModel(), now = { 1L })
        val unit = TranslateUnit("p0", "a written paragraph")
        repo.saveTranslation("b1", "c", unit, config, "读者定下的译文", pinned = true)

        assertEquals(mapOf("p0" to "读者定下的译文"), repo.cachedMap("b1", "c", config, listOf(unit)))
        assertEquals(1, repo.pinnedCount("b1", config))
    }

    @Test
    fun reuse_translations_accepts_a_row_another_model_wrote() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(dao, FakeModel(), now = { 1L })
        val unit = TranslateUnit("p0", "a written paragraph")
        dao.upsertAll(
            listOf(
                TranslationEntity(
                    bookId = "b1", chapterHref = "c", pid = "p0", targetLang = "简体中文",
                    model = "an-old-model", srcHash = sha1Hex(unit.text), text = "旧的译文", createdAt = 1,
                ),
            )
        )

        assertTrue(repo.cachedMap("b1", "c", config, listOf(unit)).isEmpty())
        val reusing = config.copy(reuseTranslations = true)
        assertEquals(mapOf("p0" to "旧的译文"), repo.cachedMap("b1", "c", reusing, listOf(unit)))
        assertEquals(1, repo.countsByLanguage("b1", reusing).sumOf { it.total })
        assertTrue(repo.countsByLanguage("b1", config).isEmpty())
    }

    @Test
    fun the_books_terms_are_asked_for_and_what_comes_back_is_learned() = runTest {
        val dao = FakeDao()
        val terms = FakeGlossaryDao()
        val glossary = GlossaryRepository(terms, now = { 2L })
        glossary.setManual("b1", "简体中文", "Neln", "尼尔恩")
        val client = FakeModel(
            cannedAnswer = """[{"id":"p0","text":"尼尔恩举起了手。"},{"id":"terms","text":"Wraith = 幽灵\nNeln = 尼尔"}]""",
        )
        val repo = TranslationRepository(dao, client, glossary = glossary, now = { 1L })

        repo.translateChapter("b1", "c1.xhtml", listOf(TranslateUnit("p0", "Neln raised his hand.")), config).toList()

        assertTrue(client.lastGlossary.contains("Neln"))
        assertTrue(client.lastGlossary.contains("尼尔恩"))
        assertEquals(
            listOf("Neln" to "尼尔恩"),
            terms.rows.map { it.source to it.target }.sortedBy { it.first },
        )
    }

    @Test
    fun a_translation_that_loses_its_tags_is_kept_without_them() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(
            dao,
            FakeModel(cannedAnswer = """[{"id":"p0","text":"他说了一遍"}]"""),
            now = { 1L },
        )
        val unit = TranslateUnit("p0", "He said it", markup = "He <em>said</em> it")

        repo.translateChapter("b1", "c1.xhtml", listOf(unit), config).toList()

        assertEquals("他说了一遍", dao.rows.single().text)
    }

    @Test
    fun a_translation_that_keeps_its_tags_is_stored_with_them() = runTest {
        val dao = FakeDao()
        val repo = TranslationRepository(
            dao,
            FakeModel(cannedAnswer = """[{"id":"p0","text":"他<em>说</em>了一遍"}]"""),
            now = { 1L },
        )
        val unit = TranslateUnit("p0", "He said it", markup = "He <em>said</em> it")

        repo.translateChapter("b1", "c1.xhtml", listOf(unit), config).toList()

        assertEquals("他<em>说</em>了一遍", dao.rows.single().text)
        assertEquals(sha1Hex("He said it"), dao.rows.single().srcHash)
    }

    @Test
    fun polishing_rewrites_the_draft_and_leaves_the_readers_own_words() = runTest {
        val dao = FakeDao()
        dao.upsertAll(
            listOf(
                TranslationEntity(
                    bookId = "b1", chapterHref = "c", pid = "p0", targetLang = "简体中文",
                    model = "m", srcHash = sha1Hex("a"), text = "草稿译文", createdAt = 1,
                ),
                TranslationEntity(
                    bookId = "b1", chapterHref = "c", pid = "p1", targetLang = "简体中文",
                    model = "m", srcHash = sha1Hex("b"), text = "读者改过的", createdAt = 1, pinned = true,
                ),
            )
        )
        val client = FakeModel(cannedAnswer = """[{"id":"p0","text":"更顺的译文"}]""")
        val repo = TranslationRepository(dao, client, now = { 5L })

        val events = repo.polishChapter("b1", "c", config).toList()

        assertEquals("草稿译文", dao.rows.first { it.pid == "p0" }.text)
        assertEquals("读者改过的", dao.rows.first { it.pid == "p1" }.text)
        assertTrue(dao.rows.first { it.pid == "p1" }.pinned)
        assertEquals(0, client.calls)
        assertTrue(events.last() is TranslationEvent.Completed)
    }

    @Test
    fun each_paragraph_carries_its_own_neighbours() = runTest {
        val client = FakeModel()
        val repo = TranslationRepository(FakeDao(), client, now = { 1L })
        val units = listOf(
            TranslateUnit("p0", "Neln raised his hand."),
            TranslateUnit("p1", "The Wraith bowed back."),
            TranslateUnit("p2", "Then the door opened."),
        )

        repo.translateChapter("b1", "c1.xhtml", units, config.copy(includeContext = true)).toList()

        assertEquals(listOf("p0", "p1", "p2"), client.asked.single())
        val context = client.lastContext.orEmpty()
        assertTrue(context.contains("The Wraith bowed back."))
    }
}
