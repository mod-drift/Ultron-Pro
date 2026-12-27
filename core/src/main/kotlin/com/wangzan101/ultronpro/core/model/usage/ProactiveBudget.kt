package com.wangzan101.ultronpro.core.model.usage

import com.wangzan101.ultronpro.core.model.ModelError

/**
 * Daily token budget for active capabilities (cheap calls sent by the backend, such as notification sorting): Calculated by all service providers based on local calendar days,
 * It is unrelated to the service provider's daily budget—the amount of proactive capability used does not count toward the service provider, and the service provider's proactive capability does not block it.
 * No "No Restrictions": If not set or set incorrectly, set it to [DEFAULT_DAILY_LIMIT]. After use, the call should be quietly stopped and not disturb the user.
 *
 * There is also a limit calculated by the number of requests ([callLimit], following the token limit): some providers do not report usage, and failed requests also have no usage,
 * At that time, the number of tokens was always zero, so counting only by tokens equaled no upper limit; Backend calls are unwatched and cannot be without limits.
 *
 * Decisions (for notification sorting) only use [[TRIAGE_SHARE_PERCENT]% of each item's upper limit, pause yourself ([triageExhausted]), and leave the rest to active ability
 * Other low-frequency applications; The hard limit that cannot be crossed for any purpose is [check] (the whole amount).
 */
object ProactiveBudget {
    // On real machines (without thinking local models), including critical and definite prompts, the test yields 470–700 tokens; Thinking models will be several times more numerous.
    // 20,000 yuan is only enough for 30 to 40 batches.
    const val DEFAULT_DAILY_LIMIT = 200_000L

    /** Minimum daily request limit: No matter how small the token limit is, it will be at least this many times. */
    const val CALL_LIMIT_FLOOR = 200L

    /**
     * Daily request limit = Token limit / this number. In actual tests, the single judgment is about 500 tokens; at 250, that's twice the margin:
     * Service providers who report usage always reach the token cap first; This limit only covers usage without reporting (the number of tokens remains zero).
     */
    const val TOKENS_PER_CALL_ALLOWANCE = 250L

    /** Determine the usable share (percentage), Tokens, and number of requests each calculated according to this ratio; The remainder is reserved for other uses of proactive capabilities. */
    const val TRIAGE_SHARE_PERCENT = 80L

    /** Which item is the upper limit used up? */
    enum class Limit { Tokens, Calls }

    /** The maximum number of requests actually sent per day (including retrys), combined by service provider: follows the token limit [tokenLimit], not less than [CALL_LIMIT_FLOOR]. */
    fun callLimit(tokenLimit: Long): Long = maxOf(CALL_LIMIT_FLOOR, tokenLimit / TOKENS_PER_CALL_ALLOWANCE)

    /** The one in a certain upper limit [limit] that is considered usable. */
    fun triageShare(limit: Long): Long = limit * TRIAGE_SHARE_PERCENT / 100

    /**
     * If you have used [tokensToday] Tokens today and issued [[callsToday] times, count as the full token limit of [tokenLimit] to see which item has been used up; None of them are used up to null.
     * For other uses, use this as a whole; Determination is [triageExhausted].
     */
    fun exhausted(tokensToday: Long, callsToday: Long, tokenLimit: Long): Limit? = when {
        !allowed(tokensToday, tokenLimit) -> Limit.Tokens
        !allowed(callsToday, callLimit(tokenLimit)) -> Limit.Calls
        else -> null
    }

    /** Same as [exhausted], but only counts the determination ([[TRIAGE_SHARE_PERCENT]%): The judgment stops at this point. */
    fun triageExhausted(tokensToday: Long, callsToday: Long, tokenLimit: Long): Limit? = when {
        !allowed(tokensToday, triageShare(tokenLimit)) -> Limit.Tokens
        !allowed(callsToday, triageShare(callLimit(tokenLimit))) -> Limit.Calls
        else -> null
    }

    /** Set the stored values; If not within the [TokenBudgetLimits] range (including no setting), use the default value. */
    fun limitOf(stored: Long?): Long = stored?.takeIf(TokenBudgetLimits::valid) ?: DEFAULT_DAILY_LIMIT

    /** Can you send again when [usedToday] is used today? Stop when you reach the limit, and use the same daily budget as the service provider. */
    fun allowed(usedToday: Long, limit: Long): Boolean = usedToday < limit

    /**
     * Cannot be sent again when throwing [ModelError.ProactiveBudgetExceeded]; Each actual request precall — one call at the beginning of each call, and the adapter is in the same call
     * Resend requests (compatible with retry, resend after refreshing tokens) are also called before (see beforeRetry in [metered].
     * [callsToday] is the number of requests sent today (including those already issued in this call but not yet recorded in the ledger), stopping at [callLimit] (in this case, the error [ModelError.ProactiveBudgetExceeded.byCalls] is true).
     * This is a hard limit for the entire set, shared by all uses.
     */
    fun check(usedToday: Long, limit: Long, callsToday: Long = 0) {
        if (!allowed(usedToday, limit)) throw ModelError.ProactiveBudgetExceeded(limit, usedToday)
        val calls = callLimit(limit)
        if (!allowed(callsToday, calls)) throw ModelError.ProactiveBudgetExceeded(calls, callsToday, byCalls = true)
    }
}
