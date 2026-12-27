package com.wangzan101.ultronpro.cap.phone.display

import kotlin.math.abs

/**
 * Rough image analysis, only pixel reading functions, not relying on Android classes (can be tested on the JVM).
 * [pixel] Returns the ARGB color value at (x, y).
 */
object FrameMath {
    const val GRID_W = 12
    const val GRID_H = 24
    private const val CELL_SAMPLES = 4
    private const val CELL_DELTA = 16
    private const val MIN_CELLS = 3
    private const val PAGE_SHARE = 0.25
    private const val BLACK_SAMPLES = 24
    private const val BLACK_LEVEL = 8

    /** Click that small area to take 5×5 dots, at least 2 points must clearly change to count as changing. */
    const val SPOT_SAMPLES = 5
    const val SPOT_MIN_POINTS = 2

    /** Divide the screen into [GRID_W]×[[GRID_H] frames, each frame taking 4×4 points of average brightness. */
    fun lumaGrid(width: Int, height: Int, pixel: (Int, Int) -> Int): IntArray {
        val out = IntArray(GRID_W * GRID_H)
        val cw = width / GRID_W
        val ch = height / GRID_H
        if (cw == 0 || ch == 0) return out
        for (gy in 0 until GRID_H) for (gx in 0 until GRID_W) {
            var sum = 0L
            for (sy in 0 until CELL_SAMPLES) for (sx in 0 until CELL_SAMPLES) {
                sum += luma(pixel(gx * cw + sx * cw / CELL_SAMPLES, gy * ch + sy * ch / CELL_SAMPLES))
            }
            out[gy * GRID_W + gx] = (sum / (CELL_SAMPLES * CELL_SAMPLES)).toInt()
        }
        return out
    }

    /** Only when enough squares become noticeably brighter or darker does the image count as a change; small changes like cursor flickering do not. */
    fun differs(a: IntArray?, b: IntArray?): Boolean {
        if (a == null || b == null || a.size != b.size) return false
        return a.indices.count { abs(a[it] - b[it]) > CELL_DELTA } >= MIN_CELLS
    }

    /** At least the [PAGE_SHARE] grid has changed: an entire page (or the whole screen is moving), not a local change like the avatar GIF, cursor, or progress circle. */
    fun pageChanged(a: IntArray?, b: IntArray?): Boolean {
        if (a == null || b == null || a.size != b.size) return false
        return a.indices.count { abs(a[it] - b[it]) > CELL_DELTA } >= a.size * PAGE_SHARE
    }

    /** At least 99.5% of the evenly sampled points have each channel ≤ [BLACK_LEVEL] to be considered completely black. */
    fun isBlack(width: Int, height: Int, pixel: (Int, Int) -> Int): Boolean {
        if (width <= 1 || height <= 1) return false
        var dark = 0
        val total = BLACK_SAMPLES * BLACK_SAMPLES
        for (gy in 0 until BLACK_SAMPLES) for (gx in 0 until BLACK_SAMPLES) {
            val p = pixel(gx * (width - 1) / (BLACK_SAMPLES - 1), gy * (height - 1) / (BLACK_SAMPLES - 1))
            if ((p shr 16 and 0xff) <= BLACK_LEVEL && (p shr 8 and 0xff) <= BLACK_LEVEL && (p and 0xff) <= BLACK_LEVEL) dark++
        }
        return dark * 1000 >= total * 995
    }

    /** Take 5×5 brightness points from a small piece centered on (x, y) with edge length equal to 1/20 of the short side of the image. */
    fun spot(width: Int, height: Int, pixel: (Int, Int) -> Int, x: Int, y: Int): IntArray {
        val half = maxOf(2, minOf(width, height) / 20 / 2)
        val out = IntArray(SPOT_SAMPLES * SPOT_SAMPLES)
        for (sy in 0 until SPOT_SAMPLES) for (sx in 0 until SPOT_SAMPLES) {
            val px = (x - half + sx * half * 2 / (SPOT_SAMPLES - 1)).coerceIn(0, width - 1)
            val py = (y - half + sy * half * 2 / (SPOT_SAMPLES - 1)).coerceIn(0, height - 1)
            out[sy * SPOT_SAMPLES + sx] = luma(pixel(px, py))
        }
        return out
    }

    /** At least [SPOT_MIN_POINTS] points in this small area show a noticeable change in brightness before it can be considered a change. */
    fun spotDiffers(a: IntArray?, b: IntArray?): Boolean {
        if (a == null || b == null || a.size != b.size) return false
        return a.indices.count { abs(a[it] - b[it]) > CELL_DELTA } >= SPOT_MIN_POINTS
    }

    /** The two samples taken after the action are different from before, and the two times are the same: the changes remain, not the cursor flashing. */
    fun spotSettled(before: IntArray?, first: IntArray?, second: IntArray?): Boolean =
        spotDiffers(before, first) && spotDiffers(before, second) && !spotDiffers(first, second)

    private fun luma(p: Int) = ((p shr 16 and 0xff) * 3 + (p shr 8 and 0xff) * 6 + (p and 0xff)) / 10
}
