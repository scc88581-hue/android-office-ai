package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.core.StubUiText
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.document.DocumentConverter
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JsonSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun preserves_original_source_and_decodes_utf16() {
        val text = "{\"名称\":9007199254740993}"
        val file = tmp.newFile("utf16.json")
        file.writeBytes(byteArrayOf(0xff.toByte(), 0xfe.toByte()) + text.toByteArray(Charsets.UTF_16LE))
        val before = file.readBytes()
        assertEquals(text, readJsonSource(file).toString(Charsets.UTF_8))
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun empty_and_invalid_json_can_be_imported_for_diagnostics() {
        listOf("{}", "[]", "null", "", "{\"broken\":}").forEachIndexed { i, text ->
            val file = tmp.newFile("sample$i.json").apply { writeText(text) }
            val result = DocumentConverter.convert(BookFormat.JSON, file, tmp.newFolder(), StubUiText())
            assertTrue(result.chapters.isNotEmpty())
            assertEquals(text, readJsonSource(file).toString(Charsets.UTF_8))
        }
    }
}
