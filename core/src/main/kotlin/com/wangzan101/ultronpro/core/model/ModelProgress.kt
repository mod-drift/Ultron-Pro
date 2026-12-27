package com.wangzan101.ultronpro.core.model

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Signs that a model call is still active: every time an HTTP request is sent, a reply is received, or a byte is sent in the body (both non-split and stream-based), [HttpSupport] is recorded.
 * Placed in the context of the call's coroutine (retry, key swap, and group transfers are all within the same coroutine and counted together); Read-only counting, how can it run without changing the call?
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
 * Run [block], only truncate and return null if it has no progress for a full [[quietMs] milliseconds (see [[ModelProgress]).
 * Invocations (still retrying, transferring within groups, flow expressions in word output) are always and so on; The only things that could be cut off were those that had been silent and would have hung forever.
 * The caller adds the read timeout plus margin to [quietMs]] based on the read timeout of each request per request: each request waits for at most one read timeout, so previously answered requests will not be intercepted.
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
