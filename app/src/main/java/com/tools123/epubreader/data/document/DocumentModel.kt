package com.tools123.epubreader.data.document

import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.R

data class SourceBlock(
    val headingLevel: Int? = null,
    val html: String,
    val headingText: String = "",
)

data class ConvertedChapter(
    val title: String,
    val bodyHtml: String,
)

data class ParsedContent(
    val title: String?,
    val author: String?,
    val language: String?,
    val blocks: List<SourceBlock>,
)

data class ConvertedDocument(
    val title: String,
    val author: String?,
    val language: String?,
    val chapters: List<ConvertedChapter>,
)

object DocumentBlocks {

    fun paragraph(html: String): SourceBlock = SourceBlock(html = html)

    fun text(value: String): SourceBlock = SourceBlock(html = "<p>${escape(value)}</p>")

    fun heading(level: Int, value: String): SourceBlock {
        val safe = level.coerceIn(1, 6)
        val text = value.trim()
        return SourceBlock(
            headingLevel = safe,
            html = "<h$safe>${escape(text)}</h$safe>",
            headingText = text,
        )
    }

    fun escape(value: String): String = buildString(value.length) {
        for (character in value) {
            when (character) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(character)
            }
        }
    }
}

object Chapterizer {

    const val MAX_CHAPTER_CHARS = 20_000

    const val CHAPTER_HEADING_LEVEL = 2

    fun chapterize(blocks: List<SourceBlock>, uiText: UiText): List<ConvertedChapter> {
        val chapters = mutableListOf<ConvertedChapter>()
        var heading: String? = null
        var part = 0
        val buffer = mutableListOf<SourceBlock>()
        var chars = 0

        fun flush() {
            if (buffer.isEmpty()) return
            part += 1
            val named = heading?.takeIf { it.isNotBlank() }
            val title = if (named == null) {
                uiText.get(R.string.chapter_fallback_title, chapters.size + 1)
            } else if (part == 1) {
                named
            } else {
                uiText.get(R.string.chapter_part_title, named, part)
            }
            chapters += ConvertedChapter(title, buffer.joinToString("\n") { it.html })
            buffer.clear()
            chars = 0
        }

        for (block in blocks) {
            if (block.html.isBlank()) continue
            val level = block.headingLevel
            if (level != null && level <= CHAPTER_HEADING_LEVEL) {
                flush()
                heading = block.headingText
                part = 0
                buffer += block
                chars += block.html.length
                continue
            }
            if (chars >= MAX_CHAPTER_CHARS && buffer.isNotEmpty()) flush()
            buffer += block
            chars += block.html.length
        }
        flush()
        return chapters
    }
}
