package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.R
import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.core.Txt
import com.tools123.epubreader.core.text
import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.core.textFor
import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

sealed interface BookJobEvent {
    data class PreparingTerms(val done: Int, val total: Int) : BookJobEvent
    data class Progress(val done: Int, val total: Int) : BookJobEvent
    data class Stopped(val text: Txt) : BookJobEvent
    data class Finished(val missing: Int) : BookJobEvent
}

class FullBookTranslator(
    private val books: BookRepository,
    private val translations: TranslationRepository,
    private val contextProvider: (List<TranslateUnit>) -> Map<String, String> = { emptyMap() },
) {

    fun run(bookId: String, config: ApiConfig, genre: String? = null, resumeBody: Boolean = false): Flow<BookJobEvent> = flow {
        val book = books.book(bookId)
        if (book == null) {
            emit(BookJobEvent.Stopped(text(R.string.reader_error_book_missing)))
            return@flow
        }
        if (book.documentFormat?.supportsFullTranslation == false) {
            emit(BookJobEvent.Stopped(text(R.string.shelf_translate_unsupported)))
            return@flow
        }
        val chapters = books.chapters(bookId)
        if (chapters.isEmpty()) {
            emit(BookJobEvent.Stopped(text(R.string.shelf_error_no_chapters)))
            return@flow
        }
        val unitsByChapter = chapters.map { chapter ->
            books.chapterPayload(book, chapter).units
        }
        val total = unitsByChapter.sumOf { it.size }
        if (total == 0) {
            emit(BookJobEvent.Stopped(text(R.string.shelf_error_no_text)))
            return@flow
        }
        emit(BookJobEvent.Progress(0, total))

        if (book.documentFormat == com.tools123.epubreader.data.document.BookFormat.EPUB) {
            val folder = File(books.workDirectory(book.id), "term-preparation")
            val key = com.tools123.epubreader.core.sha1Hex(config.targetLanguage)
            val done = File(folder, "$key.done")
            // Older releases saved paragraph progress, but no preparation marker. A task
            // already in its body phase has crossed the glossary barrier for this language.
            if (!done.exists() && resumeBody && !File(folder, "$key.json").exists()) {
                folder.mkdirs()
                atomicWrite(done, "1")
            }
            if (!done.exists()) {
                folder.mkdirs()
                emit(BookJobEvent.PreparingTerms(0, 0))
                val plan = File(folder, "$key.json")
                val cursor = File(folder, "$key.cursor")
                val candidates = if (plan.exists()) {
                    Json.decodeFromString<List<com.tools123.epubreader.core.TermScan.BookCandidate>>(plan.readText())
                } else {
                    com.tools123.epubreader.core.TermScan.bookCandidates(unitsByChapter.asSequence().flatten().map { it.text })
                        .also { atomicWrite(plan, Json.encodeToString(it)) }
                }
                val offset = if (cursor.exists()) cursor.readText().toInt() else 0
                translations.prepareTerms(bookId, candidates, config, offset) { finished, count ->
                    if (finished > offset) atomicWrite(cursor, finished.toString())
                    emit(BookJobEvent.PreparingTerms(finished, count))
                }
                atomicWrite(done, "1")
                plan.delete()
                cursor.delete()
            }
            emit(BookJobEvent.Progress(0, total))
        }

        var done = 0
        var missing = 0
        var stopped: Txt? = null
        var index = 0
        var previousTail: String? = null
        while (index < chapters.size && stopped == null) {
            val chapter = chapters[index]
            val units = unitsByChapter[index]
            index += 1
            if (units.isEmpty()) continue
            val context = previousTail?.let { tail -> mapOf(units.first().pid to tail) }.orEmpty()
            try {
                translations
                    .translateChapter(
                        bookId,
                        chapter.href,
                        units,
                        config,
                        context + contextProvider(units),
                        genre,
                    )
                    .collect { event ->
                        when (event) {
                            is TranslationEvent.BatchCompleted -> {
                                done += event.translations.size
                                emit(BookJobEvent.Progress(done, total))
                            }
                            is TranslationEvent.UnitFailed -> {
                                missing += 1
                                done += 1
                            }
                            is TranslationEvent.UnitPartial -> Unit
                            is TranslationEvent.Failed -> stopped = event.text
                            is TranslationEvent.KeptOriginal -> done += event.pids.size
                            TranslationEvent.Completed -> Unit
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                stopped = textFor(t, text(R.string.reader_error_translate))
            }
            previousTail = units.lastOrNull()?.text?.takeLast(CONTEXT_TAIL_CHARS)
            emit(BookJobEvent.Progress(done, total))
        }
        val failure = stopped
        if (failure != null) {
            emit(BookJobEvent.Stopped(failure))
        } else {
            emit(BookJobEvent.Finished(missing))
        }
    }

    suspend fun coverage(bookId: String, config: ApiConfig): Pair<Int, Int> {
        val book = books.book(bookId) ?: return 0 to 0
        val chapters = books.chapters(bookId)
        var total = 0
        var done = 0
        for (chapter in chapters) {
            val units = books.chapterPayload(book, chapter).units
            if (units.isEmpty()) continue
            total += units.size
            done += translations.settledPids(bookId, chapter.href, config, units).size
        }
        return done to total
    }

    private fun atomicWrite(file: File, text: String) {
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(text)
        java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        private const val CONTEXT_TAIL_CHARS = 200
    }
}
