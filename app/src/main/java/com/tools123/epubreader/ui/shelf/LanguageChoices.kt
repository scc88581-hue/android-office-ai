package com.tools123.epubreader.ui.shelf

import androidx.annotation.StringRes
import com.tools123.epubreader.R

data class LanguageChoice(@StringRes val labelRes: Int, val stored: String, val tag: String = "")

object LanguageChoices {

    val all: List<LanguageChoice> = listOf(
        LanguageChoice(R.string.app_language_simplified_chinese, "简体中文", "zh-CN"),
        LanguageChoice(R.string.app_language_traditional_chinese, "繁體中文", "zh-TW"),
        LanguageChoice(R.string.app_language_english, "英语", "en-US"),
        LanguageChoice(R.string.app_language_japanese, "日语", "ja-JP"),
        LanguageChoice(R.string.app_language_korean, "韩语", "ko-KR"),
        LanguageChoice(R.string.app_language_french, "法语", "fr-FR"),
        LanguageChoice(R.string.app_language_german, "德语", "de-DE"),
        LanguageChoice(R.string.app_language_vietnamese, "越南语", "vi-VN"),
        LanguageChoice(R.string.app_language_spanish, "西班牙语", "es-ES"),
    )

    fun find(stored: String): LanguageChoice? = all.firstOrNull { it.stored == stored.trim() }

    // BCP-47 tag for the system TTS engine; falls back to the current locale for unknown names.
    fun tagFor(stored: String): String =
        find(stored)?.tag?.takeIf { it.isNotBlank() } ?: java.util.Locale.getDefault().toLanguageTag()
}
