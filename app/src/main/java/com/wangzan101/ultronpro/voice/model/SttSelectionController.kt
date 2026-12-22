package com.wangzan101.ultronpro.voice.model

import android.content.Context
import com.wangzan101.ultronpro.voice.SpeechChoice
import com.wangzan101.ultronpro.voice.SpeechEngineSpec
import com.wangzan101.ultronpro.voice.SpeechSession
import com.wangzan101.ultronpro.voice.PcmRecorder
import com.wangzan101.ultronpro.voice.ProviderSpeech
import com.wangzan101.ultronpro.voice.model.adapters.SttHooks
import com.wangzan101.ultronpro.voice.model.adapters.UtteranceTranscribe
import com.wangzan101.ultronpro.voice.model.adapters.categorizedSession
import kotlinx.coroutines.withTimeoutOrNull
import com.wangzan101.ultronpro.core.model.ModelError
import java.net.SocketTimeoutException

/** Reads and writes only STT selection; resolution and protocol work happen when recognition is actually used. */
class SttSelectionController(private val environment: VoiceModelEnvironment) {
    internal val catalog: VoiceCatalogStore get() = environment.catalog
    internal val accounts: VoiceAccountResolver get() = environment.accountResolver
    val migrated: Boolean get() = environment.catalog.state.value.legacyMigrationComplete

    fun current(): SttSelection = environment.catalog.state.value.selections.stt

    fun select(choice: SpeechChoice) {
        val selection = when (choice) {
            SpeechChoice.Auto -> SttSelection.Auto
            SpeechChoice.Off -> SttSelection.Off
            SpeechChoice.System -> SttSelection.Model(SYSTEM_STT_REF)
            else -> throw IllegalArgumentException("Select a catalog model ref for this STT choice")
        }
        environment.catalog.setSttSelection(selection)
    }

    fun select(ref: VoiceModelRef) {
        environment.catalog.setSttSelection(SttSelection.Model(ref))
    }

    fun requireModel(ref: VoiceModelRef): ResolvedVoiceModel {
        if (ref == SYSTEM_STT_REF) {
            return environment.accountResolver.resolve(SYSTEM_STT_SERVICE, SYSTEM_STT_MODEL)
        }
        val snapshot = environment.catalog.state.value
        if (snapshot.error != null) throw VoiceModelError.IncompleteConfig("Voice catalog is not readable")
        if (ref.capability != VoiceCapability.STT) throw VoiceModelError.Unsupported(VoiceCapability.STT)
        val model = snapshot.models.firstOrNull { it.serviceId == ref.serviceId && it.id == ref.modelId }
            ?: throw VoiceModelError.IncompleteConfig("Selected STT model is not registered")
        if (model.stt == null) throw VoiceModelError.Unsupported(VoiceCapability.STT)
        val service = snapshot.services.firstOrNull { it.id == model.serviceId }
            ?: throw VoiceModelError.IncompleteConfig("Selected STT service is not registered")
        return environment.accountResolver.resolve(service, model)
    }

    fun spec(ref: VoiceModelRef): SpeechEngineSpec = spec(requireModel(ref))

    internal fun spec(model: ResolvedVoiceModel): SpeechEngineSpec = environment.registry.stt(model).spec(model)

    /**
     * Turn on identification once. [backups] is the backup chain this time ([backupsFor] is passed by the caller during runtime, not for audition/testing, only the selected one).
     * When the chain head is the entire uploaded identification, and there is a backup or borrowed conversation account with multiple keys, the recording after the release is transcribed sequentially according to the chain and key pool
     * ([transcribeChain]); the rest is given to the protocol itself as usual.
     */
    fun start(
        context: Context,
        ref: VoiceModelRef,
        language: String?,
        hooks: SttHooks,
        backups: List<VoiceModelRef> = emptyList(),
    ): SpeechSession {
        val model = requireModel(ref)
        val adapter = environment.registry.stt(model)
        val chained = VoiceFallbacks.eligible(model.model, VoiceCapability.STT) &&
            (backups.isNotEmpty() || environment.accountResolver.pooled(model))
        if (!chained) return adapter.start(context, model, spokenLanguage(model, language), hooks)
        adapter.spec(model)
        // When the chain is the machine's voice bag, press the button to load the model
        adapter.prewarm(model)
        val candidates = listOf(ref) + backups.filter { it != ref }.take(VoiceFallbacks.MAX)
        // When there are other models behind the radio bag, the machine is waiting for the [CALL_ON_DEVICE_BUDGET_MS],
        // Switch to point, not to the phone, etc.; voice input time limit, as usual
        val onDeviceBudgetMs = if (hooks.recorder != null && candidates.size > 1) CALL_ON_DEVICE_BUDGET_MS else null
        val transcribe = transcribeChain(context, candidates, language, first = model, onDeviceBudgetMs = onDeviceBudgetMs)
        // The machine has a voice package in the chain without a total limit: it has its own time limit, depending on the length of the recording, and the slow machine may exceed 30 seconds; each cloud remains time-limited
        val timeoutMs = if (candidates.any { isOnDevice(it) }) Long.MAX_VALUE
        else ProviderSpeech.TRANSCRIBE_TIMEOUT_MS * candidates.size
        return categorizedSession {
            ProviderSpeech(hooks.recorder ?: PcmRecorder(), transcribe, timeoutMs = timeoutMs)
        }
    }

    /**
     * The same recording is transacted by [candidates]: each model follows its own account key pool ([VoiceAccountResolver.withPooledKey]), and the other is the key to the account
     * If it fails, [VoiceFailover] decides whether to change to the next one. Each model can wait at most [ProviderSpeech.TRANSCRIBE_TIMEOUT_MS],
     * When the model cannot be connected after timeout, replace it with the next one. The voice package of this unit does not cover this upper limit: it has a time limit based on the length of the recording. If the timeout expires, the unit will fail to record it.
     * This is not a network error. Only the models that have been uploaded and identified will be collected, and others will be skipped.
     */
    internal fun transcribeChain(
        context: Context,
        candidates: List<VoiceModelRef>,
        language: String?,
        first: ResolvedVoiceModel? = null,
        attemptTimeoutMs: Long = ProviderSpeech.TRANSCRIBE_TIMEOUT_MS,
        /** The upper limit of the local voice packet this time; null is calculated based on the length of the recording. */
        onDeviceBudgetMs: Long? = null,
    ): UtteranceTranscribe = { wav ->
        VoiceFailover.run(
            candidates,
            resolve = { candidate ->
                val resolved = if (candidate == candidates.first() && first != null) first else requireModel(candidate)
                if (!VoiceFallbacks.eligible(resolved.model, VoiceCapability.STT)) {
                    throw VoiceModelError.Unsupported(VoiceCapability.STT, resolved.model.stt?.protocol?.name)
                }
                resolved
            },
        ) { resolved, _ ->
            environment.accountResolver.withPooledKey(resolved) { keyed ->
                val transcribe = environment.registry.stt(keyed).utterance(context, keyed, spokenLanguage(keyed, language))
                    ?: throw VoiceModelError.Unsupported(VoiceCapability.STT, keyed.model.stt?.protocol?.name)
                if (keyed.model.stt?.protocol == SttProtocol.OnDevice) {
                    if (onDeviceBudgetMs == null) transcribe(wav)
                    else withTimeoutOrNull(onDeviceBudgetMs) { transcribe(wav) }
                        // Cost-recording machine failed (not network error), next to the switch chain
                        ?: throw VoiceModelError.OnDeviceFailed("On-device recognition took longer than $onDeviceBudgetMs ms in a call")
                } else {
                    withTimeoutOrNull(attemptTimeoutMs) { transcribe(wav) }
                        // The same error as the network timeout: the interface is "not connected" and the next one is judged by a network error
                        ?: throw ModelError.Network(SocketTimeoutException("transcription timed out"))
                }
            }
        }
    }

    /** Prepare in advance [ref] (the native voice package loads the model in the background), do nothing if there is no need to prepare; leave errors until recognition. */
    fun prewarm(ref: VoiceModelRef) {
        val model = runCatching { requireModel(ref) }.getOrNull() ?: return
        runCatching { environment.registry.stt(model).prewarm(model) }
    }

    private fun isOnDevice(ref: VoiceModelRef): Boolean =
        environment.catalog.state.value.models.firstOrNull { it.serviceId == ref.serviceId && it.id == ref.modelId }
            ?.stt?.protocol == SttProtocol.OnDevice

    /** This time identifies the language handed to the service. */
    private fun spokenLanguage(model: ResolvedVoiceModel, language: String?): String? {
        val binding = model.model.stt ?: throw VoiceModelError.Unsupported(VoiceCapability.STT)
        return when (binding.protocol) {
            // Language is the service 's own settings (check in the form when access is made) and does not follow the interface language; empty = automatically, empty strings down are not specified
            in SERVICE_LANGUAGE_PROTOCOLS -> binding.language
            // Places not yet selected: created (from old settings) and unset and called languages
            in EXPLICIT_ASR_LANGUAGE_PROTOCOLS -> binding.language.ifBlank { null } ?: language
            else -> language
        }
    }

    /**
     * The fallback chain of [ref]: when it is the model selected by voice input, it is [VoiceSelections.sttFallbacks], otherwise (such as the dictation model selected by the AI phone itself) there is no.
     * The link head is not recognized by the entire upload, nor is it.
     */
    fun backupsFor(ref: VoiceModelRef): List<VoiceModelRef> {
        val snapshot = environment.catalog.state.value
        val selections = snapshot.selections
        if ((selections.stt as? SttSelection.Model)?.ref != ref) return emptyList()
        val head = snapshot.models.firstOrNull { it.serviceId == ref.serviceId && it.id == ref.modelId } ?: return emptyList()
        if (!VoiceFallbacks.eligible(head, VoiceCapability.STT)) return emptyList()
        return selections.sttFallbacks
    }

    /** Only batch protocols can transcribe an existing file; system and streaming selections return null. */
    fun batchModel(): ResolvedVoiceModel? {
        if (!migrated) return null
        val ref = (current() as? SttSelection.Model)?.ref ?: return null
        val model = requireModel(ref)
        return model.takeIf { it.model.stt?.protocol in BATCH_PROTOCOLS }
    }

    companion object {
        /** How long can the local voice packet wait for a sentence during a call: the actual measured decoding of one sentence of the phone bandwidth is 0.06–0.25 seconds. If it exceeds, it is probably stuck or the machine is too slow, so use backup. */
        const val CALL_ON_DEVICE_BUDGET_MS = 2_500L
        val SYSTEM_STT_REF = VoiceModelRef("android-system", "system-stt", VoiceCapability.STT)
        val SYSTEM_STT_SERVICE = VoiceService("android-system", "Android", VoiceAccount.None)
        val SYSTEM_STT_MODEL = VoiceModel(
            serviceId = "android-system",
            id = "system-stt",
            displayName = "Android system speech recognition",
            stt = SttBinding(SttProtocol.AndroidSystem),
        )

        private val BATCH_PROTOCOLS = setOf(
            SttProtocol.AudioTranscriptions,
            SttProtocol.ChatInputAudio,
            SttProtocol.GeminiInline,
        )
        /** The service's own language setting decides, blank meaning automatic; the app language is never used. */
        private val SERVICE_LANGUAGE_PROTOCOLS = setOf(SttProtocol.FunAsrStreaming)

        /** A language set on the binding wins; blank follows the caller's language. */
        private val EXPLICIT_ASR_LANGUAGE_PROTOCOLS = setOf(SttProtocol.BailianStreaming)
    }
}
