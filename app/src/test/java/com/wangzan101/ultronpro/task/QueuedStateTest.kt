package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.capsule.CapsuleCards
import com.wangzan101.ultronpro.capsule.CapsuleKind
import com.wangzan101.ultronpro.capsule.CapsuleRun
import com.wangzan101.ultronpro.capsule.CardContent
import com.wangzan101.ultronpro.capsule.CardRun
import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.chat.ui.ChatCopy
import com.wangzan101.ultronpro.chat.ui.ChatViewModel
import com.wangzan101.ultronpro.chat.ui.Exchange
import com.wangzan101.ultronpro.chat.ui.ExchangeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

/** The task is in line for the start of the line, but not for the start: all the places are in line, not the time has passed, and not the "continue" (no point has been started). */
class QueuedStateTest {
    @get:Rule val texts = ChineseTexts()

    private val why = "Line up: 1 missions ahead"
    private val queued = TaskState.Held(GateReason.queued(why))

    @Test fun queuedIsNotResumable() {
        assertFalse(queued.reason.resumable)
        assertFalse(queued.reason.needsYou)
    }

    @Test fun chatCardShowsQueuedNotPaused() {
        val ex = ChatViewModel.reduce(Exchange("Room reservations", emptyList(), ExchangeStatus.Working, live = true), queued)
        assertEquals(ExchangeStatus.Queued(why), ex.status)
        assertEquals("Line up" to ChatCopy.Tone.Accent, ChatCopy.subtitle(ex, null))
    }

    // If you cannot click Continue (for example, waiting for you to make a selection on the screen), you will not be allowed to continue in the conversation.
    @Test fun chatCardOffersContinueOnlyWhenResumable() {
        val ex = Exchange("x", emptyList(), ExchangeStatus.Working, live = true)
        assertEquals(ExchangeStatus.Paused("Moved it", true), ChatViewModel.reduce(ex, TaskState.Held(TaskGate.paused("Moved it"))).status)
        assertEquals(ExchangeStatus.Paused("Choose", false), ChatViewModel.reduce(ex, TaskState.Held(TaskGate.userStep("Choose"))).status)
    }

    @Test fun notificationSaysQueued() {
        assertEquals("Line up" to why, TaskService.describe(queued))
        assertEquals("Paused" to "Moved it", TaskService.describe(TaskState.Held(TaskGate.paused("Moved it"))))
    }

    @Test fun capsuleCardHasNoContinue() {
        assertEquals(CardContent.Held(why, false), CapsuleCards.content(CardRun(CapsuleRun("a", "c-a", queued, goal = "Room reservations"), CapsuleKind.Held, "")))
    }
}
