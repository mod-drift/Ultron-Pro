package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.net.ProxyFailure
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelErrors
import kotlin.random.Random

/**
 * If a model call encounters a temporary failure, should you try again, and how long should you wait? Temporary failures: rate limiting (429), server error (5xx), unable to connect / disconnected / timeout,
 * Streaming replies break before the connection is closed (at this point, the reply hasn't been added to the history yet, and no tools have been executed, so resending is safe).
 * Other errors (Key, quota, model name, content rejected, other 4xx, cannot parse) are the same and do not retry; Excessive context lengths are handled by compression.
 * If you have a rate limiter with Retry-After, just wait for it (there is a cap); The rest are regressed exponentially with jitter, and each call can retry [maxRetries] times.
 * There is a total limit to the time spent waiting for retry in a task [taskWaitBudgetMs] (default 5 minutes, just a safety net): if you make another error after use, just hand it over without waiting.
 * Pure function: jitter is given by [jitter] to (0:1), and in testing, it is replaced with a fixed value.
 */
class RetryPolicy(
    val maxRetries: Int = 3,
    private val baseMs: Long = 1_000,
    private val maxBackoffMs: Long = 8_000,
    private val retryAfterCapMs: Long = 30_000,
    /** The maximum sum of all retries waiting in a single task. */
    val taskWaitBudgetMs: Long = 5 * 60_000,
    private val jitter: () -> Double = { Random.nextDouble() },
) {
    init {
        require(maxRetries >= 0 && baseMs > 0 && maxBackoffMs >= baseMs && retryAfterCapMs >= MIN_RETRY_AFTER_MS && taskWaitBudgetMs >= 0)
    }

    /**
     * This call has retried [retriesSoFar] times and then encountered [[e], so this task has waited [waitedInTaskMs]: returns the number of milliseconds to wait before retrying;
     * Should not be retried (not a temporary failure, count up, waiting this time to exceed the task's waiting limit) is null.
     * [maxRetries] can be temporarily pushed down during this call (if there is a next member in the group, the same member only needs to be tried once).
     */
    fun delayFor(e: Throwable, retriesSoFar: Int, waitedInTaskMs: Long = 0, maxRetries: Int = this.maxRetries): Long? {
        if (retriesSoFar >= maxRetries || !transient(e)) return null
        val wait = (e as? ModelError.RateLimited)?.retryAfterMs?.coerceIn(MIN_RETRY_AFTER_MS, retryAfterCapMs) ?: run {
            val ceiling = minOf(maxBackoffMs, baseMs shl minOf(retriesSoFar, 20))
            // Half fixed, half random: several tasks that go wrong at the same time won't overlap at the same time
            ceiling / 2 + (ceiling / 2 * jitter().coerceIn(0.0, 1.0)).toLong()
        }
        return wait.takeIf { waitedInTaskMs + it <= taskWaitBudgetMs }
    }

    companion object {
        private const val MIN_RETRY_AFTER_MS = 1_000L

        /** No retry: If an error occurs, hand it over (if a lightweight model makes an error, this step is directly asked to the main model). */
        val NONE = RetryPolicy(maxRetries = 0)

        /** A temporary glitch might be resolved by sending the same request again later. */
        fun transient(e: Throwable): Boolean = ModelErrors.transient(e)

        /** The name of this failure in the runtime log. */
        fun label(e: Throwable): String = when (e) {
            is ModelError.RateLimited -> "rate_limited"
            is ModelError.Network -> "network"
            is ModelError.StreamCut -> "stream_cut"
            is ModelError.BadResponse -> if (e.inStream) "stream_bad_response" else "BadResponse"
            is ModelError.Server -> "server_${e.status}"
            is ModelError.Proxy -> if (e.failure == ProxyFailure.Unreachable) "proxy_unreachable" else "proxy_auth"
            else -> e::class.simpleName.orEmpty()
        }
    }
}
