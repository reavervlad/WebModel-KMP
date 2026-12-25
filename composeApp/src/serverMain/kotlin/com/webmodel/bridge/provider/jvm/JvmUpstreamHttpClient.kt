package com.webmodel.bridge.provider.jvm

import com.webmodel.bridge.provider.UpstreamHttpClient
import com.webmodel.bridge.provider.UpstreamResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * JVM upstream HTTP client (shared by Android and Desktop) built on
 * java.net.HttpURLConnection — no extra dependencies, streaming-ready.
 */
class JvmUpstreamHttpClient : UpstreamHttpClient {

    override suspend fun postJson(
        url: String,
        headers: Map<String, String>,
        body: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): UpstreamResponse = withContext(Dispatchers.IO) {
        val conn = open(url, headers, connectTimeoutMs, readTimeoutMs)
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.outputStream.use { it.write(body.encodeToByteArray()) }

            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            UpstreamResponse(status, text)
        } finally {
            conn.disconnect()
        }
    }

    override fun sseLines(
        url: String,
        headers: Map<String, String>,
        body: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): Flow<String> = flow {
        val conn = open(url, headers, connectTimeoutMs, readTimeoutMs)
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.outputStream.use { it.write(body.encodeToByteArray()) }

            val status = conn.responseCode
            if (status !in 200..299) {
                val text = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                emit("data: {\"error\":{\"message\":\"HTTP $status: ${text.take(200).replace('\n', ' ')}\"}}")
                return@flow
            }

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    if (line.isNotEmpty()) emit(line)
                }
            }
        } finally {
            conn.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    private fun open(
        url: String,
        headers: Map<String, String>,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.instanceFollowRedirects = true
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        return conn
    }
}
