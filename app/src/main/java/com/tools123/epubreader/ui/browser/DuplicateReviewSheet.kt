package com.tools123.epubreader.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tools123.epubreader.R
import com.tools123.epubreader.data.library.DuplicateReport
import java.io.File
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DuplicateReviewSheet(report:DuplicateReport,busy:Boolean,moved:Set<String>,error:String?,close:()->Unit,open:(String)->Unit,confirm:(Set<String>)->Unit) {
    var selected by remember(report.id) { mutableStateOf(setOf<String>()) }
    var asking by remember { mutableStateOf(false) }
    val active=selected-moved
    ModalBottomSheet(onDismissRequest={if(!busy)close()},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.9f).navigationBarsPadding().padding(horizontal=16.dp)) {
            Text(stringResource(R.string.duplicates_title),style=MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.duplicates_instructions),style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(vertical=8.dp))
            Text(stringResource(R.string.duplicates_scanned,report.checked,report.skipped),style=MaterialTheme.typography.labelMedium)
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=8.dp))
            error?.let { Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall) }
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                report.groups.forEachIndexed { index,group ->
                    item(key="group-$index") { Text(stringResource(R.string.duplicates_group,index+1,group.size),style=MaterialTheme.typography.titleSmall,modifier=Modifier.padding(top=12.dp)) }
                    items(group,key={it.id}) { row ->
                        val unavailable=row.id in moved || !File(row.path).isFile
                        val remaining=group.count { it.id !in moved && File(it.path).isFile }
                        val selectedInGroup=group.count { it.id in active }
                        val canSelect=!busy && !unavailable && (row.id in active || selectedInGroup<remaining-1)
                        Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerLow) {
                            Row(Modifier.fillMaxWidth().padding(8.dp)) {
                                Checkbox(checked=row.id in active,enabled=canSelect,onCheckedChange={ selected=if(it)selected+row.id else selected-row.id })
                                Column(Modifier.weight(1f).padding(vertical=8.dp).clickable(enabled=!busy && !unavailable) { open(row.id) }) {
                                    Text(row.name,style=MaterialTheme.typography.bodyLarge)
                                    Text(File(row.path).parent.orEmpty(),style=MaterialTheme.typography.bodySmall)
                                    Text("${row.bytes/1024} KB · ${DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(row.modified))}",style=MaterialTheme.typography.labelSmall)
                                    if(unavailable) Text(stringResource(R.string.duplicates_moved),color=MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
                if(report.groups.isEmpty()) item { Text(stringResource(R.string.duplicates_none),Modifier.padding(vertical=24.dp)) }
            }
            Button(onClick={asking=true},enabled=!busy && active.isNotEmpty(),modifier=Modifier.fillMaxWidth().padding(vertical=12.dp)) {
                Text(stringResource(R.string.duplicates_move_count,active.size))
            }
        }
    }
    if(asking) AlertDialog(onDismissRequest={asking=false},title={Text(stringResource(R.string.duplicates_confirm_title))},
        text={Text(stringResource(R.string.duplicates_confirm,active.size)+"\n\n"+report.groups.flatten().filter { it.id in active }.take(8).joinToString("\n") { it.name })},
        confirmButton={TextButton(onClick={asking=false;confirm(active)}) {Text(stringResource(R.string.duplicates_confirm_action))}},
        dismissButton={TextButton(onClick={asking=false}) {Text(stringResource(R.string.action_cancel))}})
}
