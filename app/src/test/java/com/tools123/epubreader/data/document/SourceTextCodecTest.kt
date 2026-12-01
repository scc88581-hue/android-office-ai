package com.tools123.epubreader.data.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class SourceTextCodecTest {
    @Test fun shiftJisAozoraDoesNotFallThroughToChineseDecoding() {
        val source = "青空文庫のテスト。｜東京《とうきょう》"
        assertEquals(source, SourceTextCodec.decode(source.toByteArray(java.nio.charset.Charset.forName("Shift_JIS")), false))
    }


    @Test
    fun plain_utf8_is_read_as_it_is() {
        val bytes = "第一章 开始 — «café»".toByteArray(StandardCharsets.UTF_8)
        assertEquals("第一章 开始 — «café»", SourceTextCodec.decode(bytes))
    }

    @Test
    fun a_byte_order_mark_is_read_and_removed() {
        val withMark = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "héllo".toByteArray(StandardCharsets.UTF_8)
        assertEquals("héllo", SourceTextCodec.decode(withMark))

        val littleEndian = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            "héllo".toByteArray(StandardCharsets.UTF_16LE)
        assertEquals("héllo", SourceTextCodec.decode(littleEndian))
    }

    @Test
    fun a_declared_encoding_wins_over_the_guess() {
        val html = """<html><head><meta charset="gb18030"></head><body>中文测试</body></html>"""
        val bytes = html.toByteArray(charset("GB18030"))
        val decoded = SourceTextCodec.decode(bytes)
        assertTrue(decoded.contains("中文测试"))
    }

    @Test
    fun chinese_that_is_not_utf8_is_read_as_gb18030() {
        val bytes = "中文测试段落".toByteArray(charset("GB18030"))
        assertEquals("中文测试段落", SourceTextCodec.decode(bytes))
    }

    @Test
    fun windows_line_endings_become_one_kind() {
        assertEquals("a\nb\nc", SourceTextCodec.decode("a\r\nb\rc".toByteArray(StandardCharsets.UTF_8)))
    }

    @Test
    fun a_declaration_is_only_acted_on_when_the_charset_exists() {
        assertEquals(StandardCharsets.UTF_8, SourceTextCodec.declaredCharset("""charset="utf-8""""))
        assertEquals(
            StandardCharsets.ISO_8859_1,
            SourceTextCodec.declaredCharset("""Content-Type: text/html; charset=iso-8859-1"""),
        )
        assertNull(SourceTextCodec.declaredCharset("""charset=not-a-charset-at-all"""))
        assertNull(SourceTextCodec.declaredCharset("no declaration here"))
    }
}
