package com.tools123.epubreader.data.epub

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object EpubFixtures {

    const val CONTAINER = """<?xml version="1.0"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""

    const val OPF = """<?xml version="1.0"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:title>测试之书</dc:title>
    <dc:creator>张三</dc:creator>
    <dc:language>zh-CN</dc:language>
    <meta name="cover" content="cover-img"/>
  </metadata>
  <manifest>
    <item id="cover-img" href="images/cover.jpg" media-type="image/jpeg" properties="cover-image"/>
    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
    <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
    <item id="c2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
  </manifest>
  <spine toc="ncx">
    <itemref idref="c1"/>
    <itemref idref="c2"/>
  </spine>
</package>"""

    const val NAV = """<?xml version="1.0"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<body><nav epub:type="toc"><ol>
  <li><a href="ch1.xhtml">第一章</a>
    <ol><li><a href="ch1.xhtml#s1">第一节</a></li></ol>
  </li>
  <li><a href="text/ch2.xhtml">第二章</a></li>
</ol></nav></body></html>"""

    const val CH1 = """<?xml version="1.0"?>
<html xmlns="http://www.w3.org/1999/xhtml"><body>
<h1>第一章</h1>
<p id="s1">第一段。</p><p>第二段。</p>
<script>alert(1)</script>
<p onclick="evil()">第三段。</p>
<p>   </p>
</body></html>"""

    const val CH2 = """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>第二章正文。</p></body></html>"""

    fun writeValidEpub(target: File) {
        target.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream()).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put("META-INF/container.xml", CONTAINER)
            put("OEBPS/content.opf", OPF)
            put("OEBPS/nav.xhtml", NAV)
            put("OEBPS/ch1.xhtml", CH1)
            put("OEBPS/text/ch2.xhtml", CH2)
            put("OEBPS/images/cover.jpg", "fake-jpeg")
        }
    }

    fun writeZipSlipEpub(target: File) = writeSlipEpub(target, "../../evil.txt")

    fun writeBackslashSlipEpub(target: File) = writeSlipEpub(target, "..\\..\\evil.txt")

    fun writeAbsoluteEntryEpub(target: File) = writeSlipEpub(target, "/evil.txt")

    fun writeSlipEpub(target: File, entryName: String) {
        target.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("META-INF/container.xml"))
            zip.write(CONTAINER.toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(entryName))
            zip.write("pwned".toByteArray())
            zip.closeEntry()
        }
    }
}
