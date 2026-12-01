package com.tools123.epubreader.ui.reader

import com.tools123.epubreader.ui.i18n.uiText

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.data.db.documentFormat
import com.tools123.epubreader.data.prefs.ReadingStyle
import kotlinx.coroutines.CancellationException

/** Select the embedded renderer before creating the text ReaderViewModel. */
@Composable
fun OfficeReaderGate(bookId: String, container: AppContainer, onBack: () -> Unit, jump: String? = null, onJumpConsumed: () -> Unit = {}, onSearch: (() -> Unit)? = null, onOpenBook: (String) -> Unit = {}, reader: @Composable () -> Unit) {
    var book by remember(bookId) { mutableStateOf<BookEntity?>(null) }
    var loaded by remember(bookId) { mutableStateOf(false) }
    var failure by remember(bookId) { mutableStateOf(false) }
    var retry by remember(bookId) { mutableIntStateOf(0) }
    val readingStyle by container.settings.readingStyle.collectAsState(initial = ReadingStyle())
    val currentBack by rememberUpdatedState(onBack)
    LaunchedEffect(bookId, retry) {
        try {
            book = container.books.book(bookId)
            loaded = true
            if (book == null) currentBack()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Log.e("CraftReader", "Cannot resolve document $bookId", e); failure = true }
    }
    val document = book
    if (loaded && document != null) {
        val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        DisposableEffect(document.id, lifecycleOwner) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) container.books.readerClosed(document)
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                container.books.readerClosed(document)
            }
        }
        if (document.documentFormat == com.tools123.epubreader.data.document.BookFormat.JSON) {
            JsonReader(document, onBack, onOpened = { container.books.open(document.id) })
            return
        }
        val engine = CraftEngine.forFormat(document.documentFormat)
        if (engine == null) reader()
        else CraftReader(document, onBack, engine, readingStyle = readingStyle, jumpPage = jump?.takeIf { it.startsWith("@page:") }?.substringAfter(":")?.substringBefore("#")?.toIntOrNull(),
            jumpFraction = jump?.substringAfter("#y=", "")?.toDoubleOrNull() ?: 0.0, onJumpConsumed = onJumpConsumed, onSearch = onSearch, onOpened = { container.books.open(document.id) }, container = container,
            onOpenBook = onOpenBook)
        return
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (failure) {
                Text(uiText(com.tools123.epubreader.R.string.label_could_not_read_file_information))
                TextButton(onClick = { failure = false; retry++ }) { Text(uiText(com.tools123.epubreader.R.string.action_retry)) }
            } else CircularProgressIndicator()
            TextButton(onClick = onBack) { Text(uiText(com.tools123.epubreader.R.string.action_back)) }
        }
    }
}
