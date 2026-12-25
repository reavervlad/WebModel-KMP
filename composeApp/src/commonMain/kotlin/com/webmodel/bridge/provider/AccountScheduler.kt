package com.webmodel.bridge.provider

import com.webmodel.bridge.core.nowEpochMs
import kotlinx.serialization.Serializable

/**
 * Multi-account load balancing for a provider's captured web sessions.
 *
 * Ported from Chat2API-WXS `src/main/proxy/loadbalancer.ts` and
 * `accountConcurrency.ts`, adapted to this bridge's provider-first model:
 * accounts belong to one provider, the strategy is per provider, and
 * selection prefers accounts that still have free concurrency slots.
 *
 * Simplification: instead of FIFO-queueing requests on busy accounts, the
 * selector prefers accounts with free slots and falls back to any healthy
 * account when all are busy (the per-account failure tracker plus the
 * router's retries already spread load in that case).
 */
class AccountManager {

    data class RuntimeStats(
        var requestCount: Long = 0L,
        var lastUsedMs: Long = 0L,
        var inFlight: Int = 0,
    )

    private data class Failure(
        var count: Int = 0,
        var lastFailMs: Long = 0L,
    )

    /** Result handed to the request path. */
    data class Selection(val account: WebAccount)

    private val stats = HashMap<String, RuntimeStats>()
    private val failures = HashMap<String, Failure>()
    private val roundRobinIndex = HashMap<String, Int>()

    companion object {
        /** Chat2API-WXS thresholds: 3 failures → skip, 60 s → recover. */
        const val FAIL_THRESHOLD = 3
        const val RECOVERY_MS = 60_000L
    }

    /** Stats of one account for the UI (merged with the persisted snapshot). */
    fun statsOf(account: WebAccount): RuntimeStats =
        stats.getOrPut(account.id) { RuntimeStats(requestCount = account.requestCount) }

    fun inFlightOf(accountId: String): Int = stats[accountId]?.inFlight ?: 0

    /**
     * Pick the next account for [provider] under its strategy. Accounts in
     * failure state (unless strategy [AccountStrategy.FAILOVER] exhausts the
     * healthy set), disabled/expired ones and accounts past their daily
     * limit are skipped. Returns null when there is nothing usable.
     */
    fun selectAccount(provider: ProviderConfig): Selection? {
        val usable = provider.accounts.filter { isSelectable(it, provider) }
        if (usable.isEmpty()) return null

        // Prefer accounts with free concurrency slots (Chat2API-WXS idea).
        val free = usable.filter { inFlightOf(it.id) < maxConcurrency(provider) }
        val pool = if (free.isNotEmpty()) free else usable

        val chosen = when (provider.strategy) {
            AccountStrategy.ROUND_ROBIN -> roundRobin(provider.id, pool)
            AccountStrategy.LEAST_USED -> pool.minWith(
                compareBy({ statsOf(it).requestCount }, { statsOf(it).lastUsedMs }),
            )
            AccountStrategy.RANDOM -> pool.random()
            AccountStrategy.FAILOVER -> pool.firstOrNull { !isInFailure(it.id) } ?: pool.first()
        }
        return Selection(chosen)
    }

    /**
     * Record the outcome of a request served with [accountId]: clears or
     * bumps failure counters, maintains usage stats and the in-flight slot.
     * `expired` additionally flags the account EXPIRED (401/403 upstream).
     */
    fun reportResult(
        provider: ProviderConfig,
        accountId: String,
        success: Boolean,
        expired: Boolean = false,
    ) {
        val s = stats.getOrPut(accountId) { RuntimeStats() }
        s.inFlight = (s.inFlight - 1).coerceAtLeast(0)
        if (success) {
            s.requestCount += 1
            s.lastUsedMs = nowEpochMs()
            failures.remove(accountId)
        } else {
            val f = failures.getOrPut(accountId) { Failure() }
            f.count += 1
            f.lastFailMs = nowEpochMs()
            if (expired) {
                provider.accounts.firstOrNull { it.id == accountId }?.let { /* status flipped by controller */ }
            }
        }
    }

    /** Account became active for a new request (occupies a concurrency slot). */
    fun begin(accountId: String) {
        stats.getOrPut(accountId) { RuntimeStats() }.inFlight += 1
    }

    fun markFailed(accountId: String) {
        val f = failures.getOrPut(accountId) { Failure() }
        f.count += 1
        f.lastFailMs = nowEpochMs()
    }

    private fun isSelectable(account: WebAccount, provider: ProviderConfig): Boolean {
        if (!account.isActive) return false
        if (provider.strategy != AccountStrategy.FAILOVER && isInFailure(account.id)) return false
        val limit = if (account.dailyLimit > 0) account.dailyLimit else provider.dailyLimitPerAccount
        return limit <= 0 || statsOf(account).requestCount < limit
    }

    private fun isInFailure(accountId: String): Boolean {
        val f = failures[accountId] ?: return false
        if (nowEpochMs() - f.lastFailMs > RECOVERY_MS) {
            failures.remove(accountId)
            return false
        }
        return f.count >= FAIL_THRESHOLD
    }

    private fun roundRobin(providerId: String, pool: List<WebAccount>): WebAccount {
        val idx = roundRobinIndex[providerId] ?: 0
        val chosen = pool[idx % pool.size]
        roundRobinIndex[providerId] = (idx + 1) % pool.size
        return chosen
    }

    private fun maxConcurrency(provider: ProviderConfig): Int = provider.maxConcurrency.coerceAtLeast(1)
}
