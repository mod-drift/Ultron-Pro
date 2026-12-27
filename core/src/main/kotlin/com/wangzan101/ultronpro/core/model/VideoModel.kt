package com.wangzan101.ultronpro.core.model

/** Video generation model: submits an asynchronous task, polls the results, and returns downloadable videos. */
interface VideoModel {
    val name: String
    val capabilities: VideoCapabilities

    /**
     * Submit and wait until downloadable; Each time the task is further adjusted, [onProgress] (a short sentence in the user's language is displayed on the task card on the App side).
     * Failed throw [ModelError] (service provider HTTP) or [VideoModelError]. If canceled while waiting, try to cancel service provider tasks that haven't started yet.
     */
    suspend fun generate(request: VideoRequest, onProgress: suspend (VideoJobStage) -> Unit = {}): VideoOutput
}

/** How far has the asynchronous video task come? */
enum class VideoJobStage { Submitted, Queued, Running }

/**
 * What can a video model do? Each vendor's [VideoBackend.capabilities] model declaration is made one by one according to the vendor's documentation; Tools and settings pages only look at it and do not recognize the service provider.
 * [firstFrameKeepsAspect]: When the first frame is included, the output uses the aspect ratio of the first frame image; the aspect ratio in the request is invalid (adapter does not issue).
 * [supportsAudio]: Generates sound synchronized with the screen (adapter requires sound accordingly); Uncertain models are false and are assigned to the service provider as default.
 */
data class VideoCapabilities(
    val durations: IntRange = 4..15,
    val aspects: Set<String> = setOf("16:9", "9:16", "1:1"),
    val resolutions: Set<String> = setOf("480p", "720p"),
    val supportsFirstFrame: Boolean = true,
    val firstFrameKeepsAspect: Boolean = false,
    val supportsAudio: Boolean = false,
    /** Some models only accept discrete durations, and different resolutions offer different selectable durations. Unlisted resolutions continue within a continuous range. */
    val durationsByResolution: Map<String, Set<Int>> = emptyMap(),
) {
    fun durationsFor(resolution: String): Set<Int> =
        durationsByResolution[resolution] ?: durations.toSet()
}

/** Generate a request once; The reference image is read by the app from the workspace into bytes, and the core only handles the dispatch. */
data class VideoRequest(
    val prompt: String,
    val durationSec: Int,
    val aspect: String,
    val resolution: String,
    val firstFrame: ByteArray? = null,
    val firstFrameMime: String? = null,
)

/** Result generated: either inline bytes or an expired download address (caller must download immediately). */
class VideoOutput(
    val bytes: ByteArray? = null,
    val url: String? = null,
    val mime: String = "video/mp4",
    val jobId: String? = null,
    val durationMs: Long? = null,
)

/**
 * Errors in the video model itself; HTTP/provider errors still use [ModelError].
 * [Failed] means the service provider explicitly reports task failure or cancellation (no output); [Timeout] Indicates that local waiting is too long or the service provider reports the task expired;
 * [Unconfirmed] means the connection was lost after the submission request was issued. It is unknown whether the service provider has created a task (possibly still billed): the caller cannot retry as if it was not submitted.
 */
sealed class VideoModelError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Unsupported(message: String) : VideoModelError(message)
    class BadResponse(message: String) : VideoModelError(message)
    class Timeout(message: String) : VideoModelError(message)
    class Failed(message: String) : VideoModelError(message)
    class Unconfirmed(cause: Throwable) : VideoModelError("could not confirm whether the video job was created", cause)
}
