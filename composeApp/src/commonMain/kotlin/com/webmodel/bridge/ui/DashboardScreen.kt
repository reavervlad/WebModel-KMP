package com.webmodel.bridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.app.ServerUiState
import com.webmodel.bridge.core.nowEpochMs
import kotlin.math.floor

/**
 * Home screen: gradient server hero with controls, connect cards with
 * copyable snippets and live stat tiles.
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
    val accountCount = state.providers.sumOf { it.accounts.count { a -> a.isActive } }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        // ── Server hero ──
        GlassCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (running) "Bridge is live" else "Bridge is offline",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = AppStyle.TextHi,
                    )
                    Text(
                        when {
                            running -> "serving OpenAI + Anthropic traffic on $host:$port"
                            serverState is ServerUiState.Failed -> (serverState as ServerUiState.Failed).message
                            else -> "start the server to expose your models"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = AppStyle.TextMid,
                    )
                }
                if (running) {
                    Pill("UP ${uptimeText((serverState as ServerUiState.Running).startedAtMs)}", AppStyle.Success, filled = true)
                    Spacer(Modifier.padding(4.dp))
                    GhostButton("Stop", onClick = { controller.stopServer() }, danger = true)
                } else {
                    GradientButton("Start server", onClick = { controller.startServer() })
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // ── Stat tiles ──
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("$activeProviders/${state.providers.size}", "Providers", Modifier.weight(1f))
            StatTile("$modelCount", "Models", Modifier.weight(1f))
            StatTile("${summary.totalRequests}", "Requests", Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(
                if (summary.totalRequests == 0) "—" else "${(summary.successRate * 100).toInt()}%",
                "Success",
                Modifier.weight(1f),
            )
            StatTile("$accountCount", "Accounts", Modifier.weight(1f), accent = AppStyle.GradientViolet)
            StatTile("$port", "Port", Modifier.weight(1f), accent = AppStyle.GradientViolet)
        }

        Spacer(Modifier.height(18.dp))

        // ── Connect your tools ──
        SectionHeader("Connect your tools")
        Spacer(Modifier.height(8.dp))
        GlassCard {
            CopyRow("OpenAI base URL (Cursor, OpenClaw, Open WebUI…)", "http://$host:$port/v1")
            CopyRow("Anthropic base URL (Claude Code)", "http://$host:$port")

            Spacer(Modifier.height(10.dp))
            Text(
                "Claude Code",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = AppStyle.TextHi,
            )
            Spacer(Modifier.height(4.dp))
            CodeBlock(
                "export ANTHROPIC_BASE_URL=\"http://$host:$port\"\n" +
                    "export ANTHROPIC_API_KEY=\"not-needed\"\nclaude",
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "OpenClaw · ~/.openclaw/openclaw.json",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = AppStyle.TextHi,
            )
            Spacer(Modifier.height(4.dp))
            CodeBlock(
                "\"providers\": { \"webmodel\": { \"baseUrl\": \"http://$host:$port/v1\", " +
                    "\"apiKey\": \"not-needed\", \"api\": \"openai-completions\" } }",
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "Any OpenAI-compatible tool: set base URL to http://$host:$port/v1",
                style = MaterialTheme.typography.bodySmall,
                color = AppStyle.TextMid,
            )
        }

        Spacer(Modifier.height(18.dp))

        // ── Providers overview ──
        SectionHeader("Providers")
        Spacer(Modifier.height(8.dp))
        GlassCard {
            state.providers.forEach { provider ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    GlowDot(if (provider.isConfigured) AppStyle.Success else AppStyle.TextDim, glowing = provider.isConfigured)
                    Spacer(Modifier.padding(6.dp))
                    Text(
                        provider.name.ifEmpty { provider.id },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = AppStyle.TextHi,
                        modifier = Modifier.weight(1f),
                    )
                    if (provider.accounts.isNotEmpty()) {
                        Pill("${provider.accounts.count { it.isActive }} acc", AppStyle.Violet)
                        Spacer(Modifier.padding(3.dp))
                    }
                    Pill("${provider.models.size} models", AppStyle.Cyan)
                }
            }
        }

        if (activeProviders == 0) {
            Spacer(Modifier.height(16.dp))
            GlassCard {
                Text(
                    "No provider is active yet. Open the Providers tab, pick one of the " +
                        "11 catalog providers (or add a custom one) and point it to any " +
                        "OpenAI-compatible endpoint — an official API, Ollama, LM Studio, " +
                        "or another web-model-bridge instance.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppStyle.TextMid,
                )
            }
        }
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
