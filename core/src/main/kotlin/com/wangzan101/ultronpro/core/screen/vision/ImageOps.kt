package com.wangzan101.ultronpro.core.screen.vision

/**
 * Image processing interface: the input is the encoded image bytes (screenshots of PNG, etc.), and the output is the same encoded bytes.
 * The box coordinates [box] are [left, up, right, down], normalized to 0–999, and have the same diameter as the bounds of the screen reading element.
 */
interface ImageOps {
    fun size(img: ByteArray): Pair<Int, Int>

    /** 8×8 grayscale average hash; The smaller the distance between two frames, the more similar they are. */
    fun aHash(img: ByteArray): Long

    /** Compression before sending to the model: the long side must not exceed [maxSide]. */
    fun toJpeg(img: ByteArray, maxSide: Int = 1280, quality: Int = 80): ByteArray

    /** Draw a red box at [box] expansion [[expandPx]. */
    fun drawFrame(img: ByteArray, box: IntArray, expandPx: Int = 3, strokePx: Int = 4): ByteArray

    fun crop(img: ByteArray, box: IntArray): ByteArray

    fun scale(img: ByteArray, factor: Double): ByteArray

    /** Per-pixel ARGB, row priority. */
    fun pixels(img: ByteArray): IntArray

    /** Almost completely black: Protected pages are cropped like this. */
    fun isMostlyBlack(img: ByteArray): Boolean
}

fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
