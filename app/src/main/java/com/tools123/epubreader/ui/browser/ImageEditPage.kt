package com.tools123.epubreader.ui.browser

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.tools123.epubreader.data.image.ImagePreparer
import com.tools123.epubreader.net.*
import com.tools123.epubreader.ui.design.*
import kotlinx.coroutines.*
import okio.buffer
import okio.source
import java.io.File

internal data class EditMessage(val image: File, val prompt: String? = null)

internal class ImageEditViewModel(app: Application) : AndroidViewModel(app) {
    val settings = OnlineAiSettings(app)
    private val resolver = app.contentResolver
    private val directory = File(app.cacheDir, "image-edit/${java.util.UUID.randomUUID()}")
    val messages = mutableStateListOf<EditMessage>()
    var source by mutableStateOf<File?>(null)
        private set
    var prompt by mutableStateOf("")
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf("")
    var saving: File? = null

    private fun store(bytes: ByteArray, extension: String): File {
        directory.mkdirs()
        return File.createTempFile("image-", ".$extension", directory).apply { writeBytes(bytes) }
    }

    fun select(uri: Uri) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                source = withContext(Dispatchers.IO) {
                    val original = requireNotNull(resolver.openInputStream(uri)).source().buffer().use {
                        require(!it.request(24L * 1024 * 1024 + 1)) { "请选择小于 24 MB 的图片" }
                        it.readByteArray()
                    }
                    store(Base64.decode(ImagePreparer.prepare(original, 2048, 92).base64, Base64.DEFAULT), "jpg")
                }
                notice = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notice = e.message ?: "无法打开图片" }
            finally { busy = false }
        }
    }

    fun send(config: OnlineAiConfig) {
        val image = source ?: return
        val request = prompt.trim()
        if (busy || request.isEmpty() || !config.enabled || !settings.requireAccess(AiCapability.IMAGE_EDIT)) return
        busy = true
        prompt = ""
        notice = "正在修图…"
        messages.add(EditMessage(image, request))
        viewModelScope.launch {
            try {
                val output = withContext(Dispatchers.IO) {
                    val bytes = image.readBytes()
                    val mime = mimeOf(image)
                    val edited = OnlineImageEdit.edit(config, bytes, mime, request)
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(edited, 0, edited.size, bounds)
                    store(edited, bounds.outMimeType.substringAfter('/'))
                }
                messages.add(EditMessage(output))
                source = output
                notice = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                messages.removeAt(messages.lastIndex)
                prompt = request
                notice = e.message ?: "修图失败，请重试"
            } finally { busy = false }
        }
    }

    fun save(uri: Uri?) {
        val image = saving ?: return
        saving = null
        if (uri == null) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openOutputStream(uri)).use { out -> image.inputStream().use { it.copyTo(out) } }
                }
                notice = "图片已保存"
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notice = "保存失败，请重试" }
        }
    }

    override fun onCleared() { directory.deleteRecursively() }
}

private fun mimeOf(file: File) = "image/" + if (file.extension == "jpg") "jpeg" else file.extension

@Composable
internal fun ImageEditPage(onBack: () -> Unit) {
    val vm: ImageEditViewModel = viewModel()
    val revision by OnlineAiSettings.customRevision.collectAsState()
    val config = remember(revision) { vm.settings.read(AiCapability.IMAGE_EDIT) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { it?.let(vm::select) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vm.save(it.data?.data?.takeIf { _ -> it.resultCode == android.app.Activity.RESULT_OK })
    }
    val list = rememberLazyListState()
    val focus = LocalFocusManager.current
    LaunchedEffect(vm.messages.size) {
        if (vm.messages.isNotEmpty()) list.animateScrollToItem(vm.messages.lastIndex)
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Tools123IconAction(Tools123Icons.arrowBack, "返回", onBack)
            Text("AI修图", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        }
        if (vm.messages.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val image = vm.source
                if (image == null) OutlinedButton(onClick = { picker.launch("image/*") }, enabled = !vm.busy) {
                    Text("选择一张图片")
                } else AsyncImage(image, "待修图片", Modifier.fillMaxSize().padding(20.dp))
            }
        } else LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list,
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(vm.messages) { item ->
                val sent = item.prompt != null
                Box(Modifier.fillMaxWidth(), contentAlignment = if (sent) Alignment.CenterEnd else Alignment.CenterStart) {
                    Surface(shape = MaterialTheme.shapes.large, color = if (sent) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant) {
                        Column(Modifier.widthIn(max = 280.dp).padding(10.dp)) {
                            AsyncImage(item.image, if (sent) "提交的图片" else "修图结果",
                                Modifier.fillMaxWidth().height(if (sent) 112.dp else 212.dp))
                            if (item.prompt != null) Text(item.prompt, Modifier.padding(top = 6.dp))
                            else TextButton(onClick = {
                                vm.saving = item.image
                                save.launch(android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
                                    .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType(mimeOf(item.image))
                                    .putExtra(android.content.Intent.EXTRA_TITLE, "修图结果." + item.image.extension))
                            }) { Text("保存图片") }
                        }
                    }
                }
            }
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (vm.notice.isNotEmpty()) Text(vm.notice, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { picker.launch("image/*") }, enabled = !vm.busy) {
                val source = vm.source
                if (source == null) Icon(androidx.compose.ui.res.painterResource(Tools123Icons.image), "选择图片")
                else AsyncImage(source, "更换图片", Modifier.size(38.dp))
            }
            OutlinedTextField(vm.prompt, { vm.prompt = it }, modifier = Modifier.weight(1f), enabled = !vm.busy,
                placeholder = { Text("输入修图要求") }, maxLines = 4, shape = MaterialTheme.shapes.large)
            Tools123IconAction(Tools123Icons.send, "发送", {
                focus.clearFocus()
                vm.send(config)
            }, enabled = !vm.busy && vm.source != null && vm.prompt.isNotBlank())
        }
    }
}
