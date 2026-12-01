package com.tools123.epubreader.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.dataStore by preferencesDataStore(name = "tools123_settings")

internal object SettingsKeys {
    val BASE_URL = stringPreferencesKey("base_url")
    val MODEL = stringPreferencesKey("model")
    val VISION_BASE_URL = stringPreferencesKey("vision_base_url")
    val VISION_MODEL = stringPreferencesKey("vision_model")
    val SPEECH_BASE_URL = stringPreferencesKey("speech_base_url")
    val SPEECH_MODEL = stringPreferencesKey("speech_model")
    val SPEECH_VOICE = stringPreferencesKey("speech_voice")
    val SPEECH_ENGINE = stringPreferencesKey("speech_engine")
    val SPEECH_RATE = floatPreferencesKey("speech_rate")
    val SPEECH_VOLUME = floatPreferencesKey("speech_volume")
    val TEMPERATURE = floatPreferencesKey("temperature")
    val FREE_SERVER = booleanPreferencesKey("free_server")
    val API_KEY_STAMP = longPreferencesKey("api_key_stamp")
    val VISION_API_KEY_STAMP = longPreferencesKey("vision_api_key_stamp")
    val SPEECH_API_KEY_STAMP = longPreferencesKey("speech_api_key_stamp")
    val TARGET_LANG = stringPreferencesKey("target_lang")
    val SOURCE_LANG = stringPreferencesKey("source_lang")
    val INCLUDE_CONTEXT = booleanPreferencesKey("include_context")
    val AUTO_TRANSLATE = booleanPreferencesKey("auto_translate")
    val MODE = stringPreferencesKey("translation_mode")
    val FONT_SIZE = intPreferencesKey("font_size")
    val LINE_HEIGHT = floatPreferencesKey("line_height")
    val CUSTOM_FONT = stringPreferencesKey("reader_custom_font")
    val SERIF = booleanPreferencesKey("reader_serif")
    val LETTER_SPACING = floatPreferencesKey("reader_letter_spacing")
    val PARAGRAPH_GAP = floatPreferencesKey("reader_paragraph_gap")
    val HORIZONTAL_MARGIN = intPreferencesKey("reader_horizontal_margin")
    val ENGLISH_INDENT = booleanPreferencesKey("english_indent")
    val PARAGRAPH_INDENT = booleanPreferencesKey("reader_paragraph_indent")
    val TAP_TO_TURN = booleanPreferencesKey("reader_tap_to_turn")
    val THEME = stringPreferencesKey("theme")
    val BRIGHTNESS = floatPreferencesKey("brightness")
    val TEXT_COLOR = stringPreferencesKey("text_color")
    val OFFLINE_TRANSLATION = booleanPreferencesKey("offline_translation")
    val GLOSSARY = stringPreferencesKey("offline_glossary")
    val REUSE_TRANSLATIONS = booleanPreferencesKey("reuse_translations")
    val PREFETCH_NEXT = booleanPreferencesKey("prefetch_next")
    val NAV_CHANGES = stringPreferencesKey("nav_changes")
    val NAV_RECENTS = stringPreferencesKey("nav_recents")
    val BROWSER_SITE_PREFERENCES = stringPreferencesKey("browser_site_preferences")
    val BROWSER_TRANSLATE = booleanPreferencesKey("browser_translate_enabled")
    val BROWSER_DISPLAY_MODE = stringPreferencesKey("browser_display_mode")
}

private const val GLOSSARY_PREFIX = "glossary_language_"
internal fun glossaryKey(language: String) = stringPreferencesKey(GLOSSARY_PREFIX + language.trim())
internal fun Preferences.languageGlossaries(): Map<String, String> {
    val result = asMap().entries.filter { it.key.name.startsWith(GLOSSARY_PREFIX) }
        .associate { it.key.name.removePrefix(GLOSSARY_PREFIX) to (it.value as String) }.toMutableMap()
    val language = this[SettingsKeys.TARGET_LANG] ?: ApiConfig().targetLanguage
    if (result.isEmpty()) result[language] = this[SettingsKeys.GLOSSARY].orEmpty()
    return result
}
private fun androidx.datastore.preferences.core.MutablePreferences.migrateGlossary() {
    if (asMap().keys.none { it.name.startsWith(GLOSSARY_PREFIX) }) {
        this[glossaryKey(this[SettingsKeys.TARGET_LANG] ?: ApiConfig().targetLanguage)] = this[SettingsKeys.GLOSSARY].orEmpty()
    }
}

internal fun Preferences.toApiConfig() = ApiConfig(
    targetLanguage = this[SettingsKeys.TARGET_LANG] ?: ApiConfig().targetLanguage,
    sourceLanguage = this[SettingsKeys.SOURCE_LANG].orEmpty(),
    includeContext = this[SettingsKeys.INCLUDE_CONTEXT] ?: true,
    autoTranslateOnOpen = true,
    offlineTranslation = true,
    glossary = languageGlossaries()[this[SettingsKeys.TARGET_LANG] ?: ApiConfig().targetLanguage].orEmpty(),
    glossaries = languageGlossaries(),
    reuseTranslations = true,
    prefetchNext = this[SettingsKeys.PREFETCH_NEXT] ?: true,
)

internal fun Preferences.toSpeechSettings() = SpeechSettings(
    engine = runCatching {
        val saved = this[SettingsKeys.SPEECH_ENGINE].orEmpty()
        when (saved) {
            "KOKORO", "QWEN", "API", "SUPERTONIC" -> SpeechEngine.SYSTEM
            else -> SpeechEngine.valueOf(saved)
        }
    }
        .getOrDefault(SpeechEngine.AUTO),
    rate = (this[SettingsKeys.SPEECH_RATE] ?: 1f).coerceIn(
        SpeechSettings.RATE_MIN,
        SpeechSettings.RATE_MAX,
    ),
)

internal fun Preferences.toPlaybackSettings() = PlaybackSettings(
    speechVolume = this[SettingsKeys.SPEECH_VOLUME] ?: 1f,
).normalized()

data class ApiDraft(
    val targetLanguage: String,
    val offlineTranslation: Boolean = true,
    val glossary: String = "",
    val reuseTranslations: Boolean = true,
    val prefetchNext: Boolean = true,
) {
    fun toConfig(base: ApiConfig = ApiConfig()): ApiConfig = base.copy(
        targetLanguage = targetLanguage,
        offlineTranslation = true,
        glossary = glossary,
        glossaries = (base.glossaries.ifEmpty { mapOf(base.targetLanguage to base.glossary) }) + (targetLanguage.trim() to glossary),
        reuseTranslations = reuseTranslations,
        prefetchNext = prefetchNext,
    )

    companion object {
        fun of(config: ApiConfig): ApiDraft = ApiDraft(
            targetLanguage = config.targetLanguage,
            offlineTranslation = true,
            glossary = config.glossary,
            reuseTranslations = config.reuseTranslations,
            prefetchNext = config.prefetchNext,
        )
    }
}

class SettingsStore(context: Context) : NavStore {

    private val appContext = context.applicationContext
    private val store = appContext.dataStore

    init {
        listOf("tools123_secrets", "tools123_secrets_plain", "tools123_secret_mode").forEach { name ->
            runCatching { appContext.deleteSharedPreferences(name) }
        }
    }

    val apiConfig: Flow<ApiConfig> = store.data
        .map { prefs -> prefs.toApiConfig() }
        .flowOn(Dispatchers.IO)
        .distinctUntilChanged()

    val translationMode: Flow<TranslationMode> = store.data.map { prefs ->
        TranslationMode.fromStored(prefs[SettingsKeys.MODE])
    }.distinctUntilChanged()

    val speechSettings: Flow<SpeechSettings> = store.data
        .map { prefs -> prefs.toSpeechSettings() }
        .distinctUntilChanged()

    val readingStyle: Flow<ReadingStyle> = store.data.map { prefs ->
        ReadingStyle(
            fontSizeSp = (prefs[SettingsKeys.FONT_SIZE] ?: 18).coerceIn(14, 36),
            customFont = prefs[SettingsKeys.CUSTOM_FONT].orEmpty(),
            serif = prefs[SettingsKeys.SERIF] ?: false,
            letterSpacing = (prefs[SettingsKeys.LETTER_SPACING] ?: 0f).coerceIn(0f, 3f),
            paragraphGap = (prefs[SettingsKeys.PARAGRAPH_GAP] ?: 0.8f).coerceIn(0f, 2f),
            horizontalMargin = (prefs[SettingsKeys.HORIZONTAL_MARGIN] ?: 20).coerceIn(8, 48),
            englishIndent = prefs[SettingsKeys.ENGLISH_INDENT] ?: false,
            paragraphIndent = prefs[SettingsKeys.PARAGRAPH_INDENT] ?: true,
            tapToTurn = prefs[SettingsKeys.TAP_TO_TURN] ?: false,
            lineHeight = prefs[SettingsKeys.LINE_HEIGHT] ?: 1.6f,
            theme = runCatching { ReaderTheme.valueOf(prefs[SettingsKeys.THEME].orEmpty()) }
                .getOrDefault(ReaderTheme.PAPER),
            brightness = (prefs[SettingsKeys.BRIGHTNESS] ?: 1f).coerceIn(0.4f, 1f),
            textColor = runCatching { TextColorOption.valueOf(prefs[SettingsKeys.TEXT_COLOR].orEmpty()) }
                .getOrDefault(TextColorOption.THEME),
        )
    }.distinctUntilChanged()

    val playbackSettings: Flow<PlaybackSettings> = store.data
        .map { prefs -> prefs.toPlaybackSettings() }
        .distinctUntilChanged()

    override val navChanges: Flow<NavChanges> = store.data
        .map { prefs -> NavChanges.decode(prefs[SettingsKeys.NAV_CHANGES]) }
        .distinctUntilChanged()

    override suspend fun updateNavChanges(transform: (NavChanges) -> NavChanges) {
        store.edit { prefs ->
            val current = NavChanges.decode(prefs[SettingsKeys.NAV_CHANGES])
            prefs[SettingsKeys.NAV_CHANGES] = NavChanges.encode(transform(current))
        }
    }

    override val navRecents: Flow<NavRecents> = store.data
        .map { prefs -> NavRecents.decode(prefs[SettingsKeys.NAV_RECENTS]) }
        .distinctUntilChanged()

    override val browserSitePreferences: Flow<BrowserSitePreferences> = store.data
        .map { BrowserSitePreferences.decode(it[SettingsKeys.BROWSER_SITE_PREFERENCES]) }.distinctUntilChanged()

    override suspend fun setBrowserSitePreferences(value: BrowserSitePreferences) {
        store.edit { it[SettingsKeys.BROWSER_SITE_PREFERENCES] = BrowserSitePreferences.encode(value) }
    }

    // Browser translation is a global choice that outlives one site or one app run: "关闭翻译"
    // stays off until the reader asks for it again.
    override val browserTranslateOn: Flow<Boolean> = store.data
        .map { it[SettingsKeys.BROWSER_TRANSLATE] ?: true }.distinctUntilChanged()

    override suspend fun setBrowserTranslateOn(value: Boolean) {
        store.edit { it[SettingsKeys.BROWSER_TRANSLATE] = value }
    }

    override val browserDisplayMode: Flow<String> = store.data
        .map { it[SettingsKeys.BROWSER_DISPLAY_MODE] ?: "translation" }.distinctUntilChanged()

    override suspend fun setBrowserDisplayMode(value: String) {
        store.edit { it[SettingsKeys.BROWSER_DISPLAY_MODE] = value }
    }

    override suspend fun setNavRecents(value: NavRecents) {
        store.edit { it[SettingsKeys.NAV_RECENTS] = NavRecents.encode(value) }
    }

    suspend fun setSpeechSettings(value: SpeechSettings) = store.edit {
        val clean = value.normalized()
        it[SettingsKeys.SPEECH_ENGINE] = clean.engine.name
        it[SettingsKeys.SPEECH_RATE] = clean.rate
    }
    suspend fun setPlaybackSettings(value: PlaybackSettings) = store.edit {
        val clean = value.normalized()
        it[SettingsKeys.SPEECH_VOLUME] = clean.speechVolume
    }
    suspend fun updateTargetLanguage(value: String) = store.edit { it.migrateGlossary(); it[SettingsKeys.TARGET_LANG] = value }
    // Blank means "detect the language", which is the default for every translation path.
    suspend fun updateSourceLanguage(value: String) = store.edit { it[SettingsKeys.SOURCE_LANG] = value }
    suspend fun updateGlossary(value: String) = store.edit {
        it.migrateGlossary()
        it[glossaryKey(it[SettingsKeys.TARGET_LANG] ?: ApiConfig().targetLanguage)] = value
    }
    suspend fun setIncludeContext(value: Boolean) = store.edit { it[SettingsKeys.INCLUDE_CONTEXT] = value }
    suspend fun setAutoTranslateOnOpen(value: Boolean) = store.edit {
        it[SettingsKeys.AUTO_TRANSLATE] = value
    }
    suspend fun setReuseTranslations(value: Boolean) = store.edit {
        it[SettingsKeys.REUSE_TRANSLATIONS] = value
    }
    suspend fun setPrefetchNext(value: Boolean) = store.edit {
        it[SettingsKeys.PREFETCH_NEXT] = value
    }
    suspend fun saveAll(draft: ApiDraft) = withContext(Dispatchers.IO) {
        store.edit {
            it.remove(SettingsKeys.BASE_URL)
            it.remove(SettingsKeys.MODEL)
            it.remove(SettingsKeys.VISION_BASE_URL)
            it.remove(SettingsKeys.VISION_MODEL)
            it.remove(SettingsKeys.SPEECH_BASE_URL)
            it.remove(SettingsKeys.SPEECH_MODEL)
            it.remove(SettingsKeys.SPEECH_VOICE)
            it.remove(SettingsKeys.TEMPERATURE)
            it.remove(SettingsKeys.FREE_SERVER)
            it.remove(SettingsKeys.API_KEY_STAMP)
            it.remove(SettingsKeys.VISION_API_KEY_STAMP)
            it.remove(SettingsKeys.SPEECH_API_KEY_STAMP)
            it.migrateGlossary()
            it[SettingsKeys.TARGET_LANG] = draft.targetLanguage.trim()
            it[SettingsKeys.OFFLINE_TRANSLATION] = true
            it[glossaryKey(draft.targetLanguage)] = draft.glossary.trim()
        }
    }

    suspend fun setTranslationMode(value: TranslationMode) = store.edit {
        it[SettingsKeys.MODE] = value.name
    }
    suspend fun setReadingStyle(value: ReadingStyle) = store.edit {
        it[SettingsKeys.CUSTOM_FONT] = value.customFont
        it[SettingsKeys.SERIF] = value.serif
        it[SettingsKeys.LETTER_SPACING] = value.letterSpacing.coerceIn(0f, 3f)
        it[SettingsKeys.PARAGRAPH_GAP] = value.paragraphGap.coerceIn(0f, 2f)
        it[SettingsKeys.HORIZONTAL_MARGIN] = value.horizontalMargin.coerceIn(8, 48)
        it[SettingsKeys.ENGLISH_INDENT] = value.englishIndent
        it[SettingsKeys.PARAGRAPH_INDENT] = value.paragraphIndent
        it[SettingsKeys.TAP_TO_TURN] = value.tapToTurn
        it[SettingsKeys.FONT_SIZE] = value.fontSizeSp.coerceIn(14, 36)
        it[SettingsKeys.LINE_HEIGHT] = value.lineHeight
        it[SettingsKeys.THEME] = value.theme.name
        it[SettingsKeys.BRIGHTNESS] = value.brightness.coerceIn(0.4f, 1f)
        it[SettingsKeys.TEXT_COLOR] = value.textColor.name
    }
}






