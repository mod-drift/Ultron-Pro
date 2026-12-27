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
 * Offline recognition of this machine (installed voice package). It’s the same as the whole section upload recognition: press record, let go and transcribe the whole section, so it can be used as the link head of the backup chain.
 * It can also be connected behind a cloud model. Only recognize [com.wangzan101.ultronpro.voice.ondevice.OnDeviceSttBackend] /
 * [com.wangzan101.ultronpro.voice.ondevice.OnDeviceSttEngine] Two interfaces, I don’t know which reasoning library it is.
 *
 * If it fails, it will be replaced with [VoiceModelError]: the package is no longer [VoiceModelError.PackMissing], and the rest is [VoiceModelError.OnDeviceFailed],
 * It will all change to the next one on the chain, and it is not a network error. [budgetMs] can be changed only for testing, and the default is the recording length ([OnDeviceTimeout.budgetMs]).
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
        // The voice of the call is sent in from the outside; the model family that only outputs a whole sentence at once is fast enough (see OnDeviceCatalog.CALL_FAMILIES), and Whisper does not need to be used for this type of call
        val recorder = hooks.recorder
        if (recorder != null && entry(packId(model)).family !in OnDeviceCatalog.CALL_FAMILIES) {
            return FailedSession(SpeechFailure.Unavailable(SpeechEngineSpec.Why.OnDeviceUnsupported))
        }
        prewarm(model)
        val transcribe = utterance(context, model, languageTag(context, language))
        // The upper limit of transcription is calculated by utterance itself based on the length of the recording. It does not cover the 30 seconds of uploading the entire segment (it will be regarded as "unable to connect")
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
            // Every time I check: The file is downloaded later and can be used directly. If I delete it, it will report "need to download"
            val entry = entry(packId)
            val pack = installed(entry)
            try {
                val pcm = Wav.decode(wav)
                val code = OnDeviceLanguage.pick(language, entry.languages)
                // Waiting for the model to load (has its own upper limit) is not included in the recognition budget
                val engine = engines.engine(pack)
                val budget = budgetMs(pcm.size)
                // Native decoding is run separately in OnDeviceEngines. You can return to the point here without waiting for it.
                val text = withTimeoutOrNull(budget) { engine.transcribe(pcm, code) }
                    // The failure to record the local machine is not a network timeout: "Unable to connect" should not be displayed on a slow machine.
                    ?: throw VoiceModelError.OnDeviceFailed("On-device recognition took longer than $budget ms")
                // the models write Uyghur in the Arabic script; the Latin interface (including system-following ug-Latn) gets Latin letters
                val shown = runCatching { AppLanguage.resolved(context) }.getOrNull()
                if (shouldTransliterateUyghur(code, shown)) UyghurSpeechText.toLatin(text) else text
            } catch (e: OnDeviceSttException) {
                throw mapped(e, entry)
            } catch (e: VoiceModelError) {
                throw e
            } catch (e: CancellationException) {
                // If the caller itself is canceled, it will be transmitted as usual; if the caller is still waiting, but gets the cancellation (for example, the loading is cancelled), the machine will be considered a failure this time, and the next one will be replaced.
                currentCoroutineContext().ensureActive()
                throw VoiceModelError.OnDeviceFailed("On-device recognition was cancelled", e)
            } catch (e: Exception) {
                // Accidents such as the audio cannot be decoded and the language selection error occurs: this is considered a local failure and must be replaced by the next one (otherwise it will be regarded as a protocol error and stop here)
                throw VoiceModelError.OnDeviceFailed("On-device recognition failed: ${e.message}", e)
            }
        }
    }

    /**
     * The file is not there ([OnDeviceSttException.Kind.Missing]) Only if the package is really not installed at this time will it say "need to download";
     * The package is still installed (the model is being released and is being recognized when the version is changed), but this time the machine fails and the next one is replaced, preventing the user from re-downloading.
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
            // If the list that comes with the APK cannot be read, it is a packaging problem. It is considered that the machine is unavailable and is not considered a network error.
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
