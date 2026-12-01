package com.tools123.epubreader.data.repo

import java.io.File

class BookGenreStore(private val root: File) {

    fun read(bookId: String): String {
        if (bookId.isBlank()) return ""
        val file = file(bookId)
        if (!file.isFile) return ""
        return runCatching { file.readText().trim().lineSequence().firstOrNull().orEmpty() }
            .getOrDefault("")
            .take(MAX)
    }

    fun write(bookId: String, genre: String) {
        val clean = genre.trim().lineSequence().firstOrNull().orEmpty().take(MAX)
        if (bookId.isBlank() || clean.isBlank()) return
        root.mkdirs()
        file(bookId).writeText(clean)
    }

    private fun file(bookId: String): File = File(root, bookId.replace(File.separatorChar, '_') + ".txt")

    private companion object {
        const val MAX = 16
    }
}
