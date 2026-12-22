package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.cap.phone.display.FrameMath

/**
 * The following is not the same as the "silent event" that is being painted:
 * When you first enter the page, when the keyboard is raised, it recognizes a transition frame, or the screen has been changed after recognizing it, so it has to be discarded.
 *
 * - Wait for the screen to stabilize before recognizing: the two frames before and after are similar ([FrameMath.differs] is false), wait at most [STILL_CAP_MS]; if there are parts that are always moving (animated avatars, cursors), then recognize them.
 * - Recognize that the entire page has changed ([FrameMath.pageChanged]): the position of the characters no longer matches, press a new page to recognize again, up to [ATTEMPTS] times; local changes do not affect the position of the characters, so use them as they are.
 *
 * Clock, waiting, and frame fetching are all injected by the caller to facilitate testing on the JVM.
 */
internal object StillFrameRead {
    const val POLL_MS = 120L
    const val STILL_CAP_MS = 1_200L
    const val ATTEMPTS = 2

    /** [recognize] Recognize the current frame; if it is null (no picture), it returns null directly. Every time the entire page changes, null is returned. */
    suspend fun <T : Any> read(now: () -> Long, sleep: suspend (Long) -> Unit, frame: () -> IntArray?, recognize: suspend () -> T?): T? {
        repeat(ATTEMPTS) {
            awaitStill(now, sleep, frame)
            val before = frame()
            val result = recognize() ?: return null
            if (!FrameMath.pageChanged(before, frame())) return result
        }
        return null
    }

    /** Wait until the two frames before and after are similar; return false if it is still moving when the time limit is reached. It does not wait when there is no picture. */
    suspend fun awaitStill(now: () -> Long, sleep: suspend (Long) -> Unit, frame: () -> IntArray?): Boolean {
        val deadline = now() + STILL_CAP_MS
        var prev = frame() ?: return true
        while (true) {
            sleep(minOf(POLL_MS, (deadline - now()).coerceAtLeast(0)))
            val cur = frame() ?: return true
            if (!FrameMath.differs(prev, cur)) return true
            if (now() >= deadline) return false
            prev = cur
        }
    }
}
