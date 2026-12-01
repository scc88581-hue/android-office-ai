package com.tools123.epubreader.data.offline

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelStorageTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun removing_one_installed_pack_reclaims_its_backup_and_preserves_other_packs() {
        val translation = temp.newFolder("translation")
        val backup = temp.newFolder("translation.previous")
        File(translation, "model.gguf").writeBytes(ByteArray(20))
        File(backup, "model.gguf").writeBytes(ByteArray(15))
        val chat = File(temp.newFolder("chat"), "another.gguf").apply { writeText("keep") }
        assertEquals(35L, ModelStorage.installedBytes(translation))
        ModelStorage.removeInstalled(translation)
        assertEquals(0L, ModelStorage.installedBytes(translation))
        assertTrue(translation.isDirectory)
        assertFalse(backup.exists())
        assertEquals("keep", chat.readText())
    }
    @Test fun moves_model_and_partial_without_changing_contents() {
        for (name in listOf("model.gguf", "model.gguf.part")) {
            val old = temp.newFile(name).apply { writeText("saved model bytes") }
            val target = File(temp.root, "inference/$name")
            ModelStorage.migrate(old, target)
            assertEquals("saved model bytes", target.readText())
            assertFalse(old.exists())
            ModelStorage.migrate(old, target)
            assertEquals("saved model bytes", target.readText())
        }
    }
    @Test fun existing_destination_is_preserved_and_old_file_not_deleted() {
        val old = temp.newFile("old").apply { writeText("old bytes") }
        val target = temp.newFile("new").apply { writeText("new bytes") }
        ModelStorage.migrate(old, target)
        assertEquals("new bytes", target.readText())
        assertEquals("old bytes", old.readText())
    }
    @Test fun replacement_preserves_previous_model_and_activates_staging() {
        val target = temp.newFolder("translation")
        File(target, "model.gguf").writeText("old model")
        val staged = temp.newFolder("staged")
        File(staged, "model.gguf").writeText("validated model")
        ModelStorage.install(staged, target)
        assertEquals("validated model", File(target, "model.gguf").readText())
        assertEquals("old model", File(temp.root, "translation.previous/model.gguf").readText())
        assertFalse(staged.exists())
    }
    @Test fun failed_replacement_restores_original_model() {
        val target = temp.newFolder("inference")
        File(target, "model.gguf").writeText("original")
        assertThrows(IllegalStateException::class.java) { ModelStorage.install(File(temp.root, "missing"), target) }
        assertEquals("original", File(target, "model.gguf").readText())
    }
    @Test fun content_digest_distinguishes_equal_length_files_and_ignores_filename() {
        val first = temp.newFile("a").apply { writeText("AAAA") }
        val second = temp.newFile("b").apply { writeText("BBBB") }
        assertNotEquals(modelDigest(first), modelDigest(second))
        second.writeText("AAAA")
        assertEquals(modelDigest(first), modelDigest(second))
    }
}
