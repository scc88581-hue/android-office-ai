package com.tools123.epubreader.ui.reader

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tools123.epubreader.Tools123ReaderApp
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.ui.shelf.ShelfViewModel
import com.tools123.epubreader.ui.theme.Tools123ReaderTheme
import kotlinx.coroutines.flow.first

/** A document task so the PDF and its reflowed EPUB can occupy separate Android windows. */
class ComparisonReaderActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase)
        val locale = com.tools123.epubreader.core.AppUiLocale.refresh(newBase)
        if (newBase.resources.configuration.locales[0] != locale) {
            applyOverrideConfiguration(android.content.res.Configuration().apply { setLocale(locale) })
        }
    }

    companion object {
        fun open(owner: Activity, bookId: String, title: String) {
            owner.startActivity(Intent(owner, ComparisonReaderActivity::class.java).apply {
                data = Uri.Builder().scheme("nibfox").authority("comparison").appendPath(bookId).build()
                putExtra("title", title)
                addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            })
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.data?.lastPathSegment ?: return finish()
        setTaskDescription(android.app.ActivityManager.TaskDescription(intent.getStringExtra("title")))
        enableEdgeToEdge()
        val container = (application as Tools123ReaderApp).container
        setContent {
            Tools123ReaderTheme {
                var jump by rememberSaveable { mutableStateOf<String?>(null) }
                val translate = rememberBookTranslationAction(id, container)
                BackHandler { finishAndRemoveTask() }
                OfficeReaderGate(id, container, { finishAndRemoveTask() }, jump, { jump = null },
                    onOpenBook = { next -> open(this@ComparisonReaderActivity, next, "") }) {
                    ReaderScreen(id, container, jump, { jump = null }, { finishAndRemoveTask() }, { jump = it }, translate)
                }
                com.tools123.epubreader.ui.shot.FreeShotHost()
                com.tools123.epubreader.billing.ProDialogHost(this@ComparisonReaderActivity)
            }
        }
    }
}

@Composable
internal fun rememberBookTranslationAction(bookId: String, container: AppContainer): () -> Unit {
    var translateRequest by remember(bookId) { mutableStateOf(0) }
    if (translateRequest > 0) {
        val tasks: ShelfViewModel = viewModel(factory = ShelfViewModel.factory(container))
        val taskState by tasks.state.collectAsState()
        LaunchedEffect(translateRequest) {
            tasks.state.first { state -> state.books.any { it.id == bookId } || !state.loading }
            tasks.requestTranslate(bookId)
        }
        com.tools123.epubreader.ui.shelf.BookTranslationDialogs(tasks)
        val notice = taskState.toast ?: taskState.error ?: taskState.message
        val context = androidx.compose.ui.platform.LocalContext.current
        LaunchedEffect(notice) {
            if (notice != null) {
                android.widget.Toast.makeText(context, notice, android.widget.Toast.LENGTH_SHORT).show()
                tasks.consumeToast(); tasks.consumeError(); tasks.consumeMessage()
            }
        }
    }
    return { translateRequest++ }
}
