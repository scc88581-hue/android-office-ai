package com.tools123.epubreader.ui.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * The popups: bottom sheets, dialogs, and menu panels. All three are painted from the same plate colour
 * with the same 20-24dp corners and the same hairline, so moving from a sheet to a confirm dialog keeps
 * the same feel. None of them use a filled tonal surface, which is what makes the stock versions look
 * heavy in a dark theme.
 */

/** The 34x4 pill a sheet is dragged by, in place of Material's default handle. */
@Composable
fun Tools123SheetHandle(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .padding(vertical = 10.dp)
            .width(designMetrics().sheetHandle)
            .height(4.dp)
            .background(MaterialTheme.colorScheme.outlineVariant, designRadius().pill),
    )
}

/** A bottom sheet painted with the app's plate, corner and handle. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Tools123Sheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    fill: Color = MaterialTheme.colorScheme.surfaceContainer,
    skipPartiallyExpanded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = state,
        sheetMaxWidth = 640.dp,
        containerColor = fill,
        scrimColor = Color(0x99000000),
        dragHandle = { Tools123SheetHandle() },
        contentWindowInsets = { WindowInsets.systemBars },
    ) {
        // The sheet ends at its own last row, so it has to clear the navigation bar by itself.
        Column(modifier = Modifier.padding(bottom = 14.dp)) { content() }
    }
}

/** A sheet's first block: the thing the sheet is about, with a mark and two lines of identity. */
@Composable
fun Tools123SheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = designMetrics().gutter, end = designMetrics().gutter, top = 4.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) { leading() }
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) trailing()
    }
}

/** A section label inside a sheet or a card. */
@Composable
fun Tools123SheetLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = designMetrics().gutter, top = 10.dp, bottom = 4.dp),
    )
}

/**
 * The confirm/pick dialog: a plate with a title, an optional message, an optional body (a field, a list of
 * radio rows) and up to two actions. Replaces every `AlertDialog` in the app.
 */
@Composable
fun Tools123Dialog(
    onDismiss: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    confirmLabel: String? = null,
    onConfirm: (() -> Unit)? = null,
    dismissLabel: String? = null,
    onDialogDismiss: (() -> Unit)? = null,
    destructive: Boolean = false,
    dismissible: Boolean = true,
    confirmEnabled: Boolean = true,
    width: androidx.compose.ui.unit.Dp = 360.dp,
    content: @Composable (() -> Unit)? = null,
) {
    val availableHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp - 32).coerceAtLeast(120).dp
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = dismissible),
    ) {
        Column(
            modifier = modifier
                .imePadding()
                .heightIn(max = availableHeight)
                .width(width)
                .padding(horizontal = 22.dp)
                .clip(designRadius().dialog)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, designRadius().dialog)
                .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 14.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (message != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (content != null) {
                Spacer(Modifier.height(14.dp))
                Box(Modifier.weight(1f, fill = false)) { content() }
            }
            if (confirmLabel != null || dismissLabel != null) {
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (dismissLabel != null) {
                        Tools123TextButton(
                            label = dismissLabel,
                            onClick = onDialogDismiss ?: onDismiss,
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    if (confirmLabel != null && onConfirm != null) {
                        Tools123TextButton(
                            label = confirmLabel,
                            onClick = onConfirm,
                            enabled = confirmEnabled,
                            color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

/**
 * A dropdown panel painted like the rest of the popups. The popup mechanism is Material's 鈥?position,
 * focus and dismissal are hard to get right and there is no reason to redraw them.
 */
@Composable
fun Tools123Menu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = modifier,
        shape = designRadius().card,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 0.dp,
        // The kit draws its elevation with a hairline, so the panel keeps its edge on a light page
        // where a shadow would vanish.
        shadowElevation = 0.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        content = content,
    )
}

/** One line in a menu panel. */
@Composable
fun Tools123MenuRow(
    @DrawableRes icon: Int? = null,
    label: String,
    modifier: Modifier = Modifier,
    checked: Boolean? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Tools123ActionRow(
        icon = icon,
        label = label,
        onClick = onClick,
        modifier = modifier,
        checked = checked,
        destructive = destructive,
        enabled = enabled,
    )
}

/** A hairline between two groups of menu rows. */
@Composable
fun Tools123MenuDivider(modifier: Modifier = Modifier) {
    Tools123Divider(modifier = modifier.padding(vertical = 4.dp))
}
