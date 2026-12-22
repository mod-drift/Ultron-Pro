package com.wangzan101.ultronpro.voicecall

import android.media.MediaRecorder
import com.wangzan101.ultronpro.calls.CallRealtimeSession
import com.wangzan101.ultronpro.calls.VolcRealtimeEvent
import com.wangzan101.ultronpro.calls.VolcRealtimeException
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.frontdesk.DeskLedger
import com.wangzan101.ultronpro.core.frontdesk.DeskToolExecutor
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import com.wangzan101.ultronpro.core.frontdesk.FrontDesk
import com.wangzan101.ultronpro.core.frontdesk.ReportPolicy
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceCallSessionTest {

    private class FakeAudio : VoiceCallAudio {
        override val micSilenced = MutableStateFlow(false)
        private val capture = Channel<ShortArray>(100)
        override val captureChunks: ReceiveChannel<ShortArray> get() = capture
        override var onFocusLost: (() -> Unit)? = null
        var telephonyBusy = false
        var focusGranted = true
        val attemptedSources = mutableListOf<Int>()
        val failingSources = mutableSetOf<Int>()
        var failPlaybackStart = false
        var writeFailure: IOException? = null
        var writeGate: CompletableDeferred<Unit>? = null
        val written = mutableListOf<ByteArray>()
        var interruptCount = 0
        var captureStops = 0
        var playbackStarts = 0
        var playbackStops = 0
        var focusAbandons = 0

        fun offerChunk(chunk: ShortArray = ShortArray(320) { 500 }) {
            check(capture.trySend(chunk).isSuccess)
        }

        override fun isTelephonyBusy() = telephonyBusy
        override fun requestCallAudio() = focusGranted
        override fun abandonCallAudio() { focusAbandons++ }
        override fun startCapture(inputSource: Int): Boolean {
            attemptedSources += inputSource
            return inputSource !in failingSources
        }
        override fun stopCapture() { captureStops++ }
        override fun startPlayback(): Boolean {
            if (failPlaybackStart) return false
            playbackStarts++
            return true
        }
        override suspend fun writePlayback(pcm: ByteArray, byteCount: Int) {
            writeFailure?.let { throw it }
            writeGate?.await()
            written += pcm.copyOf(byteCount)
        }
        override fun interruptPlayback() { interruptCount++ }
        override fun stopPlayback() { playbackStops++ }
    }

    private class FakeRealtime : CallRealtimeSession {
        private val incoming = Channel<VolcRealtimeEvent>(Channel.UNLIMITED)
        override val events: Flow<VolcRealtimeEvent> = flow { for (event in incoming) emit(event) }
        val sentPcm = mutableListOf<ByteArray>()
        val greetings = mutableListOf<String>()
        val toolResults = mutableListOf<Pair<String, JsonObject>>()
        val mutes = mutableListOf<Boolean>()
        var failSendPcm = false
        var closed = false

        fun emit(event: VolcRealtimeEvent) { check(incoming.trySend(event).isSuccess) }
        override fun sendPcm16(bytes: ByteArray, byteCount: Int): Boolean {
            if (failSendPcm) return false
            sentPcm += bytes.copyOf(byteCount)
            return true
        }
        override fun sendGreeting(text: String): Boolean { greetings += text; return true }
        override fun setMuted(muted: Boolean): Boolean { mutes += muted; return true }
        override fun sendToolResult(callId: String, result: JsonObject): Boolean {
            toolResults += callId to result
            return true
        }
        var acceptsText = false
        val texts = mutableListOf<String>()
        /** Whether to accept the prompts that allow the model to continue talking (standard mode, real-time protocol that can add system items); if not, the conversation will be changed to [notices]. */
        var acceptsCue = true
        val cues = mutableListOf<String>()
        val notices = mutableListOf<String>()
        override fun sendCue(text: String, ended: (spoken: Boolean) -> Unit): Boolean {
            if (!acceptsCue) return false
            cues += text
            return true
        }
        override fun sendNotice(text: String, ended: (spoken: Boolean) -> Unit): Boolean {
            notices += text
            return true
        }
        override fun sendUserText(text: String): Boolean {
            if (!acceptsText) return false
            texts += text
            return true
        }
        override fun close() { closed = true }
    }

    private class Harness(
        scope: CoroutineScope,
        greeting: String = GREETING,
        idleMs: Long? = 600_000L,
        connect: suspend (Int) -> CallRealtimeSession,
        onDeskCall: (String, String, JsonObject) -> Unit = { _, _, _ -> },
        onTypedText: (String) -> Unit = {},
        clockNanos: () -> Long,
        nowMillis: () -> Long,
        echoWindow: RingBuffer<String> = RingBuffer(ECHO_WINDOW_CAPACITY_CHARS),
        requestGate: VoiceCallRequest = VoiceCallRequest(echoWindow),
    ) {
        val audio = FakeAudio()
        val rt = FakeRealtime()
        val foreground = MutableStateFlow(true)
        val userTranscripts = mutableListOf<Pair<String, Boolean>>()
        val assistantTranscripts = mutableListOf<Pair<String, Boolean>>()
        val assistantDrafts = mutableListOf<String>()
        val session = VoiceCallSession(
            scope = scope,
            audio = audio,
            foregroundResumed = foreground,
            connect = connect,
            greeting = greeting,
            echoWindow = echoWindow,
            requestGate = requestGate,
            onDeskCall = onDeskCall,
            onTypedText = onTypedText,
            onUserTranscript = { text, isFinal -> userTranscripts += text to isFinal },
            onAssistantTranscript = { text, isFinal -> assistantTranscripts += text to isFinal },
            onAssistantDraft = { assistantDrafts += it },
            idleMs = idleMs,
            idleCue = IDLE_CUE,
            idleLine = IDLE_LINE,
            clockNanos = clockNanos,
            nowMillis = nowMillis,
        )
    }

    private fun harness(
        scope: CoroutineScope,
        greeting: String = GREETING,
        idleMs: Long? = 600_000L,
        connect: suspend (Int) -> CallRealtimeSession,
        onDeskCall: (String, String, JsonObject) -> Unit = { _, _, _ -> },
        onTypedText: (String) -> Unit = {},
        clockNanos: () -> Long,
        nowMillis: () -> Long,
    ) = Harness(scope, greeting, idleMs, connect, onDeskCall, onTypedText, clockNanos, nowMillis)

    private fun reachActive(h: Harness, scope: kotlinx.coroutines.test.TestScope) {
        h.audio.offerChunk()
        scope.runCurrent()
        assertTrue("expected Active but was ${h.session.state.value}", h.session.state.value is VoiceCallState.Active)
    }

    private fun requestCall(callId: String, utterance: String) = VolcRealtimeEvent.FunctionCall(
        callId, DeskTools.DISPATCH, buildJsonObject { put("words", utterance); put("title", "t") },
    )

    private fun JsonObject.words() = getValue("words").jsonPrimitive.content

    @Test fun `starts in connecting state`() = runTest {
        val h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { throw AssertionError("unused") })
        assertTrue(h.session.state.value is VoiceCallState.Connecting)
    }

    @Test fun `happy path connects checks mic plays tone and greets once`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        assertTrue(h.session.state.value is VoiceCallState.MicCheck)
        reachActive(h, this)
        assertEquals(listOf(false), h.rt.mutes)
        assertEquals(listOf(GREETING), h.rt.greetings)
        assertEquals(1, h.audio.playbackStarts)
        assertEquals(listOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION), h.audio.attemptedSources)
        // The first entry on the play is a local sound, before any cloud audio
        assertTrue(h.audio.written.single().contentEquals(VoiceCallTone.connectTonePcm()))
        assertEquals(0f, h.session.speakerLevel.value, 0.001f)
    }

    @Test fun `foreground timeout ends as background`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        h.foreground.value = false
        runCurrent()
        assertTrue(h.session.state.value is VoiceCallState.Connecting)
        advanceTimeBy(2_999L)
        runCurrent()
        assertTrue(h.session.state.value is VoiceCallState.Connecting)
        advanceTimeBy(2L)
        runCurrent()
        assertEquals(VoiceCallState.Ended(EndReason.Background), h.session.state.value)
    }

    @Test fun `foreground arriving inside the window continues the call`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        h.foreground.value = false
        runCurrent()
        advanceTimeBy(2_000L)
        h.foreground.value = true
        runCurrent()
        assertTrue(h.session.state.value is VoiceCallState.MicCheck)
        reachActive(h, this)
    }

    @Test fun `telephony busy fails with busy`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        h.audio.telephonyBusy = true
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.Busy, 1), h.session.state.value)
    }

    @Test fun `focus denial fails with audio focus`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        h.audio.focusGranted = false
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.AudioFocus, 1), h.session.state.value)
    }

    @Test fun `focus loss during the call fails with audio focus`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.audio.onFocusLost?.invoke()
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.AudioFocus, 1), h.session.state.value)
        assertEquals(1, h.audio.focusAbandons)
    }

    @Test fun `silent mic within three seconds fails mic silent`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        assertTrue(h.session.state.value is VoiceCallState.MicCheck)
        advanceTimeBy(2_999L)
        runCurrent()
        assertTrue(h.session.state.value is VoiceCallState.MicCheck)
        advanceTimeBy(2L)
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.MicSilent, 1), h.session.state.value)
    }

    @Test fun `system silenced mic fails mic silent`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        h.audio.micSilenced.value = true
        h.audio.offerChunk()
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.MicSilent, 1), h.session.state.value)
    }

    @Test fun `zero chunks while the mic warms up are not a silent mic`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        // The audio hardware that just cut the mode of communication starts with a few pieces of all the preheat, not a mic
        repeat(3) { h.audio.offerChunk(ShortArray(320)) }
        runCurrent()
        assertTrue(h.session.state.value is VoiceCallState.MicCheck)
        h.audio.offerChunk()
        runCurrent()
        assertTrue(h.session.state.value !is VoiceCallState.Failed)
    }

    @Test fun `only zero chunks for three seconds fails mic silent`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        h.audio.offerChunk(ShortArray(320))
        runCurrent()
        assertTrue(h.session.state.value is VoiceCallState.MicCheck)
        advanceTimeBy(1_500L)
        h.audio.offerChunk(ShortArray(320))
        runCurrent()
        assertTrue(h.session.state.value is VoiceCallState.MicCheck)
        advanceTimeBy(1_501L)
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.MicSilent, 1), h.session.state.value)
    }

    @Test fun `voice communication failure falls back to plain mic`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        h.audio.failingSources += MediaRecorder.AudioSource.VOICE_COMMUNICATION
        runCurrent()
        reachActive(h, this)
        assertEquals(
            listOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.MIC),
            h.audio.attemptedSources,
        )
    }

    @Test fun `all capture sources failing is mic silent`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        h.audio.failingSources += MediaRecorder.AudioSource.VOICE_COMMUNICATION
        h.audio.failingSources += MediaRecorder.AudioSource.MIC
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.MicSilent, 1), h.session.state.value)
        assertEquals(2, h.audio.attemptedSources.size)
    }

    @Test fun `connect auth failure maps to auth error`() = runTest {
        val h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { throw VolcRealtimeException(VolcRealtimeException.Kind.AUTH) })
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.Auth, 1), h.session.state.value)
    }

    @Test fun `connect timeout maps to connect timeout`() = runTest {
        val h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { throw VolcRealtimeException(VolcRealtimeException.Kind.TIMEOUT) })
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.ConnectTimeout, 1), h.session.state.value)
    }

    @Test fun `session closed mid call is disconnected`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.Closed)
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.Disconnected, 1), h.session.state.value)
    }

    @Test fun `provider failure mid call maps error kind`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.Failed(VolcRealtimeException(VolcRealtimeException.Kind.RATE_LIMITED)))
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.RateLimited, 1), h.session.state.value)
    }

    @Test fun `retry reruns the whole flow and increments the attempt`() = runTest {
        lateinit var h: Harness
        val attempts = mutableListOf<Int>()
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { attempt ->
            attempts += attempt
            if (attempt < 3) throw VolcRealtimeException(VolcRealtimeException.Kind.AUTH) else h.rt
        })
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.Auth, 1), h.session.state.value)
        h.session.retry()
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.Auth, 2), h.session.state.value)
        h.session.retry()
        runCurrent()
        assertTrue(h.session.state.value is VoiceCallState.MicCheck)
        reachActive(h, this)
        assertEquals(listOf(1, 2, 3), attempts)
    }

    @Test fun `retry is ignored outside the failed state`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        val active = h.session.state.value
        h.session.retry()
        runCurrent()
        assertEquals(active, h.session.state.value)
        h.session.hangup()
        runCurrent()
        h.session.retry()
        runCurrent()
        assertEquals(VoiceCallState.Ended(EndReason.Hangup), h.session.state.value)
    }

    @Test fun `hangup ends with full cleanup and is idempotent`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.session.hangup()
        h.session.hangup()
        runCurrent()
        assertEquals(VoiceCallState.Ended(EndReason.Hangup), h.session.state.value)
        assertEquals(1, h.audio.captureStops)
        assertEquals(1, h.audio.playbackStops)
        assertEquals(1, h.audio.focusAbandons)
        assertTrue(h.rt.closed)
        h.session.hangup()
        runCurrent()
        assertEquals(VoiceCallState.Ended(EndReason.Hangup), h.session.state.value)
        assertEquals(1, h.audio.captureStops)
    }

    @Test fun `hangup while connecting cancels the attempt`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        h.foreground.value = false
        runCurrent()
        assertTrue(h.session.state.value is VoiceCallState.Connecting)
        h.session.hangup()
        runCurrent()
        assertEquals(VoiceCallState.Ended(EndReason.Hangup), h.session.state.value)
    }

    @Test fun `phone call arriving mid-call ends it as incoming call`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.audio.telephonyBusy = true
        advanceTimeBy(VoiceCallSession.PHONE_CALL_POLL_MS + 1)
        runCurrent()
        assertEquals(VoiceCallState.Ended(EndReason.IncomingCall), h.session.state.value)
    }

    /** Hang up after being silent for so long; two minutes, reminder at the 90th second. */
    private fun quietCall(scope: kotlinx.coroutines.test.TestScope, idleMs: Long? = 120_000L): Harness {
        lateinit var h: Harness
        h = harness(scope.backgroundScope, idleMs = idleMs, clockNanos = { scope.currentTime * 1_000_000L }, nowMillis = { scope.currentTime }, connect = { h.rt })
        scope.runCurrent()
        reachActive(h, scope)
        return h
    }

    private fun kotlinx.coroutines.test.TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test fun `a quiet call is asked about 30 seconds before and hangs up at the idle limit`() = runTest {
        val h = quietCall(this)
        wait(89_000L)
        assertTrue(h.rt.cues.isEmpty())
        wait(2_000L)
        assertEquals(listOf(IDLE_CUE), h.rt.cues)
        wait(27_000L)
        assertTrue(h.session.state.value is VoiceCallState.Active)
        assertEquals("Just one reminder", 1, h.rt.cues.size)
        wait(2_000L)
        assertEquals(VoiceCallState.Ended(EndReason.Idle, idleMinutes = 2), h.session.state.value)
    }

    @Test fun `there is no overall call limit any more, only quiet ends a call`() = runTest {
        val h = quietCall(this)
        repeat(30) {
            wait(60_000L)
            h.rt.emit(VolcRealtimeEvent.UserTranscript("Yeah", isFinal = true, isCompleteFinal = true, isCurrentTurn = true))
            runCurrent()
        }
        assertTrue("We've been talking for half an hour", h.session.state.value is VoiceCallState.Active)
        assertTrue(h.rt.cues.isEmpty())
    }

    @Test fun `the user speaking, even half a sentence, starts the quiet clock again`() = runTest {
        val h = quietCall(this)
        wait(80_000L)
        h.rt.emit(VolcRealtimeEvent.UserSpeaking)
        runCurrent()
        wait(80_000L)
        h.rt.emit(VolcRealtimeEvent.UserTranscript("I think..", isFinal = false, isCompleteFinal = false, isCurrentTurn = true))
        runCurrent()
        wait(89_000L)
        assertTrue(h.rt.cues.isEmpty())
        assertTrue(h.session.state.value is VoiceCallState.Active)
        wait(32_000L)
        assertEquals(1, h.rt.cues.size)
    }

    @Test fun `typing, UltronPro speaking and task progress each start the quiet clock again`() = runTest {
        val h = quietCall(this)
        wait(80_000L)
        h.session.sendUserText("Hello?")
        runCurrent()
        wait(80_000L)
        h.rt.emit(VolcRealtimeEvent.AssistantTranscript("Yes"))
        runCurrent()
        wait(80_000L)
        h.rt.emit(VolcRealtimeEvent.Audio(ByteArray(960) { 1 }))
        runCurrent()
        wait(80_000L)
        h.session.onActivity()
        wait(80_000L)
        assertTrue(h.rt.cues.isEmpty())
        assertTrue(h.session.state.value is VoiceCallState.Active)
    }

    @Test fun `UltronPro asking whether you are still there does not itself keep the call open`() = runTest {
        val h = quietCall(this)
        wait(91_000L)
        assertEquals(1, h.rt.cues.size)
        h.rt.emit(VolcRealtimeEvent.AssistantTranscript("Are you still there?"))
        h.rt.emit(VolcRealtimeEvent.Audio(ByteArray(960) { 1 }))
        h.rt.emit(VolcRealtimeEvent.AssistantTextEnded)
        runCurrent()
        wait(30_000L)
        assertEquals(VoiceCallState.Ended(EndReason.Idle, idleMinutes = 2), h.session.state.value)
    }

    @Test fun `answering the warning keeps the call, and a later quiet spell is asked about again`() = runTest {
        val h = quietCall(this)
        wait(91_000L)
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Yes", isFinal = true, isCompleteFinal = true, isCurrentTurn = true))
        runCurrent()
        wait(60_000L)
        assertTrue(h.session.state.value is VoiceCallState.Active)
        assertEquals(1, h.rt.cues.size)
        wait(31_000L)
        assertEquals(2, h.rt.cues.size)
    }

    @Test fun `a call set never to hang up stays open however quiet`() = runTest {
        val h = quietCall(this, idleMs = null)
        wait(3_600_000L)
        assertTrue(h.session.state.value is VoiceCallState.Active)
        assertTrue(h.rt.cues.isEmpty() && h.rt.notices.isEmpty())
    }

    @Test fun `a protocol that cannot take a cue says the warning line as it is`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, idleMs = 120_000L, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        h.rt.acceptsCue = false
        runCurrent()
        reachActive(h, this)
        wait(91_000L)
        assertEquals(listOf(IDLE_LINE), h.rt.notices)
    }

    @Test fun `a short custom limit still warns before it ends`() = runTest {
        val h = quietCall(this, idleMs = 60_000L)
        wait(31_000L)
        assertEquals(1, h.rt.cues.size)
        wait(30_000L)
        assertEquals(VoiceCallState.Ended(EndReason.Idle, idleMinutes = 1), h.session.state.value)
    }

    @Test fun `external cancellation cleans up without becoming a failure`() = runTest {
        val sessionScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        lateinit var h: Harness
        h = harness(sessionScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        sessionScope.cancel()
        runCurrent()
        assertFalse(h.session.state.value is VoiceCallState.Failed)
        assertEquals(1, h.audio.captureStops)
        assertEquals(1, h.audio.playbackStops)
        assertEquals(1, h.audio.focusAbandons)
        assertTrue(h.rt.closed)
    }

    @Test fun `barge in invalidates queued audio and interrupts playback`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.audio.writeGate = CompletableDeferred()
        val pcm1 = ByteArray(480) { 0x10 }
        val pcm2 = ByteArray(480) { 0x20 }
        val pcm3 = ByteArray(480) { 0x30 }
        h.rt.emit(VolcRealtimeEvent.Audio(pcm1))
        runCurrent()
        h.rt.emit(VolcRealtimeEvent.Audio(pcm2))
        runCurrent()
        h.rt.emit(VolcRealtimeEvent.UserSpeaking)
        runCurrent()
        assertEquals(1, h.audio.interruptCount)
        assertEquals(0f, h.session.speakerLevel.value, 0.001f)
        h.audio.writeGate?.complete(Unit)
        runCurrent()
        h.rt.emit(VolcRealtimeEvent.Audio(pcm3))
        runCurrent()
        // Beep + Break pcm1 + New Generation already written; pcm3 is still in line at the time of break
        val bodies = h.audio.written.drop(1)
        assertEquals(2, bodies.size)
        assertTrue(bodies[0].contentEquals(pcm1))
        assertTrue(bodies[1].contentEquals(pcm3))
    }

    @Test fun `playback queue overflow fails with playback`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.audio.writeGate = CompletableDeferred()
        val oneSecond = ByteArray(48_000) { 1 }
        repeat(25) {
            h.rt.emit(VolcRealtimeEvent.Audio(oneSecond))
            runCurrent()
        }
        assertEquals(VoiceCallState.Failed(VoiceCallError.Playback, 1), h.session.state.value)
    }

    @Test fun `playback start failure is playback error`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        h.audio.failPlaybackStart = true
        runCurrent()
        h.audio.offerChunk()
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.Playback, 1), h.session.state.value)
    }

    @Test fun `playback write failure is playback error`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.audio.writeFailure = IOException("track dead")
        h.rt.emit(VolcRealtimeEvent.Audio(ByteArray(480) { 1 }))
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.Playback, 1), h.session.state.value)
    }

    @Test fun `tone does not count into speaker level but cloud audio does`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        assertTrue(h.audio.written.single().contentEquals(VoiceCallTone.connectTonePcm()))
        assertEquals(0f, h.session.speakerLevel.value, 0.001f)
        val loud = ByteArray(480) { i -> if (i % 2 == 0) 0xA0.toByte() else 0x0F.toByte() }
        h.rt.emit(VolcRealtimeEvent.Audio(loud))
        runCurrent()
        assertEquals(0.5f, h.session.speakerLevel.value, 0.02f)
    }

    @Test fun `captured chunks are paced upstream and drive the mic level`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        assertTrue(h.rt.sentPcm.isEmpty())
        h.audio.offerChunk(ShortArray(320) { 5_000 })
        runCurrent()
        assertEquals(1, h.rt.sentPcm.size)
        assertEquals(640, h.rt.sentPcm.single().size)
        assertEquals(0.625f, h.session.micLevel.value, 0.01f)
        h.audio.offerChunk(ShortArray(320) { 5_000 })
        advanceTimeBy(20L)
        runCurrent()
        assertEquals(2, h.rt.sentPcm.size)
    }

    @Test fun `upstream send failure is disconnected`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.rt.failSendPcm = true
        h.audio.offerChunk()
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.Disconnected, 1), h.session.state.value)
    }

    @Test fun `matching final transcript authorizes the voice request`() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt }, onDeskCall = { id, _, args -> requests += id to args.words() })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Open Wi-Fi", isFinal = true))
        h.rt.emit(requestCall("c1", "Open Wi-Fi"))
        runCurrent()
        assertEquals(listOf("c1" to "Open Wi-Fi"), requests)
        assertTrue(h.rt.toolResults.isEmpty())
        assertEquals(listOf("Open Wi-Fi" to true), h.userTranscripts)
    }

    @Test fun `one utterance authorizes several desk calls until the user speaks again`() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt }, onDeskCall = { id, _, args -> requests += id to args.words() })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Get me dinner and a car", isFinal = true))
        h.rt.emit(requestCall("c1", "Order me dinner"))
        h.rt.emit(requestCall("c2", "Get another car"))
        runCurrent()
        assertEquals(listOf("c1" to "Get me dinner and a car", "c2" to "Get me dinner and a car"), requests)
        // Users are saying again: The last sentence no longer authorizes
        h.rt.emit(VolcRealtimeEvent.UserSpeaking)
        h.rt.emit(requestCall("c3", "Get another car"))
        runCurrent()
        assertEquals(2, requests.size)
        assertTrue(h.rt.toolResults.isEmpty())
        advanceTimeBy(VoiceCallSession.HELD_CALL_MS + 1)
        assertEquals(2, requests.size)
        assertEquals("c3", h.rt.toolResults.single().first)
    }

    @Test fun `a call that beats the current transcript waits for it`() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt }, onDeskCall = { id, _, args -> requests += id to args.words() })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.UserSpeaking)
        h.rt.emit(requestCall("c1", "Open Wi-Fi"))
        h.rt.emit(VolcRealtimeEvent.PriorUserTranscriptionFailed)
        runCurrent()
        assertTrue(requests.isEmpty())
        assertTrue(h.rt.toolResults.isEmpty())
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Open the wi-ts", isFinal = true))
        runCurrent()
        assertEquals(listOf("c1" to "Open the wi-ts"), requests)
        assertTrue(h.rt.toolResults.isEmpty())
    }

    @Test fun `function call without a transcript is rejected with retry guidance`() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt }, onDeskCall = { id, _, args -> requests += id to args.words() })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(requestCall("c1", "Open Wi-Fi"))
        runCurrent()
        assertTrue(requests.isEmpty())
        val (callId, result) = h.rt.toolResults.single()
        assertEquals("c1", callId)
        assertEquals("rejected", result.getValue("status").jsonPrimitive.content)
        assertTrue(result.getValue("next").jsonPrimitive.content.contains("call_id"))
    }

    @Test fun `partial or incomplete transcripts never authorize`() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt }, onDeskCall = { id, _, args -> requests += id to args.words() })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Open Wi-Fi", isFinal = false))
        h.rt.emit(requestCall("c1", "Open Wi-Fi"))
        runCurrent()
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Open Wi-Fi", isFinal = true, isCompleteFinal = false))
        h.rt.emit(requestCall("c2", "Open Wi-Fi"))
        runCurrent()
        assertTrue(requests.isEmpty())
        assertEquals(2, h.rt.toolResults.size)
        h.rt.toolResults.forEach { (_, result) ->
            assertEquals("rejected", result.getValue("status").jsonPrimitive.content)
        }
    }

    @Test fun `assistant speech echoed back as a user request is rejected`() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt }, onDeskCall = { id, _, args -> requests += id to args.words() })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.AssistantTranscript("It's a nice day"))
        h.rt.emit(VolcRealtimeEvent.AssistantTextEnded)
        h.rt.emit(VolcRealtimeEvent.UserTranscript("It's a nice day", isFinal = true))
        h.rt.emit(requestCall("c1", "It's a nice day"))
        runCurrent()
        assertTrue(requests.isEmpty())
        assertEquals("rejected", h.rt.toolResults.single().second.getValue("status").jsonPrimitive.content)
    }

    @Test fun `the greeting feeds the echo window`() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt }, onDeskCall = { id, _, args -> requests += id to args.words() })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.UserTranscript(GREETING, isFinal = true))
        h.rt.emit(requestCall("c1", GREETING))
        runCurrent()
        assertTrue(requests.isEmpty())
        assertEquals(1, h.rt.toolResults.size)
    }

    @Test fun `the gate survives a retry and replays stay rejected`() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt }, onDeskCall = { id, _, args -> requests += id to args.words() })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Open Wi-Fi", isFinal = true))
        h.rt.emit(requestCall("c9", "Open Wi-Fi"))
        runCurrent()
        assertEquals(listOf("c9" to "Open Wi-Fi"), requests)
        h.rt.emit(VolcRealtimeEvent.Failed(VolcRealtimeException(VolcRealtimeException.Kind.NETWORK)))
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.Disconnected, 1), h.session.state.value)
        h.session.retry()
        runCurrent()
        h.audio.offerChunk()
        runCurrent()
        assertTrue(h.session.state.value is VoiceCallState.Active)
        // The greeting is only broadcast once; the beep is broadcast every time
        assertEquals(1, h.rt.greetings.size)
        assertEquals(2, h.audio.written.count { it.contentEquals(VoiceCallTone.connectTonePcm()) })
        // Same callId after reconnecting still refuses
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Open Wi-Fi", isFinal = true))
        h.rt.emit(requestCall("c9", "Open Wi-Fi"))
        runCurrent()
        assertEquals(listOf("c9" to "Open Wi-Fi"), requests)
        assertEquals("rejected", h.rt.toolResults.single().second.getValue("status").jsonPrimitive.content)
    }

    @Test fun `a failed call can be ended without a retry and stays ended`() = runTest {
        val h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { throw VolcRealtimeException(VolcRealtimeException.Kind.AUTH) })
        runCurrent()
        assertEquals(VoiceCallState.Failed(VoiceCallError.Auth, 1), h.session.state.value)
        // Users do not try again, leave directly: the call page is responsible for bringing Failed into Ended, and the front desk service is closed accordingly
        h.session.end(EndReason.Hangup)
        assertEquals(VoiceCallState.Ended(EndReason.Hangup), h.session.state.value)
        h.session.retry() // Ended is not valid after retrying
        runCurrent()
        assertEquals(VoiceCallState.Ended(EndReason.Hangup), h.session.state.value)
    }

    @Test fun `typed text goes to a session that takes text, else to the typed fallback`() = runTest {
        val typed = mutableListOf<String>()
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt }, onTypedText = { typed += it })
        runCurrent()
        reachActive(h, this)
        h.session.sendUserText(" Check the weather ")
        // The session does not accept text (real-time mode): leave it to the assembly party to dispatch the order directly
        assertEquals(listOf("Check the weather"), typed)
        assertEquals(listOf("Check the weather" to true), h.userTranscripts)
        h.session.sendUserText("   ")
        h.session.sendUserText("")
        assertEquals("No blanks", listOf("Check the weather"), typed)
        // Collect text in conversation (standard mode): When you give it a sentence, it will reply without going through the details.
        h.rt.acceptsText = true
        h.session.sendUserText("And a clock")
        assertEquals(listOf("And a clock"), h.rt.texts)
        assertEquals(listOf("Check the weather"), typed)
    }

    @Test fun `a tool call about typed text passes the gate`() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt }, onDeskCall = { id, _, args -> requests += id to args.words() })
        runCurrent()
        reachActive(h, this)
        h.rt.acceptsText = true
        h.session.sendUserText("Make me a reservation for tomorrow night")
        h.rt.emit(requestCall("c1", "I'll make a reservation for tomorrow night"))
        runCurrent()
        // If the original words are complete after release,
        assertEquals(listOf("c1" to "Make me a reservation for tomorrow night"), requests)
    }

    @Test fun `a tool without words skips the gate`() = runTest {
        val calls = mutableListOf<String>()
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt }, onDeskCall = { _, name, _ -> calls += name })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.FunctionCall("c1", DeskTools.CANCEL, buildJsonObject { put("task_id", "t1") }))
        h.rt.emit(VolcRealtimeEvent.FunctionCall("c2", "send_dtmf", buildJsonObject { put("digits", "1") }))
        runCurrent()
        assertEquals("I don't know what I'm gonna do", listOf(DeskTools.CANCEL), calls)
    }

    @Test fun `barge in interrupts speech but never cancels a desk task`() = runTest {
        val port = FakeDeskPort()
        val ledger = DeskLedger()
        val desk = FrontDesk("p", backgroundScope, port, ledger, ReportPolicy({ currentTime }), FakeDeskSink())
        val echo = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(echo)
        val executor = DeskToolExecutor(port, ledger, gate, { currentTime }, "p") { desk.track(it.taskId, it.title) }
        lateinit var h: Harness
        lateinit var bridge: VoiceDeskBridge
        h = Harness(
            backgroundScope, connect = { h.rt }, echoWindow = echo, requestGate = gate,
            onDeskCall = { id, name, args -> backgroundScope.launch { bridge.onFunctionCall(id, name, args) } },
            clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime },
        )
        bridge = VoiceDeskBridge(desk, executor, { h.rt }, { it.title })
        bridge.attach()
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Make me a reservation for tomorrow night", isFinal = true))
        h.rt.emit(requestCall("c1", "Make me a reservation for tomorrow night"))
        runCurrent()
        assertEquals("started", h.rt.toolResults.single().second.getValue("status").jsonPrimitive.content)
        h.rt.emit(VolcRealtimeEvent.Audio(ByteArray(480)))
        h.rt.emit(VolcRealtimeEvent.UserSpeaking)
        h.rt.emit(VolcRealtimeEvent.AssistantInterrupted)
        runCurrent()
        assertTrue(h.audio.interruptCount >= 1)
        assertTrue("Interpols do not cancel background tasks", port.cancels.isEmpty())
        assertTrue(port.states.getValue("t1").value is TaskState.Running)
    }

    @Test fun `answering a spoken question with one of its options reaches the task`() = runTest {
        val port = FakeDeskPort()
        val ledger = DeskLedger()
        val desk = FrontDesk("p", backgroundScope, port, ledger, ReportPolicy({ currentTime }), FakeDeskSink())
        val echo = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(echo)
        val executor = DeskToolExecutor(port, ledger, gate, { currentTime }, "p") { desk.track(it.taskId, it.title) }
        lateinit var h: Harness
        lateinit var bridge: VoiceDeskBridge
        h = Harness(
            backgroundScope, connect = { h.rt }, echoWindow = echo, requestGate = gate,
            onDeskCall = { id, name, args -> backgroundScope.launch { bridge.onFunctionCall(id, name, args) } },
            clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime },
        )
        bridge = VoiceDeskBridge(desk, executor, { h.rt }, { it.title }, echo::append)
        bridge.attach()
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Make me a reservation for tomorrow night", isFinal = true))
        h.rt.emit(requestCall("c1", "Make me a reservation for tomorrow night"))
        runCurrent()
        port.states.getValue("t1").value = TaskState.WaitingInput("Seven or eight?")
        runCurrent()
        // The question came out. The user picked an option to answer
        h.rt.emit(VolcRealtimeEvent.AssistantTranscript("The one that ordered the dailies, asking you: 7:00 or 8:00?"))
        h.rt.emit(VolcRealtimeEvent.AssistantTextEnded)
        h.rt.emit(VolcRealtimeEvent.UserSpeaking)
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Seven o'clock", isFinal = true))
        h.rt.emit(VolcRealtimeEvent.FunctionCall("c2", DeskTools.ANSWER, buildJsonObject { put("task_id", "t1"); put("words", "Seven o'clock") }))
        runCurrent()
        assertEquals(listOf("t1" to "Seven o'clock"), port.answers)
        assertEquals("ok", h.rt.toolResults.last().second.getValue("status").jsonPrimitive.content)
    }

    @Test fun `typed text is ignored outside the active state`() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt }, onDeskCall = { id, _, args -> requests += id to args.words() })
        runCurrent() // MicCheck, still unconnected
        h.session.sendUserText("Hello?")
        reachActive(h, this)
        h.session.hangup()
        h.session.sendUserText("I'll be fine if I hang up")
        runCurrent()
        assertTrue(requests.isEmpty())
        assertTrue(h.userTranscripts.isEmpty())
    }

    @Test fun `turn listens once active and speaks while cloud audio plays`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        assertEquals(VoiceCallTurn.Listening, h.session.turn.value)
        reachActive(h, this)
        assertEquals(VoiceCallTurn.Listening, h.session.turn.value)
        h.rt.emit(VolcRealtimeEvent.Audio(ByteArray(480) { 1 }))
        runCurrent()
        assertEquals(VoiceCallTurn.Speaking, h.session.turn.value)
        advanceTimeBy(VoiceCallSession.SPEAKING_IDLE_MS / 2)
        runCurrent()
        assertEquals("Just a little bit of it", VoiceCallTurn.Speaking, h.session.turn.value)
        advanceTimeBy(VoiceCallSession.SPEAKING_IDLE_MS + VoiceCallSession.TURN_POLL_MS)
        runCurrent()
        assertEquals("The play stopped for a while and the wheel went back to the listen", VoiceCallTurn.Listening, h.session.turn.value)
    }

    @Test fun `a final user transcript thinks and new speech listens again`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Check the weather", isFinal = false))
        runCurrent()
        assertEquals(VoiceCallTurn.Listening, h.session.turn.value)
        h.rt.emit(VolcRealtimeEvent.UserTranscript("Check the weather", isFinal = true))
        runCurrent()
        assertEquals(VoiceCallTurn.Thinking, h.session.turn.value)
        h.rt.emit(VolcRealtimeEvent.UserSpeaking)
        runCurrent()
        assertEquals(VoiceCallTurn.Listening, h.session.turn.value)
        h.session.sendUserText("And I'm done typing")
        assertEquals(VoiceCallTurn.Thinking, h.session.turn.value)
        h.rt.emit(VolcRealtimeEvent.UserTranscriptionEmpty)
        runCurrent()
        assertEquals("I'm not listening", VoiceCallTurn.Listening, h.session.turn.value)
    }

    @Test fun `a reply shown locally ends thinking without waiting for speech`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.session.sendUserText("What time is it?")
        assertEquals(VoiceCallTurn.Thinking, h.session.turn.value)
        h.session.onLocalReply()
        assertEquals("The result of the typing is shown locally only, not broadcast, showing the turnback", VoiceCallTurn.Listening, h.session.turn.value)
    }

    @Test fun `a local reply does not cut off ultronpro while she is talking`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.Audio(ByteArray(3200)))
        runCurrent()
        assertEquals(VoiceCallTurn.Speaking, h.session.turn.value)
        h.session.onLocalReply()
        assertEquals(VoiceCallTurn.Speaking, h.session.turn.value)
    }

    @Test fun `mute sends silence upstream and zeroes the mic level until unmuted`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        assertFalse(h.session.muted.value)
        h.session.setMuted(true)
        assertTrue(h.session.muted.value)
        h.audio.offerChunk(ShortArray(320) { 5_000 })
        runCurrent()
        assertEquals(1, h.rt.sentPcm.size)
        assertTrue("All lines up when silent (still rhythm)", h.rt.sentPcm.last().all { it == 0.toByte() })
        assertEquals(0f, h.session.micLevel.value, 0.001f)
        h.session.setMuted(false)
        h.audio.offerChunk(ShortArray(320) { 5_000 })
        advanceTimeBy(20L)
        runCurrent()
        assertEquals(2, h.rt.sentPcm.size)
        assertFalse(h.rt.sentPcm.last().all { it == 0.toByte() })
        assertEquals(0.625f, h.session.micLevel.value, 0.01f)
    }

    @Test fun `assistant text streams as a draft before the final transcript`() = runTest {
        lateinit var h: Harness
        h = harness(backgroundScope, clockNanos = { currentTime * 1_000_000L }, nowMillis = { currentTime }, connect = { h.rt })
        runCurrent()
        reachActive(h, this)
        h.rt.emit(VolcRealtimeEvent.AssistantTranscript("Okay"))
        h.rt.emit(VolcRealtimeEvent.AssistantTranscript("Let me check"))
        runCurrent()
        assertEquals(listOf("Okay", "Okay, I'll check"), h.assistantDrafts)
        h.rt.emit(VolcRealtimeEvent.AssistantTextEnded)
        runCurrent()
        assertEquals(listOf("Okay, I'll check" to true), h.assistantTranscripts)
    }

    private companion object {
        const val GREETING = "Hello. I'm an assistant"
        const val IDLE_CUE = "Is there a question?"
        const val IDLE_LINE = "Still there? I'll hang up if I don't move"
    }
}
