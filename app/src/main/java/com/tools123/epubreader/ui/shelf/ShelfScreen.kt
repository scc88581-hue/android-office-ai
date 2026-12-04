package com.tools123.epubreader.ui.shelf

import com.tools123.epubreader.data.repo.ReadingSourceKind
import com.tools123.epubreader.ui.i18n.uiText

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tools123.epubreader.R
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.db.withoutFoldedAiVersions
import com.tools123.epubreader.data.document.BookFormat
import com.tools123.epubreader.data.document.BookFormats
import com.tools123.epubreader.data.library.MediaIndex
import com.tools123.epubreader.data.pdf.ImagePdfPage
import com.tools123.epubreader.data.repo.BookTask
import com.tools123.epubreader.data.repo.Conversion
import com.tools123.epubreader.data.repo.TranslationExporter
import com.tools123.epubreader.ui.Routes
import com.tools123.epubreader.ui.design.Tools123ActionRow
import com.tools123.epubreader.ui.design.Tools123BackBar
import com.tools123.epubreader.ui.design.Tools123Button
import com.tools123.epubreader.ui.design.Tools123Caption
import com.tools123.epubreader.ui.design.Tools123CommandBar
import com.tools123.epubreader.ui.design.Tools123Dialog
import com.tools123.epubreader.ui.design.Tools123Divider
import com.tools123.epubreader.ui.design.Tools123EmptyState
import com.tools123.epubreader.ui.design.Tools123Fab
import com.tools123.epubreader.ui.design.Tools123Field
import com.tools123.epubreader.ui.design.Tools123IconAction
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Menu
import com.tools123.epubreader.ui.design.Tools123MenuDivider
import com.tools123.epubreader.ui.design.Tools123MenuRow
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123Plate
import com.tools123.epubreader.ui.design.Tools123ProgressBar
import com.tools123.epubreader.ui.design.Tools123PullToRefresh
import com.tools123.epubreader.ui.design.Tools123Radio
import com.tools123.epubreader.ui.design.Tools123Row
import com.tools123.epubreader.ui.design.Tools123RowAction
import com.tools123.epubreader.ui.design.Tools123Sheet
import com.tools123.epubreader.ui.design.Tools123SheetHeader
import com.tools123.epubreader.ui.design.Tools123SettingsRow
import com.tools123.epubreader.ui.design.Tools123Strip
import com.tools123.epubreader.ui.design.Tools123StripItem
import com.tools123.epubreader.ui.design.Tools123TextButton
import com.tools123.epubreader.ui.design.Tools123ToastHost
import com.tools123.epubreader.ui.design.Tools123TopBar
import com.tools123.epubreader.ui.design.tools123Clickable
import com.tools123.epubreader.ui.design.tools123Press
import com.tools123.epubreader.ui.design.designMetrics
import com.tools123.epubreader.ui.design.designRadius
import com.tools123.epubreader.ui.design.rememberTools123ToastState
import com.tools123.epubreader.ui.theme.toolPlateColor
import com.tools123.epubreader.ui.tools.ImagePdfComposer
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private const val CUSTOM_LANGUAGE = "__custom__"

/**
 * Whether the Files page chrome is showing: its header row, the quick tools row, and, because the
 * app's bottom bar belongs to the root Scaffold, the nav bar and mini player too. The file list
 * writes it while it scrolls, AppNav reads it, and nothing persists it.
 */
class ShelfChrome {
    var visible by mutableStateOf(true)
}

private const val STORE_URL = "https://play.google.com/store/apps/details?id=com.tools123.epubreader"
private const val CHANGELOG_URL_ZH = "https://www.nibfox.com/zh/changelog.html"
private const val CHANGELOG_URL_EN = "https://www.nibfox.com/changelog.html"

/** Opens Google Play, falling back to the web listing when no Play Store is installed. */
private fun openStoreListing(context: android.content.Context) {
    val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${context.packageName}"))
        .setPackage("com.android.vending")
    if (runCatching { context.startActivity(market) }.isSuccess) return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(STORE_URL))) }
}

/** Opens the server-hosted changelog in the user's language. */
private fun openChangelog(context: android.content.Context) {
    val language = context.resources.configuration.locales[0].language
    val url = if (language == "zh") CHANGELOG_URL_ZH else CHANGELOG_URL_EN
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

@Composable
fun ShelfScreen(
    onOpenBook: (String) -> Unit,
    onOpenStats: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTasks: () -> Unit,
    onOpenTool: (String) -> Unit,
    chrome: ShelfChrome,
    vm: ShelfViewModel,
) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    // The page's own toast plate replaces the platform toast, which arrives in whatever font and
    // radius the ROM happens to use and could never be made to match the rest of the chrome.
    val toast = rememberTools123ToastState()
    var pendingDelete by remember { mutableStateOf<List<String>?>(null) }
    var sheet by remember { mutableStateOf<ShelfSheet?>(null) }
    var showStopScan by remember { mutableStateOf(false) }
    LaunchedEffect(state.scanning) {
        showStopScan = false
        if (state.scanning) {
            kotlinx.coroutines.delay(1_500)
            showStopScan = true
        }
    }
    var sortMenu by remember { mutableStateOf(false) }
    var conversionFile by remember { mutableStateOf<Pair<java.io.File,String>?>(null) }
    var aiFile by remember { mutableStateOf<java.io.File?>(null) }
    var imageDraft by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasFileAccess by remember { mutableStateOf(Environment.isExternalStorageManager()) }
    var browseRevision by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(0) }
    fun refreshFromDisk(fromPull: Boolean) {
        if (fromPull) browseRevision++
        vm.scanLibrary(userRequested = fromPull)
    }
    LaunchedEffect(state.toast) {
        val text = state.toast ?: return@LaunchedEffect
        toast.show(text)
        vm.consumeToast()
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) vm.openPickedFile(uri, onOpen = onOpenBook) }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> if (!uris.isNullOrEmpty()) imageDraft = uris }

    val saveTranslation = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(TranslationExporter.MIME_TYPE)
    ) { uri -> vm.finishExport(uri) }

    val saveOutgoing = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(state.outgoingMime ?: "application/octet-stream")
    ) { uri -> vm.finishOutgoing(uri) }

    LaunchedEffect(state.outgoingName) {
        state.outgoingName?.let(saveOutgoing::launch)
    }

    LaunchedEffect(state.exportFileName) {
        state.exportFileName?.let(saveTranslation::launch)
    }

    val shelfPrefs = remember { context.getSharedPreferences("shelf_ui", android.content.Context.MODE_PRIVATE) }
    val filters = listOf(ShelfFilter.RECENT, ShelfFilter.ALL, ShelfFilter.FAVORITES)
    var favorites by remember { mutableStateOf(shelfPrefs.getStringSet("favorites", emptySet())!!.toSet()) }
    fun toggleFavorite(id: String) {
        favorites = if (id in favorites) favorites - id else favorites + id
        shelfPrefs.edit().putStringSet("favorites", favorites).apply()
    }
    val initialFilter = remember { filters.indexOfFirst { it.name == shelfPrefs.getString("home_tab_v2", "RECENT") }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = initialFilter) { filters.size }
    LaunchedEffect(state.archive?.token) {
        if (state.archive != null) pager.scrollToPage(filters.indexOf(ShelfFilter.ALL).coerceAtLeast(0))
    }
    var searchActive by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var searchText by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    var allCategory by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<FileCategory?>(null) }
    var recentCategory by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<FileCategory?>(null) }
    var folderCategory by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<FileCategory?>(null) }
    var favoriteCategory by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<FileCategory?>(null) }
    var recentFolder by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val category = when (pager.currentPage) {
        1 -> folderCategory
        2 -> favoriteCategory
        else -> if (recentFolder) recentCategory else allCategory
    }
    fun setCategory(value: FileCategory?) {
        when (pager.currentPage) {
            1 -> folderCategory = value
            2 -> favoriteCategory = value
            else -> if (recentFolder) recentCategory = value else allCategory = value
        }
    }
    // Refresh the time window while visible and immediately on returning to this screen.
    var recentNow by remember { mutableStateOf(System.currentTimeMillis()) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                recentNow = System.currentTimeMillis()
                val granted = Environment.isExternalStorageManager()
                if (hasFileAccess != granted) {
                    hasFileAccess = granted
                    browseRevision++
                    if (granted) vm.rescanAfterFileAccess()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(state.books) {
        while (true) {
            recentNow = System.currentTimeMillis()
            kotlinx.coroutines.delay(30_000)
        }
    }
    var recentImage by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    recentImage?.let { FolderImageViewer(java.io.File(it)) { recentImage = null } }
    val recentReading = remember(state.books, state.recentSources, state.lastClosedBookId) {
        com.tools123.epubreader.data.repo.recentReading(state.books, state.recentSources, state.lastClosedBookId)
    }
    val recentCandidates = remember(state.books, state.translationLanguages) {
        ShelfFiles.visible(state.books, ShelfFilter.RECENT,
            hiddenLanguages = state.translationLanguages)
    }
    val recentRows = remember(recentCandidates, recentNow) { ShelfFiles.recentlyAdded(recentCandidates, recentNow) }
    // Match the category destination's scope without statting files or rescanning storage.
    val categoryCounts = remember(state.books, state.translationLanguages, recentFolder, recentNow) {
        val books = state.books.withoutFoldedAiVersions().filter { book ->
            !ShelfFiles.isTranslationExport(book.title, state.translationLanguages) &&
                (!recentFolder || (book.addedAt > 0L && book.addedAt <= recentNow &&
                    book.addedAt > recentNow - 24 * 60 * 60 * 1000L))
        }
        FileCategory.entries.associateWith { category ->
            books.count { ShelfFiles.matches(it.documentFormat, category.filter) }
        }
    }

    val intendedEngine = if (searchActive) null else if (category != null) {
        com.tools123.epubreader.ui.reader.CraftEngine.forFormat(category.format)
    } else if (pager.currentPage == 0 && recentFolder) recentEngine(recentRows) else null
    androidx.activity.compose.BackHandler(state.selectMode || category != null || (pager.currentPage == 0 && (recentFolder || searchActive))) {
        if (state.selectMode) { vm.exitSelectMode(); return@BackHandler }
        searchActive = false; searchText = ""; focusManager.clearFocus()
        if (category != null) setCategory(null) else recentFolder = false
        vm.exitSelectMode()
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { page ->
            shelfPrefs.edit().putString("home_tab_v2", filters[page].name).apply()
            if (filters[page] == ShelfFilter.ALL) vm.exitSelectMode()
        }
    }
    LaunchedEffect(Unit) { chrome.visible = true }
    val scope = rememberCoroutineScope()

    // A sheet, a dialog or select mode covers the list, so the chrome comes back for as long as
    // anything is on top of the list and only the list can park it again once that cover is gone.
    val chromeCovered = state.selectMode || sheet != null || pendingDelete != null ||
        imageDraft.isNotEmpty() || state.renameTarget != null || state.languagePrompt != null ||
        state.backgroundBookId != null || state.message != null || state.error != null
    LaunchedEffect(chromeCovered) { if (chromeCovered) chrome.visible = true }
    // The quick tools stand down for the same reason the add button does: an import or a job owns the page.

    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val largeType = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f
    val inlineShelfHeader = !largeType && landscape && chrome.visible && !state.selectMode
    val shelfActions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        if (!state.selectMode) {
            var marksMenu by remember { mutableStateOf(false) }
            Box {
                Tools123IconAction(Tools123Icons.bookmark, stringResource(R.string.nav_bookmarks_notes), onClick = { marksMenu = true })
                Tools123Menu(expanded = marksMenu, onDismiss = { marksMenu = false }) {
                    Tools123MenuRow(icon = Tools123Icons.bookmark, label = stringResource(R.string.nav_bookmarks), onClick = { marksMenu = false; onOpenTool("marks_home") })
                    Tools123MenuRow(icon = Tools123Icons.pencil, label = stringResource(R.string.nav_notes), onClick = { marksMenu = false; onOpenTool("notes_home") })
                }
            }
            TaskListEntry(
                tasks = ShelfFiles.liveTasks(state.bookTasks.values, state.books),
                onClick = onOpenTasks,
            )
            Tools123IconAction(
                icon = Tools123Icons.star,
                description = stringResource(R.string.shelf_open_store),
                onClick = { openStoreListing(context) },
            )
            Tools123IconAction(
                icon = Tools123Icons.history,
                description = stringResource(R.string.shelf_changelog),
                onClick = { openChangelog(context) },
            )
            Tools123IconAction(
                icon = Tools123Icons.sort,
                description = stringResource(R.string.shelf_sort),
                onClick = { sortMenu = true },
            )
            Tools123Menu(expanded = sortMenu, onDismiss = { sortMenu = false }) {
                Tools123MenuDivider()
                ShelfSort.entries.forEach { order ->
                    Tools123MenuRow(
                        icon = when (order) {
                            ShelfSort.MODIFIED_ASC, ShelfSort.SIZE_ASC, ShelfSort.NAME -> R.drawable.ic_sort_ascending
                            else -> Tools123Icons.sort
                        },
                        label = stringResource(order.labelRes),
                        checked = state.sort == order,
                        onClick = { vm.setSort(order); sortMenu = false },
                    )
                }
            }
            Tools123IconAction(
                icon = Tools123Icons.gear,
                description = stringResource(R.string.nav_settings),
                onClick = onOpenSettings,
            )
        } else {
            Tools123IconAction(
                icon = Tools123Icons.selectAll,
                description = stringResource(R.string.shelf_select_all),
                onClick = {
                    val shown = ShelfFiles.visible(
                        state.books,
                        filters[pager.currentPage],
                        state.sort,
                        state.translationLanguages,
                    )
                    val scoped = if (pager.currentPage == 0 && recentFolder) ShelfFiles.recentlyAdded(shown, recentNow) else shown
                    vm.selectAll(ShelfFiles.filterRows(scoped, category?.filter).filter {
                        (pager.currentPage != 2 || it.id in favorites) && (!searchActive || it.title.contains(searchText, true))
                    }.map { it.id })
                },
            )
        }
    }
    val shelfTabs: @Composable () -> Unit = {
        val tabs: @Composable (Modifier) -> Unit = { slot ->
        Tools123Strip(
            items = listOf(Tools123StripItem(uiText(com.tools123.epubreader.R.string.ui_all_files_b4632e)), Tools123StripItem(uiText(com.tools123.epubreader.R.string.ui_folders)), Tools123StripItem(uiText(com.tools123.epubreader.R.string.ui_favorites))),
            modifier = slot,
            equalWidth = true,
            // The row's rule is drawn once below tabs *and* search; the strip's own rule would
            // stop at the strip's edge and read as a broken line next to the search field.
            divider = false,
            selectedIndex = if (searchActive) -1 else pager.currentPage,
            onSelect = { index ->
                if (index == 0) { recentFolder = false; allCategory = null }
                searchActive = false; searchText = ""; focusManager.clearFocus()
                if (pager.currentPage != index) {
                    scope.launch { pager.animateScrollToPage(index) }
                }
            },
        )
        }
        val search: @Composable (Modifier) -> Unit = { slot ->
            var fieldFocused by remember { mutableStateOf(false) }
            androidx.compose.foundation.text.BasicTextField(
                value = searchText, onValueChange = { searchText = it }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { focusManager.clearFocus() }),
                // 6dp in on the tab side, 16dp gutter on the screen edge: the field's outer edge
                // then lines up with the 16dp margins every section below the row uses.
                modifier = slot.padding(start = 6.dp, end = 16.dp).heightIn(min = 48.dp)
                    .focusRequester(searchFocus).onFocusChanged { focus ->
                        fieldFocused = focus.isFocused
                        if (focus.isFocused) {
                            searchActive = true; allCategory = null; recentFolder = false; vm.exitSelectMode()
                            scope.launch { pager.scrollToPage(0) }
                        }
                    },
                decorationBox = { input ->
                    val chip = designRadius().pill
                    Row(
                        Modifier.fillMaxWidth().wrapContentHeight(Alignment.CenterVertically)
                            .clip(chip)
                            .border(
                                width = if (fieldFocused) 1.5.dp else 1.dp,
                                color = if (fieldFocused) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                shape = chip,
                            )
                            .clickable { searchFocus.requestFocus() }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(Tools123Icons.search),
                            contentDescription = uiText(com.tools123.epubreader.R.string.ui_search_added_files),
                            modifier = Modifier.size(18.dp),
                            tint = if (fieldFocused) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f), propagateMinConstraints = true) {
                            if (searchText.isEmpty()) Text(
                                uiText(com.tools123.epubreader.R.string.tools_pick_search),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            input()
                        }
                        if (searchText.isNotEmpty()) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                painter = painterResource(Tools123Icons.close),
                                contentDescription = uiText(com.tools123.epubreader.R.string.action_cancel),
                                modifier = Modifier.size(18.dp).clickable {
                                    searchText = ""
                                    searchFocus.requestFocus()
                                },
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )
        }
        if (largeType) Column {
            tabs(Modifier.fillMaxWidth()); search(Modifier.fillMaxWidth())
            Tools123Divider()
        }
        else Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                tabs(Modifier.weight(3f)); search(Modifier.weight(1.4f))
            }
            // One continuous hairline under tabs and search alike — the strip's own rule used to
            // stop where the search field began.
            Tools123Divider()
        }
    }

    Tools123Page(
        maxContentWidth = 1200.dp,
        topBar = {
            AnimatedVisibility(
                visible = chrome.visible,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                if (inlineShelfHeader) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { shelfTabs() }
                        shelfActions()
                    }
                } else Tools123TopBar(
                    title = if (state.selectMode) {
                        stringResource(R.string.shelf_selected_count, state.selected.size)
                    } else {
                        stringResource(R.string.shelf_title)
                    },
                    leadingContent = {
                        if (state.selectMode) {
                            Tools123IconAction(
                                icon = Tools123Icons.close,
                                description = stringResource(R.string.shelf_exit_select),
                                onClick = vm::exitSelectMode,
                            )
                        }
                    },
                    actionContent = shelfActions,
                )
            }
        },
        bottomBar = {
            if (state.scanning && showStopScan) {
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.home_scan_running), Modifier.weight(1f).padding(horizontal = 10.dp),
                        style = MaterialTheme.typography.bodyMedium)
                    androidx.compose.material3.TextButton(onClick = vm::stopScan) {
                        Icon(painterResource(Tools123Icons.stop), null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.ui_stop_scan))
                    }
                }
            }
            if (state.selectMode) {
                val selected = state.selected
                Tools123CommandBar {
                    Tools123Button(
                        label = stringResource(R.string.shelf_delete_selected, selected.size),
                        onClick = { pendingDelete = ShelfMapping.deletable(state) },
                        icon = Tools123Icons.trash,
                        enabled = selected.isNotEmpty(),
                        fill = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                        height = 40.dp,
                    )
                    Spacer(Modifier.width(4.dp))
                    Tools123TextButton(
                        label = stringResource(R.string.action_cancel),
                        onClick = vm::exitSelectMode,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        floatingAction = {
            val canImport = state.importing == null && state.job == null && !state.selectMode
            Box(Modifier.fillMaxSize()) {
            FileTypeMenu(
                enabled = canImport,
                onImport = { picker.launch(BookFormats.PICKER_MIME_TYPES.toTypedArray()) },
                onCreate = { format -> vm.createDocument(format, onOpen = onOpenBook) },
            )
            }
        },
        overlay = { Tools123ToastHost(toast) },
    ) {
        Box(Modifier.fillMaxSize()) {
            com.tools123.epubreader.ui.reader.CraftPrewarm(intendedEngine, allFiles = pager.currentPage == 0 && !searchActive && !recentFolder && category == null)
            Tools123PullToRefresh(isRefreshing = state.scanning, onRefresh = { refreshFromDisk(fromPull = true) },
                modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                if (!inlineShelfHeader) shelfTabs()
                state.retryName?.let { name -> Tools123ActionRow(Tools123Icons.download, stringResource(R.string.save_result_again, name), onClick = vm::retrySave) }
                if (pager.currentPage == 0 && category == null && !searchActive && recentFolder) {
                    Tools123ActionRow(Tools123Icons.chevronLeft, uiText(R.string.shelf_recent_path), onClick = {
                        recentFolder = false
                        vm.exitSelectMode()
                    })
                }
                if (pager.currentPage == 0 && category == null && !searchActive && recentFolder && !state.selectMode) {
                    // Forward vertical drags that start on the fixed category grid to pull-to-refresh.
                    Box(Modifier.scrollable(rememberScrollableState { 0f }, Orientation.Vertical)) {
                        FileCategoryGrid(category, categoryCounts) { selected ->
                            setCategory(selected); focusManager.clearFocus(); vm.exitSelectMode()
                        }
                    }
                }
                if (category != null && pager.currentPage != 0) Tools123ActionRow(Tools123Icons.close, uiText(com.tools123.epubreader.R.string.shelf_clear_category, category.label), onClick = {
                    setCategory(null); vm.exitSelectMode()
                })
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                    if (filters[page] == ShelfFilter.ALL) {
                        FileTreePanel(refreshRevision = browseRevision, sort = state.sort, filter = folderCategory?.filter, active = pager.currentPage == page,
                            archive = state.archive, onCloseArchive = vm::closeArchive,
                            onImageOpened = vm::rememberFile,
                            onOpen = { file -> vm.openDeviceFile(file, onOpenBook) },
                            onAi = { file -> aiFile = file },onConvert={file->conversionFile=file to file.name})
                        return@HorizontalPager
                    }
                    if (page == 0 && !searchActive && !recentFolder && allCategory == null) {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            if (state.books.isEmpty() && recentReading.isEmpty() && !state.loading && state.importing == null)
                                Tools123ActionRow(Tools123Icons.folder, stringResource(R.string.home_pick_file),
                                    onClick = { picker.launch(BookFormats.PICKER_MIME_TYPES.toTypedArray()) })
                            if (recentReading.isNotEmpty()) Text(stringResource(R.string.recent_reading_title),
                                Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.titleSmall)
                            recentReading.forEach { source ->
                                // The recently-read rows are files, so they carry the same type badge
                                // as the library list below — not a generic disclosure arrow. A book
                                // source points at its id, a device source at its path.
                                val sourceFormat: BookFormat? = when (source.kind) {
                                    ReadingSourceKind.BOOK -> state.books.firstOrNull { it.id == source.target }?.documentFormat
                                    ReadingSourceKind.FILE, ReadingSourceKind.ARCHIVE ->
                                        BookFormats.fromFileName(source.target)
                                            ?: BookFormats.fromFileName(source.title)
                                }
                                Tools123ActionRow(
                                    label = source.title,
                                    leading = {
                                        when (source.kind) {
                                            ReadingSourceKind.ARCHIVE -> Icon(
                                                painterResource(Tools123Icons.compress), contentDescription = null,
                                                modifier = Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                            else -> FileTypeIcon(sourceFormat, Modifier.size(26.dp))
                                        }
                                    },
                                    onClick = {
                                        when (source.kind) {
                                            ReadingSourceKind.BOOK -> onOpenBook(source.target)
                                            ReadingSourceKind.ARCHIVE -> vm.reopenArchive(source)
                                            ReadingSourceKind.FILE -> {
                                                val file = java.io.File(source.target)
                                                if (file.isFile && com.tools123.epubreader.data.library.DeviceFileWalk.isImage(file.name)) {
                                                    vm.rememberFile(file)
                                                    recentImage = file.path
                                                } else vm.openDeviceFile(file, onOpenBook)
                                            }
                                        }
                                    },
                                )
                            }
                            Tools123Row(
                                title = uiText(com.tools123.epubreader.R.string.ui_recently_added),
                                meta = uiText(com.tools123.epubreader.R.string.ui_last_24_hours),
                                leading = { Icon(painterResource(Tools123Icons.folder), contentDescription = null,
                                    modifier = Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary) },
                                trailing = { Text("+${recentRows.size}", color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, end = 12.dp)) },
                                onClick = { recentFolder = true; recentCategory = null; vm.exitSelectMode() },
                                // Section rule, not a row rule: it runs the full width so it reads as
                                // the line between the recent sections and the type grid below.
                                dividerStart = 0.dp,
                            )
                            if (!state.selectMode) FileCategoryGrid(category, categoryCounts) { selected ->
                                setCategory(selected); focusManager.clearFocus(); vm.exitSelectMode()
                            }
                            if (!hasFileAccess && !state.selectMode) {
                                Column(
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(stringResource(R.string.home_file_access_hint),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    androidx.compose.material3.Button(
                                        onClick = { com.tools123.epubreader.ui.tools.openAllFilesAccess(context) },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                        shape = designRadius().pill,
                                    ) {
                                        Icon(painterResource(Tools123Icons.folder), null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.file_allow_access))
                                    }
                                }
                            }
                            Spacer(Modifier.height(72.dp))
                        }
                        return@HorizontalPager
                    }
                    val allRows by androidx.compose.runtime.produceState<List<LibraryEntry>>(emptyList(), state.books, filters[page], category, recentFolder, state.sort, state.translationLanguages) {
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            ShelfFiles.visible(state.books, filters[page], state.sort, state.translationLanguages)
                        }
                    }
                    val scopedRows = when (filters[page]) {
                        ShelfFilter.RECENT -> if (recentFolder) ShelfFiles.recentlyAdded(allRows, recentNow) else allRows
                        ShelfFilter.FAVORITES -> allRows.filter { it.id in favorites }
                        else -> allRows
                    }
                    val pageCategory = if (page == 0) { if (recentFolder) recentCategory else allCategory } else favoriteCategory
                    val filteredRows = ShelfFiles.filterRows(scopedRows, pageCategory?.filter).let { entries ->
                        if (page == 0 && searchActive) entries.filter { it.title.contains(searchText, true) } else entries
                    }
                    val returnState = rememberFileListReturnState(
                        "$page:${state.sort}:$pageCategory:$recentFolder:$searchActive:$searchText:$browseRevision",
                        filteredRows.map { it.id }, !state.loading,
                    )
                    val rowsById = remember(filteredRows) { filteredRows.associateBy { it.id } }
                    val rows = returnState.keys.mapNotNull(rowsById::get)
                    val listState = returnState.list
                    LaunchedEffect(state.sort) {
                        if (page == pager.currentPage) chrome.visible = true
                    }
                    // Whichever page is showing puts its chrome back once it is back at the top, so a
                    // chrome parked by one page can never stay parked over a page that starts at the top.
                    LaunchedEffect(listState, pager.currentPage) {
                        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
                            .collect { (index, offset) ->
                                if (page == pager.currentPage && index == 0 && offset == 0) chrome.visible = true
                            }
                    }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp),
                        ) {
                            if (rows.isEmpty()) {
                                if (!state.loading) {
                                    item {
                                        if (page == 0 && recentFolder) Tools123EmptyState(
                                            icon = Tools123Icons.folder,
                                            title = if (recentCategory == null) uiText(com.tools123.epubreader.R.string.ui_no_files_added_in_the_last_24_hours) else uiText(com.tools123.epubreader.R.string.shelf_no_recent_type, recentCategory?.label.orEmpty()),
                                            modifier = Modifier.fillParentMaxSize(),
                                        ) else EmptyLibrary(filters[page], Modifier.fillParentMaxSize())
                                    }
                                }
                            } else {
                                items(rows, key = { it.id }) { entry ->
                                    val book = entry.book
                                    FileRow(
                                        entry = entry,
                                        showAddedTime = page == 0 && recentFolder,
                                        selectMode = state.selectMode,
                                        selected = entry.id in state.selected,
                                        task = book?.takeIf { it.documentFormat?.supportsFullTranslation == true }?.let { state.bookTasks[it.id] },
                                        aiVersion = book?.let { state.aiVersions[it.id]?.firstOrNull() },
                                        onTranslate = if (book?.documentFormat?.supportsFullTranslation == true && !state.selectMode) {
                                            { vm.requestTranslate(book.id) }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            when {
                                                state.selectMode -> {
                                                    vm.toggleSelection(entry.id)
                                                }
                                                book != null -> { returnState.capture(); onOpenBook(book.id) }
                                            }
                                        },
                                        onLongClick = { if (!state.selectMode) vm.enterSelectMode(entry.id) },
                                        onMore = {
                                            returnState.capture()
                                            sheet = when {
                                                book != null -> {
                                                    vm.prepareExport(book.id)
                                                    ShelfSheet.BookMenu(book)
                                                }
                                                else -> null
                                            }
                                        },
                                    )
                                }
                            }
                        }
            }
            }
            }
            state.importing?.let { progress ->
                Tools123Plate(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                    fill = MaterialTheme.colorScheme.surfaceContainerHigh,
                    outlined = true,
                    contentPadding = 14.dp,
                ) {
                    Text(
                        text = state.copyBytes?.let { (done, total) ->
                            if (total > 0) stringResource(R.string.copy_progress_known, ShelfFiles.formatBytes(done), ShelfFiles.formatBytes(total))
                            else stringResource(R.string.copy_progress_unknown, ShelfFiles.formatBytes(done))
                        } ?: state.converting?.let { stringResource(conversionLabel(it)) } ?: stringResource(R.string.shelf_importing),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(9.dp))
                    Tools123ProgressBar(progress = state.copyBytes?.takeIf { it.second > 0 }?.let { (bytes, total) -> (bytes.toFloat() / total).coerceIn(0f, 1f) } ?: progress, modifier = Modifier.fillMaxWidth())
                }
            }
            state.job?.let { job ->
                JobCard(modifier = Modifier.align(Alignment.BottomCenter), job = job, onStop = vm::stopJob)
            }
        }
    }

    conversionFile?.let {(file,name)->LocalFileConversion(file,name,onOpenBook) {conversionFile=null} }
    aiFile?.let { file -> androidx.compose.runtime.key(file.absolutePath) {
        FileAssistantDialog(file = file, onDismiss = { aiFile = null })
    } }
    pendingDelete?.let { ids ->
        val single = ids.singleOrNull()
        val title = single?.let { id -> state.books.firstOrNull { it.id == id }?.title }.orEmpty()
        // Deleting a source asks what happens to its AI version; keeping it is the default so a
        // delete never silently throws the rebuilt document away.
        val aiCopies = ids.flatMap { state.aiVersions[it].orEmpty() }.distinctBy { it.id }
        if (aiCopies.isNotEmpty()) {
            Tools123Dialog(
                onDismiss = { pendingDelete = null },
                title = stringResource(R.string.shelf_delete_ai_title),
                message = stringResource(R.string.shelf_delete_ai_message, aiCopies.size),
                confirmLabel = stringResource(R.string.shelf_delete_ai_all),
                onConfirm = {
                    val all = ids + aiCopies.map { it.id }
                    pendingDelete = null
                    vm.delete(all)
                },
                dismissLabel = stringResource(R.string.shelf_delete_ai_keep),
                onDialogDismiss = {
                    pendingDelete = null
                    vm.delete(ids)
                },
                destructive = true,
            )
        } else {
            Tools123Dialog(
                onDismiss = { pendingDelete = null },
                title = if (single != null) {
                    stringResource(R.string.shelf_delete_title)
                } else {
                    stringResource(R.string.shelf_delete_many_title, ids.size)
                },
                message = if (single != null) {
                    stringResource(R.string.shelf_delete_message, title)
                } else {
                    stringResource(R.string.shelf_delete_many_message, ids.size)
                },
                confirmLabel = stringResource(R.string.action_delete),
                onConfirm = {
                    pendingDelete = null
                    vm.delete(ids)
                },
                dismissLabel = stringResource(R.string.action_cancel),
                onDialogDismiss = { pendingDelete = null },
                destructive = true,
            )
        }
    }

    state.renameTarget?.let { book ->
        var draft by remember(book.id) { mutableStateOf(book.title) }
        Tools123Dialog(
            onDismiss = vm::closeRename,
            title = stringResource(R.string.shelf_rename_title),
            confirmLabel = stringResource(R.string.action_save),
            onConfirm = { vm.rename(book.id, draft) },
            confirmEnabled = draft.isNotBlank(),
            dismissLabel = stringResource(R.string.action_cancel),
            onDialogDismiss = vm::closeRename,
            content = {
                Tools123Field(
                    value = draft,
                    onValueChange = { draft = it },
                    label = stringResource(R.string.shelf_rename_label),
                    singleLine = true,
                    imeAction = ImeAction.Done,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }

    BookTranslationDialogs(vm)

    state.message?.let { message ->
        Tools123Dialog(
            onDismiss = vm::consumeMessage,
            title = message,
            confirmLabel = stringResource(R.string.action_ok),
            onConfirm = vm::consumeMessage,
        )
    }

    state.error?.let { message ->
        Tools123Dialog(
            onDismiss = vm::consumeError,
            title = stringResource(R.string.shelf_error_title),
            message = message,
            confirmLabel = stringResource(R.string.action_ok),
            onConfirm = vm::consumeError,
        )
    }

    if (imageDraft.isNotEmpty()) {
        Dialog(
            onDismissRequest = { if (state.importing == null) imageDraft = emptyList() },
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
        ) {
            ImagePdfComposer(
                pages = imageDraft.map { ImagePdfPage.Content(it) },
                suggestedName = stringResource(R.string.tools_image_pdf_default_name),
                busy = state.importing != null,
                onDismiss = { imageDraft = emptyList() },
                onConfirm = { pages, name, directory ->
                    imageDraft = emptyList()
                    vm.composeImages(pages, name, directory)
                },
            )
        }
    }

    sheet?.let { current ->
        Tools123Sheet(onDismiss = { sheet = null }) {
            when (current) {
                ShelfSheet.Add -> {
                    Tools123SheetHeader(stringResource(R.string.shelf_add))
                    Tools123ActionRow(Tools123Icons.importFile, stringResource(R.string.shelf_add_import)) {
                        sheet = null
                        picker.launch(BookFormats.PICKER_MIME_TYPES.toTypedArray())
                    }
                    Tools123ActionRow(Tools123Icons.images, stringResource(R.string.shelf_add_images_pdf)) {
                        sheet = null
                        imagePicker.launch(arrayOf("image/*"))
                    }
                }
                is ShelfSheet.Details -> {
                    val source = remember(current.book) {
                        com.tools123.epubreader.data.library.DocumentTrash.get(context).origin(current.book)?.takeIf { it.isFile }
                    }
                    val file = source ?: java.io.File(current.book.filePath)
                    val displayName = source?.name ?: current.book.shareFileName(file)
                    val available = remember(file) { file.isFile }
                    FileDetailsContent(displayName, file.absolutePath, file.lastModified(),
                        if (available) file.length() else null, onDismiss = { sheet = null })
                }
                is ShelfSheet.BookMenu -> {
                    val book = current.book
                    val exportReady = state.exportReady[book.id] == true
                    val actions = mutableListOf<ShelfFileAction>()
                    fun action(@DrawableRes icon: Int, label: String, destructive: Boolean = false, onClick: () -> Unit) {
                        actions.add(ShelfFileAction(icon, label, destructive, onClick))
                    }
                    action(Tools123Icons.pin, if (book.id in favorites) uiText(com.tools123.epubreader.R.string.ui_remove_from_favorites) else uiText(com.tools123.epubreader.R.string.ui_add_to_favorites)) { toggleFavorite(book.id); sheet = null }
                    if (java.io.File(book.filePath).extension.lowercase() in com.tools123.epubreader.data.library.FileAiContent.textExtensions + setOf("docx", "xlsx", "pptx", "html"))
                        action(Tools123Icons.translate, uiText(com.tools123.epubreader.R.string.file_ai_actions)) { aiFile = java.io.File(book.filePath); sheet = null }
                    action(Tools123Icons.bookFill, stringResource(R.string.shelf_menu_open)) {
                        sheet = null
                        onOpenBook(book.id)
                    }
                    val aiCopies = state.aiVersions[book.id].orEmpty()
                    if (aiCopies.isNotEmpty()) action(
                        Tools123Icons.bookFill,
                        stringResource(R.string.shelf_menu_open_ai),
                    ) {
                        sheet = null
                        onOpenBook(aiCopies.first().id)
                    }
                    if (book.documentFormat?.supportsFullTranslation == true) action(
                        Tools123Icons.translate, stringResource(R.string.shelf_menu_translate_all),
                    ) {
                        sheet = null
                        vm.requestTranslate(book.id)
                    }
                    if (exportReady) action(
                        Tools123Icons.download,
                        stringResource(R.string.shelf_menu_export_translation),
                    ) {
                        sheet = null
                        vm.openLanguagePrompt(book.id, LanguagePurpose.EXPORT)
                    }
                    if(com.tools123.epubreader.data.library.ChatFileOperation.entries.any {it.supports(book.filePath)}) action(Tools123Icons.download,stringResource(R.string.batch_convert_menu)) {
                        val source=java.io.File(book.filePath)
                        conversionFile=source to (book.title.removeSuffix("."+source.extension)+"."+source.extension);sheet=null
                    }
                    action(
                        Tools123Icons.pin,
                        stringResource(if (book.pinned) R.string.shelf_menu_unpin else R.string.shelf_menu_pin),
                    ) {
                        sheet = null
                        vm.togglePin(book.id)
                    }
                    action(Tools123Icons.pencil, stringResource(R.string.shelf_menu_rename)) {
                        sheet = null
                        vm.openRename(book)
                    }
                    action(Tools123Icons.info, stringResource(R.string.ui_details)) {
                        sheet = ShelfSheet.Details(book)
                    }
                    action(Tools123Icons.share, stringResource(R.string.label_share_file)) {
                        sheet = null
                        try {
                            val file = java.io.File(book.filePath)
                            require(file.isFile)
                            val displayName = book.shareFileName(file)
                            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file, displayName)
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = context.contentResolver.getType(uri) ?: "application/octet-stream"
                                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                clipData = android.content.ClipData.newRawUri(file.name, uri)
                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(android.content.Intent.createChooser(send, context.getString(R.string.label_share_file)))
                        } catch (e: Exception) {
                            android.util.Log.w("Shelf", "Could not share file", e)
                            android.widget.Toast.makeText(context, R.string.label_could_not_share_this_file, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    if (aiCopies.isNotEmpty()) action(
                        Tools123Icons.trash,
                        stringResource(
                            if (aiCopies.size == 1) R.string.shelf_menu_delete_ai
                            else R.string.shelf_menu_delete_ai_many,
                            aiCopies.size,
                        ),
                        destructive = true,
                    ) {
                        sheet = null
                        pendingDelete = aiCopies.map { it.id }
                    }
                    action(
                        Tools123Icons.trash,
                        stringResource(R.string.action_delete),
                        destructive = true,
                    ) {
                        sheet = null
                        pendingDelete = listOf(book.id)
                    }
                    ShelfFileActionGrid(actions)
                }

            }
        }
    }
}

private fun BookEntity.shareFileName(file: java.io.File): String =
    title.substringAfterLast('/').substringAfterLast('\\').ifBlank { file.name }.let { title ->
        if (file.extension.isEmpty() || title.endsWith(".${file.extension}", ignoreCase = true)) title else "$title.${file.extension}"
    }

private sealed class ShelfSheet {
    data class Details(val book: BookEntity) : ShelfSheet()
    data object Add : ShelfSheet()
    data class BookMenu(val book: BookEntity) : ShelfSheet()
}

private fun conversionLabel(kind: Conversion): Int = when (kind) {
    Conversion.WORD_TO_PDF -> R.string.shelf_convert_word_pdf
    Conversion.PDF_TO_WORD -> R.string.shelf_convert_pdf_word
    Conversion.PDF_TO_IMAGES -> R.string.shelf_convert_pdf_images
    Conversion.PDF_TO_LONG_IMAGE -> R.string.shelf_convert_pdf_long
}

private fun filterLabel(filter: ShelfFilter): Int = when (filter) {
    ShelfFilter.RECENT -> R.string.shelf_recent
    ShelfFilter.FAVORITES -> R.string.shelf_favorites
    ShelfFilter.ALL -> R.string.shelf_filter_all
    ShelfFilter.EPUB -> R.string.shelf_filter_epub
    ShelfFilter.HTML -> R.string.shelf_filter_html
    ShelfFilter.TXT -> R.string.shelf_filter_txt
    ShelfFilter.MARKDOWN -> R.string.shelf_filter_markdown
    ShelfFilter.PDF -> R.string.shelf_filter_pdf
    ShelfFilter.WORD -> R.string.shelf_filter_word
    ShelfFilter.EXCEL -> R.string.shelf_filter_excel
    ShelfFilter.PPT -> R.string.shelf_filter_ppt
}

@Composable
private fun FileRow(
    entry: LibraryEntry,
    selectMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    task: BookTask? = null,
    aiVersion: BookEntity? = null,
    onTranslate: (() -> Unit)? = null,
    showMore: Boolean = true,
    showAddedTime: Boolean = false,
    divider: Boolean = true,
) {
    // A run in progress owns the right-hand slot, so the translate button steps aside for its ring.
    val showTranslate = false // File actions live in the overflow menu.
    Tools123Row(
        title = entry.title,
        meta = fileSubtitle(entry, showAddedTime),
        // A file-type badge rather than the book's cover: a cover means decoding a bitmap for every
        // row that scrolls into view, which is what makes a long list stutter. The badge is drawn from
        // a parsed SVG or a Canvas, so a row costs the same whatever the library holds.
        leading = {
            FileTypeIcon(
                format = entry.book?.documentFormat,
                modifier = Modifier.size(44.dp),
            )
        },
        selection = if (selectMode) selected to { onClick() } else null,
        actions = if (showTranslate) {
            listOf(
                Tools123RowAction(
                    icon = Tools123Icons.translate,
                    label = stringResource(R.string.shelf_menu_translate_all),
                    onClick = onTranslate!!,
                    tint = if (entry.book?.documentFormat?.supportsFullTranslation == true)
                        MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                ),
            )
        } else {
            emptyList()
        },
        onClick = onClick,
        onLongClick = onLongClick,
        divider = divider,
        trailing = {
            if (!selectMode) {
                if (aiVersion != null) {
                    Tools123Plate(
                        fill = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        modifier = Modifier.padding(end = 6.dp),
                        contentPadding = 5.dp,
                    ) {
                        Text(
                            text = "AI",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (entry.book?.pinned == true) {
                    Icon(
                        painterResource(Tools123Icons.pin),
                        contentDescription = stringResource(R.string.shelf_pinned_badge),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(13.dp).padding(end = 6.dp),
                    )
                }
                // Once a book has been translated here the row carries the state of that run: a ring that
                // fills up with the percentage and the paragraph counts inside.
                if (task != null) {
                    TaskRingBadge(task = task, modifier = Modifier.padding(end = 2.dp))
                }
                if (showMore) {
                    Tools123IconAction(
                        icon = Tools123Icons.dots,
                        description = stringResource(R.string.reader_more_actions),
                        onClick = onMore,
                    )
                }
            }
        },
    )
}

@Composable
private fun fileSubtitle(entry: LibraryEntry, showAddedTime: Boolean = false): String {
    val time = if (showAddedTime) entry.book?.addedAt ?: entry.at else entry.at
    val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))
    val opened = !showAddedTime && (entry.book?.lastOpenedAt ?: 0) > 0
    val format = entry.book?.filePath?.let { java.io.File(it).extension.uppercase() }
    return listOfNotNull(format?.takeIf { it.isNotBlank() }, entry.bytes?.let(ShelfFiles::formatBytes), if (opened) uiText(com.tools123.epubreader.R.string.file_last_opened, date) else uiText(com.tools123.epubreader.R.string.file_added_date, date)).joinToString(" · ")
}

@Composable
internal fun BookTranslationDialogs(vm: ShelfViewModel) {
    val state by vm.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    state.languagePrompt?.let { prompt ->
        LanguageDialog(
            prompt = prompt,
            onCancel = vm::closeLanguagePrompt,
            onConfirm = { language ->
                when (prompt.purpose) {
                    LanguagePurpose.TRANSLATE -> vm.startTranslateAll(context, prompt.bookId, language)
                    LanguagePurpose.EXPORT -> vm.startExport(prompt.bookId, language)
                }
            },
        )
    }

    state.backgroundBookId?.let {
        Tools123Dialog(
            onDismiss = vm::dismissBackground,
            title = stringResource(R.string.shelf_translate_online, "AI"),
            confirmLabel = stringResource(R.string.action_continue),
            onConfirm = vm::confirmBackground,
            dismissLabel = stringResource(R.string.action_cancel),
            onDialogDismiss = vm::dismissBackground,
        )
    }

}

@Composable
private fun EmptyLibrary(filter: ShelfFilter, modifier: Modifier = Modifier) {
    val label = if (filter == ShelfFilter.ALL) {
        stringResource(R.string.shelf_empty_all)
    } else {
        stringResource(R.string.shelf_empty_kind, stringResource(filterLabel(filter)))
    }
    Tools123EmptyState(
        icon = Tools123Icons.emptyBox,
        title = label,
        modifier = modifier,
    )
}

@Composable
private fun JobCard(modifier: Modifier, job: ShelfJob, onStop: () -> Unit) {
    Tools123Plate(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, bottom = 96.dp),
        fill = MaterialTheme.colorScheme.surfaceContainerHigh,
        outlined = true,
        contentPadding = 14.dp,
    ) {
        Text(
            stringResource(
                if (job.kind == ShelfJobKind.TRANSLATE) R.string.shelf_translating_book else R.string.shelf_exporting_book,
                job.bookTitle,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        if (job.indeterminate || job.total <= 0) {
            Tools123ProgressBar(progress = null, modifier = Modifier.fillMaxWidth())
        } else {
            Text(
                stringResource(R.string.shelf_job_progress, job.done, job.total),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Tools123ProgressBar(
                progress = (job.done.toFloat() / job.total).coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (job.kind == ShelfJobKind.TRANSLATE) {
            Tools123TextButton(
                label = stringResource(R.string.shelf_stop_job),
                onClick = onStop,
                icon = Tools123Icons.stop,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun LanguageDialog(
    prompt: LanguagePrompt,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val savedByLanguage = prompt.saved.associate { it.targetLang to it.total }
    val known = LanguageChoices.find(prompt.current)
    val rememberedChoice = if (known == null) CUSTOM_LANGUAGE else known.stored
    var choice by remember(prompt.bookId, prompt.purpose) { mutableStateOf(rememberedChoice) }
    var custom by remember(prompt.bookId) { mutableStateOf(if (known == null) prompt.current else "") }
    val picked = if (choice == CUSTOM_LANGUAGE) custom else choice

    Tools123Dialog(
        onDismiss = onCancel,
        title = stringResource(R.string.shelf_language_title),
        confirmLabel = stringResource(
            if (prompt.purpose == LanguagePurpose.TRANSLATE) {
                R.string.shelf_action_start_translation
            } else {
                R.string.shelf_action_start_export
            },
        ),
        onConfirm = { onConfirm(picked.trim()) },
        confirmEnabled = picked.isNotBlank(),
        dismissLabel = stringResource(R.string.action_cancel),
        onDialogDismiss = onCancel,
        content = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                LanguageChoices.all.forEach { option ->
                    val saved = savedByLanguage[option.stored] ?: 0
                    Tools123SettingsRow(
                        title = stringResource(option.labelRes),
                        summary = if (saved > 0) {
                            stringResource(R.string.shelf_language_saved, saved)
                        } else {
                            null
                        },
                        onClick = { choice = option.stored },
                        trailing = {
                            Tools123Radio(
                                selected = choice == option.stored,
                                onClick = { choice = option.stored },
                            )
                        },
                    )
                }
                Tools123SettingsRow(
                    title = stringResource(R.string.shelf_language_custom),
                    onClick = { choice = CUSTOM_LANGUAGE },
                    trailing = {
                        Tools123Radio(
                            selected = choice == CUSTOM_LANGUAGE,
                            onClick = { choice = CUSTOM_LANGUAGE },
                        )
                    },
                )
                if (choice == CUSTOM_LANGUAGE) {
                    Tools123Field(
                        value = custom,
                        onValueChange = { custom = it },
                        label = stringResource(R.string.shelf_language_custom_label),
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
                    )
                }
            }
        },
    )
}


private data class ShelfFileAction(
    @DrawableRes val icon: Int,
    val label: String,
    val destructive: Boolean,
    val onClick: () -> Unit,
)

@Composable
private fun ShelfFileActionGrid(actions: List<ShelfFileAction>) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (row in actions.chunked(3)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (action in row) {
                    val colors = MaterialTheme.colorScheme
                    val ink = if (action.destructive) colors.error else colors.onSurface
                    Column(
                        Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                            .background(colors.surfaceContainerHigh)
                            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = action.onClick)
                            .heightIn(min = 80.dp).padding(horizontal = 4.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                    ) {
                        Icon(painterResource(action.icon), null, Modifier.size(22.dp), tint = ink)
                        Text(action.label, color = ink, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
