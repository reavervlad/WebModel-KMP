package com.webmodel.bridge.core

/**
 * Provider/model/message types, ported from web-model-bridge `src/core/provider.ts`.
 */

/** Static description of a provider, mirroring ProviderInfo in the original. */
data class ProviderInfo(
    val id: String,
    val name: String,
    val website: String,
    val loginUrl: String,
    val needsBrowser: Boolean,
)

/** A model exposed by a provider. */
data class ModelInfo(
    val id: String,
    val name: String,
    val contextWindow: Int,
    val maxOutput: Int,
)

/** Fully-qualified model (provider prefix + model id), as returned by /v1/models. */
data class CatalogModel(
    val providerId: String,
    val id: String,
    val name: String,
    val contextWindow: Int,
    val maxOutput: Int,
)

/** Normalized chat message used across the bridge. */
data class ChatMessage(
    val role: String, // system | user | assistant | tool
    val content: String,
)

/** Internal chat request, after normalizing OpenAI/Anthropic payloads. */
data class ChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val stream: Boolean,
)
