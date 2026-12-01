package com.tools123.epubreader.data.repo

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
data class TaskHistoryEntry(
    val id: String = UUID.randomUUID().toString(), val sourceId: String, val title: String,
    val kind: String, val language: String, val done: Int, val total: Int,
    val status: String, val error: String? = null, val startedAt: Long, val finishedAt: Long = System.currentTimeMillis(),
    val resultPath: String? = null,
)

/** Run history is independent of queue deletion and source file deletion. No keys or document text. */
class TaskHistoryStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutable = MutableStateFlow(load())
    val entries = mutable.asStateFlow()
    private fun load(): List<TaskHistoryEntry> = if (!file.isFile) emptyList() else
        runCatching { json.decodeFromString<List<TaskHistoryEntry>>(file.readText()).map { if (it.status == "进行中") it.copy(status = "已停止", error = "应用退出，已完成内容已保留，可继续") else it } }.getOrDefault(emptyList())
    @Synchronized fun importExisting(tasks: Collection<BookTask>) {
        if (file.exists()) return
        save(tasks.filter { !it.running && !it.queued }.map { task -> TaskHistoryEntry(
            id = "legacy:${task.kind}:${task.bookId}", sourceId = task.bookId, title = task.title, kind = task.kind,
            language = task.language, done = task.done, total = task.total,
            status = if (task.complete) "已完成" else if (task.error != null) "失败" else "未完成", error = task.error,
            startedAt = 0, finishedAt = 0)
        })
    }
    @Synchronized fun record(entry: TaskHistoryEntry) { save((mutable.value.filterNot { it.id == entry.id } + entry).sortedByDescending { it.finishedAt }) }
    @Synchronized fun remove(ids: Set<String>) {
        val removed = mutable.value.filter { it.id in ids }
        save(mutable.value.filterNot { it.id in ids })
        removed.forEach { entry -> entry.resultPath?.let { path ->
            val result = File(path)
            if (result.canonicalFile.parentFile == File(file.parentFile, "task-results").canonicalFile) result.delete()
        } }
    }
    @Synchronized fun writeResult(id: String, text: String): String {
        require(id.matches(Regex("[A-Za-z0-9-]+")))
        val result = File(file.parentFile, "task-results/$id.txt")
        result.parentFile?.mkdirs()
        val temp = File(result.parentFile, result.name + ".tmp")
        temp.writeText(text)
        java.nio.file.Files.move(temp.toPath(), result.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        return result.absolutePath
    }
    private fun save(entries: List<TaskHistoryEntry>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(json.encodeToString(entries))
        java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        mutable.value = entries
    }
}
