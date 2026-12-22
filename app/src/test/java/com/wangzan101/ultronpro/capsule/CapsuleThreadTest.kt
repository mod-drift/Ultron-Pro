package com.wangzan101.ultronpro.capsule

import org.junit.Rule
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState
import com.wangzan101.ultronpro.chat.ui.Exchange
import com.wangzan101.ultronpro.chat.ui.ExchangeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CapsuleThreadTest {
    @get:Rule val texts = ChineseTexts()

    private fun turn(user: String, outcome: String, status: String = "succeeded", runId: String? = null, steers: List<String> = emptyList()) =
        Turn(user, outcome, status, runId = runId, steers = steers)

    private fun live(key: String, state: TaskState, kind: CapsuleKind, runId: String? = null, draft: String? = null, line: String = "") = CardRun(
        CapsuleRun(key, "c1", state, goal = "Issue $key", runId = runId,
            exchange = Exchange("Issue $key", emptyList(), ExchangeStatus.Working, live = true, draft = draft)),
        kind, line,
    )

    private fun texts(t: ChatThread) = t.items.map {
        when (it) {
            is ThreadItem.User -> "You: ${it.text}"
            is ThreadItem.Note -> "Note: ${it.text}"
            is ThreadItem.Answer -> if (it.cut) "Break: ${it.text}" else "Answer: ${it.text}"
        }
    }

    // ---------- How to arrange a round ----------

    @Test fun chatTurnIsBubbleAndFullAnswer() {
        // Keep the original Markdown, the card
        val t = CapsuleThreads.build(listOf(PastTurn(turn("Hello?", "# Something happened at \n\n**, **, say \n\n| |\n|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------"))), 10, emptyList())
        assertEquals(listOf("You.:Hello?", "Answer:# Yes.\n\n**Yes.**Go ahead.\n\n| Item | Value |\n|---|---|\n| a | 1 |"), texts(t))
        assertEquals("Hello?", t.title)
    }

    @Test fun appTurnCollapsesToOneLineThenItsAnswer() {
        val past = listOf(
            PastTurn(turn("- Get toothpaste", "We're on the list. All right, 19.9", runId = "r1"), places = listOf("Shopping")),
            PastTurn(turn("Tickets", "There's no balance", status = "failed", runId = "r2"), places = listOf("12306", "Browser", "Maps")),
            PastTurn(turn("Send Message", "Canceled", status = "cancelled"), places = listOf("Chat")),
        )
        assertEquals(listOf(
            "You: Buy toothpaste", "Note: Zip, shopping. Done", "- Here's the order. - All right",
            "You: Check the ticket", "Note: 12306, browser, etc. · failed", "Answer: There are no remaining tickets",
            "You: Send a message", "Note: Chat·has stopped",
        ), texts(CapsuleThreads.build(past, 10, emptyList())))
    }

    @Test fun plainChatFailuresSayItAndSteersAreBubbles() {
        val past = listOf(
            PastTurn(turn("Count it", "The model didn't return", status = "failed")),
            PastTurn(turn("Write a poem", "Canceled", status = "cancelled", steers = listOf("Shorter"))),
        )
        assertEquals(listOf("You: Count it", "Note: Not achieved", "A: Models didn't return", "You: Write a poem", "You: Shorter", "Note: Stopped"), texts(CapsuleThreads.build(past, 10, emptyList())))
    }

    // The line that stopped is the line that says "the thing that's done" and "the thing that's done is done..."
    @Test fun deskRepliesAndReportsReadAsRepliesNotFailures() {
        // The front desk returns, the front desk reports, the report goes without a user, and no air bubbles; only the one that doesn't answer is left blank
        val past = listOf(
            PastTurn(turn("Check the weather for me", "Okay, I'll have the backstage check", status = DeskTurn.STATUS, runId = "desk:1")),
            PastTurn(turn("", "Weather check: clear", status = DeskTurn.REPORT_STATUS, runId = "desk:2")),
            PastTurn(turn("And make an alarm", "", status = DeskTurn.STATUS, runId = "desk:3")),
        )
        val t = CapsuleThreads.build(past, 10, emptyList())
        assertEquals(listOf("You: Check the weather for me", "I'll have the backstage check", "Weather check: clear", "You: Order another alarm clock"), texts(t))
        assertTrue(t.items.none { it is ThreadItem.Note })
    }

    @Test fun deskTurnThatCouldNotReplyShowsItsReason() {
        val failed = Turn("Look at this file", "", DeskTurn.STATUS, note = "The papers are not ready", runId = "desk:1")
        assertEquals(listOf("You: Look at this file", "Note: Not achieved", "Response: The file is not ready"), texts(CapsuleThreads.build(listOf(PastTurn(failed)), 10, emptyList())))
    }

    @Test fun stoppedTurnShowsItsSummaryUnderTheNote() {
        val past = listOf(
            PastTurn(turn("Watch Settings", "I've seen the Internet, blue teeth before I stopped; I've seen the show, the sound.", status = "cancelled", runId = "r1"), places = listOf("Settings")),
            PastTurn(turn("Write a poem", "Canceled", status = "cancelled", runId = "r2")),
        )
        assertEquals(listOf(
            "You: Look at the settings", "Note: Settings . Stopped", "Answer: The Internet, Bluetooth was read before stopping; the display, the sound was not seen.",
            "You: Write a poem", "Note: Stopped", "Note: Sorting out what you have done...",
        ), texts(CapsuleThreads.build(past, 10, emptyList(), summarizing = setOf("r2"))))
        // Can't write: only that line
        assertEquals(listOf("You: Write a poem", "Note: Stopped"), texts(CapsuleThreads.build(past.drop(1), 10, emptyList())))
        // The same thing that hasn't been recorded
        val r = live("a", TaskState.Cancelled, CapsuleKind.Cancelled, runId = "r3")
        assertEquals(listOf("You: Problem a", "Note: Stopped", "Note: Collating what has been done.."),
            texts(CapsuleThreads.build(emptyList(), 10, listOf(r), summarizing = setOf("r3"))))
    }

    @Test fun oldEvidenceSectionIsDropped() {
        val t = CapsuleThreads.build(listOf(PastTurn(turn("What time is it open?", "\n is open at 9:00"))), 10, emptyList())
        assertEquals(listOf("You: What time is it open?", "Answer: 9 o'clock"), texts(t))
    }

    @Test fun placesAreAppsAndSitesInOrder() {
        fun act(target: String?) = RunEvent.Activity(0, 1, "act", "tap", target)
        val acts = listOf(act("com.shop.app"), act("Website example.com"), act("com.shop.app"), act("ls -l"), act(null), act("/workspace/a.txt"))
        assertEquals(listOf("Shopping", "example.com"), CapsuleThreads.places(acts) { if (it == "com.shop.app") "Shopping" else it })
    }

    // ---------- The one in progress ----------

    @Test fun streamingAnswerGrowsAfterTheQuestion() {
        val r = live("a", TaskState.Running(1, "n"), CapsuleKind.Running, runId = "ra", draft = "** today")
        val t = CapsuleThreads.build(listOf(PastTurn(turn("Morning", "Good morning", runId = "r0"))), 10, listOf(r))
        assertEquals(listOf("You: Morning", "Good morning", "You: Problem a", "** today"), texts(t))
        assertTrue((t.items.last() as ThreadItem.Answer).streaming)
        // I haven't written yet: What is it that you're doing?
        val thinking = live("a", TaskState.Running(1, "n"), CapsuleKind.Running, line = "I'm thinking about the next step")
        assertEquals(listOf("You: Problem a", "Note: Thinking of next steps"), texts(CapsuleThreads.build(emptyList(), 10, listOf(thinking))))
    }

    @Test fun liveWaitsShowTheQuestionAndAppLine() {
        val ask = live("a", TaskState.WaitingInput("Big or small?"), CapsuleKind.NeedAnswer)
        assertEquals(listOf("You: Problem a", "A: Big or small?"), texts(CapsuleThreads.build(emptyList(), 10, listOf(ask))))
        val inApp = live("b", TaskState.Running(2, "n"), CapsuleKind.Running, draft = "I'm watching")
        assertEquals(listOf("You: Problem b", "Note: Shopping ", "A: I'm looking"),
            texts(CapsuleThreads.build(emptyList(), 10, listOf(inApp)) { listOf("Shopping") }))
        val done = live("c", TaskState.Succeeded("Okay"), CapsuleKind.Done)
        assertEquals(listOf("You: Problem c", "Note: Zip, shopping. Done", "- Okay"),
            texts(CapsuleThreads.build(emptyList(), 10, listOf(done)) { listOf("Shopping") }))
    }

    @Test fun liveTailSkipsWhatIsAlreadyRecorded() {
        val recorded = live("a", TaskState.Succeeded("Okay"), CapsuleKind.Done, runId = "r1")
        val notYet = live("b", TaskState.Failed("x", FailKind.Model), CapsuleKind.Failed, runId = "r2")
        val queuedCancel = live("c", TaskState.Cancelled, CapsuleKind.Cancelled)
        val going = live("d", TaskState.Running(1, "n"), CapsuleKind.Running)
        val other = live("e", TaskState.Running(1, "n"), CapsuleKind.Running).let { it.copy(run = it.run.copy(conversationId = "c2")) }
        // The last button in the card ends in the front row; the last one ends in the back and back, the last one in progress
        val tail = CapsuleThreads.liveTail(listOf(going, other, notYet, recorded, queuedCancel), "c1", setOf("r1"))
        assertEquals(listOf("b", "d"), tail.map { it.run.key })
    }

    @Test fun keysStayWhenTheLiveTurnGetsRecorded() {
        val r = live("a", TaskState.Succeeded("Okay"), CapsuleKind.Done, runId = "r9")
        val before = CapsuleThreads.build(emptyList(), 10, listOf(r)).items.map { it.key }
        val after = CapsuleThreads.build(listOf(PastTurn(turn("Issue a", "Okay", runId = "r9"))), 10, emptyList()).items.map { it.key }
        assertEquals(before, after)
    }

    // ---------- Where to stop when paging and opening ----------

    @Test fun latestTenTurnsFirstThenEarlier() {
        val past = (1..25).map { PastTurn(turn("Ask $it", "Answer $it", runId = "r$it")) }
        val first = CapsuleThreads.build(past, CapsuleThreads.PAGE, emptyList())
        assertTrue(first.hasEarlier)
        assertEquals("You: 16", texts(first).first())
        assertEquals("Question 1", first.title)
        val more = CapsuleThreads.build(past, CapsuleThreads.PAGE * 2, emptyList())
        assertEquals("You: Ask 6", texts(more).first())
        // The rounds added up are in front: the original keys are unchanged, and the list stops there
        assertEquals(first.items.map { it.key }, more.items.takeLast(first.items.size).map { it.key })
        val all = CapsuleThreads.build(past, CapsuleThreads.PAGE * 3, emptyList())
        assertTrue(!all.hasEarlier)
        assertEquals(50, all.items.size)
    }

    @Test fun anchorIsTheLatestQuestion() {
        val past = listOf(PastTurn(turn("One", "Ace")), PastTurn(turn("Two", "A long answer to the Etkökt")))
        val t = CapsuleThreads.build(past, 10, emptyList())
        assertEquals(2, t.anchor)
        assertEquals(ThreadItem.User("p1-u0", "Two"), t.items[t.anchor])
        // The question in progress is at the end: from it
        val going = CapsuleThreads.build(past, 10, listOf(live("a", TaskState.Running(1, "n"), CapsuleKind.Running, draft = "It's writing")))
        assertEquals("You: Problem a", texts(going)[going.anchor])
        assertEquals(0, ChatThread(emptyList()).anchor)
    }

    // Interpolation in progress is followed by the original words, which are followed by the heading (same statement as the dialogue page); the latest is the point of the opening
    @Test fun liveSteersFollowTheGoalWithWhereTheyWent() {
        val base = live("a", TaskState.Running(1, "n"), CapsuleKind.Running, draft = "It's writing")
        val run = base.copy(run = base.run.copy(steers = listOf(
            SteerNote("s1", "Change it to the day after tomorrow", SteerState.Joined),
            SteerNote("s2", "And order lunch", SteerState.Received),
        )))
        val t = CapsuleThreads.build(emptyList(), 10, listOf(run))
        val users = t.items.filterIsInstance<ThreadItem.User>()
        assertEquals(listOf("Issue a", "Change it to the day after tomorrow", "And order lunch"), users.map { it.text })
        assertEquals(listOf(null, "Add to current task", "Copy that. Next step is to adjust the current mission"), users.map { it.note })
        assertEquals("You: Order lunch, too", texts(t)[t.anchor])
        assertEquals(t.items.size, t.items.map { it.key }.toSet().size)
    }

    @Test fun withdrawnSteersAreNotShown() {
        val base = live("a", TaskState.Running(1, "n"), CapsuleKind.Running)
        val run = base.copy(run = base.run.copy(steers = listOf(
            SteerNote("s1", "If you withdraw", SteerState.Withdrawn),
            SteerNote("s2", "If you stay,", SteerState.Received),
        )))
        val t = CapsuleThreads.build(emptyList(), 10, listOf(run))
        assertEquals(listOf("Issue a", "If you stay,"), t.items.filterIsInstance<ThreadItem.User>().map { it.text })
    }

    // The paragraph that was interrupted in the box is preceded by the entry (same as the dialogue page); the next round and one in progress is the same, key is not repeated
    @Test fun interruptedReplySitsAboveItsSteer() {
        val past = listOf(PastTurn(Turn("Check the weather", "Tomorrow's cloudy", "succeeded", runId = "r1",
            steers = listOf("Change to \"D\" day", "And look at the day after tomorrow"), interruptedReplies = listOf("It's clear today, top of the list", ""))))
        assertEquals(listOf("You: Check the weather", "Break: Today is clear, top", "You: \"Replace it to \"the \"Digest.\"", "You: And look at the day after tomorrow", "Tomorrow is cloudy"),
            texts(CapsuleThreads.build(past, 10, emptyList())))

        val base = live("a", TaskState.Running(2, "n"), CapsuleKind.Running, draft = "Tomorrow")
        val run = base.copy(run = base.run.copy(steers = listOf(SteerNote("s1", "Change to \"D\" day", SteerState.Joined, interrupted = "It's clear today, top of the list"))))
        val t = CapsuleThreads.build(emptyList(), 10, listOf(run))
        assertEquals(listOf("You: Problem a", "Break: Today is clear, top", "You: \"Replace it to \"the \"Digest.\"", "Tomorrow"), texts(t))
        assertEquals(t.items.size, t.items.map { it.key }.toSet().size)
        assertEquals("You: \"Replace it to \"the \"Digest.\"", texts(t)[t.anchor])
    }

    // The replies that were completed before the intervention are in front of the intervention, as they were; the interventions that were not given to the model are in the back of the reply that is being written
    @Test fun finishedReplyAndWaitingSteerOrder() {
        val past = listOf(PastTurn(Turn("Check the weather", "Tomorrow's cloudy", "succeeded", runId = "r1",
            steers = listOf("Change to \"D\" day"), finishedReplies = listOf("Sunshine, highest 25 degree today."))))
        assertEquals(listOf("You: Check the weather", "Response: Clear today, highest 25 degree.", "You: \"Replace it to \"the \"Digest.\"", "Tomorrow is cloudy"),
            texts(CapsuleThreads.build(past, 10, emptyList())))

        val base = live("a", TaskState.Running(2, "n"), CapsuleKind.Running, draft = "Tomorrow")
        val run = base.copy(run = base.run.copy(steers = listOf(
            SteerNote("s1", "Change to \"D\" day", SteerState.Joined, finished = "It's clear today"),
            SteerNote("s2", "Shorter", SteerState.Received),
        )))
        val t = CapsuleThreads.build(emptyList(), 10, listOf(run))
        assertEquals(listOf("You: Problem a", "A: Today is clear", "You: \"Replace it to \"the \"Digest.\"", "More tomorrow", "You: Short"), texts(t))
        assertEquals(t.items.size, t.items.map { it.key }.toSet().size)
        assertEquals("You: Short", texts(t)[t.anchor])
    }
}
