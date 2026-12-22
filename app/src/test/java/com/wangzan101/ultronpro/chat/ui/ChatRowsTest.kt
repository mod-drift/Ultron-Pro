package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.cap.phone.setup.PhoneSetupPrompt
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatRowsTest {
    private fun count(
        exchanges: List<Exchange>,
        phoneSetupRow: Int? = null,
        hasBlocked: Boolean = false,
    ) = chatItemCount(exchanges, kept = null, phoneSetupRow, hasBlocked)

    @Test
    fun fixedReminderKeepsItsReceiptIdWithoutAnExpiredRunLink() {
        val id = "reminder:plan:100"
        for (status in listOf("succeeded", "failed", "unverified")) {
            val ex = ChatReduce.fromTurn(Turn("Synchronising folder", "Drink", status, runId = id))
            assertEquals(id, ex.runId)
            assertNull(ex.recordedRun)
            assertEquals(listOf("u0", "r0"), chatItemKeys(listOf(ex), null, null, false))
        }
        // Timed tasks with a real running record can still be viewed.
        val task = ChatReduce.fromTurn(Turn("Check the weather", "Clear", "succeeded", runId = "run-1"))
        assertEquals("run-1", task.recordedRun)
        assertEquals(listOf("u0", "s0", "r0"), chatItemKeys(listOf(task), null, null, false))
    }

    @Test
    fun emptyAndBlockedStatesHaveTheirActualRows() {
        assertEquals(1, count(emptyList()))
        assertEquals(1, count(emptyList(), hasBlocked = true))
        assertEquals(1, count(emptyList(), phoneSetupRow = -1, hasBlocked = true))
    }

    @Test
    fun appendedTurnAdvancesTheTailBeforeLazyListMeasuresIt() {
        val previous = List(30) { Exchange("Problem $it", emptyList(), ExchangeStatus.Done("Answer $it", null), live = false) }
        val oldTail = count(previous) - 1
        val sent = previous + Exchange("Just sent a new round", emptyList(), ExchangeStatus.Working, live = true)
        // The new round is a user bubble, a task card, and three answers. This target is based on the current state, not on several of the old layouts.
        assertEquals(oldTail + 3, count(sent) - 1)
    }

    @Test
    fun streamingAnswerAndOptionalRowsStayAlignedWithTheDsl() {
        val working = Exchange("Question", emptyList(), ExchangeStatus.Working, live = true, draft = "Answering")
        // Words, mission cards, answers that are growing up, answers that are coming out
        assertEquals(4, count(listOf(working)))
        // Done: original, close line (readable on run record), answer
        val done = working.copy(status = ExchangeStatus.Done("Answer", null), draft = null, runId = "run")
        assertEquals(3, count(listOf(done)))
        assertEquals(4, count(listOf(done), phoneSetupRow = -1))
        assertEquals(5, count(listOf(done), phoneSetupRow = -1, hasBlocked = true))
    }

    @Test
    fun setupLineFollowsTheTurnThatNeededThePhone() {
        val first = Exchange("Apply", emptyList(), ExchangeStatus.Failed("The cell phone's not ready"), live = false, runId = "run-1")
        val second = Exchange("Let's talk", emptyList(), ExchangeStatus.Done("Okay", null), live = false, runId = "run-2")
        val both = listOf(first, second)
        // Hang on to the round that triggered it: one more line after the first round, no end
        assertEquals(
            listOf("u0", "s0", "r0", "ps0", "u1", "s1", "r1"),
            chatItemKeys(both, kept = null, phoneSetupRow = phoneSetupRow(PhoneSetupPrompt.Need("c", "run-1"), "c", both), hasBlocked = false),
        )
        // Not enough to fit the exact turn (numbers are not synchronized): hang on to the end, as usual
        assertEquals(
            listOf("u0", "s0", "r0", "u1", "s1", "r1", "phone-setup"),
            chatItemKeys(both, kept = null, phoneSetupRow = phoneSetupRow(PhoneSetupPrompt.Need("c", "run-9"), "c", both), hasBlocked = false),
        )
    }

    @Test
    fun setupLineStaysOutOfOtherConversationsAndEmptyLists() {
        val ex = Exchange("Question", emptyList(), ExchangeStatus.Done("Answer", null), live = false, runId = "run-1")
        val list = listOf(ex)
        // Other conversations trigger: no display here
        assertEquals(null, phoneSetupRow(PhoneSetupPrompt.Need("other", "run-1"), "c", list))
        // This conversation, numbering, is right: Follow that round
        assertEquals(0, phoneSetupRow(PhoneSetupPrompt.Need("c", "run-1"), "c", list))
        // This conversation, the numbering, is not right or is not recorded: hang on
        assertEquals(-1, phoneSetupRow(PhoneSetupPrompt.Need("c", "run-9"), "c", list))
        assertEquals(-1, phoneSetupRow(PhoneSetupPrompt.Need("c", null), "c", list))
        // No triggers, no rotations: none shown
        assertEquals(null, phoneSetupRow(null, "c", list))
        assertEquals(null, phoneSetupRow(PhoneSetupPrompt.Need("c", "run-1"), "c", emptyList()))
    }

    @Test
    fun keysListRowsInTheSameOrderTheDslEmitsThem() {
        val working = Exchange("Question", emptyList(), ExchangeStatus.Working, live = true, draft = "Answering")
        assertEquals(listOf("u0", "s0", "d0", "r0"), chatItemKeys(listOf(working), kept = null, phoneSetupRow = null, hasBlocked = false))

        val steer = SteerNote("s1", "Turn it into a window", SteerState.Joined, interrupted = "Interrupted", finished = "I'm changing it")
        val done = Exchange(
            "Payment", emptyList(), ExchangeStatus.Done("Completed", null), live = false, runId = "run",
            steers = listOf(steer),
            files = listOf(SharedFile("a.txt", 1L, "a.txt", "content://a")),
        )
        assertEquals(
            listOf("u0", "m0-s1", "s0", "r0", "f0"),
            chatItemKeys(listOf(done), kept = null, phoneSetupRow = null, hasBlocked = false),
        )
    }

    @Test
    fun targetKeysPointAtTheRenderedRow() {
        val steer = SteerNote("s1", "Turn it into a window", SteerState.Joined, interrupted = "Interrupted", finished = "I'm changing it")
        val done = Exchange(
            "Payment", emptyList(), ExchangeStatus.Done("Completed", null), live = false, runId = "run",
            steers = listOf(steer),
            files = listOf(SharedFile("a.txt", 1L, "a.txt", "content://a")),
        )
        val list = listOf(done)
        assertEquals("u0", chatTargetKey(list, ChatTarget.Message(0, null)))
        assertEquals("m0-s1", chatTargetKey(list, ChatTarget.Message(0, 0)))
        assertEquals("u0", chatTargetKey(list, ChatTarget.Reply(0, 0, interrupted = false)))
        assertEquals("u0", chatTargetKey(list, ChatTarget.Reply(0, 0, interrupted = true)))
        assertEquals("f0", chatTargetKey(list, ChatTarget.Files(0)))
        assertEquals("r0", chatTargetKey(list, ChatTarget.Status(0)))
        assertNull(chatTargetKey(list, ChatTarget.Message(1, null)))
    }

    @Test
    fun withdrawnSteerFallsBackToTheTurnStart() {
        val withdrawn = SteerNote("s1", "If you withdraw,", SteerState.Withdrawn)
        val done = Exchange("Question", emptyList(), ExchangeStatus.Done("Answer", null), live = false, steers = listOf(withdrawn))
        assertEquals("u0", chatTargetKey(listOf(done), ChatTarget.Message(0, 0)))
    }
}
