package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.core.AppUiLocale
import android.content.Context

/** BCP 47 tag the open craft engine should treat as Auto. */
internal fun craftUiLanguageTag(context: Context): String {
    return craftCatalogTag(AppUiLocale.current.toLanguageTag())
}

/**
 * The app locale, in a form the craft catalogs accept.
 * WordCraft has no European Portuguese catalog, so a bare `pt` uses Brazilian Portuguese.
 */
internal fun craftCatalogTag(tag: String): String {
    val parts = tag.trim().replace('_', '-').split('-').filter { it.isNotEmpty() }
    val primary = parts.firstOrNull()?.lowercase() ?: return "en"
    if (primary == "pt" && parts.none { it.equals("BR", ignoreCase = true) }) return "pt-BR"
    val language = if (primary == "in") "id" else primary
    return language + parts.drop(1).joinToString("") { "-" + it }
}
