package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderDrawer(initialTab: Int, chapterCount: Int, onDismiss: () -> Unit, toc: @Composable () -> Unit,
    search: @Composable () -> Unit, ai: @Composable () -> Unit, notes: @Composable () -> Unit, bookmarks: @Composable () -> Unit) {
    val tabs = listOf(R.string.reader_toc, R.string.search_action, R.string.reader_ai_tab, R.string.nav_notes, R.string.nav_bookmarks).map { stringResource(it) }
    val pager = rememberPagerState(initialPage = initialTab) { tabs.size }
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val paper = scheme.surface
    val ink = scheme.onSurface
    val wash = lerp(paper, ink, .10f)
    MaterialTheme(colorScheme = scheme.copy(surfaceContainer = wash, surfaceContainerHigh = wash,
        primaryContainer = lerp(paper, ink, .16f), onPrimaryContainer = ink)) {
        ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = paper, contentColor = ink, tonalElevation = 0.dp, shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
            dragHandle = {
                Box(Modifier.fillMaxWidth().height(18.dp), contentAlignment = Alignment.Center) {
                    Spacer(Modifier.size(30.dp, 3.dp).background(ink.copy(alpha = .28f), RoundedCornerShape(2.dp)))
                }
            }) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(.88f).imePadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup()) {
                        tabs.forEachIndexed { index, name ->
                            val active = pager.currentPage == index
                            Box(Modifier.selectable(active, role = Role.Tab) { scope.launch { pager.animateScrollToPage(index) } }
                                .height(48.dp).widthIn(min = 48.dp).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(name, style = MaterialTheme.typography.titleMedium,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    color = if (active) ink else ink.copy(alpha = .74f))
                                if (index == 0) Text(chapterCount.toString(), Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelSmall, color = ink.copy(alpha = .72f))
                                }
                                if (active) Spacer(Modifier.align(Alignment.BottomCenter).size(20.dp, 3.dp)
                                    .background(ink, RoundedCornerShape(2.dp)))
                            }
                        }
                    }
                    com.tools123.epubreader.ui.design.Tools123IconAction(com.tools123.epubreader.ui.design.Tools123Icons.close,
                        stringResource(R.string.action_close), onDismiss, tint = ink.copy(alpha = .72f), iconSize = 18.dp)
                }
                HorizontalDivider(color = lerp(paper, ink, .13f))
                HorizontalPager(state = pager, modifier = Modifier.weight(1f), beyondViewportPageCount = 2,
                    verticalAlignment = Alignment.Top) { page ->
                    when (page) { 0 -> toc(); 1 -> search(); 2 -> ai(); 3 -> notes(); 4 -> bookmarks() }
                }
            }
        }
    }
}
