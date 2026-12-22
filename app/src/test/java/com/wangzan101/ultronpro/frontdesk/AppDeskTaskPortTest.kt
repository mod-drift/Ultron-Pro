package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.ui.DeskCards
import com.wangzan101.ultronpro.chat.ui.Exchange
import com.wangzan101.ultronpro.chat.ui.ExchangeStatus
import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.GoalChecklist
import com.wangzan101.ultronpro.core.agent.RunProgress
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import com.wangzan101.ultronpro.core.frontdesk.DispatchOutcome
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.ui.StatusCopy
import com.wangzan101.ultronpro.task.TaskCapacity
import com.wangzan101.ultronpro.task.TaskCenterState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class AppDeskTaskPortTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = ChineseTexts()

    private class FakeRun(override val conversationId: String, initial: TaskState, override val key: String = "run-$conversationId") : DeskRun {
        val flow = MutableStateFlow(initial)
        override val state: StateFlow<TaskState> get() = flow
        override val activities = MutableStateFlow<List<RunEvent.Activity>>(emptyList())
        val steered = mutableListOf<String>()
        val answered = mutableListOf<String>()
        var cancelled = false
        var rid: String? = null
        override val runId: String? get() = rid
        override fun steer(words: String): Boolean { steered += words; return true }
        override fun answer(words: String) { answered += words }
        override fun cancel() { cancelled = true }
    }

    private data class Start(val words: String, val conversationId: String, val brief: String?)

    private inner class Rig(
        scope: TestScope, limit: Int = 2, timeoutMs: Long = 60_000,
        carryResult: (String, String) -> List<Pair<String, Long>> = { _, _ -> emptyList() },
    ) {
        val store = ConversationStore(tmp.newFolder())
        val runs = MutableStateFlow<List<DeskRun>>(emptyList())
        val starts = mutableListOf<Start>()
        val port = AppDeskTaskPort(store, runs, { runs.value }, { w, c, b -> starts += Start(w, c, b) }, { limit },
            scope.backgroundScope, { "It didn't start" }, { "It's broken" }, timeoutMs, carryResult = carryResult,
            appLabel = { if (it == "com.chat") "Chat" else it })
    }

    @Test fun cardAndBoardFollowTheDispatchedRunEvenWhenItRegistersLater() = runTest {
        val rig = Rig(this)
        var now = 100L
        val registry = DeskRegistry(rig.store, rig.port, DeskNotifier(rig.store) {}, { null },
            clock = { now }, context = backgroundScope.coroutineContext)
        val result = registry.executor("p", AnyWords).execute(DeskTools.DISPATCH, buildJsonObject { put("words", "Check the schedule") })
        val id = result["task_id"]!!.jsonPrimitive.content
        val turns = listOf(Exchange("Check the schedule", emptyList(), ExchangeStatus.Working, live = true, deskReply = "", deskTasks = listOf(id)))
        val desk = registry.desk("p")
        val background = registry.background("p")
        fun card() = DeskCards.of(turns, desk.active.value).at(0).single()
        runCurrent()
        assertTrue(card().actions.isEmpty())
        assertNull(card().line)

        val goals = GoalChecklist(listOf("Check the schedule", "Check time"), emptySet(), stale = false)
        val progress = RunProgress.Task("", 0, 2, null, goals)
        val run = FakeRun(id, TaskState.Running(1, "phone_launch_app", tool = "phone_launch_app", progress = progress))
        val other = FakeRun("other", TaskState.Running(1, ""))
        rig.runs.value = listOf(other, run)
        runCurrent()
        assertEquals(tr(R.string.tool_open_app), card().line)
        assertTrue(card().actions.isEmpty())
        now = 200L
        other.activities.value = listOf(RunEvent.Activity(now, 1, "act", "phone_tap", "- What else?"))
        run.activities.value = listOf(RunEvent.Activity(now, 1, "act", "phone_launch_app", "com.chat"))
        runCurrent()
        val opened = card()
        assertEquals("Open App. Chat", opened.actions.single().text)
        assertEquals(opened.actions.last().text, opened.line)
        assertEquals(now, opened.updatedAt)

        now = 300L
        run.flow.value = TaskState.Running(2, "phone_launch_app", progress = progress, preview = "Draft")
        runCurrent()
        assertEquals(opened, card())
        assertFalse("0/2" in background.render("Where are we?")!!)
        run.activities.value += listOf(
            RunEvent.Activity(now, 2, "observe", "phone_observe", "com.chat", title = "Schedule [20,40]"),
            RunEvent.Activity(now, 2, "observe", "web_observe", "Website example.org", title = "Weather"),
            RunEvent.Activity(now, 2, "act", "mcp_private__read", mcpConnector = "Calendar"),
        )
        runCurrent()
        val steps = listOf("Open App. Chat", "I read the chat schedule", "Look at example.org's weather", "Called Calendar MCP")
        assertEquals(steps, card().actions.map { it.text })
        assertEquals(steps.last(), card().line)
        val board = background.render("Where are we?")!!
        assertTrue(board, board.endsWith(steps.joinToString(" → ")))
        assertFalse(board, "phone_" in board || "mcp_private" in board || "- What else?" in board || "Draft" in board)

        // Receive the actions of the previous round when the next round has started. The card makes up for this step, and the current progress is still the same as the beginning.
        run.flow.value = TaskState.Running(3, "phone_tap", tool = "phone_tap", reason = "Tomorrow")
        runCurrent()
        run.activities.value += RunEvent.Activity(now, 2, "act", "phone_tap", "Calendar")
        runCurrent()
        assertEquals("Click on the calendar", card().actions.last().text)
        assertEquals("Tomorrow", card().line)
        assertTrue(background.render("Where are we?")!!.endsWith("Called Calendar MCP Quick Click on %1 Calendar %1 Select tomorrow"))

        run.flow.value = TaskState.Cancelled
        runCurrent()
        assertEquals(DeskTaskPhase.Cancelled, card().state)
        assertEquals(0, run.activities.subscriptionCount.value)
    }

    @Test fun liveProgressUsesTheConnectorAndLocalizedActionsWithoutRawToolNames() = runTest {
        val port = Rig(this).port
        val running = TaskState.Running(1, "mcp_private__read", tool = "mcp_private__read")
        assertNull(port.runningLine(running))
        assertEquals(StatusCopy.callingMcp("Calendar"), port.runningLine(running.copy(mcpConnector = "Calendar", narration = "View")))
        for (progress in listOf(RunProgress.Batch(3), RunProgress.Replay(2, 5), RunProgress.WaitingForApp("Calendar"))) {
            assertEquals(StatusCopy.progress(progress), port.runningLine(running.copy(progress = progress)))
        }
        assertEquals("Looking for the schedule", port.runningLine(running.copy(reason = "Looking for a schedule")))
        assertEquals("Days of identification", port.runningLine(running.copy(narration = "Days of identification", reason = "Looking for the schedule")))
    }

    @Test fun confirmationUsesTheActionAndObjectInsteadOfCapabilityIds() = runTest {
        val port = Rig(this).port
        val order = ConfirmationRequest(IrrevAction.order, "Coffee shop", "Big latte", "¥18", "com.chat")
        assertEquals("You agree: the next order ..at the chat ..the coffee shop ..the content ..the large latte ..the amount .. ..the amount .. ..of the ..the ..the ..the ..the ..the ..the ..the ..the ..the ..the ..the ..the ..the ..the ..the ..the ..the ..the ...c.'s content ...the ...the ... ..the ... ..the .. ...the ... .. . . . . . . . . . the . . . . . . . . . . . . . . . . . . . . . . . . . . . . . . ", port.confirmationPrompt(order))
        val dial = ConfirmationRequest(IrrevAction.other, "12345", "Dial 12345 (SIM 1)", null, "calls")
        val prompt = port.confirmationPrompt(dial)
        assertTrue(prompt, "Dial 12345 (SIM 1)" in prompt && "calls" !in prompt)
        fun reset(op: String): String {
            val target = "app $op com.chat"
            return port.confirmationPrompt(ConfirmationRequest(IrrevAction.delete, target, "Modifying mobile data: $target", null, "ultronpro:phonedata"))
        }
        assertEquals("Clear All Data of Chat", reset("clear_data"))
        assertEquals("Unmount Chat", reset("uninstall"))
    }

    // After closing, complete the text: read out the run-off round in the baby session; stop and answer, and finish the story later
    @Test fun closingNoteWaitsForTheNoteOfThatRun() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val runs = MutableStateFlow<List<DeskRun>>(emptyList())
        val closing = MutableStateFlow<Set<String>>(emptySet())
        val port = AppDeskTaskPort(store, runs, { runs.value }, { _, _, _ -> }, { 2 }, backgroundScope, { "It didn't start" }, { "It's broken" }, closing = closing)
        val stopped = (port.dispatch("- The price", "", "p") as DispatchOutcome.Started).taskId
        val failed = (port.dispatch("Tickets", "", "p") as DispatchOutcome.Started).taskId
        val a = FakeRun(stopped, TaskState.Running(1, "")).also { it.rid = "r1" }
        val b = FakeRun(failed, TaskState.Running(1, "")).also { it.rid = "r2" }
        runs.value = listOf(a, b)
        runCurrent()
        store.append(stopped, Turn("Early round", "Earlier", "cancelled", runId = "r0"))
        store.append(stopped, Turn("- The price", com.wangzan101.ultronpro.core.agent.Conversation.CANCELLED_OUTCOME, "cancelled", runId = "r1"))
        store.append(failed, Turn("Tickets", "No Internet, \n is already on the log", "failed", runId = "r2"))
        closing.value = setOf(stopped)
        a.flow.value = TaskState.Cancelled
        b.flow.value = TaskState.Failed("No net", FailKind.Environment)
        runCurrent()
        val note = async { port.closingNote(stopped, TaskState.Cancelled) }
        runCurrent()
        assertFalse(note.isCompleted)
        store.updateTurn(stopped, "r1") { it.copy(outcome = "We got a 3 home. We haven't even got a price") }
        closing.value = emptySet()
        assertEquals("We got a 3 home. We haven't even got a price", note.await())
        assertEquals("Login", port.closingNote(failed, TaskState.Failed("No net", FailKind.Environment)))
        // This operation didn't come up with a deal: not the earlier round
        store.updateTurn(stopped, "r1") { it.copy(outcome = com.wangzan101.ultronpro.core.agent.Conversation.CANCELLED_OUTCOME) }
        assertNull(port.closingNote(stopped, TaskState.Cancelled))
    }

    @Test fun dispatchCreatesLinkedChildAndStartsWithBrief() = runTest {
        val rig = Rig(this)
        val outcome = rig.port.dispatch("Get me a ticket for tomorrow morning", "User preference for window", "p")
        val child = (outcome as DispatchOutcome.Started).taskId
        assertEquals("p", rig.store.deskParent(child))
        assertEquals(listOf(Start("Get me a ticket for tomorrow morning", child, "User preference for window")), rig.starts)
        // Each job is filled with a new empty session, and no existing mission session is considered a plug-in.
        val second = rig.port.dispatch("Check the weather", "", "p") as DispatchOutcome.Started
        assertTrue(second.taskId != child)
        assertNull(rig.starts.last().brief)
    }

    // Documents previously sent in the front desk dialogue follow the task and are shown as the path to be followed, and the backstage is open.
    @Test fun dispatchCarriesEarlierFilesIntoChild() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val starts = mutableListOf<Start>()
        val carried = mutableListOf<Pair<String, String>>()
        val port = AppDeskTaskPort(store, MutableStateFlow(emptyList()), { emptyList() }, { w, c, b -> starts += Start(w, c, b) }, { 2 },
            backgroundScope, { "It didn't start" }, { "It's broken" }, carryFiles = { p, c -> carried += p to c; listOf("/workspace/inbox/a.pdf" to 2048L) })
        val child = (port.dispatch("Check this. PDF", "pdf skills", "p") as DispatchOutcome.Started).taskId
        assertEquals(listOf("p" to child), carried)
        val brief = starts.single().brief!!
        assertTrue(brief.startsWith("pdf Skills \n\n$CARRIED_FILES"))
        assertTrue("/workspace/inbox/a.pdf" in brief)
    }

    // The side desk session of the project (both of which are single-track) is devoted to the same project, with the mission using the shared workspace of the project; it is not tied to the same business as usual in the project.
    @Test fun childrenJoinTheParentsProject() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val pid = java.util.UUID.randomUUID().toString()
        val port = AppDeskTaskPort(store, MutableStateFlow(emptyList()), { emptyList() }, { _, _, _ -> }, { 4 },
            backgroundScope, { "It didn't start" }, { "It's broken" }, projectOf = { if (it == "p") pid else null })
        val plain = (port.dispatch("Check the weather", "", "p") as DispatchOutcome.Started).taskId
        val withFiles = (port.dispatchWithFiles("p") { "Look at this file" } as DispatchOutcome.Started).taskId
        val elsewhere = (port.dispatch("Check the weather", "", "q") as DispatchOutcome.Started).taskId
        assertEquals(pid, store.projectId(plain))
        assertEquals(pid, store.projectId(withFiles))
        assertNull(store.projectId(elsewhere))
    }

    // The front desk is backstage, no more notes
    @Test fun noteIsPassedWhole() = runTest {
        val rig = Rig(this)
        val note = "Say it".repeat(5_000)
        rig.port.dispatch("Check the weather", note, "p")
        assertEquals(note, rig.starts.single().brief)
    }

    // Next result list: the last file given to the user is placed in a new task and a new paragraph is added
    @Test fun resultFilesOfTheEarlierTaskAreCarriedIntoTheNewOne() = runTest {
        val carried = mutableListOf<Pair<String, String>>()
        val rig = Rig(this, carryResult = { source, child -> carried += source to child; listOf("/workspace/inbox/Comparison.md" to 8_400L) })
        val out = rig.port.dispatch("Pick the cheapest one", "", "p", resultOf = "t1") as DispatchOutcome.Started
        assertEquals(listOf("t1" to out.taskId), carried)
        val brief = rig.starts.single().brief!!
        assertTrue(brief, brief.startsWith(CARRIED_RESULT_FILES))
        assertTrue(brief, "/workspace/inbox/Comparison.md" in brief)
    }

    @Test fun queuedWhenParallelLimitReached() = runTest {
        val rig = Rig(this, limit = 1)
        rig.runs.value = listOf(FakeRun("other", TaskState.Running(1, "I'm working on it")))
        val outcome = rig.port.dispatch("Check the weather", "", "p")
        assertEquals(DispatchOutcome.Queued((outcome as DispatchOutcome.Queued).taskId, 1), outcome)
        assertEquals(1, rig.port.queuePosition(outcome.taskId))
    }

    // Newly dispatched and unregistered services are also in place, and the successive factions will not all start.
    //The upper limit is the total number of tasks (not the number of mobile phone seats): when one is already running, the second one is still predicted to start.
    @Test fun startedWhileUnderTaskTotal() = runTest {
        val rig = Rig(this, limit = com.wangzan101.ultronpro.task.TaskCapacity.TOTAL)
        rig.runs.value = listOf(FakeRun("other", TaskState.Running(1, "I'm working on it")))
        assertTrue(rig.port.dispatch("Check the weather", "", "p") is DispatchOutcome.Started)
    }

    @Test fun unregisteredDispatchCountsTowardLimit() = runTest {
        val rig = Rig(this, limit = 1)
        assertTrue(rig.port.dispatch("Check the weather", "", "p") is DispatchOutcome.Started)
        assertEquals(1, (rig.port.dispatch("Tickets", "", "p") as DispatchOutcome.Queued).position)
    }

    // When the process is initiated and the task services have not been registered, the pre-determined ceiling is the total number of tasks of the registry: both successive assignments are pre-determined to start.
    @Test fun freshStateLimitIsTheTaskTotal() = runTest {
        val rig = Rig(this, limit = TaskCenterState(lowRam = false).parallelLimit.value.max)
        val first = rig.port.dispatch("Check the weather", "", "p")
        val second = rig.port.dispatch("Tickets", "", "p")
        assertTrue("First: $first", first is DispatchOutcome.Started)
        assertTrue("Second: $second", second is DispatchOutcome.Started)
    }

    //The upper limit is the number used by the registration office (low-memory devices are tighter): it is predicted to start before the distribution is full, and the next one will be sent first.
    @Test fun freshStateLimitFollowsDeviceMemory() = runTest {
        for (lowRam in listOf(false, true)) {
            val rig = Rig(this, limit = TaskCenterState(lowRam).parallelLimit.value.max)
            repeat(TaskCapacity.max(lowRam)) {
                val outcome = rig.port.dispatch("Check the weather", "", "p")
                assertTrue("lowRam=$lowRam Textile of ${it + 1}:$outcome", outcome is DispatchOutcome.Started)
            }
            val extra = rig.port.dispatch("Tickets", "", "p")
            assertEquals("lowRam=$lowRam:$extra", 1, (extra as? DispatchOutcome.Queued)?.position)
        }
    }

    @Test fun stateFollowsRegisteredRunUntilTerminal() = runTest {
        val rig = Rig(this)
        val child = (rig.port.dispatch("Check the weather", "", "p") as DispatchOutcome.Started).taskId
        val state = rig.port.state(child)!!
        assertEquals(TaskState.Idle, state.value)
        val run = FakeRun(child, TaskState.Running(1, "Open the weather"))
        rig.runs.value = listOf(run)
        runCurrent()
        assertEquals(TaskState.Running(1, "Open the weather"), state.value)

        run.flow.value = TaskState.WaitingInput("Which city?")
        assertTrue(rig.port.answer(child, "Shanghai"))
        assertEquals(listOf("Shanghai"), run.answered)
        assertFalse(rig.port.steer(child, "And tomorrow, by the way"))

        run.flow.value = TaskState.Running(2, "Shanghai")
        runCurrent()
        assertTrue(rig.port.steer(child, "And tomorrow, by the way"))
        assertTrue(rig.port.cancel(child))
        assertTrue(run.cancelled)

        run.flow.value = TaskState.Succeeded("Clear")
        runCurrent()
        assertEquals(TaskState.Succeeded("Clear"), state.value)
        rig.runs.value = emptyList()
        assertFalse(rig.port.cancel(child))
    }

    @Test fun queuePositionFollowsServiceQueue() = runTest {
        val rig = Rig(this, limit = 1)
        val child = (rig.port.dispatch("Check the weather", "", "p") as DispatchOutcome.Started).taskId
        val queued = TaskState.Held(GateReason.queued("Line up"))
        rig.runs.value = listOf(FakeRun("a", TaskState.Running(1, "x")), FakeRun("b", queued), FakeRun(child, queued))
        assertEquals(2, rig.port.queuePosition(child))
        assertNull(rig.port.queuePosition("a"))
    }

    @Test fun neverRegisteredBecomesFailed() = runTest {
        val rig = Rig(this, timeoutMs = 1_000)
        val child = (rig.port.dispatch("Check the weather", "", "p") as DispatchOutcome.Started).taskId
        val state = rig.port.state(child)!!
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(TaskState.Failed("It didn't start", FailKind.Environment), state.value)
    }

    @Test fun startFailureReportsFailedAndLeavesNoChild() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val port = AppDeskTaskPort(store, MutableStateFlow(emptyList()), { emptyList() }, { _, _, _ -> error("blocked") }, { 2 },
            backgroundScope, { "It didn't start" }, { "It's broken" })
        assertEquals(DispatchOutcome.Failed("blocked"), port.dispatch("Check the weather", "", "p"))
    }

    // Retrieving a re-opening session with an unknown number null; ending of a non-existent sub-session with a message hanging under a front desk.
    @Test fun restoredChildUsesRecordedOutcome() = runTest {
        val rig = Rig(this)
        assertNull(rig.port.state("stranger"))
        rig.store.append("c1", Turn("Check the weather", "Clear", "succeeded"))
        rig.store.setDeskParent("c1", "p")
        assertEquals(TaskState.Succeeded("Clear"), rig.port.state("c1")!!.value)
        rig.store.append("c2", Turn("Tickets", "", "cancelled"))
        rig.store.setDeskParent("c2", "p")
        assertEquals(TaskState.Cancelled, rig.port.state("c2")!!.value)
    }

    // The process is a lost sub-conference: the mission is absent, and the ending is not recorded, and the interruption is given a direct finality, which does not wait for registration, and the report "not started" after a minute.
    @Test fun adoptedChildWithoutRunOrRecordIsInterruptedAtOnce() = runTest {
        val rig = Rig(this, timeoutMs = 1_000)
        rig.store.setDeskParent("c3", "p")
        val state = rig.port.state("c3")!!
        assertEquals(TaskState.Failed("It's broken", FailKind.Interrupted), state.value)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(TaskState.Failed("It's broken", FailKind.Interrupted), state.value)
    }

    // The returned sub-conferences are not "just sending unregistered" places: the upper limit of 1 can start again.
    @Test fun adoptedChildDoesNotHoldASlot() = runTest {
        val rig = Rig(this, limit = 1)
        rig.store.setDeskParent("c3", "p")
        rig.port.state("c3")
        assertTrue(rig.port.dispatch("Check the weather", "", "p") is DispatchOutcome.Started)
    }

    // The task was still in service at the time of the handover: it was counted only on the part of the service and was no longer considered an unregistered double count.
    // The port only recognizes the run it followed: another one (the other one) that ends in the sub-conference does not count as it is.
    @Test fun followedTaskOfIsBoundToTheRunItMirrors() = runTest {
        val rig = Rig(this)
        val child = (rig.port.dispatch("Check the weather", "", "p") as DispatchOutcome.Started).taskId
        assertNull(rig.port.followedTaskOf("k1"))
        val first = FakeRun(child, TaskState.Running(1, "Open the weather"), key = "k1")
        rig.runs.value = listOf(first)
        runCurrent()
        assertEquals(child, rig.port.followedTaskOf("k1"))

        first.flow.value = TaskState.Succeeded("Clear")
        runCurrent()
        rig.runs.value = listOf(FakeRun(child, TaskState.Running(1, "Check again"), key = "k2"))
        runCurrent()
        assertNull(rig.port.followedTaskOf("k2"))
        assertNull(rig.port.followedTaskOf("nope"))
    }

    // Recovered: the mission is running with that time; the completed is not with any.
    @Test fun adoptedChildIsBoundOnlyWhileItsRunIsLive() = runTest {
        val rig = Rig(this)
        rig.runs.value = listOf(FakeRun("c5", TaskState.Running(1, "I'm working on it"), key = "k5"))
        rig.store.setDeskParent("c5", "p")
        rig.store.setDeskParent("c6", "p")
        rig.store.append("c6", Turn("Check the weather", "Clear", "succeeded"))
        rig.port.state("c5")
        rig.port.state("c6")
        runCurrent()
        assertEquals("c5", rig.port.followedTaskOf("k5"))
        assertNull(rig.port.followedTaskOf("run-c6"))
    }

    @Test fun adoptedLiveChildIsCountedOnce() = runTest {
        val rig = Rig(this, limit = 2)
        rig.runs.value = listOf(FakeRun("c4", TaskState.Running(1, "I'm working on it")))
        rig.store.setDeskParent("c4", "p")
        assertEquals(TaskState.Running(1, "I'm working on it"), rig.port.state("c4")!!.value)
        assertTrue(rig.port.dispatch("Check the weather", "", "p") is DispatchOutcome.Started)
    }
    // Paper pie: open a session under the front desk, put the file in place before it starts. The service is given in the original text, without explanation
    @Test fun dispatchWithFilesOpensTheChildFirstAndStartsAfterPrepare() = runTest {
        val rig = Rig(this)
        var prepared: String? = null
        val outcome = rig.port.dispatchWithFiles("p") { child ->
            prepared = child
            assertEquals("p", rig.store.deskParent(child))
            assertTrue(rig.starts.isEmpty())
            "Read the contract\nAttachment:/workspace/inbox/a.pdf(1 B)"
        }
        val child = (outcome as DispatchOutcome.Started).taskId
        assertEquals(prepared, child)
        assertEquals(listOf(Start("See the annex to the contract \n: /workspace/inbox/a.pdf (1 B)", child, null)), rig.starts)
        // It's the same side of the pie list as any other
        assertTrue(rig.port.dispatch("Check the weather", "", "p") is DispatchOutcome.Started)
        assertTrue(rig.port.dispatch("Tickets", "", "p") is DispatchOutcome.Queued)
    }

    // File not in (or error): without service, session deleted
    @Test fun dispatchWithFilesThatFailToPrepareLeaveNoChild() = runTest {
        val rig = Rig(this)
        var child: String? = null
        val outcome = rig.port.dispatchWithFiles("p") { child = it; null }
        assertTrue(outcome is DispatchOutcome.Failed)
        assertTrue(rig.starts.isEmpty())
        assertNull(rig.store.deskParent(child!!))
        val thrown = rig.port.dispatchWithFiles("p") { error("disk full") }
        assertEquals(DispatchOutcome.Failed("disk full"), thrown)
        assertTrue(rig.starts.isEmpty())
    }
}
