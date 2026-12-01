package com.tools123.epubreader.data.repo

import com.tools123.epubreader.data.db.ChapterDao
import com.tools123.epubreader.data.db.ChapterEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRepositoryTest {

    private class FakeChapterDao(private val chapters: List<ChapterEntity>) : ChapterDao {
        var lastLimit: Int? = null
            private set

        override suspend fun searchChapters(bookId: String) = chapters.filter { it.bookId == bookId }.map {
            com.tools123.epubreader.data.db.SearchChapterInfo(it.href, it.title, it.plainText.codePointCount(0, it.plainText.length))
        }
        override suspend fun searchChunk(bookId: String, href: String, start: Int, length: Int): String? {
            val text = chapters.firstOrNull { it.bookId == bookId && it.href == href }?.plainText ?: return null
            val points = text.codePointCount(0, text.length)
            val first = (start - 1).coerceIn(0, points)
            return text.substring(text.offsetByCodePoints(0, first), text.offsetByCodePoints(0, (first + length).coerceAtMost(points)))
        }
        override suspend fun insertAll(items: List<ChapterEntity>) = Unit
        override suspend fun lastHref(bookId: String): String? = chapters.filter { it.bookId == bookId }.maxByOrNull { it.spineIndex }?.href

        override suspend fun byBook(bookId: String): List<ChapterEntity> = chapters
        override suspend fun byHref(bookId: String, href: String): ChapterEntity? =
            chapters.firstOrNull { it.href == href }

        override suspend fun search(
            bookId: String,
            like: String,
            limit: Int,
            offset: Int,
        ): List<ChapterEntity> {
            lastLimit = limit
            val needle = unescapeLike(like.removePrefix("%").removeSuffix("%"))
            return chapters
                .filter { it.plainText.contains(needle, ignoreCase = true) }
                .drop(offset)
                .take(limit)
        }

        override suspend fun deleteByBook(bookId: String) = Unit
    }

    private val chapters = listOf(
        ChapterEntity(
            bookId = "b1", href = "c1.xhtml", spineIndex = 0, title = "第一章", tocLevel = 0,
            plainText = "很久很久以前，在一个遥远的王国里住着一条龙。这条龙会喷火。",
        ),
        ChapterEntity(
            bookId = "b1", href = "c2.xhtml", spineIndex = 1, title = "第二章", tocLevel = 0,
            plainText = "骑士出发去寻找那条龙。",
        ),
        ChapterEntity(
            bookId = "b1", href = "c3.xhtml", spineIndex = 2, title = "第三章", tocLevel = 0,
            plainText = "这一章有 100 个金币，也有 100% 的勇气。",
        ),
    )

    @Test
    fun returns_hits_with_context_snippet() = runTest {
        val repo = SearchRepository(FakeChapterDao(chapters))
        val hits = repo.search("b1", "龙")
        assertEquals(listOf("c1.xhtml", "c1.xhtml", "c2.xhtml"), hits.map { it.chapterHref })
        assertTrue(hits[0].snippet.contains("龙"))
        assertEquals("第一章", hits[0].chapterTitle)
    }

    @Test
    fun repeated_matches_do_not_overlap_at_chunk_or_cursor_boundaries() = runTest {
        val repo = SearchRepository(FakeChapterDao(listOf(chapters[0].copy(plainText = "a".repeat(16388)))))
        val expected = (0..16383 step 5).toList()
        val first = repo.search("b1", "aaaaa", limit = 3225)
        val rest = repo.search("b1", "aaaaa", after = first.last().cursor)
        assertEquals(expected, (first + rest).map { it.sourceOffset })
        assertEquals(expected.drop(first.size), repo.search("b1", "aaaaa", offset = first.size).map { it.sourceOffset })
    }

    @Test
    fun searches_large_chapters_across_chunks_and_preserves_unicode_positions() = runTest {
        val text = "😀".repeat(16380) + "边界测试 " + "x".repeat(2000000) + " 尾部测试"
        val repo = SearchRepository(FakeChapterDao(listOf(chapters[0].copy(plainText = text))))
        assertEquals(1, repo.search("b1", "边界测试").size)
        assertEquals(1, repo.search("b1", "尾部测试").size)
    }

    @Test
    fun pagination_does_not_drop_repeated_matches_or_stop_at_thirty() = runTest {
        val repo = SearchRepository(FakeChapterDao(listOf(chapters[0].copy(plainText = "needle ".repeat(450)))))
        assertEquals(450, repo.search("b1", "needle").size)
        val first = repo.search("b1", "needle", 200)
        val second = repo.search("b1", "needle", 200, 200)
        val last = repo.search("b1", "needle", 200, 400)
        assertEquals(450, (first + second + last).size)
        assertEquals(450, (first + second + last).map { it.ratio }.distinct().size)
    }

    @Test
    fun normalized_search_handles_full_width_ligatures_hyphenated_lines_and_cjk_breaks() = runTest {
        val repo = SearchRepository(FakeChapterDao(listOf(chapters[0].copy(plainText = "ＡＢＣ ﬁle trans-\nlation 中\n文"))))
        for (query in listOf("abc", "file", "translation", "中文")) assertEquals(query, 1, repo.search("b1", query).size)
    }

    @Test
    fun repeated_prefix_matching_is_correct_and_cooperatively_cancellable() {
        assertEquals(listOf(190000), searchMatches("a".repeat(200000) + "b", "a".repeat(10000) + "b").toList())
        var checks = 0
        try {
            searchMatches("x".repeat(100000), "not found") { if (++checks == 3) throw kotlinx.coroutines.CancellationException() }.toList()
            throw AssertionError("Search ignored cancellation")
        } catch (_: kotlinx.coroutines.CancellationException) { assertEquals(3, checks) }
    }

    @Test
    fun continuation_uses_raw_chapter_offsets_after_normalization() = runTest {
        val prefix = "中   文 😀 ﬁle trans-\nlation "
        val text = prefix.repeat(1000) + "needle needle"
        val repo = SearchRepository(FakeChapterDao(listOf(chapters[0].copy(plainText = text))))
        val first = repo.search("b1", "needle", limit = 1).single()
        val second = repo.search("b1", "needle", limit = 1, after = first.cursor).single()
        assertEquals(text.codePointCount(0, text.indexOf("needle")), first.sourceOffset)
        assertEquals(first.sourceOffset + 7, second.sourceOffset)
        assertEquals("needle", second.matchedText)
        assertTrue(repo.search("b1", "needle", after = second.cursor).isEmpty())
    }

    @Test
    fun blank_query_returns_nothing() = runTest {
        val repo = SearchRepository(FakeChapterDao(chapters))
        assertTrue(repo.search("b1", "   ").isEmpty())
    }

    @Test
    fun percent_in_the_query_stays_part_of_the_search() = runTest {
        val repo = SearchRepository(FakeChapterDao(chapters))
        val hits = repo.search("b1", "100%")
        assertEquals(listOf("c3.xhtml"), hits.map { it.chapterHref })
        assertTrue(hits.single().snippet.contains("100%"))
        assertEquals("%100\\%%", searchLikePattern("100%"))
    }
}

private fun unescapeLike(value: String): String = buildString {
    var index = 0
    while (index < value.length) {
        if (value[index] == '\\' && index + 1 < value.length) {
            append(value[index + 1])
            index += 2
        } else {
            append(value[index])
            index += 1
        }
    }
}
