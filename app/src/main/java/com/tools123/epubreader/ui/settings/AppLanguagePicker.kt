package com.tools123.epubreader.ui.settings

import com.tools123.epubreader.core.AppUiLocale
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.tools123.epubreader.R
import com.tools123.epubreader.ui.design.Tools123Menu
import com.tools123.epubreader.ui.design.Tools123MenuRow
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123SettingsRow

private data class AppLanguage(val tag: String, val label: Int)

private val appLanguages = listOf(
    AppLanguage("", R.string.app_language_follow_system),
    AppLanguage("zh-Hans", R.string.app_language_simplified_chinese),
    AppLanguage("zh-Hant", R.string.app_language_traditional_chinese),
    AppLanguage("en", R.string.app_language_english),
    AppLanguage("ja", R.string.app_language_japanese),
    AppLanguage("vi", R.string.app_language_vietnamese),
    AppLanguage("id", R.string.app_language_indonesian),
    AppLanguage("es", R.string.app_language_spanish),
    AppLanguage("pt", R.string.app_language_portuguese),
    AppLanguage("fr", R.string.app_language_french),
    AppLanguage("de", R.string.app_language_german),
    AppLanguage("ko", R.string.app_language_korean),
    AppLanguage("th", R.string.app_language_thai),
)

@Composable
internal fun AppLanguagePicker() {
    val activity = androidx.activity.compose.LocalActivity.current
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val selectedTag = AppUiLocale.selectedTag(context)
    val selected = appLanguages.firstOrNull { it.tag == selectedTag } ?: appLanguages.first()
    Box(modifier = Modifier) {
        Tools123SettingsRow(
            title = stringResource(R.string.settings_app_language),
            value = stringResource(selected.label),
            icon = Tools123Icons.languageAlt,
            onClick = { open = true },
        )
        Tools123Menu(expanded = open, onDismiss = { open = false }) {
            appLanguages.forEach { language ->
                Tools123MenuRow(
                    label = stringResource(language.label),
                    checked = (selected.tag == language.tag).let { if (it) true else null },
                    onClick = {
                        open = false
                        AppUiLocale.select(context, language.tag)
                        if (Build.VERSION.SDK_INT < 33) {
                            activity?.recreate()
                        }
                    },
                )
            }
        }
    }
}

