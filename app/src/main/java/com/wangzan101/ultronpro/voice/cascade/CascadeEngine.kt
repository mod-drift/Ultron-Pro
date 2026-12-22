package com.wangzan101.ultronpro.voice.cascade

import com.wangzan101.ultronpro.diag.UltronProLog
import android.content.Context
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.frontdesk.DeskBackground
import com.wangzan101.ultronpro.core.frontdesk.LlmBrain
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.StreamingTtsModel
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.model.TtsAudioPart
import com.wangzan101.ultronpro.core.model.TtsCapabilities
import com.wangzan101.ultronpro.core.model.TtsRequest
import com.wangzan101.ultronpro.core.model.usage.ConversationMeter
import com.wangzan101.ultronpro.frontdesk.deskModel
import com.wangzan101.ultronpro.frontdesk.phoneEffortCap
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.VoiceSettings
import com.wangzan101.ultronpro.settings.modelFor
import com.wangzan101.ultronpro.core.model.Pcm16
import com.wangzan101.ultronpro.voice.model.CallEngine
import com.wangzan101.ultronpro.voice.model.SttSelection
import com.wangzan101.ultronpro.voice.model.SttSelectionController
import com.wangzan101.ultronpro.voice.model.VoiceErrorCategory
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import com.wangzan101.ultronpro.voice.model.VoiceModelError
import com.wangzan101.ultronpro.voice.model.VoiceModelRef
import com.wangzan101.ultronpro.voice.model.VoiceSelections
import com.wangzan101.ultronpro.voice.model.adapters.SttHooks
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Which call is asking: the in-app voice call or an AI phone call (which may have its own models). */
enum class CallUse { InApp, Phone }

/** Why a standard call cannot start; each one has a settings page that fixes it. */
enum class StandardBlocker { NoListenModel, ListenNotConfigured, NoSpeakModel, SpeakNotConfigured, NoThinkModel }

/**
 * Builds standard (listen → think → speak) calls from the voice selections. Device speech recognition cannot hear
 * a call's audio, so listening always uses a service model.
 */
class CascadeEngine(private val context: Context, private val environment: VoiceModelEnvironment = VoiceModelEnvironment.get(context)) {
    private val selections: VoiceSelections get() = environment.catalog.state.value.selections

    fun engine(use: CallUse): CallEngine = when (use) {
        CallUse.InApp -> selections.resolvedEngine
        CallUse.Phone -> selections.resolvedCallEngine
    }

    /**
     * The phone contains a voice that cannot be heard; the voice kit is only used once ([OnDeviceCatalog.callCapable]) to get the full sentence
     * The word-by-word generation of Whisper is too slow (about 4 seconds for 5 seconds of speech), and you get [StandardBlocker.NoListenModel] when you only have them.
     */
    fun listenRef(use: CallUse): VoiceModelRef? {
        val shared = (selections.stt as? SttSelection.Model)?.ref
            ?.takeIf { it != SttSelectionController.SYSTEM_STT_REF && listenableInCall(it) }
        return when (use) {
            CallUse.InApp -> shared
            CallUse.Phone -> when (val own = selections.callStt) {
                null -> shared
                // The AI phone selects a voice package that cannot be used for calls: To be honest, there is no one available, so why not quietly switch to the voice input one?
                else -> own.takeIf(::listenableInCall)
            }
        }
    }

    private fun listenableInCall(ref: VoiceModelRef) = !OnDeviceCatalog.isOnDevice(ref) || OnDeviceCatalog.callCapable(ref)

    /**
     * Backup chain for call dictation: the chain according to voice input, voice packets that are not used for calls will not be entered into the chain. When the link head is the local voice package, the cloud model selected for voice input is connected next.
     * The local loading fails, the sentence times out (see [SttSelectionController.CALL_ON_DEVICE_BUDGET_MS]) or the package is deleted, the sentence is changed to the cloud, and the calls continue.
     */
    private fun listenBackups(listen: VoiceModelRef): List<VoiceModelRef> {
        val chain = environment.stt.backupsFor(listen).filter(::listenableInCall)
        if (!OnDeviceCatalog.isOnDevice(listen)) return chain
        val cloud = (selections.stt as? SttSelection.Model)?.ref
            ?.takeIf { it != listen && it != SttSelectionController.SYSTEM_STT_REF && !OnDeviceCatalog.isOnDevice(it) && configured(it) }
        return (chain + listOfNotNull(cloud)).distinct()
    }

    fun speakRef(use: CallUse): VoiceModelRef? = when (use) {
        CallUse.InApp -> selections.tts
        CallUse.Phone -> selections.callTts ?: selections.tts
    }

    /** The phone's own voice when calls have their own speak model, else the voice chosen for reading aloud. */
    private fun voice(use: CallUse): String? =
        selections.callTtsVoice.takeIf { use == CallUse.Phone && selections.callTts != null && it.isNotBlank() }
            ?: VoiceSettings.get(context).state.value.voice.takeIf { it.isNotBlank() && !(use == CallUse.Phone && selections.callTts != null) }

    /** Use the same thinking model as the front desk (see [deskModel]). */
    private fun thinkModel(): ChatModel? = deskModel(context)

    /**
     * The lightweight model used for the "speech promise but no work" check (see [LlmBrain]) is the same as the chat page front: one-time call, self-carrying support chain and retesting
     * (see [modelFor]). It is null when there is no lightweight model, [standardBrain] is used to think about the model itself.
     */
    private fun judgeModel(): ChatModel? = ProviderStore.get(context).modelFor(ModelRole.Light)

    /**
     * Front desk for standard calls. [judge] Determine whether the thinking model only agreed to start work but did not send tasks; when null, use the thinking model itself (not equipped with a lightweight model).
     * The set of tools that cannot be dispatched (AI phone) will not do this check, and it is decided by [LlmBrain] to look at the tool.
     */
    internal fun standardBrain(
        think: ChatModel,
        system: String,
        tools: List<ToolSpec>,
        background: DeskBackground?,
        judge: ChatModel?,
        recordRequest: Boolean,
    ): LlmBrain = LlmBrain(think, system, tools, background = background, log = { UltronProLog.w(TAG, it) }, recordRequest = recordRequest,
        judge = judge ?: think)

    /** The first thing missing, or null when a standard call can start. Reads no secrets. */
    fun blocker(use: CallUse): StandardBlocker? {
        val listen = listenRef(use) ?: return StandardBlocker.NoListenModel
        if (!configured(listen)) return StandardBlocker.ListenNotConfigured
        val speak = speakRef(use) ?: return StandardBlocker.NoSpeakModel
        if (!configured(speak)) return StandardBlocker.SpeakNotConfigured
        if (thinkModel() == null) return StandardBlocker.NoThinkModel
        return null
    }

    private fun configured(ref: VoiceModelRef): Boolean = runCatching {
        val snapshot = environment.catalog.state.value
        val service = snapshot.services.firstOrNull { it.id == ref.serviceId } ?: return false
        snapshot.models.any { it.serviceId == ref.serviceId && it.id == ref.modelId } &&
            environment.accountResolver.credentialsConfigured(service)
    }.getOrDefault(false)

    /**
     * Opens a standard call. [instructions] are the call's own rules (phone policy, or the in-app voice rules);
     * [tools] are offered to the thinking model and surface as function calls. Throws [VoiceModelError] when
     * something is missing. [prior] seeds the thinking model's history with the conversation so far (only when the
     * brain has none yet); [background] is fetched before every model call (the front desk's task board and memory).
     */
    fun open(
        use: CallUse,
        instructions: String,
        tools: List<ToolSpec>,
        language: String?,
        prior: List<Turn> = emptyList(),
        background: DeskBackground? = null,
        meter: ConversationMeter? = null,
        /** From the outsider set the telephone (see [TurnPlanner]); by the caller level. */
        planner: TurnPlanner? = null,
        /** The model returns the entire sentence (human-set rules of focus) at the beginning of the mark. */
        ignoreMarks: List<String> = emptyList(),
    ): CascadeVoiceSession {
        blocker(use)?.let { throw VoiceModelError.IncompleteConfig("Standard call is not ready: $it") }
        val listen = listenRef(use)!!
        val speakRef = speakRef(use)!!
        // AI: Thinking slots to low
        val think = (if (use == CallUse.Phone) deskModel(context, effortCap = phoneEffortCap) else thinkModel())
            ?: throw VoiceModelError.IncompleteConfig("No chat model")
        // The one that was chosen was to read the / voice input and bring its backup chain
        val tts = environment.tts.createSpeaker(context, speakRef, TtsCapabilities())
        val listenBackups = listenBackups(listen)
        // The voice bag is now loading the model backstage, not on the first sentence
        environment.stt.prewarm(listen)
        val voice = voice(use)
        val speed = VoiceSettings.get(context).state.value.speed.takeIf { it > 0f && it != 1f }
        // The statement is only made once: the slogans are already on the desk.
        val system = if (instructions.startsWith(LlmBrain.SPOKEN_STYLE)) instructions else LlmBrain.SPOKEN_STYLE + "\n\n" + instructions
        val brain = standardBrain(think, system, tools, background, judgeModel(), recordRequest = use == CallUse.InApp)
        brain.seed(prior)
        val s = selections
        return CascadeVoiceSession(
            brain = brain,
            listen = { feed -> environment.stt.start(context, listen, language, SttHooks(recorder = feed), listenBackups) },
            speak = { text ->
                val response = tts.synthesize(TtsRequest(text, voice = voice, speed = speed, format = "wav"))
                val wav = Pcm16.parseWav(response.bytes)
                    ?: throw VoiceModelError.Protocol(VoiceErrorCategory.UNSUPPORTED, "Speech is not WAV audio")
                CascadeVoiceSession.PcmAudioOut(Pcm16.toBytes(wav.samples), wav.sampleRate)
            },
            // Synthetic side show on the phone (reading service supports streaming PCM, speed is default) and the first sound starts when it arrives
            speakStream = if (use == CallUse.Phone) streamSpeaker(speakRef, voice, speed) else null,
            // The silent time in the settings is for the voice of App; the phone is used to use the user's voice for a shorter time, even if the phone is finished
            silenceMs = (if (use == CallUse.Phone) minOf(s.silenceMs, PHONE_SILENCE_MS) else s.silenceMs)
                .coerceIn(VoiceSelections.MIN_SILENCE_MS, VoiceSelections.MAX_SILENCE_MS),
            bargeIn = s.bargeIn,
            // The operator's phone will bring back the voice of ULTRON-PRO later: the sound that is still in the judgement of ULTRON-PRO after the real playback
            // And then [PHONE_STRICT_TAIL_MS], just a little bit more loud and more loud
            echoTailMs = if (use == CallUse.Phone) PHONE_ECHO_TAIL_MS else 0L,
            strictTailMs = if (use == CallUse.Phone) PHONE_STRICT_TAIL_MS else 0L,
            listenLevels = if (use == CallUse.Phone) PHONE_LEVELS else null,
            meter = meter,
            planner = planner,
            ignoreMarks = ignoreMarks,
        )
    }

    /**
     * Able to read aloud while synthesizing (the service returns to PCM chunking, see [StreamingTtsModel]); if streaming is not supported, or the speaking speed is not the default, it will be null, and the whole sentence will still be synthesized.
     * When the streaming request is rejected [StreamingTtsModel.streamAudio] returns the entire sentence synthesis and submits a complete audio.
     */
    private fun streamSpeaker(ref: VoiceModelRef, voice: String?, speed: Float?): ((String) -> Flow<CascadeVoiceSession.PcmAudioOut>)? {
        if (speed != null) return null
        val tts = runCatching { environment.tts.createSpeaker(context, ref, TtsCapabilities(formats = setOf("wav", "mp3", "pcm"))) }
            .getOrNull() as? StreamingTtsModel ?: return null
        return { text ->
            flow {
                tts.streamAudio(TtsRequest(text, voice = voice, format = "wav")).collect { part ->
                    when (part) {
                        is TtsAudioPart.Pcm -> emit(CascadeVoiceSession.PcmAudioOut(Pcm16.toBytes(Pcm16.downmix(Pcm16.toSamples(part.bytes), part.channels)), part.sampleRate))
                        is TtsAudioPart.Complete -> {
                            val wav = Pcm16.parseWav(part.response.bytes)
                                ?: throw VoiceModelError.Protocol(VoiceErrorCategory.UNSUPPORTED, "Speech is not WAV audio")
                            emit(CascadeVoiceSession.PcmAudioOut(Pcm16.toBytes(wav.samples), wav.sampleRate))
                        }
                    }
                }
            }
        }
    }

    internal companion object {
        const val TAG = "UltronProCascade"
        /**
         * The frequency of the circuit is late. The play is on the track, and the sound is back via the baseband code, the network (responding to the second-line switch in the other side's phone or network):
         * Mobile network one-way mouth-to-ear delay is usually 150–250ms (ITU-T G.114 recommends one-way no more than 150ms), round-trip 300–500ms,
         * Add a line between the buffer and the progress return (about 100 ms), and take 600 ms. The other side speaks without prejudice after ULTRON-PRO has finished talking about 600 ms.
         */
        const val PHONE_ECHO_TAIL_MS = 600L
        /**
         * The phone downlink recording (VOICE_DOWNLINK / redirection) is much smaller than the mobile phone microphone. The actual measured voice of the other party is usually 0.004-0.02. The default value of 0.012 will miss the soft voice of the other party.
         * Downlink is a digital signal on the line, and there is no ambient noise in the room; when the line noise floor is high, the adaptive noise floor (floor × multiple) still raises the threshold. Keep threshold/maintain ratio the same as default.
         */
        /**
         * The down-line recording (VOICE_DOWNLINK / redirected) is much smaller than the mobile microphone: the bottom line is about 3e-5, and the voice is only on 0.0015, and the voice is on the floor
         * An opening threshold of 0.004 will miss the entire second half of a softly spoken sentence. Open 0.0008 (still more than 25 times the noise floor), maintain 0.00056;
         * The TV and road sounds at the other end are blocked by relative thresholds: speaking less than 5% of the own volume of the sentence is considered mute, and the sentence will not be dragged out forever.
         * The lower limit of the noise floor is set to 2e-5, so that the adaptive noise floor can keep up with the real noise floor of the line. The single test UtterancePhoneLevelsTest is verified according to the actual measured levels.
         */
        val PHONE_LEVELS = UtteranceDetector.Levels(start = 0.0008f, keep = 0.00056f, relativeKeep = 0.05f, minFloor = 0.00002f)
        /** Sentence breaking on the phone: It is considered a sentence after the other party has spoken for so long. */
        const val PHONE_SILENCE_MS = 700
        /** After so long after the echo, only a more loud, longer sound (strict threshold for UtteranceDetector) is recognized. */
        const val PHONE_STRICT_TAIL_MS = 1_500L
    }
}
