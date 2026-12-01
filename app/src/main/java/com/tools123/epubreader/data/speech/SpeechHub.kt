package com.tools123.epubreader.data.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import com.tools123.epubreader.core.Txt
import com.tools123.epubreader.core.rawText
import com.tools123.epubreader.data.prefs.*
import com.tools123.epubreader.net.*
import kotlinx.coroutines.*
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class SpeechHub(context: Context) {
    private val settings = OnlineAiSettings(context.applicationContext)
    private val app = context.applicationContext
    private val cache = context.cacheDir

    fun playerFor(settings: SpeechSettings, @Suppress("UNUSED_PARAMETER") api: ApiConfig,
        playback: PlaybackSettings = PlaybackSettings()): SpeechPlayer =
        OnlineSpeechPlayer(cache, { this.settings.read(AiCapability.SPEECH) }, settings.rate, playback.speechVolume, app)

    fun endSession(player: SpeechPlayer) = player.stop()
    fun release() {}
}

internal class OnlineSpeechPlayer(private val cache: File, private val route: () -> OnlineAiConfig,
    private val rate: Float, private val volume: Float, private val app: Context? = null) : SpeechPlayer {
    private var playback: Job? = null
    private var language = "und"
    private lateinit var config: OnlineAiConfig

    private var sessionJob: Job? = null
    private var preparedMedia: MediaPlayer? = null
    var paused = app != null
        private set

    fun setPaused(value: Boolean) {
        paused = value
        preparedMedia?.let { media ->
            if (value && media.isPlaying) media.pause()
            if (!value && !media.isPlaying) media.start()
        }
    }

    fun interrupt() {
        sessionJob?.cancel()
        stop()
    }

    override suspend fun prepare(languageTag: String): Txt? {
        language = languageTag
        config = try { route() } catch (e: Exception) { return rawText("无法读取线上朗读配置") }
        if (!config.enabled || config.model.isBlank()) return rawText("朗读服务暂不可用")
        sessionJob = currentCoroutineContext()[Job]
        app?.let { SpeechPlaybackService.start(it, this) }
        return null
    }

    override suspend fun speak(text: String): Txt? = speakSequence(listOf(text)) {}

    override suspend fun speakSequence(texts: List<String>, onStart: (Int) -> Unit): Txt? = try {
        supervisorScope {
            playback = currentCoroutineContext()[Job]
            try {
                val chunks = texts.asSequence().flatMapIndexed { index, text ->
                    speechChunks(text).map { index to it }
                }.iterator()
                if (chunks.hasNext()) {
                    var current = chunks.next()
                    var audio = async { OnlineSpeechAudio.fetch(config, current.second, language) }
                    var lastIndex = -1
                    while (true) {
                        val bytes = audio.await()
                        val next = if (chunks.hasNext()) chunks.next() else null
                        val pending = next?.let { (_, text) -> async { OnlineSpeechAudio.fetch(config, text, language) } }
                        val file = File.createTempFile("speech-", ".audio", cache)
                        try {
                            withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                            if (lastIndex != current.first) {
                                lastIndex = current.first
                                onStart(lastIndex)
                            }
                            play(file)
                        } finally { file.delete() }
                        current = next ?: break
                        audio = requireNotNull(pending)
                    }
                }
            } finally { playback = null }
        }
        null
    } catch (e: CancellationException) { throw e }
    catch (e: Exception) { rawText(e.message ?: "线上朗读失败") }

    private suspend fun play(file: File) = withContext(Dispatchers.Main.immediate) {
        val media = MediaPlayer()
        try {
            suspendCancellableCoroutine<Unit> { done ->
                media.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                media.setOnErrorListener { _, _, _ ->
                    if (done.isActive) done.resumeWithException(IllegalStateException("无法播放合成的音频"))
                    true
                }
                media.setOnCompletionListener { if (done.isActive) done.resume(Unit) }
                media.setOnPreparedListener {
                    if (done.isActive) try {
                        it.setVolume(volume, volume)
                        it.playbackParams = it.playbackParams.setSpeed(rate)
                        preparedMedia = it
                        setPaused(paused)
                    } catch (e: Exception) { done.resumeWithException(e) }
                }
                media.setDataSource(file.absolutePath)
                media.prepareAsync()
            }
        } finally { preparedMedia = null; media.release() }
    }

    override fun stop() {
        playback?.cancel()
        sessionJob = null
        if (app != null) SpeechPlaybackService.finish(this)
    }
    override fun release() = stop()
}

internal fun speechChunks(text: String): Sequence<String> = sequence {
    var start = 0
    while (start < text.length) {
        var end = minOf(start + 480, text.length)
        if (end < text.length) {
            val range = end - 1 downTo start + 240
            val boundary = range.firstOrNull { text[it] in "。！？.!?\n" }
                ?: range.firstOrNull { text[it] in "；;，, " }
            if (boundary != null) end = boundary + 1
            if (text[end - 1].isHighSurrogate()) end--
        }
        val chunk = text.substring(start, end).trim()
        start = end
        if (chunk.isNotEmpty()) yield(chunk)
    }
}
