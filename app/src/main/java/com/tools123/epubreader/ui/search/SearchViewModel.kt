package com.tools123.epubreader.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tools123.epubreader.R
import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.data.repo.SearchHit
import com.tools123.epubreader.data.repo.SearchRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val hits: List<SearchHit> = emptyList(),
    val searched: Boolean = false,
    val searching: Boolean = false,
    val error: String? = null,
    val status: String = "",
    val hasMore: Boolean = false,
)

class SearchViewModel(
    private val search: SearchRepository,
    private val uiText: UiText,
    private val bookId: String,
) : ViewModel() {

    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private var job: kotlinx.coroutines.Job? = null
    @Volatile private var generation = 0
    fun updateQuery(value: String) {
        generation++
        job?.cancel()
        _state.value = SearchUiState(query = value)
    }
    fun clearQuery() = updateQuery("")
    fun cancel() {
        generation++
        job?.cancel()
        _state.value = _state.value.copy(searching = false, status = uiText.get(R.string.search_cancelled))
    }
    fun search() = runSearch(false)
    fun loadMore() = runSearch(true)
    private fun runSearch(more: Boolean) {
        val query = _state.value.query.trim()
        if (query.isEmpty()) return
        job?.cancel()
        val token = ++generation
        val previous = if (more) _state.value.hits else emptyList()
        _state.value = _state.value.copy(searching = true, hits = previous, searched = false, hasMore = false, error = null, status = uiText.get(R.string.search_searching))
        job = viewModelScope.launch {
            try {
                val batch = search.search(bookId, query, limit = 201, after = previous.lastOrNull()?.cursor) { status ->
                    if (generation == token) _state.value = _state.value.copy(status = status)
                }
                if (generation == token) {
                    val shown = previous + batch.take(200)
                    val status = if (shown.firstOrNull()?.pageY != null) _state.value.status
                        else uiText.get(R.string.search_match_count, shown.size)
                    _state.value = _state.value.copy(hits = shown, hasMore = batch.size > 200, searched = true, status = status)
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (generation == token) _state.value = _state.value.copy(error = uiText.get(R.string.search_error), searched = true)
            } finally {
                if (generation == token) _state.value = _state.value.copy(searching = false)
            }
        }
    }

    companion object {
        fun factory(search: SearchRepository, uiText: UiText, bookId: String): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    SearchViewModel(search, uiText, bookId) as T
            }
    }
}
