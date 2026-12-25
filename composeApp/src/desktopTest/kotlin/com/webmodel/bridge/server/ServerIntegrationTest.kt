package com.webmodel.bridge.server

import com.webmodel.bridge.core.ChatRequest
import com.webmodel.bridge.core.ModelInfo
import com.webmodel.bridge.core.ProviderInfo
import com.webmodel.bridge.core.ProviderQueue
import com.webmodel.bridge.core.ProviderRegistry
import com.webmodel.bridge.core.RequestMetric
import com.webmodel.bridge.core.MetricsCollector
import com.webmodel.bridge.core.Router
import com.webmodel.bridge.core.StreamEvent
import com.webmodel.bridge.provider.BridgeProvider
import com.webmodel.bridge.server.jvm.JvmHttpServerEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * End-to-end test: the real JVM HTTP engine + the full BridgeServer routes,
 * exercised over real sockets (health, models, OpenAI + Anthropic chat,
 * streaming SSE, auth token, management endpoints).
 */
class ServerIntegrationTest {

    private class EchoProvider : BridgeProvider {
        override val info = ProviderInfo(
            "deepseek-web", "DeepSeek Web", "https://chat.deepseek.com", "", needsBrowser = false,
        )

        override suspend fun isAuthenticated() = true
        override suspend fun models() = listOf(ModelInfo("deepseek-v4", "DeepSeek V4", 128_000, 8_192))

        override fun chat(req: ChatRequest): Flow<StreamEvent> = flow {
            val prompt = req.messages.lastOrNull()?.content ?: ""
            emit(StreamEvent.TextDelta(prompt.uppercase()))
            emit(StreamEvent.Done("stop"))
        }
    }

    private fun http(
        method: String,
        url: String,
        body: String? = null,
        token: String? = null,
    ): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 10_000
        conn.readTimeout = 30_000
        if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.encodeToByteArray()) }
        }
        val status = conn.responseCode
        val text = (if (status in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        return status to text
    }

    private fun startServer(authToken: String?): Pair<JvmHttpServerEngine, Int> {
        val registry = ProviderRegistry()
        registry.register(EchoProvider())
        val metrics = MetricsCollector()
        var settings = com.webmodel.bridge.store.BridgeSettings(authToken = authToken)
        val server = BridgeServer(
            registry = registry,
            router = Router(registry),
            queue = ProviderQueue(),
            metrics = metrics,
            settingsProvider = { settings },
        )
        val engine = JvmHttpServerEngine()
        runBlocking { engine.start("127.0.0.1", 0, server) }
        return engine to engine.boundPort
    }

    @Test
    fun healthEndpoint() {
        val (engine, port) = startServer(null)
        try {
            val (status, body) = http("GET", "http://127.0.0.1:$port/webmodel/health")
            assertEquals(200, status)
            val json = Json.parseToJsonElement(body).jsonObject
            assertEquals("healthy", json["status"]!!.jsonPrimitive.content)
            assertEquals(
                true,
                json["providers"]!!.jsonObject["deepseek-web"]!!
                    .jsonObject["authenticated"]!!.jsonPrimitive.content.toBoolean(),
            )
        } finally {
            engine.stop()
        }
    }

    @Test
    fun modelsEndpointListsProviderModels() {
        val (engine, port) = startServer(null)
        try {
            val (status, body) = http("GET", "http://127.0.0.1:$port/v1/models")
            assertEquals(200, status)
            val json = Json.parseToJsonElement(body).jsonObject
            assertEquals("list", json["object"]!!.jsonPrimitive.content)
            assertEquals(
                "deepseek-web/deepseek-v4",
                json["data"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content,
            )
        } finally {
            engine.stop()
        }
    }

    @Test
    fun openaiNonStreamingEcho() {
        val (engine, port) = startServer(null)
        try {
            val (status, body) = http(
                "POST",
                "http://127.0.0.1:$port/v1/chat/completions",
                """{"model":"deepseek-web/deepseek-v4","messages":[{"role":"user","content":"hello bridge"}]}""",
            )
            assertEquals(200, status)
            val json = Json.parseToJsonElement(body).jsonObject
            assertEquals("chat.completion", json["object"]!!.jsonPrimitive.content)
            assertEquals(
                "HELLO BRIDGE",
                json["choices"]!!.jsonArray[0].jsonObject["message"]!!
                    .jsonObject["content"]!!.jsonPrimitive.content,
            )
        } finally {
            engine.stop()
        }
    }

    @Test
    fun openaiStreamingSse() {
        val (engine, port) = startServer(null)
        try {
            val conn = URL("http://127.0.0.1:$port/v1/chat/completions").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use {
                it.write(
                    """{"model":"deepseek-web/deepseek-v4","messages":[{"role":"user","content":"stream me"}],"stream":true}"""
                        .encodeToByteArray(),
                )
            }
            val body = conn.inputStream.bufferedReader().readText()
            assertEquals(200, conn.responseCode)

            val frames = body.split("\n\n").filter { it.startsWith("data: ") }
            assertTrue(frames.size >= 3, "expected at least 3 SSE frames, got: $body")
            assertTrue(body.endsWith("data: [DONE]\n\n"))

            val firstChunk = Json.parseToJsonElement(frames[0].removePrefix("data: ")).jsonObject
            assertEquals("chat.completion.chunk", firstChunk["object"]!!.jsonPrimitive.content)
            assertEquals(
                "STREAM ME",
                firstChunk["choices"]!!.jsonArray[0].jsonObject["delta"]!!
                    .jsonObject["content"]!!.jsonPrimitive.content,
            )
        } finally {
            engine.stop()
        }
    }

    @Test
    fun anthropicNonStreamingEcho() {
        val (engine, port) = startServer(null)
        try {
            val (status, body) = http(
                "POST",
                "http://127.0.0.1:$port/v1/messages",
                """{"model":"deepseek-web/deepseek-v4","max_tokens":128,"messages":[{"role":"user","content":"anthropic hi"}]}""",
            )
            assertEquals(200, status)
            val json = Json.parseToJsonElement(body).jsonObject
            assertEquals("message", json["type"]!!.jsonPrimitive.content)
            assertEquals(
                "ANTHROPIC HI",
                json["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )
            assertEquals("end_turn", json["stop_reason"]!!.jsonPrimitive.content)
        } finally {
            engine.stop()
        }
    }

    @Test
    fun anthropicStreamingSse() {
        val (engine, port) = startServer(null)
        try {
            val conn = URL("http://127.0.0.1:$port/v1/messages").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use {
                it.write(
                    """{"model":"deepseek-web/deepseek-v4","max_tokens":128,"messages":[{"role":"user","content":"claude code"}],"stream":true}"""
                        .encodeToByteArray(),
                )
            }
            val body = conn.inputStream.bufferedReader().readText()
            assertEquals(200, conn.responseCode)

            assertTrue(body.contains("event: message_start"))
            assertTrue(body.contains("event: content_block_start"))
            assertTrue(body.contains("event: content_block_delta"))
            assertTrue(body.contains("event: message_stop"))
            assertTrue(body.contains("CLAUDE CODE"))
        } finally {
            engine.stop()
        }
    }

    @Test
    fun invalidModelReturns400() {
        val (engine, port) = startServer(null)
        try {
            val (status, body) = http(
                "POST",
                "http://127.0.0.1:$port/v1/chat/completions",
                """{"model":"nope/unknown","messages":[{"role":"user","content":"x"}]}""",
            )
            assertEquals(400, status)
            assertEquals(
                "invalid_model",
                Json.parseToJsonElement(body).jsonObject["error"]!!
                    .jsonObject["code"]!!.jsonPrimitive.content,
            )
        } finally {
            engine.stop()
        }
    }

    @Test
    fun authTokenIsRequiredWhenConfigured() {
        val (engine, port) = startServer("s3cret")
        try {
            val (statusNoToken, _) = http(
                "POST",
                "http://127.0.0.1:$port/v1/chat/completions",
                """{"model":"deepseek-web/deepseek-v4","messages":[{"role":"user","content":"x"}]}""",
            )
            assertEquals(403, statusNoToken)

            val (statusWithToken, body) = http(
                "POST",
                "http://127.0.0.1:$port/v1/chat/completions",
                """{"model":"deepseek-web/deepseek-v4","messages":[{"role":"user","content":"x"}]}""",
                token = "s3cret",
            )
            assertEquals(200, statusWithToken)
            assertTrue(body.contains("chat.completion"))
        } finally {
            engine.stop()
        }
    }

    @Test
    fun providersAndLogsEndpoints() {
        val (engine, port) = startServer(null)
        try {
            val (s1, providersBody) = http("GET", "http://127.0.0.1:$port/webmodel/providers")
            assertEquals(200, s1)
            assertEquals(
                "deepseek-web",
                Json.parseToJsonElement(providersBody).jsonObject["providers"]!!
                    .jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content,
            )

            // generate some traffic, then read logs
            http(
                "POST",
                "http://127.0.0.1:$port/v1/chat/completions",
                """{"model":"deepseek-web/deepseek-v4","messages":[{"role":"user","content":"x"}]}""",
            )
            val (s2, logsBody) = http("GET", "http://127.0.0.1:$port/webmodel/logs?count=10")
            assertEquals(200, s2)
            val logs = Json.parseToJsonElement(logsBody).jsonObject["logs"]!!.jsonArray
            assertEquals(1, logs.size)
            assertEquals(
                "openai",
                logs[0].jsonObject["format"]!!.jsonPrimitive.content,
            )
        } finally {
            engine.stop()
        }
    }
}
