package com.webmodel.bridge.core

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.SynchronizedObject
import kotlin.concurrent.synchronized

/**
 * Serializes requests per provider, ported from web-model-bridge `src/core/queue.ts`.
 * Web model endpoints usually allow only one in-flight chat per session, so
 * requests to the same provider are queued FIFO.
 */
class ProviderQueue {

    private val locks = mutableMapOf<String, Mutex>()
    private val mapLock = SynchronizedObject()

    suspend fun <T> enqueue(providerId: String, block: suspend () -> T): T {
        val mutex = synchronized(mapLock) { locks.getOrPut(providerId) { Mutex() } }
        return mutex.withLock { block() }
    }

    val pendingCount: Int get() = synchronized(mapLock) { locks.size }
}
