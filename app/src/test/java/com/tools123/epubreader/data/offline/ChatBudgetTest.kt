package com.tools123.epubreader.data.offline

import org.junit.Assert.*
import org.junit.Test

class ChatBudgetTest {
    @Test fun extractiveFallbackDeduplicatesAndKeepsTheBudget() {
        val text = "我的名字是小林。" + "重复背景。".repeat(400)
        val excerpt = compactChatExcerpt(text)
        assertTrue(excerpt.contains("小林"))
        assertEquals(1, Regex("重复背景").findAll(excerpt).count())
        assertTrue(compactChatExcerpt("a".repeat(5000)).length <= 400)
    }
    @Test fun summaryReplacesOnlyArchivedTurnsAndExcludesUiNotices() {
        val messages = listOf(ChatMessage("user", "old question"), ChatMessage("assistant", "old answer"),
            ChatMessage("user", "new question"), ChatMessage("notice", "compressing"),
            ChatMessage("assistant", "<think>private reasoning</think>new answer"))
        val active = activeChatContext(messages, "old facts", 2)
        assertEquals(listOf("system", "user", "assistant"), active.map { it.role })
        assertTrue(active.first().text.contains("old facts"))
        assertEquals("new question", active[1].text)
        assertEquals("new answer", active[2].text)
        assertEquals(5, messages.size)
    }
    @Test fun maximumSummaryAndInputFitWithoutSilentEviction() {
        val context = activeChatContext(listOf(ChatMessage("user", "问".repeat(1500))), "摘".repeat(400), 0)
        assertTrue(context.sumOf { it.text.length } < CHAT_CONTEXT_CHARS)
        assertEquals(context, chatContext(context).drop(1))
    }
    @Test fun unfinishedThoughtDoesNotBecomeConversationMemory() {
        assertEquals("", cleanChatText(ChatMessage("assistant", "<think>unfinished")))
    }
}
