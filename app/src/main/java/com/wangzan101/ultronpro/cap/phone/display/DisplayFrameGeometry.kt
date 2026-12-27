package com.wangzan101.ultronpro.cap.phone.display

/** ROTATION_0/90/180/270 correspond to 0/1/2/3 respectively. Physical buffering remains unchanged, and the logic screen swaps width and height at quarter turns. */
internal data class DisplayFrameGeometry(val bufferWidth: Int, val bufferHeight: Int, val rotation: Int) {
    private val sideways get() = rotation == 1 || rotation == 3
    val width: Int get() = if (sideways) bufferHeight else bufferWidth
    val height: Int get() = if (sideways) bufferWidth else bufferHeight

    /** The viewport uses the rotated logical coordinates; Adjust buffers while preserving the current rotation direction. */
    fun resized(width: Int, height: Int): DisplayFrameGeometry =
        if (sideways) copy(bufferWidth = height, bufferHeight = width)
        else copy(bufferWidth = width, bufferHeight = height)

    /** Preview by short edge limit: maintain similar pixel counts in both landscape and portrait modes to avoid leaving only one low-resolution image in landscape mode. */
    fun previewWidth(shortSide: Int): Int =
        if (width > height) maxOf(1, (width.toLong() * shortSide / height).toInt()) else shortSide

    fun previewSize(maxWidth: Int): Pair<Int, Int> {
        val w = minOf(maxWidth, width)
        return w to maxOf(1, (height.toLong() * w / width).toInt())
    }
}
