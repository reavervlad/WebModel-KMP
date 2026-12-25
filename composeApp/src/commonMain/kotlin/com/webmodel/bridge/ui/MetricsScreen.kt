package com.webmodel.bridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.core.nowEpochMs

/** Metrics summary + recent request log (mirrors /webmodel/metrics + /webmodel/logs). */
@Composable
fun MetricsScreen(controller: BridgeController) {
    val summary by controller.metricsSummary.collectAsState()
    val logs by controller.recentLogs.collectAsState()

    LazyColumn {
        item {
            SectionCard("Summary") {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    MetricCell("Requests", "${summary.totalRequests}", Modifier.weight(1f))
                    MetricCell(
                        "Success rate",
                        if (summary.totalRequests == 0) "—" else "${(summary.successRate * 100).toInt()}%",
                        Modifier.weight(1f),
                    )
                    MetricCell(
                        "Avg latency",
                        if (summary.totalRequests == 0) "—" else "${summary.avgLatencyMs} ms",
                        Modifier.weight(1f),
                    )
                }
            }
        }

        if (summary.byProvider.isNotEmpty()) {
            item {
                Spacer(Modifier.padding(5.dp))
                SectionCard("By provider") {
                    summary.byProvider.forEach { (id, p) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(
                                id,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1.2f),
                            )
                            Text(
                                "${p.count} req",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${(p.successRate * 100).toInt()}%",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${p.avgLatencyMs} ms",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.padding(5.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Recent requests (last ${logs.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = { controller.clearMetrics() }) { Text("Clear") }
            }
        }

        if (logs.isEmpty()) {
            item { EmptyHint("No requests recorded yet.") }
        } else {
            items(logs.reversed(), key = { "${it.timestamp}-${it.provider}-${it.model}" }) { m ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) {
                    Text(
                        formatTime(m.timestamp),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        // m.model is already the fully-qualified "provider/model" id
                        m.model,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1.4f),
                    )
                    Text(
                        "${m.latencyMs} ms",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(0.7f),
                    )
                    Text(
                        m.status,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (m.status == "success") MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(0.7f),
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatTime(epochMs: Long): String {
    val totalSec = (nowEpochMs() - epochMs) / 1000
    return when {
        totalSec < 60 -> "${totalSec}s ago"
        totalSec < 3600 -> "${totalSec / 60}m ago"
        else -> "${totalSec / 3600}h ago"
    }
}
