package com.webmodel.bridge.provider

import com.webmodel.bridge.core.ChatRequest
import com.webmodel.bridge.core.ModelInfo
import com.webmodel.bridge.core.ProviderInfo
import com.webmodel.bridge.core.StreamEvent
import com.webmodel.bridge.core.nowEpochMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random

// ── Venice web endpoints (outerface.venice.ai, ported from Chat2API-web PR #16) ──

private const val VENICE_CHAT_ENDPOINT = "https://outerface.venice.ai/api/inference/chat"
private const val VENICE_CLERK_SESSIONS = "https://clerk.venice.ai/v1/client/sessions"

/** Venice serves Clerk JWTs that live for roughly a minute. */
private const val JWT_REFRESH_BUFFER_SECONDS = 10L
private const val JWT_CACHE_SAFETY_SECONDS = 10L

private const val DEFAULT_VENICE_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/150.0.0.0 Safari/537.36"
private const val DEFAULT_VENICE_MIDDLEFACE_VERSION = "0.1.890"
private const val DEFAULT_VENICE_INTERFACE_VERSION = "interface@20260715.003824+7020d35"

/**
 * Fallback mapping for bridge-facing model names, ported from the Venice
 * adapter's `mapOpenAIModelToVenice` (Chat2API-web PR #16). Catalog models
 * already carry their `upstreamId`, so this only applies to free-form ids.
 */
private val veniceModelAliases: Map<String, String> = mapOf(
    "venice-uncensored" to "e2ee-llama-3.3-70b",
    "dolphin-2.9.2-qwen2-72b" to "e2ee-dolphin-2.9.2-qwen2-72b",
    "deepseek-r1" to "e2ee-deepseek-r1",
    "mistral-small-24b" to "e2ee-mistral-small-24b",
    "glm-5.2" to "e2ee-glm-5-2-p",
    "deepseek-v4-flash" to "e2ee-deepseek-v4-flash",
    "qwen3.6-35b-a3b-uncensored" to "e2ee-qwen3-6-35b-a3b-uncensored-p",
    "gpt-oss-120b" to "e2ee-gpt-oss-120b-p",
)

// ── JWT helpers (port of venice-refresh.ts claim parsing) ────────────────────────

@OptIn(ExperimentalEncodingApi::class)
internal object VeniceJwt {

    data class Claims(val sub: String, val sid: String, val exp: Long)

    /** Decode a JWT payload (no signature verification — session replay only). */
    fun decode(jwt: String): Claims? {
        val parts = jwt.split(".")
        if (parts.size != 3) return null
        val payloadJson = runCatching {
            decodeBase64Url(parts[1]).decodeToString()
        }.getOrNull() ?: return null
        val obj = runCatching { Json.parseToJsonElement(payloadJson).jsonObject }.getOrNull() ?: return null
        val exp = (obj["exp"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toLongOrNull() ?: 0L
        val sub = (obj["sub"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: ""
        val sid = (obj["sid"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: ""
        return Claims(sub = sub, sid = sid, exp = exp)
    }

    /** True when the JWT is unparsable, has no expiry, or expires within [bufferSeconds]. */
    fun isExpired(jwt: String, bufferSeconds: Long = JWT_REFRESH_BUFFER_SECONDS): Boolean {
        val claims = decode(jwt) ?: return true
        if (claims.exp <= 0) return true
        return claims.exp < nowEpochMs() / 1000 + bufferSeconds
    }

    private fun decodeBase64Url(value: String): ByteArray {
        val normalized = value.replace('-', '+').replace('_', '/')
        val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
        return Base64.Default.decode(padded)
    }
}

/**
 * Venice Clerk JWT refresh with an in-memory cache and a per-account mutex,
 * ported from Chat2API-web `backend/providers/venice-refresh.ts`.
 *
 * POST https://clerk.venice.ai/v1/client/sessions/{sid}/tokens
 *   body: organization_id=&token={expired_jwt}   (form-urlencoded)
 *   → { "object": "token", "jwt": "<fresh_jwt>" }
 */
internal class VeniceTokenManager {

    private data class CacheEntry(val jwt: String, val validUntilMs: Long)

    private val cache = HashMap<String, CacheEntry>()
    private val guards = HashMap<String, Mutex>()

    /**
     * Return a cached JWT still inside its safety window, or refresh the
     * [expiredJwt] for [accountKey] via the Clerk token endpoint. Concurrent
     * callers for the same account share one refresh (mutex, like the TS
     * module's in-flight promise map).
     */
    suspend fun refresh(
        accountKey: String,
        expiredJwt: String,
        cookies: String,
        http: UpstreamHttpClient,
    ): String? {
        cachedJwt(accountKey)?.let { return it }
        val guard = guards.getOrPut(accountKey) { Mutex() }
        return guard.withLock {
            cachedJwt(accountKey)?.let { return@withLock it }
            doRefresh(expiredJwt, cookies, http)?.also { fresh ->
                val exp = VeniceJwt.decode(fresh)?.exp ?: 0L
                if (exp > 0) {
                    cache[accountKey] = CacheEntry(fresh, (exp - JWT_CACHE_SAFETY_SECONDS) * 1000)
                }
            }
        }
    }

    /** Drop the cached JWT (e.g. after a failed refresh) so the next one retries. */
    fun invalidate(accountKey: String) {
        cache.remove(accountKey)
    }

    private fun cachedJwt(accountKey: String): String? =
        cache[accountKey]?.takeIf { nowEpochMs() < it.validUntilMs }?.jwt

    private suspend fun doRefresh(
        expiredJwt: String,
        cookies: String,
        http: UpstreamHttpClient,
    ): String? {
        val sid = VeniceJwt.decode(expiredJwt)?.sid?.takeIf { it.isNotBlank() } ?: return null
        val url = "$VENICE_CLERK_SESSIONS/$sid/tokens" +
            "?__clerk_api_version=2026-05-12&_clerk_js_version=6.25.3"
        val headers = buildMap {
            put("Accept", "*/*")
            put("Content-Type", "application/x-www-form-urlencoded")
            put("Cache-Control", "no-cache")
            put("Pragma", "no-cache")
            put("Origin", "https://venice.ai")
            put("Referer", "https://venice.ai/")
            put("User-Agent", DEFAULT_VENICE_UA)
            if (cookies.isNotBlank()) put("Cookie", cookies)
        }
        val res = http.postJson(
            url,
            headers,
            "organization_id=&token=${formUrlEncode(expiredJwt)}",
            readTimeoutMs = 30_000,
        )
        if (res.status !in 200..299) return null
        val json = runCatching { Json.parseToJsonElement(res.body).jsonObject }.getOrNull() ?: return null
        val fresh = (json["jwt"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: return null
        // Clerk returns an opaque non-JWT token when the session itself died.
        if (fresh.split(".").size != 3) return null
        return fresh
    }
}

/** Percent-encode a value for an application/x-www-form-urlencoded body. */
internal fun formUrlEncode(value: String): String {
    val hex = "0123456789ABCDEF"
    return buildString {
        for (byte in value.encodeToByteArray()) {
            val b = byte.toInt() and 0xFF
            if (b in 'A'.code..'Z'.code || b in 'a'.code..'z'.code || b in '0'.code..'9'.code ||
                b == '-'.code || b == '.'.code || b == '_'.code || b == '~'.code
            ) {
                append(b.toChar())
            } else {
                append('%').append(hex[(b shr 4) and 0xF]).append(hex[b and 0xF])
            }
        }
    }
}

/**
 * Parser for Venice's NDJSON chat stream (`kind: meta|content` events),
 * ported from VeniceStreamHandler.processChunk (Chat2API-web PR #16). Venice
 * sometimes prefixes lines like SSE (`data: `) — both shapes are accepted.
 */
internal class VeniceNdjsonParser {

    /** Latest ids advertised by the meta event (useful for diagnostics). */
    var servingModelId: String = ""
        private set
    var completionId: String = ""
        private set

    /** Parse one streamed line into a bridge event, or null when not relevant. */
    fun processLine(line: String): StreamEvent? {
        var data = line.trim()
        if (data.isEmpty()) return null
        if (data.startsWith("data:")) data = data.removePrefix("data:").trim()
        if (data.isEmpty() || data == "[DONE]" || data.startsWith(":") || data.startsWith("event:")) {
            return null
        }
        val json = runCatching { Json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null

        // Top-level error payloads surface upstream failures (timeouts, bans).
        json["error"]?.let { err -> return StreamEvent.Error(errorText(err), "upstream_error") }

        return when ((json["kind"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content) {
            "meta" -> {
                (json["servingModelId"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
                    ?.takeIf { it.isNotBlank() }?.let { servingModelId = it }
                (json["completion_id"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
                    ?.takeIf { it.isNotBlank() }?.let { completionId = it }
                null
            }
            "content" -> {
                val reasoning = stringField(json, "reasoning_content")
                val content = stringField(json, "content")
                when {
                    !reasoning.isNullOrEmpty() -> StreamEvent.ThinkingDelta(reasoning)
                    !content.isNullOrEmpty() -> StreamEvent.TextDelta(content)
                    else -> null
                }
            }
            else -> null
        }
    }

    private fun stringField(json: JsonObject, key: String): String? =
        (json[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it.isNotEmpty() }

    private fun errorText(el: JsonElement): String = when (el) {
        is JsonObject -> (el["message"] as? JsonPrimitive)?.content ?: el.toString()
        else -> el.toString()
    }
}

/**
 * Venice AI web provider — the KMP port of Chat2API-web's Venice integration
 * (PR #16: "feat(provider): add support for Venice AI").
 *
 * Replays a captured Venice web session against the `outerface.venice.ai`
 * internal inference API and translates it into the bridge's unified
 * [StreamEvent] flow:
 *  - OpenAI-style requests are transformed to Venice's internal format
 *    (prompt array + systemPrompt + e2ee modelId + x-venice-* headers).
 *  - Clerk JWTs expire after ~60 s, so an expired token is refreshed through
 *    the Clerk session endpoint ([VeniceTokenManager]) before every request;
 *    fresh JWTs are handed back to the controller for persistence.
 *  - The NDJSON response stream (`kind: meta/content`) is mapped to
 *    [StreamEvent.TextDelta] / [StreamEvent.ThinkingDelta].
 *
 * Accounts hold the session: `credentials["jwt"]` (or the primary credential)
 * carries the Clerk JWT captured from the Authorization header, and the
 * account cookies replay the Venice web session.
 */
class VeniceProvider(
    val config: ProviderConfig,
    private val http: UpstreamHttpClient,
    private val accountManager: AccountManager? = null,
    /** Called when an account's session is rejected (401/403 upstream). */
    private val onAccountExpired: ((providerId: String, accountId: String) -> Unit)? = null,
    /** Called after a successful Clerk refresh so the new JWT can be persisted. */
    private val onJwtRefreshed: ((providerId: String, accountId: String, jwt: String) -> Unit)? = null,
) : BridgeProvider {

    /** Single-flight JWT refresher shared by all requests of this provider. */
    private val tokenManager = VeniceTokenManager()
    override val info: ProviderInfo = ProviderInfo(
        id = config.id,
        name = config.name,
        website = "https://venice.ai",
        loginUrl = "https://venice.ai",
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
                    "${config.id} not configured. Capture a Venice session (JWT + cookies) or add one manually.",
                    "auth_required",
                ),
            )
            return@flow
        }

        // Same account scheduling contract as UpstreamProvider: the router
        // re-invokes chat() on each retry, which rotates to the next account.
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

        fun credential(key: String): String? =
            account?.credentials?.get(key)?.takeIf { it.isNotBlank() }

        var jwt = credential("jwt")
            ?: credential("token")
            ?: account?.bearerToken?.takeIf { it.isNotBlank() }
            ?: config.apiKey.takeIf { it.isNotBlank() }
        if (jwt == null) {
            finish(false)
            emit(
                StreamEvent.Error(
                    "venice-web requires a session JWT. Paste the token from the browser " +
                        "DevTools Authorization header as the account token.",
                    "auth_required",
                ),
            )
            return@flow
        }

        // PRE-REQUEST JWT REFRESH — Clerk JWTs expire in ~60 s, so refresh
        // before every request when the token is expired or about to be.
        if (VeniceJwt.isExpired(jwt)) {
            val fresh = tokenManager.refresh(
                account?.id ?: config.id,
                jwt,
                account?.cookieHeader.orEmpty(),
                http,
            )
            if (fresh != null) {
                jwt = fresh
                if (account != null) {
                    onJwtRefreshed?.invoke(config.id, account.id, fresh)
                }
            } else {
                // Refresh failure is not fatal here: the chat call surfaces
                // the upstream 401 and the account rotation handles recovery.
                tokenManager.invalidate(account?.id ?: config.id)
            }
        }

        val headers = buildMap {
            put("Accept", "text/event-stream")
            put("Content-Type", "application/json")
            put("Authorization", "Bearer $jwt")
            put("Cache-Control", "no-cache")
            put("Pragma", "no-cache")
            put("Origin", "https://venice.ai")
            put("Referer", "https://venice.ai/")
            put("Sec-Ch-Ua", "\"Not;A=Brand\";v=\"8\", \"Chromium\";v=\"150\", \"Google Chrome\";v=\"150\"")
            put("Sec-Ch-Ua-Mobile", "?0")
            put("Sec-Ch-Ua-Platform", "\"Linux\"")
            put("Sec-Fetch-Dest", "empty")
            put("Sec-Fetch-Mode", "cors")
            put("Sec-Fetch-Site", "same-site")
            put("User-Agent", account?.userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_VENICE_UA)
            if (account != null && account.cookieHeader.isNotBlank()) {
                put("Cookie", account.cookieHeader)
            }
            put("x-venice-distinct-id", credential("distinctId") ?: stableDistinctId(account?.id ?: config.id))
            put("x-venice-locale", credential("locale") ?: "en")
            put("x-venice-middleface-version", credential("middlefaceVersion") ?: DEFAULT_VENICE_MIDDLEFACE_VERSION)
            put("x-venice-request-timestamp-ms", nowEpochMs().toString())
            put("x-venice-version", credential("version") ?: DEFAULT_VENICE_INTERFACE_VERSION)
        }

        val modelId = resolveVeniceModelId(req.model)
        val userId = VeniceJwt.decode(jwt)?.sub?.takeIf { it.isNotBlank() }
            ?: stableDistinctId(account?.id ?: config.id)
        val payload = buildVeniceRequest(req, modelId, userId)

        try {
            val parser = VeniceNdjsonParser()
            val collected = StringBuilder()
            var hadError = false
            var expiredHit = false

            // Venice answers with NDJSON regardless of the Accept header, so
            // streaming and non-streaming reads share this line pump.
            http.sseLines(VENICE_CHAT_ENDPOINT, headers, payload.toString()).collect { line ->
                val event = parser.processLine(line) ?: return@collect
                when (event) {
                    is StreamEvent.Error -> {
                        if (!hadError) emit(event)
                        hadError = true
                        expiredHit = event.message.contains("HTTP 401") || event.message.contains("HTTP 403")
                    }
                    is StreamEvent.ThinkingDelta -> if (req.stream) emit(event)
                    is StreamEvent.TextDelta -> {
                        if (req.stream) {
                            emit(event)
                        } else {
                            collected.append(event.delta)
                        }
                    }
                    else -> {}
                }
            }

            if (hadError) {
                finish(false, expired = expiredHit)
                return@flow
            }
            if (!req.stream && collected.isNotEmpty()) {
                emit(StreamEvent.TextDelta(collected.toString()))
            }
            emit(StreamEvent.Done("stop"))
            finish(true)
        } catch (e: CancellationException) {
            finish(false)
            throw e
        } catch (e: Exception) {
            finish(false)
            emit(StreamEvent.Error(e.message ?: "venice upstream error", "upstream_error"))
        }
    }

    /**
     * Resolve the bridge-facing model to a Venice internal `modelId`:
     * catalog `upstreamId` first, then the alias table, then the raw id
     * (raw `e2ee-*` ids pass through unchanged, like the TS adapter).
     */
    private fun resolveVeniceModelId(model: String): String {
        val upstream = config.models.firstOrNull { it.id == model }?.upstreamId
        if (!upstream.isNullOrBlank() && upstream != model) return upstream
        if (upstream == model) return model
        return veniceModelAliases[model] ?: upstream?.takeIf { it.isNotBlank() } ?: model
    }

    companion object {
        const val PROVIDER_ID = "venice-web"

        /** Venice configs route to [VeniceProvider], everything else stays upstream. */
        fun isVeniceConfig(config: ProviderConfig): Boolean =
            config.id == PROVIDER_ID || config.baseUrl.contains("venice.ai")
    }
}

// ── Venice request shaping (port of buildVeniceRequest) ──────────────────────────

/**
 * Build the internal chat payload Venice's web interface sends to
 * outerface.venice.ai: system messages collapse into `systemPrompt`,
 * user/assistant turns into the `prompt` array, and the session
 * characteristics (userId, requestId, web flags) ride along.
 */
private fun buildVeniceRequest(req: ChatRequest, modelId: String, userId: String): JsonObject =
    buildJsonObject {
        put("clientProcessingTime", 2)
        put("conversationType", "text")
        put("enableLargeContextChat", true)
        put("enableStructuredSystemPrompt", true)
        put("includeVeniceSystemPrompt", true)
        put("isCharacter", false)
        put("modelId", modelId)
        put("prompt", buildJsonArray {
            req.messages.forEach { message ->
                if (message.role == "user" || message.role == "assistant") {
                    add(
                        buildJsonObject {
                            put("role", message.role)
                            put("content", message.content)
                        },
                    )
                }
            }
        })
        put("reasoning", false)
        put("requestId", generateRequestId())
        put("simpleMode", false)
        put("systemPrompt", req.messages.filter { it.role == "system" }.joinToString("\n") { it.content })
        put("temperature", 0.6)
        put("topP", 0.95)
        put("userId", userId)
        put("webEnabled", true)
        put("webScrapeEnabled", false)
        put("xSearchEnabled", false)
    }

/** Venice request ids look like "XGzEx8f" — 8 random alphanumeric chars. */
private fun generateRequestId(): String {
    val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    return (1..8).map { chars[Random.nextInt(chars.length)] }.joinToString("")
}

/**
 * Deterministic UUID-shaped analytics id for accounts without a captured
 * `distinctId`. PostHog accepts any string; a stable per-account value keeps
 * sessions consistent across requests and restarts.
 */
private fun stableDistinctId(seed: String): String {
    var state = (seed.hashCode().toLong() and 0xFFFFFFFFL) xor 0x9E3779B9L
    fun next(): Long {
        state = state * 6364136223846793005L + 1442695040888963407L
        return state ushr 16
    }
    val a = next() and 0xFFFFFFFFL
    val b = next() and 0xFFFFL
    val c = (next() and 0x0FFFL) or 0x4000L // version 4 nibble
    val d = (next() and 0x3FFFL) or 0x8000L // variant nibbles
    val e = next() and 0xFFFFFFFFFFFFL
    fun hex(value: Long, digits: Int): String {
        val chars = "0123456789abcdef"
        var v = value
        val out = CharArray(digits)
        for (i in digits - 1 downTo 0) {
            out[i] = chars[(v and 0xF).toInt()]
            v = v shr 4
        }
        return String(out)
    }
    return "${hex(a, 8)}-${hex(b, 4)}-${hex(c, 4)}-${hex(d, 4)}-${hex(e, 12)}"
}
