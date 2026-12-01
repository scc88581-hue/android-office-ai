package com.tools123.epubreader.ui.tools

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.offline.OfflineModelState
import com.tools123.epubreader.data.prefs.ApiConfig
import com.tools123.epubreader.ui.design.Tools123ActionRow
import com.tools123.epubreader.ui.design.Tools123Button
import com.tools123.epubreader.ui.design.Tools123Divider
import com.tools123.epubreader.ui.design.Tools123Field
import com.tools123.epubreader.ui.design.Tools123IconAction
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Menu
import com.tools123.epubreader.ui.design.Tools123Plate
import com.tools123.epubreader.ui.design.Tools123ProgressBar
import com.tools123.epubreader.ui.design.Tools123Sheet
import com.tools123.epubreader.ui.design.Tools123SheetHeader
import com.tools123.epubreader.ui.design.Tools123TextButton
import com.tools123.epubreader.ui.design.Tools123TopBar
import com.tools123.epubreader.ui.design.tools123Clickable
import com.tools123.epubreader.ui.design.tools123Press
import com.tools123.epubreader.ui.design.designMetrics
import com.tools123.epubreader.ui.design.designRadius
import com.tools123.epubreader.ui.shelf.LanguageChoices

// With "detect the language" there is nothing recorded to swap, so the usual counterpart is used.
private val CHINESE: String = LanguageChoices.all.first { it.tag == "zh-CN" }.stored
private val ENGLISH: String = LanguageChoices.all.first { it.tag == "en-US" }.stored

private fun swapPair(source: String, target: String): Pair<String, String> {
    val counterpart = if (target == ENGLISH) CHINESE else ENGLISH
    return target to source.ifBlank { counterpart }
}

/**
 * The text page: what is typed in, and the answer, each on its own plate.
 *
 * Translation runs while typing, so the answer sits under the input instead of behind a button. The two
 * language fields and the model pill carry their own state: which pair is in use, and whether the words
 * come from the on-device model or from an API.
 */
@Composable
fun TextTranslatePage(
    vm: TranslateToolsViewModel,
    state: TranslateToolsUiState,
    config: ApiConfig,
    draft: String,
    onDraftChange: (String) -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onPhoto: () -> Unit,
    onAlbum: () -> Unit,
    onCopy: (String) -> Unit,
    copied: Boolean,
) {
    val m = designMetrics()
    val context = LocalContext.current
    val scroller = rememberScrollState()
    var editAnswer by remember { mutableStateOf(false) }
    var answerDraft by remember { mutableStateOf(state.translation) }
    var glossaryDraft by remember(config.glossaryFor()) { mutableStateOf(config.glossaryFor()) }
    var prefSheet by remember { mutableStateOf(false) }

    BackHandler { onBack() }

    LaunchedEffect(state.translation) {
        if (!editAnswer) answerDraft = state.translation
    }
    // Typing starts a new translation, so the edited answer no longer belongs on screen.
    LaunchedEffect(draft) { editAnswer = false }

    val targetLabel = languageLabel(config.targetLanguage)
    val sourceLabel = if (config.sourceLanguage.isBlank()) {
        stringResource(R.string.tools_lang_auto)
    } else {
        languageLabel(config.sourceLanguage)
    }
    val answer = answerDraft.ifBlank { state.translation }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .navigationBarsPadding(),
    ) {
        Tools123TopBar(
            title = stringResource(R.string.tools_text_translate),
            leadingContent = {
                Tools123IconAction(
                    icon = Tools123Icons.arrowBack,
                    description = stringResource(R.string.action_back),
                    onClick = onBack,
                )
            },
            actionContent = {
                Tools123IconAction(
                    icon = Tools123Icons.gear,
                    description = stringResource(R.string.nav_settings),
                    onClick = onOpenSettings,
                )
            },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = m.gutter)
                .padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(m.gapTight),
        ) {
            LanguageField(
                value = config.sourceLanguage,
                label = sourceLabel,
                includeAuto = true,
                modifier = Modifier.weight(1f),
                onSelect = vm::setSourceLanguage,
            )
            Tools123IconAction(
                icon = Tools123Icons.swap,
                description = stringResource(R.string.tools_lang_swap),
                tint = MaterialTheme.colorScheme.primary,
                onClick = {
                    val swapped = swapPair(config.sourceLanguage, config.targetLanguage)
                    vm.setSourceLanguage(swapped.first)
                    vm.setTargetLanguage(swapped.second)
                },
            )
            LanguageField(
                value = config.targetLanguage,
                label = targetLabel,
                includeAuto = false,
                modifier = Modifier.weight(1f),
                onSelect = vm::setTargetLanguage,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(scroller)
                .padding(bottom = 10.dp),
        ) {
            var expandSource by remember(answer.isNotBlank()) { mutableStateOf(false) }
            Tools123Plate(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = m.gutter)
                    .padding(top = m.gap),
                fill = MaterialTheme.colorScheme.surfaceContainer,
                shape = designRadius().card,
                contentPadding = 16.dp,
            ) {
                Column {
                    MergeLineBreaksSwitch()
                    if (answer.isNotBlank() && !expandSource) {
                        Text(draft, maxLines = 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().clickable { expandSource = true })
                        androidx.compose.material3.TextButton(onClick = { expandSource = true }) { Text(stringResource(R.string.expand_source)) }
                    } else BasicTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        textStyle = TextStyle(
                            fontSize = 17.sp,
                            lineHeight = 26.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                        keyboardActions = KeyboardActions.Default,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp, max = 220.dp)
                            .verticalScroll(rememberScrollState()),
                        decorationBox = { inner ->
                            if (draft.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.tools_text_input_hint),
                                    fontSize = 17.sp,
                                    lineHeight = 26.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                )
                            }
                            inner()
                        },
                    )
                    if (answer.isNotBlank() && expandSource) androidx.compose.material3.TextButton(onClick = { expandSource = false }) {
                        Text(stringResource(R.string.collapse_source))
                    }
                    Spacer(Modifier.height(10.dp))
                    Tools123Divider()
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (draft.isBlank()) {
                            KitPill(
                                label = stringResource(R.string.tools_pref),
                                icon = Tools123Icons.tune,
                                onClick = { prefSheet = true },
                            )
                            Spacer(Modifier.weight(1f))
                            KitPill(
                                label = stringResource(R.string.tools_paste),
                                icon = Tools123Icons.paste,
                                onClick = {
                                    val text = clipboardText(context)
                                    if (!text.isNullOrBlank()) {
                                        onDraftChange(if (draft.isBlank()) text else "$draft\n$text")
                                    }
                                },
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                            KitPill(
                                label = stringResource(R.string.tools_clear_input),
                                icon = Tools123Icons.clear,
                                onClick = { onDraftChange("") },
                            )
                        }
                    }
                }
            }

            Text(
                stringResource(if (state.onlineTranslation) R.string.ux_online_route else R.string.ux_local_route),
                modifier = Modifier.padding(horizontal = m.gutter, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.warming || state.busy) {
                Text(stringResource(if (state.warming) R.string.ux_warming else R.string.ux_generating), modifier = Modifier.padding(horizontal = m.gutter), style = MaterialTheme.typography.bodySmall)
            }
            if (state.busy) Tools123TextButton(label = stringResource(R.string.action_cancel), onClick = vm::cancel)
            if (state.stopped && !state.busy) {
                Text(stringResource(R.string.ux_partial_stopped), modifier = Modifier.padding(horizontal = m.gutter), style = MaterialTheme.typography.bodySmall)
                if (vm.hasLastInput) Tools123TextButton(label = stringResource(R.string.action_retry), onClick = { vm.retry(true) })
            }
            if (draft.isNotBlank()) {
                Tools123Plate(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = m.gutter)
                        .padding(top = m.gap),
                    fill = MaterialTheme.colorScheme.surface,
                    shape = designRadius().card,
                    contentPadding = 16.dp,
                ) {
                    Column {
                        Text(
                            targetLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        when {
                            editAnswer -> Tools123Field(
                                value = answerDraft,
                                onValueChange = { answerDraft = it },
                                label = targetLabel,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 90.dp, max = 260.dp),
                                singleLine = false,
                                minLines = 4,
                            )
                            answer.isNotBlank() -> Box(
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = answer,
                                    fontSize = 18.sp,
                                    lineHeight = 28.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            state.busy -> Text(
                                text = stringResource(R.string.tools_translating),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        state.error?.let { message ->
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f),
                                )
                                if (vm.hasLastInput) {
                                    Tools123TextButton(
                                        label = stringResource(R.string.action_retry),
                                        onClick = { vm.retry(supported = true) },
                                        icon = Tools123Icons.refresh,
                                    )
                                }
                            }
                        }
                        if (answer.isNotBlank() || state.busy) {
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Spacer(Modifier.weight(1f))
                                if (answer.isNotBlank()) {
                                    KitPill(
                                        label = stringResource(
                                            if (editAnswer) R.string.tools_done else R.string.tools_edit_translation,
                                        ),
                                        icon = if (editAnswer) Tools123Icons.check else Tools123Icons.pencil,
                                        accent = editAnswer,
                                        enabled = !state.busy,
                                        onClick = { editAnswer = !editAnswer },
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    KitPill(
                                        label = stringResource(
                                            if (copied) R.string.tools_copied else R.string.action_copy,
                                        ),
                                        icon = if (copied) Tools123Icons.check else Tools123Icons.copy,
                                        accent = copied,
                                        onClick = { onCopy(answer) },
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = stringResource(if (state.onlineTranslation) R.string.ux_online_route else R.string.tools_result_local_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = m.gutter)
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(m.gap),
        ) {
            TextToolButton(
                icon = Tools123Icons.camera,
                label = stringResource(R.string.tools_photo_translate),
                enabled = !state.busy,
                modifier = Modifier.weight(1f),
                onClick = onPhoto,
            )
            TextToolButton(
                icon = Tools123Icons.images,
                label = stringResource(R.string.tools_album_translate),
                enabled = !state.busy,
                modifier = Modifier.weight(1f),
                onClick = onAlbum,
            )
        }
    }

    if (prefSheet) {
        Tools123Sheet(onDismiss = {
            if (glossaryDraft != config.glossaryFor()) vm.setGlossary(glossaryDraft)
            prefSheet = false
        }) {
            Tools123SheetHeader(
                title = stringResource(R.string.tools_pref),
                subtitle = stringResource(R.string.tools_glossary_hint),
            )
            Tools123Field(
                value = glossaryDraft,
                onValueChange = { glossaryDraft = it },
                label = stringResource(R.string.settings_glossary),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = m.gutter)
                    .heightIn(min = 110.dp),
                singleLine = false,
                minLines = 4,
            )
        }
    }
}

@Composable
private fun LanguageField(
    value: String,
    label: String,
    includeAuto: Boolean,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    Box(modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .tools123Press(interaction, pressedScale = 0.98f)
                .clip(designRadius().field)
                .background(MaterialTheme.colorScheme.surfaceContainer, designRadius().field)
                .tools123Clickable(interaction, onClick = { open = true })
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = painterResource(Tools123Icons.chevronDown),
                contentDescription = null,
                modifier = Modifier.size(designMetrics().iconSm),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Tools123Menu(expanded = open, onDismiss = { open = false }) {
            if (includeAuto) {
                Tools123ActionRow(
                    label = stringResource(R.string.tools_lang_auto),
                    checked = value.isBlank(),
                    onClick = {
                        open = false
                        onSelect("")
                    },
                )
            }
            LanguageChoices.all.forEach { choice ->
                Tools123ActionRow(
                    label = stringResource(choice.labelRes),
                    checked = choice.stored == value,
                    onClick = {
                        open = false
                        onSelect(choice.stored)
                    },
                )
            }
        }
    }
}

/** A quiet pill action inside a plate: the label, a mark, and the press the rest of the app gives. */
@Composable
private fun KitPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    accent: Boolean = false,
) {
    val ink = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        accent -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val fill = if (accent) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .tools123Press(interaction, pressedScale = 0.95f)
            .clip(designRadius().pill)
            .background(fill, designRadius().pill)
            .tools123Clickable(interaction, enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(designMetrics().iconSm),
                tint = ink,
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = ink,
            maxLines = 1,
        )
    }
}

/** The two ways in: a picture from the camera, or one from the album. */
@Composable
private fun TextToolButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val ink = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
    }
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .tools123Press(interaction, pressedScale = 0.96f)
            .clip(designRadius().tile)
            .background(
                if (enabled) {
                    MaterialTheme.colorScheme.surfaceContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f)
                },
                designRadius().tile,
            )
            .tools123Clickable(interaction, enabled = enabled, onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(designMetrics().iconLg),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun languageLabel(stored: String): String {
    val choice = LanguageChoices.find(stored)
    return if (choice == null) stored else stringResource(choice.labelRes)
}

private fun clipboardText(context: Context): String? {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = manager.primaryClip ?: null
    if (clip == null || clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }
}
