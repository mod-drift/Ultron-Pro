package com.wangzan101.ultronpro.core.run

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * A set of system resources that live and die together (virtual screens, web page displays, etc.): build with [acquire], register on the spot after setup, and release [[close] in reverse order of registration.
 * There is a pause between 'after building and returning to the caller to record the field,' and the task is canceled at that moment, so no one remembers to place the created items; If you register it in the same section under construction, there's no gap.
 * Any thread is available; Each resource is placed only once, and [close] can be recalled.
 */
class ResourceScope {
    private class Entry(val context: CoroutineContext, val release: () -> Unit)

    private val lock = Any()
    private val entries = ArrayList<Entry>()
    private var closed = false

    /**
     * In [context], set [create], register immediately after construction, and when finishing, also set [release] in [context].
     * After creation, even if the task is canceled (canceled at return thrown), the resource is scoped. When the scope is closed, immediately discard the created ones and discard [IllegalStateException].
     */
    suspend fun <T> acquire(context: CoroutineContext, release: (T) -> Unit, create: suspend () -> T): T =
        withContext(context) {
            val made = create()
            val owned = synchronized(lock) { if (!closed) entries += Entry(context) { release(made) }; !closed }
            if (!owned) {
                release(made)
                throw IllegalStateException("resource scope already closed")
            }
            made
        }

    /** Release all in reverse order of registration; If one cannot be released, it does not affect the rest; after finishing, the first mistake is thrown. No cancellation interruptions allowed. */
    suspend fun close() {
        val todo = synchronized(lock) {
            closed = true
            entries.asReversed().toList().also { entries.clear() }
        }
        var failure: Throwable? = null
        for (e in todo) {
            try {
                withContext(e.context + NonCancellable) { e.release() }
            } catch (t: Throwable) {
                failure?.addSuppressed(t) ?: run { failure = t }
            }
        }
        failure?.let { throw it }
    }
}
