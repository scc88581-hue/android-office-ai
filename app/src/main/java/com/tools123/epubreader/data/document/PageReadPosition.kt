package com.tools123.epubreader.data.document

import kotlin.math.roundToInt

object PageReadPosition {

    fun pageFor(chapterIndex: Int, ratio: Float, pagesPerChapter: Int): Int {
        val size = pagesPerChapter.coerceAtLeast(1)
        val within = (ratio.coerceIn(0f, 1f) * size).roundToInt().coerceIn(0, size - 1)
        return chapterIndex.coerceAtLeast(0) * size + within
    }

    fun chapterFor(page: Int, pagesPerChapter: Int, chapterCount: Int): Int {
        if (chapterCount <= 0) return 0
        val size = pagesPerChapter.coerceAtLeast(1)
        return (page.coerceAtLeast(0) / size).coerceIn(0, chapterCount - 1)
    }

    fun ratioInChapter(page: Int, pagesPerChapter: Int): Float {
        val size = pagesPerChapter.coerceAtLeast(1)
        return (page.coerceAtLeast(0) % size) / size.toFloat()
    }
}
