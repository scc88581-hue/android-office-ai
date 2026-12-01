package com.tools123.epubreader.data.repo

import com.tools123.epubreader.core.TermPair
import com.tools123.epubreader.data.db.FakeGlossaryDao
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlossaryRepositoryTest {

    private val dao = FakeGlossaryDao()
    private val glossary = GlossaryRepository(dao, now = { 7L })

    @Test
    fun a_name_settled_on_in_one_batch_is_what_the_next_batch_is_told() = runTest {
        glossary.learn("book", "zh-CN", listOf(TermPair("Vaelin", "维林")))
        assertEquals(listOf("Vaelin = 维林"), glossary.promptLines("book", "zh-CN"))
    }

    @Test
    fun the_first_wording_a_book_settles_on_is_the_one_it_keeps() = runTest {
        glossary.learn("book", "zh-CN", listOf(TermPair("Vaelin", "维林")))
        glossary.learn("book", "zh-CN", listOf(TermPair("Vaelin", "维林恩")))
        val rows = dao.terms("book", "zh-CN")
        assertEquals(1, rows.size)
        assertEquals("维林", rows.first().target)
    }

    @Test
    fun a_name_a_batch_answers_twice_is_counted_and_stays_one_line() = runTest {
        glossary.learn("book", "zh-CN", listOf(TermPair("Vaelin", "维林")))
        val added = glossary.learn("book", "zh-CN", listOf(TermPair("Vaelin", "维林")))
        assertEquals(0, added)
        assertEquals(1, dao.rows.size)
        assertEquals(2, dao.rows.first().seen)
    }

    @Test
    fun the_readers_own_wording_beats_what_a_model_answers_afterwards() = runTest {
        assertTrue(glossary.setManual("book", "zh-CN", "Vaelin", "瓦林"))
        glossary.learn("book", "zh-CN", listOf(TermPair("Vaelin", "维林")))
        val row = dao.rows.single()
        assertEquals("瓦林", row.target)
        assertTrue(row.manual)
    }

    @Test
    fun a_wording_the_reader_chose_is_offered_before_the_learned_ones() = runTest {
        glossary.learn("book", "zh-CN", listOf(TermPair("Aldermarch", "奥德马奇")))
        glossary.setManual("book", "zh-CN", "Vaelin", "瓦林")
        assertEquals(listOf("Vaelin = 瓦林", "Aldermarch = 奥德马奇"), glossary.promptLines("book", "zh-CN"))
    }

    @Test
    fun a_pair_that_is_not_a_term_is_refused() = runTest {
        assertFalse(glossary.setManual("book", "zh-CN", "   ", "瓦林"))
        assertFalse(glossary.setManual("book", "zh-CN", "Vaelin", "Vaelin"))
        assertEquals(0, glossary.learn("book", "zh-CN", listOf(TermPair("there", "there"))))
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun a_wording_can_be_taken_back_out_without_touching_another_language_or_book() = runTest {
        glossary.setManual("book", "zh-CN", "Vaelin", "瓦林")
        glossary.setManual("book", "zh-TW", "Vaelin", "瓦林恩")
        glossary.setManual("other", "zh-CN", "Vaelin", "林")
        glossary.remove("book", "zh-CN", listOf("Vaelin"))
        assertNull(glossary.find("book", "zh-CN", "Vaelin"))
        assertNotNull(glossary.find("book", "zh-TW", "Vaelin"))
        assertEquals(1, glossary.count("other", "zh-CN"))
        glossary.clear("book", "zh-TW")
        assertEquals(0, glossary.count("book", "zh-TW"))
        assertEquals(0, glossary.count("book", "zh-CN"))
        assertEquals(1, glossary.count("other", "zh-CN"))
    }

    @Test
    fun a_batch_may_teach_many_names_and_the_prompt_carries_only_the_first_few() = runTest {
        val pairs = (1..(glossary.promptLimit + 30)).map { index -> TermPair("Aldermark$index", "名字$index") }
        val added = glossary.learn("book", "zh-CN", pairs)
        assertEquals(glossary.promptLimit + 30, added)
        assertEquals(glossary.promptLimit + 30, glossary.count("book", "zh-CN"))
        assertEquals(glossary.promptLimit, glossary.promptLines("book", "zh-CN").size)
    }
}
