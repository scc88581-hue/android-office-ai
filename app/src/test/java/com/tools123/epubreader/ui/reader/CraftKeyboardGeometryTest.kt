package com.tools123.epubreader.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class CraftKeyboardGeometryTest {
    @Test fun keyboardResizeKeepsTheBreakpointHeightDuringOpeningAndClosing() {
        val closed = craftKeyboardGeometry(920, 64, 832, 24, 0)
        assertEquals(CraftKeyboardGeometry(0, 832), closed)
        // Compose may resize the WebView before or after an animated inset is delivered.
        assertEquals(CraftKeyboardGeometry(276, 832), craftKeyboardGeometry(920, 64, 832, 24, 300))
        assertEquals(CraftKeyboardGeometry(116, 832), craftKeyboardGeometry(920, 64, 672, 24, 300))
        assertEquals(closed, craftKeyboardGeometry(920, 64, 556, 24, 300))
        assertEquals(closed, craftKeyboardGeometry(920, 64, 556, 24, 0))
    }

    @Test fun windowAndToolbarResizesStillChangeTheBreakpointHeight() {
        assertEquals(CraftKeyboardGeometry(0, 432), craftKeyboardGeometry(520, 64, 156, 24, 300))
        assertEquals(CraftKeyboardGeometry(0, 472), craftKeyboardGeometry(520, 24, 196, 24, 300))
    }
}
