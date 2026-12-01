package com.tools123.epubreader.ui.reader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TocTranslationTest {
    @Test fun closingPausesAndReopeningResumesOnlyUnfinishedTitles() = runTest {
        val model = TocTranslation(this)
        val second = CompletableDeferred<String>()
        val calls = mutableListOf<String>()
        model.start(listOf("a" to "First", "b" to "Second"), { "error" }) { href, _ ->
            calls += href
            if (href == "a") "一" else second.await()
        }
        runCurrent()
        model.pause()
        assertTrue(model.state.value.enabled)
        assertFalse(model.state.value.loading)
        assertEquals("一", model.state.value.title("a", "First"))
        second.complete("二")
        advanceUntilIdle()
        assertEquals("Second", model.state.value.title("b", "Second"))
        model.resume()
        advanceUntilIdle()
        assertEquals(listOf("a", "b", "b"), calls)
        assertEquals("二", model.state.value.title("b", "Second"))
        assertEquals(2, model.state.value.done)
    }

    @Test fun showsCompletedTitlesImmediatelyAndCancelRestoresOriginals() = runTest {
        val second = CompletableDeferred<String>()
        val model = TocTranslation(this)
        model.start(listOf("a" to "First", "b" to "Second"), { it.message.orEmpty() }) { href, _ ->
            if (href == "a") "第一章" else second.await()
        }
        runCurrent()
        assertEquals("第一章", model.state.value.title("a", "First"))
        assertEquals("Second", model.state.value.title("b", "Second"))
        assertTrue(model.state.value.loading)
        assertEquals(1, model.state.value.done)
        model.cancel()
        second.complete("第二章")
        advanceUntilIdle()
        assertFalse(model.state.value.enabled)
        assertFalse(model.state.value.loading)
        assertEquals("First", model.state.value.title("a", "First"))
        assertTrue(model.state.value.titles.isEmpty())
    }

    @Test fun lateResultFromCancelledRunCannotOverwriteNewRun() = runTest {
        val old = CompletableDeferred<String>()
        val model = TocTranslation(this)
        model.start(listOf("a" to "Old"), { "error" }) { _, _ ->
            withContext(NonCancellable) { old.await() }
        }
        runCurrent()
        model.start(listOf("a" to "New"), { "error" }) { _, _ -> "新译文" }
        runCurrent()
        old.complete("旧译文")
        advanceUntilIdle()
        assertEquals("新译文", model.state.value.title("a", "New"))
        assertFalse(model.state.value.loading)
    }

    @Test fun sameLanguageBlankResultKeepsTitleAndCompletes() = runTest {
        val model = TocTranslation(this)
        model.start(listOf("a" to "第一章"), { "error" }) { _, _ -> "" }
        advanceUntilIdle()
        assertEquals("第一章", model.state.value.title("a", "第一章"))
        assertTrue(model.state.value.enabled)
        assertFalse(model.state.value.loading)
        assertEquals(1, model.state.value.done)
    }

    @Test fun failureLeavesSuccessfulTitlesVisibleAndAllowsRestore() = runTest {
        val model = TocTranslation(this)
        model.start(listOf("a" to "One", "b" to "Two"), { "Failed" }) { href, _ ->
            if (href == "a") "一" else error("offline failure")
        }
        advanceUntilIdle()
        assertEquals("一", model.state.value.title("a", "One"))
        assertEquals("Two", model.state.value.title("b", "Two"))
        assertEquals("Failed", model.state.value.error)
        assertFalse(model.state.value.loading)
        model.cancel()
        assertNull(model.state.value.error)
        assertEquals("One", model.state.value.title("a", "One"))
    }
}
