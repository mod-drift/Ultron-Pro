package com.wangzan101.ultronpro.core.cap.transcribe

/** Convert a workspace audio into text. */
interface TranscribePort {
    /** The path is `/workspace/...`; Reading files, selecting service providers, and sending requests are all handled by the app side. */
    suspend fun transcribe(path: String, language: String?): Transcript
}

/** transcription results; [language] is the language provided by the service provider/set, but I don't know if it is null. */
class Transcript(val text: String, val language: String? = null)

/** Transcription of their own mistakes; HTTP errors from the service provider are still marked as [com.wangzan101.ultronpro.core.model.ModelError]. */
sealed class TranscribeError(message: String) : Exception(message) {
    class Unsupported(message: String) : TranscribeError(message)
    class TooLarge(val bytes: Long) : TranscribeError("audio is too large")
    class BadAudio(message: String) : TranscribeError(message)
}
