package com.wangzan101.ultronpro.core.screen.map

/**
 * Render screen images into compact map text for models to see (design D8). The screen does not have a semantic name (D3), and the name is self-describing using the skeleton anchor point;
 * If the picture is too long, only the screenshot list will be taken, and the element list will not be squeezed out.
 */
object ScreenMapRender {
    /** Which screen are you on now? If you don’t recognize it, return an empty string. */
    fun renderPosition(graph: ScreenGraph, currentId: String?): String {
        val node = currentId?.let { graph.nodes[it] } ?: return ""
        return "You're on the ${label(node)} screen now"
    }

    /**
     * The screen image given to the model when entering an App: only if there is a picture, not if the screen cannot be read ([skeletonTexts] is null);
     * And I can't recognize the screen only by showing you where you are and how you go from here.
     */
    fun renderMapFor(graph: ScreenGraph?, skeletonTexts: Set<String>?): String? {
        if (graph == null || graph.nodes.isEmpty()) return null
        if (skeletonTexts == null) return null
        val currentId = ScreenRecognizer.identify(skeletonTexts, graph.nodes())?.id
        return renderMap(graph, currentId)
    }

    /**
     * Screen list + path from current screen. Super [maxScreens] screenshot list, super [maxChars] screenshot entire section.
     * Figure empty returns an empty string.
     */
    fun renderMap(graph: ScreenGraph, currentId: String?, maxScreens: Int = 12, maxChars: Int = 1200): String {
        if (graph.nodes.isEmpty()) return ""
        val lines = mutableListOf<String>()
        val all = graph.nodes.values.sortedBy { label(it) }
        lines.add("Screen (${all.size}):" + all.take(maxScreens).joinToString(" / ") { label(it) })
        val cur = currentId?.let { graph.nodes[it] }
        if (cur != null) {
            lines.add("Now on the ${label(cur)} screen")
            val outs = cur.transitions.values.filter { it.to != null && it.to != currentId }
            if (outs.isNotEmpty()) {
                lines.add("From this screen:")
                outs.forEach { t ->
                    val toLabel = t.to?.let { graph.nodes[it]?.let(::label) } ?: t.to.orEmpty()
                    val what = t.target ?: t.action
                    lines.add("  Point \"$what\"")
                }
            }
        }
        val out = lines.joinToString("\n")
        return if (out.length <= maxChars) out else out.take(maxChars)
    }

    private fun label(node: ScreenNode): String =
        node.anchors.keys.sorted().joinToString("、").ifEmpty { node.id.take(8) }
}
