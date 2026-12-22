package com.wangzan101.ultronpro.voicecall

import com.wangzan101.ultronpro.core.model.Pcm16
import android.media.MediaRecorder
import com.wangzan101.ultronpro.calls.CallInputPacer
import com.wangzan101.ultronpro.calls.CallPlaybackQueue
import com.wangzan101.ultronpro.calls.CallRealtimeSession
import com.wangzan101.ultronpro.calls.VolcRealtimeEvent
import com.wangzan101.ultronpro.calls.VolcRealtimeException
import com.wangzan101.ultronpro.calls.VolcRealtimeProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Call state machine: explicit enumeration, must be one of them at any time, no need for Boolean splicing. */
sealed interface VoiceCallState {
    data object Connecting : VoiceCallState
    data object MicCheck : VoiceCallState
    data class Active(val startedAt: Long) : VoiceCallState
    /** [idleMinutes] is only meaningful for [EndReason.Idle]: it hangs after being quiet for a few minutes. */
    data class Ended(val reason: EndReason, val idleMinutes: Int = 0) : VoiceCallState
    data class Failed(val error: VoiceCallError, val attempt: Int) : VoiceCallState
}

/**
 * Whose turn is it at this moment after the connection is connected: listening (waiting for you to speak/you are talking), thinking (you have finished speaking, waiting for the answer), speaking (the voice of ULTRON-PRO is playing).
 * Only in [VoiceCallState.Active] it makes sense; the page says "I hear you say / thinking / ULTRON-PRO is saying."
 */
enum class VoiceCallTurn { Listening, Thinking, Speaking }

/** [Idle]: There is no new content in the call for a while (no one speaks, no typing, no progress in the task), and the call is automatically hung up after the set time. */
enum class EndReason { Hangup, Notification, IncomingCall, Idle, Background;

    /** The online value recorded in the call record ([com.wangzan101.ultronpro.chat.ConversationCall.endReason]). */
    val wire: String get() = when (this) {
        Idle -> com.wangzan101.ultronpro.chat.ConversationCall.END_IDLE
        Hangup -> com.wangzan101.ultronpro.chat.ConversationCall.END_HANGUP
        else -> name.lowercase()
    }
}

enum class VoiceCallError { Auth, ConnectTimeout, Disconnected, RateLimited, Provider, MicSilent, AudioFocus, Playback, Busy }

/**
 * In-app real-time voice call orchestration. The entire chain of connection at one time: Wait for the front desk to RESUMED → Busy call detection → Audio focus → Connect to live session →
 * Open mic verification (VOICE_COMMUNICATION initialization fails and falls back to MIC at the orchestration layer) → Start broadcast → Local two-tone prompt →
 * Cloud greeting (played only once per session) → Active.
 *
 * Active three-way parallelism: event consumption (downstream audio enters [CallPlaybackQueue] with a 20-second upper limit; barge-in generation invalidation + hardware flush;
 * Front desk tool calls anyone with a user's original message.,Register it as a wheel and then pass the security gate.)♪ Gathering up ♪(20ms The frame is absolute. deadline pacing)Quietly hang up.(No total time limit,See [idleMs])。
 * The user intervention only interrupts what the assistant is saying and does not touch the backstage task.
 * Ending is idempotent: hang up/end/failure are handled in the same manner and finally releases focus, collection, playback and real-time session; external cancellation does not count as failure.
 *
 * The security gate ([requestGate]) is created for each session and is not reset across retries: the callId must be able to withstand reconnection and replay at one time.
 */
class VoiceCallSession(
    private val scope: CoroutineScope,
    private val audio: VoiceCallAudio,
    private val foregroundResumed: StateFlow<Boolean>,
    private val connect: suspend (attempt: Int) -> CallRealtimeSession,
    private val greeting: String,
    private val echoWindow: RingBuffer<String> = RingBuffer(ECHO_WINDOW_CAPACITY_CHARS),
    private val requestGate: VoiceCallRequest = VoiceCallRequest(echoWindow),
    /** The front-end tool for model adjustment (the one with original words has passed the safety gate, and the original words are replaced by the current-round translation that is released); after the assembly formula is executed, the same callId is used to return the result. */
    private val onDeskCall: (callId: String, name: String, args: JsonObject) -> Unit = { _, _, _ -> },
    /** When the typing session cannot be accepted (real-time sessions do not accept text), it is handed over to the assembly party to dispatch the order directly, and the result is displayed locally. */
    private val onTypedText: (text: String) -> Unit = {},
    private val onUserTranscript: (text: String, isFinal: Boolean) -> Unit = { _, _ -> },
    private val onAssistantTranscript: (text: String, isFinal: Boolean) -> Unit = { _, _ -> },
    /** The assistant’s text so far in this round (accumulated paragraph by paragraph) is displayed on the call page in real time; when it is settled, go to [onAssistantTranscript]. */
    private val onAssistantDraft: (text: String) -> Unit = {},
    /**
     * How long does it take to hang up when there is no new content in the call; null does not automatically hang up. New content: You speak (half-way counts), type, ULTRON-PRO speaks, and the task progresses ([onActivity]).
     * Before reaching the point [IDLE_WARNING_MS], ask if it is still there: the conversation that can allow the model to continue to reply will be relayed by it [idleCue], and the conversation that cannot be followed [idleLine];
     * This reminder is not new in itself.
     */
    private val idleMs: Long? = DEFAULT_IDLE_MS,
    private val idleCue: String = "",
    private val idleLine: String = "",
    private val resumedTimeoutMs: Long = RESUMED_TIMEOUT_MS,
    private val micCheckTimeoutMs: Long = MIC_CHECK_TIMEOUT_MS,
    private val clockNanos: () -> Long = System::nanoTime,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<VoiceCallState>(VoiceCallState.Connecting)
    val state: StateFlow<VoiceCallState> = _state
    private val _micLevel = MutableStateFlow(0f)
    val micLevel: StateFlow<Float> = _micLevel
    private val _speakerLevel = MutableStateFlow(0f)
    val speakerLevel: StateFlow<Float> = _speakerLevel
    private val _turn = MutableStateFlow(VoiceCallTurn.Listening)
    val turn: StateFlow<VoiceCallTurn> = _turn
    private val _muted = MutableStateFlow(false)

    /** Mute: The microphone collects data as usual, changes the uplink to silent frames (maintains the rhythm, the server only treats you as not speaking), and resets the level to zero. Preserved across retries. */
    val muted: StateFlow<Boolean> = _muted

    /** The latest cloud audio time (clockNanos) that was actually written to the playback track; the playback stops for a while and then the cycle returns to listening. */
    @Volatile private var lastSpokeNanos = 0L

    /** The last time there was new content (clockNanos); the silent timing is calculated from here. */
    @Volatile private var lastActivityNanos = 0L

    /** Enter "clockNanos" at the moment of the moment; every word, sound or re-align the tool, more than [THINKING_TIMEOUT_MS], without a moving static break. */
    @Volatile private var thinkingSinceNanos = 0L

    /** The question has been asked "Are you still there?", but it has not yet been announced that you or the mission will be able to read the words of the ULTRON-PRO during this period. */
    @Volatile private var idleWarned = false

    private val lock = Any()
    private var runJob: Job? = null
    private var terminal = false
    private var retryScheduled = false
    private var greeted = false

    init {
        startAttempt(1)
    }

    fun hangup() = end(EndReason.Hangup)

    /** New content outside the call (the task sent out has made progress): Silent timer restarts. */
    fun onActivity() = markActivity(fromUltronPro = false)

    private fun markActivity(fromUltronPro: Boolean) {
        if (fromUltronPro && idleWarned) return
        if (!fromUltronPro) idleWarned = false
        lastActivityNanos = clockNanos()
    }

    fun setMuted(muted: Boolean) {
        _muted.value = muted
        if (muted) _micLevel.value = 0f
    }

    /**
     * The response was shown locally (the result of the type-writing request is only to write to the / panel, which is not broadcast by the cloud): there will be no more playbacks bringing back the "thinking" and "hearing" and "hearing."
     * Tell session after assembly method is shown. Stay still while the broadcast is in progress, and then return to listening naturally after the broadcast.
     */
    fun onLocalReply() {
        _turn.compareAndSet(VoiceCallTurn.Thinking, VoiceCallTurn.Listening)
    }

    /** The session that is connected at this moment; null when not connected. */
    @Volatile private var live: CallRealtimeSession? = null

    /**
     * Text input on the call panel: typing and speaking go the same way - registering for transcription (asking), and also registering for current rotation (the model will still pass after adjusting the tool accordingly).
     * If the conversation can receive text (standard mode), just treat it as a sentence and give it a reply; if it cannot (real-time mode), just record the text as the original words spoken by the user.
     * Leave it to [onTypedText] to dispatch the order directly. Only Active state is accepted, blanks are ignored.
     */
    fun sendUserText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (_state.value !is VoiceCallState.Active) return
        markActivity(fromUltronPro = false)
        onUserTranscript(clean, true)
        _turn.value = VoiceCallTurn.Thinking
        requestGate.onUserTranscript(clean, fromProvider = false)
        if (live?.sendUserText(clean) == true) return
        requestGate.acceptTyped(clean)
        onTypedText(clean)
    }

    /**
     * Final state conversion: When the final state is reached, it is adjusted to no-op (ending idempotent). The only exception is Failed → Ended:
     * After failure, the user does not retry and leaves directly. The call page is responsible for ending the call, and the front-end service ends accordingly; retry is no longer valid after Ended is dropped.
     */
    fun end(reason: EndReason) {
        val job = synchronized(lock) {
            if (terminal) {
                if (_state.value is VoiceCallState.Failed) _state.value = endedFor(reason)
                return
            }
            terminal = true
            _state.value = endedFor(reason)
            runJob
        }
        job?.cancel()
    }

    /**
     * Wait for the end of the current attempt to run (there is still a way to finally: close the real-time session, stop collection and playback after hanging up).
     * Wait for it when the page is destroyed, so that the last transcribed paragraph will not be lost; it cannot be called in the coroutine field of this session (it will wait for itself).
     */
    suspend fun awaitFinished() {
        val job = synchronized(lock) { runJob }
        job?.join()
    }

    /** Retry in place: Only the Failed state is valid, and the entire connection process is rerun after attempt++; the safety gate and echo window are not reset. */
    fun retry() {
        val oldJob: Job?
        val attempt: Int
        synchronized(lock) {
            val failed = _state.value as? VoiceCallState.Failed ?: return
            if (!terminal || retryScheduled) return
            retryScheduled = true
            oldJob = runJob
            attempt = failed.attempt
        }
        val job = scope.launch {
            oldJob?.join() // We'll retake the audio device after the last run
            runAttempt(attempt + 1)
        }
        synchronized(lock) { runJob = job }
    }

    private fun startAttempt(attempt: Int) {
        val job = scope.launch { runAttempt(attempt) }
        synchronized(lock) { runJob = job }
    }

    private fun fail(error: VoiceCallError, attempt: Int) {
        val job = synchronized(lock) {
            if (terminal) return
            terminal = true
            _state.value = VoiceCallState.Failed(error, attempt)
            runJob
        }
        job?.cancel()
    }

    private suspend fun runAttempt(attempt: Int) {
        var realtime: CallRealtimeSession? = null
        try {
            synchronized(lock) {
                retryScheduled = false
                // Starts the race: This is a direct attempt to give up when the last state has been set off by end/hangup
                if (terminal && _state.value !is VoiceCallState.Failed) return
                terminal = false
            }
            _state.value = VoiceCallState.Connecting
            _turn.value = VoiceCallTurn.Listening
            if (!awaitResumed()) {
                end(EndReason.Background)
                return
            }
            if (audio.isTelephonyBusy()) throw VoiceCallFailure(VoiceCallError.Busy)
            if (!audio.requestCallAudio()) throw VoiceCallFailure(VoiceCallError.AudioFocus)
            audio.onFocusLost = { fail(VoiceCallError.AudioFocus, attempt) }
            realtime = connect(attempt)
            _state.value = VoiceCallState.MicCheck
            startCaptureWithFallback()
            checkMic()
            if (!audio.startPlayback()) throw VoiceCallFailure(VoiceCallError.Playback)
            if (!realtime.setMuted(false)) throw VoiceCallFailure(VoiceCallError.Provider)
            playTone()
            greetOnce(realtime)
            _state.value = VoiceCallState.Active(nowMillis())
            live = realtime
            runActive(realtime)
        } catch (cancelled: CancellationException) {
            throw cancelled // External cancellation is not a failure, the final decision is made by the cancellation party
        } catch (failure: VoiceCallFailure) {
            fail(failure.error, attempt)
        } catch (error: VolcRealtimeException) {
            fail(error.kind.toVoiceCallError(), attempt)
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            fail(VoiceCallError.Provider, attempt)
        } finally {
            audio.onFocusLost = null
            live = null
            runCatching { realtime?.close() }
            audio.stopCapture()
            audio.stopPlayback()
            audio.abandonCallAudio()
            _micLevel.value = 0f
            _speakerLevel.value = 0f
        }
    }

    private suspend fun awaitResumed(): Boolean {
        if (foregroundResumed.value) return true
        return withTimeoutOrNull(resumedTimeoutMs) {
            foregroundResumed.first { it }
            true
        } ?: false
    }

    /** VOICE_COMMUNICATION triggers the platform AEC/NS; the rollback chain for initialization failure is placed in the orchestration layer, not in the collection implementation. */
    private fun startCaptureWithFallback() {
        if (audio.startCapture(MediaRecorder.AudioSource.VOICE_COMMUNICATION)) return
        if (audio.startCapture(MediaRecorder.AudioSource.MIC)) return
        throw VoiceCallFailure(VoiceCallError.MicSilent)
    }

    /**
     * Open mic verification: A piece of audio with sound must be received within a time limit and must not be muted by the system.
     * When first switching into call mode, many audio hardware will give a few all-zero blocks first (warming up), so the all-zero blocks are skipped and will only fail when there is no sound in the entire window.
     */
    private suspend fun checkMic() {
        val heard = withTimeoutOrNull(micCheckTimeoutMs) {
            var chunk: ShortArray
            do {
                chunk = audio.captureChunks.receiveCatching().getOrNull()
                    ?: throw VoiceCallFailure(VoiceCallError.MicSilent)
                if (audio.micSilenced.value) throw VoiceCallFailure(VoiceCallError.MicSilent)
            } while (chunk.all { it == 0.toShort() })
            chunk
        } ?: throw VoiceCallFailure(VoiceCallError.MicSilent)
        _micLevel.value = levelOf(heard)
    }

    /** The prompt sound is directly written to the play track, without entering the play queue and not counting the level. */
    private suspend fun playTone() {
        val tone = VoiceCallTone.connectTonePcm()
        try {
            audio.writePlayback(tone, tone.size)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            throw VoiceCallFailure(VoiceCallError.Playback)
        }
    }

    private fun greetOnce(realtime: CallRealtimeSession) {
        if (greeted || greeting.isBlank()) return
        if (!realtime.sendGreeting(greeting)) throw VoiceCallFailure(VoiceCallError.Provider)
        echoWindow.append(greeting) // The greeting is also the part of the assistant who has already spoken
        greeted = true
    }

    private suspend fun runActive(realtime: CallRealtimeSession) {
        val queue = CallPlaybackQueue(realtime.playbackBufferBytes)
        try {
            coroutineScope {
                launch { writeLoop(queue) }
                launch { pumpMic(realtime) }
                launch { watchSpeaking() }
                launch { watchThinking() }
                idleMs?.let { limit -> launch { watchIdle(realtime, limit) } }
                // The system calls will take us out: the radio mode is on the line, and the call ends with a call
                launch {
                    while (true) {
                        delay(PHONE_CALL_POLL_MS)
                        if (audio.isTelephonyBusy()) {
                            end(EndReason.IncomingCall)
                            return@launch
                        }
                    }
                }
                readEvents(realtime, queue)
            }
        } finally {
            queue.close()
        }
    }

    /** Silent hang up: Ask before [IDLE_WARNING_MS], and hang up if there is no movement; reminder duration shorter than one minute will be counted as half. */
    private suspend fun watchIdle(realtime: CallRealtimeSession, limit: Long) {
        val warnAfter = (limit - IDLE_WARNING_MS).coerceAtLeast(limit / 2)
        idleWarned = false
        lastActivityNanos = clockNanos()
        while (true) {
            delay(IDLE_POLL_MS)
            val quietMs = (clockNanos() - lastActivityNanos) / 1_000_000L
            if (quietMs >= limit) {
                end(EndReason.Idle)
                return
            }
            if (quietMs >= warnAfter && !idleWarned) {
                idleWarned = true
                if (idleCue.isNotBlank() && realtime.sendCue(idleCue)) continue
                if (idleLine.isNotBlank() && realtime.sendNotice(idleLine)) echoWindow.append(idleLine)
            }
        }
    }

    private suspend fun readEvents(realtime: CallRealtimeSession, queue: CallPlaybackQueue): Unit = coroutineScope {
        // OpenAI is generated in both the current rotation and the return, and function_call may be present first: hold it down, wait for the transfer registration (up to HELD_CALL_MS) before crossing the gate
        val held = mutableListOf<VolcRealtimeEvent.FunctionCall>()
        var awaitingTranscript = false
        var holdTimer: Job? = null
        fun releaseHeld() = synchronized(held) {
            awaitingTranscript = false
            holdTimer?.cancel()
            holdTimer = null
            val calls = held.toList()
            held.clear()
            calls.forEach { handleFunctionCall(realtime, it) }
        }
        fun onFunctionCall(event: VolcRealtimeEvent.FunctionCall) = synchronized(held) {
            if (!awaitingTranscript) return@synchronized handleFunctionCall(realtime, event)
            held += event
            if (holdTimer == null) holdTimer = launch {
                delay(HELD_CALL_MS)
                releaseHeld()
            }
        }
        val assistantText = StringBuilder()
        fun flushAssistantText(final: Boolean) {
            if (assistantText.isEmpty()) return
            val text = assistantText.toString()
            assistantText.clear()
            echoWindow.append(text)
            onAssistantTranscript(text, final)
        }
        fun listen() {
            _turn.value = VoiceCallTurn.Listening
        }
        realtime.events.collect { event ->
            when (event) {
                is VolcRealtimeEvent.Audio -> {
                    markActivity(fromUltronPro = true)
                    thinkingSinceNanos = clockNanos()
                    if (queue.offer(event.pcm) == null) throw VoiceCallFailure(VoiceCallError.Playback)
                }
                VolcRealtimeEvent.UserSpeaking, VolcRealtimeEvent.AssistantInterrupted -> {
                    if (event == VolcRealtimeEvent.UserSpeaking) markActivity(fromUltronPro = false)
                    // Users also say: the last call authorized is no longer so
                    if (event == VolcRealtimeEvent.UserSpeaking) {
                        releaseHeld()
                        requestGate.onUserTurnStart()
                        synchronized(held) { awaitingTranscript = true }
                    }
                    queue.invalidate()
                    audio.interruptPlayback()
                    _speakerLevel.value = 0f
                    flushAssistantText(final = false)
                    listen()
                }
                is VolcRealtimeEvent.UserTranscript -> {
                    markActivity(fromUltronPro = false)
                    onUserTranscript(event.text, event.isFinal)
                    if (event.isFinal && event.isCurrentTurn) {
                        _turn.value = VoiceCallTurn.Thinking
                        thinkingSinceNanos = clockNanos()
                    }
                    if (event.isFinal) requestGate.onTranscriptionObserved()
                    // Register the current final+complete to pass the gate
                    if (event.isFinal && event.isCompleteFinal && event.isCurrentTurn && !event.hasUnresolvedPriorTurn) {
                        requestGate.onUserTranscript(event.text)
                    }
                    if (event.isFinal && event.isCurrentTurn) releaseHeld()
                }
                is VolcRealtimeEvent.AssistantTranscript -> {
                    markActivity(fromUltronPro = true)
                    thinkingSinceNanos = clockNanos()
                    val room = MAX_ASSISTANT_TURN_CHARS - assistantText.length
                    if (room > 0) {
                        assistantText.append(event.delta.take(room))
                        onAssistantDraft(assistantText.toString())
                    }
                }
                VolcRealtimeEvent.AssistantTextEnded -> flushAssistantText(final = true)
                VolcRealtimeEvent.UserTranscriptionEmpty, VolcRealtimeEvent.UserTranscriptionFailed -> {
                    requestGate.onTranscriptionObserved()
                    releaseHeld()
                    listen()
                }
                is VolcRealtimeEvent.FunctionCall -> {
                    thinkingSinceNanos = clockNanos() // This is a thought round. We'll reschedule it with the tools
                    onFunctionCall(event)
                }
                is VolcRealtimeEvent.Failed -> throw event.error
                VolcRealtimeEvent.Closed -> throw VolcRealtimeException(VolcRealtimeException.Kind.NETWORK)
                else -> Unit
            }
        }
        throw VolcRealtimeException(VolcRealtimeException.Kind.NETWORK)
    }

    /**
     * The front-end tool with the original words (words) passes through the security gate first, and the original words that are released are verified to be rewritten in the retelling turn, and then handed over in full sentences;
     * Those without original words will still be handed over and will be rejected by the front-end executor (all four tools must have original words).
     */
    private fun handleFunctionCall(realtime: CallRealtimeSession, event: VolcRealtimeEvent.FunctionCall) {
        if (event.name !in VolcRealtimeProtocol.deskToolNames) return
        val words = event.arguments["words"] ?: return onDeskCall(event.callId, event.name, event.arguments)
        val utterance = (words as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        when (val decision = requestGate.offer(event.callId, utterance)) {
            is VoiceCallDecision.Accept ->
                onDeskCall(event.callId, event.name, JsonObject(event.arguments + ("words" to JsonPrimitive(decision.text))))
            VoiceCallDecision.Reject -> realtime.sendToolResult(event.callId, buildJsonObject {
                put("status", "rejected")
                put("reason", "words_not_verified")
                put("next", "Do not act on this. Only if the user says it again as a new utterance, call the tool once more with their words; the retry must use the new call_id.")
            })
        }
    }

    private suspend fun pumpMic(realtime: CallRealtimeSession) {
        val frameBytes = realtime.inputChunkBytes
        val pacer = CallInputPacer(frameBytes, realtime.inputSampleRate, nowNanos = clockNanos)
        val frame = ByteArray(frameBytes)
        var position = 0
        while (true) {
            val chunk = audio.captureChunks.receiveCatching().getOrNull()
                ?: throw VoiceCallFailure(VoiceCallError.MicSilent)
            val muted = _muted.value
            _micLevel.value = if (muted) 0f else levelOf(chunk)
            var index = 0
            while (index < chunk.size) {
                val count = minOf(chunk.size - index, (frameBytes - position) / 2)
                for (k in 0 until count) {
                    val sample = if (muted) 0 else chunk[index + k].toInt()
                    frame[position + 2 * k] = (sample and 0xFF).toByte()
                    frame[position + 2 * k + 1] = (sample shr 8 and 0xFF).toByte()
                }
                position += count * 2
                index += count
                if (position == frameBytes) {
                    if (!pacer.send { realtime.sendPcm16(frame) }) {
                        throw VolcRealtimeException(VolcRealtimeException.Kind.NETWORK)
                    }
                    position = 0
                }
            }
        }
    }

    /** barge-in After the generation is invalidated, the late old generation block is blocked by isCurrent before writing and will never be heard. */
    private suspend fun writeLoop(queue: CallPlaybackQueue) {
        val pcm = ByteArray(CallPlaybackQueue.WRITE_BYTES)
        while (true) {
            val block = queue.take(pcm) ?: break
            try {
                if (queue.isCurrent(block)) {
                    audio.writePlayback(pcm, block.byteCount)
                    _speakerLevel.value = levelOf(pcm, block.byteCount)
                    lastSpokeNanos = clockNanos()
                    markActivity(fromUltronPro = true)
                    _turn.value = VoiceCallTurn.Speaking
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                throw VoiceCallFailure(VoiceCallError.Playback)
            } finally {
                queue.release(block)
            }
        }
    }

    /** Stop playing [SPEAKING_IDLE_MS] There is no new audio yet, just treat this round of speaking as finished and turn to listen again. */
    private suspend fun watchSpeaking() {
        while (true) {
            delay(TURN_POLL_MS)
            if (_turn.value == VoiceCallTurn.Speaking && clockNanos() - lastSpokeNanos >= SPEAKING_IDLE_MS * 1_000_000L) {
                _turn.value = VoiceCallTurn.Listening
                _speakerLevel.value = 0f
            }
        }
    }

    /** The model is "thinking" without saying anything, without sound, without adjusting tools: through a [THINKING_TIMEOUT_MS] account, failure to give a clear hint, without people waiting. */
    private suspend fun watchThinking() {
        while (true) {
            delay(TURN_POLL_MS)
            if (_turn.value != VoiceCallTurn.Thinking) continue
            if (thinkingSinceNanos != 0L && clockNanos() - thinkingSinceNanos >= THINKING_TIMEOUT_MS * 1_000_000L) {
                throw VoiceCallFailure(VoiceCallError.Disconnected)
            }
        }
    }

    private fun levelOf(chunk: ShortArray): Float = Pcm16.level(chunk, fullScale = LEVEL_FULL_SCALE)

    private fun levelOf(pcm: ByteArray, byteCount: Int): Float = Pcm16.level(pcm, byteCount, LEVEL_FULL_SCALE)

    private fun endedFor(reason: EndReason) = VoiceCallState.Ended(
        reason,
        idleMinutes = if (reason == EndReason.Idle) idleMs?.let { ((it + 30_000L) / 60_000L).toInt().coerceAtLeast(1) } ?: 0 else 0,
    )

    private class VoiceCallFailure(val error: VoiceCallError) : Exception()

    companion object {
        /** Hang up after 5 minutes of silence by default. */
        const val DEFAULT_IDLE_MS = 5 * 60_000L
        /** How long before hanging up to ask if you are still there. */
        const val IDLE_WARNING_MS = 30_000L
        const val IDLE_POLL_MS = 1_000L
        const val RESUMED_TIMEOUT_MS = 3_000L
        const val MIC_CHECK_TIMEOUT_MS = 3_000L
        /** The interval for checking the system audio mode during a call: when incoming/outgoing calls steal the call audio, end it as soon as possible. */
        const val PHONE_CALL_POLL_MS = 1_000L
        /** How long the playback has stopped is considered as the end of this round. */
        const val SPEAKING_IDLE_MS = 700L
        const val TURN_POLL_MS = 100L
        /** The model is "thinking" and not moving for long to calculate the break-up. */
        const val THINKING_TIMEOUT_MS = 90_000L
        /** When the rotation write has not yet arrived, the tool call will be delayed for this long at most before passing the gate. */
        const val HELD_CALL_MS = 3_000L
        private const val MAX_ASSISTANT_TURN_CHARS = 1_024
        private const val LEVEL_FULL_SCALE = 8_000.0
    }
}

private fun VolcRealtimeException.Kind.toVoiceCallError(): VoiceCallError = when (this) {
    VolcRealtimeException.Kind.AUTH -> VoiceCallError.Auth
    VolcRealtimeException.Kind.TIMEOUT -> VoiceCallError.ConnectTimeout
    VolcRealtimeException.Kind.RATE_LIMITED -> VoiceCallError.RateLimited
    VolcRealtimeException.Kind.NETWORK -> VoiceCallError.Disconnected
    VolcRealtimeException.Kind.PROTOCOL,
    VolcRealtimeException.Kind.PROVIDER,
    VolcRealtimeException.Kind.BACKPRESSURE,
    -> VoiceCallError.Provider
}
