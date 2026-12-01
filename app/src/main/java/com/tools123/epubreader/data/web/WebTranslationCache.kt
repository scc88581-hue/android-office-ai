package com.tools123.epubreader.data.web

import com.tools123.epubreader.core.TranslateUnit
import com.tools123.epubreader.data.prefs.ApiConfig
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class WebTranslationMetadata(val source: String, val language: String, val createdAt: Long, val url: String = "")

data class WebTranslationRecord(
    val key: String, val source: String, val language: String, val createdAt: Long,
    val preview: String, val bytes: Long, val url: String = "",
)

/** Completed answers only. Files live in app-private storage and survive process restarts. */
class WebTranslationCache(private val directory: File? = null) {
    private val memory = object : LinkedHashMap<String, String>(256, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 256
    }
    private val json = Json { ignoreUnknownKeys = true }

    fun key(unit: TranslateUnit, config: ApiConfig): String {
        val parts = listOf("web-v1", unit.text, unit.context.orEmpty(), config.sourceLanguage,
            config.targetLanguage, config.glossaryFor())
        val raw = parts.joinToString("") { "${it.length}:$it" }
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    @Synchronized fun get(key: String): String? {
        memory[key]?.let { return it }
        val root = directory ?: return null
        return runCatching {
            val file = File(root, key)
            if (!file.isFile) return@runCatching null
            file.readText().takeIf { it.isNotBlank() }?.also {
                memory[key] = it
            }
        }.getOrNull()
    }

    @Synchronized fun put(key: String, answer: String, source: String = "", language: String = "", url: String = "") {
        if (answer.isBlank()) return
        memory[key] = answer
        val root = directory ?: return
        // Cache I/O must never turn a successful translation into a failed request.
        runCatching {
            root.mkdirs()
            val target = File(root, key)
            if (!target.exists()) {
                val temporary = File(root, "$key.tmp")
                temporary.writeText(answer)
                if (!temporary.renameTo(target)) temporary.delete()
            }
            val metadata = File(root, "$key.json")
            val previous = runCatching { json.decodeFromString<WebTranslationMetadata>(metadata.readText()) }.getOrNull()
            if (target.isFile && (previous == null || (previous.url.isBlank() && url.isNotBlank()))) {
                val temporary = File(root, "$key.json.tmp")
                temporary.writeText(json.encodeToString(WebTranslationMetadata(source, language, previous?.createdAt ?: target.lastModified(), url)))
                java.nio.file.Files.move(temporary.toPath(), metadata.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    /** Read access never moves an entry to a different day. Legacy plain-text entries stay readable. */
    @Synchronized fun records(): List<WebTranslationRecord> {
        val root = directory ?: return emptyList()
        return root.listFiles().orEmpty().filter { it.isFile && it.name.matches(Regex("[0-9a-f]{64}")) }
            .map { file ->
                val metadataFile = File(root, "${file.name}.json")
                val metadata = runCatching {
                    json.decodeFromString<WebTranslationMetadata>(metadataFile.readText())
                }.getOrNull()
                val preview = file.reader().use { reader ->
                    val buffer = CharArray(180)
                    val count = reader.read(buffer)
                    if (count > 0) String(buffer, 0, count) else ""
                }
                WebTranslationRecord(file.name, metadata?.source.orEmpty(), metadata?.language.orEmpty(),
                    metadata?.createdAt ?: file.lastModified(), preview, file.length() + metadataFile.length(), metadata?.url.orEmpty())
            }.sortedByDescending { it.createdAt }
    }

    /** Only explicit user cleanup removes persisted translations; also invalidate the memory copy. */
    @Synchronized fun delete(keys: Collection<String>) {
        keys.forEach { key ->
            require(key.matches(Regex("[0-9a-f]{64}")))
            memory.remove(key)
            directory?.let { root ->
                listOf(key, "$key.json", "$key.tmp", "$key.json.tmp").forEach { name ->
                    val file = File(root, name)
                    check(!file.exists() || file.delete()) { "Unable to delete translation" }
                }
            }
        }
    }
}
