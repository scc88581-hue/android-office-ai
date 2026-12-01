package com.tools123.epubreader.data.offline

import java.io.EOFException
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class NpuRecoveryTest {
    @Test fun only_the_verified_soc_and_abi_are_enabled() {
        assertTrue(supportsGenieX("SM8950", listOf("arm64-v8a")))
        assertFalse(supportsGenieX("SM8850", listOf("arm64-v8a")))
        assertFalse(supportsGenieX("SM8150", listOf("arm64-v8a", "armeabi-v7a", "armeabi")))
        assertFalse(supportsGenieX("SM8950", listOf("x86_64")))
    }

    @Test fun process_death_closes_before_cpu_and_disables_further_attempts() = runTest {
        val policy = NpuRecovery()
        val events = mutableListOf<String>()
        val answer = policy.attempt({ events += "closed" }, { events += "failed" }) {
            events += "npu"
            throw EOFException("native crash")
        } ?: "cpu".also { events += it }
        assertEquals("cpu", answer)
        assertEquals(listOf("npu", "closed", "failed", "cpu"), events)
        assertTrue(policy.disabled)
        assertNull(policy.attempt({}, {}) { error("must not retry") })
    }

    @Test fun user_cancellation_propagates_without_cpu_or_disabling_npu() = runTest {
        val policy = NpuRecovery()
        var closed = false
        try {
            policy.attempt({ closed = true }, { fail("must not fall back") }) {
                throw CancellationException("user left")
            }
            fail("Cancellation must escape")
        } catch (_: CancellationException) { }
        assertTrue(closed)
        assertFalse(policy.disabled)
    }

    @Test fun worker_timeout_allows_cpu_but_parent_timeout_does_not() = runTest {
        val policy = NpuRecovery()
        assertNull(policy.attempt({}, {}) { withTimeout(10) { delay(100); "npu" } })
        assertTrue(policy.disabled)
        val parentPolicy = NpuRecovery()
        try {
            withTimeout(10) {
                parentPolicy.attempt({}, { fail("parent cancelled") }) { delay(100); "npu" }
            }
            fail("Parent timeout must escape")
        } catch (_: TimeoutCancellationException) { }
        assertFalse(parentPolicy.disabled)
    }

    @Test fun successful_requests_keep_the_worker_available() = runTest {
        val policy = NpuRecovery()
        repeat(2) {
            assertEquals("npu", policy.attempt({ fail("successful worker closed") }, { fail("no failure") }) { "npu" })
        }
        assertFalse(policy.disabled)
    }
}
