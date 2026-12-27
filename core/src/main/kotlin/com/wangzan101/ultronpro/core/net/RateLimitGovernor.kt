package com.wangzan101.ultronpro.core.net

import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-level sharing "throttling downgrade": normal zero overhead, only triggers a cooldown window for subsequent requests when HTTP 429 is hit, and full speed is restored upon success.
 * Upgrade "reject requests by request, abandon after a few attempts" to "cross-task, cross-sub-agent unified traffic restriction windows."
 *
 * Absolute cutoff time under each key storage monotone clock. When a task is canceled, the deadline will still naturally expire, and subsequent tasks will not carry over an expired cooldown period.
 * Multitasking has the same deadline, similar to shared cooldowns, preventing concurrent tasks from collapsing service providers together.
 *
 * [providerKey] First, approximate with model names: different models from the same provider will each calculate cooldown (conservative). Precise isolation by service provider,
 * The identity of the service provider must be passed all the way in; the first edition is not done for now.
 */
internal object RateLimitGovernor {
    private class State {
        @Volatile var cooldownUntilMs = 0L
        @Volatile var consecutive429 = 0
    }

    private val states = ConcurrentHashMap<String, State>()
    private val systemMonotonicMs: () -> Long = { System.nanoTime() / 1_000_000L }
    @Volatile private var nowMs: () -> Long = systemMonotonicMs

    /** Call before request: only wait until the current absolute cutoff time, reset after expiration; No immediate return during cooling (zero overhead). */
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
            // Normal delay waits until the cutoff point. Reset only when there is no concurrency to extend cooldown, avoiding overwriting a later cutoff point just written by another coroutine.
            if (s.cooldownUntilMs == until) {
                s.cooldownUntilMs = 0
                return
            }
        }
    }

    /** How many milliseconds of cooldown is left for this key; Not cooled to 0. */
    fun remainingMs(providerKey: String): Long =
        states[providerKey]?.let { (it.cooldownUntilMs - nowMs()).coerceAtLeast(0) } ?: 0L

    /** Crash 429: Record the absolute cooldown expiration and return to this wait (ms). If there is Retry-After, follow it (upper limit [RETRY_AFTER_CAP], backward chain reset to zero); There was no consecutive retreat of the 429 index. */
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

    /** Success (2xx): Cooldown cleared, consecutive 429 reset to zero, then returned to full speed. */
    fun reportSuccess(providerKey: String) {
        states[providerKey]?.let {
            it.cooldownUntilMs = 0
            it.consecutive429 = 0
        }
    }

    /** For testing: Clear all cooling states and inject monotone clocks. */
    internal fun reset(clock: () -> Long = systemMonotonicMs) {
        states.clear()
        nowMs = clock
    }

    /** Evasion without Retry-After: 1s→2s→4s→8s→16s→32s, then cut off by [MAX_BACKOFF_MS]. */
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
