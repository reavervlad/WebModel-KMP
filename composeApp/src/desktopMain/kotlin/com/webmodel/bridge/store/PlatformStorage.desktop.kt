package com.webmodel.bridge.store

import java.io.File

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
