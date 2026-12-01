package com.tools123.epubreader.data.offline

import com.tools123.epubreader.data.library.ChatDocument
import android.content.Context
import android.util.AtomicFile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

data class ChatSession(val id: String, val title: String, val messages: List<ChatMessage>, val updated: Long, val deleted: Boolean = false, val summary: String = "", val compressedThrough: Int = 0, val document: ChatDocument? = null)
class ChatHistoryStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "ai-chat-history.json"))
    private val mutex = Mutex()
    private fun read(): List<ChatSession> {
        val input = try { file.openRead() } catch (_: java.io.FileNotFoundException) { return emptyList() }
        val array = JSONArray(input.bufferedReader().use { it.readText() })
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i); val messages = o.getJSONArray("messages")
            ChatSession(o.getString("id"), o.getString("title"), (0 until messages.length()).map { j ->
                val m = messages.getJSONObject(j); ChatMessage(m.getString("role"), m.getString("text"))
            }, o.getLong("updated"), o.optBoolean("deleted"), o.optString("summary"), o.optInt("compressedThrough"),
                o.optJSONObject("document")?.let { ChatDocument(it.getString("name"), it.getString("text")) })
        }
    }
    private fun write(items: List<ChatSession>) {
        val array = JSONArray()
        items.forEach { s ->
            val messages = JSONArray(); s.messages.forEach { messages.put(JSONObject().put("role", it.role).put("text", it.text)) }
            array.put(JSONObject().put("id", s.id).put("title", s.title).put("messages", messages).put("updated", s.updated).put("deleted", s.deleted).put("summary", s.summary).put("compressedThrough", s.compressedThrough)
                .put("document", s.document?.let { JSONObject().put("name", it.name).put("text", it.text) }))
        }
        val output = file.startWrite()
        try { output.write(array.toString().toByteArray(Charsets.UTF_8)); file.finishWrite(output) }
        catch (e: Throwable) { file.failWrite(output); throw e }
    }
    suspend fun list(): List<ChatSession> = withContext(Dispatchers.IO) { mutex.withLock { read().filterNot { it.deleted }.sortedByDescending { it.updated } } }
    suspend fun save(session: ChatSession) = withContext(Dispatchers.IO) { mutex.withLock {
        val all = read(); write(all.filterNot { it.id == session.id } + session)
    } }
    suspend fun delete(id: String) = withContext(Dispatchers.IO) { mutex.withLock {
        write(read().map { if (it.id == id) it.copy(deleted = true) else it })
    } }
}
