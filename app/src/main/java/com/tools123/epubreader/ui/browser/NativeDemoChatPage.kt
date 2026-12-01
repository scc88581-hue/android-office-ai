package com.tools123.epubreader.ui.browser

import androidx.compose.material3.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import android.net.Uri
import android.webkit.*
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import com.tools123.epubreader.Tools123ReaderApp
import com.tools123.epubreader.data.offline.ChatMessage
import com.tools123.epubreader.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import com.tools123.epubreader.data.library.DocumentPassages
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

private const val HOST = "reader-chat.invalid"
private const val PAGE = "https://$HOST/assets/chat-demo/index.html"

internal class DemoBridge(val web: WebView, val vm: AiChatViewModel, val tabs: BrowserTabs, val openWeb: (String) -> Unit, 
    val openBook: (String) -> Unit, val save: (ByteArray, String) -> Unit, val exportFile: (File,String,String)->Unit) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app = Tools123ReaderApp.instance
    private val api = OnlineAiClient()
    var liveTask by mutableStateOf<String?>(null)
        private set
    var phase by mutableStateOf(TaskPhase.RUNNING)
        private set
    var taskStep by mutableIntStateOf(1)
        private set
    var taskStatus by mutableStateOf("")
        private set
    var taskFinished by mutableStateOf(false)
        private set
    var paused by mutableStateOf(false)
        private set
    private var segment: Deferred<String?>? = null
    private var resumeSignal: CompletableDeferred<Unit>? = null

    var pendingPlan by mutableStateOf<String?>(null)
        private set
    private var approval: CompletableDeferred<Boolean>? = null
    fun answerPlan(accepted: Boolean) { approval?.complete(accepted) }

    fun toggleControl() {
        val tab = tabs.taskTab ?: return
        val view = tab.browser.pageController(app).webView as? TaskWebView ?: return
        if (paused) {
            view.manual = false
            paused = false
            phase = TaskPhase.RUNNING
            taskStatus = "正在重新查看当前页面"
            resumeSignal?.complete(Unit)
        } else {
            resumeSignal = CompletableDeferred()
            segment?.cancel()
            view.manual = true
            paused = true
            phase = TaskPhase.PAUSED
        }
    }
    fun closeTask() {
        liveTask?.let { id ->
            if (!taskFinished) { jobs[id]?.cancel(); emit(id,"done","用户已停止浏览器任务") }
        }
        liveTask?.let(tabs::keepTaskPage)
        liveTask = null
    }
    private val jobs = mutableMapOf<String, Job>()

    @Volatile private var lastDocument: Pair<String, DocumentPassages>? = null
    @JavascriptInterface fun appLanguage(): String = com.tools123.epubreader.core.AppUiLocale.current.toLanguageTag()

    @JavascriptInterface fun targetLanguage(): String = runBlocking(Dispatchers.IO) {
        app.container.settings.apiConfig.first().targetLanguage
    }

    private val webPreferences = app.getSharedPreferences("chat_web_capabilities_v1", 0)
    private var probing: Job? = null
    private fun key(config: OnlineAiConfig) = listOf(config.id, config.endpoint, config.model).joinToString("|")
    private fun verified(config: OnlineAiConfig): Set<String> =
        webPreferences.getStringSet(key(config), emptySet()).orEmpty()

    @JavascriptInterface fun cancelSearchCheck() { web.post { probing?.cancel() } }

    @JavascriptInterface fun checkSearch(id: String) { web.post {
        probing?.cancel()
        val config = vm.onlineSettings.read()
        probing = scope.launch {
            val error = try {
                check(config.canProbeWebSearch() && api.probeWeb(config, true)) { "当前接口未返回联网搜索记录" }
                webPreferences.edit().putStringSet(key(config), verified(config) + "search").apply()
                ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { e.message ?: "联网搜索验证失败" }
            web.evaluateJavascript("window.readerSearchChecked?.(${JSONObject.quote(id)},${JSONObject.quote(error)})", null)
        }
    } }

    @JavascriptInterface fun configuration(): String {
        val chat = vm.onlineSettings.read()
        val image = vm.onlineSettings.read(AiCapability.IMAGE_EDIT)
        val supports = chat.supportsWebTools()
        return JSONObject().put("identity", if (chat.enabled) chat.id + ":" + chat.model else "local")
            .put("hosted", chat.isHosted)
            .put("model", if (chat.enabled) chat.model else web.context.getString(com.tools123.epubreader.R.string.ui_no_online_service_configured))
            .put("image", if (image.enabled) image.model else "")
            .put("probe", chat.canProbeWebSearch() && !supports)
            .put("search", supports || "search" in verified(chat)).put("links", supports || "links" in verified(chat)).toString()
    }

    @JavascriptInterface fun openWebLink(url: String) { if (BrowserNavigation.isWebUrl(url)) web.post { openWeb(url) } }
    private val documentSources = com.tools123.epubreader.data.library.DocumentCitationStore(app)
    var citationView by mutableStateOf<com.tools123.epubreader.data.library.CitationView?>(null)
        private set
    private var citationJob: Job? = null
    fun dismissCitation() { citationJob?.cancel(); citationView = null }
    @JavascriptInterface fun openCitation(source: String, passage: Int) { web.post {
        citationJob?.cancel()
        citationJob=scope.launch {
            try { citationView=withContext(Dispatchers.IO) { documentSources.read(source,passage) } }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { android.widget.Toast.makeText(web.context,app.getString(com.tools123.epubreader.R.string.chat_doc_source_unavailable),android.widget.Toast.LENGTH_LONG).show() }
        }
    } }
    private fun documentStatus(value: String): String = when {
        value == "DOC_ANALYZE" -> app.getString(com.tools123.epubreader.R.string.chat_doc_analyzing)
        value == "DOC_ANSWER" -> app.getString(com.tools123.epubreader.R.string.chat_doc_answering)
        value.startsWith("DOC_SEARCH:") -> app.getString(com.tools123.epubreader.R.string.chat_doc_searching,value.substringAfter(':'))
        value.startsWith("DOC_SUMMARY:") -> app.getString(com.tools123.epubreader.R.string.chat_doc_summarizing,value.substringAfter(':'))
        else -> value
    }
    private val fileOperations = com.tools123.epubreader.data.library.ChatFileOperations(app,app.container)
    var filePlan by mutableStateOf<com.tools123.epubreader.data.library.ChatFilePlan?>(null)
        private set
    var filePlanBusy by mutableStateOf(false)
        private set
    var filePlanError by mutableStateOf<String?>(null)
        private set
    private var filePlanJob:Job?=null
    fun copyFolder(plan:com.tools123.epubreader.data.library.ChatFilePlan)=fileOperations.folder(plan)
    fun closeFilePlan() {if(!filePlanBusy)filePlan=null}
    fun stopFilePlan() {filePlanJob?.cancel()}
    @JavascriptInterface fun reviewFilePlan(id:String,session:String) {web.post {
        if(!filePlanBusy) scope.launch {
            try {filePlan=withContext(Dispatchers.IO) {fileOperations.load(id,session)};filePlanError=null;filePlan?.let(::publishFilePlan)}
            catch(e:CancellationException) {throw e}
            catch(e:Exception) {android.widget.Toast.makeText(web.context,app.getString(com.tools123.epubreader.R.string.chat_files_unavailable),android.widget.Toast.LENGTH_LONG).show()}
        }
    }}
    var conversionImage by mutableStateOf<File?>(null)
    private fun publishFilePlan(plan:com.tools123.epubreader.data.library.ChatFilePlan) {
        val data=JSONArray(plan.outcomes.distinctBy {it.result ?: it.input}.map {JSONObject().put("name",it.name).put("result",it.result).put("error",it.error)})
        web.evaluateJavascript("window.readerBatchUpdated?.(${JSONObject.quote(plan.id)},${JSONObject.quote(plan.session)},${JSONObject.quote(data.toString())})",null)
    }
    var batchOcr by mutableStateOf<com.tools123.epubreader.data.library.BatchOcrProgress?>(null)
        private set
    fun startFilePlan(selected:Set<String>,password:String,options:com.tools123.epubreader.data.library.BatchOptions) {
        val plan=filePlan ?: return
        if(filePlanBusy)return
        filePlanBusy=true;filePlanError=null
        filePlanJob=scope.launch {
            try {fileOperations.run(plan.id,plan.session,selected,password,options,{ batchOcr = it }) { updated->filePlan=updated;publishFilePlan(updated) }}
            catch(e:CancellationException) {filePlanError=app.getString(com.tools123.epubreader.R.string.batch_stopped)}
            catch(e:Exception) {filePlanError=app.getString(com.tools123.epubreader.R.string.batch_failed)}
            finally {batchOcr=null;filePlanBusy=false;filePlanJob=null}
        }
    }
    @JavascriptInterface fun fileOperationResult(id:String,session:String,action:String) {web.post {
        scope.launch {
            try {
                val (file,meta)=withContext(Dispatchers.IO) {fileOperations.result(id,session)}
                val name=meta.getString("name");val extension=meta.getString("extension")
                val mime=android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
                if(action=="save" || extension in setOf("zip","csv","tsv")) exportFile(file,mime,name)
                else if(extension in setOf("jpg","png","webp")) conversionImage=file
                else if(meta.optBoolean("encrypted")) {if(!filePlanBusy) {filePlan=fileOperations.decryptPlan(id,session);filePlan?.let(::publishFilePlan)}}
                else if(action=="attach") {
                    val data=withContext(Dispatchers.IO) {com.tools123.epubreader.data.library.FileAiContent.bytes(file)}
                    val result=JSONObject().put("session",session).put("name",name).put("mime",mime).put("data",android.util.Base64.encodeToString(data,android.util.Base64.NO_WRAP))
                    web.evaluateJavascript("window.readerIndexedFileReady?.(${JSONObject.quote(result.toString())})",null)
                } else if(action=="open") {filePlan=null;openBook(fileOperations.open(id,session))}
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {android.widget.Toast.makeText(web.context,app.getString(com.tools123.epubreader.R.string.chat_files_unavailable),android.widget.Toast.LENGTH_LONG).show()}
        }
    }}
    private val duplicates = com.tools123.epubreader.data.library.DuplicateDocuments(app)
    var duplicateReport by mutableStateOf<com.tools123.epubreader.data.library.DuplicateReport?>(null)
        private set
    var duplicateBusy by mutableStateOf(false)
        private set
    var duplicateMoved by mutableStateOf(setOf<String>())
        private set
    var duplicateError by mutableStateOf<String?>(null)
        private set
    fun closeDuplicates() { if(!duplicateBusy) duplicateReport=null }
    @JavascriptInterface fun reviewDuplicates(id:String,session:String) { web.post {
        scope.launch {
            try { duplicateReport=withContext(Dispatchers.IO) { duplicates.load(id,session) };duplicateMoved=emptySet();duplicateError=null }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { android.widget.Toast.makeText(web.context,app.getString(com.tools123.epubreader.R.string.chat_files_unavailable),android.widget.Toast.LENGTH_LONG).show() }
        }
    } }
    fun openDuplicate(id:String) {
        val row=duplicateReport?.groups?.flatten()?.firstOrNull { it.id==id } ?: return
        scope.launch {
            try { openBook(app.container.importer.importFromUri(Uri.fromFile(File(row.path)),row.name).book.id) }
            catch(e:CancellationException) {throw e}
            catch(e:Exception) {duplicateError=e.message}
        }
    }
    fun confirmDuplicates(ids:Set<String>) {
        val report=duplicateReport ?: return
        if(duplicateBusy)return
        duplicateBusy=true
        scope.launch {
            try {
                val (moved,errors)=duplicates.recycle(report,ids,app.container.books.books()) {}
                duplicateMoved=duplicateMoved+moved
                duplicateError=errors.take(3).joinToString("\n").ifEmpty { null }
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {duplicateError=e.message}
            finally {duplicateBusy=false}
        }
    }
    private val indexedFiles = com.tools123.epubreader.data.library.ChatIndexedFiles(app,app.container)
    @JavascriptInterface fun indexedFile(id: String, session: String, attach: Boolean) { web.post {
        scope.launch {
            try {
                if(attach) {
                    val result=indexedFiles.attachment(id,session)
                    web.evaluateJavascript("window.readerIndexedFileReady?.(${JSONObject.quote(result.toString())})",null)
                } else openBook(indexedFiles.open(id,session))
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) { android.widget.Toast.makeText(web.context,app.getString(com.tools123.epubreader.R.string.chat_files_unavailable),android.widget.Toast.LENGTH_LONG).show() }
        }
    } }
    private val wordFiles = com.tools123.epubreader.data.library.ChatWordFiles(app)
    @JavascriptInterface fun previewAttachment(name: String, mime: String, data: String) {
        scope.launch {
            try {
                require(data.length <= 48_000_000)
                val file = withContext(Dispatchers.IO) {
                    val dir = File(app.cacheDir, "captures/chat-preview")
                    check(dir.isDirectory || dir.mkdirs())
                    val bytes = android.util.Base64.decode(data, android.util.Base64.DEFAULT)
                    val ext = name.substringAfterLast('.', "txt").lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "txt"
                    val folder = File(dir, com.tools123.epubreader.data.library.FileAiContent.fingerprint(bytes))
                    check(folder.isDirectory || folder.mkdirs())
                    val display = File(name).name.take(140).takeUnless { it.isBlank() || it == "." || it == ".." } ?: "attachment.$ext"
                    val target = File(folder, display)
                    if (!target.isFile) target.writeBytes(bytes)
                    target
                }
                if (mime.startsWith("image/")) conversionImage = file
                else {
                    val saved = app.getSharedPreferences("chat-preview-books", android.content.Context.MODE_PRIVATE)
                    val key = file.parentFile!!.name + ":" + file.name
                    val previous = saved.getString(key, null)?.let { app.container.books.book(it) }
                    val book = previous?.takeIf { File(it.filePath).isFile && !com.tools123.epubreader.data.library.TrashStore.get(app).contains("book", it.id) }
                        ?: app.container.importer.importFromFile(file, file.name).book.also { saved.edit().putString(key, it.id).apply() }
                    openBook(book.id)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { android.widget.Toast.makeText(app, app.getString(com.tools123.epubreader.R.string.chat_files_unavailable), android.widget.Toast.LENGTH_LONG).show() }
        }
    }
    @JavascriptInterface fun openDocument(id: String) { web.post {
        scope.launch {
            try { openBook(wordFiles.open(id,app.container)) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { android.widget.Toast.makeText(web.context,e.message,android.widget.Toast.LENGTH_LONG).show() }
        }
    } }
    @JavascriptInterface fun saveImage(data: String, mime: String) {
        if (data.length > 48_000_000 || !mime.startsWith("image/")) return
        val bytes = android.util.Base64.decode(data, android.util.Base64.DEFAULT)
        web.post { save(bytes, mime) }
    }

    @JavascriptInterface fun history(): String = runBlocking(Dispatchers.IO) {
        val sessions = JSONArray()
        for (s in app.container.chatHistory.list()) {
            val messages = JSONArray()
            for ((i, msg) in s.messages.withIndex()) {
                if (msg.role !in setOf("user","assistant")) continue
                val entry = JSONObject().put("id", "${s.id}-$i").put("createdAt", s.updated).put("role",msg.role)
                if (msg.role == "user") entry.put("content",msg.text).put("files",JSONArray())
                else entry.put("model",JSONObject.NULL).put("prefix",false).put("status","done")
                    .put("blocks",JSONArray().put(JSONObject().put("type","text").put("text",msg.text)))
                messages.put(entry)
            }
            sessions.put(JSONObject().put("id",s.id).put("title",s.title).put("createdAt",s.updated)
                .put("updatedAt",s.updated).put("messages",messages).put("legacyDocument",s.document?.text))
        }
        sessions.toString()
    }

    private fun emit(id: String, type: String, value: String, mime: String? = null) {
        val event = JSONObject().put("type",type).put("value",value).put("mime",mime)
        web.post { if (scope.isActive) web.evaluateJavascript("window.readerChatEvent?.(${JSONObject.quote(id)},$event)",null) }
    }
    @JavascriptInterface fun cancel(id: String) { web.post { if (liveTask == id) closeTask() else jobs.remove(id)?.cancel() } }
    @JavascriptInterface fun requireAiAccess(): Boolean = vm.onlineSettings.requireAccess()
    @JavascriptInterface fun send(id: String, raw: String) {
        if (runCatching { UUID.fromString(id) }.isFailure) return
        web.post {
            if (!scope.isActive || jobs.containsKey(id)) return@post
            jobs[id] = scope.launch {
                try { withContext(Dispatchers.IO) { generate(id, JSONObject(raw)) } }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { emit(id, "error", e.message ?: "请求失败") }
                finally { jobs.remove(id) }
            }
        }
    }
    private suspend fun generate(id: String, payload: JSONObject) {
        val rows = payload.getJSONArray("history")
        val history = (0 until rows.length()).map { rows.getJSONObject(it) }.filter { it.optString("role") in setOf("user","assistant") }
            .map { ChatMessage(it.getString("role"),it.getString("text")) }.toMutableList()
        val last = history.indexOfLast { it.role == "user" }
        require(last >= 0)
        if (payload.optBoolean("browser")) {
            val config = vm.onlineSettings.read()
            require(config.enabled) { "会话服务暂不可用" }
            val goal = payload.getString("question")
            val attachedUrl = payload.optString("pageUrl").takeIf(BrowserNavigation::isWebUrl)
            val pageContext = attachedUrl?.let {
                JSONObject().put("url",it).put("title",payload.optString("pageTitle").take(240)).toString()
            }.orEmpty()
            emit(id, "status", "正在规划任务，尚未打开网页")
            val plan = api.chat(config, listOf(ChatMessage("user", """请用用户的语言写一份简短可执行的浏览器任务计划，包括目标、操作步骤、验收条件及需要用户接手的位置。保留用户指定的网站、范围和文件格式。下载任务需定位实际文件入口，由用户点击，并依据系统下载记录确认结果。不要访问网页，不要声称已执行。
                用户选中的网页（如有）为 $pageContext。「此网页」指选中的网页。
                用户请求：$goal""".trimIndent()))).trim()
            require(plan.isNotEmpty()) { "未生成任务计划，请重试" }
            val accepted = withContext(Dispatchers.Main.immediate) {
                check(liveTask == null && approval == null) { "已有任务等待确认或执行" }
                val decision = CompletableDeferred<Boolean>()
                approval = decision
                pendingPlan = plan
                try { decision.await() } finally { approval = null; pendingPlan = null }
            }
            if (!accepted) {
                emit(id, "done", "已取消计划，未打开任务页。")
                return
            }
            withContext(Dispatchers.Main) {
                check(liveTask == null) { "已有浏览器任务" }
                tabs.startTask(id, payload.optString("pageUrl"), payload.optString("sessionId"))
                phase = TaskPhase.RUNNING
                taskStep = 1
                taskStatus = "正在打开隔离任务页"
                paused = false
                resumeSignal = null
                taskFinished = false
                liveTask = id
            }
            try {
                val answer = withContext(Dispatchers.Main.immediate) {
                    val progress = BrowserTaskProgress().also {
                        it.plan = plan
                        it.attachedPage = pageContext
                        if (attachedUrl != null) it.attachedText = payload.optString("pageText").take(12000)
                    }
                    var remaining = 5 * 60_000L
                    var result = "任务已停止：已达到 5 分钟时限，请检查当前页面。"
                    while (true) {
                        resumeSignal?.let {
                            it.await()
                            resumeSignal = null
                            if (remaining <= 0) remaining = 5 * 60_000L
                            if (progress.steps >= progress.stepLimit) progress.stepLimit += 24
                            progress.guard = BrowserLoopGuard()
                            progress.resumed = true
                            progress.journal += "The user took control. Inspect the current page and continue from it. Do not redo completed actions."
                        }
                        val start = android.os.SystemClock.elapsedRealtime()
                        val run = async(Dispatchers.IO) {
                            withTimeoutOrNull(remaining) {
                                api.browserChat(config, payload.getString("question"), progress,
                                    { action, value, read -> tabs.operate(action, value, read, id) },
                                    { step, message -> scope.launch { if (liveTask == id && !paused && !taskFinished) {
                                        taskStep = step; taskStatus = message; emit(id,"status","第 $step 步 · $message")
                                    } } }, { emit(id,"partial",it) })
                            }
                        }
                        segment = run
                        val reply = try { run.await() } catch (e: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            if (resumeSignal == null) throw e
                            null
                        }
                        remaining -= android.os.SystemClock.elapsedRealtime() - start
                        segment = null
                        if (resumeSignal != null) continue
                        val pauseReason = when {
                            reply == null -> "已暂停：本轮已运行 5 分钟，可接手或点继续。"
                            reply.startsWith("需要手动确认：") || reply.startsWith("已暂停：") || reply.startsWith("任务已停止：") -> reply
                            else -> null
                        }
                        if (pauseReason != null) {
                            toggleControl()
                            phase = if (reply == BrowserMoneyPolicy.refusal || pauseReason.startsWith("需要手动确认：")) TaskPhase.CONFIRM else TaskPhase.PAUSED
                            taskStatus = pauseReason.substringAfter("：")
                            continue
                        }
                        if (reply != null) result = reply
                        break
                    }
                    (tabs.taskTab?.browser?.pageController(app)?.webView as? TaskWebView)?.manual = true
                    phase = TaskPhase.DONE
                    taskStatus = result
                    taskFinished = true
                    result
                }
                emit(id,"done",answer)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    (tabs.taskTab?.browser?.pageController(app)?.webView as? TaskWebView)?.manual = true
                    phase = TaskPhase.FAILED
                    taskStatus = e.message ?: "任务中断"; taskFinished = true
                }
                throw e
            }
            return
        }
        var file = payload.optJSONObject("file")
        val sessionId = payload.optString("sessionId")
        if (file == null && payload.optString("documentId").isNotEmpty()) {
            val (source,name) = wordFiles.source(payload.getString("documentId"),sessionId)
            require(source.length() <= 12L * 1024 * 1024) { "Word file exceeds 12 MB" }
            file = JSONObject().put("name",name).put("mime","application/vnd.openxmlformats-officedocument.wordprocessingml.document")
                .put("data",android.util.Base64.encodeToString(source.readBytes(),android.util.Base64.NO_WRAP))
        }
        val wordConfig = vm.onlineSettings.read().let { if (it.enabled) it else vm.onlineSettings.read(AiCapability.FILES) }
        val officeAttachment = file?.optString("name")?.let {
            com.tools123.epubreader.data.document.BookFormats.fromFileName(it)?.usesOfficeViewer
        } == true
        if (file?.optString("mime")?.startsWith("image/") != true && !officeAttachment && wordConfig.enabled &&
            !payload.optBoolean("search") && !payload.optBoolean("links")) {
            val name = file?.optString("name")
            emit(id,"status",app.getString(com.tools123.epubreader.R.string.chat_word_analyzing))
            val call = WordChat.route(api,wordConfig,history.take(last + 1),name)
            if (call?.name == "prepare_file_operation") {
                val args=JSONObject(call.arguments.toString())
                var operationFile=file
                if(args.optString("operation")=="html_to_pdf" && operationFile==null && BrowserNavigation.isWebUrl(payload.optString("pageUrl"))) {
                    val url=payload.getString("pageUrl")
                    val html=withContext(Dispatchers.Main) {
                        val view=(tabs.entries+listOfNotNull(tabs.taskTab)).map {it.browser.pageController(app).webView}.filterNotNull().firstOrNull {it.url==url}
                            ?: error("Open the attached webpage before exporting")
                        suspendCancellableCoroutine<String> {continuation->view.evaluateJavascript("(()=>{const c=document.documentElement.cloneNode(true);c.querySelectorAll('script,style,iframe,form,input,textarea,select,button').forEach(e=>e.remove());return c.outerHTML.length>8000000 ? null : c.outerHTML})()") {raw->if(continuation.isActive) continuation.resumeWith(runCatching {org.json.JSONTokener(raw).nextValue() as String})} }
                    }
                    operationFile=JSONObject().put("name","webpage.html").put("data",android.util.Base64.encodeToString(html.toByteArray(),android.util.Base64.NO_WRAP))
                }
                val plan=fileOperations.prepare(sessionId,args.optString("operation"),args.optString("query"),args.optString("extension"),operationFile,args.optString("pages"))
                emit(id,"batch",JSONObject().put("id",plan.id).put("session",sessionId).put("label",app.getString(plan.operation.label)).toString())
                return
            }
            if (call?.name == "scan_duplicate_documents") {
                val args=JSONObject(call.arguments.toString())
                val report=duplicates.scan(sessionId,args.optString("query"),args.optString("extension")) { done,total ->
                    emit(id,"status",app.getString(com.tools123.epubreader.R.string.duplicates_progress,done,total))
                }
                emit(id,"duplicates",JSONObject().put("id",report.id).put("session",sessionId).put("groups",report.groups.size).put("checked",report.checked).put("skipped",report.skipped).toString())
                return
            }
            if (call?.name == "search_files") {
                val args=JSONObject(call.arguments.toString())
                val found=indexedFiles.search(sessionId,args.optString("query").take(160),args.optString("extension").take(16),args.optLong("modified_after",0).coerceAtLeast(0))
                emit(id,"files",JSONObject().put("items",JSONArray(found)).toString())
                return
            }
            // Pending matches must never fall through to a model claiming an edit
            // without an attached target, including when it routes to plain chat.
            if (file == null && payload.optBoolean("fileSelectionPending")) {
                emit(id,"done",app.getString(com.tools123.epubreader.R.string.chat_files_choose_first))
                return
            }
            if (call?.name == "word_start" && file == null) {
                val result = wordFiles.generate(sessionId, api, wordConfig, history.take(last + 1), call) {
                    emit(id,"status",app.getString(com.tools123.epubreader.R.string.chat_word_working,it))
                }
                emit(id,"document",result)
                return
            }
        }
        if (file != null) {
            val data = file.getString("data")
            require(data.length <= 48_000_000) { "附件过大" }
            val bytes = android.util.Base64.decode(data, android.util.Base64.DEFAULT)
            if (file.optString("mime").startsWith("image/")) {
                val prepared = com.tools123.epubreader.data.image.ImagePreparer.prepare(bytes, 2048, 92)
                if (!payload.optBoolean("editImage")) {
                    val chat = vm.onlineSettings.read()
                    val vision = chat
                    require(vision.enabled) { "图片识别服务暂不可用" }
                    val turns = history.take(last + 1).takeLast(7).map { it.copy(text = it.text.takeLast(6000)) }.toMutableList()
                    if (turns.last().text.isBlank()) turns[turns.lastIndex] = ChatMessage("user", "Describe the attached image.")
                    val answer = api.chat(vision, turns, AiImage(prepared.mime, prepared.base64), { emit(id, "partial", it) })
                    emit(id, "done", answer)
                    return
                }
                val config = vm.onlineSettings.read(AiCapability.IMAGE_EDIT)
                require(config.enabled) { "图片编辑服务暂不可用" }
                val result = OnlineImageEdit.edit(config, android.util.Base64.decode(prepared.base64, android.util.Base64.DEFAULT),
                    prepared.mime, history[last].text.ifBlank { error("请输入修图要求") })
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(result,0,result.size,bounds)
                emit(id,"image",android.util.Base64.encodeToString(result,android.util.Base64.NO_WRAP),bounds.outMimeType)
                return
            }
            val config = vm.onlineSettings.read().let { if (it.enabled) it else vm.onlineSettings.read(AiCapability.FILES) }
            require(config.enabled) { "文件处理服务暂不可用" }
            val name = file.getString("name").substringAfterLast('/').substringAfterLast('\\')
            require(name.isNotBlank() && name !in listOf(".",".."))
            val fingerprint = com.tools123.epubreader.data.library.FileAiContent.fingerprint(bytes) + ":" + name
            val passages = lastDocument?.takeIf { it.first == fingerprint }?.second ?: run {
                emit(id,"status","正在本地拆分文档")
                val dir = File(app.cacheDir,"captures/chat-$id")
                check(dir.mkdirs())
                try {
                    val target = File(dir,name)
                    target.writeBytes(bytes)
                    val uri = androidx.core.content.FileProvider.getUriForFile(app,app.packageName+".fileprovider",target)
                    val doc = com.tools123.epubreader.data.library.readChatDocument(app,uri,forPassageSearch = true)
                    DocumentPassages(doc.blocks).also { lastDocument = fingerprint to it }
                } finally { dir.deleteRecursively() }
            }
            val sourceId=documentSources.save(sessionId,fingerprint,name,passages)
            var createdReport = false
            val answer = api.documentChat(config,name,passages,history.take(last + 1),{ emit(id,"status",documentStatus(it)) },
                { emit(id,"partial",it) },!officeAttachment && payload.optBoolean("search"),!officeAttachment && payload.optBoolean("links"),verified(config),sourceId,
                createWordReport = { evidence, request ->
                    val result = wordFiles.generate(sessionId, api, config, history.take(last + 1),
                        request, evidence) {
                        emit(id,"status",app.getString(com.tools123.epubreader.R.string.chat_word_working,it))
                    }
                    createdReport = true
                    result
                })
            emit(id,if (createdReport) "document" else "done",answer)
            return
        }
        val config = vm.onlineSettings.read().let { if (file != null && !it.enabled) vm.onlineSettings.read(AiCapability.FILES) else it }
        val partial: (String) -> Unit = { emit(id,"partial",it) }
        check(config.enabled) { web.context.getString(com.tools123.epubreader.R.string.reader_ai_no_model) }
        require(history.sumOf { it.text.length } <= 80_000) { "会话过长，请新建会话" }
        val answer = api.chatWithTools(config,history,null,payload.optBoolean("search"),payload.optBoolean("links"),partial,verified(config))
        emit(id,"done",answer)
    }
}

@Composable
internal fun NativeDemoChatPage(vm: AiChatViewModel, webTabs: BrowserTabs, onOpenWebAddress: (String) -> Unit, pageForChat: JSONObject?, onPageAttached: () -> Unit, onDownloads: () -> Unit, onOpenBook: (String) -> Unit, handleBack: Boolean, onNavigateBack: () -> Unit) {
    val context = LocalContext.current
    var web by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    val appLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]?.toLanguageTag() ?: "en"
    LaunchedEffect(ready, web, appLocale) {
        if (ready) web?.evaluateJavascript("window.dispatchEvent(new Event('reader-language-changed'))", null)
    }
    LaunchedEffect(ready, web, pageForChat) {
        val page = pageForChat ?: return@LaunchedEffect
        if (ready) web?.evaluateJavascript("window.attachBrowserPage?.("+JSONObject.quote(page.toString())+")") {
            if (it == "true") onPageAttached()
        }
    }
    val colors = MaterialTheme.colorScheme
    val palette = remember(colors) {
        val values = JSONObject()
        fun add(color: androidx.compose.ui.graphics.Color, vararg tokens: String) {
            val hex = "#%06x".format(color.toArgb() and 0xffffff)
            tokens.forEach { values.put("--dsw-$it", hex) }
        }
        add(colors.background, "alias-bg-base")
        add(colors.surface, "specific-input-major", "specific-sidebar-fill", "specific-menu", "alias-bg-layer-2")
        add(colors.surfaceContainer, "alias-bg-secondary", "alias-bg-layer-3", "alias-interactive-bg-hover")
        add(colors.onSurface, "alias-label-primary")
        add(colors.onSurfaceVariant, "alias-label-secondary", "alias-label-tertiary", "alias-label-caption")
        add(colors.primary, "alias-brand-text", "alias-brand-primary", "alias-button-primary-fill", "alias-button-primary-hover")
        add(colors.onPrimary, "alias-brand-primary-invert", "alias-label-primary-foreground")
        add(colors.primaryContainer, "specific-bubble", "alias-button-ghost-active-fill", "specific-sidebar-nav-item-active-accent")
        add(colors.outlineVariant, "alias-border-l1", "alias-border-l2", "alias-border-l2-darkmode-thin", "alias-border-l3")
        val dark = colors.background.luminance() < 0.4
        """(()=>{const b=document.body;if(!b)return;for(const [k,v] of Object.entries($values))b.style.setProperty(k,v);
            b.toggleAttribute('data-ds-dark-theme',$dark);b.classList.toggle('dark',$dark);b.classList.toggle('light',!$dark);
            document.documentElement.style.colorScheme=$dark?'dark':'light';
            document.documentElement.style.backgroundColor=getComputedStyle(b).backgroundColor;})()"""
    }
    val currentPalette by rememberUpdatedState(palette)
    LaunchedEffect(web, palette) { web?.evaluateJavascript(palette, null) }
    var bridge by remember { mutableStateOf<DemoBridge?>(null) }
    var chooser by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    fun finishPick(uri: Uri?) {
        val callback = chooser
        chooser = null
        callback?.onReceiveValue(uri?.let { arrayOf(it) })
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), ::finishPick)
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), ::finishPick)
    var cameraFile by remember { mutableStateOf<File?>(null) }
    fun cameraUri(file: File) = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val photo = cameraFile
        cameraFile = null
        if (success && photo != null && photo.length() > 0 && chooser != null) finishPick(cameraUri(photo))
        else { photo?.delete(); finishPick(null) }
    }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf<ByteArray?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { reply ->
        val data = saving
        saving = null
        val uri = reply.data?.data
        if (reply.resultCode == android.app.Activity.RESULT_OK && data != null && uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(data) } }.isSuccess }
            android.widget.Toast.makeText(context, if (ok) "图片已保存" else "保存失败",android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    var fileExport by remember { mutableStateOf<File?>(null) }
    val exportDocument=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { reply ->
        val source=fileExport;fileExport=null
        val uri=reply.data?.data
        if(reply.resultCode==android.app.Activity.RESULT_OK && source!=null && uri!=null) scope.launch {
            val ok=withContext(Dispatchers.IO) {runCatching {context.contentResolver.openOutputStream(uri)?.use { output->source.inputStream().use {it.copyTo(output)} } ?: error("No output")}.isSuccess}
            android.widget.Toast.makeText(context,context.getString(if(ok) com.tools123.epubreader.R.string.batch_saved else com.tools123.epubreader.R.string.batch_failed),android.widget.Toast.LENGTH_LONG).show()
        }
    }
    val customRevision by OnlineAiSettings.customRevision.collectAsState()
    LaunchedEffect(customRevision, ready, web) {
        vm.refreshOnline()
        if (ready) web?.evaluateJavascript("window.refreshReaderModels?.()", null)
    }
    val online by vm.online.collectAsState()
    LaunchedEffect(ready, online.isHosted, web) {
        if (ready && online.isHosted) {
            try {
                vm.onlineSettings.refreshHostedModel()
                vm.refreshOnline()
                web?.evaluateJavascript("window.refreshReaderModels?.()", null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: java.io.IOException) { /* Keep the last label while offline. */ }
            catch (_: org.json.JSONException) { /* Older gateways have no display metadata. */ }
            catch (_: IllegalArgumentException) { /* Ignore an invalid display name. */ }
        }
    }
    PredictiveBackHandler(enabled = handleBack) { events ->
        var left = false
        events.collect { left = it.swipeEdge == androidx.activity.BackEventCompat.EDGE_LEFT }
        web?.evaluateJavascript("window.readerBack?.($left)") { if (it != "true") onNavigateBack() }
    }
    Box(Modifier.fillMaxSize().background(colors.background)) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = {
            val loader = WebViewAssetLoader.Builder().setDomain(HOST)
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(it)).build()
            WebView(it).apply {
                setBackgroundColor(colors.background.toArgb())
                alpha = 0f
                layoutParams = android.view.ViewGroup.LayoutParams(-1,-1)
                settings.javaScriptEnabled = true
                settings.useWideViewPort = true
                isFocusableInTouchMode = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = true
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        if (url == PAGE) view.evaluateJavascript(currentPalette) {
                            if (web !== view) return@evaluateJavascript
                            ready = true
                            view.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
                                override fun onComplete(requestId: Long) { view.alpha = 1f }
                            })
                        }
                    }
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        if (request.url.host == HOST && request.url.scheme == "https" && request.url.path.orEmpty().startsWith("/assets/chat-demo/"))
                            loader.shouldInterceptRequest(request.url)?.let { return it }
                        return WebResourceResponse("text/plain","utf-8",java.io.ByteArrayInputStream(byteArrayOf()))
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                        if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR)
                            android.util.Log.w("ReaderChat", message.message().take(300))
                        return true
                    }
                    override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                        chooser?.onReceiveValue(null)
                        chooser = callback
                        try {
                            val types = params.acceptTypes.flatMap { it.split(',') }.map { it.trim() }
                            when {
                                "image/*" in types && params.isCaptureEnabled -> {
                                    val dir = File(context.cacheDir, "captures/chat-camera")
                                    check(dir.isDirectory || dir.mkdirs())
                                    val expiry = System.currentTimeMillis() - 86_400_000L
                                    dir.listFiles()?.filter { it.lastModified() < expiry }?.forEach { it.delete() }
                                    val photo = File.createTempFile("photo-", ".jpg", dir)
                                    cameraFile = photo
                                    camera.launch(cameraUri(photo))
                                }
                                "image/*" in types -> photos.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                else -> pick.launch(types.filter { '/' in it }.distinct().toTypedArray())
                            }
                        } catch (e: Exception) {
                            cameraFile?.delete()
                            cameraFile = null
                            finishPick(null)
                            android.widget.Toast.makeText(context, com.tools123.epubreader.R.string.label_operation_failed_try_again, android.widget.Toast.LENGTH_SHORT).show()
                        }
                        return true
                    }
                }
                val host = DemoBridge(this,vm,webTabs,onOpenWebAddress,onOpenBook, save = { data,mime ->
                    saving = data
                    save.launch(android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType(mime)
                        .putExtra(android.content.Intent.EXTRA_TITLE,"修图结果."+mime.substringAfter('/')))
                }, exportFile = { file,mime,name ->
                    fileExport=file
                    exportDocument.launch(android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE).setType(mime).putExtra(android.content.Intent.EXTRA_TITLE,name))
                })
                bridge = host
                addJavascriptInterface(host,"ReaderChat")
                web = this
                loadUrl(PAGE)
            }
        }, update = { it.setBackgroundColor(colors.background.toArgb()) }, onRelease = { view -> web = null; chooser?.onReceiveValue(null); chooser = null; bridge?.closeTask(); bridge?.scope?.cancel()
            view.removeJavascriptInterface("ReaderChat"); view.stopLoading(); view.destroy() })
        bridge?.let { host ->
            host.conversionImage?.let { image -> com.tools123.epubreader.ui.shelf.FolderImageViewer(image) {host.conversionImage=null} }
            host.filePlan?.let { plan -> FileOperationSheet(plan,host.filePlanBusy,host.filePlanError,host::closeFilePlan,host::stopFilePlan,host::startFilePlan,storageLabel=host.copyFolder(plan),save={host.fileOperationResult(it,plan.session,"save")}) { host.fileOperationResult(it,plan.session,"open") } }
            host.batchOcr?.let { com.tools123.epubreader.ui.tools.PdfOcrProgressDialog(it.progress,it.preview,host::stopFilePlan) }
            host.duplicateReport?.let { report -> DuplicateReviewSheet(report,host.duplicateBusy,host.duplicateMoved,host.duplicateError,host::closeDuplicates,host::openDuplicate,host::confirmDuplicates) }
            host.citationView?.let { source -> DocumentCitationSheet(source,host::dismissCitation) { host.openCitation(source.source,it) } }
            host.pendingPlan?.let { plan ->
                AlertDialog(onDismissRequest = { host.answerPlan(false) }, title = { Text("确认任务计划") },
                    text = { Text(plan, Modifier.verticalScroll(rememberScrollState())) },
                    confirmButton = { TextButton(onClick = { host.answerPlan(true) }) { Text("同意并开始") } },
                    dismissButton = { TextButton(onClick = { host.answerPlan(false) }) { Text("取消") } })
            }
            if (host.liveTask != null) LiveBrowserTask(webTabs, host.phase, host.taskStep, host.taskStatus, host.taskFinished, host.paused, host::toggleControl, host::closeTask, onDownloads)
        }
    }
}
