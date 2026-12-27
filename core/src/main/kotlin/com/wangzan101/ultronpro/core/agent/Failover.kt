package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelErrors

/**
 * Decision to switch the main model chain (Project 3): If the main model fails at this step, should you switch to the next one on the chain and which one? Pure functions, convenient for single measurements.
 * Principle: If the error lies in this model or account (Key, limit, model name, not activated, unsupported tools, package eligibility), retrying won't help—change immediately;
 * For temporary failures (rate limiting, 5xx, network, stream interruptions or bad content received in the stream, proxy connection failure), [RetryPolicy] first retry on the same model,
 * [ModelCaller.complete] After giving up, go to here and switch to the next one as well. Content rejected, entire replies unresolved, thinking intensity refused to change
 * (Changing models usually looks the same; If the context is too long, it will be compressed accordingly), and hand it over as is. The failure explanation is consistent with the case without backup.
 */
internal object Failover {
    /**
     * [e] is the error causing the [fromIndex] model to fail on-chain. Returns the next index to be tested, not null.
     */
    fun nextIndex(e: ModelError, fromIndex: Int, chainSize: Int): Int? = when (e) {
        is ModelError.QuotaExceeded, is ModelError.Auth, is ModelError.IllegalHeader, is ModelError.ModelNotFound, is ModelError.ModelNotAvailable,
        is ModelError.ToolsUnsupported, is ModelError.SignInExpired, is ModelError.AccountPlanNotAllowed,
        is ModelError.ChatGptLimitReached, is ModelError.ChatGptNotEligible,
        is ModelError.RateLimited, is ModelError.Network, is ModelError.StreamCut,
        // Group currently unavailable/exhausted: No one can swap within the group, so let the next item be added on-chain
        is ModelError.GroupUnavailable, is ModelError.GroupExhausted,
        is ModelError.Server, is ModelError.Proxy ->
            (fromIndex + 1).takeIf { it < chainSize }
        // Content that cannot be read during stream flow and stream disconnection is of the same category (see ModelErrors.streamFault); If the entire reply format does not match, it will not be exchanged
        is ModelError.BadResponse -> if (ModelErrors.streamFault(e)) (fromIndex + 1).takeIf { it < chainSize } else null
        else -> null
    }
}
