package com.wangzan101.ultronpro.core.model.usage

import com.wangzan101.ultronpro.core.model.Usage
import com.wangzan101.ultronpro.core.run.record.RunEvent
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Total of metered model calls and actual HTTP requests in a run. Run it and put it into its own coroutine context. [metered] is added to the model after each call.
 * Therefore, every bypass call outside the main loop (intent judgment, verification, image viewing, compression...) and failed retries are counted under this run name;
 * Compatible retransmissions within the adapter increase the actual number of requests, but do not increase the number of logical calls. Calls that are not in this context (ending judgment after handing over the answer, memory retrieval) do not count,
 * The Token usage page is still recorded. Only added in memory, multi-thread safe.
 */
class RunUsageTally(val cost: RunCost? = null) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RunUsageTally>

    private val logicalCalls = AtomicInteger()
    private val calls = AtomicInteger()
    private val unreported = AtomicInteger()
    private val httpUnreported = AtomicInteger()
    private val input = AtomicLong()
    private val output = AtomicLong()
    private val cached = AtomicLong()

    /** Remember a logical call and [httpAttempts] actual requests; only the [usage] that finally responded successfully can remember the token. */
    fun add(usage: Usage?, httpAttempts: Int) {
        logicalCalls.incrementAndGet()
        if (usage == null) unreported.incrementAndGet()
        val attempts = httpAttempts.coerceAtLeast(0)
        calls.addAndGet(attempts)
        httpUnreported.addAndGet((attempts - if (usage == null) 0 else 1).coerceAtLeast(0))
        if (usage == null) return
        input.addAndGet(usage.inputTokens.toLong())
        output.addAndGet(usage.outputTokens.toLong())
        cached.addAndGet(usage.cachedInputTokens.toLong())
    }

    /** The total at this moment is used as an item in the running record [RunEvent.ModelCalls]. */
    fun event(atMs: Long, cost: TaskCost? = null) = RunEvent.ModelCalls(
        atMs, logicalCalls.get(), unreported.get(), input.get(), output.get(), cached.get(), calls.get(), httpUnreported.get(), cost = cost,
    )
}
