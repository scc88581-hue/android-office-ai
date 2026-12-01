package com.tools123.epubreader.ui.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tools123.epubreader.R
import com.tools123.epubreader.core.reason
import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.data.db.AnnotationEntity
import com.tools123.epubreader.data.repo.AnnotationRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

internal fun AnnotationEntity.readerLocation(): String =
    if (isBookmark) bookmarkPosition?.let { "$chapterHref#bookmarkAt=$it" } ?: chapterHref else "${chapterHref}#noteAt=${startPid.orEmpty()},${startOffset.coerceAtLeast(0)}"

object AnnotationMapping {

    fun bookmarkId(bookId: String, href: String, pid: String): String =
        "bm:$bookId:$href:${pid.ifBlank { "start" }}"

    fun newId(): String = UUID.randomUUID().toString()

    fun bookmark(
        bookId: String,
        chapterHref: String,
        chapterTitle: String,
        createdAt: Long,
    ): AnnotationEntity = AnnotationEntity(
        id = bookmarkId(bookId, chapterHref, ""),
        bookId = bookId,
        chapterHref = chapterHref,
        startPid = null,
        startOffset = 0,
        endPid = null,
        endOffset = 0,
        selectedText = chapterTitle,
        note = "",
        color = 0,
        isBookmark = true,
        createdAt = createdAt,
    )
}

data class NotesUiState(
    val items: List<AnnotationEntity> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

class NotesViewModel(
    private val annotations: AnnotationRepository,
    private val uiText: UiText,
    private val bookId: String,
) : ViewModel() {

    private val _state = MutableStateFlow(NotesUiState())
    val state: StateFlow<NotesUiState> = _state.asStateFlow()

    fun load() {
        viewModelScope.launch {
            try {
                _state.value = NotesUiState(items = annotations.byBook(bookId), loading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = _state.value.copy(
                    loading = false,
                    error = uiText.reason(e, R.string.notes_error_load),
                )
            }
        }
    }

    fun delete(id: String, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                annotations.delete(id)
                onDeleted()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = _state.value.copy(error = uiText.reason(e, R.string.notes_error_delete))
                return@launch
            }
            load()
        }
    }

    fun addBookmark(chapterHref: String, chapterTitle: String) {
        if (chapterHref.isBlank()) return
        viewModelScope.launch {
            try {
                annotations.save(
                    AnnotationMapping.bookmark(
                        bookId = bookId,
                        chapterHref = chapterHref,
                        chapterTitle = chapterTitle,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = _state.value.copy(error = uiText.reason(e, R.string.notes_error_bookmark))
                return@launch
            }
            load()
        }
    }

    fun consumeError() {
        if (_state.value.error != null) {
            _state.value = _state.value.copy(error = null)
        }
    }

    companion object {
        fun factory(
            annotations: AnnotationRepository,
            uiText: UiText,
            bookId: String,
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    NotesViewModel(annotations, uiText, bookId) as T
            }
    }
}
