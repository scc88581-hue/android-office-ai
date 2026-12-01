package com.tools123.epubreader.ui.settings


import com.tools123.epubreader.ui.i18n.uiText

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.prefs.ApiDraft
import com.tools123.epubreader.ui.design.Tools123BackBar
import com.tools123.epubreader.ui.design.Tools123Divider
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Menu
import com.tools123.epubreader.ui.design.Tools123MenuRow
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123SectionHead
import com.tools123.epubreader.ui.design.Tools123SettingsRow
import com.tools123.epubreader.ui.design.Tools123Spinner
import com.tools123.epubreader.ui.design.designMetrics
import com.tools123.epubreader.ui.labelRes
import com.tools123.epubreader.ui.shelf.LanguageChoices
import java.util.Locale

@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    onBack: () -> Unit = {},
    onOpenTasks: () -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onOpenStats: () -> Unit = {},
) {
    val state by vm.state.collectAsState()
    var targetLanguage by remember(state.api.targetLanguage) { mutableStateOf(state.api.targetLanguage) }
    var glossary by remember(state.api.glossary) { mutableStateOf(state.api.glossary) }
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(SettingsPage.HOME) }
    val m = designMetrics()
    val settingsScroll = rememberScrollState()
    var information by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    if (information != null) {
        AppInformationPage(information!!, onBack = { information = null })
        return
    }


    val buildDraft: () -> ApiDraft = {
        ApiDraft.of(state.api).copy(targetLanguage = targetLanguage, glossary = glossary)
    }

    val goUp: () -> Unit = {
        if (page == SettingsPage.HOME) {
            onBack()
        } else {
            if (page == SettingsPage.TRANSLATE || page == SettingsPage.GLOSSARY) vm.saveAll(buildDraft())
            page = if (page == SettingsPage.GLOSSARY) SettingsPage.TRANSLATE else SettingsPage.HOME
        }
    }
    BackHandler(onBack = goUp)

    Tools123Page(
        maxContentWidth = 840.dp,
        topBar = {
            Tools123BackBar(
                title = stringResource(
                    when (page) {
                        SettingsPage.HOME -> R.string.settings_title
                        SettingsPage.GLOSSARY -> R.string.settings_glossary
                        SettingsPage.TRANSLATE -> R.string.settings_page_translate
                        SettingsPage.FONTS -> R.string.settings_page_fonts
                    },
                ),
                onBack = goUp,
            )
        },
    ) { _ ->
        if (!state.loaded) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Tools123Spinner(size = 26.dp, stroke = 2.4.dp)
            }
        } else if (page == SettingsPage.FONTS) {
            com.tools123.epubreader.ui.reader.ReaderFontPicker(state.style, standalone = true, onChange = vm::setStyle)
        } else {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(settingsScroll)
                .padding(bottom = designMetrics().gapWide),
            verticalArrangement = Arrangement.spacedBy(designMetrics().gap),
        ) {
            if (page == SettingsPage.HOME) {
                PowerProtection()
                SettingsHome(onOpen = { page = it }, onOpenTasks = onOpenTasks, onOpenStats = onOpenStats, onOpenTrash = onOpenTrash)
                AppInformationSection(onOpen = { information = it })
            }
            if (page == SettingsPage.TRANSLATE) {
            AppLanguagePicker()
            var languageOpen by remember { mutableStateOf(false) }
            val languageLabel = LanguageChoices.find(targetLanguage)?.let { stringResource(it.labelRes) } ?: targetLanguage
            Box(Modifier.fillMaxWidth()) {
                Tools123SettingsRow(
                    title = stringResource(R.string.settings_target_language),
                    value = languageLabel,
                    icon = Tools123Icons.languageAlt,
                    onClick = { languageOpen = true },
                )
                Tools123Menu(expanded = languageOpen, onDismiss = { languageOpen = false }) {
                    LanguageChoices.all.forEach { choice ->
                        Tools123MenuRow(
                            label = stringResource(choice.labelRes),
                            checked = (targetLanguage == choice.stored).let { if (it) true else null },
                            onClick = {
                                targetLanguage = choice.stored
                                glossary = state.api.glossaryFor(choice.stored)
                                vm.saveAll(buildDraft())
                                languageOpen = false
                            },
                        )
                    }
                }
            }
            Tools123SettingsRow(
                title = stringResource(R.string.settings_glossary),
                value = uiText(com.tools123.epubreader.R.string.ui_manage_terms_and_import_a_glossary),
                icon = Tools123Icons.translate,
                onClick = { page = SettingsPage.GLOSSARY },
            )
            }
            if (page == SettingsPage.GLOSSARY) {
                FileGlossaries(language = targetLanguage, shared = glossary, onSharedChange = {
                    glossary = it
                    vm.saveAll(buildDraft())
                })
            }



        }
        }
    }
}

/** One run of content that is not a row - a slider, a chip row, a note - inside the page's gutter. */
@Composable
private fun Block(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.padding(horizontal = designMetrics().gutter),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

/** The line above a slider: the parameter name and its current value, in one piece of text. */
@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 6.dp),
    )
}

/** A quiet line of explanation under a control. */
@Composable
private fun BodyNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A failed download or a rejected key, in the one colour the app uses for "this went wrong". */
@Composable
private fun ErrorLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(start = designMetrics().gutter, end = designMetrics().gutter),
    )
}

private fun formatBytes(value: Long): String = when {
    value <= 0L -> "--"
    value >= 1024L * 1024L * 1024L -> "%.2f GB".format(Locale.US, value / 1024.0 / 1024.0 / 1024.0)
    else -> "%.1f MB".format(Locale.US, value / 1024.0 / 1024.0)
}

private enum class SettingsPage { HOME, TRANSLATE, GLOSSARY, FONTS }

@Composable
private fun SettingsHome(onOpen: (SettingsPage) -> Unit, onOpenTasks: () -> Unit, onOpenStats: () -> Unit, onOpenTrash: () -> Unit) {
    val rows = listOf(
        Triple(SettingsPage.TRANSLATE, R.string.settings_page_translate, Tools123Icons.translate),
        Triple(SettingsPage.FONTS, R.string.settings_page_fonts, Tools123Icons.fontSize),
    )
    rows.forEachIndexed { index, row ->
        Tools123SettingsRow(
            title = stringResource(row.second),
            icon = row.third,
            onClick = { onOpen(row.first) },
            divider = index < rows.lastIndex,
        )
    }
    Tools123SettingsRow(title = stringResource(R.string.settings_page_tasks), icon = Tools123Icons.clock, onClick = onOpenTasks, divider = true)
    Tools123SettingsRow(title = uiText(com.tools123.epubreader.R.string.stats_title), icon = Tools123Icons.stats, onClick = onOpenStats, divider = true)
    Tools123SettingsRow(title = uiText(com.tools123.epubreader.R.string.ui_trash), icon = Tools123Icons.trash, onClick = onOpenTrash, divider = true)
    AppearanceChoices()

}


