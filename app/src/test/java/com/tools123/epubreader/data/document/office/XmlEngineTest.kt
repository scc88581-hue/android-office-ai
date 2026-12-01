package com.tools123.epubreader.data.document.office

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class XmlEngineTest {

    private val part = """
        <?xml version="1.0" encoding="UTF-8"?>
        <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
          <w:body>
            <w:p><w:r><w:t xml:space="preserve">Chapter One</w:t></w:r></w:p>
            <w:p><w:r><w:t>A &amp; B</w:t></w:r></w:p>
          </w:body>
        </w:document>
    """.trimIndent()

    @Test
    fun streaming_parse_keeps_names_attributes_and_text() {
        val root = XmlParse.parse(part)
        assertNotNull(root)
        assertEquals("w:document", root!!.tagName())
        assertEquals(2, root.getElementsByTag("w:p").size)
        val texts = root.getElementsByTag("w:t").map { it.wholeText() }
        assertEquals(listOf("Chapter One", "A & B"), texts)
        assertEquals("preserve", root.getElementsByTag("w:t").first().attr("xml:space"))
    }

    @Test
    fun indentation_inside_a_run_becomes_one_space() {
        // Some documents put the file's own line breaks inside w:t, and the readers expect one space
        // there rather than a line break, the way the previous engine handed it over.
        val root = XmlParse.parse(
            """<w:p xmlns:w="urn:w"><w:r><w:t xml:space="preserve">
                    请用一句话概括文档：
                    </w:t></w:r></w:p>""",
        )
        val text = root!!.getElementsByTag("w:t").first().wholeText()
        assertEquals(" 请用一句话概括文档： ", text)
        assertEquals("请用一句话概括文档：", root.getElementsByTag("w:t").first().text())
    }

    @Test
    fun malformed_part_falls_back_to_the_lenient_reader() {
        val broken = """<w:p xmlns:w="urn:w"><w:r><w:t>Half a sentence</w:t></w:r>"""
        val root = OfficeZip.xml(broken)
        assertEquals(listOf("Half a sentence"), root.getElementsByTag("w:t").map { it.wholeText() })
    }
}
