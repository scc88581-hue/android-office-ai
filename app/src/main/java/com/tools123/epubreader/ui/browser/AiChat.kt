package com.tools123.epubreader.ui.browser

import androidx.lifecycle.ViewModel
import com.tools123.epubreader.Tools123ReaderApp
import com.tools123.epubreader.net.OnlineAiConfig
import com.tools123.epubreader.net.OnlineAiSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class AiChatViewModel : ViewModel() {
    val onlineSettings = OnlineAiSettings(Tools123ReaderApp.instance)
    private val config = MutableStateFlow(runCatching { onlineSettings.read() }.getOrDefault(OnlineAiConfig()))
    val online = config.asStateFlow()

    fun refreshOnline() {
        config.value = runCatching { onlineSettings.read() }.getOrDefault(OnlineAiConfig())
    }
}
