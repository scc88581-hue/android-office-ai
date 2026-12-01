package com.tools123.epubreader.data.repo

import com.tools123.epubreader.R
import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.data.epub.ChapterPrep
import com.tools123.epubreader.data.epub.ContainerParser
import com.tools123.epubreader.data.epub.OpfParser
import com.tools123.epubreader.data.epub.TocParser
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

data class ImportedChapter(
    val href: String,
    val spineIndex: Int,
    val title: String,
    val tocLevel: Int,
    val plainText: String,
    val hasError: Boolean,
)

data class ImportedBook(
    val title: String,
    val author: String?,
    val language: String?,
    val chapters: List<ImportedChapter>,
    val coverFile: File?,
)

object EpubBookBuilder {

    fun build(root: File, uiText: UiText): ImportedBook {
        val opf = OpfParser.parse(root, ContainerParser.findOpfPath(root))
        val toc = TocParser.parse(root, opf)
        val tocByHref = toc.groupBy { it.href.substringBefore('#') }
            .mapValues { (_, entries) -> entries.minByOrNull { it.level } }

        val spine = opf.spine.distinctBy { it.href }
        val chapters = spine.mapIndexed { index, item ->
            val entry = tocByHref[item.href]
            val file = File(root, item.href)
            val prepared = if (file.isFile) {
                runCatching { ChapterPrep.prepare(ChapterTextReader.read(file), opf.metadata.language) }.getOrNull()
            } else {
                null
            }
            ImportedChapter(
                href = item.href,
                spineIndex = index,
                title = entry?.title ?: uiText.get(R.string.chapter_fallback_title, index + 1),
                tocLevel = entry?.level ?: 0,
                plainText = prepared?.plainText.orEmpty(),
                hasError = prepared == null,
            )
        }
        val coverFile = opf.metadata.coverHref?.let { File(root, it) }?.takeIf { it.isFile }
        return ImportedBook(
            title = opf.metadata.title ?: uiText.get(R.string.book_untitled),
            author = opf.metadata.author,
            language = opf.metadata.language,
            chapters = chapters,
            coverFile = coverFile,
        )
    }
}

internal object ChapterTextReader {

    private val XML_ENCODING = Regex("""encoding\s*=\s*["']([A-Za-z0-9_\-]+)["']""")

    fun read(file: File): String {
        val bytes = file.readBytes()
        return String(bytes, detectCharset(bytes)).removePrefix("\uFEFF")
    }

    private fun detectCharset(bytes: ByteArray): Charset {
        if (hasPrefix(bytes, 0xEF, 0xBB, 0xBF)) return StandardCharsets.UTF_8
        if (hasPrefix(bytes, 0xFF, 0xFE)) return StandardCharsets.UTF_16LE
        if (hasPrefix(bytes, 0xFE, 0xFF)) return StandardCharsets.UTF_16BE
        val head = String(bytes, 0, minOf(bytes.size, 512), StandardCharsets.ISO_8859_1)
        val declared = XML_ENCODING.find(head)?.groupValues?.get(1)
        return declared?.let { name -> runCatching { Charset.forName(name) }.getOrNull() }
            ?: StandardCharsets.UTF_8
    }

    private fun hasPrefix(bytes: ByteArray, vararg prefix: Int): Boolean =
        bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it].toByte() }
}
