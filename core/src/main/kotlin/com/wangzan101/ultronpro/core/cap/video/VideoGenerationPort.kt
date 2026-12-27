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

/** Generate a request once; firstFramePath is the workspace path, read by the App side into bytes and passed to the model. */
class VideoGenerationRequest(
    val prompt: String,
    val durationSec: Int,
    val aspect: String,
    val resolution: String,
    val firstFramePath: String? = null,
)

/**
 * App-side implementation of generation capabilities: adjusting VideoModel, downloading to workspace, selecting a frame as cover; Progress is reported by the port itself to the task card.
 * Port does not recognize the service provider: which provider and which protocol are determined by [com.wangzan101.ultronpro.core.model.VideoBackend].
 */
interface VideoGenerationPort {
    val modelName: String
    val capabilities: VideoCapabilities

    /**
     * Submit, wait until downloadable, and save to the workspace. Failed to throw ModelError/VideoModelError/VideoError.
     * Each time the task progresses, it is reported to [onStage]: The tool knows [VideoJobStage.Submitted] that the service provider has accepted (started billing), and if it fails afterward, the credit will not be refunded.
     */
    suspend fun generate(request: VideoGenerationRequest, onStage: suspend (VideoJobStage) -> Unit = {}): VideoTake
}
