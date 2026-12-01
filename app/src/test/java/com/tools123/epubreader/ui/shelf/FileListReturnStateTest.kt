package com.tools123.epubreader.ui.shelf

import org.junit.Assert.assertEquals
import org.junit.Test

class FileListReturnStateTest {
    @Test fun opening_a_file_does_not_reorder_the_browsing_list() {
        assertEquals(listOf("a", "b", "c", "d"), returnListOrder(listOf("d", "a", "b", "c"), listOf("a", "b", "c", "d")))
    }
    @Test fun deleted_files_are_removed_and_new_files_remain_accessible() {
        assertEquals(listOf("b", "c", "new"), returnListOrder(listOf("new", "c", "b"), listOf("a", "b", "c")))
    }
    @Test fun anchor_uses_identity_and_clamps_if_deleted() {
        assertEquals(1, returnListIndex(listOf("a", "b", "c"), "b", 0))
        assertEquals(1, returnListIndex(listOf("a", "c"), "b", 5))
        assertEquals(0, returnListIndex(emptyList(), "b", 5))
    }
}
