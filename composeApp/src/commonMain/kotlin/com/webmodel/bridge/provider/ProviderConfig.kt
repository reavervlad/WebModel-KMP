package com.webmodel.bridge.provider

import kotlinx.serialization.Serializable

/**
 * A model exposed by a provider. [id] is the bridge-facing model id,
 * [upstreamId] is the model name sent to the upstream endpoint
 * (they can differ when remapping names).
 */
@Serializable
data class UpstreamModel(
    val id: String,
    val name: String = "",
    val upstreamId: String = id,
    val contextWindow: Int = 128_000,
    val maxOutput: Int = 8_192,
)

/**
 * Persisted provider configuration. Catalog providers (the 11 original
 * web-model-bridge providers) are created disabled with no upstream;
 * they become active once the user configures an upstream endpoint.
 */
@Serializable
data class ProviderConfig(
    val id: String,
    val name: String,
    val website: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val enabled: Boolean = true,
    val models: List<UpstreamModel> = emptyList(),
    /** True for entries seeded from the original web-model-bridge catalog. */
    val catalog: Boolean = false,
) {
    val isConfigured: Boolean
        get() = enabled && baseUrl.isNotBlank() && models.isNotEmpty()
}
