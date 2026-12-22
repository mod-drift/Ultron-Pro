package com.wangzan101.ultronpro.cap.phone.a11y

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Isolate floating layer touches during self-injected gestures; counting and [isolate] callbacks are only used in the main thread. */
internal class InjectedGestures(private val isolate: (Boolean) -> Unit) {
    private var depth = 0
    val isolated: Boolean get() = depth > 0

    suspend fun <T> passThrough(block: suspend () -> T): T {
        var entered = false
        var failure: Throwable? = null
        try {
            withContext(Dispatchers.Main.immediate) {
                depth++
                // Returns the callable thread may be cancelled immediately because of error; the finally must be restored in pairs from the time of the modification.
                entered = true
                if (depth == 1) isolate(true)
            }
            return withContext(NonCancellable) { block() }
        } catch (t: Throwable) {
            failure = t
            throw t
        } finally {
            // The unincorporated line that was cancelled when the main line was lined up cannot be reduced by the count of other gestures.
            if (entered) try {
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    depth = (depth - 1).coerceAtLeast(0)
                    if (depth == 0) isolate(false)
                }
            } catch (restoration: Throwable) {
                // The clean-up failure cannot cover the cancellation or the opening of the window to isolate the original error.
                val original = failure
                if (original == null) throw restoration
                if (original !== restoration) original.addSuppressed(restoration)
            }
        }
    }
}

/** Try to update each window; throw the first error after all is completed, and other errors are appended to avoid a bad window blocking subsequent recovery. */
internal fun <T> forEachGestureWindow(windows: List<T>, update: (T) -> Unit) {
    var failure: Throwable? = null
    for (window in windows) {
        try {
            update(window)
        } catch (t: Throwable) {
            val first = failure
            if (first == null) failure = t else if (first !== t) first.addSuppressed(t)
        }
    }
    failure?.let { throw it }
}
