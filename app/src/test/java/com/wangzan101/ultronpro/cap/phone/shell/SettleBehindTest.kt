package com.wangzan101.ultronpro.cap.phone.shell

import com.wangzan101.ultronpro.cap.phone.shell.SettleBehind.Plan
import com.wangzan101.ultronpro.cap.phone.shell.SettleBehind.Seen
import org.junit.Assert.assertEquals
import org.junit.Test

class SettleBehindTest {
    private fun behind(id: Int) = Seen(id, onMain = true, visible = false)
    private fun front(id: Int) = Seen(id, onMain = true, visible = true)

    @Test fun nothingMovedIsDoneAtOnce() {
        assertEquals(Plan.Done(emptySet(), emptySet(), emptySet()), SettleBehind.plan(emptySet(), emptyList(), 0, null))
    }

    @Test fun allBehindIsKept() {
        assertEquals(Plan.Done(setOf(1, 2), emptySet(), emptySet()),
            SettleBehind.plan(setOf(1, 2), listOf(behind(1), behind(2)), 0, null))
    }

    @Test fun visibleDuringTheTransitionWaitsInsteadOfFailing() {
        // First time you see it, you line it up again
        assertEquals(Plan.Wait(setOf(1), emptySet()), SettleBehind.plan(setOf(1, 2), listOf(front(1), behind(2)), 0, null))
        // Just past: just wait, not line
        assertEquals(Plan.Wait(emptySet(), emptySet()), SettleBehind.plan(setOf(1, 2), listOf(front(1), behind(2)), 300, 300))
        // I'll wait until I've had enough
        assertEquals(Plan.Wait(setOf(1), emptySet()),
            SettleBehind.plan(setOf(1), listOf(front(1)), 900, SettleBehind.REORDER_EVERY_MS))
        // Done: Stay
        assertEquals(Plan.Done(setOf(1, 2), emptySet(), emptySet()),
            SettleBehind.plan(setOf(1, 2), listOf(behind(1), behind(2)), 1_200, 300))
    }

    @Test fun stillVisibleAtTheDeadlineTakesTheFallback() {
        assertEquals(Plan.Done(setOf(2), setOf(1), emptySet()),
            SettleBehind.plan(setOf(1, 2), listOf(front(1), behind(2)), SettleBehind.TIMEOUT_MS, 100))
        assertEquals(Plan.Done(emptySet(), setOf(1), emptySet()),
            SettleBehind.plan(setOf(1), listOf(front(1)), SettleBehind.TIMEOUT_MS + 500, null))
    }

    @Test fun closeOutRechecksUnderTheLock() {
        // I can still see the time-out: back off; the other one stays
        assertEquals(Plan.Done(setOf(2), setOf(1), emptySet()),
            SettleBehind.closeOut(setOf(1, 2), setOf(1), listOf(front(1), behind(2))))
        // The timeout is set: stay
        assertEquals(Plan.Done(setOf(1, 2), emptySet(), emptySet()),
            SettleBehind.closeOut(setOf(1, 2), setOf(1), listOf(behind(1), behind(2))))
        // It's a set, and it's a user-point that can be seen at this point: take it, not take it
        assertEquals(Plan.Done(setOf(2), emptySet(), emptySet()), SettleBehind.closeOut(setOf(2), emptySet(), listOf(front(2))))
        // When it's on the screen, or off the screen: not staying, not going back
        assertEquals(Plan.Done(emptySet(), emptySet(), setOf(1, 2)),
            SettleBehind.closeOut(setOf(1, 2), setOf(1), listOf(Seen(1, onMain = false, visible = true))))
    }

    @Test fun tasksNoLongerOnMainAreDroppedNotKept() {
        // Got another job on another screen or off
        val elsewhere = Seen(3, onMain = false, visible = true)
        assertEquals(Plan.Wait(setOf(1), setOf(3, 4)), SettleBehind.plan(setOf(1, 3, 4), listOf(front(1), elsewhere), 0, null))
        assertEquals(Plan.Done(setOf(1), emptySet(), setOf(3, 4)), SettleBehind.plan(setOf(1, 3, 4), listOf(behind(1), elsewhere), 0, null))
        // The timeout is off the main screen without turning back
        assertEquals(Plan.Done(emptySet(), setOf(1), setOf(3)),
            SettleBehind.plan(setOf(1, 3), listOf(front(1), elsewhere), SettleBehind.TIMEOUT_MS, null))
    }
}
