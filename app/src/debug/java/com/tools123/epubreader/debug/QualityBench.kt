package com.tools123.epubreader.debug

import android.app.Activity
import android.os.SystemClock
import android.webkit.WebView
import com.tools123.epubreader.core.AppContainer
import com.tools123.epubreader.data.offline.ModelResidency
import com.tools123.epubreader.data.web.WebAnswerSink
import com.tools123.epubreader.data.web.WebTextTranslator
import com.tools123.epubreader.ui.browser.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

suspend fun qualityNative(c: AppContainer, say: (String) -> Unit) {
    c.offlineTranslation.prepare()
    val generation = CoroutineScope(currentCoroutineContext()).launch {
        c.offlineTranslation.translate("This is a long cancellation test sentence. ".repeat(80), "简体中文")
        error("Long generation finished before cancellation test")
    }
    delay(250)
    val started = SystemClock.elapsedRealtime()
    generation.cancelAndJoin()
    check(!ModelResidency.busy.value)
    say("CANCEL PASS latency_ms=${SystemClock.elapsedRealtime() - started}")
    var first = -1L
    val then = SystemClock.elapsedRealtime()
    val output = c.offlineTranslation.translate("Hello, how are you?", "简体中文") { if (first < 0) first = SystemClock.elapsedRealtime() - then }
    check(output.isNotBlank())
    say("AFTER CANCEL PASS first_ms=$first total_ms=${SystemClock.elapsedRealtime()-then}")
    check(ModelResidency.loaded.value == "翻译")
    say("TRANSLATION RESIDENCY PASS")
}

private suspend fun WebView.js(script: String): String = withContext(Dispatchers.Main) {
    suspendCancellableCoroutine { continuation -> evaluateJavascript(script) { if (continuation.isActive) continuation.resumeWith(Result.success(it)) } }
}

suspend fun qualityWeb(activity: Activity, c: AppContainer, say: (String) -> Unit) = coroutineScope {
    val workScope = this
    val config = c.settings.apiConfig.first().copy(offlineTranslation = true, targetLanguage = "简体中文")
    val controller = BrowserWebViewController(BrowserScript.load(activity))
    val translator = WebTextTranslator(c.offlineTranslation, cache = c.webTranslationCache)
    val jobs = mutableMapOf<String, Job>()
    var requests = 0
    var active = 0
    var maxActive = 0
    val finished = CompletableDeferred<Unit>()
    val view = withContext(Dispatchers.Main) {
        controller.onBatchCancel = { jobs.remove(it)?.cancel() }
        controller.onBatch = { batch, sink ->
            check(batch.pieces.none { it.source.contains("HIDDEN") || it.source.contains("OFFSCREEN") })
            requests++
            jobs[batch.requestId] = workScope.launch(Dispatchers.Main) {
                active++; maxActive = maxOf(active, maxActive)
                val start = SystemClock.elapsedRealtime()
                var first = -1L
                try {
                    translator.translate(batch.pieces, config, object : WebAnswerSink {
                        override fun partial(pieceId: String, text: String) { if (first < 0) first = SystemClock.elapsedRealtime() - start; sink.partial(pieceId, text) }
                        override fun answered(answers: Map<String, String>) = sink.answered(answers)
                        override fun finish() = sink.finish()
                        override fun fail(message: String) = sink.fail(message)
                    })
                    sink.finish()
                    say("WEB segment=${batch.requestId} first_ms=$first total_ms=${SystemClock.elapsedRealtime()-start}")
                    if (requests >= 2) finished.complete(Unit)
                } finally { active-- }
            }
        }
        controller.obtainView(activity).also {
            activity.setContentView(it)
            controller.startTranslate(WebTranslateConfig())
            it.loadDataWithBaseURL("https://quality.invalid/", """<html><meta name="viewport" content="width=device-width,initial-scale=1"><body><p>Hello, how are you?</p><p>Open the book.</p><p>Hello, how are you?</p><div style="display:none">HIDDEN DISPLAY</div><span style="opacity:0">HIDDEN OPACITY</span><div style="height:4000px"></div><p>OFFSCREEN TEXT</p><script>window.qaToken='retained';</script></body></html>""", "text/html", "utf-8", null)
        }
    }
    try {
        withTimeout(120000) { finished.await() }
        delay(1500)
        check(requests == 2 && maxActive == 1) { "requests=$requests parallel=$maxActive" }
        val raw = view.js("window.InterlineTr.stats()")
        val decoded = org.json.JSONArray("[$raw]").getString(0)
        check(JSONObject(decoded).getInt("batchesInFlight") == 0)
        withContext(Dispatchers.Main) {
            controller.stopTranslate()
            controller.parkView(view)
            check(controller.obtainView(activity) === view)
            activity.setContentView(view)
        }
        check(org.json.JSONArray("[${view.js("window.qaToken")}]").getString(0) == "retained")
        say("WEB PASS visible only; duplicate cache hit; parallel=1; page retained")
    } finally {
        withContext(Dispatchers.Main) { controller.destroy() }
        jobs.values.forEach { it.cancel() }
    }
}
