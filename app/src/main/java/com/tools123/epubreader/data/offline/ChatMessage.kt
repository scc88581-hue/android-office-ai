package com.tools123.epubreader.data.offline

data class ChatMessage(val role: String, val text: String)

/** Keep complete recent turns; don't turn assistant replies into user instructions. */
fun chatContext(messages: List<ChatMessage>): List<ChatMessage> {
    val turns = messages.map {
        if (it.role == "assistant" && it.text.contains("</think>")) it.copy(text = it.text.substringAfter("</think>").trim()) else it
    }.toMutableList()
    while (turns.sumOf { it.text.length } > CHAT_CONTEXT_CHARS && turns.size > 1) {
        turns.removeAt(0)
        while (turns.firstOrNull()?.role == "assistant") turns.removeAt(0)
    }
    return listOf(ChatMessage("system", "你是友好的本地 AI 助手。请使用用户的语言准确简洁地回答；不确定时说明。不具备联网搜索能力。")) + turns
}
