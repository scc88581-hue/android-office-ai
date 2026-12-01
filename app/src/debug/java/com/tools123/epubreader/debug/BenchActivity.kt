package com.tools123.epubreader.debug

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import com.tools123.epubreader.Tools123ReaderApp
import com.tools123.epubreader.data.offline.NativeLlama
import com.tools123.epubreader.data.offline.OfflineBatchFormat
import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Debug-only translation benchmark, started straight from adb so no shelf or reader flow is involved:
 *
 *   adb shell am start -n com.tools123.epubreader/.debug.BenchActivity --es mode engine --es rounds 2
 *
 * mode=engine runs the production offline path (instruction prompt, chunking, partial output).
 * mode=raw runs the model directly so model speed and thread count can be varied per run.
 * model=/sdcard/.../x.gguf measures a GGUF that was pushed onto the device instead of the one the app
 * downloaded, which is how a model that is not in the app's catalogue yet gets tried out.
 * mode=ab runs every line of texts=/sdcard/.../file.txt twice - our harness and the shape the
 * competing on-device app uses - and writes the answers to files/bench_ab.txt.
 * Results are logged with tag Bench and shown on screen.
 */
class BenchActivity : Activity() {

    companion object {
        const val TAG = "Bench"

        // The exact text typed into Tencent Hy Translate (English to Simplified Chinese).
        const val TEXT =
            "The only way to make on device translation feel instant is to show the answer " +
                "while the model is still working which requires a token callback in the engine"
    }

    private val views = StringBuilder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var output: TextView? = null

    private fun say(line: String) {
        Log.i(TAG, line)
        views.append(line).append('\n')
        runOnUiThread { output?.text = views.toString() }
    }

    override fun onDestroy() {
        scope.cancel()
        output = null
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val label = TextView(this)
        label.textSize = 13f
        output = label
        val scroll = ScrollView(this)
        scroll.addView(label)
        setContentView(scroll)

        val app = applicationContext as Tools123ReaderApp
        // text_file avoids adb's command line for long or non-ASCII input: the fixture is pushed first.
        val text = intent.getStringExtra("text_file")?.let { path ->
            File(path).takeIf { it.isFile }?.readText()?.trim()
        } ?: intent.getStringExtra("text") ?: TEXT
        val target = intent.getStringExtra("target") ?: "简体中文"
        val mode = intent.getStringExtra("mode") ?: "engine"
        val threads = intent.getStringExtra("threads")?.toIntOrNull() ?: 8
        val ctxSize = intent.getStringExtra("ctx")?.toIntOrNull() ?: 4096
        val rounds = intent.getStringExtra("rounds")?.toIntOrNull() ?: 2
        val modelOverride = intent.getStringExtra("model")
        val tokenLimit = intent.getStringExtra("tokens")?.toIntOrNull()

        scope.launch {
            try {
                if (mode == "quality_models") {
                    app.container.ocrModels.snapshot()
                    say("OCR FILES PASS")
                    return@launch
                }
                if (mode == "quality_native") { qualityNative(app.container, ::say); return@launch }
                if (mode == "quality_web") { qualityWeb(this@BenchActivity, app.container, ::say); return@launch }
                if (mode == "power_check") {
                    val policy = com.tools123.epubreader.data.offline.AiPolicy
                    check(policy.state.value.battery <= 10)
                    check(runCatching { policy.checkAllowed() }.isFailure)
                    say("POWER PASS battery=${policy.state.value.battery} blocked by battery policy")
                    return@launch
                }
                if (mode == "reader_speech") {
                    val saved = app.container.settings.speechSettings.first()
                    check(saved.engine == com.tools123.epubreader.data.prefs.SpeechEngine.SYSTEM)
                    val player = app.container.speech.playerFor(saved, app.container.settings.apiConfig.first())
                    val started = SystemClock.elapsedRealtime()
                    check(player.prepare("zh-CN") == null)
                    check(player.speak("你好，欢迎阅读。") == null)
                    app.container.speech.endSession(player)
                    say("READER SPEECH PASS engine=${saved.engine} ms=${SystemClock.elapsedRealtime() - started}")
                    return@launch
                }
                if (mode == "clip") {
                    // Put the benchmark text on the clipboard so another app can paste byte-identical input.
                    val clip = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clip.setPrimaryClip(android.content.ClipData.newPlainText("bench", text))
                    say("clipboard set chars=" + text.length)
                    return@launch
                }
                val file = app.container.offlineModels.modelFile()
                if (mode == "native") {
                    if (!NativeLlama.available) {
                        say("native library unavailable on this ABI")
                        return@launch
                    }
                    val file0 = modelOverride?.let { File(it) } ?: app.container.offlineModels.modelFile()
                    say("model=${file0.name} bytes=${file0.length()} exists=${file0.isFile}")
                    say("sys_native=" + NativeLlama.nativeSystemInfo())
                    val loadStart = SystemClock.elapsedRealtime()
                    val handle = NativeLlama.nativeLoad(file0.absolutePath, ctxSize, threads, 512)
                    say("load_ms=" + (SystemClock.elapsedRealtime() - loadStart) + " handle=" + handle)
                    if (handle != 0L) {
                        val segments = listOf(text)
                        val promptText = OfflineBatchFormat.singlePrompt(text, target, null, "")
                        repeat(rounds) { round ->
                            val stats = LongArray(5)
                            var partials = 0
                            var firstPartial = -1L
                            val start = SystemClock.elapsedRealtime()
                            val out = NativeLlama.nativeComplete(
                                handle, promptText, tokenLimit ?: OfflineBatchFormat.maxTokens(segments),
                                0.7f, 0.6f, 20, stats,
                            ) { partial ->
                                partials += 1
                                if (firstPartial < 0) firstPartial = SystemClock.elapsedRealtime() - start
                            }
                            say(
                                "round=$round mode=native threads=$threads total_ms=" + (SystemClock.elapsedRealtime() - start) +
                                    " prompt_ms=" + stats[0] + " gen_ms=" + stats[1] + " tokens=" + stats[2] +
                                    " first_partial_ms=" + firstPartial + " partials=$partials out_chars=" + out.length,
                            )
                            say("out_native=" + out.replace('\n', ' '))
                        }
                        NativeLlama.nativeRelease(handle)
                    }
                    return@launch
                }
                if (mode == "batch") {
                    // The web page translator puts several units in one request with numbered lines and
                    // parses the answer back apart; this exercises that shape against the native engine.
                    val units = listOf(
                        "u1" to text,
                        "u2" to "Quantization decides how much memory the weights occupy on a phone.",
                        "u3" to "The reader replaces a paragraph each time a longer answer arrives.",
                    )
                    val start = SystemClock.elapsedRealtime()
                    val answers = app.container.offlineTranslation.translateBatch(units, target)
                    say("round=0 mode=batch total_ms=" + (SystemClock.elapsedRealtime() - start) + " answers=" + answers.size)
                    answers.forEach { (id, value) -> say("batch_$id=" + value.replace('\n', ' ')) }
                    return@launch
                }
                if (mode == "ab") {
                    if (!NativeLlama.available) {
                        say("native library unavailable on this ABI")
                        return@launch
                    }
                    // Two harness shapes over the same inputs. A mirrors the production call. B mirrors
                    // the shape the competing on-device app runs: a system turn, a repetition penalty,
                    // double the context, a quarter of the batch and a 4096 token output budget. The
                    // report goes to a UTF-8 file because adb cannot carry CJK back out reliably.
                    val sources = intent.getStringExtra("texts")?.let { path ->
                        File(path).takeIf { it.isFile }?.readText()
                            ?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toList()
                    } ?: listOf(TEXT)
                    val target = if (intent.getStringExtra("target") == "en") "英语" else "简体中文"
                    val system = "你是翻译引擎。只输出译文，不要解释，不要复述原文，不要加格式标记。"
                    val report = StringBuilder("target=$target inputs=${sources.size}\n")
                    sources.forEachIndexed { index, source ->
                        report.append("\n# input ").append(index).append('\n').append(source).append('\n')
                        val plans = listOf(
                            // label, ctx, batch, system turn on, repetition penalty, output budget
                            Quint("A_ours", 4096, 512, false, 1.0f, 0),
                            Quint("B_hy", 8192, 128, true, 1.05f, 4096),
                            Quint("C_sys", 4096, 512, true, 1.0f, 0),
                            Quint("D_pen", 4096, 512, false, 1.05f, 0),
                            Quint("E_ctx", 8192, 128, false, 1.0f, 4096),
                        )
                        for ((label, context, batch, useSystem, penalty, budgetTokens) in plans) {
                            val handle = NativeLlama.nativeLoad(file.absolutePath, context, threads, batch)
                            if (handle == 0L) {
                                report.append("  ").append(label).append(": load failed\n")
                                continue
                            }
                            val budget = if (budgetTokens > 0) budgetTokens else OfflineBatchFormat.maxTokens(listOf(source))
                            val stats = LongArray(5)
                            val started = SystemClock.elapsedRealtime()
                            val answer = NativeLlama.nativeCompleteEx(
                                handle,
                                if (useSystem) system else null,
                                OfflineBatchFormat.singlePrompt(source, target, null, ""),
                                budget,
                                0.7f, 0.6f, 20,
                                penalty,
                                if (useSystem) arrayOf("</s>", "<|im_end|>") else null,
                                stats,
                            ) { }
                            NativeLlama.nativeRelease(handle)
                            report.append("  ").append(label)
                                .append(" ctx=").append(context).append(" batch=").append(batch)
                                .append(" budget=").append(budget)
                                .append(" sys=").append(if (useSystem) 1 else 0)
                                .append(" pen=").append(penalty)
                                .append(" total_ms=").append(SystemClock.elapsedRealtime() - started)
                                .append(" prompt_ms=").append(stats[0]).append(" gen_ms=").append(stats[1])
                                .append(" tokens=").append(stats[2]).append(" chars=").append(answer.length)
                                .append('\n')
                            report.append("  out=").append(answer.replace('\n', ' ')).append('\n')
                            say("ab $label input=$index total_ms=" + (SystemClock.elapsedRealtime() - started) +
                                " tokens=" + stats[2] + " chars=" + answer.length)
                        }
                    }
                    val reportFile = File(getExternalFilesDir(null), "bench_ab.txt")
                    reportFile.writeText(report.toString())
                    say("ab report bytes=" + reportFile.length() + " path=" + reportFile.absolutePath)
                    return@launch
                }
                say("begin mode=$mode threads=$threads ctx=$ctxSize rounds=$rounds model=" + file.name + " bytes=" + file.length())
                if (mode != "engine") {
                    val loadStart = SystemClock.elapsedRealtime()
                    val model = Llama.loadModel(
                        modelPath = file.absolutePath,
                        config = LlamaConfig(contextSize = ctxSize, threads = threads, temperature = 0.7f, topP = 0.6f, topK = 20),
                    )
                    say("load_ms=" + (SystemClock.elapsedRealtime() - loadStart))
                    say("sys=" + Llama.getSystemInfo())
                    val segments = listOf(text)
                    // mode=prompt builds the same instruction prompt the production path uses, so the
                    // only variable is the thread count. mode=raw continues the text itself.
                    val prompt = if (mode == "prompt") OfflineBatchFormat.singlePrompt(text, target, null, "") else text
                    val tokens = if (mode == "prompt") OfflineBatchFormat.maxTokens(segments) else 256
                    repeat(rounds) { round ->
                        val start = SystemClock.elapsedRealtime()
                        val result = Llama.complete(model, prompt = prompt, maxTokens = tokens)
                        say(
                            "round=$round mode=$mode threads=$threads total_ms=" + (SystemClock.elapsedRealtime() - start) +
                                " prompt_ms=" + result.promptEvalTimeMs + " gen_ms=" + result.generateTimeMs +
                                " tokens=" + result.tokensGenerated + " tps=" + result.tokensPerSecond +
                                " out_chars=" + result.text.length,
                        )
                        say("out_$mode=" + result.text.replace('\n', ' '))
                    }
                    Llama.releaseModel(model)
                } else {
                    repeat(rounds) { round ->
                        val start = SystemClock.elapsedRealtime()
                        var firstPartial = -1L
                        var partials = 0
                        val out = app.container.offlineTranslation.translate(text, target, null, "") { partial ->
                            partials += 1
                            if (firstPartial < 0) firstPartial = SystemClock.elapsedRealtime() - start
                            say("round=$round partial#$partials at_ms=" + (SystemClock.elapsedRealtime() - start) + " chars=" + partial.length)
                        }
                        say(
                            "round=$round mode=engine total_ms=" + (SystemClock.elapsedRealtime() - start) +
                                " first_partial_ms=" + firstPartial + " partials=$partials out_chars=" + out.length,
                        )
                    }
                }
                say("end mode=$mode")
            } catch (t: Throwable) {
                say("bench failed: $t")
            }
        }
    }
}

/** One harness shape for mode=ab: context, batch, system turn, repetition penalty, output budget. */
private data class Quint(
    val label: String,
    val context: Int,
    val batch: Int,
    val useSystem: Boolean,
    val penalty: Float,
    val budget: Int,
)
