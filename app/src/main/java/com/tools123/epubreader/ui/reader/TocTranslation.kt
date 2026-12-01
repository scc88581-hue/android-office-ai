package com.tools123.epubreader.ui.reader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class TocTranslationState(
    val enabled: Boolean = false,
    val loading: Boolean = false,
    val titles: Map<String, String> = emptyMap(),
    val done: Int = 0,
    val total: Int = 0,
    val error: String? = null,
) {
    fun title(href: String, original: String): String =
        if (enabled) titles[href] ?: original else original
}

/** Directory-only presentation; chapter source titles and reading state are never mutated. */
internal class TocTranslation(private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow(TocTranslationState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    private var generation = 0

    fun cancel() {
        generation++
        job?.cancel()
        job = null
        mutable.value = TocTranslationState()
    }

    fun error(message: String) {
        cancel()
        mutable.value = TocTranslationState(error = message)
    }

    private var pending: List<Pair<String, String>> = emptyList()
    private var failureReason: (Exception) -> String = { it.message.orEmpty() }
    private var translator: suspend (String, String) -> String = { _, original -> original }

    fun pause() {
        generation++
        job?.cancel()
        job = null
        mutable.value = mutable.value.copy(loading = false)
    }

    fun start(titles: List<Pair<String, String>>, reason: (Exception) -> String,
              translate: suspend (String, String) -> String) {
        cancel()
        pending = titles
        failureReason = reason
        translator = translate
        mutable.value = TocTranslationState(enabled = true, total = titles.size)
        resume()
    }

    fun resume() {
        if (!mutable.value.enabled || job?.isActive == true) return
        val remaining = pending.filterNot { it.first in mutable.value.titles }
        if (remaining.isEmpty()) return
        val token = generation
        mutable.value = mutable.value.copy(loading = true, error = null)
        job = scope.launch {
            try {
                for ((href, original) in remaining) {
                    val result = if (original.isBlank()) original else translator(href, original)
                    ensureActive()
                    if (generation != token) return@launch
                    mutable.value = mutable.value.copy(
                        titles = mutable.value.titles + (href to result.ifBlank { original }),
                        done = mutable.value.done + 1,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == token) mutable.value = mutable.value.copy(error = failureReason(e))
            } finally {
                if (generation == token) mutable.value = mutable.value.copy(loading = false)
            }
        }
    }
}
