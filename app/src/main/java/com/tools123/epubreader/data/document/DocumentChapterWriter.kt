package com.tools123.epubreader.data.document

import com.tools123.epubreader.R
import com.tools123.epubreader.core.UiText
import com.tools123.epubreader.data.epub.ChapterPrep
import java.io.File
import java.util.Locale

data class StoredChapter(
    val href: String,
    val title: String,
    val plainText: String,
)

object DocumentChapterWriter {

    const val DIRECTORY = "chapters"

    fun fileName(index: Int): String = String.format(Locale.US, "ch-%04d.xhtml", index + 1)

    fun write(
        extractedDir: File,
        chapters: List<ConvertedChapter>,
        uiText: UiText,
        directoryName: String = DIRECTORY,
    ): List<StoredChapter> {
        val directory = File(extractedDir, directoryName).apply { mkdirs() }
        return chapters.mapIndexed { index, chapter ->
            val name = fileName(index)
            val prepared = ChapterPrep.prepare("<body>${chapter.bodyHtml}</body>")
            File(directory, name).writeText(prepared.html, Charsets.UTF_8)
            StoredChapter(
                href = "$directoryName/$name",
                title = chapter.title.trim().ifBlank {
                    uiText.get(R.string.chapter_fallback_title, index + 1)
                },
                plainText = prepared.plainText,
            )
        }
    }
}
