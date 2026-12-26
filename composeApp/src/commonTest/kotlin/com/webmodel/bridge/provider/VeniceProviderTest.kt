package com.webmodel.bridge.provider

import com.webmodel.bridge.core.ChatMessage
import com.webmodel.bridge.core.ChatRequest
import com.webmodel.bridge.core.StreamEvent
import com.webmodel.bridge.core.nowEpochMs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalEncodingApi::class)
private fun base64Url(value: String): String = Base64.UrlSafe.encode(value.encodeToByteArray())

/** Build a Venice-shaped Clerk JWT without signature validation. */
private fun fakeJwt(
    sub: String = "user_venice",
    sid: String = "sess_123",
    expiresIn: Long = 3600,
): String {
    val header = base64Url("""{"alg":"RS256","typ":"JWT"}""")
    val payload = base64Url("""{"sub":"$sub","sid":"$sid","exp":${nowEpochMs() / 1000 + expiresIn}}""")
    return "$header.$payload.sig"
}

/**
 * HTTP fake that mimics the two Venice surfaces: the Clerk token refresh
 * endpoint (POST, JSON response) and the outerface NDJSON chat stream.
 */
private class VeniceFakeHttp(
    private val chatLines: List<String> = emptyList(),
    private val refreshedJwt: String? = null,
    private val refreshStatus: Int = 200,
) : UpstreamHttpClient {
    val chatBodies = mutableListOf<String>()
    val chatHeaders = mutableListOf<Map<String, String>>()
    val refreshUrls = mutableListOf<String>()
    val refreshBodies = mutableListOf<String>()
    val refreshHeaders = mutableListOf<Map<String, String>>()

    override suspend fun postJson(
        url: String,
        headers: Map<String, String>,
        body: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): UpstreamResponse {
        if (url.contains("clerk.venice.ai")) {
            refreshUrls.add(url)
            refreshBodies.add(body)
            refreshHeaders.add(headers)
            val jwt = refreshedJwt ?: ""
            return UpstreamResponse(refreshStatus, """{"object":"token","jwt":"$jwt"}""")
        }
        return UpstreamResponse(200, "")
    }

    override fun sseLines(
        url: String,
        headers: Map<String, String>,
        body: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): Flow<String> = flow {
        chatBodies.add(body)
        chatHeaders.add(headers)
        chatLines.forEach { emit(it) }
    }
}

private fun veniceConfig(jwt: String): ProviderConfig = ProviderConfig(
    id = "venice-web",
    name = "Venice AI Web",
    baseUrl = "https://venice.ai",
    models = listOf(UpstreamModel("glm-5.2", "GLM 5.2", upstreamId = "e2ee-glm-5-2-p")),
    accounts = listOf(
        WebAccount(
            id = "acc-1",
            credentials = mapOf("jwt" to jwt),
            cookies = mapOf("session" to "abc"),
        ),
    ),
)

class VeniceProviderTest {

    @Test
    fun buildsVenicePayloadFromChatRequest() = kotlinx.coroutines.runBlocking {
        val jwt = fakeJwt()
        val http = VeniceFakeHttp()
        val provider = VeniceProvider(veniceConfig(jwt), http, accountManager = AccountManager())

        provider.chat(
            ChatRequest(
                "glm-5.2",
                listOf(
                    ChatMessage("system", "be brief"),
                    ChatMessage("user", "hi"),
                ),
                stream = true,
            ),
        ).toList()

        val body = Json.parseToJsonElement(http.chatBodies.single()).jsonObject
        assertEquals("e2ee-glm-5-2-p", body["modelId"]!!.jsonPrimitive.content)
        assertEquals("be brief", body["systemPrompt"]!!.jsonPrimitive.content)
        assertEquals("user_venice", body["userId"]!!.jsonPrimitive.content)
        assertEquals(1, body["prompt"]!!.jsonArray.size)
        assertEquals(
            "hi",
            body["prompt"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content,
        )
        assertEquals(8, body["requestId"]!!.jsonPrimitive.content.length)
        assertEquals(0.6, body["temperature"]!!.jsonPrimitive.content.toDouble())
        assertEquals(true, body["webEnabled"]!!.jsonPrimitive.content.toBooleanStrict())

        val headers = http.chatHeaders.single()
        assertEquals("Bearer $jwt", headers["Authorization"])
        assertEquals("session=abc", headers["Cookie"])
        assertEquals("https://venice.ai", headers["Origin"])
        assertTrue(headers["x-venice-distinct-id"]!!.isNotBlank())
        assertTrue(headers.containsKey("x-venice-request-timestamp-ms"))
        Unit
    }

    @Test
    fun streamsNdjsonMetaAndContentEvents() = kotlinx.coroutines.runBlocking {
        val http = VeniceFakeHttp(
            chatLines = listOf(
                """{"kind":"meta","servingModelId":"e2ee-glm-5-2-p","completion_id":"c1"}""",
                """{"kind":"content","reasoning_content":"thinking..."}""",
                """{"kind":"content","content":"Hel"}""",
                "not json junk",
                """data: {"kind":"content","content":"lo"}""",
            ),
        )
        val provider = VeniceProvider(veniceConfig(fakeJwt()), http, accountManager = AccountManager())

        val events = provider.chat(
            ChatRequest("glm-5.2", listOf(ChatMessage("user", "hi")), stream = true),
        ).toList()

        assertEquals(
            listOf(
                StreamEvent.ThinkingDelta("thinking..."),
                StreamEvent.TextDelta("Hel"),
                StreamEvent.TextDelta("lo"),
                StreamEvent.Done("stop"),
            ),
            events,
        )
    }

    @Test
    fun refreshesExpiredJwtViaClerkBeforeChat() = kotlinx.coroutines.runBlocking {
        val expired = fakeJwt(expiresIn = 5)
        val fresh = fakeJwt(sub = "user_refreshed", expiresIn = 3600)
        val http = VeniceFakeHttp(refreshedJwt = fresh)
        var persistedJwt: String? = null
        val provider = VeniceProvider(
            veniceConfig(expired),
            http,
            accountManager = AccountManager(),
            onJwtRefreshed = { _, _, jwt -> persistedJwt = jwt },
        )

        val events = provider.chat(
            ChatRequest("glm-5.2", listOf(ChatMessage("user", "hi")), stream = true),
        ).toList()

        assertTrue(events.contains(StreamEvent.Done("stop")))
        assertEquals(1, http.refreshUrls.size)
        assertTrue(http.refreshUrls.single().contains("/sess_123/tokens"))
        assertTrue(http.refreshUrls.single().contains("__clerk_api_version=2026-05-12"))
        assertTrue(http.refreshBodies.single().startsWith("organization_id=&token=eyJ"))
        assertEquals(
            "application/x-www-form-urlencoded",
            http.refreshHeaders.single()["Content-Type"],
        )
        // The chat call uses the refreshed token, and the controller is told
        // to persist it so future requests start from the fresh session.
        assertEquals("Bearer $fresh", http.chatHeaders.single()["Authorization"])
        assertEquals(fresh, persistedJwt)
        Unit
    }

    @Test
    fun validJwtSkipsRefresh() = kotlinx.coroutines.runBlocking {
        val http = VeniceFakeHttp(
            chatLines = listOf("""{"kind":"content","content":"ok"}"""),
        )
        val provider = VeniceProvider(veniceConfig(fakeJwt()), http, accountManager = AccountManager())

        provider.chat(
            ChatRequest("glm-5.2", listOf(ChatMessage("user", "hi")), stream = true),
        ).toList()

        assertEquals(0, http.refreshUrls.size)
        Unit
    }

    @Test
    fun nonStreamAccumulatesContent() = kotlinx.coroutines.runBlocking {
        val http = VeniceFakeHttp(
            chatLines = listOf(
                """{"kind":"content","content":"Hel"}""",
                """{"kind":"content","content":"lo"}""",
            ),
        )
        val provider = VeniceProvider(veniceConfig(fakeJwt()), http, accountManager = AccountManager())

        val events = provider.chat(
            ChatRequest("glm-5.2", listOf(ChatMessage("user", "hi")), stream = false),
        ).toList()

        assertEquals(
            listOf(StreamEvent.TextDelta("Hello"), StreamEvent.Done("stop")),
            events,
        )
    }

    @Test
    fun upstreamErrorSurfacesAndFlagsExpired() = kotlinx.coroutines.runBlocking {
        var expiredPair: Pair<String, String>? = null
        // The chat stream answers with a top-level 401 error payload.
        val failing = VeniceFakeHttp(chatLines = listOf("""data: {"error":{"message":"HTTP 401: Unauthorized"}}"""))
        val provider = VeniceProvider(
            veniceConfig(fakeJwt()),
            failing,
            accountManager = AccountManager(),
            onAccountExpired = { providerId, accountId -> expiredPair = providerId to accountId },
        )

        val events = provider.chat(
            ChatRequest("glm-5.2", listOf(ChatMessage("user", "hi")), stream = true),
        ).toList()

        assertEquals(1, events.size)
        val err = events[0] as StreamEvent.Error
        assertEquals("upstream_error", err.code)
        assertEquals("venice-web" to "acc-1", expiredPair)
        Unit
    }

    @Test
    fun aliasFallbackMapsOpenAiStyleModelNames() = kotlinx.coroutines.runBlocking {
        val http = VeniceFakeHttp()
        val provider = VeniceProvider(veniceConfig(fakeJwt()), http, accountManager = AccountManager())

        provider.chat(
            ChatRequest("venice-uncensored", listOf(ChatMessage("user", "hi")), stream = true),
        ).toList()

        val body = Json.parseToJsonElement(http.chatBodies.single()).jsonObject
        assertEquals("e2ee-llama-3.3-70b", body["modelId"]!!.jsonPrimitive.content)
        Unit
    }

    @Test
    fun unconfiguredProviderEmitsAuthError() = kotlinx.coroutines.runBlocking {
        val provider = VeniceProvider(
            ProviderConfig(id = "venice-web", name = "Venice AI Web"),
            VeniceFakeHttp(),
        )
        val events = provider.chat(
            ChatRequest("glm-5.2", listOf(ChatMessage("user", "hi")), stream = true),
        ).toList()

        assertEquals(1, events.size)
        assertTrue(events[0] is StreamEvent.Error)
        assertEquals("auth_required", (events[0] as StreamEvent.Error).code)
        Unit
    }

    @Test
    fun jwtHelpersDetectExpiryAndSessions() {
        assertTrue(VeniceJwt.isExpired(fakeJwt(expiresIn = -60)))
        assertTrue(VeniceJwt.isExpired(fakeJwt(expiresIn = 5))) // inside the 10 s buffer
        assertTrue(!VeniceJwt.isExpired(fakeJwt(expiresIn = 3600)))
        assertTrue(VeniceJwt.isExpired("not-a-jwt"))

        val claims = VeniceJwt.decode(fakeJwt(sub = "u1", sid = "s9", expiresIn = 60))!!
        assertEquals("u1", claims.sub)
        assertEquals("s9", claims.sid)
        assertNull(VeniceJwt.decode("a.b"))
        Unit
    }
}
