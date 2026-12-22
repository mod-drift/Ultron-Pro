package com.wangzan101.ultronpro.core.cap.audio

import com.wangzan101.ultronpro.core.model.SavedAudio
import com.wangzan101.ultronpro.core.model.StoredAudio
import com.wangzan101.ultronpro.core.model.TtsCapabilities
import com.wangzan101.ultronpro.core.model.TtsRequest
import com.wangzan101.ultronpro.core.model.TtsResponse

/**
 * App-side implementation of audio capabilities: adjust TTS, write synthesis results into the workspace, and save workspace audio into the music library.
 * Path normalization, symbolic link checking, and file handle verification are all done by the App side; the core only recognizes `/workspace/...`.
 */
interface AudioPort {
    val modelName: String
    val capabilities: TtsCapabilities

    /** Synthesize a paragraph; if failed, throw [com.wangzan101.ultronpro.core.model.ModelError] or [com.wangzan101.ultronpro.core.model.TtsError]. */
    suspend fun synthesize(request: TtsRequest): TtsResponse

    /** Write the synthesis result into the workspace `/workspace/out/audio/` and return the final path; write it through the workspace gate. */
    suspend fun store(response: TtsResponse, nameHint: String?, text: String): StoredAudio

    /** Save the audio in the workspace into `Music/ULTRON-PRO` (MediaStore.Audio). */
    suspend fun saveToMusic(path: String, name: String?): SavedAudio

    /** Synthesize and play a paragraph locally (does not drop into the workspace, does not send); throws the same error when it fails. */
    suspend fun speak(request: TtsRequest)
}
