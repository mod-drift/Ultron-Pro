package com.wangzan101.ultronpro.voice.ondevice

import com.wangzan101.ultronpro.voice.model.SttBinding
import com.wangzan101.ultronpro.voice.model.SttProtocol
import com.wangzan101.ultronpro.voice.model.VoiceAccount
import com.wangzan101.ultronpro.voice.model.VoiceCapability
import com.wangzan101.ultronpro.voice.model.VoiceModel
import com.wangzan101.ultronpro.voice.model.VoiceModelOrigin
import com.wangzan101.ultronpro.voice.model.VoiceModelRef
import com.wangzan101.ultronpro.voice.model.VoiceService

/**
 * How the installed voice packages look in the voice directory: Under the fixed service [SERVICE], each package has a model (the model id is the package id).
 * Save directory snapshots like other models (unlike android-system, which is temporarily generated each time), and no special processing is required for backup chains and organization rules;
 * The model and selection are retained when the file is not present, using the report [com.wangzan101.ultronpro.voice.model.VoiceModelError.PackMissing].
 */
object OnDeviceCatalog {
    const val SERVICE_ID = "on-device"
    val SERVICE = VoiceService(SERVICE_ID, "On-device", VoiceAccount.None)

    fun model(entry: VoicePackEntry): VoiceModel = VoiceModel(
        serviceId = SERVICE_ID,
        id = entry.id,
        displayName = entry.displayName,
        stt = SttBinding(SttProtocol.OnDevice, endpoint = entry.id),
        origin = VoiceModelOrigin.Builtin,
    )

    fun ref(packId: String): VoiceModelRef = VoiceModelRef(SERVICE_ID, packId, VoiceCapability.STT)

    fun isOnDevice(ref: VoiceModelRef): Boolean = ref.serviceId == SERVICE_ID

    /**
     * Model family that can be used for AI phones: non-autoregressive models (SenseVoice, CTC) that decode the entire sentence at once, and only one sentence of the phone bandwidth can be decoded on the mobile phone.
     * A few tenths of a second. Word-by-word generation like Whisper is too slow (5 seconds of speech takes about 4 seconds), so it is not useful for calls.
     */
    val CALL_FAMILIES = setOf("sense_voice", "dolphin")

    /** Package id → Model family; when the voice environment is built, connect the voice package list ([VoiceModelEnvironment]) that comes with the APK. Not recognized is null. */
    @Volatile var familyOf: (packId: String) -> String? = { null }

    /** Whether this voice package can be used for AI phone dictation (see [CALL_FAMILIES]). */
    fun callCapable(ref: VoiceModelRef): Boolean = isOnDevice(ref) && familyOf(ref.modelId) in CALL_FAMILIES
}
