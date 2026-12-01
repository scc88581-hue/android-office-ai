package com.tools123.epubreader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TermScanTest {

    private val passage = """
        Neln Batten walked to the edge of the Terrace. Neln Batten had been told the Wraith would come,
        and the Wraith came exactly as Neln Batten said. The door opened. The Wraith bowed, and Neln
        raised his hand. Ather was waiting on the stair, and Ather waited a long while.
    """.trimIndent()

    @Test
    fun a_name_that_keeps_coming_back_is_a_candidate() {
        val found = TermScan.candidates(passage, limit = 10, minRuns = 2)
        assertTrue(found.contains("Neln Batten"))
        assertTrue(found.contains("Wraith"))
        assertTrue(found.contains("Ather"))
    }

    @Test
    fun a_word_that_only_starts_sentences_is_not_a_name() {
        val found = TermScan.candidates(
            "The door opened. The wind rose. Wraith came without a word. Wraith bowed again.",
            minRuns = 2,
        )
        assertFalse(found.contains("The"))
        assertTrue(found.contains("Wraith"))
    }

    @Test
    fun a_short_form_inside_a_longer_name_is_dropped() {
        val found = TermScan.candidates("Neln Batten met Neln Batten, and Neln waved.", minRuns = 2)
        assertTrue(found.contains("Neln Batten"))
        assertFalse(found.contains("Neln"))
    }

    @Test
    fun a_name_repeating_in_chinese_is_a_candidate_and_a_function_word_is_not() {
        val text = "尼尔恩说，尼尔恩看见幽灵，尼尔恩又提起幽灵。幽灵走了。一个幽灵又来了。" +
            "我们说话，我们离开，我们再次说话，我们离开，我们走了很久很久。"
        val found = TermScan.candidates(text, limit = 20, minRuns = 2)
        assertTrue(found.any { it.contains("尼尔恩") })
        assertTrue(found.any { it.contains("幽灵") })
        assertFalse(found.contains("我们"))
        assertFalse(found.contains("一个"))
    }

    @Test
    fun only_the_most_repeated_words_are_kept() {
        val found = TermScan.candidates(passage, limit = 2, minRuns = 2)
        assertEquals(2, found.size)
    }

    @Test
    fun a_model_answer_of_term_lines_is_read_into_pairs() {
        val pairs = TermScan.parsePairs(
            """
                Neln Batten = 尼尔恩·巴顿
                Wraith = 幽灵
                "Ather" = 阿瑟
                not a pair at all
                Terrace = 露台
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                TermPair("Neln Batten", "尼尔恩·巴顿"),
                TermPair("Wraith", "幽灵"),
                TermPair("Ather", "阿瑟"),
                TermPair("Terrace", "露台"),
            ),
            pairs,
        )
    }

    @Test
    fun pairs_that_would_poison_a_book_are_dropped() {
        assertFalse(TermScan.isUseful(TermPair("Wraith", "Wraith")))
        assertFalse(TermScan.isUseful(TermPair("The", "那个")))
        assertFalse(TermScan.isUseful(TermPair("", "幽灵")))
        assertFalse(TermScan.isUseful(TermPair("12,500", "12500")))
        assertFalse(TermScan.isUseful(TermPair("Wraith", "幽灵。它站在门口。")))
        assertFalse(TermScan.isUseful(TermPair("Wraith", "幽灵\n第二行")))
        assertTrue(TermScan.isUseful(TermPair("Wraith", "幽灵")))
    }

    @Test
    fun a_pair_list_packed_with_semicolons_is_still_read() {
        assertEquals(
            listOf(TermPair("Neln", "尼尔恩"), TermPair("Wraith", "幽灵")),
            TermScan.parsePairs("Neln = 尼尔恩; Wraith = 幽灵"),
        )
    }

    @Test
    fun the_same_word_answered_twice_keeps_the_first_writing() {
        val pairs = TermScan.parsePairs("Neln = 尼尔恩\nNeln = 涅尔")
        assertEquals(1, pairs.size)
        assertEquals("尼尔恩", pairs.single().target)
    }
}
