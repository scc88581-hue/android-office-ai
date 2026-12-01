package com.tools123.epubreader.ui.shelf

import com.tools123.epubreader.data.prefs.ApiConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanguageChoicesTest {

    @Test
    fun the_default_target_language_is_one_of_the_choices() {
        val default = ApiConfig().targetLanguage
        assertEquals(default, LanguageChoices.find(default)?.stored)
    }

    @Test
    fun find_matches_the_stored_spelling_of_a_choice() {
        assertEquals("日语", LanguageChoices.find("日语")?.stored)
        assertEquals("日语", LanguageChoices.find("  日语 ")?.stored)
        assertNull(LanguageChoices.find("Portuguese"))
    }

    @Test
    fun each_choice_has_its_own_label() {
        assertEquals(LanguageChoices.all.size, LanguageChoices.all.map { it.labelRes }.distinct().size)
    }

    @Test
    fun every_choice_can_hand_the_read_aloud_engine_a_bcp47_tag() {
        LanguageChoices.all.forEach { choice ->
            assertEquals(choice.tag, LanguageChoices.tagFor(choice.stored))
        }
        assertEquals("en-US", LanguageChoices.tagFor("英语"))
    }

    @Test
    fun an_unknown_language_name_falls_back_to_the_phone_locale_for_read_aloud() {
        assertEquals(java.util.Locale.getDefault().toLanguageTag(), LanguageChoices.tagFor("Portuguese"))
        assertEquals(java.util.Locale.getDefault().toLanguageTag(), LanguageChoices.tagFor(""))
    }
}
