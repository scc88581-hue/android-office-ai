package com.tools123.epubreader.data.offline

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** Requests only: network transfers start after explicit confirmation. */
object AiDownloads {
    data class Request(val key: String, val size: String, val download: suspend () -> Unit)
    val pending = MutableStateFlow<Request?>(null)
    val notice = MutableStateFlow<String?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val offered = mutableSetOf<String>()
    @Synchronized
    fun offer(key: String, size: String, again: Boolean = false, download: suspend () -> Unit) {
        if (pending.value != null) return
        val first = offered.add(key)
        if (first || again) pending.value = Request(key, size, download)
    }
    fun requireDownload(key: String, size: String, download: suspend () -> Unit): Nothing {
        offer(key, size, download = download)
        throw IllegalStateException("此功能需要 AI 能力扩展包；普通阅读不受影响。")
    }
    fun confirm() {
        val request = pending.value ?: return
        pending.value = null
        start(request.download)
    }
    fun start(download: suspend () -> Unit) {
        notice.value = "正在后台准备识别资源。"
        scope.launch { try { download() } catch (cancel: CancellationException) { throw cancel } catch (e: Exception) {
            notice.value = "识别资源下载未完成：" + e.message
        } }
    }
}
