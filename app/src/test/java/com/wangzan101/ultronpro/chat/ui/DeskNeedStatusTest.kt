package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.task.TaskGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** On the question card of the main chat, press the draw button according to the current status of the thing you are doing: take over, draw something if you want to do it first, queue, lock screen, and do not draw while running. */
class DeskNeedStatusTest {
    @Test fun takeoverKeepsReasonMessageAndPaymentLines() {
        val status = ChatReduce.needStatus(TaskState.WaitingTakeover("payment", "Confirmed payments", "Film tickets", "¥45", "Wanda Shadow City"), { it })
        assertEquals(ExchangeStatus.NeedsTakeover("payment", "Confirmed payments", "Film tickets", "¥45", "Wanda Shadow City"), status)
    }

    @Test fun heldThatNeedsYouIsAPausedCard() {
        val status = ChatReduce.needStatus(TaskState.Held(GateReason("x", "Open the barrier first", resumable = true, needsYou = true)), { it })
        assertEquals(ExchangeStatus.Paused("Open the barrier first", true), status)
    }

    @Test fun queuedLockedAndRunningDrawNothing() {
        assertNull(ChatReduce.needStatus(TaskState.Held(GateReason(GateReason.QUEUED, "Class number 2")), { it }))
        assertNull(ChatReduce.needStatus(TaskState.Held(TaskGate.LOCKED), { it }))
        assertNull(ChatReduce.needStatus(TaskState.Idle, { it }))
    }

    @Test fun seatWaitDrawsNoCardAndShowsAWorkingLine() {
        val held = TaskState.Held(GateReason.waitingSeat("When the \"Buy the food\" is over,", "c2"))
        assertNull(ChatReduce.needStatus(held, { it }))
        val ex = ChatReduce.state(Exchange("Tickets", emptyList(), ExchangeStatus.Working, live = true), held, { it })
        assertEquals(ExchangeStatus.Working, ex.status)
        assertEquals("When the \"Buy the food\" is over,", ex.line)
    }

    @Test fun seatWaitLineKnowsHolderUntilTheSeatIsGranted() {
        val held = TaskState.Held(GateReason.waitingSeat("When the \"Buy the food\" is over,", "c2"))
        val waiting = ChatReduce.state(Exchange("Tickets", emptyList(), ExchangeStatus.Working, live = true), held, { it })
        assertEquals("c2", waiting.seatHolder)
        assertNull(ChatReduce.state(waiting, TaskState.Running(step = 1, note = ""), { it }).seatHolder)
    }
}
