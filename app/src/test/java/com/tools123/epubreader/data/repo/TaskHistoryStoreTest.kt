package com.tools123.epubreader.data.repo

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TaskHistoryStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    @Test fun retainsSeparateAttemptsAfterRestartAndDeletesOnlySelectedHistory() {
        val file = File(tmp.root, "history.json")
        val store = TaskHistoryStore(file)
        val first = TaskHistoryEntry(sourceId = "book", title = "A", kind = "book", language = "zh", done = 2, total = 4, status = "失败", error = "timeout", startedAt = 10, finishedAt = 20)
        val second = first.copy(id = "second", done = 4, status = "已完成", error = null, startedAt = 30, finishedAt = 40)
        store.record(first); store.record(second)
        val reopened = TaskHistoryStore(file)
        assertEquals(listOf(second, first), reopened.entries.value)
        reopened.remove(setOf(first.id))
        assertEquals(listOf(second), TaskHistoryStore(file).entries.value)
    }
    @Test fun migrationRunsOnlyOnceAndDoesNotRestoreDeletedHistory() {
        val file = File(tmp.root, "history.json")
        val store = TaskHistoryStore(file)
        val task = BookTask("a", "old book", complete = true)
        store.importExisting(listOf(task))
        assertEquals(1, store.entries.value.size)
        store.remove(store.entries.value.map { it.id }.toSet())
        val reopened = TaskHistoryStore(file)
        reopened.importExisting(listOf(task))
        assertTrue(reopened.entries.value.isEmpty())
    }

    @Test fun resultCopySurvivesSourceDeletionAndOnlyHistoryDeletionRemovesIt() {
        val store = TaskHistoryStore(File(tmp.root, "history.json"))
        val source = File(tmp.root, "source.txt").apply { writeText("source") }
        val path = store.writeResult("attempt-1", "translated result")
        val entry = TaskHistoryEntry(id = "attempt-1", sourceId = "source", title = "A", kind = "book", language = "zh",
            done = 1, total = 1, status = "已完成", startedAt = 1, resultPath = path)
        store.record(entry)
        source.delete()
        assertEquals("translated result", File(path).readText())
        store.remove(setOf(entry.id))
        assertFalse(File(path).exists())
    }
    @Test fun interruptedRunRemainsResumableAfterRestart() {
        val file = File(tmp.root, "history.json")
        TaskHistoryStore(file).record(TaskHistoryEntry(sourceId = "book", title = "A", kind = "book", language = "zh",
            done = 3, total = 8, status = "进行中", startedAt = 1))
        val recovered = TaskHistoryStore(file).entries.value.single()
        assertEquals("已停止", recovered.status)
        assertEquals(3, recovered.done)
    }
    @Test fun historyCannotDeleteAnUnrelatedFile() {
        val source = File(tmp.root, "source.txt").apply { writeText("source") }
        val store = TaskHistoryStore(File(tmp.root, "history.json"))
        val entry = TaskHistoryEntry(sourceId = "book", title = "A", kind = "book", language = "zh",
            done = 1, total = 1, status = "已完成", startedAt = 1, resultPath = source.path)
        store.record(entry); store.remove(setOf(entry.id))
        assertTrue(source.exists())
    }
}
