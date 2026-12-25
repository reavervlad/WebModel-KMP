package com.webmodel.bridge.core

/**
 * Simple blocking monitor lock (expect/actual). Both current targets are JVM,
 * but commonMain cannot use java.util.concurrent directly.
 */
expect class SyncLock() {
    fun <T> withLock(block: () -> T): T
}
