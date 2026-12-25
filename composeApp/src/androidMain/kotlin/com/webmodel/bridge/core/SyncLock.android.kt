package com.webmodel.bridge.core

actual class SyncLock actual constructor() {
    private val delegate = java.util.concurrent.locks.ReentrantLock()

    actual fun <T> withLock(block: () -> T): T {
        delegate.lock()
        try {
            return block()
        } finally {
            delegate.unlock()
        }
    }
}
