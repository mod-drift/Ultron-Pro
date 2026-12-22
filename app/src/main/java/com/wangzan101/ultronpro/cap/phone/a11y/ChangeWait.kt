package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.cap.phone.display.FrameMath

/**
 * After the action, wait for the interface to stabilize before judging whether there is any change. Just watching the event quiet is not enough: a slow-responsive page may not have started drawing when it is quiet.
 * will be misjudged as unchanged, and the model will repeat.
 *
 * - The control tree has changed, the picture is different from before the action, and the two frames before and after have stopped: the event [SETTLED_QUIET_MS] is judged to have changed (the transition is completed, there is no need to wait for the full [QUIET_MS]).
 * - Accessibility events are quiet [QUIET_MS] and the control tree has changed: it will be judged as changed immediately, without waiting for the picture to stop (video and live broadcast pictures are always moving).
 * - Only the picture has changed (self-drawn interface): it must be similar between the two frames before it is judged to have changed, so as not to regard the transition in the middle of the painting as the result.
 * - "No change" is going to be quiet and steady until then.
 * - When [CAP_MS] is reached, no matter whether the event is still coming or the screen is still moving, the conclusion will be drawn according to the current state:
 * If the control tree or screen is different from before the action, it has changed. Pages with non-stop events (progress bar, timer) will not cause the action to get stuck exceeding the upper limit.
 * - When the backup action [fallback] is given: If there is still no tree or screen change by [PROBE_MS], and the event is quiet and the screen is stable (the first channel does not cause a reaction),
 * Execute [fallback] once; if it is successfully issued, press [CAP_MS] and other changes from now on, otherwise continue to wait for the original window to finish.
 *
 * The only difference is that when the event is quiet, sleep according to the remaining quiet time. The normal page will return about [QUIET_MS] after the last event.
 * Clock, waiting, and frame fetching are all injected by the caller to facilitate testing on the JVM.
 */
internal object ChangeWait {
    const val POLL_MS = 150L
    const val QUIET_MS = 400L
    const val SETTLED_QUIET_MS = 200L
    const val PROBE_MS = 550L
    const val CAP_MS = 2_500L
    private const val MIN_SLEEP_MS = 10L

    /**
     * @param frame The brightness grid of the current preview frame, null when there is no picture (at this time, only the control tree and events are quiet)
     * @param quietForMs How long has passed since the last interface event
     * @param treeChanged Whether the control tree fingerprint is different from before the action
     * @param beforeFrame the brightness grid before the action
     * @param fallback A backup channel that is tried once when the first channel is still quiet and unchanged after [PROBE_MS]; returns true to indicate that a backup action has been issued
     */
    suspend fun awaitStableChange(
        now: () -> Long,
        sleep: suspend (Long) -> Unit,
        frame: () -> IntArray?,
        quietForMs: () -> Long,
        treeChanged: () -> Boolean,
        beforeFrame: IntArray?,
        fallback: (suspend () -> Boolean)? = null,
    ): Boolean {
        val start = now()
        var deadline = start + CAP_MS
        val probeDeadline = start + PROBE_MS
        var probePending = fallback != null
        var prev = frame()
        var wait = POLL_MS
        while (true) {
            val wake = if (probePending) minOf(deadline, probeDeadline) else deadline
            sleep(minOf(wait, (wake - now()).coerceAtLeast(0)))
            val cur = frame()
            val quietFor = quietForMs()
            val quiet = quietFor >= QUIET_MS
            val treeDiff = treeChanged()
            if (quiet && treeDiff) return true
            val stable = if (prev == null || cur == null) prev == null && cur == null else !FrameMath.differs(prev, cur)
            val frameChanged = FrameMath.differs(beforeFrame, cur)
            // The trees and images have changed, and the images have stabilized: the transition has been drawn, and a shorter silence is enough
            if (treeDiff && frameChanged && stable && cur != null && quietFor >= SETTLED_QUIET_MS) return true
            if (quiet && stable && frameChanged) return true
            if (treeDiff || frameChanged) probePending = false
            if (probePending && now() >= probeDeadline) {
                probePending = false
                if (quiet && stable && fallback != null && fallback()) {
                    deadline = now() + CAP_MS
                    prev = frame()
                    wait = POLL_MS
                    continue
                }
            }
            if (now() >= deadline) return frameChanged || treeDiff
            // It's still quiet: sleep at the nearest threshold
            val target = if (treeDiff && frameChanged && quietFor < SETTLED_QUIET_MS) SETTLED_QUIET_MS else QUIET_MS
            wait = if (quiet) POLL_MS else minOf(POLL_MS, target - quietFor).coerceAtLeast(MIN_SLEEP_MS)
            prev = cur
        }
    }
}
