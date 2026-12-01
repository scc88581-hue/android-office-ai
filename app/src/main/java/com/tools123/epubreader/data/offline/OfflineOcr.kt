package com.tools123.epubreader.data.offline

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class OfflineOcrResult(val text: String, val confidence: Float, val lowConfidence: Boolean, val remote: Boolean = false, val boxes: List<OcrBox> = emptyList())

class OfflineOcr(private val models: OcrModelManager) {
    private val engine by lazy { PpOcrEngine() }

    suspend fun recognize(bytes: ByteArray): String = recognizeDetailed(bytes).text

    suspend fun recognizeDetailed(bytes: ByteArray, onRecognizing: () -> Unit = {}): OfflineOcrResult {
        models.ensureDefault()
        return ModelResidency.use("OCR", ::close) {
            val snapshot = models.snapshot()
            engine.prepare(snapshot)
            ModelResidency.markLoaded("OCR")
            onRecognizing()
            val bitmap = decode(bytes)
            try {
                try {
                    engine.recognize(bitmap, snapshot)
                } catch (oom: OutOfMemoryError) {
                    val smaller = Bitmap.createScaledBitmap(
                        bitmap,
                        (bitmap.width / 2).coerceAtLeast(32),
                        (bitmap.height / 2).coerceAtLeast(32),
                        true,
                    )
                    try {
                        engine.recognize(smaller, snapshot)
                    } finally {
                        if (smaller !== bitmap) smaller.recycle()
                    }
                }
            } finally {
                bitmap.recycle()
            }
        }
    }

    fun close() = engine.close()

    private fun decode(bytes: ByteArray): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalArgumentException("Could not decode image")
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2560) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw IllegalArgumentException("Could not decode image")
    }
}
