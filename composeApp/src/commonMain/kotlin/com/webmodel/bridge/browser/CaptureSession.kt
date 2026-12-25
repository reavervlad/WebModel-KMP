package com.webmodel.bridge.browser

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.webmodel.bridge.core.nowEpochMs
import com.webmodel.bridge.provider.LoginCapturePlan
import com.webmodel.bridge.provider.TokenValidator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Platform probes the embedded browser must provide so common code can
 * poll for logged-in sessions (cookie jar + localStorage + user agent).
 */
interface CaptureProbes {
    /** All cookies (including HttpOnly) of [domains], merged name→value. */
    suspend fun cookies(domains: List<String>): Map<String, String>

    /** localStorage entry or null. */
    suspend fun localStorage(key: String): String?

    /** The browser's user agent (sessions are often bound to it). */
    suspend fun userAgent(): String?
}

/** UI state of one capture session (embedded browser login). */
sealed interface CaptureUiState {
    data object Idle : CaptureUiState
    /** Browser engine warming up. */
    data class BrowserLoading(val message: String) : CaptureUiState
    /** Desktop first run: downloading the embedded Chromium runtime. */
    data class DownloadingBrowser(val percent: Int) : CaptureUiState
    data class Failed(val message: String) : CaptureUiState
    data class Ready(
        val url: String,
        val matchedKeys: List<String>,
        /** True once at least one source of the plan captured a plausible token. */
        val complete: Boolean,
    ) : CaptureUiState
}

/**
 * Drives one login-capture session, ported from the Chat2API-WXS
 * InAppLoginManager flow: the user logs in inside the embedded browser
 * while this session polls the cookie jar and localStorage (after a
 * minimum login time, so pre-login placeholders are not captured) until
 * the provider's plan matches a plausible credential.
 */
class CaptureSession(
    private val scope: CoroutineScope,
    val providerId: String,
    val providerName: String,
    val plan: LoginCapturePlan,
    /** Agent-supplied start URL (MCP browser_open); defaults to the plan URL. */
    private val loginUrlOverride: String? = null,
) {
    /** URL the embedded browser opens first (plan URL unless overridden). */
    val startUrl: String get() = loginUrlOverride ?: plan.loginUrl

    companion object {
        /** Chat2API-WXS MIN_LOGIN_TIME: ignore tokens present before login. */
        const val MIN_LOGIN_MS = 5_000L
        const val POLL_INTERVAL_MS = 1_500L

        /**
         * Pure plan-matching used by the poll loop (and unit tests): every
         * source of the plan that is present and plausible counts as matched.
         */
        suspend fun matchSources(
            plan: com.webmodel.bridge.provider.LoginCapturePlan,
            cookies: Map<String, String>,
            localStorage: suspend (String) -> String?,
        ): Map<String, String> {
            val found = mutableMapOf<String, String>()
            for (source in plan.sources) {
                when (source.kind) {
                    com.webmodel.bridge.provider.TokenSourceKind.COOKIE ->
                        cookies[source.key]
                            ?.takeIf { com.webmodel.bridge.provider.TokenValidator.plausible(it) }
                            ?.let { found[source.key] = it }
                    com.webmodel.bridge.provider.TokenSourceKind.LOCAL_STORAGE ->
                        localStorage(source.key)
                            ?.takeIf { com.webmodel.bridge.provider.TokenValidator.plausible(it) }
                            ?.let { found[source.key] = it }
                }
            }
            return found
        }
    }

    /** Set by the platform browser composable once it is usable. */
    val probes = MutableStateFlow<CaptureProbes?>(null)

    private val _state = MutableStateFlow<CaptureUiState>(CaptureUiState.BrowserLoading("Starting browser…"))
    val state: StateFlow<CaptureUiState> = _state.asStateFlow()

    private val _matched = MutableStateFlow<Map<String, String>>(emptyMap())
    val matched: StateFlow<Map<String, String>> = _matched.asStateFlow()

    private val _allCookies = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _userAgent = MutableStateFlow("")
    private val _url = MutableStateFlow(plan.loginUrl)

    private var pollJob: Job? = null

    fun markBrowserLoading(message: String) {
        if (_state.value !is CaptureUiState.Ready) {
            _state.value = CaptureUiState.BrowserLoading(message)
        }
    }

    fun markDownloading(percent: Int) {
        if (_state.value !is CaptureUiState.Ready) {
            _state.value = CaptureUiState.DownloadingBrowser(percent)
        }
    }

    fun markFailed(message: String) {
        if (_state.value !is CaptureUiState.Ready) {
            _state.value = CaptureUiState.Failed(message)
        }
    }

    fun urlChanged(url: String) {
        if (url.isNotBlank()) _url.value = url
    }

    /**
     * Start polling once the browser composable attached probes.
     * Extraction logic mirrors Chat2API-WXS `checkForTokens`:
     * cookie sources come from the cookie jar, localStorage sources via
     * JS, and every value must pass [TokenValidator.plausible].
     */
    fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch(Dispatchers.Default) {
            val startedAt = nowEpochMs()
            while (isActive) {
                delay(POLL_INTERVAL_MS)
                val p = probes.value ?: continue
                if (nowEpochMs() - startedAt < MIN_LOGIN_MS) continue
                try {
                    val cookies = p.cookies(plan.targetDomains)

                    val found = matchSources(
                        plan = plan,
                        cookies = cookies,
                        localStorage = { key -> p.localStorage(key) },
                    )
                    if (found.isNotEmpty()) {
                        _matched.value = found
                        _allCookies.value = cookies
                        if (_userAgent.value.isBlank()) {
                            _userAgent.value = p.userAgent() ?: ""
                        }
                        _state.value = CaptureUiState.Ready(
                            url = _url.value,
                            matchedKeys = found.keys.toList(),
                            complete = true,
                        )
                    }
                } catch (_: Exception) {
                    // probe hiccup (page navigating) — keep polling
                }
            }
        }
    }

    /** Stop the session (user cancelled or saved). */
    fun stop() {
        pollJob?.cancel()
        pollJob = null
    }

    /** Captured session to persist as an account. */
    fun result(): CapturedAccount = CapturedAccount(
        credentials = _matched.value,
        cookies = _allCookies.value,
        userAgent = _userAgent.value,
    )

    data class CapturedAccount(
        val credentials: Map<String, String>,
        val cookies: Map<String, String>,
        val userAgent: String,
    )
}

/**
 * Embeds a real browser pointed at [CaptureSession.plan]'s login URL.
 *
 * Android: system WebView. Desktop: JCEF via KCEF (Chromium runtime is
 * downloaded on first use). The composable feeds probes back into the
 * session and reports loading/download/failure states.
 */
@Composable
expect fun EmbeddedBrowserView(session: CaptureSession, modifier: Modifier = Modifier)
