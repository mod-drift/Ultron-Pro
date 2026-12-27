package com.wangzan101.ultronpro.core.screen.map

/** Screen recognition results: which screen [id] was identified, confidence [confidence], and which skeleton anchors [[matched] were hit. */
data class Recognition(val id: String, val confidence: Double, val matched: Set<String>)

/**
 * Screen recognition: pure function, zero model calls. Give the current screen's skeleton text set [texts] (reuse `RouteAnchors.texts` caliber,
 * Remove numbers, list content, input boxes, and user typing), and find the screen that looks most similar in [nodes].
 *
 * Sorting is based on a point folded by '(Overlap, Coverage, Rarity)': 'confidence = Coverage × Rarity Average'.
 * Coverage = | S ∩ anchors| / |anchors|； Rarity = Σ 1 / max(1, how many screens has this text appeared on?).
 * "Confirmation/Return" is everywhere; rarity lowers confidence below the threshold → If you don't know, return null, no guessing (design D2).
 */
object ScreenRecognizer {
    fun identify(texts: Set<String>, nodes: List<ScreenNode>, confidenceMin: Double = 0.5): Recognition? {
        if (nodes.isEmpty() || texts.isEmpty()) return null
        // How many screens of anchors has each skeleton text appeared in (document frequency)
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
            // If scores are the same, the one with the most overlapping numbers is chosen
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
