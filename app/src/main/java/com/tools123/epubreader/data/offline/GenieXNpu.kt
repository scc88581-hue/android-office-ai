package com.tools123.epubreader.data.offline

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import kotlinx.coroutines.*

/** ModelResidency serializes callers. The vendor runtime never enters the app's address space. */
internal class GenieXNpu(context: Context, private val capability: String, private val contextTokens: Int) {
    private val app = context.applicationContext
    private val recovery = NpuRecovery()
    private var process: Process? = null
    private var input: DataInputStream? = null
    private var output: DataOutputStream? = null
    private var loadedPath: String? = null
    private val supported get() = supportsGenieX(Build.SOC_MODEL, Build.SUPPORTED_ABIS.toList())
    val canAttempt get() = supported && !recovery.disabled

    suspend fun prepare(model: File): Boolean {
        if (!supported) return false
        return recovery.attempt(::close, ::failed) { ensureLoaded(model); true } ?: false
    }

    suspend fun generate(model: File, messages: List<ChatMessage>, maxTokens: Int, onPartial: suspend (String) -> Unit): String? {
        if (!supported) return null
        var callbackFailure: Throwable? = null
        val result = recovery.attempt(::close, ::failed) {
            ensureLoaded(model)
            withTimeout(180_000) {
                exchange {
                    val writer = requireNotNull(output)
                    writer.writeByte('G'.code)
                    writer.writeByte(if (capability == "推理") 1 else 0)
                    writer.writeInt(maxTokens.coerceIn(1, 8192))
                    writer.writeInt(messages.size)
                    messages.forEach { writer.string(it.role); writer.string(it.text) }
                    writer.flush()
                    val bytes = ByteArrayOutputStream()
                    val speed = currentCoroutineContext()[TranslationSpeed]
                    var firstToken = 0L
                    var lastSample = 0L
                    var tokens = 0
                    fun updateSpeed(final: Boolean) {
                        if (speed == null) return
                        val now = System.nanoTime()
                        if (!final && ++tokens == 1) firstToken = now
                        if (tokens > 1 && (final || now - lastSample >= 500_000_000L)) {
                            speed.report((tokens - 1) * 1e9 / (now - firstToken))
                            lastSample = now
                        }
                    }
                    var answer: String? = null
                    while (answer == null) {
                        currentCoroutineContext().ensureActive()
                        val (kind, value) = readFrame()
                        when (kind) {
                            'T' -> {
                                updateSpeed(false)
                                bytes.write(value)
                                check(bytes.size() <= MAX_FRAME) { "NPU response too large" }
                                try { onPartial(bytes.toString("UTF-8")) }
                                catch (e: Throwable) { callbackFailure = e; throw e }
                            }
                            'D' -> answer = value.toString(Charsets.UTF_8).also { check(it.isNotBlank()) { "Empty NPU response" } }
                            'E' -> error(value.toString(Charsets.UTF_8))
                            else -> error("Unexpected NPU frame: $kind")
                        }
                    }
                    updateSpeed(true)
                    Log.i(TAG, "$capability completed backend=HTP0")
                    answer
                }
            }
        }
        callbackFailure?.let { throw it }
        // A CPU retry publishes a new cumulative result, never appends to the failed NPU output.
        if (result == null) onPartial("")
        return result
    }

    private suspend fun ensureLoaded(model: File) {
        if (process?.isAlive == true && loadedPath == model.absolutePath) return
        close()
        val runtime = withContext(Dispatchers.IO) { unpack() }
        val executable = File(app.applicationInfo.nativeLibraryDir, "libgeniex_worker.so")
        check(executable.isFile) { "NPU worker missing for this ABI" }
        val worker = ProcessBuilder(executable.absolutePath, model.absolutePath, contextTokens.toString())
            .directory(runtime).apply {
                environment()["LD_LIBRARY_PATH"] = runtime.absolutePath
                environment()["ADSP_LIBRARY_PATH"] = runtime.absolutePath
                environment()["NO_COLOR"] = "1"
                // Keep diagnostics out of the protocol, bounded by each new worker launch.
                redirectError(File(app.cacheDir, "geniex-$capability.log"))
            }.start()
        process = worker
        input = DataInputStream(worker.inputStream.buffered())
        output = DataOutputStream(worker.outputStream.buffered())
        withTimeout(45_000) {
            exchange {
                val (kind, value) = readFrame()
                check(kind == 'R') { value.toString(Charsets.UTF_8).ifBlank { "NPU load failed" } }
            }
        }
        loadedPath = model.absolutePath
        ModelResidency.markLoaded(capability)
        Log.i(TAG, "$capability ready backend=HTP0")
    }

    /** Destroying the child unblocks pipe reads even during native prefill or a driver hang. */
    private suspend fun <T> exchange(block: suspend () -> T): T = coroutineScope {
        val worker = requireNotNull(process)
        val completed = AtomicBoolean(false)
        val watcher = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { if (!completed.get()) worker.destroyForcibly() }
        }
        try { withContext(Dispatchers.IO) { block() }.also { completed.set(true) } }
        finally { withContext(NonCancellable) { watcher.cancelAndJoin() } }
    }

    private fun readFrame(): Pair<Char, ByteArray> {
        val reader = requireNotNull(input)
        val kind = reader.readUnsignedByte().toChar()
        val length = reader.readInt()
        check(length in 0..MAX_FRAME) { "Invalid NPU frame length" }
        val bytes = ByteArray(length)
        reader.readFully(bytes)
        return kind to bytes
    }

    private fun DataOutputStream.string(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_FRAME)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun unpack(): File {
        val runtime = File(app.filesDir, "geniex-0.10.0-3a40def4")
        val ready = File(runtime, ".ready")
        if (ready.isFile) return runtime
        runtime.mkdirs()
        ZipInputStream(app.assets.open("npu/runtime.zip").buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                check(!entry.isDirectory && entry.name.matches(Regex("lib[A-Za-z0-9_.-]+\\.so")))
                val target = File(runtime, entry.name)
                target.delete() // An interrupted prior extraction is never marked ready.
                target.outputStream().use { zip.copyTo(it) }
                check(target.setWritable(false, false))
            }
        }
        ready.writeText("0.10.0")
        return runtime
    }

    fun close() {
        process?.let { worker ->
            worker.destroyForcibly()
            // Reap before a CPU model is allocated; never overlap two full model allocations.
            worker.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
        }
        runCatching { input?.close() }
        runCatching { output?.close() }
        process = null; input = null; output = null; loadedPath = null
    }

    private fun failed(error: Exception) {
        Log.w(TAG, "$capability NPU unavailable; using CPU for this session (${error.javaClass.simpleName}: ${error.message?.take(180)})")
    }

    companion object {
        private const val TAG = "GenieXNpu"
        private const val MAX_FRAME = 1024 * 1024
    }
}
