package com.webmodel.bridge.provider

import com.webmodel.bridge.core.BridgeError
import com.webmodel.bridge.core.ChatMessage
import com.webmodel.bridge.core.ChatRequest
import com.webmodel.bridge.core.ModelInfo
import com.webmodel.bridge.core.ProviderInfo
import com.webmodel.bridge.core.StreamEvent
import com.webmodel.bridge.core.buildWebPrompt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Provider that forwards chats to any OpenAI-compatible upstream endpoint
 * (https://api.openai.com/v1, DeepSeek, GLM, Groq, OpenRouter, Ollama,
 * LM Studio, or another web-model-bridge instance).
 *
 * This is the KMP replacement for the original Playwright/browser providers:
 * mobile platforms cannot run Chrome CDP sessions, so upstream endpoints
 * replace browser logins. Model ids are remapped via [ProviderConfig.models].
 *
 * Multi-account: when the config carries captured web accounts, each
 * request picks one via [accountManager] (strategy/round-robin/failover)
 * and replays its session cookies, bearer token and user agent. Auth
 * failures rotate to the next account on the router's next attempt.
 */
class UpstreamProvider(
    val config: ProviderConfig,
    private val http: UpstreamHttpClient,
    private val simplifyPrompts: Boolean = false,
    private val accountManager: AccountManager? = null,
    /** Called when an account's session is rejected (401/403 upstream). */
    private val onAccountExpired: ((providerId: String, accountId: String) -> Unit)? = null,
) : BridgeProvider {

    override val info: ProviderInfo = ProviderInfo(
        id = config.id,
        name = config.name,
        website = config.website,
        loginUrl = config.baseUrl,
        needsBrowser = false,
    )

    override suspend fun isAuthenticated(): Boolean = config.isConfigured

    override suspend fun models(): List<ModelInfo> = config.models.map {
        ModelInfo(
            id = it.id,
            name = it.name.ifEmpty { it.id },
            contextWindow = it.contextWindow,
            maxOutput = it.maxOutput,
        )
    }

    override fun chat(req: ChatRequest): Flow<StreamEvent> = flow {
        if (!config.isConfigured) {
            emit(
                StreamEvent.Error(
                    "${config.id} not configured. Open the app dashboard to configure its upstream.",
                    "auth_required",
                ),
            )
            return@flow
        }

        // Pick an account for THIS request; the router re-invokes chat() on
        // each retry, which rotates to the next account automatically.
        val selection = if (config.accounts.any { it.isActive }) {
            accountManager?.selectAccount(config)?.also { accountManager.begin(it.account.id) }
        } else {
            null
        }
        val account = selection?.account
        var reported = false
        fun finish(success: Boolean, expired: Boolean = false) {
            if (reported || account == null) return
            reported = true
            accountManager?.reportResult(config, account.id, success, expired)
            if (!success && expired) {
                onAccountExpired?.invoke(config.id, account.id)
            }
        }

        val upstreamModel = config.models.firstOrNull { it.id == req.model }?.upstreamId ?: req.model
        val url = config.baseUrl.trimEnd('/') + "/chat/completions"

        val messages: List<ChatMessage> = if (simplifyPrompts) {
            // Collapse to a single clean prompt for web-style upstreams.
            listOf(
                ChatMessage(
                    role = "user",
                    content = buildWebPrompt(req.messages).ifEmpty { req.messages.lastOrNull()?.content ?: "" },
                ),
            )
        } else {
            req.messages
        }

        val payload = buildJsonObject {
            put("model", upstreamModel)
            put("messages", buildJsonArray {
                messages.forEach { m ->
                    add(
                        buildJsonObject {
                            put("role", m.role)
                            put("content", m.content)
                        },
                    )
                }
            })
            put("stream", req.stream)
        }

        val headers = buildMap {
            put("Content-Type", "application/json")
            put("Accept", if (req.stream) "text/event-stream" else "application/json")
            if (account != null) {
                // Web session replay: cookies + captured token + captured UA.
                if (account.userAgent.isNotBlank()) {
                    put("User-Agent", account.userAgent)
                }
                if (account.cookieHeader.isNotBlank()) {
                    put("Cookie", account.cookieHeader)
                }
                val token = account.bearerToken
                if (token != null) {
                    put("Authorization", "Bearer $token")
                }
            } else {
                put("User-Agent", "webmodel-kmp/1.0")
                if (config.apiKey.isNotBlank()) {
                    put("Authorization", "Bearer ${config.apiKey}")
                }
            }
        }

        try {
            if (req.stream) {
                var done = false
                var hadError = false
                http.sseLines(url, headers, payload.toString()).collect { line ->
                    if (!line.startsWith("data:")) return@collect
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") return@collect
                    val json = runCatching { Json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return@collect

                    val choice = json["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                    if (choice == null) {
                        // Some upstreams surface top-level errors inside streams.
                        json["error"]?.let { err ->
                            emit(StreamEvent.Error(errorText(err), "upstream_error"))
                            done = true
                            hadError = true
                        }
                        return@collect
                    }

                    // JsonNull must not be read as the literal string "null".
                    val contentEl = choice["delta"]?.jsonObject?.get("content")
                    if (contentEl != null && contentEl !is JsonNull) {
                        val delta = contentEl.jsonPrimitive.content
                        if (delta.isNotEmpty()) emit(StreamEvent.TextDelta(delta))
                    }
                    val finishEl = choice["finish_reason"]
                    if (finishEl != null && finishEl !is JsonNull) {
                        val reason = finishEl.jsonPrimitive.content
                        if (reason.isNotBlank() && !done) {
                            emit(StreamEvent.Done(finishReason(reason)))
                            done = true
                        }
                    }
                }
                if (!done) {
                    emit(StreamEvent.Done("stop"))
                    finish(true)
                } else {
                    finish(!hadError)
                }
            } else {
                val res = http.postJson(url, headers, payload.toString())
                if (res.status !in 200..299) {
                    // 401/403: the captured session was rejected — flag the
                    // account expired so the scheduler skips it and the
                    // controller can persist the status.
                    finish(false, expired = res.status == 401 || res.status == 403)
                    emit(
                        StreamEvent.Error(
                            "HTTP ${res.status}: ${res.body.take(300)}",
                            if (res.status == 429) "upstream_rate_limit" else "upstream_error",
                        ),
                    )
                    return@flow
                }
                val json = runCatching { Json.parseToJsonElement(res.body).jsonObject }
                    .getOrElse {
                        finish(false)
                        emit(StreamEvent.Error("Invalid upstream JSON: ${it.message}"))
                        return@flow
                    }
                val message = json["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
                val content = message?.get("content")?.jsonPrimitive?.content
                if (!content.isNullOrEmpty()) emit(StreamEvent.TextDelta(content))
                emit(StreamEvent.Done("stop"))
                finish(true)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            finish(false)
            throw e
        } catch (e: Exception) {
            finish(false)
            emit(StreamEvent.Error(e.message ?: "upstream error", "upstream_error"))
        }
    }

    private fun finishReason(reason: String): String = when (reason) {
        "tool_calls", "function_call" -> "tool_use"
        "length" -> "length"
        else -> "stop"
    }

    private fun errorText(el: JsonElement): String = when (el) {
        is JsonObject -> (el["message"] as? JsonPrimitive)?.content ?: el.toString()
        else -> el.toString()
    }
}
