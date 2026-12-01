package com.tools123.epubreader.data.repo

import java.io.File

/**
 * Whole-book translations kept between launches, so the task list can still show what finished and
 * how far an interrupted run got. One line per book, tab separated.
 */
class BookTaskStore(private val file: File) {

    fun load(): Map<String, BookTask> {
        if (!file.isFile) return emptyMap()
        val rows = runCatching { file.readLines() }.getOrDefault(emptyList())
        return rows.mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 6) return@mapNotNull null
            val id = parts[0]
            if (id.isBlank()) return@mapNotNull null
            id to BookTask(
                bookId = id,
                title = parts[1],
                done = parts[3].toIntOrNull() ?: 0,
                total = parts[4].toIntOrNull() ?: 0,
                // Nothing is running the moment the app starts again.
                running = false,
                complete = parts[5] == "1",
                language = parts[2],
            )
        }.toMap()
    }

    fun save(tasks: Map<String, BookTask>) = runCatching {
        val text = tasks.values.joinToString("\n") { task ->
            listOf(
                clean(task.bookId),
                clean(task.title),
                clean(task.language),
                task.done,
                task.total,
                if (task.complete) "1" else "0",
            ).joinToString("\t")
        }
        file.parentFile?.mkdirs()
        file.writeText(text)
    }

    private fun clean(value: String): String =
        value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()
}
