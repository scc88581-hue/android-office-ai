package com.tools123.epubreader.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.annotation.DrawableRes
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.tools123.epubreader.R
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.data.offline.OcrPack
import com.tools123.epubreader.ui.browser.BrowserScreen
import com.tools123.epubreader.ui.browser.BrowserViewModel
import com.tools123.epubreader.ui.design.Tools123BottomBar
import com.tools123.epubreader.ui.design.Tools123Divider
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123TabItem
import com.tools123.epubreader.ui.library.MarkKind
import com.tools123.epubreader.ui.library.MarkLibraryScreen
import com.tools123.epubreader.ui.library.MarkListViewModel
import com.tools123.epubreader.ui.editor.EditorScreen
import com.tools123.epubreader.ui.notes.NotesScreen
import com.tools123.epubreader.ui.reader.ReaderScreen
import com.tools123.epubreader.ui.search.SearchScreen
import com.tools123.epubreader.ui.settings.SettingsScreen
import com.tools123.epubreader.ui.settings.SettingsViewModel
import kotlinx.coroutines.flow.first
import com.tools123.epubreader.ui.shelf.ShelfChrome
import com.tools123.epubreader.ui.shelf.ShelfScreen
import com.tools123.epubreader.ui.shelf.ShelfViewModel
import com.tools123.epubreader.ui.shelf.TaskListScreen
import com.tools123.epubreader.ui.stats.StatsScreen
import com.tools123.epubreader.ui.tools.TranslateToolsScreen

object Routes {
    const val SHELF = "shelf"

    const val BROWSER = "browser"
    const val WEB = "web"
    const val MARKS = "marks"
    const val NOTE_LIBRARY = "noteLibrary"
    const val SETTINGS = "settings"
    const val TRASH = "trash"
    const val TASKS = "tasks"
    const val MARK_SEARCH = "markSearch/{kind}"
    const val READER = "reader/{bookId}"
    const val EDITOR = "editor/{bookId}"
    const val SEARCH = "search/{bookId}"
    const val NOTES = "notes/{bookId}"
    const val TOOLS = "tools"


    const val STATS = "stats"

    val TOP_LEVEL = listOf(SHELF, BROWSER, WEB, TOOLS)

    // Which flow of the tools page a quick tile on the Files page is asking for. The tools page owns
    // the flows, so it is the one that decides what each key opens.
    const val TOOL_PHOTO = "photo"
    const val TOOL_TEXT = "text"
    const val TOOL_QR = "qr"
    const val TOOL_PDF_SIGN = "pdf_sign"

    fun reader(bookId: String) = "reader/$bookId"
    fun markSearch(kind: MarkKind) = "markSearch/${kind.name}"
    fun editor(bookId: String) = "editor/$bookId"
    fun search(bookId: String) = "search/$bookId"
    fun notes(bookId: String) = "notes/$bookId"
}

private data class Tab(
    val route: String,
    val labelRes: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val selectedIcon: Int,
)

@Composable
fun AppNav(container: AppContainer, incoming: android.net.Uri? = null, pdfOwnsIme: Boolean = false, consumeIncoming: () -> Unit = {}) {
    AiDownloadPrompt()
    val nav = rememberNavController()
    var jumpHref by remember { mutableStateOf<String?>(null) }
    var pendingBrowserUrl by remember { mutableStateOf<String?>(null) }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val webTabs = viewModel<com.tools123.epubreader.ui.browser.BrowserTabs> { com.tools123.epubreader.ui.browser.BrowserTabs(container, appContext) }
    var showTabs by remember { mutableStateOf(false) }
    if (showTabs) com.tools123.epubreader.ui.browser.WebTabsDialog(webTabs) { showTabs = false }
    var pageForChat by remember { mutableStateOf<org.json.JSONObject?>(null) }
    var pendingTool by remember { mutableStateOf<String?>(null) }
    // Transient chrome of the Files page: the file list parks the nav bar and the mini player while it
    // scrolls down. Nothing here is stored: leaving the page brings the bar back.
    val shelfChrome = remember { ShelfChrome() }
    val jumpToChapter: (String) -> Unit = { href ->
        jumpHref = href
        if (!nav.popBackStack()) {
            jumpHref = null
        }
    }

    val tabs = remember {
        listOf(
            Tab(Routes.SHELF, R.string.nav_shelf, R.drawable.ic_as_home, R.drawable.ic_as_home),
            Tab(Routes.BROWSER, R.string.nav_browser, R.drawable.ic_conversation, R.drawable.ic_conversation_selected),
            Tab(Routes.WEB, R.string.nav_web, R.drawable.ic_as_globe, R.drawable.ic_as_globe),
            Tab(Routes.TOOLS, R.string.nav_tools, R.drawable.ic_as_tools_crossed, R.drawable.ic_as_tools_crossed),
        )
    }
    val backStackEntry by nav.currentBackStackEntryAsState()
    var externalError by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<android.net.Uri?>(null) }
    val retryPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { picked = it }
    externalError?.let { message ->
        com.tools123.epubreader.ui.design.Tools123Dialog(title = message, onDismiss = { externalError = null },
            confirmLabel = androidx.compose.ui.res.stringResource(R.string.home_pick_file),
            onConfirm = { externalError = null; retryPicker.launch(arrayOf("*/*")) },
            dismissLabel = androidx.compose.ui.res.stringResource(R.string.action_cancel), onDialogDismiss = { externalError = null })
    }
    val external = picked ?: incoming
    if (external != null && backStackEntry != null) {
        val owner = remember(nav) { nav.getBackStackEntry("main") }
        val shelf: ShelfViewModel = viewModel(viewModelStoreOwner = owner, factory = ShelfViewModel.factory(container))
        val state by shelf.state.collectAsState()
        LaunchedEffect(external, state.importing, state.job) {
            if (state.importing == null && state.job == null) {
                shelf.openPickedFile(external, allowDevicePath = false, onFailure = { externalError = it },
                    onArchive = { nav.switchToTab(Routes.SHELF) }) { id -> nav.navigate(Routes.reader(id)) }
                picked = null
                consumeIncoming()
            }
        }
    }
    val currentRoute = backStackEntry?.destination?.route
    fun selectTab(route: String) {
        val browser = webTabs.active?.browser
        if (nav.currentDestination?.route == Routes.WEB && route == Routes.BROWSER && browser != null) {
            browser.capturePageForChat { page ->
                if (nav.currentDestination?.route == Routes.WEB) {
                    webTabs.active?.chatId?.let { page?.put("chatId", it) }
                    pageForChat = page
                    nav.switchToTab(route)
                }
            }
        } else nav.switchToTab(route)
    }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val barVisible = currentRoute in Routes.TOP_LEVEL
    // Only the Files list parks the bar, so any other page, and any page stacked on top of the Files
    // list, leaves it shown.
    LaunchedEffect(currentRoute) { if (currentRoute != Routes.SHELF) shelfChrome.visible = true }
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val wideNavigation = configuration.screenWidthDp >= 600 ||
        configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val tabItems = tabs.map { Tools123TabItem(stringResource(it.labelRes), it.icon, it.selectedIcon) }

    Tools123Page(

        sideBar = {
            if (barVisible && wideNavigation) com.tools123.epubreader.ui.design.Tools123NavigationRail(
                items = tabItems,
                bottomAligned = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE,
                selectedIndex = tabs.indexOfFirst { it.route == currentRoute },
                onSelect = { selectTab(tabs[it].route) },
            )
        },
        bottomBar = {
            if (barVisible && !imeVisible) {
                AnimatedVisibility(
                    visible = shelfChrome.visible,
                    enter = fadeIn(tween(160)) + expandVertically(tween(240)),
                    exit = fadeOut(tween(120)) + shrinkVertically(tween(180)),
                ) {
                    Column {
                        if (!wideNavigation) Tools123BottomBar(
                            items = tabs.map {
                                Tools123TabItem(
                                    label = stringResource(it.labelRes),
                                    icon = it.icon,
                                    selectedIcon = it.selectedIcon,
                                )
                            },
                            selectedIndex = tabs.indexOfFirst { it.route == currentRoute },
                            onSelect = { index ->
                                val route = tabs[index].route
                                selectTab(route)
                            },
                        )
                    }
                }
            }
        },
    ) {
        NavHost(
            navController = nav,
            startDestination = Routes.SHELF,
            route = "main",
            modifier = Modifier.fillMaxSize().then(if (pdfOwnsIme && currentRoute == Routes.READER) Modifier else Modifier.imePadding()),
            enterTransition = {
                val delta = tabStep(tabs, initialState, targetState)
                if (delta != 0) {
                    // Tab to tab: the two pages cross-fade while each shifts a few percent in the
                    // direction travelled, so the row of tabs reads as one continuous surface.
                    fadeIn(tween(150)) +
                        slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { w -> w * delta * 3 / 100 }
                } else {
                    fadeIn(tween(180)) +
                        slideInVertically(tween(300, easing = FastOutSlowInEasing)) { h -> h * 5 / 100 }
                }
            },
            exitTransition = {
                val delta = tabStep(tabs, initialState, targetState)
                if (delta != 0) {
                    fadeOut(tween(120)) +
                        slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { w -> -w * delta * 3 / 100 }
                } else {
                    fadeOut(tween(140))
                }
            },
            popEnterTransition = {
                fadeIn(tween(180)) +
                    slideInVertically(tween(280, easing = FastOutSlowInEasing)) { h -> -h * 3 / 100 }
            },
            popExitTransition = {
                fadeOut(tween(140)) +
                    slideOutVertically(tween(300, easing = FastOutSlowInEasing)) { h -> h * 6 / 100 }
            },
        ) {
            composable(Routes.SHELF) { entry ->
                val shelfOwner = remember(entry) { nav.getBackStackEntry("main") }
                val shelf: ShelfViewModel = viewModel(viewModelStoreOwner = shelfOwner, factory = ShelfViewModel.factory(container))
                FilesExitHandler()
                ShelfScreen(
                    onOpenWeb = { url -> pendingBrowserUrl = url; nav.switchToTab(Routes.WEB) },
                    onOpenBook = { nav.navigate(Routes.reader(it)) },
                    onOpenStats = { nav.navigate(Routes.STATS) },
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                    onOpenTasks = { nav.navigate(Routes.TASKS) },
                    onOpenTool = { tool ->
                        if (tool == "marks_home") nav.navigate(Routes.MARKS)
                        else if (tool == "notes_home") nav.navigate(Routes.NOTE_LIBRARY)
                        else { pendingTool = tool; nav.switchToTab(Routes.TOOLS) }
                    },
                    chrome = shelfChrome,
                    vm = shelf,
                )
            }
            listOf(Routes.BROWSER, Routes.WEB).forEach { tab ->
            composable(tab) { entry ->
                val browserVm: BrowserViewModel = if (tab == Routes.WEB) requireNotNull(webTabs.active).browser
                    else viewModel(viewModelStoreOwner = entry, factory = BrowserViewModel.factory(container))
                LaunchedEffect(pendingBrowserUrl) {
                    if (tab == Routes.WEB) pendingBrowserUrl?.let { browserVm.openShortcut(it); pendingBrowserUrl = null }
                }
                androidx.compose.runtime.key(browserVm) { BrowserScreen(vm = browserVm, webTabs = webTabs, onTabs = { showTabs = true }, pageForChat = pageForChat, onPageAttached = { pageForChat = null }, chatVm = viewModel(),
                    onSwitchTab = { nav.switchToTab(if (tab == Routes.WEB) Routes.BROWSER else Routes.WEB) },
                    onOpenWebAddress = { url -> webTabs.newTab(url); nav.switchToTab(Routes.WEB) },
                    onOpenFiles = { nav.switchToTab(Routes.SHELF) }, onDownloads = { nav.navigate("browser-downloads") },
                    onEditImage = { nav.navigate("ai-image-edit") }, onOpenBook = { nav.navigate(Routes.reader(it)) }) }
            }
            }
            composable("ai-image-edit") {
                com.tools123.epubreader.ui.browser.ImageEditPage { nav.popBackStack() }
            }
            composable("browser-downloads") {
                com.tools123.epubreader.ui.browser.DownloadsPage(container, { nav.popBackStack() }, { nav.navigate(Routes.reader(it)) })
            }
            composable(Routes.TASKS) {
                val shelfEntry = remember(nav) { nav.getBackStackEntry("main") }
                TaskListScreen(
                    history = container.taskHistory,
                    onBack = { nav.backOrHome() },
                    onOpenBook = { nav.navigate(Routes.reader(it)) },
                    vm = viewModel(viewModelStoreOwner = shelfEntry, factory = ShelfViewModel.factory(container)),
                )
            }
            composable(Routes.NOTE_LIBRARY) { entry ->
                MarkLibraryScreen(
                    container = container, kind = MarkKind.NOTE, searching = false,
                    onBack = { nav.backOrHome() },
                    onOpenSearch = { nav.navigate(Routes.markSearch(MarkKind.NOTE)) },
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                    onOpen = { bookId, href -> jumpHref = href; nav.navigate(Routes.reader(bookId)) },
                    vm = viewModel(viewModelStoreOwner = entry, factory = MarkListViewModel.factory(container, MarkKind.NOTE)),
                )
            }
            composable(Routes.MARKS) { entry ->
                MarkLibraryScreen(
                    container = container,
                    kind = MarkKind.BOOKMARK,
                    searching = false,
                    onBack = { nav.backOrHome() },
                    onOpenSearch = { nav.navigate(Routes.markSearch(MarkKind.BOOKMARK)) },
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                    onOpen = { bookId, href ->
                        jumpHref = href
                        nav.navigate(Routes.reader(bookId))
                    },
                    vm = viewModel(viewModelStoreOwner = entry, key = "marks-bookmarks", factory = MarkListViewModel.factory(container, MarkKind.BOOKMARK)),
                )
            }
            composable(
                route = Routes.MARK_SEARCH,
                arguments = listOf(navArgument("kind") { type = NavType.StringType }),
            ) { entry ->
                val kind = if (entry.arguments?.getString("kind") == MarkKind.NOTE.name) MarkKind.NOTE else MarkKind.BOOKMARK
                val parent = remember(nav) { nav.getBackStackEntry(if (kind == MarkKind.NOTE) Routes.NOTE_LIBRARY else Routes.MARKS) }
                MarkLibraryScreen(
                    container = container,
                    kind = kind,
                    searching = true,
                    onBack = { nav.backOrHome() },
                    onOpenSearch = {},
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                    onOpen = { bookId, href ->
                        jumpHref = href
                        nav.navigate(Routes.reader(bookId))
                    },
                    vm = viewModel(viewModelStoreOwner = parent, factory = MarkListViewModel.factory(container, kind)),
                )
            }
            composable(Routes.TOOLS) {
                TranslateToolsScreen(
                    container = container,
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                    pendingTool = pendingTool,
                    onToolOpened = { pendingTool = null },
                    onOpenUrl = { url -> pendingBrowserUrl = url; nav.switchToTab(Routes.WEB) },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onOpenTrash = { nav.navigate(Routes.TRASH) },
                    onOpenStats = { nav.navigate(Routes.STATS) },
                    onOpenTasks = { nav.navigate(Routes.TASKS) },
                    vm = viewModel(factory = SettingsViewModel.factory(container)),
                    onBack = { nav.backOrHome() },
                )
            }
            composable(Routes.TRASH) {
                com.tools123.epubreader.ui.settings.TrashScreen(container, onBack = { nav.backOrHome() })
            }
            composable(Routes.STATS) {
                StatsScreen(
                    container = container,
                    onBack = { nav.backOrHome() },
                )
            }
            composable(
                route = Routes.EDITOR,
                arguments = listOf(navArgument("bookId") { type = NavType.StringType }),
            ) { entry ->
                EditorScreen(
                    bookId = entry.arguments?.getString("bookId").orEmpty(),
                    container = container,
                    onBack = { nav.backOrHome() },
                )
            }
            composable(
                route = Routes.READER,
                arguments = listOf(navArgument("bookId") { type = NavType.StringType }),
            ) { entry ->
                val bookId = entry.arguments?.getString("bookId").orEmpty()
                com.tools123.epubreader.ui.reader.OfficeReaderGate(bookId, container, { nav.backOrHome() }, jumpHref, { jumpHref = null }, { nav.navigate(Routes.search(bookId)) }, {
                    // An AI version rebuilt in place keeps its book id, so reopening the same
                    // reader must replace this screen instead of stacking a stale copy of it.
                    if (it == bookId) {
                        nav.popBackStack()
                        nav.navigate(Routes.reader(it))
                    } else {
                        nav.navigate(Routes.reader(it))
                    }
                }) {
                    val translateBook = com.tools123.epubreader.ui.reader.rememberBookTranslationAction(bookId, container)
                    ReaderScreen(
                        bookId = bookId,
                        container = container,
                        pendingJumpHref = jumpHref,
                        onJumpConsumed = { jumpHref = null },
                        onBack = { nav.backOrHome() },
                        onSearchHit = { jumpHref = it },
                        onTranslateBook = translateBook,
                        onEdit = { nav.navigate(Routes.editor(bookId)) },
                    )
                }
            }
            composable(
                route = Routes.SEARCH,
                arguments = listOf(navArgument("bookId") { type = NavType.StringType }),
            ) { entry ->
                val bookId = entry.arguments?.getString("bookId").orEmpty()
                SearchScreen(
                    bookId = bookId,
                    container = container,
                    onBack = { nav.backOrHome() },
                    onJump = jumpToChapter,
                )
            }
            composable(
                route = Routes.NOTES,
                arguments = listOf(navArgument("bookId") { type = NavType.StringType }),
            ) { entry ->
                val bookId = entry.arguments?.getString("bookId").orEmpty()
                NotesScreen(
                    bookId = bookId,
                    container = container,
                    onBack = { nav.backOrHome() },
                    onJump = jumpToChapter,
                )
            }
        }
    }

}

private fun androidx.navigation.NavController.switchToTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/**
 * How far apart two routes sit in the tab row: 0 when the move leaves the row (a book opening, for
 * example) and -1 or 1 for a step along it. The NavHost uses it to pick the slide direction.
 */
private fun tabStep(
    tabs: List<Tab>,
    from: androidx.navigation.NavBackStackEntry,
    to: androidx.navigation.NavBackStackEntry,
): Int {
    val a = tabs.indexOfFirst { it.route == from.destination.route }
    val b = tabs.indexOfFirst { it.route == to.destination.route }
    return if (a >= 0 && b >= 0) (b - a).coerceIn(-1, 1) else 0
}

/** Toolbar back must never pop the last screen; ignore taps during navigation transitions. */
private fun androidx.navigation.NavController.backOrHome() {
    val current = currentBackStackEntry
    if (current?.destination?.route == Routes.SHELF) return
    if (current != null && current.lifecycle.currentState != androidx.lifecycle.Lifecycle.State.RESUMED) return
    if (previousBackStackEntry != null && popBackStack()) return
    navigate(Routes.SHELF) {
        popUpTo(graph.id) { inclusive = false }
        launchSingleTop = true
    }
}

