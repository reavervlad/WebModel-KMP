package com.webmodel.bridge.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.provider.ProviderConfig
import com.webmodel.bridge.provider.UpstreamModel
import com.webmodel.bridge.provider.WebProviderCatalog

/**
 * Provider management: the 11 catalog providers + custom ones.
 * "Login" in the original becomes "configure an upstream endpoint".
 */
@Composable
fun ProvidersScreen(controller: BridgeController) {
    val state by controller.state.collectAsState()
    var editing by remember { mutableStateOf<ProviderConfig?>(null) }
    var accountsFor by remember { mutableStateOf<ProviderConfig?>(null) }

    Column {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                SectionHeader("Providers")
                Spacer(Modifier.height(4.dp))
                Text(
                    "${state.providers.count { it.isConfigured }} active · " +
                        "${state.providers.sumOf { it.accounts.size }} captured sessions",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppStyle.TextMid,
                )
            }
            GradientButton("Add provider", onClick = { editing = ProviderConfig(id = "custom-new", name = "") })
        }
        Spacer(Modifier.height(10.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.providers, key = { it.id }) { provider ->
                ProviderRow(
                    provider,
                    onEdit = { editing = provider },
                    onAccounts = { accountsFor = provider },
                )
            }
        }
    }

    accountsFor?.let { provider ->
        AccountsDialog(
            controller = controller,
            provider = provider,
            onDismiss = { accountsFor = null },
            onCapture = {
                controller.startCapture(provider.id)
                accountsFor = null
            },
        )
    }

    editing?.let { config ->
        ProviderEditorDialog(
            initial = config,
            isNew = config.baseUrl.isEmpty() && !config.catalog,
            onSave = { updated, isNewProvider ->
                if (isNewProvider) {
                    controller.addCustomProvider(
                        name = updated.name,
                        baseUrl = updated.baseUrl,
                        apiKey = updated.apiKey,
                        modelsCsv = updated.models.joinToString(",") { it.upstreamId },
                    )
                } else {
                    controller.updateProvider(updated.id) { updated }
                }
                editing = null
            },
            onDelete = if (config.catalog) null else {
                {
                    controller.removeProvider(config.id)
                    editing = null
                }
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun ProviderRow(provider: ProviderConfig, onEdit: () -> Unit, onAccounts: () -> Unit) {
    GlassCard(contentPadding = PaddingValues(0.dp), modifier = Modifier.clickable { onEdit() }) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            GlowDot(if (provider.isConfigured) AppStyle.Success else AppStyle.TextDim, glowing = provider.isConfigured)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    provider.name.ifEmpty { provider.id },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (provider.accounts.isNotEmpty()) {
                        Pill("${provider.accounts.count { it.isActive }} accounts", AppStyle.Violet)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        buildString {
                            if (provider.upstreamReady) {
                                append("${provider.baseUrl} · ${provider.models.size} models")
                            } else if (provider.accounts.isNotEmpty()) {
                                append("${provider.accounts.size} captured session(s), no upstream")
                            } else {
                                append("not configured — tap to set an upstream endpoint")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = AppStyle.TextDim,
                    )
                }
            }
            run {
                IconButton(onClick = onAccounts) {
                    Icon(
                        AppIcons.Person,
                        contentDescription = "Accounts of ${provider.name}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                AppIcons.Edit,
                contentDescription = "Configure ${provider.name}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProviderEditorDialog(
    initial: ProviderConfig,
    isNew: Boolean,
    onSave: (ProviderConfig, Boolean) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var models by remember { mutableStateOf(initial.models) }
    var modelIdInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (initial.catalog) "Configure ${initial.name}" else if (isNew) "Add provider" else "Edit provider",
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Upstream base URL (OpenAI-compatible, …/v1)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API key (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))

                Text("Quick presets:", style = MaterialTheme.typography.labelMedium)
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = baseUrl == WebProviderCatalog.presets[0].baseUrl,
                        onClick = {
                            WebProviderCatalog.presets[0].let {
                                baseUrl = it.baseUrl
                                if (models.isEmpty()) models = it.models.split(",").map { m -> UpstreamModel(m.trim()) }
                            }
                        },
                        label = { Text("OpenAI") },
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            WebProviderCatalog.presets.find { it.label == "Ollama" }?.let {
                                baseUrl = it.baseUrl
                                if (models.isEmpty()) models = it.models.split(",").map { m -> UpstreamModel(m.trim()) }
                            }
                        },
                        label = { Text("Ollama") },
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            WebProviderCatalog.presets.find { it.label == "DeepSeek" }?.let {
                                baseUrl = it.baseUrl
                                if (models.isEmpty()) models = it.models.split(",").map { m -> UpstreamModel(m.trim()) }
                            }
                        },
                        label = { Text("DeepSeek") },
                    )
                }

                Spacer(Modifier.height(10.dp))
                Text("Models (bridge id → upstream id):", style = MaterialTheme.typography.labelMedium)
                models.forEachIndexed { index, m ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                        OutlinedTextField(
                            value = m.id,
                            onValueChange = { v ->
                                models = models.toMutableList().also { list -> list[index] = m.copy(id = v) }
                            },
                            label = { Text("Model id") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(6.dp))
                        OutlinedTextField(
                            value = m.upstreamId,
                            onValueChange = { v -> models = models.toMutableList().also { it[index] = m.copy(upstreamId = v) } },
                            label = { Text("Upstream") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { models = models.filterIndexed { i, _ -> i != index } }) {
                            Icon(AppIcons.Delete, contentDescription = "Remove model")
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = modelIdInput,
                        onValueChange = { modelIdInput = it },
                        label = { Text("Add model id") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            val id = modelIdInput.trim()
                            if (id.isNotEmpty() && models.none { it.id == id }) {
                                models = models + UpstreamModel(id)
                                modelIdInput = ""
                            }
                        },
                    ) { Text("Add") }
                }

                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                    Spacer(Modifier.width(8.dp))
                    Text("Enabled", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val normalized = initial.copy(
                        name = name.trim().ifEmpty { initial.id },
                        baseUrl = baseUrl.trim(),
                        apiKey = apiKey.trim(),
                        enabled = enabled,
                        models = models,
                    )
                    onSave(normalized, isNew)
                },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
