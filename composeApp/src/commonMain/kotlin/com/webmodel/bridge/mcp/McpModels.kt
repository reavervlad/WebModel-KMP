package com.webmodel.bridge.mcp

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One tool announced via tools/list. */
data class McpToolDef(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
)

/** Result of one tools/call invocation (MCP content array). */
data class McpToolResult(
    val content: List<JsonObject>,
    val isError: Boolean = false,
) {
    companion object {
        fun text(body: String, isError: Boolean = false) = McpToolResult(
            content = listOf(
                buildJsonObject {
                    put("type", "text")
                    put("text", body)
                },
            ),
            isError = isError,
        )

        @OptIn(ExperimentalEncodingApi::class)
        fun image(png: ByteArray) = McpToolResult(
            content = listOf(
                buildJsonObject {
                    put("type", "image")
                    put("data", Base64.Default.encode(png))
                    put("mimeType", "image/png")
                },
            ),
        )
    }
}

/** Helper to build JSON-Schema objects for tool inputs. */
internal fun objSchema(
    vararg properties: Pair<String, String>,
    required: List<String> = emptyList(),
): JsonObject = buildJsonObject {
    put("type", "object")
    put(
        "properties",
        buildJsonObject {
            for ((name, type) in properties) {
                put(name, buildJsonObject { put("type", type) })
            }
        },
    )
    if (required.isNotEmpty()) {
        put("required", kotlinx.serialization.json.JsonArray(required.map { kotlinx.serialization.json.JsonPrimitive(it) }))
    }
}
