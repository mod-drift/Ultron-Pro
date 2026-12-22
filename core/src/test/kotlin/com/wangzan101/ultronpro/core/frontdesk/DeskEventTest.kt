package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeskEventTest {
    private fun running(narration: String?) = TaskState.Running(step = 1, note = "tap", narration = narration)

    private fun classify(previous: TaskState?, next: TaskState) = DeskEvents.classify("t1", previous, next)

    @Test
    fun idleToRunningIsStarted() {
        assertEquals(DeskEvent.Started("t1"), classify(TaskState.Idle, running("Open Settings")))
    }

    @Test
    fun firstSeenRunningIsStarted() {
        assertEquals(DeskEvent.Started("t1"), classify(null, running("Open Settings")))
    }

    @Test
    fun queuedToRunningIsStarted() {
        assertEquals(DeskEvent.Started("t1"), classify(TaskState.Held(GateReason.queued("There's a 1 in front of you")), running(null)))
    }

    @Test
    fun seatWaitThenRunningIsNotStartedAgain() {
        val seat = TaskState.Held(GateReason.waitingSeat("When the \"Buy the food\" is over,", "c2"))
        assertNull(classify(running("Open Settings"), seat))
        assertNull(classify(seat, running("Open Settings")))
    }

    @Test
    fun seatWaitIsStillRunningPhase() {
        assertEquals(DeskTaskPhase.Running, deskPhaseOf(TaskState.Held(GateReason.waitingSeat("Wait till another mission runs out of cell phones", null))))
    }

    @Test
    fun narrationChangeIsCleanedProgress() {
        val event = classify(running("Open Settings"), running("The line of \"Jan San's birthday party\""))
        assertEquals(DeskEvent.Progress("t1", "I ordered the \"Birth Party\" line"), event)
    }

    @Test
    fun progressLineIsNotCut() {
        val event = classify(running("a"), running("Word".repeat(500))) as DeskEvent.Progress
        assertEquals(500, event.line.length)
    }

    @Test
    fun narrationUnchangedAfterCleaningIsNull() {
        assertNull(classify(running("Click [1,2]"), running("Click [3,4]")))
    }

    @Test
    fun narrationBlankAfterCleaningIsNull() {
        assertNull(classify(running("Open Settings"), running("[120, 340]")))
        assertNull(classify(running("Open Settings"), running(null)))
    }

    @Test
    fun otherRunningFieldsChangingIsNull() {
        assertNull(classify(running("Open Settings"), TaskState.Running(step = 2, note = "swipe", narration = "Open Settings")))
    }

    @Test
    fun waitingInputIsNeedsAnswer() {
        assertEquals(
            DeskEvent.NeedsAnswer("t1", "Which one?", listOf("A", "B")),
            classify(running("Find a store"), TaskState.WaitingInput("Which one?", listOf("A", "B"))),
        )
    }

    @Test
    fun waitingConfirmationIsConfirmAction() {
        val next = TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.send, target = "Zhang San", content = "Here we are", amount = null, app = "chat"))
        assertEquals(DeskEvent.NeedsAction("t1", ActionKind.Confirm), classify(running("Send Message"), next))
    }

    @Test
    fun waitingTakeoverIsTakeoverAction() {
        assertEquals(
            DeskEvent.NeedsAction("t1", ActionKind.Takeover),
            classify(running("Login"), TaskState.WaitingTakeover("login", "Please log in")),
        )
    }

    @Test
    fun heldNeedingYouIsPrerequisiteAction() {
        val held = TaskState.Held(GateReason("unlock", needsYou = true))
        assertEquals(DeskEvent.NeedsAction("t1", ActionKind.Prerequisite), classify(running("Open"), held))
    }

    @Test
    fun heldNotNeedingYouIsNull() {
        assertNull(classify(running("Open"), TaskState.Held(GateReason("network"))))
    }

    @Test
    fun terminalStatesMapToTerminalEvents() {
        assertEquals(DeskEvent.Succeeded("t1", "It's set"), classify(running("Order"), TaskState.Succeeded("It's set")))
        assertEquals(
            DeskEvent.Failed("t1", "I didn't find it"),
            classify(running("Find"), TaskState.Failed("I didn't find it", FailKind.GaveUp)),
        )
        assertEquals(DeskEvent.Cancelled("t1"), classify(running("Find"), TaskState.Cancelled))
    }

    @Test
    fun succeededAnswerKeepsTheWholeResult() {
        val event = classify(running("Read it"), TaskState.Succeeded("x".repeat(20_000))) as DeskEvent.Succeeded
        assertEquals(20_000, event.answer.length)
    }

    @Test
    fun unchangedStateIsNull() {
        val waiting = TaskState.WaitingInput("Which one?", listOf("A", "B"))
        assertNull(classify(waiting, waiting))
        assertNull(classify(TaskState.Cancelled, TaskState.Cancelled))
        assertNull(classify(running("Open Settings"), running("Open Settings")))
    }

    @Test
    fun idleIsNull() {
        assertNull(classify(null, TaskState.Idle))
    }

    @Test
    fun stripDetailsRemovesCoordinatesOnly() {
        assertEquals("Point, Title \"x\"", stripDetails("Point [1, 2]"))
    }
}
