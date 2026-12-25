package com.webmodel.bridge.app

import com.webmodel.bridge.core.MetricsCollector
import com.webmodel.bridge.core.MetricsSummary
import com.webmodel.bridge.core.ProviderQueue
import com.webmodel.bridge.core.ProviderRegistry
import com.webmodel.bridge.core.RequestMetric
import com.webmodel.bridge.core.Router
import com.webmodel.bridge.core.nowEpochMs
import com.webmodel.bridge.provider.ProviderConfig
import com.webmodel.bridge.provider.UpstreamProvider
import com.webmodel.bridge.server.BridgeServer
import com.webmodel.bridge.server.HttpServerEngine
import com.webmodel.bridge.server.ManagementResult
import com.webmodel.bridge.server.createHttpServerEngine
import com.webmodel.bridge.server.probePortAvailable
import com.webmodel.bridge.store.BridgeState
import com.webmodel.bridge.store.BridgeStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** UI-facing server lifecycle state. */
sealed interface ServerUiState {
    data class Running(val host: String, val port: Int, val startedAtMs: Long) : ServerUiState
    data object Stopped : ServerUiState
    data class Failed(val message: String) : ServerUiState
}

/** One doctor check row (ported from the original runDoctor CheckResult). */
data class DoctorResult(
    val name: String,
    val status: String, // ok | warn | fail
    val message: String,
    val fix: String? = null,
)

/** Platform description used by the doctor + settings screens. */
expect object PlatformInfo {
    val platformLabel: String
    val osDescription: String
    val runtimeVersion: String
}

/**
 * Central application controller: owns the persisted state, assembles the
 * registry/router/queue/metrics, and manages the HTTP server lifecycle.
 * Shared between the Compose UI and the desktop headless CLI.
 */
class BridgeController(
    private val store: BridgeStore = BridgeStore(),
    private val upstreamHttp: com.webmodel.bridge.provider.UpstreamHttpClient = com.webmodel.bridge.provider.createUpstreamHttpClient(),
) : BridgeServer.ManagementHooks {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(store.load())
    val state: StateFlow<BridgeState> = _state.asStateFlow()

    private val _serverState = MutableStateFlow<ServerUiState>(ServerUiState.Stopped)
    val serverState: StateFlow<ServerUiState> = _serverState.asStateFlow()

    val metrics = MetricsCollector()

    private val _metricsSummary = MutableStateFlow(metrics.getSummary())
    val metricsSummary: StateFlow<MetricsSummary> = _metricsSummary.asStateFlow()

    private val _recentLogs = MutableStateFlow<List<RequestMetric>>(emptyList())
    val recentLogs: StateFlow<List<RequestMetric>> = _recentLogs.asStateFlow()

    val registry = ProviderRegistry()
    private val queue = ProviderQueue()

    private var engine: HttpServerEngine? = null

    init {
        rebuildRegistry()
        metrics.onChange = {
            _metricsSummary.value = metrics.getSummary()
            _recentLogs.value = metrics.getRecent(100)
        }
    }

    // ── Server lifecycle ──────────────────────────────────────────────────────

    fun startServer(preferredPort: Int? = null, hostOverride: String? = null) {
        if (engine?.isRunning == true) return

        val settings = _state.value.settings
        val wantedHost = hostOverride ?: settings.host
        val preferred = preferredPort ?: settings.port

        scope.launch {
            try {
                // Auto port-find, ported from cli.ts (preferred..preferred+99)
                var port = preferred
                if (!probePortAvailable(wantedHost, port)) {
                    port = (preferred + 1..preferred + 99).firstOrNull {
                        probePortAvailable(wantedHost, it)
                    } ?: run {
                        _serverState.value = ServerUiState.Failed(
                            "No available port found in range $preferred-${preferred + 99}",
                        )
                        return@launch
                    }
                }

                val server = BridgeServer(
                    registry = registry,
                    router = Router(registry, com.webmodel.bridge.core.RouterConfig(maxRetries = settings.maxRetries)),
                    queue = queue,
                    metrics = metrics,
                    settingsProvider = { _state.value.settings },
                    hooks = this@BridgeController,
                )
                server.onLogout = { providerId -> onLogout(providerId) }

                val newEngine = createHttpServerEngine()
                newEngine.start(wantedHost, port, server)
                engine = newEngine
                _serverState.value = ServerUiState.Running(wantedHost, port, nowEpochMs())
            } catch (err: Throwable) {
                _serverState.value = ServerUiState.Failed(err.message ?: "Failed to start server")
            }
        }
    }

    fun stopServer() {
        engine?.stop()
        engine = null
        _serverState.value = ServerUiState.Stopped
    }

    // ── Management hooks (/webmodel/auth/*) ─────────────────────────────────────

    override suspend fun onLogin(providerId: String): ManagementResult {
        val provider = _state.value.providers.firstOrNull { it.id == providerId }
        return when {
            provider == null -> ManagementResult(404, null, "Provider \"$providerId\" not found.")
            provider.isConfigured -> ManagementResult(200, "configured", "$providerId is active with ${provider.models.size} models.")
            else -> ManagementResult(
                503,
                "error",
                "No upstream configured for $providerId. Open the WebModel app dashboard to configure an upstream endpoint.",
            )
        }
    }

    fun onLogout(providerId: String) {
        updateState { state ->
            val providers = state.providers.map {
                if (it.id == providerId) it.copy(enabled = false) else it
            }
            state.copy(providers = providers)
        }
    }

    // ── State mutations (persisted) ───────────────────────────────────────────

    fun updateSettings(transform: (com.webmodel.bridge.store.BridgeSettings) -> com.webmodel.bridge.store.BridgeSettings) {
        updateState { it.copy(settings = transform(it.settings)) }
    }

    fun updateProvider(providerId: String, transform: (ProviderConfig) -> ProviderConfig) {
        updateState { state ->
            state.copy(providers = state.providers.map { if (it.id == providerId) transform(it) else it })
        }
    }

    fun addCustomProvider(name: String, baseUrl: String, apiKey: String, modelsCsv: String) {
        val id = "custom-" + (100..999).random()
        val models = modelsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { modelId ->
            com.webmodel.bridge.provider.UpstreamModel(id = modelId, name = modelId)
        }
        updateState { state ->
            state.copy(
                providers = state.providers + ProviderConfig(
                    id = id,
                    name = name,
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    models = models,
                ),
            )
        }
    }

    fun removeProvider(providerId: String) {
        updateState { state ->
            state.copy(providers = state.providers.filter { it.id != providerId })
        }
    }

    private fun updateState(transform: (BridgeState) -> BridgeState) {
        val newState = transform(_state.value)
        _state.value = newState
        store.save(newState)
        rebuildRegistry()
    }

    private fun rebuildRegistry() {
        val simplify = _state.value.settings.simplifyPrompts
        registry.replaceAll(
            _state.value.providers.map { cfg ->
                UpstreamProvider(cfg, upstreamHttp, simplify)
            },
        )
    }

    // ── Doctor ────────────────────────────────────────────────────────────────

    fun runDoctor(): List<DoctorResult> {
        val results = mutableListOf<DoctorResult>()

        results += DoctorResult(
            name = "Platform",
            status = "ok",
            message = "${PlatformInfo.osDescription} (${PlatformInfo.platformLabel})",
        )

        results += DoctorResult(
            name = "Runtime",
            status = "ok",
            message = PlatformInfo.runtimeVersion,
        )

        val dataDir = com.webmodel.bridge.store.PlatformStorage.configDirDescription()
        val writable = runCatching {
            com.webmodel.bridge.store.PlatformStorage.writeConfig(".doctor-probe", "ok")
            com.webmodel.bridge.store.PlatformStorage.readConfig(".doctor-probe") == "ok"
        }.getOrDefault(false)
        results += if (writable) {
            DoctorResult(name = "Data Directory", status = "ok", message = dataDir)
        } else {
            DoctorResult(
                name = "Data Directory",
                status = "fail",
                message = "$dataDir (not writable)",
                fix = "Check disk space and permissions for the app data directory",
            )
        }

        val settings = _state.value.settings
        val portOk = probePortAvailable(settings.host, settings.port)
        results += if (portOk) {
            DoctorResult(name = "Port", status = "ok", message = "${settings.port} available")
        } else {
            DoctorResult(
                name = "Port",
                status = "warn",
                message = "${settings.port} in use",
                fix = "The bridge will auto-find the next free port on start",
            )
        }

        val active = _state.value.providers.count { it.isConfigured }
        results += DoctorResult(
            name = "Providers",
            status = if (active > 0) "ok" else "warn",
            message = "$active of ${_state.value.providers.size} providers configured",
            fix = if (active > 0) null else "Configure an upstream endpoint for at least one provider",
        )

        return results
    }

    fun clearMetrics() = metrics.clear()

    fun dispose() {
        stopServer()
        scope.cancel()
    }
}
