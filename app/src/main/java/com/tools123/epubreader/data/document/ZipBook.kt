package com.tools123.epubreader.data.document

import java.io.File
import java.util.zip.ZipFile
import org.jsoup.Jsoup

/** A single ebook or Gutenberg HTML/text bundle, with bounded extraction. */
object ZipBook {
    data class Source(val file: File, val format: BookFormat)
    fun unpack(archive: File, directory: File): Source {
        directory.mkdirs()
        val root = directory.canonicalFile
        var total = 0L
        val files = mutableListOf<File>()
        ZipFile(archive).use { zip ->
            require(zip.size() <= 5000) { "压缩包文件过多" }
            // An EPUB downloaded with a .zip extension is already a book container.
            if (zip.getEntry("META-INF/container.xml") != null) return Source(archive, BookFormat.EPUB)
            zip.entries().asSequence().forEach { entry ->
                val name = entry.name.replace('\\', '/')
                require(!name.startsWith('/') && !Regex("^[A-Za-z]:").containsMatchIn(name)) { "压缩包路径无效" }
                val file = File(root, name).canonicalFile
                require(file.toPath().startsWith(root.toPath()) && file != root) { "压缩包路径无效" }
                if (entry.isDirectory) { file.mkdirs(); return@forEach }
                file.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input -> file.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var size = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        size += n; total += n
                        require(size <= 64L * 1024 * 1024 && total <= 128L * 1024 * 1024) { "压缩包解压后过大" }
                        output.write(buffer, 0, n)
                    }
                } }
                if (!name.startsWith("__MACOSX/") && !file.name.startsWith('.')) files += file
            }
        }
        val ebooks = files.filter { BookFormats.fromFileName(it.name)?.isEbook == true }
        require(ebooks.size <= 1) { "压缩包包含多本电子书，请先解压后分别打开" }
        ebooks.singleOrNull()?.let { return Source(it, BookFormats.fromFileName(it.name)!!) }
        val html = files.filter { BookFormats.fromFileName(it.name) == BookFormat.HTML }.maxByOrNull { it.length() }
        if (html != null) {
            return htmlBook(root, html, archive.nameWithoutExtension)
        }
        val text = files.filter { BookFormats.fromFileName(it.name) == BookFormat.TXT }.maxByOrNull { it.length() }
        require(text != null) { "压缩包内没有支持的 EPUB、Kindle、HTML 或 TXT 书籍" }
        return Source(text, BookFormat.TXT)
    }
    fun htmlBook(root: File, html: File, fallbackTitle: String): Source {
        require(html.length() <= 12L * 1024 * 1024) { "HTML 书籍过大" }
        val doc = Jsoup.parse(SourceTextCodec.decode(html.readBytes(), allowDeclaration = true))
        doc.select("script, iframe, object, embed, form, base").remove()
        doc.outputSettings().syntax(org.jsoup.nodes.Document.OutputSettings.Syntax.xml).charset(Charsets.UTF_8)
        doc.selectFirst("html")?.attr("xmlns", "http://www.w3.org/1999/xhtml")
        html.writeText(doc.outerHtml())
        val files = root.walkTopDown().filter { it.isFile }.toList()
        return Source(packageHtml(root, html, files, doc.title().ifBlank { fallbackTitle },
            doc.selectFirst("html")?.attr("lang").orEmpty().ifBlank { "und" }), BookFormat.EPUB)
    }
    private fun packageHtml(root: File, html: File, files: List<File>, title: String, language: String): File {
        fun xml(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
        fun href(file: File) = java.net.URI(null, null, file.relativeTo(root).invariantSeparatorsPath, null).toASCIIString()
        fun mime(file: File) = when (file.extension.lowercase()) {
            "html", "htm", "xhtml" -> "application/xhtml+xml"
            "css" -> "text/css"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            else -> "application/octet-stream"
        }
        val mainIndex = files.indexOf(html)
        val output = File(root.parentFile, "zip-book.epub")
        val manifest = files.mapIndexed { i, file -> "<item id=\"f$i\" href=\"${xml(href(file))}\" media-type=\"${mime(file)}\"/>" }.joinToString("")
        java.util.zip.ZipOutputStream(output.outputStream()).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(java.util.zip.ZipEntry(name)); zip.write(content.toByteArray()); zip.closeEntry()
            }
            val mimeBytes = "application/epub+zip".toByteArray()
            zip.putNextEntry(java.util.zip.ZipEntry("mimetype").apply {
                method = java.util.zip.ZipEntry.STORED; size = mimeBytes.size.toLong(); compressedSize = size
                crc = java.util.zip.CRC32().apply { update(mimeBytes) }.value
            }); zip.write(mimeBytes); zip.closeEntry()
            put("META-INF/container.xml", """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            put("book.opf", """<?xml version="1.0" encoding="UTF-8"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">${java.util.UUID.randomUUID()}</dc:identifier><dc:title>${xml(title)}</dc:title><dc:language>${xml(language)}</dc:language></metadata><manifest>$manifest<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/></manifest><spine toc="ncx"><itemref idref="f$mainIndex"/></spine></package>""")
            put("toc.ncx", """<?xml version="1.0" encoding="UTF-8"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head/><docTitle><text>${xml(title)}</text></docTitle><navMap><navPoint id="main" playOrder="1"><navLabel><text>${xml(title)}</text></navLabel><content src="${xml(href(html))}"/></navPoint></navMap></ncx>""")
            files.forEach { file ->
                zip.putNextEntry(java.util.zip.ZipEntry(file.relativeTo(root).invariantSeparatorsPath))
                file.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
            }
        }
        return output
    }

}
