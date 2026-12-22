package com.wangzan101.ultronpro.capsule

import org.junit.Rule
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.cap.web.KeptPage
import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.RunProgress
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.takeover.Takeover
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapsuleModelTest {
    @get:Rule val texts = ChineseTexts()

    private val model = CapsuleModel(reasonLabel = { if (it == "payment") "Payments" else null })

    private fun inputs(
        vararg runs: CapsuleRun,
        mode: CapsuleMode = CapsuleMode.DuringTasks,
        foreground: Boolean = false,
        interactive: Boolean = true,
        service: Boolean = true,
        cardOpen: Boolean = false,
        kept: KeptPage? = null,
        viewing: String? = null,
    ) = CapsuleInputs(runs.toList(), mode, foreground, interactive, service, cardOpen, kept, viewing = viewing)

    private val kept = KeptPage(1, "c-k", "r-k", "Open this class. Hang on", "course.example.com", null, null, 0, 7_200_000)

    private fun run(key: String, state: TaskState, stage: Takeover.Stage = Takeover.Stage.None) = CapsuleRun(key, "c-$key", state, stage)
    private fun running(said: String? = null, step: Int = 3, reason: String? = null, progress: RunProgress? = null) =
        TaskState.Running(step, "note", "tap", progress, reason, narration = said)
    private val takeover = TaskState.WaitingTakeover("payment", "Enter the payment password")
    private val confirm = TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.send, "Zhang San", "See you tomorrow", null, "com.chat"))

    private fun shown(v: CapsuleView): CapsuleView.Shown = v as? CapsuleView.Shown ?: error("expected shown, got $v")

    // ---------- When not to display ----------

    @Test fun hiddenWhenOffForegroundLockedOrNoService() {
        val r = run("a", running("Looking for toothpaste"))
        assertEquals(CapsuleView.Hidden, model.update(inputs(r, mode = CapsuleMode.Off), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(r, foreground = true), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(r, interactive = false), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(r, service = false), 0))
        assertEquals("Looking for toothpaste", shown(model.update(inputs(r), 0)).text)
    }

    @Test fun noTasksHiddenDuringTasksIdleIconWhenAlways() {
        assertEquals(CapsuleView.Hidden, model.update(inputs(), 0))
        assertEquals(CapsuleKind.Idle, shown(model.update(inputs(mode = CapsuleMode.Always), 0)).kind)
        // Even if it is always displayed, it will still be displayed in the ULTRON-PRO interface and will not be displayed when the screen is locked.
        assertEquals(CapsuleView.Hidden, model.update(inputs(mode = CapsuleMode.Always, foreground = true), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(mode = CapsuleMode.Always, interactive = false), 0))
    }

    // ---------- The page left running in the background ----------

    @Test fun keptPageStaysShownWhenNoTaskRuns() {
        // No task: "Rear pages running" is the conversation it comes from; it's also "showing" when it's not an idle icon
        for (mode in listOf(CapsuleMode.DuringTasks, CapsuleMode.Always)) {
            val v = shown(model.update(inputs(mode = mode, kept = kept), 0))
            assertEquals(CapsuleKind.KeptPage, v.kind)
            assertEquals("Backstage webpage running", v.text)
            assertEquals("c-k", v.conversationId)
            assertTrue(v.pill)
        }
        // Switches are " never shown" , in ULTRON-PRO, and not shown when locked (notified)
        assertEquals(CapsuleView.Hidden, model.update(inputs(mode = CapsuleMode.Off, kept = kept), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(foreground = true, kept = kept), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(interactive = false, kept = kept), 0))
    }

    @Test fun runningTaskAndFreshResultComeBeforeKeptPage() {
        assertEquals(CapsuleKind.Running, shown(model.update(inputs(run("a", running("Searching")), kept = kept), 0)).kind)
        // We'll stop for a while. We'll stop the page
        val done = run("a", TaskState.Succeeded("Okay"))
        assertEquals(CapsuleKind.Done, shown(model.update(inputs(done, kept = kept), 10)).kind)
        assertEquals(CapsuleKind.KeptPage, shown(model.update(inputs(done, kept = kept), 10 + CapsuleModel.LINGER_MS)).kind)
        assertTrue(!CapsuleKind.KeptPage.active && !CapsuleKind.KeptPage.needsYou)
    }

    @Test fun modeParsesWithAlwaysDefault() {
        assertEquals(CapsuleMode.Always, CapsuleMode.parse(null))
        assertEquals(CapsuleMode.Always, CapsuleMode.parse("something-old"))
        CapsuleMode.entries.forEach { assertEquals(it, CapsuleMode.parse(it.name)) }
    }

    // ---------- That line ----------

    @Test fun runningTextNarrationThenReasonThenFallback() {
        assertEquals("- Looking for toothpaste", CapsuleModel.runningText(running("  Searching for \n toothpaste ", reason = "Find a search box")))
        assertEquals("Find a search box", CapsuleModel.runningText(running(" ", reason = "Find a search box")))
        assertEquals(CapsuleModel.THINKING, CapsuleModel.runningText(running()))
        assertEquals(CapsuleModel.PREPARING, CapsuleModel.runningText(running(step = 0)))
        assertEquals("Follow the course. 3/7", CapsuleModel.runningText(running("Looking for toothpaste", progress = RunProgress.Replay(3, 7))))
        assertEquals("One 4 step at a time", CapsuleModel.runningText(running(progress = RunProgress.Batch(4))))
        assertEquals("Saved . 36/36 . 36", CapsuleModel.runningText(running(progress = RunProgress.Task("Saved", 36, 36, "Article 36"))))
    }

    @Test fun eachStateHasItsLine() {
        fun line(state: TaskState, stage: Takeover.Stage = Takeover.Stage.None) =
            shown(CapsuleModel(reasonLabel = { if (it == "payment") "Payments" else null }).update(inputs(run("a", state, stage)), 0))
        assertEquals(CapsuleKind.NeedTakeover to "Need you: Pay", line(takeover, Takeover.Stage.Waiting).let { it.kind to it.text })
        assertEquals("Need you: Log in", line(TaskState.WaitingTakeover("login", "Please log in"), Takeover.Stage.Waiting).text)
        assertEquals(CapsuleKind.NeedConfirm to "You agree: Send", line(confirm).let { it.kind to it.text })
        assertEquals(CapsuleKind.NeedAnswer to "ULTRON-PRO asks you: Which color?", line(TaskState.WaitingInput("Which color?")).let { it.kind to it.text })
        assertEquals(CapsuleKind.Held to "Wait a minute: You opened this App", line(TaskState.Held(GateReason("paused", "You opened this"))).let { it.kind to it.text })
        // You have to do something on your phone:
        val pick = line(TaskState.Held(GateReason("waiting_user", "\"Crying\" is asking which one to use. Please pick it on the screen", needsYou = true)))
        assertEquals(CapsuleKind.NeedStep to "You need to \"chat\" who you're asking. Please pick it on the screen", pick.kind to pick.text)
        assertTrue(pick.kind.needsYou)
        assertEquals("Wait a minute", line(TaskState.Held(GateReason("waiting_unlock"))).text)
        val bar = line(takeover, Takeover.Stage.HandedOver)
        assertEquals(CapsuleKind.HandedOver, bar.kind)
        assertEquals(CapsuleModel.HANDED_OVER, bar.text)
        assertEquals("Pay up. Make it back to the right", bar.detail)
        // Returned, recycled, not gone: no more
        assertEquals(CapsuleKind.Running, line(takeover).kind)
    }

    // ---------- Priority and number of items ----------

    @Test fun highestPriorityWinsAndCountsTasks() {
        val v = shown(model.update(inputs(run("a", running("Looking for toothpaste")), run("b", TaskState.WaitingInput("Which one?"))), 0))
        assertEquals(CapsuleKind.NeedAnswer, v.kind)
        assertEquals("b", v.runKey)
        assertEquals("c-b", v.conversationId)
        assertEquals(2, v.count)
        assertEquals(1, v.needCount)
        assertEquals("1 is your business", v.text)
    }

    @Test fun severalRunningAddCount() {
        val v = shown(model.update(inputs(run("a", running("Looking for toothpaste")), run("b", running("Watching the weather"))), 0))
        // When the same thing is important, say the one that starts first
        assertEquals("a", v.runKey)
        assertEquals("- Looking for toothpaste", v.text)
        assertEquals(0, v.needCount)
    }

    @Test fun priorityOrder() {
        val held = TaskState.Held(GateReason("paused", "Wait a minute"))
        val all = listOf(
            run("run", running("x")), run("held", held), run("ask", TaskState.WaitingInput("?")), run("ok", confirm),
            run("need", takeover, Takeover.Stage.Waiting), run("hand", TaskState.WaitingTakeover("login", "Login"), Takeover.Stage.HandedOver),
        )
        val expected = listOf("hand", "need", "ok", "ask", "held", "run")
        for (i in expected.indices) {
            val left = all.filter { it.key in expected.drop(i) }
            assertEquals(expected[i], shown(CapsuleModel().update(inputs(*left.toTypedArray()), 0)).runKey)
        }
    }

    @Test fun handedOverBarSaysWhoIsWaitingBehind() {
        val v = shown(model.update(inputs(
            run("a", takeover, Takeover.Stage.HandedOver), run("b", TaskState.WaitingTakeover("login", "Login"), Takeover.Stage.Waiting),
        ), 0))
        assertEquals(CapsuleKind.HandedOver, v.kind)
        assertEquals("After this, you'll have to wait for 1", v.detail)
    }

    // ---------- Pause at least 1.5 seconds for each sentence ----------

    @Test fun sentenceStaysAtLeastMinimumAndLatestWins() {
        assertEquals("One", shown(model.update(inputs(run("a", running("One"))), 0)).text)
        assertEquals("One", shown(model.update(inputs(run("a", running("Two"))), 500)).text)
        val v = shown(model.update(inputs(run("a", running("III"))), 900))
        assertEquals("One", v.text)
        assertEquals(CapsuleModel.MIN_SENTENCE_MS, model.nextChangeAt)
        // And then, the last one, the middle one, doesn't appear
        assertEquals("III", shown(model.update(inputs(run("a", running("III"))), CapsuleModel.MIN_SENTENCE_MS)).text)
        assertNull(model.nextChangeAt)
    }

    @Test fun stateChangeSwitchesAtOnce() {
        model.update(inputs(run("a", running("One"))), 0)
        val v = shown(model.update(inputs(run("a", TaskState.WaitingInput("Which one?"))), 100))
        assertEquals("ULTRON-PRO asks you: Which one?", v.text)
    }

    // ---------- Only widen, not narrow ----------

    @Test fun widthEpochHoldsWithinStateAndRenewsOnChange() {
        val first = shown(model.update(inputs(run("a", running("One"))), 0)).widthEpoch
        assertEquals(first, shown(model.update(inputs(run("a", running("A long one"))), 2_000)).widthEpoch)
        assertEquals(first, shown(model.update(inputs(run("a", running("Short"))), 4_000)).widthEpoch)
        val need = shown(model.update(inputs(run("a", TaskState.WaitingInput("?"))), 5_000)).widthEpoch
        assertNotEquals(first, need)
        val back = shown(model.update(inputs(run("a", running("One"))), 6_000)).widthEpoch
        assertNotEquals(need, back)
        // And one thing else, you re-defined the width
        assertNotEquals(back, shown(model.update(inputs(run("b", running("One"))), 7_000)).widthEpoch)
    }

    // ---------- One is still unfolding ----------

    @Test fun runningRestsAsBallAndStepsNeverExpandIt() {
        val first = shown(model.update(inputs(run("a", running("Looking for toothpaste"))), 0))
        assertEquals(CapsuleKind.Running to false, first.kind to first.pill)
        // Changed several steps: one more
        for ((t, said) in listOf(2_000L to "It's a bargain", 4_000L to "I'm looking at freight", 6_000L to "I'm on the list")) {
            assertTrue(!shown(model.update(inputs(run("a", running(said))), t)).pill)
        }
        assertTrue(!shown(model.update(inputs(run("a", TaskState.Held(GateReason("paused", "Wait a minute")))), 7_000)).pill)
    }

    @Test fun severalRunsCountOnTheBall() {
        val v = shown(model.update(inputs(run("a", running("x")), run("b", running("y")), run("c", TaskState.Held(GateReason("paused")))), 0))
        assertEquals(3, v.count)
        assertTrue(!v.pill)
    }

    @Test fun needYouStaysAPillUntilTheCardIsOpened() {
        model.update(inputs(run("a", running("x"))), 0)
        val need = shown(model.update(inputs(run("a", confirm)), 100))
        assertEquals(CapsuleKind.NeedConfirm to true, need.kind to need.pill)
        // It will not shrink by itself, nor will it schedule the next change.
        assertNull(model.nextChangeAt)
        assertTrue(shown(model.update(inputs(run("a", confirm)), 600_000)).pill)
        // I saw it on the card. It was one
        model.update(inputs(run("a", confirm), cardOpen = true), 600_100)
        val ball = shown(model.update(inputs(run("a", confirm)), 600_200))
        assertEquals(CapsuleKind.NeedConfirm to false, ball.kind to ball.pill)
    }

    @Test fun aNewNeedExpandsAgain() {
        model.update(inputs(run("a", confirm)), 0)
        model.update(inputs(run("a", confirm), cardOpen = true), 10)
        assertTrue(!shown(model.update(inputs(run("a", confirm)), 20)).pill)
        // The same thing turns into another waiting: the spread
        val ask = TaskState.WaitingInput("Which color?")
        assertTrue(shown(model.update(inputs(run("a", ask)), 30)).pill)
        model.update(inputs(run("a", ask), cardOpen = true), 40)
        assertTrue(!shown(model.update(inputs(run("a", ask)), 50)).pill)
        // And the other one: "Scramble, write "2 for you."
        val two = shown(model.update(inputs(run("a", ask), run("b", takeover, Takeover.Stage.Waiting)), 60))
        assertEquals("2 is your business" to true, two.text to two.pill)
    }

    @Test fun aNeedThatComesBackAfterBeingResolvedExpandsAgain() {
        model.update(inputs(run("a", confirm)), 0)
        model.update(inputs(run("a", confirm), cardOpen = true), 10)
        model.update(inputs(run("a", running("x"))), 20)
        assertTrue(shown(model.update(inputs(run("a", confirm)), 30)).pill)
    }

    // ---------- After finishing ----------

    @Test fun doneExpandsThenBallWithBadgeThenGone() {
        model.update(inputs(run("a", running("x"))), 0)
        val done = shown(model.update(inputs(run("a", TaskState.Succeeded("Okay"))), 1_000))
        assertEquals(CapsuleKind.Done to true, done.kind to done.pill)
        assertEquals("c-a", done.conversationId)
        assertEquals(1_000 + CapsuleModel.PILL_MS, model.nextChangeAt)
        // The task has been removed from the list, and the model remembers it; if it is retracted, it is still done (corner mark)
        val ball = shown(model.update(inputs(), 1_000 + CapsuleModel.PILL_MS))
        assertEquals(CapsuleKind.Done to false, ball.kind to ball.pill)
        assertEquals(1_000 + CapsuleModel.LINGER_MS, model.nextChangeAt)
        assertEquals(CapsuleView.Hidden, model.update(inputs(), 1_000 + CapsuleModel.LINGER_MS))
    }

    @Test fun afterLingerAlwaysModeReturnsToIdle() {
        model.update(inputs(run("a", TaskState.Failed("I didn't find it", FailKind.GaveUp)), mode = CapsuleMode.Always), 0)
        assertEquals(CapsuleKind.Idle, shown(model.update(inputs(mode = CapsuleMode.Always), CapsuleModel.LINGER_MS)).kind)
    }

    @Test fun endedRunStaysGoneThoughStillListed() {
        // When the task list does not change, the caller always lists the stopped task.
        val a = run("a", TaskState.Cancelled)
        assertTrue(shown(model.update(inputs(a), 0)).pill)
        assertEquals(CapsuleView.Hidden, model.update(inputs(a), CapsuleModel.LINGER_MS))
        // Enter ULTRON-PRO and come out: no more "stopped"
        assertEquals(CapsuleView.Hidden, model.update(inputs(a, foreground = true), CapsuleModel.LINGER_MS + 1_000))
        assertEquals(CapsuleView.Hidden, model.update(inputs(a), CapsuleModel.LINGER_MS + 2_000))
        assertNull(model.nextChangeAt)
    }

    @Test fun endedWhileHiddenCountsItsTimeToo() {
        // Ended in ULTRON-PRO, passed 10 seconds before returning to another App: does not appear again
        val a = run("a", TaskState.Succeeded("Okay"))
        assertEquals(CapsuleView.Hidden, model.update(inputs(a, foreground = true), 0))
        assertEquals(CapsuleView.Hidden, model.update(inputs(a), 60_000))
        assertEquals(CapsuleView.Hidden, model.update(inputs(a), 60_100))
        // It's the same thing that ends when the screens are off or locked
        val b = run("b", TaskState.Cancelled)
        assertEquals(CapsuleView.Hidden, model.update(inputs(b, interactive = false), 100_000))
        assertEquals(CapsuleView.Hidden, model.update(inputs(b), 200_000))
        assertEquals(CapsuleView.Hidden, model.update(inputs(b), 200_100))
    }

    @Test fun failedAndCancelledHaveTheirLines() {
        assertEquals(CapsuleKind.Failed, shown(CapsuleModel().update(inputs(run("a", TaskState.Failed("x", FailKind.Model))), 0)).kind)
        val stopped = shown(CapsuleModel().update(inputs(run("a", TaskState.Cancelled)), 0))
        assertEquals(CapsuleKind.Cancelled to "Stopped", stopped.kind to stopped.text)
    }

    @Test fun activeTaskOutranksLingeringDone() {
        model.update(inputs(run("a", TaskState.Succeeded("Okay"))), 0)
        val v = shown(model.update(inputs(run("b", running("Watching the weather"))), 100))
        assertEquals(CapsuleKind.Running, v.kind)
        assertEquals("b", v.runKey)
        // It's not "the Ns" that ends
        assertEquals(1, v.count)
    }

    // ---------- When the card is expanded ----------

    @Test fun openCardStopsTheClockForEndedRuns() {
        model.update(inputs(run("a", running("x"))), 0)
        model.update(inputs(run("a", TaskState.Succeeded("Okay")), cardOpen = true), 1_000)
        // And it's going on: it's been a long time, and it's not going to change
        val v = shown(model.update(inputs(cardOpen = true), 100_000))
        assertEquals(CapsuleKind.Done, v.kind)
        assertNull(model.nextChangeAt)
        assertEquals(listOf("a"), model.cardRuns().map { it.run.key })
        // And then it's: I saw it. It's a sign with an accelerator, and then it's going to go the rest of the time
        val after = shown(model.update(inputs(), 200_000))
        assertEquals(CapsuleKind.Done to false, after.kind to after.pill)
        assertEquals(200_000 + CapsuleModel.LINGER_MS, model.nextChangeAt)
        assertEquals(CapsuleView.Hidden, model.update(inputs(), 200_000 + CapsuleModel.LINGER_MS))
    }

    @Test fun openCardKeepsAlreadyLingeringRunsUntilClosed() {
        model.update(inputs(run("a", TaskState.Succeeded("Okay"))), 0)
        model.update(inputs(cardOpen = true), 5_000)
        assertEquals(1, model.cardRuns().size)
        model.update(inputs(cardOpen = true), 1_000_000)
        assertEquals(1, model.cardRuns().size)
        // Time passed before expansion: only LINGER_MS - 5_000 after collection
        assertTrue(!shown(model.update(inputs(), 1_000_000)).pill)
        assertEquals(CapsuleView.Hidden, model.update(inputs(), 1_000_000 + CapsuleModel.LINGER_MS - 5_000))
    }

    // ---------- Result that has not been read yet: the entrance in the fan shape is left until you have read it ----------

    @Test fun unseenResultOutlivesTheLingerUntilViewed() {
        val a = run("a", TaskState.Succeeded("Okay"))
        model.update(inputs(run("a", running("x")), mode = CapsuleMode.Always), 0)
        model.update(inputs(a, mode = CapsuleMode.Always), 1_000)
        // Return to the idle icon after stopping: the result entrance is still there
        val idle = shown(model.update(inputs(mode = CapsuleMode.Always), 1_000 + CapsuleModel.LINGER_MS + 60_000))
        assertEquals(CapsuleKind.Idle, idle.kind)
        assertEquals(listOf("a" to CapsuleKind.Done), model.unseen().map { it.run.key to it.kind })
        // I don't even know how to watch the screens or talk to anyone else
        model.update(inputs(mode = CapsuleMode.Always, interactive = false), 200_000)
        model.update(inputs(mode = CapsuleMode.Always, foreground = true, viewing = "c-other"), 210_000)
        assertEquals(listOf("a"), model.unseen().map { it.run.key })
        // I saw that conversation in the card: No more
        model.viewed("c-a")
        assertTrue(model.unseen().isEmpty())
    }

    @Test fun openingTheConversationInUltronProCountsAsViewed() {
        model.update(inputs(run("a", TaskState.Failed("I didn't find it", FailKind.GaveUp))), 0)
        model.update(inputs(), CapsuleModel.LINGER_MS)
        // The current conversation remembered when ULTRON-PRO is not in the foreground does not count
        model.update(inputs(viewing = "c-a"), CapsuleModel.LINGER_MS + 1)
        assertEquals(listOf("a"), model.unseen().map { it.run.key })
        model.update(inputs(foreground = true, viewing = "c-a"), CapsuleModel.LINGER_MS + 2)
        assertTrue(model.unseen().isEmpty())
        // And then the conversation ended: never left
        model.update(inputs(run("b", TaskState.Succeeded("Okay")), foreground = true, viewing = "c-b"), 100_000)
        assertTrue(model.unseen().isEmpty())
    }

    @Test fun newerResultReplacesTheOlderEntry() {
        model.update(inputs(run("a", TaskState.Succeeded("Okay"))), 0)
        model.update(inputs(), CapsuleModel.LINGER_MS)
        model.update(inputs(run("b", TaskState.Cancelled)), 50_000)
        assertEquals(listOf("b" to CapsuleKind.Cancelled), model.unseen().map { it.run.key to it.kind })
        assertEquals(CapsuleModel.UNSEEN_KEEP, model.unseen().size)
    }

    @Test fun closingTheCapsuleOrDeletingTheChatClearsTheEntry() {
        model.update(inputs(run("a", TaskState.Succeeded("Okay")), mode = CapsuleMode.Always), 0)
        model.update(inputs(mode = CapsuleMode.Off), CapsuleModel.LINGER_MS)
        assertTrue(model.unseen().isEmpty())
        model.update(inputs(run("b", TaskState.Succeeded("Okay")), mode = CapsuleMode.Always), 50_000)
        model.forget("c-b")
        assertTrue(model.unseen().isEmpty())
    }

    @Test fun idleIconOpensTheIdleCardAfterAResultHasGone() {
        val a = run("a", TaskState.Cancelled)
        model.update(inputs(a, mode = CapsuleMode.Always), 0)
        assertEquals(CapsuleKind.Idle, shown(model.update(inputs(a, mode = CapsuleMode.Always), CapsuleModel.LINGER_MS)).kind)
        // Caller also lists the idle icon for the paused task: it's an empty card, not the task
        val v = shown(model.update(inputs(a, mode = CapsuleMode.Always, cardOpen = true), CapsuleModel.LINGER_MS + 60_000))
        assertEquals(CapsuleKind.Idle, v.kind)
        val idle = CardView.Chat("c-b", title = "Tickets")
        assertEquals(idle, CapsuleCards.of(model.cardRuns(), idle = idle))
    }

    @Test fun deletedConversationsEndedRunsLeaveAtOnce() {
        val a = run("a", TaskState.Cancelled)
        val a2 = CapsuleRun("a2", "c-a", TaskState.Succeeded("Okay"))
        val b = run("b", TaskState.Succeeded("Okay"))
        val r = run("r", running("Searching"))
        model.update(inputs(a, a2, b, r), 0)
        // Take away all the pieces that have been closed in this conversation
        model.forget("c-a")
        // As usual in progress
        model.forget("c-r")
        // The caller is still standing and he's not coming back
        model.update(inputs(a, a2, b, r), 100)
        assertEquals(listOf("r", "b"), model.cardRuns().map { it.run.key })
        model.forget("c-b")
        // It's still going on, and then it's going to be done as usual
        val v = shown(model.update(inputs(a, a2, b, run("r", TaskState.Cancelled)), 200))
        assertEquals(CapsuleKind.Cancelled to "c-r", v.kind to v.conversationId)
        assertEquals(listOf("r"), model.cardRuns().map { it.run.key })
    }

    @Test fun deletedConversationLeavesTheOpenCardToo() {
        val a = run("a", TaskState.Cancelled)
        model.update(inputs(a), 0)
        model.update(inputs(a, cardOpen = true), 1_000)
        // Delete the card when it's spread: remove it now and don't come back after it's been put away
        model.forget("c-a")
        assertTrue(model.cardRuns().isEmpty())
        model.update(inputs(a, cardOpen = true), 1_100)
        assertTrue(model.cardRuns().isEmpty())
        assertEquals(CapsuleView.Hidden, model.update(inputs(a), 5_000))
        assertNull(model.nextChangeAt)
    }

    @Test fun cardRunsActiveByPriorityThenEndedNewestFirst() {
        model.update(inputs(run("old", TaskState.Succeeded("a")), run("r", running("Searching"))), 0)
        model.update(inputs(run("new", TaskState.Failed("x", FailKind.Model)), run("r", running("Searching")), run("q", TaskState.WaitingInput("Which one?"))), 10)
        val rows = model.cardRuns()
        assertEquals(listOf("q", "r", "new", "old"), rows.map { it.run.key })
        assertEquals(CapsuleKind.NeedAnswer to "ULTRON-PRO asks you: Which one?", rows[0].kind to rows[0].line)
        assertEquals(0L, rows[1].startedAt)
        assertNull(rows[0].startedAt)
        assertEquals(CapsuleKind.Failed, rows[2].kind)
    }

    @Test fun cardRunsKnowTakeoverQueueOrder() {
        model.update(inputs(run("a", takeover, Takeover.Stage.Waiting)), 0)
        model.update(inputs(run("a", takeover, Takeover.Stage.Waiting), run("b", takeover, Takeover.Stage.Waiting)), 10)
        val rows = model.cardRuns().associateBy { it.run.key }
        assertEquals(0 to 1, rows.getValue("a").ahead to rows.getValue("a").behind)
        assertEquals(1 to 0, rows.getValue("b").ahead to rows.getValue("b").behind)
        // The one in front is returned: the line in the back is at the top
        model.update(inputs(run("a", running("Keep doing it")), run("b", takeover, Takeover.Stage.Waiting)), 20)
        assertEquals(0, model.cardRuns().first { it.run.key == "b" }.ahead)
    }

    // ---------- Take over the queue ----------

    private fun queued(key: String, ahead: Int, behind: Int, stage: Takeover.Stage = Takeover.Stage.Waiting) =
        run(key, takeover, stage).copy(queueAhead = ahead, queueBehind = behind)

    @Test fun realQueueOrderBeatsFirstSeen() {
        // a appears first, but b is first in the team: both capsules and cards say b first
        model.update(inputs(queued("a", 1, 0)), 0)
        val v = shown(model.update(inputs(queued("a", 1, 0), queued("b", 0, 1)), 10))
        assertEquals("b", v.runKey)
        val rows = model.cardRuns()
        assertEquals(listOf("b", "a"), rows.map { it.run.key })
        assertEquals(0 to 1, rows[0].ahead to rows[0].behind)
        assertEquals(1 to 0, rows[1].ahead to rows[1].behind)
    }

    @Test fun barCountsWhoIsBehindInTheRealQueue() {
        val v = shown(model.update(inputs(queued("a", 0, 2, Takeover.Stage.HandedOver), queued("b", 1, 1)), 0))
        assertEquals("After this, you'll have to wait for 2", v.detail)
    }

    @Test fun afterHandBackTheNextOneNeedsYouAtOnce() {
        model.update(inputs(queued("a", 0, 1, Takeover.Stage.HandedOver), queued("b", 1, 0)), 0)
        // a returns, goes on: b ranks at the top and becomes "needs you" (in between the exchange of sentences)
        val v = shown(model.update(inputs(run("a", running("Keep doing it")), queued("b", 0, 0)), 100))
        assertEquals(CapsuleKind.NeedTakeover to "b", v.kind to v.runKey)
        assertEquals(0, model.cardRuns().first { it.run.key == "b" }.ahead)
    }

    // ---------- translucent ----------

    @Test fun ballFadesAfterIdleButNeverWhenNeedingYouOrExpanded() {
        assertEquals(1f, CapsuleFade.alpha(CapsuleKind.Running, 0, pill = false, idleFor = CapsuleFade.IDLE_MS - 1))
        assertEquals(CapsuleFade.BALL, CapsuleFade.alpha(CapsuleKind.Running, 0, pill = false, idleFor = CapsuleFade.IDLE_MS))
        assertEquals(CapsuleFade.BALL, CapsuleFade.alpha(CapsuleKind.Done, 0, pill = false, idleFor = 60_000))
        // The one that was extended, asked you to handle, and the other one that you were asked to handle, "You handled it," was:
        assertEquals(1f, CapsuleFade.alpha(CapsuleKind.Done, 0, pill = true, idleFor = 60_000))
        assertEquals(1f, CapsuleFade.alpha(CapsuleKind.NeedConfirm, 1, pill = false, idleFor = 60_000))
        assertEquals(1f, CapsuleFade.alpha(CapsuleKind.Running, 1, pill = false, idleFor = 60_000))
        assertEquals(1f, CapsuleFade.alpha(CapsuleKind.HandedOver, 0, pill = false, idleFor = 60_000))
    }

    @Test fun configuredIdleOpacityNeverDimsAttentionStates() {
        for (opacity in CapsuleIdleOpacity.entries) {
            assertEquals(opacity.alpha, CapsuleFade.alpha(CapsuleKind.Idle, 0, false, 60_000, opacity.alpha))
            assertEquals(opacity.alpha, CapsuleFade.alpha(CapsuleKind.Running, 0, false, 60_000, opacity.alpha))
            assertEquals(1f, CapsuleFade.alpha(CapsuleKind.NeedConfirm, 1, false, 60_000, opacity.alpha))
            assertEquals(1f, CapsuleFade.alpha(CapsuleKind.NeedAnswer, 0, true, 60_000, opacity.alpha))
            assertEquals(1f, CapsuleFade.alpha(CapsuleKind.HandedOver, 0, false, 60_000, opacity.alpha))
        }
    }

    // ---------- Read screen ----------

    @Test fun ballDescribesItsStatus() {
        assertEquals("ULTRON-PRO works: looking for toothpaste, 2, please see the details", CapsuleCopy.describe(CapsuleView.Shown(CapsuleKind.Running, "- Looking for toothpaste", count = 2)))
        assertEquals("You agree: Send it, do it", CapsuleCopy.describe(CapsuleView.Shown(CapsuleKind.NeedConfirm, "You agree: Send")))
        assertEquals("ULTRON-PRO, wait. In line, click on the details", CapsuleCopy.describe(CapsuleView.Shown(CapsuleKind.Held, "Wait a minute. Wait a minute")))
        assertEquals("ULTRON-PRO, it's done", CapsuleCopy.describe(CapsuleView.Shown(CapsuleKind.Done, "It's done")))
        assertEquals(CapsuleCopy.IDLE, CapsuleCopy.describe(CapsuleView.Shown(CapsuleKind.Idle, "")))
    }

    // ---------- Worth reminding ----------

    private fun notices(n: Int, vararg runs: CapsuleRun, mode: CapsuleMode = CapsuleMode.Always, kept: KeptPage? = null,
        foreground: Boolean = false, interactive: Boolean = true, service: Boolean = true) =
        inputs(*runs, mode = mode, foreground = foreground, interactive = interactive, service = service, kept = kept).copy(notices = n)

    @Test fun noticeShowsOnlyCountOnTheIcon() {
        val v = shown(model.update(notices(3), 0))
        assertEquals(CapsuleKind.Notice, v.kind)
        assertEquals(3, v.count)
        // There's no writing on the capsule, no spread, no change
        assertEquals("", v.text)
        assertNull(v.detail)
        assertTrue(!v.pill)
        assertNull(v.runKey)
        assertNull(v.conversationId)
        assertNull(model.nextChangeAt)
        assertTrue(!CapsuleKind.Notice.active && !CapsuleKind.Notice.needsYou)
        // Read the screens only for the number of bars
        assertEquals("ULTRON-PRO, 3 is worth reminding", CapsuleCopy.describe(v))
        // No back-to-back icons
        assertEquals(CapsuleKind.Idle, shown(model.update(notices(0), 1)).kind)
    }

    @Test fun noticeRanksAboveIdleBelowEverythingElse() {
        val live = listOf(
            run("a", running("Searching")) to CapsuleKind.Running,
            run("a", takeover, Takeover.Stage.Waiting) to CapsuleKind.NeedTakeover,
            run("a", takeover, Takeover.Stage.HandedOver) to CapsuleKind.HandedOver,
            run("a", confirm) to CapsuleKind.NeedConfirm,
            run("a", TaskState.WaitingInput("Which one?", null)) to CapsuleKind.NeedAnswer,
            run("a", TaskState.Held(GateReason("queue", "Line up"))) to CapsuleKind.Held,
            run("a", TaskState.Held(GateReason("pick", "Pick one", needsYou = true))) to CapsuleKind.NeedStep,
        )
        for (mode in listOf(CapsuleMode.Always, CapsuleMode.DuringTasks)) for ((r, kind) in live) {
            assertEquals(kind, shown(CapsuleModel().update(notices(2, r, mode = mode), 0)).kind)
        }
        // Just the end. Stop. Stop
        for (end in listOf(TaskState.Succeeded("Okay"), TaskState.Failed("No way", FailKind.Model), TaskState.Cancelled)) {
            val m = CapsuleModel()
            val done = run("a", end)
            assertNotEquals(CapsuleKind.Notice, shown(m.update(notices(2, done), 10)).kind)
            assertEquals(CapsuleKind.Notice, shown(m.update(notices(2, done), 10 + CapsuleModel.LINGER_MS)).kind)
        }
        // The page that's left is in front of it
        assertEquals(CapsuleKind.KeptPage, shown(CapsuleModel().update(notices(2, kept = kept), 0)).kind)
        assertTrue(CapsuleKind.KeptPage.ordinal < CapsuleKind.Notice.ordinal && CapsuleKind.Notice.ordinal < CapsuleKind.Idle.ordinal)
    }

    @Test fun noticeOnlyWhenAlwaysAndHiddenUnderEveryHideRule() {
        // Show on a Job: Do not appear as a reminder when no Task (from Active Capacity Page to List)
        assertEquals(CapsuleView.Hidden, model.update(notices(2, mode = CapsuleMode.DuringTasks), 0))
        assertEquals(CapsuleView.Hidden, model.update(notices(2, mode = CapsuleMode.Off), 0))
        assertEquals(CapsuleView.Hidden, model.update(notices(2, foreground = true), 0))
        assertEquals(CapsuleView.Hidden, model.update(notices(2, interactive = false), 0))
        assertEquals(CapsuleView.Hidden, model.update(notices(2, service = false), 0))
        assertNull(model.nextChangeAt)
        // It's always been a mission
        assertEquals(CapsuleKind.Running, shown(model.update(notices(2, run("a", running("Searching")), mode = CapsuleMode.DuringTasks), 0)).kind)
    }
}
