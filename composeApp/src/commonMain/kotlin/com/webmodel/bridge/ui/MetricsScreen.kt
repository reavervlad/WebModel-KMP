package com.webmodel.bridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.webmodel.bridge.app.BridgeController
import com.webmodel.bridge.core.nowEpochMs

/** Metrics summary + recent request log (mirrors /webmodel/metrics + /webmodel/logs). */
@Composable
fun MetricsScreen(controller: BridgeController) {
    val summary by controller.metricsSummary.collectAsState()
    val logs by controller.recentLogs.collectAsState()
    val maxCount = summary.byProvider.values.maxOfOrNull { it.count } ?: 0

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionHeader("Summary")
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("${summary.totalRequests}", "Requests", Modifier.weight(1f))
                StatTile(
                    if (summary.totalRequests == 0) "—" else "${(summary.successRate * 100).toInt()}%",
                    "Success",
                    Modifier.weight(1f),
                    accent = AppStyle.GradientViolet,
                )
                StatTile(
                    if (summary.totalRequests == 0) "—" else "${summary.avgLatencyMs} ms",
                    "Avg latency",
                    Modifier.weight(1f),
                )
            }
        }

        if (summary.byProvider.isNotEmpty()) {
            item {
                Spacer(Modifier.height(8.dp))
                SectionHeader("By provider")
                Spacer(Modifier.height(8.dp))
                GlassCard {
                    summary.byProvider.forEach { (id, p) ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    id,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                    color = AppStyle.TextHi,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "${p.count} req · ${(p.successRate * 100).toInt()}% · ${p.avgLatencyMs} ms",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AppStyle.TextMid,
                                )
                            }
                            Spacer(Modifier.height(5.dp))
                            if (maxCount > 0) {
                                GradientProgressBar(p.count.toFloat() / maxCount)
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            SectionHeader("Recent requests", action = {
                TextButton(onClick = { controller.clearMetrics() }) {
                    Text("Clear", color = AppStyle.Error)
                }
            })
            Spacer(Modifier.height(8.dp))
        }

        if (logs.isEmpty()) {
            item { GlassCard { EmptyHint("No requests recorded yet.") } }
        } else {
            items(logs.reversed(), key = { "${it.timestamp}-${it.provider}-${it.model}" }) { m ->
                GlassCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            formatTime(m.timestamp),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = AppStyle.TextDim,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            // m.model is already the fully-qualified "provider/model" id
                            m.model,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = AppStyle.TextMid,
                            modifier = Modifier.weight(2.2f),
                        )
                        Text(
                            "${m.latencyMs} ms",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppStyle.TextDim,
                            modifier = Modifier.weight(0.7f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Pill(
                            m.status,
                            if (m.status == "success") AppStyle.Success else AppStyle.Error,
                            filled = true,
                            dot = false,
                        )
                    }
                }
            }
        }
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
