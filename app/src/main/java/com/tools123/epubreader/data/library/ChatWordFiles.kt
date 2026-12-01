package com.tools123.epubreader.data.library

import android.content.Context
import androidx.core.content.FileProvider
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.net.*
import com.tools123.epubreader.data.offline.ChatMessage
import com.tools123.epubreader.ui.reader.CraftEngine
import com.tools123.epubreader.ui.reader.CraftTools
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Durable, session-scoped copies. The model only receives opaque IDs, never filesystem paths. */
internal class ChatWordFiles(private val context: Context) {
    private val root get() = File(context.filesDir,"chat-word-files").also { it.mkdirs() }
    private fun uuid(value: String): String = UUID.fromString(value).toString().also { require(it == value) }
    private fun metadata(id: String) = File(root,"${uuid(id)}.json")
    fun source(id: String, session: String): Pair<File,String> {
        val meta = JSONObject(metadata(id).readText())
        require(meta.getString("session") == uuid(session)) { "This document belongs to another conversation" }
        val file = File(root,"${uuid(id)}.docx")
        require(file.isFile) { "This generated document is no longer available" }
        return file to meta.getString("name")
    }
    suspend fun open(id: String, container: AppContainer): String = withContext(Dispatchers.IO) {
        val metaFile = metadata(id)
        val meta = JSONObject(metaFile.readText())
        val saved = meta.optString("book").takeIf { it.isNotEmpty() }?.let { container.books.book(it) }
        if (saved != null) return@withContext saved.id
        val file = source(id,meta.getString("session")).first
        val book = container.importer.importFromFile(file,meta.getString("name")).book
        meta.put("book",book.id); metaFile.writeText(meta.toString())
        book.id
    }
    suspend fun generate(session: String, api: OnlineAiClient, config: OnlineAiConfig, history: List<ChatMessage>,
        first: ModelToolCall, sourceEvidence: String? = null, status: (Int) -> Unit): String {
        uuid(session)
        return withTimeout(8 * 60_000L) {
            val title = (first.arguments["cover_title"] as? JsonPrimitive)?.content?.trim()?.takeIf(String::isNotEmpty)
            val seed = title?.let { File.createTempFile("report-cover-", ".docx", context.cacheDir) }
            try {
                if (seed != null) withContext(Dispatchers.IO) {
                    com.tools123.epubreader.data.document.OfficeWriters.writeDocx(seed, listOf(""), title)
                }
                CraftTools.use(context,CraftEngine.WORD,seed) { active ->
                    active.command("mode", JSONObject().put("editing", true))
                    WordChat.run(api,config,history,null,first,sourceEvidence,status) { operation,args ->
                        if (operation != "finish") {
                            active.command("aiDocument",JSONObject(args.toString()).put("operation",operation)).toString()
                        } else {
                            currentCoroutineContext().ensureActive()
                            val id = UUID.randomUUID().toString()
                            val filename = args["name"]?.toString()?.let { org.json.JSONTokener(it).nextValue() as? String }
                                .orEmpty().substringAfterLast('/').substringAfterLast('\\').replace(Regex("[\\p{Cntrl}<>:\"|?*]"),"_")
                                .removeSuffix(".docx").take(90).ifBlank { "Document" } + ".docx"
                            val file = File(root,"$id.docx")
                            val meta = metadata(id)
                            try {
                                CraftTools.write(active.command("aiExport"),file)
                                withContext(Dispatchers.IO) {
                                    FileAiContent.validateOfficeArchive(file)
                                    currentCoroutineContext().ensureActive()
                                    meta.writeText(JSONObject().put("session",session).put("name",filename).toString())
                                }
                                JSONObject().put("id",id).put("name",filename).put("bytes",file.length()).toString()
                            } catch (e: Exception) { file.delete(); meta.delete(); throw e }
                        }
                    }
                }
            } finally { seed?.delete() }
        }
    }
}
