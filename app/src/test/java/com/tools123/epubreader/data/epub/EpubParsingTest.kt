package com.tools123.epubreader.data.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EpubParsingTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun extractValid(): File {
        val epub = File(tmp.root, "book.epub")
        EpubFixtures.writeValidEpub(epub)
        val dest = File(tmp.root, "out")
        EpubExtractor.extract(epub, dest)
        return dest
    }

    private fun rootWithContainer(name: String): File {
        val root = File(tmp.root, name)
        File(root, "META-INF").mkdirs()
        File(root, "OEBPS").mkdirs()
        File(root, "META-INF/container.xml").writeText(EpubFixtures.CONTAINER)
        return root
    }

    private fun writeOpf(root: File, xml: String = EpubFixtures.OPF) {
        File(root, "OEBPS/content.opf").writeText(xml)
    }

    private fun parseOpf(root: File): OpfDocument = OpfParser.parse(root, "OEBPS/content.opf")

    @Test
    fun extracts_all_entries() {
        val root = extractValid()
        assertTrue(File(root, "META-INF/container.xml").exists())
        assertTrue(File(root, "OEBPS/text/ch2.xhtml").exists())
    }

    @Test
    fun rejects_zip_slip_entry_and_cleans_up() {
        val epub = File(tmp.root, "evil.epub")
        EpubFixtures.writeZipSlipEpub(epub)
        val dest = File(tmp.root, "evil-out")
        try {
            EpubExtractor.extract(epub, dest)
            throw AssertionError("expected EpubException")
        } catch (expected: EpubException) {
            assertFalse(File(tmp.root.parentFile, "evil.txt").exists())
            assertFalse(dest.exists())
        }
    }

    @Test
    fun rejects_backslash_zip_slip_entry() {
        val epub = File(tmp.root, "evil-backslash.epub")
        EpubFixtures.writeBackslashSlipEpub(epub)
        val dest = File(tmp.root, "evil-backslash-out")
        try {
            EpubExtractor.extract(epub, dest)
            throw AssertionError("expected EpubException")
        } catch (expected: EpubException) {
            assertFalse(File(tmp.root.parentFile, "evil.txt").exists())
            assertFalse(dest.exists())
        }
    }

    @Test
    fun rejects_absolute_zip_entry() {
        val epub = File(tmp.root, "evil-absolute.epub")
        EpubFixtures.writeAbsoluteEntryEpub(epub)
        val dest = File(tmp.root, "evil-absolute-out")
        try {
            EpubExtractor.extract(epub, dest)
            throw AssertionError("expected EpubException")
        } catch (expected: EpubException) {
            assertFalse(File(tmp.root, "evil.txt").exists())
            assertFalse(dest.exists())
        }
    }

    @Test
    fun finds_opf_path() {
        val root = extractValid()
        assertEquals("OEBPS/content.opf", ContainerParser.findOpfPath(root))
    }

    @Test
    fun parses_metadata_and_spine_with_paths_relative_to_root() {
        val root = extractValid()
        val opf = OpfParser.parse(root, "OEBPS/content.opf")
        assertEquals("测试之书", opf.metadata.title)
        assertEquals("张三", opf.metadata.author)
        assertEquals("zh-CN", opf.metadata.language)
        assertEquals("OEBPS/images/cover.jpg", opf.metadata.coverHref)
        assertEquals(listOf("OEBPS/ch1.xhtml", "OEBPS/text/ch2.xhtml"), opf.spine.map { it.href })
        assertEquals("OEBPS/nav.xhtml", opf.navPath)
        assertEquals("OEBPS/toc.ncx", opf.ncxPath)
    }

    @Test
    fun parses_epub3_nav_toc_with_levels() {
        val root = extractValid()
        val opf = OpfParser.parse(root, "OEBPS/content.opf")
        val toc = TocParser.parse(root, opf)
        assertEquals(listOf("第一章", "第一节", "第二章"), toc.map { it.title })
        assertEquals(listOf(0, 1, 0), toc.map { it.level })
        assertEquals("OEBPS/ch1.xhtml#s1", toc[1].href)
    }

    @Test
    fun keeps_fragment_only_toc_hrefs() {
        val root = rootWithContainer("fragment")
        writeOpf(root)
        File(root, "OEBPS/nav.xhtml").writeText(
            """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<body><nav epub:type="toc"><ol><li><a href="#s1">定位</a></li></ol></nav></body></html>"""
        )
        val toc = TocParser.parse(root, parseOpf(root))
        assertEquals("#s1", toc.single().href)
    }

    @Test
    fun falls_back_to_ncx_when_nav_missing() {
        val root = rootWithContainer("ncx-root")
        writeOpf(
            root,
            EpubFixtures.OPF.replace(
                """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""",
                "",
            )
        )
        File(root, "OEBPS/toc.ncx").writeText(
            """<?xml version="1.0"?>
<navMap xmlns="http://www.daisy.org/z3986/2005/ncx/">
  <navPoint><navLabel><text>序</text></navLabel><content src="ch1.xhtml"/>
    <navPoint><navLabel><text>小节</text></navLabel><content src="ch1.xhtml#a"/></navPoint>
  </navPoint>
</navMap>"""
        )
        val opf = parseOpf(root)
        assertNull(opf.navPath)
        assertEquals("OEBPS/toc.ncx", opf.ncxPath)
        val toc = TocParser.parse(root, opf)
        assertEquals(listOf("序", "小节"), toc.map { it.title })
        assertEquals(listOf(0, 1), toc.map { it.level })
    }

    @Test
    fun falls_back_to_ncx_when_nav_is_unparseable() {
        val root = rootWithContainer("broken-nav")
        writeOpf(root)
        File(root, "OEBPS/nav.xhtml").writeText("<html><body><nav epub:type=\"toc\"><ol><li><a href=")
        File(root, "OEBPS/toc.ncx").writeText(
            """<?xml version="1.0"?>
<navMap xmlns="http://www.daisy.org/z3986/2005/ncx/">
  <navPoint><navLabel><text>序</text></navLabel><content src="ch1.xhtml"/></navPoint>
</navMap>"""
        )
        val toc = TocParser.parse(root, parseOpf(root))
        assertEquals(listOf("序"), toc.map { it.title })
    }

    @Test
    fun ignores_non_toc_nav_and_uses_ncx() {
        val root = rootWithContainer("landmarks-nav")
        writeOpf(root)
        File(root, "OEBPS/nav.xhtml").writeText(
            """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<body><nav epub:type="landmarks"><ol><li><a href="ch1.xhtml">封面</a></li></ol></nav></body></html>"""
        )
        File(root, "OEBPS/toc.ncx").writeText(
            """<?xml version="1.0"?>
<navMap xmlns="http://www.daisy.org/z3986/2005/ncx/">
  <navPoint><navLabel><text>序</text></navLabel><content src="ch1.xhtml"/></navPoint>
</navMap>"""
        )
        val toc = TocParser.parse(root, parseOpf(root))
        assertEquals(listOf("序"), toc.map { it.title })
    }

    @Test
    fun parses_prefixed_ncx() {
        val root = rootWithContainer("prefixed-ncx")
        writeOpf(
            root,
            EpubFixtures.OPF.replace(
                """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""",
                "",
            )
        )
        File(root, "OEBPS/toc.ncx").writeText(
            """<?xml version="1.0"?>
<ncx:navMap xmlns:ncx="http://www.daisy.org/z3986/2005/ncx/">
  <ncx:navPoint><ncx:navLabel><ncx:text>序</ncx:text></ncx:navLabel><ncx:content src="ch1.xhtml"/></ncx:navPoint>
</ncx:navMap>"""
        )
        val toc = TocParser.parse(root, parseOpf(root))
        assertEquals(listOf("序"), toc.map { it.title })
    }

    @Test
    fun falls_back_to_meta_cover() {
        val root = rootWithContainer("meta-cover")
        writeOpf(root, EpubFixtures.OPF.replace(""" properties="cover-image"""", ""))
        assertEquals("OEBPS/images/cover.jpg", parseOpf(root).metadata.coverHref)
    }

    @Test
    fun leaves_title_null_when_missing_or_blank() {
        val missing = rootWithContainer("no-title")
        writeOpf(missing, EpubFixtures.OPF.replace("<dc:title>测试之书</dc:title>", ""))
        assertNull(parseOpf(missing).metadata.title)

        val blank = rootWithContainer("blank-title")
        writeOpf(blank, EpubFixtures.OPF.replace("<dc:title>测试之书</dc:title>", "<dc:title>   </dc:title>"))
        assertNull(parseOpf(blank).metadata.title)
    }

    @Test
    fun derives_toc_from_spine_when_nav_and_ncx_missing() {
        val root = rootWithContainer("spine-toc")
        writeOpf(
            root,
            EpubFixtures.OPF
                .replace(
                    """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""",
                    "",
                )
                .replace(
                    """<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""",
                    "",
                )
                .replace(" toc=\"ncx\"", "")
        )
        val opf = parseOpf(root)
        assertNull(opf.navPath)
        assertNull(opf.ncxPath)
        val spineToc = TocParser.parse(root, opf)
        assertEquals(2, spineToc.size)
        assertEquals(listOf(null, null), spineToc.map { it.title })
    }

    @Test
    fun decodes_percent_encoded_hrefs() {
        val root = rootWithContainer("percent")
        writeOpf(root, EpubFixtures.OPF.replace("images/cover.jpg", "images/my%20cover.jpg"))
        assertEquals("OEBPS/images/my cover.jpg", parseOpf(root).metadata.coverHref)
    }

    @Test
    fun rejects_escaping_manifest_href() {
        val root = rootWithContainer("escape-manifest")
        writeOpf(root, EpubFixtures.OPF.replace("href=\"ch1.xhtml\"", "href=\"../../../etc/passwd\""))
        try {
            parseOpf(root)
            throw AssertionError("expected EpubException")
        } catch (expected: EpubException) {
            assertNotNull(expected.text)
        }
    }

    @Test
    fun rejects_escaping_container_path() {
        for (fullPath in listOf("../evil.opf", "/evil.opf")) {
            val root = rootWithContainer("bad-container-${fullPath.hashCode()}")
            File(root, "META-INF/container.xml").writeText(
                EpubFixtures.CONTAINER.replace("OEBPS/content.opf", fullPath)
            )
            try {
                ContainerParser.findOpfPath(root)
                throw AssertionError("expected EpubException for $fullPath")
            } catch (expected: EpubException) {
                assertNotNull(expected.text)
            }
        }
    }

    @Test
    fun throws_for_missing_container() {
        val root = File(tmp.root, "empty")
        root.mkdirs()
        try {
            ContainerParser.findOpfPath(root)
            throw AssertionError("expected EpubException")
        } catch (expected: EpubException) {
            assertNotNull(expected.text)
        }
    }
}
