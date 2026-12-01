package com.tools123.epubreader.data.offline

import android.content.*
import android.os.BatteryManager
import android.widget.Toast
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

object AiPolicy {
    data class State(val battery: Int = 100, val threshold: Int = 10, val batch: Boolean = false, val auto: Boolean = false) {
        val blocked get() = battery <= threshold.coerceAtLeast(10)
        val eqPause get() = when { blocked -> "电量保护：AI 均衡器已暂停"; batch -> "后台批量任务运行中，AI 均衡器已暂停"; auto -> "自动翻译已开启，AI 均衡器已暂停"; else -> null }
    }
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    private var prefs: android.content.SharedPreferences? = null
    private var app: Context? = null
    fun initialize(context: Context) {
        app = context.applicationContext
        prefs = context.getSharedPreferences("ai_power", Context.MODE_PRIVATE)
        mutable.update { it.copy(threshold = prefs!!.getInt("threshold", 10).coerceIn(10, 100)) }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                if (level >= 0 && scale > 0) {
                    val was = mutable.value.blocked
                    mutable.update { it.copy(battery = (100 * level / scale).coerceIn(0, 100)) }
                    updatePower(was)
                }
            }
        }
        val initial = context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        receiver.onReceive(context, initial)
        AiPriority.scheduler.powerBlocked.value = mutable.value.blocked
    }
    fun threshold(value: Int) {
        val was = mutable.value.blocked
        val v = value.coerceIn(10, 100)
        prefs?.edit()?.putInt("threshold", v)?.apply()
        mutable.update { it.copy(threshold = v) }
        updatePower(was)
    }
    private fun updatePower(wasBlocked: Boolean) {
        val blocked = mutable.value.blocked
        AiPriority.scheduler.powerBlocked.value = blocked
        if (!wasBlocked && blocked) notify("电量保护已开启，后台任务已暂停")
    }
    private val batchOwners = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun batch(value: Boolean, owner: String = "legacy") {
        if (value) batchOwners.add(owner) else batchOwners.remove(owner)
        mutable.update { it.copy(batch = batchOwners.isNotEmpty()) }
    }
    private val autoOwners = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun auto(value: Boolean, owner: String = "browser") {
        if (value) autoOwners.add(owner) else autoOwners.remove(owner)
        mutable.update { it.copy(auto = autoOwners.isNotEmpty()) }
        AiPriority.scheduler.hold("auto:$owner", value)
    }
    fun notice(message: String) = notify(message)
    private fun notify(message: String) { app?.let { context -> android.os.Handler(android.os.Looper.getMainLooper()).post { Toast.makeText(context, message, Toast.LENGTH_LONG).show() } } }
    fun checkAllowed() { check(!mutable.value.blocked) { "电量低于保护阈值，AI 功能已停用，请充电后重试" } }
    suspend fun <T> protect(block: suspend () -> T): T = AiPriority.scheduler.inference { coroutineScope {
        if (AiPriority.scheduler.managesBackgroundPower()) return@coroutineScope block()
        checkAllowed()
        val owner = currentCoroutineContext().job
        val watcher = launch { state.first { it.blocked }; owner.cancel(CancellationException("电量保护：AI 任务已停止")) }
        try { block() } finally { watcher.cancel() }
    } }
}
