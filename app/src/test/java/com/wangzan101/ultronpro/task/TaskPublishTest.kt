package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.TaskState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The final state reported by the loop is written out without publishing: the final state is only written by TaskRun.end after remembering the current run number.
 * Otherwise, the interface is closed, the running number is empty and there is no "see process" on the card.
 */
class TaskPublishTest {
    @Test fun loopTerminalStatesAreNotPublished() {
        assertFalse(TaskService.loopMayPublish(TaskState.Succeeded("ok")))
        assertFalse(TaskService.loopMayPublish(TaskState.Failed("x", FailKind.GaveUp)))
        assertFalse(TaskService.loopMayPublish(TaskState.Cancelled))
        assertFalse(TaskService.loopMayPublish(TaskState.Idle))
        assertTrue(TaskService.loopMayPublish(TaskState.Running(1, "Look at the screen", "phone_observe")))
        assertTrue(TaskService.loopMayPublish(TaskState.WaitingInput("Which one?", null)))
    }
}
