package com.tools123.epubreader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.repo.ReadingTocItem
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import com.tools123.epubreader.ui.design.Tools123Icons
import androidx.compose.foundation.layout.Box
import com.tools123.epubreader.ui.design.Tools123Divider
import com.tools123.epubreader.ui.design.Tools123SheetHeader
import com.tools123.epubreader.ui.design.tools123Clickable
import com.tools123.epubreader.ui.design.designMetrics
import com.tools123.epubreader.ui.design.designRadius

@Composable
internal fun TocDrawerContent(
    bookTitle: String,
    chapters: List<ReadingTocItem>,
    currentIndex: Int,
    selectedHref: String?,
    onSelect: (ReadingTocItem) -> Unit,
    translation: TocTranslationState = TocTranslationState(),
    canTranslate: Boolean = false,
    onToggleTranslation: () -> Unit = {},

) {
    var query by remember(bookTitle) { mutableStateOf("") }
    val filtered = remember(chapters, query, translation.titles, translation.enabled) {
        chapters.withIndex().filter { query.isBlank() || it.value.title.contains(query.trim(), ignoreCase = true) ||
            translation.title(it.value.href, it.value.title).contains(query.trim(), ignoreCase = true) ||
            (it.index + 1).toString() == query.trim() }
    }
    val listState = rememberLazyListState()
    val active = remember(chapters, currentIndex, selectedHref) {
        chapters.indexOfFirst { it.chapterIndex == currentIndex && it.href == selectedHref }
            .takeIf { it >= 0 } ?: chapters.indexOfFirst { it.chapterIndex == currentIndex }
    }
    LaunchedEffect(active, query) {
        if (filtered.isNotEmpty()) {
            val position = if (query.isBlank()) filtered.indexOfFirst { it.index == active }.coerceAtLeast(0) else 0
            listState.scrollToItem(position)
        }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.weight(1f),
                decorationBox = { field ->
                    Row(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, designRadius().pill)
                            .height(48.dp).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(Tools123Icons.search), null, Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f)) {
                            if (query.isEmpty()) Text(androidx.compose.ui.res.stringResource(com.tools123.epubreader.R.string.toc_query_hint), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            field()
                        }
                        if (query.isNotEmpty()) androidx.compose.material3.IconButton(onClick = { query = "" }) {
                            Icon(painterResource(Tools123Icons.close), androidx.compose.ui.res.stringResource(com.tools123.epubreader.R.string.action_clear), Modifier.size(16.dp))
                        }
                    }
                },
            )
            if (canTranslate) TextButton(onClick = onToggleTranslation) {
                if (translation.loading) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Text(stringResource(if (translation.enabled) R.string.reader_toc_cancel_translation else R.string.reader_toc_translate))
            }
        }
        if (translation.loading) Text(
            stringResource(R.string.reader_toc_translation_progress, translation.done, translation.total),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        translation.error?.let { Text(it, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 16.dp)) }
        if (filtered.isEmpty()) Text(androidx.compose.ui.res.stringResource(com.tools123.epubreader.R.string.search_no_results), modifier = Modifier.padding(16.dp))
        Tools123Divider()
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 10.dp)) {
            itemsIndexed(filtered, key = { _, item -> item.index }) { _, item ->
                val index = item.index
                val chapter = item.value
                TocRow(
                    number = index + 1,
                    title = translation.title(chapter.href, chapter.title),
                    selected = index == active,
                    hasError = chapter.hasError,
                    indent = 4.dp + (chapter.level.coerceIn(0, 4) * 14).dp,
                    onClick = { onSelect(chapter) },
                )
            }
        }
    }
}

/**
 * One chapter line. The mark on the left carries the state: a short accent bar for where the reader is,
 * nothing anywhere else, so the list stays quiet and the current chapter is still obvious at a glance.
 */
@Composable
private fun TocRow(
    number: Int,
    title: String,
    selected: Boolean,
    hasError: Boolean,
    indent: Dp,
    onClick: () -> Unit,
) {
    val m = designMetrics()
    val interaction = remember { MutableInteractionSource() }
    val ink = when {
        hasError -> MaterialTheme.colorScheme.outline
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(designRadius().chip)
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else Color.Transparent,
                designRadius().chip,
            )
            .tools123Clickable(interaction, onClick = onClick)
            .padding(start = indent, end = m.gutter, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(
            Modifier
                .width(3.dp)
                .height(18.dp)
                .background(
                    if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                    designRadius().pill,
                ),
        )
        Spacer(Modifier.width(6.dp))
        Text(number.toString(), modifier = Modifier.widthIn(min = 26.dp),
            style = MaterialTheme.typography.labelMedium, color = ink.copy(alpha = .78f))
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = ink,
        )
    }
}
