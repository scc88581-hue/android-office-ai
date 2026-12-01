package com.tools123.epubreader.data.pdf

import com.tools123.epubreader.net.DocumentTasks.Reply
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PdfReadThrottleTest {
    @Test fun concurrentReadsShareOnePace() = runTest {
        val throttle = PdfReadThrottle { testScheduler.currentTime }
        val starts = mutableListOf<Long>()
        List(12) { async { throttle.read { starts += testScheduler.currentTime; Reply(200, "", null) } } }.awaitAll()
        assertEquals(12, starts.size)
        assertTrue(starts.zipWithNext().all { (a,b) -> b - a >= 300 })
    }

    @Test fun retriesAfterSpecifiedDelayAndPreservesResponse() = runTest {
        val throttle = PdfReadThrottle { testScheduler.currentTime }
        var calls = 0
        val reply = throttle.read { if (++calls == 1) Reply(429,"","3") else Reply(200,"page",null) }
        assertEquals("page", reply.text)
        assertEquals(3000L, testScheduler.currentTime)
    }

    @Test fun persistentRateLimitStopsAndCancellationInterruptsWait() = runTest {
        val throttle = PdfReadThrottle { testScheduler.currentTime }
        var calls = 0
        assertEquals(429, throttle.read { calls++; Reply(429,"",null) }.code)
        assertEquals(4, calls)
        val pending = launch { throttle.read { calls++; Reply(200,"",null) } }
        testScheduler.runCurrent()
        pending.cancel()
        pending.join()
        assertEquals(4, calls)
    }

    @Test fun longRetryAfterReturnsImmediatelyAndBlocksOtherReads() = runTest {
        val throttle = PdfReadThrottle { testScheduler.currentTime }
        var calls = 0
        repeat(2) { assertEquals(429, throttle.read { calls++; Reply(429,"","60") }.code) }
        assertEquals(1, calls)
        assertEquals(0L, testScheduler.currentTime)
    }
}
