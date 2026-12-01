package com.tools123.epubreader.core

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

object AppUiLocale {
    private val supported = setOf("en", "zh", "ja", "vi", "id", "in", "es", "pt", "fr", "de", "ko", "th")
    private const val PREFS = "app_ui_language"
    private const val KEY = "tag"

    @Volatile var current: Locale = Locale.ENGLISH
        private set

    fun selectedTag(context: Context): String = runCatching {
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales?.get(0)?.toLanguageTag().orEmpty()
        } else context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
    }.getOrDefault("")

    fun refresh(context: Context): Locale {
        val language = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                val manager = context.getSystemService(LocaleManager::class.java)
                manager?.applicationLocales?.get(0) ?: manager?.systemLocales?.get(0)
            } else {
                val tag = selectedTag(context)
                if (tag.isEmpty()) Resources.getSystem().configuration.locales[0] else Locale.forLanguageTag(tag)
            }
        }.getOrNull()
        return (language?.takeIf { it.language in supported } ?: Locale.ENGLISH).also { current = it }
    }

    fun select(context: Context, tag: String) {
        if (Build.VERSION.SDK_INT >= 33) {
            val manager = context.getSystemService(LocaleManager::class.java) ?: return
            manager.applicationLocales = LocaleList.forLanguageTags(tag)
        } else {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, tag).apply()
            refresh(context)
        }
    }

    fun contextForUi(context: Context): Context {
        val locale = current
        if (context.resources.configuration.locales == LocaleList(locale)) return context
        return context.createConfigurationContext(Configuration().apply { setLocale(locale) })
    }
}
