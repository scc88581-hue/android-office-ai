package com.tools123.epubreader.data.document

import com.tools123.epubreader.R
import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.data.pdf.PdfPages

object PdfChapters {

    fun chapterHtml(pages: List<Int>, totalPages: Int? = null): String = pages.joinToString("\n") { page ->
        val label = totalPages?.let { "$page/$it" } ?: page.toString()
        "<p class=\"pdf-page\">" +
            "<img class=\"pdf-page\" src=\"${PdfPages.source(page)}\"/>" +
            "<span class=\"pdf-page-num\">$label</span>" +
            "</p>"
    }

    fun chapterTitle(firstPage: Int, lastPage: Int, uiText: UiText): String =
        if (firstPage == lastPage) {
            uiText.get(R.string.pdf_page_title, firstPage)
        } else {
            uiText.get(R.string.pdf_pages_title, firstPage, lastPage)
        }

    fun toConvertedChapters(plan: PdfPagePlan.Plan, uiText: UiText): List<ConvertedChapter> =
        plan.chapters.map { chapter ->
            ConvertedChapter(
                title = chapterTitle(chapter.pages.first(), chapter.pages.last(), uiText),
                bodyHtml = chapterHtml(chapter.pages, plan.pagesImported),
            )
        }
}
