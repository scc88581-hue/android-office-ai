package com.tools123.epubreader.data.library

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class FileTreeTest {
    @Test fun searchStaysInSelectedFolderAndIncludesDescendants() {
        val root = Files.createTempDirectory("tree-search").toFile()
        try {
            val selected = root.resolve("selected").apply { mkdir() }
            selected.resolve("nested").mkdir()
            selected.resolve("nested/Report.TXT").writeText("a")
            root.resolve("Report-outside.txt").writeText("b")
            val result = FileTree.search(listOf(selected), "report")
            assertEquals(listOf("Report.TXT"), result.entries.map { it.name })
            assertFalse(result.limited)
            assertEquals(0, result.unreadable)
        } finally { root.deleteRecursively() }
    }

    @Test fun searchReportsLimitsAndHonorsCancellation() {
        val root = Files.createTempDirectory("tree-search").toFile()
        try {
            repeat(10) { root.resolve("report-$it.txt").writeText("a") }
            val result = FileTree.search(listOf(root), "report", maxResults = 2)
            assertEquals(2, result.entries.size)
            assertTrue(result.limited)
            assertTrue(FileTree.search(listOf(root), "not-present", maxVisited = 2).limited)
            var checks = 0
            try {
                FileTree.search(listOf(root), "report", checkCancelled = {
                    if (++checks == 3) throw java.util.concurrent.CancellationException()
                })
                fail("cancel ignored")
            } catch (_: java.util.concurrent.CancellationException) { }
            assertEquals(3, checks)
        } finally { root.deleteRecursively() }
    }

    @Test fun defaultSearchContinuesPastOldLimitAndStopKeepsPartialResults() {
        val root = Files.createTempDirectory("tree-unbounded").toFile()
        try {
            repeat(350) { root.resolve("report-$it.txt").writeText("a") }
            val complete = FileTree.search(listOf(root), "report")
            assertEquals(350, complete.entries.size)
            assertFalse(complete.limited)
            assertFalse(complete.stopped)
            var checks = 0
            val stopped = FileTree.search(listOf(root), "report", shouldStop = { ++checks > 12 })
            assertTrue(stopped.stopped)
            assertTrue(stopped.entries.isNotEmpty())
            assertTrue(stopped.entries.size < 350)
        } finally { root.deleteRecursively() }
    }

    @Test fun listsAllTypesAndEmptyFoldersWithoutWalkingDescendants() {
        val root = Files.createTempDirectory("tree").toFile()
        try {
            root.resolve("empty").mkdir()
            root.resolve("nested").mkdir()
            root.resolve("nested/deep.txt").writeText("deep")
            root.resolve("unknown.bin").writeBytes(byteArrayOf(0))
            root.resolve(".hidden").writeText("hidden")
            assertEquals(setOf("empty", "nested", "unknown.bin"), FileTree.children(root).map { it.name }.toSet())
        } finally { root.deleteRecursively() }
    }
    @Test fun hiddenFilesAndHiddenDescendantsAreExcludedFromSearch() {
        val root = Files.createTempDirectory("hidden-search").toFile()
        try {
            root.resolve(".secret").mkdir()
            root.resolve(".secret/report.txt").writeText("hidden descendant")
            root.resolve(".report.txt").writeText("hidden")
            root.resolve("report.txt").writeText("visible")
            assertEquals(listOf("report.txt"), FileTree.search(listOf(root), "report").entries.map { it.name })
        } finally { root.deleteRecursively() }
    }
    @Test fun collapsedBranchesDoNotExposeChildren() {
        fun entry(path: String) = FileTreeEntry(path, path, true, 0, 0)
        val roots = listOf(entry("root"))
        val children = mapOf("root" to listOf(entry("child")), "child" to listOf(entry("leaf")))
        assertEquals(listOf("root" to 0, "child" to 1), FileTree.flatten(roots, setOf("root"), children).map { it.first.path to it.second })
        assertEquals(3, FileTree.flatten(roots, setOf("root", "child"), children).size)
    }
    @Test fun unreadablePathIsAnErrorNotAnEmptyDirectory() {
        val root = Files.createTempDirectory("tree").toFile()
        try { FileTree.children(root.resolve("missing")); fail("missing directory accepted") }
        catch (_: IllegalArgumentException) { }
        finally { root.deleteRecursively() }
    }
}
