package com.tools123.epubreader.data.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaIndexTest {

    @Test
    fun user_media_directories_take_priority_over_other_folders() {
        val paths = listOf("Other/", "DCIM/", "Download/", "Documents/")
        assertEquals(listOf("Download/", "Documents/", "DCIM/", "Other/"), paths.sortedBy(MediaIndex::scanPriority))
        assertTrue(MediaIndex.skip("book.txt", "Download/.cache/"))
        assertTrue(MediaIndex.skip("book.txt", "system/"))
    }


    @Test
    fun hidden_and_system_paths_are_skipped() {
        assertTrue(MediaIndex.skip(".secret.pdf", "Download/"))
        assertTrue(MediaIndex.skip("notes.pdf", ".hidden/"))
        assertTrue(MediaIndex.skip("notes.pdf", "Android/data/com.other/files/"))
        assertTrue(MediaIndex.skip("notes.pdf", "Android/obb/"))
        assertFalse(MediaIndex.skip("notes.pdf", "Download/"))
        assertFalse(MediaIndex.skip("song.mp3", "Music/"))
        assertTrue(MediaIndex.skip("voice.m4a", "Android/media/com.whatsapp/"))
    }

    @Test
    fun documents_match_pdf_and_word_by_name_or_type() {
        assertTrue(MediaIndex.wantsDocument("chapter.mdown", "application/octet-stream"))
        assertTrue(MediaIndex.wantsDocument("chapter.PDF", null))
        assertTrue(MediaIndex.wantsDocument("chapter.docx", "application/octet-stream"))
        assertTrue(MediaIndex.wantsDocument("scan.bin", "application/pdf"))
        assertTrue(
            MediaIndex.wantsDocument(
                "letter.bin",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            ),
        )
        assertFalse(MediaIndex.wantsDocument("song.mp3", "audio/mpeg"))
        assertFalse(MediaIndex.wantsDocument(".notes.pdf", "application/pdf"))
    }



    @Test
    fun document_title_keeps_the_original_file_name() {
        assertEquals("义务教育教科书 · 数学六年级上册", MediaIndex.documentTitle("义务教育教科书 · 数学六年级上册.pdf"))
        assertEquals("notes", MediaIndex.documentTitle("notes.DOCX"))
    }

    @Test
    fun generic_titles_are_repaired_only_when_the_size_is_unique() {
        val generic = listOf("a" to 15L, "b" to 4L)
        val hits = listOf("数学" to 15L, "一" to 4L, "二" to 4L)
        assertEquals(mapOf("a" to "数学"), MediaIndex.titlesToRepair(generic, hits))
    }

    @Test
    fun duplicate_copies_keep_the_first_row() {
        val rows = listOf(
            Triple("keep", "数学", 15L),
            Triple("drop", "数学", 15L),
            Triple("other", "Unsouled", 3L),
        )
        assertEquals(listOf("drop"), MediaIndex.duplicateIds(rows))
    }


}
