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
 * Virtual screen dedicated to the Agent. The image is output to the process's ImageReader, and screenshots do not rely on the barrier-free screenshot interface.
 * Frame processing speed is limited to ≤10 frames/second: if the frame arrives less than 100ms from the last processing, the expiration will be delayed and the latest frame will be fetched.
 * During this period, old frames are discarded by acquireLatestImage.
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

    // ImageReader uses the physical size of the current buffer; The app's logical coordinates rotate with the virtual screen and are independent of the orientation of the main screen.
    private val geometry get() = DisplayFrameGeometry(bufferWidth, bufferHeight,
        displayManager.getDisplay(displayId)?.rotation ?: Surface.ROTATION_0)
    val width: Int get() = geometry.width
    val height: Int get() = geometry.height

    private val _frames = MutableStateFlow<Bitmap?>(null)
    /** Real-time frame: Speed limit ≤10 frames/second, normal preview short edge ≤360, dual-bar adjustment virtual screen short side ≤720. */
    val frames: StateFlow<Bitmap?> = _frames.asStateFlow()

    private val frameLock = Any()
    private var fullFrame: Bitmap? = null // Entire frame with row fill, width = rowStride / pixelStride
    private var scratch: ByteBuffer? = null // Buffering is used shorter than the entire frame and only moves on the frame thread
    private var hasFrame = false
    private var frameGeometry = DisplayFrameGeometry(bufferWidth, bufferHeight, Surface.ROTATION_0)
    private var lastProcessedAt = 0L
    private var pending = false
    /** The monotonic clock nanosecond timestamp of the virtual screen producer, published together with full frames and thumbnail frames under frameLock. */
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
        // During screen setup, frames may already be streamed in; Having the correct screen number first allows processing these frames.
        handler.post { schedule() }
    }

    /** Swap receivers on the frame thread, keeping the same displayId and application tasks; Continue using the old screen if it fails. */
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
     * Dynamic switching between interactive high refresh mode (720p @ ~30fps) and background power-saving mode:
     * When users open the small window to enable controls, the frame rate rises to high and the preview is clear; after exiting, it immediately reverts to the default mode (retaining the previewLimit after double-bar resize).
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
            // If no new frame is obtained, the existing null/freshness protection is used; Evidence of frame retrieval failure is left behind, and old frames are not mistaken for new frames.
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
                // The last line may not have padding, and the buffer is shorter than the entire bitmap: copying directly throws an exception, copyStridedFrame first pads a buffer of equal length
                scratch = copyStridedFrame(bmp!!, plane.buffer, scratch)
                hasFrame = true
                // Speed limiting or thread scheduling will delay consumption, so the time of bitmap copying cannot be recorded as frame time.
                frameTimestampNanos = image.timestamp
                frameGeometry = capturedGeometry
                _frames.value = uprightDisplayFrame(bmp, capturedGeometry, capturedGeometry.previewWidth(effectivePreviewLimit()), paint)
            }
        } finally {
            image.close()
        }
    }

    /** The latest full-frame PNG; Returns null before receiving the screen. */
    fun latestFramePng(): ByteArray? {
        val crop = latestFrameBitmap() ?: return null
        return try {
            ByteArrayOutputStream().also { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } finally {
            crop.recycle()
        }
    }

    /** Monotone clock nanosecond timestamp of the latest published frame. */
    fun lastFrameAt(): Long? = synchronized(frameLock) {
        frameTimestampNanos.takeIf { !released && it > 0 }
    }

    /** OCR uses a copy of the original size of the image, avoiding PNG encoding and decoding; The caller is responsible for recycling. */
    fun latestFrameBitmap(): Bitmap? = synchronized(frameLock) {
        val bmp = fullFrame
        if (!hasFrame || bmp == null) null else uprightDisplayFrame(bmp, frameGeometry, paint = paint)
    }

    /** If a static page does not trigger a new frame, the thumbnail preview frame is republished directly from the cached entire frame at the current clarity. */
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
        // Finish on the frame thread to avoid concurrency with the frame being processed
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
