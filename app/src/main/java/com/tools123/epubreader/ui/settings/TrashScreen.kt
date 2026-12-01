package com.tools123.epubreader.ui.settings

import com.tools123.epubreader.ui.i18n.uiText
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.data.library.TrashStore
import com.tools123.epubreader.data.library.DocumentTrash
import com.tools123.epubreader.ui.design.*
import com.tools123.epubreader.R
import kotlinx.coroutines.*
import java.io.File

private data class TrashRow(val id:String,val title:String,val path:String,val at:Long,val physical:Boolean,val books:List<String>)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrashScreen(container:AppContainer,onBack:()->Unit) {
    val context=LocalContext.current
    val store=remember {TrashStore.get(context)}
    val physical=remember {DocumentTrash.get(context)}
    val revision by store.changes.collectAsState()
    val scope=rememberCoroutineScope()
    var rows by remember {mutableStateOf<List<TrashRow>>(emptyList())}
    var pending by remember {mutableStateOf<List<TrashRow>?>(null)}
    var busy by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf<String?>(null)}
    var category by rememberSaveable {mutableStateOf(0)}
    var selecting by remember {mutableStateOf(false)}
    var selectedIds by remember {mutableStateOf<Set<String>>(emptySet())}
    val toast = rememberTools123ToastState()
    LaunchedEffect(revision) {
        try {
            rows=withContext(Dispatchers.IO) {
                val covered=physical.rows().flatMap {it.books}.toSet()
                val deletedBooks = container.books.trashed().associateBy { it.id }
                val legacy = deletedBooks.values
                // Upgrade old hidden-only entries without deleting their reading data.
                legacy.filter {it.id !in covered && File(it.filePath).isFile}.forEach { book ->
                    try { physical.moveBook(book) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { android.util.Log.w("DocumentTrash", "Legacy entry retained", e) }
                }
                val current=physical.rows()
                val known=current.flatMap {it.books}.toSet()
                (current.map { row ->
                    val book = row.books.singleOrNull()?.let(deletedBooks::get)
                    val title = if (book != null && row.original == book.filePath) {
                        val ext = File(row.original).extension
                        if (ext.isEmpty() || book.title.endsWith(".$ext", true)) book.title else "${book.title}.$ext"
                    } else row.name
                    TrashRow(row.id,title,row.original,row.at,true,row.books)
                }+
                    legacy.filter {it.id !in known}.map {TrashRow(it.id,it.title,it.filePath,store.time("book",it.id),false,listOf(it.id))}).sortedByDescending {it.at}
            }
            selectedIds=selectedIds.intersect(rows.map {it.id}.toSet())
            if(selectedIds.isEmpty()) selecting=false
        } catch(e:CancellationException) {throw e}
        catch(e:Exception) {error=e.message}
    }
    fun endSelecting() {selecting=false;selectedIds=emptySet()}
    fun toggle(row:TrashRow) {
        selectedIds=if(row.id in selectedIds) {
            val next=selectedIds-row.id
            if(next.isEmpty()) selecting=false
            next
        } else selectedIds+row.id
    }
    fun restore(targets:List<TrashRow>) {
        if(busy||targets.isEmpty())return
        busy=true;error=null
        scope.launch {
            var restored=0
            var failure:String?=null
            try {
                withContext(NonCancellable+Dispatchers.IO) {
                    targets.forEach {row ->
                        try {
                            if(row.physical) physical.restore(row.id) else row.books.forEach {container.books.restore(it)}
                            restored++
                        } catch(e:Exception) {failure=e.message}
                    }
                }
                failure?.let {error=it}
                if(restored==1) toast.show(uiText(R.string.trash_restored_one,targets.first().title))
                else if(restored>1) toast.show(uiText(R.string.trash_restored_many,restored))
                endSelecting()
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {error=e.message}
            finally {busy=false}
        }
    }
    fun purge(targets:List<TrashRow>) {
        if(busy||targets.isEmpty())return
        busy=true;error=null
        scope.launch {
            try {
                withContext(NonCancellable+Dispatchers.IO) {
                    targets.forEach {row ->
                        row.books.forEach {container.bookTasks.cancelAndWait(it)}
                        if(row.physical) physical.purge(row.id)
                        row.books.forEach {container.books.permanentlyDelete(it)}
                    }
                }
                if(targets.size==1) toast.show(uiText(R.string.trash_purged_one,targets.first().title))
                else toast.show(uiText(R.string.trash_purged_many,targets.size))
                endSelecting()
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {error=e.message}
            finally {busy=false}
        }
    }
    val selectedRows=rows.filter {it.id in selectedIds}
    Tools123Page(topBar={
        Tools123BackBar(uiText(R.string.ui_trash),onBack={if(selecting) endSelecting() else onBack()})
    }, overlay={Tools123ToastHost(toast)}) {
        Column(Modifier.fillMaxSize()) {
            androidx.compose.material3.TabRow(selectedTabIndex=category) {
                listOf(R.string.trash_category_files,R.string.trash_category_translations).forEachIndexed { index,label ->
                    androidx.compose.material3.Tab(selected=category==index,onClick={category=index;endSelecting()},text={Text(uiText(label))})
                }
            }
            if(category==1) TranslationTrash(container.translationCacheStore) else {
                LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    item {Text(uiText(R.string.trash_physical_notice),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    if(rows.isNotEmpty()) item {
                        Row(Modifier.fillMaxWidth().padding(top=4.dp),verticalAlignment=Alignment.CenterVertically) {
                            if(selectedRows.isNotEmpty()) {
                                Tools123TextButton(uiText(R.string.trash_restore_selected,selectedRows.size),onClick={restore(selectedRows)},enabled=!busy)
                            } else {
                                Tools123TextButton(uiText(R.string.trash_restore_all),onClick={restore(rows)},enabled=!busy)
                            }
                            Spacer(Modifier.weight(1f))
                            if(selectedRows.isNotEmpty()) {
                                Tools123TextButton(uiText(R.string.trash_delete_selected,selectedRows.size),onClick={if(!busy) pending=selectedRows},enabled=!busy,color=MaterialTheme.colorScheme.error)
                            } else {
                                Tools123TextButton(uiText(R.string.trash_delete_all),onClick={if(!busy) pending=rows.toList()},enabled=!busy,color=MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    if(rows.isEmpty()) item {Text(uiText(R.string.ui_trash_is_empty),Modifier.padding(vertical=32.dp))}
                    if(busy) item {Tools123Spinner(size=24.dp)}
                    error?.let {item {Text(it,color=MaterialTheme.colorScheme.error)}}
                    items(rows,key={it.id}) { row ->
                        Row(Modifier.fillMaxWidth()
                            .combinedClickable(onClick={if(selecting) toggle(row)},onLongClick={if(!busy&&!selecting) {selecting=true;selectedIds=selectedIds+row.id}})
                            .padding(vertical=4.dp),
                            verticalAlignment=Alignment.CenterVertically) {
                            if(selecting) {
                                Tools123Checkbox(checked=row.id in selectedIds,onCheckedChange={toggle(row)},enabled=!busy,description=row.title)
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(row.title,Modifier.weight(1f).padding(end=8.dp),style=MaterialTheme.typography.titleMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                            if(!selecting) {
                                Tools123IconAction(Tools123Icons.undo,uiText(R.string.ui_restore),onClick={restore(listOf(row))},enabled=!busy,iconSize=20.dp)
                                Tools123IconAction(Tools123Icons.trash,uiText(R.string.ui_delete_permanently),onClick={purge(listOf(row))},enabled=!busy,tint=MaterialTheme.colorScheme.error,iconSize=20.dp)
                            }
                        }
                        Tools123Divider()
                    }
                }
            }
        }
    }
    pending?.let { targets ->
        Tools123Dialog(onDismiss={pending=null},title=uiText(R.string.ui_delete_permanently_1c7676),message=uiText(R.string.trash_batch_confirm,targets.size),
            confirmLabel=uiText(R.string.ui_delete_permanently),dismissLabel=uiText(R.string.action_cancel),destructive=true,onDialogDismiss={pending=null},onConfirm={pending=null;purge(targets)})
    }
}
