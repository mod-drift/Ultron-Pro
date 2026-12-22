package com.wangzan101.ultronpro.core.screen.map

import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.learn.replay.Anchors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenMapMergeGateTest {
    private fun at(beforePkg: String?, before: List<String>, afterPkg: String?, after: List<String>) = RunEvent.ActionTarget(
        atMs = 0, step = 1, tool = "tap", argsJson = "{}", target = null,
        before = Anchors(beforePkg, before), after = Anchors(afterPkg, after), effective = true,
    )

    private fun graph(app: String) = ScreenGraph(app, mapOf(
        "x" to ScreenNode(id = "x", app = app, anchors = mapOf("Word" to 1)),
    ))

    @Test fun wrongMergeDetectsSameStructureWithDifferentLabels() {
        val a = ScreenNode(id = "A", app = "x", anchors = mapOf("Home Page" to 1, "Settings" to 1))
        val b = ScreenNode(id = "B", app = "x", anchors = mapOf("Home Page" to 1, "Settings" to 1))
        val pairs = ScreenMapMergeGate.wrongMerge(listOf(a, b), mapOf("A" to "Ace", "B" to "B"))
        assertTrue(pairs.isNotEmpty())
        // B is recognized as A
        assertEquals("A", pairs.first().second)
    }

    @Test fun wrongMergeEmptyWhenLabelsMissing() {
        val a = ScreenNode(id = "A", app = "x", anchors = mapOf("Home Page" to 1, "Settings" to 1))
        val b = ScreenNode(id = "B", app = "x", anchors = mapOf("Home Page" to 1, "Settings" to 1))
        assertTrue(ScreenMapMergeGate.wrongMerge(listOf(a, b), emptyMap()).isEmpty())
    }

    @Test fun wrongMergeEmptyWhenScreensResolveToThemselves() {
        val a = ScreenNode(id = "A", app = "x", anchors = mapOf("Home Page" to 1))
        val b = ScreenNode(id = "B", app = "x", anchors = mapOf("Settings" to 1))
        assertTrue(ScreenMapMergeGate.wrongMerge(listOf(a, b), mapOf("A" to "Ace", "B" to "B")).isEmpty())
    }

    @Test fun wrongOwnerDetectsSameScreenUnderTwoApps() {
        val events = listOf(
            at("com.a", listOf("Home Page"), "com.a", listOf("Settings")),
            at("com.b", listOf("Home Page"), "com.b", listOf("Details")),
        )
        val graphs = mapOf("com.a" to graph("com.a"), "com.b" to graph("com.b"))
        assertEquals(listOf("Home Page"), ScreenMapMergeGate.wrongOwner(events, graphs))
    }

    @Test fun wrongOwnerEmptyWhenScreensWellOwned() {
        val events = listOf(
            at("com.a", listOf("Home Page"), "com.a", listOf("Settings")),
            at("com.b", listOf("Mine"), "com.b", listOf("Details")),
        )
        val graphs = mapOf("com.a" to graph("com.a"), "com.b" to graph("com.b"))
        assertTrue(ScreenMapMergeGate.wrongOwner(events, graphs).isEmpty())
    }

    @Test fun wrongOwnerAllowsNullPackageAndNoGraph() {
        // system/unknown (null package name) allowed; uncharted package name is not awarded
        val events = listOf(
            at(null, listOf("Home Page"), "com.a", listOf("Settings")),
            at("com.noGraph", listOf("Home Page"), "com.noGraph", listOf("Settings")),
        )
        val graphs = mapOf("com.a" to graph("com.a"))
        assertTrue(ScreenMapMergeGate.wrongOwner(events, graphs).isEmpty())
    }
}
