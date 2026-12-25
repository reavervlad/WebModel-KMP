package com.webmodel.bridge.core

import com.webmodel.bridge.provider.BridgeProvider

/** Status of a provider as shown on the dashboard / /webmodel/providers. */
data class ProviderStatus(
    val id: String,
    val name: String,
    val website: String,
    val authenticated: Boolean,
    val modelCount: Int,
)

data class ResolvedModel(
    val provider: BridgeProvider,
    val model: String,
    val providerId: String,
)

/**
 * Provider registry with explicit ("provider/model") and fuzzy (model-only)
 * resolution, ported from web-model-bridge `src/core/registry.ts`.
 */
class ProviderRegistry {

    private val providers = LinkedHashMap<String, BridgeProvider>()
    private val lock = SyncLock()

    fun register(provider: BridgeProvider) {
        lock.withLock { providers[provider.info.id] = provider }
    }

    fun unregister(providerId: String) {
        lock.withLock { providers.remove(providerId) }
    }

    /** Swap the full provider set atomically (used when config changes). */
    fun replaceAll(newProviders: List<BridgeProvider>) {
        lock.withLock {
            providers.clear()
            newProviders.forEach { providers[it.info.id] = it }
        }
    }

    fun all(): List<BridgeProvider> = lock.withLock { providers.values.toList() }

    /**
     * Resolve "provider/model" (explicit) or "model" (fuzzy search across
     * providers). Throws [BridgeError.InvalidModel] when nothing matches.
     */
    suspend fun resolve(modelId: String): ResolvedModel {
        val slashIndex = modelId.indexOf('/')

        if (slashIndex > 0 && slashIndex < modelId.length - 1) {
            val providerId = modelId.substring(0, slashIndex)
            val model = modelId.substring(slashIndex + 1)
            val provider = lock.withLock { providers[providerId] }
            if (provider != null) {
                return ResolvedModel(provider, model, providerId)
            }
            // provider not found — fall through to fuzzy match
        }

        // Fuzzy match: search all providers for a model with this ID
        for (provider in all()) {
            if (provider.models().any { it.id == modelId }) {
                return ResolvedModel(provider, modelId, provider.info.id)
            }
        }

        throw BridgeError.InvalidModel(modelId)
    }

    /** All models of authenticated providers, fully qualified as "provider/model". */
    suspend fun allModels(): List<CatalogModel> {
        val result = mutableListOf<CatalogModel>()
        for (provider in all()) {
            if (!provider.isAuthenticated()) continue
            for (m in provider.models()) {
                result += CatalogModel(
                    providerId = provider.info.id,
                    id = m.id,
                    name = m.name,
                    contextWindow = m.contextWindow,
                    maxOutput = m.maxOutput,
                )
            }
        }
        return result
    }

    /** Dashboard-style status list of every registered provider. */
    suspend fun providerStatus(): List<ProviderStatus> =
        all().map { provider ->
            val authenticated = provider.isAuthenticated()
            val modelCount = if (authenticated) provider.models().size else 0
            ProviderStatus(
                id = provider.info.id,
                name = provider.info.name,
                website = provider.info.website,
                authenticated = authenticated,
                modelCount = modelCount,
            )
        }

    fun getProvider(id: String): BridgeProvider? = lock.withLock { providers[id] }
}
