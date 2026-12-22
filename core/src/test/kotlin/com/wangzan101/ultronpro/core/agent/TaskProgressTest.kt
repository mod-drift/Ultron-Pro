package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.screen.observation.Observation
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskProgressTest {
    @Test fun progressBlockMergesQuantityAndBoundaryWithoutLeakingIntoNarration() {
        val first = CompletionPlanBlock.extract("""
            <task_progress>: ["criteria": ["36's all saved"], "metric": ["name": "Saved"], "done": "12", "total":36, "boundary": "12" , "complete":false}</task_progress>
            Keep Save
        """.trimIndent())
        assertEquals("Keep Save", first.text)
        assertTrue(first.errors.isEmpty())
        val plan = CompletionPlan().apply(first.updates.single())
        assertEquals(listOf("36 is saved"), plan.criteria)
        assertEquals(12, plan.metric?.done)
        assertEquals("Article 12", plan.metric?.boundary)
        assertFalse(plan.complete)

        val update = CompletionPlanBlock.extract("""<task_progress>: } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } } }""")
        val done = plan.apply(update.updates.single())
        assertEquals(36, done.metric?.done)
        assertEquals(36, done.metric?.total)
        assertEquals("Article 36", done.metric?.boundary)
        assertTrue(done.complete)
        assertEquals("Saved . 36/36 . 36", done.metric?.state()?.display)

        val event = RunEvent.decode(RunEvent.encode(done.event(7))) as RunEvent.Criteria
        assertEquals(RunEvent.Progress("Saved", 36, 36, "Article 36"), event.progress)
        assertTrue(event.complete)
    }

    @Test fun explicitCriteriaCompletionDoesNotRequireAMetric() {
        val parsed = CompletionPlanBlock.extract("""<task_progress>: ["K1KT" answer to target" ] complete: true}</task_progress> complete""")
        val plan = CompletionPlan().apply(parsed.updates.single())
        assertTrue(plan.complete)
        assertNull(plan.metric)
        assertEquals("Completed", parsed.text)
    }

    @Test fun invalidConfirmationsAndDuplicatesCannotAdvanceOrRefreshTheChecklist() {
        val events = mutableListOf<RunEvent>()
        val tracker = TaskProgressTracker({ 0L }, events::add)
        fun update(step: Int, json: String) = tracker.accept("<task_progress>$json</task_progress>", step)
        update(1, """{"criteria":["A","B"]}""")
        update(2, """{"confirmed":[{"id":1,"evidence":"observed A"}]}""")
        update(3, """{"confirmed":[{"id":3,"evidence":"out of range"}]}""")
        update(4, """{"confirmed":[{"id":2,"evidence":"  "}]}""")
        update(4, """{"criteria":["B","A"]}""")
        update(5, """{"confirmed":[{"id":1,"evidence":"A again"}]}""")
        assertEquals(3, events.filterIsInstance<RunEvent.State>().count { it.name == "task_progress_invalid" })
        assertEquals(2, events.filterIsInstance<RunEvent.Criteria>().size)
        assertEquals(GoalChecklist(listOf("A", "B"), setOf(1), true), tracker.state(5)?.goals)
        update(6, """{"confirmed":[{"id":2,"evidence":"observed B"}]}""")
        assertEquals(GoalChecklist(listOf("A", "B"), setOf(1, 2), false), tracker.state(10)?.goals)
        assertNull(tracker.pending(10))
        val saved = RunEvent.decode(RunEvent.encode(events.last())) as RunEvent.Criteria
        assertEquals(setOf(1, 2), saved.confirmedIds)
    }

    @Test fun subquantityForSingleGoalDoesNotFinishTheTask() {
        val tracker = TaskProgressTracker({ 0L }) {}
        tracker.accept("""<task_progress>: ["criteria": ["K1KT"], "metric": "name": "name": "Lictioned", "scope": "part", "done":4, "total":5"""", 1)
        tracker.accept("""<task_progress>{"metric":{"done":5}}</task_progress>""", 2)
        assertFalse(tracker.plan.complete)
        tracker.accept("""<task_progress> summed up: ["id":1, "evidence": "Three points have been given a knot"]""", 3)
        assertTrue(tracker.plan.complete)
    }

    @Test fun malformedProgressIsRemovedAndReportedWithoutBreakingTheReply() {
        val parsed = CompletionPlanBlock.extract("""<task_progress> continues""")
        assertEquals("Go on", parsed.text)
        assertTrue(parsed.updates.isEmpty())
        assertTrue(parsed.errors.isNotEmpty())
        assertFalse(CompletionPlan().complete)
    }

    @Test fun incompleteProgressIsHiddenFromStreamingAndReportedAtTheEnd() {
        assertEquals("Save", CompletionPlanBlock.visible("Save<task_pro"))
        assertEquals("Save", CompletionPlanBlock.visible("Save <task_progress>{\"done\":"))
        assertEquals("Back and forth", CompletionPlanBlock.visible("Former <task_progress>{\"doneK3KT:1}</task_progress> Back"))
        val parsed = CompletionPlanBlock.extract("Continue with <task_progress>{\"done\":")
        assertEquals("Go on", parsed.text)
        assertTrue(parsed.errors.any { "unclosed" in it })
    }

    @Test fun onlyRealNewDataResetsTheStreak() {
        val tracker = NewDataTracker()
        fun seen(text: String, verb: Verb = Verb.Observe) = tracker.after(verb, exec(text))
        assertFalse(seen("Article 1"))
        assertFalse(seen("Article 1"))
        assertEquals(1, tracker.stale)
        assertFalse(seen("Article 1", Verb.Tap)) // The call from non-collective is neither clear nor incremental
        assertEquals(1, tracker.stale)
        assertFalse(seen("Article 2", Verb.Scroll))
        assertEquals(0, tracker.stale)
        // Scrolling, slide without reading new content is not counted once: the list is loaded and the roll is moving in a normal long scroll
        repeat(NewDataTracker.LIMIT * 2) { assertFalse(seen("Article 2", Verb.Scroll)); assertFalse(seen("Article 2", Verb.Swipe)) }
        assertEquals(0, tracker.stale)
        repeat(NewDataTracker.LIMIT - 1) { assertFalse(seen("Article 2")) }
        assertTrue(seen("Article 2"))
        assertEquals(NewDataTracker.LIMIT, tracker.stale)
    }

    @Test fun overlappingScreensWithAnyNewContentAreProgress() {
        val tracker = NewDataTracker()
        assertFalse(tracker.after(Verb.Scroll, exec("New entry for old \n")))
        assertFalse(tracker.after(Verb.Scroll, exec("New entries 1\n")))
        assertEquals(0, tracker.stale)
    }

    @Test fun newResultsFromOtherToolsAlsoResetTheStreak() {
        val tracker = NewDataTracker()
        assertFalse(tracker.after(Verb.Observe, exec("Article 1")))
        assertFalse(tracker.after(Verb.Observe, exec("Article 1")))
        assertEquals(1, tracker.stale)
        // Command to run new results, sub-Agent, return new results: the task is still moving forward and cannot be counted as a continuous recovery duplicate
        assertFalse(tracker.after(Verb.RunCommand, exec("Test 1 pass")))
        assertEquals(0, tracker.stale)
        assertFalse(tracker.after(Verb.Observe, exec("Article 1")))
        assertEquals(1, tracker.stale)
        assertFalse(tracker.after(Verb.SpawnAgent, exec("Sub-check Agent: complete")))
        assertEquals(0, tracker.stale)
        // Repeated collection results are still cumulative
        repeat(NewDataTracker.LIMIT - 1) { assertFalse(tracker.after(Verb.Observe, exec("Article 1"))) }
        assertTrue(tracker.after(Verb.Observe, exec("Article 1")))
        assertEquals(NewDataTracker.LIMIT, tracker.stale)
    }

    @Test fun repeatedResultsFromOtherToolsDoNotResetTheStreak() {
        val tracker = NewDataTracker()
        assertFalse(tracker.after(Verb.RunCommand, exec("Same output")))
        assertFalse(tracker.after(Verb.Observe, exec("Article 1")))
        assertFalse(tracker.after(Verb.Observe, exec("Article 1")))
        assertEquals(1, tracker.stale)
        // The same results as last time are not new: they are neither clear nor incremental
        assertFalse(tracker.after(Verb.RunCommand, exec("Same output")))
        assertEquals(1, tracker.stale)
        assertFalse(tracker.after(Verb.RunCommand, exec("Same output")))
        assertEquals(1, tracker.stale)
    }

    private fun exec(text: String) = ToolExecution(
        buildJsonObject { put("ok", true) },
        observations = listOf(Observation(ObsKind.Read, text, place = Place.app("example.app"))),
    )
}
