package com.wangzan101.ultronpro.task.ui

import com.wangzan101.ultronpro.core.safety.guard.GuardCode
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.core.safety.guard.GuardVerdict
import com.wangzan101.ultronpro.core.safety.guard.Severity
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.learn.replay.Anchors
import com.wangzan101.ultronpro.core.learn.replay.Selector
import com.wangzan101.ultronpro.record.RunHandle
import com.wangzan101.ultronpro.record.RunRecordStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.wangzan101.ultronpro.core.assembly.knownTools
import com.wangzan101.ultronpro.core.tool.Verb
import com.wangzan101.ultronpro.ui.ToolLabels

class RunTimelineViewModelTest {
    @get:Rule val texts = ChineseTexts()

    @get:Rule val tmp = TemporaryFolder()

    private var clock = 1_760_000_000_000L
    private val store by lazy { RunRecordStore(tmp.root.resolve("files"), { null }, 30, { clock }) { it } }

    private fun run(goal: String, block: RunHandle.() -> Unit): String {
        val h = store.open(goal)
        h.block()
        h.close()
        return h.runId
    }

    private fun ready(runId: String) = RunTimelineViewModel(store, runId).load() as TimelineUi.Ready

    @Test fun recordedGoalsKeepTheirConfirmationsAfterTheTaskEnds() {
        val criteria = listOf("Confirm Address", "Confirm the name of the store", "Give a recommendation")
        val id = run("-Coffee") {
            event(RunEvent.Criteria(clock, criteria, emptyList(), confirmedIds = setOf(1)))
            event(RunEvent.Criteria(clock, criteria, emptyList(), complete = true, confirmedIds = setOf(1, 2, 3)))
            event(RunEvent.TaskEnded(clock, "succeeded", "Recommended latte"))
        }
        assertEquals(criteria, ready(id).header.criteria)
        assertEquals(setOf(1, 2, 3), ready(id).header.confirmedIds)
        val old = run("Old Task") { event(RunEvent.Criteria(clock, criteria, emptyList())) }
        assertNull(ready(old).header.confirmedIds)
    }

    /** The mission is still running and counting as "ongoing" when the event is not over: the page is reread every second and stops running. */
    @Test fun anUnfinishedRunOfALiveTaskReadsAsRunning() {
        val h = store.open("Open Settings")
        store.append(h.runId, RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 500, 10, 0, 900, repliedAtMs = clock + 1_000))
        val live = RunTimelineViewModel(store, h.runId, alive = { it == h.runId }).load() as TimelineUi.Ready
        assertTrue("It's not over. It's running", live.header.running)
        store.append(h.runId, RunEvent.TaskEnded(clock + 2_000, "succeeded", "Okay"))
        val done = RunTimelineViewModel(store, h.runId, alive = { it == h.runId }).load() as TimelineUi.Ready
        assertFalse("Do not read again after completion", done.header.running)
    }

    /** The record is not ended and the task is no longer there (the process is killed and the record is not finished): it is considered to be over and does not keep rereading in seconds. */
    @Test fun anUnfinishedRunWhoseTaskIsGoneIsNotRunning() {
        val h = store.open("Open Settings")
        store.append(h.runId, RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 500, 10, 0, 900, repliedAtMs = clock + 1_000))
        val gone = RunTimelineViewModel(store, h.runId, alive = { false }).load() as TimelineUi.Ready
        assertFalse(gone.header.running)
        val other = RunTimelineViewModel(store, h.runId, alive = { it == "another-run" }).load() as TimelineUi.Ready
        assertFalse("I'm not running this time on another mission", other.header.running)
    }

    @Test fun usedMemoryAppearsInProcessHeader() {
        val id = run("Summary") { event(RunEvent.MemoryUsed(clock, listOf("m1", "m2"))) }
        val ui = RunTimelineViewModel(store, id, resolveMemory = { ids -> ids.map { "Memory $it" } }).load() as TimelineUi.Ready
        assertEquals(listOf("Memory m1", "Memory m2"), ui.header.usedMemory)
    }

    @Test fun headerCarriesRunMetrics() {
        val id = run("Check the weather") {
            event(RunEvent.TaskStarted(clock, "Check the weather", "m1"))
            event(RunEvent.ModelReply(clock + 3_000, 1, "", null, null, 1_000, 100, 0, 2_500, repliedAtMs = clock + 3_000))
            event(RunEvent.TaskEnded(clock + 4_000, "succeeded", "Clear"))
        }
        val m = ready(id).header.metrics!!
        assertEquals(id, m.runId)
        assertEquals(4_000L, m.totalMs)
        assertEquals(3_000L, m.firstFeedbackMs)
        assertEquals(1, m.modelCalls)
    }

    @Test fun headerCarriesTheStepLimit() {
        val limited = run("Check the weather") {
            event(RunEvent.TaskStarted(clock, "Check the weather", "m1", stepLimit = 60))
            event(RunEvent.TaskEnded(clock + 1_000, "succeeded", "Clear"))
        }
        assertEquals(60, ready(limited).header.stepLimit)
        val unlimited = run("- Let's see how much electricity we got") {
            event(RunEvent.TaskStarted(clock, "- Let's see how much electricity we got", "m1"))
            event(RunEvent.TaskEnded(clock + 1_000, "succeeded", "85%"))
        }
        assertNull(ready(unlimited).header.stepLimit)
    }

    @Test fun headerUsesAllMeteredCallsWhenAvailable() {
        val id = run("Check the weather") {
            event(RunEvent.TaskStarted(clock, "Check the weather", "m1"))
            event(RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 100, 20, 0, 900, repliedAtMs = clock + 1_000))
            event(RunEvent.ModelCalls(clock + 2_000, calls = 3, unreported = 0,
                inputTokens = 300, outputTokens = 80, cachedTokens = 40, httpCalls = 3, httpUnreported = 0))
            event(RunEvent.TaskEnded(clock + 3_000, "succeeded", "Clear"))
        }
        val header = ready(id).header
        assertEquals("Total main cycle and bypass call; cache input not added once", 380L, header.tokensUsed)

        val legacy = run("Old record") {
            event(RunEvent.TaskStarted(clock, "Old record", "m1", tokenBudget = 100_000))
            event(RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 100, 20, 0, 900, repliedAtMs = clock + 1_000))
            event(RunEvent.TaskEnded(clock + 2_000, "succeeded", "Okay"))
        }
        assertEquals("No old record of total events returned to main cycle Token", 120L, ready(legacy).header.tokensUsed)
        assertNull(ready(legacy).header.metrics!!.allInputTokens)
    }

    /** The final round after the number of steps is used up is recorded as the upper limit plus one step: it is not counted when showing how many steps have been used, and 4 / 3 will not appear. */
    @Test fun stepsUsedNeverExceedsTheLimit() {
        val id = run("Check the delivery") {
            event(RunEvent.TaskStarted(clock, "Check the delivery", "m1", stepLimit = 3))
            (1..4).forEach { step -> event(RunEvent.ModelReply(clock + step * 1_000L, step, "", null, null, 500, 10, 0, 900, repliedAtMs = clock + step * 1_000L)) }
            event(RunEvent.TaskEnded(clock + 5_000, "failed", "Achieving 3 step ceiling"))
        }
        assertEquals(3, ready(id).header.stepsUsed)
        val early = run("- Let's see how much electricity we got") {
            event(RunEvent.TaskStarted(clock, "- Let's see how much electricity we got", "m1", stepLimit = 30))
            event(RunEvent.ModelReply(clock + 1_000, 1, "", null, null, 500, 10, 0, 900, repliedAtMs = clock + 1_000))
            event(RunEvent.ModelReply(clock + 2_000, 2, "85%", null, null, 500, 10, 0, 900, repliedAtMs = clock + 2_000))
            event(RunEvent.TaskEnded(clock + 3_000, "succeeded", "85%"))
        }
        assertEquals(2, ready(early).header.stepsUsed)
    }

    @Test fun groupsEventsIntoSteps() {
        val long = "First".repeat(100)
        val id = run("- Let's see how much electricity we got") {
            event(RunEvent.TaskStarted(clock, "- Let's see how much electricity we got", "m1"))
            event(RunEvent.Criteria(clock, listOf("% of electricity seen"), emptyList()))
            event(RunEvent.ModelReply(clock, 1, long, "phone_launch_app", """{"package":"com.android.settings"}""", 10, 1, null))
            event(RunEvent.ToolResult(clock, 1, "phone_launch_app", """{"ok":true}""", true, null))
            event(RunEvent.ModelReply(clock, 2, "Look at that", "phone_observe", "{}", 10, 1, null))
            event(RunEvent.ToolResult(clock, 2, "phone_observe", """{"ok":true,"elements":[]}""", null, 1))
            media(1, byteArrayOf(1, 2, 3))
            event(RunEvent.Media(clock, 1, 2, "com.android.settings"))
            event(RunEvent.ModelReply(clock, 3, "", "phone_tap", """{"ref":"@e3"}""", 10, 1, null))
            event(RunEvent.ToolResult(clock, 3, "phone_tap", """{"ok":true}""", false, null))
            event(RunEvent.ModelReply(clock, 4, "", "phone_tap", """{"ref":"@e9"}""", 10, 1, null))
            event(RunEvent.ToolResult(clock, 4, "phone_tap", """{"ok":false,"error":"ref_expired","message":"x"}""", null, null))
            clock += 65_000
            event(RunEvent.TaskEnded(clock, "succeeded", "85%"))
        }
        val ui = ready(id)
        assertEquals(listOf(1, 2, 3, 4), ui.steps.map { it.step })
        val (launch, look, tap, stale) = ui.steps
        assertEquals(long, launch.said)
        assertEquals("Open App", launch.tool)
        assertEquals("com.android.settings", launch.detail)
        assertEquals("Entry into force", launch.result)
        assertEquals("Look at the screen", look.tool)
        assertEquals(1, look.screenshotId)
        assertTrue(store.screen(id, 1)!!.isFile)
        assertEquals("Nothing", tap.result)
        assertEquals("Error: The interface has changed, so look back on the screen", stale.result)
        assertNull(launch.screenshotId)

        val h = ui.header
        assertEquals("- Let's see how much electricity we got", h.goal)
        assertEquals(listOf("% of electricity seen"), h.criteria)
        assertEquals("It's done", h.outcome)
        assertEquals("1 minutes 5 seconds", h.duration)
        assertEquals(4, h.modelCalls)
        assertEquals("No verification", h.verdict)
    }

    /** The details of this step are cut to 80 by unit: when the cut point falls in the middle of the emoji, go back one space and do not end with half an agent. */
    @Test fun aStepDetailIsNotCutInsideAnEmoji() {
        val id = run("Send Message") {
            event(RunEvent.TaskStarted(clock, "Send Message", "m1"))
            event(RunEvent.ModelReply(clock, 1, "", "phone_type_text", """{"text":"${"Word".repeat(79)}🎉And..."}""", 10, 1, null))
            event(RunEvent.ToolResult(clock, 1, "phone_type_text", """{"ok":true}""", true, null))
            event(RunEvent.TaskEnded(clock, "succeeded", "Okay"))
        }
        assertEquals("Word".repeat(79) + "…", ready(id).steps.single().detail)
    }

    /** The description of the error in this step is cut to 240 units (without ellipses): when the cut point falls in the middle of the emoji, go back one space and do not end with half an agent. */
    @Test fun anErrorMessageIsNotCutInsideAnEmoji() {
        val message = "Word".repeat(239) + "And the twilight and the twilight"
        assertEquals("Error:" + "Word".repeat(239), RunTimelineViewModel.failureLabel("""{"ok":false,"error":"odd_code","message":"$message"}"""))
    }

    @Test fun rejectedLightReplyCountsAsCallButNotStep() {
        val id = run("- Let's see how much electricity we got") {
            event(RunEvent.ModelReply(clock, 1, "", "phone_observe", "{}", 10, 1, null, model = "light", role = "light_rejected"))
            event(RunEvent.ModelReply(clock, 1, "", "phone_tap", """{"ref":"@e3"}""", 10, 1, null, model = "main", role = "main"))
            event(RunEvent.ToolResult(clock, 1, "phone_tap", """{"ok":true}""", true, null))
            event(RunEvent.TaskEnded(clock, "succeeded", "85%"))
        }
        val ui = ready(id)
        assertEquals(2, ui.header.modelCalls)
        // The transferred observe does not move: this step shows the main model's tap
        assertEquals(ToolLabels(knownTools()).label("phone_tap"), ui.steps.single().tool)
    }

    @Test fun stepTimingIncludesModelRetryAndToolWithoutCountingBatchChildrenTwice() {
        val id = run("Continuous operation") {
            event(RunEvent.ModelReply(clock, 1, "", "phone_observe", "{}", null, null, null,
                latencyMs = 1_200, role = "light_rejected"))
            event(RunEvent.ModelReply(clock, 1, "", "do_steps", "{}", null, null, null,
                latencyMs = 2_300, retryWaitMs = 500))
            event(RunEvent.ToolResult(clock, 1, "phone_tap", """{"ok":true}""", true, null,
                durationMs = 700, source = "batch"))
            event(RunEvent.ToolResult(clock, 1, "phone_type_text", """{"ok":true}""", true, null,
                durationMs = 900, source = "batch"))
            event(RunEvent.ToolResult(clock, 1, "do_steps", """{"ok":true}""", true, null,
                durationMs = 2_000, source = "model"))
        }
        val timing = ready(id).steps.single().timing
        assertEquals(4_000L, timing.modelMs)
        assertEquals(2_000L, timing.toolMs)
        assertEquals(500L, timing.retryMs)
        assertEquals(6_000L, timing.totalMs)
        assertEquals("About 6.0 sec · Model 4.0 sec · Operation 2.0 sec · Retry 500 milliseconds",
            RunTimelineViewModel.timingLabel(timing))
    }

    @Test fun replayTimingAndLegacyMissingTimingAreLabeledHonestly() {
        val replay = run("Playback") {
            event(RunEvent.ToolResult(clock, 1, "phone_tap", """{"ok":true}""", true, null,
                durationMs = 850, source = "replay"))
        }
        assertEquals("Operation 850 milliseconds", RunTimelineViewModel.timingLabel(ready(replay).steps.single().timing))

        val legacy = run("Old record") {
            event(RunEvent.ModelReply(clock, 1, "", "phone_tap", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 1, "phone_tap", """{"ok":true}""", true, null))
        }
        assertEquals("Time-consuming unrecorded", RunTimelineViewModel.timingLabel(ready(legacy).steps.single().timing))
        assertNull(ready(legacy).steps.single().timing.totalMs)
    }

    @Test fun activitiesMergeReadsAndKeepActionsSeparate() {
        val id = run("Check Pages and Operations") {
            event(RunEvent.ModelReply(clock, 1, "", "do_steps", "{}", 10, 1, null))
            repeat(3) { i ->
                event(RunEvent.Activity(clock, 1, "observe", "web_read_page", "example.com", "completed", listOf(i + 1), callId = "r$i"))
            }
            event(RunEvent.Activity(clock, 1, "act", "web_tap", "example.com", "done", callId = "a1"))
            event(RunEvent.Activity(clock, 1, "act", "web_tap", "example.com", "no_effect", callId = "a2"))
        }
        val rows = ready(id).steps.single().activities
        assertEquals(3, rows.size)
        assertEquals(3, rows[0].count)
        assertEquals(listOf(1, 2, 3), rows[0].obsIds)
        assertEquals(listOf("act", "act"), rows.drop(1).map { it.kind })
    }

    /** Activities called by external MCP connectors are placed on a separate line, marked by the name of the connector configuration; ordinary reads are still merged. */
    @Test fun mcpCallShowsTheConnectorName() {
        val id = run("Check your notes") {
            event(RunEvent.ModelReply(clock, 1, "", "mcp_demo__search", "{}", 10, 1, null))
            event(RunEvent.Activity(clock, 1, "observe", "web_read_page", "example.com", "completed", listOf(1), callId = "r1"))
            event(RunEvent.Activity(clock, 1, "act", "mcp_demo__search", null, "completed", callId = "m1", mcpConnector = "Team notes"))
        }
        val rows = ready(id).steps.single().activities
        assertEquals(2, rows.size)
        assertEquals("observe", rows[0].kind)
        assertEquals("mcp", rows[1].kind)
        assertEquals("Called Team notes MCP", rows[1].label)
    }

    @Test fun showsVerifierAndGuardTags() {
        // As with AgentLoop, you can spell the results of your own serialization
        fun withGuard(vararg v: GuardVerdict) =
            JsonObject(mapOf("ok" to JsonPrimitive(true), "guard" to JsonArray(v.map { it.toJson() }))).toString()
        val warn = withGuard(GuardVerdict(GuardCode.NoProgress, Severity.Warn, buildJsonObject { put("same", 3) }))
        val stop = withGuard(GuardVerdict(GuardCode.TooManyFailures, Severity.Stop, buildJsonObject { put("code", "x"); put("n", 3) }))
        // I know the key in the same order
        val reordered = """{"ok":true,"guard":[{"evidence":{"a":1},"severity":"warn","code":"too_many_failures"},{"severity":"warn","code":"brand_new"}]}"""
        val id = run("Send Message") {
            event(RunEvent.ModelReply(clock, 1, "", "phone_scroll", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 1, "phone_scroll", warn, false, null))
            event(RunEvent.ModelReply(clock, 2, "", "phone_scroll", "{}", null, null, null))
            // Shortshots are no longer legal, JSON
            event(RunEvent.ToolResult(clock, 2, "phone_scroll", RunEvent.clip(stop + " ".repeat(RunEvent.MAX_FIELD)), false, null))
            event(RunEvent.ModelReply(clock, 4, "", "phone_tap", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 4, "phone_tap", reordered, null, null))
            event(RunEvent.ModelReply(clock, 5, "", "phone_tap", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 5, "phone_tap", """{"ok":false,"error":"some_new_code"}""", null, null))
            event(RunEvent.ModelReply(clock, 6, "", "memory_save", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 6, "memory_save", """{"ok":false,"error":"content_not_from_user","message":"m","recoverable":false,"counts_as_failure":false}""", null, null))
            event(RunEvent.ModelReply(clock, 7, "", "skill_save", "{}", null, null, null))
            event(RunEvent.ToolResult(clock, 7, "skill_save", """{"ok":false,"error":"sensitive","message":"m","recoverable":false}""", null, null))
            event(RunEvent.ModelReply(clock, 3, "Okay", "finish", """{"answer":"x"}""", null, null, null))
            event(RunEvent.Verifier(clock, "fail", "{}"))
            event(RunEvent.ToolResult(clock, 3, "finish", """{"ok":false,"error":"verification_failed"}""", null, null))
            event(RunEvent.TaskEnded(clock, "failed", "Stopped safely"))
        }
        val ui = ready(id)
        assertEquals(listOf(Tag("Guard alert: The picture has remained unchanged", TagTone.Warn)), ui.steps[0].tags)
        assertEquals(listOf(Tag("Guard stop: Operation failed consecutively", TagTone.Bad)), ui.steps[1].tags)
        assertEquals(listOf(Tag("Verification failed", TagTone.Bad)), ui.steps.single { it.step == 3 }.tags)
        val four = ui.steps.single { it.step == 4 }
        assertEquals(listOf(Tag("Guard alert: Operation failed consecutively", TagTone.Warn), Tag("Guard alert", TagTone.Warn)), four.tags)
        assertEquals("Wrong", ui.steps.single { it.step == 5 }.result)
        // The rule-based forfeitures do not include errors: without " error " (the interface has failed one step by prefix), the confiscation and the reason; the tool is named on the interface
        val declined = ui.steps.single { it.step == 6 }
        assertEquals("You didn't say it yourself. It wasn't written", declined.result)
        assertEquals("Writing Memory", declined.tool)
        // Same wrong code. It doesn't write down failure and fails
        assertEquals("Wrong", ui.steps.single { it.step == 7 }.result)
        assertFalse(ui.toString().contains("brand_new") || ui.toString().contains("some_new_code"))
        assertEquals("Verification failed", ui.header.verdict)
        assertEquals("Not completed", ui.header.outcome)
    }

    @Test fun missingRunShowsExpired() {
        assertEquals(TimelineUi.Expired, RunTimelineViewModel(store, "20250101-000000-abcdef").load())
        assertEquals(TimelineUi.Expired, RunTimelineViewModel(store, "../../etc").load())
        val id = run("x") { event(RunEvent.TaskEnded(clock, "cancelled", "")) }
        tmp.root.resolve("files/runs/$id").deleteRecursively()
        assertEquals(TimelineUi.Expired, RunTimelineViewModel(store, id).load())
    }

    @Test fun maskedFieldsStayMasked() {
        val key = "sk-" + "a".repeat(30)
        val id = run("Login $key") {
            val args = Redactor.args(Verb.TypeText, """{"ref":"@e2","text":"hunter2"}""", secretField = true)
            event(RunEvent.ModelReply(clock, 1, Redactor.text("I'm entering the password"), "phone_type_text", args, null, null, null))
            event(RunEvent.ToolResult(clock, 1, "phone_type_text", """{"ok":true,"secret":true}""", true, null))
        }
        val ui = ready(id)
        val all = ui.toString()
        assertFalse(all.contains("hunter2"))
        assertFalse(all.contains(key))
        assertEquals(Redactor.MASK, ui.steps.single().detail)
        assertTrue(ui.steps.single().said.contains(Redactor.MASK))
        assertTrue(ui.header.goal.contains(Redactor.MASK))
        assertEquals("It's not over", ui.header.outcome)
    }
    /** The name of the target is to be taken into the steps so that the timeline can say "Click . Join the shopping cart" instead of "Click @e40". */
    @Test fun tapStepsCarryTheElementName() {
        val id = run("Add") {
            event(
                RunEvent.ActionTarget(
                    clock, 1, "phone_tap", """{"ref":"@e40"}""",
                    Selector("ViewGroup", "Join the shopping cart", null, listOf(0, 0, 10, 10), 0),
                    Anchors("com.jingdong.app.mall", emptyList()),
                    Anchors("com.jingdong.app.mall", emptyList()),
                    true,
                ),
            )
        }
        val step = ready(id).steps.single()
        assertEquals("Join the shopping cart", step.targetName)
    }

    /** The wording of the title/action is determined by the pure function: the control name takes precedence, the package name uses the application name, and only the tool is used when the number is left. */
    @Test fun actionLabelPrefersNamesOverInternalRefs() {
        assertEquals("Click on the... join the shopping cart", RunTimelineViewModel.actionLabel("Click", "Join the shopping cart", "@e40"))
        assertEquals("Open App", RunTimelineViewModel.actionLabel("Open App", null, "com.jingdong.app.mall", "Kyodong!"))
        assertEquals("Click", RunTimelineViewModel.actionLabel("Click", null, "@e40"))
        assertEquals("Enter text. Pants", RunTimelineViewModel.actionLabel("Enter Text", null, "Pants"))
        assertEquals("", RunTimelineViewModel.actionLabel(null, null, null))
    }

}
