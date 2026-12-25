package com.webmodel.bridge.provider

import com.webmodel.bridge.core.ChatMessage
import com.webmodel.bridge.core.ChatRequest
import com.webmodel.bridge.core.ModelInfo
import com.webmodel.bridge.core.ProviderInfo
import com.webmodel.bridge.core.ProviderRegistry
import com.webmodel.bridge.core.StreamEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private class FakeProvider(
    override val info: ProviderInfo,
    private val authenticated: Boolean,
    private val modelIds: List<String>,
) : BridgeProvider {
    override suspend fun isAuthenticated() = authenticated
    override suspend fun models() = modelIds.map { ModelInfo(it, it, 128_000, 8_192) }
    override fun chat(req: ChatRequest): Flow<StreamEvent> = flow {
        emit(StreamEvent.TextDelta("echo"))
        emit(StreamEvent.Done("stop"))
    }
}

private fun info(id: String) = ProviderInfo(id, id, "", "", needsBrowser = false)

class ProviderRegistryTest {

    @Test
    fun resolvesExplicitProviderModel() = kotlinx.coroutines.runBlocking {
        val registry = ProviderRegistry()
        registry.register(FakeProvider(info("deepseek-web"), true, listOf("deepseek-v4")))

        val resolved = registry.resolve("deepseek-web/deepseek-v4")
        assertEquals("deepseek-web", resolved.providerId)
        assertEquals("deepseek-v4", resolved.model)
    }

    @Test
    fun fuzzyMatchesAcrossProviders() = kotlinx.coroutines.runBlocking {
        val registry = ProviderRegistry()
        registry.register(FakeProvider(info("claude-web"), true, listOf("claude-sonnet-4-6")))
        registry.register(FakeProvider(info("glm-web"), true, listOf("glm-5")))

        val resolved = registry.resolve("glm-5")
        assertEquals("glm-web", resolved.providerId)
    }

    @Test
    fun unknownModelThrows() = kotlinx.coroutines.runBlocking {
        val registry = ProviderRegistry()
        registry.register(FakeProvider(info("claude-web"), true, listOf("claude-sonnet-4-6")))

        assertFailsWith<com.webmodel.bridge.core.BridgeError.InvalidModel> {
            registry.resolve("nonexistent")
        }
        Unit
    }

    @Test
    fun allModelsOnlyFromAuthenticated() = kotlinx.coroutines.runBlocking {
        val registry = ProviderRegistry()
        registry.register(FakeProvider(info("claude-web"), true, listOf("claude-sonnet-4-6")))
        registry.register(FakeProvider(info("deepseek-web"), false, listOf("deepseek-v4")))

        val all = registry.allModels()
        assertEquals(1, all.size)
        assertEquals("claude-web/claude-sonnet-4-6", "${all[0].providerId}/${all[0].id}")
    }

    @Test
    fun providerStatusCountsModels() = kotlinx.coroutines.runBlocking {
        val registry = ProviderRegistry()
        registry.register(FakeProvider(info("glm-web"), true, listOf("glm-5")))
        registry.register(FakeProvider(info("doubao-web"), false, listOf("doubao-seed-2.0-pro")))

        val statuses = registry.providerStatus()
        val glm = statuses.first { it.id == "glm-web" }
        val doubao = statuses.first { it.id == "doubao-web" }
        assertTrue(glm.authenticated)
        assertEquals(1, glm.modelCount)
        assertTrue(!doubao.authenticated)
        assertEquals(0, doubao.modelCount)
    }
}

private class FakeUpstreamHttp(
    private val sseLines: List<String>? = null,
    private val responseBody: String? = null,
    private val status: Int = 200,
) : UpstreamHttpClient {
    override suspend fun postJson(
        url: String,
        headers: Map<String, String>,
        body: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ) = UpstreamResponse(status, responseBody ?: "")

    override fun sseLines(
        url: String,
        headers: Map<String, String>,
        body: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): Flow<String> = flow {
        sseLines?.forEach { emit(it) }
    }
}

class UpstreamProviderTest {

    private val config = ProviderConfig(
        id = "deepseek-web",
        name = "DeepSeek Web",
        baseUrl = "https://api.example.com/v1",
        apiKey = "sk-test",
        models = listOf(
            UpstreamModel("deepseek-v4", "DeepSeek V4", upstreamId = "deepseek-chat"),
        ),
    )

    @Test
    fun streamsTextDeltasFromSse() = kotlinx.coroutines.runBlocking {
        val http = FakeUpstreamHttp(
            sseLines = listOf(
                """data: {"choices":[{"delta":{"role":"assistant","content":"Hel"},"finish_reason":null}]}""",
                """data: {"choices":[{"delta":{"content":"lo"},"finish_reason":null}]}""",
                """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""",
                "data: [DONE]",
            ),
        )
        val provider = UpstreamProvider(config, http)
        val events = provider.chat(
            ChatRequest("deepseek-v4", listOf(ChatMessage("user", "hi")), stream = true),
        ).toList()

        assertEquals(
            listOf(
                StreamEvent.TextDelta("Hel"),
                StreamEvent.TextDelta("lo"),
                StreamEvent.Done("stop"),
            ),
            events,
        )
    }

    @Test
    fun nonStreamParsesContent() = kotlinx.coroutines.runBlocking {
        val http = FakeUpstreamHttp(
            responseBody = """{"choices":[{"message":{"role":"assistant","content":"hi there"}}]}""",
        )
        val provider = UpstreamProvider(config, http)
        val events = provider.chat(
            ChatRequest("deepseek-v4", listOf(ChatMessage("user", "hi")), stream = false),
        ).toList()

        assertEquals(
            listOf(StreamEvent.TextDelta("hi there"), StreamEvent.Done("stop")),
            events,
        )
    }

    @Test
    fun upstreamErrorSurfacesWithRateLimitCode() = kotlinx.coroutines.runBlocking {
        val http = FakeUpstreamHttp(status = 429, responseBody = "rate limited")
        val provider = UpstreamProvider(config, http)
        val events = provider.chat(
            ChatRequest("deepseek-v4", listOf(ChatMessage("user", "hi")), stream = false),
        ).toList()

        assertEquals(1, events.size)
        val err = events[0] as StreamEvent.Error
        assertEquals("upstream_rate_limit", err.code)
    }

    @Test
    fun unconfiguredProviderEmitsAuthError() = kotlinx.coroutines.runBlocking {
        val provider = UpstreamProvider(config.copy(baseUrl = ""), FakeUpstreamHttp())
        val events = provider.chat(
            ChatRequest("deepseek-v4", listOf(ChatMessage("user", "hi")), stream = true),
        ).toList()

        assertEquals(1, events.size)
        assertTrue(events[0] is StreamEvent.Error)
    }

    @Test
    fun simplifyPromptsCollapsesMessages() = kotlinx.coroutines.runBlocking {
        var captured = ""
        val http = object : UpstreamHttpClient {
            override suspend fun postJson(
                url: String,
                headers: Map<String, String>,
                body: String,
                connectTimeoutMs: Int,
                readTimeoutMs: Int,
            ) = UpstreamResponse(200, "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}")

            override fun sseLines(
                url: String,
                headers: Map<String, String>,
                body: String,
                connectTimeoutMs: Int,
                readTimeoutMs: Int,
            ): Flow<String> = flow {
                captured = body
                emit("""data: {"choices":[{"delta":{"content":"ok"}}]}""")
                emit("data: [DONE]")
            }
        }

        val provider = UpstreamProvider(config, http, simplifyPrompts = true)
        provider.chat(
            ChatRequest(
                "deepseek-v4",
                listOf(
                    ChatMessage("system", "be brief"),
                    ChatMessage("user", "question"),
                ),
                stream = true,
            ),
        ).toList()

        val sent = Json.parseToJsonElement(captured).jsonObject["messages"]!!
        // web prompt collapses to a single user message, dropping the system role
        assertEquals(1, (sent as kotlinx.serialization.json.JsonArray).size)
        assertTrue(captured.contains("question"))
        assertTrue(!captured.contains("be brief"))
    }
}
