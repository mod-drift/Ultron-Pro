package com.wangzan101.ultronpro.cap.phone.a11y

/**
 * Agent screen image freshness (see [AgentDisplay.lastFrameAt]): After launching an app, the image handed to the model must come from the render frame after that launch.
 * Compare the timestamps of virtual screen producers with homologous monotonic clocks (nanoseconds) recorded at startup to avoid allowing old frames queued before launch and read only after startup.
 * Wait for the budget to be timed separately in milliseconds.
 * Clock, wait, and latest frame time are all injected by the caller, making it easier to test on the JVM (same as [StillFrameRead]).
 */
internal object FrameFreshness {
    /** At the end of the startup, the upper limit for the first frame after this launch: the first frame of cold start and the launch page animation mostly fall within this limit. */
    const val FRAME_WAIT_MS = 1_500L
    const val POLL_MS = 60L

    /** Wait until a frame later than [since] returns true; Returns false to [timeoutMs] but still no (or never framed). */
    suspend fun awaitNewFrame(
        now: () -> Long, sleep: suspend (Long) -> Unit, frameAt: () -> Long?, since: Long, timeoutMs: Long = FRAME_WAIT_MS,
    ): Boolean {
        val deadline = now() + timeoutMs
        while (true) {
            if ((frameAt() ?: 0L) > since) return true
            if (now() >= deadline) return false
            sleep(minOf(POLL_MS, deadline - now()))
        }
    }

    /** Can you pass the latest current frame to the model at this moment: [Fresh] Yes; [Guarded] means there are no new frames after startup, so no old frames are given. */
    fun serve(frameAt: () -> Long?, since: Long?): Serve = when {
        since == null || (frameAt() ?: 0L) > since -> Serve.Fresh
        else -> Serve.Guarded
    }

    enum class Serve { Fresh, Guarded }
}
