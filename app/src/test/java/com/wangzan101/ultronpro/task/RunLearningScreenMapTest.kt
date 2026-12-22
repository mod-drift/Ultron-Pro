package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.learn.replay.Anchors
import com.wangzan101.ultronpro.core.screen.map.ScreenGraph
import com.wangzan101.ultronpro.core.screen.map.ScreenMapStore
import com.wangzan101.ultronpro.settings.MemorySwitches
import com.wangzan101.ultronpro.core.assembly.knownTools
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The screen image warehouse in the memory can be configured to save and throw errors. */
private class MemStore(private val graphs: MutableMap<String, ScreenGraph> = mutableMapOf()) : ScreenMapStore {
    var failSave = false
    override fun load(app: String) = graphs[app]
    override fun save(app: String, graph: ScreenGraph) {
        if (failSave) throw RuntimeException("write failed")
        graphs[app] = graph
    }
    override fun apps() = graphs.keys.toList()
}

class RunLearningScreenMapTest {
    private val catalog = GuideCatalog.loadBundled()

    private fun tapEvent(before: List<String>, after: List<String>, pkg: String = "p.a") = RunEvent.ActionTarget(
        atMs = 0, step = 1, tool = "tap", argsJson = "{}", target = null,
        before = Anchors(pkg, before), after = Anchors(pkg, after), effective = true,
    )

    private fun aftermath(events: () -> List<RunEvent>) = RunAftermath(
        "conv-1", "run-1", "Takeout", TaskState.Succeeded("ok"), emptyList(), emptyList(), listOf("x"), emptySet(), knownTools(),
        events = events,
    )

    private fun learn(store: ScreenMapStore, events: List<RunEvent>) = runBlocking {
        RunLearning(MemorySwitches(), null, MapSkills(), catalog, null, null, { "id" }, screenMaps = store)
            .learn(aftermath({ events }))
    }

    @Test fun growsGraphFromRunEvents() {
        val store = MemStore()
        learn(store, listOf(tapEvent(listOf("Home Page"), listOf("Settings"))))
        val g = store.load("p.a")!!
        assertEquals(2, g.nodes.size)
        // I can identify the bone-demon anchors on two screens
        assertNotNull(g.nodes.values.firstOrNull { it.anchors.containsKey("Home Page") })
        assertNotNull(g.nodes.values.firstOrNull { it.anchors.containsKey("Settings") })
    }

    @Test fun emptyEventsNoGraphNoThrow() {
        val store = MemStore()
        learn(store, emptyList())
        assertNull(store.load("p.a"))
    }

    @Test fun writeFailureDoesNotThrow() {
        val store = MemStore().apply { failSave = true }
        // Do not throw, end as usual (learn returns notes)
        val notes = learn(store, listOf(tapEvent(listOf("Home Page"), listOf("Settings"))))
        assertEquals("run-1", notes.runId)
    }
}
