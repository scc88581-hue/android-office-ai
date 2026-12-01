package com.tools123.epubreader.data.web

import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.data.prefs.ApiConfig
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class WebTranslationCacheTest {
    @Test fun adding_url_to_old_metadata_preserves_translation_and_date() {
        val root = Files.createTempDirectory("translation-source").toFile()
        try {
            val cache = WebTranslationCache(root)
            val key = key(cache, "Hello")
            cache.put(key, "saved", "Hello", "Chinese")
            val createdAt = cache.records().single().createdAt
            cache.put(key, "saved", "Hello", "Chinese", "https://example.org/book")
            val restored = WebTranslationCache(root)
            assertEquals("https://example.org/book", restored.records().single().url)
            assertEquals(createdAt, restored.records().single().createdAt)
            assertEquals("saved", restored.get(key))
        } finally { root.deleteRecursively() }
    }
    private fun key(cache: WebTranslationCache, text: String) = cache.key(TranslateUnit("id", text), ApiConfig())

    @Test fun old_plain_text_cache_survives_upgrade_and_reads_keep_its_date() {
        val root = Files.createTempDirectory("translation-legacy").toFile()
        try {
            val cache = WebTranslationCache(root)
            val key = key(cache, "Hello")
            val file = File(root, key)
            file.writeText("old translation")
            assertTrue(file.setLastModified(1_600_000_000_000L))
            val originalTime = file.lastModified()
            assertEquals("old translation", cache.get(key))
            assertEquals(originalTime, cache.records().single().createdAt)
            cache.put(key, "old translation", "Hello", "Chinese")
            val restored = WebTranslationCache(root)
            assertEquals("old translation", restored.get(key))
            assertEquals(originalTime, restored.records().single().createdAt)
            assertEquals("Hello", restored.records().single().source)
            assertEquals("Chinese", restored.records().single().language)
        } finally { root.deleteRecursively() }
    }

    @Test fun explicit_cleanup_removes_selected_days_and_memory_without_affecting_other_entries() {
        val root = Files.createTempDirectory("translation-delete").toFile()
        try {
            val cache = WebTranslationCache(root)
            val keys = (1..3).map { key(cache, "source$it") }
            keys.forEachIndexed { index, key ->
                File(root, key).apply { writeText("answer$index"); setLastModified(1_600_000_000_000L + index / 2 * 86_400_000L) }
                cache.put(key, "answer$index", "source$index", "Chinese")
            }
            val days = cache.records().groupBy { it.createdAt }
            cache.delete(days.values.single { it.size == 2 }.map { it.key })
            assertNull(cache.get(keys[0]))
            assertNull(cache.get(keys[1]))
            assertEquals("answer2", cache.get(keys[2]))
            assertEquals(1, WebTranslationCache(root).records().size)
            cache.delete(cache.records().map { it.key })
            assertTrue(cache.records().isEmpty())
            assertTrue(root.listFiles()!!.isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun disk_cache_is_not_evicted_when_it_exceeds_previous_size_limit() {
        val root = Files.createTempDirectory("translation-retention").toFile()
        try {
            val cache = WebTranslationCache(root)
            val answer = "text ".repeat(110_000)
            val keys = (1..66).map { key(cache, "source$it") }
            keys.forEach { cache.put(it, answer, "source", "Chinese") }
            val restored = WebTranslationCache(root)
            assertEquals(66, restored.records().size)
            assertEquals(answer, restored.get(keys.first()))
            assertEquals(answer, restored.get(keys.last()))
        } finally { root.deleteRecursively() }
    }
}
