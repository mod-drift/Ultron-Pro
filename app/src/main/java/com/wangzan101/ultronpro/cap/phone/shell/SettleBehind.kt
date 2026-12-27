package com.wangzan101.ultronpro.cap.phone.shell

/**
 * When wrapping up, move the tasks behind the main screen to actually retreat to a place where users can't see them (pure logic, no system interfaces, unit testing directly).
 *
 * After moving over, the system needs to play a TO_BACK transition. During this time, TaskInfo.isVisible remains true. You can't use a single read as 'visible' as a failure,
 * So every [POLL_MS] check once: if you can't see anything, just settle; Still visible ones are lined up to the end every [REORDER_EVERY_MS];
 * If you can still see [TIMEOUT_MS], don't leave it in front of the user; leave it to the backup plan ([Plan.Done.fallback]): move back to the ULTRON-PRO screen and close it with the screen; if it can't be moved back, turn it off directly
 * (The same path as moving over and making a sound), but the result was recorded as not being left behind. Items that are no longer on the main screen (used by other tasks or already turned off) are no longer managed and are not considered retained.
 */
object SettleBehind {
    const val TIMEOUT_MS = 2_000L
    const val REORDER_EVERY_MS = 750L
    const val POLL_MS = 100L

    /** A task that has been moved to the past looks like this: [onMain] is still on the main screen; [visible] Visible on the home screen (if isVisible is not read, press "Is it the top of the main screen?"). */
    data class Seen(val id: Int, val onMain: Boolean, val visible: Boolean)

    sealed interface Plan {
        /** Still transitioning: [reorder] is the one to be queued last this round (possibly empty), [gone] will no longer follow; After [POLL_MS] and then check. */
        data class Wait(val reorder: Set<Int>, val gone: Set<Int>) : Plan

        /** Fixed: [kept] Stay behind the main screen; [fallback] Overtime is still visible, taking a fallback route; [gone] is no longer on the home screen. */
        data class Done(val kept: Set<Int>, val fallback: Set<Int>, val gone: Set<Int>) : Plan
    }

    /**
     * What about this round? [moved] are tasks still being followed, [[seen] are their current state (if not listed, consider them no longer on the main screen),
     * [elapsedMs] is how long it has been since the start of the wait, [sinceReorderMs] is how much time has passed since the last time (if not queued yet, it is null).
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
     * After waiting, return to the lock and lock it again (don't occupy the lock while waiting; during this time, the task may be taken by another task). [moved] is all that has been moved over,
     * [fallback] is what remains visible after timeout; [seen] is what appears on the main screen at this moment: anything not on the main screen is no longer considered remaining; Only those who took the fallback route were those who were overtimed and still visible at this moment;
     * Originally, it had been relegated to the back, but now visible was the user who clicked it themselves, so it couldn't be left untouched.
     */
    fun closeOut(moved: Set<Int>, fallback: Set<Int>, seen: List<Seen>): Plan.Done {
        val byId = seen.associateBy { it.id }
        val gone = moved.filterTo(LinkedHashSet()) { byId[it]?.onMain != true }
        val front = (fallback intersect moved).filterTo(LinkedHashSet()) { byId[it]?.let { s -> s.onMain && s.visible } == true }
        return Plan.Done(moved - gone - front, front, gone)
    }
}
