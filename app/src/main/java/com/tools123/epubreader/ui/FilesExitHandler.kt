package com.tools123.epubreader.ui

import android.app.Activity
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tools123.epubreader.R

internal class DoubleBackExit {
    private var lastPress: Long? = null

    fun press(now: Long): Boolean {
        val previous = lastPress
        if (previous != null && now - previous in 0..2000) {
            reset()
            return true
        }
        lastPress = now
        return false
    }

    fun reset() { lastPress = null }
}

@Composable
internal fun FilesExitHandler() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val gate = remember { DoubleBackExit() }
    val prompt = remember(context) { Toast.makeText(context, R.string.press_back_again_to_exit, Toast.LENGTH_SHORT) }
    DisposableEffect(lifecycle, prompt) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                gate.reset()
                prompt.cancel()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            gate.reset()
            prompt.cancel()
        }
    }
    BackHandler {
        if (gate.press(SystemClock.elapsedRealtime())) {
            prompt.cancel()
            (context as? Activity)?.finish()
        } else {
            prompt.show()
        }
    }
}
