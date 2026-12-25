package com.webmodel.bridge.provider

import com.webmodel.bridge.browser.CaptureSession
import com.webmodel.bridge.core.ChatMessage
import com.webmodel.bridge.core.ChatRequest
import com.webmodel.bridge.core.StreamEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// ── Test doubles ───────────────────────────────────────────────────────────

private class RecordingUpstream(
    var status: Int = 200,
    var body: String = """{"choices":[{"message":{"content":"ok"}}]}""",
) : UpstreamHttpClient {
    val calls = mutableListOf<Pair<String, Map<String, String>>>()

    override suspend fun postJson(
        url: String,
        headers: Map<String, String>,
        body: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): UpstreamResponse {
        calls += url to headers
        return UpstreamResponse(status, body)
    }

    override fun sseLines(
        url: String,
        headers: Map<String, String>,
        body: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): Flow<String> = kotlinx.coroutines.flow.flowOf()
}

private fun account(
    id: String,
    token: String = "tok-$id-0123456789abcdef",
    cookies: Map<String, String> = emptyMap(),
    status: AccountStatus = AccountStatus.ACTIVE,
    requestCount: Long = 0,
): WebAccount = WebAccount(
    id = id,
    label = id,
    credentials = if (token.isBlank()) emptyMap() else mapOf("token" to token),
    cookies = cookies,
    userAgent = "UA-$id",
    status = status,
    createdAt = 1L,
    requestCount = requestCount,
)

// ── AccountManager (load balancer) ──────────────────────────────────────────

class AccountManagerTest {

    private fun provider(
        accounts: List<WebAccount>,
        strategy: AccountStrategy = AccountStrategy.ROUND_ROBIN,
        maxConcurrency: Int = 1,
        dailyLimit: Long = 0,
    ) = ProviderConfig(
        id = "p", name = "P", baseUrl = "http://x/v1", models = listOf(UpstreamModel("m")),
        accounts = accounts, strategy = strategy,
        maxConcurrency = maxConcurrency, dailyLimitPerAccount = dailyLimit,
    )

    @Test
    fun roundRobinRotates() {
        val m = AccountManager()
        val p = provider(listOf(account("a"), account("b"), account("c")))
        val picks = (1..6).mapNotNull { m.selectAccount(p)?.account?.id }
        assertEquals(listOf("a", "b", "c", "a", "b", "c"), picks)
    }

    @Test
    fun roundRobinSkipsDisabledAndExpired() {
        val m = AccountManager()
        val p = provider(
            listOf(
                account("a"),
                account("b", status = AccountStatus.DISABLED),
                account("c", status = AccountStatus.EXPIRED),
            ),
        )
        val picks = (1..3).mapNotNull { m.selectAccount(p)?.account?.id }
        assertEquals(listOf("a", "a", "a"), picks)
    }

    @Test
    fun leastUsedPicksLowestRequestCount() {
        val m = AccountManager()
        val p = provider(
            listOf(account("busy", requestCount = 42), account("idle", requestCount = 1)),
            strategy = AccountStrategy.LEAST_USED,
        )
        assertEquals("idle", m.selectAccount(p)?.account?.id)
    }

    @Test
    fun failedAccountsAreExcludedUntilThreshold() {
        val m = AccountManager()
        val p = provider(listOf(account("a"), account("b")))

        // 1 failure: still selectable (Chat2API threshold is 3)
        m.markFailed("a")
        assertEquals("a", m.selectAccount(p)?.account?.id)

        // 3 failures: skipped
        m.markFailed("a")
        m.markFailed("a")
        assertEquals("b", m.selectAccount(p)?.account?.id)
    }

    @Test
    fun successClearsFailures() {
        val m = AccountManager()
        val p = provider(listOf(account("a"), account("b")))
        repeat(3) { m.markFailed("a") }
        m.reportResult(p, "a", success = true)
        assertEquals("a", m.selectAccount(p)?.account?.id)
    }

    @Test
    fun failoverStrategyPrefersHealthyAccount() {
        val m = AccountManager()
        val p = provider(listOf(account("a"), account("b")), strategy = AccountStrategy.FAILOVER)
        repeat(3) { m.markFailed("a") }
        assertEquals("b", m.selectAccount(p)?.account?.id)
    }

    @Test
    fun dailyLimitSkipsExhaustedAccounts() {
        val m = AccountManager()
        val p = provider(listOf(account("a"), account("b")), dailyLimit = 2)
        // a used twice already (persisted stats)
        val a = p.accounts[0].copy(requestCount = 2)
        val p2 = provider(listOf(a, account("b")), dailyLimit = 2)
        assertEquals("b", m.selectAccount(p2)?.account?.id)
    }

    @Test
    fun noAccountsYieldsNull() {
        assertNull(AccountManager().selectAccount(provider(emptyList())))
    }

    @Test
    fun reportResultTracksUsageAndInFlight() {
        val m = AccountManager()
        val p = provider(listOf(account("a")))
        m.begin("a")
        assertEquals(1, m.inFlightOf("a"))
        m.reportResult(p, "a", success = true)
        assertEquals(0, m.inFlightOf("a"))
        assertEquals(1, m.statsOf(p.accounts[0]).requestCount)
    }
}

// ── TokenValidator ──────────────────────────────────────────────────────────

class TokenValidatorTest {

    @Test
    fun rejectsShortAndPlaceholderValues() {
        assertFalse(TokenValidator.plausible(null))
        assertFalse(TokenValidator.plausible(""))
        assertFalse(TokenValidator.plausible("abc"))
        assertFalse(TokenValidator.plausible("undefined"))
        assertFalse(TokenValidator.plausible("null"))
        assertFalse(TokenValidator.plausible("guest-user-token"))
    }

    @Test
    fun acceptsJwtWithPayload() {
        // header {"alg":"HS256"} payload {"sub":"u1","exp":9}
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ1MSIsImV4cCI6OX0.sig"
        assertTrue(TokenValidator.plausible(jwt))
    }

    @Test
    fun rejectsJwtOfGuestAccount() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJlbWFpbCI6ImVAZ3Vlc3QuY29tIn0.sig"
        assertFalse(TokenValidator.plausible(jwt))
    }

    @Test
    fun acceptsLongOpaqueToken() {
        assertTrue(TokenValidator.plausible("0123456789abcdef0123456789abcdef"))
        assertFalse(TokenValidator.plausible("short token with spaces"))
    }
}

// ── Capture plans ──────────────────────────────────────────────────────────

class LoginCapturePlansTest {

    @Test
    fun everyCatalogProviderHasAPlan() {
        val catalogIds = WebProviderCatalog.defaults().map { it.id }
        val planIds = LoginCapturePlans.plans.keys
        assertEquals(catalogIds.sorted(), planIds.sorted())
    }

    @Test
    fun plansAreWellFormed() {
        LoginCapturePlans.plans.values.forEach { plan ->
            assertTrue(plan.loginUrl.startsWith("https://"), "${plan.providerId} loginUrl")
            assertTrue(plan.sources.isNotEmpty(), "${plan.providerId} sources")
            assertTrue(plan.targetDomains.isNotEmpty(), "${plan.providerId} domains")
        }
    }

    @Test
    fun portedPlansAreMarkedVerified() {
        val verified = LoginCapturePlans.plans.values.filter { it.verified }.map { it.providerId }
        // The six platforms Chat2API-WXS supports with in-app capture.
        assertEquals(
            listOf("deepseek-web", "glm-web", "kimi-web", "perplexity-web", "qwen-web", "xiaomimo-web"),
            verified.sorted(),
        )
    }

    @Test
    fun cookieExtractionMatchesPlan() = kotlinx.coroutines.runBlocking {
        val plan = LoginCapturePlans.forProvider("glm-web")!!
        val cookies = mapOf("chatglm_refresh_token" to "a" + "b".repeat(40))
        val found = CaptureSession.matchSources(plan, cookies) { null }
        assertEquals(setOf("chatglm_refresh_token"), found.keys)
    }

    @Test
    fun localStorageExtractionMatchesPlan() = kotlinx.coroutines.runBlocking {
        val plan = LoginCapturePlans.forProvider("deepseek-web")!!
        val token = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ1MSJ9.sig"
        val found = CaptureSession.matchSources(plan, emptyMap()) { key ->
            if (key == "userToken") token else null
        }
        assertEquals(token, found["userToken"])
    }

    @Test
    fun implausibleValuesAreNotCaptured() = kotlinx.coroutines.runBlocking {
        val plan = LoginCapturePlans.forProvider("deepseek-web")!!
        val found = CaptureSession.matchSources(plan, emptyMap()) { "null" }
        assertTrue(found.isEmpty())
    }
}

// ── Web session replay in the request path ──────────────────────────────────

class UpstreamProviderAccountsTest {

    @Test
    fun sessionHeadersAreSentForAccountRequests() = kotlinx.coroutines.runBlocking {
        val http = RecordingUpstream()
        val provider = ProviderConfig(
            id = "glm-web", name = "GLM", baseUrl = "http://mock:9990/v1",
            models = listOf(UpstreamModel("glm-5.4")),
            accounts = listOf(account("a", cookies = mapOf("chatglm_refresh_token" to "x".repeat(32)))),
        )
        val manager = AccountManager()
        val upstream = UpstreamProvider(provider, http, false, manager)

        upstream.chat(ChatRequest("glm-5.4", listOf(ChatMessage("user", "hi")), stream = false))
            .toList()

        assertEquals(1, http.calls.size)
        val headers = http.calls[0].second
        assertEquals("chatglm_refresh_token=" + "x".repeat(32), headers["Cookie"])
        assertEquals("Bearer tok-a-0123456789abcdef", headers["Authorization"])
        assertEquals("UA-a", headers["User-Agent"])
    }

    @Test
    fun apiKeyUsedWhenNoAccounts() = kotlinx.coroutines.runBlocking {
        val http = RecordingUpstream()
        val provider = ProviderConfig(
            id = "p", name = "P", baseUrl = "http://mock:9990/v1", apiKey = "sk-123",
            models = listOf(UpstreamModel("m")),
        )
        val upstream = UpstreamProvider(provider, http, false, AccountManager())

        upstream.chat(ChatRequest("m", listOf(ChatMessage("user", "hi")), stream = false)).toList()

        val headers = http.calls[0].second
        assertEquals("Bearer sk-123", headers["Authorization"])
        assertNull(headers["Cookie"])
    }

    @Test
    fun expiredSessionMarksAccountExpired() = kotlinx.coroutines.runBlocking {
        var expiredAccount: String? = null
        val http = RecordingUpstream(status = 401, body = """{"error":"unauthorized"}""")
        val provider = ProviderConfig(
            id = "glm-web", name = "GLM", baseUrl = "http://mock:9990/v1",
            models = listOf(UpstreamModel("glm-5.4")),
            accounts = listOf(account("a")),
        )
        val upstream = UpstreamProvider(
            provider, http, false, AccountManager(),
            onAccountExpired = { _, accountId -> expiredAccount = accountId },
        )

        val events = upstream.chat(
            ChatRequest("glm-5.4", listOf(ChatMessage("user", "hi")), stream = false),
        ).toList()

        assertEquals("a", expiredAccount)
        assertTrue(events.any { it is StreamEvent.Error })
    }

    @Test
    fun successIncrementsAccountUsage() = kotlinx.coroutines.runBlocking {
        val http = RecordingUpstream()
        val provider = ProviderConfig(
            id = "glm-web", name = "GLM", baseUrl = "http://mock:9990/v1",
            models = listOf(UpstreamModel("glm-5.4")),
            accounts = listOf(account("a")),
        )
        val manager = AccountManager()
        val upstream = UpstreamProvider(provider, http, false, manager)

        upstream.chat(ChatRequest("glm-5.4", listOf(ChatMessage("user", "hi")), stream = false)).toList()

        assertEquals(1, manager.statsOf(provider.accounts[0]).requestCount)
    }
}

// ── Persistence ────────────────────────────────────────────────────────────

class AccountPersistenceTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun accountRoundTripsThroughState() {
        val account = WebAccount(
            id = "acc-1", label = "Work",
            credentials = mapOf("token" to "t".repeat(30)),
            cookies = mapOf("session" to "v"),
            userAgent = "UA", status = AccountStatus.ACTIVE, createdAt = 5,
        )
        val state = com.webmodel.bridge.store.BridgeState(
            providers = listOf(
                ProviderConfig(
                    id = "glm-web", name = "GLM",
                    baseUrl = "http://x/v1", models = listOf(UpstreamModel("glm-5.4")),
                    accounts = listOf(account),
                    strategy = AccountStrategy.LEAST_USED,
                    maxConcurrency = 3,
                    dailyLimitPerAccount = 50,
                ),
            ),
        )
        val encoded = json.encodeToString(state)
        val decoded = json.decodeFromString<com.webmodel.bridge.store.BridgeState>(encoded)

        val p = decoded.providers.first()
        assertEquals(AccountStrategy.LEAST_USED, p.strategy)
        assertEquals(3, p.maxConcurrency)
        assertEquals(50L, p.dailyLimitPerAccount)
        assertEquals("Work", p.accounts[0].label)
        assertEquals(mapOf("session" to "v"), p.accounts[0].cookies)
    }

    @Test
    fun legacyStateWithoutAccountsStillLoads() {
        val legacy = """
            {"settings":{"port":3456,"host":"127.0.0.1","autoStart":true},
             "providers":[{"id":"glm-web","name":"GLM","website":"https://chatglm.cn",
               "baseUrl":"http://x/v1","apiKey":"","enabled":true,
               "models":[{"id":"glm-5.4","name":"GLM-5.4","upstreamId":"glm-5.4"}],"catalog":true}]}
        """.trimIndent()
        val decoded = json.decodeFromString<com.webmodel.bridge.store.BridgeState>(legacy)
        val p = decoded.providers.first()
        assertTrue(p.accounts.isEmpty())
        assertEquals(AccountStrategy.ROUND_ROBIN, p.strategy)
        assertTrue(p.isConfigured)
    }

    @Test
    fun cookieHeaderAndBearerHelpers() {
        val a = account("a", cookies = mapOf("x" to "1", "y" to "2"))
        assertEquals("x=1; y=2", a.cookieHeader)
        assertEquals("tok-a-0123456789abcdef", a.bearerToken)
    }
}
