package com.webmodel.bridge.server.jvm

import com.webmodel.bridge.server.HttpRequestHandler
import com.webmodel.bridge.server.HttpServerEngine
import com.webmodel.bridge.server.RawHttpRequest
import com.webmodel.bridge.server.RawHttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Minimal dependency-free HTTP/1.1 server on plain sockets, shared by the
 * Android and Desktop targets (both are JVM).
 *
 * - Keep-alive for regular requests, `Connection: close` semantics for SSE.
 * - `Expect: 100-continue` handled (curl sends it for larger JSON bodies).
 * - One coroutine per connection on Dispatchers.IO.
 */
class JvmHttpServerEngine : HttpServerEngine {

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var actualPort: Int = 0

    override val isRunning: Boolean get() = running.get()
    override val boundPort: Int get() = actualPort

    override suspend fun start(host: String, port: Int, handler: HttpRequestHandler) {
        check(!running.get()) { "server already running" }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(host, port), 64)
        serverSocket = socket
        actualPort = socket.localPort
        running.set(true)

        acceptJob = scope.launch {
            try {
                while (running.get()) {
                    val client = try {
                        socket.accept()
                    } catch (_: Exception) {
                        if (running.get()) continue else break
                    }
                    scope.launch { serve(client, handler) }
                }
            } finally {
                runCatching { socket.close() }
            }
        }
    }

    override fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob = null
        scope.cancel()
        actualPort = 0
    }

    private suspend fun serve(client: Socket, handler: HttpRequestHandler) {
        client.use { socket ->
            socket.tcpNoDelay = true
            socket.soTimeout = 300_000 // idle keep-alive timeout
            val input = BufferedInputStream(socket.getInputStream(), 16 * 1024)
            val output = BufferedOutputStream(socket.getOutputStream(), 16 * 1024)

            while (running.get()) {
                val request = try {
                    readRequest(input, output) ?: return
                } catch (_: IOException) {
                    return
                }
                val keepAlive = request.header("connection")?.lowercase() != "close"

                val response = try {
                    handler.handle(request)
                } catch (_: Throwable) {
                    null
                }

                if (response == null) {
                    writeSimpleResponse(
                        output,
                        500,
                        """{"error":{"message":"internal error","type":"server_error","code":"internal_error"}}""",
                    )
                    output.flush()
                    return
                }

                if (response.events != null) {
                    // SSE: headers without content-length, stream + flush each frame, then close.
                    output.write(
                        buildString {
                            append("HTTP/1.1 200 OK\r\n")
                            append("Server: webmodel-kmp\r\n")
                            response.headers.forEach { (k, v) -> append("$k: $v\r\n") }
                            append("\r\n")
                        }.encodeToByteArray(),
                    )
                    output.flush()
                    val collector = FlowCollector<String> { frame ->
                        output.write(frame.encodeToByteArray())
                        output.flush()
                    }
                    try {
                        response.events.collect(collector)
                    } catch (_: kotlinx.coroutines.CancellationException) {
                        // client went away or handler was cancelled — close quietly
                    } catch (_: Exception) {
                    }
                    return
                }

                val body = response.body
                val head = buildString {
                    append("HTTP/1.1 ${response.status} ${statusText(response.status)}\r\n")
                    append("Server: webmodel-kmp\r\n")
                    response.headers.forEach { (k, v) -> append("$k: $v\r\n") }
                    append("Content-Length: ${body.size}\r\n")
                    append("Connection: ${if (keepAlive) "keep-alive" else "close"}\r\n")
                    append("\r\n")
                }
                output.write(head.encodeToByteArray())
                output.write(body)
                output.flush()

                if (!keepAlive) return
            }
        }
    }

    /** Read one request; handles Expect: 100-continue. Returns null on EOF/closed. */
    private fun readRequest(input: BufferedInputStream, output: BufferedOutputStream): RawHttpRequest? {
        val requestLine = readLine(input) ?: return null
        if (requestLine.isEmpty()) return null
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0]
        val target = parts[1]

        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: return null
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
        }

        // 100-continue: curl waits for this before sending big bodies
        if (headers["expect"]?.lowercase() == "100-continue") {
            output.write("HTTP/1.1 100 Continue\r\n\r\n".encodeToByteArray())
            output.flush()
        }

        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        val body = if (contentLength > 0) {
            val buffer = ByteArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val n = input.read(buffer, read, contentLength - read)
                if (n < 0) throw EOFException("body truncated")
                read += n
            }
            buffer
        } else {
            ByteArray(0)
        }

        // split path + query
        val queryIdx = target.indexOf('?')
        val path = if (queryIdx >= 0) target.substring(0, queryIdx) else target
        val query = if (queryIdx >= 0) {
            target.substring(queryIdx + 1).split('&')
                .filter { it.isNotEmpty() }
                .mapNotNull {
                    val eq = it.indexOf('=')
                    when {
                        eq > 0 -> URLDecoder.decode(it.substring(0, eq), "UTF-8") to
                            URLDecoder.decode(it.substring(eq + 1), "UTF-8")
                        eq == 0 -> null
                        else -> URLDecoder.decode(it, "UTF-8") to ""
                    }
                }.toMap()
        } else {
            emptyMap()
        }

        return RawHttpRequest(method, path, query, headers, body)
    }

    private fun readLine(input: BufferedInputStream): String? {
        val sb = StringBuilder(96)
        var prevCr = false
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            when {
                b == '\n'.code && prevCr -> {
                    sb.setLength(sb.length - 1)
                    return sb.toString()
                }
                b == '\r'.code -> {
                    prevCr = true
                    sb.append('\r')
                }
                else -> {
                    prevCr = false
                    sb.append(b.toChar())
                }
            }
            if (sb.length > 64 * 1024) throw IOException("header line too long")
        }
    }

    private fun writeSimpleResponse(output: BufferedOutputStream, status: Int, json: String) {
        val body = json.encodeToByteArray()
        val head = buildString {
            append("HTTP/1.1 $status ${statusText(status)}\r\n")
            append("Content-Type: application/json\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(head.encodeToByteArray())
        output.write(body)
    }

    private fun statusText(status: Int): String = when (status) {
        200 -> "OK"
        201 -> "Created"
        204 -> "No Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        502 -> "Bad Gateway"
        503 -> "Service Unavailable"
        504 -> "Gateway Timeout"
        else -> "Status"
    }
}

/** True when the port can be bound (JVM implementation, shared by both targets). */
fun jvmProbePortAvailable(host: String, port: Int): Boolean = try {
    val socket = ServerSocket()
    socket.reuseAddress = true
    try {
        socket.bind(InetSocketAddress(host, port), 1)
        true
    } finally {
        socket.close()
    }
} catch (_: Exception) {
    false
}
