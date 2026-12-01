package com.tools123.epubreader.ui.tools

import org.junit.Assert.*
import org.junit.Test

class CropEffectsTest {
    private fun apply(matrix: FloatArray, rgb: FloatArray): FloatArray = FloatArray(3) { row ->
        (matrix[row * 5 + 4] + (0..2).sumOf { col -> (matrix[row * 5 + col] * rgb[col]).toDouble() }.toFloat()).coerceIn(0f, 255f)
    }
    @Test fun neutralSettingsPreserveOriginalColors() {
        val rgb = floatArrayOf(24f, 139f, 220f)
        assertArrayEquals(rgb, apply(cropColorMatrix(CropFilter.COLOR, 0f, 1f), rgb), 0.01f)
    }
    @Test fun grayRemovesColorAndInvertMakesDarkBackgroundWhite() {
        val gray = apply(cropColorMatrix(CropFilter.GRAY, 0f, 1f), floatArrayOf(100f, 60f, 20f))
        assertEquals(gray[0], gray[1], 0.01f)
        assertEquals(gray[1], gray[2], 0.01f)
        assertArrayEquals(floatArrayOf(255f, 255f, 255f), apply(cropColorMatrix(CropFilter.INVERT, 0f, 1f), floatArrayOf(0f, 0f, 0f)), 0.01f)
    }
    @Test fun contrastSeparatesTextAndBackgroundWithoutChangingAlpha() {
        val matrix = cropColorMatrix(CropFilter.DOCUMENT, 0f, 1.6f)
        assertTrue(apply(matrix, floatArrayOf(80f, 80f, 80f))[0] < 80f)
        assertTrue(apply(matrix, floatArrayOf(180f, 180f, 180f))[0] > 180f)
        assertEquals(1f, matrix[18], 0f)
    }
}
