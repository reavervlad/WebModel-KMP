package com.webmodel.bridge.store

import com.webmodel.bridge.provider.ProviderConfig
import com.webmodel.bridge.provider.WebProviderCatalog
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Persisted bridge state, the KMP replacement for web-model-bridge's
 * `~/.webmodel/config.yml` + `auth.json`. Stored as JSON in the platform
 * config directory.
 */
@Serializable
data class BridgeSettings(
    val port: Int = 3456,
    val host: String = "127.0.0.1",
    val authToken: String? = null,
    val autoStart: Boolean = true,
    /** Collapse multi-turn conversations to a clean single prompt (web upstreams). */
    val simplifyPrompts: Boolean = false,
    val maxRetries: Int = 2,
    /** MCP (Model Context Protocol) endpoint for AI-agent control, on its own port. */
    val mcpEnabled: Boolean = true,
    val mcpPort: Int = 3457,
)

@Serializable
data class BridgeState(
    val settings: BridgeSettings = BridgeSettings(),
    val providers: List<ProviderConfig> = WebProviderCatalog.defaults(),
)

/**
 * Load/save of the bridge state with atomic-ish writes and tolerance for
 * corrupt/missing files (falls back to defaults, like the original loader).
 */
class BridgeStore(private val fileName: String = "bridge-state.json") {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    fun load(): BridgeState {
        val raw = PlatformStorage.readConfig(fileName) ?: return BridgeState()
        return runCatching { json.decodeFromString<BridgeState>(raw) }
            .getOrElse { BridgeState() }
    }

    fun save(state: BridgeState) {
        runCatching {
            PlatformStorage.writeConfig(fileName, json.encodeToString(state))
        }
    }
}

/** Platform-specific key-value config storage (expect/actual). */
expect object PlatformStorage {
    fun readConfig(name: String): String?
    fun writeConfig(name: String, content: String)
    /** Human-readable description of the storage directory (for the doctor screen). */
    fun configDirDescription(): String
}
