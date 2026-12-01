package com.tools123.epubreader.ui.shelf

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.Tools123ReaderApp
import com.tools123.epubreader.data.library.*
import com.tools123.epubreader.ui.browser.FileOperationSheet
import kotlinx.coroutines.*
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalFileConversion(source:File,name:String,onOpen:(String)->Unit,onClose:()->Unit) {
    val context=LocalContext.current
    val operations=remember {ChatFileOperations(context,Tools123ReaderApp.instance.container)}
    val scope=rememberCoroutineScope()
    var plan by remember {mutableStateOf<ChatFilePlan?>(null)}
    var history by remember {mutableStateOf(emptyList<ChatFilePlan>())}
    var busy by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf<String?>(null)}
    var job by remember {mutableStateOf<Job?>(null)}
    var batchOcr by remember { mutableStateOf<BatchOcrProgress?>(null) }
    var preview by remember {mutableStateOf<File?>(null)}
    var export by remember {mutableStateOf<File?>(null)}
    LaunchedEffect(plan?.id,busy) {if(!busy)history=operations.localPlans(source)}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {result->
        val uri=result.data?.data;val file=export;export=null
        if(result.resultCode==Activity.RESULT_OK && uri!=null && file!=null) scope.launch {
            try {withContext(Dispatchers.IO) {context.contentResolver.openOutputStream(uri)?.use {out->file.inputStream().use {it.copyTo(out)}} ?: error("Cannot write output")}
                android.widget.Toast.makeText(context,context.getString(R.string.batch_saved),android.widget.Toast.LENGTH_SHORT).show()
            } catch(e:Exception) {error=context.getString(R.string.batch_failed)}
        }
    }
    fun result(id:String,save:Boolean) {val active=plan ?: return
        scope.launch {try {
            val (file,meta)=withContext(Dispatchers.IO) {operations.result(id,active.session)}
            val ext=meta.getString("extension")
            if(save || ext in setOf("csv","tsv","zip")) {
                export=file;picker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream").putExtra(Intent.EXTRA_TITLE,meta.getString("name")))
            } else if(ext in setOf("jpg","png","webp")) preview=file
            else if(meta.optBoolean("encrypted")) plan=operations.decryptPlan(id,active.session)
            else {val book=operations.open(id,active.session);onOpen(book);onClose()}
        } catch(e:CancellationException) {throw e} catch(e:Exception) {error=context.getString(R.string.batch_failed)} }
    }
    val active=plan
    if(active==null) ModalBottomSheet(onDismissRequest={if(!busy)onClose()},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max=620.dp).navigationBarsPadding(),contentPadding=PaddingValues(16.dp)) {
            item {Text(stringResource(R.string.batch_choose_format),style=MaterialTheme.typography.titleLarge);Text(name,style=MaterialTheme.typography.bodyMedium);Text(stringResource(R.string.batch_copy_explanation),style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(vertical=12.dp))}
            if(busy)item {LinearProgressIndicator(Modifier.fillMaxWidth())}
            error?.let {item {Text(it,color=MaterialTheme.colorScheme.error)}}
            items(ChatFileOperation.entries.filter {it.supports(name) && it != ChatFileOperation.PDF_MERGE}) {operation->
                TextButton(enabled=!busy,onClick={busy=true;error=null;scope.launch {try {plan=operations.prepareLocal(source,name,operation)} catch(e:Exception) {error=context.getString(R.string.batch_failed)} finally {busy=false}}},modifier=Modifier.fillMaxWidth()) {Text(stringResource(operation.label),Modifier.fillMaxWidth())}
            }
            if(history.isNotEmpty())item {HorizontalDivider();Text(stringResource(R.string.batch_recent_copies),style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(vertical=12.dp))}
            items(history,key={it.id}) {entry->TextButton(onClick={plan=entry;error=null},modifier=Modifier.fillMaxWidth()) {Text(stringResource(entry.operation.label)+" · "+operations.folder(entry),Modifier.fillMaxWidth())}}
        }
    } else FileOperationSheet(active,busy,error,close={plan=null;error=null},stop={job?.cancel()},start={selected,password,options->
        busy=true;error=null;job=scope.launch {
            try {operations.run(active.id,active.session,selected,password,options,{batchOcr=it}) {plan=it}}
            catch(e:CancellationException) {error=context.getString(R.string.batch_stopped)}
            catch(e:Exception) {error=context.getString(R.string.batch_failed)}
            finally {batchOcr=null;busy=false;job=null}
        }
    },storageLabel=operations.folder(active),save={result(it,true)},open={result(it,false)})
    batchOcr?.let { com.tools123.epubreader.ui.tools.PdfOcrProgressDialog(it.progress,it.preview) { job?.cancel() } }
    preview?.let {FolderImageViewer(it) {preview=null}}
}
