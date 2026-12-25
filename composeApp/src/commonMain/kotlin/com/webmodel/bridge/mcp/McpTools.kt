package com.webmodel.bridge.mcp

import com.webmodel.bridge.app.AppInfo
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.app.PlatformInfo
import com.webmodel.bridge.app.ServerUiState
import com.webmodel.bridge.browser.BrowserAutomationHost
import com.webmodel.bridge.browser.CaptureSession
import com.webmodel.bridge.core.nowEpochMs
import com.webmodel.bridge.provider.AccountStatus
import com.webmodel.bridge.provider.AccountStrategy
import com.webmodel.bridge.provider.LoginCapturePlans
import com.webmodel.bridge.store.BridgeSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Registry of MCP tools exposed over the MCP HTTP endpoint. Two groups:
 * app control (providers, accounts, bridge server, metrics, settings) and
 * Playwright-style browser automation (browser_*), mirroring the semantics
 * of Microsoft's playwright-mcp server.
 */
class McpToolRegistry(private val controller: BridgeController) {

    data class Entry(
        val def: McpToolDef,
        val handler: suspend (JsonObject) -> McpToolResult,
    )

    private val jsonPretty = Json { prettyPrint = true; encodeDefaults = true }

    val tools: Map<String, Entry> = buildMap {
        fun add(name: String, description: String, schema: JsonObject = objSchema(), handler: suspend (JsonObject) -> McpToolResult) {
            put(name, Entry(McpToolDef(name, description, schema), handler))
        }

        // ── App control ────────────────────────────────────────────────────

        add(
            "app_status",
            "Overall status of the WebModel Bridge app: version, platform, bridge server, MCP server, providers/accounts and browser engine.",
        ) {
            val s = controller.state.value
            val server = controller.serverState.value
            val mcp = controller.mcpState.value
            val auto = BrowserAutomationHost.automation
            val lines = mutableListOf<String>()
            lines += "${AppInfo.name} v${AppInfo.version} — ${PlatformInfo.platformLabel} (${PlatformInfo.osDescription})"
            lines += when (server) {
                is ServerUiState.Running -> "Bridge server: running at http://${server.host}:${server.port}/v1"
                is ServerUiState.Failed -> "Bridge server: failed — ${server.message}"
                ServerUiState.Stopped -> "Bridge server: stopped"
            }
            lines += when (mcp) {
                is ServerUiState.Running -> "MCP server: running at http://${mcp.host}:${mcp.port}/mcp"
                is ServerUiState.Failed -> "MCP server: failed — ${mcp.message}"
                ServerUiState.Stopped -> "MCP server: stopped"
            }
            lines += "Providers: ${s.providers.count { it.isConfigured }}/${s.providers.size} configured · " +
                "accounts: ${s.providers.sumOf { it.accounts.count { a -> a.isActive } }} active"
            lines += "Browser automation: " + (auto?.engineLabel ?: "not available (desktop app required)")
            McpToolResult.text(lines.joinToString("\n"))
        }

        add("list_providers", "List configured providers with model and account counts. No arguments.") {
            val s = controller.state.value
            if (s.providers.isEmpty()) return@add McpToolResult.text("(no providers)")
            val text = s.providers.joinToString("\n") { p ->
                val models = p.models.joinToString(", ") { it.id }.let { if (it.length > 90) it.substring(0, 90) + "…" else it }
                buildString {
                    append("${p.id}  \"${p.name}\"  ")
                    append(if (p.isConfigured) "configured" else "not configured")
                    if (p.models.isNotEmpty()) append("  models=[${models}]")
                    if (p.accounts.isNotEmpty()) {
                        append("  accounts=${p.accounts.size} (${p.accounts.count { it.isActive }} active)")
                        append("  strategy=${p.strategy}")
                    }
                    if (LoginCapturePlans.forProvider(p.id) != null) append("  login-capture=available")
                }
            }
            McpToolResult.text(text)
        }

        add(
            "list_accounts",
            "List captured web-session accounts, for one provider or all.",
            objSchema("providerId" to "string"),
        ) { args ->
            val providerId = args.str("providerId")
            val s = controller.state.value
            val providers = s.providers.filter { providerId == null || it.id == providerId }
            val withAccounts = providers.filter { it.accounts.isNotEmpty() }
            if (withAccounts.isEmpty()) return@add McpToolResult.text("(no accounts)")
            val text = withAccounts.joinToString("\n\n") { p ->
                "— ${p.id}\n" + p.accounts.joinToString("\n") { a ->
                    "  ${a.id} \"${a.label}\" ${a.status}" +
                        " requests=${a.requestCount} lastUsed=${humanTime(a.lastUsed)}" +
                        " credentials=[${a.credentials.keys.joinToString(",")}]"
                }
            }
            McpToolResult.text(text)
        }

        add("list_models", "List bridge model ids (optionally one provider).", objSchema("providerId" to "string")) { args ->
            val providerId = args.str("providerId")
            val s = controller.state.value
            val providers = s.providers.filter { (providerId == null || it.id == providerId) && it.models.isNotEmpty() }
            if (providers.isEmpty()) return@add McpToolResult.text("(no models)")
            McpToolResult.text(providers.joinToString("\n") { p -> "${p.id}: ${p.models.joinToString(", ") { it.id }}" })
        }

        add("server_start", "Start the bridge HTTP server. Optional port/host overrides.", objSchema("port" to "number", "host" to "string")) { args ->
            controller.startServer(preferredPort = args.int("port"), hostOverride = args.str("host"))
            McpToolResult.text("bridge start requested — check app_status for the bound port")
        }

        add("server_stop", "Stop the bridge HTTP server (the MCP server keeps running).") {
            controller.stopServer()
            McpToolResult.text("bridge stopped")
        }

        add("metrics", "Aggregate request metrics: totals, success rate, latency, per-provider split.") {
            val m = controller.metricsSummary.value
            val lines = mutableListOf<String>()
            lines += "total=${m.totalRequests} success=${"%.1f".format(m.successRate * 100)}% avgLatency=${m.avgLatencyMs}ms"
            m.byProvider.entries.sortedByDescending { it.value.count }.forEach { (p, v) ->
                lines += "${p}: count=${v.count} success=${"%.1f".format(v.successRate * 100)}% avgLatency=${v.avgLatencyMs}ms"
            }
            McpToolResult.text(lines.joinToString("\n"))
        }

        add("recent_requests", "Recent bridge requests (latest first).", objSchema("limit" to "number")) { args ->
            val limit = args.int("limit")?.coerceIn(1, 100) ?: 20
            val logs = controller.recentLogs.value.takeLast(limit).asReversed()
            if (logs.isEmpty()) return@add McpToolResult.text("(no requests yet)")
            McpToolResult.text(logs.joinToString("\n") { l ->
                "${l.provider} ${l.model} ${l.status} ${l.latencyMs}ms ${l.format}${l.errorCode?.let { " err=$it" } ?: ""}"
            })
        }

        add("run_doctor", "Run environment checks (platform, runtime, storage, port, providers).") {
            val rows = controller.runDoctor().joinToString("\n") { r ->
                val icon = if (r.status == "ok") "✓" else if (r.status == "warn") "⚠" else "✗"
                "$icon ${r.name}: ${r.message}" + (r.fix?.let { " — fix: $it" } ?: "")
            }
            McpToolResult.text(rows)
        }

        add("get_settings", "Current bridge settings as JSON.") {
            McpToolResult.text(jsonPretty.encodeToString(BridgeSettings.serializer(), controller.state.value.settings))
        }

        add(
            "update_settings",
            "Update bridge settings. Only provided fields change: host, port, authToken, autoStart, simplifyPrompts, maxRetries, mcpEnabled, mcpPort.",
            objSchema(
                "host" to "string", "port" to "number", "authToken" to "string", "autoStart" to "boolean",
                "simplifyPrompts" to "boolean", "maxRetries" to "number", "mcpEnabled" to "boolean", "mcpPort" to "number",
            ),
        ) { args ->
            controller.updateSettings { s ->
                s.copy(
                    host = args.str("host") ?: s.host,
                    port = args.int("port") ?: s.port,
                    authToken = when (val t = args.str("authToken")) {
                        null -> s.authToken
                        "" -> null
                        else -> t
                    },
                    autoStart = args.bool("autoStart") ?: s.autoStart,
                    simplifyPrompts = args.bool("simplifyPrompts") ?: s.simplifyPrompts,
                    maxRetries = args.int("maxRetries") ?: s.maxRetries,
                    mcpEnabled = args.bool("mcpEnabled") ?: s.mcpEnabled,
                    mcpPort = args.int("mcpPort") ?: s.mcpPort,
                )
            }
            McpToolResult.text(jsonPretty.encodeToString(BridgeSettings.serializer(), controller.state.value.settings))
        }

        add(
            "add_provider",
            "Add a custom OpenAI-compatible upstream provider.",
            objSchema("name" to "string", "baseUrl" to "string", "apiKey" to "string", "models" to "string", required = listOf("name", "baseUrl", "models")),
        ) { args ->
            val name = args.str("name") ?: return@add McpToolResult.text("name is required", isError = true)
            val baseUrl = args.str("baseUrl") ?: return@add McpToolResult.text("baseUrl is required", isError = true)
            val models = args.str("models") ?: return@add McpToolResult.text("models is required", isError = true)
            controller.addCustomProvider(name, baseUrl, args.str("apiKey") ?: "", models)
            McpToolResult.text("provider \"$name\" added (models: $models)")
        }

        add("remove_provider", "Remove a provider and its accounts.", objSchema("providerId" to "string", required = listOf("providerId"))) { args ->
            val id = args.str("providerId") ?: return@add McpToolResult.text("providerId is required", isError = true)
            val existed = controller.state.value.providers.any { it.id == id }
            if (!existed) return@add McpToolResult.text("provider \"$id\" not found", isError = true)
            controller.removeProvider(id)
            McpToolResult.text("provider \"$id\" removed")
        }

        add(
            "add_manual_account",
            "Manually add a web-session account from a bearer token and/or raw cookie header.",
            objSchema("providerId" to "string", "label" to "string", "token" to "string", "cookies" to "string", required = listOf("providerId")),
        ) { args ->
            val providerId = args.str("providerId") ?: return@add McpToolResult.text("providerId is required", isError = true)
            if (controller.state.value.providers.none { it.id == providerId }) {
                return@add McpToolResult.text("provider \"$providerId\" not found", isError = true)
            }
            val token = args.str("token") ?: ""
            val cookies = args.str("cookies") ?: ""
            if (token.isBlank() && cookies.isBlank()) {
                return@add McpToolResult.text("provide at least a token or cookies", isError = true)
            }
            controller.addManualAccount(providerId, args.str("label") ?: "", token.trim(), cookies)
            McpToolResult.text("account added to $providerId")
        }

        add("remove_account", "Remove a captured account.", objSchema("providerId" to "string", "accountId" to "string", required = listOf("providerId", "accountId"))) { args ->
            val providerId = args.str("providerId") ?: return@add McpToolResult.text("providerId is required", isError = true)
            val accountId = args.str("accountId") ?: return@add McpToolResult.text("accountId is required", isError = true)
            val existed = controller.state.value.providers.firstOrNull { it.id == providerId }?.accounts?.any { it.id == accountId } == true
            if (!existed) return@add McpToolResult.text("account $accountId not found on $providerId", isError = true)
            controller.removeAccount(providerId, accountId)
            McpToolResult.text("account $accountId removed from $providerId")
        }

        add(
            "set_account_status",
            "Set an account status: ACTIVE, DISABLED, EXPIRED or ERROR.",
            objSchema("providerId" to "string", "accountId" to "string", "status" to "string", required = listOf("providerId", "accountId", "status")),
        ) { args ->
            val providerId = args.str("providerId") ?: return@add McpToolResult.text("providerId is required", isError = true)
            val accountId = args.str("accountId") ?: return@add McpToolResult.text("accountId is required", isError = true)
            val status = args.str("status")?.let { runCatching { AccountStatus.valueOf(it.uppercase()) }.getOrNull() }
                ?: return@add McpToolResult.text("status must be ACTIVE, DISABLED, EXPIRED or ERROR", isError = true)
            controller.setAccountStatus(providerId, accountId, status)
            McpToolResult.text("account $accountId → $status")
        }

        add(
            "set_account_strategy",
            "Configure multi-account scheduling: strategy (ROUND_ROBIN, LEAST_USED, RANDOM, FAILOVER), maxConcurrency (1-16), dailyLimitPerAccount (0 = unlimited).",
            objSchema("providerId" to "string", "strategy" to "string", "maxConcurrency" to "number", "dailyLimit" to "number", required = listOf("providerId", "strategy")),
        ) { args ->
            val providerId = args.str("providerId") ?: return@add McpToolResult.text("providerId is required", isError = true)
            val strategy = args.str("strategy")?.let { runCatching { AccountStrategy.valueOf(it.uppercase()) }.getOrNull() }
                ?: return@add McpToolResult.text("strategy must be ROUND_ROBIN, LEAST_USED, RANDOM or FAILOVER", isError = true)
            controller.setAccountSettings(providerId, strategy, args.int("maxConcurrency") ?: 1, (args.int("dailyLimit") ?: 0).toLong())
            McpToolResult.text("$providerId: strategy=$strategy")
        }

        // ── Browser automation (Playwright) ─────────────────────────────────

        fun noEngine() = McpToolResult.text(
            "Browser automation is not available: it requires the desktop app with the Playwright engine running.",
            isError = true,
        )

        add("browser_status", "Browser engine status: state, current page URL/title, engine label.") {
            val auto = BrowserAutomationHost.automation ?: return@add noEngine()
            val st = auto.status()
            val lines = listOf("engine: ${auto.engineLabel}") + st.entries.map { (k, v) -> "$k: ${v ?: "—"}" }
            McpToolResult.text(lines.joinToString("\n"))
        }

        add(
            "browser_open",
            "Open the automated browser. With providerId: starts a login-capture session for that provider (optionally at a custom url). With only a url: just opens it. The browser window is persistent (profile survives restarts).",
            objSchema("providerId" to "string", "url" to "string"),
        ) { args ->
            val auto = BrowserAutomationHost.automation ?: return@add noEngine()
            val providerId = args.str("providerId")
            val url = args.str("url")
            if (providerId != null) {
                val provider = controller.state.value.providers.firstOrNull { it.id == providerId }
                    ?: return@add McpToolResult.text("provider \"$providerId\" not found", isError = true)
                val plan = LoginCapturePlans.forProvider(providerId)
                val target = url ?: plan?.loginUrl
                    ?: return@add McpToolResult.text("provider \"${provider.id}\" has no login plan — pass a url", isError = true)
                controller.startCapture(providerId, url)
                val res = auto.open(target)
                return@add McpToolResult.text(
                    "login capture for ${provider.id} started — the session (cookies/localStorage) is detected automatically once you log in.\n$res",
                )
            }
            val target = url ?: return@add McpToolResult.text("pass providerId or url", isError = true)
            McpToolResult.text(auto.open(target))
        }

        add("browser_navigate", "Navigate the browser to a URL.", objSchema("url" to "string", required = listOf("url"))) { args ->
            val auto = BrowserAutomationHost.automation ?: return@add noEngine()
            val url = args.str("url") ?: return@add McpToolResult.text("url is required", isError = true)
            McpToolResult.text(auto.navigate(url))
        }

        add("browser_snapshot", "Accessible-tree snapshot of the page. Interactive elements carry [eN] refs — pass them to browser_click/browser_type.") {
            val auto = BrowserAutomationHost.automation ?: return@add noEngine()
            McpToolResult.text(auto.snapshot())
        }

        add("browser_click", "Click an element by its snapshot ref (e.g. e12) or a Playwright selector (css=…, text=…).", objSchema("ref" to "string", required = listOf("ref"))) { args ->
            val auto = BrowserAutomationHost.automation ?: return@add noEngine()
            val ref = args.str("ref") ?: return@add McpToolResult.text("ref is required", isError = true)
            McpToolResult.text(auto.click(ref))
        }

        add(
            "browser_type",
            "Type text into an element (fill), optionally pressing Enter afterwards.",
            objSchema("ref" to "string", "text" to "string", "submit" to "boolean", required = listOf("ref", "text")),
        ) { args ->
            val auto = BrowserAutomationHost.automation ?: return@add noEngine()
            val ref = args.str("ref") ?: return@add McpToolResult.text("ref is required", isError = true)
            val text = args.str("text") ?: return@add McpToolResult.text("text is required", isError = true)
            McpToolResult.text(auto.type(ref, text, args.bool("submit") ?: false))
        }

        add("browser_cookies", "All cookies of the browser (name=value with domain), including HttpOnly.") {
            val auto = BrowserAutomationHost.automation ?: return@add noEngine()
            McpToolResult.text(renderMap(auto.cookies(), empty = "(no cookies)"))
        }

        add("browser_local_storage", "localStorage entries of the current page.") {
            val auto = BrowserAutomationHost.automation ?: return@add noEngine()
            McpToolResult.text(renderMap(auto.localStorage(), empty = "(localStorage empty)"))
        }

        add("browser_execute_js", "Evaluate a JavaScript expression in the page and return the result.", objSchema("code" to "string", required = listOf("code"))) { args ->
            val auto = BrowserAutomationHost.automation ?: return@add noEngine()
            val code = args.str("code") ?: return@add McpToolResult.text("code is required", isError = true)
            McpToolResult.text(auto.executeJs(code))
        }

        add("browser_screenshot", "PNG screenshot of the current page viewport (returned as image content).") {
            val auto = BrowserAutomationHost.automation ?: return@add noEngine()
            McpToolResult.image(auto.screenshotPng())
        }

        add("browser_close", "Close the browser (the persistent profile survives).") {
            val auto = BrowserAutomationHost.automation ?: return@add noEngine()
            McpToolResult.text(auto.close())
        }

        add(
            "browser_save_account",
            "Save the browser's current session as a provider account (runs the login-capture plan against live cookies/localStorage). Log in first (see browser_snapshot).",
            objSchema("providerId" to "string", "label" to "string", required = listOf("providerId")),
        ) { args ->
            val auto = BrowserAutomationHost.automation ?: return@add noEngine()
            val providerId = args.str("providerId") ?: return@add McpToolResult.text("providerId is required", isError = true)
            val plan = LoginCapturePlans.forProvider(providerId)
                ?: return@add McpToolResult.text("provider \"$providerId\" has no login plan", isError = true)
            val cookies = auto.cookies()
            val storage = auto.localStorage()
            val found = CaptureSession.matchSources(plan, cookies) { storage[it] }
            if (found.isEmpty()) {
                return@add McpToolResult.text(
                    "no credential matched yet (looking for ${plan.sources.joinToString { "${it.kind}:${it.key}" }}) — log in inside the browser first",
                    isError = true,
                )
            }
            val userAgent = auto.status()["userAgent"] ?: ""
            controller.saveCapturedAccount(providerId, found, cookies, userAgent, args.str("label") ?: "")
            McpToolResult.text("account saved for $providerId (credentials: ${found.keys.joinToString(", ")})")
        }
    }

    /** Definitions for tools/list. */
    fun definitions(): List<McpToolDef> = tools.values.map { it.def }

    /** Dispatch a tools/call; unknown tools become JSON-RPC errors upstream. */
    suspend fun call(name: String, args: JsonObject): McpToolResult =
        tools[name]?.handler?.invoke(args)
            ?: McpToolResult.text("unknown tool \"$name\" — see tools/list", isError = true)

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun JsonObject.str(name: String): String? = this[name]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }

    private fun JsonObject.int(name: String): Int? = this[name]?.jsonPrimitive?.intOrNull

    private fun JsonObject.bool(name: String): Boolean? = this[name]?.jsonPrimitive?.booleanOrNull

    private fun renderMap(map: Map<String, String>, empty: String): String =
        if (map.isEmpty()) empty else map.entries.joinToString("\n") { (k, v) -> "$k = $v" }

    private fun humanTime(ms: Long): String =
        if (ms <= 0) "never" else {
            val h = (nowEpochMs() - ms) / 3_600_000
            when {
                h < 1 -> "<1h ago"
                h < 48 -> "${h}h ago"
                else -> "${h / 24}d ago"
            }
        }
}
