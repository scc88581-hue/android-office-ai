package com.tools123.epubreader.ui.browser

import com.tools123.epubreader.ui.i18n.uiText

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tools123.epubreader.net.BrowserMoneyPolicy
import com.tools123.epubreader.core.AppContainer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal class WebTab(val id: String, container: AppContainer, val profile: String? = null, val chatId: String? = null) : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    val browser = ViewModelProvider(this, BrowserViewModel.factory(container, startInWeb = true, taskProfile = profile))[BrowserViewModel::class.java]
}

internal class BrowserTabs(private val container: AppContainer, context: Context) : ViewModel() {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("web_tabs_v1", Context.MODE_PRIVATE)
    val entries = mutableStateListOf<WebTab>()
    var active by mutableStateOf<WebTab?>(null)
        private set
    private val recentTabs = mutableListOf<WebTab>()
    private val watchers = mutableMapOf<WebTab, Job>()

    init {
        val saved = runCatching { JSONArray(prefs.getString("tabs","[]")) }.getOrDefault(JSONArray())
        for (i in 0 until saved.length()) {
            val row = saved.optJSONObject(i) ?: continue
            val tab = WebTab(row.optString("id"), container)
            entries.add(tab)
            row.optString("url").takeIf(BrowserNavigation::isWebUrl)?.let(tab.browser::openShortcut)
        }
        if (entries.isEmpty()) entries.add(WebTab(UUID.randomUUID().toString(),container))
        val record = runCatching { JSONObject(prefs.getString("lastTaskPage", null).orEmpty()) }.getOrNull()
        if (record != null && BrowserNavigation.isWebUrl(record.optString("url")) &&
            record.optString("chat").isNotBlank() && androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE)) {
            TaskProfiles.prepare()
            val tab = WebTab(record.getString("id"), container, TaskProfiles.prefix + UUID.randomUUID(), record.getString("chat"))
            configureRecovery(tab, record)
            tab.browser.openShortcut(record.getString("url"))
            entries.add(tab)
        }
        active = entries.find { it.id == prefs.getString("active","") } ?: entries.first()
        active?.let(::activate)
        entries.forEach(::watch)
    }

    private fun configureRecovery(tab: WebTab, record: JSONObject? = null) {
        val controller = tab.browser.pageController(app)
        controller.restorePosition = record
        controller.manualOnCreate = record != null
        controller.onPosition = { url, position ->
            if ((taskTab === tab || tab in entries) && (taskTab == null || taskTab === tab) && !tab.chatId.isNullOrBlank()) {
                val next = JSONObject().put("id",tab.id).put("chat",tab.chatId).put("url",url).put("position",position)
                prefs.edit().putString("lastTaskPage",next.toString()).apply()
            }
        }
    }
    private fun watch(tab: WebTab) {
        watchers[tab] = viewModelScope.launch {
            tab.browser.state.map { if (it.navVisible) "" else it.url }.distinctUntilChanged().collect { persist() }
        }
    }
    private fun persist() {
        val rows = JSONArray()
        for (tab in entries) {
            if (tab.profile != null) continue
            val state = tab.browser.state.value
            rows.put(JSONObject().put("id",tab.id).put("url",if (state.navVisible) "" else state.url))
        }
        prefs.edit().putString("tabs",rows.toString()).putString("active",active?.id).apply()
    }
    private fun activate(tab: WebTab) {
        active = tab
        recentTabs.remove(tab)
        recentTabs.add(tab)
        while (recentTabs.size > 4) {
            val old = recentTabs.removeAt(0)
            if (old.profile == null) old.browser.releaseParkedPage()
        }
    }
    fun select(tab: WebTab) { activate(tab); persist() }
    fun newTab(url: String? = null) {
        val tab = WebTab(UUID.randomUUID().toString(),container)
        url?.takeIf(BrowserNavigation::isWebUrl)?.let(tab.browser::openShortcut)
        entries.add(tab)
        activate(tab)
        watch(tab)
        persist()
    }
    fun close(tab: WebTab) {
        val index = entries.indexOf(tab)
        if (index < 0) return
        if (tab.profile != null && runCatching { JSONObject(prefs.getString("lastTaskPage","{}")!!).optString("id") }.getOrNull() == tab.id)
            prefs.edit().remove("lastTaskPage").apply()
        watchers.remove(tab)?.cancel()
        recentTabs.remove(tab)
        entries.removeAt(index)
        if (entries.isEmpty()) newTab()
        else if (active === tab) activate(entries[index.coerceAtMost(entries.lastIndex)])
        tab.viewModelStore.clear()
        tab.profile?.let(TaskProfiles::remove)
        persist()
    }
    var taskTab by mutableStateOf<WebTab?>(null)
        private set

    private var runId: String? = null

    fun startTask(id: String, suppliedUrl: String?, chatId: String) {
        check(taskTab == null)
        val retained = entries.firstOrNull { it.profile != null && chatId.isNotBlank() && it.chatId == chatId }
        runId = id
        if (retained != null) {
            taskTab = retained
            val controller = retained.browser.pageController(app)
            (controller.obtainView(app) as TaskWebView).manual = false
            retained.browser.state.value.load?.let(controller::loadRequest)
            suppliedUrl?.takeIf { BrowserNavigation.isWebUrl(it) && it != retained.browser.state.value.url }?.let {
                retained.browser.openShortcut(it)
                controller.loadRequest(requireNotNull(retained.browser.state.value.load))
            }
            return
        }
        TaskProfiles.prepare()
        val tab = WebTab(id, container, TaskProfiles.prefix + UUID.randomUUID(), chatId)
        taskTab = tab
        configureRecovery(tab)
        try {
            val controller = tab.browser.pageController(app)
            controller.obtainView(app)
            suppliedUrl?.takeIf(BrowserNavigation::isWebUrl)?.let {
                tab.browser.openShortcut(it)
                controller.loadRequest(requireNotNull(tab.browser.state.value.load))
            }
        } catch (e: Exception) {
            endTask(id)
            throw e
        }
    }

    fun keepTaskPage(id: String) {
        val tab = taskTab?.takeIf { runId == id } ?: return
        val state = tab.browser.state.value
        if (state.navVisible || !BrowserNavigation.isWebUrl(state.url)) {
            endTask(id)
            return
        }
        taskTab = null
        (tab.browser.pageController(app).webView as? TaskWebView)?.manual = true
        if (tab in entries) { activate(tab); persist(); return }
        val previous = entries.firstOrNull { it.profile != null }
        entries.add(tab)
        activate(tab)
        previous?.let(::close)
        persist()
    }

    fun endTask(id: String) {
        val tab = taskTab?.takeIf { runId == id } ?: return
        taskTab = null
        tab.viewModelStore.clear()
        TaskProfiles.remove(requireNotNull(tab.profile))
    }

    override fun onCleared() {
        if (taskTab in entries) taskTab = null else runId?.let(::endTask)
        watchers.values.forEach { it.cancel() }
        entries.forEach { it.viewModelStore.clear(); it.profile?.let(TaskProfiles::remove) }
    }

    suspend fun operate(action: String, value: String, read: Boolean, taskId: String): String = withContext(Dispatchers.Main.immediate) {
        if (BrowserMoneyPolicy.matches(value)) return@withContext BrowserMoneyPolicy.refusal
        val tab = requireNotNull(taskTab?.takeIf { runId == taskId }) { "隔离任务页已关闭" }
        val vm = tab.browser
        val controller = vm.pageController(app)
        val view = controller.webView ?: controller.obtainView(app)
        check((view as TaskWebView).manual == false)
        view.onResume()
        try {
            suspend fun evaluate(script: String): String = suspendCancellableCoroutine { cont ->
                check(cont.isActive && taskTab === tab && !view.manual)
                view.evaluateJavascript(script) { raw ->
                    if (cont.isActive) cont.resumeWith(runCatching {
                        check(taskTab === tab) { "任务页已关闭" }
                        check(raw != null && raw != "null") { "网页暂未返回可读内容" }
                        org.json.JSONTokener(raw).nextValue().toString()
                    })
                }
            }
            val controls = """const fields=[...document.querySelectorAll('button,[role=button],input,textarea')].filter(el=>
                !el.disabled && !el.closest('[inert]') && el.getClientRects().length && getComputedStyle(el).visibility==='visible' &&
                (!(el instanceof HTMLInputElement)||['text','search','email','url','tel','button','submit','checkbox','radio'].includes(el.type))).slice(0,100);
                const label=el=>(el.getAttribute('aria-label')||el.labels?.[0]?.innerText||el.innerText||el.placeholder||
                    (['button','submit'].includes(el.type)?el.value:'')||el.name||el.id||'').trim().slice(0,160);
                const writable=el=>(el instanceof HTMLTextAreaElement || (el instanceof HTMLInputElement &&
                    ['text','search','email','url','tel'].includes(el.type))) && !el.readOnly;"""
            val moneyCheck = """const money=new RegExp(${JSONObject.quote(BrowserMoneyPolicy.pattern)},'iu');
                const risky=s=>money.test(String(s||'').normalize('NFKC'));
                const transaction=s=>/amount due|total due|应付金额|确认预订|checkout|结账|付款|cc-number/i.test(s||'');
                const moneyPage=()=>transaction(location.pathname)||transaction(document.title)||
                    transaction(document.body?.innerText)||!!document.querySelector('input[autocomplete^="cc-"]');"""
            // Use the same scroll surface for moving, observing and numbering links.
            val viewport = """const root=document.scrollingElement||document.documentElement;
                const height=innerHeight,width=innerWidth;
                const candidates=new Map();
                for(const x of [.3,.5,.7])for(const y of [.35,.55,.75]){
                    for(let e=document.elementFromPoint(width*x,height*y);e;e=e.parentElement){
                        if(e!==root && e.clientHeight>=height*.25 && e.scrollHeight>e.clientHeight+2 &&
                           /^(auto|scroll|overlay)$/.test(getComputedStyle(e).overflowY)){
                            candidates.set(e,(candidates.get(e)||0)+1);break;
                        }
                    }
                }
                const pane=[...candidates].sort((a,b)=>b[1]-a[1])[0]?.[0]||root;
                const visible=e=>{const r=e.getBoundingClientRect();
                    if(r.width<=0||r.height<=0||r.bottom<=0||r.top>=height||r.right<=0||r.left>=width)return false;
                    const x=(Math.max(0,r.left)+Math.min(width,r.right))/2,y=(Math.max(0,r.top)+Math.min(height,r.bottom))/2;
                    const hit=document.elementFromPoint(x,y);return !!hit && (e.contains(hit)||hit.contains(e));};"""
            val inspect = """(()=>{$controls $viewport const links=[],headings=[];
                const anchors=[...document.links].filter(a=>a.getClientRects().length && /^https?:$/.test(a.protocol) && a.href.length<=2048);
                for(const a of anchors){const title=(a.innerText||a.getAttribute('aria-label')||a.querySelector('img')?.alt||'').trim();
                    if(title)links.push({number:links.length+1,title:title.slice(0,160),url:a.href,inView:visible(a)});}
                for(const h of document.querySelectorAll('h1,h2,h3'))if(visible(h)&&headings.length<32)headings.push(h.innerText.slice(0,160));
                const excerpt=[];const walker=document.createTreeWalker(pane,NodeFilter.SHOW_TEXT);let length=0;
                while(walker.nextNode() && length<2400){const n=walker.currentNode,t=n.textContent.trim(),e=n.parentElement;
                    if(t && e && !e.closest('script,style,noscript') && visible(e)){excerpt.push(t.slice(0,400));length+=excerpt[excerpt.length-1].length;}}
                return {url:location.href,title:document.title,scroll:Math.round(pane.scrollTop),atBottom:pane.scrollTop+pane.clientHeight>=pane.scrollHeight-2,
                    viewportText:excerpt.join(' ').slice(0,2400),headings,links:[...links.filter(a=>a.inView),...links.filter(a=>!a.inView)].slice(0,60),
                    controls:fields.map((el,i)=>({number:i+1,label:label(el),kind:writable(el)?'input':'button',
                    submitted:el.__readerSubmittedTask===${JSONObject.quote(taskId)}||undefined,filled:writable(el)?!!el.value:undefined,
                    checked:['checkbox','radio'].includes(el.type)?el.checked:undefined})),text:(document.body?.innerText||'').slice(0,2000)}})()"""
            if (action in setOf("follow","inspect","scroll","read","click","fill")) {
                check(!vm.state.value.navVisible) { "当前标签页还没有打开网页" }
                vm.state.value.load?.let(controller::loadRequest)
                withTimeoutOrNull(20000) { vm.state.first { !it.loading } } ?: error("网页加载超时")
                vm.state.value.error?.let { error(it) }
            }
            val result = when (action) {
                "open" -> {
                    val url = value
                    require(BrowserNavigation.isWebUrl(url) && value.isNotBlank()) { "请输入有效的网址或搜索词" }
                    vm.openShortcut(url)
                    controller.loadRequest(requireNotNull(vm.state.value.load))
                    "已在 Web 标签页打开 $url"
                }
                "back" -> {
                    check(controller.goBack()) { "当前标签页没有上一页" }
                    "已返回上一页"
                }
                "inspect" -> {
                    var failure: Exception? = null
                    var observed: JSONObject? = null
                    for (attempt in 0..2) {
                        try {
                            val candidate = JSONObject(evaluate(inspect))
                            if (BrowserNavigation.isWebUrl(candidate.optString("url"))) { observed = candidate; break }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { failure = e }
                        if (attempt < 2) delay(300)
                    }
                    val snapshot = observed ?: JSONObject(evaluate("""(()=>({url:location.href,title:document.title,
                        viewportText:(document.body?.innerText||'').slice(0,4500)}))()"""))
                    if (!BrowserNavigation.isWebUrl(snapshot.optString("url"))) throw failure ?: IllegalStateException("网页尚未载入")
                    // Trim whole entries to keep valid JSON even on link-heavy pages.
                    for (key in listOf("links","controls")) {
                        val rows = snapshot.optJSONArray(key) ?: continue
                        var budget = 6000
                        val compact = JSONArray()
                        for (i in 0 until rows.length()) {
                            val row = rows.getJSONObject(i)
                            budget -= row.toString().length
                            if (budget < 0) break
                            compact.put(row)
                        }
                        snapshot.put(key,compact)
                    }
                    controller.taskDownloadId?.let { id ->
                        val manager = app.getSystemService(android.app.DownloadManager::class.java)
                        manager.query(android.app.DownloadManager.Query().setFilterById(id))?.use { cursor ->
                            if (cursor.moveToFirst()) snapshot.put("systemDownload", JSONObject()
                                .put("name", cursor.getString(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_TITLE)))
                                .put("status", when (cursor.getInt(cursor.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS))) {
                                    android.app.DownloadManager.STATUS_SUCCESSFUL -> "saved"
                                    android.app.DownloadManager.STATUS_FAILED -> "failed"
                                    else -> "pending"
                                }))
                        }
                    }
                    return@withContext snapshot.toString()
                }
                "handoff" -> {
                    val target = JSONObject.quote(value.trim())
                    val found = JSONObject(evaluate("""(()=>{$controls $viewport
                        const name=e=>(e.innerText||e.getAttribute('aria-label')||e.value||'').trim();
                        const targets=[...new Set([...document.links,...fields])].filter(e=>e.getClientRects().length &&
                            (name(e)===$target || (e.tagName==='A' && e.href===$target)));
                        if(targets.length!==1)return {ok:false};
                        const e=targets[0];e.scrollIntoView({block:'center',behavior:'instant'});
                        if(!visible(e))return {ok:false};
                        e.animate([{outline:'4px solid #4285f4'},{outline:'4px solid transparent'}],{duration:1800,iterations:3});
                        return {ok:true,label:name(e).slice(0,120)}})()"""))
                    if (!found.optBoolean("ok")) return@withContext "操作未确认：没有定位到唯一可见入口，请打开详情页或指定精确链接。"
                    return@withContext "需要手动确认：已定位「${found.optString("label")}」。请手动操作，完成后点继续。"
                }
                "follow" -> {
                    val links = JSONObject(evaluate(inspect)).getJSONArray("links")
                    val items = (0 until links.length()).map(links::getJSONObject)
                    val label = value.trim()
                    require(label.isNotEmpty()) { "请输入链接名称或编号" }
                    val link = label.toIntOrNull()?.let { items.find { link -> link.getInt("number") == it } }
                        ?: items.firstOrNull { it.getString("url") == label || it.getString("title").equals(label,true) }
                        ?: items.filter { it.getString("title").contains(label,true) }.singleOrNull()
                        ?: error("无法唯一定位链接，请先列出当前页面的链接，再指定编号")
                    val url = link.getString("url")
                    if (BrowserMoneyPolicy.matches(url) || BrowserMoneyPolicy.matches(link.getString("title"))) return@withContext BrowserMoneyPolicy.refusal
                    require(BrowserNavigation.isWebUrl(url))
                    val previous = view.url
                    val destination = JSONObject.quote(url)
                    val navigation = evaluate("(()=>{location.assign($destination); return true})()")
                    check(navigation == "true") { "标签页已变更，请重试" }
                    if (previous != url) {
                        check(withTimeoutOrNull(15000) {
                            vm.state.first { !it.loading && (it.url != previous || it.error != null) }
                        } != null) { "已请求打开链接，未能确认页面载入" }
                        vm.state.value.error?.let { error(it) }
                    }
                    "已打开 ${link.getString("title")}：$url"
                }
                "click", "fill" -> {
                    val fill = if (action == "fill") JSONObject(value) else null
                    val target = fill?.getString("target") ?: value
                    require(target.isNotBlank()) { "请指定控件名称或编号" }
                    val change = if (fill != null) {
                        val text = JSONObject.quote(fill.getString("text"))
                        """if(!writable(el))return {error:'该控件不能填写'};
                        const proto=el instanceof HTMLTextAreaElement?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;
                        el.focus();Object.getOwnPropertyDescriptor(proto,'value').set.call(el,$text);
                        el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));
                        if(el.value!==$text)return {error:'网页未接受输入内容'};"""
                    } else """const submits=(el.form && ['submit','image'].includes(el.type)) ||
                        /提交|确认|付款|预订|下单|submit|confirm|pay|checkout|place order/i.test(label(el));
                        if(submits){
                            const task=${JSONObject.quote(taskId)};
                            if(el.__readerSubmittedTask===task)return {blocked:true};
                            el.__readerSubmittedTask=task;
                        }
                        el.click();"""
                    val result = JSONObject(evaluate("""(()=>{$moneyCheck $controls const target=${JSONObject.quote(target.trim())};
                        const hits=fields.filter(el=>label(el).toLowerCase()===target.toLowerCase());
                        const el=/^[1-9][0-9]*$/.test(target)?fields[Number(target)-1]:(hits.length===1?hits[0]:null);
                        if(!el)return {error:'未能定位唯一控件，请先列出控件，再指定编号'};
                        const form=el.form;
                        if(risky(label(el))||risky(el.formAction)||risky(form?.action)||risky(form?.innerText)||moneyPage())return {money:true};
                        if(el.__readerSubmittedTask===${JSONObject.quote(taskId)} && !writable(el))return {blocked:true};
                        el.animate([{outline:'3px solid #f2784b'},{outline:'3px solid transparent'}],1000);el.scrollIntoView({block:'center'});const name=label(el)||target;$change return {label:name}})()"""))
                    if (result.optBoolean("money")) return@withContext BrowserMoneyPolicy.refusal
                    if (result.optBoolean("blocked")) return@withContext "已跳过重复提交。读取当前结果；需要更多内容时向下滚动，或打开结果链接。"
                    check(!result.has("error")) { result.optString("error") }
                    (if (fill != null) "已填写：" else "已点击：") + result.getString("label")
                }
                "scroll" -> {
                    val target = when (value.lowercase().trim()) {
                        "up" -> "before-pane.clientHeight*.8"
                        "down" -> "before+pane.clientHeight*.8"
                        "top" -> "0"
                        "bottom" -> "pane.scrollHeight"
                        else -> error("未知滚动方向")
                    }
                    val movement = JSONObject(evaluate("""(()=>{$viewport const before=Math.round(pane.scrollTop);
                        pane.scrollTo({top:$target,behavior:'instant'});
                        return {before,after:Math.round(pane.scrollTop)}})()"""))
                    val before = movement.getInt("before")
                    val after = movement.getInt("after")
                    if (before == after) "当前方向已到边界，请使用现有结果或分页链接"
                    else "滚动位置从 $before 到 $after"

                }
                "translate" -> {
                    check(!vm.state.value.navVisible) { "当前隔离页没有可翻译的网页" }
                    vm.translateScope("page")
                    "已启动当前网页的整页翻译，目标语言为用户设置的语言，请读取页面核对结果"
                }
                "read" -> "读取当前网页"
                else -> error("未知浏览器操作")
            }
            if (read || action == "read") {
                check(!vm.state.value.navVisible) { "当前标签页还没有打开网页" }
                vm.state.value.load?.let(controller::loadRequest)
                // Let WebView dispatch navigation before inspecting its document (including goBack).
                val page = withTimeoutOrNull(20000) {
                    delay(250)
                    var snapshot: JSONObject?
                    do {
                        currentCoroutineContext().ensureActive()
                        check(taskTab === tab) { "当前标签页已切换" }
                        vm.state.value.error?.let { error(it) }
                        snapshot = if (!vm.state.value.loading && view.progress == 100) suspendCancellableCoroutine { cont ->
                            vm.capturePageForChat { if (cont.isActive) cont.resumeWith(Result.success(it)) }
                        } else null
                        if (snapshot?.optString("text").isNullOrBlank()) delay(200)
                    } while (snapshot?.optString("text").isNullOrBlank())
                    snapshot
                } ?: error("网页未能及时提供正文，可在 Web 标签页查看后重试")
                page.toString()
            } else result
        } finally { if (!view.isAttachedToWindow) view.onPause() }
    }
}

@Composable
internal fun WebTabsDialog(tabs: BrowserTabs, dismiss: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(uiText(com.tools123.epubreader.R.string.browser_tabs_count, tabs.entries.size)) }, text = {
        LazyColumn {
            items(tabs.entries, key = { it.id }) { tab ->
                val state by tab.browser.state.collectAsState()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { tabs.select(tab); dismiss() }.padding(vertical = 12.dp)) {
                        if (tab.profile != null) Text(uiText(com.tools123.epubreader.R.string.label_ai_task_tab), style = MaterialTheme.typography.labelSmall)
                        Text(if (state.navVisible) uiText(com.tools123.epubreader.R.string.browser_nav_title) else state.title.ifBlank { state.url },
                            color = if (tabs.active === tab) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!state.navVisible) Text(state.url, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { tabs.close(tab) }) { Text(uiText(com.tools123.epubreader.R.string.action_close)) }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { tabs.newTab(); dismiss() }) { Text(uiText(com.tools123.epubreader.R.string.label_new_tab)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(uiText(com.tools123.epubreader.R.string.translation_selection_done)) } })
}

internal enum class TaskPhase(private val labelRes: Int) {
    RUNNING(com.tools123.epubreader.R.string.tasks_tab_running), PAUSED(com.tools123.epubreader.R.string.action_pause), FAILED(com.tools123.epubreader.R.string.label_failed), CONFIRM(com.tools123.epubreader.R.string.label_manual_confirmation_required), DONE(com.tools123.epubreader.R.string.label_completed);
    val label get() = uiText(labelRes)
}

/** The chat stays mounted beneath the live Web tab so its streaming reply survives the task. */
@Composable
internal fun LiveBrowserTask(tabs: BrowserTabs, phase: TaskPhase, step: Int, status: String, finished: Boolean, paused: Boolean, toggle: () -> Unit, close: () -> Unit, onDownloads: () -> Unit) {
    val tab = tabs.taskTab ?: return
    val vm = tab.browser
    val context = androidx.compose.ui.platform.LocalContext.current
    val controller = remember(tab) { vm.pageController(context) }
    val page by vm.state.collectAsState()
    androidx.compose.ui.window.Dialog(onDismissRequest = close,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(page.title.ifBlank { "Web" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(page.url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                    if (!finished) TextButton(onClick = toggle) { Text(if (paused) uiText(com.tools123.epubreader.R.string.action_continue) else uiText(com.tools123.epubreader.R.string.action_stop)) }
                    if (paused || finished) TextButton(onClick = close) { Text(if (finished) uiText(com.tools123.epubreader.R.string.label_return_to_chat) else uiText(com.tools123.epubreader.R.string.label_end)) }
                    BrowserOverflowMenu(vm, page.title, page.url, onDownloads)
                }
                Box(Modifier.weight(1f)) { BrowserWebView(controller, Modifier.fillMaxSize(), shown = !page.navVisible) }
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(phase.label, style = MaterialTheme.typography.labelLarge,
                                color = when (phase) {
                                    TaskPhase.FAILED -> MaterialTheme.colorScheme.error
                                    TaskPhase.CONFIRM -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.primary
                                })
                            Text(uiText(com.tools123.epubreader.R.string.browser_task_step, step), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(status, maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
