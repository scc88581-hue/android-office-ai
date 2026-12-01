package com.tools123.epubreader.ui.shelf

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Keep the browsing order when opening a file changes its last-used timestamp. */
internal fun returnListOrder(current: List<String>, saved: List<String>): List<String> {
    if (saved.isEmpty()) return current
    val remaining = current.toMutableSet()
    return saved.filter { remaining.remove(it) } + current.filter { it in remaining }
}

internal fun returnListIndex(keys: List<String>, key: String?, index: Int): Int =
    keys.indexOf(key).takeIf { it >= 0 } ?: index.coerceIn(0, (keys.size - 1).coerceAtLeast(0))

internal data class FileListReturnState(val list: LazyListState, val keys: List<String>, val capture: () -> Unit)

@Composable
internal fun rememberFileListReturnState(scope: String, keys: List<String>, ready: Boolean): FileListReturnState {
    var savedOrder by rememberSaveable(scope) { mutableStateOf(arrayListOf<String>()) }
    var savedKey by rememberSaveable(scope) { mutableStateOf<String?>(null) }
    var savedIndex by rememberSaveable(scope) { mutableIntStateOf(0) }
    var savedOffset by rememberSaveable(scope) { mutableIntStateOf(0) }
    val ordered = remember(keys, savedOrder) { returnListOrder(keys, savedOrder) }
    val list = key(scope) { rememberLazyListState(savedIndex, savedOffset) }
    var restored by remember(scope) { mutableStateOf(false) }
    LaunchedEffect(scope, ordered, ready) {
        if (!restored && ready && ordered.isNotEmpty()) {
            list.scrollToItem(returnListIndex(ordered, savedKey, savedIndex), savedOffset)
            restored = true
        }
    }
    val capture = rememberUpdatedState {
        if (restored && ordered.isNotEmpty()) {
            savedIndex = list.firstVisibleItemIndex
            savedOffset = list.firstVisibleItemScrollOffset
            savedKey = ordered.getOrNull(savedIndex)
            savedOrder = ArrayList(ordered)
        }
    }
    val lifecycle = LocalLifecycleOwner.current
    DisposableEffect(scope, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) capture.value()
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { capture.value(); lifecycle.lifecycle.removeObserver(observer) }
    }
    return FileListReturnState(list, ordered) { capture.value() }
}
