package com.tools123.epubreader.ui.browser

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.prefs.*
import com.tools123.epubreader.ui.shelf.LanguageChoices

@Composable
internal fun SiteTranslationDialog(state: BrowserUiState, onDismiss: () -> Unit, onSave: (SiteTranslationPreference) -> Unit) {
    var preference by remember { mutableStateOf(state.sitePreference) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browser_site_translation)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(BrowserSitePreferences.host(state.url), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.browser_site_language), modifier = Modifier.padding(top = 12.dp))
                Choice(stringResource(R.string.browser_site_global_language), preference.targetLanguage == null) {
                    preference = preference.copy(targetLanguage = null)
                }
                LanguageChoices.all.forEach { language ->
                    Choice(stringResource(language.labelRes), preference.targetLanguage == language.stored) {
                        preference = preference.copy(targetLanguage = language.stored)
                    }
                }
                HorizontalDivider()
                listOf(SiteTranslationMode.DEFAULT to R.string.browser_site_default,
                    SiteTranslationMode.ALWAYS to R.string.browser_site_always,
                    SiteTranslationMode.NEVER to R.string.browser_site_never).forEach { (mode, label) ->
                    Choice(stringResource(label), preference.mode == mode) { preference = preference.copy(mode = mode) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(preference) }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } })
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected, onClick = null)
            Text(label, modifier = Modifier.padding(start = 8.dp))
        }
    }
}
