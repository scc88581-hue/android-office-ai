package com.tools123.epubreader.data.document

import com.tools123.epubreader.core.StubUiText
import org.junit.Assert.*
import org.junit.Test

class TxtNovelTest {
    @Test fun recognizesNovelChapterVariantsAndRejectsNarrative() {
        listOf("第一千零二章 雨夜", "第１２章 归来", "正文 第一章 初见", "【第二回 风起】",
            "Chapter One", "CHAPTER XXIV: Arrival", "番外一", "终章", "125、夜行").forEach {
            assertTrue(it, TextDocumentConverter.isHeading(it))
        }
        listOf("第一章讲述了故事的开始。", "第一章 讲述了故事的开始。", "后记得给他回信", "Chapter Index", "序言中提到的人物",
            "他说：“第一章结束了。”").forEach { assertFalse(it, TextDocumentConverter.isHeading(it)) }
    }

    @Test fun preservesChineseParagraphsAndJoinsWrappedEnglish() {
        val blocks = TextDocumentConverter.convert("第一章 开始\n他推开窗。\n“你好。”她说。\n\nA sentence that is\nwrapped across lines.\n")
        assertEquals(4, blocks.size)
        assertEquals("<p>他推开窗。</p>", blocks[1].html)
        assertTrue(blocks.last().html.contains("is wrapped"))
    }

    @Test fun longSingleParagraphIsBoundedWithoutLosingUnicode() {
        val source = ("长篇😀小说<&>".repeat(15000))
        val blocks = TextDocumentConverter.convert(source)
        assertTrue(blocks.size > 40)
        assertTrue(blocks.all { it.html.length <= TextDocumentConverter.MAX_PARAGRAPH_CHARS * 5 + 7 })
        val roundTrip = blocks.joinToString("") { org.jsoup.Jsoup.parse(it.html).text() }
        assertEquals(source, roundTrip)
        val chapters = Chapterizer.chapterize(blocks, StubUiText())
        assertTrue(chapters.size > 5)
        assertTrue(chapters.all { it.bodyHtml.length < 35_000 })
    }

    @Test fun codecsCoverChineseLegacyAndUnicodeWithoutTreatingProseAsHtml() {
        val source = "第一章 Test\n中文小说。\n第二章 End"
        for (name in listOf("UTF-8", "GB2312", "GB18030", "UTF-16LE", "UTF-16BE")) {
            assertEquals(name, source, SourceTextCodec.decode(source.toByteArray(charset(name)), false))
        }
        val text = "charset=iso-8859-1 是书中的例子，不是文件编码。"
        assertEquals(text, SourceTextCodec.decode(text.toByteArray(), false))
        for ((name, bom) in listOf("UTF-32LE" to byteArrayOf(-1,-2,0,0), "UTF-32BE" to byteArrayOf(0,0,-2,-1))) {
            assertEquals(source, SourceTextCodec.decode(bom + source.toByteArray(charset(name))))
        }
    }

    @Test fun multiMegabyteNovelKeepsAllChaptersAndBoundedLayoutUnits() {
        val source = buildString {
            for (chapter in 1..1500) {
                append("第${chapter}章 长夜\n")
                repeat(35) { append("他沿着街道走向远处，窗外的雨声渐渐清晰。每一段文字都应该完整保留，而不是合成一个巨大的段落。\n") }
            }
        }
        val start = System.nanoTime()
        val blocks = TextDocumentConverter.convert(source)
        val chapters = Chapterizer.chapterize(blocks, StubUiText())
        assertEquals(1500, chapters.size)
        assertEquals(1500 * 36, blocks.size)
        assertTrue(chapters.all { it.bodyHtml.length < 20_000 })
        println("TXT benchmark: bytes=${source.toByteArray().size}, chapters=${chapters.size}, ms=${(System.nanoTime()-start)/1_000_000}")
    }
}
