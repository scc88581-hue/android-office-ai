package com.tools123.epubreader.data.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineBatchFormatTest {

    @Test
    fun a_chapter_is_sent_in_a_few_asks_instead_of_one_per_sentence() {
        val items = (0 until 12).map { index -> "p$index" to "Sentence number $index." }
        assertEquals(listOf(5, 5, 2), OfflineBatchFormat.groups(items).map { it.size })
    }

    @Test
    fun an_ask_stops_at_its_character_budget_and_never_drops_a_segment() {
        val long = "x".repeat(200)
        val items = (0 until 5).map { index -> "p$index" to long }
        val groups = OfflineBatchFormat.groups(items)
        assertEquals(listOf(3, 2), groups.map { it.size })
        assertEquals(5, groups.sumOf { it.size })
        val huge = (0 until 2).map { index -> "p$index" to "y".repeat(900) }
        assertEquals(listOf(1, 1), OfflineBatchFormat.groups(huge).map { it.size })
    }

    @Test
    fun every_segment_is_numbered_so_the_answer_can_be_matched_back() {
        val prompt = OfflineBatchFormat.prompt(
            segments = listOf("The hall was cold.", "He bowed."),
            targetLanguage = "简体中文",
            context = "The door stood wide.",
            glossary = "Vaelin = 维林",
        )
        assertTrue(prompt.contains("简体中文"))
        assertTrue(prompt.contains("只需要输出翻译后的结果"))
        assertTrue(prompt.contains("1. The hall was cold."))
        assertTrue(prompt.contains("2. He bowed."))
        assertTrue(!prompt.contains("Vaelin 翻译成 维林"))
        assertTrue(prompt.contains("背景信息："))
        assertTrue(prompt.contains("The door stood wide."))
        assertTrue(
            "the background has to be kept out of the answer, or a small model writes it into the 译文",
            prompt.contains("不要把它写进译文"),
        )
    }

    @Test
    fun a_named_source_language_is_stated_in_whichever_language_the_ask_is_written_in() {
        val zh = OfflineBatchFormat.singlePrompt("Hello there.", "简体中文", null, "", sourceLanguage = "英语")
        assertTrue(zh.contains("原文语言：英语"))
        assertTrue(zh.contains("将以下文本翻译为简体中文"))
        val en = OfflineBatchFormat.singlePrompt("你好。", "English", null, "", sourceLanguage = "简体中文")
        assertTrue(en.contains("Source language: 简体中文"))
        assertTrue(en.contains("Translate the following text into English"))
    }

    @Test
    fun an_ask_without_a_source_language_leaves_the_guess_to_the_model() {
        val blank = OfflineBatchFormat.singlePrompt("Hello there.", "简体中文", null, "")
        assertTrue(!blank.contains("原文语言"))
        assertTrue(!OfflineBatchFormat.singlePrompt("你好。", "English", null, "").contains("Source language"))
    }

    @Test
    fun only_lines_that_give_a_translation_are_kept_in_the_terms_block() {
        val prompt = OfflineBatchFormat.prompt(
            segments = listOf("Vaelin arrived."),
            targetLanguage = "简体中文",
            context = null,
            glossary = "notes about the model\nVaelin = 维林\n\n",
        )
        assertTrue(prompt.contains("Vaelin 翻译成 维林"))
        assertTrue(!prompt.contains("notes about the model"))
    }

    @Test
    fun an_answer_is_read_back_in_the_order_the_segments_were_sent() {
        val answer = OfflineBatchFormat.parse("1. 大厅很冷。\n2. 他鞠了一躬。", count = 2)
        assertEquals(listOf("大厅很冷。", "他鞠了一躬。"), answer)
        assertEquals(listOf("大厅很冷。"), OfflineBatchFormat.parse("1）大厅很冷。", count = 1))
        assertEquals(listOf("大厅很冷。"), OfflineBatchFormat.parse("1. 让我想想……</think>大厅很冷。", count = 1))
    }

    @Test
    fun an_answer_that_cannot_be_matched_is_refused_rather_than_guessed() {
        assertNull(OfflineBatchFormat.parse("1. 大厅很冷。", count = 2))
        assertNull(OfflineBatchFormat.parse("大厅很冷。他鞠了一躬。", count = 1))
        assertNull(OfflineBatchFormat.parse("2. 大厅很冷。\n3. 他鞠了一躬。", count = 2))
        assertNull(OfflineBatchFormat.parse("", count = 1))
    }

    @Test
    fun the_room_left_for_the_answer_follows_the_text_that_went_in() {
        assertEquals(256, OfflineBatchFormat.maxTokens(listOf("hi")))
        assertTrue(OfflineBatchFormat.maxTokens(listOf("x".repeat(400))) > 800)
        assertEquals(1500, OfflineBatchFormat.maxTokens(List(6) { "x".repeat(900) }))
    }
}
