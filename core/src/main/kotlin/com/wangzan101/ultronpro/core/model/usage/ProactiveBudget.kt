package com.wangzan101.ultronpro.core.model.usage

import com.wangzan101.ultronpro.core.model.ModelError

/**
 * Daily Token budget for active capabilities (cheap calls issued by the background itself, such as sorting notifications): Total of all service providers, calculated based on local calendar days,
 * The daily budget of the service provider is irrelevant — the use of active capacity is not counted as a service provider, nor does the service provider block active capacity.
 * There is no "no limit": no set, no set, no set, no click on [DEFAULT_DAILY_LIMIT]. Callers should stop quietly and not disturb users.
 *
 * There is also an upper limit based on the number of requests ([callLimit], followed by the Token upper limit): some service providers do not report usage, and failed requests have no usage.
 * At that time, the number of Tokens has always been 0. Just counting the Tokens means there is no upper limit; no one is watching the background calls, so there cannot be no upper limit.
 *
 * Judgment (sorting notifications) only uses [TRIAGE_SHARE_PERCENT]% of the upper limit of each item, stop by yourself first ([triageExhausted]), and leave the rest to the active ability
 * Other low-frequency applications; the hard upper limit that cannot be exceeded for each application is [check] (whole portion).
 */
object ProactiveBudget {
    // A series of decision-making local models, based on 470-700K2KT; models with thinking are many times more.
    // 20,000 is only enough for thirty or forty batches.
    const val DEFAULT_DAILY_LIMIT = 200_000L

    /** The lower limit of the upper limit of daily requests: No matter how small the upper limit of Token is set, it must be at least this many times. */
    const val CALL_LIMIT_FLOOR = 200L

    /**
     * The upper limit of the number of requests per day = the upper limit of Token / this number. According to the actual measurement, about 500 Tokens are determined at one time, and 250 is considered as twice the margin:
     * The service provider that reports usage always reaches the upper limit of Token first; this upper limit only covers the situation where usage is not reported (the number of Tokens is always 0).
     */
    const val TOKENS_PER_CALL_ALLOWANCE = 250L

    /** Determine the usable share (percentage). Token and number of requests are calculated according to this proportion; the rest is reserved for other uses of active capabilities. */
    const val TRIAGE_SHARE_PERCENT = 80L

    /** Which upper limit is used up. */
    enum class Limit { Tokens, Calls }

    /** The maximum number of actual requests sent per day (including retries), totaled by each service provider: follow the Token upper limit [tokenLimit], not less than [CALL_LIMIT_FLOOR]. */
    fun callLimit(tokenLimit: Long): Long = maxOf(CALL_LIMIT_FLOOR, tokenLimit / TOKENS_PER_CALL_ALLOWANCE)

    /** The portion determined to be usable within a certain upper limit [limit]. */
    fun triageShare(limit: Long): Long = limit * TRIAGE_SHARE_PERCENT / 100

    /**
     * When the [tokensToday] Token has been used and sent [callsToday] times today, it will be calculated based on the entire Token upper limit [tokenLimit], whichever item is used up; if it is not used up, it will be null.
     * Use this in full for other purposes; use [triageExhausted] for judgment.
     */
    fun exhausted(tokensToday: Long, callsToday: Long, tokenLimit: Long): Limit? = when {
        !allowed(tokensToday, tokenLimit) -> Limit.Tokens
        !allowed(callsToday, callLimit(tokenLimit)) -> Limit.Calls
        else -> null
    }

    /** Same as [exhausted], but only counts the judgment part ([TRIAGE_SHARE_PERCENT]%): the judgment will stop here. */
    fun triageExhausted(tokensToday: Long, callsToday: Long, tokenLimit: Long): Limit? = when {
        !allowed(tokensToday, triageShare(tokenLimit)) -> Limit.Tokens
        !allowed(callsToday, triageShare(callLimit(tokenLimit))) -> Limit.Calls
        else -> null
    }

    /** The value stored in the setting; if it is not within the [TokenBudgetLimits] range (including no settings), the default value will be used. */
    fun limitOf(stored: Long?): Long = stored?.takeIf(TokenBudgetLimits::valid) ?: DEFAULT_DAILY_LIMIT

    /** Today, [usedToday] is used again; it is stopped at the ceiling and the daily budget of the service provider is the same caliber. */
    fun allowed(usedToday: Long, limit: Long): Boolean = usedToday < limit

    /**
     * [ModelError.ProactiveBudgetExceeded] cannot be thrown when sending again; it is called before each actual request - once at the beginning of a call, and the adapter is in the same call
     * Also adjust before sending the request again (compatible with retry and resending after refreshing the token) (see beforeRetry of [metered]).
     * [callsToday] is the number of requests that have been sent today (including those that have been sent in this call but have not been recorded in the ledger), and it stops at [callLimit] (at this time, [ModelError.ProactiveBudgetExceeded.byCalls] in the error is true).
     * This is the hard upper limit for the whole portion and is shared by all purposes.
     */
    fun check(usedToday: Long, limit: Long, callsToday: Long = 0) {
        if (!allowed(usedToday, limit)) throw ModelError.ProactiveBudgetExceeded(limit, usedToday)
        val calls = callLimit(limit)
        if (!allowed(callsToday, calls)) throw ModelError.ProactiveBudgetExceeded(calls, callsToday, byCalls = true)
    }
}
