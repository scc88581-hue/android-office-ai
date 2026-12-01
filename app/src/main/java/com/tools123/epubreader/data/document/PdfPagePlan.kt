package com.tools123.epubreader.data.document

object PdfPagePlan {

    const val PAGES_PER_CHAPTER = 3

    const val MAX_PAGES = 500

    data class Chapter(val number: Int, val pages: List<Int>)

    data class Plan(val chapters: List<Chapter>, val pagesImported: Int, val pagesSkipped: Int)

    fun plan(pageCount: Int, limit: Int = MAX_PAGES): Plan {
        if (pageCount <= 0) return Plan(emptyList(), 0, 0)
        val imported = pageCount.coerceAtMost(limit)
        val chapters = mutableListOf<Chapter>()
        var page = 1
        var number = 1
        while (page <= imported) {
            val pages = (page until minOf(page + PAGES_PER_CHAPTER, imported + 1)).toList()
            chapters += Chapter(number, pages)
            page += PAGES_PER_CHAPTER
            number++
        }
        return Plan(chapters, imported, pageCount - imported)
    }
}
