package com.wangzan101.ultronpro.task.ui

import com.wangzan101.ultronpro.core.trigger.TriggerWindow
import com.wangzan101.ultronpro.core.trigger.TriggerWindowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlanFailureReasonTest {
    private fun window(state: TriggerWindowState, reason: String?) =
        TriggerWindow(triggerId = "p1", dueAtMs = 1L, claimedAtMs = 1L, state = state, reason = reason)

    /** The planning page displays the reason for failure (Design Draft §17 Article 2): Write down the reason for the failure and bring it with you. */
    @Test fun failedWindowShowsItsRecordedReason() {
        assertEquals("The model doesn't match", failedReason(window(TriggerWindowState.Failed, "The model doesn't match")))
    }

    /** The usual "no success" is written without a reason (or only blanks); the change of lines in the cause is a line and not high in the list. */
    @Test fun blankReasonsAndOtherStatesShowNoReason() {
        assertNull(failedReason(window(TriggerWindowState.Failed, null)))
        assertNull(failedReason(window(TriggerWindowState.Failed, "  \n ")))
        assertNull(failedReason(window(TriggerWindowState.Skipped, "condition_not_met")))
        assertEquals("I can't open the page. Try it again", failedReason(window(TriggerWindowState.Failed, " The web page doesn't open the \n ")))
    }
}
