package com.tools123.epubreader.data.offline

import com.tools123.epubreader.R

enum class OcrPack(val titleRes: Int) {
    DEFAULT(R.string.ocr_pack_default),
    KOREAN(R.string.ocr_pack_korean),
    CYRILLIC(R.string.ocr_pack_cyrillic),
    ARABIC(R.string.ocr_pack_arabic),
    THAI(R.string.ocr_pack_thai),
}

enum class OcrScript {
    KOREAN,
    CYRILLIC,
    ARABIC,
    THAI,
}

data class OcrLineChoice(val text: String, val score: Float)

object OcrScripts {
    fun scriptOf(text: String): OcrScript? {
        var korean = 0
        var cyrillic = 0
        var arabic = 0
        var thai = 0
        text.forEach { ch ->
            when (ch.code) {
                in 0xAC00..0xD7A3 -> korean++
                in 0x0400..0x04FF -> cyrillic++
                in 0x0600..0x06FF, in 0x0750..0x077F -> arabic++
                in 0x0E00..0x0E7F -> thai++
            }
        }
        return listOf(
            OcrScript.KOREAN to korean,
            OcrScript.CYRILLIC to cyrillic,
            OcrScript.ARABIC to arabic,
            OcrScript.THAI to thai,
        ).maxByOrNull { it.second }?.takeIf { it.second > 0 }?.first
    }

    fun pack(script: OcrScript): OcrPack = when (script) {
        OcrScript.KOREAN -> OcrPack.KOREAN
        OcrScript.CYRILLIC -> OcrPack.CYRILLIC
        OcrScript.ARABIC -> OcrPack.ARABIC
        OcrScript.THAI -> OcrPack.THAI
    }

    fun choose(primary: OcrLineChoice, extras: List<Pair<OcrScript, OcrLineChoice>>): OcrLineChoice {
        var best = primary
        extras.forEach { (script, choice) ->
            if (choice.text.isBlank()) return@forEach
            val extraScript = scriptOf(choice.text) == script
            val primaryScript = scriptOf(primary.text) == script
            val better = choice.score > best.score + 0.08f
            if ((extraScript && !primaryScript) || better) best = choice
        }
        return best
    }
}

object OcrDict {
    fun characters(raw: String): List<String> {
        val lines = raw.removePrefix("\uFEFF").split('\n').map { it.removeSuffix("\r") }.filter { it.isNotEmpty() }
        return if (lines.any { it == " " }) lines else lines + " "
    }
}

object OcrCtc {
    fun layout(shape: LongArray, dictSize: Int): Triple<Int, Int, Boolean> {
        val dims = when (shape.size) {
            3 -> longArrayOf(shape[1], shape[2])
            2 -> shape
            else -> error("Unexpected recognition shape ${shape.toList()}")
        }
        val first = dims[0].toInt()
        val second = dims[1].toInt()
        val target = dictSize + 1
        val timeMajor = kotlin.math.abs(second - target) <= kotlin.math.abs(first - target)
        return if (timeMajor) Triple(first, second, true) else Triple(second, first, false)
    }

    fun probabilities(raw: FloatArray, time: Int, classes: Int, timeMajor: Boolean): FloatArray {
        if (time <= 0 || classes <= 0 || OcrImage.isProbabilityMap(raw)) return raw
        val out = FloatArray(raw.size)
        for (step in 0 until time) {
            var max = Float.NEGATIVE_INFINITY
            for (klass in 0 until classes) {
                val value = at(raw, step, klass, classes, time, timeMajor)
                if (value > max) max = value
            }
            var sum = 0.0
            val exps = FloatArray(classes)
            for (klass in 0 until classes) {
                val value = kotlin.math.exp((at(raw, step, klass, classes, time, timeMajor) - max).toDouble())
                exps[klass] = value.toFloat()
                sum += value
            }
            val denom = if (sum == 0.0) 1.0 else sum
            for (klass in 0 until classes) {
                put(out, step, klass, classes, time, timeMajor, (exps[klass] / denom).toFloat())
            }
        }
        return out
    }

    fun decode(probs: FloatArray, time: Int, classes: Int, timeMajor: Boolean, dict: List<String>): OcrLineChoice {
        val chars = StringBuilder()
        var previous = -1
        var score = 0.0
        var kept = 0
        for (step in 0 until time) {
            var best = 0
            var bestValue = Float.NEGATIVE_INFINITY
            for (klass in 0 until classes) {
                val value = if (timeMajor) probs[step * classes + klass] else probs[klass * time + step]
                if (value > bestValue) {
                    bestValue = value
                    best = klass
                }
            }
            if (best != 0 && best != previous) {
                dict.getOrNull(best - 1)?.let { chars.append(it) }
                score += bestValue.toDouble()
                kept++
            }
            previous = best
        }
        val confidence = if (kept == 0) 0f else (score / kept).toFloat().coerceIn(0f, 1f)
        return OcrLineChoice(chars.toString(), confidence)
    }

    private fun at(values: FloatArray, step: Int, klass: Int, classes: Int, time: Int, timeMajor: Boolean): Float {
        val index = if (timeMajor) step * classes + klass else klass * time + step
        return values.getOrElse(index) { Float.NEGATIVE_INFINITY }
    }

    private fun put(values: FloatArray, step: Int, klass: Int, classes: Int, time: Int, timeMajor: Boolean, value: Float) {
        val index = if (timeMajor) step * classes + klass else klass * time + step
        if (index in values.indices) values[index] = value
    }
}

object OcrImage {
    private const val PROBABILITY_TOLERANCE = 1e-3f

    /**
     * True when the tensor is already in the 0..1 range. Inference runtimes emit values such as
     * -5.96e-8 for a saturated sigmoid, so a strict `value < 0` test would sigmoid a probability
     * map a second time and turn the background into ~0.5.
     */
    fun isProbabilityMap(values: FloatArray): Boolean {
        var min = Float.MAX_VALUE
        var max = -Float.MAX_VALUE
        for (value in values) {
            if (value < min) min = value
            if (value > max) max = value
        }
        return min >= -PROBABILITY_TOLERANCE && max <= 1f + PROBABILITY_TOLERANCE
    }

    fun detSize(width: Int, height: Int, limit: Int = 736, maxSide: Int = 1600): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 32 to 32
        var ratio = if (kotlin.math.min(width, height) < limit) limit.toFloat() / kotlin.math.min(width, height) else 1f
        var resizedW = width * ratio
        var resizedH = height * ratio
        val peak = kotlin.math.max(resizedW, resizedH)
        if (peak > maxSide) {
            val shrink = maxSide / peak
            resizedW *= shrink
            resizedH *= shrink
        }
        return align32(resizedW) to align32(resizedH)
    }

    private fun align32(value: Float): Int {
        val rounded = (value / 32f).let { kotlin.math.round(it) }.toInt() * 32
        return rounded.coerceAtLeast(32)
    }
}

data class OcrBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

object OcrBoxes {
    fun fromMap(prob: Array<FloatArray>, thresh: Float, boxThresh: Float): List<OcrBox> {
        val height = prob.size
        if (height == 0) return emptyList()
        val width = prob[0].size
        val seen = BooleanArray(width * height)
        val qx = IntArray(width * height)
        val qy = IntArray(width * height)
        val found = mutableListOf<OcrBox>()
        for (y in 0 until height) {
            for (x in 0 until width) {
                val start = y * width + x
                if (seen[start] || prob[y][x] < thresh) continue
                var head = 0
                var tail = 0
                qx[tail] = x
                qy[tail] = y
                tail++
                seen[start] = true
                var minX = x
                var maxX = x
                var minY = y
                var maxY = y
                var sum = 0.0
                var count = 0
                while (head < tail) {
                    val cx = qx[head]
                    val cy = qy[head]
                    head++
                    sum += prob[cy][cx]
                    count++
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            val nx = cx + dx
                            val ny = cy + dy
                            if (nx !in 0 until width || ny !in 0 until height) continue
                            val id = ny * width + nx
                            if (seen[id] || prob[ny][nx] < thresh) continue
                            seen[id] = true
                            qx[tail] = nx
                            qy[tail] = ny
                            tail++
                        }
                    }
                }
                if (count < 8 || sum / count < boxThresh) continue
                found += expand(minX.toFloat(), minY.toFloat(), (maxX + 1).toFloat(), (maxY + 1).toFloat(), width.toFloat(), height.toFloat())
            }
        }
        return found.sortedWith(compareBy({ it.top }, { it.left })).take(80)
    }

    fun expand(left: Float, top: Float, right: Float, bottom: Float, limitW: Float, limitH: Float): OcrBox {
        val width = (right - left).coerceAtLeast(1f)
        val height = (bottom - top).coerceAtLeast(1f)
        val distance = width * height * 1.4f / (2f * (width + height))
        return OcrBox(
            left = (left - distance).coerceIn(0f, limitW - 1f),
            top = (top - distance).coerceIn(0f, limitH - 1f),
            right = (right + distance).coerceIn(1f, limitW),
            bottom = (bottom + distance).coerceIn(1f, limitH),
        )
    }

    fun readingLines(boxes: List<OcrBox>): List<List<OcrBox>> {
        val lines = mutableListOf<MutableList<OcrBox>>()
        boxes.sortedBy { it.top }.forEach { box ->
            val line = lines.lastOrNull()
            val anchor = line?.minByOrNull { it.top }
            if (anchor != null && box.top < (anchor.top + anchor.bottom) / 2f) {
                line.add(box)
            } else {
                lines += mutableListOf(box)
            }
        }
        return lines.map { line -> line.sortedBy { it.left } }
    }
}
