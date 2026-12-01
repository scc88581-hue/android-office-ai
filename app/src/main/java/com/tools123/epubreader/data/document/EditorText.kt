package com.tools123.epubreader.data.document

object EditorText {

    fun fromChapters(chapters: List<Pair<String, String>>): String =
        chapters.joinToString("\n\n") { (title, body) ->
            val heading = title.ifBlank { "Chapter" }
            if (body.isBlank()) "# $heading" else "# $heading\n${body.trim()}"
        }

    fun toChapters(text: String): List<Pair<String, String>> {
        val chapters = mutableListOf<Pair<String, StringBuilder>>()
        fun open(title: String) {
            chapters += title to StringBuilder()
        }
        for (line in text.replace("\r\n", "\n").split('\n')) {
            if (line.startsWith("# ")) {
                open(line.removePrefix("# ").trim().ifBlank { "Chapter" })
            } else {
                if (chapters.isEmpty()) open("Chapter")
                val body = chapters.last().second
                if (body.isNotEmpty()) body.append('\n')
                body.append(line)
            }
        }
        return chapters.map { (title, body) -> title to body.toString().trim() }
            .filter { it.second.isNotBlank() || it.first.isNotBlank() }
    }
}
