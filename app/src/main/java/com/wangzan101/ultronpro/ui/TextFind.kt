package com.wangzan101.ultronpro.ui

/** The maximum number of searches within a page is this many, and only so many are marked when displayed: no matter how many, there is no way to view them one by one. */
internal const val FIND_LIMIT = 1000

/**
 * In-page search: Find every occurrence of [query] in [text], up to [limit], case-insensitively.
 * The returned positions are arranged in order of appearance, and the two immediately adjacent positions are not merged (for example, searching for "aa" in "aaaa" will result in two positions).
 * Do not search for empty words - otherwise, each word will be counted as a place, meaningless.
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
