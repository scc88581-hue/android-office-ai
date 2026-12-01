package com.tools123.epubreader.data.library

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.data.document.BookFormats
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.Locale
import java.util.UUID

internal data class IndexedChatFile(val name: String, val uri: String, val folder: String, val size: Long,
    val modified: Long, val book: String? = null)

/** Searches existing catalog rows only. Never recursively scans storage or accepts model paths. */
internal class ChatIndexedFiles(private val context: Context, private val container: AppContainer) {
    private val root get() = File(context.filesDir,"chat-indexed-files").also { it.mkdirs() }
    private fun metadata(id: String): File {
        require(UUID.fromString(id).toString()==id)
        return File(root,"$id.json")
    }
    suspend fun search(session: String, query: String, extension: String, after: Long, operation:ChatFileOperation?=null): List<JSONObject> = withContext(Dispatchers.IO) {
        require(UUID.fromString(session).toString()==session)
        require(query.length<=160 && extension.length<=16)
        val matches=linkedMapOf<String,IndexedChatFile>()
        fun add(row: IndexedChatFile) {
            if ((operation==null || operation.supports(row.name)) && row.size>0 && row.modified>=after && indexedNameMatches(row.name,query,extension)) matches.putIfAbsent(row.uri,row)
        }
        val books=container.books.books()
        val trash=TrashStore.get(context)
        for(book in books) {
            val source=File(book.filePath)
            if(!source.isFile || !source.canRead()) continue
            val suffix=source.extension.ifBlank { book.format }
            val name=if(book.title.endsWith(".$suffix",true)) book.title else "${book.title}.$suffix"
            add(IndexedChatFile(name,Uri.fromFile(source).toString(),context.getString(com.tools123.epubreader.R.string.chat_files_library),source.length(),source.lastModified(),book.id))
        }
        val collection=MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection=arrayOf("_id","_display_name","_size","date_modified","relative_path")
        // SQL filters are bound, escaped literals. The system index is searched, not directory trees.
        val terms=indexedTerms(query)
        val clauses=mutableListOf("is_pending = 0", "_size > 0", "date_modified >= ?")
        val args=mutableListOf((after/1000).toString())
        fun literal(s:String)=s.replace("\\","\\\\").replace("%","\\%").replace("_","\\_")
        for(term in terms) { clauses+="_display_name LIKE ? ESCAPE '\\'";args+="%${literal(term)}%" }
        if(extension.isNotBlank()) { clauses+="_display_name LIKE ? ESCAPE '\\'";args+="%.${literal(extension.removePrefix(".").lowercase(Locale.ROOT))}" }
        try {
            context.contentResolver.query(collection,projection,clauses.joinToString(" AND "),args.toTypedArray(),"date_modified DESC")?.use { cursor ->
                var inspected=0
                while(cursor.moveToNext() && inspected++<5000) {
                    val name=cursor.getString(1).orEmpty();val folder=cursor.getString(4).orEmpty()
                    if(MediaIndex.skip(name,folder) || (BookFormats.fromFileName(name)==null && operation?.supports(name)!=true)) continue
                    val uri=ContentUris.withAppendedId(collection,cursor.getLong(0)).toString()
                    if(trash.contains("file",uri)) continue
                    add(IndexedChatFile(name,uri,folder,cursor.getLong(2),cursor.getLong(3)*1000))
                }
            }
        } catch (_: SecurityException) { /* App library remains searchable without media access. */ }
        matches.values.sortedByDescending { it.modified }.take(30).map { row ->
            val id=UUID.nameUUIDFromBytes("$session:${row.uri}".toByteArray()).toString()
            val meta=JSONObject().put("session",session).put("name",row.name).put("uri",row.uri)
                .put("folder",row.folder).put("size",row.size).put("modified",row.modified).put("book",row.book)
            val temp=File.createTempFile("grant-",".part",root)
            try { temp.writeText(meta.toString());java.nio.file.Files.move(temp.toPath(),metadata(id).toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
            finally { temp.delete() }
            JSONObject().put("id",id).put("name",row.name).put("folder",row.folder).put("bytes",row.size)
                .put("modified",row.modified).put("attachable",row.size<=FileAiContent.MAX_BYTES && canAttach(row.name))
        }
    }
    private fun resolve(id: String, session: String): JSONObject {
        val meta=JSONObject(metadata(id).readText())
        require(meta.getString("session")==session) { context.getString(com.tools123.epubreader.R.string.chat_files_unavailable) }
        val book=meta.optString("book")
        require(book.isEmpty() || !TrashStore.get(context).contains("book",book)) { context.getString(com.tools123.epubreader.R.string.chat_files_unavailable) }
        return meta
    }
    suspend fun open(id: String, session: String): String = withContext(Dispatchers.IO) {
        val meta=resolve(id,session)
        meta.optString("book").takeIf { it.isNotEmpty() }?.let { key ->
            val book=container.books.book(key) ?: error(context.getString(com.tools123.epubreader.R.string.chat_files_unavailable))
            require(File(book.filePath).isFile) { context.getString(com.tools123.epubreader.R.string.chat_files_unavailable) }
            return@withContext key
        }
        container.importer.importFromUri(Uri.parse(meta.getString("uri")),meta.getString("name")).book.id
    }
    suspend fun stage(id:String,session:String,target:File):String = withContext(Dispatchers.IO) {
        val meta=resolve(id,session)
        context.contentResolver.openInputStream(Uri.parse(meta.getString("uri")))?.use { input ->
            target.outputStream().use { output ->
                val buffer=ByteArray(65536);var total=0L
                while(true) { kotlinx.coroutines.currentCoroutineContext().ensureActive();val n=input.read(buffer);if(n<0)break;total+=n;require(total<=128L*1024*1024) { "File exceeds 128 MB" };output.write(buffer,0,n) }
            }
        } ?: error(context.getString(com.tools123.epubreader.R.string.chat_files_unavailable))
        meta.getString("name")
    }
    suspend fun attachment(id: String, session: String): JSONObject = withContext(Dispatchers.IO) {
        val meta=resolve(id,session);val name=meta.getString("name")
        require(canAttach(name)) { context.getString(com.tools123.epubreader.R.string.chat_files_preview_only) }
        val bytes=context.contentResolver.openInputStream(Uri.parse(meta.getString("uri")))?.use { input ->
            val output=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
            while(output.size()<=FileAiContent.MAX_BYTES) {
                val n=input.read(buffer,0,minOf(buffer.size,FileAiContent.MAX_BYTES+1-output.size()))
                if(n<0) break
                output.write(buffer,0,n)
            }
            output.toByteArray()
        } ?: error(context.getString(com.tools123.epubreader.R.string.chat_files_unavailable))
        require(bytes.size<=FileAiContent.MAX_BYTES) { context.getString(com.tools123.epubreader.R.string.chat_files_large) }
        JSONObject().put("session",session).put("name",name).put("data",android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP))
            .put("mime",android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.').lowercase(Locale.ROOT)) ?: "application/octet-stream")
    }
    private fun canAttach(name:String)=name.substringAfterLast('.').lowercase(Locale.ROOT) in FileAiContent.textExtensions+setOf("doc","docx","pdf","xlsx","pptx","html","htm","xhtml")
}
internal fun indexedTerms(query:String)=Normalizer.normalize(query,Normalizer.Form.NFKC).lowercase(Locale.ROOT).trim().split(Regex("\\s+")).filter { it.isNotBlank() }.take(12)
internal fun indexedNameMatches(name:String,query:String,extension:String):Boolean {
    val folded=Normalizer.normalize(name,Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    return indexedTerms(query).all { it in folded } && (extension.isBlank() || folded.endsWith("."+extension.removePrefix(".").lowercase(Locale.ROOT)))
}
