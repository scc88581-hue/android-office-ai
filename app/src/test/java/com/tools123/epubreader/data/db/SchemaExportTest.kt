package com.tools123.epubreader.data.db

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SchemaExportTest {

    private val schema: String by lazy {
        File("../app/schemas/com.tools123.epubreader.data.db.AppDatabase/1.json").readText()
    }

    @Test
    fun schema_declares_all_tables() {
        listOf("books", "chapters", "progress", "translations", "annotations").forEach {
            assertTrue("missing table $it", schema.contains("\"tableName\": \"$it\""))
        }
    }

    @Test
    fun translations_has_unique_cache_index() {
        val normalized = normalize(schema)
        val expected = "CREATE UNIQUE INDEX IF NOT EXISTS index_translations_bookId_chapterHref_pid_targetLang_model_srcHash " +
            "ON \${TABLE_NAME} (bookId, chapterHref, pid, targetLang, model, srcHash)"
        assertTrue("missing exactly: $expected", normalized.contains(expected))
    }

    @Test
    fun chapters_has_unique_book_href_index() {
        val normalized = normalize(schema)
        val expected = "CREATE UNIQUE INDEX IF NOT EXISTS index_chapters_bookId_href " +
            "ON \${TABLE_NAME} (bookId, href)"
        assertTrue("missing exactly: $expected", normalized.contains(expected))
    }

    private fun normalize(text: String): String =
        text.replace("`", "").replace(Regex("\\s+"), " ")
}
