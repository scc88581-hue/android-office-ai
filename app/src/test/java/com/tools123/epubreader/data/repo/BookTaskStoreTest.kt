package com.tools123.epubreader.data.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BookTaskStoreTest {

    private val dir = File(System.getProperty("java.io.tmpdir"), "book-task-store-${System.nanoTime()}")

    @Test
    fun a_finished_translation_comes_back_finished() {
        val file = File(dir, "tasks.tsv")
        BookTaskStore(file).save(
            mapOf("b1" to BookTask("b1", "Unsouled", 654, 654, complete = true, language = "简体中文")),
        )
        val back = BookTaskStore(file).load()
        val task = back.getValue("b1")
        assertEquals("Unsouled", task.title)
        assertEquals(654, task.done)
        assertEquals("简体中文", task.language)
        assertTrue(task.complete)
        // Nothing runs on its own when the app starts again.
        assertFalse(task.running)
    }

    @Test
    fun an_interrupted_run_keeps_how_far_it_got() {
        val file = File(dir, "stopped.tsv")
        BookTaskStore(file).save(mapOf("b1" to BookTask("b1", "Dune", 120, 654, running = true)))
        val task = BookTaskStore(file).load().getValue("b1")
        assertEquals(120, task.done)
        assertEquals(654, task.total)
        assertFalse(task.complete)
        assertFalse(task.running)
    }

    @Test
    fun a_tab_in_a_title_keeps_the_line_in_one_piece() {
        val file = File(dir, "tabs.tsv")
        BookTaskStore(file).save(mapOf("b1" to BookTask("b1", "One\tTwo", 3, 3, complete = true, language = "英语")))
        val task = BookTaskStore(file).load().getValue("b1")
        assertEquals("One Two", task.title)
        assertEquals(3, task.total)
        assertEquals("英语", task.language)
    }

    @Test
    fun a_missing_file_reads_as_no_tasks() {
        assertTrue(BookTaskStore(File(dir, "never-written.tsv")).load().isEmpty())
    }
}
