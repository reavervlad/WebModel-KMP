package com.webmodel.bridge.server

import com.webmodel.bridge.server.jvm.JvmHttpServerEngine
import com.webmodel.bridge.server.jvm.jvmProbePortAvailable

actual fun createHttpServerEngine(): HttpServerEngine = JvmHttpServerEngine()

actual fun probePortAvailable(host: String, port: Int): Boolean =
    jvmProbePortAvailable(host, port)
