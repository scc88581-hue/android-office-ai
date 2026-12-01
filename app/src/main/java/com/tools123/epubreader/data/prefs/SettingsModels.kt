package com.tools123.epubreader.data.prefs

data class ApiConfig(
    val targetLanguage: String = "简体中文",
    // Empty means "detect the language of the text" — the engines need no source hint then.
    val sourceLanguage: String = "",
    val includeContext: Boolean = true,
    val autoTranslateOnOpen: Boolean = true,
    val offlineTranslation: Boolean = true,
    val glossary: String = "",
    val glossaries: Map<String, String> = emptyMap(),
    val reuseTranslations: Boolean = true,
    val prefetchNext: Boolean = true,
) {
    fun glossaryFor(language: String = targetLanguage): String =
        if (glossaries.isEmpty()) glossary else glossaries[language.trim()].orEmpty()

    fun normalized(): ApiConfig = copy(
        targetLanguage = targetLanguage.trim().ifBlank { "简体中文" },
        glossary = glossary.trim(),
    )
}

enum class TranslationMode {
    PARALLEL,
    ORIGINAL,
    TRANSLATION;

    companion object {
        fun fromStored(raw: String?): TranslationMode = when (raw) {
            "ORIGINAL" -> ORIGINAL
            "TRANSLATION", "REPLACE" -> TRANSLATION
            else -> PARALLEL
        }
    }
}

enum class ReaderTheme { WHITE, PAPER, DARK, KINDLE }

enum class TextColorOption { THEME, BLACK, GREY, BROWN, WHITE }

data class ReadingStyle(
    val fontSizeSp: Int = 18,
    val lineHeight: Float = 1.6f,
    val theme: ReaderTheme = ReaderTheme.PAPER,
    val brightness: Float = 1f,
    val textColor: TextColorOption = TextColorOption.THEME,
    val serif: Boolean = false,
    val letterSpacing: Float = 0f,
    val paragraphGap: Float = 0.8f,
    val horizontalMargin: Int = 20,
    val paragraphIndent: Boolean = true,
    val englishIndent: Boolean = false,
    val tapToTurn: Boolean = false,
    val customFont: String = "",
)

enum class SpeechEngine { AUTO, SYSTEM }

data class SpeechSettings(
    val engine: SpeechEngine = SpeechEngine.AUTO,
    val rate: Float = 1f,
) {
    fun normalized(): SpeechSettings = copy(rate = rate.coerceIn(RATE_MIN, RATE_MAX))

    companion object {
        const val RATE_MIN = 0.5f
        const val RATE_MAX = 2f
    }
}

data class PlaybackSettings(
    val speechVolume: Float = 1f,
) {
    fun normalized(): PlaybackSettings = copy(
        speechVolume = speechVolume.coerceIn(0f, 1f),
    )
}
