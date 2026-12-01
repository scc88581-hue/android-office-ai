package com.tools123.epubreader.data.speech

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.tools123.epubreader.R
import com.tools123.epubreader.core.Txt
import com.tools123.epubreader.core.text
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

class SystemSpeechPlayer(context: Context) : SpeechPlayer {

    private val appContext = context.applicationContext

    private var engine: TextToSpeech? = null
    private var failedStart: Txt? = null
    private var activeListener: UtteranceProgressListener? = null

    @Volatile
    var rate: Float = 1f

    @Volatile
    var volume: Float = 1f

    override suspend fun prepare(languageTag: String): Txt? {
        val tts = ensureEngine() ?: return failedStart ?: text(R.string.error_speech_engine_missing)
        val wanted = languageTag.takeIf { it.isNotBlank() } ?: Locale.getDefault().toLanguageTag()
        val wantedLocale = Locale.forLanguageTag(wanted)
        val chosen = listOf(wantedLocale, Locale.getDefault()).firstOrNull { locale ->
            val available = tts.isLanguageAvailable(locale)
            available != TextToSpeech.LANG_MISSING_DATA && available != TextToSpeech.LANG_NOT_SUPPORTED
        } ?: return text(R.string.error_speech_language_missing, wanted)
        tts.setLanguage(chosen)
        tts.setSpeechRate(rate)
        return null
    }

    /** Explicit fallback must not silently substitute the device language for a missing voice. */
    suspend fun prepareExact(languageTag: String): Txt? {
        val tts = ensureEngine() ?: return failedStart ?: text(R.string.error_speech_engine_missing)
        val locale = Locale.forLanguageTag(languageTag)
        val available = tts.isLanguageAvailable(locale)
        if (available == TextToSpeech.LANG_MISSING_DATA || available == TextToSpeech.LANG_NOT_SUPPORTED)
            return text(R.string.error_speech_language_missing, languageTag)
        if (tts.setLanguage(locale) < 0) return text(R.string.error_speech_language_missing, languageTag)
        tts.setSpeechRate(rate)
        return null
    }

    override suspend fun speak(body: String): Txt? {
        val tts = ensureEngine() ?: return failedStart ?: text(R.string.error_speech_engine_missing)
        if (body.isBlank()) return null
        val utteranceId = "$UTTERANCE_PREFIX${UUID.randomUUID()}"
        var listener: UtteranceProgressListener? = null
        return try {
            suspendCancellableCoroutine { continuation ->
                val installed = object : UtteranceProgressListener() {
                    override fun onStart(id: String?) = Unit

                    override fun onDone(id: String?) {
                        if (id == utteranceId && continuation.isActive) continuation.resume(null)
                    }

                    @Suppress("OVERRIDE_DEPRECATION")
                    override fun onError(id: String?) {
                        if (id == utteranceId) fail(continuation)
                    }

                    override fun onError(id: String?, errorCode: Int) {
                        if (id == utteranceId) fail(continuation)
                    }

                    private fun fail(continuation: CancellableContinuation<Txt?>) {
                        if (continuation.isActive) {
                            continuation.resume(text(R.string.error_speech_playback_failed))
                        }
                    }
                }
                listener = installed
                activeListener = installed
                tts.setOnUtteranceProgressListener(installed)
                continuation.invokeOnCancellation { runCatching { tts.stop() } }
                tts.setSpeechRate(rate)
                val params = Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1f))
                }
                val started = runCatching {
                    tts.speak(body, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
                }.getOrDefault(TextToSpeech.ERROR)
                if (started != TextToSpeech.SUCCESS && continuation.isActive) {
                    continuation.resume(text(R.string.error_speech_playback_failed))
                }
            }
        } finally {
            if (activeListener === listener) {
                activeListener = null
                runCatching { tts.setOnUtteranceProgressListener(null) }
            }
        }
    }

    override fun stop() {
        runCatching { engine?.stop() }
    }

    override fun release() {
        val tts = engine
        engine = null
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
    }

    private suspend fun ensureEngine(): TextToSpeech? = withContext(Dispatchers.Main) {
        engine?.let { return@withContext it }
        if (failedStart != null) return@withContext null
        suspendCancellableCoroutine { continuation ->
            val holder = AtomicReference<TextToSpeech?>(null)
            var earlyStatus: Int? = null
            val created = try {
                TextToSpeech(appContext) { status ->
                    val instance = holder.get()
                    if (instance == null) {
                        earlyStatus = status
                        return@TextToSpeech
                    }
                    finishEngineStart(continuation, instance, status)
                }
            } catch (e: Exception) {
                failedStart = text(R.string.error_speech_engine_missing)
                if (continuation.isActive) continuation.resume(null)
                null
            }
            if (created == null) return@suspendCancellableCoroutine
            holder.set(created)
            earlyStatus?.let { finishEngineStart(continuation, created, it) }
            continuation.invokeOnCancellation {
                if (engine === created) engine = null
                runCatching { created.shutdown() }
            }
        }
    }

    private fun finishEngineStart(
        continuation: CancellableContinuation<TextToSpeech?>,
        instance: TextToSpeech,
        status: Int,
    ) {
        if (!continuation.isActive) {
            runCatching { instance.shutdown() }
            return
        }
        if (status == TextToSpeech.SUCCESS) {
            engine = instance
            continuation.resume(instance)
        } else {
            failedStart = text(R.string.error_speech_engine_missing)
            runCatching { instance.shutdown() }
            continuation.resume(null)
        }
    }

    private companion object {
        const val UTTERANCE_PREFIX = "tools123-"
    }
}
