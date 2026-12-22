package com.wangzan101.ultronpro.core.frontdesk

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.RunProgress
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FrontDeskTest {
    /** Only fake ports for status and queuing position; order dispatching and replenishment are not used by the front desk here. */
    private class FakePort : DeskTaskPort {
        val states = HashMap<String, MutableStateFlow<TaskState>>()
        val positions = HashMap<String, Int>()

        fun add(taskId: String, state: TaskState = TaskState.Idle) = MutableStateFlow(state).also { states[taskId] = it }

        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome = error("unused")
        override fun state(taskId: String): StateFlow<TaskState>? = states[taskId]
        override fun queuePosition(taskId: String): Int? = positions[taskId]
        override fun steer(taskId: String, words: String) = false
        override fun answer(taskId: String, words: String) = false
        override fun cancel(taskId: String) = false

        /** Instructions for supplementary writing after finishing; given according to task number. */
        val notes = HashMap<String, String>()
        override suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? = notes[taskId]
    }

    /** Write down the received report; when [online] is false, it means not online; when [gate] is not empty, each delivery will be suspended and waited for it to be released (simulating talking). */
    private class FakeSurface(var online: Boolean = true) : DeskSurface {
        val delivered = mutableListOf<DeskReport>()
        val gates = ArrayDeque<CompletableDeferred<Unit>>()
        var hold = false

        override suspend fun deliver(report: DeskReport): Boolean {
            if (hold) CompletableDeferred<Unit>().also { gates.addLast(it) }.await()
            if (online) delivered += report
            return online
        }
    }

    private class FakeSink : DeskSink {
        val recorded = mutableListOf<Pair<String, DeskReport>>()
        override suspend fun record(conversationId: String, report: DeskReport) {
            recorded += conversationId to report
        }
    }

    private val port = FakePort()
    private val ledger = DeskLedger()
    private val sink = FakeSink()
    private var now = 0L

    private fun TestScope.desk() = FrontDesk("c1", backgroundScope, port, ledger, ReportPolicy(clock = { now }), sink, clock = { now })

    private fun running(narration: String? = null) = TaskState.Running(step = 1, note = "", narration = narration)

    // The conversation is taken back by the end of the session: the stop belt before the stop, the unfinished tape is finished; the stop without a confession
    @Test
    fun closingNotesComeBackToTheChat() = runTest {
        val stopped = port.add("t1", running())
        val failed = port.add("t2", running())
        val bare = port.add("t3", running())
        port.notes["t1"] = "We got a 3 home. We haven't even got a price"
        port.notes["t2"] = "Login"
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "- The price")
        desk.track("t2", "Tickets")
        desk.track("t3", "Check the weather")
        runCurrent()
        stopped.value = TaskState.Cancelled
        failed.value = TaskState.Failed("No net", FailKind.Environment)
        bare.value = TaskState.Cancelled
        runCurrent()
        assertEquals(
            setOf(DeskEvent.Cancelled("t1", "We got a 3 home. We haven't even got a price"), DeskEvent.Failed("t2", "No net", "Login")),
            surface.delivered.map { it.event }.toSet(),
        )
    }

    @Test
    fun trackSubscribesAndEmitsReportsToSurface() = runTest {
        val state = port.add("t1")
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "Room reservations")
        runCurrent()

        state.value = TaskState.WaitingInput("What time do you order?", listOf("Ten o'clock", "Eleven"))
        runCurrent()

        assertEquals(listOf(DeskReport(DeskEvent.NeedsAnswer("t1", "What time do you order?", listOf("Ten o'clock", "Eleven")), "Room reservations")), surface.delivered)
        assertTrue(sink.recorded.isEmpty())
        assertEquals(DeskTaskPhase.NeedsYou, desk.active.value.single().state)
    }

    @Test
    fun reportsFallBackToSinkWhenNoSurface() = runTest {
        val state = port.add("t1")
        val desk = desk()
        desk.track("t1", "Room reservations")
        runCurrent()
        state.value = TaskState.WaitingInput("What time do you order?")
        runCurrent()

        val offline = FakeSurface(online = false)
        desk.attach(offline)
        state.value = TaskState.Failed("The conference room is full", FailKind.GaveUp)
        runCurrent()

        assertEquals(
            listOf(
                "c1" to DeskReport(DeskEvent.NeedsAnswer("t1", "What time will the reservation be made?", null), "Reserve a conference room"),
                "c1" to DeskReport(DeskEvent.Failed("t1", "The conference rooms are full"), "Book a conference room"),
            ),
            sink.recorded,
        )
        assertTrue(offline.delivered.isEmpty())
    }

    @Test
    fun reportWaitsForCurrentReplyAndIsDeliveredOnce() = runTest {
        val state = port.add("t1")
        port.positions["t1"] = 1
        val desk = desk()
        val first = FakeSurface().apply { hold = true }
        desk.attach(first)
        desk.track("t1", "Room reservations")
        runCurrent()

        port.positions.remove("t1")
        state.value = running()
        runCurrent()
        state.value = TaskState.WaitingInput("What time do you order?")
        runCurrent()
        state.value = TaskState.WaitingConfirmation(confirmation())
        runCurrent()
        // The first is saying that the last two are in rows and none has yet been delivered.
        assertEquals(1, first.gates.size)
        assertTrue(first.delivered.isEmpty())

        first.gates.removeFirst().complete(Unit)
        runCurrent()
        first.gates.removeFirst().complete(Unit)
        runCurrent()
        assertEquals(
            listOf(DeskEvent.Started("t1"), DeskEvent.NeedsAnswer("t1", "What time do you order?", null)),
            first.delivered.map { it.event },
        )

        // The third one was interrupted: the re-entry point that was to be re-received, and neither the original entrance nor the sink will be received again.
        val second = FakeSurface()
        desk.attach(second)
        first.gates.removeFirst().completeExceptionally(CancellationException("The user's opening up"))
        runCurrent()
        assertEquals(listOf(DeskEvent.NeedsAction("t1", ActionKind.Confirm)), second.delivered.map { it.event })
        assertEquals(2, first.delivered.size)
        assertTrue(sink.recorded.isEmpty())

        // When interrupted, without a new entrance, it was handed over to sink, again only once.
        second.hold = true
        state.value = TaskState.Succeeded("We have a 10:00 conference room")
        runCurrent()
        desk.attach(FakeSurface(online = false)).close()
        second.gates.removeFirst().completeExceptionally(CancellationException("The user's opening up"))
        runCurrent()
        assertEquals(listOf(DeskEvent.Succeeded("t1", "We have a 10:00 conference room")), sink.recorded.map { it.second.event })
        assertEquals(1, second.delivered.size)
    }

    // See who follows at this point: the top of the switch drops the first; the last closes its own handle without any new, the new level is empty.
    @Test
    fun attachedShowsWhoHoldsTheDesk() = runTest {
        val desk = desk()
        val first = FakeSurface()
        val second = FakeSurface()
        assertEquals(null, desk.attached.value)
        val a = desk.attach(first)
        assertTrue(desk.attached.value === first)
        val b = desk.attach(second)
        a.close()
        assertTrue(desk.attached.value === second)
        b.close()
        assertEquals(null, desk.attached.value)
    }

    @Test
    fun terminalStopsSubscriptionAndActiveDropsAfterDone() = runTest {
        val state = port.add("t1", running("Synchronising folder failed: %s: %s"))
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "Room reservations")
        runCurrent()
        assertEquals(DeskTaskView("t1", "Room reservations", DeskTaskPhase.Running, "Synchronising folder failed: %s: %s", null, startedAt = 0L, steps = listOf(DeskStep("Synchronising folder failed: %s: %s", 0L))), desk.active.value.single())

        state.value = TaskState.Succeeded("It's set")
        runCurrent()
        state.value = TaskState.Failed("I shouldn't have seen it again", FailKind.GaveUp)
        runCurrent()

        assertEquals(listOf(DeskEvent.Succeeded("t1", "It's set")), surface.delivered.map { it.event })
        assertEquals(DeskTaskPhase.Done, desk.active.value.single().state)
    }

    /**
     * The dispatch started on the spot (without a line): the results of the dispatch said it was in the process and the front desk stopped "starting";
     * The quiet period of progress is still calculated from the beginning, and the progress will not be reported immediately after the beginning.
     */
    @Test
    fun taskStartedRightAwayIsNotReportedAsStarted() = runTest {
        val state = port.add("t1")
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "Room reservations")
        runCurrent()

        state.value = running("Synchronising folder failed: %s: %s")
        runCurrent()
        now = 10_000
        state.value = running("Looking for the schedule")
        runCurrent()
        assertTrue(surface.delivered.isEmpty())

        now = 90_000
        state.value = running("Time selected")
        runCurrent()
        assertEquals(listOf(DeskEvent.Progress("t1", "Time selected")), surface.delivered.map { it.event })
    }

    // Progress is the original, one step at a time: the whole of the mission board
    @Test
    fun activeKeepsEveryVerbatimStepOnTheBoard() = runTest {
        val state = port.add("t1", running("Synchronising folder failed: %s: %s"))
        val desk = desk()
        desk.track("t1", "Room reservations")
        runCurrent()
        val narrations = (1..120).map { "$it Step: Check the departure of Beijing Nan to Shanghai Rainbow Bridge" }
        for (narration in narrations) {
            state.value = running(narration)
            runCurrent()
        }
        val view = desk.active.value.single()
        assertEquals(listOf("Synchronising folder failed: %s: %s") + narrations, view.steps.map { it.text })
        assertEquals(narrations.last(), view.line)
        val board = DeskBoard.render(desk.active.value)!!
        assertTrue(board, board.contains("Open Calendar → 1 Step") && board.endsWith(narrations.last()))
    }

    @Test
    fun activeKeepsEveryStepWithItsTimeAndWhatItWaitsOn() = runTest {
        ledger.add(DeskTaskEntry("t1", "Room reservations", "Make me a reservation for tomorrow at 10:00", 0L))
        now = 1_000L
        val state = port.add("t1", running("Synchronising folder failed: %s: %s"))
        val desk = desk()
        desk.track("t1", "Room reservations")
        runCurrent()
        for ((at, narration) in listOf(3_000L to "Open Calendar", 5_000L to "Looking for the schedule", 9_000L to "Time selected", 12_000L to "Looking for the schedule")) {
            now = at
            state.value = running(narration)
            runCurrent()
        }
        now = 15_000L
        state.value = TaskState.WaitingInput("You want to order the third floor or the fifth floor?", listOf("Third floor", "Fifth floor"))
        runCurrent()

        val view = desk.active.value.single()
        assertEquals("Make me a reservation for tomorrow at 10:00", view.goal)
        assertEquals(1_000L, view.startedAt)
        // It's not a new step, but a new step, when you're separated and you're back
        assertEquals(
            listOf(DeskStep("Synchronising folder failed: %s: %s", 1_000L), DeskStep("Open the agenda", 3_000L), DeskStep("Looking for the schedule", 5_000L), DeskStep("Time selected", 9_000L),
                DeskStep("Looking for the schedule", 12_000L), DeskStep("You want to order the third floor or the fifth floor?", 15_000L)),
            view.steps,
        )
        assertEquals(DeskNeed("You want to order the third floor or the fifth floor?", listOf("Third floor", "Fifth floor")), view.need)
        assertEquals(15_000L, view.updatedAt)
        // The questions on the board are the same as before, not the one that was stripped
        assertTrue(DeskBoard.render(desk.active.value)!!, "You want to order the third floor or the fifth floor?" in DeskBoard.render(desk.active.value)!!)

        now = 20_000L
        state.value = TaskState.WaitingTakeover("pay", "You're gonna have to confirm the payment")
        runCurrent()
        assertEquals(DeskNeed("You're gonna have to confirm the payment", action = ActionKind.Takeover), desk.active.value.single().need)

        state.value = TaskState.Succeeded("x".repeat(20_000))
        runCurrent()
        val done = desk.active.value.single()
        assertEquals(null, done.need)
        assertEquals(7, done.steps.size)
    }

    @Test
    fun confirmationOnTheBoardTracksTheRequestAndClearsWhenAnswered() = runTest {
        val request = confirmation().copy(amount = "¥28", app = "com.calendar")
        val state = port.add("t1", TaskState.WaitingConfirmation(request))
        val desk = desk()
        desk.track("t1", "Room reservations")
        runCurrent()
        fun board() = DeskBoard.render(desk.active.value)!!
        assertEquals(ActionKind.Confirm, desk.active.value.single().need?.action)
        assertTrue(board(), board().endsWith("waiting 1KT the user for: order Conference Room 10 o'clock 28"))
        assertFalse("com.calendar" in board())

        now = 1_000
        state.value = TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.other, "12345", "Dial 12345", null, "calls"))
        runCurrent()
        assertTrue(board(), board().endsWith("waiting on the user for: dial-up 12345"))
        assertEquals(now, desk.active.value.single().updatedAt)
        state.value = running()
        runCurrent()
        assertEquals(null, desk.active.value.single().need)
        assertFalse("12345" in board())
    }

    @Test
    fun waitingForTheNextReplyKeepsTheLastProgressAndItsTime() = runTest {
        val state = port.add("t1", running(" [1,2] ").copy(reason = "Check tomorrow"))
        val desk = desk()
        desk.track("t1", "Check the schedule")
        runCurrent()
        val first = desk.active.value.single()
        assertEquals("Check tomorrow", first.line)
        now = 1_000
        state.value = TaskState.Running(2, "phone_observe", preview = "It's not over yet")
        runCurrent()
        assertEquals(first, desk.active.value.single())

        now = 2_000
        val progress = RunProgress.Task("Reconciled", 2, 4, "p.m")
        state.value = TaskState.Running(2, "", progress = progress)
        runCurrent()
        assertEquals(first, desk.active.value.single())

        state.value = TaskState.Running(3, "", progress = progress, narration = "- I'll be right back")
        runCurrent()
        val updated = desk.active.value.single()
        assertEquals(2_000L, updated.updatedAt)
        assertEquals("- I'll be right back", updated.line)
        now = 3_000
        state.value = TaskState.Running(4, "task_progress", progress = progress.copy(done = 3))
        runCurrent()
        assertEquals(updated, desk.active.value.single())
        assertTrue(DeskBoard.render(desk.active.value)!!.endsWith("Check tomorrow. Check the afternoon"))

        state.value = TaskState.Held(GateReason.queued("Wait"))
        runCurrent()
        assertEquals(null, desk.active.value.single().line)
    }

    @Test
    fun seatWaitLineKeepsHolderTitleAndJumpTarget() = runTest {
        port.add("t3", TaskState.Held(GateReason.waitingSeat("When the \"Buy the food\" is over,", "c2")))
        val desk = desk()
        desk.track("t3", "Tickets")
        runCurrent()
        val view = desk.active.value.single()
        assertEquals("When the \"Buy the food\" is over,", view.line)
        assertEquals("c2", view.jumpTo)
    }

    @Test
    fun queuedTaskShowsPositionAndReportsStartWhenItsTurnComes() = runTest {
        val state = port.add("t2", TaskState.Held(GateReason.queued("There's a 1 in front")))
        port.positions["t2"] = 1
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t2", "Check the delivery")
        runCurrent()
        assertEquals(DeskTaskView("t2", "Check the delivery", DeskTaskPhase.Queued, null, 1), desk.active.value.single().copy(line = null))

        port.positions.remove("t2")
        state.value = running()
        runCurrent()
        assertEquals(listOf(DeskEvent.Started("t2")), surface.delivered.map { it.event })
        assertEquals(DeskTaskView("t2", "Check the delivery", DeskTaskPhase.Running, null, null, startedAt = 0L), desk.active.value.single())
    }

    /**
     * Something that has just been dispatched, the task service has not yet taken over (the status is still Idle), and is not in the start queue: it is starting, not queued.
     * The card will be "queuing" when it's in line, and the front desk will watch the workboard and say "still waiting" to the user.
     */
    @Test
    fun startingTaskIsNotShownAsQueued() = runTest {
        val state = port.add("t1")
        val desk = desk()
        desk.track("t1", "Look at the setup of the front page")
        runCurrent()
        assertEquals(DeskTaskView("t1", "Look at the setup of the front page", DeskTaskPhase.Running, null, null, startedAt = 0L), desk.active.value.single())

        state.value = running()
        runCurrent()
        assertEquals(DeskTaskPhase.Running, desk.active.value.single().state)
    }

    /** The task in the follow-up (sent or received) [FrontDesk.tracks] is true; the port is not recognized and has never been handed over to it, which is false. */
    @Test
    fun tracksOnlyTasksItFollows() = runTest {
        port.add("t1")
        val desk = desk()
        assertFalse(desk.tracks("t1"))
        desk.track("t1", "Look at the setup of the front page")
        desk.track("nope", "No, I don't")
        assertTrue(desk.tracks("t1"))
        assertFalse(desk.tracks("nope"))
    }

    /** It is predicted that the queue will be queued as soon as it is dispatched (the port is given the ranking): it is still queued and has a position when Idle. */
    @Test
    fun idleTaskWithAQueuePositionIsQueued() = runTest {
        port.add("t2")
        port.positions["t2"] = 2
        val desk = desk()
        desk.track("t2", "Check the delivery")
        runCurrent()
        assertEquals(DeskTaskView("t2", "Check the delivery", DeskTaskPhase.Queued, null, 2), desk.active.value.single())
    }

    @Test
    fun restoreResubscribesRunningTasks() = runTest {
        val live = port.add("t1", running("Synchronising folder failed: %s: %s"))
        port.add("t2", TaskState.Succeeded("Got it"))
        port.add("t3", TaskState.Failed("No net", FailKind.GaveUp))
        val entries = listOf(
            DeskTaskEntry("t1", "Room reservations", "Get me a room", 1),
            DeskTaskEntry("t2", "Check the delivery", "Check the delivery", 2),
            DeskTaskEntry("t3", "Look at the weather", "Tomorrow's weather", 3),
        )
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.restore(entries)
        runCurrent()

        assertEquals(
            listOf(DeskTaskPhase.Running, DeskTaskPhase.Done, DeskTaskPhase.Failed),
            desk.active.value.map { it.state },
        )
        assertEquals(listOf("t1", "t2", "t3"), desk.active.value.map { it.taskId })
        assertTrue(surface.delivered.isEmpty())
        assertTrue(sink.recorded.isEmpty())
        assertEquals(entries, ledger.all())

        live.value = TaskState.WaitingInput("What time do you order?")
        runCurrent()
        assertEquals(listOf(DeskReport(DeskEvent.NeedsAnswer("t1", "What time do you order?", null), "Room reservations")), surface.delivered)
    }

    @Test
    fun trackingATaskThatAlreadyEndedStillReportsItsResult() = runTest {
        port.add("t1", TaskState.Failed("No net", FailKind.GaveUp))
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "Look at the weather")
        runCurrent()

        assertEquals(listOf(DeskReport(DeskEvent.Failed("t1", "No net"), "Look at the weather")), surface.delivered)
        assertEquals(DeskTaskPhase.Failed, desk.active.value.single().state)
    }

    @Test
    fun trackingTheSameTaskTwiceSubscribesOnce() = runTest {
        val state = port.add("t1")
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "Room reservations")
        desk.track("t1", "Room reservations")
        runCurrent()
        state.value = TaskState.WaitingInput("What time do you order?")
        runCurrent()

        assertEquals(1, surface.delivered.size)
        assertEquals(1, desk.active.value.size)
        assertTrue(ledger.all().isEmpty())
    }

    private fun confirmation() = ConfirmationRequest(IrrevAction.order, target = "Conference room", content = "Ten o'clock", amount = null, app = "calendar")
}
