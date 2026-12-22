package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.tool.ToolExecution
import com.wangzan101.ultronpro.core.tool.Verb
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.wangzan101.ultronpro.core.testing.answerReply
import com.wangzan101.ultronpro.core.tool.FakeScreen
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class TaskStagesTest {
    private val coffee = "I've asked my friends to go to heaven for coffee, to search Gold for a detailed address, to open up the popular comment, to find the coffee shop in the nearby 1 km, to find the most popular place to write down the name of the store, and to take a summary of the first five notes in the little red book, and to see which coffee you recommend."
    private val amap = "com.autonavi.minimap"
    private val dianping = "com.dianping.v1"
    private val xhs = "com.xingin.xhs"
    // Ordinary words in the coffee request can also be launcher app names.
    private val installed = listOf(amap to "The Gaudd Map", dianping to "Public comment", xhs to "Little Red Book",
        "example.search" to "search", "example.notes" to "notes")
    private fun stages(words: String) = TaskStages().apply { prepare(words, emptyList(), emptyList()) }

    @Test fun coffeeFollowsTaskToolsWithoutAnyProgressReports() = runTest {
        var pkg = "android"
        val screen = object : ScreenPort by FakeScreen() {
            override suspend fun openApp(packageName: String, cold: Boolean): ActionResult {
                pkg = packageName
                return ActionResult.Ok()
            }
            override suspend fun snapshot() = ScreenSnapshot("page", pkg, emptyList(), 1080, 2400)
            override suspend fun peek() = snapshot()
        }
        fun launch(p: String) = ModelReply(listOf(Part.ToolCall(p, "phone_launch_app", """{"package":"$p"}""")), StopReason.ToolUse, null)
        val model = FakeModel(launch(amap), launch(dianping), launch(xhs), answerReply("End of query"))
        val seen = mutableListOf<String>()
        lateinit var tracker: TaskStages
        tracker = TaskStages { seen += tracker.current!!.compact }
        val end = AgentLoop(model, toolDispatcher(screen), "base", stages = tracker, reviewFinalAnswer = false,
            installedApps = { installed }, knowledge = KnowledgeStore(KnowledgeStore.loadBundled())).run(coffee)
        assertTrue(end.toString(), end is TaskState.Succeeded)
        assertEquals(listOf("1/3 Gold", "2/3 point evaluation", "3/3 Small Red Book"), seen)
        assertEquals(4, model.requests.size)
    }

    @Test fun incidentalAppNamesAreNotNavigationButGenuinelyNamedNotesStillCount() {
        fun first(words: String, apps: List<Pair<String, String>> = installed): String? =
            TaskStages().apply { prepare(words, apps, emptyList()) }.current?.compact
        assertEquals("1/3 Gold", first(coffee))
        assertEquals("1/3 Gold", first(coffee, installed.filter { it.second != "Notes" }))
        assertEquals("1/3 Gold", first(coffee, installed.filter { it.second != "Search" }))
        assertEquals("1/2 Notes", first("Open the notes and outline, and check the books"))
        assertEquals("1/3 Gold", first("Gold, a comment, a little book"))
        assertNull(first("Goethe or the popular press store, then go to Little Red Book"))
        assertNull(first("Look at the difference between Goth, the public opinion and the little red book"))
        assertNull(first("Compare the differences between Goth, the public opinion, the little red book"))
    }

    @Test fun fallbackCanAdvanceAcrossKnownAppsEvenWhenTheModelNeverReportsAStage() = runTest {
        val tracker = stages("Find out where the coffee shop is for me to meet")
        val model = FakeModel(answerReply("""[
            "goal": "Acknowledge address", "label": "Acquire address", "app": "Golde map" ,
            "goal": "Café Chosen", "label": "Copted Shop", "app": "People Point" ,
            "goal": "Look at the notes," "label": "The strategy", "app": "The little red book" ,
            ♪ "goal": "Corporate the recommendations", "label": "Call together," "app": "Little Red Book" ♪"""))
        tracker.planIfNeeded("Find out where the coffee shop is for me to meet", model)
        fun observe(pkg: String, ok: Boolean = true) = tracker.action(Verb.Observe, buildJsonObject {},
            ToolExecution(buildJsonObject { put("ok", ok) }, place = Place.app(pkg)))
        assertEquals("1/4 Address", tracker.current?.compact)
        observe(amap)
        observe(xhs)
        observe(dianping, ok = false)
        assertEquals("1/4 Address", tracker.current?.compact)
        observe(dianping)
        assertEquals("2/4 Chosen Shop", tracker.current?.compact)
        observe(amap)
        observe(xhs)
        repeat(3) { observe(xhs) }
        assertEquals("3/4 strategy", tracker.current?.compact)
        tracker.reported(4)
        assertEquals("4/4 Summary", tracker.current?.compact)
    }

    @Test fun onlyTaskOwnedEvidenceOfNextAppCanAdvanceAnExplicitPlan() {
        val tracker = stages(coffee)
        fun launch(p: String, failed: Boolean = false) = tracker.action(Verb.LaunchApp,
            buildJsonObject { put("package", p) }, ToolExecution(buildJsonObject { put("ok", !failed) }))
        fun observe(place: Place) = tracker.action(Verb.Observe, buildJsonObject {},
            ToolExecution(buildJsonObject { put("ok", true) }, place = place))
        launch(xhs)
        launch(dianping, failed = true)
        launch("android")
        tracker.reported(2)
        observe(Place.site(dianping))
        assertEquals(1, tracker.current!!.number)
        observe(Place.app(dianping))
        launch(amap)
        assertEquals("2/3 point evaluation", tracker.current!!.compact)
        launch(xhs)
        assertEquals("3/3 Small Red Book", tracker.current!!.compact)
        assertEquals("1/3 Gold", stages(coffee).current!!.compact)
    }

    @Test fun usesNamedOrderAliasesAndTheLocalRailwayAction() {
        assertEquals("1/3 ticketing", stages("Check the tickets at the 12306, then take a tour of the hotel, and finally find a plan for Little Red").current?.compact)
        assertEquals("1/2 refund", stages("I'll return the tickets with 12306 and book the hotel with me").current?.compact)
        assertEquals("1/2", stages("12306 Zip").current?.compact)
        assertEquals("Railways 12306", stages("12306 Zip").current?.detail)
        assertEquals("1/2 transport", stages("Transport 12306").current?.compact)
        assertEquals("1/3 Gold", stages("Check the cafes in order of Gautt, popular opinion, little red book").current?.compact)
        assertEquals("1/3 ticketing", stages("12306 ticketing, taking the hotel, the little red book to find a plan").current?.compact)
        assertEquals("1/2 Query", stages("12306, check the refund rules, take the hotel with you").current?.compact)
        assertNull(stages("Which one of the best books is Goth, the public opinion, the red book?").current)
        assertNull(stages("We can use a traveler or a little red book to check the plan").current)
        assertNull(stages("Before opening up the trip, go to Little Red and find a plan").current)
        assertNull(stages("Look at the difference between the journey and the little Red book").current)
        val tracker = TaskStages()
        tracker.prepare("Write an outline with a light note, open the calendar date", listOf("example.notes" to "Light notes", "example.cal" to "Calendar"), emptyList())
        assertEquals("1/2 light notes", tracker.current?.compact)
    }

    @Test fun ambiguousTaskUsesOneToolFreePlanAndCanChangeOutcomeWithinOneApp() = runTest {
        fun wait(step: Int, say: String) = ModelReply(listOf(Part.Text(say), Part.ToolCall("c$step", "wait", """{"seconds":0.1}""")), StopReason.ToolUse, null)
        val model = FakeModel(wait(1, "Start"), answerReply("""["label": "Category", "goal": "Craise the rest of the train", "label": "Calculation", "goal": "Calculating the fare"]"""),
            wait(2, """<task_progress>: 2}</task_progress> is starting to compete"""), answerReply("Other Organiser"))
        val seen = mutableListOf<String>()
        lateinit var tracker: TaskStages
        tracker = TaskStages { seen += tracker.current!!.compact }
        val end = AgentLoop(model, toolDispatcher(FakeScreen()), "base", stages = tracker, reviewFinalAnswer = false).run("Help me arrange a weekend trip")
        assertTrue(end.toString(), end is TaskState.Succeeded)
        assertEquals(listOf("1/2 ticketing", "2/2 for price"), seen)
        assertEquals(emptyList<String>(), model.offeredTools[1])
        assertTrue(model.requests[2].last().parts.filterIsInstance<Part.Text>().any { "Comparison of fare" in it.text })
        assertTrue(CompletionPlanBlock.extract("""<task_progress>{"stage":2}</task_progress>""").updates.isEmpty())
    }

    @Test fun missingOrMalformedPlansNeverInventTotalsAndUnknownLabelsStayOffChip() = runTest {
        for (raw in listOf("bad", "[]", """["label": "Category" ]""")) {
            val tracker = stages("Check it out")
            val model = FakeModel(answerReply(raw))
            repeat(2) { tracker.planIfNeeded("Check it out", model) }
            assertNull(tracker.current)
            assertEquals(1, model.requests.size)
        }
        val tracker = stages("Check it out")
        tracker.planIfNeeded("Check it out", FakeModel(answerReply("""["goal": "First paragraph", "label": "Mr. Chang" ]""")))
        assertEquals("1/2", tracker.current!!.compact)
        for (n in listOf(0, 3, 1)) tracker.reported(n)
        assertEquals(1, tracker.current!!.number)
        tracker.reported(2)
        tracker.reported(1)
        assertEquals(2, tracker.current!!.number)
    }
}
