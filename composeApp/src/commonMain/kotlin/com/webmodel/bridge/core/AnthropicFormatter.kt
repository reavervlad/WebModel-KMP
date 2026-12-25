package com.webmodel.bridge.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Anthropic-compatible response formatting, ported 1:1 from
 * web-model-bridge `src/core/anthropic-formatter.ts`.
 * Each streaming function returns a complete SSE frame ("event: ...\ndata: ...\n\n").
 */
object AnthropicFormatter {

    fun formatNonStream(msgId: String, model: String, content: String): JsonObject =
        buildJsonObject {
            put("id", msgId)
            put("type", "message")
            put("role", "assistant")
            put("model", model)
            put("content", buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", content)
                })
            })
            put("stop_reason", "end_turn")
            put("stop_sequence", null as String?)
            put("usage", buildJsonObject {
                put("input_tokens", 0)
                put("output_tokens", 0)
            })
        }

    fun formatMessageStart(msgId: String, model: String): String {
        val data = buildJsonObject {
            put("type", "message_start")
            put("message", buildJsonObject {
                put("id", msgId)
                put("type", "message")
                put("role", "assistant")
                put("model", model)
                put("content", buildJsonArray { })
                put("stop_reason", null as String?)
                put("stop_sequence", null as String?)
                put("usage", buildJsonObject {
                    put("input_tokens", 0)
                    put("output_tokens", 0)
                })
            })
        }
        return "event: message_start\ndata: $data\n\n"
    }

    fun formatContentBlockStart(index: Int): String {
        val data = buildJsonObject {
            put("type", "content_block_start")
            put("index", index)
            put("content_block", buildJsonObject {
                put("type", "text")
                put("text", "")
            })
        }
        return "event: content_block_start\ndata: $data\n\n"
    }

    fun formatContentBlockDelta(index: Int, text: String): String {
        val data = buildJsonObject {
            put("type", "content_block_delta")
            put("index", index)
            put("delta", buildJsonObject {
                put("type", "text_delta")
                put("text", text)
            })
        }
        return "event: content_block_delta\ndata: $data\n\n"
    }

    fun formatContentBlockStop(index: Int): String {
        val data = buildJsonObject {
            put("type", "content_block_stop")
            put("index", index)
        }
        return "event: content_block_stop\ndata: $data\n\n"
    }

    fun formatMessageDelta(stopReason: String): String {
        val data = buildJsonObject {
            put("type", "message_delta")
            put("delta", buildJsonObject {
                put("stop_reason", stopReason)
                put("stop_sequence", null as String?)
            })
            put("usage", buildJsonObject {
                put("output_tokens", 0)
            })
        }
        return "event: message_delta\ndata: $data\n\n"
    }

    fun formatMessageStop(): String =
        "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n"

    fun formatPing(): String =
        "event: ping\ndata: {\"type\":\"ping\"}\n\n"

    fun streamEventToStopReason(event: StreamEvent): String? =
        if (event !is StreamEvent.Done) null
        else when (event.reason) {
            "stop" -> "end_turn"
            "length" -> "max_tokens"
            "tool_use" -> "tool_use"
            else -> "end_turn"
        }
}
