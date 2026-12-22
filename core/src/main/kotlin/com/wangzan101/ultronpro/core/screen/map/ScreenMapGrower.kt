package com.wangzan101.ultronpro.core.screen.map

/**
 * Final long image: Merge the screen/edge fragment grown in this run (the product of [ScreenMapBuilder.apply]) into the saved image according to the screen id.
 * Each App reads the old graph → [ScreenGraph.mergedWith] merge → write back; if the read or write fails, it will be thrown upward and guarded by the caller (design D4: failure does not affect the task).
 */
object ScreenMapGrower {
    fun grow(store: ScreenMapStore, fragments: Map<String, ScreenGraph>) {
        for ((app, fragment) in fragments) {
            if (fragment.nodes.isEmpty()) continue
            val existing = store.load(app) ?: ScreenGraph(app, emptyMap())
            store.save(app, existing.mergedWith(fragment))
        }
    }
}
