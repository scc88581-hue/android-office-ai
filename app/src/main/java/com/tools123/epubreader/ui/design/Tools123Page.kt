package com.tools123.epubreader.ui.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The page frame, replacing Material's `Scaffold`. It is a plain three-slot column (bar, content, bar)
 * with the page paint behind it, and a floating action parked inside the content area so it always
 * clears the bottom bar. Material's Scaffold also sizes snackbar/FAB collisions for us, but this app
 * shows its own toast plate and never needs that geometry, and dropping M3 here drops the last thing
 * that pulled `ExperimentalMaterial3Api` into every screen.
 */
@Composable
fun Tools123Page(
    modifier: Modifier = Modifier,
    topBar: (@Composable () -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    floatingAction: (@Composable () -> Unit)? = null,
    overlay: (@Composable () -> Unit)? = null,
    background: Color = MaterialTheme.colorScheme.background,
    sideBar: (@Composable () -> Unit)? = null,
    inlineBars: Boolean = false,
    maxContentWidth: Dp = Dp.Infinity,
    content: @Composable (PaddingValues) -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(background),
    ) {
        Row(Modifier.fillMaxSize()) {
            sideBar?.invoke()
            Column(Modifier.weight(1f).fillMaxSize()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { topBar?.invoke() }
                    if (inlineBars) Box(Modifier.weight(1f)) { bottomBar?.invoke() }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    Box(Modifier.align(Alignment.TopCenter).widthIn(max = maxContentWidth).fillMaxSize()) {
                        content(PaddingValues())
                    }
                    if (floatingAction != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(end = designMetrics().gutter, bottom = designMetrics().gapWide),
                            contentAlignment = Alignment.BottomEnd,
                        ) { floatingAction() }
                    }
                    if (overlay != null) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.BottomCenter,
                        ) { overlay() }
                    }
                }
                if (!inlineBars) bottomBar?.invoke()
            }
        }
    }
}

/**
 * The bottom action bar: a hairline, one step of `surfaceContainer`, and a row of actions. The shelf's
 * select-mode bar and the reader's toolbar both stand on this, and it carries its own window-inset pad
 * so its plate runs under the gesture bar instead of leaving a gap there.
 */
@Composable
fun Tools123CommandBar(
    modifier: Modifier = Modifier,
    fill: Color = MaterialTheme.colorScheme.surfaceContainer,
    arrangement: Arrangement.Horizontal = Arrangement.Start,
    height: Dp = designMetrics().bottomBar,
    content: @Composable RowScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(fill),
    ) {
        HorizontalDivider(thickness = designMetrics().hairline, color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(min = height)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = arrangement,
            content = content,
        )
    }
}

/**
 * The toast: one dark plate that rides up from above the bottom bar, lives 2.6s, and dismisses itself.
 * It replaces both `Snackbar` and `android.widget.Toast` in this app - the platform toast renders in
 * whatever font and radius the ROM gives it, which is the one control the app could never make match
 * its own chrome.
 */
class Tools123ToastState internal constructor() {
    var message by mutableStateOf<String?>(null)
        internal set
    var actionLabel by mutableStateOf<String?>(null)
        internal set
    internal var action: (() -> Unit)? = null
    internal var token by mutableLongStateOf(0L)
    internal var shownAt by mutableLongStateOf(0L)

    fun show(text: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
        message = text
        this.actionLabel = actionLabel
        this.action = action
        token += 1L
        shownAt = System.currentTimeMillis()
    }

    internal fun dismiss() {
        message = null
        actionLabel = null
        action = null
    }
}

@Composable
fun rememberTools123ToastState(): Tools123ToastState = remember { Tools123ToastState() }

@Composable
fun Tools123ToastHost(state: Tools123ToastState, modifier: Modifier = Modifier) {
    val message = state.message
    // A long message earns more reading time, and each new toast restarts the clock.
    LaunchedEffect(state.token) {
        val launchedToken = state.token
        val text = state.message ?: return@LaunchedEffect
        kotlinx.coroutines.delay(2600L + 18L * text.length)
        if (state.token == launchedToken) state.dismiss()
    }
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn(tween(160)) + slideInVertically(tween(240)) { it / 2 },
        exit = fadeOut(tween(140)) + slideOutVertically(tween(200)) { it / 2 },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .padding(bottom = 18.dp, start = 20.dp, end = 20.dp)
                .widthIn(max = 420.dp)
                .clip(designRadius().pill)
                .background(MaterialTheme.colorScheme.inverseSurface)
                .padding(start = 16.dp, end = if (state.actionLabel != null) 6.dp else 16.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.actionLabel != null) {
                Spacer(Modifier.width(8.dp))
                Tools123TextButton(
                    label = state.actionLabel!!,
                    onClick = {
                        state.action?.invoke()
                        state.dismiss()
                    },
                    color = MaterialTheme.colorScheme.inversePrimary,
                )
            }
        }
    }
}
