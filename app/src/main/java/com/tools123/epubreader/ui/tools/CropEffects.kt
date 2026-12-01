package com.tools123.epubreader.ui.tools

internal enum class CropFilter(private val labelRes: Int) {
    COLOR(com.tools123.epubreader.R.string.cropfilter_color), GRAY(com.tools123.epubreader.R.string.cropfilter_gray), DOCUMENT(com.tools123.epubreader.R.string.cropfilter_document), INVERT(com.tools123.epubreader.R.string.cropfilter_invert);
    val label get() = com.tools123.epubreader.ui.i18n.uiText(labelRes)
}

/** One matrix is shared by the live preview and exported OCR input. Never edits the source. */
internal fun cropColorMatrix(filter: CropFilter, brightness: Float, contrast: Float): FloatArray {
    val gray = filter == CropFilter.GRAY || filter == CropFilter.DOCUMENT
    val sign = if (filter == CropFilter.INVERT) -1f else 1f
    val gain = contrast.coerceIn(0.6f, 2f)
    val offset = 128f * (1f - gain) + brightness.coerceIn(-0.3f, 0.3f) * 255f +
        if (filter == CropFilter.INVERT) 255f * gain else 0f
    val luminance = floatArrayOf(0.2126f, 0.7152f, 0.0722f)
    return FloatArray(20).apply {
        for (row in 0..2) {
            for (col in 0..2) this[row * 5 + col] = sign * gain * if (gray) luminance[col] else if (row == col) 1f else 0f
            this[row * 5 + 4] = offset
        }
        this[18] = 1f
    }
}
