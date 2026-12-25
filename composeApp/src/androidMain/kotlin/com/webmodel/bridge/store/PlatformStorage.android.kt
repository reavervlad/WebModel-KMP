package com.webmodel.bridge.store

import android.content.Context
import java.io.File

/** Set from MainApplication/MainActivity before any storage access. */
object AndroidContextHolder {
    lateinit var appContext: Context
    fun init(context: Context) {
        appContext = context.applicationContext
    }
}

actual object PlatformStorage {
    actual fun readConfig(name: String): String? = try {
        val file = File(AndroidContextHolder.appContext.filesDir, name)
        if (file.exists()) file.readText() else null
    } catch (_: Exception) {
        null
    }

    actual fun writeConfig(name: String, content: String) {
        try {
            val dir = AndroidContextHolder.appContext.filesDir
            dir.mkdirs()
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(content)
            tmp.renameTo(File(dir, name))
        } catch (_: Exception) {
            // best-effort persistence; doctor surfaces write failures
        }
    }

    actual fun configDirDescription(): String =
        AndroidContextHolder.appContext.filesDir.absolutePath
}
