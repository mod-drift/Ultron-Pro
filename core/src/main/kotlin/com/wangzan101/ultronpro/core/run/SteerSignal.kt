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
 * The signal "with user plug-in not given to the model" (as given by [RunInbox]) in this operation is in the context of the coordinated operation.
 * The call (purely waiting, stop and space before moving, just asking for a graphic model) is removed and then closed early on, as soon as the plugs arrive, and the next thing you know, you can see, you can see the image
 * Let the model read this sentence immediately; actions that have already started are not affected by it.
 */
class SteerSignal internal constructor(internal val pending: StateFlow<Boolean>) : AbstractCoroutineContextElement(SteerSignal) {
    companion object Key : CoroutineContext.Key<SteerSignal>
}

/** The wrong number of the call to the model that was removed: this time nothing was done (waiting to be cut off, the stopover before the move was left behind), reading the user's new words. */
const val SKIPPED_FOR_NEW_MESSAGE = "skipped_for_new_message"

/**
 * Run a section to remove and leave nothing: the user's plug-in arrived while it was waiting or in progress, and then withdrew it and returned to null; otherwise it returned its result.
 * Run as usual when not running (without [SteerSignal]).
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
