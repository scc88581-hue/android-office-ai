package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.db.documentFormat

import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.data.prefs.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import com.tools123.epubreader.data.offline.TranslationSpeed
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import com.tools123.epubreader.data.offline.AiPriority
import com.tools123.epubreader.data.offline.BackgroundPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class BookTask(
    val bookId: String,
    val title: String,
    val done: Int = 0,
    val total: Int = 0,
    val running: Boolean = false,
    val complete: Boolean = false,
    val language: String = "",
    val queued: Boolean = false,
    val foregroundPaused: Boolean = false,
    val kind: String = "book",
    val error: String? = null,
    val stage: String? = null,
    val attemptId: String? = null,
    val speed: StateFlow<Double?>? = null,
)

class BookTasks(
    private val scope: CoroutineScope,
    private val books: BookRepository,
    private val settings: SettingsStore,
    private val translator: FullBookTranslator,
    private val genres: BookGenreStore,
    private val store: BookTaskStore,
    private val history: TaskHistoryStore? = null,
    private val resultText: (suspend (String, ApiConfig) -> String)? = null,
    private val onlineRoute: () -> Boolean = { false },
    private val describe: (com.tools123.epubreader.core.Txt) -> String = { "翻译未完成" },
) {

    private val removing = ConcurrentHashMap.newKeySet<String>()
    private val generations = ConcurrentHashMap<String, Any>()
    private val jobs = ConcurrentHashMap<String, Job>()
    private val _tasks = MutableStateFlow(store.load())
    val tasks: StateFlow<Map<String, BookTask>> = _tasks.asStateFlow()
    private val savedAt = java.util.concurrent.atomic.AtomicLong(0L)
    private val saveGate = Mutex()

    fun running(bookId: String): Boolean = jobs[bookId]?.isActive == true

    @Synchronized fun start(bookId: String, language: String): Job? {
        if (bookId in removing || bookId.isBlank() || language.isBlank()) return null
        jobs[bookId]?.takeIf { it.isActive }?.let { return it }
        val generation = Any()
        val attemptId = java.util.UUID.randomUUID().toString()
        val startedAt = System.currentTimeMillis()
        var resultPath: String? = null
        var checkpointAt = 0L
        val speed = TranslationSpeed()
        val snapshot = java.util.concurrent.atomic.AtomicReference<BookTask?>(null)
        generations[bookId] = generation
        fun emit(next: BookTask) = synchronized(this) {
            val task = next.copy(attemptId = attemptId, speed = speed.rate.takeIf { next.running })
            snapshot.set(task)
            val now = System.currentTimeMillis()
            if (task.running || task.queued) {
                if (now - checkpointAt > 5_000) {
                    checkpointAt = now
                    runCatching { history?.record(TaskHistoryEntry(attemptId, bookId, task.title, "book", task.language,
                        task.done, task.total, "进行中", startedAt = startedAt, finishedAt = now)) }
                }
            }
            if (generations[bookId] === generation && bookId !in removing) publish(task)
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val book = books.book(bookId) ?: return@launch
            if (book.documentFormat?.supportsFullTranslation != true) return@launch
            val config = settings.apiConfig.first().copy(targetLanguage = language.trim()).normalized()
            settings.updateTargetLanguage(config.targetLanguage)
            val lang = config.targetLanguage
            val previous = current(bookId)
            emit(previous.copy(title = book.title, queued = true, running = false, foregroundPaused = false,
                done = if (previous.language == lang) previous.done else 0,
                total = if (previous.language == lang) previous.total else 0, complete = false, language = lang, error = null))
            var failed = false
            try {
                val translateBook: suspend () -> Unit = {
                translator.run(bookId, config, genres.read(bookId), resumeBody = previous.language == lang && (previous.done > 0 || previous.complete)).collect { event ->
                    when (event) {
                        is BookJobEvent.PreparingTerms -> emit(current(bookId).copy(stage =
                            if (event.total == 0) "正在整理全书术语" else "翻译术语 ${event.done}/${event.total}"))
                        is BookJobEvent.Progress -> emit(
                            BookTask(bookId, book.title, maxOf(current(bookId).done, event.done), event.total, running = true, language = lang),
                        )
                        is BookJobEvent.Stopped -> {
                            failed = true
                            emit(
                                current(bookId).copy(
                                    title = book.title,
                                    running = false,
                                    queued = false, foregroundPaused = false,
                                    complete = false,
                                    language = lang,
                                    error = describe(event.text),
                                ),
                            )
                        }
                        is BookJobEvent.Finished -> {
                            if (event.missing == 0 && resultText != null) {
                                try { resultPath = history?.writeResult(attemptId, resultText.invoke(bookId, config)) }
                                catch (cancel: CancellationException) { throw cancel }
                                catch (_: Exception) { com.tools123.epubreader.data.offline.AiPolicy.notice("译文已保存，结果副本创建失败，可从文件导出") }
                            }
                            val previous = current(bookId)
                            emit(
                                previous.copy(
                                    title = book.title,
                                    running = false,
                                    queued = false, foregroundPaused = false,
                                    complete = event.missing == 0,
                                    language = lang,
                                    error = if (event.missing > 0) "仍有 ${event.missing} 段未翻译" else null,
                                ),
                            )
                        }
                    }
                }
                }
                AiPriority.scheduler.background("book:$bookId", parallel = onlineRoute(), phase = { phase ->
                    speed.reset()
                    emit(current(bookId).copy(running = phase == BackgroundPhase.RUNNING,
                        queued = phase == BackgroundPhase.QUEUED, foregroundPaused = phase == BackgroundPhase.FOREGROUND_PAUSED))
                }) { withContext(speed) { translateBook() } }
            } catch (e: CancellationException) {
                // Keep how far the run got: the task list shows an interrupted run by those counts.
                emit(
                    current(bookId).copy(
                        title = book.title,
                        running = false,
                        queued = false, foregroundPaused = false,
                        complete = false,
                        language = lang,
                    ),
                )
                throw e
            } catch (failure: Throwable) {
                failed = true
                emit(
                    current(bookId).copy(
                        title = book.title,
                        running = false,
                        queued = false, foregroundPaused = false,
                        complete = false,
                        language = lang,
                        error = failure.message ?: "翻译失败",
                    ),
                )
            }
            if (failed) {
                emit(current(bookId).copy(running = false, complete = false))
            }
        }
        jobs[bookId] = job
        job.invokeOnCompletion { cause ->
            jobs.remove(bookId, job)
            snapshot.get()?.let { task ->
                runCatching { history?.record(TaskHistoryEntry(attemptId, bookId, task.title, "book", task.language, task.done, task.total,
                    when { task.complete -> "已完成"; cause is CancellationException -> "已停止"; task.error != null || cause != null -> "失败"; else -> "未完成" },
                    task.error ?: cause?.takeUnless { it is CancellationException }?.message, startedAt, resultPath = resultPath)) }
                    .onFailure { com.tools123.epubreader.data.offline.AiPolicy.notice("任务历史保存失败") }
            }
        }
        job.start()
        return job
    }

    suspend fun cancelAndWait(bookId: String) {
        val job = jobs[bookId] ?: return
        job.cancel()
        job.join()
    }

    @Synchronized fun cancel(bookId: String) {
        generations.remove(bookId)
        jobs[bookId]?.cancel()
        _tasks.value[bookId]?.let { publish(it.copy(running = false, queued = false, foregroundPaused = false)) }
    }
    fun stopAll() { _tasks.value.values.filter { !it.complete }.forEach { cancel(it.bookId) } }

    /** Stop writers before removing records so cancellation cannot restore a deleted task. */
    fun remove(bookIds: Set<String>) {
        val ids = bookIds.filter { removing.add(it) }.toSet()
        synchronized(this) { ids.forEach { generations.remove(it) } }
        scope.launch {
            try {
                ids.forEach { jobs[it]?.cancel() }
                ids.forEach { jobs[it]?.join() }
                _tasks.update { it - ids }
                updateBatchPolicy()
                saveGate.withLock { store.save(_tasks.value) }
            } finally {
                removing.removeAll(ids)
            }
        }
    }

    suspend fun isComplete(bookId: String, config: ApiConfig): Boolean {
        if (_tasks.value[bookId]?.complete == true) return true
        val (done, total) = translator.coverage(bookId, config)
        val ready = total > 0 && done >= total
        return ready
    }

    /** The languages books have been translated into here, which is how a translated export is spotted. */
    fun usedLanguages(): Set<String> =
        _tasks.value.mapNotNull { it.value.language.takeIf { name -> name.isNotBlank() } }.toSet()

    private fun current(bookId: String): BookTask =
        _tasks.value[bookId] ?: BookTask(bookId, "")

    private fun publish(task: BookTask) {
        _tasks.update { it + (task.bookId to task) }
        updateBatchPolicy()
        keep(task)
    }
    private fun updateBatchPolicy() = com.tools123.epubreader.data.offline.AiPolicy.batch(
        _tasks.value.values.any { it.running || it.queued || it.foregroundPaused }, "books")

    /** A task that stopped is written at once; a running one is written only every so often. */
    private fun keep(task: BookTask) {
        val now = System.currentTimeMillis()
        if (task.running && now - savedAt.get() < PERSIST_MS) return
        savedAt.set(now)
        scope.launch {
            // One write at a time, and the newest state at the moment of writing: a queued write of an
            // older snapshot must not land after the finished one.
            saveGate.withLock { store.save(_tasks.value) }
        }
    }

    private companion object {
        const val PERSIST_MS = 2_000L
    }
}
