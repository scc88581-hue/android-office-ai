package com.tools123.epubreader.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A failed accelerator is not retried for every paragraph. User cancellation never starts CPU. */
internal class NpuRecovery {
    var disabled = false
        private set

    suspend fun <T> attempt(close: () -> Unit, failed: (Exception) -> Unit, block: suspend () -> T): T? {
        if (disabled) return null
        return try { block() }
        catch (e: Exception) {
            close()
            currentCoroutineContext().ensureActive()
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            disabled = true
            failed(e)
            null
        }
    }
}

internal fun supportsGenieX(soc: String, abis: List<String>) =
    soc.equals("SM8950", ignoreCase = true) && "arm64-v8a" in abis
