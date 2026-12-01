package com.tools123.epubreader.ui.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.core.Txt
import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.core.reason
import com.tools123.epubreader.core.textFor
import com.tools123.epubreader.data.offline.OfflineOcr
import com.tools123.epubreader.data.offline.OfflineOcrResult
import com.tools123.epubreader.data.offline.OfflineTranslationEngine
import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.data.prefs.PlaybackSettings
import com.tools123.epubreader.data.prefs.SpeechSettings
import com.tools123.epubreader.data.scan.CodeHit
import com.tools123.epubreader.data.scan.CodeScanner
import com.tools123.epubreader.data.speech.SpeechHub
import com.tools123.epubreader.data.speech.SpeechPlayer
import com.tools123.epubreader.net.TranslationErrorKind
import com.tools123.epubreader.net.TranslationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import com.tools123.epubreader.data.offline.OcrModelsState
import com.tools123.epubreader.data.offline.OcrPack
import com.tools123.epubreader.data.offline.OfflineModelState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class InputSource { NONE, IMAGE, TEXT, DESCRIBE, CODE }

enum class ToolFlow { IMAGE_TRANSLATE, TEXT, DESCRIBE, CODE_SCAN }

data class TranslateToolsUiState(
    val stage: String? = null,
    val original: String = "",
    val translation: String = "",
    val ocrConfidence: Float? = null,
    val ocrBoxes: List<com.tools123.epubreader.data.offline.OcrBox> = emptyList(),
    val answer: String = "",
    val codes: List<CodeHit> = emptyList(),
    val busy: Boolean = false,
    val downloading: Boolean = false,
    val downloadBytes: Long = 0L,
    val downloadTotal: Long = 0L,
    val error: String? = null,
    val source: InputSource = InputSource.NONE,
    val speaking: Boolean = false,
    val warming: Boolean = false,
    val stopped: Boolean = false,
    val onlineTranslation: Boolean = false,
)

class TranslateToolsViewModel(
    private val uiText: UiText,
    private val configProvider: suspend () -> ApiConfig,
    private val prepareImage: (ByteArray, Int) -> String = { _, _ -> "" },
    private val translate: suspend (String, ApiConfig, suspend (String) -> Unit) -> String = { _, _, _ -> "" },
    private val offline: OfflineTranslationEngine? = null,
    private val offlineOcr: OfflineOcr? = null,
    private val decodeCodes: (ByteArray) -> List<CodeHit> = CodeScanner::readBytes,
    private val translationDownloads: StateFlow<OfflineModelState>? = null,
    private val ocrDownloads: StateFlow<OcrModelsState>? = null,
    private val configFlow: Flow<ApiConfig>? = null,
    private val writeTargetLanguage: suspend (String) -> Unit = {},
    private val writeSourceLanguage: suspend (String) -> Unit = {},
    private val writeGlossary: suspend (String) -> Unit = {},
    private val speech: SpeechHub? = null,
    private val speechSettings: suspend () -> SpeechSettings = { SpeechSettings() },
    private val playbackSettings: suspend () -> PlaybackSettings = { PlaybackSettings() },
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val onlineTranslationConfigured: () -> Boolean = { false },
) : ViewModel() {

    private val _state = MutableStateFlow(TranslateToolsUiState())
    val state: StateFlow<TranslateToolsUiState> = _state.asStateFlow()

    private val _config = MutableStateFlow(ApiConfig())
    val config: StateFlow<ApiConfig> = _config.asStateFlow()

    private var warmupJob: Job? = null

    fun prewarmTranslation() {
        if (warmupJob?.isActive == true) return
        warmupJob = viewModelScope.launch {
            val online = onlineTranslationConfigured()
            _state.value = _state.value.copy(onlineTranslation = online)
            if (online || translationDownloads?.value?.downloaded != true) return@launch
            _state.value = _state.value.copy(warming = true)
            try {
                offline?.prewarmIfAvailable()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("OfflineTranslate", "Entry warmup failed; translation can retry", error)
            } finally {
                _state.value = _state.value.copy(warming = false)
            }
        }
    }

    private var speakJob: Job? = null
    private var activePlayer: SpeechPlayer? = null

    init {
        configFlow?.let { incoming ->
            viewModelScope.launch { incoming.collect { _config.value = it } }
        }
    }

    private val fence = Regex("^```[a-zA-Z]*\\s*|```$")

    private var job: Job? = null
    private var lastInput: (suspend (ApiConfig) -> Unit)? = null

    val hasLastInput: Boolean
        get() = lastInput != null

    /** 拍照翻译: read the picture with the phone's own OCR, then translate with the phone's own model. */
    fun translateImage(bytes: ByteArray) {
        run(ToolFlow.IMAGE_TRANSLATE) { config ->
            _state.value = _state.value.copy(stage = "正在准备文字识别")
            val ocr = offlineOcr?.recognizeDetailed(bytes) {
                _state.value = _state.value.copy(stage = "正在识别")
            } ?: OfflineOcrResult("", 0f, true)
            if (ocr.text.isBlank()) {
                applyOfflineImage(ocr, "")
                return@run
            }
            _state.value = _state.value.copy(original = ocr.text, ocrConfidence = if (ocr.remote) null else ocr.confidence, ocrBoxes = ocr.boxes,
                source = InputSource.IMAGE, stage = "正在准备翻译")
            val translated = try {
                offline?.prepare()
                _state.value = _state.value.copy(stage = "正在翻译")
                offline?.translate(ocr.text, config.targetLanguage, glossary = config.glossaryFor()) { partial ->
                    _state.value = _state.value.copy(translation = partial)
                }.orEmpty()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                _state.value = _state.value.copy(
                    original = ocr.text,
                    translation = "",
                    ocrConfidence = if (ocr.remote) null else ocr.confidence, ocrBoxes = ocr.boxes,
                    busy = false,
                    downloading = false,
                    error = uiText.reason(error, R.string.tools_error_translate_failed),
                    source = InputSource.IMAGE,
                )
                return@run
            }
            applyOfflineImage(ocr, translated)
        }
    }

    fun describeImage(bytes: ByteArray, question: String, supported: Boolean) {
        if (!supported) {
            resetRetryState()
            _state.value = _state.value.copy(
                busy = false,
                error = uiText.get(R.string.tools_vision_unsupported),
            )
            return
        }
        run(ToolFlow.DESCRIBE) { _ ->
            val recognized = withContext(dispatcher) {
                prepareImage(bytes, 960)
                offlineOcr?.recognize(bytes).orEmpty()
            }
            applyDescribe(recognized.ifBlank { uiText.get(R.string.tools_error_no_text_found) })
        }
    }

    fun translateText(raw: String, supported: Boolean) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            resetRetryState()
            _state.value = _state.value.copy(
                busy = false,
                error = uiText.get(R.string.tools_error_empty_input),
            )
            return
        }
        if (!supported) {
            resetRetryState()
            _state.value = _state.value.copy(
                busy = false,
                error = uiText.get(R.string.tools_vision_unsupported),
            )
            return
        }
        run(ToolFlow.TEXT) { config ->
            val engine = offline
            val answer = if (engine != null) {
                engine.translate(trimmed, config.targetLanguage, glossary = config.glossaryFor())
            } else {
                translate(trimmed, config) { }
            }
            applyText(answer)
        }
    }

    // The text page translates while the user types: each offline piece lands in the result as it is produced.
    fun translateLive(raw: String, mergeLineBreaks: Boolean = false) {
        val trimmed = (if (mergeLineBreaks) com.tools123.epubreader.data.text.PastedTextNormalizer.merge(raw) else raw).trim()
        if (trimmed.isEmpty()) {
            job?.cancel()
            lastInput = null
            _state.value = _state.value.copy(
                original = "",
                translation = "",
                answer = "",
                codes = emptyList(),
                ocrConfidence = null, ocrBoxes = emptyList(),
                busy = false,
                error = null,
                source = InputSource.NONE,
                stopped = false,
            )
            return
        }
        run(ToolFlow.TEXT) { config ->
            val engine = offline
            val answer = if (engine != null) {
                engine.translate(
                    trimmed,
                    config.targetLanguage,
                    null,
                    config.glossaryFor(),
                    config.sourceLanguage,
                ) { partial ->
                    _state.value = _state.value.copy(translation = partial)
                }
            } else {
                translate(trimmed, config) { partial ->
                    _state.value = _state.value.copy(translation = partial)
                }
            }
            applyText(answer)
        }
    }

    fun setTargetLanguage(value: String) {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return
        _config.value = _config.value.copy(targetLanguage = trimmed)
        viewModelScope.launch { writeTargetLanguage(trimmed) }
    }

    // Blank means "detect the language of the text".
    fun setSourceLanguage(value: String) {
        val trimmed = value.trim()
        _config.value = _config.value.copy(sourceLanguage = trimmed)
        viewModelScope.launch { writeSourceLanguage(trimmed) }
    }

    fun setGlossary(value: String) {
        _config.value = _config.value.copy(glossary = value, glossaries = _config.value.glossaries + (_config.value.targetLanguage to value))
        viewModelScope.launch { writeGlossary(value) }
    }

    fun speak(body: String, languageTag: String) {
        val hub = speech ?: return
        if (body.isBlank()) return
        stopSpeaking()
        speakJob = viewModelScope.launch {
            val player = hub.playerFor(speechSettings(), _config.value, playbackSettings())
            activePlayer = player
            _state.value = _state.value.copy(speaking = true)
            try {
                val failure = player.prepare(languageTag) ?: player.speak(body)
                failure?.let { problem -> _state.value = _state.value.copy(error = uiText.get(problem)) }
            } finally {
                hub.endSession(player)
                if (activePlayer === player) {
                    activePlayer = null
                    _state.value = _state.value.copy(speaking = false)
                }
            }
        }
    }

    fun stopSpeaking() {
        val player = activePlayer
        speakJob?.cancel()
        speakJob = null
        activePlayer = null
        player?.stop()
        if (_state.value.speaking) {
            _state.value = _state.value.copy(speaking = false)
        }
    }

    override fun onCleared() {
        stopSpeaking()
        super.onCleared()
    }

    fun scanCodes(bytes: ByteArray) {
        job?.cancel()
        lastInput = null
        lastFlow = ToolFlow.CODE_SCAN
        job = viewModelScope.launch {
            _state.value = _state.value.copy(
                busy = true,
                error = null,
                original = "",
                translation = "",
                answer = "",
                ocrConfidence = null, ocrBoxes = emptyList(),
                codes = emptyList(),
            )
            try {
                val hits = withContext(dispatcher) { decodeCodes(bytes) }
                applyCodes(hits)
            } catch (e: CancellationException) {
                _state.value = _state.value.copy(busy = false)
                throw e
            } catch (t: Throwable) {
                _state.value = _state.value.copy(
                    busy = false,
                    error = uiText.reason(t, R.string.tools_code_unreadable),
                    source = InputSource.CODE,
                )
            }
        }
    }

    fun retry(supported: Boolean) {
        if (!supported) return
        val replay = lastInput ?: return
        val previous = job
        previous?.cancel()
        job = viewModelScope.launch {
            previous?.join()
            _state.value = _state.value.copy(busy = true, stopped = false, error = null)
            try {
                replay(configProvider())
                finishSuccessfully()
            } catch (e: CancellationException) {
                _state.value = _state.value.copy(busy = false)
                throw e
            } catch (e: TranslationException) {
                _state.value = _state.value.copy(
                    busy = false,
                    error = uiText.get(describe(e, lastFlow)),
                )
            } catch (t: Throwable) {
                _state.value = _state.value.copy(
                    busy = false,
                    error = uiText.reason(t, fallbackRes(lastFlow)),
                )
            } finally {
                _state.value = _state.value.copy(stage = null)
            }
        }
    }

    fun fail(message: String) {
        job?.cancel()
        lastInput = null
        lastFlow = ToolFlow.TEXT
        _state.value = _state.value.copy(busy = false, error = message)
    }

    fun cancel() {
        val wasBusy = _state.value.busy
        job?.cancel()
        _state.value = _state.value.copy(busy = false, downloading = false, stage = null, stopped = wasBusy)
    }

    fun clear() {
        job?.cancel()
        lastInput = null
        lastFlow = ToolFlow.TEXT
        _state.value = TranslateToolsUiState()
    }

    fun consumeError() {
        _state.value = _state.value.copy(error = null)
    }

    fun editOriginal(value: String) {
        _state.value = _state.value.copy(original = value)
    }

    fun retranslateEditedOriginal() {
        val source = _state.value.original.trim()
        if (source.isEmpty()) return
        val previous = job
        previous?.cancel()
        job = viewModelScope.launch {
            previous?.join()
            _state.value = _state.value.copy(busy = true, stopped = false, error = null, translation = "", stage = "正在翻译")
            try {
                val config = configProvider()
                val translated = offline?.translate(source, config.targetLanguage, glossary = config.glossaryFor()) { partial ->
                    _state.value = _state.value.copy(translation = partial)
                }.orEmpty()
                val cleaned = translated.trim().replace(fence, "").trim()
                _state.value = _state.value.copy(
                    translation = cleaned,
                    busy = false,
                    error = if (cleaned.isBlank()) uiText.get(R.string.tools_error_empty_reply) else null,
                    source = InputSource.IMAGE,
                )
            } catch (e: CancellationException) {
                _state.value = _state.value.copy(busy = false)
                throw e
            } catch (t: Throwable) {
                _state.value = _state.value.copy(busy = false, error = uiText.reason(t, R.string.tools_error_translate_failed))
            } finally {
                _state.value = _state.value.copy(stage = null)
            }
        }
    }

    private var lastFlow = ToolFlow.TEXT

    private fun resetRetryState() {
        job?.cancel()
        lastInput = null
        lastFlow = ToolFlow.TEXT
    }

    private fun finishSuccessfully() {
        if (_state.value.error == null) {
            lastInput = null
            lastFlow = ToolFlow.TEXT
        }
    }

    private fun run(flow: ToolFlow, block: suspend (ApiConfig) -> Unit) {
        val previous = job
        previous?.cancel()
        lastInput = block
        lastFlow = flow
        job = viewModelScope.launch {
            // Retire the old request before it can reset the new request's progress.
            previous?.join()
            _state.value = _state.value.copy(onlineTranslation = onlineTranslationConfigured())
            _state.value = _state.value.copy(
                busy = true,
                stopped = false,
                downloading = false,
                downloadBytes = 0L,
                downloadTotal = 0L,
                error = null,
                original = "",
                translation = "",
                answer = "",
                ocrConfidence = null, ocrBoxes = emptyList(),
                codes = emptyList(),
            )
            val watch = watchDownloads()
            try {
                block(configProvider())
                finishSuccessfully()
            } catch (e: CancellationException) {
                _state.value = _state.value.copy(busy = false)
                throw e
            } catch (e: TranslationException) {
                _state.value = _state.value.copy(
                    busy = false,
                    error = uiText.get(describe(e, flow)),
                )
            } catch (t: Throwable) {
                _state.value = _state.value.copy(
                    busy = false,
                    downloading = false,
                    error = uiText.reason(t, fallbackRes(flow)),
                )
            } finally {
                _state.value = _state.value.copy(stage = null)
                watch?.cancel()
                if (_state.value.busy) {
                    _state.value = _state.value.copy(downloading = false)
                }
            }
        }
    }

    private fun watchDownloads(): Job? {
        val models = translationDownloads ?: return null
        val ocr = ocrDownloads ?: return null
        return viewModelScope.launch {
            combine(models, ocr) { model, packs -> model to packs }.collect { (model, packs) ->
                val pack = packs.packs[OcrPack.DEFAULT]
                val ocrDown = pack?.downloading == true
                val current = _state.value
                if (!current.busy) return@collect
                val active = model.downloading || ocrDown
                val bytes = if (model.downloading) model.downloadedBytes else pack?.downloadedBytes ?: 0L
                val total = if (model.downloading) model.totalBytes else pack?.totalBytes ?: 0L
                _state.value = current.copy(
                    downloading = active,
                    downloadBytes = bytes,
                    downloadTotal = total,
                )
            }
        }
    }

    private fun describe(e: TranslationException, flow: ToolFlow): Txt {
        val message = textFor(e, Txt(fallbackRes(flow)))
        val visionFailure =
            e.kind == TranslationErrorKind.PARSE || e.kind == TranslationErrorKind.SERVER
        val pictureFlow = flow != ToolFlow.TEXT
        return if (pictureFlow && visionFailure) {
            Txt(
                R.string.tools_error_with_vision_hint,
                listOf(uiText.get(message), uiText.get(R.string.tools_vision_hint)),
            )
        } else {
            message
        }
    }

    private fun fallbackRes(flow: ToolFlow): Int = when (flow) {
        ToolFlow.IMAGE_TRANSLATE -> R.string.tools_error_translate_failed
        ToolFlow.TEXT -> R.string.tools_error_text_failed
        ToolFlow.DESCRIBE -> R.string.tools_error_describe_failed
        ToolFlow.CODE_SCAN -> R.string.tools_code_unreadable
    }

    private fun applyText(raw: String) {
        val translation = raw.trim().replace(fence, "").trim()
        if (translation.isBlank()) {
            _state.value = _state.value.copy(
                original = "",
                translation = "",
                ocrConfidence = null, ocrBoxes = emptyList(),
                busy = false,
                error = uiText.get(R.string.tools_error_empty_reply),
                source = InputSource.TEXT,
            )
            return
        }
        _state.value = _state.value.copy(
            original = "",
            translation = translation,
            ocrConfidence = null, ocrBoxes = emptyList(),
            busy = false,
            error = null,
            source = InputSource.TEXT,
        )
    }

    private fun applyOfflineImage(ocr: OfflineOcrResult, translation: String) {
        val cleaned = translation.trim()
        when {
            ocr.text.isBlank() -> _state.value = _state.value.copy(
                busy = false,
                downloading = false,
                error = uiText.get(R.string.tools_error_no_text_found),
                source = InputSource.IMAGE,
            )
            cleaned.isBlank() -> _state.value = _state.value.copy(
                original = ocr.text,
                translation = "",
                ocrConfidence = if (ocr.remote) null else ocr.confidence, ocrBoxes = ocr.boxes,
                busy = false,
                downloading = false,
                error = uiText.get(R.string.tools_error_translate_failed),
                source = InputSource.IMAGE,
            )
            else -> _state.value = _state.value.copy(
                original = ocr.text,
                translation = cleaned,
                ocrConfidence = if (ocr.remote) null else ocr.confidence, ocrBoxes = ocr.boxes,
                busy = false,
                downloading = false,
                error = if (ocr.lowConfidence) uiText.get(R.string.tools_ocr_low_confidence) else null,
                source = InputSource.IMAGE,
            )
        }
    }

    private fun applyDescribe(raw: String) {
        val answer = raw.trim().replace(fence, "").trim()
        if (answer.isBlank()) {
            _state.value = _state.value.copy(
                answer = "",
                busy = false,
                error = uiText.get(R.string.tools_error_empty_reply),
                source = InputSource.DESCRIBE,
            )
            return
        }
        _state.value = _state.value.copy(
            answer = answer,
            busy = false,
            error = null,
            source = InputSource.DESCRIBE,
        )
    }

    private fun applyCodes(hits: List<CodeHit>) {
        val usable = hits.filter { it.text.isNotBlank() }
        if (usable.isEmpty()) {
            _state.value = _state.value.copy(
                busy = false,
                error = uiText.get(R.string.tools_code_none),
                source = InputSource.CODE,
            )
            return
        }
        _state.value = _state.value.copy(
            codes = usable,
            busy = false,
            error = null,
            source = InputSource.CODE,
        )
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    TranslateToolsViewModel(
                        uiText = container.uiText,
                        configProvider = { container.settings.apiConfig.first() },
                        offline = container.offlineTranslation,
                        onlineTranslationConfigured = { container.onlineAi.configured(com.tools123.epubreader.net.AiCapability.TRANSLATION) },
                        offlineOcr = container.offlineOcr,
                        translationDownloads = container.offlineModels.state,
                        ocrDownloads = container.ocrModels.state,
                        configFlow = container.settings.apiConfig,
                        writeTargetLanguage = container.settings::updateTargetLanguage,
                        writeSourceLanguage = container.settings::updateSourceLanguage,
                        writeGlossary = container.settings::updateGlossary,
                        speech = container.speech,
                        speechSettings = { container.settings.speechSettings.first() },
                        playbackSettings = { container.settings.playbackSettings.first() },
                    ) as T
            }
    }
}
