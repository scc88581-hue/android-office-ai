package com.tools123.epubreader.data.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import dev.imgedig.cv.ImgEngine
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * On-device document stack that matches the local WPS limpidity path:
 * orientation, four corners, one homography, curved-page grid, then text lines.
 * Weights are Apache-2.0 / MIT exports. Sessions stay on CPU.
 */
internal class DocumentOcr(
    private val context: Context,
    private val onDownload: (Long, Long) -> Unit,
    private val checkActive: () -> Unit,
) {
    companion object {
        const val ORIENTATION_MODEL = "doc_ori.onnx"
    }

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()

    fun recognize(bitmap: Bitmap): Pair<Bitmap, String> {
        val models = mutableListOf(ORIENTATION_MODEL, "ch_PP-OCRv4_det_mobile.onnx",
            "ch_ppocr_mobile_v2.0_cls_mobile.onnx", "ch_PP-OCRv4_rec_mobile.onnx")
        if (!hasPlainPaperBorder(bitmap)) models += listOf("lcnet100_quad.onnx", "uvdoc_grid.onnx")
        models.forEach { DownloadedOcrModels.enqueue(context, it) }
        val page = Page(bitmap, bitmap)
        withModel(ORIENTATION_MODEL) { orient(it, page) }
        if (!hasPlainPaperBorder(page.bmp)) {
            withModel("lcnet100_quad.onnx") { straighten(it, page) }
            withModel("uvdoc_grid.onnx") { unwarp(it, page) }
        }
        var boxes = emptyList<RectF>()
        withModel("ch_PP-OCRv4_det_mobile.onnx") { boxes = detectLines(it, page) }
        val glyphs = loadGlyphs()
        var lines = emptyList<String>()
        withModel("ch_ppocr_mobile_v2.0_cls_mobile.onnx") { cls ->
            withModel("ch_PP-OCRv4_rec_mobile.onnx") { rec ->
                lines = readLines(cls, rec, glyphs, page, boxes)
            }
        }
        return page.flat to lines.joinToString("\n")
    }

    data class PdfLine(val bounds: RectF, val text: String)

    /** PDF pages are already flat. Keep detection and text geometry in the rendered page coordinates. */
    suspend fun <T> withPdfRecognizer(run: suspend ((Bitmap) -> List<PdfLine>) -> T): T {
        val glyphs = loadGlyphs()
        return withModel("ch_PP-OCRv4_det_mobile.onnx") { detector ->
            withModel("ch_PP-OCRv4_rec_mobile.onnx") { recognizer ->
                run { bitmap ->
                    detectLines(detector, Page(bitmap, bitmap), pdf = true).mapNotNull { box ->
                        checkActive()
                        val line = crop(bitmap, box) ?: return@mapNotNull null
                        val width = ((48f * line.width / line.height / 8).roundToInt() * 8).coerceIn(8, 2048)
                        val view = scale(line, width, 48)
                        try {
                            val seq = runFloat(recognizer, nchw(view, Norm.HALF), longArrayOf(1, 3, 48, width.toLong()))
                            ctc(seq, glyphs).takeIf { it.isNotBlank() }?.let { PdfLine(box, it) }
                        } finally {
                            if (view !== line) view.recycle()
                            if (line !== bitmap) line.recycle()
                        }
                    }
                }
            }
        }
    }

    private class Page(var bmp: Bitmap, var flat: Bitmap)

    // A uniform light margin is common on exported pages and screenshots.
    // The geometry models are trained on camera photos and may crop these margins.
    private fun hasPlainPaperBorder(bitmap: Bitmap): Boolean {
        val background = bitmap.getPixel(0, 0)
        if (minOf(Color.red(background), Color.green(background), Color.blue(background)) < 208) return false
        val right = bitmap.width - 1
        val bottom = bitmap.height - 1
        return (0..31).all { i ->
            val x = right * i / 31
            val y = bottom * i / 31
            bitmap.getPixel(x, 0) == background && bitmap.getPixel(x, bottom) == background &&
                bitmap.getPixel(0, y) == background && bitmap.getPixel(right, y) == background
        }
    }

    private fun orient(session: OrtSession, page: Page) {
        val view = scale(page.bmp, 224, 224)
        val chw = nchw(view, Norm.IMAGENET)
        val out = runFloat(session, chw, longArrayOf(1, 3, 224, 224))
        val logits = out.copyOf(min(4, out.size))
        val k = logits.indices.maxByOrNull { logits[it] } ?: 0
        val m = logits.maxOrNull() ?: 0f
        var sum = 0.0
        val probs = DoubleArray(logits.size)
        for (i in logits.indices) {
            probs[i] = exp((logits[i] - m).toDouble())
            sum += probs[i]
        }
        val prob = if (sum > 0) probs[k] / sum else 0.0
        // Class k means the photo is already turned k*90 degrees clockwise.
        // A real quarter-turn scores about 0.45. A flat page can sit near 0.32, so leave it.
        val fix = if (k != 0 && prob >= 0.40) ((4 - k) % 4) * 90 else 0
        val turned = rotate(page.bmp, fix)
        page.bmp = turned
        page.flat = turned
    }

    private fun straighten(session: OrtSession, page: Page) {
        val src = page.bmp
        val view = scale(src, 256, 256)
        val chw = nchw(view, Norm.BGR)
        val heat = runFloat(session, chw, longArrayOf(1, 3, 256, 256))
        val quad = corners(heat, 128, src.width, src.height)
        val use = if (quad != null && convex(quad)) {
            val adjusted = ImgEngine.nativeAdjust(src, quad)
            if (adjusted.size == 8 && convex(adjusted)) adjusted else quad
        } else {
            ImgEngine.nativeQuad(src)
        }
        if (use.size != 8) return
        val ratio = abs(shoelace(use)) / (src.width * src.height).toFloat()
        if (convex(use) && ratio in 0.20f..0.90f && !nearFrame(use, src.width, src.height)) {
            val warped = ImgEngine.nativeWarp(src, use)
            page.bmp = warped
            page.flat = warped
        }
    }

    /** Channel order is top-left, top-right, bottom-right, bottom-left. */
    private fun corners(heat: FloatArray, side: Int, dw: Int, dh: Int): FloatArray? {
        if (heat.size < 4 * side * side) return null
        val (ww, wh) = fitEdge(dw, dh, 640)
        val pts = FloatArray(8)
        for (c in 0 until 4) {
            val plane = heat.copyOfRange(c * side * side, (c + 1) * side * side)
            var peak = 0f
            for (v in plane) if (v > peak) peak = v
            if (peak < 0.3f) return null
            val map = resizeMap(plane, side, side, ww, wh)
            val mask = BooleanArray(ww * wh)
            for (i in mask.indices) mask[i] = map[i] >= 0.3f
            val blob = largest(mask, ww, wh) ?: return null
            pts[c * 2] = blob.cx * dw / ww
            pts[c * 2 + 1] = blob.cy * dh / wh
        }
        return pts
    }

    private fun unwarp(session: OrtSession, page: Page) {
        val src = page.bmp
        val net = scale(src, 488, 712)
        val chw = nchw(net, Norm.RGB)
        val grid = runFloat(session, chw, longArrayOf(1, 3, 712, 488))
        val shapeNote = grid.size
        val gh = 45
        val gw = 31
        if (shapeNote < 2 * gh * gw) {

            page.flat = scaleLong(src, 960)
            return
        }
        val (ow, oh) = fitEdge(src.width, src.height, 960)
        val out = sampleGrid(src, grid, gh, gw, ow, oh)
        page.flat = out
    }

    /**
     * Grid is 1x2x45x31 in [-1, 1]. Channel 0 is x, channel 1 is y.
     * Both the grid upsample and the source sample use align_corners.
     */
    private fun sampleGrid(src: Bitmap, grid: FloatArray, gh: Int, gw: Int, ow: Int, oh: Int): Bitmap {
        val sw = src.width
        val sh = src.height
        val sp = IntArray(sw * sh)
        src.getPixels(sp, 0, sw, 0, 0, sw, sh)
        val dp = IntArray(ow * oh)
        val plane = gh * gw
        for (y in 0 until oh) {
            val gy = if (oh == 1) 0f else y * (gh - 1f) / (oh - 1f)
            val y0 = gy.toInt().coerceIn(0, gh - 1)
            val y1 = (y0 + 1).coerceAtMost(gh - 1)
            val wy = gy - y0
            for (x in 0 until ow) {
                val gx = if (ow == 1) 0f else x * (gw - 1f) / (ow - 1f)
                val x0 = gx.toInt().coerceIn(0, gw - 1)
                val x1 = (x0 + 1).coerceAtMost(gw - 1)
                val wx = gx - x0
                fun at(c: Int, yy: Int, xx: Int) = grid[c * plane + yy * gw + xx]
                fun bil(c: Int): Float {
                    return at(c, y0, x0) * (1 - wx) * (1 - wy) +
                        at(c, y0, x1) * wx * (1 - wy) +
                        at(c, y1, x0) * (1 - wx) * wy +
                        at(c, y1, x1) * wx * wy
                }
                val sx = ((bil(0) + 1f) * 0.5f * (sw - 1)).coerceIn(0f, (sw - 1).toFloat())
                val sy = ((bil(1) + 1f) * 0.5f * (sh - 1)).coerceIn(0f, (sh - 1).toFloat())
                dp[y * ow + x] = samplePixel(sp, sw, sh, sx, sy)
            }
        }
        val bmp = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
        bmp.setPixels(dp, 0, ow, 0, 0, ow, oh)
        return bmp
    }

    private fun samplePixel(px: IntArray, w: Int, h: Int, fx: Float, fy: Float): Int {
        val x0 = fx.toInt().coerceIn(0, w - 1)
        val y0 = fy.toInt().coerceIn(0, h - 1)
        val x1 = (x0 + 1).coerceAtMost(w - 1)
        val y1 = (y0 + 1).coerceAtMost(h - 1)
        val wx = fx - x0
        val wy = fy - y0
        fun ch(c: Int, x: Int, y: Int) = px[y * w + x] shr c and 255
        fun mix(c: Int): Int {
            val v = ch(c, x0, y0) * (1 - wx) * (1 - wy) +
                ch(c, x1, y0) * wx * (1 - wy) +
                ch(c, x0, y1) * (1 - wx) * wy +
                ch(c, x1, y1) * wx * wy
            return v.roundToInt().coerceIn(0, 255)
        }
        return Color.rgb(mix(16), mix(8), mix(0))
    }

    private fun detectLines(session: OrtSession, page: Page, pdf: Boolean = false): List<RectF> {
        val src = page.flat
        val (dw, dh) = multipleOf(src.width, src.height, 960, 32)
        val view = scale(src, dw, dh)
        val chw = nchw(view, Norm.HALF)
        val pred = runFloat(session, chw, longArrayOf(1, 3, dh.toLong(), dw.toLong()))
        val mask = BooleanArray(dw * dh)
        val n = min(mask.size, pred.size)
        for (i in 0 until n) {
            if (pred[i] >= 0.3f) {
                mask[i] = true
            }
        }
        val found = blobs(mask, dw, dh).filter { it.count >= 15 && it.w >= 8 && it.h >= 6 }
        val picked = found.sortedWith(compareBy({ it.cy }, { it.cx }))
        val sx = src.width.toFloat() / dw
        val sy = src.height.toFloat() / dh
        val rects = picked.map { b ->
            val cx = b.cx
            val cy = b.cy
            val bw = if (pdf) b.w + b.h * 0.65f else b.w * 1.2f
            val bh = b.h * (if (pdf) 1.48f else 1.2f)
            RectF(
                (cx - bw / 2f) * sx,
                (cy - bh / 2f) * sy,
                (cx + bw / 2f) * sx,
                (cy + bh / 2f) * sy,
            )
        }

        return rects
    }

    private fun readLines(
        cls: OrtSession,
        rec: OrtSession,
        glyphs: List<String>,
        page: Page,
        boxes: List<RectF>,
    ): List<String> {
        val lines = ArrayList<String>()
        for (box in boxes) {
            val crop = crop(page.flat, box) ?: continue
            val clsView = scale(crop, 160, 80)
            val score = runFloat(cls, nchw(clsView, Norm.HALF), longArrayOf(1, 3, 80, 160))
            var line = crop
            if (score.size >= 2) {
                val m = max(score[0], score[1])
                val e0 = exp((score[0] - m).toDouble())
                val e1 = exp((score[1] - m).toDouble())
                val p1 = e1 / (e0 + e1)
                if (score[1] > score[0] && p1 > 0.9) line = rotate(crop, 180)
            }
            val rw = recWidth(line.width, line.height)
            val recView = scale(line, rw, 48)
            val seq = runFloat(rec, nchw(recView, Norm.HALF), longArrayOf(1, 3, 48, rw.toLong()))
            val text = ctc(seq, glyphs)
            if (text.isNotBlank()) lines += text
        }

        return lines
    }

    /** Index 0 is blank. The dict has 6623 glyphs and one extra trailing space. */
    private fun ctc(seq: FloatArray, glyphs: List<String>): String {
        if (glyphs.isEmpty() || seq.isEmpty()) return ""
        val classes = glyphs.size + 1
        if (seq.size % classes != 0) return ""
        val steps = seq.size / classes
        val sb = StringBuilder()
        var prev = 0
        for (t in 0 until steps) {
            var best = 0
            var bestV = seq[t * classes]
            for (c in 1 until classes) {
                val v = seq[t * classes + c]
                if (v > bestV) {
                    bestV = v
                    best = c
                }
            }
            if (best != 0 && best != prev) sb.append(glyphs[best - 1])
            prev = best
        }
        return sb.toString().trim()
    }

    private fun loadGlyphs(): List<String> {
        val lines = context.assets.open("doc-ocr/ppocr_keys_v1.txt").bufferedReader(Charsets.UTF_8).use { reader ->
            reader.readLines().map { it.trimEnd('\r') }
        }

        return lines + " "
    }

    private fun recWidth(w: Int, h: Int): Int {
        var rw = (48f * w / h.coerceAtLeast(1)).roundToInt()
        rw = rw / 8 * 8
        return rw.coerceIn(8, 320)
    }

    private enum class Norm { RGB, BGR, HALF, IMAGENET }

    private fun nchw(bmp: Bitmap, norm: Norm): FloatArray {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val out = FloatArray(3 * w * h)
        val plane = w * h
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        for (i in 0 until plane) {
            val c = px[i]
            val r = (c shr 16 and 255) / 255f
            val g = (c shr 8 and 255) / 255f
            val b = (c and 255) / 255f
            when (norm) {
                Norm.RGB -> {
                    out[i] = r
                    out[plane + i] = g
                    out[2 * plane + i] = b
                }
                Norm.BGR -> {
                    out[i] = b
                    out[plane + i] = g
                    out[2 * plane + i] = r
                }
                Norm.HALF -> {
                    out[i] = (r - 0.5f) / 0.5f
                    out[plane + i] = (g - 0.5f) / 0.5f
                    out[2 * plane + i] = (b - 0.5f) / 0.5f
                }
                Norm.IMAGENET -> {
                    out[i] = (r - mean[0]) / std[0]
                    out[plane + i] = (g - mean[1]) / std[1]
                    out[2 * plane + i] = (b - mean[2]) / std[2]
                }
            }
        }
        return out
    }

    private fun runFloat(session: OrtSession, data: FloatArray, shape: LongArray): FloatArray {
        checkActive()
        val name = session.inputNames.first()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { tensor ->
            session.run(mapOf(name to tensor)).use { result ->
                val out = result[0] as OnnxTensor
                val buf = out.floatBuffer
                val arr = FloatArray(buf.remaining())
                buf.get(arr)
                return arr
            }
        }
    }

    private inline fun <T> withModel(asset: String, block: (OrtSession) -> T): T {
        checkActive()
        val file = DownloadedOcrModels.get(context, asset, checkActive, onDownload)
        onDownload(0, 0)
        return OrtSession.SessionOptions().use { opts ->
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            opts.setIntraOpNumThreads(4)
            env.createSession(file.absolutePath, opts).use(block)
        }
    }

    private class Blob(val cx: Float, val cy: Float, val w: Int, val h: Int, val count: Int)

    private fun largest(mask: BooleanArray, w: Int, h: Int): Blob? {
        var best: Blob? = null
        for (blob in blobs(mask, w, h)) {
            if (best == null || blob.count > best.count) best = blob
        }
        return best
    }

    private fun blobs(mask: BooleanArray, w: Int, h: Int): List<Blob> {
        val seen = BooleanArray(mask.size)
        val out = ArrayList<Blob>()
        val qx = ArrayDeque<Int>()
        val qy = ArrayDeque<Int>()
        for (y in 0 until h) {
            for (x in 0 until w) {
                val start = y * w + x
                if (!mask[start] || seen[start]) continue
                qx.clear()
                qy.clear()
                qx.add(x)
                qy.add(y)
                seen[start] = true
                var minX = x
                var maxX = x
                var minY = y
                var maxY = y
                var n = 0
                while (qx.isNotEmpty()) {
                    val cx = qx.removeFirst()
                    val cy = qy.removeFirst()
                    n++
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy
                    fun push(nx: Int, ny: Int) {
                        if (nx < 0 || ny < 0 || nx >= w || ny >= h) return
                        val i = ny * w + nx
                        if (!mask[i] || seen[i]) return
                        seen[i] = true
                        qx.add(nx)
                        qy.add(ny)
                    }
                    push(cx - 1, cy)
                    push(cx + 1, cy)
                    push(cx, cy - 1)
                    push(cx, cy + 1)
                }
                if (n >= 4) {
                    out += Blob((minX + maxX) / 2f, (minY + maxY) / 2f, maxX - minX + 1, maxY - minY + 1, n)
                }
            }
        }
        return out
    }

    private fun resizeMap(src: FloatArray, sw: Int, sh: Int, dw: Int, dh: Int): FloatArray {
        val dst = FloatArray(dw * dh)
        for (y in 0 until dh) {
            val fy = if (dh == 1) 0f else y * (sh - 1f) / (dh - 1f)
            val y0 = fy.toInt().coerceIn(0, sh - 1)
            val y1 = (y0 + 1).coerceAtMost(sh - 1)
            val wy = fy - y0
            for (x in 0 until dw) {
                val fx = if (dw == 1) 0f else x * (sw - 1f) / (dw - 1f)
                val x0 = fx.toInt().coerceIn(0, sw - 1)
                val x1 = (x0 + 1).coerceAtMost(sw - 1)
                val wx = fx - x0
                dst[y * dw + x] = src[y0 * sw + x0] * (1 - wx) * (1 - wy) +
                    src[y0 * sw + x1] * wx * (1 - wy) +
                    src[y1 * sw + x0] * (1 - wx) * wy +
                    src[y1 * sw + x1] * wx * wy
            }
        }
        return dst
    }

    private fun multipleOf(w: Int, h: Int, edge: Int, step: Int): Pair<Int, Int> {
        val long = max(w, h).toFloat()
        val scale = min(1f, edge / long)
        var nw = ((w * scale).toInt() / step) * step
        var nh = ((h * scale).toInt() / step) * step
        if (nw < step) nw = step
        if (nh < step) nh = step
        return nw to nh
    }

    private fun fitEdge(w: Int, h: Int, edge: Int): Pair<Int, Int> {
        val long = max(w, h)
        if (long <= edge) return w to h
        val s = edge.toFloat() / long
        return max(8, (w * s).roundToInt()) to max(8, (h * s).roundToInt())
    }

    private fun convex(q: FloatArray): Boolean {
        if (q.size < 8) return false
        var sign = 0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val k = (i + 2) % 4
            val cross = (q[j * 2] - q[i * 2]) * (q[k * 2 + 1] - q[j * 2 + 1]) -
                (q[j * 2 + 1] - q[i * 2 + 1]) * (q[k * 2] - q[j * 2])
            val s = when {
                cross > 1f -> 1
                cross < -1f -> -1
                else -> 0
            }
            if (s == 0) continue
            if (sign == 0) sign = s else if (sign != s) return false
        }
        return sign != 0
    }

    private fun shoelace(q: FloatArray): Float {
        var a = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            a += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1]
        }
        return a * 0.5f
    }

    private fun nearFrame(q: FloatArray, w: Int, h: Int): Boolean {
        val frame = floatArrayOf(0f, 0f, w - 1f, 0f, w - 1f, h - 1f, 0f, h - 1f)
        for (i in 0 until 8 step 2) {
            if (abs(q[i] - frame[i]) > w * 0.03f) return false
            if (abs(q[i + 1] - frame[i + 1]) > h * 0.03f) return false
        }
        return true
    }

    private fun crop(src: Bitmap, box: RectF): Bitmap? {
        val x = box.left.roundToInt().coerceIn(0, src.width - 1)
        val y = box.top.roundToInt().coerceIn(0, src.height - 1)
        val r = box.right.roundToInt().coerceIn(x + 1, src.width)
        val b = box.bottom.roundToInt().coerceIn(y + 1, src.height)
        if (r - x < 4 || b - y < 4) return null
        return Bitmap.createBitmap(src, x, y, r - x, b - y)
    }

    private fun rotate(src: Bitmap, degrees: Int): Bitmap {
        val deg = ((degrees % 360) + 360) % 360
        if (deg == 0) return src
        val m = Matrix()
        m.postRotate(deg.toFloat())
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    private fun scale(src: Bitmap, w: Int, h: Int): Bitmap {
        if (src.width == w && src.height == h) return src
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    private fun scaleLong(src: Bitmap, edge: Int): Bitmap {
        val (w, h) = fitEdge(src.width, src.height, edge)
        return scale(src, w, h)
    }

}
