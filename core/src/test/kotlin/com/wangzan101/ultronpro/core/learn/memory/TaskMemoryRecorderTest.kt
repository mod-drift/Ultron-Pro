package com.wangzan101.ultronpro.core.learn.memory

import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.run.record.RunEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskMemoryRecorderTest {
    private fun act(step: Int, kind: String, label: String, target: String? = null, outward: Boolean = false, atMs: Long = step * 100L) =
        RunEvent.Activity(atMs, step, kind, label, target = target, outward = outward)

    private fun read(step: Int, text: String, place: Place? = null) =
        RunEvent.Observed(step * 100L, step, text, kind = ObsKind.Read.wire, place = place)

    @Test fun skipsFragmentsThatNeverActed() {
        // One screen, no action: no memory
        val events: List<RunEvent> = listOf(read(1, "One Screen", Place.app("com.x")))
        assertNull(TaskMemoryRecorder.record("Look at that", events, 0L, "id"))
    }

    @Test fun recordsGoalConclusionAppsSitesAndSteps() {
        val events: List<RunEvent> = listOf(
            read(1, "Order Page", Place.app("com.taobao")),
            act(1, "observe", "list_elements", target = "com.taobao"),
            read(2, "The receipt address is complete", Place.site("example.com")),
            act(2, "click", "tap", target = "com.taobao", outward = true),
            RunEvent.OutcomeJudged(500L, "done", "Orders are in place"),
        )
        val m = TaskMemoryRecorder.record(
            "Place an order on Taobao", events, now = 9_000L, id = "r1",
            label = { "Tools: $it" }, appLabel = { "Application: $it" },
        )!!
        assertEquals("r1", m.id)
        assertEquals("I'm on the list for the treasure hunt", m.goal)
        assertEquals("Achieved: Orders placed", m.conclusion)
        assertEquals(listOf("com.taobao"), m.apps)
        assertEquals(listOf("example.com"), m.sites)
        assertEquals(9_000L, m.createdAt)
        assertEquals(2, m.steps.size)
        assertTrue(m.steps[0].label.contains("Tools: list_elements"))
        assertTrue(m.steps[0].label.contains("Application: com.taobao"))
        assertEquals("Order Page", m.steps[0].detail)
        assertEquals("The receipt address is complete", m.steps[1].detail)
    }

    @Test fun conclusionFallsBackToTaskEnded() {
        val events: List<RunEvent> = listOf(
            act(1, "click", "tap", target = "com.x"),
            RunEvent.TaskEnded(400L, "failed", "No button found"),
        )
        assertEquals("Failed: No button found", TaskMemoryRecorder.record("Try it", events, 0L, "id")!!.conclusion)
    }

    @Test fun sitesFromSitePrefixedTargetsAndObservedPlace() {
        val events: List<RunEvent> = listOf(
            act(1, "observe", "browse", target = "Website example.org"),
            read(1, "Page", Place.site("other.net")),
            act(2, "submit", "send", target = "Website example.org"),
        )
        val m = TaskMemoryRecorder.record("Check the website", events, 0L, "id")!!
        assertEquals(listOf("example.org", "other.net"), m.sites)
    }

    @Test fun goalAndConclusionAreClipped() {
        val longGoal = "Word".repeat(500)
        val events: List<RunEvent> = listOf(act(1, "click", "tap", target = "com.x"), RunEvent.OutcomeJudged(1L, "done", "Okay"))
        val m = TaskMemoryRecorder.record(longGoal, events, 0L, "id")!!
        assertTrue(m.goal.length <= 121) // 120 + ellipsis
    }
}
