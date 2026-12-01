package com.tools123.epubreader.data.offline
import org.junit.Assert.*
import org.junit.Test
class ChatContextTest {
    @Test fun retains_roles_and_recent_complete_turns() {
        val messages = listOf(ChatMessage("user", "old".repeat(CHAT_CONTEXT_CHARS / 3)), ChatMessage("assistant", "old answer"), ChatMessage("user", "recent".repeat(150)), ChatMessage("assistant", "recent answer"), ChatMessage("user", "question"))
        val result = chatContext(messages)
        assertEquals("system", result.first().role)
        assertEquals(messages.drop(2), result.drop(1))
    }
    @Test fun keeps_current_question_when_history_is_long() {
        val messages = (1..30).flatMap { listOf(ChatMessage("user", "question".repeat(40)), ChatMessage("assistant", "answer".repeat(80))) } + ChatMessage("user", "last question")
        val result = chatContext(messages)
        assertEquals("user", result[1].role)
        assertEquals("last question", result.last().text)
        assertTrue(result.drop(1).sumOf { it.text.length } <= CHAT_CONTEXT_CHARS)
    }
    @Test fun retains_history_beyond_previous_two_thousand_character_limit() {
        val messages = listOf(ChatMessage("user", "中".repeat(2200)),
            ChatMessage("assistant", "收到"), ChatMessage("user", "继续"))
        assertEquals(messages, chatContext(messages).drop(1))
    }
}
