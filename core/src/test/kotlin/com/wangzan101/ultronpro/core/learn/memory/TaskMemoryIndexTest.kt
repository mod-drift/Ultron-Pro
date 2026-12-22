package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.miniapp.PageValues
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskMemoryIndexTest {
    private fun task(
        id: String, goal: String = "Target $id", conclusion: String = "Conclusion $id",
        apps: List<String> = emptyList(), sites: List<String> = emptyList(), createdAt: Long = 0L,
        labels: List<String> = emptyList(),
    ) = TaskMemory(id, goal, conclusion, apps, sites, createdAt, labels.map { TaskMemoryStep(0L, it, "original $it") })

    @Test fun keywordMatchesGoalConclusionAndStepLabels() {
        val items = listOf(
            task("a", goal = "Get Mom some medicine"),
            task("b", conclusion = "I've bought my mom some medicine"),
            task("c", labels = listOf("Open the buyout app")),
            task("d", goal = "Hotel reservations"),
        )
        val idx = TaskMemoryIndex(items)
        assertEquals(listOf("a", "b", "c"), idx.search("Medicine", null, null, 10).map { it.id })
        assertEquals(listOf("d"), idx.search("Hotel", null, null, 10).map { it.id })
    }

    @Test fun appFilterMatchesPackage() {
        val items = listOf(task("a", apps = listOf("com.taobao")), task("b", apps = listOf("com.wechat")))
        assertEquals(listOf("a"), TaskMemoryIndex(items).search("", "com.taobao", null, 10).map { it.id })
        assertEquals(emptyList<String>(), TaskMemoryIndex(items).search("", "com.none", null, 10).map { it.id })
    }

    @Test fun sinceKeepsOnlyNewerAndSortedNewestFirst() {
        val items = listOf(
            task("old", createdAt = 1_000L),
            task("mid", createdAt = 2_000L),
            task("new", createdAt = 3_000L),
        )
        val idx = TaskMemoryIndex(items)
        assertEquals(listOf("new", "mid"), idx.search("", null, 2_000L, 10).map { it.id })
        assertEquals(listOf("new", "mid", "old"), idx.search("", null, null, 10).map { it.id })
        assertEquals(listOf("new"), idx.search("", null, null, 1).map { it.id })
    }

    @Test fun hitKeepsCompactFields() {
        val m = task("a", goal = "Objective", apps = listOf("com.x"), createdAt = 9L, labels = listOf("One", "Two"))
        val h = TaskMemoryIndex.hit(m)
        assertEquals("a", h.id)
        assertEquals(listOf("com.x"), h.apps)
        assertEquals(2, h.steps)
        assertEquals(9L, h.createdAt)
    }

    /** The target of the task memory is stored as it is (the mark of the page value is retained); when searching, according to the original word ratio, words that cross the boundary between the template and the page value can still be searched. */
    @Test fun keywordSpanningAPageValueStillMatches() {
        val stored = task("a", goal = "Check it out for me" + PageValues.mark("Milk") + "Price")
        assertEquals(listOf("a"), TaskMemoryIndex(listOf(stored)).search("The milk guy", null, null, 10).map { it.id })
        assertEquals("Check it out for me" + PageValues.mark("Milk") + "Price", TaskMemoryRecorder.record("Check it out for me" + PageValues.mark("Milk") + "Price", listOf(
            com.wangzan101.ultronpro.core.run.record.RunEvent.Activity(1L, 1, "click", "tap"),
            com.wangzan101.ultronpro.core.run.record.RunEvent.Activity(2L, 2, "click", "tap"),
        ), 0L, "x")?.goal)
    }
}
