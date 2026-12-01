package com.tools123.epubreader.data.offline

import org.junit.Assert.*
import org.junit.Test

class AiDownloadsTest {
    @Test fun another_open_prompt_does_not_consume_an_unshown_capability_prompt() {
        AiDownloads.pending.value = null
        AiDownloads.offer("blocking-prompt", "1 MB", again = true) { fail("Must not download") }
        AiDownloads.offer("deferred-prompt", "2 MB") { fail("Must not download") }
        assertEquals("blocking-prompt", AiDownloads.pending.value?.key)
        AiDownloads.pending.value = null
        AiDownloads.offer("deferred-prompt", "2 MB") { fail("Must not download") }
        assertEquals("deferred-prompt", AiDownloads.pending.value?.key)
        AiDownloads.pending.value = null
    }

    @Test fun repeatedCallsAfterDismissalDoNotPromptAgain() {
        val key = "repeat-test"
        AiDownloads.pending.value = null
        AiDownloads.offer(key, "100 MB", again = true) { fail("Must not download") }
        assertNotNull(AiDownloads.pending.value)
        AiDownloads.pending.value = null
        repeat(5) {
            try { AiDownloads.requireDownload(key, "100 MB") { fail("Must not download") } }
            catch (_: IllegalStateException) { }
            assertNull(AiDownloads.pending.value)
        }
        AiDownloads.offer(key, "100 MB", again = true) { fail("Must not download") }
        assertNotNull(AiDownloads.pending.value)
        AiDownloads.pending.value = null
    }
    @Test fun requestingCapabilityDoesNotStartDownload() {
        AiDownloads.pending.value = null
        var started = false
        try {
            AiDownloads.requireDownload("test", "100 MB") { started = true }
            fail("Missing capability must stop the operation")
        } catch (_: IllegalStateException) { }
        assertFalse(started)
        assertEquals("100 MB", AiDownloads.pending.value?.size)
        AiDownloads.pending.value = null
        assertFalse(started)
    }
}
