package com.tools123.epubreader.ui.shelf

import com.tools123.epubreader.data.db.BookEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfStateTest {

    private val book = BookEntity(
        id = "b1", title = "书", author = "作者", language = "zh",
        coverPath = null, filePath = "/x.epub", chapterCount = 3,
        addedAt = 1L, lastOpenedAt = 2L,
    )

    @Test
    fun maps_books_into_state() {
        val state = ShelfMapping.toState(listOf(book), null, null)
        assertEquals(1, state.books.size)
        assertNull(state.importing)
    }

    @Test
    fun progress_fraction_is_clamped() {
        assertEquals(0f, ShelfMapping.progressFraction(0, 0), 0f)
        assertEquals(1f, ShelfMapping.progressFraction(5, 5), 0f)
        assertEquals(0.5f, ShelfMapping.progressFraction(2, 4), 0f)
    }

    @Test
    fun batch_fraction_adds_up_across_files() {
        assertEquals(0f, ShelfMapping.batchFraction(0, 3, 0f), 0f)
        assertEquals(0.5f, ShelfMapping.batchFraction(1, 2, 0f), 0f)
        assertEquals(0.75f, ShelfMapping.batchFraction(1, 2, 0.5f), 0f)
        assertEquals(1f, ShelfMapping.batchFraction(2, 2, 1f), 0f)
        assertEquals(1f, ShelfMapping.batchFraction(5, 2, 1f), 0f)
        assertEquals(0f, ShelfMapping.batchFraction(0, 0, 1f), 0f)
    }

    @Test
    fun selection_toggles_one_book_at_a_time() {
        val first = ShelfMapping.toggleSelection(emptySet(), "b1")
        assertEquals(setOf("b1"), first)
        assertEquals(setOf("b1", "b2"), ShelfMapping.toggleSelection(first, "b2"))
        assertEquals(setOf("b2"), ShelfMapping.toggleSelection(setOf("b1", "b2"), "b1"))
    }

    @Test
    fun only_the_selection_can_be_deleted() {
        val books = ShelfUiState(books = listOf(book))
        assertTrue(ShelfMapping.deletable(books).isEmpty())
        val selecting = books.copy(selectMode = true, selected = setOf("b1"))
        assertEquals(listOf("b1"), ShelfMapping.deletable(selecting))
        assertTrue(ShelfMapping.deletable(selecting.copy(selected = emptySet())).isEmpty())
    }

    @Test
    fun state_defaults_are_an_empty_shelf_without_a_job() {
        val state = ShelfUiState()
        assertTrue(state.books.isEmpty())
        assertTrue(state.selected.isEmpty())
        assertEquals(false, state.selectMode)
        assertNull(state.job)
        assertNull(state.languagePrompt)
        assertNull(state.exportFileName)
    }
}
