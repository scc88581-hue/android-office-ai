package com.tools123.epubreader.data.epub

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object EpubWriter {

    const val MIME_TYPE = "application/epub+zip"

    const val CLASS_SOURCE = "src"

    const val CLASS_TRANSLATION = "tr"

    const val CLASS_PAGE = "page"

    data class Paragraph(
        val text: String,
        val cssClass: String? = null,
        val imageHref: String? = null,
        val language: String? = null,
    )

    data class Chapter(val title: String, val paragraphs: List<Paragraph>)

    sealed interface BookImage {
        val href: String
        val mediaType: String
        fun open(): java.io.InputStream
    }

    data class Image(override val href: String, override val mediaType: String, val bytes: ByteArray) : BookImage {
        override fun open() = bytes.inputStream()
    }

    internal class FileImage(override val href: String, override val mediaType: String, private val file: java.io.File) : BookImage {
        override fun open() = file.inputStream()
    }

    data class Book(
        val identifier: String,
        val title: String,
        val author: String?,
        val language: String?,
        val description: String? = null,
        val chapters: List<Chapter>,
        val images: List<BookImage> = emptyList(),
    )

    private const val PACKAGE_DIR = "OEBPS"
    private const val OPF_ENTRY = "$PACKAGE_DIR/content.opf"
    private const val NCX_ENTRY = "$PACKAGE_DIR/toc.ncx"
    private const val CSS_ENTRY = "$PACKAGE_DIR/style.css"
    private const val XML_HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"

    private val STYLE = """
        img.page { max-width: 100%; height: auto; }
    """.trimIndent()

    private val CONTAINER = """
        <?xml version="1.0" encoding="UTF-8"?>
        <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
          <rootfiles>
            <rootfile full-path="$OPF_ENTRY" media-type="application/oebps-package+xml"/>
          </rootfiles>
        </container>
    """.trimIndent()

    fun write(book: Book): ByteArray {
        val out = ByteArrayOutputStream()
        write(book, out)
        return out.toByteArray()
    }

    fun write(book: Book, out: java.io.OutputStream) {
        ZipOutputStream(out).use { zip ->
            putStored(zip, "mimetype", MIME_TYPE.toByteArray(Charsets.US_ASCII))
            putDeflated(zip, "META-INF/container.xml", CONTAINER.toByteArray(Charsets.UTF_8))
            book.chapters.forEachIndexed { index, chapter ->
                putText(zip, chapterEntry(index), chapterXml(book, chapter))
            }
            book.images.forEach { image ->
                zip.putNextEntry(ZipEntry("$PACKAGE_DIR/${image.href}"))
                image.open().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            putText(zip, NCX_ENTRY, ncxXml(book))
            putText(zip, CSS_ENTRY, STYLE)
            putText(zip, OPF_ENTRY, opfXml(book))
        }
    }

    private fun putStored(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = bytes.size.toLong()
            crc = crc32(bytes)
            extra = null
            comment = null
        }
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun putDeflated(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun putText(zip: ZipOutputStream, name: String, content: String) =
        putDeflated(zip, name, content.toByteArray(Charsets.UTF_8))

    private fun crc32(bytes: ByteArray): Long = CRC32().apply { update(bytes) }.value

    internal fun xmlEscape(value: String): String = buildString(value.length) {
        for (character in value) {
            when (character) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                '\t', '\n', '\r' -> append(character)
                else -> if (character.code >= 0x20) append(character)
            }
        }
    }

    private fun chapterEntry(index: Int): String = "$PACKAGE_DIR/${chapterHref(index)}"

    private fun chapterHref(index: Int): String = "ch${index + 1}.xhtml"

    private fun chapterId(index: Int): String = "c${index + 1}"

    private fun imageId(index: Int): String = "img${index + 1}"

    private fun navId(index: Int): String = "np${index + 1}"

    private fun headingOf(chapter: Chapter, book: Book): String = chapter.title.ifBlank { book.title }

    private fun opfXml(book: Book): String = buildString {
        append(XML_HEAD)
        append("<package xmlns=\"http://www.idpf.org/2007/opf\" ")
        append("xmlns:dc=\"http://purl.org/dc/elements/1.1/\" ")
        append("unique-identifier=\"book-id\" version=\"2.0\">")
        append("<metadata>")
        append("<dc:title>").append(xmlEscape(book.title)).append("</dc:title>")
        book.author?.takeIf { it.isNotBlank() }
            ?.let { append("<dc:creator>").append(xmlEscape(it)).append("</dc:creator>") }
        append("<dc:language>").append(xmlEscape(book.language?.takeIf { it.isNotBlank() } ?: "und")).append("</dc:language>")
        append("<dc:identifier id=\"book-id\">").append(xmlEscape(book.identifier)).append("</dc:identifier>")
        book.description?.takeIf { it.isNotBlank() }
            ?.let { append("<dc:description>").append(xmlEscape(it)).append("</dc:description>") }
        append("</metadata>")
        append("<manifest>")
        append("<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>")
        append("<item id=\"css\" href=\"style.css\" media-type=\"text/css\"/>")
        book.chapters.forEachIndexed { index, _ ->
            append("<item id=\"").append(chapterId(index)).append("\" href=\"").append(chapterHref(index))
            append("\" media-type=\"application/xhtml+xml\"/>")
        }
        book.images.forEachIndexed { index, image ->
            append("<item id=\"").append(imageId(index)).append("\" href=\"").append(xmlEscape(image.href))
            append("\" media-type=\"").append(xmlEscape(image.mediaType)).append("\"/>")
        }
        append("</manifest>")
        append("<spine toc=\"ncx\">")
        book.chapters.forEachIndexed { index, _ ->
            append("<itemref idref=\"").append(chapterId(index)).append("\"/>")
        }
        append("</spine>")
        append("</package>")
    }

    private fun ncxXml(book: Book): String = buildString {
        append(XML_HEAD)
        append("<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">")
        append("<head>")
        append("<meta name=\"dtb:uid\" content=\"").append(xmlEscape(book.identifier)).append("\"/>")
        append("<meta name=\"dtb:depth\" content=\"1\"/>")
        append("<meta name=\"dtb:totalPageCount\" content=\"0\"/>")
        append("<meta name=\"dtb:maxPageNumber\" content=\"0\"/>")
        append("</head>")
        append("<docTitle><text>").append(xmlEscape(book.title)).append("</text></docTitle>")
        append("<navMap>")
        book.chapters.forEachIndexed { index, chapter ->
            append("<navPoint id=\"").append(navId(index)).append("\" playOrder=\"").append(index + 1).append("\">")
            append("<navLabel><text>").append(xmlEscape(headingOf(chapter, book))).append("</text></navLabel>")
            append("<content src=\"").append(chapterHref(index)).append("\"/>")
            append("</navPoint>")
        }
        append("</navMap>")
        append("</ncx>")
    }

    private fun chapterXml(book: Book, chapter: Chapter): String = buildString {
        append(XML_HEAD)
        append("<html xmlns=\"http://www.w3.org/1999/xhtml\">")
        append("<head><title>").append(xmlEscape(headingOf(chapter, book)))
        append("</title><link rel=\"stylesheet\" type=\"text/css\" href=\"style.css\"/></head>")
        append("<body>")
        if (chapter.title.isNotBlank()) append("<h1>").append(xmlEscape(chapter.title)).append("</h1>")
        chapter.paragraphs.forEach { paragraph -> appendParagraph(paragraph) }
        append("</body></html>")
    }

    private fun StringBuilder.appendParagraph(paragraph: Paragraph) {
        if (paragraph.imageHref != null) {
            append("<p class=\"").append(CLASS_PAGE).append("\"><img src=\"")
                .append(xmlEscape(paragraph.imageHref)).append("\"/></p>")
        }
        if (paragraph.text.isNotBlank()) {
            append("<p")
            paragraph.language?.let { append(" lang=\"").append(xmlEscape(it)).append('"') }
            paragraph.cssClass?.takeIf { it.isNotBlank() }?.let { append(" class=\"").append(xmlEscape(it)).append('"') }
            append('>').append(xmlEscape(paragraph.text)).append("</p>")
        }
    }
}
