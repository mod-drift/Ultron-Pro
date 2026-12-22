package com.wangzan101.ultronpro.core.trigger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerToggleTest {
    private val now = 1_000_000L

    private fun plan(enabled: Boolean = false) =
        TriggerDefinition("plan", "thread", "goal", now + 60_000, enabled = enabled)

    private fun window(dueAtMs: Long, state: TriggerWindowState = TriggerWindowState.Delivered) =
        TriggerWindow("plan", dueAtMs, dueAtMs, state = state)

    private fun engine(plan: TriggerDefinition, window: TriggerWindow?): TriggerEngine {
        val store = MemoryTriggerStore(TriggerSnapshot(listOf(plan), listOfNotNull(window)))
        return TriggerEngine(store, {}, dispatch = { _, _ -> })
    }

    /** Manually run only at the time of the "now" and will not take away the next time of the plan, so it can be opened again after the suspension. */
    @Test fun manualRunDoesNotBlockResumingAOneShot() {
        val plan = plan()
        val manual = window(now)

        assertTrue(plan.canToggle(listOf(manual)))
        assertTrue(engine(plan, manual).setEnabled(plan.id, true, now))
    }

    /** Once the one-time plan runs according to the planned time, it cannot be turned on again. If you want to run again, you must change the time or execute it immediately; the judgment of the switch and the engine must be consistent. */
    @Test fun aOneShotThatUsedItsOwnSlotCannotBeResumed() {
        val plan = plan()
        val used = window(plan.nextAtMs)

        assertFalse(plan.canToggle(listOf(used)))
        assertFalse(engine(plan, used).setEnabled(plan.id, true, now))
    }

    @Test fun enabledPlansCanAlwaysBePaused() {
        val plan = plan(enabled = true)
        assertTrue(plan.canToggle(listOf(window(plan.nextAtMs))))
    }

    /** The user paused the plan while the condition check was still running: no more actions can be dispatched after this check is completed, and Dispatched will not be left in the ledger. */
    @Test fun pausingAConditionPlanSkipsItsInFlightWindow() {
        val plan = plan(enabled = true).copy(conditionGoal = "price above 100")
        val checking = window(plan.nextAtMs, TriggerWindowState.Dispatched)
        val store = MemoryTriggerStore(TriggerSnapshot(listOf(plan), listOf(checking)))

        assertTrue(TriggerEngine(store, {}, dispatch = { _, _ -> }).setEnabled(plan.id, false, now))

        val skipped = store.windows().single { it.key == checking.key }
        assertEquals(TriggerWindowState.Skipped, skipped.state)
        assertEquals(CONDITION_PLAN_DISABLED, skipped.reason)
        assertTrue(store.windows().none { it.state == TriggerWindowState.Dispatched })
        assertFalse(store.get(plan.id)!!.enabled)
    }

    @Test fun repeatingPlansStayToggleable() {
        val plan = plan().copy(intervalMs = 60_000)

        assertTrue(plan.canToggle(emptyList()))
        assertTrue(engine(plan, null).setEnabled(plan.id, true, now))
    }
}
