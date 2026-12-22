package com.wangzan101.ultronpro.core.cap.transcribe

/** Convert a workspace audio to text. */
interface TranscribePort {
    /** The path is `/workspace/...`; reading files, selecting service providers, and making requests are all done by the App side. */
    suspend fun transcribe(path: String, language: String?): Transcript
}

/** Transcription result; [language] is the language given by the service provider/settings, if not known, it is null. */
class Transcript(val text: String, val language: String? = null)

/** ;servicer's HTTP error still uses [com.wangzan101.ultronpro.core.model.ModelError]. */
sealed class TranscribeError(message: String) : Exception(message) {
    class Unsupported(message: String) : TranscribeError(message)
    class TooLarge(val bytes: Long) : TranscribeError("audio is too large")
    class BadAudio(message: String) : TranscribeError(message)
}
