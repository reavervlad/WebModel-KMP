package com.webmodel.bridge.app

actual object PlatformInfo {
    actual val platformLabel: String = "desktop"
    actual val osDescription: String =
        System.getProperty("os.name") + " " + System.getProperty("os.version") +
            " (" + System.getProperty("os.arch") + ")"
    actual val runtimeVersion: String =
        "Java " + System.getProperty("java.version") + " — " +
            System.getProperty("java.vm.name")
}
