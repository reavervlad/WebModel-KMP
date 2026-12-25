package com.webmodel.bridge.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenAiFormatterTest {

    @Test
    fun firstChunkIncludesRole() {
        val chunk = OpenAiFormatter.formatStreamChunk(
            "wmb-1", "deepseek-web/deepseek-v4",
            StreamEvent.TextDelta("Hel"), isFirst = true, nowEpochSeconds = 100,
        ).jsonObject

        assertEquals("chat.completion.chunk", chunk["object"]!!.jsonPrimitive.content)
        assertEquals("deepseek-web/deepseek-v4", chunk["model"]!!.jsonPrimitive.content)
        val choice = chunk["choices"]!!.jsonArray[0].jsonObject
        val delta = choice["delta"]!!.jsonObject
        assertEquals("assistant", delta["role"]!!.jsonPrimitive.content)
        assertEquals("Hel", delta["content"]!!.jsonPrimitive.content)
        assertEquals(null, choice["finish_reason"]?.jsonPrimitive?.content?.let { it })
    }

    @Test
    fun subsequentChunksOmitRole() {
        val chunk = OpenAiFormatter.formatStreamChunk(
            "wmb-1", "m", StreamEvent.TextDelta("lo"), isFirst = false, nowEpochSeconds = 100,
        ).jsonObject
        val delta = chunk["choices"]!!.jsonArray[0].jsonObject["delta"]!!.jsonObject
        assertFalse(delta.containsKey("role"))
        assertEquals("lo", delta["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun doneReasonMapsToolUseToToolCalls() {
        val chunk = OpenAiFormatter.formatStreamChunk(
            "wmb-1", "m", StreamEvent.Done("tool_use"), isFirst = false, nowEpochSeconds = 100,
        ).jsonObject
        val choice = chunk["choices"]!!.jsonArray[0].jsonObject
        assertEquals("tool_calls", choice["finish_reason"]!!.jsonPrimitive.content)
        assertEquals(0, choice["delta"]!!.jsonObject.size)
    }

    @Test
    fun doneReasonStopsArePreserved() {
        val chunk = OpenAiFormatter.formatStreamChunk(
            "wmb-1", "m", StreamEvent.Done("stop"), isFirst = false, nowEpochSeconds = 1,
        ).jsonObject
        assertEquals(
            "stop",
            chunk["choices"]!!.jsonArray[0].jsonObject["finish_reason"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun nonStreamResponseShape() {
        val json = OpenAiFormatter.formatNonStreamResponse(
            "wmb-9", "glm-web/glm-5", "hello", nowEpochSeconds = 42,
        ).jsonObject

        assertEquals("chat.completion", json["object"]!!.jsonPrimitive.content)
        val choice = json["choices"]!!.jsonArray[0].jsonObject
        assertEquals("stop", choice["finish_reason"]!!.jsonPrimitive.content)
        val message = choice["message"]!!.jsonObject
        assertEquals("assistant", message["role"]!!.jsonPrimitive.content)
        assertEquals("hello", message["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun modelsResponseUsesProviderPrefix() {
        val models = listOf(
            CatalogModel("deepseek-web", "deepseek-v4", "DeepSeek V4", 128_000, 8_192),
        )
        val json = OpenAiFormatter.formatModelsResponse(models, nowEpochSeconds = 5).jsonObject

        assertEquals("list", json["object"]!!.jsonPrimitive.content)
        val entry = json["data"]!!.jsonArray[0].jsonObject
        assertEquals("deepseek-web/deepseek-v4", entry["id"]!!.jsonPrimitive.content)
        assertEquals("web-model-bridge", entry["owned_by"]!!.jsonPrimitive.content)
    }
}

class AnthropicFormatterTest {

    @Test
    fun messageStartFrame() {
        val frame = AnthropicFormatter.formatMessageStart("msg-1", "claude-web/claude-sonnet-4-6")
        assertTrue(frame.startsWith("event: message_start\ndata: "))
        assertTrue(frame.endsWith("\n\n"))
        val data = Json.parseToJsonElement(frame.removePrefix("event: message_start\ndata: ").trim())
            .jsonObject
        val message = data["message"]!!.jsonObject
        assertEquals("assistant", message["role"]!!.jsonPrimitive.content)
        assertEquals(0, message["content"]!!.jsonArray.size)
    }

    @Test
    fun contentBlockDeltaFrame() {
        val frame = AnthropicFormatter.formatContentBlockDelta(0, "hi")
        assertTrue(frame.startsWith("event: content_block_delta\ndata: "))
        val data = Json.parseToJsonElement(frame.removePrefix("event: content_block_delta\ndata: ").trim())
            .jsonObject
        assertEquals(0, data["index"]!!.jsonPrimitive.content.toInt())
        assertEquals("text_delta", data["delta"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("hi", data["delta"]!!.jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun messageStopFrameIsLiteral() {
        assertEquals(
            "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n",
            AnthropicFormatter.formatMessageStop(),
        )
    }

    @Test
    fun stopReasonMapping() {
        assertEquals("end_turn", AnthropicFormatter.streamEventToStopReason(StreamEvent.Done("stop")))
        assertEquals("max_tokens", AnthropicFormatter.streamEventToStopReason(StreamEvent.Done("length")))
        assertEquals("tool_use", AnthropicFormatter.streamEventToStopReason(StreamEvent.Done("tool_use")))
        assertEquals(null, AnthropicFormatter.streamEventToStopReason(StreamEvent.TextDelta("x")))
    }
}
