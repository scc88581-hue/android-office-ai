package com.tools123.epubreader.data.web

import com.tools123.epubreader.core.ChunkPacker
import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.data.offline.OfflineTranslationEngine
import com.tools123.epubreader.data.prefs.ApiConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One on-device batch. Tests supply this; the app uses the translation engine. */
fun interface PageAsk {
    suspend fun ask(units: List<TranslateUnit>, config: ApiConfig, sink: WebAnswerSink?): Map<String, String>
}

class WebTextTranslator(
    private val ask: PageAsk,
    private val packer: ChunkPacker = ChunkPacker(),
    private val cache: WebTranslationCache = WebTranslationCache(),
    private val dispatcher: kotlinx.coroutines.CoroutineDispatcher? = null,
) {
    private val gate = Mutex()

    constructor(engine: OfflineTranslationEngine, packer: ChunkPacker = ChunkPacker(), cache: WebTranslationCache = WebTranslationCache()) : this(
        PageAsk { units, config, sink ->
            engine.translateBatch(
                units.map { it.pid to it.text },
                config.targetLanguage,
                context = units.firstOrNull()?.context,
                glossary = config.glossaryFor(),
                stream = sink != null,
                onPartial = { pid, partial -> sink?.partial(pid, partial) },
                onAnswered = { pid, answer -> sink?.answered(mapOf(pid to answer)) },
            )
        },
        packer,
        cache,
        Dispatchers.IO,
    )

    /**
     * Answers every word-run in [pieces].
     *
     * [sink], when given, carries the answers back to the page as they are ready.
     * Chunks run one after another: the phone has a single model.
     */
    suspend fun translate(pieces: List<WebPiece>, config: ApiConfig, sink: WebAnswerSink? = null, sourceUrl: String = ""): Map<String, String> {
        return if (dispatcher != null) {
            withContext(dispatcher) { gate.withLock { translateLocked(pieces, config, sink, sourceUrl) } }
        } else {
            gate.withLock { translateLocked(pieces, config, sink, sourceUrl) }
        }
    }

    private suspend fun translateLocked(pieces: List<WebPiece>, config: ApiConfig, sink: WebAnswerSink?, sourceUrl: String): Map<String, String> {
        val units = pieces.filter { (id, source) -> id.isNotBlank() && source.isNotBlank() }
            .map { (id, source, context) -> TranslateUnit(pid = id, text = source.trim(), context = context) }
            .distinctBy { it.pid }
        if (units.isEmpty()) return emptyMap()
        val answered = mutableMapOf<String, String>()
        val groups = units.groupBy { cache.key(it, config) }
        val missing = groups.filter { (key, copies) ->
            val hit = cache.get(key)
            if (hit != null) {
                cache.put(key, hit, copies.first().text, config.targetLanguage, sourceUrl)
                copies.forEach { answered[it.pid] = hit }
            }
            hit == null
        }
        if (answered.isNotEmpty()) sink?.answered(answered.toMap())
        val originals = missing.values.map { it.first() }
        val keys = originals.associate { it.pid to cache.key(it, config) }
        val forwarding = object : WebAnswerSink {
            override fun partial(pieceId: String, text: String) {
                groups[keys[pieceId]]?.forEach { sink?.partial(it.pid, text) }
            }
            override fun answered(answers: Map<String, String>) {
                val expanded = mutableMapOf<String, String>()
                answers.forEach { (id, answer) ->
                    val key = keys[id] ?: return@forEach
                    if (answer.isBlank()) return@forEach
                    cache.put(key, answer, groups.getValue(key).first().text, config.targetLanguage, sourceUrl)
                    groups[key]?.forEach { expanded[it.pid] = answer }
                }
                answered.putAll(expanded)
                if (expanded.isNotEmpty()) sink?.answered(expanded)
            }
            override fun finish() = Unit
            override fun fail(message: String) = Unit
        }
        var failure: Throwable? = null
        packer.pack(originals).forEach { chunk ->
            contextRuns(chunk).forEach { run ->
                try {
                    val part = ask.ask(run, config, if (sink != null) forwarding else null)
                    currentCoroutineContext().ensureActive()
                    val kept = part.filterKeys { id -> run.any { it.pid == id } }
                    forwarding.answered(kept)
                } catch (e: com.tools123.epubreader.net.BrowserTranslationAccessDenied) {
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    failure = failure ?: t
                }
            }
        }
        if (answered.isEmpty()) failure?.let { throw it }
        return answered
    }

    /**
     * Splits a batch where the sentence its words came from changes. The offline prompt carries one piece of
     * background for a whole group, so words cut out of different sentences never share one.
     */
    private fun contextRuns(chunk: List<TranslateUnit>): List<List<TranslateUnit>> {
        val runs = mutableListOf<List<TranslateUnit>>()
        var current = mutableListOf<TranslateUnit>()
        chunk.forEach { unit ->
            if (current.isNotEmpty() && current.first().context != unit.context) {
                runs += current
                current = mutableListOf()
            }
            current += unit
        }
        if (current.isNotEmpty()) runs += current
        return runs
    }
}
