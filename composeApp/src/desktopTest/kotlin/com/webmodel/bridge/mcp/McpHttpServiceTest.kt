package com.webmodel.bridge.mcp

import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.server.RawHttpRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * MCP round-trip tests against the real handler (no socket): initialize →
 * tools/list → tools/call, plus notifications, batches and HTTP edge cases.
 */
class McpHttpServiceTest {

    init {
        // Hermetic tests: redirect ~/.webmodel (state file + any engine paths)
        // to a throwaway home before the controller loads any state.
        System.setProperty("user.home", java.nio.file.Files.createTempDirectory("mcp-test").toFile().absolutePath)
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val controller = BridgeController(store = com.webmodel.bridge.store.BridgeStore("mcp-test-state.json"))
    private val service = McpHttpService(controller)

    private fun post(body: String): Int {
        val response = kotlinx.coroutines.runBlocking {
            service.handle(
                RawHttpRequest(
                    method = "POST",
                    path = "/mcp",
                    query = emptyMap(),
                    headers = emptyMap(),
                    body = body.encodeToByteArray(),
                ),
            )
        }
        return response.status
    }

    private suspend fun call(method: String, params: String = "{}", id: Int = 1): kotlinx.serialization.json.JsonObject {
        val response = service.handle(
            RawHttpRequest(
                method = "POST",
                path = "/mcp",
                query = emptyMap(),
                headers = emptyMap(),
                body = """{"jsonrpc":"2.0","id":$id,"method":"$method","params":$params}""".encodeToByteArray(),
            ),
        )
        assertEquals(200, response.status)
        return json.parseToJsonElement(response.body.decodeToString()).jsonObject
    }

    @Test
    fun `initialize returns server info and negotiated protocol`() = kotlinx.coroutines.runBlocking {
        val res = call("initialize", """{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"test"}}""")
        assertEquals("2.0", res["jsonrpc"]!!.jsonPrimitive.content)
        val result = res["result"]!!.jsonObject
        assertEquals("2025-06-18", result["protocolVersion"]!!.jsonPrimitive.content)
        assertEquals("webmodel-bridge", result["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertTrue(result["capabilities"]!!.jsonObject.containsKey("tools"))
    }

    @Test
    fun `initialize falls back to latest for unknown protocol`() = kotlinx.coroutines.runBlocking {
        val res = call("initialize", """{"protocolVersion":"1999-01-01"}""")
        assertEquals("2025-06-18", res["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content)
    }

    @Test
    fun `tools list exposes app and browser tools`() = kotlinx.coroutines.runBlocking {
        val res = call("tools/list")
        val tools = res["result"]!!.jsonObject["tools"]!!.jsonArray
        val names = tools.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertTrue(names.size >= 25, "expected >=25 tools, got ${names.size}")
        listOf(
            "app_status", "list_providers", "list_models", "update_settings",
            "browser_open", "browser_snapshot", "browser_click", "browser_type",
            "browser_save_account",
        ).forEach { tool ->
            assertTrue(tool in names, "missing tool $tool")
        }
        // every tool carries a JSON-Schema object
        tools.forEach { t ->
            val obj = t.jsonObject
            assertNotNull(obj["description"])
            assertEquals("object", obj["inputSchema"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun `tools call app_status returns version and server info`() = kotlinx.coroutines.runBlocking {
        val res = call("tools/call", """{"name":"app_status","arguments":{}}""")
        val result = res["result"]!!.jsonObject
        assertEquals(false, result.containsKey("isError"))
        val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue("webmodel-bridge v1.5.0" in text, text)
        assertTrue("Bridge server:" in text, text)
        assertTrue("MCP server:" in text, text)
    }

    @Test
    fun `tools call list_models returns catalog models`() = kotlinx.coroutines.runBlocking {
        val res = call("tools/call", """{"name":"list_models","arguments":{}}""")
        val text = res["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue("deepseek-web:" in text, text)
    }

    @Test
    fun `browser tools without an engine report a clear error`() = kotlinx.coroutines.runBlocking {
        val res = call("tools/call", """{"name":"browser_snapshot","arguments":{}}""")
        val result = res["result"]!!.jsonObject
        assertEquals(true, result["isError"]!!.jsonPrimitive.content.toBoolean())
        val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue("desktop app" in text, text)
    }

    @Test
    fun `unknown tool is an error result not a protocol error`() = kotlinx.coroutines.runBlocking {
        val res = call("tools/call", """{"name":"does_not_exist","arguments":{}}""")
        val result = res["result"]!!.jsonObject
        assertEquals(true, result["isError"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `notifications get 202 and no body`() {
        assertEquals(202, post("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
    }

    @Test
    fun `ping returns empty result`() = kotlinx.coroutines.runBlocking {
        val res = call("ping")
        assertEquals(0, res["result"]!!.jsonObject.size)
    }

    @Test
    fun `unknown method returns minus 32601`() = kotlinx.coroutines.runBlocking {
        val res = call("resources/subscribe")
        assertEquals(-32601, res["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `invalid json returns minus 32700`() = kotlinx.coroutines.runBlocking {
        val response = service.handle(
            RawHttpRequest("POST", "/mcp", emptyMap(), emptyMap(), "{not json".encodeToByteArray()),
        )
        assertEquals(200, response.status)
        val res = json.parseToJsonElement(response.body.decodeToString()).jsonObject
        assertEquals(-32700, res["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `batch of requests returns a batch of responses`() = kotlinx.coroutines.runBlocking {
        val response = service.handle(
            RawHttpRequest(
                "POST", "/mcp", emptyMap(), emptyMap(),
                """[
                    {"jsonrpc":"2.0","id":1,"method":"ping"},
                    {"jsonrpc":"2.0","id":2,"method":"tools/list"},
                    {"jsonrpc":"2.0","method":"notifications/initialized"}
                ]""".encodeToByteArray(),
            ),
        )
        assertEquals(200, response.status)
        val res = json.parseToJsonElement(response.body.decodeToString()).jsonArray
        assertEquals(2, res.size, "notifications must be excluded from the batch response")
    }

    @Test
    fun `get maps out of http semantics`() = kotlinx.coroutines.runBlocking {
        assertEquals(405, service.handle(RawHttpRequest("GET", "/mcp", emptyMap(), emptyMap(), ByteArray(0))).status)
        assertEquals(200, service.handle(RawHttpRequest("DELETE", "/mcp", emptyMap(), emptyMap(), ByteArray(0))).status)
        assertEquals(404, service.handle(RawHttpRequest("GET", "/nope", emptyMap(), emptyMap(), ByteArray(0))).status)
        val health = service.handle(RawHttpRequest("GET", "/health", emptyMap(), emptyMap(), ByteArray(0)))
        assertEquals(200, health.status)
        assertTrue(health.body.decodeToString().contains("webmodel-bridge-mcp"))
    }

    @Test
    fun `update_settings tool changes controller state`() = kotlinx.coroutines.runBlocking {
        val res = call("tools/call", """{"name":"update_settings","arguments":{"maxRetries":5,"mcpEnabled":false}}""")
        val text = res["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        val parsed = json.parseToJsonElement(text).jsonObject
        assertEquals(5, parsed["maxRetries"]!!.jsonPrimitive.content.toInt())
        assertEquals(false, parsed["mcpEnabled"]!!.jsonPrimitive.content.toBoolean())
        // restore
        controller.updateSettings { it.copy(maxRetries = 2, mcpEnabled = false) }
    }
}
