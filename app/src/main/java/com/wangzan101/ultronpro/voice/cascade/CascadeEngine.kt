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
     * Which model to use for call dictation. The phone's built-in recognition cannot hear the voice of the call; the native voice package is only used once to produce the entire sentence ([OnDeviceCatalog.callCapable]),
     * Word-for-word generation like Whisper is too slow (about 4 seconds for 5 seconds of speech), and you get [StandardBlocker.NoListenModel] when you only have them.
     */
    fun listenRef(use: CallUse): VoiceModelRef? {
        val shared = (selections.stt as? SttSelection.Model)?.ref
            ?.takeIf { it != SttSelectionController.SYSTEM_STT_REF && listenableInCall(it) }
        return when (use) {
            CallUse.InApp -> shared
            CallUse.Phone -> when (val own = selections.callStt) {
                null -> shared
                // The AI phone selected a voice package that cannot be used for calls: To be honest, there is no one available, so why not quietly switch to the voice input one?
                else -> own.takeIf(::listenableInCall)
            }
        }
    }

    private fun listenableInCall(ref: VoiceModelRef) = !OnDeviceCatalog.isOnDevice(ref) || OnDeviceCatalog.callCapable(ref)

    /**
     * Backup chain for call dictation: the chain according to voice input, voice packets that are not used for calls will not be included in the chain. When the link head is the local voice package, the cloud model selected for voice input is connected next.
     * The local machine failed to load, the sentence timed out (see [SttSelectionController.CALL_ON_DEVICE_BUDGET_MS]) or the package was deleted, the sentence was changed to the cloud, and the calls continued.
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
     * The lightweight model used for the "promised but not started" check (see [LlmBrain]) is the same as the front desk of the chat page: a one-time call, with a backup chain and retry for this purpose.
     * (See [modelFor]). It is null when there is no lightweight model, [standardBrain] Use the model yourself.
     */
    private fun judgeModel(): ChatModel? = ProviderStore.get(context).modelFor(ModelRole.Light)

    /**
     * Front desk for standard calls. [judge] Determine whether the thinking model only agreed to start work but did not send tasks; when null, use the thinking model itself (not equipped with a lightweight model).
     * The set of tools (AI phone) that cannot be dispatched does not perform this check, and it is determined by [LlmBrain] looking at the tool.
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
        /** Selection of the outbound person's phone number (see [TurnPlanner]); determined by the caller. */
        planner: TurnPlanner? = null,
        /** A model's reply that begins with these tokens will not say the entire sentence (the character's focus rule). */
        ignoreMarks: List<String> = emptyList(),
    ): CascadeVoiceSession {
        blocker(use)?.let { throw VoiceModelError.IncompleteConfig("Standard call is not ready: $it") }
        val listen = listenRef(use)!!
        val speakRef = speakRef(use)!!
        // The AI call party is waiting online: the thinking level is set to low (follow the model selected by "Call mode › Thinking", see phoneEffortCap)
        val think = (if (use == CallUse.Phone) deskModel(context, effortCap = phoneEffortCap) else thinkModel())
            ?: throw VoiceModelError.IncompleteConfig("No chat model")
        // The one you choose is to bring its backup chain when reading/voice input (see backupsFor), the AI phone chooses not to bring it.
        val tts = environment.tts.createSpeaker(context, speakRef, TtsCapabilities())
        val listenBackups = listenBackups(listen)
        // The native voice package now loads the model in the background (about 2 seconds), and does not focus on the other party's first sentence.
        environment.stt.prewarm(listen)
        val voice = voice(use)
        val speed = VoiceSettings.get(context).state.value.speed.takeIf { it > 0f && it != 1f }
        // The spoken instructions are only given once: the spoken prompts at the front desk are already with you.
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
            // Playing while compositing on the phone (when the reading service supports streaming PCM and the speech speed is the default), the first sound will start speaking as soon as it arrives.
            speakStream = if (use == CallUse.Phone) streamSpeaker(speakRef, voice, speed) else null,
            // The mute duration in the settings is for voice calls in the App; it takes 0.7 seconds for the other party to finish speaking, and the user can set a shorter duration to suit the user's needs.
            silenceMs = (if (use == CallUse.Phone) minOf(s.silenceMs, PHONE_SILENCE_MS) else s.silenceMs)
                .coerceIn(VoiceSelections.MIN_SILENCE_MS, VoiceSelections.MAX_SILENCE_MS),
            bargeIn = s.bargeIn,
            // The operator's phone will transmit ULTRON-PRO's own voice back later: the voice during this period after the broadcast is actually finished (the playback end reports the progress) will still be judged as ULTRON-PRO is saying,
            // Then [PHONE_STRICT_TAIL_MS] only recognizes louder and longer sounds (after the opening threshold is lowered, late echoes are more likely to be regarded as the other party's opening)
            echoTailMs = if (use == CallUse.Phone) PHONE_ECHO_TAIL_MS else 0L,
            strictTailMs = if (use == CallUse.Phone) PHONE_STRICT_TAIL_MS else 0L,
            listenLevels = if (use == CallUse.Phone) PHONE_LEVELS else null,
            meter = meter,
            planner = planner,
            ignoreMarks = ignoreMarks,
        )
    }

    /**
     * It can read aloud while composing (the service returns to PCM chunking, see [StreamingTtsModel]); if streaming is not supported, or the speaking speed is not the default, it will be null, and the whole sentence will still be synthesized.
     * When the streaming request is rejected [StreamingTtsModel.streamAudio] return the entire sentence and submit a complete audio.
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
         * The amount of late arrival of line echo. The playback progress reaches the local playback track, and the sound has to be encoded by the baseband and sent to the other party through the network (reflected from the other party's phone or the 2-4 line conversion point in the network) and then back:
         * Mobile network one-way mouth-to-ear delay is usually 150–250ms (ITU-T G.114 recommends one-way no more than 150ms), and round-trip 300–500ms.
         * In addition to the interval between downlink recording buffering and progress reporting (about 100ms), take 600ms. The other party's speech will not be affected 600ms after ULTRON-PRO finishes speaking.
         */
        const val PHONE_ECHO_TAIL_MS = 600L
        /**
         * The phone downlink recording (VOICE_DOWNLINK / redirection) is much smaller than the mobile phone microphone. The actual measured voice of the other party is usually 0.004–0.02. The default value of 0.012 will miss the soft voice of the other party.
         * The downlink is a digital signal on the line, without the ambient noise in the room; when the line noise floor is high, the adaptive noise floor (floor × multiple) still raises the threshold. Keep threshold/maintain ratio the same as default.
         */
        /**
         * Phone downlink recording (VOICE_DOWNLINK / redirection) is much smaller than the mobile phone microphone: the line noise floor is about 3e-5, and the other party's soft speaking is only about 0.0015,
         * An opening threshold of 0.004 will miss the entire second half of a softly spoken sentence. Open 0.0008 (still more than 25 times the noise floor), maintain 0.00056;
         * The TV and road sounds on the other end are blocked by relative thresholds: speaking less than 5% of the own volume of the sentence is considered mute, and the sentence will not be dragged out forever.
         * The lower limit of the noise floor is set to 2e-5, so that the adaptive noise floor can keep up with the real noise floor of the line. The single test UtterancePhoneLevelsTest is verified according to the actual measured levels.
         */
        val PHONE_LEVELS = UtteranceDetector.Levels(start = 0.0008f, keep = 0.00056f, relativeKeep = 0.05f, minFloor = 0.00002f)
        /** Sentence breaking on the phone: It takes this long for the other party to finish speaking. */
        const val PHONE_SILENCE_MS = 700
        /** Only louder and longer sounds will be recognized after the echo tail so long (UtteranceDetector's strict threshold). */
        const val PHONE_STRICT_TAIL_MS = 1_500L
    }
}
