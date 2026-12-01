package com.tools123.epubreader.data.offline

import android.app.Service
import android.content.*
import android.os.*
import java.io.File
import kotlinx.coroutines.*

/** Native failures are confined to this process; the active model is never overwritten by a failed check. */
class ModelCheckService : Service() {
    private val worker = HandlerThread("model-check").apply { start() }
    private val messenger = Messenger(Handler(worker.looper) { message ->
        val reply = message.replyTo
        val result = runCatching {
            val dir = File(requireNotNull(message.data.getString("path")))
            if (message.data.getString("kind") == "ocr") {
                val engine = PpOcrEngine()
                try {
                    engine.validate(OcrSnapshot(File(dir, "PP-OCRv6_small_det.onnx"), File(dir, "PP-OCRv6_small_rec.onnx"),
                        OcrDict.characters(File(dir, "ppocrv6_dict.txt").readText()), emptyList()))
                } finally { engine.close() }
            } else {
                val file = dir.listFiles()!!.single { it.extension == "gguf" }
                require(file.inputStream().use { it.readNBytes(4).contentEquals(byteArrayOf(71, 71, 85, 70)) }) { "不是有效的 GGUF 模型" }
                check(NativeLlama.available) { "当前设备不支持推理引擎" }
                val handle = NativeLlama.nativeLoad(file.absolutePath, 4096, 4, 256)
                check(handle != 0L) { "模型格式不兼容或内存不足" }
                try {
                    val stats = LongArray(5)
                    val output = NativeLlama.nativeComplete(handle, "Hello", 8, 0.1f, 0.95f, 50, stats) {}
                    check(stats[2] > 0 && output.isNotBlank()) { "模型试运行未生成文本" }
                }
                finally { NativeLlama.nativeRelease(handle) }
            }
        }
        runCatching { reply.send(Message.obtain().apply { data = Bundle().apply {
            putBoolean("ok", result.isSuccess)
            putString("error", result.exceptionOrNull()?.message ?: "")
        } }) }
        true
    })
    override fun onBind(intent: Intent): IBinder = messenger.binder
    override fun onDestroy() { worker.quitSafely(); super.onDestroy(); Process.killProcess(Process.myPid()) }
}

suspend fun checkCustomModel(context: Context, directory: File, kind: String) = withContext(Dispatchers.Main) {
    val result = CompletableDeferred<Unit>()
    val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            runCatching {
                Messenger(binder).send(Message.obtain().apply {
                    data = Bundle().apply { putString("path", directory.absolutePath); putString("kind", kind) }
                    replyTo = Messenger(Handler(Looper.getMainLooper()) { reply ->
                        if (reply.data.getBoolean("ok")) result.complete(Unit)
                        else result.completeExceptionally(IllegalStateException(reply.data.getString("error")))
                        true
                    })
                })
            }.onFailure { result.completeExceptionally(it) }
        }
        override fun onServiceDisconnected(name: ComponentName) { result.completeExceptionally(IllegalStateException("模型检测进程退出，模型不兼容或内存不足")) }
        override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
        override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
    }
    check(context.bindService(Intent(context, ModelCheckService::class.java), connection, Context.BIND_AUTO_CREATE)) { "无法启动模型检测" }
    try { check(withTimeoutOrNull(120_000) { result.await(); true } == true) { "模型测试超时" } }
    finally { context.unbindService(connection) }
}
