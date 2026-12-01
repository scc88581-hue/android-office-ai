package com.tools123.epubreader.ui.design

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The controls: buttons, chips, switches, sliders, fields, the FAB. Everything is drawn here rather than
 * delegated to Material's defaults, so the app keeps one corner ramp, one hairline, and one selected
 * state — accent fill for the thing you are choosing, no ripples of filled pill everywhere.
 */

/** Filled accent button: 44dp tall, 10dp corners, 15sp semibold label. */
@Composable
fun Tools123Button(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    fill: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    height: Dp = 44.dp,
) {
    Tools123ButtonBox(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = maxOf(height, 48.dp)),
        background = fill,
        contentColor = contentColor,
        borderColor = Color.Transparent,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, modifier = Modifier.size(designMetrics().icon))
            Spacer(Modifier.width(7.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Quiet button on the page's own surface: outline only, no fill. */
@Composable
fun Tools123OutlineButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    accent: Boolean = false,
    height: Dp = 42.dp,
) {
    val line = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val ink = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Tools123ButtonBox(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = maxOf(height, 48.dp)),
        background = Color.Transparent,
        contentColor = ink,
        borderColor = line,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, modifier = Modifier.size(designMetrics().icon))
            Spacer(Modifier.width(7.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A button that only shows its label, in the accent colour. */
@Composable
fun Tools123TextButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    Tools123ButtonBox(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        background = Color.Transparent,
        contentColor = if (enabled) color else MaterialTheme.colorScheme.onSurfaceVariant,
        borderColor = Color.Transparent,
        horizontalPadding = 12.dp,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, modifier = Modifier.size(designMetrics().iconSm))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A button whose fill is a surface tint, for the second choice in a row of two. */
@Composable
fun Tools123TonalButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    height: Dp = 44.dp,
) {
    Tools123ButtonBox(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = maxOf(height, 48.dp)),
        background = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        borderColor = Color.Transparent,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, modifier = Modifier.size(designMetrics().icon))
            Spacer(Modifier.width(7.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Tools123ButtonBox(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier,
    background: Color,
    contentColor: Color,
    borderColor: Color,
    horizontalPadding: Dp = 18.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = designRadius().chip
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .tools123Press(interaction)
            .clip(shape)
            .background(if (enabled) background else background.copy(alpha = background.alpha * 0.38f), shape)
            .then(if (borderColor != Color.Transparent) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .then(if (enabled) Modifier.tools123Clickable(interaction, onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else 0.55f)
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        // Foundation has no Modifier.contentColor in this version, so the button's ink is handed to the
        // label and the mark through the composition local both of them already read.
        CompositionLocalProvider(LocalContentColor provides contentColor) { content() }
    }
}

/** Filter chip: 32dp tall, 9dp corners; the chosen one fills with the accent. */
@Composable
fun Tools123Chip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
) {
    val shape = designRadius().chip
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        Tools123Motion.colorTween, label = "chipBg",
    )
    val ink by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        Tools123Motion.colorTween, label = "chipInk",
    )
    Row(
        modifier = modifier
            .tools123Press(interaction)
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (enabled) bg else bg.copy(alpha = 0.4f), shape)
            .then(if (enabled) Modifier.tools123Clickable(interaction, onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, tint = ink, modifier = Modifier.size(designMetrics().iconSm))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = ink, maxLines = 1)
    }
}

/** One choice in a segmented control. */
class Tools123Segment(val label: String, @DrawableRes val icon: Int? = null, val available: Boolean = true)

/**
 * A segmented control, for the two-way and three-way choices that would otherwise be three radio
 * buttons: a surface trough with one raised cell that slides.
 */
@Composable
fun Tools123SegmentedControl(
    items: List<Tools123Segment>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val shape = designRadius().field
    Row(
        modifier = modifier
            .height((48f + (androidx.compose.ui.platform.LocalDensity.current.fontScale - 1f).coerceAtLeast(0f) * 20f).dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, shape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        items.forEachIndexed { index, item ->
            val selected = index == selectedIndex
            val cellShape = designRadius().chip
            val cellInteraction = remember(index) { MutableInteractionSource() }
            val cellFill by animateColorAsState(
                if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                Tools123Motion.colorTween, label = "segFill",
            )
            val cellInk by animateColorAsState(
                when {
                    !enabled || !item.available -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    selected -> MaterialTheme.colorScheme.onSurface
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                Tools123Motion.colorTween, label = "segInk",
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .tools123Press(cellInteraction, pressedScale = 0.94f)
                    .clip(cellShape)
                    .background(cellFill, cellShape)
                    .tools123Selectable(cellInteraction, selected = selected, enabled = enabled, onClick = { onSelect(index) })
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (item.icon != null) {
                    Icon(
                        painterResource(item.icon),
                        null,
                        tint = if (selected) MaterialTheme.colorScheme.primary else cellInk,
                        modifier = Modifier.size(designMetrics().iconSm),
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = cellInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Accent switch: 44x26 trough, 18dp thumb, 180ms slide; 52x34 hit plate, thumb swells while held. */
@Composable
fun Tools123Switch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    description: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val track by animateColorAsState(
        if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
        Tools123Motion.colorTween, label = "switchTrack",
    )
    val edge by animateColorAsState(
        if (checked) Color.Transparent else MaterialTheme.colorScheme.outlineVariant,
        Tools123Motion.colorTween, label = "switchEdge",
    )
    val thumb by animateColorAsState(
        if (checked) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        Tools123Motion.colorTween, label = "switchThumbInk",
    )
    val shift by animateDpAsState(if (checked) 20.dp else 2.dp, tween(220), label = "switchThumb")
    val held = pressedWhileHeld(interaction)
    val thumbSize by animateDpAsState(if (held && checked) 21.dp else 18.dp, Tools123Motion.pressSpringDp, label = "thumbSize")
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 52.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(17.dp))
            .then(
                if (onCheckedChange != null) {
                    Modifier.tools123Toggleable(
                        interactionSource = interaction,
                        value = checked,
                        enabled = enabled,
                        role = Role.Switch,
                        onValueChange = onCheckedChange,
                    )
                } else Modifier,
            )
            .semanticsLabels(description, if (checked) "on" else "off"),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .width(44.dp)
                .height(26.dp)
                .background(track.copy(alpha = if (enabled) 1f else 0.4f), CircleShape)
                .then(if (edge != Color.Transparent) Modifier.border(1.dp, edge, CircleShape) else Modifier),
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = shift)
                .size(thumbSize)
                .background(thumb.copy(alpha = if (enabled) 1f else 0.4f), CircleShape),
        )
    }
}

/** Accent checkbox: a 20dp 6dp-cornered box that fills, with a stroked check cut in the label colour. */
@Composable
fun Tools123Checkbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    description: String? = null,
) {
    val shape = designRadius().badge
    val interaction = remember { MutableInteractionSource() }
    val boxFill by animateColorAsState(
        if (checked) MaterialTheme.colorScheme.primary else Color.Transparent,
        Tools123Motion.colorTween, label = "cbFill",
    )
    val edgeInk by animateColorAsState(
        if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        Tools123Motion.colorTween, label = "cbEdge",
    )
    val pop by animateFloatAsState(if (checked) 1f else 0.72f, Tools123Motion.pressSpring, label = "cbPop")
    // A DrawScope lambda is not a composable context, so the ink is read here and handed down.
    val checkInk = MaterialTheme.colorScheme.onPrimary
    Box(
        modifier = modifier
            .size(48.dp)
            .then(
                if (onCheckedChange != null) {
                    Modifier.tools123Selectable(
                        interactionSource = interaction,
                        selected = checked,
                        enabled = enabled,
                        role = Role.Checkbox,
                        onClick = { onCheckedChange(!checked) },
                    )
                } else Modifier,
            )
            .semanticsLabels(description, null),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .scale(pop)
                .background(boxFill, shape)
                .border(1.6.dp, edgeInk.copy(alpha = if (enabled) 1f else 0.4f), shape)
                .drawBehind {
                    if (!checked) return@drawBehind
                    val c = checkInk
                    val w = 1.9.dp.toPx()
                    val s = size.width / 20f
                    drawLine(c, Offset(4.5f * s, 10.4f * s), Offset(8.4f * s, 14.2f * s), w)
                    drawLine(c, Offset(8.4f * s, 14.2f * s), Offset(15.6f * s, 6.2f * s), w)
                },
        )
    }
}

/** Accent radio dot. */
@Composable
fun Tools123Radio(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    description: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val ink by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        Tools123Motion.colorTween, label = "radioInk",
    )
    val dotPop by animateFloatAsState(if (selected) 1f else 0f, Tools123Motion.pressSpring, label = "radioDot")
    Box(
        modifier = modifier
            .size(48.dp)
            .tools123Selectable(interaction, selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semanticsLabels(description, null),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .border(1.7.dp, ink.copy(alpha = if (enabled) 1f else 0.4f), CircleShape),
        ) {
            if (dotPop > 0.01f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(10.dp)
                        .scale(dotPop)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.4f), CircleShape),
                )
            }
        }
    }
}

/**
 * A text field on a filled plate rather than Material's outlined one: the plate is one step above the
 * page, the label sits inside it, and focus is a 1.5dp accent edge instead of a notch in a border.
 */
@Composable
fun Tools123Field(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    error: String? = null,
    @DrawableRes leadingIcon: Int? = null,
    trailing: @Composable (() -> Unit)? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    password: Boolean = false,
    imeAction: ImeAction = ImeAction.Next,
    keyboardType: KeyboardType = KeyboardType.Text,
    onSearch: (() -> Unit)? = null,
    enabled: Boolean = true,
    placeholder: String? = null,
    invalid: Boolean = false,
) {
    if (leadingIcon == Tools123Icons.search) {
        Tools123SearchField(value, onValueChange, placeholder ?: label, modifier, enabled, onSearch, trailing)
        return
    }
    val shape = designRadius().field
    val plate = if (error != null || invalid) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
    else MaterialTheme.colorScheme.surfaceContainer
    var focused by remember { mutableStateOf(false) }
    val edgeInk by animateColorAsState(
        if (focused) MaterialTheme.colorScheme.primary else Color.Transparent,
        Tools123Motion.colorTween, label = "fieldEdge",
    )
    Column(modifier = modifier) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            modifier = Modifier.onFocusEvent { focused = it.isFocused },
            singleLine = singleLine,
            minLines = minLines,
            textStyle = LocalTextStyle.current.merge(
                MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            ).copy(fontSize = 15.sp),
            keyboardOptions = KeyboardOptions(imeAction = imeAction, keyboardType = keyboardType),
            keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }, onDone = { onSearch?.invoke() }),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            decorationBox = { inner ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(plate, shape)
                        .border(1.5.dp, edgeInk, shape)
                        .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 9.dp),
                ) {
                    if (label.isNotEmpty()) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 3.dp),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (leadingIcon != null) {
                            Icon(
                                painterResource(leadingIcon),
                                null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(designMetrics().iconSm),
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            if (value.isEmpty() && placeholder != null) {
                                Text(placeholder, style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                            }
                            inner()
                        }
                        if (trailing != null) {
                            Spacer(Modifier.width(6.dp))
                            trailing()
                        }
                    }
                }
            },
        )
        if (supporting != null || error != null) {
            Text(
                text = error ?: supporting!!,
                style = MaterialTheme.typography.labelSmall,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp),
            )
        }
    }
}

/** The round accent FAB, 52dp, sized like the reference's 53dp circle. */
@Composable
fun Tools123Fab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int = Tools123Icons.add,
    description: String = "",
    container: Color = MaterialTheme.colorScheme.primary,
    contentTint: Color = MaterialTheme.colorScheme.onPrimary,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .tools123Press(interaction, pressedScale = 0.92f)
            .size(designMetrics().fab)
            .clip(CircleShape)
            .background(container, CircleShape)
            .tools123Clickable(interaction, onClick = onClick)
            .semanticsLabels(description, null),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, tint = contentTint, modifier = Modifier.size(designMetrics().iconLg))
    }
}

/** A pill FAB that carries its own label, for the one wide action on a page. */
@Composable
fun Tools123ExtendedFab(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .tools123Press(interaction, pressedScale = 0.95f)
            .height(46.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .tools123Clickable(interaction, onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(designMetrics().icon))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
    }
}

private fun Modifier.semanticsLabels(description: String?, state: String?): Modifier {
    if (description.isNullOrEmpty() && state.isNullOrEmpty()) return this
    return this.semantics {
        if (!description.isNullOrEmpty()) contentDescription = description
        if (!state.isNullOrEmpty()) stateDescription = state
    }
}

/**
 * The slider: a 4dp track with a 16dp thumb that has an accent ring. Material's slider brings a wide
 * touch halo and a value label that the app never wanted, and its geometry does not match the rest of
 * the page.
 */
@Composable
fun Tools123Slider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    description: String? = null,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val active = if (enabled) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
    val inactive = MaterialTheme.colorScheme.surfaceContainerHighest
    // A DrawScope lambda is not a composable context, so every colour the knob draws is read here.
    val knobFill = MaterialTheme.colorScheme.surface
    val thumbDp = 16.dp
    var widthPx by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val knobScale by animateFloatAsState(if (dragging) 1.3f else 1f, Tools123Motion.pressSpring, label = "knobScale")
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val frac = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val thumbPx = with(density) { thumbDp.toPx() }
    // A gesture loop outlives one recomposition, so everything it needs is read through a state holder.
    // A key that relaid itself mid-drag (the percent readout beside it changing width) used to restart
    // the loop and drop the finger.
    val committed = rememberUpdatedState(onValueChangeFinished)
    val range = rememberUpdatedState(valueRange)
    val stepCount = rememberUpdatedState(steps)
    val scrub = rememberUpdatedState(onValueChange)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .semanticsLabels(description, "%.0f%%".format(frac * 100))
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                fun setFrom(x: Float) {
                    val usable = (widthPx - thumbPx).coerceAtLeast(1f)
                    var f = ((x - thumbPx / 2f) / usable).coerceIn(0f, 1f)
                    val stepsNow = stepCount.value
                    if (stepsNow > 0) {
                        val per = 1f / (stepsNow + 1)
                        f = (kotlin.math.round(f / per) * per).coerceIn(0f, 1f)
                    }
                    val r = range.value
                    scrub.value(r.start + f * (r.endInclusive - r.start))
                }
                // Tap-to-jump and then drag, taken on the Initial pass with every move consumed. A page
                // that scrolls vertically used to win a drag that started on this key as soon as the
                // finger drifted up or down, which is what made the settings volume key feel dead.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    down.consume()
                    dragging = true
                    setFrom(down.position.x)
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        setFrom(change.position.x)
                        if (!change.pressed) break
                    }
                    dragging = false
                    committed.value?.invoke()
                }
            }
            .drawBehind {
                val y = size.height / 2f
                val x0 = thumbPx / 2f
                val x1 = size.width - thumbPx / 2f
                val cap = androidx.compose.ui.graphics.StrokeCap.Round
                drawLine(inactive, Offset(x0, y), Offset(x1, y), strokeWidth = 4.dp.toPx(), cap = cap)
                if (frac > 0f) {
                    drawLine(active, Offset(x0, y), Offset(x0 + (x1 - x0) * frac, y), strokeWidth = 4.dp.toPx(), cap = cap)
                }
                val cx = x0 + (x1 - x0) * frac
                drawCircle(knobFill, radius = thumbPx / 2f * knobScale, center = Offset(cx, y))
                drawCircle(
                    color = active,
                    radius = thumbPx / 2f * knobScale,
                    center = Offset(cx, y),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
                )
            },
    )
}


/**
 * A 4dp rounded progress bar. `progress` is 0..1, or null for the moving marquee used while a task's
 * size is unknown.
 */
@Composable
fun Tools123ProgressBar(
    progress: Float?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    track: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    height: Dp = 4.dp,
) {
    val m = designMetrics()
    if (progress == null) {
        val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "marquee")
        val shift by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween<Float>(1200)),
            label = "marqueeShift",
        )
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(height)
                .clip(CircleShape)
                .background(track, CircleShape),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.34f)
                    .fillMaxHeight()
                    .offset(x = 300.dp * shift)
                    .clip(CircleShape)
                    .background(color, CircleShape),
            )
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(height)
                .clip(CircleShape)
                .background(track, CircleShape),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(color, CircleShape),
            )
        }
    }
}

/** An arc that spins, replacing `CircularProgressIndicator`. */
@Composable
fun Tools123Spinner(
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    stroke: Dp = 2.2.dp,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "spin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween<Float>(900)),
        label = "spinAngle",
    )
    Box(modifier = modifier.size(size)) {
        Spacer(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawArc(
                        color = color,
                        startAngle = angle,
                        sweepAngle = 270f,
                        useCenter = false,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke.toPx()),
                    )
                },
        )
    }
}

