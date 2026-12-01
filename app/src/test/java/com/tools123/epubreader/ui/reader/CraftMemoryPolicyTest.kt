package com.tools123.epubreader.ui.reader

import org.junit.Assert.*
import org.junit.Test

class CraftMemoryPolicyTest {
    private val gib = 1024L * 1024 * 1024
    @Test fun budgetsMissingEnginesAndKeepsSystemHeadroom() {
        assertFalse(CraftMemoryPolicy.canKeepFour(2 * gib, 12 * gib, gib / 4, false, false, true, 0))
        assertTrue(CraftMemoryPolicy.canKeepFour(3 * gib, 12 * gib, gib / 4, false, false, true, 0))
        assertTrue(CraftMemoryPolicy.canKeepFour(2 * gib, 12 * gib, gib / 4, false, false, true, 4))
        assertFalse(CraftMemoryPolicy.canKeepFour(gib, 12 * gib, gib / 4, false, false, true, 4))
    }
    @Test fun neverPreloadsFourUnderPressureOrOnConstrainedDevices() {
        assertFalse(CraftMemoryPolicy.canKeepFour(8 * gib, 12 * gib, gib / 4, true, false, true, 0))
        assertFalse(CraftMemoryPolicy.canKeepFour(8 * gib, 12 * gib, gib / 4, false, true, true, 0))
        assertFalse(CraftMemoryPolicy.canKeepFour(8 * gib, 12 * gib, gib / 4, false, false, false, 0))
    }
    @Test fun honorsSystemThresholdAndExactBudgetBoundary() {
        assertEquals(2 * gib, CraftMemoryPolicy.reserve(8 * gib, gib))
        assertTrue(CraftMemoryPolicy.canKeepFour(3 * gib, 8 * gib, gib, false, false, true, 0))
        assertFalse(CraftMemoryPolicy.canKeepFour(3 * gib - 1, 8 * gib, gib, false, false, true, 0))
    }
}
