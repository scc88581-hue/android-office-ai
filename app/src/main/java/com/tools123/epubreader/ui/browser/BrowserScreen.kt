package com.tools123.epubreader.ui.browser

import com.tools123.epubreader.ui.i18n.uiText

import androidx.compose.ui.semantics.selected
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.tween
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.drawscope.Stroke

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.prefs.NavSection
import com.tools123.epubreader.ui.design.Tools123IconAction
import com.tools123.epubreader.ui.design.Tools123Icons
import com.tools123.epubreader.ui.design.Tools123Page
import com.tools123.epubreader.ui.design.Tools123Spinner
import com.tools123.epubreader.ui.design.Tools123TextButton
import com.tools123.epubreader.ui.design.designMetrics
import com.tools123.epubreader.ui.design.designRadius

@Composable
private fun TranslationMenuChoice(label: String, active: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        modifier = Modifier.semantics { selected = active },
        trailingIcon = {
            Box(Modifier.size(20.dp)) {
                if (active) Icon(painterResource(Tools123Icons.check), null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxSize())
            }
        },
        onClick = onClick,
    )
}

@Composable
internal fun BrowserScreen(vm: BrowserViewModel, webTabs: BrowserTabs, onTabs: () -> Unit, pageForChat: org.json.JSONObject?, onPageAttached: () -> Unit, chatVm: AiChatViewModel, onSwitchTab: () -> Unit, onOpenWebAddress: (String) -> Unit, onOpenFiles: () -> Unit, onDownloads: () -> Unit, onEditImage: () -> Unit, onOpenBook: (String) -> Unit) {
    val state by vm.state.collectAsState()
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var savedLocation by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    DisposableEffect(vm) {
        if (vm.state.value.aiVisible) {
            when (val location = savedLocation) {
                null -> Unit
                "" -> vm.openNavigation()
                else -> vm.openShortcut(location)
            }
        }
        val saver = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                val current = vm.state.value
                savedLocation = when {
                    current.aiVisible -> null
                    current.navVisible -> ""
                    else -> current.url
                }
            }
        }
        owner.lifecycle.addObserver(saver)
        onDispose { owner.lifecycle.removeObserver(saver) }
    }
    val navItems by vm.navItems.collectAsState()
    val recentSites by vm.recentSites.collectAsState()
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val addressFocus = remember { FocusRequester() }
    var editingAddress by remember { mutableStateOf(false) }
    var addressDraft by remember { mutableStateOf("") }
    var originalAddress by remember { mutableStateOf("") }
    fun submitAddress() {
        if (editingAddress) vm.editAddress(addressDraft)
        if (state.aiVisible) BrowserSites.resolve(if (editingAddress) addressDraft else state.address)?.let(onOpenWebAddress)
        else vm.openTypedAddress()
        focus.clearFocus()
    }
    var translationMenu by remember { mutableStateOf(false) }
    var siteSettings by remember { mutableStateOf(false) }
    val imeVisible = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    var sawKeyboard by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible, editingAddress) {
        if (editingAddress && imeVisible) sawKeyboard = true
        if (editingAddress && sawKeyboard && !imeVisible) focus.clearFocus()
        if (!editingAddress) sawKeyboard = false
    }
    var editingNav by remember { mutableStateOf(false) }
    var addingTo by remember { mutableStateOf<NavSection?>(null) }
    val controller = remember(vm) { vm.pageController(context) }
    DisposableEffect(controller, vm) {
        vm.onBrowserOpened()
        onDispose {
            controller.stopTranslate()
            vm.onBrowserClosed()
        }
    }
    LaunchedEffect(state.translationReady, state.translateOn, state.webConfig, state.navVisible, state.aiVisible) {
        if (state.translationReady && state.translateOn && !state.navVisible && !state.aiVisible) controller.startTranslate(state.webConfig) else controller.stopTranslate()
    }
    LaunchedEffect(state.load?.id) { state.load?.let { call -> controller.loadRequest(call) } }
    BackHandler {
        if (!state.aiVisible && state.navVisible) onSwitchTab()
        else if (!vm.navigateBack(controller::goBack)) onOpenFiles()
    }
    BackHandler(enabled = editingNav) { editingNav = false }
    BackHandler(enabled = editingAddress) { focus.clearFocus() }

    if (siteSettings) SiteTranslationDialog(state, onDismiss = { siteSettings = false }, onSave = {
        vm.setSitePreference(it); siteSettings = false
    })

    Tools123Page(
        modifier = if (state.aiVisible) Modifier.statusBarsPadding() else Modifier,
        topBar = {
            if (!state.aiVisible) Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(designMetrics().topBar)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val hint = stringResource(R.string.browser_address_hint)
                BasicTextField(
                    value = if (editingAddress) addressDraft else state.address,
                    onValueChange = { addressDraft = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submitAddress() }),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(addressFocus)
                        .onFocusChanged {
                            if (it.isFocused && !editingAddress) {
                                originalAddress = state.url.ifBlank { state.address }
                                addressDraft = ""
                            }
                            editingAddress = it.isFocused
                        }
                        .height(48.dp)
                        .clip(designRadius().pill)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, designRadius().pill)
                        .padding(horizontal = 16.dp),
                    decorationBox = { inner ->
                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state.navVisible) androidx.compose.material3.Icon(
                                androidx.compose.ui.res.painterResource(Tools123Icons.search), null,
                                Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if ((if (editingAddress) addressDraft else state.address).isEmpty()) {
                                    Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyLarge)
                                }
                                inner()
                            }
                        }
                    },
                )
                if (editingAddress) {
                    Tools123IconAction(icon = Tools123Icons.close, description = stringResource(R.string.browser_clear_address),
                        onClick = { addressDraft = ""; addressFocus.requestFocus() })
                } else {
                if (!state.navVisible) Tools123IconAction(
                    icon = Tools123Icons.search,
                    description = stringResource(R.string.search_action),
                    onClick = { submitAddress() },
                )
                if (!state.navVisible) {
                    Tools123IconAction(
                        icon = com.tools123.epubreader.R.drawable.ic_as_home,
                        description = uiText(com.tools123.epubreader.R.string.i18n_back_to_sites_782c5),
                        onClick = { focus.clearFocus(); vm.openNavigation() },
                    )
                    // The same key answers both ways: while a page is coming it stops, once it is there it
                    // brings it back.
                    Tools123IconAction(
                        icon = Tools123Icons.refresh,
                        description = stringResource(R.string.browser_reload),
                        onClick = { if (state.loading) controller.stopLoading() else controller.reload() },
                    )
                }
                val tabsLabel = androidx.compose.ui.res.stringResource(com.tools123.epubreader.R.string.manage_browser_tabs)
                androidx.compose.material3.IconButton(onClick = onTabs, modifier = Modifier.semantics { contentDescription = tabsLabel }) {
                    Box(Modifier.size(24.dp).border(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant,
                        androidx.compose.foundation.shape.RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
                        Text(webTabs.entries.size.toString(), style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (!state.navVisible && !state.aiVisible) Box(contentAlignment = Alignment.Center) {
                    if (state.translateOn && state.waiting > 0) key(state.translationRequest) {
                        TranslationActivityPulse()
                    }
                    Tools123IconAction(
                        icon = Tools123Icons.translate,
                        description = stringResource(R.string.browser_translation_menu),
                        onClick = { focus.clearFocus(); translationMenu = true },
                        tint = if (state.translateOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DropdownMenu(expanded = translationMenu, onDismissRequest = { translationMenu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.browser_site_translation)) },
                            onClick = { translationMenu = false; siteSettings = true })
                        DropdownMenuItem(text = { Text(uiText(R.string.i18n_retry_failed_paragraphs_3116a)) },
                            onClick = { translationMenu = false; vm.retryFailed() })
                        TranslationMenuChoice(
                            label = stringResource(R.string.browser_translate_screen),
                            active = state.webConfig.scope == "screen",
                            onClick = { translationMenu = false; vm.translateScope("screen") },
                        )
                        TranslationMenuChoice(
                            label = stringResource(R.string.browser_translate_page),
                            active = state.webConfig.scope == "page",
                            onClick = { translationMenu = false; vm.translateScope("page") },
                        )
                        TranslationMenuChoice(
                            label = stringResource(R.string.browser_translation_start),
                            active = state.translateOn,
                            onClick = { translationMenu = false; vm.toggleTranslate() },
                        )
                        TranslationMenuChoice(
                            label = stringResource(R.string.browser_original_only),
                            active = state.webConfig.displayMode == WebTranslateConfig.DISPLAY_ORIGINAL,
                            onClick = { translationMenu = false; vm.setDisplayMode(WebTranslateConfig.DISPLAY_ORIGINAL) },
                        )
                        TranslationMenuChoice(
                            label = stringResource(R.string.browser_translation_only),
                            active = state.webConfig.displayMode == WebTranslateConfig.DISPLAY_TRANSLATION,
                            onClick = { translationMenu = false; vm.setDisplayMode(WebTranslateConfig.DISPLAY_TRANSLATION) },
                        )
                    }
                }
                if (!state.aiVisible) BrowserOverflowMenu(vm, state.title, state.url, onDownloads)
                }
            }
            if (editingAddress && originalAddress.isNotBlank()) {
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.text.selection.SelectionContainer(Modifier.weight(1f)) {
                        Text(originalAddress, style = MaterialTheme.typography.bodySmall)
                    }
                    Tools123IconAction(icon = Tools123Icons.share, description = uiText(com.tools123.epubreader.R.string.i18n_share_url_7fadd), onClick = {
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"; putExtra(Intent.EXTRA_TEXT, originalAddress)
                        }, uiText(com.tools123.epubreader.R.string.i18n_share_url_7fadd)))
                    })
                    Tools123IconAction(icon = Tools123Icons.copy, description = uiText(com.tools123.epubreader.R.string.i18n_copy_url_e5671), onClick = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(uiText(com.tools123.epubreader.R.string.i18n_url_b3b91), originalAddress))
                        android.widget.Toast.makeText(context, uiText(com.tools123.epubreader.R.string.i18n_url_copied_41550), android.widget.Toast.LENGTH_SHORT).show()
                    })
                    Tools123IconAction(icon = Tools123Icons.pencil, description = uiText(com.tools123.epubreader.R.string.i18n_edit_url_47b67), onClick = {
                        addressDraft = originalAddress
                        addressFocus.requestFocus()
                    })
                }
            }
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            // Keep the WebView viewport stable between one-paragraph requests.
            // Removing this row whenever waiting reaches zero makes the page jump.
            if (!state.navVisible && !state.aiVisible && !editingAddress && state.error != null) {
                StatusLine(state, onDismissError = { vm.consumeError() })
                if (state.error != null) androidx.compose.material3.TextButton(onClick = vm::retryFailed) { Text(uiText(com.tools123.epubreader.R.string.i18n_retry_failed_paragraphs_3116a)) }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                BrowserWebView(
                    controller = controller,
                    modifier = Modifier.fillMaxSize(),
                    shown = !state.navVisible && !state.aiVisible,
                )
                if (state.aiVisible) {
                    androidx.compose.material3.Surface(Modifier.fillMaxSize()) { NativeDemoChatPage(chatVm, webTabs, onOpenWebAddress, pageForChat, onPageAttached,
                        onDownloads = onDownloads, onOpenBook = onOpenBook, handleBack = !editingAddress && !imeVisible, onNavigateBack = onOpenFiles) }
                } else if (state.navVisible) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        BrowserNavPage(
                            items = navItems,
                            recents = recentSites,
                            editing = editingNav,
                            onOpen = { item ->
                                editingNav = false
                                vm.openShortcut(item.url)
                            },
                            onToggleEditing = { editingNav = !editingNav },
                            onRemove = vm::removeSites,
                            onRemoveRecent = { vm.removeRecent(it) },
                            onAdd = { addingTo = it },
                            onRestore = { vm.restoreNavigation() },
                        )
                    }
                }
            }
        }
    }

    addingTo?.let { section ->
        NavSiteDialog(
            section = section,
            onDismiss = { addingTo = null },
            onConfirm = { name, address, picked ->
                val added = vm.addSite(name, address, picked)
                if (added) addingTo = null
                added
            },
        )
    }
}

@Composable
private fun StatusLine(state: BrowserUiState, onDismissError: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val error = state.error
        val body = MaterialTheme.typography.bodySmall
        when {
            error != null -> {
                Text(
                    error,
                    style = body,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Tools123TextButton(
                    label = stringResource(R.string.action_close),
                    onClick = onDismissError,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            state.waiting > 0 -> {
                Tools123Spinner(size = 12.dp, stroke = 1.5.dp)
                Text(stringResource(R.string.browser_status_waiting, state.waiting), style = body)
                if (state.translated > 0) {
                    Text(stringResource(R.string.browser_status_done, state.translated), style = body)
                }
            }

            state.loading -> {
                Tools123Spinner(size = 12.dp, stroke = 1.5.dp)
                Text(stringResource(R.string.browser_status_loading), style = body)
            }

            state.translated > 0 -> Text(stringResource(R.string.browser_status_done, state.translated), style = body)

            else -> Text(
                state.title.ifBlank { BrowserSites.hostOf(state.url) },
                style = body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Activity indicator, not a fabricated percentage: outline fills inward per request. */
@Composable
private fun TranslationActivityPulse() {
    val cycle = rememberInfiniteTransition(label = "translation activity")
    val fill by cycle.animateFloat(initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "ring fill")
    val color = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
    Canvas(Modifier.size(40.dp)) {
        val outer = size.minDimension / 2f
        val stroke = 1.dp.toPx() + (outer - 1.dp.toPx()) * fill
        drawCircle(color, radius = outer - stroke / 2f, style = Stroke(width = stroke))
    }
}

@Composable
internal fun BrowserOverflowMenu(vm: BrowserViewModel, title: String, url: String, onDownloads: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Box {
        Tools123IconAction(icon = Tools123Icons.dots, description = stringResource(R.string.browser_more_menu),
            onClick = { expanded = true })
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.browser_manage_downloads)) },
                onClick = { expanded = false; onDownloads() })
            DropdownMenuItem(text = { Text(stringResource(R.string.browser_add_favorite)) },
                enabled = url.startsWith("https://") || url.startsWith("http://"),
                onClick = {
                    expanded = false
                    scope.launch {
                        val message = if (vm.bookmarkPage(title, url)) R.string.browser_favorite_saved else R.string.browser_favorite_exists
                        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                    }
                })
        }
    }
}
