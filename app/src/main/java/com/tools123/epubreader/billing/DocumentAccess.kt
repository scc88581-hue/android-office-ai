package com.tools123.epubreader.billing

import android.content.Context
import android.provider.Settings
import com.tools123.epubreader.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit

internal data class HostedModel(val name: String, val logo: String, val capabilities: List<com.tools123.epubreader.net.AiCapability>, val vision: String, val imageEdit: String)

internal class DocumentAccess(val context: Context) {
    companion object {
        const val PRODUCT = "powerreadr_pro_lifetime"
        @Volatile private var instance: DocumentAccess? = null
        fun get(context: Context): DocumentAccess = instance ?: synchronized(this) {
            instance ?: DocumentAccess(context.applicationContext).also { instance = it }
        }
    }
    private val prefs = context.getSharedPreferences("document-access-v1", Context.MODE_PRIVATE)
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    // ANDROID_ID is scoped by Android user, device and signing key. Only the scoped digest leaves the phone.
    private val scopedId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
    private val key: String = run {
        if (!scopedId.isNullOrBlank()) {
            hex(MessageDigest.getInstance("SHA-256").digest(("PowerReadr/device/v1/" + scopedId).toByteArray()))
        } else {
            prefs.getString("key", null) ?: hex(ByteArray(32).also(SecureRandom()::nextBytes)).also {
                check(prefs.edit().putString("key", it).commit())
            }
        }
    }
    val userId = hex(MessageDigest.getInstance("SHA-256").digest(key.chunked(2).map { it.toInt(16).toByte() }.toByteArray())).take(16)
    private val client = OkHttpClient.Builder().followRedirects(false).callTimeout(25, TimeUnit.SECONDS).build()
    private val config by lazy { context.assets.open("model-access.json").bufferedReader().use { JSONObject(it.readText()) } }
    private val loopbackTest = com.tools123.epubreader.BuildConfig.MANAGED_AI == "http://127.0.0.1:18491/v1"
    private val url by lazy { if (loopbackTest) "http://127.0.0.1:18491/test/billing".toHttpUrl() else config.getString("baseUrl").toHttpUrl().newBuilder().addPathSegment("billing-v1").build().also { require(it.isHttps) } }
    val showPaywall = MutableStateFlow(false)
    val showWeekly = MutableStateFlow(false)
    val weeklyUntil = MutableStateFlow(0L)
    val testVipUntil = MutableStateFlow(prefs.getLong("deviceVipUntil",0L))
    fun hasTestVip() = System.currentTimeMillis() < testVipUntil.value
    suspend fun refreshTestVip() = withContext(Dispatchers.IO) {
        if (com.tools123.epubreader.BuildConfig.MANAGED_AI.isEmpty()) return@withContext
        val req = gatewayRequest(Request.Builder().url(com.tools123.epubreader.BuildConfig.MANAGED_AI + "/device-vip"))
            .post(ByteArray(0).toRequestBody(null)).build()
        try {
            client.newCall(req).execute().use { response ->
                if (!response.isSuccessful) return@use
                val granted = JSONObject(response.body!!.string()).getBoolean("testVip")
                val until = if (granted) System.currentTimeMillis()+TimeUnit.DAYS.toMillis(1) else 0L
                prefs.edit().putLong("deviceVipUntil",until).apply()
                testVipUntil.value=until
            }
        } catch (_: IOException) { } catch (_: org.json.JSONException) { }
    }
    @Volatile private var weeklyElapsedUntil = 0L
    fun requireAiAccess(): Boolean {
        if (hasHostedAccess()) return true
        if (com.tools123.epubreader.BuildConfig.MANAGED_AI.isNotEmpty()) showWeekly.value = true
        else showPaywall.value = true
        return false
    }
    fun hasCurrentWeek() = System.currentTimeMillis() < weeklyUntil.value &&
        android.os.SystemClock.elapsedRealtime() < weeklyElapsedUntil
    fun hasHostedAccess() = hasTestVip() || currentLicense() || hasCurrentWeek()
    internal fun gatewayRequest(request: Request.Builder): Request.Builder {
        if (com.tools123.epubreader.BuildConfig.MANAGED_AI.startsWith("https://"))
            request.header("X-PowerReadr-Client", config.getString("submissionToken"))
        return request.header("Authorization", "Bearer $key")
    }
    internal fun authorizeHosted(request: Request.Builder): Request.Builder {
        gatewayRequest(request)
        prefs.getString("lifetimeReceipt", null)?.let { request.header("X-Play-Lifetime", it) }
        prefs.getString("weeklyReceipt", null)?.let { request.header("X-Play-Subscription", it) }
        return request
    }
    suspend fun regionAvailable(): Boolean = withContext(Dispatchers.IO) {
        val req = gatewayRequest(Request.Builder().url(com.tools123.epubreader.BuildConfig.MANAGED_AI + "/region"))
            .post(ByteArray(0).toRequestBody(null)).build()
        client.newCall(req).execute().use { response ->
            if (response.code == 451) return@withContext false
            if (!response.isSuccessful) throw IOException("Region check failed")
            JSONObject(response.peekBody(256).string()).getBoolean("available")
        }
    }

    suspend fun hostedModel(): HostedModel = withContext(Dispatchers.IO) {
        val req = gatewayRequest(Request.Builder().url(com.tools123.epubreader.BuildConfig.MANAGED_AI + "/config"))
            .post("{}".toRequestBody("application/json".toMediaType())).build()
        client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw IOException(context.getString(R.string.pro_network))
            val config = JSONObject(response.peekBody(4096).string())
            val name = config.getString("model").trim()
            require(name.isNotEmpty() && name.length <= 256)
            val keys = config.optJSONArray("capabilities")
            val capabilities = (0 until (keys?.length() ?: 0)).mapNotNull { index ->
                com.tools123.epubreader.net.AiCapability.entries.find { it.name == keys?.optString(index) }
            }.distinct()
            HostedModel(name, config.optString("logo"), capabilities, config.optString("visionModel").take(256), config.optString("imageEditModel").take(256))
        }
    }
    fun clearWeekly() {
        prefs.edit().remove("weeklyReceipt").apply()
        weeklyUntil.value = 0L
        weeklyElapsedUntil = 0L
    }
    suspend fun verifyWeekly(token: String): Boolean = withContext(Dispatchers.IO) {
        val req = gatewayRequest(Request.Builder().url(com.tools123.epubreader.BuildConfig.MANAGED_AI + "/verify"))
            .header("X-Play-Subscription", token)
            .post("{}".toRequestBody("application/json".toMediaType())).build()
        client.newCall(req).execute().use {
            if (!it.isSuccessful) throw IOException(context.getString(R.string.pro_network))
            coroutineContext.ensureActive()
            val result = JSONObject(it.body!!.string())
            val end = result.optLong("expiresAtMillis")
            (result.getBoolean("owned") && end > System.currentTimeMillis()).also { valid ->
                if (valid) {
                    prefs.edit().putString("weeklyReceipt", token).apply()
                    weeklyElapsedUntil = android.os.SystemClock.elapsedRealtime() + (end - System.currentTimeMillis())
                    weeklyUntil.value = end
                } else clearWeekly()
            }
        }
    }
    val paid = MutableStateFlow(currentLicense())
    private fun currentLicense() = (prefs.getLong("verifiedAt", 0)..prefs.getLong("until", 0)).contains(System.currentTimeMillis())
    fun setOwned(owned: Boolean) {
        if (!owned) prefs.edit().remove("lifetimeReceipt").apply()
        val now = System.currentTimeMillis()
        prefs.edit().putLong("verifiedAt", now).putLong("until", if (owned) now + TimeUnit.DAYS.toMillis(3) else 0).apply()
        paid.value = owned
    }
    private fun request(body: JSONObject): Pair<Int, JSONObject> {
        body.put("installationKey", key)
        val req = Request.Builder().url(url).header("Authorization", "Bearer " + if (loopbackTest) key else config.getString("submissionToken"))
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return client.newCall(req).execute().use { response ->
            if (response.code !in listOf(200, 409)) throw IOException(context.getString(R.string.pro_network))
            response.code to JSONObject(response.body?.string() ?: "{}")
        }
    }
    suspend fun verify(token: String): Boolean = withContext(Dispatchers.IO) {
        request(JSONObject().put("action", "verify").put("purchaseToken", token)).second.getBoolean("owned").also {
            if (it) prefs.edit().putString("lifetimeReceipt", token).apply()
        }
    }
}
