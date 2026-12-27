package com.wangzan101.ultronpro.core.model.usage

import com.wangzan101.ultronpro.core.model.Usage
import com.wangzan101.ultronpro.core.run.record.RunEvent
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * The total of measured model calls and actual HTTP requests in a single run. Run it into its own coroutine context, and add a note to the model on the [metered] after each call ends,
 * Therefore, bypass calls outside the main loop (intent judgment, verification, image viewing, compression, ......) and every failed retry counts under this run's name;
 * Compatible retransmissions inside the adapter increase the actual number of requests but do not increase the number of logical calls. Calls outside this context (such as outcome determination after submitting an answer or memory extraction) do not count,
 * The token usage page is still recorded. Only add it in memory, ensuring multithreading safety.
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

    /** Record one logical call and its [httpAttempts] actual requests; Only the [usage] that ultimately recovered successfully can be recorded tokens. */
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

    /** The current total serves as a [RunEvent.ModelCalls] in the runtime. */
    fun event(atMs: Long, cost: TaskCost? = null) = RunEvent.ModelCalls(
        atMs, logicalCalls.get(), unreported.get(), input.get(), output.get(), cached.get(), calls.get(), httpUnreported.get(), cost = cost,
    )
}
