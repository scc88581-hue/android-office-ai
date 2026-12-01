package com.tools123.epubreader.data.offline

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

data class OcrPackStatus(
    val pack: OcrPack,
    val downloaded: Boolean = false,
    val downloading: Boolean = false,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null,
    val paused: Boolean = false,
)

data class OcrModelsState(
    val packs: Map<OcrPack, OcrPackStatus> = OcrPack.entries.associateWith { OcrPackStatus(it) },
)

data class OcrExtra(val script: OcrScript, val model: File, val dict: List<String>)

data class OcrSnapshot(val det: File, val rec: File, val dict: List<String>, val extras: List<OcrExtra>)

class OcrModelManager(context: Context) {
    private data class Piece(val name: String, val urls: List<String>, val minBytes: Long)

    private val dir: File = ModelStorage.ocr(context.applicationContext)
    private val client = OkHttpClient.Builder().followRedirects(true).followSslRedirects(true).build()
    private val mutex = Mutex()
    private val _state = MutableStateFlow(OcrModelsState(OcrPack.entries.associateWith { saved(it) }))
    val state: StateFlow<OcrModelsState> = _state.asStateFlow()

    suspend fun installedBytes() = withContext(Dispatchers.IO) { ModelStorage.installedBytes(dir) }
    suspend fun removeInstalled() = ModelResidency.withReleased("OCR") {
        mutex.withLock {
            try { ModelStorage.removeInstalled(dir) }
            finally { _state.value = OcrModelsState(OcrPack.entries.associateWith { saved(it) }) }
        }
    }

    suspend fun installCustom(staged: File) = ModelResidency.use("自定义模型检测", {}) {
        mutex.withLock {
            ModelStorage.install(staged, dir)
            _state.value = OcrModelsState(OcrPack.entries.associateWith { saved(it) })
        }
    }

    suspend fun ensureDefault() = ensure(OcrPack.DEFAULT)

    fun pauseDownload() { _state.value.packs.values.filter { it.downloading }.forEach { publish(it.copy(paused = true)) } }
    fun resumeDownload() { _state.value.packs.values.filter { it.downloading }.forEach { publish(it.copy(paused = false)) } }

    suspend fun ensure(pack: OcrPack, approved: Boolean = false) {
        if (!ready(pack) && !approved) {
            if (_state.value.packs[pack]?.downloading == true) error("OCR 扩展包正在下载，可在设置中管理")
            AiDownloads.requireDownload("文字识别", "约 100 MB", { ensure(pack, true) })
        }
        mutex.withLock {
        if (ready(pack)) {
            publish(saved(pack))
            return@withLock
        }
        withContext(Dispatchers.IO) {
            publish(OcrPackStatus(pack, downloading = true))
            try {
                val pieces = pieces(pack)
                pieces.forEachIndexed { index, piece ->
                    fetch(piece, pack, index, pieces.size)
                }
                publish(saved(pack))
            } catch (error: CancellationException) {
                publish(saved(pack))
                throw error
            } catch (error: Throwable) {
                publish(saved(pack).copy(error = error.message ?: "OCR download failed"))
                throw error
            }
        }
    }

    }

    fun snapshot(): OcrSnapshot {
        val det = file(DET)
        val rec = file(REC)
        val dict = file(DICT)
        check(ready(OcrPack.DEFAULT)) {
            "OCR model is not downloaded"
        }
        val extras = listOf(
            OcrPack.KOREAN to OcrScript.KOREAN,
            OcrPack.CYRILLIC to OcrScript.CYRILLIC,
            OcrPack.ARABIC to OcrScript.ARABIC,
            OcrPack.THAI to OcrScript.THAI,
        ).mapNotNull { (pack, script) ->
            val pieces = pieces(pack)
            val model = file(pieces[0].name)
            val words = file(pieces[1].name)
            if (model.length() < pieces[0].minBytes || words.length() < pieces[1].minBytes) {
                null
            } else {
                OcrExtra(script, model, OcrDict.characters(words.readText(Charsets.UTF_8)))
            }
        }
        return OcrSnapshot(det, rec, OcrDict.characters(dict.readText(Charsets.UTF_8)), extras)
    }

    private fun ready(pack: OcrPack) = pieces(pack).all { piece ->
        file(piece.name).length() >= if (pack == OcrPack.DEFAULT && File(dir, ".custom").isFile) 1L else piece.minBytes
    }

    private fun saved(pack: OcrPack) = OcrPackStatus(pack, downloaded = ready(pack))

    private fun publish(status: OcrPackStatus) {
        _state.value = _state.value.copy(packs = _state.value.packs + (status.pack to status))
    }

    private fun file(name: String) = File(dir, name)

    private fun fetch(piece: Piece, pack: OcrPack, index: Int, count: Int) {
        val dest = file(piece.name)
        if (dest.isFile && dest.length() >= piece.minBytes) return
        dest.parentFile?.mkdirs()
        val part = File(dir, "${piece.name}.part")
        var lastError: Throwable? = null
        for (url in piece.urls) {
            try {
                transfer(url, part, resume = part.length() > 0L, pack, index, count)
                if (part.length() < piece.minBytes) error("Downloaded file is incomplete")
                commit(part, dest)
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
    }

    private fun transfer(url: String, part: File, resume: Boolean, pack: OcrPack, index: Int, count: Int) {
        val existing = if (resume) part.length().coerceAtLeast(0L) else 0L
        if (!resume && part.exists()) part.delete()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .apply { if (existing > 0L) header("Range", "bytes=$existing-") }
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val body = response.body ?: error("HTTP ${response.code}")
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
                        while (_state.value.packs[pack]?.paused == true) Thread.sleep(250)
                        val read = input.read(buffer)
                        if (read < 0) {
                            check(total <= 0L || copied == total) { "Incomplete download; retry to resume" }
                            break
                        }
                        it.write(buffer, 0, read)
                        copied += read
                        val fraction = if (total > 0L) copied.toFloat() / total else 0f
                        publish(
                            OcrPackStatus(
                                pack,
                                downloading = true,
                                paused = _state.value.packs[pack]?.paused == true,
                                progress = ((index + fraction) / count).coerceIn(0f, 1f),
                                downloadedBytes = copied,
                                totalBytes = total,
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun commit(part: File, dest: File) {
        if (dest.exists() && !dest.delete()) error("Could not replace ${dest.name}")
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            if (dest.length() != part.length()) error("Could not finalize ${dest.name}")
            part.delete()
        }
    }

    private fun pieces(pack: OcrPack): List<Piece> = when (pack) {
        OcrPack.DEFAULT -> listOf(
            Piece(DET, listOf("https://huggingface.co/PaddlePaddle/PP-OCRv6_small_det_onnx/resolve/main/inference.onnx"), DET_MIN),
            Piece(REC, listOf("https://huggingface.co/PaddlePaddle/PP-OCRv6_small_rec_onnx/resolve/main/inference.onnx"), REC_MIN),
            Piece(DICT, listOf("https://raw.githubusercontent.com/PaddlePaddle/PaddleOCR/main/ppocr/utils/dict/ppocrv6_dict.txt"), DICT_MIN),
        )
        OcrPack.KOREAN -> extra("korean_rec.onnx", "korean_dict.txt", "recognition/multi/korean/v5/korean_PP-OCRv5_mobile_rec_infer.onnx", "recognition/multi/korean/v5/ppocrv5_korean_dict.txt", "ppocrv5_korean_dict.txt")
        OcrPack.CYRILLIC -> extra("cyrillic_rec.onnx", "cyrillic_dict.txt", "recognition/multi/cyrillic/v5/cyrillic_PP-OCRv5_mobile_rec_infer.onnx", "recognition/multi/cyrillic/v5/ppocrv5_cyrillic_dict.txt", "ppocrv5_cyrillic_dict.txt")
        OcrPack.ARABIC -> extra("arabic_rec.onnx", "arabic_dict.txt", "recognition/multi/arabic/v5/arabic_PP-OCRv5_mobile_rec_infer.onnx", "recognition/multi/arabic/v5/ppocrv5_arabic_dict.txt", "ppocrv5_arabic_dict.txt")
        OcrPack.THAI -> extra("thai_rec.onnx", "thai_dict.txt", "recognition/multi/th/v5/th_PP-OCRv5_mobile_rec_infer.onnx", "recognition/multi/th/v5/ppocrv5_th_dict.txt", "ppocrv5_th_dict.txt")
    }

    private fun extra(modelName: String, dictName: String, modelPath: String, dictPath: String, githubDict: String): List<Piece> = listOf(
        Piece(modelName, listOf(SNOW + modelPath), EXTRA_MIN),
        Piece(dictName, listOf(SNOW + dictPath, GITHUB_DICTS + githubDict), EXTRA_DICT_MIN),
    )

    private companion object {
        const val DET = "PP-OCRv6_small_det.onnx"
        const val REC = "PP-OCRv6_small_rec.onnx"
        const val DICT = "ppocrv6_dict.txt"
        const val DET_MIN = 8_000_000L
        const val REC_MIN = 15_000_000L
        const val DICT_MIN = 10_000L
        const val EXTRA_MIN = 1_000_000L
        const val EXTRA_DICT_MIN = 400L
        const val SNOW = "https://huggingface.co/snowfluke/ppu-paddle-ocr-models/resolve/main/"
        const val GITHUB_DICTS = "https://raw.githubusercontent.com/PaddlePaddle/PaddleOCR/main/ppocr/utils/dict/"
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}
