package com.wangzan101.ultronpro.core.model

/**
 * Cut up to [max] by UTF-16 cells, without splitting a character in half: emoji and other supplementary characters are a pair of proxies occupying two cells, and if the tangent point falls in the middle, step back one space—
 * Half of the proxy sends requests and encodes UTF-8 before placing the order as `3F`, and both the model and user see question marks. If you cancel, it will not be left empty ([max] means 1, starting with emoji).
 */
fun String.takeWhole(max: Int): String = substring(0, wholeEnd(0, max))

/** Starting from [from] and up to [max] units (exclusive); When the tangent point falls between a pair of proxies, it retreats one space (see [takeWhole]). */
fun String.wholeEnd(from: Int, max: Int): Int {
    val end = from + max.coerceIn(0, (length - from).coerceAtLeast(0))
    return if (end - 1 > from && end < length && this[end - 1].isHighSurrogate() && this[end].isLowSurrogate()) end - 1 else end
}

/** At the end, up to [max] UTF-16 cells are taken, starting from the middle of a pair of proxies and moving forward one cell (symmetric to [[[1]]). */
fun String.takeLastWhole(max: Int): String {
    val start = length - max.coerceIn(0, length)
    val whole = if (start in 1 until length && this[start].isLowSurrogate() && this[start - 1].isHighSurrogate()) start + 1 else start
    return substring(whole)
}
