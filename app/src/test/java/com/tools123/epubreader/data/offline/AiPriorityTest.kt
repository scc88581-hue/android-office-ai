package com.tools123.epubreader.data.offline

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiPriorityTest {
    @Test fun batteryPausesLocalAndParallelWorkAndHonorsManualStop() = runTest {
        val scheduler = AiPriorityScheduler()
        val starts = IntArray(4)
        fun start(i: Int, online: Boolean) = launch {
            scheduler.background("$i", {}, parallel = online) {
                starts[i]++
                awaitCancellation()
            }
        }
        val local = start(0, false)
        val online = start(1, true)
        val manual = start(2, true)
        runCurrent()
        scheduler.powerBlocked.value = true
        runCurrent()
        val queued = start(3, true)
        manual.cancelAndJoin()
        runCurrent()
        assertArrayEquals(intArrayOf(1, 1, 1, 0), starts)
        scheduler.powerBlocked.value = false
        runCurrent()
        assertArrayEquals(intArrayOf(2, 2, 1, 1), starts)
        listOf(local, online, queued).forEach { it.cancelAndJoin() }
    }

    @Test fun foregroundPreemptsAndBackgroundRestartsFromItsCheckpoint() = runTest {
        var notices = 0
        val scheduler = AiPriorityScheduler { notices++ }
        val phases = mutableListOf<BackgroundPhase>()
        var attempts = 0
        var checkpoint = 0
        val background = async {
            scheduler.background("book", phases::add) {
                attempts++
                scheduler.inference { // nested inference retains background priority
                    assertFalse(scheduler.foreground.value)
                    if (checkpoint == 0) checkpoint = 1
                    delay(5000)
                    checkpoint = 2
                }
            }
        }
        runCurrent()
        val foreground = async { scheduler.inference { delay(1000) } }
        runCurrent()
        assertEquals(1, checkpoint)
        assertTrue(phases.contains(BackgroundPhase.FOREGROUND_PAUSED))
        assertEquals(1, notices)
        advanceTimeBy(1000); runCurrent()
        foreground.await()
        assertEquals(2, attempts)
        advanceUntilIdle(); background.await()
        assertEquals(2, checkpoint)
    }

    @Test fun manualCancellationWhileAutoPausedNeverRestarts() = runTest {
        val scheduler = AiPriorityScheduler()
        scheduler.hold("browser", true)
        var ran = false
        val background = launch { scheduler.background("book", {}) { ran = true } }
        runCurrent(); background.cancelAndJoin()
        scheduler.hold("browser", false); advanceUntilIdle()
        assertFalse(ran)
    }

    @Test fun multipleForegroundOwnersAndNestedInferenceReleaseIndependently() = runTest {
        val scheduler = AiPriorityScheduler()
        scheduler.hold("browser", true)
        scheduler.hold("reader", true)
        val job = async { scheduler.background("task", {}) { 42 } }
        runCurrent()
        scheduler.hold("browser", false)
        scheduler.inference { scheduler.inference { assertTrue(scheduler.foreground.value) } }
        runCurrent(); assertFalse(job.isCompleted)
        scheduler.hold("reader", false); advanceUntilIdle()
        assertEquals(42, job.await())
        assertFalse(scheduler.foreground.value)
    }

    @Test fun backgroundTasksNeverRunConcurrently() = runTest {
        val scheduler = AiPriorityScheduler()
        val order = mutableListOf<Int>()
        val jobs = (1..3).map { i -> async { scheduler.background("$i", {}) {
            order.add(i); delay(100); order.add(i)
        } } }
        advanceUntilIdle(); jobs.awaitAll()
        assertEquals(listOf(1, 1, 2, 2, 3, 3), order)
    }
}
