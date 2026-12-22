package com.wangzan101.ultronpro.core.cap.video

import com.wangzan101.ultronpro.core.model.VideoCapabilities
import com.wangzan101.ultronpro.core.model.VideoJobStage

/** A generated video: workspace path, size/duration, cover (JPEG, can be empty). */
class VideoTake(
    val path: String,
    val durationMs: Long?,
    val width: Int,
    val height: Int,
    val poster: ByteArray? = null,
)

/** Generate a request once; firstFramePath is the workspace path, which is read into bytes by the App side and handed to the model. */
class VideoGenerationRequest(
    val prompt: String,
    val durationSec: Int,
    val aspect: String,
    val resolution: String,
    val firstFramePath: String? = null,
)

/**
 * App-side implementation of generation capabilities: adjust VideoModel, download to the workspace, and extract a frame as the cover; the progress is reported to the task card by the port itself.
 * The port does not recognize the service provider: which one and what protocol is determined by [com.wangzan101.ultronpro.core.model.VideoBackend].
 */
interface VideoGenerationPort {
    val modelName: String
    val capabilities: VideoCapabilities

    /**
     * Submit, wait until it can be downloaded, and save it into the workspace. Failure throws ModelError/VideoModelError/VideoError.
     * Each step of the task is also reported to [onStage]: the tool knows that the service provider has accepted it (starts billing) according to [VideoJobStage.Submitted], and the credit will not be refunded if it fails after that.
     */
    suspend fun generate(request: VideoGenerationRequest, onStage: suspend (VideoJobStage) -> Unit = {}): VideoTake
}
