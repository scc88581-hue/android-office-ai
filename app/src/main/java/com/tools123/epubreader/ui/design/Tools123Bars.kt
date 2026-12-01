package com.tools123.epubreader.ui.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.annotation.DrawableRes

/**
 * The app's bars, laid out on the grid the reference reader measures: a 58dp top bar with 40dp icon
 * targets, a 62dp bottom bar, and a 3dp indicator instead of a filled pill. Depth comes from paint —
 * one hairline and one surface step — never from a shadow.
 */

/** One line of chrome: the page title on the left, 40dp icon targets on the right. */
@Composable
fun Tools123TopBar(
    title: String,
    showTitle: Boolean = true,
    modifier: Modifier = Modifier,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    leadingContent: @Composable RowScope.() -> Unit = {},
    actionContent: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .heightIn(min = designMetrics().topBar)
            .padding(start = 4.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingContent()
        if (showTitle) Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 6.dp),
        )
        actionContent()
    }
}

/** A back-arrow bar for the pages stacked on top of a tab, with an optional title and actions. */
@Composable
fun Tools123BackBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actionContent: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .heightIn(min = designMetrics().topBar)
            .padding(start = 4.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tools123IconAction(
            icon = Tools123Icons.arrowBack,
            description = title,
            onClick = onBack,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        actionContent()
    }
}

/**
 * A bare icon button: a 40dp square with a 22dp mark, no container, no circle. The reference toolbar is
 * built from these — seven in a row at 43dp — and it keeps the row calm because nothing is boxed in.
 */
@Composable
fun Tools123IconAction(
    @DrawableRes icon: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    size: Dp = designMetrics().touch,
    iconSize: Dp = designMetrics().icon,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .tools123Press(interaction, pressedScale = 0.88f)
            .size(maxOf(size, 48.dp))
            .clip(CircleShape)
            .then(if (enabled) Modifier.tools123Clickable(interaction, onClick = onClick) else Modifier)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize).graphicsLayer { alpha = if (enabled) 1f else 0.38f },
        )
    }
}

/**
 * A marked icon button with a plate under it, for the few places that need the control to read as a
 * button (a toolbar that has no other affordance, for example).
 */
@Composable
fun Tools123IconPlate(
    @DrawableRes icon: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    plate: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    selected: Boolean = false,
    size: Dp = designMetrics().touchWide,
) {
    val interaction = remember { MutableInteractionSource() }
    val fill by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primaryContainer else plate,
        Tools123Motion.colorTween, label = "plateFill",
    )
    Box(
        modifier = modifier
            .tools123Press(interaction, pressedScale = 0.92f)
            .size(size)
            .background(fill, designRadius().chip)
            .tools123Clickable(interaction, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else tint,
            modifier = Modifier.size(designMetrics().icon),
        )
    }
}

/** A section head between blocks of content: 16sp semibold, generous air above, tight below. */
@Composable
fun Tools123SectionHead(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    @DrawableRes actionIcon: Int? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = designMetrics().gutter, end = designMetrics().gutter, top = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable(onClick = onAction)
                    .padding(vertical = 6.dp, horizontal = 6.dp),
            )
        }
        if (actionIcon != null && onAction != null) {
            Tools123IconAction(icon = actionIcon, description = actionLabel ?: title, onClick = onAction)
        }
    }
}

/** One item of the bottom bar. */
class Tools123TabItem(
    val label: String,
    @DrawableRes val icon: Int,
    @DrawableRes val selectedIcon: Int = icon,
    val badge: Int = 0,
)

/** Bottom navigation uses equal-size icons and accent ink for the selected tab, without a selection background. */
@Composable
fun Tools123BottomBar(
    items: List<Tools123TabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val m = designMetrics()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        HorizontalDivider(thickness = m.hairline, color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height((m.bottomBar.value + ((androidx.compose.ui.platform.LocalDensity.current.fontScale - 1f).coerceAtLeast(0f) * 20f)).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                Tools123TabCell(item = item, isSelected = selected, onClick = { onSelect(index) }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Tools123TabCell(item: Tools123TabItem, isSelected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val m = designMetrics()
    val interaction = remember { MutableInteractionSource() }
    val iconSize = with(androidx.compose.ui.platform.LocalDensity.current) { (MaterialTheme.typography.labelMedium.fontSize * 2).toDp() }
    val color by animateColorAsState(
        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        Tools123Motion.colorTween, label = "tabInk",
    )
    Box(modifier = modifier
        .fillMaxSize()
        .clip(RoundedCornerShape(14.dp))
        // The label is a plain Text, so the cell carries its own selection state and screen readers
        // announce which tab is the current one.
        .semantics { selected = isSelected }
        .tools123Clickable(interaction, onClick = onClick)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 7.dp, bottom = 6.dp)
                .tools123Press(interaction, pressedScale = 0.9f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                Icon(
                    painter = painterResource(if (isSelected) item.selectedIcon else item.icon),
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(iconSize),
                )
                if (item.badge > 0) {
                    Tools123CountBadge(count = item.badge, modifier = Modifier.padding(start = 12.dp, top = (-3).dp))
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = item.label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isSelected) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/** One entry of the category strip above a list: a label that grows when it is the current one. */
class Tools123StripItem(val label: String, val badge: Int = 0)

/**
 * The category strip, replacing `ScrollableTabRow`/`TabRow`: 38dp tall, labels only, and a 3dp accent
 * rule under the current label. The reference reads the same way, which is why a long strip of formats
 * still looks quiet. `equalWidth` lays the labels out as fixed cells (the reference's 全部/PDF/Word row);
 * otherwise they scroll with a 16dp gutter.
 */
@Composable
fun Tools123Strip(
    items: List<Tools123StripItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    equalWidth: Boolean = false,
    divider: Boolean = true,
) {
    val m = designMetrics()
    Column(modifier = modifier.fillMaxWidth()) {
        if (equalWidth && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.3f) {
            Row(Modifier.fillMaxWidth()) {
                items.forEachIndexed { index, item ->
                    Box(modifier = Modifier.weight(1f)) {
                        Tools123StripCell(item, index == selectedIndex, { onSelect(index) }, fill = true)
                    }
                }
            }
        } else {
            val state = rememberScrollState()
            val requesters = remember(items.size) { List(items.size) { BringIntoViewRequester() } }
            LaunchedEffect(selectedIndex, requesters) {
                // Wait for the selected label's updated width before revealing it.
                withFrameNanos { }
                requesters.getOrNull(selectedIndex)?.bringIntoView()
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(state).padding(horizontal = m.gutter),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                items.forEachIndexed { index, item ->
                    Box(Modifier.bringIntoViewRequester(requesters[index])) {
                        Tools123StripCell(item, index == selectedIndex, { onSelect(index) }, fill = false)
                    }
                }
            }
        }
        // The home page draws one continuous rule under the strip *and* the search field beside it,
        // so it asks for no rule here; a rule that stops at the strip's edge reads as a broken line.
        if (divider) HorizontalDivider(thickness = m.hairline, color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun Tools123StripCell(
    item: Tools123StripItem,
    selected: Boolean,
    onClick: () -> Unit,
    fill: Boolean,
) {
    val ink by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        Tools123Motion.colorTween, label = "stripInk",
    )
    val ruleGrow by animateFloatAsState(if (selected) 1f else 0f, tween(220, easing = FastOutSlowInEasing), label = "stripRule")
    Column(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .clickable(onClick = onClick)
            .semantics { contentDescription = item.label; this.selected = selected },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 12dp above the label, 6dp between label and rule: the label's centre lands on the
        // cell's centre line, matching the search field that may sit beside the strip. Fixed
        // spacers only — a weighted spacer here would blow up the strip's unbounded height.
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = item.label,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal),
                color = ink,
                maxLines = 1,
            )
            if (item.badge > 0) {
                Spacer(Modifier.width(5.dp))
                Tools123CountBadge(count = item.badge)
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .height(3.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = ruleGrow
                    alpha = ruleGrow
                }
                .background(MaterialTheme.colorScheme.primary, designRadius().badge),
        )
    }
}

/** A small accent count pill, like the reference's "+3" next to a section head. */
@Composable
fun Tools123CountBadge(
    count: Int,
    modifier: Modifier = Modifier,
    label: String = if (count > 0) "+$count" else count.toString(),
) {
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.primaryContainer, designRadius().badge)
            .padding(horizontal = 5.dp, vertical = 1.dp)
            .clearAndSetSemantics { contentDescription = label },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

/** Hairline separator, inset by `start` so it starts under the text instead of under the icon. */
@Composable
fun Tools123Divider(
    modifier: Modifier = Modifier,
    start: Dp = 0.dp,
    end: Dp = 0.dp,
    color: Color? = null,
) {
    HorizontalDivider(
        modifier = modifier.padding(start = start, end = end),
        thickness = designMetrics().hairline,
        color = color ?: MaterialTheme.colorScheme.outlineVariant,
    )
}
