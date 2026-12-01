package com.tools123.epubreader.data.scan

import android.graphics.BitmapFactory
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class CodeHit(val text: String, val format: String, val centerX: Float = 0.5f, val centerY: Float = 0.5f)

enum class CodeKind { QR, MATRIX, LINEAR }

object CodeScanner {

    val FORMATS: List<BarcodeFormat> = listOf(
        BarcodeFormat.QR_CODE,
        BarcodeFormat.DATA_MATRIX,
        BarcodeFormat.AZTEC,
        BarcodeFormat.PDF_417,
        BarcodeFormat.CODE_128,
        BarcodeFormat.CODE_39,
        BarcodeFormat.CODE_93,
        BarcodeFormat.CODABAR,
        BarcodeFormat.ITF,
        BarcodeFormat.EAN_13,
        BarcodeFormat.EAN_8,
        BarcodeFormat.UPC_A,
        BarcodeFormat.UPC_E,
    )

    fun codeKind(format: String): CodeKind = when (format) {
        "QR_CODE" -> CodeKind.QR
        "MICROQR", "DATA_MATRIX", "AZTEC", "PDF_417", "MAXICODE" -> CodeKind.MATRIX
        else -> CodeKind.LINEAR
    }

    private const val MAX_SIDE = 1400

    private val EXTRA_SCALES = floatArrayOf(0.5f, 1.7f)

    private const val MAX_SOURCE_PIXELS = 4_000_000L

    fun readBytes(bytes: ByteArray): List<CodeHit> {
        if (bytes.isEmpty()) return emptyList()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sw = bounds.outWidth
        val sh = bounds.outHeight
        if (sw <= 0 || sh <= 0) return emptyList()
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(sw, sh) }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return emptyList()
        try {
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            return read(pixels, w, h)
        } finally {
            bitmap.recycle()
        }
    }

    fun read(pixels: IntArray, width: Int, height: Int): List<CodeHit> {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return emptyList()
        val fit = min(1f, MAX_SIDE.toFloat() / max(width, height))
        val found = LinkedHashMap<String, CodeHit>()
        for (scale in scalesFor(fit)) {
            val w = max(1, (width * scale).roundToInt())
            val h = max(1, (height * scale).roundToInt())
            val plane = if (w == width && h == height) grayPlane(pixels) else resample(pixels, width, height, w, h)
            collect(readPlane(plane, w, h), found)
            if (found.isNotEmpty()) break
            if (w != h) {
                collect(readPlane(rotate90(plane, w, h), h, w)?.map { it.copy(centerX = it.centerY, centerY = 1f - it.centerX) }, found)
                if (found.isNotEmpty()) break
            }
        }
        return found.values.toList()
    }

    internal fun sampleSizeFor(width: Int, height: Int): Int {
        var sample = 1
        while (sample < 128 &&
            (width / sample).toLong() * (height / sample) > MAX_SOURCE_PIXELS
        ) {
            sample *= 2
        }
        return sample
    }

    internal fun scalesFor(width: Int, height: Int): List<Float> {
        val longest = max(width, height).coerceAtLeast(1)
        return scalesFor(min(1f, MAX_SIDE.toFloat() / longest))
    }

    private fun scalesFor(fit: Float): List<Float> {
        val scales = ArrayList<Float>(1 + EXTRA_SCALES.size)
        scales.add(fit)
        for (extra in EXTRA_SCALES) {
            val scale = (fit * extra).coerceAtMost(1f)
            if (scale > 0f && scale !in scales) scales.add(scale)
        }
        return scales
    }

    private fun collect(hits: List<CodeHit>?, into: LinkedHashMap<String, CodeHit>) {
        hits?.forEach { hit ->
            if (hit.text.isNotBlank() && into.values.none { it.format == hit.format && it.text == hit.text &&
                kotlin.math.abs(it.centerX - hit.centerX) < 0.04f && kotlin.math.abs(it.centerY - hit.centerY) < 0.04f }) {
                into["${hit.format}\u0000${hit.text}\u0000${into.size}"] = hit
            }
        }
    }

    private fun readPlane(plane: IntArray, width: Int, height: Int): List<CodeHit>? {
        val hints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to FORMATS,
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.CHARACTER_SET to "UTF-8",
        )
        val single = MultiFormatReader().apply { setHints(hints) }
        val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, plane)))
        val hits = ArrayList<CodeHit>(2)
        runCatching { com.google.zxing.multi.qrcode.QRCodeMultiReader().decodeMultiple(image, hints) }
            .getOrNull()?.forEach { add(hits, it, width, height) }
        runCatching { GenericMultipleBarcodeReader(single).decodeMultiple(image, hints) }
            .getOrNull()
            ?.forEach { hit -> add(hits, hit, width, height) }
        if (hits.isEmpty()) {
            runCatching { single.decode(image, hints) }
                .getOrNull()
                ?.let { hit -> add(hits, hit, width, height) }
        }
        return hits
    }

    private fun add(into: MutableList<CodeHit>, hit: com.google.zxing.Result, width: Int, height: Int) {
        val points = hit.resultPoints.orEmpty().filterNotNull()
        val x = if (points.isEmpty()) 0.5f else (points.minOf { it.x } + points.maxOf { it.x }) / (2f * width)
        val y = if (points.isEmpty()) 0.5f else (points.minOf { it.y } + points.maxOf { it.y }) / (2f * height)
        if (hit.text.isNotBlank()) into.add(CodeHit(hit.text.trim(), hit.barcodeFormat.name, x.coerceIn(0f, 1f), y.coerceIn(0f, 1f)))
    }

    private fun grayPlane(pixels: IntArray): IntArray {
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val value = luminance(pixels[i])
            out[i] = -0x1000000 or (value shl 16) or (value shl 8) or value
        }
        return out
    }

    private fun resample(src: IntArray, sw: Int, sh: Int, dw: Int, dh: Int): IntArray {
        val out = IntArray(dw * dh)
        if (dw >= sw && dh >= sh && (dw > sw || dh > sh)) {
            for (y in 0 until dh) {
                val sy = min((sh - 1).toLong(), y.toLong() * sh / dh).toInt()
                val row = sy * sw
                for (x in 0 until dw) {
                    val sx = min((sw - 1).toLong(), x.toLong() * sw / dw).toInt()
                    val value = luminance(src[row + sx])
                    val at = y * dw + x
                    out[at] = -0x1000000 or (value shl 16) or (value shl 8) or value
                }
            }
            return out
        }
        for (y in 0 until dh) {
            val y0 = y.toLong() * sh / dh
            val y1 = max(y0 + 1, (y + 1).toLong() * sh / dh)
            for (x in 0 until dw) {
                val x0 = x.toLong() * sw / dw
                val x1 = max(x0 + 1, (x + 1).toLong() * sw / dw)
                var sum = 0L
                var count = 0
                for (sy in y0 until y1) {
                    val row = (sy * sw).toInt()
                    for (sx in x0 until x1) {
                        sum += luminance(src[row + sx.toInt()])
                        count++
                    }
                }
                val value = if (count == 0) 0 else (sum / count).toInt().coerceIn(0, 255)
                val at = y * dw + x
                out[at] = -0x1000000 or (value shl 16) or (value shl 8) or value
            }
        }
        return out
    }

    private fun rotate90(src: IntArray, width: Int, height: Int): IntArray {
        val out = IntArray(src.size)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                out[x * height + (height - 1 - y)] = src[row + x]
            }
        }
        return out
    }

    private fun luminance(argb: Int): Int {
        val a = argb ushr 24
        if (a == 0) return 255
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 77 + g * 151 + b * 28) shr 8
    }
}
