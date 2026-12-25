package com.webmodel.bridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.browser.CaptureSession
import com.webmodel.bridge.browser.CaptureUiState
import com.webmodel.bridge.browser.EmbeddedBrowserView
import com.webmodel.bridge.provider.LoginCapturePlans
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Embedded-browser login capture: opens the provider's login page, watches
 * the cookie jar + localStorage (Chat2API-WXS style) and saves the captured
 * session as a new multi-account entry.
 */
@Composable
fun CaptureScreen(controller: BridgeController, providerId: String, onDone: () -> Unit) {
    val provider = controller.state.collectAsState().value.providers.firstOrNull { it.id == providerId }
    val plan = LoginCapturePlans.forProvider(providerId)
    val scope = rememberCoroutineScope()
    val session = remember(providerId) {
        plan?.let {
            CaptureSession(scope, providerId, provider?.name ?: providerId, it, controller.captureUrlOverride.value)
        }
    }
    var label by remember { mutableStateOf("") }

    if (provider == null || plan == null || session == null) {
        Column(Modifier.padding(20.dp)) {
            Text("Login capture is not available for this provider.", style = MaterialTheme.typography.bodyLarge, color = AppStyle.TextHi)
            Spacer(Modifier.height(10.dp))
            GhostButton("Back") { onDone() }
        }
        return
    }

    val captureState by session.state.collectAsState()

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        // Header
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Capture login · ${provider.name}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (plan.verified) {
                            "Log in below; the session is captured automatically."
                        } else {
                            "Unverified plan — double-check captured credentials before relying on them."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = AppStyle.TextMid,
                        modifier = Modifier.weight(1f),
                    )
                    if (!plan.verified) {
                        Pill("UNVERIFIED", AppStyle.Warn, filled = true, dot = false)
                    }
                }
            }
            GhostButton("Cancel") {
                session.stop()
                controller.cancelCapture()
                onDone()
            }
        }
        Spacer(Modifier.height(10.dp))

        // Status strip
        when (val s = captureState) {
            is CaptureUiState.BrowserLoading -> StatusCard(s.message, AppStyle.Info)
            is CaptureUiState.DownloadingBrowser -> {
                GlassCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlowDot(AppStyle.Cyan, glowing = false)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Downloading browser runtime — one-time setup (Chromium, ~200 MB)",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppStyle.TextMid,
                            modifier = Modifier.weight(1f),
                        )
                        if (s.percent >= 0) {
                            Text(
                                "${s.percent}%",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = AppStyle.Cyan,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    GradientProgressBar(
                        if (s.percent >= 0) s.percent.coerceIn(0, 100) / 100f else 0.9f,
                    )
                }
            }
            is CaptureUiState.Failed -> StatusCard("${s.message} — use manual paste instead", AppStyle.Error)
            is CaptureUiState.Ready -> StatusCard(
                "Session captured (${s.matchedKeys.joinToString { it }}) — save it below",
                AppStyle.Success,
            )
            CaptureUiState.Idle -> {}
        }
        Spacer(Modifier.height(10.dp))

        // Browser surface
        GlassCard(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(0.dp),
        ) {
            EmbeddedBrowserView(session = session, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(10.dp))

        // Save bar
        if (captureState is CaptureUiState.Ready) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Account label") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                GradientButton("Save account") {
                    val captured = session.result()
                    session.stop()
                    scope.launch(Dispatchers.Default) {
                        controller.saveCapturedAccount(
                            providerId = providerId,
                            credentials = captured.credentials,
                            cookies = captured.cookies,
                            userAgent = captured.userAgent,
                            label = label.trim(),
                        )
                    }
                    onDone()
                }
            }
        } else {
            ManualCaptureFallback(providerId = providerId, controller = controller, onDone = onDone)
        }
    }
}

@Composable
private fun StatusCard(message: String, color: androidx.compose.ui.graphics.Color) {
    GlassCard(contentPadding = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlowDot(color)
            Spacer(Modifier.width(10.dp))
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = AppStyle.TextMid,
            )
        }
    }
}

/** Manual paste fallback (Chat2API-WXS "manual token" mode). */
@Composable
private fun ManualCaptureFallback(providerId: String, controller: BridgeController, onDone: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var label by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var cookies by remember { mutableStateOf("") }

    if (!open) {
        GhostButton("No embedded browser? Paste credentials manually", onClick = { open = true }, modifier = Modifier.fillMaxWidth())
        return
    }

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text("Account label") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text("Bearer token (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = cookies,
            onValueChange = { cookies = it },
            label = { Text("Cookies (a=1; b=2)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("Close") { open = false }
            GradientButton(
                "Save manually",
                enabled = token.isNotBlank() || cookies.isNotBlank(),
            ) {
                controller.addManualAccount(providerId, label.trim(), token.trim(), cookies)
                controller.cancelCapture()
                onDone()
            }
        }
    }
}
