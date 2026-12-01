package com.tools123.epubreader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.prefs.ReaderTheme
import com.tools123.epubreader.data.prefs.ReadingStyle
import com.tools123.epubreader.data.prefs.TextColorOption
import com.tools123.epubreader.ui.design.Tools123Caption
import com.tools123.epubreader.ui.design.Tools123Chip
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123SheetLabel
import androidx.compose.material3.IconButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.tools123.epubreader.ui.design.tools123Clickable
import com.tools123.epubreader.ui.design.tools123Press
import com.tools123.epubreader.ui.design.designMetrics
import com.tools123.epubreader.ui.labelRes
import com.tools123.epubreader.ui.theme.ReaderColors
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

// Parameters live in a bottom sheet that stays over the page, so the text reflows while you adjust it.
@Composable
internal fun StylePanel(
    style: ReadingStyle,
    textPanel: Boolean,
    onChange: (ReadingStyle) -> Unit,
    pageTurn: @Composable () -> Unit = {},
) {
    var draft by remember(style) { mutableStateOf(style) }
    val m = designMetrics()
    Column(
        modifier = Modifier.fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = m.gutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!textPanel) pageTurn()
        if (textPanel) {
            val fontSizeLabel = stringResource(R.string.style_font_size, draft.fontSizeSp)
            StyleAdjustment(fontSizeLabel, draft.fontSizeSp.toFloat(), 14f..36f, 1f) {
                onChange(draft.copy(fontSizeSp = it.roundToInt()))
            }
            val lineHeightLabel = stringResource(
                R.string.style_line_height,
                String.format(Locale.US, "%.1f", draft.lineHeight),
            )
            StyleAdjustment(lineHeightLabel, draft.lineHeight, 1.2f..2.2f, 0.1f) {
                onChange(draft.copy(lineHeight = it))
            }
            Tools123SheetLabel(stringResource(R.string.style_para_section))
            ReaderFontPicker(draft) { next -> draft = next; onChange(next) }
            StyleAdjustment(stringResource(R.string.style_tracking, draft.letterSpacing), draft.letterSpacing, 0f..3f, 0.1f) {
                onChange(draft.copy(letterSpacing = it))
            }
            StyleAdjustment(stringResource(R.string.style_gap, draft.paragraphGap), draft.paragraphGap, 0f..2f, 0.1f) {
                onChange(draft.copy(paragraphGap = it))
            }
            StyleAdjustment(stringResource(R.string.style_sides, draft.horizontalMargin), draft.horizontalMargin.toFloat(), 8f..48f, 1f) {
                onChange(draft.copy(horizontalMargin = it.roundToInt()))
            }
            Tools123Chip(stringResource(R.string.style_indent), draft.paragraphIndent, onClick = {
                draft = draft.copy(paragraphIndent = !draft.paragraphIndent); onChange(draft)
            })
            Tools123Chip(stringResource(R.string.english_indent), draft.englishIndent, onClick = {
                onChange(draft.copy(englishIndent = !draft.englishIndent))
            })
            com.tools123.epubreader.ui.design.Tools123TextButton(stringResource(R.string.style_defaults), onClick = {
                draft = ReadingStyle(theme = draft.theme, brightness = draft.brightness, textColor = draft.textColor)
                onChange(draft)
            })
        } else {
            val brightnessLabel = stringResource(
                R.string.style_brightness,
                String.format(Locale.US, "%.2f", draft.brightness),
            )
            StyleAdjustment(brightnessLabel, draft.brightness, 0.4f..1f, 0.05f) {
                onChange(draft.copy(brightness = it))
            }
            Tools123SheetLabel(stringResource(R.string.style_background))
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ReaderTheme.entries.forEach { theme ->
                    val base = ReaderColors.palette.getValue(theme)
                    val selected = draft.theme == theme
                    val interaction = remember { MutableInteractionSource() }
                    val fill = swatchColor(base.first)
                    val ink = swatchColor(base.second)
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(m.tile)
                                .tools123Press(interaction, pressedScale = 0.9f)
                                .clip(CircleShape)
                                .background(fill, CircleShape)
                                .border(
                                    width = if (selected) 2.dp else m.hairline,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                    shape = CircleShape,
                                )
                                .tools123Clickable(interaction) {
                                    val next = draft.copy(theme = theme)
                                    draft = next
                                    onChange(next)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    painter = painterResource(Tools123Icons.check),
                                    contentDescription = null,
                                    modifier = Modifier.size(m.iconSm),
                                    tint = ink,
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(theme.labelRes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
            Tools123SheetLabel(stringResource(R.string.style_text_color))
            val resolvedBg = remember(draft.theme, draft.brightness) {
                ReaderColors.resolve(draft.copy(textColor = TextColorOption.THEME)).bg
            }
            val options = listOf(
                TextColorOption.THEME,
                TextColorOption.BLACK,
                TextColorOption.GREY,
                TextColorOption.BROWN,
                TextColorOption.WHITE,
            )
            val anyIllegible = options.any { option ->
                option != TextColorOption.THEME &&
                    !ReaderColors.isLegible(resolvedBg, ReaderColors.textColorHex(option))
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(m.gapTight),
            ) {
                options.forEach { option ->
                    val legible = option == TextColorOption.THEME ||
                        ReaderColors.isLegible(resolvedBg, ReaderColors.textColorHex(option))
                    Tools123Chip(
                        label = stringResource(option.labelRes),
                        selected = draft.textColor == option,
                        enabled = legible,
                        onClick = {
                            val next = draft.copy(textColor = option)
                            draft = next
                            onChange(next)
                        },
                    )
                }
            }
            if (anyIllegible) {
                Tools123Caption(
                    text = stringResource(R.string.style_low_contrast_disabled),
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

        }
    }
}

@Composable
private fun StyleAdjustment(label: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        for (increase in listOf(false, true)) {
            val symbol = if (increase) "+" else "−"
            IconButton(
                enabled = if (increase) value < range.endInclusive else value > range.start,
                onClick = {
                    val next = value + if (increase) step else -step
                    onChange(((next * 100).roundToInt() / 100f).coerceIn(range.start, range.endInclusive))
                },
                modifier = Modifier.semantics { contentDescription = "$label $symbol" },
            ) { Text(symbol, style = MaterialTheme.typography.titleLarge) }
        }
    }
}

private fun swatchColor(hex: String): Color = Color(android.graphics.Color.parseColor(hex))


@Composable
internal fun ReaderFontPicker(style: ReadingStyle, standalone: Boolean = false, onChange: (ReadingStyle) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentStyle by androidx.compose.runtime.rememberUpdatedState(style)
    val apply by androidx.compose.runtime.rememberUpdatedState(onChange)
    var fonts by remember { mutableStateOf(ReaderFonts.list(context)) }
    var message by remember { mutableStateOf<String?>(null) }
    var managing by remember { mutableStateOf(false) }
    var previewId by remember { mutableStateOf(style.customFont) }
    var previewSerif by remember { mutableStateOf(style.serif) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val id = withContext(Dispatchers.IO) { ReaderFonts.import(context, uri) }
                fonts = ReaderFonts.list(context)
                previewId = id
                if (!standalone) apply(currentStyle.copy(customFont = id))
                message = null
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = context.getString(R.string.font_panel_invalid)
            }
        }
    }
    fun removeFont(id: String) {
        try {
            ReaderFonts.remove(context, id)
            val active = currentStyle.customFont == id
            if (active) apply(currentStyle.copy(customFont = "", serif = false))
            fonts = ReaderFonts.list(context)
            if (previewId == id) {
                previewId = if (active) "" else currentStyle.customFont
                previewSerif = !active && currentStyle.serif
            }
            if (fonts.isEmpty()) managing = false
        } catch (_: Exception) {
            message = context.getString(R.string.font_panel_remove_error)
            managing = false
        }
    }
    if (standalone) {
        val preview = style.copy(customFont = previewId, serif = previewSerif)
        val applied = style.customFont == previewId && (previewId.isNotEmpty() || style.serif == previewSerif)
        Column(Modifier.fillMaxWidth()) {
            ReadingPreview(preview, emptyList(), "zh")
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                com.tools123.epubreader.ui.design.Tools123TextButton(context.getString(R.string.font_panel_import), onClick = { picker.launch(arrayOf("*/*")) })
                com.tools123.epubreader.ui.design.Tools123TextButton(if (applied) context.getString(R.string.font_panel_applied) else context.getString(R.string.font_panel_apply),
                    onClick = { onChange(preview) }, enabled = !applied)
            }
            message?.let { Tools123Caption(it) }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                fun status(active: Boolean, selected: Boolean) = when {
                    active && selected -> context.getString(R.string.font_panel_active_preview)
                    active -> context.getString(R.string.font_panel_active)
                    selected -> context.getString(R.string.font_panel_preview)
                    else -> null
                }
                listOf(false to context.getString(R.string.font_panel_system), true to context.getString(R.string.font_panel_serif)).forEach { (serif, name) ->
                    com.tools123.epubreader.ui.design.Tools123Row(title = name,
                        meta = status(style.customFont.isEmpty() && style.serif == serif, previewId.isEmpty() && previewSerif == serif),
                        onClick = { previewId = ""; previewSerif = serif })
                }
                fonts.forEach { (id, name) ->
                    com.tools123.epubreader.ui.design.Tools123Row(title = name,
                        meta = status(style.customFont == id, previewId == id), onClick = { previewId = id },
                        actions = listOf(com.tools123.epubreader.ui.design.Tools123RowAction(Tools123Icons.trash, context.getString(R.string.font_remove_named, name), { removeFont(id) })))
                }
            }
        }
        return
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tools123Chip(context.getString(R.string.font_panel_system), style.customFont.isEmpty() && !style.serif,
            onClick = { onChange(style.copy(customFont = "", serif = false)) })
        Tools123Chip(context.getString(R.string.font_panel_serif), style.customFont.isEmpty() && style.serif,
            onClick = { onChange(style.copy(customFont = "", serif = true)) })
        fonts.forEach { (id, name) ->
            Tools123Chip(name, style.customFont == id, onClick = { onChange(style.copy(customFont = id)) })
        }
    }
    com.tools123.epubreader.ui.design.Tools123TextButton(context.getString(R.string.font_panel_import_types), onClick = { picker.launch(arrayOf("*/*")) })
    if (fonts.isNotEmpty()) com.tools123.epubreader.ui.design.Tools123TextButton(context.getString(R.string.font_panel_manage), onClick = {
        previewId = style.customFont.takeIf { it in fonts } ?: fonts.keys.first()
        managing = true
    })
    if (managing) com.tools123.epubreader.ui.design.Tools123Dialog(
        title = context.getString(R.string.font_panel_manage), onDismiss = { managing = false }, confirmLabel = context.getString(R.string.font_panel_done), onConfirm = { managing = false },
    ) {
        Column {
            ReadingPreview(style.copy(customFont = previewId), emptyList(), "zh")
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                fonts.forEach { (id, name) ->
                    com.tools123.epubreader.ui.design.Tools123Row(title = name,
                        meta = listOfNotNull(context.getString(R.string.font_panel_active).takeIf { style.customFont == id }, context.getString(R.string.font_panel_preview).takeIf { previewId == id }).joinToString(" · ").ifEmpty { null },
                        onClick = { previewId = id },
                        actions = listOf(com.tools123.epubreader.ui.design.Tools123RowAction(Tools123Icons.trash, context.getString(R.string.font_remove_named, name), {
                            removeFont(id)
                        })))
                }
            }
        }
    }
    message?.let { Tools123Caption(it) }
}
