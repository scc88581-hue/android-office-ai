package com.tools123.epubreader.net

data class OnlineAiProvider(val id: String, val title: String, val endpoint: String, val note: String = "填写服务商控制台中可用的模型 ID")

object OnlineAiProviders {
    val all = listOf(
        OnlineAiProvider("deepseek", "DeepSeek", "https://api.deepseek.com"),
        OnlineAiProvider("qwen", "阿里云百炼 / 通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "默认北京地域；其他地域或业务空间请替换为控制台提供的地址"),
        OnlineAiProvider("doubao", "火山方舟 / 豆包", "https://ark.cn-beijing.volces.com/api/v3", "填写已开通的模型 ID 或推理接入点 ID（ep-…）"),
        OnlineAiProvider("moonshot", "月之暗面 / Kimi", "https://api.moonshot.cn/v1"),
        OnlineAiProvider("zhipu", "智谱 / GLM", "https://open.bigmodel.cn/api/paas/v4"),
        OnlineAiProvider("siliconflow", "硅基流动", "https://api.siliconflow.cn/v1", "填写完整模型 ID，包含厂商前缀"),
        OnlineAiProvider("openai", "OpenAI", "https://api.openai.com/v1", "填写支持 Chat Completions 的模型 ID"),
        OnlineAiProvider("gemini", "Google / Gemini", "https://generativelanguage.googleapis.com/v1beta/openai"),
        OnlineAiProvider("anthropic", "Anthropic / Claude", "https://api.anthropic.com/v1"),
        OnlineAiProvider("custom", "自定义兼容服务", "", "支持 OpenAI Chat Completions 兼容服务，填写完整服务前缀")
    )
    fun find(id: String): OnlineAiProvider = all.firstOrNull { it.id == id } ?: all.last()
}
