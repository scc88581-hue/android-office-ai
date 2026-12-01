package com.tools123.epubreader.data.offline

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ModelResidencyTest {
    @Test fun cancelled_waiter_never_switches_the_active_model() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var switched = false
        val first = launch { ModelResidency.use("held", {}) { ModelResidency.markLoaded("held"); started.complete(Unit); finish.await() } }
        started.await()
        val waiting = launch { ModelResidency.use("cancelled", {}) { switched = true } }
        yield()
        waiting.cancelAndJoin()
        finish.complete(Unit)
        first.join()
        assertFalse(switched)
        assertEquals("held", ModelResidency.loaded.value)
        ModelResidency.unload("held")
    }

    @Test fun retains_model_until_switch_or_manual_unload() = runBlocking {
        var releasedA = 0; var releasedB = 0
        ModelResidency.use("testA", { releasedA++ }) { ModelResidency.markLoaded("testA") }
        ModelResidency.use("testA", { releasedA++ }) { assertEquals(0, releasedA) }
        assertEquals("testA", ModelResidency.loaded.value)
        ModelResidency.use("testB", { releasedB++ }) { assertEquals(1, releasedA); ModelResidency.markLoaded("testB") }
        assertEquals(0, releasedB)
        ModelResidency.unload("testA")
        assertEquals("testB", ModelResidency.loaded.value)
        ModelResidency.unload("testB")
        assertEquals(1, releasedB)
        assertNull(ModelResidency.loaded.value)
    }
    @Test fun unloading_waits_for_inference_to_finish() = runBlocking {
        val started = CompletableDeferred<Unit>(); val finish = CompletableDeferred<Unit>()
        var released = false
        val generation = launch {
            ModelResidency.use("testBusy", { released = true }) { ModelResidency.markLoaded("testBusy"); started.complete(Unit); finish.await() }
        }
        started.await()
        val unload = launch { ModelResidency.unload("testBusy") }
        yield()
        assertFalse(released)
        finish.complete(Unit)
        generation.join(); unload.join()
        assertTrue(released)
    }
    @Test fun stopping_generation_keeps_model_loaded() = runBlocking {
        val started = CompletableDeferred<Unit>(); var released = false
        val generation = launch {
            ModelResidency.use("testCancel", { released = true }) { ModelResidency.markLoaded("testCancel"); started.complete(Unit); awaitCancellation() }
        }
        started.await(); generation.cancelAndJoin()
        assertFalse(released)
        assertEquals("testCancel", ModelResidency.loaded.value)
        ModelResidency.unload("testCancel")
        assertTrue(released)
    }
}
