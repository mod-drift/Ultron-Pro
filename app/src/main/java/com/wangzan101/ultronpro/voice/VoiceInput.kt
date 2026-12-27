package com.wangzan101.ultronpro.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.withKeyRotationOnFailure
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.clientHeaders
import com.wangzan101.ultronpro.settings.keyRotation
import com.wangzan101.ultronpro.settings.providerKeys
import com.wangzan101.ultronpro.voice.model.SttProtocol
import com.wangzan101.ultronpro.voice.model.SttSelection
import com.wangzan101.ultronpro.voice.model.SttSelectionController
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import com.wangzan101.ultronpro.voice.model.VoiceModelError
import com.wangzan101.ultronpro.voice.model.adapters.SttHooks
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceAuto
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceCatalog
import kotlinx.coroutines.CancellationException

/** The interface (input field, floating capsule) is where the voice conversation is taken; in the App it is [VoiceInput], and the interface test is replaced with a fake one. */
interface VoiceSource {
    fun spec(): SpeechEngineSpec
    fun start(language: String? = null): SpeechSession
}

/**
 * Entrance to voice input: dialogue page input boxes and floating capsules can only be accessed here.
 * The migration frontier uses the old selection; after migration, the explicit model is parsed in the same directory, and the implementation is no longer selected by service provider or model name.
 */
class VoiceInput(
    context: Context,
    private val settings: SpeechSettings,
    private val providers: ProviderStore,
    private val transcriber: (Provider) -> Transcriber = { p -> Transcriber(ProviderStore.modelHttp, providers.clientHeaders(p)) },
    private val voiceModels: VoiceModelEnvironment? = null,
    private val systemCapability: () -> SystemCapability = {
        SystemSpeech.capability(context, settings.systemSilent.value)
    },
    private val systemCompatibility: () -> Boolean = { SystemSpeech.serviceCompatibility() },
    /** "Automatic" will fall back to which installed voice package (select according to the recognition language) when the built-in recognition of the mobile phone cannot be used; if not, it will be null. */
    private val autoPack: ((speechTag: String?) -> String?)? = null,
    /** The language used when recognizing the language is not specified: follows the device spoken language independently of the English-only UI. */
    private val appSpeechTag: () -> String = { SystemSpeech.speechTag(AppLanguage.System, AppLanguage.deviceLocale()) },
    private val voiceModelsProvider: () -> VoiceModelEnvironment = { voiceModels ?: VoiceModelEnvironment.get(context.applicationContext) },
) : VoiceSource {
    private val context = context.applicationContext

    @Volatile
    private var resolvedVoiceModels: VoiceModelEnvironment? = voiceModels

    private fun resolveVoiceModels(): VoiceModelEnvironment =
        resolvedVoiceModels ?: synchronized(this) {
            resolvedVoiceModels ?: voiceModelsProvider().also { resolvedVoiceModels = it }
        }

    /** The interface first asks if it can be used and which one is used (the small label on the top of the card). */
    override fun spec(): SpeechEngineSpec {
        val models = try {
            resolveVoiceModels()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return SpeechEngineSpec.Unavailable(onDeviceWhy(error) ?: SpeechEngineSpec.Why.ProviderGone)
        }
        val migrated = try {
            models.stt.migrated
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return SpeechEngineSpec.Unavailable(onDeviceWhy(error) ?: SpeechEngineSpec.Why.ProviderGone)
        }
        if (!migrated) {
            return try {
                legacySpec()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                SpeechEngineSpec.Unavailable(onDeviceWhy(error) ?: SpeechEngineSpec.Why.ProviderGone)
            }
        }
        return try {
            migratedSpec(models, appSpeechTag)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            SpeechEngineSpec.Unavailable(onDeviceWhy(error) ?: SpeechEngineSpec.Why.ProviderGone)
        }
    }

    /**
     * The reason why the interface should say when the local voice package cannot be used: If it is not installed, it means "needs to download" (you do not need to re-select it after downloading it), and the device cannot run, so tell the truth;
     * Other errors return null and are handled as before.
     */
    private fun onDeviceWhy(error: Throwable): SpeechEngineSpec.Why? = when {
        error is VoiceModelError.PackMissing -> SpeechEngineSpec.Why.VoicePackMissing
        error is VoiceModelError.Unsupported && error.protocol == SttProtocol.OnDevice.name ->
            SpeechEngineSpec.Why.OnDeviceUnsupported
        else -> null
    }

    private fun legacySpec(): SpeechEngineSpec =
        SpeechResolver.resolve(settings.choice.value, systemCapability(), providers.providers.value)

    /** [speechTag] Only select it when you want to select the voice package in "Automatic" (you need to touch the system to select the interface language). */
    private fun migratedSpec(models: VoiceModelEnvironment, speechTag: () -> String?): SpeechEngineSpec {
        if (models.stt.catalog.state.value.error != null) {
            throw VoiceModelError.IncompleteConfig("Voice catalog is not readable")
        }
        return when (val selection = models.stt.current()) {
            SttSelection.Auto -> {
                val system = systemCapability()
                // Don’t look at the voice package when the built-in recognition is available: don’t let “automatic” quietly switch to the offline model
                val pack = if (system.usable) null else {
                    val tag = speechTag()
                    if (autoPack != null) autoPack.invoke(tag)
                    else try {
                        OnDeviceAuto.installedPack(models, tag)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                }
                SpeechResolver.resolve(SpeechChoice.Auto, system, emptyList(), pack)
            }
            SttSelection.Off -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.Off)
            is SttSelection.Model -> if (selection.ref == SttSelectionController.SYSTEM_STT_REF) {
                SpeechResolver.resolve(SpeechChoice.System, systemCapability(), emptyList())
            } else {
                models.stt.spec(selection.ref)
            }
        }
    }

    /**
     * Open a session and press the time call (it must be on the main thread). [language] is the recognition language (BCP-47); null uses the spoken/device language (self-built streaming recognition uses the language set by the service itself).
     * When there is no recording permission and the engine cannot be used, only one Failed session will be sent, and the interface will be processed in the same way.
     */
    override fun start(language: String?): SpeechSession {
        val models = try {
            resolveVoiceModels()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onDeviceWhy(error)?.let { return FailedSession(SpeechFailure.Unavailable(it)) }
            return FailedSession(SpeechFailure.Provider(VoiceModelError.from(error)))
        }
        val migrated = try {
            models.stt.migrated
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onDeviceWhy(error)?.let { return FailedSession(SpeechFailure.Unavailable(it)) }
            return FailedSession(SpeechFailure.Provider(VoiceModelError.from(error)))
        }
        return if (migrated) startMigrated(models, language) else startLegacy(language)
    }

    private fun startMigrated(models: VoiceModelEnvironment, language: String?): SpeechSession {
        val tag by lazy { language ?: appSpeechTag() }
        val spec = try {
            migratedSpec(models) { tag }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onDeviceWhy(error)?.let { return FailedSession(SpeechFailure.Unavailable(it)) }
            return FailedSession(SpeechFailure.Provider(VoiceModelError.from(error)))
        }
        if (spec is SpeechEngineSpec.Unavailable) return FailedSession(SpeechFailure.Unavailable(spec.why))
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return FailedSession(SpeechFailure.NoPermission)
        }
        val selection = try {
            models.stt.current()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onDeviceWhy(error)?.let { return FailedSession(SpeechFailure.Unavailable(it)) }
            return FailedSession(SpeechFailure.Provider(VoiceModelError.from(error)))
        }
        val ref = when (selection) {
            // When automatically returning to the voice package, use spec to select the one (selected with the same recognition language), otherwise it will be recognized by the mobile phone itself.
            SttSelection.Auto -> (spec as? SpeechEngineSpec.OnDevice)?.let { OnDeviceCatalog.ref(it.packId) }
                ?: SttSelectionController.SYSTEM_STT_REF
            SttSelection.Off -> return FailedSession(SpeechFailure.Unavailable(SpeechEngineSpec.Why.Off))
            is SttSelection.Model -> selection.ref
        }
        return try {
            val hooks = if (ref == SttSelectionController.SYSTEM_STT_REF) {
                SttHooks(
                    onNoResponse = settings::noteSystemSilent,
                    onAnswered = settings::noteSystemAnswered,
                    systemCapability = systemCapability(),
                    rememberedService = settings.systemService,
                    compatibility = systemCompatibility(),
                    serviceWithoutMic = { named, onDevice -> SpeechServiceMic.missing(context, named, onDevice) },
                )
            } else {
                SttHooks()
            }
            // Automatically does not require a backup chain: it chooses between its own recognition and voice packets
            val backups = if (selection == SttSelection.Auto) emptyList() else models.stt.backupsFor(ref)
            models.stt.start(context, ref, tag, hooks, backups)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onDeviceWhy(error)?.let { return FailedSession(SpeechFailure.Unavailable(it)) }
            FailedSession(SpeechFailure.Provider(VoiceModelError.from(error)))
        }
    }

    private fun startLegacy(language: String?): SpeechSession {
        return try {
        val spec = legacySpec()
        if (spec is SpeechEngineSpec.Unavailable) return FailedSession(SpeechFailure.Unavailable(spec.why))
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return FailedSession(SpeechFailure.NoPermission)
        }
        val tag = language ?: appSpeechTag()
        when (spec) {
            is SpeechEngineSpec.Doubao -> {
                val credentials = settings.doubaoCredentials()
                    ?: return FailedSession(SpeechFailure.Unavailable(SpeechEngineSpec.Why.DoubaoNotConfigured))
                DoubaoSpeech(PcmRecorder(streaming = true), { DoubaoTransport().connect(credentials, spec.resourceId) })
            }
            is SpeechEngineSpec.FunAsr -> LiveSpeech(PcmRecorder(streaming = true, unbounded = true), FunAsrProtocol(spec.language), { LiveAsrTransport().connect(spec.url) })
            is SpeechEngineSpec.Bailian -> {
                val key = settings.bailianKey(spec.region)
                    ?: return FailedSession(SpeechFailure.Unavailable(SpeechEngineSpec.Why.BailianNotConfigured))
                LiveSpeech(PcmRecorder(streaming = true, unbounded = true), BailianProtocol(spec.model, spec.language), {
                    LiveAsrTransport().connect(spec.region.endpoint(spec.workspace), mapOf("Authorization" to "Bearer $key"))
                })
            }
            is SpeechEngineSpec.System -> {
                val compatibility = SystemSpeech.serviceCompatibility()
                SystemSpeechSession(
                    context, spec.onDevice, tag,
                    onNoResponse = settings::noteSystemSilent, onAnswered = settings::noteSystemAnswered,
                    attempts = SystemSpeech.attempts(context, settings.systemService, compatibility),
                    compatibility = compatibility,
                    serviceWithoutMic = { named, onDevice -> SpeechServiceMic.missing(context, named, onDevice) },
                )
            }
            is SpeechEngineSpec.Provider -> {
                val iso = SystemSpeech.isoCode(tag)
                ProviderSpeech(PcmRecorder(), { wav ->
                    val provider = providers.provider(spec.provider.id)
                        ?: throw ModelError.BadResponse(tr(R.string.voice_unavailable_provider_gone))
                    // When the service provider has multiple keys in storage, it will only issue one in the pool. If it is rejected (429/401/403), it will be recorded and replaced with the next one;
                    // The entire string of commas/line breaks cannot be sent out as a handful.
                    val pool = providers.keyRotation(provider.id)
                    withKeyRotationOnFailure(
                        pool?.nextKey ?: { providers.providerKeys(provider.id).firstOrNull() },
                        pool?.keyLedger,
                    ) { key ->
                        transcriber(provider).transcribe(provider, key, spec.model, spec.method, wav, iso)
                    }
                })
            }
            is SpeechEngineSpec.Unavailable -> FailedSession(SpeechFailure.Unavailable(spec.why))
            // Vendor and on-device recognition exist only in the catalog path; the legacy path never resolves to them.
            is SpeechEngineSpec.Vendor, is SpeechEngineSpec.OnDevice ->
                FailedSession(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemGone))
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        onDeviceWhy(error)?.let { return FailedSession(SpeechFailure.Unavailable(it)) }
        FailedSession(SpeechFailure.Provider(VoiceModelError.from(error)))
    }
    }
}
