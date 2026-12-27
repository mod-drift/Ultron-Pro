package com.wangzan101.ultronpro.media

import android.graphics.Bitmap
import java.nio.ByteBuffer

/**
 * Copy a frame (RGBA_8888) from ImageReader into a bitmap allocated by row span (rowStride / pixelStride).
 * The last line may not have alignment padding, and the buffer is shorter than the entire bitmap: at this point, a buffer of equal length is inserted before copying to prevent copyPixelsFromBuffer from throwing exceptions.
 * [scratch] is the buffer used last time; Returns the one used this time (possibly new), the caller saves it, and returns it to the next frame.
 */
fun copyStridedFrame(target: Bitmap, src: ByteBuffer, scratch: ByteBuffer?): ByteBuffer? {
    src.rewind()
    val needed = target.byteCount
    if (src.remaining() >= needed) {
        target.copyPixelsFromBuffer(src)
        return scratch
    }
    val s = scratch?.takeIf { it.capacity() == needed } ?: ByteBuffer.allocateDirect(needed)
    s.clear()
    s.put(src)
    s.rewind()
    target.copyPixelsFromBuffer(s)
    return s
}
