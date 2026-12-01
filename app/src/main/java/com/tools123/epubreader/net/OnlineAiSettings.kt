package com.tools123.epubreader.net

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@kotlinx.serialization.Serializable
enum class AiCapability(val title: String) { CHAT("对话"), TRANSLATION("翻译"), OCR("OCR 图片识别"), FILES("文件 AI"), SPEECH("朗读"), IMAGE_EDIT("图片编辑") }

/** One selected enabled endpoint per capability; other endpoint credentials remain intact. */
object AiRoutes {
    fun select(profiles: List<OnlineAiConfig>, capability: AiCapability): OnlineAiConfig? =
        profiles.lastOrNull { it.enabled && capability in it.capabilities }
    fun upsert(profiles: List<OnlineAiConfig>, config: OnlineAiConfig): List<OnlineAiConfig> =
        profiles.filter { it.id != config.id }.map {
            if (config.enabled) it.copy(capabilities = it.capabilities - config.capabilities) else it
        } + config
}

class OnlineAiSettings(context: Context) {
    internal val access = com.tools123.epubreader.billing.DocumentAccess.get(context)
    init { ApiUsageNotice.access = access }
    private val routing = context.getSharedPreferences("managed-ai-routing", Context.MODE_PRIVATE)
    val hostedCapabilities = setOf(AiCapability.CHAT, AiCapability.FILES, AiCapability.TRANSLATION, AiCapability.IMAGE_EDIT)
    val hostedAvailable get() = com.tools123.epubreader.BuildConfig.MANAGED_AI.isNotEmpty()
    suspend fun refreshHostedModel() {
        val model = access.hostedModel()
        routing.edit().putString("hostedModel", model.name).putString("hostedVision", model.vision)
            .putString("hostedEdit", model.imageEdit).apply()
    }
    fun browserTranslationAllowed(manual: Boolean): Boolean {
        val route = read(AiCapability.TRANSLATION)
        if (!route.enabled) return true
        return !route.isHosted || access.hasHostedAccess()
    }

    fun requireAccess(capability: AiCapability = AiCapability.CHAT): Boolean {
        val route = read(capability)
        return if (route.enabled && !route.isHosted) true else access.requireAiAccess()
    }
    private var customCipher: String? = null
    private var cachedCustom: OnlineAiConfig? = null

    fun customProfile(): OnlineAiConfig? = synchronized(LOCK) {
        val stored = routing.getString(CUSTOM_ID, null) ?: return@synchronized null
        if (stored != customCipher) {
            cachedCustom = json.decodeFromString<OnlineAiConfig>(decrypt(stored))
            customCipher = stored
        }
        cachedCustom
    }

    fun configureCustom(endpoint: String, model: String, secret: String, imageModel: String, enabled: Boolean) = synchronized(LOCK) {
        val capabilities = setOf(AiCapability.CHAT, AiCapability.FILES, AiCapability.TRANSLATION)
        val config = OnlineAiConfig(id = CUSTOM_ID, endpoint = endpoint.trim(), model = model.trim(),
            apiKey = secret.trim(), enabled = enabled,
            capabilities = if (imageModel.isBlank()) capabilities else capabilities + AiCapability.IMAGE_EDIT,
            capabilityModels = if (imageModel.isBlank()) emptyMap() else mapOf(AiCapability.IMAGE_EDIT to imageModel.trim()))
        if (enabled) config.url()
        val stored = encrypt(json.encodeToString(config))
        check(routing.edit().putString(CUSTOM_ID, stored).commit())
        customCipher = stored
        cachedCustom = config
        customRevision.value += 1
    }
    fun selectFallback(capability: AiCapability, hosted: Boolean) = synchronized(LOCK) {
        routing.edit().putBoolean(capability.name, hosted).apply()
        persist(profiles().map { it.copy(capabilities = it.capabilities - capability) })
    }
    private val prefs = context.getSharedPreferences("online_ai_v1", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var cachedCipher: String? = null
    private var cachedProfiles: List<OnlineAiConfig> = emptyList()
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey("online_ai_v1", null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("online_ai_v1", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    fun profiles(): List<OnlineAiConfig> = synchronized(LOCK) {
        val stored = prefs.getString("profiles_v2", null)
        if (stored != null) {
            if (stored != cachedCipher) {
                cachedProfiles = json.decodeFromString<List<OnlineAiConfig>>(decrypt(stored))
                cachedCipher = stored
            }
            return@synchronized cachedProfiles
        }
        if (!prefs.contains("endpoint")) return@synchronized emptyList()
        val active = prefs.getString("provider", "custom").orEmpty()
        val ids = OnlineAiProviders.all.map { it.id }.filter { it == active || prefs.contains("profile.$it.endpoint") }
        val migrated = ids.map { provider ->
            val config = if (provider == active) readLegacy() else readLegacyProfile(provider)
            config.copy(id = "legacy-$provider", name = OnlineAiProviders.find(provider).title,
                enabled = provider == active && config.enabled,
                capabilities = if (provider == active) setOf(AiCapability.CHAT, AiCapability.FILES) else emptySet())
        }.filter { it.endpoint.isNotBlank() || it.apiKey.isNotBlank() }
        persist(migrated)
        migrated
    }
    fun read(capability: AiCapability = AiCapability.CHAT): OnlineAiConfig {
        val custom = customProfile()
        if (custom?.enabled == true) return if (capability in custom.capabilities) custom.forCapability(capability) else OnlineAiConfig()
        return if (hostedAvailable && capability in hostedCapabilities)
            OnlineAiConfig(endpoint = com.tools123.epubreader.BuildConfig.MANAGED_AI, model = when (capability) {
                    AiCapability.IMAGE_EDIT -> routing.getString("hostedEdit", null)
                    else -> null
                }?.takeIf { it.isNotBlank() } ?: routing.getString("hostedModel", null) ?: "PowerReadr AI",
                enabled = true, id = "powerreadr-hosted", name = "PowerReadr AI", capabilities = hostedCapabilities)
        else OnlineAiConfig()
    }

    fun save(config: OnlineAiConfig) = synchronized(LOCK) {
        if (config.enabled || config.endpoint.isNotBlank()) {
            config.capabilities.ifEmpty { setOf(AiCapability.CHAT) }.forEach { config.forCapability(it).url() }
        }
        persist(AiRoutes.upsert(profiles(), config.copy(endpoint = config.endpoint.trim(), model = config.model.trim(), name = config.name.trim())))
    }
    fun delete(id: String) = synchronized(LOCK) { persist(profiles().filterNot { it.id == id }) }

    private fun encrypt(value: String): String = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, key())
            val data = doFinal(value.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(data, Base64.NO_WRAP)
        }
    private fun persist(profiles: List<OnlineAiConfig>) {
        val encrypted = encrypt(json.encodeToString(profiles))
        // Migration is atomic: old credentials disappear only with the successful new write.
        check(prefs.edit().clear().putString("profiles_v2", encrypted).commit()) { "保存 API 设置失败" }
        cachedCipher = encrypted
        cachedProfiles = profiles.toList()
    }
    private fun decrypt(value: String): String {
        val parts = value.split(":")
        require(parts.size == 2) { "密钥数据损坏，请重新配置" }
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
            String(doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
        }
    }
    private fun readLegacy(): OnlineAiConfig = readLegacyProfile(prefs.getString("provider", "custom").orEmpty(), active = true)
    private fun readLegacyProfile(provider: String, active: Boolean = false): OnlineAiConfig {
        val prefix = if (active) "" else "profile.$provider."
        if (!active && !prefs.contains(prefix + "endpoint")) {
            val current = readLegacy()
            return if (current.provider == provider) current else OnlineAiConfig(endpoint = OnlineAiProviders.find(provider).endpoint, provider = provider)
        }
        val encrypted = prefs.getString(prefix + "secret", "").orEmpty()
        val secret = if (encrypted.isEmpty()) "" else {
            val parts = encrypted.split(":")
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
                String(doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
            }
        }
        return OnlineAiConfig(prefs.getString(prefix + "endpoint", "").orEmpty(), prefs.getString(prefix + "model", "").orEmpty(), secret, prefs.getBoolean("enabled", false), provider)
    }

    companion object {
        private val LOCK = Any()
        private const val CUSTOM_ID = "user-configured-api"
        internal val customRevision = kotlinx.coroutines.flow.MutableStateFlow(0)
    }
}
