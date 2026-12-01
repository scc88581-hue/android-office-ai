package com.tools123.epubreader.ui.reader

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A serial, temporary engine for tools. Never borrows or changes the open reader document. */
internal object CraftTools {
    private val mutex = Mutex()
    var session by mutableStateOf<CraftSession?>(null)
        private set

    suspend fun <T> use(context: Context, engine: CraftEngine, file: File? = null, block: suspend (CraftSession) -> T): T = mutex.withLock {
        withContext(Dispatchers.Main) {
            CraftSessionCache.releaseIdleForTools()
            val active = CraftSession(context.applicationContext, file, "tool", engine, craftUiLanguageTag(context))
            session = active
            try {
                withTimeout(90_000) {
                    while (!(if (file == null) active.ready else active.loaded)) {
                        active.error?.let { error(it) }
                        delay(50)
                    }
                }
                // The canvas installs the command listener in its first UI pass.
                delay(150)
                block(active)
            } finally { session = null; active.destroy() }
        }
    }

    suspend fun officePdf(context: Context, source: File, engine: CraftEngine, target: File) = use(context, engine, source) { active ->
        write(active.command("exportPdf"), target)
    }

    suspend fun pdf(context: Context, files: List<File>, operation: String, params: JSONObject = JSONObject()): JSONObject =
        use(context, CraftEngine.PDF) { active -> request(active, files, operation, params) }

    suspend fun request(active: CraftSession, files: List<File>, operation: String, params: JSONObject = JSONObject()): JSONObject {
        require(files.size in 1..100 && files.sumOf { it.length() } <= 128L * 1024 * 1024) { "请选择 1–100 个文件，总大小不超过 128 MB" }
        val list = JSONArray()
        files.forEach { file -> list.put(JSONObject().put("name", file.name).put("url", active.input(file))) }
        return active.command("tool", params.put("operation", operation).put("files", list))
    }

    suspend fun write(result: JSONObject, target: File) = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        val temporary = File.createTempFile("craft-", ".part", target.parentFile)
        try {
            result.withReplyInput { input -> temporary.outputStream().use { output ->
                require(input.copyTo(output) > 0) { "引擎没有返回文件" }
            } }
            java.nio.file.Files.move(temporary.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
        Unit
    }
}

@Composable
fun CraftToolHost() {
    val active = CraftTools.session ?: return
    key(active) {
        AndroidView(modifier = Modifier.fillMaxSize().alpha(0f), factory = { active.web.apply {
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            onResume()
        } })
    }
}
