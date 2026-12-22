package com.wangzan101.ultronpro.core.screen.map

import com.wangzan101.ultronpro.core.run.record.RunEvent

/**
 * Deterministically reconstruct screen shots from running records (design D4). The raw material is the before/after skeleton anchors of `RunEvent.ActionTarget`:
 * Every move ahead and back. visit / Build screens, move and add a side shift. = First signing of the skeleton anchor (in %2)`ScreenId.of(app, Signature)`），
 * Seeing the same signature again = the same screen (counting is accumulated, provisional→confirmed); different signatures = new screen (it is better to separate than to close).
 * The replay order is fixed → the same batch of events will be the same byte by byte when run twice.
 */
class ScreenMapBuilder {
    fun apply(runId: String, events: List<RunEvent>): Map<String, ScreenGraph> {
        val graphs = linkedMapOf<String, MutableMap<String, ScreenNode>>()
        for (e in events) {
            val at = e as? RunEvent.ActionTarget ?: continue
            if (at.incomplete) continue
            val beforeApp = at.before.packageName
            val afterApp = at.after.packageName
            val beforeNode = beforeApp?.let { visitOrCreate(graphs, it, at.before.texts) } ?: continue
            val afterNode = afterApp?.let { visitOrCreate(graphs, it, at.after.texts) } ?: continue

            val effect = when {
                beforeApp != afterApp -> TransitionEffect.LEFT_APP
                afterNode.id != beforeNode.id -> TransitionEffect.NAVIGATED
                at.effective -> TransitionEffect.STATE_CHANGED
                else -> TransitionEffect.NONE
            }
            val to = if (effect == TransitionEffect.LEFT_APP) null else afterNode.id
            val edge = Transition(action = at.tool, target = at.target?.name?.takeIf { it.isNotEmpty() }, effect = effect, to = to, count = 1)

            val nodes = graphs.getValue(beforeApp)
            val cur = nodes.getValue(beforeNode.id)
            val key = edge.key()
            val prev = cur.transitions[key]
            nodes[beforeNode.id] = cur.copy(transitions = cur.transitions + (key to (prev?.let { it.copy(count = it.count + 1) } ?: edge)))
        }
        return graphs.mapValues { (app, nodes) -> ScreenGraph(app, nodes.toMap()) }
    }

    private fun visitOrCreate(graphs: MutableMap<String, MutableMap<String, ScreenNode>>, app: String, texts: List<String>): ScreenNode {
        val nodes = graphs.getOrPut(app) { linkedMapOf() }
        val id = ScreenId.of(app, ScreenId.signature(texts))
        val existing = nodes[id]
        return if (existing != null) {
            val updated = existing.copy(
                anchors = increment(existing.anchors, texts),
                visits = existing.visits + 1,
                status = "confirmed",
            )
            nodes[id] = updated
            updated
        } else {
            val node = ScreenNode(id = id, app = app, anchors = texts.associateWith { 1 }, visits = 1, status = "provisional")
            nodes[id] = node
            node
        }
    }

    private fun increment(anchors: Map<String, Int>, texts: List<String>): Map<String, Int> {
        val m = anchors.toMutableMap()
        for (t in texts) m[t] = (m[t] ?: 0) + 1
        return m
    }
}
