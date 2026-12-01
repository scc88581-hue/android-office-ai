package com.tools123.epubreader.data.text

import org.junit.Assert.assertEquals
import org.junit.Test

class PastedTextNormalizerTest {
    private val line = "This book provides a detailed introduction"
    @Test fun joinsWrappedProseAndIsIdempotent() {
        val expected = "$line to machine learning and its applications."
        assertEquals(expected, PastedTextNormalizer.merge("$line\nto machine learning and its applications."))
        assertEquals(expected, PastedTextNormalizer.merge(expected))
    }
    @Test fun keepsHeadingsListsParagraphsAndIndentation() {
        val raw = "Introduction\n$line\nto machine learning.\n\nChapter 2\n1. First item\n2. Second item\n  indented paragraph\n下一章节\n正文"
        assertEquals(raw.replace("$line\nto", "$line to"), PastedTextNormalizer.merge(raw))
    }
    @Test fun protectsCodeTablesAndShortVerse() {
        val raw = "```text\n$line\nto machine learning\n```\nName | Value\none | two\nRoses are red\nviolets are blue"
        assertEquals(raw, PastedTextNormalizer.merge(raw))
    }
    @Test fun keepsSentenceAndTitleBoundaries() {
        val raw = "$line.\nanother paragraph begins here\n$line\nImportant Notes\n$line\n新的章节"
        assertEquals(raw, PastedTextNormalizer.merge(raw))
    }
    @Test fun joinsChineseWithoutSpaces() {
        assertEquals("这是一段从电子文档中复制出来并且被页面宽度截断的正文内容，后面仍然是同一句话。",
            PastedTextNormalizer.merge("这是一段从电子文档中复制出来并且被页面宽度截断的\n正文内容，后面仍然是同一句话。"))
    }
    @Test fun handlesCrLfAndPreservesCompoundHyphens() {
        assertEquals("$line to well-known methods.", PastedTextNormalizer.merge("$line to well-\r\nknown methods."))
        assertEquals("$line to translation.", PastedTextNormalizer.merge("$line to transla\u00ad\ntion."))
    }
}
