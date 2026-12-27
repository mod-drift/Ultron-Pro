package com.wangzan101.ultronpro.cap.phone.a11y

import com.wangzan101.ultronpro.cap.phone.display.FrameMath

/**
 * After the action, wait until the interface stabilizes to check if there are any changes. Just looking at the event is quiet enough: slow-response pages may not even start drawing when quiet,
 * It will be misjudged as unchanged, and the model will repeat the dots.
 *
 * - The control tree changes, the screen is different from before the action, and the two frames before and after have stopped: the event is quiet [SETTLED_QUIET_MS], so it is considered changed (the transition is done, no need to wait for the full [QUIET_MS]).
 * - Accessibility events are quiet [QUIET_MS] and the control tree has changed: immediately marked as changed, without waiting for the screen to stop (video and live streams always keep moving).
 * - Only the image has changed (self-drawn interface): The two frames must be close before and after to be considered changed, so that halfway through the transition is not mistaken.
 * - The judgment "unchanged" requires the event to be quiet and the screen stable; wait until [CAP_MS].
 * - At [CAP_MS], regardless of whether the event is still happening or the screen is still moving, the conclusion is drawn based on the current state:
 *   If the control tree or screen is different from before the action, it means it has changed. Pages with continuous events (progress bars, timers) will not cause actions to get stuck beyond the limit.
 * - When backup action [fallback] is given: If there is still no tree or screen change at [[PROBE_MS], and the event is quiet and the screen is stable (the first channel does not trigger a response),
 *   execute once [fallback]; If it is successfully issued, from now on press [CAP_MS] and other changes again; otherwise, continue waiting for the original window.
 *
 * All that is needed is to sleep during the remaining quiet time when the event is quiet; the normal page can return about [QUIET_MS] after the last event.
 * Clock, wait, and frame retrieving are all injected by the caller, making it easy to test on the JVM.
 */
internal object ChangeWait {
    const val POLL_MS = 150L
    const val QUIET_MS = 400L
    const val SETTLED_QUIET_MS = 200L
    const val PROBE_MS = 550L
    const val CAP_MS = 2_500L
    private const val MIN_SLEEP_MS = 10L

    /**
     * @param frame: The brightness grid of the current preview frame; null when there is no frame (in this case, only the control tree and events remain silent).
     * @param quietForMs How long has it been since the last interface event?
     * @param treeChanged Whether the tree fingerprint of the control tree differs from before the action
     * @param beforeFrame brightness grid before the action
     * @param fallback: an alternate channel attempted once when the first channel remains quiet and unchanged after [PROBE_MS]; Returning true means an alternate action has been issued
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
            // Both the tree and the scene have changed, and the scene has stopped: the transition is done, and a shorter silence is enough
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
            // Still Quiet: Sleep by the nearest threshold (when the screen or tree changes, first look at the short threshold).
            val target = if (treeDiff && frameChanged && quietFor < SETTLED_QUIET_MS) SETTLED_QUIET_MS else QUIET_MS
            wait = if (quiet) POLL_MS else minOf(POLL_MS, target - quietFor).coerceAtLeast(MIN_SLEEP_MS)
            prev = cur
        }
    }
}
