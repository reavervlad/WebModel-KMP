package com.webmodel.bridge.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * OpenAI-compatible response formatting, ported 1:1 from
 * web-model-bridge `src/core/openai-formatter.ts`.
 */
object OpenAiFormatter {

    fun formatStreamChunk(
        runId: String,
        modelId: String,
        event: StreamEvent,
        isFirst: Boolean,
        nowEpochSeconds: Long,
    ): JsonObject = buildJsonObject {
        put("id", runId)
        put("object", "chat.completion.chunk")
        put("created", nowEpochSeconds)
        put("model", modelId)
        put("choices", buildJsonArray {
            add(buildJsonObject {
                put("index", 0)
                val delta = buildJsonObject {
                    when (event) {
                        is StreamEvent.TextDelta -> {
                            if (isFirst) put("role", "assistant")
                            put("content", event.delta)
                        }
                        is StreamEvent.ThinkingDelta -> {
                            // The original forwards thinking as regular content.
                            if (isFirst) put("role", "assistant")
                            put("content", event.delta)
                        }
                        is StreamEvent.Done -> { /* empty delta */ }
                        else -> { /* empty delta (error events keep the original shape) */ }
                    }
                }
                put("delta", delta)
                put(
                    "finish_reason",
                    if (event is StreamEvent.Done) {
                        if (event.reason == "tool_use") "tool_calls" else event.reason
                    } else {
                        null as String?
                    },
                )
            })
        })
    }

    fun formatDoneChunk(): String = "[DONE]"

    fun formatNonStreamResponse(
        runId: String,
        modelId: String,
        content: String,
        nowEpochSeconds: Long,
    ): JsonObject = buildJsonObject {
        put("id", runId)
        put("object", "chat.completion")
        put("created", nowEpochSeconds)
        put("model", modelId)
        put("choices", buildJsonArray {
            add(buildJsonObject {
                put("index", 0)
                put("message", buildJsonObject {
                    put("role", "assistant")
                    put("content", content)
                })
                put("finish_reason", "stop")
            })
        })
        put("usage", buildJsonObject {
            put("prompt_tokens", 0)
            put("completion_tokens", 0)
            put("total_tokens", 0)
        })
    }

    fun formatModelsResponse(models: List<CatalogModel>, nowEpochSeconds: Long): JsonObject =
        buildJsonObject {
            put("object", "list")
            put("data", buildJsonArray {
                models.forEach { m ->
                    add(buildJsonObject {
                        put("id", "${m.providerId}/${m.id}")
                        put("object", "model")
                        put("created", nowEpochSeconds)
                        put("owned_by", "web-model-bridge")
                    })
                }
            })
        }
}
