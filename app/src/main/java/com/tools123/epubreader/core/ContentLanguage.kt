package com.tools123.epubreader.core

import java.util.Locale

object ContentLanguage {
    fun tag(value: String?): String? {
        val raw = value?.trim()?.replace('_', '-')?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { Locale.Builder().setLanguageTag(raw).build() }
            .getOrNull()?.takeIf { it.language.isNotEmpty() && it.language != "und" }?.toLanguageTag()
    }

    fun target(label: String): String =
        com.tools123.epubreader.ui.shelf.LanguageChoices.find(label)?.tag
            ?: SameLanguage.targetCode(label) ?: tag(label) ?: "und"
}
