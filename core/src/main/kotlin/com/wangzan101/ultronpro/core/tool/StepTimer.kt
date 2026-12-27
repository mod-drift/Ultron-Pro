package com.wangzan101.ultronpro.core.tool

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Where time is spent in a single tool call: waiting for the interface to stabilize ([settleMs]), typing segment by segment ([typeMs]), reading the control tree,
 * Screenshots are taken to the model, screen recognition text, and the actions themselves (injecting gestures and keys, [Part.Gesture]). Execution entry is installed once at a time (coroutine context),
 * The core and port are marked in these areas separately; If not installed (called elsewhere), nothing is remembered. Only the runtime records are entered to see where the steps are slow.
 *
 * Items do not overlap: only the outermost item is counted as the outermost item (such as screen reading or character recognition in the interface, waiting for the screen to pause).
 * So the total time spent on this call doesn't exceed the total time; the rest is finding controls, verifying, and piecing the results.
 *
 * [nanoTime] is a clock used for timing; the test has been changed to a controllable one.
 */
class StepTimer(private val nanoTime: () -> Long = System::nanoTime) : AbstractCoroutineContextElement(StepTimer) {
    enum class Part { Settle, Type, Read, Shot, Ocr, Gesture }

    private val spent = Array(Part.entries.size) { AtomicLong() }
    private val depth = AtomicInteger()

    fun ms(part: Part): Long = spent[part.ordinal].get()
    val settleMs: Long get() = ms(Part.Settle)
    val typeMs: Long get() = ms(Part.Type)

    companion object Key : CoroutineContext.Key<StepTimer> {
        /** [block] is recorded as [part]; Those placed in another category are not recorded. */
        suspend fun <T> measure(part: Part, block: suspend () -> T): T {
            val t = coroutineContext[StepTimer] ?: return block()
            if (t.depth.getAndIncrement() > 0) return try { block() } finally { t.depth.decrementAndGet() }
            val start = t.nanoTime()
            try {
                return block()
            } finally {
                t.spent[part.ordinal].addAndGet((t.nanoTime() - start) / 1_000_000)
                t.depth.decrementAndGet()
            }
        }

        /** Wait for interface stability and interface changes. */
        suspend fun <T> settle(block: suspend () -> T): T = measure(Part.Settle, block)

        /** Typing paragraph by paragraph like a human. */
        suspend fun <T> typing(block: suspend () -> T): T = measure(Part.Type, block)
    }
}
