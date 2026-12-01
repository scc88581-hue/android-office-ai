package com.tools123.epubreader.ui.browser

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.library.BatchOptions
import com.tools123.epubreader.data.library.ChatFilePlan
import com.tools123.epubreader.data.library.ChatFileOperation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FileOperationSheet(plan:ChatFilePlan,busy:Boolean,error:String?,close:()->Unit,stop:()->Unit,start:(Set<String>,String,BatchOptions)->Unit,storageLabel:String?=null,save:((String)->Unit)?=null,open:(String)->Unit) {
    var selected by remember(plan.id) {mutableStateOf(setOf<String>())}
    var sheet by remember(plan.id) {mutableStateOf("1")}
    var pages by remember(plan.id) { mutableStateOf(plan.pages) }
    var password by remember(plan.id) {mutableStateOf("")}
    var repeatPassword by remember(plan.id) {mutableStateOf("")}
    val done=plan.outcomes.filter {it.result!=null}.map {it.input}.toSet()
    val active=selected-done
    ModalBottomSheet(onDismissRequest={if(!busy)close()},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.9f).navigationBarsPadding().imePadding().padding(horizontal=16.dp)) {
            Text(stringResource(plan.operation.label),style=MaterialTheme.typography.titleLarge)
            if(plan.operation in setOf(ChatFileOperation.XLSX_CSV,ChatFileOperation.XLSX_TSV)) Text(stringResource(R.string.batch_table_note),style=MaterialTheme.typography.bodySmall)
            else if(plan.operation !in setOf(ChatFileOperation.IMAGE_JPG,ChatFileOperation.IMAGE_PNG,ChatFileOperation.IMAGE_WEBP,ChatFileOperation.IMAGES_PDF,ChatFileOperation.PDF_MERGE,ChatFileOperation.PDF_EXTRACT,ChatFileOperation.PDF_OCR,ChatFileOperation.ENCRYPT,ChatFileOperation.DECRYPT,ChatFileOperation.OFFICE_PDF)) Text(stringResource(R.string.batch_reflow_note),style=MaterialTheme.typography.bodySmall)
            if(plan.operation==ChatFileOperation.IMAGES_PDF) Text(stringResource(R.string.batch_image_order),style=MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.batch_instructions),style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(vertical=8.dp))
            storageLabel?.let {Text(stringResource(R.string.batch_copy_location,it),style=MaterialTheme.typography.bodySmall)}
            if(plan.limited) Text(stringResource(R.string.batch_limited),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.error)
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=8.dp))
            error?.let {Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Text(stringResource(R.string.batch_progress,plan.outcomes.size,plan.files.size),style=MaterialTheme.typography.labelMedium)
                TextButton(enabled=!busy,onClick={selected=if(active.isEmpty())plan.files.filter {it.bytes<=128L*1024*1024 && it.id !in done}.take(20).map {it.id}.toSet() else emptySet()}) {Text(stringResource(R.string.batch_select))}
            }
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                items(plan.files,key={it.id}) { row ->
                    val outcome=plan.outcomes.firstOrNull {it.input==row.id}
                    Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(Modifier.fillMaxWidth().padding(8.dp)) {
                            Checkbox(checked=row.id in active,enabled=!busy && row.id !in done && row.bytes<=128L*1024*1024 && (active.size<20 || row.id in active),onCheckedChange={selected=if(it)selected+row.id else selected-row.id})
                            Column(Modifier.weight(1f).padding(vertical=8.dp)) {
                                Text(if (plan.operation == ChatFileOperation.PDF_MERGE && row.id in active) "${active.indexOf(row.id)+1}. ${row.name}" else row.name,style=MaterialTheme.typography.bodyLarge)
                                Text("${row.folder} · ${android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current,row.bytes)}",style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                if(outcome?.result!=null) Row {
                                    TextButton(onClick={open(outcome.result)}) {Text(stringResource(R.string.batch_open_result))}
                                    if(save!=null) TextButton(onClick={save(outcome.result)}) {Text(stringResource(R.string.batch_export_copy))}
                                }
                                outcome?.error?.let {Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
                            }
                        }
                    }
                }
                if(plan.files.isEmpty()) item {Text(stringResource(R.string.batch_empty),Modifier.padding(vertical=20.dp))}
            }
            if(plan.operation in setOf(ChatFileOperation.XLSX_CSV,ChatFileOperation.XLSX_TSV) && !busy) OutlinedTextField(value=sheet,onValueChange={sheet=it.filter(Char::isDigit).take(4)},label={Text(stringResource(R.string.batch_sheet))},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth())
            if (plan.operation == ChatFileOperation.PDF_EXTRACT && !busy) {
                OutlinedTextField(value=pages,onValueChange={pages=it.take(160)},label={Text(stringResource(R.string.tools_pages_hint))},singleLine=true,modifier=Modifier.fillMaxWidth())
            }
            if(plan.operation.needsPassword && !busy) {
                Text(stringResource(R.string.batch_password_notice),style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(value=password,onValueChange={password=it},label={Text(stringResource(R.string.batch_password))},singleLine=true,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),modifier=Modifier.fillMaxWidth())
                if(plan.operation==ChatFileOperation.ENCRYPT) OutlinedTextField(value=repeatPassword,onValueChange={repeatPassword=it},label={Text(stringResource(R.string.batch_password_again))},singleLine=true,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),modifier=Modifier.fillMaxWidth())
            }
            if(busy) Button(onClick=stop,modifier=Modifier.fillMaxWidth().padding(vertical=12.dp)) {Text(stringResource(R.string.batch_stop))}
            else if(plan.files.isNotEmpty() && done.size==plan.files.size) Button(onClick=close,modifier=Modifier.fillMaxWidth().padding(vertical=12.dp)) {Text(stringResource(R.string.batch_done))}
            else Button(onClick={val secret=password;password="";repeatPassword="";start(active,secret,BatchOptions(sheet.toIntOrNull()?.coerceAtLeast(1) ?: 1,pages))},enabled=active.isNotEmpty() && (plan.operation != ChatFileOperation.PDF_MERGE || active.size >= 2) && (plan.operation != ChatFileOperation.PDF_EXTRACT || pages.isNotBlank()) && (!plan.operation.needsPassword || (password.isNotEmpty() && (plan.operation!=ChatFileOperation.ENCRYPT || password==repeatPassword))),modifier=Modifier.fillMaxWidth().padding(vertical=12.dp)) {Text(stringResource(R.string.batch_start,active.size))}
        }
    }
}
