package com.wangzan101.ultronpro.core.model

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Signs that a model call is still active: [HttpSupport] records every time an HTTP request is sent, a reply is received, and every byte of the text (unsplit and streaming) comes.
 * Place it in the calling coroutine context (retry, key change, and group transfer are all in the same coroutine and counted together); read-only counting, how to run without changing the call.
 */
internal class ModelProgress : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ModelProgress>

    private val count = AtomicLong()
    val ticks: Long get() = count.get()

    fun tick() {
        count.incrementAndGet()
    }
}

/**
 * Run [block], only truncate and return null if it has made no progress for a full [quietMs] milliseconds (see [ModelProgress]).
 * Active calls (still retrying, transferring in groups, streaming words) are waiting; the only ones that can be cut off are those that have been silent and would have been hanging forever.
 * The caller adds a margin to [quietMs] according to the read timeout of a request according to the model to be used: each request can wait for up to one read timeout, so those that can be answered before will not be intercepted.
 */
internal suspend fun <T : Any> untilQuiet(quietMs: Long, block: suspend () -> T): T? = coroutineScope {
    val progress = ModelProgress()
    val call = async(progress) { block() }
    var seen: Long
    var done: T?
    do {
        seen = progress.ticks
        done = withTimeoutOrNull(quietMs) { call.await() }
    } while (done == null && progress.ticks != seen)
    if (done == null) call.cancel()
    done
}
