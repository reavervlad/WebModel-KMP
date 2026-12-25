package com.webmodel.bridge.server

import kotlinx.coroutines.flow.Flow

/** A parsed HTTP request, engine-agnostic. Header keys are lower-cased. */
class RawHttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    fun header(name: String): String? = headers[name.lowercase()]
}

/** A fully-buffered HTTP response. */
class RawHttpResponse private constructor(
    val status: Int,
    val headers: Map<String, String>,
    val body: ByteArray,
    val events: Flow<String>?,
) {
    companion object {
        fun full(status: Int, headers: Map<String, String> = emptyMap(), body: ByteArray = ByteArray(0)): RawHttpResponse =
            RawHttpResponse(status, headers, body, null)

        fun json(status: Int, json: String, extraHeaders: Map<String, String> = emptyMap()): RawHttpResponse =
            RawHttpResponse(
                status,
                extraHeaders + mapOf("Content-Type" to "application/json"),
                json.encodeToByteArray(),
                null,
            )

        /** Server-sent-events response: events are complete SSE frames, streamed + flushed. */
        fun sse(events: Flow<String>): RawHttpResponse =
            RawHttpResponse(
                200,
                mapOf(
                    "Content-Type" to "text/event-stream",
                    "Cache-Control" to "no-cache",
                    "Connection" to "close",
                ),
                ByteArray(0),
                events,
            )
    }
}

/** Suspended request handler implemented by [BridgeServer]. */
fun interface HttpRequestHandler {
    suspend fun handle(request: RawHttpRequest): RawHttpResponse
}

/** Minimal HTTP server engine (JVM implementation shared by Android + Desktop). */
interface HttpServerEngine {
    val isRunning: Boolean
    val boundPort: Int

    /** Bind and serve until [stop]; returns on bind failure with an exception. */
    suspend fun start(host: String, port: Int, handler: HttpRequestHandler)

    fun stop()
}

expect fun createHttpServerEngine(): HttpServerEngine

/** True when the TCP port can be bound (used by the doctor + auto port-find). */
expect fun probePortAvailable(host: String, port: Int): Boolean
