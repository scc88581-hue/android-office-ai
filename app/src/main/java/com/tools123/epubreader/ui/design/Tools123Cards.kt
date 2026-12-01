package com.tools123.epubreader.ui.design

import androidx.compose.foundation.combinedClickable
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The plates the app builds its blocks out of: a card, a tool tile, a quick-entrance tile. They share one
 * fill (a single step above the page), one hairline when a hairline is wanted, and no shadow — the
 * reference reader's tiles read as stacked paper for exactly that reason.
 */

/** A rounded surface plate. `outlined` adds the hairline for plates that sit on another plate. */
@Composable
fun Tools123Plate(
    modifier: Modifier = Modifier,
    fill: Color = MaterialTheme.colorScheme.surfaceContainer,
    outlined: Boolean = false,
    shape: androidx.compose.ui.graphics.Shape = designRadius().card,
    contentPadding: Dp = 0.dp,
    content: @Composable () -> Unit = {},
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(fill, shape)
            .then(if (outlined) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape) else Modifier)
            .padding(contentPadding),
    ) { content() }
}

/**
 * One tool in the grid. The coloured mark does the talking, so the tile keeps a flat plate, no ring, and
 * puts the label under the mark in the secondary tone, the way the reference's 4-up tool grid does.
 */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Tools123ToolTile(
    label: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    @DrawableRes cornerBadge: Int? = null,
    caption: String? = null,
    iconSize: Dp = 44.dp,
    /** Paper behind the mark. The coloured marks were drawn against a light ground, so a caller that
     * keeps them in a dark theme passes its own paper here, and the label keeps the theme's ink. */
    plate: Color? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    plateSize: Dp = iconSize + 12.dp,
    onLongClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .tools123Press(interaction, pressedScale = 0.96f)
            .clip(designRadius().tile)
            .background(
                if (enabled) {
                    containerColor
                } else {
                    containerColor.copy(alpha = containerColor.alpha * 0.55f)
                },
                designRadius().tile,
            )
            .then(if (onLongClick != null) Modifier.combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick) else Modifier.tools123Clickable(interaction, enabled = enabled, onClick = onClick))
            .padding(top = 12.dp, bottom = 10.dp, start = 6.dp, end = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            if (plate != null) {
                Box(
                    modifier = Modifier
                        .size(plateSize)
                        .clip(designRadius().chip)
                        .background(
                            if (enabled) plate else plate.copy(alpha = 0.55f),
                            designRadius().chip,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(icon),
                        contentDescription = null,
                        modifier = Modifier
                            .size(iconSize)
                            .alpha(if (enabled) 1f else 0.38f),
                    )
                }
            } else {
                Image(
                    painter = painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier
                        .size(iconSize)
                        .alpha(if (enabled) 1f else 0.38f),
                )
            }
            if (cornerBadge != null) {
                Icon(
                    painter = painterResource(cornerBadge),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            modifier = Modifier.heightIn(min = 34.dp),
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            maxLines = 2,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
        )
        if (caption != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = caption,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
        }
    }
}

/**
 * A quick-entrance tile: the row of three or four shortcuts above the list. Taller than it is wide in the
 * reference (117x91dp at 3x), with the mark on top and the label under it.
 */
@Composable
fun Tools123EntranceTile(
    label: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    fill: Color = MaterialTheme.colorScheme.surfaceContainer,
    iconSize: Dp = 28.dp,
    height: Dp = 84.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .tools123Press(interaction, pressedScale = 0.95f)
            .height(height)
            .clip(designRadius().tile)
            .background(fill, designRadius().tile)
            .tools123Clickable(interaction, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Cover art plate: a 2:3 card with a hairline, used wherever a book cover appears. */
@Composable
fun Tools123Cover(
    painter: Painter?,
    title: String,
    modifier: Modifier = Modifier,
    width: Dp = 62.dp,
) {
    Box(
        modifier = modifier
            .width(width)
            .aspectRatio(2f / 3f)
            .clip(designRadius().chip)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, designRadius().chip)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, designRadius().chip),
    ) {
        if (painter != null) {
            Image(
                painter = painter,
                contentDescription = title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(Tools123Icons.book),
                    contentDescription = title,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(designMetrics().iconLg),
                )
            }
        }
    }
}

/** A stat block for the reading-stats page: a plate with a number, a label, and an optional mark. */
@Composable
fun Tools123StatPlate(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    Column(
        modifier = modifier
            .clip(designRadius().tile)
            .background(MaterialTheme.colorScheme.surfaceContainer, designRadius().tile)
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(designMetrics().icon),
                )
                Spacer(Modifier.width(7.dp))
            }
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

