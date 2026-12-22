package com.wangzan101.ultronpro.core.net

import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/**
 * Process level shared 'restricted downgrade': normal zero cost, only if you hit a cooling window like HTTP 429, which is like a follow-up request, will succeed in restoring full speed.
 * The project will be launched in the next year, and will be updated to include "Abidden requests, and give up several times" as "Full-out windows, cross-mission, cross-sub-agent unification, etc."
 *
 * Each key stores the absolute deadline under a monotonic clock. The deadline will still expire naturally when a task is canceled, and subsequent tasks will not inherit an expired cooldown period.
 * Multi-tasks each have the same deadline and share cooling to prevent concurrent tasks from overwhelming the service provider.
 *
 * [providerKey] first use the model name to approximate: different models of the same service provider will calculate cooling separately (more conservative). It is necessary to isolate accurately according to service providers.
 * The identity of the service provider must be passed in all the way. The first version will not be done yet.
 */
internal object RateLimitGovernor {
    private class State {
        @Volatile var cooldownUntilMs = 0L
        @Volatile var consecutive429 = 0
    }

    private val states = ConcurrentHashMap<String, State>()
    private val systemMonotonicMs: () -> Long = { System.nanoTime() / 1_000_000L }
    @Volatile private var nowMs: () -> Long = systemMonotonicMs

    /** Called before sending a request: only wait until the current absolute deadline, and clear it after expiration; return immediately without cooling down (zero overhead). */
    suspend fun awaitClear(providerKey: String) {
        val s = states[providerKey] ?: return
        while (true) {
            val until = s.cooldownUntilMs
            val wait = until - nowMs()
            if (wait <= 0) {
                s.cooldownUntilMs = 0
                return
            }
            delay(wait)
            // Normal delay waits until the cut-off point. Only zero is cleared when no extension is issued, avoiding overlaying another cut-off point that the Accompaniment has just written.
            if (s.cooldownUntilMs == until) {
                s.cooldownUntilMs = 0
                return
            }
        }
    }

    /** How many milliseconds are left in the cooldown of this key; it is 0 when no longer in cooldown. */
    fun remainingMs(providerKey: String): Long =
        states[providerKey]?.let { (it.cooldownUntilMs - nowMs()).coerceAtLeast(0) } ?: 0L

    /** Crash 429: Remember the absolute cooling deadline and return this wait (ms). There is Retry-After following it (upper limit [RETRY_AFTER_CAP], backoff chain zeroed); there is no backoff by consecutive 429 exponentials. */
    fun reportRateLimited(providerKey: String, retryAfterMs: Long?): Long {
        val s = states.computeIfAbsent(providerKey) { State() }
        val wait = if (retryAfterMs != null) {
            s.consecutive429 = 0
            retryAfterMs.coerceIn(MIN_RETRY_AFTER_MS, RETRY_AFTER_CAP)
        } else {
            val n = s.consecutive429 + 1
            s.consecutive429 = n
            backoff(n)
        }
        s.cooldownUntilMs = nowMs() + wait
        return wait
    }

    /** Success (2xx): Clear cooling, continuous 429 resets to zero, return to full speed. */
    fun reportSuccess(providerKey: String) {
        states[providerKey]?.let {
            it.cooldownUntilMs = 0
            it.consecutive429 = 0
        }
    }

    /** For testing: Clear all cooling status and inject monotonic clock. */
    internal fun reset(clock: () -> Long = systemMonotonicMs) {
        states.clear()
        nowMs = clock
    }

    /** Backoff without Retry-After: 1s→2s→4s→8s→16s→32s, and then truncated by [MAX_BACKOFF_MS]. */
    private fun backoff(n: Int): Long {
        var ms = BASE_BACKOFF_MS
        repeat(minOf(n - 1, 6)) { ms *= 2 }
        return minOf(ms, MAX_BACKOFF_MS)
    }

    private const val MIN_RETRY_AFTER_MS = 1_000L
    private const val RETRY_AFTER_CAP = 30_000L
    private const val BASE_BACKOFF_MS = 1_000L
    private const val MAX_BACKOFF_MS = 60_000L
}
