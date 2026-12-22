package com.wangzan101.ultronpro.cap.phone.display

import com.wangzan101.ultronpro.diag.UltronProLog
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import com.wangzan101.ultronpro.media.copyStridedFrame
import com.wangzan101.ultronpro.shell.IUltronProShell
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Agent-specific virtual screen. The screen is output to the ImageReader of this process, and the screenshot does not rely on the accessible screenshot interface.
 * The frame processing speed is limited to ≤10 frames/second: if the incoming frame is less than 100ms from the last processing, the expiration will be delayed and the latest frame will be fetched.
 * Period old frames are discarded by acquireLatestImage.
 */
class AgentDisplay(
    private val shell: IUltronProShell,
    @Volatile private var bufferWidth: Int,
    @Volatile private var bufferHeight: Int,
    private var dpi: Int,
    private val displayManager: DisplayManager,
) {
    private val thread = HandlerThread("agent-display").apply { start() }
    private val handler = Handler(thread.looper)
    private var reader = ImageReader.newInstance(bufferWidth, bufferHeight, PixelFormat.RGBA_8888, 2)

    val displayId: Int

    // ImageReader uses the physical dimensions of the current buffer zone; the logical coordinates applied rotate with the virtual screen and are not related to the direction of the main screen.
    private val geometry get() = DisplayFrameGeometry(bufferWidth, bufferHeight,
        displayManager.getDisplay(displayId)?.rotation ?: Surface.ROTATION_0)
    val width: Int get() = geometry.width
    val height: Int get() = geometry.height

    private val _frames = MutableStateFlow<Bitmap?>(null)
    /** Real-time picture: speed limit ≤10 frames/second, normal preview short side ≤360, double column adjustment virtual screen short side ≤720. */
    val frames: StateFlow<Bitmap?> = _frames.asStateFlow()

    private val frameLock = Any()
    private var fullFrame: Bitmap? = null // Line filled frame, width = rowStride / pixelStride
    private var scratch: ByteBuffer? = null // Buffers are used for less than the frame, only at the frame scale
    private var hasFrame = false
    private var frameGeometry = DisplayFrameGeometry(bufferWidth, bufferHeight, Surface.ROTATION_0)
    private var lastProcessedAt = 0L
    private var pending = false
    /** The monotonic clock nanosecond timestamp of the virtual screen producer, published under frameLock along with full and thumbnail frames. */
    private var frameTimestampNanos = 0L
    @Volatile private var released = false

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    @Volatile private var previewLimit = PREVIEW_SHORT_SIDE
    @Volatile private var interactive = false
    @Volatile private var activeFrameIntervalMs = FRAME_INTERVAL_MS
    private fun effectivePreviewLimit(): Int = if (interactive) maxOf(previewLimit, INTERACTIVE_SHORT_SIDE) else previewLimit
    internal val previewWidth get() = geometry.let { it.previewSize(it.previewWidth(effectivePreviewLimit())).first }
    internal val previewHeight get() = geometry.let { it.previewSize(it.previewWidth(effectivePreviewLimit())).second }

    private val process = Runnable {
        pending = false
        lastProcessedAt = SystemClock.uptimeMillis()
        processLatest()
    }
    private val refreshPreview = Runnable { refreshPreviewFrame() }

    init {
        val id = try {
            shell.createDisplay(reader.surface, bufferWidth, bufferHeight, dpi)
        } catch (t: Throwable) {
            closeLocal()
            throw t
        }
        if (id < 0) {
            closeLocal()
            throw IllegalStateException("createDisplay failed")
        }
        displayId = id
        reader.setOnImageAvailableListener({ schedule() }, handler)
        // The screen may have been drawn in; the correct screen number is followed by the frame.
        handler.post { schedule() }
    }

    /** Change receivers on the frame thread, keeping the same displayId and application task; continue to use the old screen on failure. */
    suspend fun resize(newWidth: Int, newHeight: Int, newDpi: Int): Boolean = kotlin.coroutines.suspendCoroutine { continuation ->
        if (released) { continuation.resumeWith(Result.success(false)); return@suspendCoroutine }
        val posted = handler.post {
            if (released) { continuation.resumeWith(Result.success(false)); return@post }
            val target = geometry.resized(newWidth, newHeight)
            if (bufferWidth == target.bufferWidth && bufferHeight == target.bufferHeight && dpi == newDpi) {
                continuation.resumeWith(Result.success(true)); return@post
            }
            var next: ImageReader? = null
            val resized = try {
                next = ImageReader.newInstance(target.bufferWidth, target.bufferHeight, PixelFormat.RGBA_8888, 2)
                if (!shell.resizeDisplay(displayId, next.surface, target.bufferWidth, target.bufferHeight, newDpi)) false else {
                    reader.setOnImageAvailableListener(null, null)
                    reader.close()
                    synchronized(frameLock) {
                        previewLimit = 720
                        bufferWidth = target.bufferWidth
                        bufferHeight = target.bufferHeight
                        dpi = newDpi
                        fullFrame?.recycle()
                        fullFrame = null
                        hasFrame = false
                        frameTimestampNanos = 0L
                        _frames.value = null
                    }
                    reader = next
                    next = null
                    reader.setOnImageAvailableListener({ schedule() }, handler)
                    schedule()
                    true
                }
            } catch (_: Exception) { false }
            finally { next?.close() }
            continuation.resumeWith(Result.success(resized))
        }
        if (!posted) continuation.resumeWith(Result.success(false))
    }

    private fun schedule() {
        if (pending || released) return
        pending = true
        val wait = lastProcessedAt + activeFrameIntervalMs - SystemClock.uptimeMillis()
        if (wait > 0) handler.postDelayed(process, wait) else handler.post(process)
    }

    /**
     * Dynamically switch between interactive high-brush mode (720p @ ~30fps) and background power-saving mode:
     * When the user expands the small window and opens the control, it will increase to high frame rate and clear preview, and immediately fall back to the basic level after exiting (retaining the previewLimit after double-column resize).
     */
    fun setInteractiveQuality(interactive: Boolean) {
        val nextInterval = if (interactive) INTERACTIVE_FRAME_INTERVAL_MS else FRAME_INTERVAL_MS
        val upgraded = (interactive && !this.interactive) || nextInterval < activeFrameIntervalMs
        this.interactive = interactive
        activeFrameIntervalMs = nextInterval
        if (upgraded && !released) {
            handler.post(refreshPreview)
        }
    }

    private fun processLatest() {
        if (released) return
        val image = try {
            reader.acquireLatestImage()
        } catch (t: Throwable) {
            // The existing null/ fresh level protection is used when the new frame is not available; leaving evidence of frame failure and not using the old frame as a new frame.
            UltronProLog.w(TAG, "acquireLatestImage failed: ${t.javaClass.simpleName}", t)
            null
        } ?: return
        try {
            val plane = image.planes[0]
            val strideWidth = plane.rowStride / plane.pixelStride
            val capturedGeometry = geometry
            synchronized(frameLock) {
                var bmp = fullFrame
                if (bmp == null || bmp.width != strideWidth) {
                    bmp?.recycle()
                    bmp = Bitmap.createBitmap(strideWidth, bufferHeight, Bitmap.Config.ARGB_8888)
                    fullFrame = bmp
                }
                // The last line may be filled, buffer shorter than the whole bitmap: direct torture will throw abnormalities, copyStridedFrame first cushions long buffers
                scratch = copyStridedFrame(bmp!!, plane.buffer, scratch)
                hasFrame = true
                // Speed limit or linear schedule delay consumption and cannot record the moment of copying the bitmap as frame time.
                frameTimestampNanos = image.timestamp
                frameGeometry = capturedGeometry
                _frames.value = uprightDisplayFrame(bmp, capturedGeometry, capturedGeometry.previewWidth(effectivePreviewLimit()), paint)
            }
        } finally {
            image.close()
        }
    }

    /** The entire PNG of the latest frame; returns null if the picture has not been received. */
    fun latestFramePng(): ByteArray? {
        val crop = latestFrameBitmap() ?: return null
        return try {
            ByteArrayOutputStream().also { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } finally {
            crop.recycle()
        }
    }

    /** The monotonic clock nanosecond timestamp of the latest published frame. */
    fun lastFrameAt(): Long? = synchronized(frameLock) {
        frameTimestampNanos.takeIf { !released && it > 0 }
    }

    /** OCR uses an original size copy of the frame, avoiding PNG encoding and decoding; the caller is responsible for recycle. */
    fun latestFrameBitmap(): Bitmap? = synchronized(frameLock) {
        val bmp = fullFrame
        if (!hasFrame || bmp == null) null else uprightDisplayFrame(bmp, frameGeometry, paint = paint)
    }

    /** When the static page does not trigger a new frame, re-publish the thumbnail preview frame directly from the cached full frame at the current resolution. */
    private fun refreshPreviewFrame(): Bitmap? = synchronized(frameLock) {
        val bmp = fullFrame
        if (released || !hasFrame || bmp == null) return null
        uprightDisplayFrame(bmp, frameGeometry, frameGeometry.previewWidth(effectivePreviewLimit()), paint).also {
            _frames.value = it
        }
    }

    fun release() {
        if (released) return
        released = true
        runCatching { shell.releaseDisplay(displayId) }
        closeLocal()
        _frames.value = null
    }

    private fun closeLocal() {
        released = true
        handler.removeCallbacks(process)
        handler.removeCallbacks(refreshPreview)
        // Close the lined range and avoid co-opting with the frame being processed
        handler.post {
            reader.close()
            synchronized(frameLock) {
                fullFrame?.recycle()
                fullFrame = null
                hasFrame = false
            }
        }
        thread.quitSafely()
    }

    private companion object {
        const val TAG = "AgentDisplay"
        const val PREVIEW_SHORT_SIDE = 360
        const val FRAME_INTERVAL_MS = 100L
        const val INTERACTIVE_SHORT_SIDE = 720
        const val INTERACTIVE_FRAME_INTERVAL_MS = 33L
    }
}
