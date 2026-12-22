package com.wangzan101.ultronpro.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class RunInboxTest {
    @Test fun withdrawingOneMessageLeavesTheOthersInOrder() {
        val inbox = RunInbox()
        inbox.steer("a", "Change that")
        inbox.steer("b", "Leave that")
        assertTrue(inbox.withdrawSteer("a"))
        assertFalse(inbox.withdrawSteer("a"))
        assertEquals(listOf(RunInbox.UserSteer("b", "Leave that")), inbox.takeSteers())
    }

    @Test fun withdrawingTheLastMessageClearsTheWakeup() {
        val inbox = RunInbox()
        inbox.steer("a", "Withdrawn")
        assertTrue(inbox.withdrawSteer("a"))
        assertFalse(inbox.hasSteers())
        assertTrue(inbox.redirects.tryReceive().isFailure)
        assertTrue(inbox.close().isEmpty())
    }

    @Test fun consumedOrClosedMessagesCannotBeWithdrawn() {
        val consumed = RunInbox()
        consumed.steer("a", "Handed over to the model")
        assertEquals(1, consumed.takeSteers().size)
        assertFalse(consumed.withdrawSteer("a"))
        val closed = RunInbox()
        closed.steer("b", "Leave it to the next task")
        closed.close()
        assertFalse(closed.withdrawSteer("b"))
        assertEquals(listOf(RunInbox.UserSteer("b", "Leave it to the next task")), closed.handoffUnconsumed())
    }

    // The computer's additional is only for the current task, and it's fixed: the cell phone is not going to come back, and it's going to be sent to the model
    @Test fun remoteSteersCannotBeWithdrawn() {
        val inbox = RunInbox()
        inbox.steerCurrent("r", "Computer Add")
        inbox.steer("p", "Cell phone plug in")
        assertFalse(inbox.withdrawSteer("r"))
        assertTrue(inbox.withdrawSteer("p"))
        assertTrue(inbox.hasSteers())
        assertEquals(listOf(RunInbox.UserSteer("r", "Computer Add", currentTaskOnly = true)), inbox.takeSteers())
    }

    @Test fun withdrawalAndModelPickupHaveOnlyOneWinner() {
        repeat(100) {
            val inbox = RunInbox()
            inbox.steer("a", "The original")
            val withdrawn = AtomicBoolean()
            val editor = Thread { withdrawn.set(inbox.withdrawSteer("a")) }
            editor.start()
            val pickedUp = inbox.takeSteers()
            editor.join()
            assertEquals(1, (if (withdrawn.get()) 1 else 0) + pickedUp.size)
        }
    }

    /** The answer is the user ' s own: the tag (painted) that happens to be with the page value of a small application is removed and is not treated as a page value. */
    @Test fun answersDropPageValueMarks() = kotlinx.coroutines.test.runTest {
        val inbox = RunInbox()
        var got: String? = null
        inbox.bind(object : RunInbox.Handler {
            override suspend fun answer(text: String, askId: String?): Boolean { got = text; return true }
            override suspend fun confirm(choice: com.wangzan101.ultronpro.core.action.ConfirmChoice, askId: String?) = false
            override suspend fun handBack(result: com.wangzan101.ultronpro.core.tool.HandBack, askId: String?) = false
            override fun cancel() {}
        })
        assertEquals(InputReceipt.Accepted, inbox.send(RunInput.Answer("Yes " + com.wangzan101.ultronpro.core.miniapp.PageValues.mark("Two boxes"))))
        assertEquals("Yes, two boxes", got)
    }
}
