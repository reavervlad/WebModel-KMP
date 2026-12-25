package com.webmodel.bridge.app

import com.webmodel.bridge.core.nowEpochMs
import com.webmodel.bridge.provider.UpstreamHttpClient
import com.webmodel.bridge.provider.jvm.JvmUpstreamHttpClient
import com.webmodel.bridge.server.HttpServerEngine
import com.webmodel.bridge.server.createHttpServerEngine
import com.webmodel.bridge.server.jvm.JvmHttpServerEngine
import com.webmodel.bridge.server.jvm.jvmProbePortAvailable
import com.webmodel.bridge.server.probePortAvailable
import com.webmodel.bridge.store.PlatformStorage
import java.io.File

actual fun nowEpochMs(): Long = System.currentTimeMillis()

actual fun createUpstreamHttpClient(): UpstreamHttpClient = JvmUpstreamHttpClient()

actual fun createHttpServerEngine(): HttpServerEngine = JvmHttpServerEngine()

actual fun probePortAvailable(host: String, port: Int): Boolean =
    jvmProbePortAvailable(host, port)

actual object PlatformInfo {
    actual val platformLabel: String = "desktop"
    actual val osDescription: String =
        System.getProperty("os.name") + " " + System.getProperty("os.version") +
            " (" + System.getProperty("os.arch") + ")"
    actual val runtimeVersion: String =
        "Java " + System.getProperty("java.version") + " — " +
            System.getProperty("java.vm.name")
}

actual object PlatformStorage {
    private val configDir: File
        get() = File(System.getProperty("user.home"), ".webmodel")

    actual fun readConfig(name: String): String? = try {
        val file = File(configDir, name)
        if (file.exists()) file.readText() else null
    } catch (_: Exception) {
        null
    }

    actual fun writeConfig(name: String, content: String) {
        try {
            configDir.mkdirs()
            val tmp = File(configDir, "$name.tmp")
            tmp.writeText(content)
            tmp.renameTo(File(configDir, name))
        } catch (_: Exception) {
            // best-effort persistence; doctor surfaces write failures
        }
    }

    actual fun configDirDescription(): String = configDir.absolutePath
}
