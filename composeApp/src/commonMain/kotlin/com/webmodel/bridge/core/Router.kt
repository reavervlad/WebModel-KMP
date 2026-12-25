package com.webmodel.bridge.core

import com.webmodel.bridge.provider.BridgeProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Chat router with provider fallbacks and exponential-backoff retries,
 * ported from web-model-bridge `src/core/router.ts`.
 *
 * Every attempt list entry is tried [maxRetries]+1 times; a failing
 * authenticated provider falls through to its fallbacks. When everything
 * fails, a single [StreamEvent.Error] is emitted (same contract as the original).
 */
data class RouterConfig(
    val fallbacks: Map<String, List<String>> = emptyMap(),
    val maxRetries: Int = 2,
)

class Router(
    private val registry: ProviderRegistry,
    private val config: RouterConfig = RouterConfig(),
) {

    fun chat(modelId: String, req: ChatRequest): Flow<StreamEvent> = flow {
        val resolved = registry.resolve(modelId)
        val providerId = resolved.providerId

        // Build attempt list: primary + fallbacks
        data class Attempt(
            val provider: BridgeProvider,
            val model: String,
            val modelId: String,
        )

        val attempts = mutableListOf(Attempt(resolved.provider, resolved.model, modelId))
        for (fbId in config.fallbacks[providerId].orEmpty()) {
            val fbProvider = registry.getProvider(fbId) ?: continue
            val fbModels = fbProvider.models()
            if (fbModels.isNotEmpty()) {
                attempts += Attempt(fbProvider, fbModels.first().id, "$fbId/${fbModels.first().id}")
            }
        }

        var lastError: Throwable? = null

        for (attempt in attempts) {
            if (!attempt.provider.isAuthenticated()) {
                lastError = BridgeError.AuthRequired(attempt.provider.info.id)
                continue // Try next fallback
            }

            for (retry in 0..config.maxRetries) {
                val events = mutableListOf<StreamEvent>()
                var hasError = false
                try {
                    attempt.provider.chat(req.copy(model = attempt.model)).collect { event ->
                        if (event is StreamEvent.Error) {
                            hasError = true
                            lastError = RuntimeException(event.message)
                        } else {
                            events += event
                        }
                    }

                    if (!hasError) {
                        events.forEach { emit(it) }
                        return@flow
                    }
                } catch (err: Throwable) {
                    lastError = err
                }

                // Retry with exponential backoff (2^retry seconds)
                if (retry < config.maxRetries) {
                    delay(1000L shl retry)
                }
            }
        }

        // All attempts exhausted
        emit(
            StreamEvent.Error(
                lastError?.message ?: "All providers failed",
            ),
        )
    }
}
