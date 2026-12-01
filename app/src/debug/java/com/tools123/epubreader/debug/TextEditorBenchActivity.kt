package com.tools123.epubreader.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import com.tools123.epubreader.Tools123ReaderApp
import com.tools123.epubreader.ui.editor.EditorScreen
import java.io.File

/** Synthetic file entry for the production editor, excluded from release. */
class TextEditorBenchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = File(requireNotNull(intent.getStringExtra("path")))
        val container = (application as Tools123ReaderApp).container
        setContent { MaterialTheme {
            var id by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                val book = container.importer.importFromFile(source, source.name).book
                android.util.Log.i("TextEditorTest", "FILE ${book.filePath}")
                id = book.id
            }
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                id?.let { EditorScreen(it, container, { finish() }) }
            }
        } }
    }
}
