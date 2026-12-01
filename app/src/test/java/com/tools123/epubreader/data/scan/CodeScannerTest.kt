package com.tools123.epubreader.data.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.oned.Code128Writer
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeScannerTest {
    @Test fun twoCodesKeepTheirOwnImagePositionsEvenWhenTextMatches() {
        val matrix = QRCodeWriter().encode("https://example.com", BarcodeFormat.QR_CODE, 220, 220)
        val width = 700
        val height = 350
        val pixels = IntArray(width * height) { -1 }
        for (left in listOf(30, 420)) for (y in 0 until 220) for (x in 0 until 220) {
            if (matrix[x, y]) pixels[(y + 60) * width + left + x] = -0x1000000
        }
        val hits = CodeScanner.read(pixels, width, height)
        assertEquals(2, hits.size)
        assertTrue(hits.any { it.centerX < 0.4f })
        assertTrue(hits.any { it.centerX > 0.6f })
        assertTrue(hits.all { it.centerY in 0.3f..0.7f })
    }

    private class Plane(val pixels: IntArray, val width: Int, val height: Int)

    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    private val hints = mapOf<EncodeHintType, Any>(EncodeHintType.CHARACTER_SET to "UTF-8")

    private fun qrMatrix(text: String): BitMatrix =
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)

    private fun draw(matrix: BitMatrix, scale: Int, margin: Int, offsetX: Int = 0, offsetY: Int = 0): Plane {
        val mw = matrix.width
        val mh = matrix.height
        val width = mw * scale + 2 * margin
        val height = mh * scale + 2 * margin
        val pixels = IntArray(width * height) { white }
        for (y in 0 until mh) {
            for (x in 0 until mw) {
                if (!matrix.get(x, y)) continue
                for (dy in 0 until scale) {
                    val row = (offsetY + margin + y * scale + dy) * width + offsetX + margin
                    for (dx in 0 until scale) pixels[row + x * scale + dx] = black
                }
            }
        }
        return Plane(pixels, width, height)
    }

    private fun embed(inner: Plane, width: Int, height: Int, offsetX: Int, offsetY: Int): Plane {
        val pixels = IntArray(width * height) { white }
        for (y in 0 until inner.height) {
            inner.pixels.copyInto(pixels, (offsetY + y) * width + offsetX, y * inner.width, (y + 1) * inner.width)
        }
        return Plane(pixels, width, height)
    }

    private fun rotate90(plane: Plane): Plane {
        val out = IntArray(plane.pixels.size)
        for (y in 0 until plane.height) {
            for (x in 0 until plane.width) {
                out[x * plane.height + (plane.height - 1 - y)] = plane.pixels[y * plane.width + x]
            }
        }
        return Plane(out, plane.height, plane.width)
    }

    private fun read(plane: Plane): List<CodeHit> = CodeScanner.read(plane.pixels, plane.width, plane.height)

    @Test
    fun qr_round_trips_ascii_and_chinese() {
        for (text in listOf("https://example.com/a/b?c=1", "你好，世界 12345")) {
            val hits = read(draw(qrMatrix(text), scale = 6, margin = 24))
            assertEquals(1, hits.size)
            assertEquals(text, hits.single().text)
            assertEquals("QR_CODE", hits.single().format)
            assertEquals(CodeKind.QR, CodeScanner.codeKind(hits.single().format))
        }
    }

    @Test
    fun qr_in_a_corner_of_a_large_plane_is_still_read() {
        val code = draw(qrMatrix("角落里的二维码"), scale = 4, margin = 16)
        val plane = embed(code, width = 1600, height = 1200, offsetX = 1200 - code.width - 40, offsetY = 900)
        val hits = read(plane)
        assertEquals(listOf("角落里的二维码"), hits.map { it.text })
    }

    @Test
    fun several_codes_in_one_picture_are_all_returned() {
        val first = draw(qrMatrix("first-code"), scale = 4, margin = 16)
        val second = draw(qrMatrix("second-code"), scale = 4, margin = 16)
        val width = first.width + second.width + 120
        val height = maxOf(first.height, second.height) + 120
        val pixels = IntArray(width * height) { white }
        for (y in 0 until first.height) {
            first.pixels.copyInto(pixels, (y + 60) * width + 40, y * first.width, (y + 1) * first.width)
        }
        for (y in 0 until second.height) {
            second.pixels.copyInto(
                pixels,
                (y + 60) * width + (width - second.width - 40),
                y * second.width,
                (y + 1) * second.width,
            )
        }
        val texts = read(Plane(pixels, width, height)).map { it.text }.toSet()
        assertTrue("both codes should be found, got $texts", texts.containsAll(setOf("first-code", "second-code")))
    }

    @Test
    fun a_barcode_printed_sideways_is_read_by_the_rotation_pass() {
        val matrix = Code128Writer().encode("A1-23456", BarcodeFormat.CODE_128, 600, 120, hints)
        val hits = read(rotate90(Plane(matrixToPixels(matrix), matrix.width, matrix.height)))
        assertEquals(listOf("A1-23456"), hits.map { it.text })
        assertEquals(CodeKind.LINEAR, CodeScanner.codeKind(hits.single().format))
    }

    private fun matrixToPixels(matrix: BitMatrix): IntArray {
        val out = IntArray(matrix.width * matrix.height)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                out[y * matrix.width + x] = if (matrix.get(x, y)) black else white
            }
        }
        return out
    }

    @Test
    fun a_picture_without_a_code_yields_nothing() {
        val plain = IntArray(400 * 300) { white }
        assertTrue(read(Plane(plain, 400, 300)).isEmpty())
        val noisy = IntArray(400 * 300) { index -> if (index % 7 == 0) black else white }
        assertTrue(read(Plane(noisy, 400, 300)).isEmpty())
    }

    @Test
    fun blank_input_is_safe() {
        assertTrue(CodeScanner.read(IntArray(0), 0, 0).isEmpty())
        assertTrue(CodeScanner.read(IntArray(4), 4, 4).isEmpty())
    }

    @Test
    fun scales_stay_within_the_plane_cap() {
        val scales = CodeScanner.scalesFor(3000, 2000)
        assertNotNull(scales)
        assertTrue(scales.isNotEmpty())
        val fit = 1400f / 3000f
        assertEquals(fit, scales.first(), 0.0001f)
        assertTrue(scales.all { it > 0f && it <= 1f })
        assertEquals(scales.size, scales.distinct().size)
    }

    @Test
    fun a_small_plane_is_not_upscaled_before_decoding() {
        val scales = CodeScanner.scalesFor(300, 200)
        assertEquals(1f, scales.first(), 0.0001f)
    }

    @Test
    fun sample_size_bounds_the_decoded_picture() {
        assertEquals(1, CodeScanner.sampleSizeFor(1000, 800))
        assertEquals(2, CodeScanner.sampleSizeFor(4000, 3000))
        assertEquals(4, CodeScanner.sampleSizeFor(8000, 6000))
    }

    @Test
    fun symbologies_are_named_the_way_the_page_shows_them() {
        assertEquals(CodeKind.QR, CodeScanner.codeKind("QR_CODE"))
        assertEquals(CodeKind.MATRIX, CodeScanner.codeKind("DATA_MATRIX"))
        assertEquals(CodeKind.MATRIX, CodeScanner.codeKind("PDF_417"))
        assertEquals(CodeKind.LINEAR, CodeScanner.codeKind("EAN_13"))
        assertEquals(CodeKind.LINEAR, CodeScanner.codeKind("CODE_128"))
        assertEquals(CodeKind.LINEAR, CodeScanner.codeKind("UPC_A"))
    }
}
