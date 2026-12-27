package com.wangzan101.ultronpro.cap.phone.a11y

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * and other system callbacks, at most waiting [timeoutMs]: the callback reaches the value it gives; If the time limit hasn't expired yet, don't wait and return null.
 * System notifications are not guaranteed to arrive (after the gesture is issued, the service is rebounded, the target virtual screen disappears), and without this upper limit call, the process will remain stuck at this step.
 * [start] Responsible for initiation; The [complete] it receives returns false, indicating that the wait is no longer (time has passed, or the coroutine has been canceled), and the caller can use this to clean up the late result.
 * When a coroutine is canceled, it ends as usual without waiting for the deadline. Pure logic, no Android features, virtual clock used in testing.
 */
internal suspend fun <T> awaitSystemCallback(timeoutMs: Long, start: (complete: (T) -> Boolean) -> Unit): T? =
    withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            start { value ->
                if (cont.isActive) {
                    cont.resume(value)
                    true
                } else {
                    false
                }
            }
        }
    }

/** Extra room left outside the time when the system should reply: notifications run on the main thread of the service, causing the interface to lag and delay. */
internal const val SYSTEM_CALLBACK_GRACE_MS = 5_000L

/** Wait for the result of the gesture to go through the entire sequence: the last stroke (initial offset + duration) in each stroke, then add [SYSTEM_CALLBACK_GRACE_MS]. */
internal fun gestureResultWaitMs(strokes: List<Pair<Long, Long>>): Long =
    (strokes.maxOfOrNull { (startAt, duration) -> startAt + duration } ?: 0L) + SYSTEM_CALLBACK_GRACE_MS
