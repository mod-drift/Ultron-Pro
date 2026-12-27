package com.wangzan101.ultronpro.core.screen.map

/**
 * Finishing long image: Combine the screen/edge segments (products of [[ScreenMapBuilder.apply] generated during this run) into the saved image by screen ID.
 * Each app reads old images → [ScreenGraph.mergedWith] merges → writes back; Read/write failures are thrown upward, guarded by the caller (design D4: failure does not affect the task).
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
