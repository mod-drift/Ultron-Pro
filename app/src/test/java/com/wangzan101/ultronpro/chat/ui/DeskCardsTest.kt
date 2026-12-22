package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.frontdesk.DeskStep
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskView
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.ui.components.StepState as TimelineState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Everything dispatched by the front desk is hung with a card below the round in which it was dispatched for the first time, and the row key is counted according to this (automatically scrolling to the end, jumping to the card, and counting according to it). */
class DeskCardsTest {
    @get:Rule val texts = ChineseTexts()

    private fun view(id: String, state: DeskTaskPhase = DeskTaskPhase.Running) = DeskTaskView(id, "Task $id", state, null, null)
    private fun ask(goal: String, vararg tasks: String) = Exchange(goal, emptyList(), ExchangeStatus.Done("", null), live = false, deskReply = "Okay", deskTasks = tasks.toList())

    @Test fun eachTaskCardSitsUnderTheTurnThatSentIt() {
        val turns = listOf(ask("Coffee", "a"), ask("Tickets", "b", "c"))
        val desk = DeskCards.of(turns, listOf(view("a"), view("b"), view("c", DeskTaskPhase.NeedsYou)))
        assertEquals(
            listOf("u0", "r0", "dt-a", "u1", "r1", "dt-b", "dt-c"),
            chatItemKeys(turns, kept = null, phoneSetupRow = null, hasBlocked = false, desk = desk),
        )
        assertEquals(setOf("a", "b", "c"), desk.carded)
    }

    /** The first item in the reported row is the item being reported, and the card is still in its original round; the same item appears twice and is only hung once; items that are not on the front desk list are not drawn. */
    @Test fun reportsAndRepeatsDoNotDuplicateCards() {
        val report = Exchange("", emptyList(), ExchangeStatus.Done("", null), live = false, deskReply = "It's done", deskTasks = listOf("a", "d"))
        val turns = listOf(ask("Coffee", "a"), report, ask("One more", "a", "gone"))
        val desk = DeskCards.of(turns, listOf(view("a", DeskTaskPhase.Done), view("d")))
        assertEquals(
            listOf("u0", "r0", "dt-a", "r1", "dt-d", "u2", "r2"),
            chatItemKeys(turns, kept = null, phoneSetupRow = null, hasBlocked = false, desk = desk),
        )
    }

    @Test fun failedAndDeclinedStepsKeepTheirExplanationEvenWhenLastOrWaiting() {
        val steps = deskActionSteps(listOf(
            RunEvent.Activity(100, 1, "act", "phone_tap", effect = "changed"),
            RunEvent.Activity(200, 2, "act", "phone_tap", effect = "operation_failed", failed = true),
            RunEvent.Activity(300, 3, "act", "memory_save", effect = "sensitive", failed = true),
        ), { if (it == "phone_tap") "click" else "remember" }, { it })
        assertEquals(listOf(
            DeskStep("Click", 100, actionStep = 1),
            DeskStep("Click · ${tr(R.string.step_failed)}", 200, failed = true, actionStep = 2),
            DeskStep("Remember, ${tr(R.string.step_declined_sensitive)}", 300, failed = true, actionStep = 3),
        ), steps)
        assertEquals(TimelineState.Failed, steps[1].cardState(last = false, waiting = false))
        assertEquals(TimelineState.Failed, steps[2].cardState(last = true, waiting = true))
        assertEquals(TimelineState.Done, steps[0].cardState(last = false, waiting = false))
        assertEquals(TimelineState.Current, steps[0].cardState(last = true, waiting = false))
        assertEquals(TimelineState.Paused, steps[0].cardState(last = true, waiting = true))
    }

    @Test fun rawUrlAndUnknownToolStayOutOfActionText() {
        val attempt = RunEvent.Activity(100, 1, "act", "private_tool", "https://example.org/path?token=secret", failed = true)
        val step = deskActionSteps(listOf(attempt), { it }, { it }).single()
        assertEquals("Other operations . example.org failed", step.text)
    }
}
