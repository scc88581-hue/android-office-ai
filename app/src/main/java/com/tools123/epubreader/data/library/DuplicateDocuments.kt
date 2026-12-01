package com.tools123.epubreader.data.library

import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.tools123.epubreader.data.document.BookFormats
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class DuplicateCopy(val id:String,val path:String,val name:String,val bytes:Long,val modified:Long,val hash:String)
internal data class DuplicateReport(val id:String,val session:String,val groups:List<List<DuplicateCopy>>,val checked:Int,val skipped:Int)
internal class DuplicateDocuments(private val context:Context) {
    private val root=File(context.filesDir,"chat-duplicates")
    private val cache=context.getSharedPreferences("duplicate_hash_cache",Context.MODE_PRIVATE)
    private fun key(file:File)=UUID.nameUUIDFromBytes("${file.path}|${file.length()}|${file.lastModified()}".toByteArray()).toString()
    private fun manifest(id:String):File { require(UUID.fromString(id).toString()==id);return File(root,"$id.json") }
    suspend fun scan(session:String,query:String,extension:String,status:(Int,Int)->Unit):DuplicateReport = withContext(Dispatchers.IO) {
        require(UUID.fromString(session).toString()==session)
        val external=Environment.getExternalStorageDirectory().canonicalFile
        val candidates=linkedMapOf<String,File>();var skipped=0
        val projection=arrayOf("_data","_display_name","relative_path")
        context.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),projection,"is_pending = 0 AND _size > 0",null,null)?.use { c ->
            var examined=0
            while(c.moveToNext()) {
                ensureActive()
                if(++examined>10000) { skipped++;break }
                val name=c.getString(1).orEmpty();val folder=c.getString(2).orEmpty()
                if(MediaIndex.skip(name,folder) || BookFormats.fromFileName(name)==null || !indexedNameMatches(name,query.take(160),extension.take(16))) continue
                val path=c.getString(0) ?: continue;val file=File(path)
                if(file.absoluteFile.normalize()!=file.canonicalFile || !file.toPath().startsWith(external.toPath()) || !file.isFile || !file.canRead()) { skipped++;continue }
                candidates.putIfAbsent(file.path,file)
                if(candidates.size>=3000) { skipped++;break }
            }
        }
        val repeatedSizes=candidates.values.groupBy { it.length() }.values.filter { it.size>1 }.flatten()
        if(cache.all.size>6000) cache.edit().clear().commit()
        val found=mutableListOf<DuplicateCopy>();var bytes=0L;var checked=0
        for(file in repeatedSizes) {
            ensureActive()
            if(file.length()>128L*1024*1024 || bytes+file.length()>512L*1024*1024) { skipped++;continue }
            bytes+=file.length();val signature=key(file);val length=file.length();val modified=file.lastModified()
            val coroutine=currentCoroutineContext()
            val hash=cache.getString(signature,null) ?: sha256(file) { coroutine.ensureActive() }.also { cache.edit().putString(signature,it).commit() }
            if(file.length()!=length || file.lastModified()!=modified) { cache.edit().remove(signature).commit();skipped++;continue }
            found+=DuplicateCopy(UUID.randomUUID().toString(),file.path,file.name,length,modified,hash)
            status(++checked,repeatedSizes.size)
        }
        val groups=found.groupBy { it.hash }.values.filter { it.size>1 }.map { it.sortedByDescending(DuplicateCopy::modified) }
        val report=DuplicateReport(UUID.randomUUID().toString(),session,groups,checked,skipped)
        root.mkdirs()
        val data=JSONObject().put("session",session).put("checked",checked).put("skipped",skipped).put("groups",JSONArray(groups.map { group ->JSONArray(group.map { copy ->
            JSONObject().put("id",copy.id).put("path",copy.path).put("name",copy.name).put("bytes",copy.bytes).put("modified",copy.modified).put("hash",copy.hash)
        }) }))
        val temp=File.createTempFile("scan-",".part",root)
        try { temp.writeText(data.toString());java.nio.file.Files.move(temp.toPath(),manifest(report.id).toPath()) } finally { temp.delete() }
        report
    }
    fun load(id:String,session:String):DuplicateReport {
        val j=JSONObject(manifest(id).readText());require(j.getString("session")==session)
        val all=j.getJSONArray("groups")
        val groups=(0 until all.length()).map { index->val group=all.getJSONArray(index);(0 until group.length()).map { i -> val r=group.getJSONObject(i)
            DuplicateCopy(r.getString("id"),r.getString("path"),r.getString("name"),r.getLong("bytes"),r.getLong("modified"),r.getString("hash"))
        } }
        return DuplicateReport(id,session,groups,j.getInt("checked"),j.getInt("skipped"))
    }
    suspend fun recycle(report:DuplicateReport,selected:Set<String>,books:List<com.tools123.epubreader.data.db.BookEntity>,progress:(String)->Unit):Pair<Set<String>,List<String>> = withContext(Dispatchers.IO) {
        val verified=load(report.id,report.session)
        require(selected.isNotEmpty() && selected.all { id->verified.groups.any { group->group.any { it.id==id } } })
        require(verified.groups.none { group->group.all { it.id in selected } }) { "Keep at least one file in every group" }
        val moved=mutableSetOf<String>();val errors=mutableListOf<String>()
        val trash=DocumentTrash.get(context)
        for(group in verified.groups) {
            val keep=group.firstOrNull { it.id !in selected && File(it.path).isFile }
            if(keep==null) {
                group.filter { it.id in selected }.forEach { errors+="${it.name}: The retained copy is missing; scan again" }
                continue
            }
            for(copy in group.filter { it.id in selected }) {
                ensureActive();progress(copy.name)
                try {
                    trash.moveDuplicate(File(copy.path),copy.hash,File(keep.path),books)
                    moved+=copy.id
                } catch(e:CancellationException) { throw e }
                catch(e:Exception) { cache.edit().remove(key(File(copy.path))).remove(key(File(keep.path))).commit();errors+="${copy.name}: ${e.message.orEmpty()}" }
            }
        }
        moved to errors
    }
}
