package com.tools123.epubreader.data.library

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class FileAiSession(
    val result: String,
    val instruction: String,
    val fingerprint: String,
    val editable: Boolean,
    val edit: Boolean,
    val savedAt: Long = System.currentTimeMillis(),
)

/** One recoverable result per source, in private app storage. Never writes to the source. */
class FileAiSessionStore(private val directory: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private fun target(source: File) = File(directory, FileAiContent.fingerprint(source.absolutePath.toByteArray()) + ".json")

    fun read(source: File): FileAiSession? {
        val file = target(source)
        if (!file.isFile) return null
        require(file.length() <= 8 * 1024 * 1024) { "保存的 AI 结果过大" }
        return json.decodeFromString<FileAiSession>(file.readText(Charsets.UTF_8))
    }

    fun save(source: File, session: FileAiSession) {
        directory.mkdirs()
        val target = target(source)
        val temp = File.createTempFile("result-", ".tmp", directory)
        try {
            temp.writeText(json.encodeToString(session), Charsets.UTF_8)
            java.nio.file.Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } finally { temp.delete() }
    }
}
