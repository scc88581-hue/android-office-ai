package com.tools123.epubreader.ui.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The app's rows: a file in the shelf, a setting, one line in a sheet. The reference reader's list is 81dp
 * tall with a 34x45 format badge, a two-line title, a 12sp meta line and a hairline that starts under the
 * text — the app uses the same skeleton everywhere, so a list of books and a list of settings feel like
 * the same material.
 */

/** One icon action at the right edge of a row. */
class Tools123RowAction(
    @DrawableRes val icon: Int,
    val label: String,
    val onClick: () -> Unit,
    val tint: Color? = null,
    val enabled: Boolean = true,
)

/**
 * A list row: leading slot, title plus optional meta, then up to two icon actions. `selection` shows a
 * checkbox in place of the leading art, the way the reference's multi-select does.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Tools123Row(
    title: String,
    modifier: Modifier = Modifier,
    meta: String? = null,
    metaMaxLines: Int = 1,
    leading: @Composable (() -> Unit)? = null,
    selection: Pair<Boolean, (Boolean) -> Unit>? = null,
    actions: List<Tools123RowAction> = emptyList(),
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    divider: Boolean = true,
    minHeight: Dp = 70.dp,
    overline: String? = null,
    trailing: @Composable (RowScope.() -> Unit)? = null,
    dividerStart: Dp? = null,
) {
    val m = designMetrics()
    val leadingWidth = 46.dp
    val textStart = m.gutter + leadingWidth + 10.dp
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .then(
                    if (onClick != null || onLongClick != null) {
                        Modifier.combinedClickable(
                            onClick = onClick ?: {},
                            onLongClick = onLongClick,
                        )
                    } else Modifier,
                )
                .padding(start = m.gutter, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.width(leadingWidth), contentAlignment = Alignment.Center) {
                when {
                    selection != null -> Tools123Checkbox(
                        checked = selection.first,
                        onCheckedChange = selection.second,
                        description = title,
                    )
                    leading != null -> leading()
                    else -> Spacer(Modifier.size(leadingWidth))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                if (overline != null) {
                    Text(
                        text = overline,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (meta != null) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = metaMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            actions.forEach { action ->
                Tools123IconAction(
                    icon = action.icon,
                    description = action.label,
                    onClick = action.onClick,
                    size = m.touchWide,
                    tint = action.tint ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    enabled = action.enabled,
                )
            }
            if (trailing != null) trailing()
        }
        // Default: the hairline starts under the text. A caller may declare a full-width or
        // gutter-aligned rule instead, for rows that act as a section divider.
        if (divider) Tools123Divider(start = dividerStart ?: textStart)
    }
}

/**
 * A settings line: optional icon, title with an optional summary, and one trailing thing — a value, a
 * switch, a chevron. The reference settings page is exactly this, at 60dp a line.
 */
@Composable
fun Tools123SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    @DrawableRes icon: Int? = null,
    value: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (RowScope.() -> Unit)? = null,
    divider: Boolean = true,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val m = designMetrics()
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(start = m.gutter, end = m.gutter, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(icon),
                        null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(m.icon),
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge.copy(color = titleColor),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (summary != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(10.dp))
                trailing()
            } else if (value != null) {
                Spacer(Modifier.width(10.dp))
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Spacer(Modifier.width(2.dp))
                Icon(
                    painterResource(Tools123Icons.chevronRight),
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(m.iconSm),
                )
            }
        }
        if (divider) Tools123Divider(start = if (icon != null) 56.dp else m.gutter)
    }
}

/** One line in a sheet or menu: icon, label, optional check or trailing text. */
@Composable
fun Tools123ActionRow(
    @DrawableRes icon: Int? = null,
    label: String,
    modifier: Modifier = Modifier,
    // A row can render a richer mark than a flat drawable — e.g. the file-type badge used by the
    // recently-read list. When present it replaces `icon` so every caller keeps one visual slot.
    leading: (@Composable () -> Unit)? = null,
    destructive: Boolean = false,
    checked: Boolean? = null,
    trailingText: String? = null,
    enabled: Boolean = true,
    summary: String? = null,
    onClick: () -> Unit,
) {
    val m = designMetrics()
    val ink = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = m.gutter, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            Box(Modifier.size(m.iconLg), contentAlignment = Alignment.Center) { leading() }
            Spacer(Modifier.width(14.dp))
        } else if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = if (checked == true) MaterialTheme.colorScheme.primary else ink,
                modifier = Modifier.size(m.icon),
            )
            Spacer(Modifier.width(14.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge.copy(color = ink),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (summary != null) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (trailingText != null) {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(6.dp))
        }
        if (checked == true) {
            Icon(
                painter = painterResource(Tools123Icons.check),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(m.icon),
            )
        }
    }
}

/**
 * The row of icon plates across the top of a detail sheet — share, rename, print, the reference's four
 * quick actions. Each is a 48dp plate with a 24dp mark and a 12sp label under it.
 */
@Composable
fun Tools123ActionGrid(
    items: List<Pair<Tools123RowAction, Int>>,
    modifier: Modifier = Modifier,
) {
    val m = designMetrics()
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { (action, plateRes) ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(designRadius().chip)
                    .clickable(enabled = action.enabled, onClick = action.onClick),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest, designRadius().chip),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(plateRes),
                        contentDescription = null,
                        tint = if (action.enabled) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                        modifier = Modifier.size(m.icon),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = action.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A quiet full-width plate with an icon, a line of text and a chevron — the reference's "recent" strip. */
@Composable
fun Tools123StripCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: @Composable (() -> Unit)? = null,
    subtitle: String? = null,
    badge: String? = null,
) {
    val m = designMetrics()
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .tools123Press(interaction, pressedScale = 0.97f)
            .fillMaxWidth()
            .height(54.dp)
            .clip(designRadius().tile)
            .background(MaterialTheme.colorScheme.surfaceContainer, designRadius().tile)
            .tools123Clickable(interaction, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            Box(modifier = Modifier.size(30.dp), contentAlignment = Alignment.Center) { leading() }
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.weight(1f, fill = false),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (badge != null) {
            Tools123CountBadge(count = 0, label = badge)
            Spacer(Modifier.width(8.dp))
        }
        Icon(
            painter = painterResource(Tools123Icons.chevronRight),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(m.iconSm),
        )
    }
}

/** The empty state: one mark, one line of its own, one hint, and at most one action. */
@Composable
fun Tools123EmptyState(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(42.dp)
                .then(Modifier.padding(bottom = 0.dp)),
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (hint != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = hint,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(18.dp))
            Tools123OutlineButton(label = actionLabel, onClick = onAction, height = 38.dp)
        }
    }
}

/** A thin caption block under a card, in the same secondary tone everywhere. */
@Composable
fun Tools123Caption(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(
                painterResource(icon),
                null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(designMetrics().iconSm),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
