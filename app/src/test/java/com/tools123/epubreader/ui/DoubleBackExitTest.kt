package com.tools123.epubreader.ui

import org.junit.Assert.*
import org.junit.Test

class DoubleBackExitTest {
    @Test fun requiresTwoPressesWithinTwoSeconds() {
        val gate = DoubleBackExit()
        assertFalse(gate.press(0))
        assertTrue(gate.press(1000))
        assertFalse(gate.press(1500))
        assertFalse(gate.press(4000))
        assertTrue(gate.press(4100))
    }

    @Test fun leavingFilesCancelsPendingExit() {
        val gate = DoubleBackExit()
        assertFalse(gate.press(100))
        gate.reset()
        assertFalse(gate.press(200))
        assertTrue(gate.press(300))
    }
}
