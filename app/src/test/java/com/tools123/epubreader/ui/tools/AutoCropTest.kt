package com.tools123.epubreader.ui.tools

import org.junit.Assert.*
import org.junit.Test

class AutoCropTest {
    @Test fun contentDetectorHandlesGradientAndIsolatedNoise() {
        val w = 200; val h = 240
        val p = IntArray(w * h) { i ->
            val c = 210 + (i / w) * 35 / h
            (0xff000000.toInt() or (c shl 16) or (c shl 8) or c)
        }
        // A faint frame and a compression speck should not pin the content box.
        for (x in 0 until w) p[2 * w + x] = 0xff999999.toInt()
        for (x in 0 until w) p[(h - 3) * w + x] = 0xff999999.toInt()
        for (y in 0 until h) { p[y * w + 2] = 0xff999999.toInt(); p[y * w + w - 3] = 0xff999999.toInt() }
        p[12 * w + 7] = 0xff000000.toInt()
        for (y in 55..180 step 22) for (yy in y..y + 5) for (x in 40..160) p[yy * w + x] = 0xff222222.toInt()
        val bounds = adaptiveContentCrop(p, w, h)
        assertTrue(bounds.contentToString(), bounds[0] in 30..40 && bounds[1] in 45..55)
        assertTrue(bounds.contentToString(), bounds[2] in 160..175 && bounds[3] in 170..190)
    }
    @Test fun contentDetectorPreservesBlankAndFullTexture() {
        val full = intArrayOf(0, 0, 100, 100)
        assertArrayEquals(full, adaptiveContentCrop(IntArray(10000) { -1 }, 100, 100))
        val texture = IntArray(10000) { if ((it / 100 + it % 100) % 2 == 0) -1 else 0xff000000.toInt() }
        assertArrayEquals(full, adaptiveContentCrop(texture, 100, 100))
    }
    @Test fun contentDetectorHandlesInvertedDocument() {
        val p = IntArray(10000) { 0xff111111.toInt() }
        for (y in 25 until 75) for (x in 20 until 80) p[y * 100 + x] = -1
        val b = adaptiveContentCrop(p, 100, 100)
        assertTrue(b.contentToString(), b[0] in 10..20 && b[1] in 15..25 && b[2] >= 80 && b[3] >= 75)
    }
    @Test fun trimsWhiteBorderWithSafetyMargin() {
        val p = IntArray(10000) { -1 }
        for (y in 20 until 80) for (x in 15 until 85) p[y * 100 + x] = 0xff101010.toInt()
        assertArrayEquals(intArrayOf(12, 17, 88, 83), uniformBorderCrop(p, 100, 100))
    }
    @Test fun blankImageAndEdgeToEdgePhotoStayIntact() {
        assertArrayEquals(intArrayOf(0, 0, 100, 100), uniformBorderCrop(IntArray(10000) { -1 }, 100, 100))
        val texture = IntArray(10000) { if ((it / 100 + it % 100) % 2 == 0) -1 else 0xff000000.toInt() }
        assertArrayEquals(intArrayOf(0, 0, 100, 100), uniformBorderCrop(texture, 100, 100))
    }
    @Test fun preservesSinglePixelTextNearEdge() {
        val p = IntArray(10000) { -1 }
        p[2 * 100 + 50] = 0xff000000.toInt()
        p[75 * 100 + 50] = 0xff000000.toInt()
        assertEquals(0, uniformBorderCrop(p, 100, 100)[1])
    }
    @Test fun toleratesSmallCompressionNoise() {
        val p = IntArray(10000) { if (it % 2 == 0) -1 else 0xfff8f8f8.toInt() }
        for (y in 20 until 80) for (x in 20 until 80) p[y * 100 + x] = 0xff111111.toInt()
        assertArrayEquals(intArrayOf(17, 17, 83, 83), uniformBorderCrop(p, 100, 100))
    }
    @Test fun frameMatchesImageAndExportAfterFit() {
        val bounds = intArrayOf(100, 50, 800, 170)
        val frame = fittedCrop(900, 1200, 900, 220, bounds)
        val export = cropPixels(900f, 1200f, 900, 220, 1f, 0f, 0f, frame)
        assertEquals(100f, export[0].toFloat(), 1f)
        assertEquals(50f, export[1].toFloat(), 1f)
        assertEquals(700f, export[2].toFloat(), 1f)
        assertEquals(120f, export[3].toFloat(), 1f)
    }
}
