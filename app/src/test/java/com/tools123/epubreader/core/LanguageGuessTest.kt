package com.tools123.epubreader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageGuessTest {

    @Test fun hindiAndPolishUseTheirOwnWritingSystems() {
        assertEquals(Script.DEVANAGARI, TargetScript.of("Hindi"))
        assertEquals(Script.LATIN, TargetScript.of("Polish"))
        assertTrue(SameLanguage.keepsOriginal("आज मौसम अच्छा है", "Hindi", "hi"))
        assertFalse(SameLanguage.keepsOriginal("Это книга", "Polish", "ru"))
    }

    @Test fun sharedAlphabetIsNotProofOfTheSameLanguage() {
        assertFalse(SameLanguage.keepsOriginal("Bonjour le monde", "English", "fr"))
        assertFalse(SameLanguage.keepsOriginal("Bonjour le monde", "English"))
        assertTrue(SameLanguage.keepsOriginal("Bonjour le monde", "French", "fr"))
        assertFalse(SameLanguage.keepsOriginal("你好 hello world", "中文", "zh"))
        assertFalse(SameLanguage.keepsOriginal("日本語", "中文", "ja"))
        assertFalse(SameLanguage.keepsOriginal("नमस्ते", "English"))
        assertFalse(SameLanguage.keepsOriginal("Paris", "English", "und"))
    }

    @Test
    fun letters_are_counted_by_the_writing_system_they_are_written_in() {
        val count = ScriptCount.of("Neln 尼尔恩 said こんにちは 하고")
        assertEquals(8, count.latin)
        assertEquals(3, count.han)
        assertEquals(5, count.kana)
        assertEquals(2, count.hangul)
        assertEquals(18, count.letters)
        assertEquals(Script.LATIN, count.dominant())
    }

    @Test
    fun japanese_kana_is_taken_out_of_the_han_count() {
        val count = ScriptCount.of("日本語の文章を読む")
        assertEquals(3, count.kana)
        assertEquals(6, count.han)
    }

    @Test
    fun a_text_without_letters_has_no_writing_system_at_all() {
        assertEquals(0, ScriptCount.of("12,500 — …").letters)
        assertNull(ScriptCount.of("12,500 — …").dominant())
    }

    @Test
    fun a_target_label_names_a_writing_system_whatever_way_it_is_written() {
        assertEquals(Script.HAN, TargetScript.of("简体中文"))
        assertEquals(Script.HAN, TargetScript.of("繁體中文"))
        assertEquals(Script.HAN, TargetScript.of("Chinese"))
        assertEquals(Script.KANA, TargetScript.of("日语"))
        assertEquals(Script.HANGUL, TargetScript.of("韩语"))
        assertEquals(Script.CYRILLIC, TargetScript.of("俄语"))
        assertEquals(Script.ARABIC, TargetScript.of("阿拉伯语"))
        assertEquals(Script.LATIN, TargetScript.of("English"))
        assertEquals(Script.LATIN, TargetScript.of("Deutsch"))
    }

    @Test
    fun a_language_this_app_does_not_know_never_skips_a_paragraph() {
        assertNull(TargetScript.of("Klingon"))
        assertNull(TargetScript.of(""))
        assertFalse(SameLanguage.keepsOriginal("This is English prose.", "Klingon"))
    }

    @Test
    fun a_paragraph_in_the_language_asked_for_keeps_the_books_own_words() {
        assertTrue(SameLanguage.keepsOriginal("尼尔恩举起了手，风从门缝里灌进来。", "简体中文"))
        assertTrue(SameLanguage.keepsOriginal("Chapter Twelve", "English", "en"))
        assertTrue(SameLanguage.keepsOriginal("12,500", "简体中文"))
        assertTrue(SameLanguage.keepsOriginal("· · · · · 47", "English"))
    }

    @Test
    fun a_paragraph_the_reader_cannot_read_yet_is_still_translated() {
        assertFalse(SameLanguage.keepsOriginal("Neln raised his hand against the wraith.", "简体中文"))
        assertFalse(SameLanguage.keepsOriginal("The Wraith 幽灵 raised his Neln 尼尔恩 hand now", "简体中文"))
    }

    @Test
    fun japanese_never_counts_as_chinese_even_when_most_characters_are_shared() {
        assertFalse(SameLanguage.keepsOriginal("日本語の文章を読む", "简体中文"))
        assertFalse(SameLanguage.keepsOriginal("日本語です", "中文"))
    }

    @Test
    fun a_chinese_book_asked_for_the_other_variant_still_gets_a_model() {
        val simplified = "尼尔恩举起了手，风从门缝里灌进来。这句话关于时间、电话和语言。"
        val traditional = "尼爾恩舉起了手，風從門縫裡灌進來。這句話關於時間、電話和語言。"
        assertFalse(SameLanguage.keepsOriginal(simplified, "繁體中文"))
        assertFalse(SameLanguage.keepsOriginal(traditional, "简体中文"))
        assertTrue(SameLanguage.keepsOriginal(simplified, "简体中文"))
        assertTrue(SameLanguage.keepsOriginal(traditional, "繁體中文"))
        assertTrue(SameLanguage.keepsOriginal(simplified, "中文"))
    }

    @Test
    fun a_variant_label_says_which_chinese_the_reader_asked_for() {
        assertTrue(TargetScript.traditionalLabel("繁體中文"))
        assertTrue(TargetScript.traditionalLabel("Traditional Chinese"))
        assertFalse(TargetScript.traditionalLabel("简体中文"))
        assertFalse(TargetScript.traditionalLabel("中文"))
        assertTrue(TargetScript.simplifiedLabel("简体中文"))
        assertTrue(TargetScript.simplifiedLabel("Simplified Chinese"))
        assertFalse(TargetScript.simplifiedLabel("繁體中文"))
        assertFalse(TargetScript.simplifiedLabel("中文"))
    }
}
