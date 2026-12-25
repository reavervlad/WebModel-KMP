package com.webmodel.bridge.provider

import com.webmodel.bridge.core.ChatRequest
import com.webmodel.bridge.core.ModelInfo
import com.webmodel.bridge.core.ProviderInfo
import com.webmodel.bridge.core.StreamEvent
import kotlinx.coroutines.flow.Flow

/**
 * A chat provider, ported from BaseProvider in web-model-bridge
 * `src/core/provider.ts`. Upstream connectivity replaces browser sessions:
 * a provider is "authenticated" when its upstream is configured.
 */
interface BridgeProvider {
    val info: ProviderInfo

    /** True when the provider can serve requests (upstream configured + enabled). */
    suspend fun isAuthenticated(): Boolean

    /** Models this provider can serve. */
    suspend fun models(): List<ModelInfo>

    /** Run a chat completion, streamed as unified events. */
    fun chat(req: ChatRequest): Flow<StreamEvent>
}
