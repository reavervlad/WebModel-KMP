package com.webmodel.bridge.app

import com.webmodel.bridge.core.MetricsCollector
import com.webmodel.bridge.core.MetricsSummary
import com.webmodel.bridge.core.ProviderQueue
import com.webmodel.bridge.core.ProviderRegistry
import com.webmodel.bridge.core.RequestMetric
import com.webmodel.bridge.core.Router
import com.webmodel.bridge.core.nowEpochMs
import com.webmodel.bridge.provider.AccountManager
import com.webmodel.bridge.provider.AccountStatus
import com.webmodel.bridge.provider.AccountStrategy
import com.webmodel.bridge.provider.ProviderConfig
import com.webmodel.bridge.provider.UpstreamProvider
import com.webmodel.bridge.provider.VeniceProvider
import com.webmodel.bridge.provider.WebAccount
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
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

    /** Multi-account scheduling state (strategy, failures, concurrency slots). */
    val accountManager = AccountManager()

    /** Provider whose login is being captured in the embedded browser, if any. */
    private val _captureTarget = MutableStateFlow<String?>(null)
    val captureTarget: StateFlow<String?> = _captureTarget.asStateFlow()

    /** Agent-supplied start URL for the active capture (MCP browser_open), if any. */
    private val _captureUrlOverride = MutableStateFlow<String?>(null)
    val captureUrlOverride: StateFlow<String?> = _captureUrlOverride.asStateFlow()

    private var engine: HttpServerEngine? = null

    // ── MCP server (agent control plane, independent of the bridge) ─────────

    private var mcpEngine: HttpServerEngine? = null

    private val _mcpState = MutableStateFlow<ServerUiState>(ServerUiState.Stopped)
    val mcpState: StateFlow<ServerUiState> = _mcpState.asStateFlow()

    init {
        rebuildRegistry()
        metrics.onChange = {
            _metricsSummary.value = metrics.getSummary()
            _recentLogs.value = metrics.getRecent(100)
        }
        // Persist account usage stats periodically (usage lives in the
        // AccountManager runtime between flushes).
        scope.launch {
            while (isActive) {
                delay(30_000)
                flushAccountStats()
            }
        }
        syncMcpServer()
    }

    /**
     * Bring the MCP server up/down to match settings. Runs on init and after
     * every settings change; failures surface in [mcpState] without throwing.
     */
    fun syncMcpServer() {
        val settings = _state.value.settings
        scope.launch {
            val running = mcpEngine?.isRunning == true
            if (settings.mcpEnabled && !running) {
                try {
                    var port = settings.mcpPort
                    if (!probePortAvailable(settings.host, port)) {
                        port = (settings.mcpPort + 1..settings.mcpPort + 49).firstOrNull {
                            probePortAvailable(settings.host, it)
                        } ?: run {
                            _mcpState.value = ServerUiState.Failed(
                                "No available MCP port found in range ${settings.mcpPort}-${settings.mcpPort + 49}",
                            )
                            return@launch
                        }
                    }
                    val service = com.webmodel.bridge.mcp.McpHttpService(this@BridgeController)
                    val newEngine = createHttpServerEngine()
                    newEngine.start(settings.host, port, service)
                    mcpEngine = newEngine
                    _mcpState.value = ServerUiState.Running(settings.host, port, nowEpochMs())
                } catch (err: Throwable) {
                    _mcpState.value = ServerUiState.Failed(err.message ?: "Failed to start MCP server")
                }
            } else if (!settings.mcpEnabled && running) {
                mcpEngine?.stop()
                mcpEngine = null
                _mcpState.value = ServerUiState.Stopped
            }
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
        // MCP enable/port may have changed; bring the server in line.
        syncMcpServer()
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
                if (VeniceProvider.isVeniceConfig(cfg)) {
                    // Venice needs its own protocol adapter (Venice NDJSON +
                    // Clerk JWT refresh); everything else stays upstream.
                    VeniceProvider(
                        cfg,
                        upstreamHttp,
                        accountManager = accountManager,
                        onAccountExpired = { providerId, accountId ->
                            // Session rejected upstream: mark the account expired so
                            // the scheduler stops picking it (persisted).
                            setAccountStatus(providerId, accountId, AccountStatus.EXPIRED)
                        },
                        onJwtRefreshed = { providerId, accountId, jwt ->
                            // Clerk JWTs rotate every ~60 s: persist the fresh
                            // token so restarts don't start from a dead session.
                            persistVeniceJwt(providerId, accountId, jwt)
                        },
                    )
                } else {
                    UpstreamProvider(
                        cfg,
                        upstreamHttp,
                        simplify,
                        accountManager = accountManager,
                        onAccountExpired = { providerId, accountId ->
                            // Session rejected upstream: mark the account expired so
                            // the scheduler stops picking it (persisted).
                            setAccountStatus(providerId, accountId, AccountStatus.EXPIRED)
                        },
                    )
                }
            },
        )
    }

    /** Store a refreshed Venice Clerk JWT back into the account credentials. */
    private fun persistVeniceJwt(providerId: String, accountId: String, jwt: String) {
        updateProvider(providerId) { provider ->
            provider.copy(
                accounts = provider.accounts.map {
                    if (it.id == accountId) it.copy(credentials = it.credentials + ("jwt" to jwt)) else it
                },
            )
        }
    }

    // ── Accounts (multi-account web sessions) ────────────────────────────────

    /** Start capturing a login for [providerId] in the embedded browser. */
    fun startCapture(providerId: String, urlOverride: String? = null) {
        _captureUrlOverride.value = urlOverride
        _captureTarget.value = providerId
    }

    fun cancelCapture() {
        _captureTarget.value = null
        _captureUrlOverride.value = null
    }

    /**
     * Store a captured session as a new account (or refresh an existing one
     * — accounts are keyed by their primary credential value).
     */
    fun saveCapturedAccount(
        providerId: String,
        credentials: Map<String, String>,
        cookies: Map<String, String>,
        userAgent: String,
        label: String,
    ) {
        val primary = credentials.values.firstOrNull { it.isNotBlank() } ?: return
        updateProvider(providerId) { provider ->
            val existing = provider.accounts.firstOrNull { it.credentials.values.contains(primary) }
            val updated = existing?.copy(
                credentials = credentials,
                cookies = cookies,
                userAgent = userAgent,
                status = AccountStatus.ACTIVE,
                errorMessage = "",
            ) ?: WebAccount(
                id = nextAccountId(provider.accounts),
                label = label.ifBlank { "Account ${provider.accounts.size + 1}" },
                credentials = credentials,
                cookies = cookies,
                userAgent = userAgent,
                status = AccountStatus.ACTIVE,
                createdAt = nowEpochMs(),
            )
            provider.copy(accounts = provider.accounts.filter { it.id != updated.id } + updated)
        }
        _captureTarget.value = null
    }

    /** Manually add an account from pasted credentials/cookies. */
    fun addManualAccount(providerId: String, label: String, token: String, cookiesRaw: String) {
        val credentials = if (token.isNotBlank()) mapOf("token" to token.trim()) else emptyMap()
        val cookies = parseCookieHeader(cookiesRaw)
        if (credentials.isEmpty() && cookies.isEmpty()) return
        updateProvider(providerId) { provider ->
            provider.copy(
                accounts = provider.accounts + WebAccount(
                    id = nextAccountId(provider.accounts),
                    label = label.ifBlank { "Account ${provider.accounts.size + 1}" },
                    credentials = credentials,
                    cookies = cookies,
                    status = AccountStatus.ACTIVE,
                    createdAt = nowEpochMs(),
                ),
            )
        }
    }

    fun removeAccount(providerId: String, accountId: String) {
        updateProvider(providerId) { provider ->
            provider.copy(accounts = provider.accounts.filter { it.id != accountId })
        }
    }

    fun setAccountStatus(providerId: String, accountId: String, status: AccountStatus) {
        updateProvider(providerId) { provider ->
            provider.copy(
                accounts = provider.accounts.map {
                    if (it.id == accountId) it.copy(status = status) else it
                },
            )
        }
    }

    fun setAccountSettings(
        providerId: String,
        strategy: AccountStrategy,
        maxConcurrency: Int,
        dailyLimit: Long,
    ) {
        updateProvider(providerId) { provider ->
            provider.copy(
                strategy = strategy,
                maxConcurrency = maxConcurrency.coerceIn(1, 16),
                dailyLimitPerAccount = dailyLimit.coerceAtLeast(0),
            )
        }
    }

    /** Merge AccountManager usage stats into the persisted accounts. */
    fun flushAccountStats() {
        val providers = _state.value.providers.map { provider ->
            if (provider.accounts.isEmpty()) {
                provider
            } else {
                provider.copy(
                    accounts = provider.accounts.map { account ->
                        val s = accountManager.statsOf(account)
                        if (s.requestCount > account.requestCount || s.lastUsedMs > account.lastUsed) {
                            account.copy(
                                requestCount = maxOf(account.requestCount, s.requestCount),
                                lastUsed = maxOf(account.lastUsed, s.lastUsedMs),
                            )
                        } else {
                            account
                        }
                    },
                )
            }
        }
        val changed = providers != _state.value.providers
        if (changed) {
            val newState = _state.value.copy(providers = providers)
            _state.value = newState
            store.save(newState)
        }
    }

    /** "a=1; b=2" → {a:1, b:2}, tolerant of newlines and empty segments. */
    private fun parseCookieHeader(raw: String): Map<String, String> =
        raw.split(';', '\n')
            .mapNotNull { seg ->
                val idx = seg.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val name = seg.substring(0, idx).trim()
                val value = seg.substring(idx + 1).trim()
                if (name.isEmpty()) null else name to value
            }
            .toMap()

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
        flushAccountStats()
        stopServer()
        mcpEngine?.stop()
        mcpEngine = null
        scope.cancel()
    }

    /** Next account id, continuing the "acc-N" sequence of the provider. */
    private fun nextAccountId(accounts: List<WebAccount>): String {
        val max = accounts.mapNotNull { it.id.removePrefix("acc-").toIntOrNull() }.maxOrNull() ?: 0
        return "acc-${max + 1}"
    }
}
