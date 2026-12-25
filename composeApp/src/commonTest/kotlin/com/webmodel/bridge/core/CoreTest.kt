package com.webmodel.bridge.core

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebPromptTest {

    @Test
    fun stripsTimestampPrefix() {
        val text = "A new session was started via /new\n[Mon 2026-04-06 21:46 GMT+8] 你好"
        assertEquals("你好", stripOpenClawMeta(text))
    }

    @Test
    fun keepsPlainTextUntouched() {
        assertEquals("plain message", stripOpenClawMeta("plain message"))
    }

    @Test
    fun boilerplateFallsBackToLastHumanLine() {
        val text = """
            A new session was started via /new
            Current time: 2026-04-06 21:46
            {"metadata": true}
            what is the bridge?
        """.trimIndent()
        assertEquals("what is the bridge?", stripOpenClawMeta(text))
    }

    @Test
    fun buildWebPromptDropsSystemAndKeepsLastExchange() {
        val messages = listOf(
            ChatMessage("system", "You are an agent framework..."),
            ChatMessage("user", "first question"),
            ChatMessage("assistant", "first answer"),
            ChatMessage("user", "[Mon 2026-04-06 21:46 GMT+8] second question"),
        )
        assertEquals("second question", buildWebPrompt(messages))
    }

    @Test
    fun buildWebPromptIgnoresToolMessages() {
        val messages = listOf(
            ChatMessage("tool", "{\"result\": 1}"),
            ChatMessage("user", "hello"),
        )
        assertEquals("hello", buildWebPrompt(messages))
    }

    @Test
    fun buildWebPromptEmptyWhenOnlySystem() {
        assertEquals("", buildWebPrompt(listOf(ChatMessage("system", "only system"))))
    }
}

class ProviderQueueTest {

    @Test
    fun serializesPerProvider() = runBlocking {
        val queue = ProviderQueue()
        val order = mutableListOf<Int>()

        coroutineScope {
            val first = async {
                queue.enqueue("p1") {
                    delay(50)
                    order += 1
                }
            }
            val second = async {
                queue.enqueue("p1") { order += 2 }
            }
            first.await()
            second.await()
        }

        assertEquals(listOf(1, 2), order)
        assertTrue(queue.pendingCount >= 1)
    }
}

class MetricsCollectorTest {

    @Test
    fun summaryMathMatchesOriginal() {
        val m = MetricsCollector(maxHistory = 3)
        m.record(RequestMetric(1, "deepseek-web", "deepseek-v4", 100, "success", null, "openai"))
        m.record(RequestMetric(2, "glm-web", "glm-5", 300, "error", "upstream_error", "anthropic"))
        m.record(RequestMetric(3, "deepseek-web", "deepseek-v4", 200, "success", null, "openai"))

        val s = m.getSummary()
        assertEquals(3, s.totalRequests)
        assertEquals(2.0 / 3.0, s.successRate)
        assertEquals((100 + 300 + 200) / 3, s.avgLatencyMs)

        val deepseek = s.byProvider["deepseek-web"]!!
        assertEquals(2, deepseek.count)
        assertEquals(1.0, deepseek.successRate)
        assertEquals(150, deepseek.avgLatencyMs)
    }

    @Test
    fun keepsOnlyMaxHistory() {
        val m = MetricsCollector(maxHistory = 2)
        repeat(10) { i -> m.record(RequestMetric(i.toLong(), "p", "m", i.toLong(), "success", null, "openai")) }
        assertEquals(2, m.getSummary().totalRequests)
        assertEquals(listOf(8L, 9L), m.getRecent(5).map { it.timestamp })
    }

    @Test
    fun emptySummary() {
        val s = MetricsCollector().getSummary()
        assertEquals(0, s.totalRequests)
        assertEquals(0.0, s.successRate)
        assertEquals(0, s.avgLatencyMs)
    }
}

class ErrorsTest {

    @Test
    fun invalidModelMapsTo400() {
        val res = errorToHttpResponse(BridgeError.InvalidModel("nope/model"))
        assertEquals(400, res.status)
        assertEquals("invalid_model", res.body["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
    }

    @Test
    fun authRequiredMapsTo401() {
        val res = errorToHttpResponse(BridgeError.AuthRequired("glm-web"))
        assertEquals(401, res.status)
        assertEquals("authentication_error", res.body["error"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun unknownFallsBackTo500() {
        val res = errorToHttpResponse(RuntimeException("boom"))
        assertEquals(500, res.status)
        assertEquals("internal_error", res.body["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
    }
}
