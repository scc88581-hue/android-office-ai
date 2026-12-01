package com.tools123.epubreader.data.offline

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes inference and model switches so native handles cannot be released during use. */
object ModelResidency {
    private val gate = Mutex()
    private var release: (() -> Unit)? = null
    private val _loaded = MutableStateFlow<String?>(null)
    val loaded = _loaded.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    suspend fun <T> use(name: String, close: () -> Unit, block: suspend () -> T): T = AiPolicy.protect { gate.withLock {
        withContext(Dispatchers.IO) {
            _busy.value = true
            try {
                if (_loaded.value != name) {
                    release?.invoke()
                    release = null
                    _loaded.value = null
                }
                release = close
                block()
            } catch (e: Throwable) {
                if (e !is CancellationException || _loaded.value != name) {
                    close()
                    release = null
                    _loaded.value = null
                }
                throw e
            } finally { _busy.value = false }
        }
    }
    }
    fun markLoaded(name: String) { _loaded.value = name }
    suspend fun unload(name: String) = withReleased(name) { Unit }

    suspend fun <T> withReleased(name: String, action: suspend () -> T): T = gate.withLock {
        withContext(Dispatchers.IO) {
            if (_loaded.value == name) {
                release?.invoke()
                release = null
                _loaded.value = null
            }
            action()
        }
    }
}
