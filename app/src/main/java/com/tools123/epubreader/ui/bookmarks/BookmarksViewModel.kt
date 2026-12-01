package com.tools123.epubreader.ui.bookmarks

import com.tools123.epubreader.ui.notes.readerLocation
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.core.reason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BookmarkRow(
    val id: String,
    val bookId: String,
    val bookTitle: String,
    val excerpt: String,
    val chapterHref: String,
)

data class BookmarksUiState(
    val items: List<BookmarkRow> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

class BookmarksViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(BookmarksUiState())
    val state: StateFlow<BookmarksUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            try {
                val titles = container.books.books().associate { it.id to it.title }
                val rows = container.annotations.bookmarks().map { mark ->
                    BookmarkRow(
                        id = mark.id,
                        bookId = mark.bookId,
                        bookTitle = titles[mark.bookId] ?: mark.bookId,
                        excerpt = mark.selectedText.ifBlank { mark.chapterHref },
                        chapterHref = mark.readerLocation(),
                    )
                }
                _state.update { it.copy(items = rows, loading = false, error = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(loading = false, error = container.uiText.reason(e)) }
            }
        }
    }

    fun remove(id: String) {
        viewModelScope.launch {
            try {
                container.annotations.delete(id)
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = container.uiText.reason(e)) }
            }
        }
    }

    fun consumeError() {
        _state.update { it.copy(error = null) }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    BookmarksViewModel(container) as T
            }
    }
}
