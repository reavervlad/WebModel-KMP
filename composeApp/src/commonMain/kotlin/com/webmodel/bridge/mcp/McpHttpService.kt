package com.webmodel.bridge.mcp

import com.webmodel.bridge.app.AppInfo
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.server.HttpRequestHandler
import com.webmodel.bridge.server.RawHttpRequest
import com.webmodel.bridge.server.RawHttpResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * MCP (Model Context Protocol) endpoint over the streamable HTTP transport:
 *
 *   POST   /mcp   JSON-RPC 2.0 messages (initialize, tools/list, tools/call,
 *                 ping); notifications get 202, requests get a JSON response.
 *   GET    /mcp   405 (this server sends no server-initiated streams).
 *   DELETE /mcp   200 (stateless sessions: nothing to tear down).
 *
 * State is kept by the app itself (controller + browser engine), so each
 * POST is handled independently — every standard MCP client (Claude Code,
 * OpenClaw, inspector, raw curl) works against it.
 */
class McpHttpService(controller: BridgeController) : HttpRequestHandler {

    private val json = Json { ignoreUnknownKeys = true }
    private val registry = McpToolRegistry(controller)

    override suspend fun handle(request: RawHttpRequest): RawHttpResponse = when {
        request.path == "/mcp" && request.method == "POST" -> handlePost(request)
        request.path == "/mcp" && request.method == "DELETE" -> RawHttpResponse.full(200)
        request.path == "/mcp" && request.method == "GET" ->
            RawHttpResponse.full(405, headers = mapOf("Allow" to "POST, DELETE"))
        request.path == "/" || request.path == "/health" -> RawHttpResponse.json(
            200,
            "{\"name\":\"${AppInfo.name}-mcp\",\"version\":\"${AppInfo.version}\"}",
        )
        else -> RawHttpResponse.full(404)
    }

    private suspend fun handlePost(request: RawHttpRequest): RawHttpResponse {
        val body = request.body.decodeToString()
        val parsed: JsonElement = runCatching { json.parseToJsonElement(body) }.getOrElse {
            return respond(errorResponse(null, -32700, "Parse error: ${it.message ?: "invalid JSON"}"))
        }
        return when (parsed) {
            is JsonArray -> {
                if (parsed.isEmpty()) {
                    return respond(errorResponse(null, -32600, "Invalid Request: empty batch"))
                }
                val answers = parsed.mapNotNull { el ->
                    (el as? JsonObject)?.let { handleMessage(it) }
                }
                if (answers.isEmpty()) RawHttpResponse.full(202) else respond(JsonArray(answers))
            }
            is JsonObject -> handleMessage(parsed)?.let { respond(it) } ?: RawHttpResponse.full(202)
            else -> respond(errorResponse(null, -32600, "Invalid Request"))
        }
    }

    /**
     * Handle one JSON-RPC message. Returns the response object for requests,
     * or null for notifications (no response body at all).
     */
    private suspend fun handleMessage(msg: JsonObject): JsonObject? {
        val id: JsonElement? = msg["id"]
        val method = (msg["method"] as? JsonPrimitive)?.contentOrNull
        if (id == null) return null // notification (e.g. notifications/initialized)
        if (method == null) return errorResponse(id, -32600, "Invalid Request: missing method")

        return try {
            when (method) {
                "initialize" -> resultResponse(id, initializeResult(msg["params"] as? JsonObject))
                "ping" -> resultResponse(id, buildJsonObject { })
                "tools/list" -> resultResponse(
                    id,
                    buildJsonObject {
                        put(
                            "tools",
                            JsonArray(
                                registry.definitions().map { d ->
                                    buildJsonObject {
                                        put("name", d.name)
                                        put("description", d.description)
                                        put("inputSchema", d.inputSchema)
                                    }
                                },
                            ),
                        )
                    },
                )
                "tools/call" -> {
                    val params = msg["params"]?.jsonObject
                    val name = params?.get("name")?.jsonPrimitive?.contentOrNull
                        ?: return errorResponse(id, -32602, "Invalid params: missing tool name")
                    val args = (params["arguments"] as? JsonObject) ?: JsonObject(emptyMap())
                    val result = try {
                        registry.call(name, args)
                    } catch (err: Throwable) {
                        McpToolResult.text("tool failed: ${err.message ?: err::class.simpleName}", isError = true)
                    }
                    resultResponse(
                        id,
                        buildJsonObject {
                            put(
                                "content",
                                JsonArray(result.content.map { it as JsonElement }),
                            )
                            if (result.isError) put("isError", true)
                        },
                    )
                }
                "resources/list" -> resultResponse(id, buildJsonObject { put("resources", JsonArray(emptyList())) })
                "prompts/list" -> resultResponse(id, buildJsonObject { put("prompts", JsonArray(emptyList())) })
                else -> errorResponse(id, -32601, "Method not found: $method")
            }
        } catch (err: Throwable) {
            errorResponse(id, -32603, "Internal error: ${err.message ?: err::class.simpleName}")
        }
    }

    private fun initializeResult(params: JsonObject?): JsonObject {
        val requested = (params?.get("protocolVersion") as? JsonPrimitive)?.contentOrNull
        val negotiated = if (requested in SUPPORTED_PROTOCOLS) requested else LATEST_PROTOCOL
        return buildJsonObject {
            put("protocolVersion", negotiated)
            put(
                "capabilities",
                buildJsonObject {
                    put("tools", buildJsonObject { put("listChanged", false) })
                },
            )
            put(
                "serverInfo",
                buildJsonObject {
                    put("name", AppInfo.name)
                    put("version", AppInfo.version)
                },
            )
            put(
                "instructions",
                "Control the WebModel Bridge app and its automated browser. " +
                    "Typical flows: list_providers → browser_open(providerId) → browser_snapshot → " +
                    "browser_click/browser_type with the [eN] refs from the snapshot → browser_save_account. " +
                    "The browser is a persistent Chromium (Playwright), so logins survive restarts.",
            )
        }
    }

    // ── JSON-RPC plumbing ────────────────────────────────────────────────────

    private fun resultResponse(id: JsonElement, result: JsonObject): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    }

    private fun errorResponse(id: JsonElement?, code: Int, message: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        id?.let { put("id", it) }
        put(
            "error",
            buildJsonObject {
                put("code", code)
                put("message", message)
            },
        )
    }

    private fun respond(payload: JsonElement): RawHttpResponse =
        RawHttpResponse.json(200, payload.toString(), extraHeaders = mapOf("Cache-Control" to "no-store"))

    companion object {
        const val LATEST_PROTOCOL = "2025-06-18"
        val SUPPORTED_PROTOCOLS = listOf("2024-11-05", "2025-03-26", "2025-06-18")
    }
}
