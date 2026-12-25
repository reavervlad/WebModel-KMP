package com.webmodel.bridge.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Error taxonomy + HTTP error mapping, ported from web-model-bridge `src/core/errors.ts`.
 * Every bridge error maps to the same { status, body { error { message, type, code, param } } }
 * shape the original Node.js service returned.
 */
sealed class BridgeError(message: String) : Exception(message) {
    class AuthRequired(val providerId: String) :
        BridgeError("$providerId not authenticated. Open Dashboard to login.")

    class AuthExpired(val providerId: String) :
        BridgeError("$providerId authentication expired. Open Dashboard to re-login.")

    class InvalidModel(val modelId: String) :
        BridgeError("Invalid model: \"$modelId\". Format: {provider}/{model}")

    class ProviderDisabled(val providerId: String) :
        BridgeError("Provider \"$providerId\" is not enabled.")

    class InvalidBody(detail: String) :
        BridgeError("Invalid request body: $detail")

    class InvalidToken :
        BridgeError("Invalid or missing Bearer token.")

    class UpstreamRateLimit(val providerId: String) :
        BridgeError("$providerId rate limited by upstream.")

    class UpstreamBlocked(val providerId: String) :
        BridgeError("$providerId blocked by upstream (Cloudflare or similar).")

    class Timeout(val timeoutMs: Long) :
        BridgeError("Request timed out after ${timeoutMs}ms.")
}

/** HTTP status + JSON error body for a bridge error (mirrors errorToHttpResponse). */
data class HttpError(val status: Int, val body: JsonObject)

private fun errorBody(message: String, type: String, code: String): JsonObject = buildJsonObject {
    put("error", buildJsonObject {
        put("message", message)
        put("type", type)
        put("code", code)
        put("param", null as String?)
    })
}

fun errorToHttpResponse(err: Throwable): HttpError = when (err) {
    is BridgeError.AuthRequired -> HttpError(401, errorBody(err.message!!, "authentication_error", "auth_required"))
    is BridgeError.AuthExpired -> HttpError(401, errorBody(err.message!!, "authentication_error", "auth_expired"))
    is BridgeError.InvalidModel -> HttpError(400, errorBody(err.message!!, "invalid_request_error", "invalid_model"))
    is BridgeError.ProviderDisabled -> HttpError(404, errorBody(err.message!!, "not_found_error", "provider_disabled"))
    is BridgeError.InvalidBody -> HttpError(400, errorBody(err.message!!, "invalid_request_error", "invalid_body"))
    is BridgeError.InvalidToken -> HttpError(403, errorBody(err.message!!, "permission_error", "invalid_token"))
    is BridgeError.UpstreamRateLimit -> HttpError(429, errorBody(err.message!!, "rate_limit_error", "upstream_rate_limit"))
    is BridgeError.UpstreamBlocked -> HttpError(502, errorBody(err.message!!, "server_error", "upstream_blocked"))
    is BridgeError.Timeout -> HttpError(504, errorBody(err.message!!, "server_error", "timeout"))
    else -> HttpError(500, errorBody(err.message ?: "Unknown error", "server_error", "internal_error"))
}
