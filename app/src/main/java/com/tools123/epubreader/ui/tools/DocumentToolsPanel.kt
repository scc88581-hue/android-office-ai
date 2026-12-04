package com.tools123.epubreader.ui.tools

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tools123.epubreader.R
import com.tools123.epubreader.data.pdf.ImagePdfPage
import com.tools123.epubreader.ui.design.Tools123Dialog
import com.tools123.epubreader.ui.design.Tools123Field
import com.tools123.epubreader.ui.design.Tools123ProgressBar
import com.tools123.epubreader.ui.sign.PdfSignPage
import com.tools123.epubreader.ui.sign.PdfSignViewModel
import java.io.File

@Composable
fun DocumentToolsEntry(vm: DocumentToolsViewModel) {
    val state by vm.state.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.tools_section_convert), style = MaterialTheme.typography.titleMedium)
        ToolGrid(
            tiles = listOf(
                ToolTile(R.string.tools_office_pdf, R.drawable.ic_tool_office_pdf) { vm.openFiles(ToolJob.OFFICE) },
                ToolTile(R.string.tools_pdf_word, R.drawable.ic_tool_pdf_word) { vm.openFiles(ToolJob.PDF_WORD) },
                ToolTile(R.string.tools_pdf_images, R.drawable.ic_tool_pdf_images) { vm.openFiles(ToolJob.PDF_IMAGES) },
                ToolTile(R.string.tools_pdf_epub, R.drawable.ic_as_book) { vm.openFiles(ToolJob.PDF_EPUB) },
                ToolTile(R.string.tools_pdf_chinese_ocr, R.drawable.ic_tool_document_ocr) { vm.openFiles(ToolJob.PDF_CHINESE_OCR) },
                ToolTile(R.string.tools_crop_margins, R.drawable.ic_tool_pdf_images) { vm.openFiles(ToolJob.CROP_MARGINS) },
                ToolTile(R.string.tools_pdf_long, R.drawable.ic_tool_pdf_long) { vm.openFiles(ToolJob.PDF_LONG) },
                ToolTile(R.string.tools_merge, R.drawable.ic_tool_merge) { vm.openFiles(ToolJob.MERGE) },
                ToolTile(R.string.tools_pdf_encrypt, R.drawable.ic_tool_pdf_encrypt) { vm.openFiles(ToolJob.ENCRYPT) },
                ToolTile(R.string.tools_pdf_decrypt, R.drawable.ic_tool_pdf_decrypt) { vm.openFiles(ToolJob.DECRYPT) },
                ToolTile(R.string.tools_pdf_watermark, R.drawable.ic_tool_pdf_watermark) { vm.openFiles(ToolJob.WATERMARK) },
                ToolTile(R.string.tools_pdf_sign, R.drawable.ic_tool_pdf_sign) { vm.openFiles(ToolJob.SIGN) },
                ToolTile(R.string.tools_album_pdf, R.drawable.ic_tool_album_pdf) { vm.openAlbum() },
            ),
            enabled = !state.busy,
        )
        if (state.busy) state.ocrPages?.let { PdfOcrProgressDialog(it, state.ocrPreview, vm::cancelOcr) }
        if (state.busy) Tools123ProgressBar(progress = state.cropProgress, modifier = Modifier.fillMaxWidth(), height = 3.dp)
    }
    DocumentToolDialogs(vm)
}

@Composable
fun DocumentToolDestination(vm: DocumentToolsViewModel) {
    val state by vm.state.collectAsState()
    val screen = state.screen ?: return
    val context = LocalContext.current
    var imageFiles by remember(screen) { mutableStateOf(emptyList<com.tools123.epubreader.data.library.DeviceFile>()) }
    BackHandler { vm.back() }
    when (screen) {
        is ToolScreen.Files -> DeviceFilePage(
            job = screen.job,
            files = state.deviceFiles,
            loading = state.filesLoading,
            needsAccess = state.needsAllFiles,
            busy = state.busy,
            onBack = vm::back,
            onReload = { vm.loadFiles(context, screen.job) },
            onConfirm = { files ->
                when (screen.job) {
                    ToolJob.ENCRYPT, ToolJob.DECRYPT, ToolJob.WATERMARK -> vm.askSecret(files, screen.job)
                    ToolJob.PDF_IMAGES -> imageFiles = files
                    ToolJob.SIGN -> files.firstOrNull()?.let { vm.openSign(it) }
                    else -> vm.runFiles(context, files, screen.job)
                }
            },
        )
        is ToolScreen.Sign -> {
            val signVm: PdfSignViewModel = viewModel(factory = PdfSignViewModel.factory(context))
            PdfSignPage(
                item = screen.source,
                vm = signVm,
                busy = state.busy,
                onSave = { marks -> vm.sign(context, screen.source, marks) },
                onBack = vm::back,
            )
        }
        ToolScreen.Album -> AlbumPickPage { uris ->
            if (uris.isEmpty()) vm.back() else vm.openArrange(
                uris.map { ImagePdfPage.Content(it) },
                context.getString(R.string.tools_image_pdf_default_name),
            )
        }
        is ToolScreen.Arrange -> ImagePdfComposer(
            pages = screen.pages,
            suggestedName = screen.suggestedName,
            busy = state.busy,
            onDismiss = vm::back,
            onConfirm = vm::composeImages,
        )
    }
    if (imageFiles.isNotEmpty()) {
        var dpi by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(144) }
        Tools123Dialog(
            title = stringResource(R.string.tools_pdf_images),
            onDismiss = { imageFiles = emptyList() },
            dismissLabel = stringResource(R.string.action_cancel),
            onDialogDismiss = { imageFiles = emptyList() },
            confirmLabel = stringResource(R.string.action_ok),
            onConfirm = {
                vm.runFiles(context, imageFiles, ToolJob.PDF_IMAGES, dpi = dpi)
                imageFiles = emptyList()
            },
        ) {
            for (resolution in listOf(96, 144, 200, 300)) {
                androidx.compose.material3.FilterChip(
                    selected = dpi == resolution,
                    onClick = { dpi = resolution },
                    label = { Text("$resolution DPI") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
    DocumentToolDialogs(vm)
}

@Composable
private fun DocumentToolDialogs(vm: DocumentToolsViewModel) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    state.secretJob?.let { job ->
        PdfSecretDialog(
            job = job,
            onDismiss = vm::dismissSecret,
            onSubmit = { secret ->
                val files = state.secretFiles
                vm.runFiles(context, files, job, secret)
            },
        )
    }
    state.message?.let { message ->
        Tools123Dialog(
            onDismiss = vm::consumeMessage,
            title = stringResource(R.string.shelf_saved_copy),
            message = message,
            confirmLabel = stringResource(R.string.action_ok),
            onConfirm = vm::consumeMessage,
        )
    }
    state.error?.let { message ->
        LaunchedEffect(message) {
            android.util.Log.e("DocumentTools", message)
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
            vm.consumeError()
        }
    }
}

@Composable
private fun PdfSecretDialog(
    job: ToolJob,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val mismatch = stringResource(R.string.tools_pdf_password_mismatch)
    val emptyPassword = stringResource(R.string.tools_pdf_password_empty)
    Tools123Dialog(
        onDismiss = onDismiss,
        title = stringResource(secretTitle(job)),
        confirmLabel = stringResource(R.string.action_ok),
        onConfirm = {
            when (job) {
                ToolJob.ENCRYPT -> {
                    if (first.isEmpty()) localError = emptyPassword
                    else if (first != second) localError = mismatch
                    else onSubmit(first)
                }
                ToolJob.DECRYPT -> {
                    if (first.isEmpty()) localError = emptyPassword else onSubmit(first)
                }
                ToolJob.WATERMARK -> onSubmit(first)
                else -> onDismiss()
            }
        },
        dismissLabel = stringResource(R.string.action_cancel),
        onDialogDismiss = onDismiss,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (job) {
                    ToolJob.WATERMARK -> {
                        Tools123Field(
                            value = first,
                            onValueChange = { first = it },
                            label = stringResource(R.string.tools_pdf_watermark_text),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            stringResource(R.string.tools_pdf_watermark_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ToolJob.ENCRYPT -> {
                        Tools123Field(
                            value = first,
                            onValueChange = { first = it; localError = null },
                            label = stringResource(R.string.tools_pdf_password),
                            modifier = Modifier.fillMaxWidth(),
                            password = true,
                            invalid = localError != null,
                        )
                        Tools123Field(
                            value = second,
                            onValueChange = { second = it; localError = null },
                            label = stringResource(R.string.tools_pdf_password_again),
                            modifier = Modifier.fillMaxWidth(),
                            password = true,
                            error = localError,
                        )
                    }
                    else -> {
                        Tools123Field(
                            value = first,
                            onValueChange = { first = it; localError = null },
                            label = stringResource(R.string.tools_pdf_password),
                            modifier = Modifier.fillMaxWidth(),
                            password = true,
                            error = localError,
                        )
                    }
                }
            }
        },
    )
}

private fun secretTitle(job: ToolJob): Int = when (job) {
    ToolJob.ENCRYPT -> R.string.tools_pdf_encrypt
    ToolJob.DECRYPT -> R.string.tools_pdf_decrypt
    else -> R.string.tools_pdf_watermark
}
