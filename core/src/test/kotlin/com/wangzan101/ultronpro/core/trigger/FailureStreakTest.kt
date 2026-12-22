package com.wangzan101.ultronpro.core.trigger

import com.wangzan101.ultronpro.core.trigger.TriggerWindowState.ActionDispatched
import com.wangzan101.ultronpro.core.trigger.TriggerWindowState.Delivered
import com.wangzan101.ultronpro.core.trigger.TriggerWindowState.Failed
import com.wangzan101.ultronpro.core.trigger.TriggerWindowState.Skipped
import com.wangzan101.ultronpro.core.trigger.TriggerWindowState.Unknown
import org.junit.Assert.assertEquals
import org.junit.Test

/** If the scheduled task fails several times in a row: According to this plan, your own records will be counted forward. If it is delivered or the result is unknown, it will stop. Skipping will not be counted. */
class FailureStreakTest {
    private fun w(due: Long, state: TriggerWindowState, plan: String = "plan") = TriggerWindow(plan, due, due, state = state)

    @Test fun countsFailuresRightBeforeThisOne() {
        val now = w(50, ActionDispatched)
        val windows = listOf(w(10, Delivered), w(20, Failed), w(30, Skipped), w(40, Failed), now)
        // 40, 20 failed, the middle 30 is skipped if the condition is not met, no interruption; 10 has been delivered, stop
        assertEquals(2, failureStreakBefore(windows, now.key))
    }

    @Test fun successOrUnknownResultEndsTheStreak() {
        val now = w(40, ActionDispatched)
        assertEquals(0, failureStreakBefore(listOf(w(10, Failed), w(30, Delivered), now), now.key))
        assertEquals(1, failureStreakBefore(listOf(w(10, Failed), w(20, Unknown), w(30, Failed), now), now.key))
    }

    @Test fun onlyThisPlanAndOnlyEarlierRuns() {
        val now = w(30, ActionDispatched)
        val windows = listOf(w(10, Failed), w(20, Failed, plan = "other"), now, w(40, Failed))
        assertEquals(1, failureStreakBefore(windows, now.key))
        assertEquals(0, failureStreakBefore(windows, "missing:1"))
    }
}
