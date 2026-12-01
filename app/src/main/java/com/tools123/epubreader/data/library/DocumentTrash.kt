package com.tools123.epubreader.data.library

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.tools123.epubreader.data.db.BookEntity
import org.json.JSONObject
import java.io.File

/** Physical trash plus existing book tombstones; reading data stays intact until explicit permanent deletion. */
internal class DocumentTrash private constructor(private val context:Context) {
    private val publicRoot=Environment.getExternalStorageDirectory().canonicalFile
    private val booksRoot=File(context.filesDir,"books").canonicalFile
    val bin=FileRecycleBin(File(context.filesDir,"document-recycle-bin"),listOf(publicRoot,booksRoot))
    private val marks=TrashStore.get(context)
    fun rows():List<RecycledFile> = bin.rows().also { rows ->
        rows.filter { (it.state=="trashed" || (it.state=="ready" && !File(it.original).exists())) }.forEach { r->r.books.forEach { if(!marks.contains("book",it)) marks.mark("book",it) } }
    }
    fun hiddenBooks()=rows().filter { (it.state=="trashed" || (it.state=="ready" && !File(it.original).exists())) }.flatMap { it.books }.toSet()
    private fun originFile(book:BookEntity)=File(booksRoot,"${book.id}/.source-origin.json")
    fun origin(book:BookEntity):File? = runCatching {
        val file=File(JSONObject(originFile(book).readText()).getString("path"))
        file.takeIf { it.absoluteFile.normalize()==it.canonicalFile && it.toPath().startsWith(publicRoot.toPath()) }
    }.getOrNull()
    fun recordOrigin(directory:File,uri:Uri) {
        runCatching {
            val path=if(uri.scheme=="file") uri.path else context.contentResolver.query(uri,arrayOf(MediaStore.MediaColumns.DATA),null,null,null)?.use {
                if(it.moveToFirst()) it.getString(0) else null
            }
            val file=path?.let(::File) ?: return
            if(file.absoluteFile.normalize()!=file.canonicalFile || !file.toPath().startsWith(publicRoot.toPath())) return
            File(directory,".source-origin.json").writeText(JSONObject().put("path",file.path).toString())
        }
    }
    private fun notifyPath(path:String)=MediaScannerConnection.scanFile(context,arrayOf(path),null,null)
    @Synchronized fun moveBook(book:BookEntity) {
        if(rows().any { book.id in it.books && (it.state=="trashed" || (it.state=="ready" && !File(it.original).exists())) }) { marks.mark("book",book.id);return }
        val cached=File(book.filePath)
        if (!cached.isFile || (!cached.toPath().startsWith(publicRoot.toPath()) && !cached.toPath().startsWith(booksRoot.toPath()))) { marks.mark("book", book.id); return }
        val original=origin(book)
        // A changed device original is a different version: never remove it when discarding an older imported copy.
        val source=if (original == cached) cached else original?.takeIf { it.isFile && it.canRead() && cached.isFile && it.length()==cached.length() && sha256(it)==sha256(cached) } ?: cached
        bin.move(source,listOf(book.id))
        marks.mark("book",book.id)
        notifyPath(source.path)
    }
    @Synchronized fun moveDuplicate(file:File,hash:String,keeper:File,books:List<BookEntity>):RecycledFile {
        val linked=books.filter { it.filePath == file.path || origin(it)?.path==file.path }.map { it.id }
        val row=bin.move(file,linked,hash,keeper)
        linked.forEach { marks.mark("book",it) };notifyPath(file.path)
        marks.changed()
        return row
    }
    @Synchronized fun restore(id:String):Pair<RecycledFile,File> {
        val result=bin.restore(id)
        result.first.books.forEach { book ->
            kotlinx.coroutines.runBlocking {
                val dao=com.tools123.epubreader.Tools123ReaderApp.instance.container.db.bookDao()
                if(dao.byId(book)?.filePath==result.first.original) dao.sourcePath(book,result.second.path)
            }
            marks.restore("book",book)
            com.tools123.epubreader.data.repo.IndexedEpub.relocate(File(booksRoot, book), result.second)
            val origin=File(booksRoot,"$book/.source-origin.json")
            if(result.second.toPath().startsWith(publicRoot.toPath())) origin.writeText(JSONObject().put("path",result.second.path).toString())
        }
        if(result.first.books.isNotEmpty() && bin.rows().any { it.id==id }) bin.purge(id)
        notifyPath(result.second.path);marks.changed();return result
    }
    @Synchronized fun purge(id:String) { bin.purge(id);marks.changed() }
    companion object {
        @Volatile private var instance:DocumentTrash?=null
        fun get(context:Context)=instance ?: synchronized(this) { instance ?: DocumentTrash(context.applicationContext).also { instance=it } }
    }
}
