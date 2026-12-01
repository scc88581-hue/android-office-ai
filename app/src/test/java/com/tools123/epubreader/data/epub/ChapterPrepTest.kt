package com.tools123.epubreader.data.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.jsoup.Jsoup

class ChapterPrepTest {

    @Test
    fun chapterAndNestedLanguagesAreIndependent() {
        val prepared = ChapterPrep.prepare("""<html xml:lang="en"><body lang="ar" dir="rtl"><p xml:lang="ja">春</p></body></html>""")
        assertEquals("ar", prepared.language)
        assertEquals("rtl", prepared.direction)
        assertEquals("ja", Jsoup.parseBodyFragment(prepared.html).selectFirst("p")!!.attr("lang"))
    }

    @Test
    fun aozoraIsScopedToJapaneseProse() {
        val prepared = ChapterPrep.prepare("""<html lang="ja"><body><p>｜東京《とうきょう》と京都《きょうと》</p>
            <p lang="zh">｜東京《とうきょう》《红楼梦》</p><pre>｜東京《とうきょう》</pre>
            <p>春の空［＃「空」に傍点］</p><p>［＃改ページ］</p><p><ruby>空<rt>そら</rt></ruby>［＃未知の注記］</p></body></html>""")
        val body = Jsoup.parseBodyFragment(prepared.html)
        assertEquals("空", body.select(".aozora-emphasis").text())
        assertEquals(1, body.select(".aozora-page-break").size)
        assertEquals(3, body.select("ruby").size)
        assertTrue(body.selectFirst("pre")!!.text().contains("《"))
        assertTrue(body.selectFirst("[lang=zh]")!!.text().contains("《"))
        assertTrue(prepared.plainText.contains("東京と京都"))
        assertTrue(prepared.plainText.contains("［＃未知の注記］"))
        assertEquals(0, body.select("ruby ruby").size)
    }

    @Test
    fun externalWritingModeIsScopedToMatchingRoots() {
        val raw = """<html><head><link rel="stylesheet" href="book.css"/></head><body class="chapter"><p>文本</p></body></html>"""
        assertEquals("vertical-rl", ChapterPrep.prepare(raw) { "/* html{writing-mode:vertical-lr} */ body.chapter{-epub-writing-mode:vertical-rl}" }.writingMode)
        assertEquals(null, ChapterPrep.prepare(raw) { "body.cover{writing-mode:vertical-rl}" }.writingMode)
    }

    private val raw = """<?xml version="1.0"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head><title>t</title></head><body>
<h1>第一章</h1>
<p>第一段。</p>
<p>   </p>
<p onclick="evil()">第二段。</p>
<script>alert(1)</script>
<blockquote>引用</blockquote>
<img src="../images/a.jpg" onerror="x()"/>
</body></html>"""

    @Test
    fun assigns_stable_pids_to_block_elements() {
        val first = ChapterPrep.prepare(raw)
        val second = ChapterPrep.prepare(raw)
        assertEquals(first.html, second.html)
        val doc = Jsoup.parseBodyFragment(first.html)
        val tagged = doc.select("[data-pid]").map { it.attr("data-pid") }
        assertEquals(listOf("p0", "p1", "p2", "p3"), tagged)
        assertEquals(4, first.pidCount)
    }

    @Test
    fun strips_scripts_and_event_attributes() {
        val html = ChapterPrep.prepare(raw).html
        val doc = Jsoup.parseBodyFragment(html)
        assertTrue(doc.select("script, iframe, object, embed, form, input, button").isEmpty())
        assertTrue(doc.select("[onclick], [onerror]").isEmpty())
        assertEquals(0, doc.getAllElements().count { it.attributes().asList().any { a -> a.key.lowercase().startsWith("on") } })
        assertFalse(html.contains("alert(1)"))
    }

    @Test
    fun keeps_relative_resource_paths() {
        val doc = Jsoup.parseBodyFragment(ChapterPrep.prepare(raw).html)
        assertEquals("../images/a.jpg", doc.selectFirst("img")?.attr("src"))
    }

    @Test
    fun plain_text_contains_visible_text_only() {
        val text = ChapterPrep.prepare(raw).plainText
        assertEquals("第一章 第一段。 第二段。 引用", text)
    }

    @Test
    fun returns_empty_payload_for_blank_document() {
        val prepared = ChapterPrep.prepare("<html><body>   </body></html>")
        assertEquals(0, prepared.pidCount)
        assertEquals("", prepared.plainText)
    }

    @Test
    fun recovers_body_less_documents() {
        val prepared = ChapterPrep.prepare("<html><p>x</p></html>")
        assertEquals(1, prepared.pidCount)
        assertEquals("x", prepared.plainText)
        val doc = Jsoup.parseBodyFragment(prepared.html)
        assertEquals(listOf("p0"), doc.select("[data-pid]").map { it.attr("data-pid") })
        assertEquals("x", doc.selectFirst("[data-pid]")?.text())
    }

    @Test
    fun prepare_is_idempotent() {
        val once = ChapterPrep.prepare(raw)
        val twice = ChapterPrep.prepare(once.html)
        assertEquals(once.html, twice.html)
        assertEquals(once.pidCount, twice.pidCount)
    }

    @Test
    fun annotates_only_innermost_blocks() {
        val quote = ChapterPrep.prepare("<html><body><blockquote><p>outer</p></blockquote></body></html>")
        assertEquals(1, quote.pidCount)
        assertEquals(listOf("p0"), Jsoup.parseBodyFragment(quote.html).select("[data-pid]").map { it.attr("data-pid") })

        val list = ChapterPrep.prepare("<html><body><ul><li><p>a</p></li><li>b</li></ul></body></html>")
        assertEquals(2, list.pidCount)
        val doc = Jsoup.parseBodyFragment(list.html)
        assertEquals(listOf("p0", "p1"), doc.select("[data-pid]").map { it.attr("data-pid") })
        assertEquals(listOf("a", "b"), doc.select("[data-pid]").map { it.text() })
    }

    @Test
    fun treats_div_as_translatable_block() {
        val div = ChapterPrep.prepare("<html><body><div>hello</div></body></html>")
        assertEquals(1, div.pidCount)
        val divDoc = Jsoup.parseBodyFragment(div.html)
        assertEquals(listOf("p0"), divDoc.select("[data-pid]").map { it.attr("data-pid") })
        assertEquals("hello", divDoc.selectFirst("[data-pid]")?.text())

        val nested = ChapterPrep.prepare("<html><body><div><p>x</p></div></body></html>")
        assertEquals(1, nested.pidCount)
        val nestedDoc = Jsoup.parseBodyFragment(nested.html)
        assertEquals(listOf("p"), nestedDoc.select("[data-pid]").map { it.tagName() })
        assertEquals("x", nestedDoc.selectFirst("[data-pid]")?.text())

        val imageOnly = ChapterPrep.prepare("<html><body><div><img src=\"a.jpg\"/></div></body></html>")
        assertEquals(0, imageOnly.pidCount)
        assertTrue(Jsoup.parseBodyFragment(imageOnly.html).select("[data-pid]").isEmpty())
    }

    @Test
    fun normalizes_non_breaking_spaces() {
        val text = ChapterPrep.prepare("<html><body><p>a\u00A0b</p></body></html>").plainText
        assertEquals("a b", text)
        assertFalse(text.contains('\u00A0'))
    }

    @Test
    fun drops_javascript_urls_and_refresh_meta() {
        val prepared = ChapterPrep.prepare(
            """<html><head><base href="http://evil/"/>
<meta http-equiv="refresh" content="0;url=http://evil/"/>
</head><body><p><a href="javascript:evil()">x</a></p></body></html>""",
        )
        val doc = Jsoup.parseBodyFragment(prepared.html)
        assertTrue(doc.select("base").isEmpty())
        assertTrue(doc.select("meta").isEmpty())
        assertEquals("", doc.selectFirst("a")?.attr("href"))
        assertFalse(prepared.html.contains("javascript:"))
        assertEquals("x", prepared.plainText)
    }
}
