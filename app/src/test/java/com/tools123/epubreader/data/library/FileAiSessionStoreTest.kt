package com.tools123.epubreader.data.library

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileAiSessionStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun restoresResultAcrossInstancesWithoutChangingSource() {
        val source = temp.newFile("note.txt").apply { writeText("原始内容") }
        val directory = temp.newFolder("sessions")
        val session = FileAiSession("总结内容", "提问", FileAiContent.fingerprint(source.readBytes()), true, false)
        FileAiSessionStore(directory).save(source, session)
        assertEquals(session, FileAiSessionStore(directory).read(source))
        assertEquals("原始内容", source.readText())
        assertNull(FileAiSessionStore(directory).read(File(source.parent, "other.txt")))
    }

    @Test fun recoveredEditCannotSaveAfterSourceChanges() {
        val source = temp.newFile("edit.txt").apply { writeText("old") }
        val store = FileAiSessionStore(temp.newFolder("sessions"))
        store.save(source, FileAiSession("new", "edit", FileAiContent.fingerprint(source.readBytes()), true, true))
        val saved = store.read(source)!!
        source.writeText("changed")
        try {
            FileAiContent.saveCopy(source, FileAiSnapshot("", saved.fingerprint, saved.editable), saved.result)
            fail("stale edit accepted")
        } catch (_: IllegalArgumentException) { }
        assertEquals("changed", source.readText())
    }

    @Test fun latestResultReplacesOnlyItsOwnSessionAndSurvivesSourceDeletion() {
        val source = temp.newFile("one.txt")
        val other = temp.newFile("two.txt")
        val directory = temp.newFolder("sessions")
        val store = FileAiSessionStore(directory)
        val first = FileAiSession("first", "", "fingerprint", false, false)
        store.save(source, first)
        store.save(other, first)
        store.save(source, first.copy(result = "latest"))
        source.delete()
        assertEquals("latest", store.read(source)?.result)
        assertEquals("first", store.read(other)?.result)
        assertEquals(2, directory.listFiles()!!.size)
    }
}
