package com.wangzan101.ultronpro.voice.ondevice

import java.io.File

/** A native inference backend, such as sherpa-onnx. Find it by [VoicePackEntry.backend] included in the list. */
interface OnDeviceSttBackend {
    /** Corresponds to the `backend` field of the manifest, such as `sherpa-onnx`. */
    val id: String

    /** Whether this backend recognizes this model ([VoicePackEntry.family]). */
    fun supports(family: String): Boolean

    /** Whether this device can run (processor architecture). */
    fun abiSupported(): Boolean

    /** Load an installed and verified package; throw [OnDeviceSttException] on failure. May be very slow, adjusted in background thread. */
    fun load(pack: InstalledVoicePack, options: EngineOptions): OnDeviceSttEngine
}

/** A loaded model will reside in memory until [close]. */
interface OnDeviceSttEngine : AutoCloseable {
    /** 16 kHz mono PCM in, text out. [language] is the ISO 639 language part, null is automatically detected. */
    suspend fun transcribe(pcm: ShortArray, language: String?): String
}

data class EngineOptions(val threads: Int) {
    companion object {
        /** The number of threads is the smaller of the number of CPU cores and 4. */
        fun default() = EngineOptions(minOf(Runtime.getRuntime().availableProcessors(), 4))
    }
}

/** A package in the list, plus the installation location; the file takes the path based on role, not the file name. */
data class InstalledVoicePack(val entry: VoicePackEntry, val dir: File) {
    /** The file corresponding to [role]; [OnDeviceSttException.Kind.Missing] is thrown when the package in the list does not have this role. */
    fun file(role: String): File {
        val f = entry.files.firstOrNull { it.role == role }
            ?: throw OnDeviceSttException(OnDeviceSttException.Kind.Missing, "voice pack ${entry.id} has no '$role' file")
        return File(dir, f.name)
    }
}

/** Failure of local recognition is classified according to [kind], and is replaced by `VoiceModelError` when accessing the voice directory. */
class OnDeviceSttException(val kind: Kind, message: String, cause: Throwable? = null) : Exception(message, cause) {
    /**
     * [Corrupt] is only used when loading fails (the file cannot be read, the model cannot be built), and the interface will ask the user to download it again;
     * [Failed] means that the model has been loaded, but there was an accident in decoding this time. Re-downloading is useless and the user is only allowed to try again.
     */
    enum class Kind { Missing, Corrupt, OutOfMemory, Timeout, Unsupported, Failed }
}

/** Backend registry: Pass in the list during construction, and replace it with false when testing. */
class OnDeviceBackends(private val backends: List<OnDeviceSttBackend> = listOf(SherpaOnnxBackend())) {
    fun find(id: String): OnDeviceSttBackend? = backends.firstOrNull { it.id == id }

    /** There is this backend, and it recognizes this model; it is used to filter out packages that cannot be run by the current version when parsing the list. */
    fun supports(backend: String, family: String): Boolean = find(backend)?.supports(family) == true
}
