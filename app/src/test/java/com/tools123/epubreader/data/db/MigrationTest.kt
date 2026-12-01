package com.tools123.epubreader.data.db

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MigrationTest {

    @Test
    fun migration_1_2_creates_reading_sessions() {
        val sql = AppDatabase.MIGRATION_1_2_SQL
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS `reading_sessions`", ignoreCase = true))
        assertTrue(sql.contains("`day`", ignoreCase = true))
        assertTrue(sql.contains("`bookId`", ignoreCase = true))
        assertTrue(sql.contains("`seconds`", ignoreCase = true))
    }

    @Test
    fun migration_sql_matches_exported_schema() {
        val schemaFile = resolveSchemaFile()
        val entities = JSONObject(schemaFile.readText())
            .getJSONObject("database")
            .getJSONArray("entities")
        var createSql: String? = null
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            if (entity.getString("tableName") == "reading_sessions") {
                createSql = entity.getString("createSql")
                break
            }
        }
        assertTrue(
            "reading_sessions table not found in ${schemaFile.absolutePath}",
            createSql != null,
        )
        val expected = normalize(createSql!!.replace("\${TABLE_NAME}", "reading_sessions"))
        val actual = normalize(AppDatabase.MIGRATION_1_2_SQL)
        assertEquals(
            "MIGRATION_1_2_SQL drifted from the exported schema (${schemaFile.absolutePath})",
            expected,
            actual,
        )
    }

    @Test
    fun migration_2_3_adds_the_pinned_column() {
        val sql = AppDatabase.MIGRATION_2_3_SQL
        assertTrue(sql.contains("ALTER TABLE `books` ADD COLUMN `pinned`", ignoreCase = true))
        assertTrue(sql.contains("INTEGER NOT NULL DEFAULT 0", ignoreCase = true))
    }

    @Test
    fun pinned_column_matches_the_exported_schema() {
        val schemaFile = resolveSchemaFile("3.json")
        val fields = JSONObject(schemaFile.readText())
            .getJSONObject("database")
            .getJSONArray("entities")
            .let { entities ->
                var found: org.json.JSONArray? = null
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    if (entity.getString("tableName") == "books") {
                        found = entity.getJSONArray("fields")
                        break
                    }
                }
                found
            }
        val pinned = fields?.let { list ->
            (0 until list.length())
                .map { list.getJSONObject(it) }
                .firstOrNull { it.getString("columnName") == "pinned" }
        } ?: throw AssertionError("books.pinned not found in ${schemaFile.absolutePath}")
        assertEquals("INTEGER", pinned.getString("affinity"))
        assertTrue("books.pinned must be NOT NULL", pinned.getBoolean("notNull"))
        assertEquals(
            "books.pinned needs a schema default so the migration can add a NOT NULL column",
            "0",
            pinned.optString("defaultValue"),
        )
    }

    @Test
    fun migration_3_4_clears_rows_written_by_the_removed_offline_translator() {
        val sql = AppDatabase.MIGRATION_3_4_SQL
        assertTrue(sql.contains("DELETE FROM `translations`", ignoreCase = true))
        assertTrue(
            "the deleted model must be the one the offline engine used",
            sql.contains("`model` = 'offline-mlkit'", ignoreCase = true),
        )

        val createSql = createSqlOf(resolveSchemaFile("4.json"), "translations")
            .replace("\${TABLE_NAME}", "translations")
        assertTrue(
            "translations.model is missing from the exported schema",
            createSql.contains("`model` TEXT NOT NULL", ignoreCase = true),
        )
    }

    @Test
    fun migration_4_5_adds_the_format_of_the_imported_file() {
        val sql = AppDatabase.MIGRATION_4_5_SQL
        assertTrue(sql.contains("ALTER TABLE `books` ADD COLUMN `format`", ignoreCase = true))
        assertTrue(
            "the default has to name the only format older builds could import",
            sql.contains("TEXT NOT NULL DEFAULT 'epub'", ignoreCase = true),
        )

        val format = fieldsOf(resolveSchemaFile("5.json"), "books")
            .let { list ->
                (0 until list.length())
                    .map { list.getJSONObject(it) }
                    .firstOrNull { it.getString("columnName") == "format" }
            }
            ?: throw AssertionError("books.format not found in ${resolveSchemaFile("5.json").absolutePath}")

        assertEquals("TEXT", format.getString("affinity"))
        assertTrue("books.format must be NOT NULL", format.getBoolean("notNull"))
        assertEquals(
            "the schema default has to match the migration, or Room rejects the upgrade",
            "'epub'",
            format.optString("defaultValue"),
        )
    }

    @Test
    fun migration_7_8_keeps_a_readers_wording_and_opens_the_term_list() {
        val pin = AppDatabase.MIGRATION_7_8_PIN_SQL
        assertTrue(pin.contains("ALTER TABLE `translations` ADD COLUMN `pinned`", ignoreCase = true))
        assertTrue(
            "a retranslation has to be able to add a NOT NULL column to rows written before it existed",
            pin.contains("INTEGER NOT NULL DEFAULT 0", ignoreCase = true),
        )

        val schema = resolveSchemaFile("8.json")
        val pinned = fieldsOf(schema, "translations")
            .let { list ->
                (0 until list.length())
                    .map { list.getJSONObject(it) }
                    .firstOrNull { it.getString("columnName") == "pinned" }
            }
            ?: throw AssertionError("translations.pinned not found in ${schema.absolutePath}")
        assertEquals("INTEGER", pinned.getString("affinity"))
        assertTrue("translations.pinned must be NOT NULL", pinned.getBoolean("notNull"))
        assertEquals("0", pinned.optString("defaultValue"))

        val glossary = createSqlOf(schema, "glossary").replace("\${TABLE_NAME}", "glossary")
        assertEquals(
            "MIGRATION_7_8_GLOSSARY_TABLE_SQL drifted from the exported schema (${schema.absolutePath})",
            normalize(glossary),
            normalize(AppDatabase.MIGRATION_7_8_GLOSSARY_TABLE_SQL),
        )

        val indices = JSONObject(schema.readText())
            .getJSONObject("database")
            .getJSONArray("entities")
            .let { entities ->
                var found: org.json.JSONArray? = null
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    if (entity.getString("tableName") == "glossary") {
                        found = entity.getJSONArray("indices")
                        break
                    }
                }
                found
            }
            ?: throw AssertionError("glossary indices not found in ${schema.absolutePath}")
        val unique = (0 until indices.length())
            .map { indices.getJSONObject(it) }
            .firstOrNull { it.getBoolean("unique") }
            ?: throw AssertionError("glossary has no unique index")
        assertEquals(
            listOf("bookId", "targetLang", "source"),
            unique.getJSONArray("columnNames").let { list ->
                (0 until list.length()).map { list.getString(it) }
            },
        )
        assertEquals(
            "MIGRATION_7_8_GLOSSARY_INDEX_SQL drifted from the exported schema",
            normalize(unique.getString("createSql").replace("\${TABLE_NAME}", "glossary")),
            normalize(AppDatabase.MIGRATION_7_8_GLOSSARY_INDEX_SQL),
        )
    }

    private fun fieldsOf(schemaFile: File, tableName: String): org.json.JSONArray {
        val entities = JSONObject(schemaFile.readText())
            .getJSONObject("database")
            .getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            if (entity.getString("tableName") == tableName) return entity.getJSONArray("fields")
        }
        throw AssertionError("$tableName not found in ${schemaFile.absolutePath}")
    }

    private fun createSqlOf(schemaFile: File, tableName: String): String {
        val entities = JSONObject(schemaFile.readText())
            .getJSONObject("database")
            .getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            if (entity.getString("tableName") == tableName) return entity.getString("createSql")
        }
        throw AssertionError("$tableName not found in ${schemaFile.absolutePath}")
    }

    private fun resolveSchemaFile(version: String = "2.json"): File {
        val relative = "schemas/com.tools123.epubreader.data.db.AppDatabase/$version"
        val candidates = listOf(
            File(relative),
            File("../app/$relative"),
            File("app/$relative"),
            File("../$relative"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError(
                "Could not locate $relative. Tried:\n" +
                    candidates.joinToString("\n") { "  ${it.absolutePath} (exists=${it.exists()})" } +
                    "\nWorking directory: ${File(".").absolutePath}",
            )
    }

    private fun normalize(sql: String): String = sql.replace(Regex("\\s+"), " ").trim()
}
