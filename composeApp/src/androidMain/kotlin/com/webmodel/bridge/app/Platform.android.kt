package com.webmodel.bridge.app

import android.content.Context
import android.os.Build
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

/** Holds the application context for platform actuals. */
object AndroidPlatform {
    lateinit var appContext: Context
    fun init(context: Context) {
        appContext = context.applicationContext
    }
}

actual fun nowEpochMs(): Long = System.currentTimeMillis()

actual fun createUpstreamHttpClient(): UpstreamHttpClient = JvmUpstreamHttpClient()

actual fun createHttpServerEngine(): HttpServerEngine = JvmHttpServerEngine()

actual fun probePortAvailable(host: String, port: Int): Boolean =
    jvmProbePortAvailable(host, port)

actual object PlatformInfo {
    actual val platformLabel: String = "android"
    actual val osDescription: String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    actual val runtimeVersion: String = "Android Runtime (ART) — ${System.getProperty("java.vm.name", "ART")}"
}

actual object PlatformStorage {
    actual fun readConfig(name: String): String? = try {
        val file = File(AndroidPlatform.appContext.filesDir, name)
        if (file.exists()) file.readText() else null
    } catch (_: Exception) {
        null
    }

    actual fun writeConfig(name: String, content: String) {
        try {
            val dir = AndroidPlatform.appContext.filesDir
            dir.mkdirs()
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(content)
            tmp.renameTo(File(dir, name))
        } catch (_: Exception) {
            // best-effort persistence; doctor surfaces write failures
        }
    }

    actual fun configDirDescription(): String =
        AndroidPlatform.appContext.filesDir.absolutePath
}
