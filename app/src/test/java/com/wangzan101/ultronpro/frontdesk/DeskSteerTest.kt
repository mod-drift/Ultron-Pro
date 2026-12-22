package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The front desk adds the subtask through the local interrupt ([com.wangzan101.ultronpro.task.TaskRun.steer]), and does not use the remote append:
 * Remote addition requires the task to have an MCP external number. The sub-task sent by the front desk does not have it, and you will never be able to make up for it by taking that route.
 * A real TaskRun requires a running task service to be built. The JVM test cannot be built. Here, judge whether it is collected or not based on the direction recorded by TaskRun.steer.
 */
class DeskSteerTest {
    private class Steers(private val outcome: SteerState) {
        val notes = mutableListOf<SteerNote>()
        fun steer(text: String, id: String) { notes += SteerNote(id, text, outcome) }
    }

    @Test fun receivedByInboxIsAccepted() {
        val run = Steers(SteerState.Received)
        assertTrue(steerLocally("And tomorrow, by the way", run::steer) { run.notes })
        assertEquals("And tomorrow, by the way", run.notes.single().text)
    }

    @Test fun deferredToNextIsAccepted() {
        val run = Steers(SteerState.Next)
        assertTrue(steerLocally("And tomorrow, by the way", run::steer) { run.notes })
    }

    @Test fun cancelledBecauseStoppedIsRefused() {
        val run = Steers(SteerState.Cancelled)
        assertFalse(steerLocally("And tomorrow, by the way", run::steer) { run.notes })
    }

    @Test fun missingNoteIsRefused() {
        assertFalse(steerLocally("And tomorrow, by the way", { _, _ -> }) { emptyList() })
    }
}
