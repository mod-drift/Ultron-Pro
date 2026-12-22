package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.RunProgress
import com.wangzan101.ultronpro.core.agent.TaskStage
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.i18n.ChineseTexts
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class TaskChipLabelTest {
    @get:Rule val texts = ChineseTexts()
    private val running = TaskState.Running(3, "private note", reason = "private reason")
    private val stage = TaskStage(1, 3, "Tickets", "Train 12306 Tickets")
    private fun label(state: TaskState) = taskChip(RunOrigin.Ui, state, stage)

    @Test fun onlyActiveUserStartedTasksRequestAChip() {
        for (origin in RunOrigin.entries - RunOrigin.Ui) assertNull(taskChip(origin, running))
        for (state in listOf(TaskState.Idle, TaskState.Held(GateReason.queued("next")), TaskState.Cancelled, TaskState.Succeeded("done"))) {
            assertNull(label(state))
        }
    }

    @Test fun currentStageSurvivesToolsThinkingAndUnrelatedQuantities() {
        for (tool in listOf(null, "phone_observe", "phone_tap", "web_navigate")) {
            assertEquals("1/3 ticketing", label(running.copy(tool = tool, progress = RunProgress.Batch(20))))
        }
        assertEquals("1/3 ticketing", label(running.copy(progress = RunProgress.Task("private", 5, 8, null))))
        assertEquals("1/3 Railways 12306 Tickets", chipDetail(running, stage))
        assertEquals("I'm getting ready", taskChip(RunOrigin.Ui, running.copy(step = 0)))
        assertEquals("Under implementation", taskChip(RunOrigin.Ui, running))
        assertEquals("I'm thinking", chipDetail(running))
    }

    @Test fun personalDetailsNeverBecomeWaitingLabels() {
        val request = ConfirmationRequest(IrrevAction.order, "private recipient", "private content", null, "app")
        assertEquals("When you agree", label(TaskState.WaitingConfirmation(request)))
        assertEquals("Wait for your answer", label(TaskState.WaitingInput("private question")))
        assertEquals("Waiting for you to take over", label(TaskState.WaitingTakeover("payment", "private", amount = "999")))
        assertEquals("Waiting for the unlock", label(TaskState.Held(TaskGate.LOCKED)))
    }
}
