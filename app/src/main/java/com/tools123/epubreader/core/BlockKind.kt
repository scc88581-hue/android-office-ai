package com.tools123.epubreader.core

enum class BlockKind(val wire: String) {
    PROSE("prose"),
    HEADING("heading"),
    POETRY("poetry"),
    DIALOGUE("dialogue"),
    CODE("code"),
    FOOTNOTE("footnote"),
    CAPTION("caption"),
    LIST("list"),
    IMAGE("image");

    companion object {

        fun fromWire(raw: String?): BlockKind =
            entries.firstOrNull { it.wire == raw?.trim()?.lowercase() } ?: PROSE

        private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        private val CODE_TAGS = setOf("pre", "code", "kbd", "samp", "tt")
        private val FOOTNOTE_TAGS = setOf("sup", "aside", "footer")
        private val CAPTION_TAGS = setOf("figcaption", "caption")
        private val LIST_TAGS = setOf("li", "ul", "ol", "dd", "dt")

        private val MARKERS = mapOf(
            "poem" to POETRY, "verse" to POETRY, "stanza" to POETRY, "haiku" to POETRY,
            "code" to CODE, "highlight" to CODE, "listing" to CODE, "example" to CODE,
            "footnote" to FOOTNOTE, "note" to FOOTNOTE, "endnote" to FOOTNOTE,
            "caption" to CAPTION, "dialogue" to DIALOGUE, "speech" to DIALOGUE,
        )

        private val QUOTE_START = charArrayOf('"', '\u201C', '\u2018', '\u2014', '\u2013', '-', '\u00AB', '\u2039', '>')

        private val CODE_HINTS = Regex("[{};=<>]{2,}|\\b(?:fun|val|var|def|class|return|import|public|void|if|else|for|while)\\b")

        fun detect(tag: String, text: String, marks: String = "", lineBreaks: Int = 0): BlockKind {
            val name = tag.trim().lowercase()
            val lowered = marks.lowercase()
            MARKERS.entries.firstOrNull { (word, _) -> lowered.split(Regex("[^a-z]")).contains(word) }
                ?.let { return it.value }
            when {
                name in CODE_TAGS -> return CODE
                name in HEADING_TAGS -> return HEADING
                name in CAPTION_TAGS -> return CAPTION
                name in FOOTNOTE_TAGS -> return FOOTNOTE
                name in LIST_TAGS -> return LIST
            }
            val body = text.trim()
            val lines = body.lines().filter { it.isNotBlank() }
            if (lines.size >= 3 && lines.all { it.length <= 120 } && CODE_HINTS.containsMatchIn(body)) return CODE
            if (body.length < 600 && maxOf(lines.size, lineBreaks + 1) >= 3) return POETRY
            if (body.isNotEmpty() && QUOTE_START.contains(body.first()) && body.length < 900) return DIALOGUE
            return PROSE
        }
    }
}
