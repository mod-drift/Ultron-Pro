package com.wangzan101.ultronpro.core.cap.video

/** Metadata of the workspace video. 0/null when not read. */
class VideoInfo(
    val path: String,
    val durationMs: Long?,
    val width: Int,
    val height: Int,
    val mime: String,
    val bytes: Long,
    val hasAudio: Boolean,
)

/** A frame taken from the video; JPEG has been scaled down to the size the model can see. */
class VideoFrame(val atMs: Long, val jpeg: ByteArray)

/** A video saved to the movie library. */
class SavedVideo(val savedAs: String, val uri: String, val bytes: Long)

/**
 * App-side implementation of video capabilities: reading metadata from workspace videos, extracting frames for model viewing, and saving videos to the movie library.
 * Path normalization, symbolic link checking, and media decoding are all handled by the app; The core only recognizes `/workspace/...`.
 */
interface VideoPort {
    suspend fun info(path: String): VideoInfo

    /** Uniformly take [count] frames (1-12); Skip unretrieved frames. */
    suspend fun frames(path: String, count: Int): List<VideoFrame>

    suspend fun saveToMovies(path: String, name: String?): SavedVideo
}

/** Video errors; Can't read / can't be unlocked / too big. */
sealed class VideoError(message: String) : Exception(message) {
    class Unsupported(message: String) : VideoError(message)
    class TooLarge(val bytes: Long) : VideoError("video is too large")
    class BadVideo(message: String) : VideoError(message)
}
