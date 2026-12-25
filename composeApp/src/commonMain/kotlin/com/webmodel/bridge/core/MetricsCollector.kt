package com.webmodel.bridge.core

import kotlin.concurrent.SynchronizedObject
import kotlin.concurrent.synchronized

/**
 * In-memory request metrics, ported from web-model-bridge `src/core/metrics.ts`.
 * Keeps the last [maxHistory] requests and computes the same summary shape
 * (totalRequests / successRate / avgLatencyMs / byProvider) as the original.
 */
data class RequestMetric(
    val timestamp: Long,
    val provider: String,
    val model: String,
    val latencyMs: Long,
    val status: String, // "success" | "error"
    val errorCode: String? = null,
    val format: String, // "openai" | "anthropic"
)

data class ProviderMetricSummary(
    val count: Int,
    val successRate: Double,
    val avgLatencyMs: Long,
)

data class MetricsSummary(
    val totalRequests: Int,
    val successRate: Double,
    val avgLatencyMs: Long,
    val byProvider: Map<String, ProviderMetricSummary>,
)

class MetricsCollector(private val maxHistory: Int = 1000) {

    private val metrics = mutableListOf<RequestMetric>()
    private val lock = SynchronizedObject()

    /** Optional observer notified after every record() (used by the dashboard UI). */
    var onChange: (() -> Unit)? = null

    fun record(metric: RequestMetric) {
        synchronized(lock) {
            metrics.add(metric)
            if (metrics.size > maxHistory) {
                metrics.subList(0, metrics.size - maxHistory).clear()
            }
        }
        onChange?.invoke()
    }

    fun getRecent(count: Int = 50): List<RequestMetric> = synchronized(lock) {
        if (count >= metrics.size) metrics.toList() else metrics.subList(metrics.size - count, metrics.size).toList()
    }

    fun getSummary(): MetricsSummary = synchronized(lock) {
        val total = metrics.size
        if (total == 0) {
            return MetricsSummary(0, 0.0, 0, emptyMap())
        }

        val successes = metrics.count { it.status == "success" }
        val avgLatency = metrics.sumOf { it.latencyMs } / total

        data class Agg(var count: Int, var successes: Int, var totalLatency: Long)

        val byProviderAgg = mutableMapOf<String, Agg>()
        for (m in metrics) {
            val agg = byProviderAgg.getOrPut(m.provider) { Agg(0, 0, 0) }
            agg.count++
            if (m.status == "success") agg.successes++
            agg.totalLatency += m.latencyMs
        }

        MetricsSummary(
            totalRequests = total,
            successRate = successes.toDouble() / total,
            avgLatencyMs = avgLatency,
            byProvider = byProviderAgg.mapValues { (_, a) ->
                ProviderMetricSummary(
                    count = a.count,
                    successRate = if (a.count > 0) a.successes.toDouble() / a.count else 0.0,
                    avgLatencyMs = if (a.count > 0) a.totalLatency / a.count else 0,
                )
            },
        )
    }

    fun clear() {
        synchronized(lock) { metrics.clear() }
        onChange?.invoke()
    }
}
