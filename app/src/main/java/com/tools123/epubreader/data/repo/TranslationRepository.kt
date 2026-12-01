package com.tools123.epubreader.data.repo

import com.tools123.epubreader.R
import com.tools123.epubreader.core.ChunkPacker
import com.tools123.epubreader.core.InlineMarkup
import com.tools123.epubreader.core.NeighbourContext
import com.tools123.epubreader.core.SameLanguage
import com.tools123.epubreader.core.GlossaryRules
import com.tools123.epubreader.core.TermPair
import com.tools123.epubreader.core.TermScan
import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.core.Txt
import com.tools123.epubreader.core.sha1Hex
import com.tools123.epubreader.core.text
import com.tools123.epubreader.core.textFor
import com.tools123.epubreader.data.db.LanguageCount
import com.tools123.epubreader.data.db.TranslationDao
import com.tools123.epubreader.data.db.TranslationEntity
import com.tools123.epubreader.data.offline.OfflineOcr
import com.tools123.epubreader.data.offline.OfflineTranslationEngine
import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.net.TranslationErrorKind
import com.tools123.epubreader.net.TranslationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicBoolean

sealed interface TranslationEvent {
    data class BatchCompleted(
        val done: Int,
        val total: Int,
        val translations: Map<String, String>,
    ) : TranslationEvent

    data class UnitFailed(val pid: String, val text: Txt) : TranslationEvent
    /** Partial target text for one unit, published while the model is still generating. */
    data class UnitPartial(val pid: String, val text: String) : TranslationEvent
    data class KeptOriginal(val pids: List<String>) : TranslationEvent
    data class Failed(val text: Txt) : TranslationEvent
    data object Completed : TranslationEvent
}

/** On-device translation. Tests supply a stand-in; the app supplies [EngineTranslator]. */
interface LocalTranslator {
    val available: Boolean get() = true
    val modelKey: String get() = "on-device"
    fun offerDownload() {}
    suspend fun translate(source: String, targetLanguage: String, context: String?, glossary: String): String
    suspend fun translateBatch(
        units: List<Pair<String, String>>,
        targetLanguage: String,
        context: String?,
        glossary: String,
        onPartial: suspend (String, String) -> Unit = { _, _ -> },
    ): Map<String, String>
    suspend fun recognize(bytes: ByteArray): String = ""
}

internal class EngineTranslator(
    private val engine: OfflineTranslationEngine,
    private val ocr: OfflineOcr?,
) : LocalTranslator {
    override val available: Boolean get() = engine.available
    override val modelKey: String get() = engine.modelKey
    override fun offerDownload() = engine.offerDownload()
    override suspend fun translate(source: String, targetLanguage: String, context: String?, glossary: String): String =
        engine.translate(source, targetLanguage, context, glossary)
    override suspend fun translateBatch(
        units: List<Pair<String, String>>,
        targetLanguage: String,
        context: String?,
        glossary: String,
        onPartial: suspend (String, String) -> Unit,
    ): Map<String, String> = engine.translateBatch(
        units, targetLanguage, context, glossary, stream = true, onPartial = onPartial,
    )
    override suspend fun recognize(bytes: ByteArray): String = ocr?.recognize(bytes).orEmpty()
}

private data class BatchAnswer(val translations: Map<String, String>, val terms: List<TermPair>)

class TranslationRepository(
    private val dao: TranslationDao,
    private val local: LocalTranslator? = null,
    private val glossary: GlossaryRepository? = null,
    private val packer: ChunkPacker = ChunkPacker(),
    private val concurrency: Int = 3,
    private val now: () -> Long = System::currentTimeMillis,
    private val sameLanguage: suspend (String, String) -> Boolean = { source, target -> SameLanguage.keepsOriginal(source, target) },
    private val pageImage: suspend (bookId: String, reference: String) -> ByteArray? = { _, _ -> null },
) {
    private val readingJobs = java.util.concurrent.ConcurrentHashMap<kotlinx.coroutines.Job, String>()
    fun cancelBackgroundReading(bookId: String) {
        readingJobs.entries.filter { it.value == bookId }.forEach { it.key.cancel() }
    }

    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun onlineReading() = local?.modelKey?.startsWith("online:") == true

    fun available(config: ApiConfig): Boolean = local?.available == true

    fun offerDownload(config: ApiConfig) {
        local?.offerDownload()
    }

    suspend fun countsByLanguage(bookId: String, config: ApiConfig): List<LanguageCount> {
        val models = cacheModels(config)
        val rows = if (models.isEmpty()) {
            dao.countsByLanguageAnyModel(bookId)
        } else {
            dao.countsByLanguage(bookId, models)
        }
        return rows.filter { it.targetLang.isNotBlank() }
    }

    fun cacheModels(config: ApiConfig): List<String> = when {
        config.reuseTranslations -> emptyList()
        else -> listOf(routeModel(config, false), routeModel(config, true), SAME_LANGUAGE_MODEL).distinct()
    }

    private fun routeModel(config: ApiConfig, picture: Boolean): String = local?.modelKey ?: OFFLINE_MODEL

    private suspend fun chapterRows(bookId: String, chapterHref: String, config: ApiConfig): List<TranslationEntity> {
        val models = cacheModels(config)
        val stored = if (models.isEmpty()) {
            dao.chapterAnyModel(bookId, chapterHref, config.targetLanguage)
        } else {
            dao.chapter(bookId, chapterHref, config.targetLanguage, models)
        }
        val pinned = dao.pinnedChapter(bookId, chapterHref, config.targetLanguage)
        val pinnedPids = pinned.map { it.pid }.toSet()
        return stored.filterNot { it.pid in pinnedPids || it.model == "same-language" } + pinned
    }

    private fun pickCached(
        rows: List<TranslationEntity>,
        textModel: String,
        visionModel: String,
    ): Map<String, String> = rows.groupBy { it.pid }.mapNotNull { (pid, group) ->
        val filled = group.filter { it.text.isNotBlank() }
        val row = filled.firstOrNull { it.pinned }
            ?: filled.firstOrNull { it.model == textModel }
            ?: filled.firstOrNull { it.model == visionModel }
            ?: filled.firstOrNull()
        row?.let { pid to it.text }
    }.toMap()

    suspend fun cachedMap(
        bookId: String,
        chapterHref: String,
        config: ApiConfig,
        units: List<TranslateUnit>,
    ): Map<String, String> {
        val rows = chapterRows(bookId, chapterHref, config)
        val scoped = cacheModels(config)
        val pinned = rows.filter { it.pinned }.associateBy { it.pid }
        return units.mapNotNull { unit ->
            val hash = sha1Hex(unit.text.trim())
            val model = routeModel(config, unit.imageRef != null)
            val row = pinned[unit.pid] ?: rows.firstOrNull {
                it.pid == unit.pid && !it.pinned && it.srcHash == hash && (scoped.isEmpty() || it.model == model)
            }
            row?.takeIf { it.text.isNotBlank() }?.let { unit.pid to it.text }
        }.toMap()
    }

    suspend fun settledPids(
        bookId: String,
        chapterHref: String,
        config: ApiConfig,
        units: List<TranslateUnit>,
    ): Set<String> {
        val rows = chapterRows(bookId, chapterHref, config)
        val scoped = cacheModels(config)
        val pinned = rows.filter { it.pinned }.map { it.pid }.toSet()
        return units.filter { unit ->
            val hash = sha1Hex(unit.text.trim())
            val model = routeModel(config, unit.imageRef != null)
            unit.pid in pinned || rows.any {
                it.pid == unit.pid && !it.pinned && it.srcHash == hash &&
                    (scoped.isEmpty() || it.model == model || it.model == SAME_LANGUAGE_MODEL)
            }
        }.map { it.pid }.toSet()
    }

    suspend fun cachedMap(bookId: String, chapterHref: String, config: ApiConfig): Map<String, String> =
        pickCached(
            chapterRows(bookId, chapterHref, config),
            routeModel(config, false),
            routeModel(config, true),
        )

    private suspend fun sameLanguage(unit: TranslateUnit, target: String): Boolean {
        val source = unit.language?.substringBefore('-')
        if (source != null && source != "und" && source != SameLanguage.targetCode(target)) return false
        return sameLanguage(unit.text, target)
    }

    suspend fun translateOne(
        bookId: String,
        chapterHref: String,
        unit: TranslateUnit,
        config: ApiConfig,
        context: String? = null,
        genre: String? = null,
        force: Boolean = false,
    ): String {
        val text = unit.text.trim()
        if (text.isEmpty() && unit.imageRef == null) return ""
        val srcHash = sha1Hex(text)
        val picture = unit.imageRef != null
        val model = routeModel(config, picture)
        if (local == null) {
            throw TranslationException(
                TranslationErrorKind.NOT_CONFIGURED,
                text(R.string.error_api_not_configured),
            )
        }
        val stored = dao.findFor(bookId, chapterHref, unit.pid, config.targetLanguage, model)
        if (!force && stored != null && (stored.srcHash == srcHash || stored.pinned)) return stored.text
        if (force && stored?.pinned == true) {
            dao.setPinned(bookId, chapterHref, unit.pid, config.targetLanguage, false)
        }
        if (!picture && sameLanguage(unit, config.targetLanguage)) {
            keepOriginal(bookId, chapterHref, unit, config)
            return ""
        }

        val terms = glossaryLines(bookId, config, text)
        val source = unit.copy(text = text)
        val translation = if (picture) {
            val bytes = pageImage(bookId, unit.imageRef ?: "") ?: return ""
            val recognized = local.recognize(bytes)
            local.translate(recognized, config.targetLanguage, context, glossaryLines(bookId, config, recognized).joinToString("\n"))
        } else {
            askOne(source, config, context, genre, terms)
        }
        val kept = InlineMarkup.repair(source.promptText, translation)
        if (kept.isBlank()) {
            throw TranslationException(TranslationErrorKind.PARSE, text(R.string.error_translation_missing, unit.pid))
        }
        storeRows(bookId, chapterHref, listOf(source), mapOf(unit.pid to kept), config)
        return kept
    }

    private suspend fun askOne(
        unit: TranslateUnit,
        config: ApiConfig,
        context: String?,
        genre: String?,
        terms: List<String>,
    ): String {
        val promptContext = context.takeIf { config.includeContext }
        val engine = local ?: return ""
        return engine.translate(
            unit.promptText,
            config.targetLanguage,
            promptContext,
            terms.joinToString("\n"),
        )
    }

    fun translateChapter(
        bookId: String,
        chapterHref: String,
        units: List<TranslateUnit>,
        config: ApiConfig,
        contextByPid: Map<String, String> = emptyMap(),
        genre: String? = null,
        sticky: Boolean = false,
    ): Flow<TranslationEvent> = channelFlow {
        val cleaned = units.mapNotNull { unit ->
            val text = unit.text.trim()
            when {
                text.isEmpty() && unit.imageRef == null -> null
                text.isEmpty() -> unit
                else -> unit.copy(text = text)
            }
        }
        val total = cleaned.size
        var done = 0
        val progressLock = Mutex()
        suspend fun reportProgress(finished: Int, translations: Map<String, String>) {
            val event = progressLock.withLock {
                done = (done + finished).coerceAtMost(total)
                TranslationEvent.BatchCompleted(done, total, translations)
            }
            emitEvent(event)
        }
        if (local == null) {
            send(TranslationEvent.Failed(text(R.string.error_api_not_configured_guide)))
            send(TranslationEvent.Completed)
            return@channelFlow
        }

        val cached = try {
            cachedMap(bookId, chapterHref, config, cleaned)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            send(TranslationEvent.Failed(textFor(t, text(R.string.error_cache_read))))
            send(TranslationEvent.Completed)
            return@channelFlow
        }
        if (cached.isNotEmpty()) reportProgress(cached.size, cached)

        val unanswered = cleaned.filterNot { it.pid in cached.keys }
        val (kept, rest) = unanswered.partition {
            it.imageRef == null && sameLanguage(it, config.targetLanguage)
        }
        if (kept.isNotEmpty()) {
            runCatching { kept.forEach { keepOriginal(bookId, chapterHref, it, config) } }
            send(TranslationEvent.KeptOriginal(kept.map { it.pid }))
            reportProgress(kept.size, emptyMap())
        }

        val neighbours = cleaned.indices.mapNotNull { index ->
            NeighbourContext.of(
                cleaned.getOrNull(index - 1)?.text,
                cleaned.getOrNull(index + 1)?.text,
            )?.let { cleaned[index].pid to it }
        }.toMap()
        val asked = rest.map { unit ->
            unit.copy(
                context = listOfNotNull(
                    unit.context?.takeIf { it.isNotBlank() },
                    contextByPid[unit.pid].takeIf { config.includeContext },
                    neighbours[unit.pid].takeIf { config.includeContext },
                ).joinToString("\n").takeIf { it.isNotBlank() },
            )
        }
        val chunks = packer.pack(asked.filter { it.imageRef == null }) +
            asked.filter { it.imageRef != null }.map { listOf(it) }
        if (chunks.isEmpty()) {
            send(TranslationEvent.Completed)
            return@channelFlow
        }
        val semaphore = Semaphore(concurrency.coerceAtLeast(1))
        val reportedFailure = AtomicBoolean(false)
        suspend fun runChunk(chunk: List<TranslateUnit>) {
            semaphore.withPermit {
                try {
                    val context = config.takeIf { it.includeContext }
                        ?.let { chunk.firstNotNullOfOrNull { unit -> unit.context } }
                    val answer = completeBatch(bookId, chunk, config, context, genre) { pid, partial ->
                        if (partial.isNotBlank()) emitEvent(TranslationEvent.UnitPartial(pid, partial))
                    }
                    val translated = answer.translations.mapNotNull { (pid, text) ->
                        val unit = chunk.firstOrNull { it.pid == pid } ?: return@mapNotNull null
                        InlineMarkup.repair(unit.promptText, text).takeIf { it.isNotBlank() }?.let { pid to it }
                    }.toMap()
                    if (answer.terms.isNotEmpty()) {
                        runCatching { glossary?.learn(bookId, config.targetLanguage, answer.terms) }
                    }
                    storeRows(bookId, chapterHref, chunk, translated, config)
                    chunk.map { it.pid }
                        .filter { it !in translated.keys }
                        .forEach { emitEvent(TranslationEvent.UnitFailed(it, text(R.string.error_unit_missing))) }
                    reportProgress(chunk.size, translated)
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    val message = textFor(t, text(R.string.reader_error_translate))
                    chunk.forEach { emitEvent(TranslationEvent.UnitFailed(it.pid, message)) }
                    reportProgress(chunk.size, emptyMap())
                    if (reportedFailure.compareAndSet(false, true)) {
                        emitEvent(TranslationEvent.Failed(message))
                    }
                }
            }
        }
        if (sticky) {
            val jobs = chunks.map { chunk ->
                storeScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { runChunk(chunk) }.also { job ->
                    readingJobs[job] = bookId
                    job.invokeOnCompletion { readingJobs.remove(job) }
                    job.start()
                }
            }
            jobs.joinAll()
        } else {
            coroutineScope {
                chunks.forEach { chunk -> launch { runChunk(chunk) } }
            }
        }
        send(TranslationEvent.Completed)
    }

    private suspend fun kotlinx.coroutines.channels.ProducerScope<TranslationEvent>.emitEvent(event: TranslationEvent) {
        if (isClosedForSend) return
        try {
            send(event)
        } catch (e: CancellationException) {
            if (!isClosedForSend) throw e
        }
    }

    private suspend fun completeBatch(
        bookId: String,
        chunk: List<TranslateUnit>,
        config: ApiConfig,
        context: String?,
        genre: String?,
        onPartial: suspend (String, String) -> Unit = { _, _ -> },
    ): BatchAnswer {
        val engine = local ?: return BatchAnswer(emptyMap(), emptyList())
        val terms = glossaryLines(bookId, config, chunk.joinToString("\n") { it.text })
        val picture = chunk.singleOrNull()?.takeIf { it.imageRef != null }
        if (picture != null) {
            val bytes = pageImage(bookId, picture.imageRef ?: "")
                ?: return BatchAnswer(emptyMap(), emptyList())
            val recognized = engine.recognize(bytes)
            val translated = engine.translate(
                recognized,
                config.targetLanguage,
                context,
                glossaryLines(bookId, config, recognized).joinToString("\n"),
            )
            return BatchAnswer(mapOf(picture.pid to translated), emptyList())
        }
        if (chunk.any { it.promptText.length > 700 }) {
            val results = linkedMapOf<String, String>()
            for (unit in chunk) {
                val pieces = com.tools123.epubreader.core.ProsePieces.split(unit.promptText)
                val translated = StringBuilder()
                for (piece in pieces) {
                    val answer = engine.translateBatch(listOf(unit.pid to piece), config.targetLanguage,
                        unit.context?.takeLast(400), glossaryLines(bookId, config, piece).joinToString("\n")) { _, partial ->
                        onPartial(unit.pid, translated.toString() + partial)
                    }[unit.pid]
                    check(!answer.isNullOrBlank()) { "段落分片翻译没有返回结果" }
                    translated.append(answer.trim()).append(' ')
                }
                results[unit.pid] = translated.toString().trimEnd()
            }
            return BatchAnswer(results, emptyList())
        }
        val answers = engine.translateBatch(
            chunk.map { it.pid to it.promptText },
            config.targetLanguage,
            context,
            terms.joinToString("\n"),
            onPartial,
        )
        return BatchAnswer(answers, emptyList())
    }

    private suspend fun storeRows(
        bookId: String,
        chapterHref: String,
        units: List<TranslateUnit>,
        translated: Map<String, String>,
        config: ApiConfig,
    ) {
        if (translated.isEmpty()) return
        val pinned = dao.pinnedPids(bookId, chapterHref, config.targetLanguage).toSet()
        val byPid = units.associateBy { it.pid }
        val rows = translated.mapNotNull { (pid, text) ->
            val unit = byPid[pid] ?: return@mapNotNull null
            if (pid in pinned || text.isBlank()) return@mapNotNull null
            TranslationEntity(
                bookId = bookId,
                chapterHref = chapterHref,
                pid = pid,
                targetLang = config.targetLanguage,
                model = routeModel(config, unit.imageRef != null),
                srcHash = sha1Hex(unit.text),
                text = text,
                createdAt = now(),
            )
        }
        if (rows.isEmpty()) return
        rows.forEach { row ->
            dao.deleteOtherHashes(
                bookId = row.bookId,
                chapterHref = row.chapterHref,
                pid = row.pid,
                targetLang = row.targetLang,
                model = row.model,
                keepHash = row.srcHash,
            )
            if (!config.reuseTranslations) {
                dao.deleteOtherModels(
                    bookId = row.bookId,
                    chapterHref = row.chapterHref,
                    pid = row.pid,
                    targetLang = row.targetLang,
                    keepModel = row.model,
                )
            }
        }
        dao.upsertAll(rows)
    }

    private suspend fun keepOriginal(
        bookId: String,
        chapterHref: String,
        unit: TranslateUnit,
        config: ApiConfig,
    ) {
        dao.upsertAll(
            listOf(
                TranslationEntity(
                    bookId = bookId,
                    chapterHref = chapterHref,
                    pid = unit.pid,
                    targetLang = config.targetLanguage,
                    model = SAME_LANGUAGE_MODEL,
                    srcHash = sha1Hex(unit.text.trim()),
                    text = "",
                    createdAt = now(),
                )
            )
        )
    }

    suspend fun saveTranslation(
        bookId: String,
        chapterHref: String,
        unit: TranslateUnit,
        config: ApiConfig,
        text: String,
        pinned: Boolean,
    ): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        dao.dropParagraph(bookId, chapterHref, unit.pid, config.targetLanguage)
        dao.upsertAll(
            listOf(
                TranslationEntity(
                    bookId = bookId,
                    chapterHref = chapterHref,
                    pid = unit.pid,
                    targetLang = config.targetLanguage,
                    model = routeModel(config, unit.imageRef != null),
                    srcHash = sha1Hex(unit.text.trim()),
                    text = clean,
                    createdAt = now(),
                    pinned = pinned,
                )
            )
        )
        return true
    }

    suspend fun setPinned(
        bookId: String,
        chapterHref: String,
        pid: String,
        config: ApiConfig,
        pinned: Boolean,
    ) = dao.setPinned(bookId, chapterHref, pid, config.targetLanguage, pinned)

    suspend fun pinnedCount(bookId: String, config: ApiConfig): Int =
        dao.pinnedCount(bookId, config.targetLanguage)

    fun polishChapter(
        bookId: String,
        chapterHref: String,
        config: ApiConfig,
        genre: String? = null,
    ): Flow<TranslationEvent> = channelFlow {
        send(TranslationEvent.Completed)
    }

    suspend fun prepareTerms(bookId: String, candidates: List<com.tools123.epubreader.core.TermScan.BookCandidate>,
                             config: ApiConfig, offset: Int, progress: suspend (Int, Int) -> Unit) {
        val store = requireNotNull(glossary)
        val engine = requireNotNull(local)
        val known = (store.terms(bookId, config.targetLanguage).map { it.source } +
            GlossaryRules.parse(config.glossaryFor()).pairs.map { it.source }).map(GlossaryRules::key).toSet()
        progress(offset, candidates.size)
        for (index in offset until candidates.size) {
            val term = candidates[index]
            if (GlossaryRules.key(term.source) in known) {
                progress(index + 1, candidates.size)
                continue
            }
            val target = engine.translate(term.source, config.targetLanguage, term.example, "").trim()
            check(target.isNotEmpty()) { "术语翻译没有返回结果：" + term.source }
            store.learn(bookId, config.targetLanguage, listOf(TermPair(term.source, target)))
            progress(index + 1, candidates.size)
        }
    }

    @Volatile private var parsedGlossary: Pair<String, List<TermPair>>? = null

    private suspend fun glossaryLines(bookId: String, config: ApiConfig, source: String, matchTarget: Boolean = false): List<String> {
        val saved = parsedGlossary
        val manual = if (saved?.first == config.glossaryFor()) saved.second else
            GlossaryRules.parse(config.glossaryFor()).pairs.also { parsedGlossary = config.glossaryFor() to it }
        val (bookManual, automatic) = glossary?.terms(bookId, config.targetLanguage).orEmpty().partition { it.manual }
        return GlossaryRules.select(bookManual.map { TermPair(it.source, it.target) } + manual,
            automatic.map { TermPair(it.source, it.target) }, source, matchTarget)
    }

    suspend fun classifyGenre(sample: String, config: ApiConfig): String = ""

    companion object {
        const val OFFLINE_MODEL = "on-device"

        const val SAME_LANGUAGE_MODEL = "same-language-v2"
    }
}
