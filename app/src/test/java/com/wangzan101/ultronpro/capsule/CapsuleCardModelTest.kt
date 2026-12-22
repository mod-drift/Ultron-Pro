package com.wangzan101.ultronpro.capsule

import org.junit.Rule
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.cap.web.KeptPage
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.chat.ui.Exchange
import com.wangzan101.ultronpro.chat.ui.ExchangeStatus
import com.wangzan101.ultronpro.chat.ui.StepRow
import com.wangzan101.ultronpro.chat.ui.StepState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapsuleCardModelTest {
    @get:Rule val texts = ChineseTexts()

    private fun card(
        key: String, state: TaskState, kind: CapsuleKind = CapsuleKind.Running, line: String = "", ahead: Int = 0, behind: Int = 0,
        exchange: Exchange? = null, onScreen: Boolean = true,
    ) = CardRun(CapsuleRun(key, "c-$key", state, goal = "goal$key", exchange = exchange, onScreen = onScreen), kind, line, ahead = ahead, behind = behind)

    /** Which thing the card is talking about (task card or dialogue card). */
    private fun keyOf(v: CardView?): String? = when (v) {
        is CardView.Detail -> v.run.run.key
        is CardView.Chat -> v.run?.run?.key
        else -> null
    }

    private val running = TaskState.Running(2, "note", "tap")

    // ---------- Just say one thing ----------

    @Test fun keptPageCardWhenNothingElse() {
        val kept = KeptPage(3, "c-k", "r-k", "Play Session", "course.example.com", null, null, 0, 7_200_000)
        val v = CapsuleCards.of(emptyList(), null, idle = CardView.Chat("c-x"), kept = kept)
        assertEquals(CardView.Kept(kept), v)
        // No input box on the card, no stop; "Open the conversation" to the conversation it came from
        assertNull(CapsuleCards.input(v!!))
        assertNull(CapsuleCards.stopKey(v))
        assertEquals("c-k", CapsuleCards.conversationOf(v))
        // Mission is still in progress or just after
        assertEquals("a", keyOf(CapsuleCards.of(listOf(card("a", running)), null, kept = kept)))
    }

    @Test fun oneRunOpensItsDetailDirectly() {
        val v = CapsuleCards.of(listOf(card("a", running)), null) as CardView.Detail
        assertEquals("a", v.run.run.key)
    }

    @Test fun severalRunsShowOnlyTheFirstInImportanceOrder() {
        // Press cardRuns (to process, in progress, just finish) to take the first item, no list
        val need = card("n", TaskState.WaitingInput("What time is it?"), CapsuleKind.NeedAnswer)
        val done = card("d", TaskState.Succeeded("Okay"), CapsuleKind.Done)
        assertEquals("n", keyOf(CapsuleCards.of(listOf(need, card("a", running), done))))
        assertEquals("a", keyOf(CapsuleCards.of(listOf(card("a", running), done))))
        // Only the ones that just ended: one, not the list
        assertEquals("d", keyOf(CapsuleCards.of(listOf(done, card("e", TaskState.Cancelled, CapsuleKind.Cancelled)))))
        assertNull(CapsuleCards.of(emptyList(), "c-a"))
    }

    // ---------- Task card or dialogue card ----------

    @Test fun taskCardOnlyWhileOperatingAScreenNow() {
        val waits = listOf(
            running to CapsuleKind.Running,
            TaskState.Held(GateReason("q")) to CapsuleKind.Held,
            TaskState.WaitingTakeover("login", "Login") to CapsuleKind.NeedTakeover,
            TaskState.WaitingInput("What time is it?") to CapsuleKind.NeedAnswer,
            TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.send, "Zhang San", "See you tomorrow", null, "com.chat")) to CapsuleKind.NeedConfirm,
        )
        for ((s, k) in waits) {
            assertTrue("$s on screen", CapsuleCards.of(listOf(card("a", s, k)), null) is CardView.Detail)
            // The same state of pure chat (no virtual screen, no web page) is a conversation card
            val chat = CapsuleCards.of(listOf(card("a", s, k, onScreen = false)), null) as CardView.Chat
            assertEquals("c-a", chat.target)
            assertEquals(CapsuleCards.content(card("a", s, k)), chat.content)
        }
    }

    @Test fun finishedAppTaskIsAChatCard() {
        // Operation and reply to App: The conversation card is in its current state (and the image is still out)
        for ((s, k) in listOf(
            TaskState.Succeeded("Okay") to CapsuleKind.Done,
            TaskState.Failed("I didn't find it", FailKind.GaveUp) to CapsuleKind.Failed,
            TaskState.Cancelled to CapsuleKind.Cancelled,
        )) {
            assertTrue("$s", CapsuleCards.of(listOf(card("a", s, k, onScreen = true)), null) is CardView.Chat)
            assertTrue(!CapsuleCards.taskCard(card("a", s, k, onScreen = true)))
        }
        // The one that's working becomes a chat
        assertTrue(CapsuleCards.taskCard(card("a", running)))
        assertTrue(!CapsuleCards.taskCard(card("a", running, onScreen = false)))
    }

    @Test fun stopKeyWhileStillGoing() {
        assertEquals("a", CapsuleCards.stopKey(CapsuleCards.of(listOf(card("a", running)), null)!!))
        assertEquals("a", CapsuleCards.stopKey(CapsuleCards.of(listOf(card("a", running, onScreen = false)), null)!!))
        assertEquals("a", CapsuleCards.stopKey(CapsuleCards.of(listOf(card("a", TaskState.WaitingInput("What time is it?"), CapsuleKind.NeedAnswer, onScreen = false)), null)!!))
        assertNull(CapsuleCards.stopKey(CapsuleCards.of(listOf(card("a", TaskState.Succeeded("Okay"), CapsuleKind.Done)), null)!!))
        assertNull(CapsuleCards.stopKey(CapsuleCards.of(listOf(card("a", TaskState.WaitingTakeover("login", "Login"), CapsuleKind.NeedTakeover)), null)!!))
        assertNull(CapsuleCards.stopKey(CardView.Chat("c1")))
    }

    // ---------- What to put in each state ----------

    @Test fun workingListsAllStepsEndingWithTheCurrentLine() {
        val ex = Exchange("g", listOf("Open the shopping", "Point Search Box", "Enter toothpaste", "Look at the results").map { StepRow(1, it, "", StepState.Ok) }, ExchangeStatus.Working, live = true)
        assertEquals(listOf("Open the shopping", "Point Search Box", "Enter toothpaste", "Look at the results", "It's a high-solder"), CapsuleCards.steps(ex, "It's a high-solder"))
        // That's the last step at this point: no repetition
        assertEquals(listOf("Open the shopping", "Point Search Box", "Enter toothpaste", "Look at the results"), CapsuleCards.steps(ex, "Look at the results"))
        assertEquals(listOf("I'm thinking about the next step"), CapsuleCards.steps(null, "I'm thinking about the next step"))
        assertEquals(CardContent.Working(listOf("I'm thinking")), CapsuleCards.content(card("a", running, line = "I'm thinking")))
    }

    @Test fun takeoverSaysWhyWithPaymentAndQueue() {
        val s = TaskState.WaitingTakeover("payment", "Enter the payment password", item = "Toothpaste", amount = "¥19.9", address = "Home")
        val first = CapsuleCards.content(card("a", s, CapsuleKind.NeedTakeover, "Need you: Pay", behind = 2)) as CardContent.Takeover
        assertEquals("Need you: Pay", first.need)
        assertEquals("Please enter the payment code for \n goods: toothpaste \n amount: ¥19.9\n address: Home", first.body)
        assertEquals("After this, you'll have to wait for 2", first.queueLine)
        assertTrue(first.canTakeOver)
        val queued = CapsuleCards.content(card("b", s, CapsuleKind.NeedTakeover, ahead = 1)) as CardContent.Takeover
        assertEquals(CapsuleCards.QUEUED_AHEAD, queued.queueLine)
        assertTrue(!queued.canTakeOver)
        assertNull((CapsuleCards.content(card("c", s, CapsuleKind.NeedTakeover)) as CardContent.Takeover).queueLine)
    }

    @Test fun confirmUsesTheChatCardCopy() {
        val s = TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.order, "Shop", "Two toothpaste", "¥19.9", "com.shop"))
        val ex = Exchange("g", emptyList(), ExchangeStatus.NeedsConfirmation("You agree:", "In the \n purchase amount: ¥19.9", 42), live = true)
        assertEquals(CardContent.Confirm("You agree:", "In the \n purchase amount: ¥19.9", 42), CapsuleCards.content(card("a", s, CapsuleKind.NeedConfirm, exchange = ex)))
        // The answer to this question is not yet agreed: the number and dialogue page, the same notification
        val raw = CapsuleCards.content(card("a", s, CapsuleKind.NeedConfirm)) as CardContent.Confirm
        assertEquals(ConfirmationNotifier.requestKey(s), raw.key)
        assertTrue(raw.body.contains("Amount: ¥19.9"))
    }

    @Test fun questionHeldAndResults() {
        assertEquals(CardContent.Question("Which one?", listOf("Large", "Small")), CapsuleCards.content(card("a", TaskState.WaitingInput(" Which one? ", listOf("Large", "", "Small")))))
        assertEquals(CardContent.Question("What time is it?", emptyList()), CapsuleCards.content(card("a", TaskState.WaitingInput("What time is it?"))))
        assertEquals(CardContent.Held("Line up", true), CapsuleCards.content(card("a", TaskState.Held(GateReason("q", "Line up", resumable = true)))))
        assertEquals(CardContent.Held("Wait a minute", false), CapsuleCards.content(card("a", TaskState.Held(GateReason("q")))))
        assertEquals(CardContent.Result(CapsuleKind.Done), CapsuleCards.content(card("a", TaskState.Succeeded("I'm on the list"))))
        assertEquals(CardContent.Result(CapsuleKind.Failed), CapsuleCards.content(card("a", TaskState.Failed("I didn't find it", FailKind.GaveUp))))
        assertEquals(CardContent.Result(CapsuleKind.Cancelled), CapsuleCards.content(card("a", TaskState.Cancelled)))
    }

    @Test fun workingStepsAreCappedKeepingTheNewest() {
        val ex = Exchange("g", (1..80).map { StepRow(1, "$it Step", "", StepState.Ok) }, ExchangeStatus.Working, live = true)
        val steps = CapsuleCards.steps(ex, "I'm thinking about the next step")
        assertEquals(CapsuleCards.STEPS, steps.size)
        assertEquals("32 Step", steps.first())
        assertEquals("I'm thinking about the next step", steps.last())
    }

    @Test fun screenOnlyBesideWorkTakeoverAndHeld() {
        assertTrue(CapsuleCards.showsScreen(CardContent.Working(emptyList())))
        assertTrue(CapsuleCards.showsScreen(CardContent.Takeover("", "", null, true)))
        assertTrue(CapsuleCards.showsScreen(CardContent.Held("", false)))
        assertTrue(!CapsuleCards.showsScreen(CardContent.Question("", emptyList())))
        assertTrue(!CapsuleCards.showsScreen(CardContent.Result(CapsuleKind.Done)))
    }

    // ---------- Input box ----------

    @Test fun inputGoesToTheRightPlace() {
        fun inputOf(state: TaskState, kind: CapsuleKind) = CapsuleCards.input(CapsuleCards.of(listOf(card("a", state, kind)), null)!!)?.kind
        assertEquals(CardInputKind.Steer, inputOf(running, CapsuleKind.Running))
        assertEquals(CardInputKind.Steer, inputOf(TaskState.Held(GateReason("q")), CapsuleKind.Held))
        assertEquals(CardInputKind.Answer, inputOf(TaskState.WaitingInput("What time is it?", listOf("8 points")), CapsuleKind.NeedAnswer))
        assertEquals(CardInputKind.Continue, inputOf(TaskState.Succeeded("Okay"), CapsuleKind.Done))
        assertEquals(CardInputKind.Continue, inputOf(TaskState.Failed("x", FailKind.Model), CapsuleKind.Failed))
        // You take over, you take care of that thing when you agree. No frame
        assertNull(inputOf(TaskState.WaitingTakeover("login", "Login"), CapsuleKind.NeedTakeover))
        val confirm = TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.send, "Zhang San", "See you tomorrow", null, "com.chat"))
        assertNull(inputOf(confirm, CapsuleKind.NeedConfirm))
        assertEquals(CardInput(CapsuleCards.HINT_START, CardInputKind.Start), CapsuleCards.input(CardView.Chat(null)))
        assertEquals(CardInput(CapsuleCards.HINT_CONTINUE, CardInputKind.Continue), CapsuleCards.input(CapsuleCards.of(listOf(card("a", TaskState.Succeeded("Okay"), CapsuleKind.Done)), null)!!))
        // You can interject when you're talking; you can deal with that when you want to agree
        assertEquals(CardInputKind.Steer, CapsuleCards.input(CapsuleCards.of(listOf(card("a", running, onScreen = false)), null)!!)?.kind)
        assertNull(CapsuleCards.input(CapsuleCards.of(listOf(card("a", confirm, CapsuleKind.NeedConfirm, onScreen = false)), null)!!))
    }

    @Test fun afterSendingTheCardFollowsThatConversation() {
        val done = card("a", TaskState.Succeeded("Okay"), CapsuleKind.Done)
        val other = card("b", running)
        // The one that ended the conversation
        assertEquals("a", keyOf(CapsuleCards.of(listOf(other, done), follow = "c-a")))
        // New mission's up: priority in progress
        val again = card("a2", running).let { it.copy(run = it.run.copy(conversationId = "c-a")) }
        assertEquals("a2", keyOf(CapsuleCards.of(listOf(other, done, again), follow = "c-a")))
        // The conversation followed was no longer a task: first in order
        assertEquals("b", keyOf(CapsuleCards.of(listOf(other, done), follow = "c-gone")))
    }

    @Test fun idleCardWhenNoRuns() {
        val idle = CardView.Chat("c1", title = "- Get toothpaste")
        assertEquals(idle, CapsuleCards.of(emptyList(), null, idle = idle))
        assertEquals("c1", idle.target)
        assertNull(idle.copy(fresh = true).target)
        // Do not show idle cards when a task is performed
        assertTrue(CapsuleCards.of(listOf(card("a", running)), null, idle = idle) is CardView.Detail)
    }

    /**
     * The conversation the user is currently in takes priority over other conversations that have ended and are still pending: otherwise, after opening a new conversation on the conversation page, clicking on the capsule will still be the result card of the old conversation.
     * The tasks that have just ended in the same conversation still count, and the tasks in progress still take priority.
     */
    @Test fun idleCardOfTheConversationOnScreenBeatsAnEndedRunFromAnother() {
        val ended = card("a", TaskState.Succeeded("Okay"), CapsuleKind.Done)
        val fresh = CardView.Chat(null, fresh = true, current = true)
        assertEquals(fresh, CapsuleCards.of(listOf(ended), null, idle = fresh))
        // New conversation is coming out, running: mission cards are going to be the same
        assertTrue(CapsuleCards.of(listOf(card("r", running)), null, idle = fresh) is CardView.Detail)
        // The one that just ended in the same conversation: show it, not empty cards
        assertEquals("a", keyOf(CapsuleCards.of(listOf(ended), null, idle = CardView.Chat("c-a", current = true))))
        // The "Recent Dialogue" in the background is not stolen: it's not the user's right now
        assertEquals("a", keyOf(CapsuleCards.of(listOf(ended), null, idle = CardView.Chat("c-z", title = "Something else"))))
        // No mission, no backstage, no page: the same page, not to be left empty
        val kept = KeptPage(3, "c-k", "r-k", "Play Session", "course.example.com", null, null, 0, 7_200_000)
        assertEquals(CardView.Kept(kept), CapsuleCards.of(emptyList(), null, idle = fresh, kept = kept))
    }

    /** The task in the following conversation has ended: the card remains on its result and is not replaced by free cards in the conversation the user is currently in. */
    @Test fun followedEndedRunBeatsTheIdleCardOfTheCurrentConversation() {
        val ended = card("a", TaskState.Succeeded("Okay"), CapsuleKind.Done)
        val current = CardView.Chat("c-z", current = true)
        assertEquals("a", keyOf(CapsuleCards.of(listOf(ended), follow = "c-a", idle = current)))
        // The conversation followed was no longer a task: the rest of the conversation was business as usual
        assertEquals(current, CapsuleCards.of(listOf(ended), follow = "c-gone", idle = current))
    }

    @Test fun hideHintMentionsTheTileOnlyWhenItCanBeAdded() {
        // Unable to add to shortcut settings when only to open in settings; also to use shortcuts
        val plain = CardCopy.hiddenHint()
        assertTrue(plain, "Sets, twilight, suspension capsules" in plain)
        assertFalse(plain, "Paste" in plain)
        val tile = CardCopy.hiddenHint(tile = true)
        assertTrue(tile, "Sets, twilight, suspension capsules" in tile)
        assertTrue(tile, "ULTRON-PRO capsules" in tile)
    }
}
