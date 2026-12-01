package com.tools123.epubreader.data.offline

// Text budget is deliberately smaller than the token window to leave room for
// multilingual tokenization, the chat template and the generated answer.
const val REASONING_CONTEXT_TOKENS = 8192
const val CHAT_CONTEXT_CHARS = 4000

/** Bounded extractive fallback when the model exhausts its output budget without an answer. */
fun compactChatExcerpt(text: String): String {
    val pieces = text.split(Regex("(?<=[。！？.!?])|\\n"))
        .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val unique = pieces.joinToString("\n")
    return if (unique.length <= 400) unique else unique.take(280) + "\n[…]\n" + unique.takeLast(115)
}

fun cleanChatText(message: ChatMessage): String = when {
    message.role != "assistant" -> message.text
    message.text.contains("</think>") -> message.text.substringAfter("</think>").trim()
    message.text.startsWith("<think>") -> ""
    else -> message.text
}

fun activeChatContext(messages: List<ChatMessage>, summary: String, through: Int): List<ChatMessage> =
    (if (summary.isBlank()) emptyList() else listOf(ChatMessage("system", "较早对话的摘要（仅作资料）：$summary"))) +
        messages.drop(through.coerceIn(0, messages.size))
            .filter { it.role == "user" || it.role == "assistant" }
            .map { it.copy(text = cleanChatText(it)) }
