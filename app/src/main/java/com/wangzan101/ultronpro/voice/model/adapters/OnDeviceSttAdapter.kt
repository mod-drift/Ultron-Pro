package com.wangzan101.ultronpro.voice.model.adapters

import android.content.Context
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.voice.FailedSession
import com.wangzan101.ultronpro.voice.PcmRecorder
import com.wangzan101.ultronpro.voice.ProviderSpeech
import com.wangzan101.ultronpro.voice.SpeechEngineSpec
import com.wangzan101.ultronpro.voice.SpeechFailure
import com.wangzan101.ultronpro.voice.SpeechSession
import com.wangzan101.ultronpro.voice.Wav
import com.wangzan101.ultronpro.voice.model.ResolvedVoiceModel
import com.wangzan101.ultronpro.voice.model.SttProtocol
import com.wangzan101.ultronpro.voice.model.VoiceCapability
import com.wangzan101.ultronpro.voice.model.VoiceModelError
import com.wangzan101.ultronpro.voice.ondevice.InstalledVoicePack
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceBackends
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceCatalog
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceEngines
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceLanguage
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceSttException
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceTimeout
import com.wangzan101.ultronpro.voice.ondevice.UyghurSpeechText
import com.wangzan101.ultronpro.voice.ondevice.VoicePackCatalog
import com.wangzan101.ultronpro.voice.ondevice.VoicePackEntry
import com.wangzan101.ultronpro.voice.ondevice.VoicePackStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Native recognition offline (voice package installed). It’s the same as the whole section upload recognition: press record, let go and transcribe the whole section, so it can be used as the link head of the backup chain.
 * Can also be connected behind the cloud model. Only recognize [com.wangzan101.ultronpro.voice.ondevice.OnDeviceSttBackend] /
 * [com.wangzan101.ultronpro.voice.ondevice.OnDeviceSttEngine] Two interfaces, I don’t know which inference library it is.
 *
 * If it fails, it will be replaced with [VoiceModelError]: the package is no longer [VoiceModelError.PackMissing], the rest is [VoiceModelError.OnDeviceFailed],
 * will change to the next one on the chain, and it is not a network error. [budgetMs] can be changed only for testing, and the default is based on the recording length ([OnDeviceTimeout.budgetMs]).
 */
class OnDeviceSttAdapter(
    private val catalog: () -> VoicePackCatalog,
    private val store: VoicePackStore,
    private val engines: OnDeviceEngines,
    private val backends: OnDeviceBackends,
    private val budgetMs: (samples: Int) -> Long = { OnDeviceTimeout.budgetMs(it) },
) : SttAdapter {
    override val protocol = SttProtocol.OnDevice

    override fun spec(model: ResolvedVoiceModel): SpeechEngineSpec {
        val packId = packId(model)
        val entry = entry(packId)
        if (backends.find(entry.backend)?.abiSupported() != true) {
            throw VoiceModelError.Unsupported(VoiceCapability.STT, protocol.name)
        }
        installed(entry)
        return SpeechEngineSpec.OnDevice(packId)
    }

    override fun start(context: Context, model: ResolvedVoiceModel, language: String?, hooks: SttHooks): SpeechSession {
        spec(model)
        // The voice of the call came in from outside; only once the entire model was fast enough (see OnDeviceCatalog.CALL_FAMILIES), Whisper, and no such call was needed
        val recorder = hooks.recorder
        if (recorder != null && entry(packId(model)).family !in OnDeviceCatalog.CALL_FAMILIES) {
            return FailedSession(SpeechFailure.Unavailable(SpeechEngineSpec.Why.OnDeviceUnsupported))
        }
        prewarm(model)
        val transcribe = utterance(context, model, languageTag(context, language))
        // The maximum for transcribing is based on utterance's own recording, uploading the 30 second without the entire segment (the point will be considered "unconnected")
        return categorizedSession { ProviderSpeech(recorder ?: PcmRecorder(), transcribe, timeoutMs = Long.MAX_VALUE) }
    }

    /** When you press Speak, the model will start loading in the background at the same time as the recording; errors will be reported during transcription. */
    override fun prewarm(model: ResolvedVoiceModel) {
        val pack = runCatching { installed(entry(packId(model))) }.getOrNull() ?: return
        engines.prewarm(pack)
    }

    override fun utterance(context: Context, model: ResolvedVoiceModel, language: String?): UtteranceTranscribe {
        val packId = packId(model)
        return { wav ->
            // Every time we check, the file is ready to be used directly, and the "need to download" is deleted
            val entry = entry(packId)
            val pack = installed(entry)
            try {
                val pcm = Wav.decode(wav)
                val code = OnDeviceLanguage.pick(language, entry.languages)
                // Waiting for the model to be loaded (with its own ceiling) is not included in the identification budget
                val engine = engines.engine(pack)
                val budget = budgetMs(pcm.size)
                // The original code runs in the OnDeviceEngines alone, and it's back at the point, not until it's there
                val text = withTimeoutOrNull(budget) { engine.transcribe(pcm, code) }
                    // Cost-recording machine failure is not a network timeout: slow machines should not be shown as "unconnected"
                    ?: throw VoiceModelError.OnDeviceFailed("On-device recognition took longer than $budget ms")
                // the models write Uyghur in the Arabic script; the Latin interface (including system-following ug-Latn) gets Latin letters
                val shown = runCatching { AppLanguage.resolved(context) }.getOrNull()
                if (shouldTransliterateUyghur(code, shown)) UyghurSpeechText.toLatin(text) else text
            } catch (e: OnDeviceSttException) {
                throw mapped(e, entry)
            } catch (e: VoiceModelError) {
                throw e
            } catch (e: CancellationException) {
                // Callers are cancelled, as they do; callers are waiting, but they get cancelled (e.g., the loading is canceled), and this time the machine fails, and then the next one
                currentCoroutineContext().ensureActive()
                throw VoiceModelError.OnDeviceFailed("On-device recognition was cancelled", e)
            } catch (e: Exception) {
                // The sound is unsolved, the language is mischosen, and the machine is not working, and it's going to be the next one
                throw VoiceModelError.OnDeviceFailed("On-device recognition failed: ${e.message}", e)
            }
        }
    }

    /**
     * The document is not ([OnDeviceSttException.Kind.Missing]) but only when the package is not installed is it saying "need to download" 
     * The package is still installed (the model is released and is being recognized when the version is changed), but this time the machine fails and the next one is replaced, preventing the user from re-downloading.
     */
    private fun mapped(error: OnDeviceSttException, entry: VoicePackEntry): VoiceModelError =
        if (error.kind == OnDeviceSttException.Kind.Missing && store.installedAny(entry) != null) {
            VoiceModelError.OnDeviceFailed(error.message ?: "On-device model was released", error)
        } else {
            VoiceModelError.from(error, entry.id)
        }

    private fun packId(model: ResolvedVoiceModel): String =
        model.sttBinding(protocol).endpoint.ifBlank { model.model.id }

    private fun entry(packId: String): VoicePackEntry {
        val packs = try {
            catalog()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The list of APKs is not readable, the machine is not available, it is not considered a network error
            throw VoiceModelError.OnDeviceFailed("Voice pack catalog is unavailable", e)
        }
        return packs.entry(packId) ?: throw VoiceModelError.PackMissing(packId)
    }

    private fun installed(entry: VoicePackEntry): InstalledVoicePack =
        store.installedAny(entry) ?: throw VoiceModelError.PackMissing(entry.id)
}

/** Whether recognition output for [code] is Arabic-script Uyghur while the effective interface language is Latin Uyghur. */
internal fun shouldTransliterateUyghur(code: String?, language: AppLanguage?): Boolean =
    code == "ug" && language == AppLanguage.UyghurLatin
