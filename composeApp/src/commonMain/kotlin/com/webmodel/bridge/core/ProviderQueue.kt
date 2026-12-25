package com.webmodel.bridge.core

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes requests per provider, ported from web-model-bridge `src/core/queue.ts`.
 * Web model endpoints usually allow only one in-flight chat per session, so
 * requests to the same provider are queued FIFO.
 */
class ProviderQueue {

    private val locks = mutableMapOf<String, Mutex>()
    private val mapLock = SyncLock()

    suspend fun <T> enqueue(providerId: String, block: suspend () -> T): T {
        val mutex = mapLock.withLock { locks.getOrPut(providerId) { Mutex() } }
        return mutex.withLock { block() }
    }

    val pendingCount: Int get() = mapLock.withLock { locks.size }
}
