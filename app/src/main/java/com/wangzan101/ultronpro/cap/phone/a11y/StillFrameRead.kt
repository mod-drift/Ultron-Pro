package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.cap.phone.display.FrameMath

/**
 * Requirements for the screen before and after OCR (OCR). The self-drawn interface rarely triggers accessibility events; "quiet events" does not mean the drawing is complete:
 * When you first enter the page and the keyboard is raised, it recognizes transitional frames, or after recognition, the screen has already changed, so you have to discard it.
 *
 * - Wait for the frame to stabilize before and after: if the two frames are close ([FrameMath.differs] is false), wait at most [STILL_CAP_MS]; There are always local moves (GIF, avatar, cursor) that will be recognized when the time comes.
 * - Recognized the entire page changed ([FrameMath.pageChanged]): The position of the characters no longer aligns. Try to re-recognize it on a new page, up to [ATTEMPTS] times; Local changes do not affect the position of the characters, so they are used as usual.
 *
 * Clock, wait, and frame retrieving are all injected by the caller, making it easy to test on the JVM.
 */
internal object StillFrameRead {
    const val POLL_MS = 120L
    const val STILL_CAP_MS = 1_200L
    const val ATTEMPTS = 2

    /** [recognize] Recognize the current frame; It returns null directly when it is null (no screen). Every time the entire page changes, it returns null. */
    suspend fun <T : Any> read(now: () -> Long, sleep: suspend (Long) -> Unit, frame: () -> IntArray?, recognize: suspend () -> T?): T? {
        repeat(ATTEMPTS) {
            awaitStill(now, sleep, frame)
            val before = frame()
            val result = recognize() ?: return null
            if (!FrameMath.pageChanged(before, frame())) return result
        }
        return null
    }

    /** When the front and back frames are close; Returns false if the time limit is still active. When there is no footage, it varies. */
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
