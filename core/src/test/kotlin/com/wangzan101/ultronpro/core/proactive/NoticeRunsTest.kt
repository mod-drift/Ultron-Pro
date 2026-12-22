package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.general.NOTICES_READ
import com.wangzan101.ultronpro.core.learn.memory.TaskMemory
import com.wangzan101.ultronpro.core.learn.memory.TaskMemoryRecorder
import com.wangzan101.ultronpro.core.run.record.RunEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeRunsTest {
    private val private = "Mom said she was in the hospital on Friday"

    private fun act(step: Int, kind: String, label: String, target: String? = null) =
        RunEvent.Activity(step * 100L, step, kind, label, target = target)

    private fun recorded(events: List<RunEvent>): TaskMemory =
        TaskMemoryRecorder.record("What's the big news today?", events, now = 9_000L, id = "r1")!!

    private fun everyWord(m: TaskMemory) = listOf(m.goal, m.conclusion) + m.steps.flatMap { listOf(it.label, it.detail) }

    @Test fun aRunThatCalledTheNoticeToolKeepsOnlyTheOutcomeWord() {
        val events: List<RunEvent> = listOf(
            act(1, "observe", NOTICES_READ), act(2, "observe", NOTICES_READ),
            RunEvent.TaskEnded(500L, "succeeded", "One important one: $private"),
        )
        val before = recorded(events)
        assertTrue("The answer was in the summary before it was processed", before.conclusion.contains(private))
        val m = NoticeRuns.summary(before, events, noticeTurnInContext = false)
        assertEquals("Completed", m.conclusion)
        assertFalse(everyWord(m).any { it.contains(private) })
        // Other forms of care: if the target is the user, the steps are only the name of the tool
        assertEquals(before.goal, m.goal)
        assertEquals(before.steps, m.steps)
        assertEquals(before.id, m.id)
    }

    @Test fun theJudgedReasonGoesTooNotJustTheAnswer() {
        val events: List<RunEvent> = listOf(
            act(1, "observe", NOTICES_READ), act(2, "act", "tap", target = "com.example.chat"),
            RunEvent.TaskEnded(400L, "succeeded", "Reply: $private"),
            RunEvent.OutcomeJudged(500L, "done", "The answer refers to $private"),
        )
        val m = NoticeRuns.summary(recorded(events), events, noticeTurnInContext = false)
        assertEquals("Done", m.conclusion)
        assertFalse(everyWord(m).any { it.contains(private) })
    }

    @Test fun aRunInAReminderConversationCountsAsHavingReadThem() {
        // No means of reading the notice, but the reminder is that the round is in the above
        val events: List<RunEvent> = listOf(
            act(1, "act", "launch_app", target = "com.example.chat"), act(2, "act", "tap", target = "com.example.chat"),
            RunEvent.TaskEnded(500L, "failed", "I didn't find the \"$private\" one"),
        )
        assertTrue(NoticeRuns.readNotices(events, noticeTurnInContext = true))
        assertEquals("Failed", NoticeRuns.summary(recorded(events), events, noticeTurnInContext = true).conclusion)
    }

    @Test fun carryingTheDigestBlockAloneDoesNotCount() {
        // The "from the circular" paragraph, but the original text was not read: As usual. Otherwise, the summary of almost every mission in the unconservative file is not answered
        val events: List<RunEvent> = listOf(
            RunEvent.State(10L, ObservedContext.RUN_STATE, "420"),
            act(1, "act", "launch_app", target = "com.example.shop"), act(2, "act", "tap", target = "com.example.shop"),
            RunEvent.TaskEnded(500L, "succeeded", "One American cup down"),
        )
        assertFalse(NoticeRuns.readNotices(events, noticeTurnInContext = false))
        val before = recorded(events)
        assertEquals("Completed: Single American cup is now available", before.conclusion)
        assertEquals(before, NoticeRuns.summary(before, events, noticeTurnInContext = false))
    }

    @Test fun anOrdinaryRunIsLeftAsItWas() {
        val events: List<RunEvent> = listOf(
            act(1, "observe", "list_elements", target = "com.example.shop"), act(2, "act", "tap", target = "com.example.shop"),
            RunEvent.OutcomeJudged(500L, "partial", "Only the shopping cart"),
        )
        val before = recorded(events)
        assertEquals("Only part of it: just a shopping cart", before.conclusion)
        assertEquals(before, NoticeRuns.summary(before, events, noticeTurnInContext = false))
    }

    @Test fun outcomeAloneCoversEveryEndingAndAnEmptyOne() {
        fun ended(outcome: String) = TaskMemoryRecorder.outcome(listOf(RunEvent.TaskEnded(1L, outcome, private)))
        assertEquals(listOf("Completed", "Completed (not verified)", "Failed", "Canceled", "Error", ""),
            listOf("succeeded", "unverified", "failed", "cancelled", "error", "something_else").map(::ended))
        assertEquals("", TaskMemoryRecorder.outcome(emptyList()))
        assertEquals("It didn't work out", TaskMemoryRecorder.outcome(listOf(RunEvent.OutcomeJudged(1L, "not_possible", private))))
    }
}
