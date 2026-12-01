package com.tools123.epubreader.data.offline

import android.content.Context
import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import dev.ffmpegkit.llama.LlamaModel
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

data class OfflineModelState(
    val modelName: String? = null,
    val downloaded: Boolean = false,
    val downloading: Boolean = false,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val paused: Boolean = false,
    val error: String? = null,
)

class OfflineModelManager(
    context: Context,
    private val modelName: String = MODEL_NAME,
    private val minBytes: Long = MIN_BYTES,
    private val modelUrls: List<String> = MODEL_URLS,
    private val capability: String = "翻译",
    private val downloadSize: String = "约 1.2 GB",
    private val sha256: String? = null,
    private val category: String = "translation",
) {
    internal val applicationContext = context.applicationContext
    companion object {
        const val MODEL_NAME = "Hy-MT2-1.8B-Q4_K_M.gguf"
        const val MIN_BYTES = 1_050_000_000L
        val MODEL_URLS = listOf(
            "https://huggingface.co/tencent/Hy-MT2-1.8B-GGUF/resolve/main/Hy-MT2-1.8B-Q4_K_M.gguf",
        )
        private val RETIRED = listOf("Hy-MT2-1.8B-1.25Bit.gguf", "Hy-MT2-1.8B-2Bit.gguf")
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }

    private val file = ModelStorage.model(context.applicationContext, category, modelName).also { model ->
        val dir = model.parentFile ?: return@also
        (if (modelName == MODEL_NAME) RETIRED else emptyList()).forEach { name ->
            File(dir, name).delete()
            File(dir, "$name.part").delete()
        }
    }
    private val client = OkHttpClient.Builder().followRedirects(true).followSslRedirects(true).build()
    private val mutex = Mutex()
    private val _state = MutableStateFlow(OfflineModelState(downloaded = usable(file), modelName = customName()))
    val state: StateFlow<OfflineModelState> = _state.asStateFlow()
    private fun customName(): String? = File(file.parentFile, ".custom").takeIf { it.isFile }?.readText()
    fun modelFile(): File = file
    suspend fun refreshAvailability() = withContext(Dispatchers.IO) {
        if (!_state.value.downloading) _state.value = _state.value.copy(downloaded = usable(file))
    }
    suspend fun installedBytes() = withContext(Dispatchers.IO) { ModelStorage.installedBytes(requireNotNull(file.parentFile)) }
    suspend fun removeInstalled() = ModelResidency.withReleased(capability) {
        mutex.withLock {
            try { ModelStorage.removeInstalled(requireNotNull(file.parentFile)) }
            finally { _state.value = OfflineModelState(downloaded = usable(file), modelName = customName()) }
        }
    }

    suspend fun installCustom(staged: File) = ModelResidency.use("自定义模型检测", {}) {
        mutex.withLock {
            ModelStorage.install(staged, requireNotNull(file.parentFile))
            _state.value = OfflineModelState(downloaded = usable(file), modelName = customName())
        }
    }

    fun requestDownload() {
        if (!_state.value.downloaded && !_state.value.downloading) {
            AiDownloads.offer(capability, downloadSize, again = true) { ensureDownloaded(true); Unit }
        }
    }

    fun pauseDownload() {
        if (_state.value.downloading) _state.value = _state.value.copy(paused = true)
    }

    fun resumeDownload() {
        if (_state.value.downloading) _state.value = _state.value.copy(paused = false)
    }

    suspend fun ensureDownloaded(approved: Boolean = false): File {
        if (!usable(file) && !approved) {
            if (_state.value.downloading) error("AI 扩展包正在下载，可在设置中管理")
            AiDownloads.requireDownload(capability, downloadSize, { ensureDownloaded(true); Unit })
        }
        return mutex.withLock {
        if (usable(file)) {
            _state.value = OfflineModelState(downloaded = true, modelName = customName())
            return@withLock file
        }
        withContext(Dispatchers.IO) {
            if (file.isFile) file.delete()
            file.parentFile?.mkdirs()
            val part = File(file.parentFile, "$modelName.part")
            _state.value = OfflineModelState(downloading = true, downloadedBytes = part.length().coerceAtLeast(0L))
            var lastError: Throwable? = null
            try {
                for (url in modelUrls) {
                    try {
                        download(url, part, resume = part.length() > 0L)
                        lastError = null
                        break
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        lastError = error
                    }
                }
                val failure = lastError
                if (failure != null) throw failure
                check(part.length() >= minBytes) { "Downloaded model is incomplete" }
                if (sha256 != null) {
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    part.inputStream().buffered().use { input ->
                        val buffer = ByteArray(65536)
                        while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
                    }
                    if (digest.digest().joinToString("") { "%02x".format(it) } != sha256) {
                        part.delete()
                        error("模型校验失败，请重新下载")
                    }
                }
                check(part.renameTo(file)) { "Could not finalize model file" }
                _state.value = OfflineModelState(downloaded = true, modelName = customName())
                file
            } catch (error: Throwable) {
                if (error is CancellationException) {
                    _state.value = OfflineModelState(downloading = true, paused = true, downloadedBytes = part.length())
                } else {
                    _state.value = OfflineModelState(downloadedBytes = part.length(), error = error.message ?: "Model download failed")
                }
                throw error
            }
        }
    }

    }

    private fun usable(model: File) = model.isFile && model.length() >= if (File(model.parentFile, ".custom").isFile) 1L else minBytes

    private fun download(url: String, part: File, resume: Boolean) {
        val existing = if (resume) part.length().coerceAtLeast(0L) else 0L
        if (!resume && part.exists()) part.delete()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .apply { if (existing > 0L) header("Range", "bytes=$existing-") }
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 401 || response.code == 403 || response.code == 404) {
                error("Hugging Face HTTP ${response.code}")
            }
            if (!response.isSuccessful) error("Hugging Face HTTP ${response.code}")
            val body = response.body ?: error("Hugging Face returned an empty model")
            val partial = existing > 0L && response.code == 206
            val base = if (partial) existing else 0L
            val total = (body.contentLength().takeIf { it > 0L } ?: 0L) + base
            if (partial) check(response.header("Content-Range")?.startsWith("bytes $existing-") == true) { "Invalid resume response" }
            var copied = base
            body.byteStream().use { input ->
                val output = java.io.FileOutputStream(part, partial).buffered()
                output.use {
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        while (_state.value.paused) Thread.sleep(250)
                        val count = input.read(buffer)
                        if (count < 0) {
                            check(total <= 0L || copied == total) { "Incomplete download; retry to resume" }
                            break
                        }
                        it.write(buffer, 0, count)
                        copied += count
                        _state.value = OfflineModelState(
                            downloading = true,
                            paused = _state.value.paused,
                            progress = if (total > 0) copied.toFloat() / total else 0f,
                            downloadedBytes = copied,
                            totalBytes = total,
                        )
                    }
                }
            }
        }
    }
}

class OfflineTranslationEngine(private val models: OfflineModelManager, private val online: com.tools123.epubreader.net.OnlineAiRouter? = null) {
    private val npu = GenieXNpu(models.applicationContext, "翻译", 4096)
    val available: Boolean get() = runCatching { online?.configured(com.tools123.epubreader.net.AiCapability.TRANSLATION) == true }.getOrDefault(false) || models.state.value.downloaded
    val modelKey: String get() = online?.modelKey(com.tools123.epubreader.net.AiCapability.TRANSLATION) ?: "on-device"

    fun offerDownload() {
        if (!available && !models.state.value.downloading) {
            AiDownloads.offer("翻译", "约 1.2 GB", again = true) { models.ensureDownloaded(true); Unit }
        }
    }
    private val mutex = Mutex()
    private var model: LlamaModel? = null
    // Native llama.cpp (app/native/hellajni.cpp) is preferred: it has DOTPROD/MATMUL_INT8 kernels
    // and a token callback, so prefill is ~3x faster and partials arrive token by token.
    private var nativeHandle = 0L
    private var nativeTried = false

    private companion object {
        // 4 threads measured fastest for both engines on this device (four big cores).
        // Java engine sweep, same prompt: 2 threads 8103ms, 3 threads 5436ms, 4 threads 4007ms,
        // 6 threads 4285ms, 8 threads 8601ms.
        const val THREADS = 4
        const val CONTEXT_SIZE = 4096
        const val BATCH_SIZE = 512
        const val PARTIAL_INTERVAL_MS = 60L

        // The GGUF has no end-of-generation token (llama.cpp warns "special_eos_id is not in
        // special_eog_ids"), so past the answer Hy-MT2 keeps printing its own chat markup and the
        // bridge keeps paying for it. Cutting at the first marker saves the wasted tokens; these are
        // the model's special tokens, the same list Tencent Hy Translate stops on.
        val STOP_MARKERS = arrayOf(
            "<｜hy_place▁holder▁no▁2｜>", "<｜hy_End｜>", "<｜hy_Assistant｜>", "<｜hy_User｜>",
            "</s>", "<|im_end|>", "<|endoftext|>", "<|eot_id|>",
        )

        // The same weights answer differently when the instruction arrives as a system turn: without
        // one the model drifts into restating the source or explaining the answer. Measured cost is
        // 200-300ms of prefill; see docs/bench/2026-10-30-decode-params-vs-tencent-hy.md.
        const val SYSTEM_PROMPT = "你是翻译引擎。只输出译文，不要解释，不要复述原文，不要加格式标记。"
    }

    /** Entry-point warmup must never prompt for or start a download. */
    suspend fun prewarmIfAvailable() {
        models.refreshAvailability()
        if (!models.state.value.downloaded) return
        ModelResidency.use("翻译", ::close) {
            if (!npu.prepare(models.modelFile()) && ensureNative(localOnly = true) == 0L) ensureModel(localOnly = true)
        }
    }

    suspend fun prepare() = if (online?.configured(com.tools123.epubreader.net.AiCapability.TRANSLATION) == true) Unit else ModelResidency.use("翻译", ::close) {
        if (!npu.prepare(models.ensureDownloaded()) && ensureNative() == 0L) ensureModel()
        Unit
    }

    suspend fun translate(
        source: String,
        targetLanguage: String,
        context: String? = null,
        glossary: String = "",
        sourceLanguage: String = "",
        onPartial: suspend (String) -> Unit = {},
    ): String = online?.translateOrNull(source, targetLanguage, context, glossary, sourceLanguage)?.also { onPartial(it) } ?: ModelResidency.use("翻译", ::close) {
        val input = source.trim()
        if (input.isEmpty()) return@use ""
        translateWhole(input, targetLanguage, context, glossary, sourceLanguage, onPartial)
    }

    suspend fun translateBatch(
        units: List<Pair<String, String>>,
        targetLanguage: String,
        context: String? = null,
        glossary: String = "",
        stream: Boolean = false,
        onPartial: suspend (String, String) -> Unit = { _, _ -> },
        onAnswered: suspend (String, String) -> Unit = { _, _ -> },
    ): Map<String, String> = online?.batchOrNull(units, targetLanguage, context, glossary) { id, text -> onPartial(id, text); onAnswered(id, text) }
        ?: ModelResidency.use("翻译", ::close) {
        val ready = units.mapNotNull { (id, text) -> text.trim().takeIf { it.isNotEmpty() }?.let { id to it } }
        if (ready.isEmpty()) return@use emptyMap()
        val answers = LinkedHashMap<String, String>()
        // One unit per request when streaming: the caller needs a result per unit to show it growing.
        OfflineBatchFormat.groups(ready, if (stream) 1 else OfflineBatchFormat.MAX_SEGMENTS).forEach { group ->
            // The bridge stops decoding a cancelled request between tokens, and the model answers an
            // aborted one on its own, so this is where a caller that walked away leaves the loop.
            currentCoroutineContext().ensureActive()
            val segments = group.map { it.second }
            if (stream && segments.size == 1) {
                val id = group.first().first
                val answer = translateWhole(segments.first(), targetLanguage, context, glossary) { partial ->
                    onPartial(id, partial)
                }
                answers[id] = answer
                // Handed over right away: a page watching this group can finish that unit now, and a
                // group that never gets to run (the reader left the page) leaves the finished ones final.
                onAnswered(id, answer)
                return@forEach
            }
            val answered = try {
                OfflineBatchFormat.parse(
                    generate(
                        OfflineBatchFormat.prompt(segments, targetLanguage, context, glossary),
                        OfflineBatchFormat.maxTokens(segments),
                    ),
                    segments.size,
                )
            } catch (cancel: CancellationException) { throw cancel }
              catch (_: Exception) { null }
            if (answered != null) {
                group.forEachIndexed { index, item ->
                    answers[item.first] = answered[index]
                    onAnswered(item.first, answered[index])
                }
            } else {
                group.forEach { item ->
                    val answer = translateWhole(item.second, targetLanguage, context, glossary) { partial ->
                        onPartial(item.first, partial)
                    }
                    answers[item.first] = answer
                    onAnswered(item.first, answer)
                }
            }
        }
        answers
    }

    private suspend fun translateWhole(
        input: String,
        targetLanguage: String,
        context: String?,
        glossary: String,
        sourceLanguage: String = "",
        onPartial: suspend (String) -> Unit = {},
    ): String {
        val pieces = com.tools123.epubreader.core.ProsePieces.split(input)
        val out = StringBuilder()
        pieces.forEach { piece ->
            currentCoroutineContext().ensureActive()
            val tokens = OfflineBatchFormat.maxTokens(listOf(piece))
            // A byte-based upper estimate leaves room for the system message, chat template and output.
            val promptBudget = CONTEXT_SIZE - tokens - SYSTEM_PROMPT.toByteArray().size - 128
            var background = context
            var terms = glossary
            fun prompt() = OfflineBatchFormat.singlePrompt(piece, targetLanguage, background, terms, sourceLanguage)
            var request = prompt()
            if (request.toByteArray().size > promptBudget) {
                background = null
                request = prompt()
                while (request.toByteArray().size > promptBudget && terms.isNotEmpty()) {
                    terms = terms.substringBeforeLast('\n', "")
                    request = prompt()
                }
            }
            var prompted = generate(request, tokens) { partial ->
                emitProgress(out, partial, onPartial)
            }
            if (prompted.isBlank()) {
                prompted = generate(piece, tokens)
            }
            check(prompted.isNotBlank()) { "段落分片翻译没有返回结果" }
            if (prompted.isNotBlank()) {
                if (out.isNotEmpty()) out.append(' ')
                out.append(prompted)
                // Publish what is translated so far; the reader renders it as it arrives.
                onPartial(out.toString().trim())
            }
        }
        return out.toString().trim()
    }

    // Native llama.cpp first: it has DOTPROD/MATMUL_INT8 kernels and a token callback, which the
    // llama-android binding has neither of.
    private suspend fun generate(prompt: String, maxTokens: Int, onPiece: suspend (String) -> Unit = {}): String {
        npu.generate(
            models.ensureDownloaded(), listOf(ChatMessage("system", SYSTEM_PROMPT), ChatMessage("user", prompt)),
            maxTokens, onPiece,
        )?.let { return clean(it) }
        val handle = ensureNative()
        if (handle != 0L) return runNative(handle, prompt, maxTokens, onPiece)
        return run(ensureModel(), prompt, maxTokens)
    }

    private suspend fun runNative(handle: Long, prompt: String, maxTokens: Int, onPiece: suspend (String) -> Unit): String =
        coroutineScope {
            // The JNI callback runs on the decode thread and cannot call a suspend function, so it
            // only stores the newest text while this poller forwards it to the caller.
            val latest = AtomicReference<String?>(null)
            val pump = launch {
                while (isActive) {
                    latest.getAndSet(null)?.let { onPiece(it) }
                    delay(PARTIAL_INTERVAL_MS)
                }
            }
            val caller = currentCoroutineContext()
            val cancellation = launch(Dispatchers.Default) {
                try { awaitCancellation() } finally { NativeLlama.nativeCancel(handle) }
            }
            val stats = LongArray(5)
            val text = try {
                withContext(Dispatchers.Default) {
                    NativeLlama.nativeCompleteEx(
                        handle, SYSTEM_PROMPT, prompt, maxTokens, 0.7f, 0.6f, 20, 1.0f, STOP_MARKERS, stats,
                    ) { partial ->
                        latest.set(partial)
                        // Decoding blocks inside the bridge, so a cancelled paragraph is stopped
                        // through the flag the bridge reads between tokens.
                        if (!caller.isActive) NativeLlama.nativeCancel(handle)
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    pump.cancelAndJoin()
                    cancellation.cancelAndJoin()
                }
            }
            caller.ensureActive()
            if (stats[1] > 0) caller[TranslationSpeed]?.report(stats[2] * 1000.0 / stats[1])
            latest.getAndSet(null)?.let { onPiece(it) }
            android.util.Log.i(
                "OfflineTranslate",
                "native perf promptMs=" + stats[0] + " generateMs=" + stats[1] + " generated=" + stats[2] +
                    " firstTokenMs=" + stats[3],
            )
            clean(text)
        }

    // A partial answer also carries the pieces already finished, so the reader shows one growing line.
    private suspend fun emitProgress(prefix: StringBuilder, partial: String, onPartial: suspend (String) -> Unit) {
        val body = clean(partial)
        if (body.isEmpty()) return
        val done = prefix.toString().trim()
        onPartial(if (done.isEmpty()) body else "$done $body")
    }

    private suspend fun ensureNative(localOnly: Boolean = false): Long {
        if (nativeTried) return nativeHandle
        nativeTried = true
        if (!NativeLlama.available) {
            android.util.Log.i("OfflineTranslate", "hellajni not built for this ABI, using llama-android")
            return 0L
        }
        return withContext(Dispatchers.IO) {
            val path = (if (localOnly) models.modelFile() else models.ensureDownloaded()).absolutePath
            val started = android.os.SystemClock.elapsedRealtime()
            val handle = NativeLlama.nativeLoad(path, CONTEXT_SIZE, THREADS, BATCH_SIZE)
            if (handle == 0L) {
                android.util.Log.w("OfflineTranslate", "native model load failed")
            } else {
                android.util.Log.i(
                    "OfflineTranslate",
                    "native load_ms=" + (android.os.SystemClock.elapsedRealtime() - started) +
                        " systemInfo=" + NativeLlama.nativeSystemInfo(),
                )
            }
            if (handle != 0L) ModelResidency.markLoaded("翻译")
            nativeHandle = handle
            handle
        }
    }

    private suspend fun run(loaded: LlamaModel, prompt: String, maxTokens: Int): String {
        val result = Llama.complete(loaded, prompt = prompt, maxTokens = maxTokens)
        currentCoroutineContext()[TranslationSpeed]?.report(result.tokensPerSecond.toDouble())
        android.util.Log.i(
            "OfflineTranslate",
            "perf tokPerSec=" + result.tokensPerSecond + " generated=" + result.tokensGenerated +
                " promptMs=" + result.promptEvalTimeMs + " generateMs=" + result.generateTimeMs,
        )
        return clean(result.text)
    }

    private fun clean(text: String): String =
        text.substringAfterLast("</think>")
            .replace(Regex("<[|｜][^|｜]*[|｜]>"), "")
            .trim()

    private suspend fun ensureModel(localOnly: Boolean = false): LlamaModel = model ?: Llama.loadModel(
        modelPath = (if (localOnly) models.modelFile() else models.ensureDownloaded()).absolutePath,
        config = LlamaConfig(contextSize = CONTEXT_SIZE, threads = THREADS, temperature = 0.7f, topP = 0.6f, topK = 20),
    ).also {
        ModelResidency.markLoaded("翻译")
        model = it
        android.util.Log.i("OfflineTranslate", "systemInfo=" + Llama.getSystemInfo())
    }

    fun close() {
        npu.close()
        model?.let { Llama.releaseModel(it) }
        model = null
        nativeTried = false
        if (nativeHandle != 0L) {
            NativeLlama.nativeRelease(nativeHandle)
            nativeHandle = 0L
            nativeTried = false
        }
    }
}
