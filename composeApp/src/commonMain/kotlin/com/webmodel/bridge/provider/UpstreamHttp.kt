package com.webmodel.bridge.provider

import kotlinx.coroutines.flow.Flow

/**
 * Platform HTTP client abstraction for calling OpenAI-compatible upstreams.
 * The JVM implementation (shared by Android and Desktop) uses
 * java.net.HttpURLConnection with no extra dependencies.
 */
interface UpstreamHttpClient {

    /** POST a JSON body and read the whole response. */
    suspend fun postJson(
        url: String,
        headers: Map<String, String>,
        body: String,
        connectTimeoutMs: Int = 15_000,
        readTimeoutMs: Int = 300_000,
    ): UpstreamResponse

    /**
     * POST a JSON body and stream the raw SSE response lines
     * (line breaks stripped, empty lines skipped).
     */
    fun sseLines(
        url: String,
        headers: Map<String, String>,
        body: String,
        connectTimeoutMs: Int = 15_000,
        readTimeoutMs: Int = 300_000,
    ): Flow<String>
}

class UpstreamResponse(
    val status: Int,
    val body: String,
)

expect fun createUpstreamHttpClient(): UpstreamHttpClient
