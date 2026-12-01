package com.tools123.epubreader.ui.reader

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Attached and sized behind the opaque library, so WASM receives a valid canvas viewport. */
@Composable
internal fun CraftPrewarm(engine: CraftEngine?, allFiles: Boolean = false) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var foreground by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) foreground = true
            if (event == Lifecycle.Event.ON_PAUSE) foreground = false
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var sessions by remember { mutableStateOf<List<CraftSession>>(emptyList()) }
    val revision = CraftSessionCache.revision
    LaunchedEffect(engine, allFiles, foreground, revision) {
        sessions = emptyList()
        if (!foreground) return@LaunchedEffect
        delay(250)
        val targets = CraftSessionCache.configure(context, engine, allFiles)
        for (target in targets) {
            val active = CraftSessionCache.prepare(context, target) ?: break
            sessions = sessions + active
            // One at a time, with a live, sized viewport. User navigation cancels this producer.
            val deadline = android.os.SystemClock.elapsedRealtime() + 30_000
            while (!active.ready && active.error == null && !active.discarded && android.os.SystemClock.elapsedRealtime() < deadline) delay(100)
            if (!active.ready || active.error != null || active.discarded) break
            active.web.onPause()
            delay(200)
        }
        // Also reevaluate live memory: recent Android versions do not deliver all trim callbacks.
        while (allFiles) {
            delay(15_000)
            val next = CraftSessionCache.configure(context, engine, allFiles)
            if (next != targets) { sessions = sessions.filter { !it.discarded }; break }
        }
    }
    sessions.filter { !it.discarded }.forEach { active -> key(active) {
        DisposableEffect(active) { onDispose { CraftSessionCache.park(active) } }
        AndroidView(modifier = Modifier.fillMaxSize().alpha(0f), factory = { ctx ->
            FrameLayout(ctx).apply {
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                (active.web.parent as? ViewGroup)?.removeView(active.web)
                addView(active.web)
                active.web.onResume()
            }
        }, onRelease = { holder -> holder.removeAllViews() }, update = {})
    } }
}
