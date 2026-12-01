package com.tools123.epubreader.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.repo.TranslationCacheStore
import com.tools123.epubreader.data.repo.TranslationCacheItem
import com.tools123.epubreader.data.repo.TranslationSource
import com.tools123.epubreader.data.repo.TranslationTimeRange
import com.tools123.epubreader.ui.design.*
import com.tools123.epubreader.ui.i18n.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun TranslationTrash(cache: TranslationCacheStore) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0] ?: java.util.Locale.ENGLISH
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<TranslationCacheItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<List<TranslationCacheItem>?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var bySource by remember { mutableStateOf(true) }
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var openGroups by remember { mutableStateOf<Set<String>>(emptySet()) }
    var rangeMenu by remember { mutableStateOf(false) }
    var pendingRange by remember { mutableStateOf<String?>(null) }
    fun toggle(entries: List<TranslationCacheItem>) {
        val ids = entries.map { it.id }.toSet()
        selectedIds = if (selectedIds.containsAll(ids)) selectedIds - ids else selectedIds + ids
    }
    LaunchedEffect(cache) {
        try {
            rows = withContext(Dispatchers.IO) { cache.records() }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { error = uiText(R.string.translation_cache_error)
        } finally { loading = false }
    }
    val zone = remember { ZoneId.systemDefault() }
    val groups = remember(rows, zone, bySource) {
        if (bySource) TranslationSource.entries.flatMap { kind ->
            rows.filter { it.kind == kind }.groupBy { it.origin }.map { (origin, entries) -> "$kind:$origin" to entries }
        } else rows.groupBy { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate().toString() }.toList()
    }
    val dateFormat = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    val timeFormat = remember { DateTimeFormatter.ofPattern("HH:mm") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            Text(uiText(R.string.translation_cache_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Tools123TextButton(uiText(R.string.translation_group_source), onClick = { bySource = true },
                    color = if (bySource) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Tools123TextButton(uiText(R.string.translation_group_date), onClick = { bySource = false },
                    color = if (!bySource) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Tools123TextButton(uiText(if (selecting) R.string.translation_selection_done else R.string.translation_select), onClick = {
                    selecting = !selecting
                    selectedIds = emptySet()
                })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(uiText(R.string.translation_cache_count, rows.size, Formatter.formatShortFileSize(context, rows.sumOf { it.bytes })),
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (rows.isNotEmpty()) Tools123TextButton(uiText(R.string.translation_cache_clear_all), onClick = {
                    if (!busy) { pendingRange = null; pending = rows.toList() }
                }, color = MaterialTheme.colorScheme.error)
            }
        }
        if (selecting) item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = rows.isNotEmpty() && selectedIds.size == rows.size, enabled = !busy,
                    onCheckedChange = { toggle(rows) })
                Text(uiText(R.string.translation_selected, selectedIds.size), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
                Tools123TextButton(uiText(R.string.translation_delete_selected), onClick = {
                    if (!busy && selectedIds.isNotEmpty()) { pendingRange = null; pending = rows.filter { it.id in selectedIds } }
                }, color = MaterialTheme.colorScheme.error)
            }
        }
        if (!bySource) item {
            Box {
                Tools123TextButton(uiText(R.string.translation_clear_range) + " ▾", onClick = { if (!busy) rangeMenu = true })
                DropdownMenu(expanded = rangeMenu, onDismissRequest = { rangeMenu = false }) {
                    TranslationTimeRange.entries.forEach { range ->
                        val label = uiText(when (range) {
                            TranslationTimeRange.HOUR -> R.string.translation_range_hour
                            TranslationTimeRange.TWO_HOURS -> R.string.translation_range_two_hours
                            TranslationTimeRange.FOUR_HOURS -> R.string.translation_range_four_hours
                            TranslationTimeRange.TODAY -> R.string.translation_cache_today
                            TranslationTimeRange.WEEK -> R.string.translation_range_week
                            TranslationTimeRange.MONTH -> R.string.translation_range_month
                        })
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            rangeMenu = false
                            val now = Instant.now()
                            val matches = rows.filter { range.matches(it.createdAt, now, zone) }
                            if (matches.isEmpty()) error = uiText(R.string.translation_range_empty)
                            else { pendingRange = label; pending = matches }
                        })
                    }
                }
            }
        }
        if (loading || busy) item { Tools123Spinner(size = 24.dp) }
        error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
        if (!loading && rows.isEmpty()) item {
            Text(uiText(R.string.translation_cache_empty), Modifier.padding(vertical = 32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        groups.forEach { (groupId, entries) ->
            item(key = "group-$groupId") {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    val title = if (bySource) {
                        val row = entries.first()
                        val kind = uiText(if (row.kind == TranslationSource.WEB) R.string.translation_source_web else R.string.translation_source_book)
                        val origin = row.originTitle.ifBlank { uiText(R.string.translation_source_unknown) }
                        "$kind · $origin"
                    } else {
                        val day = LocalDate.parse(groupId)
                        when (day) {
                            LocalDate.now(zone) -> uiText(R.string.translation_cache_today)
                            LocalDate.now(zone).minusDays(1) -> uiText(R.string.translation_cache_yesterday)
                            else -> day.format(dateFormat)
                        }
                    }
                    if (selecting) Checkbox(checked = entries.all { it.id in selectedIds }, enabled = !busy,
                        onCheckedChange = { toggle(entries) })
                    Text("$title · ${entries.size}" + if (bySource) { if (groupId in openGroups) " ▴" else " ▾" } else "",
                        Modifier.weight(1f).clickable {
                            if (bySource) openGroups = if (groupId in openGroups) openGroups - groupId else openGroups + groupId
                        }.padding(vertical = 12.dp), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface)
                    if (bySource) Tools123TextButton(uiText(R.string.translation_cache_delete), onClick = {
                        if (!busy) {
                            pendingRange = title
                            pending = entries.toList()
                        }
                    }, color = MaterialTheme.colorScheme.error)
                }
                Tools123Divider()
            }
            if (!bySource || groupId in openGroups) items(entries, key = { it.id }) { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (selecting) Checkbox(checked = row.id in selectedIds, enabled = !busy, onCheckedChange = { toggle(listOf(row)) })
                    Text(Instant.ofEpochMilli(row.createdAt).atZone(zone).format(timeFormat),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp))
                    Column(Modifier.weight(1f).clickable { if (selecting) toggle(listOf(row)) else expanded = if (expanded == row.id) null else row.id }) {
                        Text(row.source.ifBlank { uiText(R.string.translation_cache_legacy) },
                            style = MaterialTheme.typography.bodyMedium, maxLines = if (expanded == row.id) 8 else 2,
                            overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface)
                        Text(row.preview, style = MaterialTheme.typography.bodySmall,
                            maxLines = if (expanded == row.id) 8 else 2, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (row.language.isNotBlank()) Text(row.language, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (!selecting) Tools123TextButton(uiText(R.string.translation_cache_delete), onClick = { if (!busy) { pendingRange = null; pending = listOf(row) } },
                        color = MaterialTheme.colorScheme.error)
                }
                Tools123Divider()
            }
        }
    }
    pending?.let { selected ->
        Tools123Dialog(onDismiss = { pending = null }, title = uiText(R.string.translation_cache_confirm_title),
            message = (pendingRange?.let { "$it\n" } ?: "") + uiText(R.string.translation_cache_confirm, selected.size),
            confirmLabel = uiText(R.string.translation_cache_delete), dismissLabel = uiText(R.string.action_cancel), destructive = true,
            onDialogDismiss = { pending = null }, onConfirm = {
                pending = null
                busy = true
                error = null
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { cache.delete(selected) }
                        selectedIds = selectedIds - selected.map { it.id }.toSet()
                    } catch (e: CancellationException) { throw e
                    } catch (e: Exception) { error = uiText(R.string.translation_cache_error)
                    } finally {
                        try { rows = withContext(Dispatchers.IO) { cache.records() } }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = uiText(R.string.translation_cache_error) }
                        busy = false
                    }
                }
            })
    }
}
