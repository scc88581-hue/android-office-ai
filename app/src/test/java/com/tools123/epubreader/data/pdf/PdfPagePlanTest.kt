package com.tools123.epubreader.data.pdf

import com.tools123.epubreader.core.StubUiText
import com.tools123.epubreader.data.document.PdfChapters
import com.tools123.epubreader.data.document.PdfPagePlan
import com.tools123.epubreader.data.epub.ChapterPrep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPagePlanTest {

    private val uiText = StubUiText()

    @Test
    fun pages_group_into_chapters_of_three() {
        val plan = PdfPagePlan.plan(7)

        assertEquals(3, plan.chapters.size)
        assertEquals(listOf(1, 2, 3), plan.chapters[0].pages)
        assertEquals(listOf(4, 5, 6), plan.chapters[1].pages)
        assertEquals(listOf(7), plan.chapters[2].pages)
        assertEquals(7, plan.pagesImported)
        assertEquals(0, plan.pagesSkipped)
    }

    @Test
    fun a_very_long_pdf_says_which_pages_it_left_out() {
        val plan = PdfPagePlan.plan(737)

        assertEquals(PdfPagePlan.MAX_PAGES, plan.pagesImported)
        assertEquals(737 - PdfPagePlan.MAX_PAGES, plan.pagesSkipped)
        assertEquals(listOf(499, 500), plan.chapters.last().pages)
    }

    @Test
    fun a_pdf_without_pages_makes_no_chapters() {
        assertTrue(PdfPagePlan.plan(0).chapters.isEmpty())
        assertTrue(PdfPagePlan.plan(-3).chapters.isEmpty())
    }

    @Test
    fun a_page_is_named_the_way_a_chapter_points_at_it() {
        assertEquals("page-0007.jpg", PdfPages.fileName(7))
        assertEquals("../pages/page-0007.jpg", PdfPages.source(7))
        assertEquals(7, PdfPages.pageOf("pages/page-0007.jpg"))
        assertNull(PdfPages.pageOf("images/page-0007.jpg"))
        assertNull(PdfPages.pageOf("pages/cover.jpg"))
    }

    @Test
    fun a_page_reference_stays_inside_the_book_folder() {
        assertEquals("pages/page-0001.jpg", PdfPages.normalizePath("../pages/page-0001.jpg"))
        assertEquals("pages/page-0001.jpg", PdfPages.normalizePath("pages/page-0001.jpg"))
        assertEquals("pages/page-0001.jpg", PdfPages.normalizePath("./pages/../pages/page-0001.jpg"))
        assertEquals("pages/page-0001.jpg", PdfPages.normalizePath("../../pages/page-0001.jpg"))
        assertNull(PdfPages.normalizePath(".."))
        assertNull(PdfPages.normalizePath(""))
        assertNull(PdfPages.normalizePath("C:/windows/win.ini"))
    }

    @Test
    fun a_chapter_holds_its_page_pictures_and_their_numbers() {
        val html = PdfChapters.chapterHtml(listOf(7, 8))

        assertTrue(html.contains("<img class=\"pdf-page\" src=\"../pages/page-0007.jpg\"/>"))
        assertTrue(html.contains("<span class=\"pdf-page-num\">8</span>"))
    }

    @Test
    fun every_page_of_a_chapter_gets_its_own_paragraph_id() {
        val prepared = ChapterPrep.prepare("<body>${PdfChapters.chapterHtml(listOf(1, 2, 3))}</body>")

        assertEquals(3, prepared.pidCount)
        assertTrue(prepared.html.contains("data-pid=\"p0\""))
        assertTrue(prepared.html.contains("data-pid=\"p2\""))
    }

    @Test
    fun a_chapter_of_several_pages_is_named_after_its_range() {
        assertEquals("pdf_pages_title(7, 9)", PdfChapters.chapterTitle(7, 9, uiText))
        assertEquals("pdf_page_title(7)", PdfChapters.chapterTitle(7, 7, uiText))
    }

    @Test
    fun the_plan_titles_every_chapter_it_made() {
        val chapters = PdfChapters.toConvertedChapters(PdfPagePlan.plan(7), uiText)

        assertEquals(
            listOf("pdf_pages_title(1, 3)", "pdf_pages_title(4, 6)", "pdf_page_title(7)"),
            chapters.map { chapter -> chapter.title },
        )
    }
}
