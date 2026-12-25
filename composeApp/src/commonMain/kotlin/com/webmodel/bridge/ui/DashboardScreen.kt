package com.webmodel.bridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.app.ServerUiState
import com.webmodel.bridge.core.nowEpochMs
import kotlin.math.floor

/**
 * Home screen: server control, API URLs (like the original dashboard),
 * quick stats and tool-connect instructions.
 */
@Composable
fun DashboardScreen(controller: BridgeController) {
    val state by controller.state.collectAsState()
    val serverState by controller.serverState.collectAsState()
    val summary by controller.metricsSummary.collectAsState()

    val running = serverState is ServerUiState.Running
    val host = (serverState as? ServerUiState.Running)?.host ?: state.settings.host
    val port = (serverState as? ServerUiState.Running)?.port ?: state.settings.port

    val activeProviders = state.providers.count { it.isConfigured }
    val modelCount = state.providers.filter { it.isConfigured }.sumOf { it.models.size }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        // ── Server control ──
        SectionCard("Server") {
            Text(
                if (running) "The bridge is serving requests." else
                    if (serverState is ServerUiState.Failed) (serverState as ServerUiState.Failed).message
                    else "The bridge is stopped.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (running) {
                    OutlinedButton(onClick = { controller.stopServer() }) { Text("Stop server") }
                } else {
                    Button(onClick = { controller.startServer() }) { Text("Start server") }
                }
                if (running) {
                    Text(
                        "uptime " + uptimeText((serverState as ServerUiState.Running).startedAtMs),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 10.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // ── API URLs ──
        SectionCard("Connect your tools") {
            CopyRow("OpenAI base URL (Cursor, OpenClaw, Open WebUI…)", "http://$host:$port/v1")
            CopyRow("Anthropic base URL (Claude Code)", "http://$host:$port")

            Spacer(Modifier.height(6.dp))
            Text(
                "Claude Code:",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "export ANTHROPIC_BASE_URL=\"http://$host:$port\"\nexport ANTHROPIC_API_KEY=\"not-needed\"\nclaude",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(8.dp))
            Text(
                "OpenClaw (~/.openclaw/openclaw.json):",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "\"providers\": { \"webmodel\": { \"baseUrl\": \"http://$host:$port/v1\", \"apiKey\": \"not-needed\", \"api\": \"openai-completions\" } }",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(8.dp))
            Text(
                "Any OpenAI-compatible tool: set base URL to http://$host:$port/v1",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(14.dp))

        // ── Quick stats ──
        SectionCard("Status") {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                StatCell("Providers", "$activeProviders / ${state.providers.size}", Modifier.weight(1f))
                StatCell("Models", "$modelCount", Modifier.weight(1f))
                StatCell("Requests", "${summary.totalRequests}", Modifier.weight(1f))
                StatCell(
                    "Success",
                    if (summary.totalRequests == 0) "—" else "${(summary.successRate * 100).toInt()}%",
                    Modifier.weight(1f),
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        if (activeProviders == 0) {
            SectionCard("Get started") {
                Text(
                    "No provider has an upstream configured yet. Open the Providers tab, " +
                        "pick one of the 11 catalog providers (or add a custom one) and point it " +
                        "to any OpenAI-compatible endpoint — an official API, Ollama, LM Studio, " +
                        "or another web-model-bridge instance.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun uptimeText(startedAtMs: Long): String {
    val s = (nowEpochMs() - startedAtMs) / 1000
    return when {
        s < 60 -> "${s}s"
        s < 3600 -> "${floor(s / 60.0).toInt()}m ${s % 60}s"
        else -> "${floor(s / 3600.0).toInt()}h ${floor((s % 3600) / 60.0).toInt()}m"
    }
}
