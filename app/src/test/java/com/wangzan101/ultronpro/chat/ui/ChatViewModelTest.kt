package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.task.TaskGate

import com.wangzan101.ultronpro.cap.sandbox.AttachmentFailure
import com.wangzan101.ultronpro.cap.sandbox.AttachmentFailureReason
import com.wangzan101.ultronpro.cap.sandbox.AttachmentLimits
import com.wangzan101.ultronpro.cap.sandbox.Attachments
import com.wangzan101.ultronpro.cap.sandbox.ImportResult
import com.wangzan101.ultronpro.cap.sandbox.JVM_GATE
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.chat.BranchCopyResult
import com.wangzan101.ultronpro.chat.BranchOrigin
import com.wangzan101.ultronpro.chat.BranchWorkspace
import com.wangzan101.ultronpro.chat.RetryAttachmentResult
import com.wangzan101.ultronpro.chat.RetryAttachmentStatus
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.CurrentChat
import com.wangzan101.ultronpro.chat.DeleteBatch
import com.wangzan101.ultronpro.chat.KeptFiles
import com.wangzan101.ultronpro.chat.SharedDraft
import com.wangzan101.ultronpro.chat.SharedDraftAttachment
import com.wangzan101.ultronpro.chat.SharedDraftStore
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.GateReason
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.remote.RemoteTaskService
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.settings.AccessibilityState
import com.wangzan101.ultronpro.settings.ModelChoice
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.Problem
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.settings.SystemStatus
import com.wangzan101.ultronpro.takeover.Takeover
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState
import com.wangzan101.ultronpro.task.QueuedFollowUp
import com.wangzan101.ultronpro.task.QueuedSource
import com.wangzan101.ultronpro.chat.ui.PipPhysics.Corner
import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.core.screen.user.UserScreenMessage
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.wangzan101.ultronpro.files.ui.LibraryAttachmentResult
import com.wangzan101.ultronpro.files.ui.LibraryFileHandle
import com.wangzan101.ultronpro.files.ui.LibraryStaged
import com.wangzan101.ultronpro.settings.ui.models.Page
import com.wangzan101.ultronpro.settings.ui.models.refresh

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    @get:Rule val texts = ChineseTexts()

    @get:Rule val tmp = TemporaryFolder()

    @Test fun readAloudReportsFailureAndAllowsRetry() = runTest {
        val errors = mutableListOf<String>()
        var attempts = 0
        val media = com.wangzan101.ultronpro.media.ChatMedia(com.wangzan101.ultronpro.UltronProApp())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            speakText = { text -> media.speak(text) { if (++attempts == 1) throw java.io.IOException("offline") } },
            voiceFailed = errors::add, shownTask = shown, activeConversations = active)
        vm.speak("Hello")
        runCurrent()
        assertEquals(1, errors.size)
        assertTrue(errors.single().contains("offline"))
        vm.speak("Try again")
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(1, errors.size)
    }

    @Test fun workspaceAudioReportsPlaybackFailureButNotCancellation() = runTest {
        val errors = mutableListOf<String>()
        var attempts = 0
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            playAudio = { _, _ ->
                if (++attempts == 1) throw java.io.IOException("cannot play audio")
                throw kotlinx.coroutines.CancellationException("stopped")
            },
            voiceFailed = errors::add, shownTask = shown, activeConversations = active)
        repeat(2) {
            vm.playAudio("/workspace/out/audio/line.wav", "child")
            runCurrent()
        }
        assertEquals(2, attempts)
        assertTrue(errors.single().contains("cannot play audio"))
    }

    @Test fun readAloudCancellationDoesNotBecomeAPlaybackError() = runTest {
        val errors = mutableListOf<String>()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            speakText = { throw kotlinx.coroutines.CancellationException("stopped") },
            voiceFailed = errors::add, shownTask = shown, activeConversations = active)
        vm.speak("Hello")
        runCurrent()
        assertTrue(errors.isEmpty())
    }

    @Test fun readingStateFollowsVoicePlaybackLifecycle() = runTest {
        val playback = MutableStateFlow<com.wangzan101.ultronpro.voice.VoicePlayback>(
            com.wangzan101.ultronpro.voice.VoicePlayback.Idle,
        )
        var stops = 0
        val vm = ChatViewModel(
            backgroundScope,
            state,
            stage,
            actions,
            ConversationStore(tmp.newFolder()),
            voiceReady = MutableStateFlow(true),
            voicePlayback = playback,
            stopVoice = {
                stops++
                playback.value = com.wangzan101.ultronpro.voice.VoicePlayback.Idle
            },
            shownTask = shown,
            activeConversations = active,
        )
        assertTrue(vm.canSpeak.value)
        assertFalse(vm.reading.value)

        playback.value = com.wangzan101.ultronpro.voice.VoicePlayback.Loading
        runCurrent()
        assertTrue(vm.reading.value)

        playback.value = com.wangzan101.ultronpro.voice.VoicePlayback.Playing
        runCurrent()
        assertTrue(vm.reading.value)

        vm.stopSpeaking()
        runCurrent()
        assertEquals(1, stops)
        assertFalse(vm.reading.value)

        playback.value = com.wangzan101.ultronpro.voice.VoicePlayback.Playing
        runCurrent()
        assertTrue(vm.reading.value)
        playback.value = com.wangzan101.ultronpro.voice.VoicePlayback.Error("failed")
        runCurrent()
        assertFalse(vm.reading.value)
    }

    private val state = MutableStateFlow<TaskState>(TaskState.Idle)
    private val stage = MutableStateFlow(Takeover.Stage.None)
    private val calls = mutableListOf<String>()
    private val acts = MutableStateFlow<List<RunEvent.Activity>>(emptyList())
    private val steerFlow = MutableStateFlow<List<SteerNote>>(emptyList())
    private val followUpFlow = MutableStateFlow<List<QueuedFollowUp>>(emptyList())
    private val steerIds = mutableListOf<String>()
    private var canWithdraw = true
    private var queueSaveSucceeds = true
    private val queueStartIfIdle = mutableListOf<Boolean>()
    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) { calls += "start:$goal"; startedIn = conversationId }
        override fun steer(conversationId: String, messageId: String, text: String) { calls += "steer:$text"; steerIds += messageId }
        override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean): Boolean {
            calls += "queue:$text"; steerIds += messageId; queueStartIfIdle += startIfIdle
            if (!queueSaveSucceeds) return false
            followUpFlow.value = followUpFlow.value + QueuedFollowUp(messageId, conversationId, text)
            return true
        }
        override fun cancelFollowUp(conversationId: String, messageId: String): Boolean {
            calls += "cancelQueued:$messageId"
            followUpFlow.value = followUpFlow.value.filterNot { it.id == messageId }
            return true
        }
        override fun drainFollowUps(conversationId: String) { calls += "drain:$conversationId" }
        override fun withdrawSteer(conversationId: String, messageId: String): Boolean {
            calls += "withdraw:$messageId"
            return canWithdraw
        }
        override fun takeOverIn(conversationId: String) { calls += "takeOver" }
        override fun handBackIn(conversationId: String) { calls += "handBack" }
        override fun finishedMyselfIn(conversationId: String) { calls += "finishedMyself" }
        override fun skipIn(conversationId: String) { calls += "skip" }
        override fun show(conversationId: String) { calls += "show:$conversationId" }
        override fun cancelIn(conversationId: String) { calls += "cancel@$conversationId" }
        override fun resumeIn(conversationId: String) { calls += "resume@$conversationId" }
        override fun answerIn(conversationId: String, text: String) { calls += "answer@$conversationId:$text" }
        override fun approveIn(conversationId: String, key: Int) { calls += "approve@$conversationId:$key" }
        override fun declineIn(conversationId: String, key: Int) { calls += "decline@$conversationId:$key" }
        override fun togglePipSoundIn(conversationId: String) { calls += "toggle-sound@$conversationId" }
    }

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)
    private val ok = Prerequisites.check(ready, hasMainModel = true)

    private fun TestScope.vm(store: ConversationStore = ConversationStore(tmp.newFolder())) =
        ChatViewModel(backgroundScope, state, stage, actions, store, appLabel = { if (it == "com.chat") "Chat" else it },
            activities = acts, steers = steerFlow, followUps = followUpFlow, io = testIo(), shownTask = shown, activeConversations = active).also { runCurrent() }

    /** Read the conversation in the background after saving the changes: in the test, let it follow the test scheduler, and then runCurrent will finish reading. */
    private fun TestScope.testIo() = UnconfinedTestDispatcher(testScheduler)

    /** Same as [vm], but can specify whether the screen is open or not. */
    private fun TestScope.vmWithScreen(open: MutableStateFlow<Boolean>) =
        ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            appLabel = { if (it == "com.chat") "Chat" else it }, activities = acts, steers = steerFlow,
            screenOpen = open, followUps = followUpFlow, shownTask = shown, activeConversations = active).also { runCurrent() }

    /** The dialog where the most recent task started here is; the status of [emit] counts as it. */
    private var startedIn: String? = null

    /**
     * The service reports a status: like the service, it carries the conversation where the task is located (the one recently started here; if there is no one, it means the one the service is displaying, and if there is no one, it means the one elsewhere),
     * Register into the task list while running and remove it when finished.
     */
    private fun TestScope.emit(s: TaskState) {
        val id = startedIn ?: shown.value?.first ?: "elsewhere"
        val running = s !is TaskState.Succeeded && s !is TaskState.Failed && s != TaskState.Cancelled && s != TaskState.Idle
        if (running && id !in active.value) active.value = active.value + id
        state.value = s
        shown.value = id to s
        if (!running) active.value = active.value - id
        runCurrent()
    }

    /** There is one more thing actually done in the running event. */
    private fun TestScope.did(step: Int, kind: String, tool: String, target: String?, effect: String = "completed", title: String? = null, failed: Boolean = false) {
        acts.value = acts.value + RunEvent.Activity(0, step, kind, tool, target, effect, title = title, failed = failed)
        runCurrent()
    }

    // Reminds us that round (ULTRON-PRO directly entered the dialogue, did not run the task): there is no user bubble, no running record to see; two rounds are open twice the same day, each one being different
    @Test fun noticeTurnsHaveNoUserBubbleAndNoRunToOpen() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("talk", Turn("", "I picked 1 from the notice", "succeeded", runId = "notice:n1"))
        store.append("talk", Turn("Help me back", "Reply received", "succeeded", runId = "run-1"))
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), stage, actions, store, sandboxReady = MutableStateFlow(true), io = testIo(), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("talk")
        runCurrent()
        val (notice, reply) = vm.ui.value.exchanges
        assertEquals("", notice.goal)
        assertEquals("notice:n1", notice.runId)
        assertNull(notice.recordedRun)
        assertEquals("I picked 1 from the notice", (notice.status as ExchangeStatus.Done).answer)
        assertEquals("run-1", reply.recordedRun)
        // Lines on the page and drawings are right: at the top of the line, remind that the round is only for the line of answer, the normal round is for the original, the line of task, the line of answer, the line of answer
        assertEquals(1 + 1 + 3, chatItemCount(vm.ui.value.exchanges, kept = null, phoneSetupRow = null, hasBlocked = false))
        // When the conversation was open, a round of reminders was written: "Stand back, no move, no consolidation."
        store.append("talk", Turn("", "I picked 2 from the notice", "succeeded", runId = "notice:n2"))
        runCurrent()
        assertEquals(listOf("notice:n1", "run-1", "notice:n2"), vm.ui.value.exchanges.map { it.runId })
        assertEquals(listOf("I picked 1 from the notice", "Reply received", "I picked 2 from the notice"), vm.ui.value.exchanges.map { (it.status as ExchangeStatus.Done).answer })
    }


    @Test fun draftsStayWithTheirConversation() = runTest {
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), stage, actions,
            ConversationStore(tmp.newFolder()), sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.input("draft A")
        vm.quote(QuoteMessage.From.UltronPro, "answer A")
        vm.attach(listOf("content://files/a.pdf"))
        runCurrent()
        vm.openConversation("b")
        assertEquals("", vm.ui.value.input)
        assertTrue(vm.ui.value.attachments.isEmpty())
        assertNull(vm.ui.value.quote)
        assertTrue(vm.ui.value.attachEnabled)
        vm.input("draft B")
        vm.openConversation("a")
        assertEquals("draft A", vm.ui.value.input)
        assertEquals("answer A", vm.ui.value.quote?.items?.single()?.text)
        assertEquals(listOf("content://files/a.pdf"), vm.ui.value.attachments.map { it.uri })
        vm.openConversation("a")
        assertEquals("draft A", vm.ui.value.input)
        vm.openConversation("b")
        assertEquals("draft B", vm.ui.value.input)
    }

    /** Tick to finish the B: while A edits a message sent, to keep the draft of both sides, and neither cancels nor saves only the state of A as editor. */
    @Test fun switchingConversationsEndsThePreviousEditAndKeepsBothDrafts() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val a = store.newConversation()
        val b = store.newConversation()
        store.append(a, Turn("Problem A", "Answer A", "succeeded"))
        store.append(b, Turn("Problem B", "Answer B", "succeeded"))
        val vm = vm(store)
        vm.openConversation(a)
        vm.input("Draft A")
        vm.openConversation(b)
        vm.input("Draft B")
        vm.openConversation(a)
        runCurrent()
        assertEquals("Draft A", vm.ui.value.input)

        // Entering editor in A, changing the word in the edit box
        assertTrue(vm.startEditMessage(0))
        assertEquals(0, vm.ui.value.editing?.turnIndex)
        vm.input("Half")

        vm.openConversation(b)
        runCurrent()

        // Cut to the end of the B:A, B's own draft is still in place, and the old editor's strip is no longer on B
        assertEquals(b, vm.ui.value.conversationId)
        assertNull(vm.ui.value.editing)
        assertEquals("Draft B", vm.ui.value.input)
        // Only save the history of B without writing the history of B due to the old editing status of A
        assertFalse(vm.saveEditOnly())
        assertEquals(listOf("Problem B"), store.turns(b).map { it.userText })
        // Canceling does not integrate A's pre-edit drafts into B
        vm.cancelEditMessage()
        assertNull(vm.ui.value.editing)
        assertEquals("Draft B", vm.ui.value.input)

        // Cut back A: still retrieves pre-edit drafts, not text entered while editing
        vm.openConversation(a)
        runCurrent()
        assertEquals(a, vm.ui.value.conversationId)
        assertNull(vm.ui.value.editing)
        assertEquals("Draft A", vm.ui.value.input)
        assertEquals(listOf("Problem A"), store.turns(a).map { it.userText })
    }

    private fun TestScope.editingVm(vararg turns: Turn, store: ConversationStore = ConversationStore(tmp.newFolder())): ChatViewModel {
        val id = store.newConversation()
        turns.forEach { store.append(id, it) }
        val vm = vm(store)
        vm.openConversation(id)
        runCurrent()
        vm.input("stashed draft")
        assertTrue(vm.startEditMessage(0))
        return vm
    }

    @Test fun sendingDirectlyWhileEditingPreservesTheEditAndDraft() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = editingVm(Turn("original", "reply", "succeeded"), store = store)
        vm.input("edited text")
        val before = vm.ui.value
        val id = requireNotNull(before.conversationId)
        val turns = store.turns(id)
        assertEquals("stashed draft", before.editing?.stashedDraft?.input)

        assertFalse(vm.send(before.input, ok))

        assertEquals(before, vm.ui.value)
        assertEquals(turns, store.turns(id))
        assertTrue(calls.none { it.startsWith("start:") })
        vm.cancelEditMessage()
        assertEquals("stashed draft", vm.ui.value.input)
    }

    @Test fun submittingUnchangedTextClosesTheEditWithoutResending() = runTest {
        for (spoken in listOf(null, "text")) {
            val vm = editingVm(Turn("original text", "reply", "succeeded"))
            if (spoken != null) vm.input("original")
            vm.submitComposer(ok, spoken) { error("Unexpected edit confirmation") }

            assertNull(vm.ui.value.editing)
            assertEquals("stashed draft", vm.ui.value.input)
            assertEquals("original text", vm.ui.value.exchanges.single().goal)
            assertTrue(calls.none { it.startsWith("start:") })
        }
    }

    @Test fun submittingChangedTextWithAReplyOrLaterTurnRequiresConfirmation() = runTest {
        val histories = listOf(
            listOf(Turn("original", "reply", "succeeded")),
            listOf(Turn("original", "", "succeeded"), Turn("later", "reply", "succeeded")),
        )
        for (turns in histories) for (spoken in listOf(null, "change")) {
            val vm = editingVm(*turns.toTypedArray())
            val before = vm.ui.value
            if (spoken == null) vm.input("original change")
            var confirmations = 0
            vm.submitComposer(ok, spoken) { confirmations++ }

            assertEquals(1, confirmations)
            assertEquals(before.editing, vm.ui.value.editing)
            assertEquals(before.exchanges, vm.ui.value.exchanges)
            assertEquals("original change", vm.ui.value.input)
            assertTrue(calls.none { it.startsWith("start:") })
        }
    }

    @Test fun submittingChangedTextToTheLastUnansweredTurnReplacesIt() = runTest {
        for (spoken in listOf(null, "change")) {
            val vm = editingVm(Turn("original", "", "succeeded"))
            if (spoken == null) vm.input("original change")
            vm.submitComposer(ok, spoken) { error("Unexpected edit confirmation") }

            val replacement = vm.ui.value.exchanges.single()
            assertEquals("original change", replacement.goal)
            assertEquals(listOf("original"), replacement.editHistory)
            assertNull(vm.ui.value.editing)
            assertEquals("stashed draft", vm.ui.value.input)
        }
    }

    @Test fun blockedEditKeepsSubmittedTextWithoutRequestingConfirmation() = runTest {
        for (spoken in listOf(null, "change")) {
            val vm = editingVm(Turn("original", "reply", "succeeded"))
            val before = vm.ui.value
            active.value = listOf(requireNotNull(before.conversationId))
            if (spoken == null) vm.input("original change")
            vm.submitComposer(ok, spoken) { error("Unexpected edit confirmation") }

            assertEquals(before.editing, vm.ui.value.editing)
            assertEquals(before.exchanges, vm.ui.value.exchanges)
            assertEquals("original change", vm.ui.value.input)
            assertTrue(calls.none { it.startsWith("start:") })
        }
    }

    @Test fun unsentNewConversationCanBeReopenedAndDeleted() = runTest {
        val vm = vm()
        vm.input("\nnot sent yet")
        val first = vm.ui.value.conversationId!!
        vm.newConversation()
        vm.input("another draft")
        val second = vm.ui.value.conversationId!!
        runCurrent()
        assertEquals(setOf(first, second), vm.draftConversations.value.map { it.id }.toSet())
        assertEquals("not sent yet", vm.draftConversations.value.first { it.id == first }.title)
        vm.openConversation(first)
        assertEquals("\nnot sent yet", vm.ui.value.input)
        vm.deleteConversation(first)
        runCurrent()
        assertEquals(listOf(second), vm.draftConversations.value.map { it.id })
        vm.openConversation(second)
        assertEquals("another draft", vm.ui.value.input)
    }

    @Test fun openingAtAMessageKeepsTheTargetForTheChatPage() = runTest {
        val vm = vm()
        vm.openConversation("a")
        vm.openConversationAt("b", ChatTarget.Message(1, null))
        assertEquals("b", vm.ui.value.conversationId)
        assertEquals(ChatTarget.Message(1, null), vm.jump.value?.target)

        val first = vm.jump.value!!
        vm.consumeJump(first)
        assertNull(vm.jump.value)

        // Already rejumping in this conversation; serial makes chat pages look like new requests
        vm.openConversationAt("b", ChatTarget.Status(2))
        assertEquals("b", vm.ui.value.conversationId)
        assertEquals(ChatTarget.Status(2), vm.jump.value?.target)
        assertTrue(vm.jump.value!!.serial > first.serial)
    }

    @Test fun parallelRunningTasksKeepTheirDrafts() = runTest {
        val running = MutableStateFlow<TaskState>(TaskState.Running(1, "working"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            activeConversations = MutableStateFlow(listOf("a", "b")),
            runGoal = { "task $it" }, runState = { running }, sandboxReady = MutableStateFlow(true), shownTask = shown)
        runCurrent()
        vm.switchTo("a")
        vm.input("A next task")
        runCurrent()
        vm.switchTo("b")
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        assertEquals("", vm.ui.value.input)
        vm.input("B correction")
        vm.switchTo("a")
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        assertEquals("A next task", vm.ui.value.input)
        vm.switchTo("b")
        assertEquals("B correction", vm.ui.value.input)
        assertTrue(calls.none { it.startsWith("start:") || it.startsWith("steer:") || it.startsWith("queue:") })
    }

    @Test fun aPendingCallQuestionTakesTheNextMessageInItsConversation() = runTest {
        val answered = mutableListOf<Pair<String, String>>()
        var waiting = true
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            ownerAnswer = { id, text -> if (waiting && id == "a") { waiting = false; answered += id to text; true } else false },
            activities = acts, steers = steerFlow, followUps = followUpFlow, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation("a")
        vm.input("Sunday's fine")
        // The phone is waiting for the owner to answer: this is for the call, no mission, empty the frame
        assertTrue(vm.send(vm.ui.value.input, ok))
        assertEquals(listOf("a" to "Sunday's fine"), answered)
        assertTrue(calls.none { it.startsWith("start:") })
        assertEquals("", vm.ui.value.input)
        // I'm back: I'm on the next line
        assertTrue(vm.send("Order me an alarm clock", ok))
        assertTrue("start: ordered me an alarm clock" in calls)
    }

    @Test fun failedSendKeepsDraftAndSuccessfulSendOnlyClearsItsConversation() = runTest {
        val vm = vm()
        vm.openConversation("a")
        vm.input("draft A")
        vm.openConversation("b")
        vm.input("draft B")
        assertFalse(vm.send(vm.ui.value.input, Prerequisites.check(ready, hasMainModel = false)))
        assertEquals("draft B", vm.ui.value.input)
        assertTrue(vm.send(vm.ui.value.input, ok))
        assertEquals("", vm.ui.value.input)
        emit(TaskState.Succeeded("done"))
        vm.openConversation("a")
        assertEquals("draft A", vm.ui.value.input)
    }

    @Test fun unsentDraftsKeepTheirSidebarActionsAndStayAheadOfOldHistory() = runTest {
        val store = ConversationStore(tmp.newFolder())
        repeat(55) { store.append("old-$it", Turn("old $it", "done", "succeeded")) }
        val vm = vm(store)
        vm.input("unsent")
        val id = vm.ui.value.conversationId!!
        vm.renameConversation(id, "renamed draft")
        vm.setPinned(id, true)
        runCurrent()
        val all = vm.withDrafts(store.list())
        assertEquals(id, all.first().id)
        assertEquals("renamed draft", all.first().title)
        assertTrue(all.first().pinnedAt != null)
        val rows = drawerSections(all, CurrentConversation(id, false, "", ""), emptyList(), { null }, 1L)
        assertEquals(id, rows.pinned.single().id)
        assertEquals("", rows.pinned.single().time)
        vm.setPinned(id, false)
        assertEquals(id, vm.withDrafts(store.list()).first().id)
    }

    @Test fun delayedAttachmentDescriptionReturnsToItsOriginalDraftAndIgnoresDeletion() = runTest {
        var described = CompletableDeferred<List<PendingAttachment>>()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), describeAttachments = { described.await() }, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.attach(listOf("content://a.pdf"))
        vm.openConversation("b")
        vm.input("B")
        described.complete(listOf(PendingAttachment("content://a.pdf", "a.pdf", 1)))
        runCurrent()
        assertTrue(vm.ui.value.attachments.isEmpty())
        assertEquals("B", vm.ui.value.input)
        vm.openConversation("a")
        assertEquals("a.pdf", vm.ui.value.attachments.single().name)
        vm.attach(listOf("content://stale.pdf"), "b")
        runCurrent()
        assertEquals(1, vm.ui.value.attachments.size)
        described = CompletableDeferred()
        vm.attach(listOf("content://late.pdf"))
        runCurrent()
        vm.deleteConversation("a")
        described.complete(listOf(PendingAttachment("content://late.pdf", "late.pdf", 1)))
        runCurrent()
        assertTrue(vm.draftConversations.value.none { it.id == "a" })
        assertTrue(vm.ui.value.attachments.isEmpty())
        described = CompletableDeferred()
        vm.attach(listOf("content://late.pdf"))
        runCurrent()
        assertTrue(vm.send("already started", ok))
        described.complete(listOf(PendingAttachment("content://late.pdf", "late.pdf", 1)))
        runCurrent()
        assertTrue(vm.ui.value.attachments.isEmpty())
    }

    @Test fun deviceImportKeepsOriginalDraftAndReportsPartialFailure() = runTest {
        val gate = CompletableDeferred<Unit>()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.importDeviceAttachments("a", listOf("/good.pdf", "/bad.pdf")) { path, id ->
            assertEquals("a", id)
            gate.await()
            if (path.contains("bad")) throw IllegalStateException()
            com.wangzan101.ultronpro.core.workspace.DeviceFileImport("/workspace/inbox/good.pdf", 12)
        }
        runCurrent()
        assertTrue(vm.ui.value.importing)
        assertFalse(vm.send("hello", ok))
        vm.openConversation("b")
        gate.complete(Unit)
        runCurrent()
        assertTrue(vm.ui.value.attachments.isEmpty())
        vm.openConversation("a")
        assertFalse(vm.ui.value.importing)
        assertEquals("a", vm.ui.value.attachments.single().workspaceConversationId)
        assertEquals("bad.pdf", vm.ui.value.rejectedAttachments.single().name)
    }

    @Test fun deviceImportOnlyCopiesAvailableAttachmentSlots() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        repeat(8) { vm.addLibraryAttachment("a", PendingAttachment("content://$it", "$it.pdf", 1)) }
        val copied = mutableListOf<String>()
        vm.importDeviceAttachments("a", listOf("/one", "/two")) { path, _ ->
            copied += path
            com.wangzan101.ultronpro.core.workspace.DeviceFileImport("/workspace/inbox/one", 1)
        }
        runCurrent()
        assertEquals(listOf("/one"), copied)
        assertEquals(9, vm.ui.value.attachments.size)
        assertEquals(1, vm.ui.value.overLimit)
    }

    @Test fun deviceImportFinishesBeforeConversationDeletion() = runTest {
        val gate = CompletableDeferred<Unit>()
        var deleted = false
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), removeConversation = { deleted = true }, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.importDeviceAttachments("a", listOf("/file")) { _, _ ->
            gate.await()
            com.wangzan101.ultronpro.core.workspace.DeviceFileImport("/workspace/inbox/file", 1)
        }
        runCurrent()
        vm.deleteConversation("a")
        runCurrent()
        assertFalse(deleted)
        gate.complete(Unit)
        runCurrent()
        assertTrue(deleted)
        assertTrue(vm.draftConversations.value.none { it.id == "a" })
    }

    @Test fun libraryAttachmentMergesIntoTargetDraftWithoutSwitchingOrOverwriting() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.input("draft A")
        vm.openConversation("b")
        vm.input("draft B")
        val attachment = PendingAttachment("content://library/a", "a.pdf", 1)
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", attachment))
        assertEquals("draft B", vm.ui.value.input)
        assertTrue(vm.ui.value.attachments.isEmpty())
        vm.openConversation("a")
        assertEquals("draft A", vm.ui.value.input)
        assertEquals(listOf(attachment), vm.ui.value.attachments)
        repeat(8) { assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", PendingAttachment("content://library/$it", "$it.pdf", 1))) }
        assertEquals(LibraryAttachmentResult.Full, vm.addLibraryAttachment("a", PendingAttachment("content://library/overflow", "overflow.pdf", 1)))
        assertEquals(9, vm.ui.value.attachments.size)
        vm.deleteConversation("a")
        assertEquals(LibraryAttachmentResult.Unavailable, vm.addLibraryAttachment("a", attachment))
    }

    @Test fun librarySourceIsAddedOncePerDraftAndDuplicateCopyIsReleased() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.input("existing draft")
        val source = LibraryFileHandle.Workspace("origin", "/workspace/inbox/a.pdf")
        val first = PendingAttachment("content://library/first", "a.pdf", 1)
        val duplicate = PendingAttachment("content://library/second", "a.pdf", 1)
        var firstReleased = 0
        var duplicateReleased = 0
        val existing = PendingAttachment("content://other/file", "other.txt", 1)
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", existing))
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", first, source) { firstReleased++ })
        vm.openConversation("b")
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", duplicate, source) { duplicateReleased++ })
        assertEquals(1, duplicateReleased)
        assertEquals(0, firstReleased)
        vm.openConversation("a")
        assertEquals("existing draft", vm.ui.value.input)
        assertEquals(listOf(existing, first), vm.ui.value.attachments)
        vm.removeAttachment(first.uri)
        assertEquals(1, firstReleased)
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", duplicate, source))
        assertEquals(listOf(existing, duplicate), vm.ui.value.attachments)
    }

    @Test fun libraryCopiesRemainWhileReferencedOrImportingAndReleaseAfterward() = runTest {
        val imported = CompletableDeferred<ImportResult>()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), importAttachments = { _, _ -> imported.await() }, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        var released = 0
        val item = PendingAttachment("content://library/copy", "copy.pdf", 1)
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", item) { released++ })
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("b", item))
        vm.removeAttachment(item.uri)
        assertEquals(0, released)
        vm.openConversation("b")
        assertTrue(vm.send("send", ok))
        runCurrent()
        vm.deleteConversation("b")
        assertEquals(0, released)
        imported.complete(ImportResult(listOf("/workspace/inbox/copy.pdf" to 1L), emptyList()))
        runCurrent()
        assertEquals(1, released)
    }

    @Test fun replacingSharedDraftReleasesLibraryCopies() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), sharedDrafts = SharedDraftStore(tmp.newFolder()), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        var replacedReleased = 0
        val first = PendingAttachment("content://library/first", "first.pdf", 1)
        vm.addLibraryAttachment("a", first) { replacedReleased++ }
        assertTrue(vm.openSharedDraft(SharedDraft("", "replacement"), inCurrentConversation = true))
        assertEquals(0, replacedReleased)
        assertTrue(vm.confirmPendingSharedDraft())
        assertEquals(1, replacedReleased)
        assertEquals("replacement", vm.ui.value.input)
    }

    @Test fun libraryCopyIsReleasedAfterSuccessfulSend() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true),
            importAttachments = { _, _ -> ImportResult(listOf("/workspace/inbox/a.pdf" to 1L), emptyList()) }, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        var released = 0
        vm.addLibraryAttachment("a", PendingAttachment("content://library/a", "a.pdf", 1)) { released++ }
        assertTrue(vm.send("send", ok))
        runCurrent()
        assertEquals(1, released)
    }

    @Test fun libraryBatchAddsFilesInOrderWithoutSwitchingDrafts() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.input("draft A")
        vm.openConversation("b")
        vm.input("draft B")
        val handles = (1..3).map { LibraryFileHandle.Workspace("origin", "/workspace/inbox/$it.pdf") }
        val plan = vm.planLibraryAttachments("a", handles)
        assertNotNull(plan)
        assertEquals(handles, plan!!.accepted)
        var released = 0
        val staged = handles.mapIndexed { index, source ->
            LibraryStaged(PendingAttachment("content://library/$index", "${index + 1}.pdf", 1), source) { released++ }
        }
        val result = vm.addLibraryAttachments("a", staged, plan.overLimit)
        assertEquals(3, result.added)
        assertEquals(0, result.duplicates)
        assertEquals(0, result.full)
        assertFalse(result.unavailable)
        assertEquals(0, released)
        assertEquals("draft B", vm.ui.value.input)
        assertTrue(vm.ui.value.attachments.isEmpty())
        vm.openConversation("a")
        assertEquals("draft A", vm.ui.value.input)
        assertEquals(listOf("1.pdf", "2.pdf", "3.pdf"), vm.ui.value.attachments.map { it.name })
    }

    @Test fun libraryBatchPlanSkipsDuplicateSourcesAndStopsAtCapacity() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        val existing = LibraryFileHandle.Workspace("origin", "/workspace/inbox/existing.pdf")
        assertEquals(LibraryAttachmentResult.Added,
            vm.addLibraryAttachment("a", PendingAttachment("content://library/existing", "existing.pdf", 1), existing))
        repeat(7) { index ->
            assertEquals(LibraryAttachmentResult.Added,
                vm.addLibraryAttachment("a", PendingAttachment("content://library/fill-$index", "fill-$index.pdf", 1)))
        }
        val more = listOf(existing) + (1..2).map { LibraryFileHandle.Workspace("origin", "/workspace/inbox/new-$it.pdf") }
        val plan = vm.planLibraryAttachments("a", more)!!
        assertEquals(1, plan.duplicates)
        assertEquals(listOf(more[1]), plan.accepted)
        assertEquals(1, plan.overLimit)
    }

    @Test fun libraryBatchCommitRechecksCapacityAndReleasesRejectedCopies() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        repeat(8) { index ->
            vm.addLibraryAttachment("a", PendingAttachment("content://library/fill-$index", "fill-$index.pdf", 1))
        }
        val first = LibraryFileHandle.Workspace("origin", "/workspace/inbox/first.pdf")
        val second = LibraryFileHandle.Workspace("origin", "/workspace/inbox/second.pdf")
        val plan = vm.planLibraryAttachments("a", listOf(first, second))!!
        assertEquals(1, plan.accepted.size)
        // The last slot was occupied during the copying: rechecked on consolidation.
        vm.addLibraryAttachment("a", PendingAttachment("content://other/last", "last.pdf", 1))
        val released = mutableListOf<String>()
        val staged = listOf(first, second).mapIndexed { index, source ->
            LibraryStaged(PendingAttachment("content://library/$index", "$index.pdf", 1), source) { released += "$index" }
        }
        val result = vm.addLibraryAttachments("a", staged, plan.overLimit)
        assertEquals(0, result.added)
        assertEquals(2, result.full)
        assertEquals(setOf("0", "1"), released.toSet())
        assertEquals(9, vm.ui.value.attachments.size)
    }

    @Test fun libraryBatchCommitSkipsDuplicatesAndReleasesTheirCopies() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        val source = LibraryFileHandle.Workspace("origin", "/workspace/inbox/a.pdf")
        vm.addLibraryAttachment("a", PendingAttachment("content://library/existing", "a.pdf", 1), source)
        var released = 0
        val result = vm.addLibraryAttachments("a",
            listOf(LibraryStaged(PendingAttachment("content://library/copy", "a.pdf", 1), source) { released++ }))
        assertEquals(0, result.added)
        assertEquals(1, result.duplicates)
        assertEquals(1, released)
    }

    @Test fun libraryBatchReleasesEverythingWhenTargetIsGone() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        val source = LibraryFileHandle.Workspace("origin", "/workspace/inbox/a.pdf")
        assertNotNull(vm.planLibraryAttachments("a", listOf(source)))
        vm.deleteConversation("a")
        var released = 0
        val result = vm.addLibraryAttachments("a",
            listOf(LibraryStaged(PendingAttachment("content://library/a", "a.pdf", 1), source) { released++ }), 0)
        assertTrue(result.unavailable)
        assertEquals(1, released)
    }

    @Test fun libraryBatchCopiesAreReleasedWhenRemoved() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        val source = LibraryFileHandle.Workspace("origin", "/workspace/inbox/a.pdf")
        var released = 0
        val item = PendingAttachment("content://library/a", "a.pdf", 1)
        val result = vm.addLibraryAttachments("a", listOf(LibraryStaged(item, source) { released++ }))
        assertEquals(1, result.added)
        assertEquals(0, released)
        vm.removeAttachment(item.uri)
        assertEquals(1, released)
    }

    @Test fun failedAttachmentImportKeepsTheComposerDraft() = runTest {
        var result = ImportResult(emptyList(), listOf("a.pdf"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), importAttachments = { _, _ -> result }, followUps = followUpFlow, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.attach(listOf("content://a.pdf"))
        runCurrent()
        assertTrue(vm.send("", ok))
        runCurrent()
        assertEquals(1, vm.ui.value.attachments.size)
        assertTrue(calls.isEmpty())
        vm.removeAttachment("content://a.pdf")
        assertTrue(vm.send("first task", ok))
        assertEquals(listOf("start:first task"), calls)
    }

    @Test fun attachmentSendInterruptedBySwitchRetainsTheOriginalDraftWithoutSendingInAnotherChat() = runTest {
        val imported = CompletableDeferred<ImportResult>()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), importAttachments = { _, _ -> imported.await() }, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.input("A with file")
        vm.attach(listOf("content://a.pdf"))
        runCurrent()
        assertTrue(vm.send(vm.ui.value.input, ok))
        vm.openConversation("b")
        vm.input("B untouched")
        imported.complete(ImportResult(emptyList(), listOf("a.pdf")))
        runCurrent()
        assertEquals("B untouched", vm.ui.value.input)
        assertTrue(calls.none { it.startsWith("start:") })
        vm.openConversation("a")
        assertEquals("A with file", vm.ui.value.input)
        assertFalse(vm.ui.value.importing)
        assertEquals(1, vm.ui.value.attachments.size)
    }

    @Test fun androidSavedStateRestoresTextsButDoesNotOverwriteLiveDrafts() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = vm(store)
        vm.openConversation("a")
        vm.input("A")
        vm.openConversation("b")
        vm.input("B")
        val saved = vm.saveDraftTexts()
        vm.input("newer B")
        vm.restoreDraftTexts(saved)
        assertEquals("newer B", vm.ui.value.input)
        val restored = vm(store)
        restored.restoreDraftTexts(saved)
        assertEquals("b", restored.ui.value.conversationId)
        assertEquals("B", restored.ui.value.input)
        restored.openConversation("a")
        assertEquals("A", restored.ui.value.input)
    }

    @Test fun consecutiveSharesRetainEditedTextAndPrivateImagesInTheirOwnConversations() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val shared = SharedDraftStore(tmp.newFolder())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, sharedDrafts = shared, shownTask = shown, activeConversations = active)
        runCurrent()
        shared.attachmentFile("one.jpg")!!.writeBytes(byteArrayOf(1))
        val image = SharedDraftAttachment("one.jpg", "one.jpg", 1)
        vm.openSharedDraft(SharedDraft("", "first share", image))
        val first = vm.ui.value.conversationId!!
        vm.input("edited share")
        vm.openSharedDraft(SharedDraft("", "second share"))
        val second = vm.ui.value.conversationId!!
        vm.openConversation(first)
        assertEquals("edited share", vm.ui.value.input)
        assertEquals("one.jpg", vm.ui.value.attachments.single().name)
        assertTrue(shared.attachmentFile("one.jpg")!!.exists())
        vm.openConversation(second)
        assertEquals("second share", vm.ui.value.input)
        vm.deleteConversation(first)
        assertFalse(shared.attachmentFile("one.jpg")!!.exists())
        assertEquals("second share", vm.ui.value.input)
    }

    @Test fun clearingSharedTextBeforeSwitchDoesNotRestoreTheOldShareOnRestart() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val shared = SharedDraftStore(tmp.newFolder())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, sharedDrafts = shared, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openSharedDraft(SharedDraft("", "clear me"))
        val id = vm.ui.value.conversationId!!
        vm.input("")
        vm.newConversation()
        assertTrue(shared.readAll().isEmpty())
        val restored = ChatViewModel(backgroundScope, state, stage, actions, store, sharedDrafts = shared, shownTask = shown, activeConversations = active)
        runCurrent()
        restored.openConversation(id)
        assertEquals("", restored.ui.value.input)
        assertNull(restored.ui.value.sharedDraft)
    }

    @Test fun blocksWhenPrerequisiteMissing() = runTest {
        val vm = vm()
        val check = Prerequisites.check(ready.copy(accessibility = AccessibilityState.Off), hasMainModel = false)
        assertFalse(vm.send("Check the weather", check))
        assertTrue(calls.isEmpty())
        // Accessibility is only required when operating a mobile phone, App, without blocking the task; only without a model
        assertEquals(listOf(Problem.NoModel), vm.ui.value.blocked)
        assertTrue(vm.ui.value.exchanges.isEmpty())

        // Not a call is not a way out
        assertTrue(vm.send("Check the weather", Prerequisites.check(ready.copy(notificationsAllowed = false), hasMainModel = true)))
        assertNull(vm.ui.value.blocked)
        assertEquals(listOf("start: check the weather"), calls)
    }

    @Test fun showsStepsFromState() = runTest {
        val vm = vm()
        vm.send("Open the settings to see the amount", ok)
        emit(TaskState.Running(0, "I'm getting ready"))
        assertTrue(vm.ui.value.exchanges.single().steps.isEmpty())

        emit(TaskState.Running(1, ""))
        var steps = vm.ui.value.exchanges.single().steps
        assertTrue(steps.isEmpty())

        // The tools were selected but not done: not line up by tool, and then re-list them
        emit(TaskState.Running(1, "I'll open the settings first", "phone_launch_app"))
        assertTrue(vm.ui.value.exchanges.single().steps.isEmpty())
        did(1, "act", "phone_launch_app", "com.chat", "place_changed")
        steps = vm.ui.value.exchanges.single().steps
        assertEquals(StepRow(1, "Open App. Chat", "", StepState.Run), steps.single())

        // Read: No "see screen" appears; read the same line connected; no information on where to read is not available
        emit(TaskState.Running(2, "I'll open the settings first"))
        emit(TaskState.Running(2, "phone_observe", "phone_observe"))
        did(2, "observe", "phone_observe", "com.chat", title = "Session List")
        did(2, "observe", "phone_diagnose", "com.chat", title = "Session List")
        did(2, "observe", "phone_observe", null)
        steps = vm.ui.value.exchanges.single().steps
        assertEquals(listOf("Open App. Chat", "Reads the list of chat sessions"), steps.map { it.text })
        assertEquals(listOf(StepState.Ok, StepState.Run), steps.map { it.state })

        emit(TaskState.WaitingTakeover("captcha", "Slider validation code"))
        val ex = vm.ui.value.exchanges.single()
        assertEquals(StepState.Wait, ex.steps.last().state)
        assertEquals(ExchangeStatus.NeedsTakeover("captcha", "Slider validation code"), ex.status)
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)

        vm.takeOver()
        assertEquals("takeOver", calls.last())
    }

    /** Adjust external connectors via MCP: tell which connector is being adjusted at run time; mark the name of the connector configuration in a separate line after completion, and you can also see which connector it is if it fails. */
    @Test fun mcpConnectorNamedOnLiveLineAndSteps() = runTest {
        val vm = vm()
        vm.send("Check the team notes", ok)
        emit(TaskState.Running(1, "I'll check in my notes", mcpConnector = "Team notes"))

        acts.value = acts.value + RunEvent.Activity(0, 1, "act", "mcp_demo__search", null, "completed", mcpConnector = "Team notes")
        runCurrent()
        acts.value = acts.value + RunEvent.Activity(0, 2, "act", "mcp_demo__search", null, "some_error", failed = true, mcpConnector = "Team notes")
        runCurrent()
        emit(TaskState.Succeeded("Found it"))
        val steps = vm.ui.value.exchanges.single().steps
        assertEquals(StepRow(1, "Called Team notes MCP", "", StepState.Ok), steps[0])
        assertEquals(StepRow(2, "Called Team notes MCP", tr(R.string.step_failed), StepState.Ok), steps[1])
        // The wrong code is not visible
        assertFalse(steps.joinToString().contains("some_error") || steps.joinToString().contains("mcp_demo"))
    }

    @Test fun paymentTakeoverCarriesDetailsAndCanBeSkipped() = runTest {
        val vm = vm()
        vm.send("Buy a cup of coffee", ok)
        emit(TaskState.WaitingTakeover("payment", "Request for payment", item = "Latte, big cup", amount = "¥18", address = "Company reception"))
        assertEquals(
            ExchangeStatus.NeedsTakeover("payment", "Request for payment", "Latte, big cup", "¥18", "Company reception"),
            vm.ui.value.exchanges.single().status,
        )
        vm.skip()
        assertEquals("skip", calls.last())
    }

    // Answer as is; source not removed from the answer, given by the code from the operating log
    @Test fun finalAnswerShownAsIs() = runTest {
        val vm = vm()
        vm.send("How much power?", ok)
        emit(TaskState.Running(1, "phone_observe", "phone_observe"))
        did(1, "observe", "phone_observe", "com.chat")
        emit(TaskState.Running(2, "phone_observe")) // The next step is to wait for the model to end: the business is not left
        emit(TaskState.Succeeded("Power 86%, charging. Source: Setup Zip Battery"))
        val ex = vm.ui.value.exchanges.single()
        assertEquals(ExchangeStatus.Done("Power 86%, charging. Source: Setup Zip Battery", null), ex.status)
        assertEquals(listOf(StepRow(1, "I watched the chat", "", StepState.Ok)), ex.steps)
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)

        assertEquals("No basis paragraph" to null, splitEvidence("No basis paragraph"))
        // The old record (dialogue paper) is written: a single line starts with "Base: " and is broken down as usual
        assertEquals("The brightness has been moved to 50%. \n has been turned off." to "Sets the Zip Shows the Brightness Slide of the page with 50% and the Autolight Switch is the switch",
            splitEvidence("The brightness has been moved to 50%. \n automatic brightness has been closed. \n is based on: Set the Zip Shows the Lightness Block of the page displaying 50%, with the automatic brightness switch being the switch"))
        assertEquals("Conclusions." to "From Search Results Number 1", splitEvidence("Conclusion. Evidence: From Search Results Number 1"))
    }


    @Test fun unverifiedIsMarkedOnTheResult() = runTest {
        val vm = vm()
        vm.send("Balance check", ok)
        emit(TaskState.Running(1, "phone_observe", "phone_observe"))
        emit(TaskState.Succeeded("Balance 10", verified = false, note = "The result page is protected by the system screen"))
        val ex = vm.ui.value.exchanges.single()
        assertEquals(ExchangeStatus.Done("Balance 10", null, verified = false, note = "The result page is protected by the system screen"), ex.status)
        assertEquals("Done, but not verified: result page protected by system screen", (ex.status as ExchangeStatus.Done).unverifiedLine)
        assertEquals(PipMode.Done, vm.ui.value.pip.mode)

        vm.send("Check again", ok)
        emit(TaskState.Running(1, "phone_observe", "phone_observe"))
        emit(TaskState.Succeeded("Balance 10"))
        assertNull((vm.ui.value.exchanges.last().status as ExchangeStatus.Done).unverifiedLine)
    }

    @Test fun stepsUseTheModelsReason() = runTest {
        var now = 1_000L
        val screen = MutableStateFlow(false)
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), screenOpen = screen, clock = { now },
            activities = acts, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.send("Check the number of cars from Shanghai to Hangzhou", ok)
        emit(TaskState.Running(1, "", "phone_launch_app", reason = "Open 12306"))
        did(1, "act", "phone_launch_app", "cn.railway")
        screen.value = true
        runCurrent()
        var ex = vm.ui.value.exchanges.single()
        assertEquals(StepRow(1, "Open App", "", StepState.Run, "Open 12306"), ex.steps.single())

        // Models request neutral states on the way and do not create new steps.
        emit(TaskState.Running(2, ""))
        ex = vm.ui.value.exchanges.single()
        assertEquals(1, ex.steps.size)

        emit(TaskState.Running(2, "", "phone_tap", reason = "Searching for Shanghai to Hangzhou in 12306"))
        did(2, "act", "phone_tap", "cn.railway", "changed")

        emit(TaskState.Held(TaskGate.LOCKED))

        emit(TaskState.Running(3, "Verifying results", reason = "Verifying results"))
        did(3, "observe", "phone_observe", "cn.railway", title = "Query Results")
        now = 81_000L
        emit(TaskState.Succeeded("There is a 3 to \n based on: 12306 query result page"))
        ex = vm.ui.value.exchanges.single()
        assertEquals(80_000L, ex.elapsedMs)
    }

    /** Topbar subtitle "Advanced...": App (renamed App) where the recent object is located. */
    @Test fun livePlaceIsTheLatestTargetedApp() = runTest {
        val vm = vm()
        vm.send("Watching and chatting", ok)
        emit(TaskState.Running(1, "", "phone_launch_app"))
        assertNull(vm.livePlace(vm.ui.value.exchanges.single()))
        did(1, "act", "phone_launch_app", "com.chat")
        did(2, "act", "phone_wait", null)
        val ex = vm.ui.value.exchanges.single()
        assertEquals("Chat", vm.livePlace(ex))
        assertEquals("Operating Chat" to ChatCopy.Tone.Accent, ChatCopy.subtitle(ex, vm.livePlace(ex)))
    }


    @Test fun streamedTextIsVisibleDuringRequestAndClearedAtCompletion() = runTest {
        val vm = vm()
        vm.send("Explain the concept", ok)
        emit(TaskState.Running(1, "", preview = "First paragraph"))
        var ex = vm.ui.value.exchanges.single()
        assertEquals("First paragraph", ex.draft)
        assertTrue(ex.steps.isEmpty())

        emit(TaskState.Running(1, "", preview = "Paragraphs 1 and 2"))
        assertEquals("Paragraphs 1 and 2", vm.ui.value.exchanges.single().draft)

        emit(TaskState.Succeeded("Full response"))
        ex = vm.ui.value.exchanges.single()
        assertNull(ex.draft)
        assertEquals(ExchangeStatus.Done("Full response", null), ex.status)
    }

    // There are few points that are not correct after a return: the result card is itemized, not green
    @Test fun unconfirmedItemsAreListedOnTheCard() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.send("Price", ok)
        emit(TaskState.Running(1, "", "phone_observe"))
        emit(TaskState.Succeeded("Coffee beans. 79", verified = false, note = "Not confirmed: 79", unconfirmed = listOf("79")))
        val done = vm.ui.value.exchanges.single().status as ExchangeStatus.Done
        assertEquals("Coffee beans. 79", done.answer)
        assertNull(done.evidence)
        assertEquals("There's no confirmation of these: 79", done.unverifiedLine)
    }


    @Test fun answerPartsPrefersAStructuredEvidence() {
        assertEquals("86%" to "Settings, tatteries, batteries", answerParts("86%\n based on: set the t-bar"))
        assertEquals("86%" to "Battery Page", answerParts("86% ", evidence = " Battery Page "))
        assertEquals("86%\n based on: set the t-bar" to "Battery Page", answerParts("86%\n based on: set the t-bar", evidence = "Battery Page"))
        // If you give it to the empty, you can take it from the answer
        assertEquals("86%" to "Settings, tatteries, batteries", answerParts("86%\n based on: set the t-bar", evidence = " "))
        assertEquals("There's no basis" to null, answerParts("There's no basis"))
    }

    @Test fun livePreviewVisibleOnlyWhileRunning() = runTest {
        val screen = MutableStateFlow(false)
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), screenOpen = screen, shownTask = shown, activeConversations = active).also { runCurrent() }
        assertFalse(vm.ui.value.pip.visible)
        vm.send("Tasks", ok)
        emit(TaskState.Running(1, "", null))
        screen.value = true
        runCurrent()
        assertTrue(vm.ui.value.pip.visible)
        assertEquals(PipMode.Running, vm.ui.value.pip.mode)

        emit(TaskState.Succeeded("Okay"))
        assertTrue(vm.ui.value.pip.visible)
        assertEquals(PipMode.Done, vm.ui.value.pip.mode)
        advanceTimeBy(ChatViewModel.DONE_LINGER_MS + 1)
        runCurrent()
        assertFalse(vm.ui.value.pip.visible)

        screen.value = false
        runCurrent()
        vm.send("Again", ok)
        emit(TaskState.Running(1, "", null))
        screen.value = true
        runCurrent()
        assertTrue(vm.ui.value.pip.visible)
        emit(TaskState.Failed("Wrong", FailKind.GaveUp))
        assertFalse(vm.ui.value.pip.visible)
    }

    @Test fun pipOnlyOnceTheTaskHasAScreen() = runTest {
        val screen = MutableStateFlow(false)
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), screenOpen = screen, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.send("Open settings to see the Andreau version", ok)
        assertFalse(vm.ui.value.pip.visible)
        emit(TaskState.Running(1, "phone_observe", "phone_observe"))
        assertFalse(vm.ui.value.pip.visible)
        vm.expandPip()
        assertFalse(vm.ui.value.pip.expanded)
        // The question before the App is only in the chat card
        emit(TaskState.WaitingInput("Which one?", null))
        assertFalse(vm.ui.value.pip.visible)
        emit(TaskState.Running(2, "phone_launch_app", "phone_launch_app"))

        screen.value = true // The first phone_launch_app screen was built
        runCurrent()
        assertTrue(vm.ui.value.pip.visible)
        assertEquals(PipMode.Running, vm.ui.value.pip.mode)
        // You're supposed to handle the takeover after the screen's open
        emit(TaskState.WaitingTakeover("login", "Login Required"))
        assertTrue(vm.ui.value.pip.visible)
        assertEquals(PipMode.NeedsYou, vm.ui.value.pip.mode)

        // Step aside and finish the screen: the seconds after completion will be shown
        screen.value = false
        runCurrent()
        emit(TaskState.Succeeded("Andre. 14\nBasis:About the mobile phone page"))
        assertTrue(vm.ui.value.pip.visible)
        assertEquals(PipMode.Done, vm.ui.value.pip.mode)
    }

    @Test fun chatOnlyTaskNeverShowsPip() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), screenOpen = MutableStateFlow(false), shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.send("Hello", ok)
        emit(TaskState.Running(1, "phone_observe", "phone_observe"))
        emit(TaskState.Running(2, ""))
        emit(TaskState.Succeeded("Hello!", verified = false, reviewed = false))
        assertFalse(vm.ui.value.pip.visible)
        val done = vm.ui.value.exchanges.single().status as ExchangeStatus.Done
        assertEquals(ExchangeStatus.Done("Hello!", null, verified = false, reviewed = false), done)
        // Chat with nothing checked: no marking
        assertNull(done.unverifiedLine)
    }

    @Test fun pipSnapsToNearestCorner() {
        val b = PipPhysics.Bounds(1080f, 2400f, 200f, 420f, margin = 30f, top = 300f, bottom = 250f)
        assertEquals(850f to 330f, b.position(Corner.TopEnd))
        assertEquals(30f to 1700f, b.position(Corner.BottomStart))
        // Stop near the upper right, no speed: return to the upper right
        assertEquals(Corner.TopEnd, PipPhysics.snapCorner(700f, 500f, 0f, 0f, b))
        // Scramble down at the same position: projection drop point on the lower half screen
        assertEquals(Corner.BottomEnd, PipPhysics.snapCorner(700f, 500f, 0f, 2500f, b))
        // Left down
        assertEquals(Corner.BottomStart, PipPhysics.snapCorner(700f, 500f, -2000f, 2500f, b))
        assertEquals(499f, PipPhysics.project(1000f), 0.01f)
        // The window is too short (e.g., the keyboard pops up): do not go under the top bar, the bottom angle is back to the top
        val short = b.copy(height = 900f)
        assertEquals(30f to 330f, short.position(Corner.BottomStart))

        //Critical damping: converge to the target and not exceed
        val spring = PipPhysics.Spring()
        var m = PipPhysics.Motion(0f, 0f)
        var max = 0f
        repeat(120) {
            m = spring.step(m, 100f, 1f / 60)
            max = maxOf(max, m.position)
        }
        assertTrue(spring.settled(m, 100f))
        assertTrue("overshoot $max", max <= 100.5f)
    }

    @Test fun pipAutoExpandsWhenNeedsUser() = runTest {
        val screen = MutableStateFlow(false)
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), screenOpen = screen, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.send("Tasks", ok)
        emit(TaskState.Running(1, "", null))
        screen.value = true
        runCurrent()
        assertFalse(vm.ui.value.pip.expanded)

        emit(TaskState.WaitingTakeover("login", "Login Required"))
        assertTrue(vm.ui.value.pip.expanded)
        assertEquals(PipMode.NeedsYou, vm.ui.value.pip.mode)

        vm.collapsePip()
        assertFalse(vm.ui.value.pip.expanded)
        stage.value = Takeover.Stage.HandedOver
        runCurrent()
        assertFalse(vm.ui.value.pip.expanded) // The same wait does not bounce
        assertEquals(Takeover.Stage.HandedOver, vm.ui.value.takeoverStage)

        emit(TaskState.Running(2, "", null))
        assertFalse(vm.ui.value.pip.expanded)
        // Only takeover automatically expands: questions are left with input boxes and options
        emit(TaskState.WaitingInput("Which one?", listOf("A", "B")))
        assertFalse(vm.ui.value.pip.expanded)
        assertEquals(PipMode.NeedsYou, vm.ui.value.pip.mode)
        assertEquals(ComposerMode.Answer, vm.ui.value.composer)
        assertTrue(vm.send("A", ok))
        assertEquals("answer@${vm.ui.value.conversationId}:A", calls.last())
    }

    @Test fun sharedDraftIsFreshPersistentAndNeverRunsBeforeExplicitSend() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()

        assertTrue(vm.openSharedDraft(SharedDraft("", "https://example.com")))
        val first = vm.ui.value.conversationId!!
        assertEquals("https://example.com", vm.ui.value.sharedDraft?.text)
        assertEquals(CurrentChat.Open(first), conversations.currentChat())
        assertTrue(conversations.list().isEmpty())
        assertTrue(calls.isEmpty())

        // The same paragraph is shared once again and is another new dialogue, without leaving two empty records of dialogue.
        assertTrue(vm.openSharedDraft(SharedDraft("", "https://example.com")))
        val second = vm.ui.value.conversationId!!
        assertTrue(first != second)
        assertEquals(second, drafts.read()?.conversationId)
        assertTrue(conversations.list().isEmpty())
        assertTrue(calls.isEmpty())

        // Process reconstruction is only about restoring the share that matches the current dialogue and is still not being implemented.
        val restored = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()
        assertEquals(second, restored.ui.value.conversationId)
        assertEquals("https://example.com", restored.ui.value.sharedDraft?.text)
        assertTrue(calls.isEmpty())

        assertTrue(restored.send("https://example.com", ok))
        assertEquals(listOf("start:https://example.com"), calls)
        assertEquals(listOf(first), drafts.readAll().map { it.conversationId })
    }

    @Test fun restoringSharedDraftKeepsAlreadyReadAttachmentCapability() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        val initial = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active).also { runCurrent() }
        assertTrue(initial.openSharedDraft(SharedDraft("", "Share drafts")))

        // The main trunk of the real machine will immediately take down the initial sandboxReady value and then resume the draft; the capability already read cannot be covered.
        val immediate = kotlinx.coroutines.CoroutineScope(
            backgroundScope.coroutineContext + kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler),
        )
        val restored = ChatViewModel(
            immediate, state, stage, actions, conversations,
            sandboxReady = MutableStateFlow(true), sharedDrafts = drafts, shownTask = shown, activeConversations = active,
        )
        assertEquals("Share drafts", restored.ui.value.sharedDraft?.text)
        assertTrue(restored.ui.value.attachEnabled)
    }

    @Test fun sharedDraftImageUsesTheExistingAttachmentImportAndSendPath() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("shared.jpg")!!.writeBytes(byteArrayOf(1, 2, 3))
        val imported = mutableListOf<List<String>>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://ultronpro.shared/${it.fileName}" },
            importAttachments = { _, uris ->
                imported += uris
                ImportResult(listOf("/workspace/inbox/photo.jpg" to 3L), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()
        val image = SharedDraftAttachment("shared.jpg", "photo.jpg", 3)
        assertTrue(vm.openSharedDraft(SharedDraft("", "This is a map", image)))
        assertEquals(PendingAttachment("content://ultronpro.shared/shared.jpg", "photo.jpg", 3, photo = true),
            vm.ui.value.attachments.single())
        assertTrue(imported.isEmpty())
        assertTrue(calls.isEmpty())

        assertTrue(vm.send("This is a map", ok))
        runCurrent()
        assertEquals(listOf(listOf("content://ultronpro.shared/shared.jpg")), imported)
        assertEquals(listOf("start: describes the attachment to this figure \n: /workspace/inbox/photo.jpg (3 B)"), calls)
        assertNull(drafts.read())
        assertFalse(drafts.attachmentFile("shared.jpg")!!.exists())
    }

    @Test fun sharedDocumentRestoresAsAFileAndSurvivesAFailedSend() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        val document = SharedDraftAttachment("unique.pdf", "Weekly. pdf", 3, photo = false)
        val file = drafts.attachmentFile(document.fileName)!!
        file.writeBytes(byteArrayOf(1, 2, 3))
        val initial = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()
        assertTrue(initial.openSharedDraft(SharedDraft("", "", document)))

        val pending = PendingAttachment("content://ultronpro.shared/unique.pdf", "Weekly. pdf", 3, photo = false)
        var attempts = 0
        val restored = ChatViewModel(
            backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts,
            sharedDraftUri = { "content://ultronpro.shared/${it.fileName}" },
            importAttachments = { _, uris ->
                assertEquals(listOf(pending.uri), uris)
                if (++attempts == 1) ImportResult(emptyList(), listOf(document.name))
                else ImportResult(listOf("/workspace/inbox/Weekly.pdf" to document.size), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()
        assertEquals(listOf(pending), restored.ui.value.attachments)
        assertEquals(0, attempts)
        assertTrue(calls.isEmpty())

        assertTrue(restored.send("", ok))
        runCurrent()
        assertTrue(calls.isEmpty())
        assertEquals(document, drafts.read()?.attachment)
        assertEquals(listOf(pending), restored.ui.value.attachments)

        assertTrue(restored.send("", ok))
        runCurrent()
        assertEquals(listOf("start: Annex: /workspace/inbox/ Weekly newspaper.pdf (3 B)"), calls)
        assertNull(drafts.read())
        assertFalse(file.exists())
    }

    @Test fun olderAttachmentImportCannotClearANewerSharedDraft() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("first.jpg")!!.writeBytes(byteArrayOf(1))
        drafts.attachmentFile("second.jpg")!!.writeBytes(byteArrayOf(2))
        val releaseImport = CompletableDeferred<Unit>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://ultronpro.shared/${it.fileName}" },
            importAttachments = { _, _ ->
                releaseImport.await()
                com.wangzan101.ultronpro.cap.sandbox.ImportResult(listOf("/workspace/inbox/first.jpg" to 1L), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()
        val first = SharedDraftAttachment("first.jpg", "first.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "First", first)))
        val firstId = vm.ui.value.conversationId
        assertTrue(vm.send("First", ok))
        assertTrue(vm.ui.value.importing)

        val second = SharedDraftAttachment("second.jpg", "second.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "", second)))
        val secondId = vm.ui.value.conversationId
        releaseImport.complete(Unit)
        runCurrent()
        assertEquals(secondId, vm.ui.value.conversationId)
        assertEquals(second, vm.ui.value.sharedDraft?.attachment)
        assertEquals(listOf("content://ultronpro.shared/second.jpg"), vm.ui.value.attachments.map { it.uri })
        assertTrue(calls.isEmpty())

        // A pure draft of the picture disappears once it is removed, leaving no space for sharing metadata.
        vm.removeAttachment("content://ultronpro.shared/second.jpg")
        assertNull(vm.ui.value.sharedDraft)
        assertTrue(vm.ui.value.attachments.isEmpty())
        assertEquals(listOf(firstId), drafts.readAll().map { it.conversationId })
        assertTrue(drafts.attachmentFile("first.jpg")!!.exists())
        assertFalse(drafts.attachmentFile("second.jpg")!!.exists())
    }

    @Test fun inactiveSharedDraftDoesNotReplaceAnotherCurrentConversation() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()
        assertTrue(vm.openSharedDraft(SharedDraft("", "draft")))
        assertFalse(vm.openSharedDraft(SharedDraft("", " ")))
        assertEquals("draft", vm.ui.value.sharedDraft?.text)

        conversations.setCurrent(CurrentChat.Fresh)
        val recreated = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()
        assertNull(recreated.ui.value.conversationId)
        assertNull(recreated.ui.value.sharedDraft)
        assertEquals("draft", drafts.read()?.text)
        assertTrue(calls.isEmpty())
    }

    @Test fun shareInCurrentConversationPrefillsDirectlyAndPreservesHistoryOnRestart() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val existing = conversations.newConversation()
        conversations.append(existing, Turn("Last round of questions", "Last round of answers", "succeeded"))
        val drafts = SharedDraftStore(tmp.newFolder())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()

        // Currently, when open and without drafts, the backstage shares directly into the current session, without creating new conversations or losing historical cycles.
        vm.openConversation(existing)
        assertEquals(existing, vm.ui.value.conversationId)
        assertEquals(1, vm.ui.value.exchanges.size)
        assertTrue(vm.openSharedDraft(SharedDraft("", "Share text in the background"), inCurrentConversation = true))
        assertEquals(existing, vm.ui.value.conversationId)
        assertNull(vm.ui.value.pendingSharedDraft)
        assertEquals("Share text in the background", vm.ui.value.input)
        assertEquals("Share text in the background", vm.ui.value.sharedDraft?.text)
        assertEquals(1, vm.ui.value.exchanges.size)
        assertEquals("Last round of questions", vm.ui.value.exchanges.single().goal)

        // Modifys the real-time sync to the disk when the shared text is changed without switching the session in the current session; restarts the retention of the modified text from the previous historical rotation.
        vm.input("modified shared text")
        val restored = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()
        assertEquals(existing, restored.ui.value.conversationId)
        assertEquals("modified shared text", restored.ui.value.input)
        assertEquals(listOf("Last round of questions"), restored.ui.value.exchanges.map { it.goal })
    }

    @Test fun shareInCurrentConversationPromptsWhenDraftExistsAndSupportsReplaceOrCancel() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("old.jpg")!!.writeBytes(byteArrayOf(1))
        drafts.attachmentFile("cancelled.jpg")!!.writeBytes(byteArrayOf(2))
        drafts.attachmentFile("replaced.jpg")!!.writeBytes(byteArrayOf(3))
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://ultronpro.shared/${it.fileName}" }, shownTask = shown, activeConversations = active,
        )
        runCurrent()

        val oldImage = SharedDraftAttachment("old.jpg", "old.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "Original draft", oldImage), inCurrentConversation = true))
        val currentId = vm.ui.value.conversationId!!
        vm.quote(QuoteMessage.From.UltronPro, "Reply quoted")

        // A draft is shared backstage when available: user selections such as pendingSharedDraft are posted first, the original draft remains unchanged.
        val cancelledImage = SharedDraftAttachment("cancelled.jpg", "cancelled.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "Share to be cancelled", cancelledImage), inCurrentConversation = true))
        assertEquals("Share to be cancelled", vm.ui.value.pendingSharedDraft?.text)
        assertEquals("Original draft", vm.ui.value.input)
        assertNotNull(vm.ui.value.quote)

        val missingImage = cancelledImage.copy(fileName = "missing.jpg")
        assertFalse(vm.openSharedDraft(SharedDraft("", "Invalid replacement", missingImage), inCurrentConversation = true))
        assertEquals("Share to be cancelled", vm.ui.value.pendingSharedDraft?.text)
        assertEquals(vm.ui.value.pendingSharedDraft, drafts.readPending())
        assertTrue(drafts.attachmentFile("cancelled.jpg")!!.isFile)

        // Dot "Cancel": Keep the original draft and original drawing and delete the temporary copy of the new shared picture.
        vm.cancelPendingSharedDraft()
        assertNull(vm.ui.value.pendingSharedDraft)
        assertEquals("Original draft", vm.ui.value.input)
        assertNotNull(vm.ui.value.quote)
        assertTrue(drafts.attachmentFile("old.jpg")!!.exists())
        assertFalse(drafts.attachmentFile("cancelled.jpg")!!.exists())

        // The new version of the project is shared backstage: if the process is recycled during the window, cleanup will not be deleted by mistake and will be replaced by a "replacement" after the reconstruction.
        val replacedImage = SharedDraftAttachment("replaced.jpg", "replaced.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "Confirm share of replacement", replacedImage), inCurrentConversation = true))
        drafts.cleanup()
        assertTrue(drafts.attachmentFile("replaced.jpg")!!.exists())
        val restored = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://ultronpro.shared/${it.fileName}" }, shownTask = shown, activeConversations = active,
        )
        runCurrent()
        assertEquals("Confirm share of replacement", restored.ui.value.pendingSharedDraft?.text)
        assertTrue(restored.confirmPendingSharedDraft())
        assertNull(restored.ui.value.pendingSharedDraft)
        assertEquals(currentId, restored.ui.value.conversationId)
        assertEquals("Confirm share of replacement", restored.ui.value.input)
        assertNull(restored.ui.value.quote)
        assertEquals(listOf("content://ultronpro.shared/replaced.jpg"), restored.ui.value.attachments.map { it.uri })
        assertFalse(drafts.attachmentFile("old.jpg")!!.exists())
        assertTrue(drafts.attachmentFile("replaced.jpg")!!.exists())
    }

    @Test fun shareIntoCurrentConversationDuringAttachmentImportDoesNotPromptOrDeleteImportingFile() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("first.jpg")!!.writeBytes(byteArrayOf(1))
        drafts.attachmentFile("second.jpg")!!.writeBytes(byteArrayOf(2))
        val releaseImport = CompletableDeferred<Unit>()
        var firstFileExistedDuringImport = false
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://ultronpro.shared/${it.fileName}" },
            importAttachments = { _, _ ->
                releaseImport.await()
                firstFileExistedDuringImport = drafts.attachmentFile("first.jpg")!!.exists()
                ImportResult(listOf("/workspace/inbox/first.jpg" to 1L), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()

        val first = SharedDraftAttachment("first.jpg", "first.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "Look at the map", first), inCurrentConversation = true))
        assertTrue(vm.send("Look at the map", ok))
        assertTrue(vm.ui.value.importing)

        // A new session is being shared while moving forward to the previous shared picture: no expired replacement confirmation box, nor is the imported first.jpg deleted earlier.
        val second = SharedDraftAttachment("second.jpg", "second.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "Look at the map", second), inCurrentConversation = true))
        assertNull(vm.ui.value.pendingSharedDraft)
        assertTrue(drafts.attachmentFile("first.jpg")!!.exists())

        releaseImport.complete(Unit)
        runCurrent()
        assertTrue(firstFileExistedDuringImport)
        assertFalse(drafts.attachmentFile("first.jpg")!!.exists())
        assertTrue(drafts.attachmentFile("second.jpg")!!.exists())
        assertEquals("Look at the map", vm.ui.value.input)
        assertEquals(listOf("content://ultronpro.shared/second.jpg"), vm.ui.value.attachments.map { it.uri })
    }

    @Test fun editingSharedTextDuringImportStillClearsSentAttachmentsAndSharedDraft() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("shot.jpg")!!.writeBytes(byteArrayOf(1))
        val releaseImport = CompletableDeferred<Unit>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://ultronpro.shared/${it.fileName}" },
            importAttachments = { _, _ ->
                releaseImport.await()
                ImportResult(listOf("/workspace/inbox/shot.jpg" to 1L), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()

        val shot = SharedDraftAttachment("shot.jpg", "shot.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "Look at the map", shot), inCurrentConversation = true))
        assertTrue(vm.send("Look at the map", ok))
        assertTrue(vm.ui.value.importing)

        // Only text has been changed during import, not replaced by new sharing: the images sent cannot be left above the input box, and drafts and photo copies are shared and cleared as usual.
        vm.input("Look at the graphics")
        releaseImport.complete(Unit)
        runCurrent()
        assertTrue(vm.ui.value.attachments.isEmpty())
        assertNull(vm.ui.value.sharedDraft)
        assertNull(drafts.read())
        assertFalse(drafts.attachmentFile("shot.jpg")!!.exists())
    }

    @Test fun multiFileSharedDraftSupportsPartialRemovalOverLimitAndSendingAll() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("a.jpg")!!.writeBytes(byteArrayOf(1, 2))
        drafts.attachmentFile("b.pdf")!!.writeBytes(byteArrayOf(3, 4, 5))
        drafts.attachmentFile("c.png")!!.writeBytes(byteArrayOf(6))
        val imported = mutableListOf<List<String>>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://ultronpro.shared/${it.fileName}" },
            importAttachments = { _, uris ->
                imported += uris
                ImportResult(listOf("/workspace/inbox/a.jpg" to 2L, "/workspace/inbox/c.png" to 1L), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()
        val a = SharedDraftAttachment("a.jpg", "a.jpg", 2, photo = true)
        val b = SharedDraftAttachment("b.pdf", "b.pdf", 3, photo = false)
        val c = SharedDraftAttachment("c.png", "c.png", 1, photo = true)
        val failure = com.wangzan101.ultronpro.cap.sandbox.AttachmentFailure(
            "huge.zip", com.wangzan101.ultronpro.cap.sandbox.AttachmentFailureReason.TOO_LARGE,
        )
        assertTrue(vm.openSharedDraft(SharedDraft("", "Let's watch it together", listOf(a, b, c)), rejected = listOf(failure), overLimit = 2))
        assertEquals(listOf("a.jpg", "b.pdf", "c.png"), vm.ui.value.attachments.map { it.name })
        assertEquals(listOf(failure), vm.ui.value.rejectedAttachments)
        assertEquals(2, vm.ui.value.overLimit)

        // Only the middle attachment is removed: the other two attachments and copies of disks are kept and can be restored with a restart.
        vm.removeAttachment("content://ultronpro.shared/b.pdf")
        assertEquals(listOf("a.jpg", "c.png"), vm.ui.value.attachments.map { it.name })
        assertEquals(listOf(a, c), vm.ui.value.sharedDraft?.attachments)
        assertFalse(drafts.attachmentFile("b.pdf")!!.exists())
        assertTrue(drafts.attachmentFile("a.jpg")!!.exists())
        assertTrue(drafts.attachmentFile("c.png")!!.exists())
        assertEquals(listOf(a, c), SharedDraftStore(drafts.attachmentFile("a.jpg")!!.parentFile!!).read()?.attachments)

        // Send the remaining two attachments and clear all private copies.
        assertTrue(vm.send("Let's watch it together", ok))
        runCurrent()
        assertEquals(listOf(listOf("content://ultronpro.shared/a.jpg", "content://ultronpro.shared/c.png")), imported)
        assertEquals(listOf("start: read \n Annex: /workspace/inbox/a.jpg (2 B) \n Annex: /workspace/inbox/c.png (1 B)"), calls)
        assertNull(drafts.read())
        assertFalse(drafts.attachmentFile("a.jpg")!!.exists())
        assertFalse(drafts.attachmentFile("c.png")!!.exists())
    }

    @Test fun multiFilePendingSharePreservesWarningsOnConfirmAndProtectsAllDuringImport() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("p1.jpg")!!.writeBytes(byteArrayOf(1))
        drafts.attachmentFile("p2.pdf")!!.writeBytes(byteArrayOf(2))
        drafts.attachmentFile("n1.jpg")!!.writeBytes(byteArrayOf(3))
        val releaseImport = CompletableDeferred<Unit>()
        var bothExisted = false
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://ultronpro.shared/${it.fileName}" },
            importAttachments = { _, _ ->
                releaseImport.await()
                bothExisted = drafts.attachmentFile("p1.jpg")!!.exists() && drafts.attachmentFile("p2.pdf")!!.exists()
                ImportResult(listOf("/workspace/inbox/p1.jpg" to 1L, "/workspace/inbox/p2.pdf" to 1L), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()
        vm.input("Existing Inputs")

        val p1 = SharedDraftAttachment("p1.jpg", "p1.jpg", 1, photo = true)
        val p2 = SharedDraftAttachment("p2.pdf", "p2.pdf", 1, photo = false)
        val failure = com.wangzan101.ultronpro.cap.sandbox.AttachmentFailure(
            "bad.bin", com.wangzan101.ultronpro.cap.sandbox.AttachmentFailureReason.IO_ERROR,
        )
        assertTrue(vm.openSharedDraft(SharedDraft("", "New Dot", listOf(p1, p2)), inCurrentConversation = true, rejected = listOf(failure), overLimit = 1))
        assertNotNull(vm.ui.value.pendingSharedDraft)
        assertTrue(vm.confirmPendingSharedDraft())
        assertEquals(listOf("p1.jpg", "p2.pdf"), vm.ui.value.attachments.map { it.name })
        assertEquals(listOf(failure), vm.ui.value.rejectedAttachments)
        assertEquals(1, vm.ui.value.overLimit)

        // New session share is received during import of both files: two copies are being imported without being deleted earlier.
        assertTrue(vm.send("New Dot", ok))
        assertTrue(vm.ui.value.importing)
        val n1 = SharedDraftAttachment("n1.jpg", "n1.jpg", 1, photo = true)
        assertTrue(vm.openSharedDraft(SharedDraft("", "Overwrite", listOf(n1)), inCurrentConversation = true))
        assertTrue(drafts.attachmentFile("p1.jpg")!!.exists())
        assertTrue(drafts.attachmentFile("p2.pdf")!!.exists())

        releaseImport.complete(Unit)
        runCurrent()
        assertTrue(bothExisted)
        assertFalse(drafts.attachmentFile("p1.jpg")!!.exists())
        assertFalse(drafts.attachmentFile("p2.pdf")!!.exists())
        assertTrue(drafts.attachmentFile("n1.jpg")!!.exists())
    }

    // When you see the space, you turn it over, and before you turn it over, you start with one: the service put the service behind it
    // You can see in line in the conversation; this one starts and ends as usual after the mission
    private fun TestScope.raceVm(): ChatViewModel {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            shownTask = shown, activeConversations = active).also { runCurrent() }
        assertTrue(vm.send("Room reservations", ok))
        assertEquals(listOf("start: reservation room"), calls)
        val mine = vm.ui.value.conversationId!!
        // The mission starts first, and it shows in service: without this conversation
        active.value = listOf("remote")
        shown.value = "remote" to TaskState.Running(3, "Check the delivery")
        emit(TaskState.Running(3, "Check the delivery"))
        assertEquals("Room reservations", vm.ui.value.exchanges.single().goal)
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.single().status)
        // This one's behind it. The service shows its queue
        val queued = TaskState.Held(GateReason.queued("Line up: 1 missions ahead"))
        active.value = listOf("remote", mine)
        shown.value = mine to queued
        emit(queued)
        return vm
    }

    @Test fun messageQueuedBehindATaskStartedElsewhereStartsAfterIt() = runTest {
        val vm = raceVm()
        val mine = vm.ui.value.conversationId!!
        assertEquals(ExchangeStatus.Queued("Line up: 1 missions ahead"), vm.ui.value.exchanges.single().status)
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        // The mission is over. This one is out and running until it's over
        active.value = listOf(mine)
        shown.value = mine to TaskState.Running(1, "Synchronising folder failed: %s: %s", reason = "Synchronising folder failed: %s: %s")
        emit(TaskState.Running(1, "Synchronising folder failed: %s: %s", reason = "Synchronising folder failed: %s: %s"))
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.single().status)
        shown.value = mine to TaskState.Succeeded("It's set")
        emit(TaskState.Succeeded("It's set"))
        assertEquals("It's set", (vm.ui.value.exchanges.single().status as ExchangeStatus.Done).answer)
    }

    // Stop in line: just the one that stops this conversation, without a number
    @Test fun stopWhileQueuedInServiceCancelsOnlyThisMessage() = runTest {
        val vm = raceVm()
        val mine = vm.ui.value.conversationId!!
        vm.cancel()
        assertEquals("cancel@$mine", calls.last())
        assertFalse("cancel" in calls)
    }

    @Test fun historyLoadsWhenOpeningConversation() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("Check the weather", "SkyK0KT by Weather App", "succeeded"))
        store.append(id, Turn("Tickets", "The authentication code is not working", "failed"))
        store.append(id, Turn("Balance check", "Balance 10 dollar \n based on: Wallet Page", "unverified", note = "Block screens"))
        val vm = vm(store)
        vm.openConversation(id)
        val ex = vm.ui.value.exchanges
        assertEquals(listOf("Check the weather", "Tickets", "Balance check"), ex.map { it.goal })
        assertEquals(ExchangeStatus.Done("Balance 10", "Wallet Page", verified = false, note = "Block screens"), ex[2].status)
        assertEquals(ExchangeStatus.Done("Clear", "Weather App"), ex[0].status)
        assertEquals(ExchangeStatus.Failed("The authentication code is not working"), ex[1].status)

        vm.send("Check again", ok)
        assertEquals("start:, check again", calls.last())
        assertEquals(id, vm.ui.value.conversationId)
    }

    @Test fun confirmationCardShowsButtons() = runTest {
        val vm = vm()
        assertTrue(vm.send("I'll see you tomorrow", ok))
        emit(TaskState.Running(3, "Typing", "phone_type_text"))
        did(3, "act", "phone_type_text", "com.chat", "changed")
        val waiting = TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.send, "Zhang San", "See you tomorrow", null, "com.chat"))
        emit(waiting)
        val ex = vm.ui.value.exchanges.last()
        assertEquals(ExchangeStatus.NeedsConfirmation("You agree: Send", "On \n: Three \n content: see you tomorrow", ConfirmationNotifier.requestKey(waiting)), ex.status)
        assertEquals(StepState.Wait, ex.steps.last().state)
        assertEquals(PipMode.NeedsYou, vm.ui.value.pip.mode)
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        // Back to running after answering
        emit(TaskState.Running(4, "", null))
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.last().status)
    }

    @Test fun approveCallsAction() = runTest {
        val vm = vm()
        vm.send("Delete old photos", ok)
        emit(TaskState.Running(1, "Processing"))
        val id = vm.ui.value.conversationId
        // The card buttons carry the declaration they belong to, and only serve this conversation
        vm.approve(7)
        vm.decline(8)
        assertEquals(listOf("approve@$id:7", "decline@$id:8"), calls.drop(1))
    }

    @Test fun endedTaskCarriesItsRunId() = runTest {
        val endedRunId = MutableStateFlow<String?>("r-before")
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("Check the weather", "Clear", "succeeded", runId = "r-old"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, endedRunId = endedRunId, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation(id)
        assertEquals("r-old", vm.ui.value.exchanges.single().runId)

        vm.send("Power Check", ok)
        emit(TaskState.Running(1, "Look at that", "phone_observe"))
        assertNull(vm.ui.value.exchanges.last().runId) // I'm not giving it to the entrance while I'm running
        // The service will record the number of this one and finish the report
        endedRunId.value = "r-new"
        emit(TaskState.Succeeded("85%"))
        assertEquals("r-new", vm.ui.value.exchanges.last().runId)

        // The number of the next task arrives later: the one that has ended will not change accordingly.
        vm.send("Check again", ok)
        emit(TaskState.Running(1, "Look at that", "phone_observe"))
        endedRunId.value = "r-next"
        runCurrent()
        assertEquals("r-new", vm.ui.value.exchanges[1].runId)
        emit(TaskState.Failed("I didn't find it", FailKind.GaveUp))
        assertEquals("r-next", vm.ui.value.exchanges[2].runId)
        assertEquals("r-new", vm.ui.value.exchanges[1].runId)
    }

    // Stop: Stopped on the spot, emptyed out; the timescale is still being written "in the process of being organized" and written to be the answer of this round after the conversation
    @Test fun stoppedTurnShowsSummaryWhenItArrives() = runTest {
        val endedRunId = MutableStateFlow<String?>(null)
        val summarizing = MutableStateFlow<Set<String>>(emptySet())
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, endedRunId = endedRunId, summarizing = summarizing, io = testIo(), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation(id)
        vm.send("Look at four settings", ok)
        emit(TaskState.Running(1, "Look at that", "phone_launch_app"))
        vm.cancel()
        assertEquals("cancel@$id", calls.last())
        // The service is registered "in the process of "collating, numbering, closing, then "cancelled" round
        summarizing.value = setOf("r1")
        endedRunId.value = "r1"
        emit(TaskState.Cancelled)
        store.append(id, Turn("Look at four settings", "Canceled", "cancelled", runId = "r1"))
        runCurrent()
        assertEquals(ExchangeStatus.Cancelled(summarizing = true), vm.ui.value.exchanges.single().status)
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)

        store.updateTurn(id, "r1") { it.copy(outcome = "I've seen the Internet, blue teeth before I stopped; I've seen the show, the sound.") }
        runCurrent()
        summarizing.value = emptySet()
        runCurrent()
        val ex = vm.ui.value.exchanges.single()
        assertEquals(ExchangeStatus.Cancelled("I've seen the Internet, blue teeth before I stopped; I've seen the show, the sound."), ex.status)
        assertEquals("r1", ex.runId)
        // Reopening the conversation: Read the story from the one that's on the list
        vm.newConversation()
        vm.openConversation(id)
        assertEquals(ExchangeStatus.Cancelled("I've seen the Internet, blue teeth before I stopped; I've seen the show, the sound."), vm.ui.value.exchanges.single().status)
    }

    // "Closed" is not written (or nothing to say) "in the process of being processed" and is only left behind
    @Test fun stoppedTurnWithoutSummaryDropsTheHint() = runTest {
        val endedRunId = MutableStateFlow<String?>(null)
        val summarizing = MutableStateFlow<Set<String>>(emptySet())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), endedRunId = endedRunId, summarizing = summarizing, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.send("Watch Settings", ok)
        emit(TaskState.Running(1, "Look at that", "phone_launch_app"))
        summarizing.value = setOf("r2")
        endedRunId.value = "r2"
        emit(TaskState.Cancelled)
        assertEquals(ExchangeStatus.Cancelled(summarizing = true), vm.ui.value.exchanges.single().status)
        summarizing.value = emptySet()
        runCurrent()
        assertEquals(ExchangeStatus.Cancelled(), vm.ui.value.exchanges.single().status)
    }

    @Test fun conversationSwitchesKeepOwnAttachmentsAndCapability() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("First thing", "Okay", "succeeded"))
        store.append("b", Turn("Second thing", "Okay", "succeeded"))
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store,
            sandboxReady = MutableStateFlow(true),
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.openConversation("a")
        vm.attach(listOf("content://draft/a"))
        runCurrent()
        val pending = vm.ui.value.attachments
        assertEquals(listOf("content://draft/a"), pending.map { it.uri })

        vm.openConversation("b")
        assertTrue(vm.ui.value.attachEnabled)
        assertTrue(vm.ui.value.attachments.isEmpty())
        vm.openConversation("a")
        assertTrue(vm.ui.value.attachEnabled)
        assertEquals(pending, vm.ui.value.attachments)

        // The new dialogue has its own empty input box; neither equipment nor the original attachment to the dialogue can be lost.
        vm.newConversation()
        assertTrue(vm.ui.value.attachEnabled)
        assertTrue(vm.ui.value.attachments.isEmpty())
        vm.openConversation("a")
        assertTrue(vm.ui.value.attachEnabled)
        assertEquals(pending, vm.ui.value.attachments)
    }

    @Test fun partialAttachmentFailureKeepsDraftUntilFailedFileIsRemoved() = runTest {
        val sandbox = MutableStateFlow(false)
        val imported = mutableListOf<Pair<String, List<String>>>()
        val workspace = tmp.newFolder()
        val inbox = File(workspace, "inbox").apply { mkdir() }
        val existing = File(inbox, "Statement. csv").apply { writeText("Original Document") }
        val otherInbox = tmp.newFolder("other", "inbox")
        val otherFile = File(otherInbox, "Report (2).csv").apply { writeText("Another session") }
        val data = mapOf(
            "content://x/1" to ("Statement. csv" to "new".toByteArray()),
            "content://x/2" to ("big.iso" to ByteArray(9)),
            "content://x/3" to ("extra.txt" to ByteArray(1)),
        )
        val limits = AttachmentLimits(maxFileBytes = 8)
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = sandbox,
            importAttachments = { id, uris ->
                imported += id to uris
                Attachments.importBatch(
                    workspace, JVM_GATE, uris.asSequence().map { uri ->
                        val (name, bytes) = data.getValue(uri)
                        name to { bytes.inputStream() }
                    },
                    freeBytes = { Attachments.MIN_FREE }, workspaceBytes = { 0 }, limits = limits,
                )
            },
            describeAttachments = { uris ->
                uris.map { uri ->
                    val (name, bytes) = data.getValue(uri)
                    PendingAttachment(uri, name, bytes.size.toLong())
                }
            }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        // Sandbox not ready: no attachment button, no receipt
        assertFalse(vm.ui.value.attachEnabled)
        vm.attach(listOf("content://x/1"))
        runCurrent()
        assertTrue(vm.ui.value.attachments.isEmpty())

        sandbox.value = true
        runCurrent()
        assertTrue(vm.ui.value.attachEnabled)
        // Only above input box when selected, do not copy
        val selection = listOf("content://x/1", "content://x/2")
        vm.attach(selection)
        runCurrent()
        assertEquals(selection, vm.ui.value.attachments.map { it.uri })
        assertTrue(imported.isEmpty())

        // Both first-time dispatch and retest keep the draft and the reasons for the failure while cleaning up the newly created copy of the current round.
        vm.input("Let's get this together")
        val id = vm.ui.value.conversationId!!
        repeat(2) { attempt ->
            assertTrue(vm.send(vm.ui.value.input, ok))
            runCurrent()
            assertEquals(List(attempt + 1) { id to selection }, imported)
            assertTrue(calls.isEmpty())
            assertEquals("Let's get this together", vm.ui.value.input)
            assertEquals(selection, vm.ui.value.attachments.map { it.uri })
            assertEquals(listOf(AttachmentFailure("big.iso", AttachmentFailureReason.TOO_LARGE)), vm.ui.value.rejectedAttachments)
            assertFalse(vm.ui.value.importing)
            assertEquals(setOf(existing.name), inbox.list()!!.toSet())
        }

        // Sends the remaining attachments after the user has explicitly removed the failed entry.
        vm.removeAttachment("content://x/2")
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(id to listOf("content://x/1"), imported.last())
        val sent = File(inbox, "Report (2).csv")
        assertEquals(listOf("start: summarizes \n attachments: /workspace/inbox/${sent.name} (3 B)"), calls)
        assertEquals(setOf(existing.name, sent.name), inbox.list()!!.toSet())
        assertEquals("new", sent.readText())
        assertEquals("Original Document", existing.readText())
        assertEquals(setOf(otherFile.name), otherInbox.list()!!.toSet())
        assertEquals("Another session", otherFile.readText())
        assertTrue(vm.ui.value.attachments.isEmpty())
        assertTrue(vm.ui.value.input.isEmpty())
        assertTrue(vm.ui.value.rejectedAttachments.isEmpty())
        // This session is not attached to the mission itself (annex only goes directly to the new mission)
        emit(TaskState.Running(1, "I'm working on it"))
        vm.attach(listOf("content://x/3"))
        runCurrent()
        assertTrue(vm.ui.value.attachments.isEmpty())
    }

    @Test fun pickedFilesMixedWithWorkspaceAttachmentsImportTogetherAndKeepTheirOrder() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        val existing = "/workspace/inbox/existing.txt"
        val uris = listOf("content://files/a.txt", "content://files/b.txt")
        val imports = mutableListOf<List<String>>()
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(0)
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 2) }
        }
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store, branchWorkspace = workspace,
            sandboxReady = MutableStateFlow(true),
            importAttachments = { _, selected ->
                imports += selected
                ImportResult(selected.map { "/workspace/inbox/${it.substringAfterLast('/')}" to 1L }, emptyList())
            }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.openConversation(id)
        vm.attach(uris.take(1))
        runCurrent()
        vm.toggleAttachment(PendingAttachment("workspace:$id:$existing", "existing.txt", 2,
            workspaceConversationId = id, workspacePath = existing))
        vm.attach(uris.drop(1))
        runCurrent()

        assertTrue(vm.send("Let's get this together", ok))
        runCurrent()
        assertEquals(listOf(uris), imports)
        assertEquals(listOf("start:Let's get this together.\nAnnex:/workspace/inbox/a.txt(1 B)\nAnnex:$existing(2 B)\nAnnex:/workspace/inbox/b.txt(1 B)"),
            calls.filter { it.startsWith("start:") })
    }

    /** Copied but not sent out (the dialogue was changed, this dialogue started another task): the new copy is deleted, but the draft is kept; if you send it again, only one copy will be kept. */
    @Test fun copiedAttachmentsThatWereNotSentAreDiscardedSoResendLeavesOneCopy() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        val other = store.newConversation()
        val workspace = tmp.newFolder()
        val inbox = File(workspace, "inbox")
        var release = CompletableDeferred<Unit>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store,
            sandboxReady = MutableStateFlow(true),
            importAttachments = { _, uris ->
                val r = Attachments.importBatch(
                    workspace, JVM_GATE, uris.asSequence().map { "Statement. csv" to { "new".toByteArray().inputStream() } },
                    freeBytes = { Attachments.MIN_FREE }, workspaceBytes = { 0 }, limits = AttachmentLimits(),
                )
                release.await()
                r
            },
            describeAttachments = { uris -> uris.map { PendingAttachment(it, "Statement. csv", 3L) } },
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.openConversation(id)
        vm.attach(listOf("content://x/1"))
        runCurrent()
        vm.input("Summary")

        // Switch to another conversation during reproduction: no copy deleted; drafts and attachments selected both when returned
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("Statement. csv"), inbox.list()!!.toList())
        vm.openConversation(other)
        release.complete(Unit)
        runCurrent()
        assertTrue(calls.none { it.startsWith("start:") })
        assertTrue(inbox.list()!!.isEmpty())
        vm.openConversation(id)
        runCurrent()
        assertEquals("Summary", vm.ui.value.input)
        assertEquals(listOf("content://x/1"), vm.ui.value.attachments.map { it.uri })

        // This conversation started another mission during the copying (without taking over the front desk): Same thing, no copy, no copy
        release = CompletableDeferred()
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        startedIn = id
        emit(TaskState.Running(1, "I'm working on it"))
        release.complete(Unit)
        runCurrent()
        assertTrue(calls.none { it.startsWith("start:") })
        assertTrue(inbox.list()!!.isEmpty())
        assertEquals(listOf("content://x/1"), vm.ui.value.attachments.map { it.uri })

        // Send after the task is completed: send it out, there is only one copy in the workspace
        emit(TaskState.Succeeded("Okay"))
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("start: Summary \n Annex: /workspace/inbox/ Statement.csv(3 B)"), calls.filter { it.startsWith("start:") })
        assertEquals(listOf("Statement. csv"), inbox.list()!!.toList())
    }

    @Test fun attachmentsAloneCanBeSent() = runTest {
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true),
            importAttachments = { _, _ -> com.wangzan101.ultronpro.cap.sandbox.ImportResult(listOf("/workspace/inbox/a.jpg" to 3L * 1024 * 1024), emptyList()) }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        assertTrue(vm.toggleAttachment(PendingAttachment("content://m/1", "a.jpg", 1L)))
        assertTrue(vm.send("", ok))
        runCurrent()
        assertEquals(listOf("start: Annex: /workspace/inbox/a.jpg (3.0 MB)"), calls)
    }

    @Test fun failedImportWithTextKeepsDraftAndCanBeRetried() = runTest {
        var fails = true
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true),
            importAttachments = { _, _ ->
                if (fails) throw java.io.IOException("read failed")
                ImportResult(listOf("/workspace/inbox/a.pdf" to 1L), emptyList())
            }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.input("Analyse this file")
        vm.toggleAttachment(PendingAttachment("content://a", "a.pdf", 1L))
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertTrue(calls.isEmpty())
        assertEquals("Analyse this file", vm.ui.value.input)
        assertEquals(listOf("a.pdf"), vm.ui.value.attachments.map { it.name })
        assertEquals(listOf("a.pdf"), vm.ui.value.rejectedAttachments.map { it.name })
        fails = false
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("start: analyzes the \n attachment to this document: /workspace/inbox/a.pdf (1 B)"), calls)
        assertTrue(vm.ui.value.attachments.isEmpty())
    }

    @Test fun nothingIsSentWhenEveryAttachmentFailsAndThereAreNoWords() = runTest {
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true),
            importAttachments = { _, _ -> com.wangzan101.ultronpro.cap.sandbox.ImportResult(emptyList(), listOf("huge.mov")) }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.toggleAttachment(PendingAttachment("content://m/1", "huge.mov", 1L))
        vm.send("", ok)
        runCurrent()
        assertTrue(calls.isEmpty())
        assertTrue(vm.ui.value.exchanges.isEmpty())
        assertEquals(listOf("huge.mov"), vm.ui.value.rejectedAttachments.map { it.name })
    }

    @Test fun pickingPhotosStopsAtTheLimit() = runTest {
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true),
            describeAttachments = { uris -> uris.map { PendingAttachment(it, "p.jpg", 1L) } }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        repeat(AttachTray.LIMIT) { assertTrue(vm.toggleAttachment(PendingAttachment("content://m/$it", "p.jpg", 1L))) }
        assertFalse(vm.toggleAttachment(PendingAttachment("content://m/x", "p.jpg", 1L)))
        // One more and then it's canceled
        assertTrue(vm.toggleAttachment(PendingAttachment("content://m/0", "p.jpg", 1L)))
        assertEquals(AttachTray.LIMIT - 1, vm.ui.value.attachments.size)
        vm.attach(listOf("content://f/1", "content://f/2"))
        runCurrent()
        assertEquals(AttachTray.LIMIT, vm.ui.value.attachments.size)
        assertEquals(1, vm.ui.value.overLimit)
        vm.dismissRejected()
        assertEquals(0, vm.ui.value.overLimit)
    }

    @Test fun sharedFilesShowOnTheLiveExchangeAndAreRestored() = runTest {
        val files = MutableStateFlow<List<com.wangzan101.ultronpro.cap.sandbox.SharedFile>>(emptyList())
        val store = ConversationStore(tmp.newFolder())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, sharedFiles = files, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.send("Export Table", ok)
        emit(TaskState.Running(1, "Collapse"))
        val f = com.wangzan101.ultronpro.cap.sandbox.SharedFile("Table xlsx", 5000, "Download/ULTRON-PRO/ Table. xlsx", "content://media/1")
        files.value = listOf(f)
        runCurrent()
        assertEquals(listOf(f), vm.ui.value.exchanges.last().files)
        emit(TaskState.Succeeded("Okay, \n based: Exported"))
        assertEquals(listOf(f), vm.ui.value.exchanges.last().files)

        val id = vm.ui.value.conversationId!!
        store.append(id, Turn("Export Table", "Okay", "succeeded"), listOf(f))
        vm.openConversation(id)
        assertEquals(listOf(f), vm.ui.value.exchanges.single().files)
    }

    @Test fun sizeLabels() {
        assertEquals("12 B", ChatViewModel.sizeLabel(12))
        assertEquals("2 KB", ChatViewModel.sizeLabel(2048))
        assertEquals("1.5 MB", ChatViewModel.sizeLabel(1_572_864))
    }

    // ---- Multiple dialogue tasks run simultaneously ----
    private val shown = MutableStateFlow<Pair<String, TaskState>?>(null)
    private val active = MutableStateFlow<List<String>>(emptyList())

    private fun TestScope.parallelVm(
        store: ConversationStore,
        files: MutableStateFlow<List<com.wangzan101.ultronpro.cap.sandbox.SharedFile>> = MutableStateFlow(emptyList()),
        sandbox: MutableStateFlow<Boolean> = MutableStateFlow(false),
    ) = ChatViewModel(
        backgroundScope, state, stage, actions, store,
        shownTask = shown, activeConversations = active, runGoal = { if (it == "b") "Check the delivery" else null },
        sharedFiles = files, sandboxReady = sandbox,
    ).also { runCurrent() }

    private fun TestScope.show(conversationId: String, s: TaskState) {
        shown.value = conversationId to s
        runCurrent()
    }

    /** Delete this dialogue on the screen: replace it with a new empty dialogue on the spot, no longer list it in the side column, and leave the deletion to the background. */
    @Test fun deletingTheOpenConversationShowsAFreshOne() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.append("b", Turn("Tickets", "Okay", "succeeded"))
        val removed = mutableListOf<String>()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, removeConversation = { removed += it; store.delete(it) }, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation("a")
        assertEquals(1, vm.ui.value.exchanges.size)

        vm.deleteConversation("a")
        runCurrent()
        assertEquals(listOf("a"), removed)
        assertEquals(setOf("a"), vm.deleted.value)
        assertTrue(vm.ui.value.conversationId != "a")
        assertTrue(vm.ui.value.exchanges.isEmpty())
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)

        // Deleted conversation: Still on the screen
        vm.openConversation("b")
        vm.deleteConversation("x")
        runCurrent()
        assertEquals("b", vm.ui.value.conversationId)
        assertEquals(listOf("Tickets"), vm.ui.value.exchanges.map { it.goal })
    }

    /** Batch deletion: Delete several items together, and progress one by one; if one item cannot be deleted, the following items will not be blocked, and finally several items will fail. */
    @Test fun deletingABatchReportsProgressAndFailures() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        listOf("a", "b", "c").forEach { store.append(it, Turn("Problem $it", "Okay", "succeeded")) }
        val blocker = java.io.File(dir, "b.json.tmp")
        assertTrue(blocker.mkdir())
        val removed = mutableListOf<String>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store,
            removeConversation = { id ->
                store.delete(id)
                removed += id
            }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }

        vm.deleteConversations(listOf("a", "b", "c"))
        // Remove the sidebar from the field after submission, and not wait for the backstage to be deleted
        assertEquals(setOf("a", "b", "c"), vm.deleted.value)
        assertEquals(DeleteBatch(3, 0, 0), vm.deleteBatch.value)

        runCurrent()
        assertEquals(listOf("a", "c"), removed)
        assertEquals(setOf("a", "c"), vm.deleted.value)
        assertEquals(listOf("b"), store.list().map { it.id })
        assertEquals(DeleteBatch(3, 3, 1), vm.deleteBatch.value)
        assertTrue(vm.deleteBatch.value!!.finished)

        assertTrue(blocker.delete())
        vm.deleteConversations(listOf("b"))
        runCurrent()
        assertEquals(listOf("a", "c", "b"), removed)
        assertTrue(store.list().isEmpty())
        assertEquals(DeleteBatch(1, 1, 0), vm.deleteBatch.value)
        vm.clearDeleteBatch()
        assertNull(vm.deleteBatch.value)
    }

    /** Rename the sidebar and top it: Save it, and the sidebar is reset with the saving (top in the "top" section, most recently in front of the top); deleted conversations are not changed. */
    @Test fun renameAndPinReorderTheDrawer() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.append("b", Turn("Tickets", "Okay", "succeeded"))
        store.append("c", Turn("- Write a weekly", "Okay", "succeeded"))
        var now = 1_000L
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, clock = { now }, removeConversation = { store.delete(it) }, shownTask = shown, activeConversations = active).also { runCurrent() }
        fun sections() = drawerSections(store.list(), CurrentConversation(null, false, "", ""), emptyList(), vm::runningGoal, 0L)

        vm.renameConversation("b", " The ticket home ")
        vm.setPinned("c", true)
        now = 2_000L
        vm.setPinned("b", true)
        val s = sections()
        assertEquals(listOf("The ticket home", "- Write a weekly"), s.pinned.map { it.title })
        assertEquals(listOf("a"), s.recent.map { it.id })

        vm.setPinned("b", false)
        assertEquals(listOf("c"), sections().pinned.map { it.id })
        assertEquals(setOf("a", "b"), sections().recent.mapNotNull { it.id }.toSet())

        vm.deleteConversation("c")
        runCurrent()
        vm.renameConversation("c", "I shouldn't have written it")
        vm.setPinned("c", true)
        assertNull(store.title("c"))
        assertNull(store.pinnedAt("c"))
    }

    /** Someone has saved the deleted conversation again (the suspension capsule then says in that number): Relist it in the sidebar. */
    @Test fun aDeletedConversationThatIsWrittenAgainIsListedAgain() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, removeConversation = { store.delete(it) }, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.deleteConversation("a")
        runCurrent()
        assertEquals(setOf("a"), vm.deleted.value)
        store.append("a", Turn("Again", "Okay", "succeeded"))
        runCurrent()
        assertTrue(vm.deleted.value.isEmpty())
    }

    /** Delete the on-screen dialogue of the running task: no longer follow that task, and its subsequent status will not be included in the new dialogue. */
    @Test fun deletingARunningOpenConversationStopsFollowingIt() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = parallelVm(store)
        vm.switchTo("a")
        assertTrue(vm.send("Set Version Number", ok))
        active.value = listOf("a")
        show("a", TaskState.Running(1, "Open Settings"))
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)

        vm.deleteConversation("a")
        runCurrent()
        val fresh = vm.ui.value.conversationId
        assertTrue(fresh != null && fresh != "a")
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)
        assertFalse(vm.ui.value.pip.visible)
        show("a", TaskState.Running(2, "Look at the screen"))
        show("a", TaskState.Cancelled)
        assertTrue(vm.ui.value.exchanges.isEmpty())
        assertEquals(fresh, vm.ui.value.conversationId)
    }

    // The conversation that was sent to the front desk does not appear directly on the interface: it's all the chats it belongs to from which entrance it opens; the chat is also in the sidebar "in progress" and what is written below
    @Test fun deskChildAlwaysShownAsItsParent() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("p", Turn("Cheaper than what?", "I'll compare", "desk"))
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.setDeskParent("b", "p")
        val vm = parallelVm(store)
        val opens: List<(String) -> Unit> = listOf(
            vm::switchTo, vm::openConversation,
            { id -> vm.openConversationAt(id, ChatTarget.Message(0, null)) },
        )
        opens.forEach { open ->
            vm.switchTo("a")
            open("b")
            assertEquals("p", vm.ui.value.conversationId)
            assertEquals(CurrentChat.Open("p"), store.currentChat())
        }
        vm.switchTo("a")
        active.value = listOf("b")
        runCurrent()
        assertEquals(listOf("p"), vm.otherRunning.value)
        val sections = drawerSections(store.list(), CurrentConversation("a", false, "Check the weather", ""), vm.otherRunning.value, vm::runningGoal, 0L,
            otherSubtitle = { id -> deskWorkLine(id, vm.runningByShown.value, vm::runningGoal) })
        assertEquals(listOf("p"), sections.running.map { it.id })
        assertEquals(listOf("Check the delivery"), sections.running.map { it.subtitle })
        assertEquals(0, vm.branchTurn("r0"))
        // Just cut back to the chat, and the taskboard is not connected and can't be branched.
        vm.switchTo("p")
        assertNull(vm.branchTurn("r0"))
        assertNull(vm.retryTurn("u0"))
        // This is the chat on the screen: not "other conversation is running," but it's on its own
        runCurrent()
        assertEquals(emptyList<String>(), vm.otherRunning.value)
        assertEquals("Check the delivery", deskWorkLine("p", vm.runningByShown.value, vm::runningGoal))
    }

    @Test fun otherRunningExcludesCurrent() = runTest {
        val vm = parallelVm(ConversationStore(tmp.newFolder()))
        vm.switchTo("a")
        active.value = listOf("a", "b", "c")
        runCurrent()
        assertEquals(listOf("b", "c"), vm.otherRunning.value)
        vm.switchTo("b")
        runCurrent()
        assertEquals(listOf("a", "c"), vm.otherRunning.value)
    }

    @Test fun switchToLoadsThatConversation() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("b", Turn("Check the weather", "SkyK0KT by Weather App", "succeeded"))
        val vm = parallelVm(store)
        // Dialogue a mission running
        vm.switchTo("a")
        assertTrue(vm.send("Set Version Number", ok))
        show("a", TaskState.Running(1, "Open Settings"))
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)

        // b has a running mission: cut through and let the service show it, and put it in history and take it to its current state
        active.value = listOf("a", "b")
        show("b", TaskState.Running(2, "Look at the screen"))
        vm.switchTo("b")
        assertEquals("b", vm.ui.value.conversationId)
        assertTrue("show:b" in calls)
        assertEquals(listOf("Check the weather", "Check the delivery"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.last().status)
        // The status of a does not enter the conversation of b
        show("a", TaskState.Succeeded("done"))
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.last().status)

        // Screen is a b: job to stop sending b only without changing the display
        calls.clear()
        vm.cancel()
        assertEquals(listOf("cancel@b"), calls)

        // New conversations without a mandate: other missions can start new ones without emptying services
        vm.newConversation()
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)
        assertTrue(vm.send("New Alarm Bell", ok))
        assertEquals("start: New Alarm", calls.last())
    }

    /** Change the conversation and rebuild the whole ChatUi: The device supports attachment capabilities, which do not change with the conversation. The plus sign cannot be lost after switching the conversation once. */
    @Test fun switchToKeepsAttachmentsEnabled() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("b", Turn("Check the weather", "Clear", "succeeded"))
        val vm = parallelVm(store, sandbox = MutableStateFlow(true))
        assertTrue(vm.ui.value.attachEnabled)

        // I'll cut between the free conversations
        vm.switchTo("a")
        assertTrue(vm.ui.value.attachEnabled)
        vm.switchTo("b")
        assertTrue(vm.ui.value.attachEnabled)

        //Cut to another conversation while the task is running
        vm.switchTo("a")
        assertTrue(vm.send("Set Version Number", ok))
        show("a", TaskState.Running(1, "Open Settings"))
        vm.switchTo("b")
        assertTrue(vm.ui.value.attachEnabled)
    }

    private val learnCalls = mutableListOf<String>()
    private val savedNotes = mutableListOf<com.wangzan101.ultronpro.memory.RunNotes>()
    private val learning = object : LearningActions {
        override suspend fun undo(token: String): Boolean { learnCalls += "undo:$token"; return token != "expired" }
        override fun viewSkill(draftId: String) { learnCalls += "view:$draftId" }
        override suspend fun restoreSkill(name: String) { learnCalls += "restore:$name" }
        override suspend fun deleteSkill(name: String) { learnCalls += "delete:$name" }
        override suspend fun save(notes: com.wangzan101.ultronpro.memory.RunNotes) { savedNotes += notes }
    }
    private val notesFlow = MutableStateFlow<Map<String, com.wangzan101.ultronpro.memory.RunNotes>>(emptyMap())
    private fun item(id: String, content: String) = com.wangzan101.ultronpro.core.learn.memory.MemoryItem(
        id, com.wangzan101.ultronpro.core.learn.memory.MemoryKind.preference, content, emptyList(),
        com.wangzan101.ultronpro.core.learn.memory.MemorySource("manual", atMs = 0), com.wangzan101.ultronpro.core.learn.memory.MemoryStatus.active, createdAt = 0, updatedAt = 0,
    )
    private val items = MutableStateFlow(listOf(item("a", "The user order no cilantro"), item("b", "The user drinks coffee without sugar"), item("p1", "We'll have to make a deal")))

    private fun TestScope.vmWithHistory(): ChatViewModel {
        val store = ConversationStore(tmp.newFolder())
        store.append("c1", Turn("Takeout", "& Type of \n", "succeeded", runId = "r1"))
        return ChatViewModel(backgroundScope, state, stage, actions, store, runNotes = notesFlow, learning = learning, memoryItems = items, shownTask = shown, activeConversations = active).also {
            runCurrent(); it.openConversation("c1"); runCurrent()
        }
    }

    private val remembered = com.wangzan101.ultronpro.core.learn.memory.MemoryNote(com.wangzan101.ultronpro.core.learn.memory.NoteKind.added, "a", "t1", null)

    @Test fun memoryNotesShownUnderResult() = runTest {
        val vm = vmWithHistory()
        notesFlow.value = mapOf("r1" to com.wangzan101.ultronpro.memory.RunNotes("c1", "r1", listOf(remembered)))
        runCurrent()
        val note = vm.ui.value.exchanges.single().memoryNotes.single()
        assertEquals("Remember: the user order no cilantro", vm.noteText(note))
        // The article is deleted and reads "a deleted memory."
        items.value = items.value.filter { it.id != "a" }
        assertEquals("Remember: a memory that has been deleted", vm.noteText(note))
        // Read back from the round that was saved when reopening the conversation (species and numbers only)
        val store = ConversationStore(tmp.newFolder())
        store.append("c2", Turn("Takeout", "ok", "succeeded", runId = "r2", memoryNotes = listOf(remembered), usedMemory = listOf("a")))
        val vm2 = ChatViewModel(backgroundScope, state, stage, actions, store, shownTask = shown, activeConversations = active).also { runCurrent(); it.openConversation("c2"); runCurrent() }
        assertEquals(listOf(remembered), vm2.ui.value.exchanges.single().memoryNotes)
    }

    @Test fun undoRemovesNote() = runTest {
        val vm = vmWithHistory()
        val expired = remembered.copy(undoToken = "expired")
        notesFlow.value = mapOf("r1" to com.wangzan101.ultronpro.memory.RunNotes("c1", "r1", listOf(remembered, expired)))
        runCurrent()
        vm.undoNote("r1", remembered); runCurrent()
        assertEquals(listOf("undo:t1"), learnCalls)
        assertEquals(listOf(expired), vm.ui.value.exchanges.single().memoryNotes)
        // The token is invalid: Undo it without deleting the hint
        vm.undoNote("r1", expired); runCurrent()
        assertEquals(listOf(expired.copy(undoToken = null)), vm.ui.value.exchanges.single().memoryNotes)
        assertEquals(listOf(expired.copy(undoToken = null)), savedNotes.last().memoryNotes)
    }

    @Test fun usedMemoryCountShown() = runTest {
        val vm = vmWithHistory()
        notesFlow.value = mapOf("r1" to com.wangzan101.ultronpro.memory.RunNotes("c1", "r1", usedMemory = listOf("a", "b")))
        runCurrent()
        val ex = vm.ui.value.exchanges.single()
        assertEquals(listOf("The user order no cilantro", "The user drinks coffee without sugar"), vm.usedMemoryTexts(ex.usedMemory))
        // Do not list after all is cleared (with this interface not showing "n memory used")
        items.value = emptyList()
        assertTrue(vm.usedMemoryTexts(ex.usedMemory).isEmpty())
    }

    @Test fun suspendedSkillRestoreAndView() = runTest {
        val vm = vmWithHistory()
        val learned = com.wangzan101.ultronpro.core.learn.skills.SkillNote("ULTRON-PRO has learned a skill: to send a tweet", draftId = "d1")
        val suspended = com.wangzan101.ultronpro.core.learn.skills.SkillNote("This technique has been inoperable lately", suspended = "wechat-msg")
        notesFlow.value = mapOf("r1" to com.wangzan101.ultronpro.memory.RunNotes("c1", "r1", skillNotes = listOf(learned, suspended)))
        runCurrent()
        vm.viewSkill(learned)
        vm.restoreSkill("r1", suspended); runCurrent()
        assertEquals(listOf("view:d1", "restore:wechat-msg"), learnCalls)
        assertEquals(listOf(learned), vm.ui.value.exchanges.single().skillNotes)
    }

    // Press the button in a non-taught conversation, never fall on another conversation; the button is on that moment
    @Test fun buttonsInConversationWithoutRunGoNowhere() = runTest {
        val vm = parallelVm(ConversationStore(tmp.newFolder()))
        active.value = listOf("a")
        show("a", TaskState.WaitingInput("Which one?", null))
        vm.switchTo("b")
        calls.clear()
        vm.cancel(); vm.resume(); vm.answer("First"); vm.approve(7)
        assertTrue(calls.isEmpty())

        vm.switchTo("a")
        calls.clear()
        vm.resume()
        vm.switchTo("b")
        assertEquals(listOf("resume@a"), calls.filter { "@" in it })
    }

    // Take over the process of dialogue only with the task of holding the dialogue; clear it when it's not
    @Test fun takeoverStageFollowsScreenConversation() = runTest {
        val vm = parallelVm(ConversationStore(tmp.newFolder()))
        active.value = listOf("a")
        vm.switchTo("a")
        show("a", TaskState.WaitingTakeover("login", "Please log in"))
        stage.value = Takeover.Stage.HandedOver
        runCurrent()
        assertEquals(Takeover.Stage.HandedOver, vm.ui.value.takeoverStage)
        vm.switchTo("b")
        assertEquals(Takeover.Stage.None, vm.ui.value.takeoverStage)
        stage.value = Takeover.Stage.Waiting
        runCurrent()
        assertEquals(Takeover.Stage.None, vm.ui.value.takeoverStage)
        vm.newConversation()
        assertEquals(Takeover.Stage.None, vm.ui.value.takeoverStage)
    }

    // The exported document is as separate as the success criteria for each mission: the service shows the task of another dialogue without the card on the screen for this dialogue
    @Test fun sharedFilesFollowScreenConversation() = runTest {
        val files = MutableStateFlow<List<com.wangzan101.ultronpro.cap.sandbox.SharedFile>>(emptyList())
        val vm = parallelVm(ConversationStore(tmp.newFolder()), files)
        active.value = listOf("a", "b")
        vm.switchTo("a")
        show("a", TaskState.Running(1, "Collapse"))
        val mine = com.wangzan101.ultronpro.cap.sandbox.SharedFile("a.csv", 1, "Download/ULTRON-PRO/a.csv", "content://media/1")
        files.value = listOf(mine)
        runCurrent()
        assertEquals(listOf(mine), vm.ui.value.exchanges.last().files)
        show("b", TaskState.Running(1, "Check the delivery"))
        files.value = listOf(com.wangzan101.ultronpro.cap.sandbox.SharedFile("b.csv", 1, "Download/ULTRON-PRO/b.csv", "content://media/2"))
        runCurrent()
        assertEquals(listOf(mine), vm.ui.value.exchanges.last().files)
    }

    // Every conversation card uses its own running number, regardless of which task the service was showing
    @Test fun endedCardUsesItsConversationsRunId() = runTest {
        val ended = MutableStateFlow<Map<String, String?>>(emptyMap())
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            endedRunId = MutableStateFlow("r-shown-other"), endedRunIds = ended,
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.switchTo("a")
        assertTrue(vm.send("Set Version Number", ok))
        show("a", TaskState.Running(1, "Open Settings"))
        // The mission of the dialogue is over. It's only in its own name
        ended.value = mapOf("b" to "r-b")
        runCurrent()
        assertNull(vm.ui.value.exchanges.last().runId)
        ended.value = mapOf("b" to "r-b", "a" to "r-a")
        show("a", TaskState.Succeeded("12"))
        assertEquals("r-a", vm.ui.value.exchanges.last().runId)
    }

    // When you run, put up the running number ("run process" on the spot) and use the conversation on the card, not the one in the service display
    @Test fun runningCardUsesItsOwnConversationsLiveRunId() = runTest {
        val live = mutableMapOf<String, String>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            endedRunIds = MutableStateFlow(mapOf("a" to "r-a")), liveRunId = { live[it] },
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.switchTo("a")
        assertTrue(vm.send("Set Version Number", ok))
        live["b"] = "r-b"
        show("a", TaskState.Running(0, "I'm getting ready"))
        assertNull("The task of this conversation is not assigned to a number: no other conversation", vm.ui.value.exchanges.last().runId)
        live["a"] = "r-a"
        show("a", TaskState.Running(1, "Open Settings"))
        assertEquals("r-a", vm.ui.value.exchanges.last().runId)
        show("a", TaskState.Succeeded("12"))
        assertEquals("r-a", vm.ui.value.exchanges.last().runId)
    }

    // A conversation task is running: a second conversation can be opened in a new conversation
    @Test fun newConversationStartsAnotherTaskWhileOneRuns() = runTest {
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        assertTrue(vm.send("Set Version Number", ok))
        assertEquals("start: version number", calls.last())
        val first = vm.ui.value.conversationId
        active.value = listOf(first!!)
        runCurrent()
        // The new conversation can go on with the second
        vm.newConversation()
        assertTrue(vm.ui.value.conversationId != first)
        assertTrue(vm.send("New Alarm Bell", ok))
        assertEquals("start: New Alarm", calls.last())
    }

    // If you get a run-off conversation, you'll let the service show it
    @Test fun openingARunningConversationShowsItsTask() = runTest {
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        active.value = listOf("b")
        runCurrent()
        vm.openConversation("b")
        assertTrue("show:b" in calls)
    }

    // Whether screens are in each mission is not included in this card when it shows another conversation
    @Test fun otherConversationsScreenStaysOut() = runTest {
        val screen = MutableStateFlow(true)
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), screenOpen = screen,
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.switchTo("a")
        // The task of the dialogue is on screen: the new task is not on screen, not in the drawings
        assertTrue(vm.send("Set Version Number", ok))
        assertFalse(vm.ui.value.pip.visible)
        show("b", TaskState.Running(1, "Look at the screen"))
        runCurrent()
        show("a", TaskState.Running(1, "Open Settings"))
        runCurrent()
    }

    // The interface is immediately distributed: service is changed and the status is sent in on the spot. Cutting and retrieving a running conversation, and then you can get a new one
    // The answer to that question, the steps (including the time of removal), the document must be there, and no other word should be added
    @Test fun switchingBackRestoresTheRunningExchange() = runTest {
        val runStates = mapOf("a" to MutableStateFlow<TaskState>(TaskState.Running(0, "")), "b" to MutableStateFlow<TaskState>(TaskState.Running(0, "")))
        val fileA = com.wangzan101.ultronpro.cap.sandbox.SharedFile("a.csv", 1, "Download/ULTRON-PRO/a.csv", "content://media/1")
        val runFiles = mapOf("a" to listOf(fileA), "b" to emptyList())
        val goals = mapOf("a" to "First assignment", "b" to "Second assignment")
        val files = MutableStateFlow<List<com.wangzan101.ultronpro.cap.sandbox.SharedFile>>(emptyList())
        // Same service: copy the document with a dialogue number when displaying
        val immediate = object : TaskActions by actions {
            override fun show(conversationId: String) {
                files.value = runFiles.getValue(conversationId)
                shown.value = conversationId to runStates.getValue(conversationId).value
            }
        }
        fun publish(c: String, s: TaskState) {
            runStates.getValue(c).value = s
            if (shown.value?.first == c) shown.value = c to s
        }
        val ui = kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler))
        val vm = ChatViewModel(
            ui, state, stage, immediate, ConversationStore(tmp.newFolder()),
            shownTask = shown, activeConversations = active, runGoal = goals::get, runState = runStates::get,
            sharedFiles = files,
        )
        vm.switchTo("a")
        assertTrue(vm.send("First assignment", ok))
        active.value = listOf("a")
        immediate.show("a")
        publish("a", TaskState.Running(1, "Open Settings", "phone_launch_app"))

        // Cutting to untamed b on second mission: the question of a stops to the side, a goes on
        vm.switchTo("b")
        assertTrue(vm.send("Second assignment", ok))
        active.value = listOf("a", "b")
        immediate.show("b")
        publish("b", TaskState.Running(1, "Look at the screen"))
        publish("a", TaskState.Running(2, "Dot Version Number", "phone_tap", reason = "Dot Version Number"))
        assertEquals("Second assignment", vm.ui.value.exchanges.last().goal)

        vm.switchTo("a")
        val ex = vm.ui.value.exchanges.last()
        assertEquals("First assignment", ex.goal)
        assertEquals(listOf(fileA), ex.files)
        // Keep in mind the progress of a during the cut
        assertEquals("Dot Version Number", ex.line)
        assertEquals(ExchangeStatus.Working, ex.status)
        assertEquals(1, vm.ui.value.exchanges.size)
    }

    @Test fun withdrawRemovesOnlyTheUnprocessedMessage() = runTest {
        val vm = vm()
        vm.send("Current Task", ok)
        emit(TaskState.Running(1, "I'm working on it"))
        steerFlow.value = listOf(SteerNote("s1", "Undo that", SteerState.Pending), SteerNote("s2", "Leave that", SteerState.Pending))
        runCurrent()
        assertTrue(vm.withdrawSteer("s1"))
        assertEquals(listOf(SteerState.Withdrawn, SteerState.Pending), vm.ui.value.exchanges.single().steers.map { it.state })
        assertFalse(vm.withdrawSteer("s1"))
        assertEquals(1, calls.count { it == "withdraw:s1" })
        assertEquals("Leave that", vm.ui.value.exchanges.single().steers.last().text)
    }

    @Test fun queuedTrayFollowsStoreAndHidesClaimedAndFallback() = runTest {
        val vm = vm()
        vm.send("Current Task", ok)
        emit(TaskState.Running(1, "I'm working on it"))
        followUpFlow.value = listOf(QueuedFollowUp("q1", vm.ui.value.conversationId!!, "Next"))
        runCurrent()
        val item = vm.ui.value.queued.single()
        // Service removal: Lines hidden
        followUpFlow.value = listOf(item.copy(claimed = true))
        runCurrent()
        assertTrue(vm.ui.value.queued.isEmpty())
        // fallback is not shown in line line (to the next item in the box line)
        followUpFlow.value = listOf(item.copy(claimed = false, source = QueuedSource.Fallback))
        runCurrent()
        assertTrue(vm.ui.value.queued.isEmpty())
        // The line of no conversation is not mixed in
        followUpFlow.value = listOf(item.copy(conversationId = "other"))
        runCurrent()
        assertTrue(vm.ui.value.queued.isEmpty())
    }

    @Test fun cancelAndEditQueuedUseTheServiceAndRestoreText() = runTest {
        val vm = vm()
        vm.send("Current Task", ok)
        emit(TaskState.Running(1, "I'm working on it"))
        val cid = vm.ui.value.conversationId!!
        followUpFlow.value = listOf(QueuedFollowUp("q1", cid, "Take back this sentence"))
        runCurrent()
        val id = vm.ui.value.queued.single().id
        assertEquals("Take back this sentence", vm.editQueued(id))
        assertTrue(vm.ui.value.queued.isEmpty())
        assertTrue(calls.contains("cancelQueued:$id"))

        followUpFlow.value = listOf(QueuedFollowUp("q2", cid, "Cancel this sentence"))
        runCurrent()
        val cancelId = vm.ui.value.queued.single().id
        assertTrue(vm.cancelQueued(cancelId))
        assertTrue(vm.ui.value.queued.isEmpty())
    }

    @Test fun stopKeepsExplicitQueue() = runTest {
        val vm = vm()
        vm.send("Current Task", ok)
        emit(TaskState.Running(1, "I'm working on it"))
        followUpFlow.value = listOf(QueuedFollowUp("q1", vm.ui.value.conversationId!!, "Next"))
        runCurrent()
        vm.cancel()
        assertEquals(listOf("Next"), vm.ui.value.queued.map { it.text })
    }


    @Test fun editingRestoresQuoteAndTextWithoutOverwritingAnotherQuote() = runTest {
        val vm = vm()
        vm.send("Current Task", ok)
        emit(TaskState.Running(1, "I'm working on it"))
        val quote = QuoteMessage.Quote(QuoteMessage.From.UltronPro, "It's raining tomorrow")
        steerFlow.value = listOf(SteerNote("s1", QuoteMessage.compose(quote, "Change that"), SteerState.Pending))
        runCurrent()
        vm.quote(QuoteMessage.From.You, "Writing Quotes")
        assertNull(vm.editSteer("s1"))
        vm.clearQuote()
        assertEquals("Change that", vm.editSteer("s1"))
        assertEquals(QuoteMessage.Quotes(QuoteMessage.From.UltronPro, listOf(QuoteMessage.AnnotatedQuote("It's raining tomorrow"))), vm.ui.value.quote)
        assertEquals(SteerState.Withdrawn, vm.ui.value.exchanges.single().steers.single().state)
    }

    @Test fun failedWithdrawalDoesNotPretendTheModelMissedTheMessage() = runTest {
        val vm = vm()
        vm.send("Current Task", ok)
        emit(TaskState.Running(1, "I'm working on it"))
        steerFlow.value = listOf(SteerNote("s1", "The model just got removed", SteerState.Pending))
        runCurrent()
        canWithdraw = false
        assertNull(vm.editSteer("s1"))
        assertEquals(SteerState.Pending, vm.ui.value.exchanges.single().steers.single().state)
        assertNull(vm.ui.value.quote)
        steerFlow.value = listOf(SteerNote("s1", "The model just got removed", SteerState.Joined))
        runCurrent()
        assertFalse(vm.withdrawSteer("s1"))
        assertEquals(SteerState.Joined, vm.ui.value.exchanges.single().steers.single().state)
    }

    // The computer additions are also shown in the conversation, but the long-duration withdrawal, editing, direct transfer and no service
    @Test fun remoteSteersOfferNoWithdrawOrEdit() = runTest {
        val vm = vm()
        vm.send("Current Task", ok)
        emit(TaskState.Running(1, "I'm working on it"))
        val local = "s1"
        steerFlow.value = listOf(SteerNote(local, "Cell phone plug in", SteerState.Received), SteerNote("r", "Computer Add", SteerState.Received, remote = true))
        runCurrent()
        val exchanges = vm.ui.value.exchanges
        assertEquals(listOf(false, true), exchanges.single().steers.map { it.remote })
        assertNull(withdrawableSteer(exchanges, "m0-r"))
        assertEquals(local, withdrawableSteer(exchanges, "m0-$local")?.id)
        assertFalse(vm.withdrawSteer("r"))
        assertNull(vm.editSteer("r"))
        assertFalse(calls.any { it == "withdraw:r" })
        assertEquals(SteerState.Received, vm.ui.value.exchanges.single().steers.last().state)
    }

    // The suspension capsule is also shown in the dialogue with screens, browser pages and page descriptions: the editor will put the original tag in the input box, only withdraw it, not edit it
    @Test fun steersWithAScreenOrAPageCanOnlyBeWithdrawn() = runTest {
        val vm = vm()
        vm.send("Current Task", ok)
        emit(TaskState.Running(1, "I'm working on it"))
        val screen = UserScreenMessage.compose("s1", "What's this button for?")
        val page = AttachedPage.compose(AttachedPage.Page("https://example.com/a", "Title", "Selected Paragraph"), "What does that mean?")
        steerFlow.value = listOf(SteerNote("s", screen, SteerState.Received), SteerNote("p", page, SteerState.Received))
        runCurrent()
        assertEquals("s", withdrawableSteer(vm.ui.value.exchanges, "m0-s")?.id)
        assertFalse(editableSteer(screen))
        assertFalse(editableSteer(page))
        assertNull(vm.editSteer("s"))
        assertNull(vm.editSteer("p"))
        assertFalse(calls.any { it.startsWith("withdraw:") })
        assertTrue(vm.withdrawSteer("p"))
        assertEquals(listOf(SteerState.Received, SteerState.Withdrawn), vm.ui.value.exchanges.single().steers.map { it.state })
        // Only words and references can be edited as they are
        assertTrue(editableSteer("Change that"))
        assertTrue(editableSteer(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, "It's raining tomorrow"), "Change that")))
    }

    // If the task is inserted elsewhere when running (suspended capsule, etc.), it will be hung under this question and answer; the destination will be reported back by the service
    @Test fun steerFromElsewhereShowsWhereItWent() = runTest {
        val vm = vm()
        vm.send("Book tomorrow's conference room", ok)
        emit(TaskState.Running(1, "", "phone_launch_app"))
        steerFlow.value = listOf(SteerNote("s1", "Change it to the day after tomorrow", SteerState.Pending))
        runCurrent()
        var ex = vm.ui.value.exchanges.single()
        assertEquals(listOf("Change it to the day after tomorrow"), ex.steers.map { it.text })
        assertNull(steerLabel(ex.steers.single().state))

        // I got this before the model went any further
        steerFlow.value = listOf(SteerNote("s1", "Change it to the day after tomorrow", SteerState.Joined))
        runCurrent()
        assertEquals("Add to current task", steerLabel(vm.ui.value.exchanges.single().steers.single().state))

        // And then, you're gonna finish the job: this is not in the hands of the mission, and as a next thing,
        steerFlow.value = listOf(SteerNote("s1", "Change it to the day after tomorrow", SteerState.Joined), SteerNote("s2", "And order lunch", SteerState.Pending))
        runCurrent()
        emit(TaskState.Succeeded("It's set"))
        ex = vm.ui.value.exchanges.single()
        assertEquals(listOf(SteerState.Joined, SteerState.Next), ex.steers.map { it.state })
        assertEquals("The current mission is over. We're on the next line", steerLabel(ex.steers.last().state))
        assertEquals(1, vm.ui.value.exchanges.size)
    }

    // Interception interrupts the reply that is being written: the text is reported back with the interpolation and hung on the interpolation; the state remains unchanged after that
    @Test fun interruptedReplyStaysWithItsSteer() = runTest {
        val vm = vm()
        vm.send("Check the weather today", ok)
        emit(TaskState.Running(1, "", preview = "It's clear today, top of the list"))
        steerFlow.value = listOf(SteerNote("s1", "Change to \"D\" day", SteerState.Pending))
        runCurrent()

        steerFlow.value = listOf(SteerNote("s1", "Change to \"D\" day", SteerState.Joined, interrupted = "It's clear today, top of the list"))
        emit(TaskState.Running(2, ""))
        val note = vm.ui.value.exchanges.single().steers.single()
        assertEquals("It's clear today, top of the list", note.interrupted)
        assertEquals(SteerState.Joined, note.state)

        steerFlow.value = listOf(SteerNote("s1", "Change to \"D\" day", SteerState.Joined))
        runCurrent()
        assertEquals("It's clear today, top of the list", vm.ui.value.exchanges.single().steers.single().interrupted)
    }

    // The incoming box of the mission is answered as soon as it is received, and the next step is to adjust the current mission; it will be the next thing it has not yet been sent
    @Test fun receivedSteerIsShownAtOnceAndBecomesNextIfTheRunEnds() = runTest {
        val vm = vm()
        vm.send("Book tomorrow's conference room", ok)
        emit(TaskState.Running(1, "", "phone_launch_app"))
        steerFlow.value = listOf(SteerNote("s1", "Change it to the day after tomorrow", SteerState.Received))
        runCurrent()
        val note = vm.ui.value.exchanges.single().steers.single()
        assertEquals(SteerState.Received, note.state)
        assertEquals("Copy that. Next step is to adjust the current mission", steerLabel(note.state))
        emit(TaskState.Succeeded("It's set"))
        assertEquals(SteerState.Next, vm.ui.value.exchanges.single().steers.single().state)
    }

    @Test fun stopCancelsReceivedSteersToo() = runTest {
        val vm = vm()
        vm.send("Book tomorrow's conference room", ok)
        emit(TaskState.Running(1, "", "phone_launch_app"))
        steerFlow.value = listOf(SteerNote("s1", "Change it to the day after tomorrow", SteerState.Received))
        runCurrent()
        vm.cancel()
        assertEquals(SteerState.Cancelled, vm.ui.value.exchanges.single().steers.single().state)
    }

    // The service is not reported until after the end: change to the question
    @Test fun lateSteerOutcomeStillLandsOnItsExchange() = runTest {
        val vm = vm()
        vm.send("Check the delivery", ok)
        emit(TaskState.Running(1, "", "phone_launch_app"))
        steerFlow.value = listOf(SteerNote("s1", "I'm looking at the smooth ones", SteerState.Pending))
        runCurrent()
        emit(TaskState.Failed("The network's broken", FailKind.Environment))
        steerFlow.value = listOf(SteerNote("s1", "I'm looking at the smooth ones", SteerState.Next))
        runCurrent()
        assertEquals(SteerState.Next, vm.ui.value.exchanges.single().steers.single().state)
    }

    // I'm just saying it didn't work. I don't show people the wrong code
    @Test fun failedActionHidesErrorCode() = runTest {
        val vm = vm()
        vm.send("Send Message", ok)
        emit(TaskState.Running(1, "", "phone_tap"))
        did(1, "act", "phone_tap", "com.chat", "ref_expired", failed = true)
        val row = vm.ui.value.exchanges.single().steps.single()
        assertEquals("Click . Chat", row.title)
        assertEquals("It didn't work", row.subtitle)
        assertFalse(row.toString().contains("ref_expired"))
    }

    // Let it be written, confiscated by the rules (not by yourself, sensitive, undefined): not broken, not "failed", say "confiscation and cause; tools are named on interface
    @Test fun declinedMemoryWriteSaysWhyInsteadOfFailed() = runTest {
        val vm = vm()
        vm.send("Summarize a few entries for memory", ok)
        emit(TaskState.Running(1, "", "memory_save"))
        did(1, "observe", "memory_save", null, "content_not_from_user", failed = true)
        did(2, "observe", "memory_save", null, "sensitive", failed = true)
        did(3, "observe", "memory_edit", null, "edit_not_requested", failed = true)
        did(4, "observe", "memory_edit", null, "not_found", failed = true)
        val rows = vm.ui.value.exchanges.single().steps
        assertEquals(listOf("Writing Memory", "Writing Memory", "Modify Memory", "Modify Memory"), rows.map { it.title })
        assertEquals(listOf("You didn't say it yourself. It wasn't written", "Sensitive information, not written", "You didn't change or delete. You didn't change", "It didn't work"), rows.map { it.subtitle })
        assertFalse(rows.toString().contains("content_not_from_user") || rows.toString().contains("memory_save"))
        // One step in the way, one step in the way, one step in the way
        assertEquals("You didn't say it yourself. It wasn't written", ChatCopy.effectLabel("quote_not_from_user"))
        assertEquals("It didn't work", ChatCopy.effectLabel("memory_full"))
        // "Let ULTRON-PRO put it together." But it didn't
        assertEquals("It's not written", ChatCopy.effectLabel("inference_not_requested"))
    }

    // Interruptions that have not been handed over to the task when stopping are also invalidated and marked as canceled.
    @Test fun stopCancelsPendingSteers() = runTest {
        val vm = vm()
        vm.send("Check the delivery", ok)
        emit(TaskState.Running(1, "", "phone_launch_app"))
        steerFlow.value = listOf(SteerNote("s1", "I'm looking at the smooth ones", SteerState.Pending))
        runCurrent()
        vm.cancel()
        assertEquals("cancel@${vm.ui.value.conversationId}", calls.last())
        assertEquals(SteerState.Cancelled, vm.ui.value.exchanges.single().steers.single().state)
        assertEquals("Canceled", steerLabel(SteerState.Cancelled))
        emit(TaskState.Cancelled)
        assertEquals(SteerState.Cancelled, vm.ui.value.exchanges.single().steers.single().state)
    }

    // Quote with the next sentence and clear it; only if the reference does not write
    @Test fun quoteGoesWithTheNextMessage() = runTest {
        val vm = vm()
        vm.quote(QuoteMessage.From.UltronPro, "  There's a rain tomorrow ")
        assertEquals(QuoteMessage.Quotes(QuoteMessage.From.UltronPro, listOf(QuoteMessage.AnnotatedQuote("There's a rain tomorrow"))), vm.ui.value.quote)
        assertFalse(vm.send("  ", ok))
        assertTrue(calls.isEmpty())

        assertTrue(vm.send("You want an umbrella?", ok))
        val goal = "> [Quoting your earlier reply]\n> There's a rain tomorrow.\n\nYou want an umbrella?"
        assertEquals(listOf("start:$goal"), calls)
        assertEquals(goal, vm.ui.value.exchanges.single().goal)
        assertNull(vm.ui.value.quote)

        // Remove the quote: As usual, only words
        emit(TaskState.Succeeded("- Yes, sir"))
        vm.quote(QuoteMessage.From.UltronPro, "x")
        vm.clearQuote()
        vm.send("Faster", ok)
        assertEquals("start:, faster", calls.last())
    }

    // Every word is written back: you type it in the original form, or the controlled input box deletes the space that you just hit (screw the message to the end blank)
    @Test fun quoteNoteKeepsWhatWasTypedWhileTyping() = runTest {
        val vm = vm()
        vm.quote(QuoteMessage.From.UltronPro, "There's a rain tomorrow")
        vm.updateNote(0, "what ")
        assertEquals("what ", vm.ui.value.quote?.items?.single()?.note)
    }

    // The quote is only for this conversation on screen: to change the conversation, to clear it when it starts
    @Test fun quoteIsDroppedWhenTheConversationChanges() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("Check the weather", "Clear", "succeeded"))
        val vm = vm(store)
        vm.quote(QuoteMessage.From.UltronPro, "Clear")
        vm.openConversation(id)
        assertNull(vm.ui.value.quote)
        vm.quote(QuoteMessage.From.UltronPro, "Clear")
        vm.newConversation()
        assertNull(vm.ui.value.quote)
    }

    // You can also comment on references when editing old messages with references: if you save them, read them back in multiple formats, and not make them your own text
    @Test fun editingAQuotedMessageAndAddingANoteKeepsTheQuoteReadable() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val quoted = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, "There's a rain tomorrow"), "You want an umbrella?")
        val vm = editingVm(Turn(quoted, "- Yes, sir", "succeeded"), store = store)
        vm.updateNote(0, "What day is tomorrow?")
        assertTrue(vm.saveEditOnly())
        val saved = QuoteMessage.parseQuotes(store.turns(vm.ui.value.conversationId!!).single().userText)
        assertEquals(QuoteMessage.Quotes(QuoteMessage.From.UltronPro, listOf(QuoteMessage.AnnotatedQuote("There's a rain tomorrow", "What day is tomorrow?"))), saved.quotes)
        assertEquals("You want an umbrella?", saved.words)
    }

    // Reopen the quotes as they are when they are saved (the one where the interface draws the quotes); the old quotes are not quoted
    @Test fun quotedTurnsSurviveReopening() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        val quoted = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, "Clear"), "What about the day after tomorrow?")
        store.append(id, Turn("Check the weather", "Clear", "succeeded"))
        store.append(id, Turn(quoted, "Cloudy", "succeeded", steers = listOf(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.You, "Check the weather"), "And watch the wind"))))
        val vm = vm(store)
        vm.openConversation(id)
        val (old, new) = vm.ui.value.exchanges
        assertNull(QuoteMessage.parse(old.goal).quote)
        assertEquals("Check the weather", QuoteMessage.parse(old.goal).words)
        assertEquals(QuoteMessage.Quote(QuoteMessage.From.UltronPro, "Clear"), QuoteMessage.parse(new.goal).quote)
        assertEquals("What about the day after tomorrow?", QuoteMessage.parse(new.goal).words)
        assertEquals("And watch the wind", QuoteMessage.parse(new.steers.single().text).words)
        assertEquals("Check the weather", ChatCopy.title(vm.ui.value.exchanges))
    }

    // Multiple citations: multiple paragraphs of the same response are stored above the input box and sent once; each can be deleted and re-noted
    @Test fun multipleQuotesAccumulateAndSendTogether() = runTest {
        val vm = vm()
        vm.addAnnotated(QuoteMessage.From.UltronPro, "There's a rain in the morning", "What day does tomorrow mean?")
        vm.quote(QuoteMessage.From.UltronPro, "I suggest you bring an umbrella")
        val q = vm.ui.value.quote!!
        assertEquals(QuoteMessage.From.UltronPro, q.from)
        assertEquals(listOf("There's a rain in the morning", "I suggest you bring an umbrella"), q.items.map { it.text })
        assertEquals(listOf("What day does tomorrow mean?", ""), q.items.map { it.note })

        vm.updateNote(1, "Is it really clear this afternoon?")
        assertEquals("Is it really clear this afternoon?", vm.ui.value.quote!!.items[1].note)

        vm.removeQuote(0)
        assertEquals(listOf("I suggest you bring an umbrella"), vm.ui.value.quote!!.items.map { it.text })

        assertTrue(vm.send("You want an umbrella?", ok))
        val goal = QuoteMessage.compose(
            QuoteMessage.Quotes(
                QuoteMessage.From.UltronPro,
                listOf(QuoteMessage.AnnotatedQuote("I suggest you bring an umbrella", "Is it really clear this afternoon?")),
            ),
            "Do you want to bring an umbrella?"
        )
        assertEquals(listOf("start:$goal"), calls)
        assertNull(vm.ui.value.quote)
    }

    @Test fun emptyQuoteTextIsNotAppendedAndEmptyListAloneDoesNotSend() = runTest {
        val vm = vm()
        vm.quote(QuoteMessage.From.UltronPro, "   ")
        assertNull(vm.ui.value.quote)
        vm.addAnnotated(QuoteMessage.From.UltronPro, "", "note")
        assertNull(vm.ui.value.quote)
        // Quote, not write: no
        vm.quote(QuoteMessage.From.UltronPro, "There's a rain tomorrow")
        assertFalse(vm.send("", ok))
        assertTrue(calls.isEmpty())
        // Delete the last one. The list is empty and empty: no
        vm.removeQuote(0)
        assertNull(vm.ui.value.quote)
        assertFalse(vm.send("", ok))
        assertTrue(calls.isEmpty())
    }

    @Test fun quotingFromADifferentSourceReplacesThePendingList() = runTest {
        val vm = vm()
        vm.quote(QuoteMessage.From.UltronPro, "If ULTRON-PRO")
        vm.quote(QuoteMessage.From.You, "I said it myself")
        val q = vm.ui.value.quote!!
        assertEquals(QuoteMessage.From.You, q.from)
        assertEquals(listOf("I said it myself"), q.items.map { it.text })
    }

    // The interruptions assigned to the task are saved with that round: after restarting the conversation, it will still be displayed under that round.
    @Test fun joinedSteersSurviveReopening() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("Room reservations", "It's set", "succeeded", steers = listOf("It's bigger")))
        val vm = vm(store)
        vm.openConversation(id)
        val ex = vm.ui.value.exchanges.single()
        assertEquals(listOf("It's bigger"), ex.steers.map { it.text })
        assertEquals("Add to current task", steerLabel(ex.steers.single().state))
    }

    // The reply to the interruptive bullet was saved with the round and was reopened with the insert; the uninterrupted sentence was not
    @Test fun interruptedRepliesSurviveReopening() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("Check the weather", "Tomorrow's cloudy", "succeeded", steers = listOf("Change to \"D\" day", "And look at the day after tomorrow"), interruptedReplies = listOf("It's clear today", "")))
        val vm = vm(store)
        vm.openConversation(id)
        assertEquals(listOf("It's clear today", null), vm.ui.value.exchanges.single().steers.map { it.interrupted })
    }

    // Reply completed before intervention: Report back with the plugin and remain in the same state; re-open the entry after deposit
    @Test fun finishedReplyStaysWithItsSteer() = runTest {
        val vm = vm()
        vm.send("Check the weather today", ok)
        emit(TaskState.Running(1, "", preview = "Sunshine, highest 25 degree today."))
        steerFlow.value = listOf(SteerNote("s1", "Change to \"D\" day", SteerState.Pending))
        runCurrent()
        steerFlow.value = listOf(SteerNote("s1", "Change to \"D\" day", SteerState.Joined, finished = "Sunshine, highest 25 degree today."))
        emit(TaskState.Running(2, ""))
        steerFlow.value = listOf(SteerNote("s1", "Change to \"D\" day", SteerState.Joined))
        runCurrent()
        assertEquals("Sunshine, highest 25 degree today.", vm.ui.value.exchanges.single().steers.single().finished)
    }

    @Test fun finishedRepliesSurviveReopening() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("Check the weather", "Tomorrow's cloudy", "succeeded", steers = listOf("Change to \"D\" day", "And look at the day after tomorrow"), finishedReplies = listOf("It's clear today", "")))
        val vm = vm(store)
        vm.openConversation(id)
        assertEquals(listOf("It's clear today", null), vm.ui.value.exchanges.single().steers.map { it.finished })
    }

    // ---- Tasks started elsewhere (suspended capsules, timed tasks) and saved rounds ----

    /** The status of the service is accompanied by the conversation number ([shown]). */
    private fun TestScope.taggedVm(store: ConversationStore, endedRunId: MutableStateFlow<String?> = MutableStateFlow(null)) = ChatViewModel(
        backgroundScope, state, stage, actions, store, endedRunId = endedRunId,
        shownTask = shown, activeConversations = active, runGoal = { if (it == "a") "It's in the capsule" else null }, steers = steerFlow, activities = acts,
    ).also { runCurrent() }

    /** The tasks displayed in the service have changed status: the numbered one is written first, the same as in the service. */
    private fun TestScope.serve(conversationId: String, s: TaskState) {
        shown.value = conversationId to s
        state.value = s
        runCurrent()
    }

    // And then the other side runs the round of this conversation on the screen: it's on the spot, just one
    @Test fun turnSavedElsewhereIsReadOnTheIoDispatcher() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded", runId = "r1"))
        val held = mutableListOf<Runnable>()
        var holding = false
        val base = UnconfinedTestDispatcher(testScheduler)
        val io = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                if (holding) held += block else base.dispatch(context, block)
            }
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, appLabel = { it },
            activities = acts, steers = steerFlow, followUps = followUpFlow, io = io, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation("a")
        runCurrent()
        holding = true
        store.append("a", Turn("Room reservations", "It's set", "succeeded", runId = "r2"))
        runCurrent()
        // Reads the disk, resolves it on io: io is old and not on the front screen
        assertEquals(1, held.size)
        assertEquals(listOf("Check the weather"), vm.ui.value.exchanges.map { it.goal })
        holding = false
        held.toList().also { held.clear() }.forEach { it.run() }
        runCurrent()
        assertEquals(listOf("Check the weather", "Room reservations"), vm.ui.value.exchanges.map { it.goal })
    }

    @Test fun turnSavedElsewhereAppearsOnce() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded", runId = "r1"))
        val vm = vm(store)
        vm.openConversation("a")
        store.append("a", Turn("Room reservations", "It's set", "succeeded", runId = "r2", steers = listOf("It's bigger")))
        runCurrent()
        assertEquals(listOf("Check the weather", "Room reservations"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf("It's bigger"), vm.ui.value.exchanges.last().steers.map { it.text })
        // The round was changed later: read again, not one more
        store.updateTurn("a", "r2") { it.copy(outcome = "- We got a reservation. - 3 building") }
        runCurrent()
        assertEquals(2, vm.ui.value.exchanges.size)
        assertEquals("- We got a reservation. - 3 building", (vm.ui.value.exchanges.last().status as ExchangeStatus.Done).answer)
    }

    // Keep this on the screen when you put it in another conversation
    @Test fun turnSavedInAnotherConversationLeavesScreenAlone() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded", runId = "r1"))
        val vm = vm(store)
        vm.openConversation("a")
        val before = vm.ui.value
        store.append("b", Turn("Room reservations", "It's set", "succeeded", runId = "r2"))
        runCurrent()
        assertEquals(before, vm.ui.value)
    }

    // This is the end of the mission, the end of the round of dialogue: there is only one step, whether it's a first or a last
    @Test fun ownRunSavedIsNotDuplicated() = runTest {
        val ended = MutableStateFlow<String?>(null)
        for (savedFirst in listOf(false, true)) {
            val store = ConversationStore(tmp.newFolder())
            val vm = taggedVm(store, ended)
            assertTrue(vm.send("Check the delivery", ok))
            val id = vm.ui.value.conversationId!!
            serve(id, TaskState.Running(1, "", "phone_launch_app"))
            did(1, "act", "phone_launch_app", "com.chat")
            val turn = Turn("Check the delivery", "Here we are", "succeeded", runId = "r-$savedFirst")
            ended.value = "r-$savedFirst"
            if (savedFirst) { store.append(id, turn); runCurrent() }
            serve(id, TaskState.Succeeded("Here we are"))
            if (!savedFirst) { store.append(id, turn); runCurrent() }
            val ex = vm.ui.value.exchanges.single()
            assertEquals("r-$savedFirst", ex.runId)
            assertTrue(ex.live)
            assertEquals(1, ex.steps.size)
            assertEquals(ComposerMode.Idle, vm.ui.value.composer)
            acts.value = emptyList()
        }
    }

    // On screen the tasks that started elsewhere in this conversation: then it shows that the original words are on the mission and that the other plugs are on it; only one of the ones that was left behind is left behind
    @Test fun runStartedElsewhereInThisConversationIsFollowed() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded", runId = "r1"))
        val ended = MutableStateFlow<String?>(null)
        val vm = taggedVm(store, ended)
        vm.openConversation("a")
        active.value = listOf("a")
        serve("a", TaskState.Running(1, "Open Settings"))
        assertEquals(listOf("Check the weather", "It's in the capsule"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.last().status)
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        steerFlow.value = listOf(SteerNote("m1", "I'm looking at the smooth ones", SteerState.Joined))
        runCurrent()
        assertEquals(listOf("I'm looking at the smooth ones"), vm.ui.value.exchanges.last().steers.map { it.text })
        ended.value = "r2"
        serve("a", TaskState.Succeeded("Okay"))
        store.append("a", Turn("It's in the capsule", "Okay", "succeeded", runId = "r2", steers = listOf("I'm looking at the smooth ones")))
        runCurrent()
        assertEquals(listOf("Check the weather", "It's in the capsule"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf("I'm looking at the smooth ones"), vm.ui.value.exchanges.last().steers.map { it.text })
    }

    // Open (or return) a conversation where there's a mission running, where there's no dialogue: on the spot, not until the next state changes
    @Test fun openingOrRefreshingAttachesActiveRun() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = taggedVm(store)
        active.value = listOf("a")
        shown.value = "a" to TaskState.Running(2, "Look at the screen")
        vm.openConversation("a")
        assertTrue("show:a" in calls)
        assertEquals("It's in the capsule", vm.ui.value.exchanges.single().goal)
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.single().status)

        // Once you get back to the front desk, you'll have to follow me, not another one
        vm.refresh()
        assertEquals(1, vm.ui.value.exchanges.size)
    }

    // The task of the other conversation is not on screen; the service is being shown back when the task being followed is changed
    @Test fun runInAnotherConversationIsNotAttached() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded", runId = "r1"))
        val vm = taggedVm(store)
        vm.openConversation("a")
        active.value = listOf("b")
        serve("b", TaskState.Running(1, "Open Settings"))
        assertEquals(listOf("Check the weather"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)
        serve("b", TaskState.Succeeded("Okay"))
        assertEquals(1, vm.ui.value.exchanges.size)

        assertTrue(vm.send("Check the delivery", ok))
        active.value = listOf("a")
        serve("a", TaskState.Running(1, "", "phone_launch_app"))
        calls.clear()
        // Timed tasks are lined up in b. The service shows it
        active.value = listOf("a", "b")
        serve("b", TaskState.Held(GateReason.queued("Line up: 1 missions ahead")))
        assertEquals(listOf("show:a"), calls)
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.last().status)
    }

    // There's no task left in the conversation: it's the same thing that happened after that
    @Test fun adoptingARunLoadsItsConversation() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded", runId = "r1"))
        val vm = taggedVm(store)
        active.value = listOf("a")
        serve("a", TaskState.Running(1, "Open Settings"))
        assertEquals("a", vm.ui.value.conversationId)
        assertEquals(listOf("Check the weather", "It's in the capsule"), vm.ui.value.exchanges.map { it.goal })
    }

    // ---- Tasks started elsewhere are based on the actual order in the service: first displayed (status sent), and then registered in the task list ----

    private val goals = mutableMapOf<String, String>()
    private val endedRun = MutableStateFlow<String?>(null)

    private fun TestScope.registryVm(store: ConversationStore) = ChatViewModel(
        backgroundScope, state, stage, actions, store, appLabel = { if (it == "com.chat") "Chat" else it }, endedRunId = endedRun,
        shownTask = shown, activeConversations = active, runGoal = goals::get, steers = steerFlow, activities = acts,
    ).also { runCurrent() }

    /** The service starts a task: first display it (numbered status, status), and then register it into the task list (dialogue, original words). */
    private fun TestScope.startedElsewhere(conversationId: String, goal: String) {
        val s = TaskState.Running(0, "I'm getting ready")
        shown.value = conversationId to s
        state.value = s
        runCurrent()
        goals[conversationId] = goal
        active.value = active.value + conversationId
        runCurrent()
    }

    // On screen, if you have a message from somewhere else in this conversation: show that word and step when you run, just like it's from here
    @Test fun runStartedElsewhereShowsMessageWhileRunning() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded", runId = "r1"))
        val vm = registryVm(store)
        vm.openConversation("a")
        startedElsewhere("a", "It's in the capsule")
        assertEquals(listOf("Check the weather", "It's in the capsule"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        shown.value = "a" to TaskState.Running(1, "Open Settings", "phone_launch_app")
        state.value = shown.value!!.second
        runCurrent()
        did(1, "act", "phone_launch_app", "com.chat")
        assertEquals(listOf("Open App. Chat"), vm.ui.value.exchanges.last().steps.map { it.text })
        // Go back to the front desk and do it again: no more
        vm.refresh()
        assertEquals(2, vm.ui.value.exchanges.size)
        assertEquals("It's in the capsule", vm.ui.value.exchanges.last().goal)
        endedRun.value = "r2"
        serve("a", TaskState.Succeeded("Okay"))
        store.append("a", Turn("It's in the capsule", "Okay", "succeeded", runId = "r2"))
        runCurrent()
        assertEquals(listOf("Check the weather", "It's in the capsule"), vm.ui.value.exchanges.map { it.goal })
    }

    // And then you take the job that started elsewhere when you didn't have a conversation on the screen: that's the sentence
    @Test fun adoptedRunShowsItsMessage() = runTest {
        val vm = registryVm(ConversationStore(tmp.newFolder()))
        startedElsewhere("a", "It's in the capsule")
        assertEquals("a", vm.ui.value.conversationId)
        assertEquals(listOf("It's in the capsule"), vm.ui.value.exchanges.map { it.goal })
    }

    // And not to start in a new conversation: the sidebar is in progress; opening it (back to ULTRON-PRO) is seeing that phrase and running state
    @Test fun runInNewConversationElsewhereOpensWithMessage() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded", runId = "r1"))
        val vm = registryVm(store)
        vm.openConversation("a")
        startedElsewhere("n", "It's in the new conversation")
        assertEquals(listOf("Check the weather"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf("n"), vm.otherRunning.value)
        val sections = drawerSections(store.list(), CurrentConversation("a", false, "Check the weather", ""), vm.otherRunning.value, vm::runningGoal, 0L)
        assertEquals(listOf("It's in the new conversation"), sections.running.map { it.title })
        vm.openConversation("n")
        assertEquals("n", vm.ui.value.conversationId)
        assertEquals(listOf("It's in the new conversation"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.single().status)
        serve("n", TaskState.Succeeded("Okay"))
    }

    // The answers are being drawn after the plug-in that was given to the model, before the plug-in that was given to the model
    @Test fun draftSitsBetweenJoinedAndWaitingSteers() {
        val joined = SteerNote("a", "Tomorrow", SteerState.Joined)
        val received = SteerNote("b", "Shorter", SteerState.Received)
        val pending = SteerNote("c", "It's easier", SteerState.Pending)
        assertEquals(listOf(joined) to listOf(received, pending), steersAroundDraft(listOf(joined, received, pending)))
        assertEquals(listOf(joined) to emptyList<SteerNote>(), steersAroundDraft(listOf(joined)))
        assertEquals(emptyList<SteerNote>() to listOf(received), steersAroundDraft(listOf(received)))
    }
    /** If you are still working when another task is released from the app: the line of progress written about whom you are waiting for does not count as a pause or for you to handle. */
    @Test fun waitingForAnotherTasksAppIsStillWorking() = runTest {
        val vm = vm()
        vm.send("Send a message to Chang San", ok)
        emit(TaskState.Running(2, "Open Chat", tool = "phone_launch_app", progress = com.wangzan101.ultronpro.core.agent.RunProgress.WaitingForApp("Chat")))
        val ex = vm.ui.value.exchanges.single()
        assertEquals(ExchangeStatus.Working, ex.status)
        assertEquals("Wait till another job is finished", ex.line)
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
    }

    /** The small screen appears as soon as the screen is opened; after the user closes it, only the small button is left, and the task is running as usual. */
    @Test fun smallWindowCanBeClosedForThisTask() = runTest {
        val open = MutableStateFlow(false)
        val vm = vmWithScreen(open)
        vm.send("Open the settings to see the amount", ok)
        emit(TaskState.Running(0, "I'm getting ready"))
        assertFalse("I don't come out of the screen until I'm open", vm.ui.value.pip.visible)
        open.value = true
        runCurrent()
        assertTrue(vm.ui.value.pip.visible)
        assertFalse(vm.ui.value.pip.closed)

        vm.closePip()
        assertTrue("Turn it off and there's a little button", vm.ui.value.pip.visible)
        assertTrue(vm.ui.value.pip.closed)
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.single().status)
        // The subsequent progress will not let it resurface on its own.
        emit(TaskState.Running(1, "Setup"))
        assertTrue(vm.ui.value.pip.closed)

        vm.reopenPip()
        assertFalse("♪ Little buttons and then open ♪", vm.ui.value.pip.closed)
    }

    @Test fun pipSoundButtonAlwaysDispatchesRealActionAndDoesNotInventState() = runTest {
        val vm = vm()
        vm.send("Open Video", ok)
        val id = vm.ui.value.conversationId!!
        calls.clear()
        val before = vm.ui.value.pip
        // Direction is determined by the true audio record of the mission (restoration of / to quiet) and the interface only makes real moves every time, without self-recognizing the switch
        vm.togglePipSound()
        vm.togglePipSound()
        assertEquals(listOf("toggle-sound@$id", "toggle-sound@$id"), calls)
        assertEquals(before, vm.ui.value.pip)
    }

    /** You're supposed to take over when you close the little picture: don't bounce on your own, but the little button goes into the way you're supposed to handle it, and you're supposed to do it in the conversation card. */
    @Test fun closedSmallWindowStillSignalsWhenItNeedsYou() = runTest {
        val open = MutableStateFlow(false)
        val vm = vmWithScreen(open)
        vm.send("Payments", ok)
        emit(TaskState.Running(0, "I'm getting ready"))
        open.value = true
        runCurrent()
        vm.closePip()
        emit(TaskState.WaitingTakeover("payment", "I want you to pay"))
        val pip = vm.ui.value.pip
        assertTrue(pip.visible)
        assertTrue(pip.closed)
        assertFalse("And when it's closed, it's still in the hands", pip.expanded)
        assertEquals(PipMode.NeedsYou, pip.mode)
        assertTrue(vm.ui.value.exchanges.single().status is ExchangeStatus.NeedsTakeover)
    }

    /** Turn off just that task: the next task will appear on the small screen as usual. */
    @Test fun closingTheSmallWindowOnlyLastsForThatTask() = runTest {
        val open = MutableStateFlow(false)
        val vm = vmWithScreen(open)
        vm.send("Open the settings to see the amount", ok)
        emit(TaskState.Running(0, "I'm getting ready"))
        open.value = true
        runCurrent()
        vm.closePip()
        emit(TaskState.Succeeded("80%"))
        open.value = false
        advanceTimeBy(ChatViewModel.DONE_LINGER_MS + 1)
        runCurrent()

        vm.send("And look at the storage", ok)
        emit(TaskState.Running(0, "I'm getting ready"))
        open.value = true
        runCurrent()
        assertTrue(vm.ui.value.pip.visible)
        assertFalse(vm.ui.value.pip.closed)
    }

    // ---------- Which dialogue will follow the capsule ----------
    // The capsule does not look at who wrote the dialogue document, but at which conversation the interface is at: each of these three changes tells it once.

    @Test fun newChatTellsTheCapsuleItIsAFreshOne() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = vm(store)
        assertEquals(null, store.currentChat())
        vm.newConversation()
        assertEquals(CurrentChat.Fresh, store.currentChat())
    }

    @Test fun openingAConversationTellsTheCapsuleWhichOne() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c-old", Turn("Check the weather", "Clear", "succeeded"))
        val vm = vm(store)
        vm.openConversation("c-old")
        assertEquals(CurrentChat.Open("c-old"), store.currentChat())
    }

    /** The first sentence spoken in a new dialogue is numbered: this dialogue will follow after the capsule, not the previous one. */
    @Test fun theFirstMessageInANewChatTellsTheCapsuleItsId() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = vm(store)
        vm.newConversation()
        assertTrue(vm.send("Check the weather", ok))
        val id = vm.ui.value.conversationId
        assertTrue(id != null)
        assertEquals(CurrentChat.Open(id!!), store.currentChat())
        emit(TaskState.Succeeded("Clear"))
        // After that, it's still it: the capsule doesn't jump back to the last conversation
        assertEquals(CurrentChat.Open(id), store.currentChat())
    }

    /** Just record which two workspaces were copied and return the results given in advance. */
    private class FakeBranchWorkspace(var result: BranchCopyResult? = BranchCopyResult(copied = 1)) : BranchWorkspace {
        val calls = mutableListOf<Pair<String, String>>()
        override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? {
            calls += sourceId to targetId
            return result
        }
    }

    /** From the answer branch: copy to this round (inclusive), add a suffix to the title, and switch to a new conversation; the original conversation remains unchanged, and the inbox in the workspace is also copied. */
    @Test fun branchFromCopiesThroughTheTurnAndOpensTheBranch() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        store.append(source, Turn("Two", "B", "succeeded"))
        store.append(source, Turn("III", "c", "succeeded"))
        store.setTitle(source, "Original dialogue")
        val workspace = FakeBranchWorkspace()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store,
            branchWorkspace = workspace, branchTitle = { it + " • Branches" }, clock = { 123L }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.openConversation(source)

        val target = vm.branchFrom(1)

        assertNotNull(target)
        assertTrue(target != source)
        assertEquals(target, vm.ui.value.conversationId)
        assertEquals(listOf("One", "Two"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf("One", "Two", "III"), store.turns(source).map { it.userText })
        assertEquals("· Branch", store.title(target!!))
        assertEquals(BranchOrigin(source, 1, afterTurn = true, at = 123L), store.branchOrigin(target))
        assertEquals(listOf(source to target), workspace.calls)
    }

    @Test fun anOldBranchWithMissingFilesCanStillBranchAndRetry() = runTest {
        val root = tmp.newFolder()
        val authority = "ultronpro.attachfiles"
        val store = ConversationStore(tmp.newFolder(), KeptFiles.History(root, authority))
        val source = "old-branch"
        val kept = "$source/3fb01ee9-222e-4e8d-a145-5eb6e6fce2eb/report.md"
        val diskFile = File(root, kept).apply { parentFile!!.mkdirs(); writeText("Document still readable") }
        val live = SharedFile("report.md", diskFile.length(), uri = "content://$authority/kept/$kept")
        val missing = SharedFile("lost.pdf", uri = "content://$authority/kept/deleted/3fb01ee9-222e-4e8d-a145-5eb6e6fce2eb/lost.pdf")
        val outside = missing.copy(name = "outside.pdf", uri = missing.uri.replace("lost.pdf", "outside.pdf"))
        val public = SharedFile("public.txt", 5, "Download/ULTRON-PRO/public.txt", "content://media/external/downloads/42")
        val path = "/workspace/inbox/input.txt"
        val question = com.wangzan101.ultronpro.core.agent.AttachmentLines.compose("Two", listOf(path to "8 B"))
        store.append(source, Turn("One", "Ace", "succeeded"), listOf(live, missing, public))
        store.append(source, Turn(question, "B", "succeeded"))
        store.append(source, Turn("III", "c", "succeeded"), listOf(outside))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(1)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 8) }
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace,
            io = testIo(), shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)
        val branch = requireNotNull(vm.branchFrom(requireNotNull(vm.branchTurn("r1"))))
        assertEquals(listOf("One", question), store.turns(branch).map { it.userText })
        assertEquals(listOf(live, public), vm.ui.value.exchanges.first().files)
        assertEquals(BranchCopyResult(1, missingHistoryFiles = listOf("lost.pdf")), vm.branchCopy.value)

        vm.openConversation(source)
        val retry = requireNotNull(vm.branchBefore(requireNotNull(vm.retryTurn("u1"))))
        assertEquals("Two", retry.prefill)
        assertEquals(listOf(path), vm.ui.value.attachments.map { it.workspacePath })
        assertEquals(listOf(live, public), vm.ui.value.exchanges.single().files)
        assertEquals(listOf("lost.pdf"), vm.branchCopy.value?.missingHistoryFiles)
        assertEquals(listOf(live, missing, public), store.records(source).first().second)
        assertEquals("Document still readable", diskFile.readText())
    }

    @Test fun deletingABranchAfterResendingKeepsTheOriginalRemoteTaskFile() = runTest {
        val source = RemoteTaskService.newConversation()
        val kept = KeptFiles.History(tmp.newFolder(), "ultronpro.attachfiles")
        val store = ConversationStore(tmp.newFolder(), kept)
        val card = SharedFile("report.txt", uri = "content://ultronpro.attachfiles/kept/$source/3fb01ee9-222e-4e8d-a145-5eb6e6fce2eb/report.txt")
        val file = requireNotNull(kept.file(card.uri)).apply { parentFile!!.mkdirs(); writeText("original report") }
        store.append(source, Turn("Make a report", "Done", "succeeded"), listOf(card))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, io = testIo(), shownTask = shown,
            activeConversations = active, removeConversation = { store.delete(it) }).also { runCurrent() }

        vm.openConversation(source)
        val branch = requireNotNull(vm.branchFrom(requireNotNull(vm.branchTurn("r0"))))
        vm.openConversation(source)
        assertTrue(vm.startEditMessage(0))
        vm.input("Make a revised report")
        assertTrue(vm.saveEditAndResend(ok))
        vm.deleteConversation(branch)
        runCurrent()

        assertTrue(store.exists(source))
        assertTrue(store.records(source).isEmpty())
        assertFalse(store.exists(branch))
        assertEquals("original report", file.readText())
        store.delete(source)
        assertFalse(file.exists())
    }

    /** If the source conversation has no title, use the first sentence as the base and add the suffix. */
    @Test fun branchTitleFallsBackToTheFirstWords() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("Help me with the invoices", "Okay", "succeeded"))
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store, branchTitle = { it + " • Branches" }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.openConversation(source)
        val target = vm.branchFrom(0)
        assertNotNull(target)
        assertEquals("Help me organize the invoices", store.title(target!!))
    }

    /** The task is running, the input box is busy, the round is out of bounds, the round is not over yet, and there is no dialogue: no branch will be made. */
    @Test fun branchFromRefusesRunningBusyAndBadTurns() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        val activeNow = MutableStateFlow<List<String>>(emptyList())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, activeConversations = activeNow, shownTask = shown).also { runCurrent() }
        vm.openConversation(source)

        activeNow.value = listOf(source)
        runCurrent()
        assertTrue(vm.currentRunning())
        assertNull(vm.branchFrom(0))

        activeNow.value = emptyList()
        runCurrent()
        assertFalse(vm.currentRunning())
        assertNull(vm.branchFrom(1))
        assertNull(vm.branchFrom(-1))

        // The input box is busy after sending a new sentence, and can no longer be branched
        assertTrue(vm.send("New sentence", ok))
        assertNull(vm.branchFrom(0))
    }

    /** The workspace exceeds the maximum and is not copied: the UIs are given a hint that "the attachments are not all copied" in turn. */
    @Test fun branchFromReportsAttachmentsThatDidNotCopy() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        val workspace = FakeBranchWorkspace(BranchCopyResult(copied = 0, truncated = true))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)

        assertNotNull(vm.branchFrom(0))
        assertEquals(BranchCopyResult(copied = 0, truncated = true), vm.branchCopy.value)
        vm.clearBranchCopy()
        assertNull(vm.branchCopy.value)
    }

    /** The source conversation file is broken: return null and do not cut. */
    @Test fun branchFromFailsWithoutSwitchingWhenTheSourceIsUnreadable() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        val vm = vm(store)
        vm.openConversation(source)
        java.io.File(dir, "$source.json").writeText("{not json")

        assertNull(vm.branchFrom(0))
        assertEquals(source, vm.ui.value.conversationId)
    }

    /** Ask again from user message: before copying this round, return the text to be prefilled; the original conversation remains unchanged and switches to a new conversation. */
    @Test fun branchBeforeCopiesEarlierTurnsAndReturnsPrefill() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        store.append(source, Turn("Two", "B", "succeeded"))
        store.append(source, Turn("III", "c", "succeeded"))
        store.setTitle(source, "Original dialogue")
        val workspace = FakeBranchWorkspace()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store,
            branchWorkspace = workspace, branchTitle = { it + " • Branches" }, clock = { 7L }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.openConversation(source)

        val result = vm.branchBefore(1)

        assertNotNull(result)
        val branch = result!!.conversationId
        assertEquals("Two", result.prefill)
        assertFalse(result.needsReattach)
        assertEquals(listOf("One"), store.turns(branch).map { it.userText })
        assertEquals("· Branch", store.title(branch))
        assertEquals(BranchOrigin(source, 1, afterTurn = false, at = 7L), store.branchOrigin(branch))
        assertEquals(branch, vm.ui.value.conversationId)
        assertEquals(listOf("One"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf(source to branch), workspace.calls)
    }

    @Test fun retryRestoresAttachmentsInOrderAndSendsEditedTextWithoutImportingThem() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        val paths = listOf("/workspace/inbox/a.pdf", "/workspace/inbox/b.jpg", "/workspace/inbox/c.jpg")
        store.append(source, Turn(paths.joinToString("\n") { "Annex: $it (2 B)" }, "Okay", "succeeded"))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(0)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 2) }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 2) }
        }
        var imports = 0
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace,
            importAttachments = { _, _ -> imports++; ImportResult(emptyList(), emptyList()) }, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)
        val result = vm.branchBefore(0)!!
        assertEquals("", vm.ui.value.input)
        assertEquals(paths, vm.ui.value.attachments.map { it.workspacePath })
        assertTrue(calls.none { it.startsWith("start:") })
        vm.removeAttachment(vm.ui.value.attachments[1].uri)
        vm.input("The issue with the modifications")
        assertTrue(vm.send("The issue with the modifications", ok))
        runCurrent()
        assertEquals(0, imports)
        assertEquals("start: modified \n Annex: ${paths[0]} (2 B) \n Annex: ${paths[2]} (2 B)", calls.last { it.startsWith("start:") })
        assertFalse(result.needsReattach)
    }

    @Test fun retryReportsMissingItemsAndKeepsDraftsSeparate() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        val first = "/workspace/inbox/a.pdf"
        val missing = "/workspace/inbox/b.jpg"
        store.append(source, Turn("Original \n Annex: $first (2 B) \n Annex: $missing (2 B)", "Okay", "succeeded"))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(0)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                listOf(RetryAttachmentResult(first, RetryAttachmentStatus.COPIED, 2), RetryAttachmentResult(missing, RetryAttachmentStatus.MISSING))
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)
        vm.input("Original draft session")
        val result = vm.branchBefore(0)!!
        assertEquals(listOf(missing), result.failures.map { it.path })
        assertEquals(listOf(first), vm.ui.value.attachments.map { it.workspacePath })
        vm.openConversation(source)
        assertEquals("Original draft session", vm.ui.value.input)
        assertTrue(vm.ui.value.attachments.isEmpty())
        vm.openConversation(result.conversationId)
        assertEquals("Original", vm.ui.value.input)
        assertEquals(listOf(first), vm.ui.value.attachments.map { it.workspacePath })
    }

    @Test fun retryReportsFailuresForAttachmentsInEarlierTurns() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        val previous = "/workspace/inbox/old.pdf"
        val current = "/workspace/inbox/new.jpg"
        store.append(source, Turn("Former \n attachment: $previous (2 B)", "Okay", "succeeded"))
        store.append(source, Turn("Now \n Attachment: $current", "Okay", "succeeded"))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(0)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> {
                assertEquals(listOf(current, previous), paths)
                return listOf(RetryAttachmentResult(current, RetryAttachmentStatus.COPIED, 2), RetryAttachmentResult(previous, RetryAttachmentStatus.OVER_LIMIT))
            }
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)
        val result = vm.branchBefore(1)!!
        assertEquals(listOf(previous), result.failures.map { it.path })
        assertEquals(listOf(current), vm.ui.value.attachments.map { it.workspacePath })
    }

    @Test fun retryDoesNotSendWhenRestoredFileDisappears() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        val path = "/workspace/inbox/a.pdf"
        store.append(source, Turn("Look at \n attachment: $path", "Okay", "succeeded"))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(0)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 2) }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.MISSING) }
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)
        vm.branchBefore(0)!!
        assertTrue(vm.send("Look at that", ok))
        runCurrent()
        assertTrue(calls.none { it.startsWith("start:") })
        assertEquals("Look at that", vm.ui.value.input)
        assertEquals(listOf("a.pdf"), vm.ui.value.rejectedAttachments.map { it.name })
        assertEquals(1, vm.ui.value.attachments.size)
    }

    // Edited and re-dispatch: The original message tape is no longer in the working area. No, this and subsequent rounds are still in (same as normal dispatch with attachments) moded in editing status, noms file
    @Test fun resendingAnEditedTurnWhoseAttachmentIsGoneKeepsTheLaterTurns() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        val path = "/workspace/inbox/a.pdf"
        val original = "Look at \n attachment: $path"
        store.append(source, Turn(original, "Okay", "succeeded"))
        store.append(source, Turn("Later", "Good", "succeeded"))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(0)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 2) }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.MISSING) }
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)
        runCurrent()

        assertTrue(vm.startEditMessage(0))
        vm.input("Look at it again")
        assertTrue(vm.saveEditAndResend(ok))
        runCurrent()

        // The archive and interface are still two rounds, and no start of the mission
        assertEquals(listOf(original, "Later"), store.turns(source).map { it.userText })
        assertEquals(listOf(original, "Later"), vm.ui.value.exchanges.map { it.goal })
        assertTrue(calls.none { it.startsWith("start:") })
        // Still in editing state, enter files whose names cannot be added to the top of the box
        assertEquals(0, vm.ui.value.editing?.turnIndex)
        assertEquals("Look at it again", vm.ui.value.input)
        assertEquals(listOf("a.pdf"), vm.ui.value.rejectedAttachments.map { it.name })
    }

    /** There is no round before the first round: the new conversation is empty; when the original message has attachments, you are prompted to re-add it. */
    @Test fun branchBeforeTheFirstTurnIsEmptyAndFlagsAttachments() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("Look at this \n attachment: /workspace/inbox/a.pdf", "Okay", "succeeded"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchTitle = { it + " • Branches" }, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)

        val result = vm.branchBefore(0)

        assertNotNull(result)
        assertEquals("Look at this", result!!.prefill)
        assertTrue(result.needsReattach)
        assertTrue(store.turns(result.conversationId).isEmpty())
        assertTrue(store.list().none { it.id == result.conversationId })
        assertEquals(result.conversationId, vm.ui.value.conversationId)
        assertTrue(vm.ui.value.exchanges.isEmpty())
    }

    /** The entrance displayed in the menu is consistent with the judgment after clicking: when the round is not over, neither entrance is displayed, and no action is performed; the same is true when running or busy. */
    @Test fun branchMenuMatchesWhatTheActionAllows() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        val activeNow = MutableStateFlow<List<String>>(emptyList())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, activeConversations = activeNow, shownTask = shown).also { runCurrent() }
        assertNull(vm.branchTurn("r0"))
        assertNull(vm.retryTurn("u0"))
        vm.openConversation(source)

        assertEquals(0, vm.branchTurn("r0"))
        assertEquals(0, vm.retryTurn("u0"))
        assertNull(vm.branchTurn("u0"))
        assertNull(vm.retryTurn("r0"))

        activeNow.value = listOf(source)
        runCurrent()
        assertNull(vm.branchTurn("r0"))
        assertNull(vm.retryTurn("u0"))

        activeNow.value = emptyList()
        runCurrent()
        // Send a new sentence: Round 1 is not over, input frames are busy, neither entrance is shown, and no action is done
        assertTrue(vm.send("New sentence", ok))
        assertNull(vm.branchTurn("r1"))
        assertNull(vm.retryTurn("u1"))
        assertNull(vm.retryTurn("u0"))
        assertNull(vm.branchBefore(1))
        assertNull(vm.branchFrom(1))
    }

    /** If the task is running, the round is out of bounds, or the input box is busy: it will not be asked again. */
    @Test fun branchBeforeRefusesRunningBusyAndBadTurns() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("One", "Ace", "succeeded"))
        val activeNow = MutableStateFlow<List<String>>(emptyList())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, activeConversations = activeNow, shownTask = shown).also { runCurrent() }
        vm.openConversation(source)

        activeNow.value = listOf(source)
        runCurrent()
        assertNull(vm.branchBefore(0))

        activeNow.value = emptyList()
        runCurrent()
        assertNull(vm.branchBefore(1))
        assertNull(vm.branchBefore(-1))

        assertTrue(vm.send("New sentence", ok))
        assertNull(vm.branchBefore(0))
    }
    /** This conversation on the archive screen: Switch to a new empty conversation, the original draft remains, and you can continue to make changes after opening it. */
    @Test fun archiveCurrentConversationStartsNewOneAndKeepsDraft() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        val vm = vm(store)
        vm.openConversation("a")
        vm.input("No more than I sent")
        runCurrent()

        assertTrue(vm.archiveConversation("a"))

        assertTrue(vm.ui.value.conversationId != "a")
        assertNotNull(store.archivedAt("a"))
        assertTrue(store.list().none { it.id == "a" })
        vm.openConversation("a")
        assertEquals("No more than I sent", vm.ui.value.input)
    }

    /** Archive other conversations without leaving the current conversation, just collect it from the list. */
    @Test fun archiveOtherConversationKeepsCurrentAndHidesIt() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.append("b", Turn("Tickets", "Okay", "succeeded"))
        val vm = vm(store)
        vm.openConversation("a")

        assertTrue(vm.archiveConversation("b"))

        assertEquals("a", vm.ui.value.conversationId)
        assertNotNull(store.archivedAt("b"))
        assertEquals(listOf("a"), store.list().map { it.id })
    }

    /** Conversations with running or queued tasks are not archived. */
    @Test fun archiveRunningConversationIsRefused() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        val running = MutableStateFlow(listOf("a"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, activeConversations = running, shownTask = shown).also { runCurrent() }

        assertFalse(vm.archiveConversation("a"))
        assertNull(store.archivedAt("a"))
    }

    /** After canceling the archive, return to the list, and the original pin will still be on top. */
    @Test fun unarchiveConversationBringsItBack() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        val vm = vm(store)
        vm.setPinned("a", true)
        assertTrue(vm.archiveConversation("a"))

        vm.unarchiveConversation("a")

        assertNull(store.archivedAt("a"))
        assertEquals(listOf("a"), store.list().map { it.id })
        assertNotNull(store.pinnedAt("a"))
    }

    /** Multi-select recovery in the archive view: the selected ones are returned to the list, and the unselected ones are kept. */
    @Test fun unarchiveConversationsRestoresSelectedOnes() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.append("b", Turn("Tickets", "Okay", "succeeded"))
        store.append("c", Turn("Recording", "Remember that", "succeeded"))
        val vm = vm(store)
        listOf("a", "b", "c").forEach { assertTrue(store.setArchived(it, true)) }

        vm.unarchiveConversations(listOf("a", "c"))

        assertNull(store.archivedAt("a"))
        assertNull(store.archivedAt("c"))
        assertNotNull(store.archivedAt("b"))
        assertEquals(setOf("a", "c"), store.list().map { it.id }.toSet())
    }

    /** Ordinary sidebar multi-select archives: skip the ones running and currently being viewed, and collapse the rest; return to the actual archives. */
    @Test fun archiveConversationsSkipsRunningAndCurrentOnes() = runTest {
        val store = ConversationStore(tmp.newFolder())
        listOf("a", "b", "c", "d").forEach { store.append(it, Turn("$it", "Okay", "succeeded")) }
        val running = MutableStateFlow(listOf("c"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, activeConversations = running, shownTask = shown).also { runCurrent() }
        vm.openConversation("a")

        assertEquals(2, vm.archiveConversations(listOf("a", "b", "c", "d")))

        assertEquals("a", vm.ui.value.conversationId)
        assertNull(store.archivedAt("a"))
        assertNotNull(store.archivedAt("b"))
        assertNull(store.archivedAt("c"))
        assertNotNull(store.archivedAt("d"))
    }

    @Test fun batchArchiveSkipsUnsentDraftButArchivesSavedConversationWithDraft() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("saved", Turn("Messages available", "Answer", "succeeded"))
        val vm = vm(store)
        vm.input("Not sent")
        val unsent = vm.ui.value.conversationId!!
        vm.openConversation("saved")
        vm.input("Drafts of dialogue already in place")
        vm.newConversation()
        runCurrent()

        assertTrue(vm.withDrafts(store.list()).any { it.id == unsent })
        assertEquals(1, vm.archiveConversations(listOf(unsent, "saved")))
        assertNull(store.archivedAt(unsent))
        assertNotNull(store.archivedAt("saved"))
        vm.openConversation(unsent)
        assertEquals("Not sent", vm.ui.value.input)
        vm.openConversation("saved")
        assertEquals("Drafts of dialogue already in place", vm.ui.value.input)
    }


    @Test fun projectDraftPersistsOnSendAndDeletesWithProject() = runTest {
        val conversations = ConversationStore(tmp.newFolder("chats"))
        val projects = com.wangzan101.ultronpro.chat.ProjectStore(tmp.newFolder("projects"))
        val resolver = com.wangzan101.ultronpro.chat.WorkspaceResolver(conversations, projects)
        val p1 = projects.create("Scientific research").getOrThrow()
        var deletedProjectId: String? = null
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            appLabel = { it }, activities = acts, steers = steerFlow,
            projectStore = projects,
            removeProject = { pid -> deletedProjectId = pid },
            workspaceResolver = resolver, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }

        vm.newConversation(p1.id)
        assertEquals(p1.id, vm.ui.value.projectId)
        vm.input("I'll build a draft first")
        val draftId = vm.ui.value.conversationId!!
        assertEquals(com.wangzan101.ultronpro.cap.sandbox.WorkspaceKey.Project(p1.id), resolver.resolve(draftId))
        assertTrue(vm.send("I'll build a draft first", ok))
        assertEquals(p1.id, conversations.projectId(draftId))

        vm.deleteProject(p1.id)
        runCurrent()
        assertEquals(p1.id, deletedProjectId)
        assertTrue(vm.ui.value.conversationId != draftId)
        assertNull(vm.ui.value.projectId)
    }

    @Test fun deletingProjectImmediatelyMarksItsHiddenConversationForDeletion() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("parent", Turn("Tasking", "Completed", "desk"))
        store.setProject("parent", "project")
        store.append("member", Turn("Mission", "Completed", "succeeded"))
        store.setDeskParent("member", "parent")
        store.setProject("member", "project")
        store.append("legacy", Turn("Old Task", "Completed", "succeeded"))
        store.setDeskParent("legacy", "parent")
        val vm = vm(store)

        assertEquals(listOf("parent"), store.list().map { it.id })
        vm.deleteProject("project")

        assertEquals(setOf("parent", "member"), vm.deleted.value)
    }

    @Test fun choosingMainModelWaitsForFirstMessageBeforeWritingSidecar() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-2")
        val catalog = FakeMainModelCatalog(global = "m1", options = listOf(MainModelOption(choice, "m2")),
            labels = mapOf(choice to "m2"), allowed = setOf(choice))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }

        vm.chooseMainModel(choice)
        assertNull(vm.ui.value.conversationId)
        assertEquals(choice, vm.ui.value.mainModel.override)
        assertEquals("m2", vm.ui.value.mainModel.label)
        assertFalse(vm.ui.value.mainModel.fallback)
        assertTrue(tmp.root.listFiles().orEmpty().none { it.name.endsWith(".settings.json") })

        assertTrue(vm.send("Use a new model", ok))
        val id = vm.ui.value.conversationId!!
        assertEquals(choice, store.settings(id).main)
        vm.chooseMainModel(null)
        assertNull(store.settings(id).main)
        assertNull(vm.ui.value.mainModel.override)
        assertEquals("m1", vm.ui.value.mainModel.label)
    }

    @Test fun thinkingEffortIsKeptWithTheModelChoiceAndFollowGlobalClearsIt() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-2")
        val catalog = FakeMainModelCatalog(global = "m1", options = listOf(MainModelOption(choice, "m2")),
            labels = mapOf(choice to "m2"), allowed = setOf(choice))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }

        vm.chooseReasoningEffort("high")
        vm.chooseMainModel(choice)
        assertEquals("high", vm.ui.value.mainModel.effort)
        assertTrue(vm.send("Think deep", ok))
        val id = vm.ui.value.conversationId!!
        assertEquals(com.wangzan101.ultronpro.chat.ConversationSettings(choice, "high"), store.settings(id))
        assertEquals("high", store.runReasoningEffort(id))
        vm.chooseReasoningEffort(null)
        assertEquals(com.wangzan101.ultronpro.chat.ConversationSettings(choice), store.settings(id))
        assertNull(vm.ui.value.mainModel.effort)
    }

    @Test fun assignedButUnmaterializedConversationDoesNotGetEarlySidecar() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val choice = ModelChoice.Group("group-2")
        val catalog = FakeMainModelCatalog(global = "m1", options = listOf(MainModelOption(choice, "Group", group = true)),
            labels = mapOf(choice to "Group"), allowed = setOf(choice))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store,
            mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.newConversation()
        val id = vm.ui.value.conversationId!!
        assertFalse(store.exists(id))

        vm.chooseMainModel(choice)
        assertFalse(java.io.File(dir, "$id.settings.json").exists())
        assertTrue(vm.send("First sentence", ok))
        assertEquals(choice, store.settings(id).main)
    }

    @Test fun unavailableChoiceIsRetainedWhileChipShowsGlobalFallback() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("One", "Ace", "succeeded"))
        val gone = ModelChoice.Model("gone")
        store.setSettings(id, com.wangzan101.ultronpro.chat.ConversationSettings(gone))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store,
            mainModels = FakeMainModelCatalog(global = "m1"), shownTask = shown, activeConversations = active).also { runCurrent() }

        vm.openConversation(id)
        runCurrent()
        assertTrue(vm.ui.value.mainModel.fallback)
        assertEquals("m1", vm.ui.value.mainModel.label)
        assertEquals(gone, vm.ui.value.mainModel.override)
        assertEquals(gone, store.settings(id).main)
    }

    @Test fun catalogChangesRefreshChipWithoutChangingStoredChoice() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val catalog = FakeMainModelCatalog(global = "m1")
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }
        assertEquals("m1", vm.ui.value.mainModel.label)

        catalog.global = "m3"
        catalog.changes.emit(Unit)
        runCurrent()
        assertEquals("m3", vm.ui.value.mainModel.label)
        assertNull(vm.ui.value.mainModel.override)
    }

    @Test fun switchingConversationsDoesNotCarryPendingChoice() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-2")
        val catalog = FakeMainModelCatalog(global = "m1", labels = mapOf(choice to "m2"), allowed = setOf(choice))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.chooseMainModel(choice)
        vm.newConversation()
        assertNull(vm.ui.value.mainModel.override)
        assertEquals("m1", vm.ui.value.mainModel.label)
        assertTrue(vm.send("Follow the whole world", ok))
        assertNull(store.settings(vm.ui.value.conversationId!!).main)
    }

    @Test fun abandonedUnnumberedChoiceDoesNotReturnAfterOpeningExistingAndStartingNew() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val existing = store.newConversation()
        store.append(existing, Turn("Existing", "Answer", "succeeded"))
        val choice = ModelChoice.Model("cfg-2")
        val catalog = FakeMainModelCatalog(global = "m1", labels = mapOf(choice to "m2"), allowed = setOf(choice))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }

        vm.chooseMainModel(choice)
        vm.openConversation(existing)
        vm.newConversation()

        assertTrue(vm.ui.value.conversationId != existing)
        assertNull(vm.ui.value.mainModel.override)
        assertEquals("m1", vm.ui.value.mainModel.label)
        assertTrue(vm.send("Follow the whole world", ok))
        assertNull(store.settings(vm.ui.value.conversationId!!).main)
    }

    @Test fun assignedDraftChoiceDoesNotLeakIntoAnotherConversation() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val existing = store.newConversation()
        store.append(existing, Turn("Existing", "Answer", "succeeded"))
        val choice = ModelChoice.Model("cfg-2")
        val catalog = FakeMainModelCatalog(global = "m1", labels = mapOf(choice to "m2"), allowed = setOf(choice))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store,
            mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }

        vm.chooseMainModel(choice)
        val draft = vm.claimConversation()
        vm.openConversation(existing)
        assertTrue(vm.send("Do not touch old conversations", ok))

        assertNull(store.settings(existing).main)
        assertFalse(java.io.File(tmp.root, "$draft.settings.json").exists())
    }
}

private class FakeMainModelCatalog(
    var global: String? = null,
    private val options: List<MainModelOption> = emptyList(),
    private val labels: Map<ModelChoice, String> = emptyMap(),
    private val allowed: Set<ModelChoice> = emptySet(),
) : MainModelCatalog {
    override val changes = MutableSharedFlow<Unit>()
    override fun options(): List<MainModelOption> = options
    override fun usable(choice: ModelChoice?): ModelChoice? = choice?.takeIf { it in allowed }
    override fun label(choice: ModelChoice): String? = labels[choice]
    override fun globalLabel(): String? = global
    override fun isGroup(choice: ModelChoice): Boolean = choice is ModelChoice.Group
}
