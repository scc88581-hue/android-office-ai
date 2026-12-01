package com.tools123.epubreader.data.repo

import com.tools123.epubreader.core.StubUiText
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class KindleChaptersTest {
    @get:Rule val tmp = TemporaryFolder()
    @Test fun splitsNestedAnchorsWithoutLosingTextImagesOrFootnotes() {
        val root = tmp.root
        File(root, "META-INF").mkdirs()
        File(root, "META-INF/container.xml").writeText("""<container><rootfiles><rootfile full-path="content.opf"/></rootfiles></container>""")
        File(root, "content.opf").writeText("""<package><metadata><title>Novel</title></metadata><manifest><item id="body" href="body.html" media-type="application/xhtml+xml"/><item id="toc" href="toc.ncx" media-type="application/x-dtbncx+xml"/></manifest><spine toc="toc"><itemref idref="body"/></spine></package>""")
        File(root, "toc.ncx").writeText("""<ncx><navMap><navPoint><navLabel><text>One</text></navLabel><content src="body.html#one"/></navPoint><navPoint><navLabel><text>Two</text></navLabel><content src="body.html#two"/></navPoint></navMap></ncx>""")
        File(root, "body.html").writeText("""<html><head><link rel="stylesheet" href="style.css"/></head><body><p>Preface.</p><section id="wrapper"><h1 id="one">First</h1><p>Alpha <a href="#note">note</a>.</p><img src="image.jpg"/><div><h1 id="two">Second</h1><p>Beta.</p><p id="note">Footnote.</p><a href="body.html#one">Back</a></div></section></body></html>""")
        val original = EpubBookBuilder.build(root, StubUiText())
        val result = KindleChapters.split(root, original)
        assertEquals(3, result.chapters.size)
        assertEquals(listOf("One", "Two"), result.chapters.drop(1).map { it.title })
        assertEquals(original.chapters.single().plainText.filterNot { it.isWhitespace() },
            result.chapters.joinToString("") { it.plainText }.filterNot { it.isWhitespace() })
        val one = File(root, result.chapters[1].href).readText()
        val two = File(root, result.chapters[2].href).readText()
        assertTrue(one.contains("image.jpg"))
        assertTrue(one.contains("style.css"))
        assertTrue(one.contains("body-kindle-2.html#note"))
        assertTrue(two.contains("body-kindle-1.html#one"))
        assertFalse(two.contains("id=\"wrapper\""))
        assertTrue(File(root, "body.html").isFile)
    }
}
