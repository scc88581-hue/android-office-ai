package com.tools123.epubreader.net

import org.junit.Assert.*
import org.junit.Test

class BrowserLoopGuardTest {
    @Test fun stopsRepeatedRoundTrips() {
        val guard = BrowserLoopGuard()
        repeat(2) {
            assertNull(guard.before("page A", "follow", "2"))
            assertNull(guard.before("page B", "back", ""))
        }
        assertNotNull(guard.before("page A", "follow", "2"))
    }

    @Test fun scrollingThroughDifferentPositionsCanContinue() {
        val guard = BrowserLoopGuard()
        repeat(12) { assertNull(guard.before("scroll position $it", "scroll", "down")) }
    }

    @Test fun successfulActionResetsFailureCount() {
        val guard = BrowserLoopGuard()
        for (success in listOf(false, false, true, false, false)) assertNull(guard.after(success))
        assertNotNull(guard.after(false))
    }
}
