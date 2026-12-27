package com.wangzan101.ultronpro.ui

/** Each page can only count as many places as you search, and when displayed, only that many are marked: no matter how many, you can't see them all. */
internal const val FIND_LIMIT = 1000

/**
 * In-page search: searches every location of [query] in [[text] case-insensitive, up to [[limit].
 * The return positions are arranged in chronological order; the two immediately adjacent locations do not merge (for example, finding "aa" in "aaaa" to get two locations).
 * Don't look for empty words—otherwise, every word is preceded by a single place, which is meaningless.
 */
internal fun findRanges(text: CharSequence, query: String, limit: Int = Int.MAX_VALUE): List<IntRange> {
    if (query.isEmpty() || limit <= 0) return emptyList()
    val found = ArrayList<IntRange>()
    var from = 0
    while (found.size < limit) {
        val at = text.indexOf(query, from, ignoreCase = true)
        if (at < 0) break
        found += at until at + query.length
        from = at + query.length
    }
    return found
}
