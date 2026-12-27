package com.wangzan101.ultronpro.cap.phone.display

/* Conversion between the contacts on the small window and the virtual screen coordinates: the interface measures normalized coordinates and restores them according to the virtual screen size during runtime. */

/** Normalize pixel positions within the view to [0f, 1f]. */
fun normalizeTouchCoord(px: Float, extent: Int): Float {
    if (extent <= 0 || !px.isFinite()) return 0f
    return (px / extent.toFloat()).coerceIn(0f, 1f)
}

/** Convert the normalized coordinates of [0f, 1f] to the virtual screen logical pixel range [0, displayExtent - 1]. */
fun scaleTouchToDisplay(norm: Float, displayExtent: Int): Float {
    if (displayExtent <= 1 || !norm.isFinite()) return 0f
    return (norm.coerceIn(0f, 1f) * (displayExtent - 1).toFloat()).coerceIn(0f, (displayExtent - 1).toFloat())
}
