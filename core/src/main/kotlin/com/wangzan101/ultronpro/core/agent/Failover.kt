package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelErrors

/**
 * Main model chain switching decision (project 3): After the main model fails in this step, whether to change to the next one on the chain and which one to change. Pure function, convenient for single testing.
 * Principle: The error is with this model or account (Key, quota, model name, not activated, unsupported tools, package qualifications) and it will be useless to try again, change it immediately;
 * Temporary failures (current limiting, 5xx, network, stream interruption or bad content received in the stream, proxy failure) are first retried on the same model by [RetryPolicy],
 * [ModelCaller.complete] After giving up, go here and change to the next one. The content is rejected, the entire reply cannot be parsed, and the intensity of thinking is rejected and cannot be changed.
 * (It’s mostly the same if you change the model; if the context is too long, it needs to be compressed). Hand it over as it is, and the failure statement will be the same as when there is no backup.
 */
internal object Failover {
    /**
     * [e] is the error for failure of the [fromIndex]th model in the chain. Returns the next index to try, without changing to null.
     */
    fun nextIndex(e: ModelError, fromIndex: Int, chainSize: Int): Int? = when (e) {
        is ModelError.QuotaExceeded, is ModelError.Auth, is ModelError.IllegalHeader, is ModelError.ModelNotFound, is ModelError.ModelNotAvailable,
        is ModelError.ToolsUnsupported, is ModelError.SignInExpired, is ModelError.AccountPlanNotAllowed,
        is ModelError.ChatGptLimitReached, is ModelError.ChatGptNotEligible,
        is ModelError.RateLimited, is ModelError.Network, is ModelError.StreamCut,
        // No one can use / at this time: there's no change in the group, let's move the chain up and down
        is ModelError.GroupUnavailable, is ModelError.GroupExhausted,
        is ModelError.Server, is ModelError.Proxy ->
            (fromIndex + 1).takeIf { it < chainSize }
        // Fluids read and unread in the same category (see ModelErrors.streamFault); unaltered whole response format
        is ModelError.BadResponse -> if (ModelErrors.streamFault(e)) (fromIndex + 1).takeIf { it < chainSize } else null
        else -> null
    }
}
