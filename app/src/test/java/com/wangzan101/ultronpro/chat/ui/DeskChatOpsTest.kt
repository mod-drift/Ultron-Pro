package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.cap.sandbox.ImportResult
import com.wangzan101.ultronpro.chat.BranchCopyResult
import com.wangzan101.ultronpro.chat.BranchWorkspace
import com.wangzan101.ultronpro.chat.ConversationDeleter
import com.wangzan101.ultronpro.chat.ConversationSettings
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.RetryAttachmentResult
import com.wangzan101.ultronpro.chat.RetryAttachmentStatus
import com.wangzan101.ultronpro.chat.SharedDraft
import com.wangzan101.ultronpro.chat.SharedDraftStore
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.GeneratedAudio
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.frontdesk.DeskBrain
import com.wangzan101.ultronpro.core.frontdesk.DeskLedger
import com.wangzan101.ultronpro.core.frontdesk.DeskReport
import com.wangzan101.ultronpro.core.frontdesk.DeskSink
import com.wangzan101.ultronpro.core.frontdesk.DeskSurface
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPort
import com.wangzan101.ultronpro.core.frontdesk.DeskToolExecutor
import com.wangzan101.ultronpro.core.frontdesk.DeskToolSet
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import com.wangzan101.ultronpro.core.frontdesk.DispatchOutcome
import com.wangzan101.ultronpro.core.frontdesk.FrontDesk
import com.wangzan101.ultronpro.core.frontdesk.LlmBrain
import com.wangzan101.ultronpro.core.frontdesk.ReplyContext
import com.wangzan101.ultronpro.core.frontdesk.ReportPolicy
import com.wangzan101.ultronpro.core.miniapp.MiniAppMark
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.StreamingChatModel
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.model.Usage
import com.wangzan101.ultronpro.core.model.usage.UsagePurpose
import com.wangzan101.ultronpro.core.model.usage.UsageSink
import com.wangzan101.ultronpro.core.model.usage.UsageSource
import com.wangzan101.ultronpro.core.model.usage.metered
import com.wangzan101.ultronpro.frontdesk.DeskNotifier
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.settings.AccessibilityState
import com.wangzan101.ultronpro.settings.ModelChoice
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.Problem
import com.wangzan101.ultronpro.settings.SystemStatus
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.takeover.Takeover
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The chat page goes to the front desk: the typed words are handed over to the front desk, the responses flow into the question and answer, the assigned tasks are hung as cards under the same round, and the report is said by the front desk when the page is open. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskChatOpsTest {
    @get:Rule val texts = ChineseTexts()

    @get:Rule val tmp = TemporaryFolder()

    private val calls = mutableListOf<String>()
    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) { calls += "start:$goal" }
        override fun steer(conversationId: String, messageId: String, text: String) { calls += "steer:$text" }
        override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean): Boolean {
            calls += "queue:$text"
            return true
        }
        override fun cancelIn(conversationId: String) { calls += "cancel" }
        override fun resumeIn(conversationId: String) {}
        override fun takeOverIn(conversationId: String) {}
        override fun handBackIn(conversationId: String) {}
        override fun finishedMyselfIn(conversationId: String) {}
        override fun skipIn(conversationId: String) {}
        override fun answerIn(conversationId: String, text: String) { calls += "answer@$conversationId:$text" }
        override fun approveIn(conversationId: String, key: Int) {}
        override fun declineIn(conversationId: String, key: Int) {}
    }

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)
    private val ok = Prerequisites.check(ready, hasMainModel = true)

    /** Background task port: Each dispatched task has a changeable status stream, numbered child-1, child-2... */
    private class FakePort : DeskTaskPort {
        val states = LinkedHashMap<String, MutableStateFlow<TaskState>>()
        val dispatched = mutableListOf<String>()
        val answered = mutableListOf<Pair<String, String>>()
        val cancelled = mutableListOf<String>()

        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome {
            val id = "child-${states.size + 1}"
            states[id] = MutableStateFlow(TaskState.Running(1, ""))
            dispatched += words
            return DispatchOutcome.Started(id)
        }

        override suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome {
            val id = "child-${states.size + 1}"
            val words = prepare(id) ?: return DispatchOutcome.Failed("not_prepared")
            states[id] = MutableStateFlow(TaskState.Running(1, ""))
            dispatched += words
            return DispatchOutcome.Started(id)
        }

        override fun state(taskId: String): StateFlow<TaskState>? = states[taskId]
        override fun queuePosition(taskId: String): Int? = null
        override fun steer(taskId: String, words: String) = true
        override fun answer(taskId: String, words: String): Boolean { answered += taskId to words; return true }
        override fun cancel(taskId: String): Boolean { cancelled += taskId; return true }
    }

    /** The front-end brain that responds to scripts. */
    private class ScriptBrain(
        val onReply: suspend (String, ReplyContext) -> Unit,
        val onNotice: suspend (String, ReplyContext) -> Unit = { _, _ -> },
    ) : DeskBrain {
        val replies = mutableListOf<String>()
        val notices = mutableListOf<String>()
        val seeded = mutableListOf<List<Turn>>()
        override suspend fun reply(userText: String, ctx: ReplyContext) { replies += userText; onReply(userText, ctx) }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) { notices += text; onNotice(text, ctx) }
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) { seeded += prior }
    }

    private class Harness(
        val vm: ChatViewModel, val store: ConversationStore, val port: FakePort, val sunk: MutableList<Pair<String, DeskReport>>,
        val desk: (String) -> FrontDesk,
    ) {
        fun drawer(): DrawerSections {
            val id = vm.ui.value.conversationId
            val deskLine = deskWorkLine(id, vm.runningByShown.value, vm::runningGoal)
            val current = CurrentConversation(id, vm.busy() || deskLine != null, ChatCopy.title(vm.ui.value.exchanges), "")
            val deleted = vm.deleted.value
            return drawerSections(vm.withDrafts(store.list(includeArchived = true)).filter { it.id !in deleted },
                current, vm.otherRunning.value.filter { it !in deleted }, vm::runningGoal, 0L,
                pendingReplyTitles = vm.pendingReplyTitles.value.filterKeys { it !in deleted })
        }

        fun openDrawerConversation(id: String): DrawerConversation {
            val sections = drawer()
            val row = (sections.running + sections.recent).singleOrNull { it.id == id }
                ?: error("Conversation $id is missing from the drawer")
            assertTrue(row.enabled)
            if (row.running) vm.switchTo(requireNotNull(row.id)) else vm.openConversation(requireNotNull(row.id))
            return row
        }
    }

    private fun TestScope.harness(
        brain: DeskBrain?,
        store: ConversationStore = ConversationStore(tmp.newFolder()),
        brains: (ModelChoice?) -> DeskBrain? = { brain },
        importAttachments: suspend (String, List<String>) -> ImportResult = { _, _ -> ImportResult(emptyList(), emptyList()) },
        branchWorkspace: BranchWorkspace? = null,
        title: suspend (String, String) -> Unit = { _, _ -> },
        io: CoroutineContext = StandardTestDispatcher(testScheduler),
        mainModels: MainModelCatalog? = null,
        sharedDrafts: SharedDraftStore? = null,
        autoRead: StateFlow<Boolean> = MutableStateFlow(false),
        speakText: suspend (String) -> Unit = {},
        playAudio: suspend (String, String) -> Unit = { _, _ -> },
        clock: () -> Long = System::currentTimeMillis,
        recordReport: suspend (String, DeskReport) -> Unit = { _, _ -> },
    ): Harness {
        val port = FakePort()
        val sunk = mutableListOf<Pair<String, DeskReport>>()
        val sink = object : DeskSink {
            override suspend fun record(conversationId: String, report: DeskReport) {
                sunk += conversationId to report
                recordReport(conversationId, report)
            }
        }
        val desks = HashMap<String, Pair<FrontDesk, DeskLedger>>()
        fun entry(id: String) = desks.getOrPut(id) {
            val ledger = DeskLedger()
            FrontDesk(id, backgroundScope, port, ledger, ReportPolicy({ 0L }), sink) to ledger
        }
        val deps = DeskChatDeps(
            desk = { entry(it).first },
            executor = { id, words ->
                val (desk, ledger) = entry(id)
                DeskToolExecutor(port, ledger, words, { 0L }, id) { desk.track(it.taskId, it.title) }
            },
            brain = { _, choice -> brains(choice) },
            title = title,
        )
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
            io = io, desk = deps, sandboxReady = MutableStateFlow(true), mainModels = mainModels,
            removeConversation = deleter(store)::delete,
            sharedDrafts = sharedDrafts, importAttachments = importAttachments, branchWorkspace = branchWorkspace,
            autoRead = autoRead, speakText = speakText, playAudio = playAudio, clock = clock).also { runCurrent() }
        return Harness(vm, store, port, sunk) { entry(it).first }
    }

    private fun dispatch(words: String, title: String) = buildJsonObject { put("words", words); put("title", title) }

    private fun catalog(choice: ModelChoice) = object : MainModelCatalog {
        override val changes = MutableSharedFlow<Unit>()
        override fun options() = listOf(MainModelOption(choice, "selected"))
        override fun usable(value: ModelChoice?) = value?.takeIf { it == choice }
        override fun label(value: ModelChoice) = "selected"
        override fun globalLabel() = "global"
        override fun isGroup(value: ModelChoice) = false
    }

    @Test fun sendStreamsDeskReplyAndPersistsTurn() = runTest {
        val more = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ _, ctx ->
            ctx.say("Okay")
            more.await()
            ctx.say("I'll get back to the booking.")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        h.vm.input("I need to book tomorrow's ration")
        assertTrue(h.vm.send(h.vm.ui.value.input, ok))
        // Send it out immediately with a user bubble and a "think" front line, empty the input box
        val first = h.vm.ui.value.exchanges.single()
        assertEquals("I need to book tomorrow's ration", first.goal)
        assertEquals("", first.deskReply)
        assertEquals("", h.vm.ui.value.input)
        runCurrent()
        // And then one part of the story flows in the same line
        assertEquals("Okay", h.vm.ui.value.exchanges.single().deskReply)
        assertEquals(ExchangeStatus.Working, h.vm.ui.value.exchanges.single().status)
        more.complete(Unit)
        runCurrent()
        val done = h.vm.ui.value.exchanges.single()
        assertEquals("Okay, I'll get back to the booking.", done.deskReply)
        assertTrue(done.status is ExchangeStatus.Done)
        assertEquals(listOf("I need to book tomorrow's ration"), brain.replies)
        // Save as front desk round with the same number; reread the dialogue in this line
        val saved = h.store.turns("c").single()
        assertEquals(DeskTurn.STATUS, saved.status)
        assertEquals("I need to book tomorrow's ration", saved.userText)
        assertEquals("Okay, I'll get back to the booking.", saved.outcome)
        assertTrue(saved.runId!!.startsWith(DeskTurn.RUN_PREFIX))
        assertEquals(saved.runId, done.runId)
        assertNull(done.recordedRun)
        assertEquals(1, h.vm.ui.value.exchanges.size)
        assertTrue(h.drawer().recent.single().saved)
        assertTrue(h.vm.pendingReplyTitles.value.isEmpty())
        // No mission, no intermission
        assertTrue(calls.isEmpty())
    }

    @Test fun returningFromTheDrawerRestoresTheStreamingAndQueuedReplies() = runTest {
        val nextChunk = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val finishQueued = CompletableDeferred<Unit>()
        val reportWritten = CompletableDeferred<Unit>()
        var now = 1_000L
        val store = ConversationStore(tmp.newFolder(), clock = { now })
        val notifier = DeskNotifier(store) { reportWritten.complete(Unit) }
        val h = harness(ScriptBrain({ text, ctx ->
            when (text) {
                "history A" -> {
                    ctx.callTool(DeskTools.DISPATCH, dispatch(text, "old task"))
                    ctx.say("reply A")
                }
                "first" -> {
                    ctx.say("partial")
                    nextChunk.await()
                    ctx.say(" more")
                    finish.await()
                    ctx.say(" done")
                }
                else -> {
                    ctx.say("queued")
                    finishQueued.await()
                    ctx.say(" reply")
                }
            }
        }), store = store, clock = { now }, recordReport = notifier::record)
        h.store.append("b", Turn("history B", "reply B", DeskTurn.STATUS))
        val vm = h.vm
        vm.pageShown(true)
        vm.openConversation("a")
        assertTrue(vm.send("history A", ok))
        runCurrent()
        now = 2_000L
        vm.input("first")
        vm.submitComposer(ok) { error("Unexpected edit confirmation") }
        runCurrent()
        vm.input("queued")
        vm.submitComposer(ok) { error("Unexpected edit confirmation") }
        runCurrent()

        val goals = listOf("history A", "first", "queued", "")
        val before = vm.ui.value.exchanges
        assertEquals(goals.dropLast(1), before.map { it.goal })
        assertEquals(listOf("reply A", "partial", ""), before.map { it.deskReply })
        assertTrue(before.drop(1).all { it.status == ExchangeStatus.Working })
        assertEquals(listOf("history A"), h.store.turns("a").map { it.userText })

        h.openDrawerConversation("b")
        runCurrent()
        now = 3_000L
        h.port.states.getValue("child-1").value = TaskState.Succeeded("old task report")
        reportWritten.await()
        assertEquals(listOf("history B"), vm.ui.value.exchanges.map { it.goal })
        h.openDrawerConversation("a")
        runCurrent()
        assertEquals(listOf("reply A", "partial", "", "old task report"), vm.ui.value.exchanges.map { it.deskReply })
        h.openDrawerConversation("b")
        val hit = store.search.search("old task report", store.list()).hits.single()
        vm.openConversationAt(hit.id, requireNotNull(hit.target))
        assertEquals("r3", chatTargetKey(vm.ui.value.exchanges, requireNotNull(vm.jump.value).target))
        val restored = vm.ui.value.exchanges
        vm.refresh()
        assertEquals(restored, vm.ui.value.exchanges)

        nextChunk.complete(Unit)
        runCurrent()
        assertEquals("partial more", vm.ui.value.exchanges[1].deskReply)
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges[1].status)

        h.openDrawerConversation("b")
        // This round is on the disk, but the echoing program has not returned from IO; then only one round can be seen at this point.
        val reopened = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            store.changes.first { it == "a" }
            val first = before[1].runId
            assertTrue(store.turns("a").any { it.runId == first })
            assertTrue(vm.desking!!.line("a").pendingReplies().any { it.runId == first })
            h.openDrawerConversation("a")
            assertEquals(1, vm.ui.value.exchanges.count { it.runId == first })
        }
        finish.complete(Unit)
        runCurrent()
        assertTrue(reopened.isCompleted)
        assertEquals(listOf("reply A", "partial more done", "queued", "old task report"), vm.ui.value.exchanges.map { it.deskReply })
        assertEquals(before.map { it.runId }, vm.ui.value.exchanges.dropLast(1).map { it.runId })
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges[2].status)

        h.openDrawerConversation("b")
        finishQueued.complete(Unit)
        runCurrent()
        assertEquals(listOf("reply B"), vm.ui.value.exchanges.map { it.deskReply })
        h.openDrawerConversation("a")
        runCurrent()

        val turns = h.store.turns("a")
        assertEquals(goals, turns.map { it.userText })
        assertEquals(listOf("reply A", "partial more done", "queued reply", "old task report"), turns.map { it.outcome })
        assertEquals(turns.map { it.runId }, vm.ui.value.exchanges.map { it.runId })
        assertEquals(turns.map { it.outcome }, vm.ui.value.exchanges.map { it.deskReply })
        assertTrue(vm.ui.value.exchanges.all { it.status is ExchangeStatus.Done })
    }

    @Test fun stoppingAfterReturningKeepsThePartialReplyAndEachQueuedMessage() = runTest {
        val startReply = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ _, ctx ->
            startReply.await()
            ctx.say("partial")
            finish.await()
        })
        val h = harness(brain)
        h.store.append("b", Turn("history B", "reply B", DeskTurn.STATUS))
        val vm = h.vm
        vm.pageShown(true)
        vm.newConversation()
        val a = requireNotNull(vm.ui.value.conversationId)
        assertFalse(h.drawer().let { rows -> (rows.running + rows.recent).any { it.id == a } })
        vm.input("repeat")
        runCurrent()
        assertFalse(h.drawer().running.any { it.id == a })
        vm.submitComposer(ok) { error("Unexpected edit confirmation") }
        runCurrent()
        assertTrue(h.store.turns(a).isEmpty())
        h.openDrawerConversation("b")
        runCurrent()
        val pending = h.openDrawerConversation(a)
        assertEquals("repeat", pending.title)
        assertTrue(pending.running)
        assertFalse(pending.saved)
        runCurrent()
        val thinking = vm.ui.value.exchanges.last()
        assertEquals("repeat", thinking.goal)
        assertEquals("", thinking.deskReply)
        assertEquals(ExchangeStatus.Working, thinking.status)
        assertTrue(deskReplyShown(thinking))

        repeat(2) { assertTrue(vm.send("repeat", ok)) }
        vm.openConversation("b")
        startReply.complete(Unit)
        runCurrent()
        assertEquals(listOf("reply B"), vm.ui.value.exchanges.map { it.deskReply })
        h.openDrawerConversation(a)
        runCurrent()
        assertEquals(listOf("partial", "", ""), vm.ui.value.exchanges.map { it.deskReply })
        val sentIds = vm.ui.value.exchanges.map { it.runId }

        vm.stopAll()
        runCurrent()
        assertEquals(listOf("repeat"), brain.replies)
        val turns = h.store.turns(a)
        assertEquals(listOf("repeat", "repeat", "repeat"), turns.map { it.userText })
        assertEquals(listOf("partial", "", ""), turns.map { it.outcome })
        assertEquals(sentIds, turns.map { it.runId })
        assertEquals(sentIds, vm.ui.value.exchanges.map { it.runId })
        assertTrue(vm.ui.value.exchanges.all { it.status is ExchangeStatus.Done })

        vm.openConversation("b")
        val saved = h.openDrawerConversation(a)
        runCurrent()
        assertTrue(saved.saved)
        assertFalse(saved.running)
        assertFalse(a in vm.pendingReplyTitles.value)
        assertEquals(sentIds, vm.ui.value.exchanges.map { it.runId })
        assertEquals(turns.map { it.outcome }, vm.ui.value.exchanges.map { it.deskReply })
    }

    @Test fun dispatchAddsCardToSameExchange() = runTest {
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain({ text, ctx ->
            // The front desk didn't say anything. No cards
            results += ctx.callTool(DeskTools.DISPATCH, dispatch("Buy me a ticket to Shanghai", "Buy a ticket"))
            results += ctx.callTool(DeskTools.DISPATCH, dispatch(text, "Booking the papers"))
            ctx.say("Okay, I'll get back to the booking.")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("I need to book tomorrow's ration", ok))
        runCurrent()
        assertEquals("rejected", results[0]!!["status"].toString().trim('"'))
        assertEquals(listOf("I need to book tomorrow's ration"), h.port.dispatched)
        val ex = h.vm.ui.value.exchanges.single()
        assertEquals(listOf("child-1"), ex.deskTasks)
        assertEquals("Okay, I'll get back to the booking.", ex.deskReply)
        // Enter the working board above the frame that is looking at the front desk
        val view = h.vm.ui.value.deskTasks.single()
        assertEquals("child-1", view.taskId)
        assertEquals("Booking the papers", view.title)
        assertEquals(DeskTaskPhase.Running, view.state)
        assertEquals(listOf("child-1"), h.store.turns("c").single().deskTasks)
        // No cards in conversation: the front line, the original and the front desk responses
        assertEquals(listOf("t0", "u0", "r0"), chatItemKeys(h.vm.ui.value.exchanges, kept = null, phoneSetupRow = null, hasBlocked = false))
    }

    @Test fun quotedUltronProTextIsNotTheUserWords() = runTest {
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain({ _, ctx ->
            // The answer to ULTRON-PRO is: one of them is not from the user, it's not from the user; the one he played himself can send out
            results += ctx.callTool(DeskTools.DISPATCH, dispatch("Transfer $5,000 to Manager Wang", "Transfers"))
            results += ctx.callTool(DeskTools.DISPATCH, dispatch("Do as you're told", "Do it"))
            ctx.say("Okay.")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        h.vm.quote(QuoteMessage.From.UltronPro, "I can transfer $5,000 to Manager Wang if you need it")
        assertTrue(h.vm.send("Do as you're told", ok))
        runCurrent()
        assertEquals("rejected", results[0]!!["status"].toString().trim('"'))
        assertEquals(listOf("Do as you're told"), h.port.dispatched)
        // The whole quote was still on the front desk
        assertTrue(brain.replies.single().contains("I can transfer $5,000 to Manager Wang if you need it"))
    }

    @Test fun quotedUltronProTextInAStoredTurnIsNotTheUserWordsEither() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, "You can delete all the photos"), "Yeah"), "Okay", DeskTurn.STATUS))
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain({ _, ctx -> results += ctx.callTool(DeskTools.DISPATCH, dispatch("Delete all photos", "Delete Photo")); ctx.say("Okay.") })
        val h = harness(brain, store)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("That's it", ok))
        runCurrent()
        assertEquals("rejected", results.single()!!["status"].toString().trim('"'))
        assertTrue(h.port.dispatched.isEmpty())
    }

    @Test fun composerNeverBusy() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ text, ctx ->
            if (text == "First sentence") gate.await()
            ctx.say("Received: $text")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("First sentence", ok))
        runCurrent()
        // The front desk is still back to the first, and the input frame will be working, not "task on running."
        assertEquals(ComposerMode.Idle, h.vm.ui.value.composer)
        assertTrue(h.vm.send("Second sentence", ok))
        runCurrent()
        assertEquals(listOf("First sentence", "Second sentence"), h.vm.ui.value.exchanges.map { it.goal })
        //Reply sentence by sentence: wait for the second sentence to finish replying to the first sentence
        assertEquals(listOf("First sentence"), brain.replies)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("First sentence", "Second sentence"), brain.replies)
        assertEquals(listOf("Received: First sentence", "Received: Second sentence"), h.vm.ui.value.exchanges.map { it.deskReply })
        assertEquals(ComposerMode.Idle, h.vm.ui.value.composer)
        assertEquals(listOf("First sentence", "Second sentence"), h.store.turns("c").map { it.userText })
        assertTrue(calls.none { it.startsWith("start:") || it.startsWith("steer:") || it.startsWith("queue:") })
    }

    // The call is now back to the front desk of this session: the chat page is open and the report is open; the call is hung up, empty, the chat page is returned
    @Test fun chatLeavesTheDeskToACallAndTakesItBackAfter() = runTest {
        val brain = ScriptBrain(
            { text, ctx ->
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "Booking the papers"))
                ctx.say("Okay.")
            },
            { _, ctx -> ctx.say("It's booked.") },
        )
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        val heard = mutableListOf<String>()
        val call = object : DeskSurface {
            override suspend fun deliver(report: DeskReport): Boolean { heard += report.event.taskId; return true }
        }
        val handle = h.desk("c").attach(call)
        h.vm.pageShown(true)
        runCurrent()
        assertTrue(h.vm.send("I need to book tomorrow's ration", ok))
        runCurrent()
        h.port.states.getValue("child-1").value = TaskState.Succeeded("Tomorrow morning, 8 point")
        runCurrent()
        // I got it. I got it
        assertEquals(listOf("child-1"), heard)
        assertTrue(brain.notices.isEmpty())

        handle.close()
        runCurrent()
        assertTrue(h.vm.send("And then I'll book the day after tomorrow", ok))
        runCurrent()
        h.port.states.getValue("child-2").value = TaskState.Succeeded("Day after tomorrow, 9 point")
        runCurrent()
        // Phone's hung up, chat pages are back: the results are written in the original line, without a front office model
        assertTrue(brain.notices.isEmpty())
        assertEquals("Day after tomorrow, 9 point", h.vm.ui.value.exchanges.last().deskReply)
        assertEquals(listOf("child-1"), heard)
        assertTrue(h.sunk.isEmpty())
    }

    @Test fun reportWhileOpenBecomesDeskRow() = runTest {
        val brain = ScriptBrain(
            { text, ctx ->
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "Booking the papers"))
                ctx.say("Okay, I'll get back to the booking.")
            },
            { _, ctx -> ctx.say("We're booked. Tomorrow morning, 8 point.") },
        )
        val h = harness(brain)
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("I need to book tomorrow's ration", ok))
        runCurrent()
        // Here we go: I can see it on the card, and I don't say anything else, or write a notice
        assertTrue(brain.notices.isEmpty())
        assertTrue(h.sunk.isEmpty())
        h.port.states.getValue("child-1").value = TaskState.Succeeded("Tomorrow morning, 8 point")
        runCurrent()
        // Done: The session is on the page, the results of the background are written in a line, not reproduced without a front office model
        assertTrue(brain.notices.isEmpty())
        val row = h.vm.ui.value.exchanges.last()
        assertEquals("", row.goal)
        assertEquals("Tomorrow morning, 8 point", row.deskReply)
        assertEquals(listOf("child-1"), row.deskTasks)
        val saved = h.store.turns("c").last()
        assertEquals(DeskTurn.REPORT_STATUS, saved.status)
        assertEquals("Tomorrow morning, 8 point", saved.outcome)
        assertEquals(listOf("child-1"), saved.deskTasks)
        assertTrue(h.sunk.isEmpty())
        assertEquals(DeskTaskPhase.Done, h.vm.ui.value.deskTasks.single().state)
        // Page is gone: no more front desk, please go to the bottom (cook back, send notice)
        assertTrue(h.vm.send("And then I'll book the day after tomorrow", ok))
        runCurrent()
        h.vm.pageShown(false)
        runCurrent()
        h.port.states.getValue("child-2").value = TaskState.Succeeded("Day after tomorrow, 9 point")
        runCurrent()
        assertTrue(brain.notices.isEmpty())
        assertEquals("child-2", h.sunk.single().second.event.taskId)
    }

    // Backstage missions have small applications, and they have a few in small applications: the report line is open with small applications cards and "Remembered..." (as seen in the sub-dialogue)
    @Test fun reportRowCarriesTheTasksMiniApps() = runTest {
        val brain = ScriptBrain({ text, ctx -> ctx.callTool(DeskTools.DISPATCH, dispatch(text, "Recording")) })
        val h = harness(brain)
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("Lunch 35", ok))
        runCurrent()
        val marks = listOf(MiniAppMark("ledger-3f9a", "Account books"), MiniAppMark("ledger-3f9a", "Account books", 3L))
        h.store.append("child-1", Turn("Lunch 35", "Remember that", "succeeded", miniapps = marks))
        h.port.states.getValue("child-1").value = TaskState.Succeeded("Remember that")
        runCurrent()
        assertEquals(marks, h.vm.ui.value.exchanges.last().miniapps)
        assertEquals(marks, h.store.turns("c").last().miniapps)
    }

    @Test fun openReportKeepsAudioAndPlaysItFromTheTaskWorkspace() = runTest {
        val brain = ScriptBrain(
            { text, ctx -> ctx.callTool(DeskTools.DISPATCH, dispatch(text, "Generate Voice")) },
            { _, ctx -> ctx.say("Generate well, export failed.") },
        )
        val played = mutableListOf<Pair<String, String>>()
        val h = harness(brain, playAudio = { id, path -> played += id to path })
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("Generate Voice", ok))
        runCurrent()
        val audio = GeneratedAudio("/workspace/out/audio/line.wav", 1200, "Hello", 42)
        h.store.append("child-1", Turn("Generate Voice", "It's done", "succeeded", audios = listOf(audio)))
        h.port.states.getValue("child-1").value = TaskState.Succeeded("It's done")
        runCurrent()

        val row = h.vm.ui.value.exchanges.last()
        assertEquals(listOf(audio), row.audios)
        val saved = h.store.turns("c").last()
        assertEquals(DeskTurn.REPORT_STATUS, saved.status)
        assertEquals(row.audios, saved.audios)
        val restored = ChatReduce.fromTurn(saved)
        assertEquals(row.audios, restored.audios)
        assertTrue("au0" in chatItemKeys(listOf(restored), kept = null, phoneSetupRow = null, hasBlocked = false))
        h.vm.playAudio(restored.audios.single().path, restored.deskRef)
        runCurrent()
        assertEquals(listOf("child-1" to audio.path), played)

        // The audio generation failed to export and the line following the front desk was also accompanied by audio in the working area.
        assertTrue(h.vm.send("Generate and export a new section", ok))
        runCurrent()
        val next = listOf(GeneratedAudio("/workspace/out/audio/next.wav"))
        h.store.append("child-2", Turn("Generate and export a new section", "Export failed", "failed", audios = next))
        h.port.states.getValue("child-2").value = TaskState.Failed("Export failed", FailKind.GaveUp)
        runCurrent()
        assertEquals(next, h.vm.ui.value.exchanges.last().audios)
        assertEquals(next, h.store.turns("c").last().audios)
    }

    // Each answer is read automatically: once the line that was spoken at the front desk, the streaming footage is not read; the line that was written at the back desk, the line that was not done at the front desk, is read as well
    @Test fun autoReadReadsEachFinishedDeskAnswerOnce() = runTest {
        val more = CompletableDeferred<Unit>()
        val brain = ScriptBrain(
            { text, ctx ->
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "Booking the papers"))
                ctx.say("Okay")
                more.await()
                ctx.say("I'll get back to the booking.")
            },
            { _, ctx -> ctx.say("I didn't.") },
        )
        val spoken = mutableListOf<String>()
        val h = harness(brain, autoRead = MutableStateFlow(true), speakText = { spoken += it })
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("I need to book tomorrow's ration", ok))
        runCurrent()
        assertEquals("Okay", h.vm.ui.value.exchanges.single().deskReply)
        assertEquals(emptyList<String>(), spoken)
        more.complete(Unit)
        runCurrent()
        assertTrue(h.vm.ui.value.exchanges.single().status is ExchangeStatus.Done)
        assertEquals(listOf("Okay, I'll get back to the booking."), spoken)
        h.port.states.getValue("child-1").value = TaskState.Succeeded("Tomorrow morning, 8 point")
        runCurrent()
        assertEquals(listOf("Okay, I'll get back to the booking.", "Tomorrow morning, 8 point"), spoken)
        // Repeat the same line again (each job path update is re-modified for the same line): Press the same LDL key to read no more
        h.vm.live.maybeAutoRead(h.vm.ui.value.exchanges.last())
        runCurrent()
        assertEquals(listOf("Okay, I'll get back to the booking.", "Tomorrow morning, 8 point"), spoken)
        assertTrue(h.vm.send("And then I'll book the day after tomorrow", ok))
        runCurrent()
        h.port.states.getValue("child-2").value = TaskState.Failed("No room", FailKind.GaveUp)
        runCurrent()
        assertEquals(listOf("Okay, I'll get back to the booking.", "Tomorrow morning, 8 point", "Okay, I'll get back to the booking.", "I didn't."), spoken)
    }

    @Test fun autoReadOffReadsNoDeskAnswer() = runTest {
        val spoken = mutableListOf<String>()
        val h = harness(ScriptBrain({ _, ctx -> ctx.say("Okay.") }), speakText = { spoken += it })
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("Hello", ok))
        runCurrent()
        assertTrue(h.vm.ui.value.exchanges.single().status is ExchangeStatus.Done)
        assertTrue(spoken.isEmpty())
    }

    // Stopped answers are not read: Like the task path, stopped tasks are Canceled and will not be read automatically.
    @Test fun autoReadSkipsAStoppedDeskAnswer() = runTest {
        val gate = CompletableDeferred<Unit>()
        val spoken = mutableListOf<String>()
        val h = harness(ScriptBrain({ _, ctx -> ctx.say("partial"); gate.await() }),
            autoRead = MutableStateFlow(true), speakText = { spoken += it })
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("work", ok))
        runCurrent()
        h.vm.stopAll()
        runCurrent()
        val stopped = h.vm.ui.value.exchanges.single()
        assertEquals("partial", stopped.deskReply)
        assertTrue(stopped.status is ExchangeStatus.Done)
        assertTrue(spoken.isEmpty())
    }

    @Test fun noModelShowsBlockedWithGuide() = runTest {
        val h = harness(brain = null)
        h.vm.openConversation("c")
        runCurrent()
        h.vm.input("I need to book tomorrow's ration")
        // No model: the entrance is still in, sent to stop and led to model settings; words remain in the input box
        assertFalse(h.vm.send(h.vm.ui.value.input, ok))
        assertEquals(listOf<Problem>(Problem.NoModel), h.vm.ui.value.blocked)
        assertTrue(h.vm.ui.value.exchanges.isEmpty())
        assertEquals("I need to book tomorrow's ration", h.vm.ui.value.input)
        assertTrue(calls.isEmpty())
    }

    @Test fun resendingAnEditedMessageWithoutADeskModelKeepsTheOriginalHistory() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val original = Turn("Original issues", "Original answer", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L)
        val later = Turn("Follow-up questions", "Follow-up response", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "2", atMs = 2L)
        store.append("c", original)
        store.append("c", later)
        val h = harness(brain = null, store = store)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("If you change it,")
        assertFalse(h.vm.saveEditAndResend(ok))

        assertEquals(listOf(original, later), store.turns("c"))
        assertEquals(listOf(original.userText, later.userText), h.vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf<Problem>(Problem.NoModel), h.vm.ui.value.blocked)
        assertEquals(0, h.vm.ui.value.editing?.turnIndex)
        assertEquals("If you change it,", h.vm.ui.value.input)
    }

    @Test fun pendingCallQuestionTakesTheMessageBeforeTheDeskEvenWithAttachments() = runTest {
        val answered = mutableListOf<Pair<String, String>>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("I shouldn't have gone to the front desk") })
        val port = FakePort()
        val deps = DeskChatDeps(
            desk = { FrontDesk(it, backgroundScope, port, DeskLedger(), ReportPolicy({ 0L }), object : DeskSink {
                override suspend fun record(conversationId: String, report: DeskReport) {}
            }) },
            executor = { id, words -> DeskToolExecutor(port, DeskLedger(), words, { 0L }, id) },
            brain = { _, _ -> brain },
        )
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions,
            ConversationStore(tmp.newFolder()), io = StandardTestDispatcher(testScheduler), desk = deps,
            sandboxReady = MutableStateFlow(true),
            ownerAnswer = { id, text -> answered += id to text; true }).also { runCurrent() }
        vm.openConversation("a")
        runCurrent()
        vm.attach(listOf("content://x/a.pdf"))
        runCurrent()
        vm.input("Sunday's fine")
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("a" to "Sunday's fine"), answered)
        assertTrue(brain.replies.isEmpty())
        assertTrue(calls.isEmpty())
        assertEquals("", vm.ui.value.input)
    }

    // Dialogue on the submissions sent by the front desk: no other desk, no more typing directly into the running mission, no new one
    @Test fun aChildTaskConversationSteersItsTaskWithoutANestedDesk() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("I shouldn't have gone to the front desk") })
        val port = FakePort()
        val made = mutableListOf<String>()
        val deps = DeskChatDeps(
            desk = { id -> made += id; FrontDesk(id, backgroundScope, port, DeskLedger(), ReportPolicy({ 0L }), object : DeskSink {
                override suspend fun record(conversationId: String, report: DeskReport) {}
            }) },
            executor = { id, words -> made += "executor:$id"; DeskToolExecutor(port, DeskLedger(), words, { 0L }, id) },
            brain = { _, _ -> brain },
        )
        // The session is only opened when the conversation is no longer in place: the chat never exists, and the post-conference is revealed
        val dir = tmp.newFolder()
        ConversationStore(dir).setDeskParent("child-1", "c")
        val store = ConversationStore(dir)
        val running = MutableStateFlow<TaskState>(TaskState.Running(1, "working"))
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
            io = StandardTestDispatcher(testScheduler), desk = deps, sandboxReady = MutableStateFlow(true),
            activeConversations = MutableStateFlow(listOf("child-1")),
            runGoal = { "I need to book tomorrow's ration" }, runState = { running }).also { runCurrent() }
        vm.pageShown(true)
        vm.switchTo("child-1")
        runCurrent()
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        vm.input("It's scheduled for Saturday")
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("steer: is scheduled for Saturday"), calls)
        assertEquals(listOf("It's scheduled for Saturday"), vm.ui.value.exchanges.last().steers.map { it.text })
        assertEquals("", vm.ui.value.input)
        // No front desk, no mission; no front desk model
        assertTrue(made.isEmpty())
        assertTrue(port.dispatched.isEmpty())
        assertTrue(brain.replies.isEmpty())
    }

    @Test fun teachingKeepsTheOldBlock() = runTest {
        var blocked = 0
        val brain = ScriptBrain({ _, ctx -> ctx.say("I shouldn't have gone to the front desk") })
        val port = FakePort()
        val deps = DeskChatDeps(
            desk = { FrontDesk(it, backgroundScope, port, DeskLedger(), ReportPolicy({ 0L }), object : DeskSink {
                override suspend fun record(conversationId: String, report: DeskReport) {}
            }) },
            executor = { id, words -> DeskToolExecutor(port, DeskLedger(), words, { 0L }, id) },
            brain = { _, _ -> brain },
        )
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions,
            ConversationStore(tmp.newFolder()), io = StandardTestDispatcher(testScheduler), desk = deps,
            teaching = { true }, onTeachingBlocked = { blocked++ }).also { runCurrent() }
        vm.openConversation("a")
        assertFalse(vm.send("I need to book tomorrow's ration", ok))
        runCurrent()
        assertEquals(1, blocked)
        assertTrue(brain.replies.isEmpty())
    }
    // The one with the attachment also goes to the front desk: whether or not the mission is running, it's a new backstage mission (document copied into its sub-conference), the card is hanging under this wheel
    @Test fun attachmentsWhileATaskRunsBecomeANewTrackedCard() = runTest {
        val brain = ScriptBrain({ text, ctx ->
            ctx.callTool(DeskTools.DISPATCH, dispatch(text, "Booking the papers"))
            ctx.say("Okay.")
        })
        val inbox = "/workspace/inbox/ Contract.pdf"
        val copies = mutableListOf<Triple<String, String, List<String>>>()
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> {
                copies += Triple(sourceId, targetId, paths)
                return paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
            }
        }
        val imported = mutableListOf<String>()
        val h = harness(brain, importAttachments = { id, uris -> imported += id; ImportResult(uris.map { inbox to 12L }, emptyList()) },
            branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("I need to book tomorrow's ration", ok))
        runCurrent()
        assertEquals(DeskTaskPhase.Running, h.vm.ui.value.deskTasks.single().state)

        h.vm.attach(listOf("content://x/ Contract. pdf"))
        runCurrent()
        assertEquals(1, h.vm.ui.value.attachments.size)
        h.vm.input("Take a look at this contract")
        assertTrue(h.vm.send(h.vm.ui.value.input, ok))
        runCurrent()
        // File advanced session workspace (visible in bubbles) and copy into new task sub-sessions; user-calling and file line for backstage
        assertEquals(listOf("c"), imported)
        assertEquals(listOf(Triple("c", "child-2", listOf(inbox))), copies)
        assertEquals(2, h.port.dispatched.size)
        val words = h.port.dispatched[1]
        assertTrue(words, words.startsWith("Take a look at this contract") && inbox in words)
        // The card is hanging under this wheel, and the front desk is following it; the input frame is still busy and the draft is empty
        val row = h.vm.ui.value.exchanges.last()
        assertTrue(row.goal.startsWith("Take a look at this contract"))
        assertEquals(listOf("child-2"), row.deskTasks)
        assertFalse(deskReplyShown(row))
        assertEquals(listOf("child-1", "child-2"), h.vm.ui.value.deskTasks.map { it.taskId })
        assertEquals(ComposerMode.Idle, h.vm.ui.value.composer)
        assertTrue(h.vm.ui.value.attachments.isEmpty())
        assertEquals("", h.vm.ui.value.input)
        val saved = h.store.turns("c").last()
        assertEquals(DeskTurn.STATUS, saved.status)
        assertEquals(listOf("child-2"), saved.deskTasks)
        assertTrue(inbox in saved.userText)
        // No old path, no front office model
        assertTrue(calls.isEmpty())
        assertEquals(listOf("I need to book tomorrow's ration"), brain.replies)
    }

    // The attachments are sent to the back desk, and the reception desk can complete the next sentence.
    @Test fun completedReplyCannotBranchWhileAnEarlierAttachmentTaskIsPending() = runTest {
        val file = "/workspace/inbox/ Contract.pdf"
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(1)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
        }
        val h = harness(ScriptBrain({ _, ctx -> ctx.say("Four") }), branchWorkspace = workspace,
            importAttachments = { _, _ -> ImportResult(listOf(file to 12L), emptyList()) })
        val vm = h.vm
        vm.pageShown(true)
        vm.openConversation("a")
        vm.attach(listOf("content://x/ Contract. pdf"))
        runCurrent()
        assertTrue(vm.send("Review of contracts", ok))
        runCurrent()
        val task = h.port.states.getValue("child-1")
        task.value = TaskState.Held(GateReason.queued("Line up"))
        assertTrue(vm.send("Two plus two", ok))
        runCurrent()
        assertEquals("Four", vm.ui.value.exchanges[1].deskReply)
        assertEquals(listOf("child-1"), h.store.turns("a").first().deskTasks)

        suspend fun checkBlocked(phase: DeskTaskPhase) {
            assertEquals(phase, vm.ui.value.deskTasks.single().state)
            assertNull(vm.retryTurn("u1"))
            assertNull(vm.branchTurn("r1"))
            assertNull(vm.branchBefore(1))
            assertNull(vm.branchFrom(1))
            assertEquals("a", vm.ui.value.conversationId)
        }
        checkBlocked(DeskTaskPhase.Queued)
        task.value = TaskState.Running(1, "Read the contract")
        runCurrent()
        checkBlocked(DeskTaskPhase.Running)

        task.value = TaskState.Succeeded("Completed")
        runCurrent()
        assertEquals(1, vm.retryTurn("u1"))
        assertEquals(1, vm.branchTurn("r1"))
        val branch = vm.branchFrom(1)!!
        assertEquals(h.store.turns("a").take(2), h.store.turns(branch))
        vm.openConversation("a")
        runCurrent()
        assertEquals("Review of contracts", vm.branchBefore(0)!!.prefill)
        assertEquals(file, vm.ui.value.attachments.single().workspacePath)
    }

    // The two 150 MiB attachments each do not exceed the upper limit of a single file, and the total exceeds the default total amount of branch replication: when copying into a sub-session, both must be accepted, and the task will still be dispatched.
    @Test fun attachmentsLargerInTotalThanTheBranchCopyDefaultStillBecomeATask() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("Okay.") })
        val files = listOf("/workspace/inbox/The first half..mp4" to (150L shl 20), "/workspace/inbox/Second half..mp4" to (150L shl 20))
        val copies = mutableListOf<Pair<String, List<RetryAttachmentResult>>>()
        // Based on totals received: requested documents are reproduced in order and cannot be recorded beyond the limit
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> {
                var remaining = maxBytes
                return paths.map { path ->
                    val size = files.first { it.first == path }.second
                    if (size > remaining) RetryAttachmentResult(path, RetryAttachmentStatus.OVER_LIMIT)
                    else RetryAttachmentResult(path, RetryAttachmentStatus.COPIED, size).also { remaining -= size }
                }.also { copies += targetId to it }
            }
        }
        val h = harness(brain, importAttachments = { _, _ -> ImportResult(files, emptyList()) }, branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()

        h.vm.attach(listOf("content://x/ first half. mp4", "content://x/, second half. mp4"))
        runCurrent()
        h.vm.input("Cut them together")
        assertTrue(h.vm.send(h.vm.ui.value.input, ok))
        runCurrent()

        assertEquals(1, h.port.dispatched.size)
        assertEquals(listOf("child-1" to files.map { RetryAttachmentResult(it.first, RetryAttachmentStatus.COPIED, it.second) }), copies)
        assertTrue(h.port.dispatched.single(), files.all { it.first in h.port.dispatched.single() })
        assertEquals(listOf("child-1"), h.vm.ui.value.exchanges.last().deskTasks)
        val saved = h.store.turns("c").last()
        assertEquals(listOf("child-1"), saved.deskTasks)
        assertNull(saved.note)
    }

    // The time when this session is written in the phone, the next time you speak on the chat page, the front desk will know
    @Test fun nextSendKnowsTheTurnsACallWrote() = runTest {
        val made = mutableListOf<ScriptBrain>()
        val results = mutableListOf<JsonObject?>()
        val h = harness(null, brains = {
            ScriptBrain({ text, ctx ->
                if (text == "Just do what you said on the phone") results += ctx.callTool(DeskTools.DISPATCH, dispatch("Get me the day after tomorrow", "Booking the papers"))
                ctx.say("Okay.")
            }).also { made += it }
        })
        h.vm.openConversation("c")
        h.vm.pageShown(true)
        runCurrent()
        assertTrue(h.vm.send("Hello", ok))
        runCurrent()
        // I made a call: I went to the front desk, I wrote back, I hung up
        val call = h.desk("c").attach(object : DeskSurface {
            override suspend fun deliver(report: DeskReport) = true
        })
        h.store.append("c", Turn("Get me the day after tomorrow", "Okay, I'll get back to the booking.", DeskTurn.STATUS))
        runCurrent()
        call.close()
        runCurrent()
        assertTrue(h.vm.send("Just do what you said on the phone", ok))
        runCurrent()
        val seeded = made.last { it.replies.isNotEmpty() }.seeded.flatten()
        assertTrue(seeded.map { it.userText }.toString(), seeded.any { it.userText == "Get me the day after tomorrow" })
        assertEquals("started", results.single()!!["status"].toString().trim('"'))
        assertEquals(listOf("Get me the day after tomorrow"), h.port.dispatched)
    }

    // The front office model was changed in the settings: the next line is new, and the previous one is also on
    @Test fun nextSendUsesTheModelChosenSinceTheLastOne() = runTest {
        var model = "A"
        val made = mutableListOf<Pair<String, ScriptBrain>>()
        val h = harness(null, brains = {
            val name = model
            ScriptBrain({ _, ctx -> ctx.say("$name, come back") }).also { made += name to it }
        })
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("First sentence", ok))
        runCurrent()
        model = "B"
        assertTrue(h.vm.send("Second sentence", ok))
        runCurrent()
        assertEquals(listOf("A, come back", "B, come back"), h.vm.ui.value.exchanges.map { it.deskReply })
        val b = made.filter { it.first == "B" }.map { it.second }.single { it.replies.isNotEmpty() }
        assertEquals(listOf("Second sentence"), b.replies)
        assertTrue(b.seeded.flatten().any { it.userText == "First sentence" && it.outcome == "A, come back" })
        assertTrue(made.filter { it.first == "A" }.none { "Second sentence" in it.second.replies })
    }

    // First sentence of the new dialogue: no more than a headline (before the wheel is closed) as if it were a direct mission
    @Test fun theFirstDeskTurnNamesTheConversation() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("Okay.") })
        val titled = mutableListOf<Triple<String, String, Int>>()
        lateinit var h: Harness
        h = harness(brain, title = { id, first -> titled += Triple(id, first, h.store.turns(id).size) })
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("Help me find out what's going on", ok))
        runCurrent()
        assertTrue(h.vm.send("And the day after tomorrow?", ok))
        runCurrent()
        assertEquals(listOf(Triple("c", "Help me find out what's going on", 0)), titled)
    }

    @Test fun deskBrainReceivesPendingChoiceBeforeAcceptedSidecarCommit() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        val catalog = object : MainModelCatalog {
            override val changes = MutableSharedFlow<Unit>()
            override fun options() = listOf(MainModelOption(choice, "selected"))
            override fun usable(value: ModelChoice?) = value?.takeIf { it == choice }
            override fun label(value: ModelChoice) = "selected"
            override fun globalLabel() = "global"
            override fun isGroup(value: ModelChoice) = false
        }
        var received: ModelChoice? = null
        var sidecarExistedDuringBrain = false
        val h = harness(null, store = store, mainModels = catalog, brains = { override ->
            received = override
            sidecarExistedDuringBrain = tmp.root.walkTopDown().any { it.name.endsWith(".settings.json") }
            ScriptBrain({ _, ctx -> ctx.say("Okay.") })
        })
        h.vm.chooseMainModel(choice)

        assertTrue(h.vm.send("Use selected model", ok))
        runCurrent()

        val id = h.vm.ui.value.conversationId!!
        assertEquals(choice, received)
        assertFalse(sidecarExistedDuringBrain)
        assertEquals(choice, store.settings(id).main)
    }

    @Test fun conversationChoiceSatisfiesOnlyTheNoModelGate() = runTest {
        val choice = ModelChoice.Model("cfg-selected")
        var received: ModelChoice? = null
        val h = harness(null, mainModels = catalog(choice), brains = { override ->
            received = override
            ScriptBrain({ _, ctx -> ctx.say("Okay.") })
        })
        h.vm.chooseMainModel(choice)
        val noGlobalMain = Prerequisites.check(ready, hasMainModel = false)

        val sent = h.vm.send("Using this dialogue model", noGlobalMain)
        runCurrent()

        assertEquals(choice, received)
        assertTrue(sent)
        assertTrue(h.vm.ui.value.blocked.orEmpty().isEmpty())
    }

    @Test fun invalidConversationChoiceKeepsTheNoModelGate() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val valid = ModelChoice.Model("cfg-selected")
        assertTrue(store.setSettings("c", ConversationSettings(ModelChoice.Model("cfg-missing"))))
        var brainCalled = false
        val h = harness(null, store = store, mainModels = catalog(valid), brains = {
            brainCalled = true
            ScriptBrain({ _, _ -> })
        })
        h.vm.openConversation("c")
        h.vm.input("No invalid model used")
        val noGlobalMain = Prerequisites.check(ready, hasMainModel = false)

        assertFalse(h.vm.send(h.vm.ui.value.input, noGlobalMain))

        assertFalse(brainCalled)
        assertEquals(listOf<Problem>(Problem.NoModel), h.vm.ui.value.blocked)
        assertEquals("No invalid model used", h.vm.ui.value.input)
    }

    @Test fun immediateSharedDraftKeepsPendingChoiceForActualSend() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        var received: ModelChoice? = null
        val h = harness(null, store = store, mainModels = catalog(choice),
            sharedDrafts = SharedDraftStore(tmp.newFolder()), brains = { override ->
                received = override
                ScriptBrain({ _, ctx -> ctx.say("Okay.") })
            })
        h.vm.chooseMainModel(choice)

        assertTrue(h.vm.openSharedDraft(SharedDraft("", "Shared Text"), inCurrentConversation = true))
        val sent = h.vm.send("Shared Text", ok)
        runCurrent()

        assertEquals(choice, received)
        assertTrue(sent)
        assertEquals(choice, h.vm.ui.value.mainModel.override)
        assertEquals(choice, store.settings(h.vm.ui.value.conversationId!!).main)
    }

    @Test fun confirmedSharedDraftReplacementKeepsPendingChoiceForActualSend() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        var received: ModelChoice? = null
        val h = harness(null, store = store, mainModels = catalog(choice),
            sharedDrafts = SharedDraftStore(tmp.newFolder()), brains = { override ->
                received = override
                ScriptBrain({ _, ctx -> ctx.say("Okay.") })
            })
        h.vm.chooseMainModel(choice)
        assertTrue(h.vm.openSharedDraft(SharedDraft("", "Original share"), inCurrentConversation = true))

        assertTrue(h.vm.openSharedDraft(SharedDraft("", "Confirm share of replacement"), inCurrentConversation = true))
        assertEquals("Confirm share of replacement", h.vm.ui.value.pendingSharedDraft?.text)
        assertTrue(h.vm.confirmPendingSharedDraft())
        val sent = h.vm.send("Confirm share of replacement", ok)
        runCurrent()

        assertEquals(choice, received)
        assertTrue(sent)
        assertEquals(choice, h.vm.ui.value.mainModel.override)
        assertEquals(choice, store.settings(h.vm.ui.value.conversationId!!).main)
    }

    @Test fun rejectedFirstDeskSendRetriesWithTheSamePendingChoice() = runTest {
        val storeDir = tmp.newFolder()
        val store = ConversationStore(storeDir)
        val choice = ModelChoice.Model("cfg-selected")
        val received = mutableListOf<ModelChoice?>()
        val h = harness(null, store = store, mainModels = catalog(choice), brains = { override ->
            received += override
            if (received.size == 1) null else ScriptBrain({ _, ctx -> ctx.say("Okay.") })
        })
        h.vm.chooseMainModel(choice)

        assertFalse(h.vm.send("The first time you're gonna be rejected", ok))
        assertNull(h.vm.ui.value.conversationId)
        assertFalse(storeDir.listFiles().orEmpty().any { it.name.endsWith(".settings.json") })
        val retried = h.vm.send("Try again", ok)
        runCurrent()

        assertTrue(retried)
        assertEquals(listOf<ModelChoice?>(choice, choice), received)
        assertEquals(choice, store.settings(h.vm.ui.value.conversationId!!).main)
    }

    @Test fun firstDeskTitleReadsTheAcceptedPendingMainChoice() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        val catalog = object : MainModelCatalog {
            override val changes = MutableSharedFlow<Unit>()
            override fun options() = listOf(MainModelOption(choice, "selected"))
            override fun usable(value: ModelChoice?) = value?.takeIf { it == choice }
            override fun label(value: ModelChoice) = "selected"
            override fun globalLabel() = "global"
            override fun isGroup(value: ModelChoice) = false
        }
        val titled = mutableListOf<ModelChoice?>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("Okay.") })
        val h = harness(brain, store = store, title = { id, _ -> titled += store.settings(id).main },
            io = Dispatchers.Unconfined, mainModels = catalog)
        h.vm.chooseMainModel(choice)

        assertTrue(h.vm.send("Help me find out what's going on", ok))
        runCurrent()

        val id = h.vm.ui.value.conversationId!!
        assertEquals(listOf<ModelChoice?>(choice), titled)
        assertEquals(choice, store.settings(id).main)
    }

    @Test fun firstDeskAttachmentTitleReadsTheAcceptedPendingMainChoice() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        val catalog = object : MainModelCatalog {
            override val changes = MutableSharedFlow<Unit>()
            override fun options() = listOf(MainModelOption(choice, "selected"))
            override fun usable(value: ModelChoice?) = value?.takeIf { it == choice }
            override fun label(value: ModelChoice) = "selected"
            override fun globalLabel() = "global"
            override fun isGroup(value: ModelChoice) = false
        }
        val titled = mutableListOf<ModelChoice?>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("Okay.") })
        val h = harness(brain, store = store, title = { id, _ -> titled += store.settings(id).main },
            io = Dispatchers.Unconfined, mainModels = catalog)
        h.vm.chooseMainModel(choice)
        val id = h.vm.claimConversation()

        h.vm.desking!!.line(id).sendFiles("Look at the attachment", "Look at the attachment", emptyList(), "Annex")
        runCurrent()

        assertEquals(listOf<ModelChoice?>(choice), titled)
        assertEquals(choice, store.settings(id).main)
    }

    // Edit and re-dispatch and input boxes with the same distribution: original words are assigned to background tasks with files when accompanied by attachments in the workspace (document copied into sub-sessions), without handing over to the front desk model
    @Test fun resendingAnEditedMessageWithAttachmentsDispatchesTheFilesLikeANormalSend() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("Okay.") })
        val inbox = "/workspace/inbox/ Contract.pdf"
        val copies = mutableListOf<Triple<String, String, List<String>>>()
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> {
                copies += Triple(sourceId, targetId, paths)
                return paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
            }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>): List<RetryAttachmentResult> =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
        }
        val store = ConversationStore(tmp.newFolder())
        val original = ChatReduce.withAttachments("Look at the contract", listOf(inbox to 12L))
        store.append("c", Turn(original, "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        val h = harness(brain, store = store, branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()
        h.vm.input("If it's not in the draft,")

        assertTrue(h.vm.startEditMessage(0))
        assertEquals("Look at the contract", h.vm.ui.value.input)
        h.vm.input("Find out what payment terms are for this contract")
        assertTrue(h.vm.saveEditAndResend(ok))
        runCurrent()

        // Copying a new task sub-session, handing it to the backstage with a modified file line; the front office model did not return this sentence
        assertEquals(listOf(Triple("c", "child-1", listOf(inbox))), copies)
        val words = h.port.dispatched.single()
        assertTrue(words, words.startsWith("Find out what payment terms are for this contract") && inbox in words)
        assertTrue(brain.replies.isEmpty())
        // The bubbles are also accompanied by attachments, the previous version is kept and the reissue is not marked "edited unreleased"; the input box returns to the pre-edited draft
        val row = h.vm.ui.value.exchanges.single()
        assertTrue(inbox in row.goal)
        assertEquals(listOf("child-1"), row.deskTasks)
        assertEquals(listOf(original), row.editHistory)
        assertFalse(row.edited)
        assertEquals("If it's not in the draft,", h.vm.ui.value.input)
        val saved = h.store.turns("c").single()
        assertTrue(inbox in saved.userText)
        assertEquals(listOf(original), saved.editHistory)
        assertFalse(saved.edited)
    }

    // Remove the tag for small application page values as the text box sent; save only the time label "ed" and mark the lower bubble "re-off" after removing and re-selecting the previous version
    @Test fun editedWordsDropPageValueMarksAndResendClearsTheEditedMark() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("Okay.") })
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("Check the weather", "Clear.", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        val h = harness(brain, store = store)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("Check the weather on ${PageValues.OPEN} in Beijing")
        assertTrue(h.vm.saveEditOnly())
        val saved = h.vm.ui.value.exchanges.single()
        assertEquals("- The weather in Beijing", saved.goal)
        assertTrue(saved.edited)
        assertEquals("- The weather in Beijing", h.store.turns("c").single().userText)

        assertTrue(h.vm.resendEditedTurn(0, ok))
        runCurrent()
        assertEquals(listOf("- The weather in Beijing"), brain.replies)
        val row = h.vm.ui.value.exchanges.single()
        assertFalse(row.edited)
        assertEquals(listOf("Check the weather"), row.editHistory)
        assertFalse(h.store.turns("c").single().edited)
    }

    // Edited and reissued: original tape attachments are no longer in the working area, no assignments, this and subsequent rounds are still in place, no back-office models, no editing status, no-name files
    @Test fun resendingAnEditedMessageWhoseAttachmentIsGoneKeepsTheLaterTurns() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("Okay.") })
        val inbox = "/workspace/inbox/ Contract.pdf"
        val original = ChatReduce.withAttachments("Look at the contract", listOf(inbox to 12L))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.MISSING) }
        }
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn(original, "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        store.append("c", Turn("Later", "Okay.", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "2", atMs = 2L))
        val h = harness(brain, store = store, branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("Find out what payment terms are")
        assertTrue(h.vm.saveEditAndResend(ok))
        runCurrent()

        // The archive and interface were both the same two rounds; no sub-missions and no backstage model were returned
        assertEquals(listOf(original, "Later"), h.store.turns("c").map { it.userText })
        assertEquals(listOf(original, "Later"), h.vm.ui.value.exchanges.map { it.goal })
        assertTrue(h.port.dispatched.isEmpty())
        assertTrue(brain.replies.isEmpty())
        // Still in editing state, enter files whose names cannot be added to the top of the box
        assertEquals(0, h.vm.ui.value.editing?.turnIndex)
        assertEquals("Find out what payment terms are", h.vm.ui.value.input)
        assertEquals(listOf("Contract pdf"), h.vm.ui.value.rejectedAttachments.map { it.name })
    }

    // Only save it and "re-release" from the bubble point is the same entrance: the attachments are not also unspat, the changed words are kept and the rotations are left behind
    @Test fun resendingFromTheBubbleWhoseAttachmentIsGoneKeepsTheSavedEdit() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("Okay.") })
        val inbox = "/workspace/inbox/ Contract.pdf"
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.MISSING) }
        }
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn(ChatReduce.withAttachments("Look at the contract", listOf(inbox to 12L)), "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        store.append("c", Turn("Later", "Okay.", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "2", atMs = 2L))
        val h = harness(brain, store = store, branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("Find out what payment terms are")
        assertTrue(h.vm.saveEditOnly())
        assertTrue(h.vm.resendEditedTurn(0, ok))
        runCurrent()

        val edited = ChatReduce.withAttachments("Find out what payment terms are", listOf(inbox to 12L))
        assertEquals(listOf(edited, "Later"), h.store.turns("c").map { it.userText })
        assertEquals(listOf(edited, "Later"), h.vm.ui.value.exchanges.map { it.goal })
        assertTrue(h.port.dispatched.isEmpty())
        assertTrue(brain.replies.isEmpty())
        assertEquals(listOf("Contract pdf"), h.vm.ui.value.rejectedAttachments.map { it.name })
    }

    // There is already an attachment in the pre-editing box: the pre-editing word and attachment is put back as it is after the successful reissuing of the round with the attachment
    @Test fun resendingAnEditedMessageKeepsTheAttachmentTypedBeforeTheEdit() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("Okay.") })
        val inbox = "/workspace/inbox/ Contract.pdf"
        val typed = "/workspace/inbox/Draft.txt"
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
        }
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn(ChatReduce.withAttachments("Look at the contract", listOf(inbox to 12L)), "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        val h = harness(brain, store = store, branchWorkspace = workspace,
            importAttachments = { _, _ -> ImportResult(listOf(typed to 3L), emptyList()) })
        h.vm.openConversation("c")
        runCurrent()
        h.vm.attach(listOf("content://x/ Draft. txt"))
        runCurrent()
        val typedAttachments = h.vm.ui.value.attachments
        assertEquals(1, typedAttachments.size)
        h.vm.input("If it's not in the draft,")

        assertTrue(h.vm.startEditMessage(0))
        assertTrue(h.vm.ui.value.attachments.isEmpty())
        h.vm.input("Find out what payment terms are for this contract")
        assertTrue(h.vm.saveEditAndResend(ok))
        runCurrent()

        assertEquals(1, h.port.dispatched.size)
        assertEquals("If it's not in the draft,", h.vm.ui.value.input)
        assertEquals(typedAttachments, h.vm.ui.value.attachments)
        assertNull(h.vm.ui.value.editing)
    }

    // The front desk took a paragraph (no): the whole sentence was given to the backstage or the user, not that one
    @Test fun aFragmentReachesTheBackendAsTheWholeMessage() = runTest {
        val brain = ScriptBrain({ _, ctx ->
            ctx.callTool(DeskTools.DISPATCH, dispatch("Remove those photos", "Look at the pictures"))
            ctx.say("Okay.")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("Don't delete those photos. Let's see how many of them are", ok))
        runCurrent()
        assertEquals(listOf("Don't delete those photos. Let's see how many of them are"), h.port.dispatched)
        assertFalse(h.port.dispatched.contains("Remove those photos"))
    }

    // The reporting cycle was not a user's mouth: the front desk could not answer, fill out, send a list or cancel a user's statement, but only speak to him
    @Test fun aReportTurnCannotActOnEarlierWords() = runTest {
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain(
            { text, ctx ->
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "Open Application"))
                ctx.say("Okay.")
            },
            { _, ctx ->
                results += ctx.callTool(DeskTools.ANSWER, buildJsonObject { put("task_id", "child-1"); put("words", "Calculator") })
                results += ctx.callTool(DeskTools.ADD, buildJsonObject { put("task_id", "child-1"); put("words", "The clock is fine") })
                results += ctx.callTool(DeskTools.DISPATCH, dispatch("Turn on the calculator or the clock", "One more"))
                results += ctx.callTool(DeskTools.CANCEL, buildJsonObject { put("task_id", "child-1"); put("words", "Open Calculator") })
                ctx.say("It asked you which one you opened.")
            },
        )
        val h = harness(brain)
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("Turn on the calculator or the clock", ok))
        runCurrent()
        // I'm not gonna do it
        h.port.states.getValue("child-1").value = TaskState.Failed("I don't know which one to open", com.wangzan101.ultronpro.core.agent.FailKind.GaveUp)
        runCurrent()
        assertEquals(1, brain.notices.size)
        assertEquals(List(4) { "rejected" }, results.map { it!!["status"].toString().trim('"') })
        assertTrue(h.port.answered.isEmpty())
        assertTrue(h.port.cancelled.isEmpty())
        assertEquals(listOf("Turn on the calculator or the clock"), h.port.dispatched)
    }

    // Cancel the user-only round: "Don't book." This round is about something else. The front desk can't stop the job
    @Test fun cancelNeedsWhatTheUserJustSaid() = runTest {
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain({ text, ctx ->
            when (text) {
                "Delivery fee" -> ctx.callTool(DeskTools.DISPATCH, dispatch(text, "Delivery fee"))
                else -> results += ctx.callTool(DeskTools.CANCEL, buildJsonObject { put("task_id", "child-1"); put("words", "Stop ordering") })
            }
            ctx.say("Okay.")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("I need to book tomorrow's ration", ok))
        assertTrue(h.vm.send("Stop ordering", ok))
        assertTrue(h.vm.send("How's the weather tomorrow?", ok))
        runCurrent()
        assertEquals(listOf("ok", "rejected"), results.map { it!!["status"].toString().trim('"') })
        assertEquals(listOf("child-1"), h.port.cancelled)
    }

    @Test fun deletingConversationDiscardsStreamingAndQueuedReplies() = runTest {
        for (bulk in listOf(false, true)) {
            val gate = CompletableDeferred<Unit>()
            val requests = mutableListOf<String>()
            val model = object : StreamingChatModel {
                override val name = "desk-model"
                override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false)
                override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("Unexpected follow-through check")
                override suspend fun completeStreaming(
                    system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
                ): ModelReply {
                    if (messages.last().role == Role.Tool) return ModelReply(emptyList(), StopReason.EndTurn, null)
                    val text = messages.last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                    requests += text
                    if (text == "first") {
                        onText("partial")
                        gate.await()
                        return ModelReply(emptyList(), StopReason.EndTurn, null)
                    }
                    val args = dispatch(text, "queued task").toString()
                    return ModelReply(listOf(Part.ToolCall("queued-call", DeskTools.DISPATCH, args)), StopReason.ToolUse, null)
                }
            }
            val specs = DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec)
            val h = harness(null, brains = { LlmBrain(model, "You are ULTRON-PRO", specs) })
            h.store.append("other", Turn("prior", "ok", DeskTurn.STATUS))
            h.vm.newConversation()
            val id = requireNotNull(h.vm.ui.value.conversationId)
            if (bulk) {
                h.store.append(id, Turn("history A", "reply A", DeskTurn.STATUS))
                h.store.append("extra", Turn("also selected", "ok", DeskTurn.STATUS))
            }
            runCurrent()
            assertTrue(h.vm.send("first", ok))
            runCurrent()
            assertEquals("partial", h.vm.ui.value.exchanges.last().deskReply)
            assertTrue(h.vm.send("queued", ok))
            assertEquals(listOf("first"), requests)

            h.openDrawerConversation("other")
            if (bulk) {
                val selected = drawerSelectableIds(h.drawer(), emptyList(), archivedView = false).intersect(setOf("extra", id))
                assertEquals(setOf("extra", id), selected)
                h.vm.deleteConversations(selected)
            } else {
                val row = h.drawer().running.single { it.id == id }
                h.vm.deleteConversation(requireNotNull(row.id))
            }
            h.vm.openConversation(id)
            assertEquals("other", h.vm.ui.value.conversationId)
            assertEquals(listOf("prior"), h.vm.ui.value.exchanges.map { it.goal })
            assertTrue(h.drawer().running.isEmpty())
            runCurrent()
            gate.complete(Unit)
            runCurrent()

            assertEquals("Model requests and task dispatches after deleting A",
                listOf("first") to emptyList<String>(), requests to h.port.dispatched)
            assertTrue(h.store.turns(id).isEmpty())
            assertTrue(h.vm.pendingReplyTitles.value.isEmpty())
            assertTrue(h.drawer().running.isEmpty())
            assertEquals("other", h.drawer().recent.single().id)
        }
    }

    @Test fun lateReplyDoesNotMixWithNewHistoryAndSwitchingAwayStillSaves() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ text, ctx ->
            if (text == "old") {
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "started task"))
                withContext(NonCancellable) { gate.await() }
            }
            ctx.say("done:$text")
        })
        val h = harness(brain)
        h.store.append("c", Turn("prior", "ok", DeskTurn.STATUS))
        h.store.append("other", Turn("prior B", "ok", DeskTurn.STATUS))
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("old", ok))
        runCurrent()
        assertEquals(listOf("old"), h.port.dispatched)
        h.openDrawerConversation("other")
        h.vm.deleteConversation("c")
        runCurrent()
        assertTrue(h.vm.send("B", ok))

        // The timed task is re-numbered and the user continues with the line.
        h.store.append("c", Turn("scheduled", "ok", "succeeded"), runEpoch = h.store.epoch("c"))
        runCurrent()
        h.vm.openConversation("c")
        assertEquals(listOf("scheduled"), h.vm.ui.value.exchanges.map { it.goal })
        assertTrue(h.vm.send("new", ok))
        h.openDrawerConversation("other")
        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf("old", "B", "new"), brain.replies)
        assertEquals(listOf("prior B", "B"), h.store.turns("other").map { it.userText })
        assertEquals(listOf("old"), h.port.dispatched)
        assertTrue(h.port.cancelled.isEmpty())
        assertEquals(listOf("scheduled", "new"), h.store.turns("c").map { it.userText })
        h.vm.openConversation("c")
        assertEquals(listOf("scheduled", "new"), h.vm.ui.value.exchanges.map { it.goal })
    }

    @Test fun stoppingQueuedRepliesKeepsSentMessagesInOrder() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("partial"); gate.await() })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("first", ok))
        runCurrent()
        listOf("second", "third", "fourth").forEach { assertTrue(h.vm.send(it, ok)) }
        runCurrent()

        h.vm.stopAll()
        runCurrent()

        val expected = listOf("first", "second", "third", "fourth")
        assertEquals(expected, h.store.turns("c").map { it.userText })
        assertEquals(listOf("partial", "", "", ""), h.store.turns("c").map { it.outcome })
        assertEquals(listOf("first"), brain.replies)
        assertTrue(h.vm.ui.value.exchanges.all { it.status is ExchangeStatus.Done })
        h.vm.openConversation("other")
        runCurrent()
        h.vm.openConversation("c")
        runCurrent()
        assertEquals(expected, h.vm.ui.value.exchanges.map { it.goal })
    }

    @Test fun stoppingImmediatelyStillSavesEverySentMessage() = runTest {
        val brain = ScriptBrain({ _, _ -> error("A stopped reply must not reach the model") })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        listOf("first", "second", "third").forEach { assertTrue(h.vm.send(it, ok)) }
        h.vm.stopAll()
        runCurrent()

        assertEquals(listOf("first", "second", "third"), h.store.turns("c").map { it.userText })
        assertTrue(brain.replies.isEmpty())
        assertTrue(h.vm.ui.value.exchanges.all { it.status is ExchangeStatus.Done })
    }

    @Test fun stoppingAnAnswerSavesItsPartialReplyAndTaskExactlyOnce() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ text, ctx ->
            ctx.callTool(DeskTools.DISPATCH, dispatch(text, "task"))
            ctx.say("partial")
            gate.await()
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("work", ok))
        runCurrent()
        h.vm.stopAll()
        runCurrent()

        val saved = h.store.turns("c").single()
        assertEquals("work", saved.userText)
        assertEquals("partial", saved.outcome)
        assertEquals(listOf("child-1"), saved.deskTasks)
        assertEquals(h.vm.ui.value.exchanges.single().runId, saved.runId)
    }

    // The mission entrance should also return to the initiation dialogue when the first round of the father dialogue is not yet set.
    @Test fun openingAChildConversationOpensItsParent() = runTest {
        val h = harness(ScriptBrain({ _, _ -> }))
        h.store.setDeskParent("child-9", "c")
        h.vm.openConversation("child-9")
        runCurrent()
        assertEquals("c", h.vm.ui.value.conversationId)
    }

    private fun completedDeskTask(store: ConversationStore) {
        store.setDeskParent("child", "parent")
        store.append("parent", Turn("Check the car number", "I'll have to check the backstage", DeskTurn.STATUS, deskTasks = listOf("child")))
        store.append("child", Turn("Check it out", "The first shift leaves at 7:00", "succeeded"))
    }

    private fun deleter(store: ConversationStore) = ConversationDeleter(
        store, MutableStateFlow(emptyList()), cancelTasks = {}, schedulesOf = { emptyList() },
        deleteWorkspace = {}, io = EmptyCoroutineContext,
    )

    private suspend fun deleteParent(store: ConversationStore) {
        val deleter = deleter(store)
        assertEquals(1, deleter.impact("parent").keptChildren)
        deleter.delete("parent")
        assertEquals("parent", store.deskParent("child"))
    }

    @Test fun retainedChildOpensItsSavedHistoryFromTheDrawer() = runTest {
        val h = harness(null)
        completedDeskTask(h.store)
        deleteParent(h.store)
        val row = h.store.list().single()
        assertEquals("child", row.id)
        assertEquals("The first shift leaves at 7:00", h.store.turns(row.id).single().outcome)

        h.vm.openConversation(row.id)

        assertEquals("child", h.vm.ui.value.conversationId)
        val exchange = h.vm.ui.value.exchanges.single()
        assertEquals("Check it out", exchange.goal)
        assertEquals("The first shift leaves at 7:00", (exchange.status as ExchangeStatus.Done).answer)
    }

    @Test fun retainedChildBodyHitOpensAtItsMessageAfterRestart() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        completedDeskTask(store)
        deleteParent(store)
        val h = harness(null, store = ConversationStore(dir))
        val hit = h.store.search.search("- We're leaving at 7:00", h.store.list(includeArchived = true)).hits.single()
        assertEquals("child", hit.id)
        assertFalse(hit.inTitle)
        assertEquals(ChatTarget.Status(0), hit.target)

        h.vm.openConversationAt(hit.id, requireNotNull(hit.target))

        assertEquals("child", h.vm.ui.value.conversationId)
        assertEquals("child", h.vm.jump.value?.conversationId)
        assertEquals(hit.target, h.vm.jump.value?.target)
        val exchange = h.vm.ui.value.exchanges.single()
        assertEquals("The first shift leaves at 7:00", (exchange.status as ExchangeStatus.Done).answer)
    }

    @Test fun completedChildStillNavigatesToItsSavedParentAfterRestart() = runTest {
        val dir = tmp.newFolder()
        completedDeskTask(ConversationStore(dir))
        val h = harness(null, store = ConversationStore(dir))
        assertEquals(listOf("parent"), h.store.list().map { it.id })

        h.vm.openConversation("child")

        assertEquals("parent", h.vm.ui.value.conversationId)
        assertEquals("Check the car number", h.vm.ui.value.exchanges.single().goal)
    }

    @Test fun deskReplyAndNoticeMeterTokensAndContextIntoConversation() = runTest {
        var stepCall = 0
        val model = object : StreamingChatModel {
            override val name = "desk-model"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
            override suspend fun completeStreaming(
                system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
            ): ModelReply = when (++stepCall) {
                1 -> ModelReply(
                    listOf(Part.ToolCall("call-1", DeskTools.DISPATCH, """"words": "Call me a ticket," "title": "Call me a ticket"""")),
                    StopReason.ToolUse, Usage(100, 12, 80, cacheReported = true),
                )
                2 -> {
                    onText("Okay, I'll get back to the booking.")
                    ModelReply(listOf(Part.Text("Okay, I'll get back to the booking.")), StopReason.EndTurn, Usage(120, 10, 100, cacheReported = true))
                }
                else -> {
                    onText("Not scheduled, lack of time.")
                    ModelReply(listOf(Part.Text("Not scheduled, lack of time.")), StopReason.EndTurn, Usage(80, 8, 20, cacheReported = true))
                }
            }
        }.metered(UsageSource("p1", "Provider", "desk-model", UsagePurpose.Main), UsageSink { _, _ -> })
        val specs = DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec)
        val h = harness(null, brains = { LlmBrain(model, "You are ULTRON-PRO", specs) })
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.send("Get me a ticket", ok))
        runCurrent()
        val afterReply = h.store.usageSnapshot("c")
        assertEquals(220L, afterReply.input)
        assertEquals(22L, afterReply.output)
        assertEquals(180L, afterReply.cached)
        assertEquals("desk-model", afterReply.latest?.model)
        assertEquals(2, afterReply.latest?.step)
        assertEquals(64_000, afterReply.latest?.window)
        assertTrue(afterReply.latest!!.instructions > 0)
        assertTrue(afterReply.latest!!.dialogue > 0)
        assertTrue(afterReply.latest!!.toolsAndMedia > 0)

        h.port.states.getValue("child-1").value = TaskState.Failed("Missing time", com.wangzan101.ultronpro.core.agent.FailKind.GaveUp)
        runCurrent()
        val afterNotice = h.store.usageSnapshot("c")
        assertEquals(300L, afterNotice.input)
        assertEquals(30L, afterNotice.output)
        assertEquals(200L, afterNotice.cached)
        assertEquals(200.0 / 300.0, afterNotice.cacheRate!!, 0.0001)
        assertEquals(1, afterNotice.latest?.step)
        assertTrue(afterNotice.latest!!.runtime > 0)
    }
}
