package com.wangzan101.ultronpro.core.screen.map

/**
 * Render the screen image as compact map text for the model (design D8). The screen has no semantic name (D3), so the name is described using the skeleton anchor point;
 * The image is very long, just screenshot the list, without squeezing out the element list.
 */
object ScreenMapRender {
    /** Which screen are you on now? Cannot recognize return empty thread. */
    fun renderPosition(graph: ScreenGraph, currentId: String?): String {
        val node = currentId?.let { graph.nodes[it] } ?: return ""
        return "You are now on the \"${label(node)}\" screen"
    }

    /**
     * Screen images given to models when entering an app: only provided if images exist; if the screen cannot be read ([skeletonTexts] is null), it is not given;
     * If you recognize the front screen, it will show "Where are you + How to get from here"; if you can't recognize it, it only shows a screen list.
     */
    fun renderMapFor(graph: ScreenGraph?, skeletonTexts: Set<String>?): String? {
        if (graph == null || graph.nodes.isEmpty()) return null
        if (skeletonTexts == null) return null
        val currentId = ScreenRecognizer.identify(skeletonTexts, graph.nodes())?.id
        return renderMap(graph, currentId)
    }

    /**
     * Screen list + Path from the current screen. Super [maxScreens] screenshot list, super [maxChars] full segments.
     * Empty image returns empty string.
     */
    fun renderMap(graph: ScreenGraph, currentId: String?, maxScreens: Int = 12, maxChars: Int = 1200): String {
        if (graph.nodes.isEmpty()) return ""
        val lines = mutableListOf<String>()
        val all = graph.nodes.values.sortedBy { label(it) }
        lines.add("Screen (${all.size}):" + all.take(maxScreens).joinToString(" / ") { label(it) })
        val cur = currentId?.let { graph.nodes[it] }
        if (cur != null) {
            lines.add("Currently on the \"${label(cur)}\" screen")
            val outs = cur.transitions.values.filter { it.to != null && it.to != currentId }
            if (outs.isNotEmpty()) {
                lines.add("From this screen, you can walk:")
                outs.forEach { t ->
                    val toLabel = t.to?.let { graph.nodes[it]?.let(::label) } ?: t.to.orEmpty()
                    val what = t.target ?: t.action
                    lines.add("  Point \"$what\" → $toLabel")
                }
            }
        }
        val out = lines.joinToString("\n")
        return if (out.length <= maxChars) out else out.take(maxChars)
    }

    private fun label(node: ScreenNode): String =
        node.anchors.keys.sorted().joinToString("、").ifEmpty { node.id.take(8) }
}
