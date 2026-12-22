package com.wangzan101.ultronpro.cap.phone.shell

/**
 * Moves the end of the screen to a task behind the main screen, when they really retreat to a place that the user cannot see (simply logic, no system interface, direct unit testing).
 *
 * The system will be moved to a TO_BACK transition period, during which the TaskInfo.isVisible is still true and cannot be used as a failure to read "visibility" one time
 * So look at it every [POLL_MS]: if you can’t see it, decide it; if you can still see it, sort it again every [REORDER_EVERY_MS] to the end;
 * To [TIMEOUT_MS], which is not available to the user, turn back ([Plan.Done.fallback]): Move back to the ULTRON-PRO screen and turn it off
 * (the same path as moving over and making a sound), the result is that there is no trace left. Those that are no longer on the home screen (used for other tasks, or have been closed) are no longer managed and do not count as remaining.
 */
object SettleBehind {
    const val TIMEOUT_MS = 2_000L
    const val REORDER_EVERY_MS = 750L
    const val POLL_MS = 100L

    /** A task moving past is now: [onMain] is still on the main screen; [visible] is visible on the main screen (by pressing "Isn't it top of the main screen" when isVisible cannot be read). */
    data class Seen(val id: Int, val onMain: Boolean, val visible: Boolean)

    sealed interface Plan {
        /** Still in transition: [reorder] is to be queued to the end of this round (may be empty), [gone] will not be followed from now on; go through [POLL_MS] and see again. */
        data class Wait(val reorder: Set<Int>, val gone: Set<Int>) : Plan

        /** It’s decided: [kept] will stay behind the main screen; [fallback] will still be visible after timeout, so retreat; [gone] will no longer be on the main screen. */
        data class Done(val kept: Set<Int>, val fallback: Set<Int>, val gone: Set<Int>) : Plan
    }

    /**
     * What to do this round. [moved] is the tasks that are still being followed, [seen] is what they look like at the moment (those not listed are considered to be no longer on the home screen),
     * [elapsedMs] is how long it has been since the start of waiting, [sinceReorderMs] is how long it has been since the last reordering (it is null if it has not been reordered).
     */
    fun plan(moved: Set<Int>, seen: List<Seen>, elapsedMs: Long, sinceReorderMs: Long?): Plan {
        val byId = seen.associateBy { it.id }
        val gone = moved.filterTo(LinkedHashSet()) { byId[it]?.onMain != true }
        val front = moved.filterTo(LinkedHashSet()) { byId[it]?.let { s -> s.onMain && s.visible } == true }
        val behind = moved - gone - front
        if (front.isEmpty()) return Plan.Done(behind, emptySet(), gone)
        if (elapsedMs >= TIMEOUT_MS) return Plan.Done(behind, front, gone)
        val due = sinceReorderMs == null || sinceReorderMs >= REORDER_EVERY_MS
        return Plan.Wait(if (due) front else emptySet(), gone)
    }

    /**
     * After waiting, go back to the lock and set it again (the lock is not occupied while waiting, and the task may be taken away by other tasks during this time). [moved] means everything moved over,
     * [fallback] is what is still visible after the timeout, and [seen] is what the main screen looks like at this moment: those who are not on the main screen are no longer counted as remaining; those who retreat are only those who have timed out and are still visible at this moment;
     * What was originally moved to the back but is now visible is what the user clicked on and cannot remain.
     */
    fun closeOut(moved: Set<Int>, fallback: Set<Int>, seen: List<Seen>): Plan.Done {
        val byId = seen.associateBy { it.id }
        val gone = moved.filterTo(LinkedHashSet()) { byId[it]?.onMain != true }
        val front = (fallback intersect moved).filterTo(LinkedHashSet()) { byId[it]?.let { s -> s.onMain && s.visible } == true }
        return Plan.Done(moved - gone - front, front, gone)
    }
}
