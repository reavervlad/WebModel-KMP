package com.webmodel.bridge.core

import com.webmodel.bridge.provider.BridgeProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class EchoProvider(
    override val info: ProviderInfo,
    private val authenticated: Boolean = true,
) : BridgeProvider {
    override suspend fun isAuthenticated() = authenticated
    override suspend fun models() = listOf(ModelInfo("m1", "Model One", 128_000, 8_192))
    override fun chat(req: ChatRequest): Flow<StreamEvent> = flow {
        emit(StreamEvent.TextDelta("ok"))
        emit(StreamEvent.Done("stop"))
    }
}

private class FailingProvider(
    override val info: ProviderInfo,
    private val authenticated: Boolean = true,
    private val attemptsAllowed: Int = 1,
) : BridgeProvider {
    override suspend fun isAuthenticated() = authenticated
    override suspend fun models() = listOf(ModelInfo("m1", "Model One", 128_000, 8_192))

    var attempts = 0

    override fun chat(req: ChatRequest): Flow<StreamEvent> = flow {
        attempts++
        if (attempts > attemptsAllowed) {
            emit(StreamEvent.TextDelta("recovered"))
            emit(StreamEvent.Done("stop"))
        } else {
            emit(StreamEvent.Error("upstream exploded"))
        }
    }
}

class RouterTest {

    @Test
    fun happyPathEmitsProviderEvents() = kotlinx.coroutines.runBlocking {
        val registry = ProviderRegistry()
        registry.register(EchoProvider(info = ProviderInfo("glm-web", "GLM", "", "", false)))
        val router = Router(registry, RouterConfig(maxRetries = 2))

        val events = router.chat("glm-web/m1", ChatRequest("glm-web/m1", emptyList(), false)).toList()
        assertEquals(listOf(StreamEvent.TextDelta("ok"), StreamEvent.Done("stop")), events)
    }

    @Test
    fun retriesUntilSuccess() = kotlinx.coroutines.runBlocking {
        val registry = ProviderRegistry()
        val failing = FailingProvider(
            ProviderInfo("deepseek-web", "DeepSeek", "", "", false),
            attemptsAllowed = 1,
        )
        registry.register(failing)
        val router = Router(registry, RouterConfig(maxRetries = 2))

        val events = router.chat("deepseek-web/m1", ChatRequest("deepseek-web/m1", emptyList(), false)).toList()
        // first attempt errors (with backoff delay), second succeeds
        assertEquals(
            listOf(StreamEvent.TextDelta("recovered"), StreamEvent.Done("stop")),
            events,
        )
        assertEquals(2, failing.attempts)
    }

    @Test
    fun exhaustedRetriesEmitSingleError() = kotlinx.coroutines.runBlocking {
        val registry = ProviderRegistry()
        val failing = FailingProvider(
            ProviderInfo("kimi-web", "Kimi", "", "", false),
            attemptsAllowed = 99,
        )
        registry.register(failing)
        val router = Router(registry, RouterConfig(maxRetries = 1))

        val events = router.chat("kimi-web/m1", ChatRequest("kimi-web/m1", emptyList(), false)).toList()
        assertEquals(1, events.size)
        assertTrue(events[0] is StreamEvent.Error)
        assertTrue((events[0] as StreamEvent.Error).message.contains("upstream exploded"))
    }

    @Test
    fun unauthenticatedProviderFallsToError() = kotlinx.coroutines.runBlocking {
        val registry = ProviderRegistry()
        registry.register(EchoProvider(ProviderInfo("qwen-web", "Qwen", "", "", false), authenticated = false))
        val router = Router(registry, RouterConfig(maxRetries = 0))

        val events = router.chat("qwen-web/m1", ChatRequest("qwen-web/m1", emptyList(), false)).toList()
        assertEquals(1, events.size)
        assertTrue(events[0] is StreamEvent.Error)
    }
}
