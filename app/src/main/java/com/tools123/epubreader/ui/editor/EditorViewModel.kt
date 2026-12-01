package com.tools123.epubreader.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.core.reason
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.document.BookFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditorUiState(
    val title: String = "",
    val text: String = "",
    val loading: Boolean = true,
    val saving: Boolean = false,
    val warnLayout: Boolean = false,
    val textFile: Boolean = false,
    val markdown: Boolean = false,
    val message: String? = null,
    val error: String? = null,
)

class EditorViewModel(
    private val container: AppContainer,
    private val bookId: String,
) : ViewModel() {

    private val uiText = container.uiText
    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val book = container.books.book(bookId)
                if (book == null) {
                    _state.update {
                        it.copy(loading = false, error = uiText.get(R.string.error_format_unsupported, bookId))
                    }
                    return@launch
                }
                if (book.documentFormat == BookFormat.PDF || book.documentFormat?.usesOfficeViewer == true) {
                    _state.update { it.copy(loading = false, error = uiText.get(R.string.document_edit_developing)) }
                    return@launch
                }
                val text = container.editor.load(book)
                val format = book.documentFormat
                _state.update {
                    it.copy(
                        title = book.title,
                        text = text,
                        loading = false,
                        warnLayout = format in LAYOUT_DROPPED,
                        textFile = format == BookFormat.TXT || format == BookFormat.MARKDOWN,
                        markdown = format == BookFormat.MARKDOWN,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(loading = false, error = uiText.reason(e)) }
            }
        }
    }

    fun update(text: String) {
        _state.update { it.copy(text = text) }
    }

    fun save() {
        if (_state.value.loading || _state.value.saving) return
        viewModelScope.launch {
            _state.update { it.copy(saving = true, error = null) }
            try {
                val book = container.books.book(bookId)
                    ?: throw IllegalStateException(bookId)
                if (book.documentFormat == BookFormat.PDF || book.documentFormat?.usesOfficeViewer == true) {
                    _state.update { it.copy(saving = false, error = uiText.get(R.string.document_edit_developing)) }
                    return@launch
                }
                val saved = container.editor.save(book, _state.value.text)
                _state.update { it.copy(saving = false, message = uiText.get(R.string.editor_saved) + "\n" + saved.filePath) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(saving = false, error = uiText.get(R.string.editor_error, uiText.reason(e)))
                }
            }
        }
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }

    fun consumeError() {
        _state.update { it.copy(error = null) }
    }

    companion object {
        private val LAYOUT_DROPPED = setOf(
            BookFormat.PDF,
            BookFormat.DOCX,
            BookFormat.XLSX,
            BookFormat.PPTX,
        )

        fun factory(container: AppContainer, bookId: String): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    EditorViewModel(container, bookId) as T
            }
    }
}
