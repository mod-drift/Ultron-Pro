package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.net.RateLimitGovernor
import kotlinx.coroutines.delay

/**
 * Should we try again for a temporary fault on the same model in a single call, and how long should we wait? The main task loop ([ModelCaller]) and the front end ([[RetryingChatModel]) share this portion,
 * Do not write each one's own style.
 *
 * - Rate limiting (429) is recorded in process-level cooldown ([RateLimitGovernor]), other tasks, foreground, sub-agents, etc.; Before the next post, wait [beforeSend] enough, no other sleep.
 *   If there are other members or backup players available for swapping ([hasNext]), only one chance is given; if Retry-After exceeds [RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS], they are directly traded;
 *   Next time you call the model at the beginning, it will be cooled for this long; if there are others who won't have to wait so long, replace it first ([skipCooling]).
 * - For other temporary failures (5xx, network, stream disconnection, broken frames in streams, proxy connection failure), use [RetryPolicy.delayFor] to avoid them, and use [pause], etc.
 * - All receivers [RetryPolicy.taskWaitBudgetMs] pipes: how long has the caller waited for this round?
 */
internal class ModelRetry(
    private val policy: RetryPolicy,
    private val maxRetries: Int = policy.maxRetries,
    private val hasNext: Boolean = false,
) {
    /** This call has been retried several times on this model. */
    var retries = 0
        private set

    /** After [e] is left, the milliseconds to wait before trying again; No more attempts (not a temporary failure, number of attempts, or waiting limit) are null. [waited] is the time that has been waited for this round to retry. */
    fun waitAfter(e: ModelError, model: String, waited: Long): Long? {
        val wait = if (e is ModelError.RateLimited) {
            val wait = RateLimitGovernor.reportRateLimited(model, e.retryAfterMs)
            val withinRetryLimit = retries < maxRetries && (!hasNext || retries < RATE_LIMIT_FAILOVER_RETRIES)
            val withinWaitLimit = !hasNext || wait <= RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS
            if (!withinRetryLimit || !withinWaitLimit || waited + wait > policy.taskWaitBudgetMs) return null
            wait
        } else {
            policy.delayFor(e, retries, waited, maxRetries) ?: return null
        }
        retries += 1
        return wait
    }

    /** Wait for [waitAfter] time: the cooldown for current limiting is from [beforeSend] before the next release, and here only the rest wait for evasion. The cancellation of coroutines is thus complete. */
    suspend fun pause(e: ModelError, wait: Long) {
        if (e !is ModelError.RateLimited) delay(wait)
    }

    companion object {
        /** Later, when group members or backup are available, the current model is given only one 429 retry chance, avoiding exhausting the budget during single-model cooling. */
        private const val RATE_LIMIT_FAILOVER_RETRIES = 1
        /** If there are still group members or backup swaps later, after this Retry-After period, switch directly. */
        private const val RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS = 5_000L

        /**
         * [model] needs to wait longer than [RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS], and the following [later] has cooldowns that do not exceed this section: Let's not wait for it first, ask the next one.
         * Later cooldowns are not skipped when waiting longer, so you don't have to switch to the one that waits longer.
         */
        fun skipCooling(model: String, later: List<String>): Boolean =
            RateLimitGovernor.remainingMs(model) > RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS &&
                later.any { RateLimitGovernor.remainingMs(it) <= RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS }

        /** Before requesting: If this model hits 429, wait for the global cooldown window to pass (if not cooled, it will return immediately). */
        suspend fun beforeSend(model: String) = RateLimitGovernor.awaitClear(model)

        /** Request successful: Clear cooldown for this model. */
        fun succeeded(model: String) = RateLimitGovernor.reportSuccess(model)
    }
}
