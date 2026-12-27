package com.wangzan101.ultronpro.core.cap.audio

import com.wangzan101.ultronpro.core.model.SavedAudio
import com.wangzan101.ultronpro.core.model.StoredAudio
import com.wangzan101.ultronpro.core.model.TtsCapabilities
import com.wangzan101.ultronpro.core.model.TtsRequest
import com.wangzan101.ultronpro.core.model.TtsResponse

/**
 * App-side implementation of audio capabilities: adjusting TTS, writing synthesis results to the workspace, and storing workspace audio into the music library.
 * Path normalization, symbolic link checking, and file handle verification are all handled by the app; The core only recognizes `/workspace/...`.
 */
interface AudioPort {
    val modelName: String
    val capabilities: TtsCapabilities

    /** Combine a paragraph; Failed throw [com.wangzan101.ultronpro.core.model.ModelError] or [[com.wangzan101.ultronpro.core.model.TtsError]. */
    suspend fun synthesize(request: TtsRequest): TtsResponse

    /** Write the composite result into the workspace `/workspace/out/audio/`, then return the final path; Write via workspace gate. */
    suspend fun store(response: TtsResponse, nameHint: String?, text: String): StoredAudio

    /** Save audio from the workspace to `Music/ULTRON-PRO`(MediaStore.Audio). */
    suspend fun saveToMusic(path: String, name: String?): SavedAudio

    /** Synthesize and play a segment locally (without entering the workspace or sending); Throw the same mistake when it fails. */
    suspend fun speak(request: TtsRequest)
}
