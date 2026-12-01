package com.tools123.epubreader.ui.settings

import com.tools123.epubreader.ui.i18n.uiText

import com.tools123.epubreader.data.db.documentFormat
import androidx.room.withTransaction
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.core.GlossaryRules
import com.tools123.epubreader.core.TermPair
import com.tools123.epubreader.ui.design.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FileGlossaries(language: String, shared: String, onSharedChange: (String) -> Unit) {
    val app = com.tools123.epubreader.Tools123ReaderApp.instance.container
    val scope = rememberCoroutineScope()
    var selected by androidx.compose.runtime.saveable.rememberSaveable(language) { mutableStateOf<String?>(null) }
    var books by remember { mutableStateOf(emptyList<com.tools123.epubreader.data.db.BookEntity>()) }
    LaunchedEffect(Unit) { books = withContext(Dispatchers.IO) { app.books.books().filter { it.documentFormat?.supportsFullTranslation == true } } }
    val id = selected
    androidx.activity.compose.BackHandler(id != null) { selected = null }
    if (id == null) {
        Tools123SettingsRow(title = "通用术语", value = language, onClick = { selected = "" })
        books.forEach { book ->
            Tools123SettingsRow(title = book.title, value = language, onClick = { selected = book.id })
        }
        return
    }
    Tools123TextButton(label = "返回文件列表", onClick = { selected = null })
    if (id.isEmpty()) { GlossaryEditor(language, shared, onChange = onSharedChange); return }
    key(id, language) {
        var value by remember { mutableStateOf<String?>(null) }
        var saving by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        suspend fun load() = GlossaryRules.encode(app.glossary.terms(id, language).map { TermPair(it.source, it.target) })
        LaunchedEffect(Unit) { value = load() }
        Text(books.firstOrNull { it.id == id }?.title.orEmpty(), style = MaterialTheme.typography.titleMedium)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val before = value
        if (before != null && !saving) GlossaryEditor(language, before, fileTerms = true) { updated ->
            saving = true
            scope.launch {
                try {
                    val old = GlossaryRules.parse(before).pairs.associateBy { it.source }
                    val new = GlossaryRules.parse(updated).pairs.associateBy { it.source }
                    val dao = app.db.glossaryDao()
                    app.db.withTransaction {
                        (old.keys - new.keys).chunked(500).forEach { dao.deleteTerms(id, language, it) }
                        val edits = new.values.filter { it != old[it.source] }.map { pair ->
                            com.tools123.epubreader.data.db.GlossaryEntity(id = dao.find(id, language, pair.source)?.id ?: 0,
                                bookId = id, targetLang = language, source = pair.source, target = pair.target,
                                manual = true, seen = Int.MAX_VALUE / 2, updatedAt = System.currentTimeMillis())
                        }
                        dao.upsertAll(edits)
                    }
                    value = load()
                    error = null
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { error = "术语保存失败：" + e.message }
                finally { saving = false }
            }
        }
    }
}

@Composable
fun GlossaryEditor(language: String, value: String, fileTerms: Boolean = false, onChange: (String) -> Unit) {
    val parsed = remember(value) { GlossaryRules.parse(value) }
    val entries = parsed.pairs
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<TermPair?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<TermPair?>(null) }
    var imported by remember { mutableStateOf<GlossaryRules.Parsed?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showHelp by remember { mutableStateOf(false) }
    val filtered = remember(entries, query) { entries.filter { it.source.contains(query, true) || it.target.contains(query, true) } }
    val pages = ((filtered.size + 19) / 20).coerceAtLeast(1)
    LaunchedEffect(query, pages) { page = page.coerceAtMost(pages - 1) }
    fun save(pairs: List<TermPair>) { onChange(GlossaryRules.encode(pairs)) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                imported = withContext(Dispatchers.IO) {
                    val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else ""
                    }.orEmpty()
                    val extension = name.substringAfterLast('.', "").lowercase()
                    require(extension in setOf("txt", "csv", "tsv")) { uiText(com.tools123.epubreader.R.string.ui_choose_a_txt_csv_or_tsv_file) }
                    val bytes = context.contentResolver.openInputStream(uri)?.use {
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = it.read(buffer)
                            if (read < 0) break
                            require(out.size() + read <= GlossaryRules.MAX_FILE_BYTES) { uiText(com.tools123.epubreader.R.string.ui_the_file_must_be_no_larger_than_2_mb) }
                            out.write(buffer, 0, read)
                        }
                        out.toByteArray()
                    } ?: error(uiText(com.tools123.epubreader.R.string.ui_cannot_read_the_file))
                    val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    val text = decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
                    GlossaryRules.parse(text, extension).also {
                        require(it.pairs.isNotEmpty()) { uiText(com.tools123.epubreader.R.string.ui_no_terms_to_import_check_the_file_format) }
                        require(it.pairs.size <= GlossaryRules.MAX_ENTRIES) { uiText(com.tools123.epubreader.R.string.ui_up_to_10_000_terms_are_supported) }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { message = if (e is java.nio.charset.CharacterCodingException) uiText(com.tools123.epubreader.R.string.ui_save_the_file_as_utf_8_and_import_it_again) else e.message ?: uiText(com.tools123.epubreader.R.string.ui_import_failed) }
            finally { busy = false }
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = designMetrics().gutter), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("$language · 共 ${entries.size} 条术语", style = MaterialTheme.typography.titleMedium)
        Text(uiText(com.tools123.epubreader.R.string.i18n_source_term_preferred_translation_only_matching_terms_a_888f3), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (parsed.invalidLines.isNotEmpty()) Text("旧术语表有 ${parsed.invalidLines.size} 行格式不正确，保存修改时将仅保留有效词条。", color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tools123TextButton(uiText(com.tools123.epubreader.R.string.ui_add_term), onClick = { editing = null; source = ""; target = ""; editorOpen = true })
            Tools123TextButton(if (busy) uiText(com.tools123.epubreader.R.string.ui_reading_8b5015) else uiText(com.tools123.epubreader.R.string.ui_import_terms), onClick = { if (!busy) picker.launch(arrayOf("*/*")) })
            Tools123TextButton(uiText(com.tools123.epubreader.R.string.ui_format_guide), onClick = { showHelp = true })
        }
        Tools123Field(value = query, onValueChange = { query = it; page = 0 }, label = uiText(com.tools123.epubreader.R.string.ui_search_terms_or_translations), singleLine = true, modifier = Modifier.fillMaxWidth())
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (filtered.isEmpty()) Text(if (query.isBlank()) uiText(com.tools123.epubreader.R.string.ui_no_terms_yet_add_a_term_or_import_a_file) else uiText(com.tools123.epubreader.R.string.ui_no_matching_terms), color = MaterialTheme.colorScheme.onSurfaceVariant)
        filtered.drop(page * 20).take(20).forEach { pair ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val edit = { editing = pair; source = pair.source; target = pair.target; editorOpen = true }
                val remove = { deleting = pair }
                val editLabel = uiText(com.tools123.epubreader.R.string.editor_title)
                val deleteLabel = uiText(com.tools123.epubreader.R.string.glossary_delete)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(pair.source, style = MaterialTheme.typography.titleSmall)
                        Text(pair.target, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (fileTerms) {
                        Tools123IconAction(Tools123Icons.pencil, "$editLabel ${pair.source}", edit, iconSize = 20.dp)
                        Tools123IconAction(Tools123Icons.trash, "$deleteLabel ${pair.source}", remove, iconSize = 20.dp)
                    }
                }
                if (!fileTerms) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Tools123TextButton(editLabel, onClick = edit)
                    Tools123TextButton(deleteLabel, onClick = remove)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        if (pages > 1) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tools123TextButton(uiText(com.tools123.epubreader.R.string.ui_previous_page), onClick = { page = (page - 1).coerceAtLeast(0) })
            Text("${page + 1} / $pages")
            Tools123TextButton(uiText(com.tools123.epubreader.R.string.ui_next_page), onClick = { page = (page + 1).coerceAtMost(pages - 1) })
        }
    }
    if (editorOpen) {
        val pair = TermPair(source.trim(), target.trim())
        val duplicate = entries.any { GlossaryRules.key(it.source) == GlossaryRules.key(pair.source) && it != editing }
        val valid = GlossaryRules.valid(pair) && !duplicate && (editing != null || entries.size < GlossaryRules.MAX_ENTRIES)
        AlertDialog(onDismissRequest = { editorOpen = false }, title = { Text(if (editing == null) uiText(com.tools123.epubreader.R.string.ui_add_term) else uiText(com.tools123.epubreader.R.string.ui_edit_term)) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Tools123Field(value = source, onValueChange = { source = it }, label = uiText(com.tools123.epubreader.R.string.ui_source_term), singleLine = true)
                Tools123Field(value = target, onValueChange = { target = it }, label = uiText(com.tools123.epubreader.R.string.ui_translation), singleLine = true)
                Text(if (duplicate) uiText(com.tools123.epubreader.R.string.ui_this_term_already_exists_edit_the_existing_entry) else uiText(com.tools123.epubreader.R.string.ui_use_1_128_characters_per_field_without_line_breaks_tabs_or_equals), style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton(enabled = valid, onClick = {
            save(if (editing == null) entries + pair else entries.map { if (it == editing) pair else it })
            editorOpen = false
        }) { Text(uiText(com.tools123.epubreader.R.string.action_save)) } }, dismissButton = { TextButton(onClick = { editorOpen = false }) { Text(uiText(com.tools123.epubreader.R.string.action_cancel)) } })
    }
    deleting?.let { pair -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text(uiText(com.tools123.epubreader.R.string.ui_delete_term)) }, text = { Text("${pair.source} → ${pair.target}") },
        confirmButton = { TextButton(onClick = { save(entries.filterNot { it == pair }); deleting = null }) { Text(uiText(com.tools123.epubreader.R.string.glossary_delete)) } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text(uiText(com.tools123.epubreader.R.string.action_cancel)) } }) }
    imported?.let { preview ->
        val merged = remember(entries, preview) { GlossaryRules.merge(entries, preview.pairs) }
        val conflicts = remember(entries, preview) {
            val keys = entries.mapTo(hashSetOf()) { GlossaryRules.key(it.source) }
            preview.pairs.count { GlossaryRules.key(it.source) in keys }
        }
        AlertDialog(onDismissRequest = { imported = null }, title = { Text(uiText(com.tools123.epubreader.R.string.ui_confirm_import)) }, text = {
            Text("有效 ${preview.pairs.size} 条；文件内重复 ${preview.duplicates} 条（保留最后一条）。\n覆盖已有 $conflicts 条；合并后 ${merged.size} 条。\n无效 ${preview.invalidLines.size} 行" +
                (if (preview.invalidLines.isNotEmpty()) "：${preview.invalidLines.take(10).joinToString()}" else "") +
                "\n\n预览：\n" + preview.pairs.take(3).joinToString("\n") { "${it.source} → ${it.target}" } +
                (if (merged.size > GlossaryRules.MAX_ENTRIES) "\n超过 10,000 条上限，请减少词条。" else ""))
        }, confirmButton = { TextButton(enabled = merged.size <= GlossaryRules.MAX_ENTRIES, onClick = {
            save(merged); imported = null; message = "已导入 ${preview.pairs.size} 条术语，跳过 ${preview.invalidLines.size} 行。"; page = 0
        }) { Text(uiText(com.tools123.epubreader.R.string.ui_merge_and_import)) } }, dismissButton = { TextButton(onClick = { imported = null }) { Text(uiText(com.tools123.epubreader.R.string.action_cancel)) } })
    }
    if (showHelp) AlertDialog(onDismissRequest = { showHelp = false }, title = { Text(uiText(com.tools123.epubreader.R.string.ui_glossary_file_format)) }, text = {
        Text("支持 UTF-8 编码的 TXT、CSV、TSV，最大 2 MB、10,000 条。每行一对术语。\n\nTXT：\nLindon = 林登\nSacred Valley = 圣谷\n\nCSV（两列，可含表头）：\nsource,target\nLindon,林登\n\nTSV：原词与译词之间用制表符分隔。CSV 中含逗号的字段请用双引号包围。不支持字段内换行。\n\n空行和 # 开头的行会跳过。同名原词不区分大小写，导入时以新译词覆盖。翻译每次最多使用 24 条、1,200 字符的相关术语。")
    }, confirmButton = { TextButton(onClick = { showHelp = false }) { Text(uiText(com.tools123.epubreader.R.string.ui_got_it)) } })
}
