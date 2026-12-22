package com.wangzan101.ultronpro.settings.ui

import org.junit.Rule
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.core.agent.RunProgress
import com.wangzan101.ultronpro.core.agent.TaskState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.wangzan101.ultronpro.settings.AccessibilityState
import com.wangzan101.ultronpro.settings.Problem
import org.junit.Test
import com.wangzan101.ultronpro.chat.ui.ChatViewModel
import com.wangzan101.ultronpro.chat.ui.Exchange
import com.wangzan101.ultronpro.chat.ui.ExchangeStatus
import com.wangzan101.ultronpro.chat.ui.StepRow
import com.wangzan101.ultronpro.ui.firstThatStarts

class StatusCopyTest {
    @get:Rule val texts = ChineseTexts()

    // The channel settings are closed, the first one stops
    @Test
    fun firstThatStartsFallsBack() {
        val tried = mutableListOf<String>()
        assertTrue(firstThatStarts(listOf("channel", "app")) { tried += it; it == "app" })
        assertEquals(listOf("channel", "app"), tried)
        tried.clear()
        assertTrue(firstThatStarts(listOf("channel", "app")) { tried += it; true })
        assertEquals(listOf("channel"), tried)
        assertFalse(firstThatStarts(listOf("channel", "app")) { false })
    }

    @Test
    fun unavailableAccessibilityDistinguishesEnabledFromOff() {
        assertEquals("The service for ULTRON-PRO is not open: please open ULTRON-PRO in the system settings.", StatusCopy.accessibilityUnavailable(enabled = false))
        val enabled = StatusCopy.accessibilityUnavailable(enabled = true)
        assertTrue(enabled.contains("Open"))
        assertTrue(enabled.contains("Reopen after Close"))
        assertTrue(enabled.contains("Allow restricted settings"))
        assertFalse(enabled.contains("It's not open"))
    }

    @Test
    fun restrictedAccessibilityPointsToAppInfoInsteadOfOnlyToggling() {
        val p = Problem.Accessibility(AccessibilityState.EnabledNotRunning, restrictedSettings = true)
        assertTrue(StatusCopy.banner(p).detail.contains("Allow restricted settings"))
        val e = StatusCopy.explain(p, "14")
        assertEquals(Fix.OpenAppInfo, e.fix)
        assertTrue(e.body.contains("Apply information"))
        assertTrue(e.body.contains("Allow restricted settings"))
    }

    @Test
    fun lockedAccessibilityKeepsTheUnlockGuidanceEvenWhenRestricted() {
        val p = Problem.Accessibility(
            AccessibilityState.EnabledNotRunning,
            userLocked = true,
            restrictedSettings = true,
        )
        assertTrue(StatusCopy.banner(p).detail.contains("Unlock it once"))
        val e = StatusCopy.explain(p, "14")
        assertNull(e.fix)
        assertNull(e.action)
        assertTrue(e.body.contains("Unlock it once"))
    }

    @Test
    fun paymentLinesOnePerField() {
        assertEquals("Commodities: latte, large \n amount: ¥18\n address: company front desk", StatusCopy.paymentLines("Latte, big cup", "¥18", "Company reception"))
        assertEquals("Amount: ¥18", StatusCopy.paymentLines(null, "¥18", " "))
        assertNull(StatusCopy.paymentLines(null, null, null))
    }

    // It's like a few steps at a time, and it says what it's doing
    @Test
    fun replayAndBatchCopy() {
        assertEquals("Implementation is proceeding expeditiously as has been the case (para. 2/5 Step)", StatusCopy.progress(RunProgress.Replay(2, 5)))
        assertEquals("One time to execute 3 steps", StatusCopy.progress(RunProgress.Batch(3)))
        assertEquals("Collected . 12/36. 2026-10-31", StatusCopy.progress(RunProgress.Task("Collected", 12, 36, "2026-10-31")))

        val ex = Exchange("Power Check", emptyList(), ExchangeStatus.Working, live = true)
        val replaying = ChatViewModel.reduce(ex, TaskState.Running(0, "Do as you've done in the past", progress = RunProgress.Replay(2, 5)))
        assertEquals("Implementation is proceeding expeditiously as has been the case (para. 2/5 Step)", replaying.line)
        val batching = ChatViewModel.reduce(replaying, TaskState.Running(1, "Together", "do_steps", RunProgress.Batch(3)))
        assertEquals("One time to execute 3 steps", batching.line)
        // The step list only lists what actually happened
        assertEquals(emptyList<StepRow>(), batching.steps)
    }

    @Test
    fun headsUpCopyForEachCombination() {
        val both = Problem.AttentionLowered(attention = true, result = true)
        val b = StatusCopy.banner(both)
        assertEquals("The \"need you to handle\" notice won't pop up", b.title)
        assertEquals(
            "When you take over or agree, such notifications are now only entered quietly and easily missed. The same is true of the \"mission results\" announcements. Point \"open\" and \"jump up on screen\" are opened" +
                "System Settings › Application › ULTRON-PRO › Notification › Need you to process › pop up on screen (some systems are called \"Staff Notification\")",
            b.detail,
        )
        assertEquals("Open it", b.link)
        assertEquals(Fix.OpenAttentionChannel, StatusCopy.directFix(both))
        assertEquals(Fix.OpenAttentionChannel, StatusCopy.explain(both, "14").fix)

        val attentionOnly = StatusCopy.banner(Problem.AttentionLowered(true, false))
        assertFalse(attentionOnly.detail.contains("Same thing"))

        val resultOnly = Problem.AttentionLowered(attention = false, result = true)
        assertEquals("Mission results will not pop up", StatusCopy.banner(resultOnly).title)
        assertTrue(StatusCopy.banner(resultOnly).detail.contains("Notification, Ziu, results, Ziu, pops up on the screen"))
        assertEquals(Fix.OpenResultChannel, StatusCopy.directFix(resultOnly))
        val e = StatusCopy.explain(resultOnly, "14")
        assertEquals("Open it", e.action)
        assertEquals(Fix.OpenResultChannel, e.fix)
    }
}
