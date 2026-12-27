package com.wangzan101.ultronpro.core.run

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * The signal "a user has interrupted but not yet handed over to the model" (given by [[[0]]) in this run, is installed in the coroutine context of the run.
 * Calls that remove and leave nothing (pure waiting, pause and interval before actions, only asking about the model for image viewing) are wrapped up by [waitOrSteer], and the interjection ends early as soon as it arrives.
 * Make sure the model reads this sentence immediately; Actions that have already begun are not affected by it.
 */
class SteerSignal internal constructor(internal val pending: StateFlow<Boolean>) : AbstractCoroutineContextElement(SteerSignal) {
    companion object Key : CoroutineContext.Key<SteerSignal>
}

/** Error code for the model called the withdrawn call: This time nothing was done (waiting for truncation, the pause before the action was not completed), first reading the user's new words. */
const val SKIPPED_FOR_NEW_MESSAGE = "skipped_for_new_message"

/**
 * Running a short run and undoing results in nothing [block]: If the user interjects while waiting or is in progress, it will be withdrawn and returned null; Otherwise, return its result.
 * If not in operation (no [SteerSignal]), it will run as usual.
 */
suspend fun <T : Any> waitOrSteer(block: suspend () -> T): T? {
    val pending = coroutineContext[SteerSignal]?.pending ?: return block()
    if (pending.value) return null
    return coroutineScope {
        val work = async { block() }
        val steer = async { pending.first { it } }
        select<T?> {
            work.onAwait { steer.cancel(); it }
            steer.onAwait { work.cancel(); null }
        }
    }
}
