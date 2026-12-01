package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.data.db.ChapterEntity
import com.tools123.epubreader.data.prefs.ReadingStyle
import com.tools123.epubreader.data.prefs.TranslationMode
import com.tools123.epubreader.data.repo.ChapterPayload
import org.junit.Assert.*
import org.junit.Test

class EbookEngineSessionTest {
    private fun session(uiLanguage: String = "en", textLanguage: String? = null): EbookEngineSession {
        val template = javaClass.classLoader!!.getResourceAsStream("reader.html")!!.bufferedReader().use { it.readText() }
        return EbookEngineSession("book", listOf(ChapterEntity(bookId = "book", href = "text/ch1.xhtml",
            spineIndex = 0, title = "Chapter", tocLevel = 0, plainText = "Source")), template,
            ReadingStyle(), TranslationMode.TRANSLATION, uiLanguage, emptyMap()) {
            EngineChapter(ChapterPayload("<p data-pid=\"p0\">Source</p><img src=\"../images/a.png\"/>",
                "https://appassets.androidplatform.net/book/book/text/", emptyList()), mapOf("p0" to "Translated"), textLanguage)
        }
    }

    @Test fun localContinuousManifestAndChapterPreserveExtensions() {
        val session = session()
        val item = session.manifest().getJSONArray("spineItems").getJSONObject(0)
        assertEquals("scrolled-continuous", item.getString("renditionFlow"))
        assertEquals(session.chapterUrl(0), item.getString("href"))
        val html = session.chapterHtml(0)
        assertTrue(html.contains("data-pid=\"i0:p0\""))
        assertTrue(html.contains("window.readerEngineChapter=0;"))
        assertEquals("Translated", org.jsoup.Jsoup.parse(html).selectFirst("p.tr-hidden + p.tr-block[data-reader-prose]")?.text())
        assertTrue(html.contains("<base href=\"https://appassets.androidplatform.net/book/book/text/\"/>"))
        assertFalse(html.contains("<meta name=\"viewport\""))
    }

    @Test fun detectedTxtLanguageControlsTypographyIndependentlyOfUiLanguage() {
        val html = session(uiLanguage = "zh-CN", textLanguage = "en").chapterHtml(0)
        assertEquals("en", org.jsoup.Jsoup.parse(html).selectFirst("html")?.attr("lang"))
        assertTrue(html.contains("text-align: justify"))
        assertTrue(html.contains("underline dashed currentColor"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfBookChapter() { session().chapterHtml(1) }
}
