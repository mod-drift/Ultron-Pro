package com.wangzan101.ultronpro.voice.cascade

import com.wangzan101.ultronpro.voice.SentenceSplitter
import com.wangzan101.ultronpro.calls.CallRealtimeSession
import com.wangzan101.ultronpro.calls.VolcRealtimeEvent
import com.wangzan101.ultronpro.calls.VolcRealtimeException
import com.wangzan101.ultronpro.core.frontdesk.DeskBrain
import com.wangzan101.ultronpro.core.frontdesk.ReplyContext
import com.wangzan101.ultronpro.core.model.usage.ConversationMeter
import com.wangzan101.ultronpro.core.model.Pcm16
import com.wangzan101.ultronpro.voice.SpeechEvent
import com.wangzan101.ultronpro.voice.SpeechFailure
import com.wangzan101.ultronpro.voice.SpeechSession
import com.wangzan101.ultronpro.voice.model.VoiceErrorCategory
import com.wangzan101.ultronpro.voice.model.VoiceModelError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.EmptyCoroutineContext

/** What one utterance turned into. */
private sealed interface Heard {
    data class Text(val text: String) : Heard
    data class Failed(val error: Throwable?) : Heard
}

/**
 * A standard (listen → think → speak) call behind the same seam as a realtime voice model, so the phone bridge and
 * the in-app voice call drive it unchanged.
 *
 * - Listen: incoming 16 kHz PCM is cut into utterances by loudness ([UtteranceDetector]); each utterance is fed to
 *   its own speech-to-text session through a [FeedRecorder] and closed after [silenceMs] of quiet.
 * - Think: finished utterances, in order, go to the [brain]. Utterances that finish while the user is already talking
 *   again are held and joined with the next one, so one thought gets one reply.
 * - Speak: reply text is cut at sentence marks and commas, each piece is synthesized and sent as 24 kHz PCM, paced
 *   so at most [aheadMs] of audio is queued ahead of real time. With [speakStream] the first piece of a reply plays
 *   while it is still being synthesized and the later pieces are synthesized in the background meanwhile;
 *   pieces prepared ahead ([prepareSpeech], e.g. the greeting) are taken when they are played.
 *
 * When the other side talks over the assistant ([bargeIn]) the reply stops; without barge-in, input is ignored while
 * the assistant is audible.
 *
 * With a [planner] (outgoing persona calls) each finished utterance first asks it whether to play a prepared line, stay
 * quiet, or let the brain answer after a short filler. With [ignoreMarks] (the persona focus rule) a brain reply that
 * starts with one of the marks is not spoken.
 */
class CascadeVoiceSession internal constructor(
    private val brain: DeskBrain,
    private val listen: (FeedRecorder) -> SpeechSession,
    private val speak: suspend (String) -> PcmAudioOut,
    silenceMs: Int,
    private val bargeIn: Boolean,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val aheadMs: Long = 5_000,
    private val chunkMs: Int = 100,
    private val maxFailures: Int = 3,
    meter: ConversationMeter? = null,
    /**
     * The amount of late-timed circuit echoes: within this long period of really playing the voice of ULTRON-PRO, the voices heard are still judged by "ULTRON-PRO is still saying" (no new words, break the threshold to keep up).
     * Only used for judgment input; still press [audibleUntil] for interruption, ending waiting, and opening remarks.
     */
    private val echoTailMs: Long = 0L,
    /** So long after the backsliding, it's just a much louder, much longer sound (detector strict threshold) and no longer completely deaf. */
    private val strictTailMs: Long = 0L,
    /** Loudness needed to open / keep a turn; null keeps the detector's defaults (tuned for a handset mic). */
    listenLevels: UtteranceDetector.Levels? = null,
    /** Read aloud while composing; return to [speak] when an error occurs and no sound is produced. null is the synthesis of the whole sentence. */
    private val speakStream: ((String) -> Flow<PcmAudioOut>)? = null,
    /** In each round, it is first asked if it wants to do as it is prepared; it is closed by the party that built it. */
    private val planner: TurnPlanner? = null,
    /** The model returns with one of the opening sentences and does not speak at all (focus rule: not). */
    private val ignoreMarks: List<String> = emptyList(),
) : CallRealtimeSession {
    /** Synthesized speech: 16-bit mono PCM at [sampleRate]. */
    class PcmAudioOut(val pcm: ByteArray, val sampleRate: Int)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher + (meter ?: EmptyCoroutineContext))
    private val out = Channel<VolcRealtimeEvent>(Channel.UNLIMITED)
    override val events: Flow<VolcRealtimeEvent> = out.receiveAsFlow()
    override val inputSampleRate: Int get() = INPUT_RATE
    override val outputSampleRate: Int get() = OUTPUT_RATE
    override val inputChunkBytes: Int get() = INPUT_RATE / 50 * 2

    private val lock = Any()
    private val detector = if (listenLevels != null)
        UtteranceDetector(silenceMs, INPUT_RATE, minStart = listenLevels.start, minKeep = listenLevels.keep,
            relativeKeep = listenLevels.relativeKeep, minFloor = listenLevels.minFloor)
    else UtteranceDetector(silenceMs, INPUT_RATE)
    /** First synthesize the sentences (press [pieces] to cut through) and take them away during playback; repeat the sentences that failed to be synthesized next time. */
    private val prepared = ConcurrentHashMap<String, Deferred<PcmAudioOut>>()
    @Volatile private var closed = false
    @Volatile private var muted = false

    // Listening state, guarded by [lock].
    private var recorder: FeedRecorder? = null
    private var speech: SpeechSession? = null
    private var turnSerial = 0
    private val turns = Channel<Pair<Int, CompletableDeferred<Heard>>>(Channel.UNLIMITED)
    private var held = ""
    /** The number of words that the user started but has not yet finished: if there are such words, it means that the user is talking or has just finished speaking but has not yet replied. */
    private var unheard = 0

    // Speaking state.
    @Volatile private var reply: Job? = null
    /**
     * The response to the opening statement (and farewell): the other side always says "Hello" and is not interrupted by it when the opening statement is not heard;
     * ULTRON-PRO doesn’t interrupt it when it thinks of a reply, but queues up behind it and says: All the sounds have been sent, and it’s the same when the sound has not finished playing.
     * Only stop when the opening remarks are already being played and the other party interrupts. guarded by lock
     */
    private var greeting: Job? = null
    // Keep cancelled replies until they finish, even if a replacement is itself interrupted while waiting.
    private val replyJobs = mutableSetOf<Job>() // guarded by lock
    // The backstage news and the respective end-overs: the answers are over and the users are not speaking; the line-up user plugs are not missing. guarded 1KT lock
    private val notices = ArrayDeque<Pair<String, (Boolean) -> Unit>>()
    @Volatile private var audibleUntil = 0L
    private val failures = AtomicInteger(0)
    private val callIds = AtomicInteger(0)
    /** Call ids stay unique across reconnects (the in-app call never accepts a replayed id). */
    private val sessionTag = java.util.UUID.randomUUID().toString().take(8)
    private val pendingTools = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()
    private val orphanedTools = ConcurrentHashMap<String, String>()

    init {
        scope.launch { thinkLoop() }
        planner?.bind { text -> if (!closed && text.isNotBlank()) pieces(text).forEach(::prepare) }
    }

    override fun sendPcm16(bytes: ByteArray, byteCount: Int): Boolean {
        if (closed) return false
        val samples = Pcm16.toSamples(bytes, byteCount)
        synchronized(lock) {
            if (muted) return true
            val audible = echoing()
            if (audible && !bargeIn) {
                if (detector.inSpeech) endUtterance(cancel = true)
                return true
            }
            val strict = audible || strictTailMs > 0L && audibleUntil > 0L && audibleUntil + echoTailMs + strictTailMs > clock()
            var at = 0
            while (at < samples.size) {
                val end = minOf(samples.size, at + FRAME)
                val frame = samples.copyOfRange(at, end)
                at = end
                when (detector.push(frame, strict = strict)) {
                    UtteranceDetector.Signal.Start -> startUtterance(detector.takePreroll())
                    UtteranceDetector.Signal.Speech -> recorder?.feed(frame)
                    UtteranceDetector.Signal.End -> endUtterance(cancel = false)
                    UtteranceDetector.Signal.None -> Unit
                }
            }
        }
        return true
    }

    override fun sendGreeting(text: String): Boolean {
        if (closed || text.isBlank()) return false
        synchronized(lock) {
            planner?.said(text)
            startReply {
                brain.remember(text)
                it.say(text)
            }
            greeting = reply
        }
        return true
    }

    override fun prepareSpeech(text: String) {
        if (closed || text.isBlank()) return
        pieces(text).forEach(::prepare)
    }

    /** Synthesize [piece] in the background first; there is already a piece being synthesized or it will not be synthesized after it is synthesized. Return to the new beginning. */
    private fun prepare(piece: String): Deferred<PcmAudioOut>? {
        val old = prepared[piece]
        if (old != null && !(old.isCompleted && (old.isCancelled || old.getCompletionExceptionOrNull() != null))) return null
        return scope.async { speak(piece) }.also { prepared[piece] = it }
    }

    override fun setMuted(muted: Boolean): Boolean {
        if (closed) return false
        synchronized(lock) {
            this.muted = muted
            if (muted && detector.inSpeech) endUtterance(cancel = true)
            if (muted) detector.reset()
        }
        return true
    }

    override fun sendToolResult(callId: String, result: JsonObject): Boolean {
        if (closed) return false
        pendingTools.remove(callId)?.let { return it.complete(result) }
        val name = orphanedTools.remove(callId) ?: return false
        // The reply that asked has been talked over; answer the result as a turn of its own.
        startReply { brain.lateResult(name, result, it) }
        return true
    }

    override fun sendNotice(text: String, ended: (spoken: Boolean) -> Unit): Boolean {
        if (closed || text.isBlank()) return false
        synchronized(lock) {
            notices.addLast(text to ended)
            nextNotice()
        }
        return true
    }

    /** The standard call report is originally recorded in the model history and returned by the model itself (see [DeskBrain.notice]). It is not a reminder to follow the same path. */
    override fun sendCue(text: String, ended: (spoken: Boolean) -> Unit): Boolean = sendNotice(text, ended)

    override fun sendUserText(text: String): Boolean {
        if (closed || text.isBlank()) return false
        startReply { brain.reply(text, it) }
        return true
    }

    override fun close() {
        if (closed) return
        closed = true
        val unspoken = synchronized(lock) {
            speech?.cancel()
            recorder?.cancel()
            speech = null
            recorder = null
            notices.toList().also { notices.clear() }
        }
        scope.cancel()
        // I'm not gonna tell you what's wrong with you. I'm not gonna tell you what's wrong
        unspoken.forEach { (_, ended) -> ended(false) }
        pendingTools.values.forEach { it.cancel() }
        out.trySend(VolcRealtimeEvent.Closed)
        out.close()
    }

    // ---- listen ----

    private fun startUtterance(preroll: ShortArray) {
        interrupt(byUser = true)
        emit(VolcRealtimeEvent.UserSpeaking)
        val feed = FeedRecorder()
        val heard = CompletableDeferred<Heard>()
        val session = try {
            listen(feed)
        } catch (e: Exception) {
            heard.complete(Heard.Failed(e))
            null
        }
        recorder = feed
        speech = session
        feed.feed(preroll)
        unheard++
        turns.trySend(++turnSerial to heard)
        if (session != null) scope.launch {
            try {
                session.events.collect { event ->
                    when (event) {
                        is SpeechEvent.Final -> heard.complete(Heard.Text(event.text.trim()))
                        is SpeechEvent.Failed -> heard.complete(Heard.Failed(failureOf(event.why)))
                        else -> Unit
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                heard.complete(Heard.Failed(e))
            }
            heard.complete(Heard.Text(""))
        }
    }

    private fun failureOf(why: SpeechFailure): Throwable? = when (why) {
        is SpeechFailure.Provider -> why.error
        is SpeechFailure.Unavailable -> VoiceModelError.IncompleteConfig("Speech recognition cannot listen to a call")
        else -> null
    }

    private fun endUtterance(cancel: Boolean) {
        val session = speech
        speech = null
        recorder = null
        if (cancel) {
            detector.reset()
            session?.cancel()
        } else {
            session?.release()
            emit(VolcRealtimeEvent.UserSpeechEnded)
        }
    }

    // ---- think ----

    private suspend fun thinkLoop() {
        for ((serial, heard) in turns) {
            val result = heard.await()
            val current = synchronized(lock) { serial == turnSerial && !detector.inSpeech }
            val stop = try {
                think(result, current)
            } finally {
                // That's all
                synchronized(lock) {
                    unheard--
                    nextNotice()
                }
            }
            if (stop) return
        }
    }

    /** Answers one finished utterance; true when a failure ends the call. */
    private fun think(result: Heard, current: Boolean): Boolean {
        when (result) {
            is Heard.Failed -> {
                emit(VolcRealtimeEvent.UserTranscriptionFailed)
                return fatal(result.error)
            }
            is Heard.Text -> {
                failures.set(0)
                // Only the result of the identification of the point(") does not count
                val own = result.text.takeIf { t -> t.any(Char::isLetterOrDigit) }.orEmpty()
                val text = listOf(held, own).filter { it.isNotBlank() }.joinToString(" ")
                when {
                    text.isBlank() -> emit(VolcRealtimeEvent.UserTranscriptionEmpty)
                    !current -> held = text
                    else -> {
                        held = ""
                        emit(VolcRealtimeEvent.UserTranscript(text, isFinal = true, isCompleteFinal = true, isCurrentTurn = true))
                        val p = planner
                        startReply { if (p != null) planned(p, text, it) else live(text, it) }
                    }
                }
                return false
            }
        }
    }

    /** The model now thinks of this sentence; when [ignoreMarks] is used, the reply starts with a mark and does not say the entire sentence. Returns the spoken text. */
    private suspend fun live(text: String, ctx: ReplyContext): String {
        val gate = IgnoreGate(ignoreMarks, ctx)
        brain.reply(text, gate)
        gate.finish()
        return gate.spoken.toString()
    }

    /** The planner sets out how to respond: silently, directly prepared, or pre-packing the model. The planner makes a mistake and does what it wants. */
    private suspend fun planned(p: TurnPlanner, text: String, ctx: ReplyContext) {
        val turn = try {
            p.turn(text)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            PlannedTurn.Live("")
        }
        when (turn) {
            PlannedTurn.Quiet -> brain.heard(text)
            is PlannedTurn.Say -> {
                brain.heard(text)
                brain.remember(turn.text)
                p.said(turn.text)
                ctx.say(turn.text)
            }
            is PlannedTurn.Live -> {
                if (turn.filler.isNotBlank()) ctx.say(turn.filler + "\n")
                val reply = live(text, ctx)
                p.said(listOf(turn.filler, reply).filter { it.isNotBlank() }.joinToString(""))
            }
        }
    }

    /**
     * Put a few words on the model, see if it starts with a "no-relay" mark: it's just the whole sentence, not the usual.
     * The mark is the beginning of a whole sentence, so only look at the first few words after removing the leading blanks.
     */
    private class IgnoreGate(private val marks: List<String>, private val inner: ReplyContext) : ReplyContext {
        private val head = StringBuilder()
        private var decided = marks.isEmpty()
        private var ignored = false
        val spoken = StringBuilder()

        override suspend fun say(delta: String) {
            if (ignored) return
            if (decided) return pass(delta)
            head.append(delta)
            val t = head.trimStart().toString()
            if (marks.any { it.startsWith(t) && t.length < it.length }) return
            decided = true
            if (marks.any { t.startsWith(it) }) ignored = true else pass(head.toString())
        }

        /** The reply has not yet been decided after writing (the whole sentence only has the first half of the mark or is blank): treated as no answer. */
        fun finish() {
            decided = true
        }

        private suspend fun pass(delta: String) {
            spoken.append(delta)
            inner.say(delta)
        }

        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? = inner.callTool(name, arguments)
    }

    /** Records one failure; true (and the call is failed) when it cannot recover. */
    private fun fatal(error: Throwable?): Boolean {
        val category = error?.let { VoiceModelError.from(it).category }
        val kind = when {
            category == VoiceErrorCategory.AUTH_FAILED || category == VoiceErrorCategory.MISSING_CREDENTIALS ||
                category == VoiceErrorCategory.INCOMPLETE_CONFIG || category == VoiceErrorCategory.UNSUPPORTED ->
                VolcRealtimeException.Kind.AUTH
            failures.incrementAndGet() >= maxFailures -> when (category) {
                VoiceErrorCategory.RATE_LIMITED -> VolcRealtimeException.Kind.RATE_LIMITED
                VoiceErrorCategory.TIMEOUT -> VolcRealtimeException.Kind.TIMEOUT
                else -> VolcRealtimeException.Kind.NETWORK
            }
            else -> return false
        }
        emit(VolcRealtimeEvent.Failed(VolcRealtimeException(kind)))
        return true
    }

    // ---- speak ----

    private fun isAudible(): Boolean = audibleUntil > clock()

    /** Enter the judgement: It is still sound or just in the [echoTailMs] (lines bring back the ULTRON-PRO's own voice later). */
    private fun echoing(): Boolean = audibleUntil > 0L && audibleUntil + echoTailMs > clock()

    override val tracksPlayback: Boolean get() = true

    /**
     * The player reports that there are still [ms] milliseconds of sound that is not actually played: [audibleUntil] Based on the sent time, bridge queuing, pipes and phone playback tracks will make the actual playback later than it is.
     * Press the report to push back. [audibleUntil] is 0 when interrupted (or has not yet made a sound), and the return at this time comes from before clearing and is not accepted.
     */
    override fun playbackPending(ms: Long) {
        synchronized(lock) {
            val until = audibleUntil
            if (until > 0L && ms > 0L) audibleUntil = maxOf(until, clock() + ms)
        }
    }

    /**
     * Stops the current reply; the bridge is told so it drops audio already queued.
     * The first one is a new one (see [greeting]): [byUser] opens up for the other and the opening is already on the air; ULTRON-PRO's own new response keeps opening
     * The show will not stop until the opening credits are finished. Called under [lock].
     */
    private fun interrupt(byUser: Boolean) {
        val opening = greeting?.takeIf { it.isActive }
        if (opening != null && (!byUser || !isAudible())) {
            // Keep your opening remarks and drop the unspeakable replies that are behind it
            reply?.takeIf { it !== opening }?.cancel()
            reply = opening
            return
        }
        // The response to the opening statement is over and the voice is still on the air: the new response goes back and says, "I don't know what's going on."
        if (!byUser && reply != null && reply === greeting && isAudible()) return
        greeting = null
        // reply, pointing to that reply, will stop the opening statement
        opening?.cancel()
        val job = reply ?: return
        reply = null
        job.cancel()
        if (isAudible()) emit(VolcRealtimeEvent.AssistantInterrupted)
        audibleUntil = 0
    }

    /**
     *Send the next background message when you are not replying and the user is not talking (not in the middle of the sentence or just finished but not yet replied);
     * Otherwise, just wait (the reply is over and the user will call again when he has finished thinking about this sentence). Called under [lock].
     */
    private fun nextNotice() {
        if (closed || reply?.isActive == true || detector.inSpeech || unheard > 0) return
        val (text, ended) = notices.removeFirstOrNull() ?: return
        startReply(interruptCurrent = false, ended = ended) { brain.notice(text, it) }
    }

    /** [ended] Reply once at the end of this reply: true if you have finished speaking, false if you were interrupted, made an error, or the call was disconnected. */
    private fun startReply(
        interruptCurrent: Boolean = true,
        ended: ((Boolean) -> Unit)? = null,
        block: suspend (ReplyContext) -> Unit,
    ) {
        synchronized(lock) {
            // The new reply waits for the old one to unwind (it closes its tool calls in the brain's history).
            if (interruptCurrent) interrupt(byUser = false)
            val previous = replyJobs.toList()
            var spoken = false
            val next = scope.launch {
                previous.forEach { it.join() }
                try {
                    speakReply(block)
                    // If you have to tell me you're not done, the sound that's been scheduled is finished; the interruption is still not done
                    if (ended != null) while (isAudible()) delay(chunkMs.toLong())
                    spoken = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fatal(e)
                }
            }
            replyJobs += next
            next.invokeOnCompletion { cause ->
                synchronized(lock) {
                    replyJobs.remove(next)
                    nextNotice()
                }
                ended?.invoke(spoken && cause == null)
            }
            reply = next
        }
    }

    private suspend fun speakReply(block: suspend (ReplyContext) -> Unit) = coroutineScope {
        val pieces = Channel<String>(Channel.UNLIMITED)
        val splitter = SentenceSplitter()
        val player = launch { play(pieces) }
        // Fluid reading: This is the first sentence that is not ready for play() to be played by synthesizing, and the next sentence is to be consolidated in the back and the next sentence is ready
        var streamTaken = false
        // This part is back to the synthesis of the backstage; the unshowed part of the response was cancelled when interrupted and not left in the cache
        val mine = mutableListOf<Pair<String, Deferred<PcmAudioOut>>>()
        suspend fun enqueue(piece: String) {
            if (speakStream != null && !prepared.containsKey(piece)) {
                if (streamTaken) prepare(piece)?.let { mine += piece to it } else streamTaken = true
            }
            pieces.send(piece)
        }
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) {
                splitter.push(delta).forEach { enqueue(it) }
            }

            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? {
                val id = "cascade_${sessionTag}_${callIds.incrementAndGet()}"
                val result = CompletableDeferred<JsonObject>()
                pendingTools[id] = result
                emit(VolcRealtimeEvent.FunctionCall(id, name, arguments))
                return try {
                    result.await()
                } catch (e: CancellationException) {
                    if (pendingTools.remove(id) != null) orphanedTools[id] = name
                    throw e
                }
            }
        }
        try {
            try {
                block(ctx)
                splitter.flush()?.let { enqueue(it) }
            } finally {
                pieces.close()
            }
            player.join()
        } finally {
            mine.forEach { (piece, d) -> if (prepared.remove(piece, d)) d.cancel() }
        }
    }

    private suspend fun play(pieces: Channel<String>) {
        var started = false
        /** Send a piece of sound; [first] is the first piece of this sentence, and then the text of this sentence is sent. */
        suspend fun send(pcm: ByteArray, piece: String, first: Boolean) {
            if (pcm.isEmpty()) return
            if (!started) {
                started = true
                emit(VolcRealtimeEvent.AssistantAudioStarted)
            }
            if (first) emit(VolcRealtimeEvent.AssistantTranscript(piece))
            val chunk = OUTPUT_RATE * 2 * chunkMs / 1000
            var at = 0
            while (at < pcm.size) {
                while (audibleUntil - clock() > aheadMs) delay(chunkMs.toLong())
                val end = minOf(pcm.size, at + chunk)
                val bytes = pcm.copyOfRange(at, end)
                at = end
                val now = clock()
                audibleUntil = maxOf(audibleUntil, now) + bytes.size * 1000L / (OUTPUT_RATE * 2)
                emit(VolcRealtimeEvent.Audio(bytes))
            }
        }
        for (piece in pieces) {
            val ready = preparedSpeech(piece)
            if (ready == null && speakStream != null && !prepared.containsKey(piece)) {
                // Synthetics; the whole sentence is returned before the sound of the mistake
                var any = false
                try {
                    speakStream.invoke(piece).collect { part ->
                        val pcm = toOutput(part)
                        if (pcm.isNotEmpty()) {
                            send(pcm, piece, first = !any)
                            any = true
                        }
                    }
                    failures.set(0)
                    if (any) continue
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (any) continue
                }
            }
            val audio = try {
                ready ?: preparedSpeech(piece) ?: speak(piece)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (fatal(e)) return
                continue
            }
            failures.set(0)
            send(toOutput(audio), piece, first = true)
        }
        if (started) {
            emit(VolcRealtimeEvent.AssistantTextEnded)
            emit(VolcRealtimeEvent.AssistantAudioEnded)
        }
    }

    /** Take away the sentence that was synthesized first; if it is not available, canceled or the synthesis failed, it will be null (the failed sentence will also be removed from the cache and will be repeated next time). */
    private suspend fun preparedSpeech(piece: String): PcmAudioOut? {
        val d = prepared[piece] ?: return null
        return try {
            d.await().also { prepared.remove(piece, d) }
        } catch (e: CancellationException) {
            if (!d.isCancelled) throw e
            prepared.remove(piece, d)
            null
        } catch (_: Exception) {
            prepared.remove(piece, d)
            null
        }
    }

    private fun toOutput(audio: PcmAudioOut): ByteArray {
        if (audio.sampleRate == OUTPUT_RATE) return audio.pcm
        val samples = Pcm16.toSamples(audio.pcm)
        return Pcm16.toBytes(Pcm16.resample(samples, audio.sampleRate, OUTPUT_RATE))
    }

    private fun emit(event: VolcRealtimeEvent) {
        if (!closed) out.trySend(event)
    }

    companion object {
        const val INPUT_RATE = 16_000
        const val OUTPUT_RATE = 24_000
        private const val FRAME = INPUT_RATE / 50

        /** A paragraph is cut into sentences according to reading; the cache synthesized first is accessed according to it, and it matches the one cut out by [speakReply]. */
        internal fun pieces(text: String): List<String> {
            val splitter = SentenceSplitter()
            return splitter.push(text) + listOfNotNull(splitter.flush())
        }
    }
}
