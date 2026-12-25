package com.webmodel.bridge.server

import com.webmodel.bridge.core.AnthropicFormatter
import com.webmodel.bridge.core.BridgeError
import com.webmodel.bridge.core.ChatMessage
import com.webmodel.bridge.core.MetricsCollector
import com.webmodel.bridge.core.OpenAiFormatter
import com.webmodel.bridge.core.ProviderQueue
import com.webmodel.bridge.core.ProviderRegistry
import com.webmodel.bridge.core.Router
import com.webmodel.bridge.core.StreamEvent
import com.webmodel.bridge.core.errorToHttpResponse
import com.webmodel.bridge.core.nowEpochMs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.random.Random

/** Result of a management action (login/logout hooks). */
class ManagementResult(
    val httpStatus: Int,
    val status: String?,
    val message: String,
)

/**
 * The complete bridge HTTP surface, ported from web-model-bridge
 * `src/routes/openai-compat.ts`, `src/routes/anthropic-compat.ts` and
 * `src/routes/management.ts`:
 *
 *  - POST /v1/chat/completions   (OpenAI, streaming + non-streaming)
 *  - POST /v1/messages           (Anthropic, streaming + non-streaming)
 *  - GET  /v1/models
 *  - GET  /webmodel/providers | /webmodel/health | /webmodel/metrics | /webmodel/logs
 *  - POST /webmodel/auth/login | /webmodel/auth/logout | /webmodel/auth/check
 *
 * Router (fallbacks + retries) and per-provider queue are wired into every
 * chat request (in the original they exist as core modules).
 */
class BridgeServer(
    private val registry: ProviderRegistry,
    private val router: Router,
    private val queue: ProviderQueue,
    private val metrics: MetricsCollector,
    private val settingsProvider: () -> com.webmodel.bridge.store.BridgeSettings,
    private val hooks: ManagementHooks? = null,
) : HttpRequestHandler {

    fun interface ManagementHooks {
        suspend fun onLogin(providerId: String): ManagementResult
    }

    /** Optional logout hook (disables the provider). Set by the controller. */
    var onLogout: ((providerId: String) -> Unit)? = null

    private val startedAtMs: Long = nowEpochMs()

    private val corsHeaders = mapOf(
        "Access-Control-Allow-Origin" to "*",
        "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
        "Access-Control-Allow-Headers" to "Authorization, Content-Type, x-api-key, anthropic-version",
    )

    override suspend fun handle(request: RawHttpRequest): RawHttpResponse {
        if (request.method == "OPTIONS") {
            return RawHttpResponse.full(204, corsHeaders)
        }

        val token = settingsProvider().authToken
        if (token != null && (request.path.startsWith("/v1/") || request.path.startsWith("/webmodel/"))) {
            val authHeader = request.header("authorization")
            val xApiKey = request.header("x-api-key")
            val provided = if (authHeader != null && authHeader.startsWith("Bearer ")) {
                authHeader.removePrefix("Bearer ").trim()
            } else {
                xApiKey
            }
            if (provided != token) {
                val res = errorToHttpResponse(BridgeError.InvalidToken())
                return RawHttpResponse.json(res.status, res.body.toString(), corsHeaders)
            }
        }

        return try {
            when {
                request.method == "GET" && request.path == "/" -> rootInfo()
                request.method == "GET" && request.path == "/webmodel/health" -> health()
                request.method == "GET" && request.path == "/webmodel/providers" -> providers()
                request.method == "GET" && request.path == "/webmodel/metrics" -> metricsSummary()
                request.method == "GET" && request.path == "/webmodel/logs" -> logs(request)
                request.method == "POST" && request.path == "/webmodel/auth/login" -> authLogin(request)
                request.method == "POST" && request.path == "/webmodel/auth/logout" -> authLogout(request)
                request.method == "POST" && request.path == "/webmodel/auth/check" -> authCheck(request)
                request.method == "GET" && request.path == "/v1/models" -> models()
                request.method == "POST" && request.path == "/v1/chat/completions" -> openaiChat(request)
                request.method == "POST" && request.path == "/v1/messages" -> anthropicChat(request)
                else -> notFound()
            }.withCors()
        } catch (err: Throwable) {
            val res = errorToHttpResponse(err)
            RawHttpResponse.json(res.status, res.body.toString(), corsHeaders)
        }
    }

    private fun RawHttpResponse.withCors(): RawHttpResponse =
        if (events != null) this else RawHttpResponse.full(status, headers + corsHeaders, body)

    // ── Root / health ──────────────────────────────────────────────────────────

    private fun rootInfo(): RawHttpResponse {
        val body = buildJsonObject {
            put("name", "web-model-bridge")
            put("implementation", "webmodel-kmp")
            put("version", "1.1.0")
            put("status", "healthy")
            put("dashboard", "Open the WebModel app UI")
            put("endpoints", buildJsonArray {
                add("/v1/models")
                add("/v1/chat/completions")
                add("/v1/messages")
                add("/webmodel/health")
                add("/webmodel/providers")
                add("/webmodel/metrics")
                add("/webmodel/logs")
            })
        }
        return RawHttpResponse.json(200, body.toString())
    }

    private suspend fun health(): RawHttpResponse {
        val statuses = registry.providerStatus()
        val uptime = (nowEpochMs() - startedAtMs) / 1000
        val body = buildJsonObject {
            put("status", "healthy")
            put("uptime", uptime)
            put("browser", buildJsonObject {
                put("status", "not_used")
                put("note", "KMP port routes via upstream endpoints instead of browser sessions")
            })
            put("providers", buildJsonObject {
                statuses.forEach { s ->
                    put(s.id, buildJsonObject {
                        put("authenticated", s.authenticated)
                        put("models", s.modelCount)
                    })
                }
            })
        }
        return RawHttpResponse.json(200, body.toString())
    }

    // ── Models ────────────────────────────────────────────────────────────────

    private suspend fun models(): RawHttpResponse {
        val all = registry.allModels()
        return RawHttpResponse.json(
            200,
            OpenAiFormatter.formatModelsResponse(all, nowEpochMs() / 1000).toString(),
        )
    }

    // ── Management ──────────────────────────────────────────────────────────────

    private suspend fun providers(): RawHttpResponse {
        val statuses = registry.providerStatus()
        val body = buildJsonObject {
            put("providers", buildJsonArray {
                statuses.forEach { s ->
                    add(
                        buildJsonObject {
                            put("id", s.id)
                            put("name", s.name)
                            put("website", s.website)
                            put("authenticated", s.authenticated)
                            put("modelCount", s.modelCount)
                        },
                    )
                }
            })
        }
        return RawHttpResponse.json(200, body.toString())
    }

    private fun metricsSummary(): RawHttpResponse {
        val s = metrics.getSummary()
        val body = buildJsonObject {
            put("totalRequests", s.totalRequests)
            put("successRate", s.successRate)
            put("avgLatencyMs", s.avgLatencyMs)
            put("byProvider", buildJsonObject {
                s.byProvider.forEach { (id, p) ->
                    put(
                        id,
                        buildJsonObject {
                            put("count", p.count)
                            put("successRate", p.successRate)
                            put("avgLatencyMs", p.avgLatencyMs)
                        },
                    )
                }
            })
        }
        return RawHttpResponse.json(200, body.toString())
    }

    private fun logs(request: RawHttpRequest): RawHttpResponse {
        val count = request.query["count"]?.toIntOrNull() ?: 50
        val body = buildJsonObject {
            put("logs", buildJsonArray {
                metrics.getRecent(count).forEach { m ->
                    add(
                        buildJsonObject {
                            put("timestamp", m.timestamp)
                            put("provider", m.provider)
                            put("model", m.model)
                            put("latencyMs", m.latencyMs)
                            put("status", m.status)
                            if (m.errorCode != null) put("errorCode", m.errorCode)
                            put("format", m.format)
                        },
                    )
                }
            })
        }
        return RawHttpResponse.json(200, body.toString())
    }

    private suspend fun authLogin(request: RawHttpRequest): RawHttpResponse {
        val body = parseJson(request) ?: return badJson()
        val providerId = body["providerId"]?.jsonPrimitive?.content
            ?: return RawHttpResponse.json(400, """{"error":"Invalid JSON body"}""")

        val provider = registry.getProvider(providerId)
            ?: return RawHttpResponse.json(
                404,
                """{"error":"Unknown provider","message":"Provider \"$providerId\" not found."}""",
            )

        if (hooks == null) {
            return RawHttpResponse.json(
                503,
                """{"error":"Upstream not available","message":"Management hooks are not configured. Restart the server."}""",
            )
        }

        val result = hooks.onLogin(providerId)
        val res = buildJsonObject {
            put("status", result.status)
            put("message", result.message)
        }
        return RawHttpResponse.json(result.httpStatus, res.toString())
    }

    private suspend fun authLogout(request: RawHttpRequest): RawHttpResponse {
        val body = parseJson(request) ?: return badJson()
        val providerId = body["providerId"]?.jsonPrimitive?.content
            ?: return RawHttpResponse.json(400, """{"error":"Invalid JSON body"}""")
        registry.getProvider(providerId)
            ?: return RawHttpResponse.json(
                404,
                """{"error":"Unknown provider","message":"Provider \"$providerId\" not found."}""",
            )
        onLogout?.invoke(providerId)
        val res = buildJsonObject {
            put("status", "logged_out")
            put("providerId", providerId)
        }
        return RawHttpResponse.json(200, res.toString())
    }

    private suspend fun authCheck(request: RawHttpRequest): RawHttpResponse {
        val body = parseJson(request) ?: return badJson()
        val providerId = body["providerId"]?.jsonPrimitive?.content
            ?: return RawHttpResponse.json(400, """{"error":"Invalid JSON body"}""")
        val provider = registry.getProvider(providerId)
        val status = if (provider?.isAuthenticated() == true) "active" else "none"
        val res = buildJsonObject {
            put("providerId", providerId)
            put("status", status)
            put("lastCheck", null as String?)
        }
        return RawHttpResponse.json(200, res.toString())
    }

    // ── OpenAI: POST /v1/chat/completions ──────────────────────────────────────

    private suspend fun openaiChat(request: RawHttpRequest): RawHttpResponse {
        val body = parseJson(request) ?: return badJson()

        val model = body["model"]?.takeIf { it is JsonPrimitive }?.jsonPrimitive?.content
            ?: return bodyError("missing model field")
        val messagesEl = body["messages"]?.takeIf { it is JsonArray }
            ?: return bodyError("missing messages field")

        val resolved = try {
            registry.resolve(model)
        } catch (err: Throwable) {
            val res = errorToHttpResponse(err)
            return RawHttpResponse.json(res.status, res.body.toString())
        }

        if (!resolved.provider.isAuthenticated()) {
            val res = errorToHttpResponse(BridgeError.AuthRequired(resolved.providerId))
            return RawHttpResponse.json(res.status, res.body.toString())
        }

        val messages = normalizeOpenAiMessages(messagesEl)
        val isStream = (body["stream"] as? JsonPrimitive)?.content == "true"
        val runId = "wmb-${nowEpochMs()}-${randomSuffix()}"
        val settings = settingsProvider()

        val source = queuedChat(resolved.providerId, model, messages, isStream, settings, "openai")

        if (isStream) {
            return RawHttpResponse.sse(
                flow {
                    var isFirst = true
                    source.collect { event ->
                        val chunk = OpenAiFormatter.formatStreamChunk(
                            runId, model, event, isFirst, nowEpochMs() / 1000,
                        )
                        emit("data: $chunk\n\n")
                        isFirst = false
                    }
                    emit("data: ${OpenAiFormatter.formatDoneChunk()}\n\n")
                },
            )
        }

        // Non-streaming: collect full content
        val fullContent = StringBuilder()
        var lastError: String? = null
        try {
            source.collect { event ->
                when (event) {
                    is StreamEvent.TextDelta -> fullContent.append(event.delta)
                    is StreamEvent.ThinkingDelta -> fullContent.append(event.delta)
                    is StreamEvent.Error -> lastError = event.message
                    else -> {}
                }
            }
        } catch (err: Throwable) {
            lastError = err.message
        }
        if (fullContent.isEmpty() && lastError != null) {
            return RawHttpResponse.json(
                502,
                buildJsonObject {
                    put("error", buildJsonObject {
                        put("message", lastError)
                        put("type", "provider_error")
                        put("code", "provider_error")
                    })
                }.toString(),
            )
        }
        return RawHttpResponse.json(
            200,
            OpenAiFormatter.formatNonStreamResponse(
                runId, model, fullContent.toString(), nowEpochMs() / 1000,
            ).toString(),
        )
    }

    // ── Anthropic: POST /v1/messages ──────────────────────────────────────────

    private suspend fun anthropicChat(request: RawHttpRequest): RawHttpResponse {
        val body = parseJson(request) ?: return badJson()

        val model = body["model"]?.takeIf { it is JsonPrimitive }?.jsonPrimitive?.content
            ?: return bodyError("missing model field")
        val messagesEl = body["messages"]?.takeIf { it is JsonArray }
            ?: return bodyError("missing messages field")

        val resolved = try {
            registry.resolve(model)
        } catch (err: Throwable) {
            val res = errorToHttpResponse(err)
            return RawHttpResponse.json(res.status, res.body.toString())
        }

        if (!resolved.provider.isAuthenticated()) {
            val res = errorToHttpResponse(BridgeError.AuthRequired(resolved.providerId))
            return RawHttpResponse.json(res.status, res.body.toString())
        }

        // Convert Anthropic messages to the internal format (system first).
        val messages = mutableListOf<ChatMessage>()
        body["system"]?.let { system ->
            val systemText = extractText(system)
            if (systemText.isNotEmpty()) messages += ChatMessage("system", systemText)
        }
        messagesEl.jsonArrayOrEmpty().forEach { el ->
            val obj = el as? JsonObject ?: return@forEach
            val role = (obj["role"] as? JsonPrimitive)?.content ?: "user"
            messages += ChatMessage(role, extractText(obj["content"]))
        }

        val msgId = "msg-${nowEpochMs()}-${randomSuffix()}"
        val isStream = (body["stream"] as? JsonPrimitive)?.content == "true"
        val settings = settingsProvider()

        val source = queuedChat(resolved.providerId, model, messages, isStream, settings, "anthropic")

        if (isStream) {
            return RawHttpResponse.sse(
                flow {
                    emit(AnthropicFormatter.formatMessageStart(msgId, model))
                    emit(AnthropicFormatter.formatPing())
                    emit(AnthropicFormatter.formatContentBlockStart(0))

                    var stopReason = "end_turn"
                    try {
                        source.collect { event ->
                            when (event) {
                                is StreamEvent.TextDelta -> emit(AnthropicFormatter.formatContentBlockDelta(0, event.delta))
                                is StreamEvent.ThinkingDelta -> emit(AnthropicFormatter.formatContentBlockDelta(0, event.delta))
                                is StreamEvent.Done -> stopReason = AnthropicFormatter.streamEventToStopReason(event) ?: "end_turn"
                                else -> {}
                            }
                        }
                    } catch (err: Throwable) {
                        emit(AnthropicFormatter.formatContentBlockDelta(0, "\n\nError: ${err.message}"))
                    }

                    emit(AnthropicFormatter.formatContentBlockStop(0))
                    emit(AnthropicFormatter.formatMessageDelta(stopReason))
                    emit(AnthropicFormatter.formatMessageStop())
                },
            )
        }

        val fullContent = StringBuilder()
        var lastError: String? = null
        try {
            source.collect { event ->
                when (event) {
                    is StreamEvent.TextDelta -> fullContent.append(event.delta)
                    is StreamEvent.ThinkingDelta -> fullContent.append(event.delta)
                    is StreamEvent.Error -> lastError = event.message
                    else -> {}
                }
            }
        } catch (err: Throwable) {
            lastError = err.message
        }
        if (fullContent.isEmpty() && lastError != null) {
            return RawHttpResponse.json(
                502,
                buildJsonObject {
                    put("type", "error")
                    put("error", buildJsonObject {
                        put("type", "api_error")
                        put("message", lastError)
                    })
                }.toString(),
            )
        }
        return RawHttpResponse.json(200, AnthropicFormatter.formatNonStream(msgId, model, fullContent.toString()).toString())
    }

    // ── Shared chat plumbing: queue + router + metrics ──────────────────────────

    private fun queuedChat(
        providerId: String,
        modelId: String,
        messages: List<ChatMessage>,
        stream: Boolean,
        settings: com.webmodel.bridge.store.BridgeSettings,
        format: String,
    ): Flow<StreamEvent> = flow {
        val startedAt = nowEpochMs()
        var errorCode: String? = null
        try {
            queue.enqueue(providerId) {
                router.chat(
                    modelId,
                    com.webmodel.bridge.core.ChatRequest(model = modelId, messages = messages, stream = stream),
                ).collect { event ->
                    if (event is StreamEvent.Error) errorCode = event.code ?: "provider_error"
                    emit(event)
                }
            }
        } catch (err: Throwable) {
            errorCode = "internal_error"
            emit(StreamEvent.Error(err.message ?: "internal error"))
        } finally {
            metrics.record(
                com.webmodel.bridge.core.RequestMetric(
                    timestamp = nowEpochMs(),
                    provider = providerId,
                    model = modelId,
                    latencyMs = nowEpochMs() - startedAt,
                    status = if (errorCode == null) "success" else "error",
                    errorCode = errorCode,
                    format = format,
                ),
            )
        }
    }

    // ── Helpers ────────────────────────────────────────────────────────────────

    private fun parseJson(request: RawHttpRequest): JsonObject? = try {
        if (request.body.isEmpty()) null else Json.parseToJsonElement(request.body.decodeToString()).jsonObject
    } catch (_: Exception) {
        null
    }

    private fun badJson(): RawHttpResponse = bodyError("invalid JSON")

    private fun bodyError(detail: String): RawHttpResponse {
        val res = errorToHttpResponse(BridgeError.InvalidBody(detail))
        return RawHttpResponse.json(res.status, res.body.toString())
    }

    private fun notFound(): RawHttpResponse = RawHttpResponse.json(
        404,
        buildJsonObject {
            put("error", buildJsonObject {
                put("message", "Not found")
                put("type", "invalid_request_error")
                put("code", "not_found")
                put("param", null as String?)
            })
        }.toString(),
    )

    private fun normalizeOpenAiMessages(el: JsonElement): List<ChatMessage> {
        val result = mutableListOf<ChatMessage>()
        el.jsonArrayOrEmpty().forEach { item ->
            val obj = item as? JsonObject ?: return@forEach
            val role = (obj["role"] as? JsonPrimitive)?.content ?: "user"
            result += ChatMessage(role, extractText(obj["content"]))
        }
        return result
    }

    /** Extract plain text from a string or content-block array, like extractText(). */
    private fun extractText(content: JsonElement?): String = when (content) {
        null -> ""
        is JsonPrimitive -> content.content
        is JsonArray -> content
            .filterIsInstance<JsonObject>()
            .filter { (it["type"] as? JsonPrimitive)?.content == "text" }
            .joinToString("") { (it["text"] as? JsonPrimitive)?.content ?: "" }
        else -> content.toString()
    }

    private fun JsonElement.jsonArrayOrEmpty(): List<JsonElement> =
        (this as? JsonArray)?.toList() ?: emptyList()

    private fun randomSuffix(): String =
        (1..6).map { "abcdefghijklmnopqrstuvwxyz0123456789".random() }.joinToString("")
}
