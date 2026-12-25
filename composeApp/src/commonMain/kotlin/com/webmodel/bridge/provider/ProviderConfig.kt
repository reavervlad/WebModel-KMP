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
 * they become active once the user configures an upstream endpoint or
 * captures web-session accounts with the embedded browser.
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
    /** Captured web-session accounts (multi-account support). */
    val accounts: List<WebAccount> = emptyList(),
    /** How requests are spread across [accounts]. */
    val strategy: AccountStrategy = AccountStrategy.ROUND_ROBIN,
    /** Max simultaneous in-flight requests per account. */
    val maxConcurrency: Int = 1,
    /** Soft daily request limit per account (0 = unlimited). */
    val dailyLimitPerAccount: Long = 0L,
) {
    /**
     * A provider can serve requests when it has an upstream endpoint or at
     * least one active captured account.
     */
    val isConfigured: Boolean
        get() = enabled && (upstreamReady || accounts.any { it.isActive })

    val upstreamReady: Boolean
        get() = enabled && baseUrl.isNotBlank() && models.isNotEmpty()

    /** The credential source used for upstream calls, if any session exists. */
    fun activeAccountCount(): Int = accounts.count { it.isActive }
}
