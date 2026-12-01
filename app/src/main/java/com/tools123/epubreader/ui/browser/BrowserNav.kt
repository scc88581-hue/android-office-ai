package com.tools123.epubreader.ui.browser

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.paddingFromBaseline
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import com.tools123.epubreader.ui.design.Tools123IconAction
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.tools123.epubreader.R
import com.tools123.epubreader.data.prefs.NavSection
import com.tools123.epubreader.ui.design.Tools123Chip
import com.tools123.epubreader.ui.design.Tools123Dialog
import com.tools123.epubreader.ui.design.Tools123Field
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123TextButton
import com.tools123.epubreader.ui.design.tools123Clickable
import com.tools123.epubreader.ui.design.tools123Press
import com.tools123.epubreader.ui.design.designRadius

@Composable
fun BrowserNavPage(
    items: List<NavItem>,
    recents: List<NavItem>,
    editing: Boolean,
    onOpen: (NavItem) -> Unit,
    onToggleEditing: () -> Unit,
    onRemove: (List<NavItem>) -> Unit,
    onRemoveRecent: (NavItem) -> Unit,
    onAdd: (NavSection) -> Unit,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var restoring by remember { mutableStateOf(false) }

    var selectedIds by remember(editing) { mutableStateOf(emptySet<String>()) }
    fun toggle(item: NavItem) {
        selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
    }
    BackHandler(enabled = selectedIds.isNotEmpty()) { selectedIds = emptySet() }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.browser_nav_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (editing) {
                Tools123TextButton(
                    label = stringResource(R.string.browser_nav_restore),
                    onClick = { restoring = true },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Tools123TextButton(label = stringResource(if (editing) R.string.browser_nav_done else R.string.browser_nav_customize), onClick = onToggleEditing)
        }

        if (recents.isNotEmpty()) {
            Text(
                stringResource(R.string.nav_section_recent),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                recents.forEach { site ->
                    androidx.compose.material3.AssistChip(
                        onClick = { if (editing) onRemoveRecent(site) else onOpen(site) },
                        label = { Text(tileLabel(site), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 148.dp)) },
                        leadingIcon = { Icon(painterResource(if (editing) Tools123Icons.close else Tools123Icons.history),
                            if (editing) stringResource(R.string.browser_nav_remove_recent, tileLabel(site)) else null,
                            modifier = Modifier.size(16.dp)) },
                        shape = CircleShape,
                    )
                }
            }
        }
        NavCatalog.SECTIONS.forEach { section ->
            val inSection = items.filter { it.section == section }
            if (section != NavSection.FAVORITES && inSection.isEmpty() && !editing) return@forEach

            val selectedItems = inSection.filter { it.id in selectedIds }
            val colors = MaterialTheme.colorScheme
            val surface = if (section == NavSection.EBOOKS) colors.primary.copy(alpha = .07f) else colors.surfaceContainerLow
            Column(Modifier.fillMaxWidth().background(surface, RoundedCornerShape(18.dp))
                .border(1.dp, colors.outlineVariant.copy(alpha = .45f), RoundedCornerShape(18.dp))
                .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 9.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(sectionLabelRes(section)),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    if (selectedItems.isNotEmpty()) {
                        Tools123IconAction(icon = Tools123Icons.trash, description = stringResource(R.string.action_delete),
                            onClick = {
                                onRemove(selectedItems)
                                selectedIds = selectedIds - selectedItems.map { it.id }.toSet()
                            })
                    }
                }
                if (section == NavSection.FAVORITES && inSection.isEmpty() && !editing) {
                    Text(stringResource(R.string.browser_bookmark_hint), Modifier.padding(start = 4.dp, bottom = 3.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val slots: List<NavItem?> = if (editing) inSection + listOf(null) else inSection
                slots.chunked(TILES_PER_ROW).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                        row.forEach { slot ->
                            if (slot == null) {
                                AddTile(modifier = Modifier.weight(1f), onAdd = { onAdd(section) })
                            } else {
                                NavTile(
                                    item = slot,
                                    editing = editing,
                                    modifier = Modifier.weight(1f),
                                    isSelected = slot.id in selectedIds,
                                    onLongClick = if (editing) null else ({ toggle(slot) }),
                                    onOpen = { if (selectedIds.isEmpty()) onOpen(slot) else toggle(slot) },
                                    onRemove = { onRemove(listOf(slot)) },
                                )
                            }
                        }
                        repeat(TILES_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }

    if (restoring) {
        Tools123Dialog(
            onDismiss = { restoring = false },
            title = stringResource(R.string.browser_nav_restore),
            message = stringResource(R.string.browser_nav_restore_message),
            confirmLabel = stringResource(R.string.browser_nav_restore),
            onConfirm = {
                restoring = false
                onRestore()
            },
            dismissLabel = stringResource(R.string.action_cancel),
            onDialogDismiss = { restoring = false },
        )
    }
}

@Composable
fun NavSiteDialog(
    section: NavSection,
    onDismiss: () -> Unit,
    onConfirm: (name: String, address: String, section: NavSection) -> Boolean,
) {
    var address by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(section) }
    var complaint by remember { mutableStateOf<String?>(null) }
    val notAnAddress = stringResource(R.string.browser_nav_error_address)
    val alreadyOnThePage = stringResource(R.string.browser_nav_error_duplicate)

    Tools123Dialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.browser_nav_add_title),
        confirmLabel = stringResource(R.string.browser_nav_add),
        onConfirm = {
            if (BrowserSites.addressOf(address) == null) {
                complaint = notAnAddress
            } else if (!onConfirm(name, address, picked)) {
                complaint = alreadyOnThePage
            }
        },
        dismissLabel = stringResource(R.string.action_cancel),
        content = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Tools123Field(
                    value = address,
                    onValueChange = {
                        address = it
                        complaint = null
                    },
                    label = stringResource(R.string.browser_nav_address_label),
                    modifier = Modifier.fillMaxWidth(),
                    error = complaint,
                    placeholder = stringResource(R.string.browser_nav_address_hint),
                )
                Tools123Field(
                    value = name,
                    onValueChange = { name = it },
                    label = stringResource(R.string.browser_nav_name_label),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NavCatalog.SECTIONS.forEach { option ->
                        Tools123Chip(
                            label = stringResource(sectionLabelRes(option)),
                            selected = picked == option,
                            onClick = { picked = option },
                        )
                    }
                }
                Text(
                    stringResource(R.string.browser_nav_add_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
private fun NavTile(
    item: NavItem,
    editing: Boolean,
    modifier: Modifier = Modifier,
    isSelected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    fallbackRes: Int? = null,
    removeMessageRes: Int = R.string.browser_nav_remove,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    val label = tileLabel(item)
    val interaction = remember(item.id) { MutableInteractionSource() }

    Column(
        modifier
            .clip(designRadius().tile)
            .tools123Press(interaction)
            .then(if (isSelected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier)
            .semantics { if (onLongClick != null) selected = isSelected }
            .combinedClickable(interactionSource = interaction, indication = LocalIndication.current,
                onLongClick = onLongClick, onClick = if (editing) onRemove else onOpen)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(TILE_SIZE)) {
            SiteMark(item, fallbackRes = fallbackRes ?: sectionIconRes(item.section))
            if (editing || isSelected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(if (editing) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(if (editing) Tools123Icons.close else Tools123Icons.check),
                        contentDescription = if (editing) stringResource(removeMessageRes, label) else null,
                        tint = if (editing) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        TileLabel(label)
    }
}

@Composable
private fun AddTile(modifier: Modifier = Modifier, onAdd: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }

    Column(
        modifier
            .clip(designRadius().tile)
            .tools123Press(interaction)
            .tools123Clickable(interaction, onClick = onAdd)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(TILE_SIZE)
                .clip(designRadius().tile)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, designRadius().tile),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Tools123Icons.add),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
        TileLabel(stringResource(R.string.browser_nav_add))
    }
}

@Composable
private fun TileLabel(label: String) {
    Text(
        label,
        modifier = Modifier.fillMaxWidth().paddingFromBaseline(top = 21.dp),
        style = MaterialTheme.typography.labelMedium,
        textAlign = TextAlign.Center,
        minLines = 2,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun SiteMark(item: NavItem, fallbackRes: Int) {
    if (item.builtin && item.section == NavSection.EBOOKS) {
        BookSiteMark(item)
        return
    }
    val localMark = if (item.builtin) when (item.id) {
        "bbc" -> R.drawable.ic_site_bbc
        "cnn" -> R.drawable.ic_site_cnn
        "hackernews" -> R.drawable.ic_site_hackernews
        "medium" -> R.drawable.ic_site_medium
        "wikipedia" -> R.drawable.ic_site_wikipedia
        "archive" -> R.drawable.ic_site_archive
        "goodreads" -> R.drawable.ic_site_goodreads
        "arxiv" -> R.drawable.ic_site_arxiv
        "facebook" -> R.drawable.ic_site_facebook
        "reddit" -> R.drawable.ic_site_reddit
        "youtube" -> R.drawable.ic_site_youtube
        "x" -> R.drawable.ic_site_x
        else -> null
    } else null
    if (localMark != null) {
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).background(Color(0xFFE5E8EA)), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Image(painterResource(localMark), contentDescription = null, modifier = Modifier.size(28.dp))
        }
        return
    }
    val mark = remember(item.id, item.url, item.iconPath) { NavCatalog.markUrl(item) }
    var arrived by remember(item.id, item.url) { mutableStateOf(false) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (!arrived) {
            Icon(
                painter = painterResource(fallbackRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MARK_ICON),
            )
        }
        if (mark != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(mark)
                    .crossfade(false)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                alignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(TILE_CORNER)),
                onState = { state -> arrived = state is AsyncImagePainter.State.Success },
            )
        }
    }
}

@Composable
private fun BookSiteMark(item: NavItem) {
    val (initials, ink) = when (item.id) {
        "archive" -> "IA" to Color(0xFF354F56)
        "google_books" -> "G" to Color(0xFF426287)
        "gutenberg" -> "PG" to Color(0xFF804D3A)
        "openlibrary" -> "OL" to Color(0xFF4E6953)
        "wikisource" -> "W" to Color(0xFF485779)
        "manybooks" -> "M" to Color(0xFF875D37)
        else -> "SE" to Color(0xFF6A536F)
    }
    val paper = if (MaterialTheme.colorScheme.background.luminance() < .5f) Color(0xFFE2D7C6) else Color(0xFFFFF4DD)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.width(34.dp).height(44.dp).clip(RoundedCornerShape(2.dp, 5.dp, 5.dp, 2.dp))
            .background(ink), contentAlignment = Alignment.Center) {
            Spacer(Modifier.align(Alignment.CenterStart).width(4.dp).height(44.dp).background(paper.copy(alpha = .24f)))
            Text(initials, color = paper, style = MaterialTheme.typography.titleMedium,
                fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
fun tileLabel(item: NavItem): String =
    if (item.nameRes != 0) stringResource(item.nameRes) else item.name

fun sectionLabelRes(section: NavSection): Int = when (section) {
    NavSection.FAVORITES -> R.string.nav_section_favorites
    NavSection.NEWS -> R.string.nav_section_news
    NavSection.EBOOKS -> R.string.nav_section_ebooks
    NavSection.BOOKS -> R.string.nav_section_books
    NavSection.SOCIAL -> R.string.nav_section_social
}

@DrawableRes
private fun sectionIconRes(section: NavSection): Int = when (section) {
    NavSection.FAVORITES -> Tools123Icons.bookmark
    NavSection.NEWS -> Tools123Icons.docGrid
    NavSection.EBOOKS -> Tools123Icons.book
    NavSection.BOOKS -> Tools123Icons.book
    NavSection.SOCIAL -> Tools123Icons.hub
}

private const val TILES_PER_ROW = 4
private val TILE_SIZE = 46.dp

private val TILE_CORNER = 12.dp

private val MARK_ICON = 30.dp
