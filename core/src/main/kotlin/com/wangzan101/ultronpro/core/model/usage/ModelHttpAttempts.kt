package com.wangzan101.ultronpro.core.model.usage

import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * The number of inference requests actually delivered to the HTTP client in a single logical model call.
 * Both internal compatibility retries and outer retries of the adapter pass through the same counting point; Exists only in the current call's coroutine context and does not accumulate across calls.
 */
internal class ModelHttpAttempts(
    /** Call before the second and subsequent requests in the same logical call (parameter: several have already been sent this time); If you throw it, don't post it. */
    private val beforeRetry: ((started: Int) -> Unit)? = null,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ModelHttpAttempts>

    private val count = AtomicInteger()
    val started: Int get() = count.get()

    fun start() {
        count.get().let { if (it > 0) beforeRetry?.invoke(it) }
        count.incrementAndGet()
    }
}
