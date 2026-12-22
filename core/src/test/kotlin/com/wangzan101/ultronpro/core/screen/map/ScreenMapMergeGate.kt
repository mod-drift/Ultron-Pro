package com.wangzan101.ultronpro.core.screen.map

import com.wangzan101.ultronpro.core.run.record.RunEvent

/**
 * merge gate self-test (design D7): Two levels that must be 0 are used for self-test/testing of `screen-map`, not for running indicators.
 * The aim of the project is to stop the "fault" (two different pages are treated as one or the screen is wrong) and the "discovery" direction is not set as a threshold (D9).
 */
object ScreenMapMergeGate {
    /**
     * Two screens marked with different semantic names but recognized as the same screen by [ScreenRecognizer.identify] → are suspected of being wrong.
     * Returns the pair of (identified screen id, who it was identified as); [labeled] will not be judged when the name is missing (empty/unlabeled) (this version of the screen does not have a name, so it is naturally empty).
     */
    fun wrongMerge(nodes: List<ScreenNode>, labeled: Map<String, String>): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (a in nodes) {
            val labelA = labeled[a.id] ?: continue
            val rec = ScreenRecognizer.identify(a.anchors.keys.toSet(), nodes) ?: continue
            if (rec.id == a.id) continue
            val labelB = labeled[rec.id] ?: continue
            if (labelA != labelB) out += a.id to rec.id
        }
        return out
    }

    /**
     * The screen in the event was recorded under the wrong App: the same screen signature appeared under two different non-empty package names (and both package names already had images).
     * The name of the package is not counted (D7 "permissive, just unremembered"). Returns the wrong screen signatures for App.
     */
    fun wrongOwner(events: List<RunEvent>, graphs: Map<String, ScreenGraph>): List<String> {
        val owners = mutableMapOf<String, MutableSet<String>>()
        for (e in events) {
            val at = e as? RunEvent.ActionTarget ?: continue
            if (at.incomplete) continue
            for (a in listOf(at.before, at.after)) {
                val pkg = a.packageName ?: continue
                if (pkg !in graphs) continue
                val sig = ScreenId.signature(a.texts)
                owners.getOrPut(sig) { mutableSetOf() }.add(pkg)
            }
        }
        return owners.filterValues { it.size > 1 }.keys.sorted()
    }
}
