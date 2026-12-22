package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.TaskState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportPolicyTest {
    private var now = 0L
    private val policy = ReportPolicy(clock = { now })

    @Test
    fun milestonesAlwaysReport() {
        val events = listOf(
            DeskEvent.Started("t1"),
            DeskEvent.Queued("t1", 1),
            DeskEvent.NeedsAnswer("t1", "Which one?", listOf("A", "B")),
            DeskEvent.NeedsAction("t1", ActionKind.Confirm),
            DeskEvent.NeedsAction("t1", ActionKind.Takeover),
            DeskEvent.NeedsAction("t1", ActionKind.Prerequisite),
            DeskEvent.Succeeded("t1", "Okay"),
            DeskEvent.Failed("t1", "It's not working"),
        )
        events.forEach { assertTrue(it.toString(), policy.shouldReport(it)) }
    }

    // The user stopped: he only brought back the chat with him, and didn't say anything
    @Test
    fun cancelledIsReportedOnlyWithNote() {
        assertFalse(policy.shouldReport(DeskEvent.Cancelled("t1")))
        assertTrue(policy.shouldReport(DeskEvent.Cancelled("t2", "We got a 3 home. We haven't even got a price")))
    }

    @Test
    fun progressIsQuietWithinWindowAfterLastReport() {
        assertTrue(policy.shouldReport(DeskEvent.Started("t1")))
        now = 89_999
        assertFalse(policy.shouldReport(DeskEvent.Progress("t1", "I'm looking for it")))
        now = 90_000
        assertTrue(policy.shouldReport(DeskEvent.Progress("t1", "Found it")))
        now = 120_000
        assertFalse(policy.shouldReport(DeskEvent.Progress("t1", "It's a bargain")))
    }

    @Test
    fun firstProgressWithoutEarlierReportIsReported() {
        assertTrue(policy.shouldReport(DeskEvent.Progress("t1", "I'm looking for it")))
    }

    @Test
    fun quietWindowIsPerTask() {
        assertTrue(policy.shouldReport(DeskEvent.Started("t1")))
        now = 10_000
        assertTrue(policy.shouldReport(DeskEvent.Progress("t2", "I'm looking for it")))
        assertFalse(policy.shouldReport(DeskEvent.Progress("t1", "I'm looking for it")))
    }

    @Test
    fun customQuietWindowIsHonored() {
        val short = ReportPolicy(clock = { now }, progressQuietMs = 1_000)
        assertTrue(short.shouldReport(DeskEvent.Started("t1")))
        now = 1_000
        assertTrue(short.shouldReport(DeskEvent.Progress("t1", "I'm looking for it")))
    }

    /** When no one is watching: no notifications will be sent for start, queue, and progress; only notifications for ending and preconditions will be sent. */
    @Test
    fun onlyEndingsAndPrerequisitesNotify() {
        // The answer, confirmation, taking over the task itself is a button-based notice, which you will be required to handle, and only the front desk will return to the session, without sending a second message;
        // The preconditions are not sent as a separate reminder, but as a note to the front desk.
        val quiet = listOf(
            DeskEvent.Started("t1"), DeskEvent.Queued("t1", 2), DeskEvent.Progress("t1", "Open Settings"),
            DeskEvent.NeedsAnswer("t1", "Which one?", null),
            DeskEvent.NeedsAction("t1", ActionKind.Confirm),
            DeskEvent.NeedsAction("t1", ActionKind.Takeover),
            // The user stopped it: only wrote back the session, no notice
            DeskEvent.Cancelled("t1"), DeskEvent.Cancelled("t1", "Half way"),
        )
        val loud = listOf(
            DeskEvent.NeedsAction("t1", ActionKind.Prerequisite),
            DeskEvent.Succeeded("t1", "Okay"),
            DeskEvent.Failed("t1", "It's not working"),
        )
        quiet.forEach { assertFalse(it.toString(), ReportPolicy.notifies(it)) }
        loud.forEach { assertTrue(it.toString(), ReportPolicy.notifies(it)) }
    }

    /** [ReportPolicy.saysEnding] and [ReportPolicy.shouldReport] have the same judgment for each ending. */
    @Test
    fun saysEndingMatchesWhatTheDeskReports() {
        val ends = listOf(TaskState.Succeeded("Okay"), TaskState.Failed("It's not working", FailKind.Environment), TaskState.Cancelled)
        for (end in ends) {
            val event = DeskEvents.classify("t1", running(), end)!!
            assertEquals(end.toString(), ReportPolicy(clock = { now }).shouldReport(event), ReportPolicy.saysEnding(end))
        }
        assertFalse(ReportPolicy.saysEnding(TaskState.Cancelled))
    }

    private fun running() = TaskState.Running(1, "Open Settings")
}
