package com.webmodel.bridge.app

import android.os.Build

actual object PlatformInfo {
    actual val platformLabel: String = "android"
    actual val osDescription: String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    actual val runtimeVersion: String = "Android Runtime (ART) — ${System.getProperty("java.vm.name", "ART")}"
}
