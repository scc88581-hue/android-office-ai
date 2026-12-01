package com.tools123.epubreader.data.offline

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.ceil
import kotlin.math.exp

class PpOcrEngine {
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val sessions = HashMap<String, OrtSession>()
    private val lock = ReentrantLock()

    fun prepare(snapshot: OcrSnapshot) = lock.withLock {
        session(snapshot.det)
        session(snapshot.rec)
        snapshot.extras.forEach { session(it.model) }
    }

    fun recognize(bitmap: Bitmap, snapshot: OcrSnapshot): OfflineOcrResult = lock.withLock {
        // 1600px on the long side is enough to exhaust a phone once the detection map and the
        // recognition head are both live. 960 is the size this detector is tuned for.
        val (width, height) = OcrImage.detSize(bitmap.width, bitmap.height, maxSide = DET_MAX_SIDE)
        val resized = if (bitmap.width == width && bitmap.height == height) bitmap else Bitmap.createScaledBitmap(bitmap, width, height, true)
        try {
            val map = detect(resized, snapshot.det)
            if (map.isEmpty() || map[0].isEmpty()) return blank()
            val scaleX = bitmap.width.toFloat() / map[0].size
            val scaleY = bitmap.height.toFloat() / map.size
            val boxes = OcrBoxes.fromMap(map, 0.2f, 0.45f).map { box ->
                OcrBox(box.left * scaleX, box.top * scaleY, box.right * scaleX, box.bottom * scaleY)
            }
            val choices = mutableListOf<OcrLineChoice>()
            val recognizedBoxes = mutableListOf<OcrBox>()
            val lines = OcrBoxes.readingLines(boxes).map { line ->
                val parts = line.mapNotNull { box ->
                    val crop = crop(bitmap, box) ?: return@mapNotNull null
                    try {
                        var choice = recognizeLine(crop, snapshot.rec, snapshot.dict)
                        if (snapshot.extras.isNotEmpty() && (choice.text.isBlank() || choice.score < WEAK)) {
                            val extras = snapshot.extras.map { extra ->
                                extra.script to recognizeLine(crop, extra.model, extra.dict)
                            }
                            choice = OcrScripts.choose(choice, extras)
                        }
                        choices += choice
                        if (choice.text.isNotBlank()) recognizedBoxes += OcrBox(
                            (box.left / bitmap.width).coerceIn(0f, 1f), (box.top / bitmap.height).coerceIn(0f, 1f),
                            (box.right / bitmap.width).coerceIn(0f, 1f), (box.bottom / bitmap.height).coerceIn(0f, 1f))
                        choice.text.takeIf { it.isNotBlank() }
                    } finally {
                        crop.recycle()
                    }
                }
                joinParts(parts)
            }
            val text = lines.filter { it.isNotBlank() }.joinToString("\n").trim()
            val confidence = if (choices.isEmpty()) 0f else choices.map { it.score }.average().toFloat()
            android.util.Log.d(TAG, "ocr ${bitmap.width}x${bitmap.height} boxes=${boxes.size} lines=${lines.size} chars=${text.length} confidence=$confidence")
            OfflineOcrResult(text, confidence, text.isBlank() || confidence < LOW, boxes = recognizedBoxes)
        } finally {
            if (resized !== bitmap) resized.recycle()
        }
    }

    fun validate(snapshot: OcrSnapshot) = lock.withLock {
        require(snapshot.dict.isNotEmpty()) { "OCR 字典为空" }
        prepare(snapshot)
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(android.graphics.Color.WHITE)
            detect(bitmap, snapshot.det)
            recognizeLine(bitmap, snapshot.rec, snapshot.dict)
        } finally { bitmap.recycle() }
    }

    fun close() {
        lock.withLock {
            sessions.values.forEach { runCatching { it.close() } }
            sessions.clear()
        }
    }

    private fun detect(bitmap: Bitmap, model: File): Array<FloatArray> {
        val data = detChannels(bitmap)
        val session = session(model)
        val shape = longArrayOf(1, 3, bitmap.height.toLong(), bitmap.width.toLong())
        tensor(data, shape).use { input ->
            session.run(mapOf(inputName(session) to input)).use { result ->
                val output = result.get(0) as OnnxTensor
                return toMap(floats(output), (output.info as TensorInfo).shape)
            }
        }
    }

    private fun recognizeLine(bitmap: Bitmap, model: File, dict: List<String>): OcrLineChoice {
        val natural = recWidth(bitmap)
        return try {
            runRec(bitmap, model, dict, natural)
        } catch (error: OrtException) {
            if (natural == FALLBACK_WIDTH) throw error
            runRec(bitmap, model, dict, FALLBACK_WIDTH)
        } catch (error: OutOfMemoryError) {
            if (natural == FALLBACK_WIDTH) throw error
            runRec(bitmap, model, dict, FALLBACK_WIDTH)
        }
    }

    private fun runRec(bitmap: Bitmap, model: File, dict: List<String>, tensorWidth: Int): OcrLineChoice {
        val drawn = recWidth(bitmap).coerceAtMost(tensorWidth)
        val data = recChannels(bitmap, drawn, tensorWidth)
        val session = session(model)
        val shape = longArrayOf(1, 3, 48, tensorWidth.toLong())
        tensor(data, shape).use { input ->
            session.run(mapOf(inputName(session) to input)).use { result ->
                val output = result.get(0) as OnnxTensor
                val values = floats(output)
                val (time, classes, timeMajor) = OcrCtc.layout((output.info as TensorInfo).shape, dict.size)
                val ready = OcrCtc.probabilities(values, time, classes, timeMajor)
                return OcrCtc.decode(ready, time, classes, timeMajor, dict)
            }
        }
    }

    private fun session(file: File): OrtSession {
        sessions[file.absolutePath]?.let { return it }
        val options = OrtSession.SessionOptions()
        try {
            options.setIntraOpNumThreads(2)
            options.setMemoryPatternOptimization(false)
            options.addConfigEntry("session.intra_op.allow_spinning", "0")
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            val created = env.createSession(file.absolutePath, options)
            sessions[file.absolutePath] = created
            return created
        } finally {
            options.close()
        }
    }

    private fun inputName(session: OrtSession): String {
        val names = session.inputNames
        return names.firstOrNull { it == "x" } ?: names.firstOrNull() ?: error("OCR model has no input")
    }

    private fun tensor(data: FloatArray, shape: LongArray): OnnxTensor {
        val expected = shape.fold(1L) { acc, dim -> acc * dim }
        require(expected == data.size.toLong()) {
            "OCR input has ${data.size} values for shape ${shape.toList()}"
        }
        val direct = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        direct.put(data)
        direct.rewind()
        return OnnxTensor.createTensor(env, direct, shape)
    }

    private fun floats(tensor: OnnxTensor): FloatArray {
        val shape = (tensor.info as TensorInfo).shape
        val count = shape.fold(1L) { acc, dim -> acc * dim.coerceAtLeast(0) }
        if (count <= 0L || count > Int.MAX_VALUE) error("OCR output shape ${shape.toList()} is not usable")
        val buffer = tensor.floatBuffer ?: error("OCR model output is not float")
        val view = buffer.duplicate()
        view.rewind()
        if (view.remaining() < count) error("OCR output is shorter than its shape")
        val values = FloatArray(count.toInt())
        view.get(values)
        return values
    }

    private fun toMap(values: FloatArray, shape: LongArray): Array<FloatArray> {
        val (height, width) = when (shape.size) {
            4 -> shape[2].toInt() to shape[3].toInt()
            3 -> shape[1].toInt() to shape[2].toInt()
            2 -> shape[0].toInt() to shape[1].toInt()
            else -> error("Unexpected detection shape ${shape.toList()}")
        }
        if (height <= 0 || width <= 0) return emptyArray()
        val scored = if (OcrImage.isProbabilityMap(values)) values else sigmoid(values)
        return Array(height) { y ->
            FloatArray(width) { x ->
                val index = y * width + x
                if (index in scored.indices) scored[index] else 0f
            }
        }
    }

    private fun sigmoid(values: FloatArray) = FloatArray(values.size) { index ->
        val x = values[index].toDouble().coerceIn(-40.0, 40.0)
        (1.0 / (1.0 + exp(-x))).toFloat()
    }

    private fun detChannels(bitmap: Bitmap): FloatArray {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val plane = width * height
        val out = FloatArray(3 * plane)
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val channels = intArrayOf(pixel and 0xFF, (pixel shr 8) and 0xFF, (pixel shr 16) and 0xFF)
            for (channel in 0..2) {
                out[channel * plane + index] = (channels[channel] / 255f - mean[channel]) / std[channel]
            }
        }
        return out
    }

    private fun recChannels(bitmap: Bitmap, drawn: Int, tensorWidth: Int): FloatArray {
        val scaled = Bitmap.createScaledBitmap(bitmap, drawn, 48, true)
        try {
            val pixels = IntArray(drawn * 48)
            scaled.getPixels(pixels, 0, drawn, 0, 0, drawn, 48)
            val plane = tensorWidth * 48
            val out = FloatArray(3 * plane)
            for (y in 0 until 48) {
                for (x in 0 until drawn) {
                    val pixel = pixels[y * drawn + x]
                    val channels = intArrayOf(pixel and 0xFF, (pixel shr 8) and 0xFF, (pixel shr 16) and 0xFF)
                    for (channel in 0..2) {
                        out[channel * plane + y * tensorWidth + x] = (channels[channel] / 255f - 0.5f) / 0.5f
                    }
                }
            }
            return out
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private fun recWidth(bitmap: Bitmap): Int {
        val width = ceil(48f * bitmap.width / bitmap.height.coerceAtLeast(1)).toInt()
        return width.coerceIn(32, REC_MAX_WIDTH)
    }

    private fun crop(bitmap: Bitmap, box: OcrBox): Bitmap? {
        val left = box.left.toInt().coerceIn(0, bitmap.width - 1)
        val top = box.top.toInt().coerceIn(0, bitmap.height - 1)
        val right = box.right.toInt().coerceIn(left + 1, bitmap.width)
        val bottom = box.bottom.toInt().coerceIn(top + 1, bitmap.height)
        if (right - left < 8 || bottom - top < 8) return null
        return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
    }

    private fun joinParts(parts: List<String>): String {
        val text = StringBuilder()
        parts.forEach { part ->
            if (text.isNotEmpty() && part.isNotEmpty()) {
                val previous = text.last()
                val next = part.first()
                if (previous.isLetterOrDigit() && previous.code < 128 && next.isLetterOrDigit() && next.code < 128) {
                    text.append(' ')
                }
            }
            text.append(part)
        }
        return text.toString()
    }

    private fun blank() = OfflineOcrResult("", 0f, true)

    private companion object {
        const val TAG = "PpOcrDiag"
        const val WEAK = 0.62f
        const val LOW = 0.55f
        const val FALLBACK_WIDTH = 320
        const val REC_MAX_WIDTH = 960
        const val DET_MAX_SIDE = 960
    }
}
