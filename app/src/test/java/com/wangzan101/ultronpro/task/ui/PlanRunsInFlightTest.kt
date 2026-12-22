package com.wangzan101.ultronpro.task.ui

import com.wangzan101.ultronpro.core.trigger.ExecutionWindow
import com.wangzan101.ultronpro.core.trigger.TriggerDefinition
import com.wangzan101.ultronpro.core.trigger.TriggerSnapshot
import com.wangzan101.ultronpro.core.trigger.TriggerWindow
import com.wangzan101.ultronpro.core.trigger.TriggerWindowState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The last planned run (listing "ongoing") is on the page, and the results are changed after the run (e.g., when the application is closed);
 * There is no need to reread once you have finished.
 */
class PlanRunsInFlightTest {
    private fun w(id: String, due: Long, state: TriggerWindowState) = TriggerWindow(triggerId = id, dueAtMs = due, claimedAtMs = due, state = state)
    private fun snap(vararg windows: TriggerWindow) = TriggerSnapshot(emptyList(), windows.toList())
    private fun planRunsInFlight(snapshot: TriggerSnapshot) = PlanRunsInFlight().check(snapshot, 0L)

    @Test fun enabledPlanNeedsARefreshWhenItBecomesDue() {
        val plan = TriggerDefinition(id = "p1", threadId = "t1", goal = "test", nextAtMs = 2_000L)
        val snapshot = TriggerSnapshot(listOf(plan), emptyList())
        val runs = PlanRunsInFlight()
        assertFalse(runs.check(snapshot, 1_999L))
        assertTrue(runs.check(snapshot, 2_000L))
        assertTrue(runs.check(snapshot, 2_001L))
    }

    @Test fun disabledOverduePlanNeedsNoRefresh() {
        val plan = TriggerDefinition(id = "p1", threadId = "t1", goal = "test", nextAtMs = 2_000L, enabled = false)
        assertFalse(PlanRunsInFlight().check(TriggerSnapshot(listOf(plan), emptyList()), 2_001L))
    }

    @Test fun duePlanOutsideExecutionWindowWaitsUntilWindowOpens() {
        fun at(text: String) = Instant.parse(text).toEpochMilli()
        val plan = TriggerDefinition(
            id = "p1",
            threadId = "t1",
            goal = "test",
            nextAtMs = at("2026-11-06T08:00:00Z"),
            executionWindowZone = "UTC",
            executionWindows = listOf(ExecutionWindow(9 * 60, 10 * 60)),
        )
        val snapshot = TriggerSnapshot(listOf(plan), emptyList())
        val runs = PlanRunsInFlight()
        assertFalse(runs.check(snapshot, at("2026-11-06T08:00:00Z")))
        assertFalse(runs.check(snapshot, at("2026-11-06T08:59:59Z")))
        assertTrue(runs.check(snapshot, at("2026-11-06T09:00:00Z")))
        assertTrue(runs.check(snapshot, at("2026-11-06T09:30:00Z")))
        assertFalse(runs.check(snapshot, at("2026-11-06T10:00:00Z")))
    }

    @Test fun latestWindowStillRunningNeedsARefresh() {
        assertTrue(planRunsInFlight(snap(w("p1", 1, TriggerWindowState.Delivered), w("p1", 2, TriggerWindowState.Claimed))))
        assertTrue(planRunsInFlight(snap(w("p1", 2, TriggerWindowState.Dispatched))))
        assertTrue(planRunsInFlight(snap(w("p1", 2, TriggerWindowState.ActionDispatched), w("p2", 2, TriggerWindowState.Failed))))
    }

    @Test fun finishedLatestWindowsNeedNoRefresh() {
        assertFalse(planRunsInFlight(snap()))
        assertFalse(planRunsInFlight(snap(w("p1", 1, TriggerWindowState.Claimed), w("p1", 2, TriggerWindowState.Failed))))
        assertFalse(planRunsInFlight(snap(w("p1", 2, TriggerWindowState.Skipped), w("p2", 3, TriggerWindowState.Delivered))))
    }

    // The mission service was suspended after the results were saved, and this time the result was written as Unknown, which was changed to service or failure:
    // The list says "results to be confirmed" and reads it in the first place, or you'll have to quit before you can see the results
    @Test fun resultStillBeingConfirmedNeedsARefresh() {
        assertTrue(planRunsInFlight(snap(w("p1", 1, TriggerWindowState.Delivered), w("p1", 2, TriggerWindowState.Unknown))))
    }

    // The results are still undetermined (restarting pre-dispatch process, sending errors): the page is not always read every 2 second.
    // When you see it for the first time and wait for confirmation, it will be considered as if it has passed the upper limit; if it pops up again after that, it will still be read again.
    @Test fun aResultThatNeverGetsConfirmedStopsTheRefreshAfterAWhile() {
        val runs = PlanRunsInFlight(pendingMaxMs = 60_000L)
        val stale = snap(w("p1", 1, TriggerWindowState.Unknown))
        assertTrue(runs.check(stale, 1_000L))
        assertTrue(runs.check(stale, 60_999L))
        assertFalse(runs.check(stale, 61_000L))
        assertFalse(runs.check(stale, 600_000L))
        // Another plan just ran out of time to confirm: recalculation
        assertTrue(runs.check(snap(w("p1", 1, TriggerWindowState.Unknown), w("p2", 5, TriggerWindowState.Unknown)), 600_000L))
        // Still running away from this ceiling
        assertTrue(runs.check(snap(w("p1", 1, TriggerWindowState.Unknown), w("p3", 9, TriggerWindowState.Dispatched)), 10_000_000L))
    }
}
