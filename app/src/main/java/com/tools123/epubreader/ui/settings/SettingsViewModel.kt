package com.tools123.epubreader.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.core.reason
import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.data.prefs.ApiDraft
import com.tools123.epubreader.data.prefs.PlaybackSettings
import com.tools123.epubreader.data.prefs.ReadingStyle
import com.tools123.epubreader.data.prefs.SettingsStore
import com.tools123.epubreader.data.prefs.SpeechSettings
import com.tools123.epubreader.data.prefs.TranslationMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val api: ApiConfig = ApiConfig(),
    val mode: TranslationMode = TranslationMode.PARALLEL,
    val style: ReadingStyle = ReadingStyle(),
    val speech: SpeechSettings = SpeechSettings(),
    val playback: PlaybackSettings = PlaybackSettings(),
    val testResult: String? = null,
    val testFailed: Boolean = false,
    val loaded: Boolean = false,
)

class SettingsViewModel(
    private val settings: SettingsStore,
    private val uiText: UiText,
) : ViewModel() {

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val api = settings.apiConfig.first()
            val speechSettings = settings.speechSettings.first()
            val mode = settings.translationMode.first()
            val style = settings.readingStyle.first()
            val playback = settings.playbackSettings.first()
            _state.update { current ->
                current.copy(
                    api = api,
                    mode = mode,
                    style = style,
                    speech = speechSettings,
                    playback = playback,
                    loaded = true,
                )
            }
        }
    }

    fun saveAll(draft: ApiDraft) {
        if (!_state.value.loaded) return
        val clean = draft.copy(
            targetLanguage = draft.targetLanguage.trim(),
            offlineTranslation = true,
        )
        viewModelScope.launch {
            try {
                settings.saveAll(clean)
                _state.value = _state.value.copy(
                    api = clean.toConfig(_state.value.api),
                    testResult = uiText.get(R.string.settings_saved),
                    testFailed = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = _state.value.copy(
                    testResult = uiText.get(R.string.settings_save_failed, uiText.reason(e)),
                    testFailed = true,
                )
            }
        }
    }

    fun setMode(mode: TranslationMode) {
        _state.value = _state.value.copy(mode = mode)
        persist { settings.setTranslationMode(mode) }
    }

    fun setStyle(style: ReadingStyle) {
        _state.value = _state.value.copy(style = style)
        persist { settings.setReadingStyle(style) }
    }

    fun setSpeech(speechSettings: SpeechSettings) {
        val clean = speechSettings.normalized()
        _state.value = _state.value.copy(speech = clean)
        persist { settings.setSpeechSettings(clean) }
    }

    fun setPlayback(value: PlaybackSettings) {
        val clean = value.normalized()
        _state.value = _state.value.copy(playback = clean)
        persist { settings.setPlaybackSettings(clean) }
    }

    fun setIncludeContext(value: Boolean) {
        _state.value = _state.value.copy(api = _state.value.api.copy(includeContext = value))
        persist { settings.setIncludeContext(value) }
    }

    fun setAutoTranslate(value: Boolean) {
        _state.value = _state.value.copy(api = _state.value.api.copy(autoTranslateOnOpen = value))
        persist { settings.setAutoTranslateOnOpen(value) }
    }

    fun setReuseTranslations(value: Boolean) {
        _state.value = _state.value.copy(api = _state.value.api.copy(reuseTranslations = value))
        persist { settings.setReuseTranslations(value) }
    }

    fun setPrefetchNext(value: Boolean) {
        _state.value = _state.value.copy(api = _state.value.api.copy(prefetchNext = value))
        persist { settings.setPrefetchNext(value) }
    }

    private fun persist(write: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                write()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = _state.value.copy(
                    testResult = uiText.get(R.string.settings_save_failed, uiText.reason(e)),
                    testFailed = true,
                )
            }
        }
    }

    fun consumeResult() {
        _state.value = _state.value.copy(testResult = null, testFailed = false)
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    SettingsViewModel(
                        settings = container.settings,
                        uiText = container.uiText,
                    ) as T
            }
    }
}
