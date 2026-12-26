package com.webmodel.bridge.provider

/**
 * The provider/model catalog from web-model-bridge (11 platforms), ported
 * from the original and refreshed with each platform's current model lineup
 * (December 2026). Context windows are the published maximums.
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
                UpstreamModel("claude-opus-5-6", "Claude Opus 5.6", contextWindow = 400_000, maxOutput = 64_000),
                UpstreamModel("claude-sonnet-5-6", "Claude Sonnet 5.6", contextWindow = 1_000_000, maxOutput = 64_000),
                UpstreamModel("claude-haiku-5-5", "Claude Haiku 5.5", contextWindow = 200_000, maxOutput = 32_000),
            ),
        ),
        ProviderConfig(
            id = "chatgpt-web", name = "ChatGPT Web", website = "https://chatgpt.com", catalog = true,
            models = listOf(
                UpstreamModel("gpt-5.6-sol", "GPT-5.6 Sol", contextWindow = 400_000),
                UpstreamModel("gpt-5.6-terra", "GPT-5.6 Terra", contextWindow = 400_000),
            ),
        ),
        ProviderConfig(
            id = "deepseek-web", name = "DeepSeek Web", website = "https://chat.deepseek.com", catalog = true,
            models = listOf(
                UpstreamModel("deepseek-v4.1-flash", "DeepSeek V4.1 Flash"),
                UpstreamModel("deepseek-v4-pro", "DeepSeek V4 Pro"),
                UpstreamModel("deepseek-v4", "DeepSeek V4"),
            ),
        ),
        ProviderConfig(
            id = "kimi-web", name = "Kimi Web", website = "https://kimi.com", catalog = true,
            models = listOf(
                UpstreamModel("kimi-k3.2-flash", "Kimi K3.2 Flash", contextWindow = 1_000_000),
                UpstreamModel("kimi-k3", "Kimi K3", contextWindow = 1_000_000),
            ),
        ),
        ProviderConfig(
            id = "qwen-web", name = "Qwen Web", website = "https://chat.qwen.ai", catalog = true,
            models = listOf(
                UpstreamModel("qwen4-max", "Qwen4 Max", contextWindow = 262_000, maxOutput = 384_000),
                UpstreamModel("qwen4-35b-a3b", "Qwen4 35B A3B", contextWindow = 262_000),
            ),
        ),
        ProviderConfig(
            id = "glm-web", name = "GLM Web", website = "https://chatglm.cn", catalog = true,
            models = listOf(
                UpstreamModel("glm-5.4", "GLM-5.4"),
                UpstreamModel("glm-5.3-flash", "GLM-5.3 Flash"),
            ),
        ),
        ProviderConfig(
            id = "grok-web", name = "Grok Web", website = "https://grok.com", catalog = true,
            models = listOf(
                UpstreamModel("grok-4.7", "Grok 4.7"),
                UpstreamModel("grok-4.3", "Grok 4.3"),
            ),
        ),
        ProviderConfig(
            id = "gemini-web", name = "Gemini Web", website = "https://gemini.google.com", catalog = true,
            models = listOf(
                UpstreamModel("gemini-4", "Gemini 4", contextWindow = 1_000_000),
                UpstreamModel("gemini-3.1-pro", "Gemini 3.1 Pro", contextWindow = 1_000_000),
            ),
        ),
        ProviderConfig(
            id = "perplexity-web", name = "Perplexity Web", website = "https://perplexity.ai", catalog = true,
            models = listOf(
                UpstreamModel("sonar-pro", "Sonar Pro", contextWindow = 1_000_000, maxOutput = 65_536),
                UpstreamModel("sonar", "Sonar", contextWindow = 1_000_000, maxOutput = 65_536),
            ),
        ),
        ProviderConfig(
            id = "doubao-web", name = "Doubao Web", website = "https://doubao.com", catalog = true,
            models = listOf(
                UpstreamModel("doubao-seed-2.0-pro", "Doubao Seed 2.0 Pro", contextWindow = 256_000),
                UpstreamModel("doubao-seed-2.0-lite", "Doubao Seed 2.0 Lite", contextWindow = 256_000),
            ),
        ),
        ProviderConfig(
            id = "xiaomimo-web", name = "Xiaomimo Web", website = "https://xiaomimo.com", catalog = true,
            models = listOf(
                UpstreamModel("mimo-v2.6-pro", "MiMo V2.6 Pro"),
                UpstreamModel("mimo-v2.6-flash", "MiMo V2.6 Flash"),
            ),
        ),
        ProviderConfig(
            id = "venice-web", name = "Venice AI Web", website = "https://venice.ai", catalog = true,
            models = listOf(
                UpstreamModel("glm-5.2", "GLM 5.2", upstreamId = "e2ee-glm-5-2-p"),
                UpstreamModel("deepseek-v4-flash", "DeepSeek V4 Flash", upstreamId = "e2ee-deepseek-v4-flash"),
                UpstreamModel(
                    "qwen3.6-35b-a3b-uncensored",
                    "Qwen3.6 35B A3B Uncensored",
                    upstreamId = "e2ee-qwen3-6-35b-a3b-uncensored-p",
                ),
                UpstreamModel("gpt-oss-120b", "GPT OSS 120B", upstreamId = "e2ee-gpt-oss-120b-p"),
            ),
        ),
    )

    /** Quick-configure presets for common OpenAI-compatible upstreams. */
    data class Preset(val label: String, val baseUrl: String, val apiKeyRequired: Boolean, val models: String)

    val presets: List<Preset> = listOf(
        Preset("OpenAI", "https://api.openai.com/v1", true, "gpt-5.6-sol,gpt-5.5-mini"),
        Preset("DeepSeek", "https://api.deepseek.com/v1", true, "deepseek-v4.1-flash,deepseek-v4-pro"),
        Preset("GLM (Zhipu)", "https://open.bigmodel.cn/api/paas/v4", true, "glm-5.4,glm-5.3-flash"),
        Preset("OpenRouter", "https://openrouter.ai/api/v1", true, "openai/gpt-5.6,anthropic/claude-sonnet-5.6"),
        Preset("Groq", "https://api.groq.com/openai/v1", true, "llama-3.3-70b-versatile"),
        Preset("Ollama", "http://127.0.0.1:11434/v1", false, "llama3.2,qwen2.5"),
        Preset("LM Studio", "http://127.0.0.1:1234/v1", false, "local-model"),
        Preset("web-model-bridge", "http://127.0.0.1:3457/v1", false, "deepseek-web/deepseek-v4.1-flash"),
    )
}
