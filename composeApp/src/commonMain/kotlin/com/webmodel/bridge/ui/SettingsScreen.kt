package com.webmodel.bridge.ui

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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.app.DoctorResult
import com.webmodel.bridge.app.PlatformInfo

/** Server settings, doctor checks and about box. */
@Composable
fun SettingsScreen(controller: BridgeController) {
    val state by controller.state.collectAsState()
    val serverState by controller.serverState.collectAsState()
    var doctor by remember { mutableStateOf<List<DoctorResult>?>(null) }

    var port by remember(state.settings.port) { mutableStateOf(state.settings.port.toString()) }
    var host by remember(state.settings.host) { mutableStateOf(state.settings.host) }
    var token by remember(state.settings.authToken) { mutableStateOf(state.settings.authToken ?: "") }
    var mcpPort by remember(state.settings.mcpPort) { mutableStateOf(state.settings.mcpPort.toString()) }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        SectionHeader("Server")
        Spacer(Modifier.height(8.dp))
        GlassCard {
            Row(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter { c -> c.isDigit() }.take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Bind address") },
                    singleLine = true,
                    modifier = Modifier.weight(2f),
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("Bearer token (empty = no auth)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))

            SettingSwitch("Auto-start server on launch", state.settings.autoStart) { v ->
                controller.updateSettings { it.copy(autoStart = v) }
            }
            SettingSwitch(
                "Simplify prompts for web upstreams",
                state.settings.simplifyPrompts,
                help = "Collapse conversations to the last user exchange (web-model-bridge buildWebPrompt)",
            ) { v ->
                controller.updateSettings { it.copy(simplifyPrompts = v) }
            }

            Spacer(Modifier.height(10.dp))
            Row {
                Button(
                    onClick = {
                        val portNum = port.toIntOrNull()
                        if (portNum != null && portNum in 1..65535) {
                            controller.updateSettings {
                                it.copy(
                                    port = portNum,
                                    host = host.trim().ifEmpty { "127.0.0.1" },
                                    authToken = token.trim().ifEmpty { null },
                                )
                            }
                        }
                    },
                ) { Text("Save settings") }

                Spacer(Modifier.width(10.dp))

                if (serverState != com.webmodel.bridge.app.ServerUiState.Stopped) {
                    OutlinedButton(onClick = {
                        controller.stopServer()
                        controller.startServer()
                    }) { Text("Restart server") }
                }
            }
            if (serverState is com.webmodel.bridge.app.ServerUiState.Running) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Port/bind changes apply after a restart.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // ── MCP (AI-agent control) ──
        SectionHeader("MCP server (AI agents)")
        Spacer(Modifier.height(8.dp))
        GlassCard {
            val mcpState by controller.mcpState.collectAsState()
            Text(
                "Model Context Protocol endpoint: AI agents (Claude Code, OpenClaw, " +
                    "custom clients) connect to http://<host>:<port>/mcp and can drive " +
                    "the whole app and the automated browser.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = mcpPort,
                    onValueChange = { mcpPort = it.filter { c -> c.isDigit() }.take(5) },
                    label = { Text("MCP port") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
            }
            SettingSwitch("Enable MCP server", state.settings.mcpEnabled) { v ->
                val portNum = mcpPort.toIntOrNull()?.takeIf { it in 1..65535 }
                controller.updateSettings {
                    it.copy(mcpEnabled = v, mcpPort = portNum ?: it.mcpPort)
                }
            }
            if (mcpState is com.webmodel.bridge.app.ServerUiState.Running) {
                val running = mcpState as com.webmodel.bridge.app.ServerUiState.Running
                Spacer(Modifier.height(6.dp))
                Text(
                    "Listening on http://${running.host}:${running.port}/mcp",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = AppStyle.Success,
                )
            } else if (mcpState is com.webmodel.bridge.app.ServerUiState.Failed) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "MCP failed: ${(mcpState as com.webmodel.bridge.app.ServerUiState.Failed).message}",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppStyle.Error,
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // ── Doctor ──
        SectionHeader("Doctor")
        Spacer(Modifier.height(8.dp))
        GlassCard {
            Text(
                "Environment checks, like web-model-bridge --doctor",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            GhostButton("Run checks") { doctor = controller.runDoctor() }

            doctor?.let { results ->
                Spacer(Modifier.height(8.dp))
                results.forEach { r ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                        val ok = r.status == "ok"
                        val warn = r.status == "warn"
                        GlowDot(
                            when {
                                ok -> AppStyle.Success
                                warn -> AppStyle.Warn
                                else -> AppStyle.Error
                            },
                            modifier = Modifier.width(24.dp),
                        )
                        Column {
                            Text(
                                "${r.name}: ${r.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = AppStyle.TextMid,
                            )
                            if (r.fix != null) {
                                Text(
                                    "Fix: ${r.fix}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        SectionHeader("About")
        Spacer(Modifier.height(8.dp))
        GlassCard {
            Text(
                "web-model-bridge (KMP) ${com.webmodel.bridge.app.AppInfo.version} — Kotlin Multiplatform port of the " +
                    "web-model-bridge project. MIT license.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "${PlatformInfo.osDescription} · ${PlatformInfo.runtimeVersion}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, help: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (help != null) {
                Text(
                    help,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
