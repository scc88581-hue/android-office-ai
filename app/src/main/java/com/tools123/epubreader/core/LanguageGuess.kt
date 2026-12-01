package com.tools123.epubreader.core

enum class Script {
    HAN,
    KANA,
    HANGUL,
    CYRILLIC,
    ARABIC,
    LATIN,
    DEVANAGARI,
}

data class ScriptCount(
    val han: Int = 0,
    val kana: Int = 0,
    val hangul: Int = 0,
    val cyrillic: Int = 0,
    val arabic: Int = 0,
    val latin: Int = 0,
    val devanagari: Int = 0,
    val traditional: Int = 0,
    val simplified: Int = 0,
) {
    val letters: Int
        get() = han + kana + hangul + cyrillic + arabic + latin + devanagari

    fun share(script: Script): Int = when (script) {
        Script.HAN -> han
        Script.KANA -> kana
        Script.HANGUL -> hangul
        Script.CYRILLIC -> cyrillic
        Script.ARABIC -> arabic
        Script.DEVANAGARI -> devanagari
        Script.LATIN -> latin
    }

    fun dominant(): Script? {
        if (letters == 0) return null
        val best = Script.entries.maxOf { share(it) }
        return if (best * 3 >= letters) Script.entries.first { share(it) == best } else null
    }

    companion object {
        private val HAN = Regex("\\p{sc=Han}")
        private val KANA = Regex("[\\p{sc=Hiragana}\\p{sc=Katakana}]")
        private val HANGUL = Regex("[\\uAC00-\\uD7A3\\u1100-\\u11FF\\u3130-\\u318F]")
        private val CYRILLIC = Regex("\\p{sc=Cyrillic}")
        private val ARABIC = Regex("\\p{sc=Arabic}")
        private val DEVANAGARI = Regex("\\p{sc=Devanagari}")
        private val LATIN = Regex("\\p{sc=Latin}")

        private val TRADITIONAL_ONLY =
            Regex("[門們個麼發關這國為東車馬鳥長語說誰書寫讀聽見覺過時間學機電話記讓邊頭體藝]")
        private val SIMPLIFIED_ONLY =
            Regex("[门们个么发关这国为东车马鸟长语说谁书写读听见觉过时间学机电话记让边头体艺]")

        fun of(text: String): ScriptCount {
            if (text.isEmpty()) return ScriptCount()
            val kana = KANA.findAll(text).count()
            val hanOnly = KANA.replace(text, "").let { HAN.findAll(it).count() }
            return ScriptCount(
                han = hanOnly,
                kana = kana,
                hangul = HANGUL.findAll(text).count(),
                cyrillic = CYRILLIC.findAll(text).count(),
                arabic = ARABIC.findAll(text).count(),
                devanagari = DEVANAGARI.findAll(text).count(),
                latin = LATIN.findAll(text).count(),
                traditional = TRADITIONAL_ONLY.findAll(text).count(),
                simplified = SIMPLIFIED_ONLY.findAll(text).count(),
            )
        }
    }
}

object TargetScript {

    fun of(label: String): Script? {
        val name = label.trim().lowercase()
        if (name.isEmpty()) return null
        fun has(vararg words: String) = words.any { name.contains(it) }
        return when {
            has("日本", "日语", "日語", "japanese", "日本語") -> Script.KANA
            has("韩", "韓", "korean", "조선") -> Script.HANGUL
            has(
                "俄", "russian", "ukrain", "bulgar", "serbian", "cyrillic",
            ) -> Script.CYRILLIC
            has("印地", "hindi") -> Script.DEVANAGARI
            has("阿拉伯", "arabic", "persian", "farsi", "urdu", "urdu") -> Script.ARABIC
            has(
                "中文", "汉语", "漢語", "简体", "簡體", "繁体", "繁體", "chinese", "mandarin",
                "cantonese", "中文",
            ) -> Script.HAN
            has(
                "英文", "英语", "英語", "english", "法文", "法语", "français", "french", "德文", "德语",
                "deutsch", "german", "西班牙语", "西语", "español", "spanish", "portug", "葡萄牙",
                "意大利", "italian", "荷兰", "dutch", "turkey", "turkish", "土耳其", "越南", "vietnamese",
                "indone", "malay", "swahili", "波兰", "波蘭", "polish", "norwegian", "norsk", "svenska", "swedish",
                "dansk", "danish", "suomi", "finnish", "iceland", "czech", "slovak", "croat",
                "hungarian", "estonian", "latvian", "lithuan", "afrikaans", "tagalog", "filipino",
            ) -> Script.LATIN
            else -> null
        }
    }

    fun traditionalLabel(label: String): Boolean {
        val name = label.trim().lowercase()
        return name.contains("繁") || name.contains("正體") || name.contains("traditional")
    }

    fun simplifiedLabel(label: String): Boolean {
        val name = label.trim().lowercase()
        return name.contains("简") || name.contains("簡") || name.contains("simplified")
    }
}

object SameLanguage {

    fun targetCode(label: String): String? {
        val name = label.trim().lowercase()
        val aliases = mapOf(
            "zh" to listOf("中文", "汉语", "漢語", "简体", "簡體", "繁体", "繁體", "chinese", "mandarin"),
            "en" to listOf("英文", "英语", "英語", "english"),
            "ja" to listOf("日语", "日語", "日本", "japanese"),
            "ko" to listOf("韩", "韓", "korean"),
            "fr" to listOf("法语", "法語", "法文", "french", "français"),
            "de" to listOf("德语", "德語", "德文", "german", "deutsch"),
            "es" to listOf("西班牙", "西语", "spanish", "español"),
            "ru" to listOf("俄语", "俄語", "russian"),
            "uk" to listOf("乌克兰", "烏克蘭", "ukrainian"),
            "vi" to listOf("越南", "vietnamese"),
            "hi" to listOf("印地", "hindi"),
            "pl" to listOf("波兰", "波蘭", "polish"),
            "ar" to listOf("阿拉伯", "arabic"),
            "fa" to listOf("波斯", "persian", "farsi"),
        )
        return aliases.entries.firstOrNull { (code, words) ->
            name == code || name.startsWith(code + "-") || words.any { name.contains(it) }
        }?.key
    }

    private const val SHARE = 0.95f

    fun keepsOriginal(text: String, targetLanguage: String, detectedLanguage: String? = null): Boolean {
        if (text.none { it.isLetter() }) return text.isNotBlank()
        if (detectedLanguage != null && detectedLanguage.substringBefore('-') != targetCode(targetLanguage)) return false
        val count = ScriptCount.of(text)
        if (count.letters == 0) return false
        val target = TargetScript.of(targetLanguage) ?: return false
        // A writing system is not a language: French/English and Russian/Ukrainian
        // require actual language identification, not matching alphabets.
        if (detectedLanguage == null && target !in setOf(Script.HAN, Script.KANA, Script.HANGUL)) return false
        if (target == Script.KANA) return count.kana + count.han >= count.letters * SHARE && (count.kana > 0 || detectedLanguage == "ja")
        if (target == Script.HAN && count.kana > 0) return false
        if (target == Script.HAN) {
            if (TargetScript.traditionalLabel(targetLanguage) && count.simplified > count.traditional) return false
            if (TargetScript.simplifiedLabel(targetLanguage) && count.traditional > count.simplified) return false
        }
        return count.share(target) >= count.letters * SHARE
    }
}
