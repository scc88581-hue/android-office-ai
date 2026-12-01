package com.tools123.epubreader.ui.i18n

import com.tools123.epubreader.R
import com.tools123.epubreader.net.AiCapability
import com.tools123.epubreader.net.OnlineAiProvider

val AiCapability.localizedTitle: String get() = uiText(when (this) {
    AiCapability.IMAGE_EDIT -> R.string.ai_image_edit
    AiCapability.SPEECH -> R.string.settings_page_speech
    AiCapability.CHAT -> R.string.ui_chat
    AiCapability.TRANSLATION -> R.string.settings_page_translate
    AiCapability.OCR -> R.string.ui_ocr
    AiCapability.FILES -> R.string.ui_file_ai
})
val OnlineAiProvider.localizedTitle: String get() = when (id) {
    "qwen" -> uiText(R.string.provider_qwen)
    "doubao" -> uiText(R.string.provider_doubao)
    "moonshot" -> uiText(R.string.provider_moonshot)
    "zhipu" -> uiText(R.string.provider_zhipu)
    "siliconflow" -> uiText(R.string.provider_siliconflow)
    "openai" -> uiText(R.string.provider_openai)
    "custom" -> uiText(R.string.provider_custom)
    else -> title
}
val OnlineAiProvider.localizedNote: String get() = when (id) {
    "qwen" -> uiText(R.string.provider_qwen_note)
    "doubao" -> uiText(R.string.provider_doubao_note)
    "siliconflow" -> uiText(R.string.provider_siliconflow_note)
    "openai" -> uiText(R.string.provider_openai_note)
    "custom" -> uiText(R.string.provider_custom_note)
    else -> uiText(R.string.provider_default_note)
}
