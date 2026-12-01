package com.tools123.epubreader.data.library

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

internal data class RecycledFile(val id:String,val name:String,val original:String,val hash:String,val bytes:Long,val at:Long,val modified:Long,val books:List<String>,val state:String)

/** No expiration or background purge. Original removal follows a durable, verified copy. */
internal class FileRecycleBin(private val root:File, private val allowedRoots:List<File>) {
    private fun target(id:String,suffix:String):File {
        require(UUID.fromString(id).toString()==id)
        return File(root,"$id.$suffix")
    }
    private fun safe(file:File):File {
        // Android aliases paths (/sdcard, /storage/emulated/0 and the app's files dir can all
        // resolve through bind mounts), so compare the resolved location with the resolved roots.
        // A link that leads outside an allowed root still resolves outside it and is refused.
        val path=file.absoluteFile.normalize()
        val canonical=runCatching { path.canonicalFile }.getOrDefault(path)
        val roots=allowedRoots.map { runCatching { it.canonicalFile }.getOrDefault(it.absoluteFile.normalize()) }
        val bin=runCatching { root.canonicalFile }.getOrDefault(root.absoluteFile.normalize())
        require(roots.any { canonical.toPath().startsWith(it.toPath()) }) { "Invalid or symbolic file path" }
        require(canonical.toPath().startsWith(bin.toPath()).not()) { "Cannot recycle the recycle bin" }
        return canonical
    }
    private fun read(file:File):RecycledFile {
        val j=JSONObject(file.readText())
        return RecycledFile(j.getString("id"),j.getString("name"),j.getString("original"),j.getString("hash"),j.getLong("bytes"),j.getLong("at"),j.optLong("modified",0),
            j.getJSONArray("books").let { a->(0 until a.length()).map(a::getString) },j.getString("state"))
    }
    private fun write(row:RecycledFile) {
        root.mkdirs()
        val j=JSONObject().put("id",row.id).put("name",row.name).put("original",row.original).put("hash",row.hash)
            .put("bytes",row.bytes).put("at",row.at).put("modified",row.modified).put("books",JSONArray(row.books)).put("state",row.state)
        val temp=target(row.id,"json.tmp")
        FileOutputStream(temp).use { it.write(j.toString().toByteArray());it.fd.sync() }
        Files.move(temp.toPath(),target(row.id,"json").toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
    @Synchronized fun rows():List<RecycledFile> = root.listFiles().orEmpty().filter { it.extension=="json" }.map(::read).sortedByDescending { it.at }
    @Synchronized fun row(id:String)=read(target(id,"json"))
    @Synchronized fun move(file:File,books:List<String> = emptyList(),expected:String?=null,keeper:File?=null):RecycledFile {
        val source=safe(file)
        require(source.isFile && source.canRead() && source.parentFile?.canWrite()==true) { "File access is required to move this document" }
        val hash=sha256(source)
        require(expected==null || hash==expected) { "File changed; scan again" }
        if(keeper!=null) {
            val keep=safe(keeper)
            require(keep!=source && keep.isFile && sha256(keep)==hash) { "The retained copy changed or is missing; scan again" }
        }
        val entry=RecycledFile(UUID.randomUUID().toString(),source.name,source.path,hash,source.length(),System.currentTimeMillis(),source.lastModified(),books.distinct(),"preparing")
        write(entry)
        val payload=target(entry.id,"bin")
        FileOutputStream(payload).use { output-> source.inputStream().use { it.copyTo(output) };output.fd.sync() }
        check(payload.length()==entry.bytes && sha256(payload)==hash) { "Recycle copy verification failed; original is unchanged" }
        write(entry.copy(state="ready"))
        check(source.isFile && source.length()==entry.bytes && sha256(source)==hash) { "Source changed; original was not removed" }
        if(keeper!=null) check(keeper.isFile && sha256(keeper)==hash) { "Retained copy changed; original was not removed" }
        Files.delete(source.toPath())
        return entry.copy(state="trashed").also(::write)
    }
    @Synchronized fun restore(id:String):Pair<RecycledFile,File> {
        val entry=row(id);val original=safe(File(entry.original));val payload=target(id,"bin")
        if(entry.state.startsWith("restored:")) {
            val destination=safe(File(entry.state.removePrefix("restored:")))
            require(destination.isFile && sha256(destination)==entry.hash) { "Restored file changed; backup retained" }
            return entry to destination
        }
        // Interrupted preparation never removed the original. A user-requested restore may discard its incomplete backup.
        if(entry.state=="preparing" && original.isFile && sha256(original)==entry.hash) {
            purge(id);return entry to original
        }
        require(payload.isFile && payload.length()==entry.bytes && sha256(payload)==entry.hash) { "Recycle copy is damaged; recovery data has been retained" }
        original.parentFile!!.mkdirs()
        var destination=original;var number=1
        while(destination.exists()) {
            val extension=original.extension.let { if(it.isBlank()) "" else ".$it" }
            destination=File(original.parentFile,"${original.nameWithoutExtension} (restored ${number++})$extension")
        }
        val temp=File.createTempFile(".restore-",".part",original.parentFile)
        try {
            FileOutputStream(temp).use { output->payload.inputStream().use { it.copyTo(output) };output.fd.sync() }
            check(sha256(temp)==entry.hash)
            Files.move(temp.toPath(),destination.toPath()) // No REPLACE_EXISTING: concurrent files are never overwritten.
            if(entry.modified>0) destination.setLastModified(entry.modified)
            if(entry.books.isEmpty()) purge(id) else write(entry.copy(state="restored:${destination.path}"))
            return entry to destination
        } finally { temp.delete() }
    }
    @Synchronized fun purge(id:String) {
        row(id) // Validate and retain metadata if payload removal fails.
        Files.deleteIfExists(target(id,"bin").toPath())
        Files.deleteIfExists(target(id,"json.tmp").toPath())
        Files.delete(target(id,"json").toPath())
    }
    @Synchronized fun detachBook(book:String) {
        rows().filter { book in it.books }.forEach { entry ->
            val remaining=entry.books-book
            if(remaining.isEmpty()) purge(entry.id) else write(entry.copy(books=remaining))
        }
    }
}
internal fun sha256(file:File, check:()->Unit = {}):String {
    val digest=MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input->val buffer=ByteArray(64*1024);while(true) { check();val n=input.read(buffer);if(n<0)break;digest.update(buffer,0,n) } }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
