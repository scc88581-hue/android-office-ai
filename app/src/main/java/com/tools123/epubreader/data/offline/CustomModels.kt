package com.tools123.epubreader.data.offline

import android.content.Context
import android.os.Environment
import com.tools123.epubreader.core.AppContainer
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun modelDigest(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val bytes = ByteArray(1024 * 1024)
        while (true) { val count = input.read(bytes); if (count < 0) break; digest.update(bytes, 0, count) }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

data class CustomModelCandidate(val category: String, val files: List<File>, val hashes: List<String>, val problem: String? = null) {
    val label get() = files.joinToString("、") { it.name }
    val signature get() = category + files.mapIndexed { i, file -> file.name + hashes[i] }.joinToString()
}

class CustomModels(private val context: Context, private val container: AppContainer) {
    val pending = MutableStateFlow<List<CustomModelCandidate>>(emptyList())
    val progress = MutableStateFlow<String?>(null)
    val result = MutableStateFlow<String?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Mutex()
    private val seen = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val digestCache = context.getSharedPreferences("custom_model_hashes", Context.MODE_PRIVATE)
    private fun digest(file: File): String {
        val stamp = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        return digestCache.getString(stamp, null) ?: modelDigest(file).also { digestCache.edit().putString(stamp, it).apply() }
    }
    fun scan() { scope.launch {
        gate.withLock {
            if (pending.value.isNotEmpty() || progress.value != null || result.value != null || !Environment.isExternalStorageManager()) return@withLock
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val found = mutableListOf<CustomModelCandidate>()
            for (category in listOf("translation", "ocr")) {
                val directory = File(downloads, category).also { if (!it.exists()) it.mkdirs() }
                val files = directory.listFiles()?.filter { it.isFile && !it.name.startsWith(".") && (if (category == "ocr") it.extension.lowercase() in listOf("onnx", "txt") else it.extension.equals("gguf", true)) }?.sortedBy { it.name }.orEmpty()
                if (files.isEmpty()) continue
                try {
                    val hashes = files.map(::digest)
                    val expected = if (category == "ocr") listOf("PP-OCRv6_small_det.onnx", "PP-OCRv6_small_rec.onnx", "ppocrv6_dict.txt") else listOf(OfflineModelManager.MODEL_NAME)
                    val problem = when {
                        category != "ocr" && files.size != 1 -> "目录中有多个 GGUF，请只保留一个要使用的模型"
                        category == "ocr" && files.map { it.name }.toSet() != expected.toSet() -> "OCR 需要 PP-OCRv6_small_det.onnx、PP-OCRv6_small_rec.onnx 和 ppocrv6_dict.txt 三个配套文件"
                        else -> null
                    }
                    val same = problem == null && files.indices.all { i ->
                        val target = File(ModelStorage.directory(context, category), if (category == "ocr") files[i].name else expected.single())
                        target.isFile && target.length() == files[i].length() && digest(target) == hashes[i]
                    }
                    val candidate = CustomModelCandidate(category, files, hashes, problem)
                    if (!same && candidate.signature !in seen) found += candidate
                } catch (_: Exception) { /* A download being replaced will be checked next time. */ }
            }
            pending.value = found
        }
    } }
    private fun checkIdle() {
        check(!container.offlineModels.state.value.downloading && container.ocrModels.state.value.packs.values.none { it.downloading }) { "请等待当前模型下载结束，再重新打开应用检测" }
    }

    private suspend fun validateAndInstall(staged: File, category: String, label: String) {
        // Release resident weights before the separate validation process allocates RAM.
        ModelResidency.use("自定义模型检测", {}) { checkCustomModel(context, staged, category) }
        File(staged, ".custom").writeText(label)
        when(category) {
            "translation" -> container.offlineModels.installCustom(staged)
            else -> container.ocrModels.installCustom(staged)
        }
    }

    suspend fun useDownload(uri: android.net.Uri, label: String, category: String) = withContext(Dispatchers.IO) {
        require(category == "translation")
        gate.withLock {
            checkIdle()
            val staged = File(ModelStorage.root(context), ".download-${java.util.UUID.randomUUID()}")
            try {
                check(staged.mkdirs())
                val name = OfflineModelManager.MODEL_NAME
                requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                    File(staged, name).outputStream().use { input.copyTo(it) }
                }
                validateAndInstall(staged, category, label)
            } finally { staged.deleteRecursively() }
        }
    }

    fun decline() { pending.value.forEach { seen += it.signature }; pending.value = emptyList() }
    fun accept() {
        val candidates = pending.value
        if (candidates.isEmpty() || progress.value != null) return
        candidates.forEach { seen += it.signature }
        pending.value = emptyList()
        progress.value = "正在准备检测…"
        scope.launch { gate.withLock {
            val reports = mutableListOf<String>()
            try {
                for (candidate in candidates) {
                    val staged = File(ModelStorage.root(context), ".custom-${candidate.category}-${java.util.UUID.randomUUID()}")
                    try {
                        candidate.problem?.let { error(it) }
                        checkIdle()
                        staged.mkdirs()
                        progress.value = "正在复制 ${candidate.label}…"
                        candidate.files.forEachIndexed { i, file ->
                            val targetName = when(candidate.category) { "translation" -> OfflineModelManager.MODEL_NAME; else -> file.name }
                            val target = File(staged, targetName)
                            file.copyTo(target)
                            check(modelDigest(target) == candidate.hashes[i]) { "文件正在变化，请等待下载完成后重试" }
                        }
                        progress.value = "正在检测 ${candidate.label}…"
                        validateAndInstall(staged, candidate.category, candidate.label)
                        reports += "${candidate.label} 加载成功"
                    } catch (e: Exception) {
                        reports += "${candidate.label} 加载失败：${e.message ?: "模型不兼容"}。原模型已保留。"
                        seen.remove(candidate.signature)
                    } finally { staged.deleteRecursively() }
                }
                result.value = reports.joinToString("\n\n")
            } finally { progress.value = null }
        } }
    }
}
