package com.wangzan101.ultronpro.core.screen.map

/** Screen recognition results: which screen was recognized [id], confidence [confidence], and which skeleton anchor points were hit [matched]. */
data class Recognition(val id: String, val confidence: Double, val matched: Set<String>)

/**
 * Screen recognition: pure function, zero model call. Give the skeleton text collection [texts] of the current screen (reusing the caliber of `RouteAnchors.texts`,
 * Go to numbers, list content, input boxes, and words typed by the user), and find the most similar screen in [nodes].
 *
 * Sort by `(Multiple, Coverage, Rareness)` One point to be broken:`confidence = Coverage × Rareness average`。
 * Coverage = |S ∩ anchors| / |anchors|; Rarity = Σ 1/max (1, how many screens this text has appeared on).
 * "Sure that / returns" is everywhere, and the rareness of confidence is pressed below the threshold.
 */
object ScreenRecognizer {
    fun identify(texts: Set<String>, nodes: List<ScreenNode>, confidenceMin: Double = 0.5): Recognition? {
        if (nodes.isEmpty() || texts.isEmpty()) return null
        // Each skeleton text appears in anchors on how many screens (document frequency)
        val df = nodes.flatMap { it.anchors.keys }.groupingBy { it }.eachCount()

        var best: ScreenNode? = null
        var bestScore = -1.0
        var bestMatched: Set<String> = emptySet()
        var bestOverlap = 0

        for (node in nodes) {
            if (node.anchors.isEmpty()) continue
            val matched = node.anchors.keys.filterTo(linkedSetOf()) { it in texts }
            if (matched.isEmpty()) continue
            val coverage = matched.size.toDouble() / node.anchors.size
            val rarityMean = matched.sumOf { 1.0 / maxOf(1, df[it] ?: 1) } / matched.size
            val score = coverage * rarityMean
            // More than equal points
            if (score > bestScore || (score == bestScore && matched.size > bestOverlap)) {
                best = node
                bestScore = score
                bestMatched = matched
                bestOverlap = matched.size
            }
        }

        val node = best ?: return null
        if (bestScore < confidenceMin) return null
        return Recognition(node.id, bestScore, bestMatched)
    }
}
