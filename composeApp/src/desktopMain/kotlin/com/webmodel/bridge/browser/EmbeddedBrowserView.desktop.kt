package com.webmodel.bridge.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.webmodel.bridge.ui.AppStyle
import com.webmodel.bridge.ui.GlassCard
import com.webmodel.bridge.ui.GlowDot

/**
 * Desktop browser host: the login page opens in a persistent Chromium window
 * managed by Playwright (the same engine MCP agents drive). This composable
 * wires the engine into the capture session, surfaces its lifecycle state and
 * shows a control card — the page itself lives in the separate browser
 * window, so logins (including Google SSO) behave exactly like desktop
 * Chrome, and the persistent profile keeps sessions across restarts.
 */
@Composable
actual fun EmbeddedBrowserView(session: CaptureSession, modifier: Modifier) {
    // Screenshot/CI runs set this to skip the browser runtime entirely.
    if (System.getProperty("webmodel.capture.disable") == "1") {
        LaunchedEffect(Unit) {
            session.markFailed("Embedded browser disabled in this run — use manual paste")
        }
        return
    }

    val engineState by PlaywrightEngine.state.collectAsState()

    // Attach probes + open the login page once per capture session.
    LaunchedEffect(session) {
        session.probes.value = PlaywrightEngine.probes()
        session.startPolling()
        runCatching { PlaywrightEngine.open(session.startUrl) }
    }

    // Mirror engine lifecycle into the capture session state strip.
    LaunchedEffect(session) {
        PlaywrightEngine.state.collect { st ->
            when (st) {
                is BrowserEngineState.Downloading -> session.markDownloading(-1)
                is BrowserEngineState.Starting -> session.markBrowserLoading(st.message)
                is BrowserEngineState.Failed -> session.markFailed(st.message)
                is BrowserEngineState.Ready -> session.markBrowserLoading("Browser ready — log in to continue")
                BrowserEngineState.Idle -> {}
            }
        }
    }

    BrowserControlCard(engineState, modifier)
}

/** Status card shown in place of the old embedded browser panel. */
@Composable
private fun BrowserControlCard(state: BrowserEngineState, modifier: Modifier = Modifier) {
    GlassCard(modifier = modifier, contentPadding = PaddingValues(20.dp)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlowDot(
                    when (state) {
                        is BrowserEngineState.Ready -> AppStyle.Success
                        is BrowserEngineState.Failed -> AppStyle.Error
                        else -> AppStyle.Cyan
                    },
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "Automated browser — Playwright Chromium",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = AppStyle.TextHi,
                )
            }
            Spacer(Modifier.height(10.dp))
            val status = when (val s = state) {
                is BrowserEngineState.Downloading -> s.message
                is BrowserEngineState.Starting -> s.message
                is BrowserEngineState.Failed -> "${s.message} — use manual paste below"
                is BrowserEngineState.Ready -> "Ready: ${s.url}"
                BrowserEngineState.Idle -> "Starting…"
            }
            Text(
                status,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = AppStyle.TextMid,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "The login page opens in a separate browser window. Complete the " +
                    "sign-in there (Google/SSO included) — this screen detects the " +
                    "session automatically and saves it as an account.",
                style = MaterialTheme.typography.bodySmall,
                color = AppStyle.TextMid,
            )
        }
    }
}
