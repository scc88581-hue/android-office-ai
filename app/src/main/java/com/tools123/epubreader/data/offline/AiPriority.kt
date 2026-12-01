package com.tools123.epubreader.data.offline

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

enum class BackgroundPhase { QUEUED, RUNNING, FOREGROUND_PAUSED }

/** Foreground inference preempts background work; callers keep checkpoints between retries. */
class AiPriorityScheduler(private val onPaused: () -> Unit = {}) {
    private class Execution(val background: Boolean) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Execution>
    }
    private class ForegroundPause : CancellationException("前台 AI 使用中")
    private val serial = Mutex()
    private val lock = Any()
    private val owners = mutableSetOf<String>()
    private val backgrounds = mutableSetOf<String>()
    private val sequence = AtomicLong()
    private val _foreground = MutableStateFlow(false)
    val foreground = _foreground.asStateFlow()

    fun hold(owner: String, active: Boolean) {
        val notify = synchronized(lock) {
            val before = owners.isNotEmpty()
            if (active) owners.add(owner) else owners.remove(owner)
            _foreground.value = owners.isNotEmpty()
            !before && _foreground.value && backgrounds.isNotEmpty()
        }
        if (notify) onPaused()
    }

    suspend fun <T> inference(block: suspend () -> T): T {
        // A background task and nested foreground operations must not preempt themselves.
        if (currentCoroutineContext()[Execution] != null) return block()
        val id = "inference:${sequence.incrementAndGet()}"
        hold(id, true)
        return try { withContext(Execution(false)) { block() } } finally { hold(id, false) }
    }

    private class PowerPause : CancellationException("电量低已暂停")
    val powerBlocked = MutableStateFlow(false)

    suspend fun managesBackgroundPower() = currentCoroutineContext()[Execution]?.background == true

    suspend fun <T> background(
        id: String, phase: (BackgroundPhase) -> Unit, parallel: Boolean = false, block: suspend () -> T,
    ): T {
        if (parallel) return withPower(phase) {
            withContext(Execution(true)) {
                phase(BackgroundPhase.RUNNING)
                block()
            }
        }
        phase(if (_foreground.value) BackgroundPhase.FOREGROUND_PAUSED else BackgroundPhase.QUEUED)
        return serial.withLock { withPower(phase) { localBackground(id, phase, block) } }
    }

    private suspend fun <T> withPower(phase: (BackgroundPhase) -> Unit, block: suspend () -> T): T {
        while (true) {
            if (powerBlocked.value) phase(BackgroundPhase.QUEUED)
            powerBlocked.first { !it }
            try {
                return coroutineScope {
                    val work = async(start = CoroutineStart.LAZY) { block() }
                    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                        powerBlocked.first { it }
                        work.cancel(PowerPause())
                    }
                    try {
                        work.start()
                        work.await()
                    } finally { watcher.cancel() }
                }
            } catch (pause: PowerPause) {
                currentCoroutineContext().ensureActive()
                phase(BackgroundPhase.QUEUED)
            }
        }
    }

    private suspend fun <T> localBackground(id: String, phase: (BackgroundPhase) -> Unit, block: suspend () -> T): T {
        synchronized(lock) { backgrounds.add(id) }
        phase(if (_foreground.value) BackgroundPhase.FOREGROUND_PAUSED else BackgroundPhase.QUEUED)
        try {
            while (true) {
                if (_foreground.value) phase(BackgroundPhase.FOREGROUND_PAUSED)
                _foreground.first { !it }
                currentCoroutineContext().ensureActive()
                try {
                    return coroutineScope {
                        val work = async(Execution(true), start = CoroutineStart.LAZY) { block() }
                        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                            _foreground.first { it }
                            work.cancel(ForegroundPause())
                        }
                        try {
                            phase(BackgroundPhase.RUNNING)
                            work.start()
                            work.await()
                        } finally { withContext(NonCancellable) { watcher.cancelAndJoin() } }
                    }
                } catch (cancel: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    if (cancel !is ForegroundPause) throw cancel
                    phase(BackgroundPhase.FOREGROUND_PAUSED)
                }
            }
        } finally { synchronized(lock) { backgrounds.remove(id) } }
    }
}

object AiPriority {
    val scheduler = AiPriorityScheduler { AiPolicy.notice("后台任务已暂停") }
}
