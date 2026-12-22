package com.wangzan101.ultronpro.voicecall.ui

import androidx.compose.ui.test.assertCountEquals
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.calls.CallRealtimeSession
import com.wangzan101.ultronpro.calls.VolcRealtimeEvent
import com.wangzan101.ultronpro.calls.VolcRealtimeException
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.voicecall.EndReason
import com.wangzan101.ultronpro.voicecall.VoiceCallAudio
import com.wangzan101.ultronpro.voicecall.VoiceCallAudioRoute
import com.wangzan101.ultronpro.voicecall.VoiceCallError
import com.wangzan101.ultronpro.voicecall.VoiceCallFeed
import com.wangzan101.ultronpro.voicecall.VoiceCallSession
import com.wangzan101.ultronpro.voicecall.VoiceCallState
import com.wangzan101.ultronpro.voicecall.VoiceCallTranscript
import com.wangzan101.ultronpro.voicecall.ECHO_WINDOW_CAPACITY_CHARS
import com.wangzan101.ultronpro.voicecall.RingBuffer
import com.wangzan101.ultronpro.voicecall.VoiceCallRequest
import com.wangzan101.ultronpro.voicecall.VoiceDeskBridge
import com.wangzan101.ultronpro.voicecall.typedDeskResult
import com.wangzan101.ultronpro.core.frontdesk.DeskLedger
import com.wangzan101.ultronpro.core.frontdesk.DeskReport
import com.wangzan101.ultronpro.core.frontdesk.DeskSink
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPhase
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPort
import com.wangzan101.ultronpro.core.frontdesk.DeskToolExecutor
import com.wangzan101.ultronpro.core.frontdesk.DispatchOutcome
import com.wangzan101.ultronpro.core.frontdesk.FrontDesk
import com.wangzan101.ultronpro.core.frontdesk.ReportPolicy
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Smoke on the call page: fake audio + fake real-time conversation injection (refer to the handwriting fake mode of VoiceHoldTest), without the need for real microphones and real services.
 * Chain: Connect → Listen (electrical waveform) → Play animation → Interrupt → Hang up → Retry → Upper limit; Permission denied → Go to settings; Lack of credentials → Go to configuration.
 */
@RunWith(AndroidJUnit4::class)
class VoiceCallPageTest {

    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var scope: CoroutineScope

    @Before fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After fun tearDown() {
        scope.cancel()
    }

    /** Fake audio device: full green channel, the acquisition block is fed by the test, and the number of interruptions/starts and stops is recorded. */
    private class FakeAudio : VoiceCallAudio {
        override val micSilenced = MutableStateFlow(false)
        private val capture = Channel<ShortArray>(Channel.UNLIMITED)
        override val captureChunks: ReceiveChannel<ShortArray> get() = capture
        @Volatile override var onFocusLost: (() -> Unit)? = null
        @Volatile var interruptCount = 0
        @Volatile var focusAbandons = 0

        fun offerChunk(amplitude: Short = 500) {
            check(capture.trySend(ShortArray(320) { amplitude }).isSuccess)
        }

        override fun isTelephonyBusy() = false
        override fun requestCallAudio() = true
        override fun abandonCallAudio() { focusAbandons++ }
        override fun startCapture(inputSource: Int) = true
        override fun stopCapture() {}
        override fun startPlayback() = true
        override suspend fun writePlayback(pcm: ByteArray, byteCount: Int) {}
        override fun interruptPlayback() { interruptCount++ }
        override fun stopPlayback() {}
    }

    /** Fake live session: events are fed by the test; tool results are noted. */
    private class FakeRealtime : CallRealtimeSession {
        private val incoming = Channel<VolcRealtimeEvent>(Channel.UNLIMITED)
        override val events: Flow<VolcRealtimeEvent> = flow { for (event in incoming) emit(event) }
        val toolResults = mutableListOf<Pair<String, JsonObject>>()

        fun emit(event: VolcRealtimeEvent) { check(incoming.trySend(event).isSuccess) }
        override fun sendPcm16(bytes: ByteArray, byteCount: Int) = true
        override fun sendGreeting(text: String) = true
        override fun setMuted(muted: Boolean) = true
        override fun sendToolResult(callId: String, result: JsonObject): Boolean {
            toolResults += callId to result
            return true
        }
        override fun close() {}
    }

    /** Fake background: The Nth order is issued and tN is issued. The status is the flow with the same name in [flows]; note the cancellation. */
    private class FakePort(private val flows: Map<String, MutableStateFlow<TaskState>>) : DeskTaskPort {
        private var count = 0
        val cancelled = mutableListOf<String>()
        @Synchronized
        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome =
            DispatchOutcome.Started("t${++count}")
        override fun state(taskId: String): StateFlow<TaskState>? = flows[taskId]
        override fun queuePosition(taskId: String): Int? = null
        override fun steer(taskId: String, words: String) = true
        override fun answer(taskId: String, words: String) = true
        override fun cancel(taskId: String): Boolean { cancelled += taskId; return true }
    }

    /**
     * A fake call: the real session connects to the fake device; [connect] determines the success or failure of the connection (can be multiple times, cooperate with retry).
     * The frontend, bridge, and dialogue flow are connected in the same way as production assembly (the backend is replaced by [FakePort]).
     * The connection starts as soon as the session is created. At this time, the variables in the test have not been assigned: [connect] uses this call as the receiver, and connects its own [rt] without passing external variables.
     */
    private inner class Call(
        flows: Map<String, MutableStateFlow<TaskState>> = emptyMap(),
        connect: suspend Call.(Int) -> CallRealtimeSession,
        idleMs: Long? = 600_000L,
    ) {
        val audio = FakeAudio()
        val rt = FakeRealtime()
        val feed = VoiceCallFeed()
        val port = FakePort(flows)
        val transcript = VoiceCallTranscript(
            conversationId = { null },
            appendTurn = { _, _ -> },
        )
        private val ledger = DeskLedger()
        val desk = FrontDesk("conv-1", scope, port, ledger, ReportPolicy(System::currentTimeMillis), object : DeskSink {
            override suspend fun record(conversationId: String, report: DeskReport) {}
        })
        private val echoWindow = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        private val gate = VoiceCallRequest(echoWindow)
        private val executor = DeskToolExecutor(port, ledger, gate, System::currentTimeMillis, "conv-1") {
            desk.track(it.taskId, it.title)
        }
        private val bridge = VoiceDeskBridge(desk, executor, { rt }, { it.title }, echoWindow::append)
        val busy = desk.active.map { views -> views.any { it.state == DeskTaskPhase.Running || it.state == DeskTaskPhase.Queued } }
            .stateIn(scope, SharingStarted.Eagerly, false)
        lateinit var session: VoiceCallSession

        init {
            session = VoiceCallSession(
                scope = scope,
                audio = audio,
                foregroundResumed = MutableStateFlow(true),
                connect = { attempt -> connect(attempt) },
                greeting = "Hello",
                echoWindow = echoWindow,
                requestGate = gate,
                onDeskCall = { callId, name, args -> scope.launch { bridge.onFunctionCall(callId, name, args) } },
                onTypedText = { text ->
                    scope.launch {
                        typedDeskResult(bridge.dispatchTyped(text)).let {
                            transcript.onAssistant(it)
                            feed.onAssistant(it)
                        }
                        session.onLocalReply()
                    }
                },
                onUserTranscript = { text, isFinal ->
                    feed.onUser(text, isFinal)
                    if (isFinal) transcript.onUser(text)
                },
                onAssistantTranscript = { text, isFinal ->
                    feed.onAssistant(text)
                    if (isFinal) transcript.onAssistant(text)
                },
                onAssistantDraft = feed::onAssistantDraft,
                idleMs = idleMs,
            )
            bridge.attach()
            scope.launch { desk.active.collect(feed::onTasks) }
        }
    }

    /**
     * Turn off the animation and then draw: When the dot matrix ball is on with the animation, every frame will have the next frame, and the interface test will never wait until it is idle (ComposeNotIdle);
     * After turning it off, the ball will be drawn still according to the shape and level, and the testTag of the shape will not change.
     */
    @androidx.compose.runtime.Composable
    private fun StillTheme(content: @androidx.compose.runtime.Composable () -> Unit) = UltronProTheme(reduceMotion = true, content = content)

    private fun show(
        call: Call,
        onCollapse: () -> Unit = {},
        screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
        frames: (String) -> StateFlow<android.graphics.Bitmap?>? = { null },
        onOpenTask: (String) -> Unit = {},
        calls: List<com.wangzan101.ultronpro.chat.ConversationCall> = emptyList(),
        onOpenRecord: (String) -> Unit = {},
    ) {
        val audioRoute = VoiceCallAudioRoute(InstrumentationRegistry.getInstrumentation().targetContext)
        val holder = VoiceCallHolder(call.session, call.busy, audioRoute, call.transcript, call.feed, screens, frames)
        compose.setContent {
            StillTheme {
                VoiceCallPage(holder, onCollapse, { onOpenTask(it.taskId) }, calls, onOpenRecord)
            }
        }
    }

    private fun awaitState(session: VoiceCallSession, timeoutMs: Long = 5_000, pred: (VoiceCallState) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (!pred(session.state.value) && SystemClock.uptimeMillis() < deadline) Thread.sleep(20)
        assertTrue("state is ${session.state.value}", pred(session.state.value))
    }

    private fun awaitValue(timeoutMs: Long = 5_000, pred: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (!pred() && SystemClock.uptimeMillis() < deadline) Thread.sleep(20)
        assertTrue(pred())
    }

    /** Wait for a text node to appear (the conversation flows through the foreground → the feed is updated asynchronously, direct assertion may be empty). */
    private fun awaitText(text: String, timeoutMs: Long = 5_000) {
        compose.waitUntil(timeoutMs) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    /** The shape of the ball is read from testTag (the point ball no longer reads the English enumeration name to TalkBack). */
    private fun ballMode(): String? {
        for (mode in listOf("Web", "Globe", "Wave", "Orbits")) {
            if (compose.onAllNodesWithTag("voicecall-ball-" + mode).fetchSemanticsNodes().isNotEmpty()) return mode
        }
        return null
    }

    private fun awaitBall(mode: String) {
        compose.waitUntil(5_000) { ballMode() == mode }
        assertEquals(mode, ballMode())
    }

    /** On: feed a quiet first block, wait until Active. */
    private fun reachActive(call: Call) {
        call.audio.offerChunk(amplitude = 100)
        awaitState(call.session) { it is VoiceCallState.Active }
    }

    private fun pcm(sample: Short, bytes: Int): ByteArray {
        val out = ByteArray(bytes)
        for (i in 0 until bytes / 2) {
            out[2 * i] = (sample.toInt() and 0xFF).toByte()
            out[2 * i + 1] = (sample.toInt() shr 8 and 0xFF).toByte()
        }
        return out
    }

    // ---------- Connect → Listen → Play animation → Interrupt → Hang up → Retry → Upper limit ----------

    @Test fun connectingShowsStatusAndWebBallThenActiveShowsClockAndGlobe() {
        val gate = kotlinx.coroutines.CompletableDeferred<CallRealtimeSession>()
        val call = Call(connect = { gate.await() })
        show(call)
        // Connecting: Status word + Web form ball; timing not started
        compose.onNodeWithText("Connecting..").assertIsDisplayed()
        awaitBall("Web")

        // Service is on: check the microphone
        gate.complete(call.rt)
        reachActive(call)
        compose.onNodeWithText("I'm listening to you").assertIsDisplayed()
        // Time in the hanger and enter the semantics of the button, press uncommitted trees
        compose.onNodeWithTag("voicecall-clock", useUnmergedTree = true).assertTextEquals("0:00")
        awaitBall("Globe")
        call.session.end(EndReason.Hangup)
    }

    @Test fun micLevelSwitchesBallToWave() {
        val call = Call(connect = { rt })
        show(call)
        reachActive(call)
        awaitBall("Globe")
        // User opening: Sound pick-up block in, ball in for Wave
        repeat(3) { call.audio.offerChunk(amplitude = 4_000) }
        awaitBall("Wave")
        call.session.end(EndReason.Hangup)
    }

    @Test fun cloudAudioDrivesSpeakerLevelAndWave() {
        val call = Call(connect = { rt })
        show(call)
        reachActive(call)
        awaitBall("Globe")
        // Assistant broadcast: cloud-to-heart into play queue, flattening, ball-to-tkökt
        call.rt.emit(VolcRealtimeEvent.Audio(pcm(4_000, 4_800)))
        awaitBall("Wave")
        call.session.end(EndReason.Hangup)
    }

    @Test fun workingTaskShowsTaskCardAndStatusLines() {
        //The progress on the task card is based on the sentence (narration) of the task that is shown to others, not the step remarks.
        val flow = MutableStateFlow<TaskState>(TaskState.Running(1, "open_app", narration = "Opening settings"))
        val call = Call(mapOf("t1" to flow), connect = { rt })
        show(call)
        reachActive(call)
        // Typework: Start with a few keyboards and start with input lines, send out a list and then get the job card
        compose.onNodeWithTag("voicecall-keyboard").performClick()
        compose.onNodeWithTag("voicecall-input").performTextInput("Help me open the dark pattern")
        compose.onNodeWithTag("voicecall-send").performClick()
        awaitText("Opening settings")
        // Done: Card close mark "Final"
        flow.value = TaskState.Succeeded("It's on")
        awaitText("Completed")
        compose.onNodeWithTag("voicecall-input").assertTextEquals("")
        call.session.end(EndReason.Hangup)
    }

    @Test fun tappingATaskCardOpensItAndViewScreenShowsTheScreenOnTheCallPage() {
        val flow = MutableStateFlow<TaskState>(TaskState.Running(1, "open_app", narration = "Opening settings"))
        val call = Call(mapOf("t1" to flow), connect = { rt })
        val screens = MutableStateFlow<Set<String>>(emptySet())
        val frame = MutableStateFlow<android.graphics.Bitmap?>(android.graphics.Bitmap.createBitmap(90, 160, android.graphics.Bitmap.Config.ARGB_8888))
        val opened = mutableListOf<String>()
        show(call, screens = screens, frames = { frame }, onOpenTask = { opened += it })
        reachActive(call)
        compose.onNodeWithTag("voicecall-keyboard").performClick()
        compose.onNodeWithTag("voicecall-input").performTextInput("Help me open the dark pattern")
        compose.onNodeWithTag("voicecall-send").performClick()
        awaitText("Opening settings")
        // No screens: no "see pictures"; no screens
        compose.onAllNodesWithTag("voicecall-task-screen").assertCountEquals(0)
        val taskId = call.feed.items.value.filterIsInstance<com.wangzan101.ultronpro.voicecall.VoiceCallFeedItem.Task>().single().taskId
        screens.value = setOf(taskId)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("voicecall-task-screen").fetchSemanticsNodes().isNotEmpty() }
        // Dot "Look at the image": the image appears on the page of the call, and does not leave the call; x turn it off
        compose.onNodeWithTag("voicecall-task-screen").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("voicecall-screen-panel").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(opened.isEmpty())
        compose.onNodeWithTag("voicecall-screen-close").performClick()
        compose.onAllNodesWithTag("voicecall-screen-panel").assertCountEquals(0)
        // Point card: give the host the task to open
        compose.onNodeWithTag("voicecall-task").performClick()
        assertEquals(listOf(taskId), opened)
        // When you're done, you stop showing "see the picture."
        flow.value = TaskState.Succeeded("It's on")
        awaitText("Completed")
        compose.onAllNodesWithTag("voicecall-task-screen").assertCountEquals(0)
        call.session.end(EndReason.Hangup)
    }

    @Test fun bargeInInterruptsPlaybackButNeverCancelsTheRunningTask() {
        //The progress on the task card is based on the sentence (narration) of the task that is shown to others, not the step remarks.
        val flow = MutableStateFlow<TaskState>(TaskState.Running(1, "open_app", narration = "Opening settings"))
        val call = Call(mapOf("t1" to flow), connect = { rt })
        show(call)
        reachActive(call)
        compose.onNodeWithTag("voicecall-keyboard").performClick()
        compose.onNodeWithTag("voicecall-input").performTextInput("Help me open the dark pattern")
        compose.onNodeWithTag("voicecall-send").performClick()
        awaitText("Opening settings")
        // User opening: Only play is stopped and backstage jobs run as usual
        call.rt.emit(VolcRealtimeEvent.UserSpeaking)
        awaitValue { call.audio.interruptCount == 1 }
        assertTrue(call.port.cancelled.isEmpty())
        assertTrue(flow.value is TaskState.Running)
        compose.onAllNodesWithText("Opening settings").fetchSemanticsNodes().isNotEmpty().let(::assertTrue)
        call.session.end(EndReason.Hangup)
    }

    @Test fun hangupShowsEndedCopy() {
        val call = Call(connect = { rt })
        show(call)
        reachActive(call)
        compose.onNodeWithTag("voicecall-hangup").performClick()
        compose.onNodeWithText("The call is over").assertIsDisplayed()
        assertTrue(call.session.state.value is VoiceCallState.Ended)
        assertEquals(1, call.audio.focusAbandons)
    }

    @Test fun failureShowsErrorCopyAndRetryRerunsTheFlow() {
        val attempts = AtomicInteger(0)
        val call = Call(connect = {
            if (attempts.incrementAndGet() == 1) throw VolcRealtimeException(VolcRealtimeException.Kind.TIMEOUT) else rt
        })
        show(call)
        // First failure: Error file (topbar + one each) + try again locally
        awaitText("Connect timed out. Try again")
        compose.onNodeWithTag("voicecall-retry").performClick()
        reachActive(call)
        compose.onNodeWithText("I'm listening to you").assertIsDisplayed()
        assertEquals(2, attempts.get())
        call.session.end(EndReason.Hangup)
    }

    @Test fun aQuietCallEndsWithItsOwnCopy() {
        val call = Call(connect = { rt }, idleMs = 300L)
        show(call)
        reachActive(call)
        awaitState(call.session) { it == VoiceCallState.Ended(EndReason.Idle, idleMinutes = 1) }
        compose.onNodeWithText("1, no movement in minutes", substring = true).assertIsDisplayed()
    }

    @Test fun collapseInvokesCallback() {
        val collapses = AtomicInteger(0)
        val call = Call(connect = { rt })
        show(call, onCollapse = { collapses.incrementAndGet() })
        reachActive(call)
        compose.onNodeWithTag("voicecall-collapse").performClick()
        assertEquals(1, collapses.get())
        call.session.end(EndReason.Hangup)
    }

    @Test fun theLastCallLinkJumpsToItAndThePageHasNoMenu() {
        val picked = mutableListOf<String>()
        val earlier = com.wangzan101.ultronpro.chat.ConversationCall("old", 1_000L, 61_000L, spoke = true)
        val call = Call(connect = { rt })
        show(call, calls = listOf(earlier), onOpenRecord = { picked += it })
        reachActive(call)
        compose.onNodeWithTag("voicecall-last-call").performClick()
        assertEquals(listOf("old"), picked)
        // Phone logs and call settings from the top right corner of the chat page
        compose.onNodeWithTag("voicecall-more").assertDoesNotExist()
        call.session.end(EndReason.Hangup)
    }

    // ---------- Permissions / Credentials Gate ----------

    @Test fun permissionGateRequestsThenPointsToSettings() {
        val requests = AtomicInteger(0)
        val settings = AtomicInteger(0)
        var stage by mutableStateOf(VoiceCallGateStage.NeedPermission)
        compose.setContent {
            StillTheme {
                VoiceCallGate(
                    stage,
                    onRequestPermission = { requests.incrementAndGet() },
                    onOpenSettings = { settings.incrementAndGet() },
                    onGoConfigure = {},
                    onCollapse = {},
                )
            }
        }
        compose.onNodeWithText("Voice calls need to be microphoned").assertIsDisplayed()
        compose.onNodeWithText("Allowed microphones").performClick()
        assertEquals(1, requests.get())
        // User rejected: Change to System Settings
        stage = VoiceCallGateStage.PermissionDenied
        compose.onNodeWithText("To set it up").performClick()
        assertEquals(1, settings.get())
    }

    @Test fun credentialsGatePointsToSetup() {
        val setups = AtomicInteger(0)
        compose.setContent {
            StillTheme {
                VoiceCallGate(
                    VoiceCallGateStage.NeedCredentials,
                    onRequestPermission = {},
                    onOpenSettings = {},
                    onGoConfigure = { setups.incrementAndGet() },
                    onCollapse = {},
                )
            }
        }
        compose.onNodeWithText("Configure live voice first").assertIsDisplayed()
        compose.onNodeWithText("To configure").performClick()
        assertEquals(1, setups.get())
    }

    @Test fun unsupportedProtocolGateExplainsAndPointsToSetup() {
        val setups = AtomicInteger(0)
        compose.setContent {
            StillTheme {
                VoiceCallGate(
                    VoiceCallGateStage.UnsupportedProtocol,
                    onRequestPermission = {},
                    onOpenSettings = {},
                    onGoConfigure = { setups.incrementAndGet() },
                    onCollapse = {},
                )
            }
        }
        compose.onNodeWithText("Voice calls need compatible configuration").assertIsDisplayed()
        compose.onNodeWithText("To configure").performClick()
        assertEquals(1, setups.get())
    }
}
