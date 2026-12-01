package com.tools123.epubreader.ui.tools

import kotlin.math.max
import kotlin.math.min

/** Content bounds from local contrast + histogram threshold + connected regions.
 * Local background subtraction tolerates gradual illumination changes. A bounded
 * analysis image keeps memory/work predictable; the original pixels are exported. */
internal fun adaptiveContentCrop(pixels: IntArray, width: Int, height: Int): IntArray {
    require(width > 0 && height > 0 && pixels.size == width * height)
    if (width < 16 || height < 16) return uniformBorderCrop(pixels, width, height)
    val ratio = min(1f, 900f / max(width, height))
    val w = max(1, (width * ratio).toInt()); val h = max(1, (height * ratio).toInt())
    val gray = IntArray(w * h)
    val rgb = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        val c = pixels[min(height - 1, y * height / h) * width + min(width - 1, x * width / w)]
        rgb[y * w + x] = c
        gray[y * w + x] = (77 * ((c shr 16) and 255) + 150 * ((c shr 8) and 255) + 29 * (c and 255)) shr 8
    }
    val stride = w + 1
    val integral = IntArray(stride * (h + 1))
    for (y in 0 until h) {
        var sum = 0
        for (x in 0 until w) { sum += gray[y * w + x]; integral[(y + 1) * stride + x + 1] = integral[y * stride + x + 1] + sum }
    }
    val scores = IntArray(w * h); val histogram = IntArray(256)
    val radius = max(3, min(w, h) / 80)
    for (y in 0 until h) for (x in 0 until w) {
        val l = max(0, x - radius); val r = min(w, x + radius + 1)
        val t = max(0, y - radius); val b = min(h, y + radius + 1)
        val mean = (integral[b * stride + r] - integral[t * stride + r] - integral[b * stride + l] + integral[t * stride + l]) / ((r - l) * (b - t))
        val i = y * w + x
        var score = kotlin.math.abs(gray[i] - mean)
        // Chromatic boundaries may have equal luminance.
        for (direction in 0..1) {
            val neighbor = if (direction == 0) y * w + min(w - 1, x + 1) else min(h - 1, y + 1) * w + x
            for (shift in 0..16 step 8) score = max(score, kotlin.math.abs(((rgb[i] shr shift) and 255) - ((rgb[neighbor] shr shift) and 255)))
        }
        scores[i] = score; histogram[score]++
    }
    var total = 0L
    for (i in 0..255) total += i.toLong() * histogram[i]
    var count = 0L; var sum = 0L; var best = -1.0; var threshold = 12
    for (i in 0..254) {
        count += histogram[i]; sum += i.toLong() * histogram[i]
        val remaining = scores.size - count
        if (count == 0L || remaining == 0L) continue
        val diff = sum.toDouble() / count - (total - sum).toDouble() / remaining
        val variance = count.toDouble() * remaining * diff * diff
        if (variance > best) { best = variance; threshold = i }
    }
    threshold = threshold.coerceIn(10, 40)
    val seen = BooleanArray(scores.size); val queue = IntArray(scores.size)
    var left = w; var top = h; var right = 0; var bottom = 0; var accepted = 0
    for (seed in scores.indices) {
        if (seen[seed] || scores[seed] <= threshold) continue
        var head = 0; var tail = 1; queue[0] = seed; seen[seed] = true
        var l = w; var t = h; var r = 0; var b = 0
        while (head < tail) {
            val i = queue[head++]; val x = i % w; val y = i / w
            l = min(l, x); t = min(t, y); r = max(r, x + 1); b = max(b, y + 1)
            for (yy in max(0, y - 1)..min(h - 1, y + 1)) for (xx in max(0, x - 1)..min(w - 1, x + 1)) {
                val next = yy * w + xx
                if (!seen[next] && scores[next] > threshold) { seen[next] = true; queue[tail++] = next }
            }
        }
        var borderRule = ((r - l > w * .8 && b - t <= max(2, radius * 2)) && (t < h * .04 || b > h * .96)) ||
            ((b - t > h * .8 && r - l <= max(2, radius * 2)) && (l < w * .04 || r > w * .96))
        if (r - l > w * .9 && b - t > h * .9 && tail < (r - l) * (b - t) * .1) {
            val band = max(2, radius * 2)
            var edgePixels = 0
            for (j in 0 until tail) {
                val x = queue[j] % w; val y = queue[j] / w
                if (x - l < band || r - 1 - x < band || y - t < band || b - 1 - y < band) edgePixels++
            }
            if (edgePixels > tail * .95) borderRule = true
        }
        if (tail < 6 || borderRule) continue
        left = min(left, l); top = min(top, t); right = max(right, r); bottom = max(bottom, b); accepted += tail
    }
    if (accepted < max(8, scores.size / 20000) || right <= left || bottom <= top) return uniformBorderCrop(pixels, width, height)
    val px = max(3, width / 100); val py = max(3, height / 100)
    return intArrayOf(max(0, left * width / w - px), max(0, top * height / h - py),
        min(width, (right * width + w - 1) / w + px), min(height, (bottom * height + h - 1) / h + py))
}

/** Trim only contiguous, nearly uniform edge strips. Every pixel is checked so
 * thin text near a border is not discarded by thumbnail sampling. No document
 * perspective correction or semantic content detection is implied. */
internal fun uniformBorderCrop(pixels: IntArray, width: Int, height: Int): IntArray {
    require(width > 0 && height > 0 && pixels.size == width * height)
    val full = intArrayOf(0, 0, width, height)
    fun close(a: Int, b: Int): Boolean = (0..16 step 8).all {
        kotlin.math.abs(((a shr it) and 255) - ((b shr it) and 255)) <= 20
    }
    fun row(y: Int, reference: Int): Boolean = (0 until width).all { close(pixels[y * width + it], reference) }
    fun col(x: Int, reference: Int): Boolean = (0 until height).all { close(pixels[it * width + x], reference) }
    var top = 0; var bottom = height; var left = 0; var right = width
    val topColor = pixels[0]; val bottomColor = pixels[(height - 1) * width]
    val rightColor = pixels[width - 1]
    while (top < height && row(top, topColor)) top++
    if (top == height) return full // blank images should remain usable
    while (bottom > top && row(bottom - 1, bottomColor)) bottom--
    while (left < width && col(left, topColor)) left++
    while (right > left && col(right - 1, rightColor)) right--
    if (right <= left || bottom <= top) return full
    // Leave breathing room around real content and keep anti-aliased edges.
    val padX = max(3, width / 100); val padY = max(3, height / 100)
    return intArrayOf(max(0, left - padX), max(0, top - padY), min(width, right + padX), min(height, bottom + padY))
}

internal fun fittedCrop(viewWidth: Int, viewHeight: Int, imageWidth: Int, imageHeight: Int,
    bounds: IntArray = intArrayOf(0, 0, imageWidth, imageHeight)): CropFractions {
    if (viewWidth <= 0 || viewHeight <= 0) return CropFractions()
    val fit = min(viewWidth.toFloat() / imageWidth, viewHeight.toFloat() / imageHeight)
    val x = (viewWidth - imageWidth * fit) / 2f
    val y = (viewHeight - imageHeight * fit) / 2f
    return CropFractions((x + bounds[0] * fit) / viewWidth, (y + bounds[1] * fit) / viewHeight,
        (x + bounds[2] * fit) / viewWidth, (y + bounds[3] * fit) / viewHeight)
}
