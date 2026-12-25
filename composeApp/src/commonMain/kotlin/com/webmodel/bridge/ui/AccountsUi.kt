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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.webmodel.bridge.provider.AccountStatus
import com.webmodel.bridge.provider.AccountStrategy
import com.webmodel.bridge.provider.LoginCapturePlans
import com.webmodel.bridge.provider.ProviderConfig
import com.webmodel.bridge.provider.WebAccount

/**
 * Multi-account management for one provider: captured sessions list,
 * load-balancing strategy and limits. "Capture login" opens the embedded
 * browser; manual paste is the fallback.
 */
@Composable
fun AccountsDialog(
    controller: BridgeController,
    provider: ProviderConfig,
    onDismiss: () -> Unit,
    onCapture: () -> Unit,
) {
    var strategy by remember { mutableStateOf(provider.strategy) }
    var concurrency by remember { mutableStateOf(provider.maxConcurrency.toString()) }
    var dailyLimit by remember { mutableStateOf(provider.dailyLimitPerAccount.toString()) }
    var manualOpen by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Accounts · ${provider.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Captured web sessions are load-balanced across requests.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))

                if (provider.accounts.isEmpty()) {
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Text(
                            "No accounts yet. Capture a login with the embedded browser " +
                                "or paste credentials manually.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                } else {
                    provider.accounts.forEach { account ->
                        AccountRow(controller, provider.id, account)
                        Spacer(Modifier.height(6.dp))
                    }
                }

                Spacer(Modifier.height(8.dp))
                Button(onClick = onCapture, modifier = Modifier.fillMaxWidth()) {
                    Icon(AppIcons.Globe, contentDescription = null)
                    Text("  Capture login in embedded browser")
                }
                TextButton(onClick = { manualOpen = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Add manually (paste token / cookies)")
                }

                if (manualOpen) {
                    ManualAccountForm(
                        onAdd = { label, token, cookies ->
                            controller.addManualAccount(provider.id, label, token, cookies)
                            manualOpen = false
                        },
                        onCancel = { manualOpen = false },
                    )
                }

                Spacer(Modifier.height(12.dp))
                Text("Strategy", style = MaterialTheme.typography.labelMedium)
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AccountStrategy.entries.forEach { s ->
                        FilterChip(
                            selected = strategy == s,
                            onClick = { strategy = s },
                            label = { Text(s.label()) },
                        )
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = concurrency,
                        onValueChange = { concurrency = it.filter { c -> c.isDigit() } },
                        label = { Text("Max concurrent / account") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = dailyLimit,
                        onValueChange = { dailyLimit = it.filter { c -> c.isDigit() } },
                        label = { Text("Daily limit (0 = ∞)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    controller.setAccountSettings(
                        providerId = provider.id,
                        strategy = strategy,
                        maxConcurrency = concurrency.toIntOrNull() ?: 1,
                        dailyLimit = dailyLimit.toLongOrNull() ?: 0L,
                    )
                    onDismiss()
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun AccountStrategy.label(): String = when (this) {
    AccountStrategy.ROUND_ROBIN -> "Round robin"
    AccountStrategy.LEAST_USED -> "Least used"
    AccountStrategy.RANDOM -> "Random"
    AccountStrategy.FAILOVER -> "Failover"
}

@Composable
private fun AccountRow(controller: BridgeController, providerId: String, account: WebAccount) {
    OutlinedCard(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(account.isActive && account.status != AccountStatus.EXPIRED)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    account.label.ifEmpty { account.id },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    buildString {
                        append(
                            when (account.status) {
                                AccountStatus.ACTIVE -> "active"
                                AccountStatus.DISABLED -> "disabled"
                                AccountStatus.EXPIRED -> "expired — re-capture the login"
                                AccountStatus.ERROR -> "error: ${account.errorMessage.ifEmpty { "unknown" }}"
                            },
                        )
                        append(" · ${account.requestCount} requests")
                        append(" · ${account.cookies.size} cookies")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = {
                    controller.setAccountStatus(
                        providerId,
                        account.id,
                        if (account.status == AccountStatus.DISABLED) AccountStatus.ACTIVE else AccountStatus.DISABLED,
                    )
                },
            ) {
                Icon(
                    AppIcons.Sliders,
                    contentDescription = if (account.status == AccountStatus.DISABLED) "Enable" else "Disable",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { controller.removeAccount(providerId, account.id) }) {
                Icon(AppIcons.Delete, contentDescription = "Remove account", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun ManualAccountForm(onAdd: (label: String, token: String, cookies: String) -> Unit, onCancel: () -> Unit) {
    var label by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var cookies by remember { mutableStateOf("") }

    Column {
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = label,
            onValueChange = { label = it },
            label = { Text("Label (e.g. Work)") },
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
            label = { Text("Cookies (a=1; b=2, from browser DevTools)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            TextButton(onClick = { onAdd(label.trim(), token.trim(), cookies) }) { Text("Add account") }
        }
    }
}

/** Whether the provider supports embedded-browser login capture. */
fun ProviderConfig.hasCapturePlan(): Boolean = LoginCapturePlans.forProvider(id) != null
