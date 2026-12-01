package com.tools123.epubreader.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import com.tools123.epubreader.data.db.BookEntity
import com.tools123.epubreader.ui.reader.CraftEngine
import com.tools123.epubreader.ui.reader.CraftReader
import java.io.File

/** Debug-only fixture entry; exercises the same Compose reader and session cache as the shelf. */
class CraftBenchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val file = File(requireNotNull(intent.getStringExtra("path")))
        val format = requireNotNull(com.tools123.epubreader.data.document.BookFormats.fromFileName(file.name))
        val engine = requireNotNull(CraftEngine.forFormat(format))
        val book = BookEntity(file.path, file.nameWithoutExtension, null, null, null, file.path, 0, 0, 0, format = format.name.lowercase())
        setContent { MaterialTheme { CraftReader(book, { finish() }, engine, {}) } }
    }
}
