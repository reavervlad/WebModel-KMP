package com.webmodel.bridge.provider

/**
 * The provider/model catalog from web-model-bridge (11 platforms, 16 models),
 * ported from the original README and provider definitions.
 *
 * Catalog providers start unconfigured (like "not logged in" in the original):
 * they appear on the dashboard and become active once an upstream endpoint is
 * configured — either an official API or another web-model-bridge instance.
 */
object WebProviderCatalog {

    fun defaults(): List<ProviderConfig> = listOf(
        ProviderConfig(
            id = "claude-web", name = "Claude Web", website = "https://claude.ai", catalog = true,
            models = listOf(
                UpstreamModel("claude-sonnet-4-6", "Claude Sonnet 4.6", contextWindow = 1_000_000, maxOutput = 64_000),
                UpstreamModel("claude-haiku-4-5", "Claude Haiku 4.5", contextWindow = 200_000, maxOutput = 32_000),
            ),
        ),
        ProviderConfig(
            id = "chatgpt-web", name = "ChatGPT Web", website = "https://chatgpt.com", catalog = true,
            models = listOf(
                UpstreamModel("gpt-5.3", "GPT-5.3"),
                UpstreamModel("gpt-5.4-mini", "GPT-5.4 Mini"),
            ),
        ),
        ProviderConfig(
            id = "deepseek-web", name = "DeepSeek Web", website = "https://chat.deepseek.com", catalog = true,
            models = listOf(
                UpstreamModel("deepseek-v4", "DeepSeek V4"),
                UpstreamModel("deepseek-v4-reasoner", "DeepSeek V4 Reasoner"),
            ),
        ),
        ProviderConfig(
            id = "kimi-web", name = "Kimi Web", website = "https://kimi.moonshot.cn", catalog = true,
            models = listOf(
                UpstreamModel("kimi-k2.5", "Kimi K2.5", contextWindow = 256_000),
            ),
        ),
        ProviderConfig(
            id = "qwen-web", name = "Qwen Web", website = "https://chat.qwen.ai", catalog = true,
            models = listOf(
                UpstreamModel("qwen-3.5-plus", "Qwen 3.5 Plus", contextWindow = 262_000),
                UpstreamModel("qwq", "QwQ", contextWindow = 32_000),
            ),
        ),
        ProviderConfig(
            id = "glm-web", name = "GLM Web", website = "https://chatglm.cn", catalog = true,
            models = listOf(
                UpstreamModel("glm-5", "GLM-5"),
            ),
        ),
        ProviderConfig(
            id = "grok-web", name = "Grok Web", website = "https://grok.com", catalog = true,
            models = listOf(
                UpstreamModel("grok-3", "Grok 3"),
            ),
        ),
        ProviderConfig(
            id = "gemini-web", name = "Gemini Web", website = "https://gemini.google.com", catalog = true,
            models = listOf(
                UpstreamModel("gemini-3-flash", "Gemini 3 Flash", contextWindow = 1_000_000),
                UpstreamModel("gemini-2.5-pro", "Gemini 2.5 Pro", contextWindow = 1_000_000),
            ),
        ),
        ProviderConfig(
            id = "perplexity-web", name = "Perplexity Web", website = "https://perplexity.ai", catalog = true,
            models = listOf(
                UpstreamModel("perplexity-default", "Perplexity"),
            ),
        ),
        ProviderConfig(
            id = "doubao-web", name = "Doubao Web", website = "https://doubao.com", catalog = true,
            models = listOf(
                UpstreamModel("doubao-seed-2.0-pro", "Doubao Seed 2.0 Pro", contextWindow = 256_000),
            ),
        ),
        ProviderConfig(
            id = "xiaomimo-web", name = "Xiaomimo Web", website = "https://xiaomimo.com", catalog = true,
            models = listOf(
                UpstreamModel("mimo-v2-pro", "MiMo V2 Pro", contextWindow = 1_000_000),
            ),
        ),
    )

    /** Quick-configure presets for common OpenAI-compatible upstreams. */
    data class Preset(val label: String, val baseUrl: String, val apiKeyRequired: Boolean, val models: String)

    val presets: List<Preset> = listOf(
        Preset("OpenAI", "https://api.openai.com/v1", true, "gpt-4o,gpt-4o-mini,o3-mini"),
        Preset("DeepSeek", "https://api.deepseek.com/v1", true, "deepseek-chat,deepseek-reasoner"),
        Preset("GLM (Zhipu)", "https://open.bigmodel.cn/api/paas/v4", true, "glm-4-plus,glm-4-flash"),
        Preset("OpenRouter", "https://openrouter.ai/api/v1", true, "openai/gpt-4o,anthropic/claude-3.5-sonnet"),
        Preset("Groq", "https://api.groq.com/openai/v1", true, "llama-3.3-70b-versatile"),
        Preset("Ollama", "http://127.0.0.1:11434/v1", false, "llama3.2,qwen2.5"),
        Preset("LM Studio", "http://127.0.0.1:1234/v1", false, "local-model"),
        Preset("web-model-bridge", "http://127.0.0.1:3457/v1", false, "deepseek-web/deepseek-v4"),
    )
}
