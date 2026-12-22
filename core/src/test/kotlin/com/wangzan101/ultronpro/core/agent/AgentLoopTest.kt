package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.TokenEstimate
import com.wangzan101.ultronpro.core.safety.guard.DIAGNOSTIC_VERBS
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.StreamingChatModel
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.model.Usage
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunInbox
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.model.usage.UsagePurpose
import com.wangzan101.ultronpro.core.model.usage.UsageSource
import com.wangzan101.ultronpro.core.model.usage.metered
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.tool.FakeScreen
import com.wangzan101.ultronpro.core.testing.ScriptedScreen
import com.wangzan101.ultronpro.core.testing.Screen
import com.wangzan101.ultronpro.core.testing.button
import com.wangzan101.ultronpro.core.testing.label
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.testing.verb
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

/** Reply by Script;Script entry is an anomaly to respond or to throw。 */
/** Default positioning accuracy when viewing the chart model is validated([groundingVerified]);Unverified cases are measured separately.。 */
class FakeModel(vararg script: Any, private val repeatLast: Boolean = false, contextTokens: Int = 128_000, groundingVerified: Boolean = true) : ChatModel {
    override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = contextTokens, reasoning = false, groundingVerified = groundingVerified)
    private val script = script.toMutableList()
    val requests = mutableListOf<List<Message>>()
    val offeredTools = mutableListOf<List<String>>()
    var system: String? = null

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
        this.system = system
        requests += messages
        offeredTools += tools.map { it.name }
        val next = if (repeatLast && script.size == 1) script[0] else script.removeAt(0)
        if (next is Throwable) throw next
        return next as ModelReply
    }
}

private var callSeq = 0
private fun call(name: String, args: String = "{}") = Part.ToolCall("call${++callSeq}", name, args)
private fun reply(vararg parts: Part) = ModelReply(parts.toList(), StopReason.ToolUse, null)
private fun tools(vararg calls: Part.ToolCall) = reply(*calls)
private const val DONE = "done"
private fun finish(answer: String = DONE) = com.wangzan101.ultronpro.core.testing.answerReply(answer)

private fun Message.results() = parts.filterIsInstance<Part.ToolResult>()
private fun Part.ToolResult.json() = Json.parseToJsonElement(content).jsonObject
private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
/** Try again without shaking:Waiting is the limit of retreat.,Virtual time is a foregone word.。 */
private val FIXED_RETRY = RetryPolicy(jitter = { 1.0 })

@OptIn(ExperimentalCoroutinesApi::class)
class AgentLoopTest {
    /** Just a phone.、The system alert after the cell phone set was activated.:The entrance to the groups.、The rules for giving it to the user.、Cell phone(I'm gonna take out the lines that didn't provide the tools.)。 */
    private fun phoneOpenedPrompt(base: String) = listOf(
        base, com.wangzan101.ultronpro.core.capability.PromptEnv(setOf("phone_launch_app", "phone_set_alarm", "phone_system_command"), false).gate(SystemPrompt.read("groups")), SystemPrompt.read("handover"),
        SystemPrompt.read("phone").lines().filterNot { "<!-- needs: phone_open_link -->" in it || "<!-- needs: phone_find_visually -->" in it }.joinToString("\n"),
    ).joinToString("\n\n")

    private fun loop(
        model: ChatModel, screen: FakeScreen = FakeScreen(), maxSteps: Int = 60, vision: Boolean = false, sink: RunSink = RunSink.NONE,
        gate: suspend (setWaiting: (TaskState?) -> Unit) -> Unit = {},
    ) = AgentLoop(model, toolDispatcher(screen, vision), "BASE", maxSteps, gate, sink = sink, retry = FIXED_RETRY)

    /** It's time to start the first round before you ask the model.,It's all in the name of the section.、Just once.。 */
    @Test fun openingTimingRecordedOnceBeforeFirstCall() = runTest {
        val events = mutableListOf<RunEvent>()
        AgentLoop(FakeModel(tools(call("phone_list_apps")), finish("Okay.")), toolDispatcher(FakeScreen()), "BASE",
            sink = object : RunSink { override fun event(e: RunEvent) { events += e } }).run("Look what you got.")
        val opening = events.filterIsInstance<RunEvent.State>().filter { it.name == AgentLoop.OPENING_STATE }
        assertEquals(1, opening.size)
        assertEquals(listOf("opening", "tools", "apps", "knowledge", "stages", "candidates", "context", "replay", "ask"),
            opening.single().detail.split(",").map { it.substringBefore("=") })
    }

    // I'll send you a mission to do it directly.:Do the first steps of the main model.,No more sentences.「Is that all you want to discuss?」
    @Test fun dispatchedTaskRunsTheFirstProposedTool() = runTest {
        val main = FakeModel(tools(call("phone_list_apps")), finish("Okay."))
        val events = mutableListOf<RunEvent>()
        val end = AgentLoop(main, toolDispatcher(FakeScreen()), "BASE",
            sink = object : RunSink { override fun event(e: RunEvent) { events += e } })
            .run("You can help me sync the content to the public domain and send it.，Right?？")
        assertTrue(end is TaskState.Succeeded)
        assertEquals(2, main.requests.size)
        assertTrue(events.any { it is RunEvent.ToolResult && it.tool == "phone_list_apps" })
    }

    // You're not gonna do it. handsOn:Just checking memory doesn't count.,I've got a phone.
    @Test fun handsOnOnlyAfterANonLookupTool() = runTest {
        val looked = AgentLoop(FakeModel(tools(call("memory_search", """{"query":"Out of the way."}""")), finish("I don't remember.")), toolDispatcher(FakeScreen()), "BASE")
        looked.run("I remember the takeout.")
        assertFalse(looked.handsOn)
        val acted = AgentLoop(FakeModel(tools(call("phone_list_apps")), finish("Okay.")), toolDispatcher(FakeScreen()), "BASE")
        acted.run("Look what you got.")
        assertTrue(acted.handsOn)
    }

    @Test fun phoneRunRequeriesAcrossScreensAndRecordsEachAction() = runTest {
        val screen = ScriptedScreen(listOf(
            Screen("com.example.app", listOf(button("@e1", "Talk to me."))),
            Screen("com.example.app", listOf(button("@e1", "Message"))),
            Screen("com.example.app", listOf(label("@e1", "Completed"))),
        ))
        var screenshots = 0
        val port = object : ScreenPort by screen {
            override suspend fun screenshotPng(): ByteArray? { screenshots++; return byteArrayOf(1) }
        }
        val events = mutableListOf<RunEvent>()
        val model = FakeModel(reply(call("phone_run", """{"commands":[{"op":"tap","targetText":"Talk to me."},{"op":"tap","targetText":"Message"}]}""")), finish())
        val end = AgentLoop(model, toolDispatcher(port, inlineScreen = true, recordFrames = true), "BASE", sink = object : RunSink {
            override fun event(e: RunEvent) { events += e }
        }).run("Can not open message")
        assertTrue(end is TaskState.Succeeded)
        assertEquals(2, model.requests.size)
        assertEquals(2, screen.calls.size)
        assertEquals(0, screenshots)
        assertEquals(2, events.filterIsInstance<RunEvent.ToolResult>().count { it.source == "script" && it.tool == "phone_tap" })
        assertEquals("true", model.requests[1].withoutRuntime().last().results().single().json().s("ok"))
    }

    @Test fun lightStepsOffAlwaysMain() = runTest {
        val main = FakeModel(tools(call("phone_observe")), tools(call("phone_observe")), tools(call("phone_observe")), finish())
        val light = FakeModel()
        val r = AgentLoop(main, toolDispatcher(FakeScreen()), "BASE", router = ModelRouter(main, light)).run("t")
        assertTrue(r is TaskState.Succeeded)
        assertEquals(0, light.requests.size)
        assertEquals(4, main.requests.size)
    }

    @Test fun inlineScreenPromptOnlyWhenFlagOn() = runTest {
        val off = FakeModel(reply(call("phone_observe")), finish())
        AgentLoop(off, toolDispatcher(FakeScreen()), SystemPrompt.identity()).run("t")
        assertEquals(phoneOpenedPrompt(SystemPrompt.identity()), off.system)
        assertTrue("You do not need to observe after every" !in off.system!!)
        // The cell phone unit was still in the room without a screen.,There's no action-based self-screen description.
        val collapsed = FakeModel(finish())
        AgentLoop(collapsed, toolDispatcher(FakeScreen(), inlineScreen = true), SystemPrompt.identity(), flags = SpeedFlags(inlineScreen = true)).run("t")
        assertTrue("You do not need to observe after every" !in collapsed.system!!)
        val on = FakeModel(reply(call("phone_observe")), finish())
        AgentLoop(on, toolDispatcher(FakeScreen(), inlineScreen = true), SystemPrompt.identity(),
            flags = SpeedFlags(inlineScreen = true)).run("t")
        assertTrue(on.system!!.startsWith(SystemPrompt.identity()))
        assertTrue("already includes the screen after the action\n  (`screen`: only elements that appeared, disappeared or changed" in on.system!!)
        assertTrue("You do not need to observe after every\n  action" in on.system!!)
    }

    @Test fun stuckGuardSeesInlineScreens() = runTest {
        // No, no. observe,More than one place.、The picture is still the same.:You can also recognize no progress on the screens of the action results.
        val m = FakeModel(*Array(8) { reply(call("phone_back")) }, finish())
        AgentLoop(m, toolDispatcher(FakeScreen(), inlineScreen = true), "BASE", flags = SpeedFlags(inlineScreen = true)).run("t")
        val seen = m.requests.last().flatMap { it.parts }.filterIsInstance<Part.ToolResult>().map { it.content }
        assertTrue(seen.any { "no_progress" in it })
        // Switches off.、Not really. observe:The action is self-reported.(no_effect)I can see that there's no progress.
        val off = FakeModel(*Array(8) { reply(call("phone_back")) }, finish())
        AgentLoop(off, toolDispatcher(FakeScreen()), "BASE").run("t")
        val offSeen = off.requests.last().flatMap { it.parts }.filterIsInstance<Part.ToolResult>().map { it.content }
        assertTrue(offSeen.any { "no_progress" in it })
        assertTrue(offSeen.all { "\"kind\":\"no_effect\"" in it || "ok\":true" !in it })
    }

    @Test fun visibleScreensListsUnprunedReads() {
        val calls = listOf(Part.ToolCall("a", "phone_observe", "{}"), Part.ToolCall("b", "phone_tap", "{}"), Part.ToolCall("c", "phone_back", "{}"), Part.ToolCall("d", "phone_observe", "{}"))
        val results = listOf(
            Part.ToolResult("a", """{"ok":true,"snapshotId":"s1","elements":"${HistoryPruner.OMITTED}"}""", false),
            Part.ToolResult("b", """{"ok":true,"screen":{"snapshotId":"s2","full":false,"added":[]}}""", false),
            Part.ToolResult("c", """{"ok":true,"screen":"${HistoryPruner.OMITTED}"}""", false),
            Part.ToolResult("d", """{"ok":true,"snapshotId":"s4","elements":[]}""", false),
        )
        val h = calls.zip(results).flatMap { (c, r) -> listOf(Message(Role.Assistant, listOf(c), Author.UltronPro), Message(Role.Tool, listOf(r), Author.UltronPro)) }
        assertEquals(setOf("s2", "s4"), visibleReads(h))
    }

    @Test fun batchCountsAsOneStepButEachActionGuarded() = runTest {
        val backs = { n: Int -> call("do_steps", """{"steps":[${List(n) { """{"tool":"phone_back","args":{}}""" }.joinToString(",")}]}""") }
        val m = FakeModel(reply(backs(3)), finish())
        val r = AgentLoop(m, toolDispatcher(FakeScreen().apply { result = ActionResult.Ok(changed = true) }), "BASE", maxSteps = 2, flags = SpeedFlags(batchSteps = true)).run("t")
        // The whole series of steps is one step up
        assertTrue(r is TaskState.Succeeded)
        // Follow the screens one after another.:I'm not giving it to you when you're holding it.,It's not until the cell phone moves in the batch.
        assertTrue("do_steps" !in m.offeredTools.first())
        assertTrue("do_steps" in m.offeredTools[1])
        val result = m.requests[1].withoutRuntime().last().results().single().json()
        assertEquals("true", result.s("ok"))
        // The same actions can continue across batches.
        val m2 = FakeModel(reply(backs(5)), reply(backs(5)), reply(backs(5)), finish())
        val r2 = AgentLoop(m2, toolDispatcher(FakeScreen().also { it.result = ActionResult.Ok(changed = true) }), "BASE", flags = SpeedFlags(batchSteps = true)).run("t")
        assertTrue(r2 is TaskState.Succeeded)
        assertEquals(4, m2.requests.size)
    }

    @Test fun batchSubStepsNoticeRepeatedInputWithoutUiProgress() = runTest {
        val typing = call("do_steps", """{"steps":[{"tool":"phone_type_text","args":{"text":"Coffee."}},{"tool":"phone_back","args":{}}]}""")
        val again = call("do_steps", """{"steps":[{"tool":"phone_type_text","args":{"text":"Coffee."}},{"tool":"phone_back","args":{}}]}""")
        val m = FakeModel(reply(typing), reply(again), finish())
        AgentLoop(m, toolDispatcher(FakeScreen()), "BASE", flags = SpeedFlags(batchSteps = true)).run("t")
        assertTrue(m.requests[1].withoutRuntime().last().results().single().json()["advice"] == null)
        assertTrue(m.requests[2].withoutRuntime().last().results().single().json()["advice"] != null)
    }

    @Test fun doStepsAbsentWhenFlagOff() = runTest {
        val m = FakeModel(reply(call("do_steps", """{"steps":[{"tool":"phone_back","args":{}},{"tool":"phone_back","args":{}}]}""")), finish())
        val s = FakeScreen()
        AgentLoop(m, toolDispatcher(s), SystemPrompt.identity()).run("t")
        assertTrue("do_steps" !in m.offeredTools.first())
        assertTrue("do_steps" !in m.system!!)
        assertEquals("unknown_tool", m.requests[1].withoutRuntime().last().results().single().json().s("error"))
        assertTrue(s.calls.isEmpty())
        val on = FakeModel(reply(call("phone_observe")), finish())
        AgentLoop(on, toolDispatcher(FakeScreen()), SystemPrompt.identity(), flags = SpeedFlags(batchSteps = true)).run("t")
        assertTrue("give them in one do_steps call" in on.system!!)
    }

    @Test fun completesWithTextAnswer() = runTest {
        val m = FakeModel(reply(Part.Thinking("t"), Part.Text("Take a look."), call("phone_observe")), finish("Found it."))
        val l = loop(m)
        val r = l.run("Check it out for me.")
        com.wangzan101.ultronpro.core.testing.assertAnswered("Found it.", r)
        assertEquals(r, l.state.value)
        assertEquals(phoneOpenedPrompt("BASE"), m.system)
        val second = m.requests[1].withoutRuntime()
        assertEquals(Role.User, second[0].role)
        assertEquals("Check it out for me.", (second[0].parts.single() as Part.Text).text)
        // Helper backsample into history(Ham Thinking and ToolCall),Then there's one. Tool Message。
        assertEquals(Role.Assistant, second[1].role)
        assertTrue(second[1].parts.any { it is Part.Thinking })
        assertEquals(Role.Tool, second[2].role)
        assertEquals("true", second[2].results().single().json().s("ok"))
    }

    @Test fun opaqueToolCallIsReplayed() = runTest {
        val c = Part.ToolCall("x1", "phone_observe", "{}", opaque = "sig")
        val m = FakeModel(reply(c), finish())
        loop(m).run("t")
        assertEquals(c, m.requests[1][1].parts.single())
        assertEquals("x1", m.requests[1][2].results().single().callId)
    }

    @Test fun stopsAtMaxSteps() = runTest {
        val m = FakeModel(tools(call("wait", """{"seconds":0.2}""")), repeatLast = true)
        val r = loop(m, maxSteps = 3).run("t")
        assertTrue(r is TaskState.Failed && "3" in r.reason && r.kind == FailKind.StepLimit)
        // 3 Step + Last round.(The model also wants to be. wait,Not counting.)
        assertEquals(4, m.requests.size)
    }


    private fun waits(n: Int) = (1..n).map { tools(call("wait", """{"seconds":${1 + it / 10.0}}""")) }.toTypedArray()

    @Test fun finalTurnOffersOnlyReportFailure() = runTest {
        val m = FakeModel(*waits(3), tools(call("end_not_done", """{"message":"Checked search and main menu,No menu."}""")))
        val r = loop(m, maxSteps = 3).run("t")
        assertEquals(TaskState.Failed("Checked search and main menu,No menu.", FailKind.GaveUp), r)
        assertEquals(listOf("end_not_done"), m.offeredTools.last())
        assertTrue(m.offeredTools.first().size > 2)
        val note = (m.requests.last().withoutRuntime().last().parts.single() as Part.Text).text
        assertTrue(note, "out of steps" in note && "in text" in note)
    }

    @Test fun finalTurnTextIsTheAnswer() = runTest {
        com.wangzan101.ultronpro.core.testing.assertAnswered("I checked.,I didn't find it.", loop(FakeModel(*waits(3), finish("I checked.,I didn't find it.")), maxSteps = 3).run("t"))
        // Last round of empty words or other tools.:We're done with the step count.
        val empty = loop(FakeModel(*waits(3), reply(Part.Text(""))), maxSteps = 3).run("t")
        assertTrue("$empty", empty is TaskState.Failed && empty.kind == FailKind.StepLimit)
    }

    @Test fun finalTurnUnreadValueIsLabelledNotRetried() = runTest {
        // The last round has no steps to return.:Unread values are directly marked as unrecognized
        val m = FakeModel(*waits(3), finish("And the result is... 3.6"))
        val r = loop(m, maxSteps = 3).run("t")
        assertEquals(listOf("3.6"), (r as TaskState.Succeeded).unconfirmed)
        assertEquals(4, m.requests.size)
    }

    // Answers without a call are answers.,End of mission.;No more alarms.
    @Test fun plainTextEndsTheTask() = runTest {
        val m = FakeModel(reply(Part.Text("Let me see.")), finish())
        com.wangzan101.ultronpro.core.testing.assertAnswered("Let me see.", loop(m).run("t"))
        assertEquals(1, m.requests.size)
    }

    @Test fun emptyTextIsNudgedOnceThenFails() = runTest {
        val m = FakeModel(reply(Part.Text("")), reply(Part.Text("  ")))
        val r = loop(m).run("t")
        assertEquals(StopRules.noAnswer(), r)
        val nudge = m.requests[1].withoutRuntime().last()
        assertEquals(Role.User, nudge.role)
        assertTrue("empty" in (nudge.parts.single() as Part.Text).text)
    }

    @Test fun toolTurnResetsEmptyNudge() = runTest {
        val m = FakeModel(reply(Part.Text("")), tools(call("phone_observe")), reply(Part.Text("")), finish())
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, loop(m).run("t"))
    }

    @Test fun onlyFirstToolCallExecuted() = runTest {
        val s = FakeScreen()
        val m = FakeModel(tools(call("phone_tap", """{"x":500,"y":500}"""), call("phone_back")), finish())
        loop(m, s).run("t")
        assertEquals(listOf("tapXY 540 1201"), s.calls)
        val results = m.requests[1].withoutRuntime().last().results()
        assertEquals(2, results.size)
        assertEquals("parallel_tool_call_skipped", results[1].json().s("error"))
        assertTrue(results[1].isError)
        assertFalse(results[0].isError)
    }

    @Test fun unknownToolReturnsErrorToModel() = runTest {
        val m = FakeModel(tools(call("fly")), finish())
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, loop(m).run("t"))
        val r = m.requests[1].withoutRuntime().last().results().single()
        assertTrue(r.isError)
        assertEquals("unknown_tool", r.json().s("error"))
    }

    @Test fun authErrorStopsWithReason() = runTest {
        val r = loop(FakeModel(ModelError.Auth())).run("t")
        assertTrue(r is TaskState.Failed && "API Key" in r.reason && r.kind == FailKind.Model)
    }

    @Test fun otherFatalModelErrorsFailWithoutRetry() = runTest {
        for (e in listOf(ModelError.QuotaExceeded(), ModelError.ModelNotFound(), ModelError.ContentRefused())) {
            val m = FakeModel(e, finish())
            val r = loop(m).run("t")
            assertTrue("$e", r is TaskState.Failed && (r as TaskState.Failed).reason.isNotBlank())
            assertEquals(1, m.requests.size)
        }
    }

    @Test fun rateLimitedFollowsRetryAfter() = runTest {
        val m = FakeModel(ModelError.RateLimited(5000), finish())
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, loop(m).run("t"))
        assertTrue("cooldown should be close to Retry-After: $currentTime", currentTime in 4_000..5_000)
    }

    // A single-point failure.(Limited flow、Network、5xx)Number of common retries,Impression by Index, etc.:1 s、2 s、4 s
    @Test fun transientErrorsShareBoundedBackoff() = runTest {
        val m = FakeModel(ModelError.RateLimited(null), ModelError.Network(), ModelError.Server(503), finish())
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, loop(m).run("t"))
        assertEquals(4, m.requests.size)
        assertTrue("backoff should total close to 7s: $currentTime", currentTime in 6_000..7_000)

        val always = FakeModel(ModelError.Network(), ModelError.Network(), ModelError.Network(), ModelError.Network(), finish())
        val r = loop(always).run("t")
        assertTrue("$r", r is TaskState.Failed && r.kind == FailKind.Model)
        assertEquals(4, always.requests.size)
    }

    @Test fun serverErrorsRetryOnly5xx() = runTest {
        val down = FakeModel(ModelError.Server(500), finish())
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, loop(down).run("t"))
        assertEquals(2, down.requests.size)

        val bad = FakeModel(ModelError.Server(400), finish())
        val r = loop(bad).run("t")
        assertTrue("$r", r is TaskState.Failed && "400" in r.reason)
        assertEquals(1, bad.requests.size)
    }

    // Enter running logs every retry:Fault Name、How many times?、How long did you wait?
    @Test fun retriesAreRecorded() = runTest {
        val events = mutableListOf<RunEvent>()
        val sink = object : RunSink {
            override fun event(e: RunEvent) { events += e }
            override fun media(mediaId: Int, png: ByteArray) = Unit
        }
        loop(FakeModel(ModelError.Server(502), ModelError.RateLimited(1500), finish()), sink = sink).run("t")
        val retries = events.filterIsInstance<RunEvent.State>().filter { it.name == "model_retry" }.map { it.detail }
        assertEquals(listOf("main server_502 #1 1000ms", "main rate_limited #2 1500ms"), retries)
    }

    // Avoiding waiting and cancelling the task:No further requests,The mission is terminated by cancellation.
    @Test fun cancelDuringBackoff() = runTest {
        val m = FakeModel(ModelError.Server(503), finish())
        val l = loop(m)
        val run = async { l.run("t") }
        runCurrent()
        l.cancel()
        assertEquals(TaskState.Cancelled, run.await())
        assertEquals(1, m.requests.size)
    }

    @Test fun unexpectedModelExceptionFails() = runTest {
        val l = loop(FakeModel(IllegalStateException("boom")))
        assertEquals(TaskState.Failed("Model Call Abnormal:boom", FailKind.Model, FailureCode.ModelException("boom")), l.run("t"))
        assertEquals(TaskState.Failed("Model Call Abnormal:boom", FailKind.Model, FailureCode.ModelException("boom")), l.state.value)
    }

    @Test fun rateLimitWaitIsCapped() = runTest {
        loop(FakeModel(ModelError.RateLimited(600_000), finish())).run("t")
        assertTrue("cooldown should be capped near 30s: $currentTime", currentTime in 29_000..30_000)
    }

    // The flow of the backs up the end link is broken.:It's not history yet.、No execution tools.,Re-issuance as it is.;The half-word on the interface is cleared before retrying.
    @Test fun streamCutIsRetriedWithoutKeepingPartialText() = runTest {
        lateinit var l: AgentLoop
        val previews = mutableListOf<String?>()
        val requests = mutableListOf<List<Message>>()
        fun preview() = (l.state.value as? TaskState.Running)?.preview
        val model = object : StreamingChatModel {
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = error("Should be fluent.")
            override suspend fun completeStreaming(
                system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
            ): ModelReply {
                requests += messages
                if (requests.size == 1) {
                    onText("Half")
                    previews += preview()
                    throw ModelError.StreamCut()
                }
                previews += preview()
                onText(DONE)
                return finish()
            }
        }
        l = AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", retry = FIXED_RETRY, streamReplies = true)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, l.run("t"))
        assertEquals(listOf("Half", null), previews)
        assertEquals(2, requests.size)
        assertEquals(requests[0], requests[1])
        assertEquals(1000, currentTime)
    }

    @Test fun streamedProgressBlockIsNeverShown() = runTest {
        lateinit var l: AgentLoop
        val previews = mutableListOf<String?>()
        fun preview() = (l.state.value as? TaskState.Running)?.preview
        val block = """<task_progress>{"criteria":["Saved"],"complete":false}</task_progress>"""
        var calls = 0
        val model = object : StreamingChatModel {
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = error("Should be fluent.")
            override suspend fun completeStreaming(
                system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
            ): ModelReply {
                if (calls++ > 0) {
                    onText(DONE)
                    return finish()
                }
                onText("Save"); previews += preview()
                onText("Save<task_pro"); previews += preview()
                onText("Save${block}Go on."); previews += preview()
                return reply(Part.Text("Save${block}Go on."), call("phone_observe"))
            }
        }
        l = AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", streamReplies = true)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, l.run("t"))
        assertEquals(listOf("Save", "Save", "Save Continue"), previews)
    }

    @Test fun networkErrorRetriesAfterOneSecond() = runTest {
        val m = FakeModel(ModelError.Network(), finish())
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, loop(m).run("t"))
        assertEquals(1000, currentTime)
    }

    @Test fun reportFailureEndsFailedWithMessage() = runTest {
        val r = loop(FakeModel(tools(call("end_not_done", """{"message":"No inventory."}""")))).run("t")
        assertEquals(TaskState.Failed("No inventory.", FailKind.GaveUp), r)
    }

    @Test fun cancelEndsWithCancelled() = runTest {
        val l = loop(FakeModel(tools(call("hand_to_user", """{"reason":"other","message":"m"}"""))))
        val run = async { l.run("t") }
        advanceUntilIdle()
        l.cancel()
        assertEquals(TaskState.Cancelled, run.await())
        assertEquals(TaskState.Cancelled, l.state.value)
    }

    @Test fun cancelDuringModelCall() = runTest {
        val hang = object : ChatModel {
            override val capabilities = Capabilities(true, false, 1000, false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = awaitCancellation()
        }
        val l = loop(hang)
        val run = async { l.run("t") }
        advanceUntilIdle()
        l.cancel()
        assertEquals(TaskState.Cancelled, run.await())
    }

    @Test fun gateIsCalledBeforeWritingTools() = runTest {
        val s = FakeScreen()
        val open = CompletableDeferred<Unit>()
        var gates = 0
        val m = FakeModel(tools(call("phone_observe")), tools(call("phone_tap", """{"x":1,"y":1}""")), finish())
        val l = loop(m, s) { gates++; open.await() }
        val run = async { l.run("t") }
        advanceUntilIdle()
        // observe I'm not going through. gate;tap Front gate Suspend,tap Not implemented。
        assertEquals(1, gates)
        assertTrue(s.calls.isEmpty())
        open.complete(Unit)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, run.await())
        assertEquals(1, s.calls.size)
        assertEquals(1, gates) // finish Not a writing operation
    }

    @Test fun gateReportsWaitingUnlockThenRunning() = gateReports(TaskState.Held(GateReason("waiting_unlock")), clearWithNull = true)

    @Test fun gateReportsPausedAndRunningIsRestoredWithoutNull() = gateReports(TaskState.Held(GateReason("paused", "The phone was taken.", resumable = true)), clearWithNull = false)

    /** The duration of the hangup is gate Status reported;After the release,(Whether it's passed or not, null)Restored while executing tool Running。 */
    private fun gateReports(waiting: TaskState, clearWithNull: Boolean) = runTest {
        val open = CompletableDeferred<Unit>()
        var stateDuringTap: TaskState? = null
        lateinit var l: AgentLoop
        val screen = object : ScreenPort by FakeScreen() {
            override suspend fun tapXY(x: Int, y: Int): ActionResult {
                stateDuringTap = l.state.value
                return ActionResult.Ok()
            }
        }
        val m = FakeModel(reply(Part.Text("Light it."), call("phone_tap", """{"x":1,"y":1}""")), finish())
        l = AgentLoop(m, toolDispatcher(screen), "B", gate = { setWaiting ->
            setWaiting(waiting)
            open.await()
            if (clearWithNull) setWaiting(null)
        })
        val run = async { l.run("t") }
        advanceUntilIdle()
        assertEquals(waiting, l.state.value)
        assertNull(stateDuringTap)
        open.complete(Unit)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, run.await())
        assertEquals(TaskState.Running(1, "Light it.", "phone_tap", narration = "Light it."), stateDuringTap)
    }

    @Test fun repeatedTapWithProgressCanExceedOldStepLimit() = runTest {
        // As the picture continues to change,，The same move is more than old. 60 Step limit
        val s = FakeScreen().apply { result = ActionResult.Ok(changed = true) }
        val m = FakeModel(*(1..65).map { tools(call("phone_tap", """{"x":105,"y":106}""")) }.toTypedArray(), finish())
        loop(m, s, maxSteps = Int.MAX_VALUE).run("t")
        assertEquals(65, s.calls.size)
    }

    @Test fun typingTheSameQueryAgainSuggestsReportFailure() = runTest {
        val m = FakeModel(
            tools(call("phone_type_text", """{"text":"Backtrace"}""")), tools(call("phone_type_text", """{"text":"Time"}""")),
            tools(call("phone_type_text", """{"text":" Backtrace ","ref":"@e2","snapshotId":"s9"}""")), finish(),
        )
        loop(m).run("t")
        assertNull(m.requests[1].withoutRuntime().last().results().single().json()["advice"])
        assertNull(m.requests[2].withoutRuntime().last().results().single().json()["advice"])
        val again = m.requests[3].withoutRuntime().last().results().single().json()
        assertTrue(again.s("advice"), "Backtrace" in again.s("advice") && "end_not_done" in again.s("advice"))
    }

    @Test fun sameQueryInAnotherAppIsNotARepeat() = runTest {
        val pkgs = ArrayDeque(listOf("com.a", "com.b"))
        val s = object : ScreenPort by FakeScreen() {
            override suspend fun snapshot() = ScreenSnapshot("s${pkgs.size}", pkgs.removeFirst(), emptyList(), 1080, 2400)
        }
        val m = FakeModel(
            tools(call("phone_observe")), tools(call("phone_type_text", """{"text":"Weather"}""")),
            tools(call("phone_observe")), tools(call("phone_type_text", """{"text":"Weather"}""")), finish(),
        )
        AgentLoop(m, toolDispatcher(s), "BASE").run("t")
        assertNull(m.requests[4].withoutRuntime().last().results().single().json()["advice"])
    }

    @Test fun repeatedPasswordIsNeverEchoedInAdvice() = runTest {
        val s = FakeScreen().apply { result = ActionResult.Ok(secret = true) }
        val m = FakeModel(tools(call("phone_type_text", """{"text":"pw123456"}""")), tools(call("phone_type_text", """{"text":"pw123456"}""")), finish())
        loop(m, s).run("t")
        assertNull(m.requests[2].withoutRuntime().last().results().single().json()["advice"])
    }

    @Test fun progressCheckSuggestsGivingUpHonestlyHalfwayThrough() = runTest {
        // I've waited for you every step of the way.,No trigger for double protection.
        val m = FakeModel(*(1..20).map { tools(call("wait", """{"seconds":${1 + it / 10.0}}""")) }.toTypedArray())
        loop(m, maxSteps = 20).run("t")
        fun notes(i: Int) = m.requests[i].filter { it.role == Role.User }.flatMap { it.parts }.filterIsInstance<Part.Text>().map { it.text }
        // requests[i] No. No. i+1 Step-by-step requests:Use it. 10 No reminder before step,Use it. 10 Step、15 One step at a time.
        assertTrue(notes(9).none { "end_not_done" in it })
        val half = notes(10).filter { "end_not_done" in it }
        assertEquals(1, half.size)
        assertTrue(half.single(), "10 of 20" in half.single())
        assertEquals(1, notes(14).count { "end_not_done" in it })
        assertEquals(2, notes(15).count { "end_not_done" in it })
    }

    @Test fun giveUpRemindersTellAnAnswerFromAFailure() = runTest {
        // The result is missing the function.、No entry or value can be made;Just ask.「Did you?」Question,App The search clearly says no.,Answer and quote the original text read
        fun separates(s: String) = "feature" in s && "end_not_done" in s && "yes/no question about whether something exists" in s && "definitive" in s
        val taps = mutableListOf<Any>()
        repeat(6) { taps += tools(call("phone_tap", """{"x":105,"y":106}""")) }
        taps += finish()
        val m = FakeModel(*taps.toTypedArray())
        loop(m, FakeScreen().apply { result = ActionResult.Ok(changed = true) }).run("t")
        assertNull(m.requests[6].withoutRuntime().last().results().single().json()["advice"])

        val typed = FakeModel(tools(call("phone_type_text", """{"text":"Zhang San"}""")), tools(call("phone_type_text", """{"text":"Zhang San"}""")), finish())
        loop(typed).run("t")
        assertNull(typed.requests[2].withoutRuntime().last().results().single().json()["advice"])

        val w = FakeModel(*(1..11).map { tools(call("wait", """{"seconds":${1 + it / 10.0}}""")) }.toTypedArray(), finish())
        loop(w, maxSteps = 20).run("t")
        val check = w.requests[10].filter { it.role == Role.User }.flatMap { it.parts }.filterIsInstance<Part.Text>().map { it.text }
            .single { "Progress check" in it }
        assertTrue(check, separates(check))
    }

    @Test fun unchangedElementListClosesOutWithoutNewData() = runTest {
        // Same element ends with no new data after reading the upper limit;Ending only operations、Stop by the guard if you don't give the results.。
        var i = 0
        val script = mutableListOf<Any>(tools(call("phone_observe")))
        repeat(12) {
            script += tools(call("phone_tap", """{"x":${(i++) * 80},"y":10}"""))
            script += tools(call("phone_observe"))
        }
        val r = loop(FakeModel(*script.toTypedArray())).run("t")
        assertTrue("$r", r is TaskState.Failed && "Continuous ${NewDataTracker.LIMIT} No new data read again" in r.reason)
    }

    @Test fun visibleButUnreadableTreeStopsAfterThreeNoEffectTaps() = runTest {
        val s = object : ScreenPort by FakeScreen() {
            private val empty = ScreenSnapshot("visible", "com.example", emptyList(), 1080, 2400)
            override suspend fun snapshot() = empty
            override suspend fun peek() = empty
        }
        val m = FakeModel(*(1..4).map { tools(call("phone_tap", """{"x":500,"y":500}""")) }.toTypedArray())
        val r = AgentLoop(m, toolDispatcher(s), "BASE", retry = FIXED_RETRY).run("t")
        assertTrue("$r", r is TaskState.Failed && r.kind == FailKind.Guard)
        assertTrue("$r", r is TaskState.Failed && "No response" in r.reason)
        assertEquals(3, m.requests.size)
    }

    @Test fun screenshotsFollowToolResultsWhenVisionOn() = runTest {
        val m = FakeModel(tools(call("phone_observe")), finish())
        loop(m, vision = true).run("t")
        val msgs = m.requests[1]
        assertEquals(Role.Tool, msgs[2].role)
        assertEquals(Role.User, msgs[3].role)
        assertTrue(msgs[3].parts.any { it is Part.Image })

        val noVision = FakeModel(tools(call("phone_observe")), finish())
        loop(noVision).run("t")
        assertEquals(3, noVision.requests[1].withoutRuntime().size)
    }

    @Test fun recalledScreenshotsAreSentAsImagesAndCountAsNew() = runTest {
        val recall = call("view_past_screens", """{"ids":[1]}""")
        val m = FakeModel(*Array(4) { tools(call("phone_observe")) }, tools(recall), finish())
        var reads = 0
        val changing = object : ScreenPort by FakeScreen() {
            override suspend fun snapshot(): ScreenSnapshot {
                reads++
                return ScreenSnapshot("snap$reads", "com.x", listOf(label("@e1", "I'm sorry. $reads Screen")), 1080, 2400)
            }
        }
        AgentLoop(m, toolDispatcher(changing, visionEnabled = true), "BASE", retry = FIXED_RETRY).run("t")
        val msgs = m.requests[5].withoutRuntime()
        val at = msgs.indexOfFirst { it.parts.any { p -> p is Part.ToolResult && p.callId == recall.id } }
        val after = msgs[at + 1]
        assertEquals(Role.User, after.role)
        assertEquals(1, after.parts.count { it is Part.Image })
        assertTrue(after.parts.any { it is Part.Text && "earlier" in it.text })
        // Back to the photo of the re-issue is the latest.,Keep it.;The shear line has not been moved yet(5 Secondary round trip),The screens were all there.
        assertEquals(4, msgs.take(at).sumOf { msg -> msg.parts.count { it is Part.Image } })

        val text = FakeModel(tools(call("phone_observe")), tools(call("view_past_screens", """{"ids":[1]}""")), finish())
        loop(text).run("t")
        val last = text.requests[2]
        assertTrue(last.none { msg -> msg.parts.any { it is Part.Image } })
        assertTrue("elementsText" in last.withoutRuntime().last().results().single().content)
        // Retrospect is a read-only diagnostic tool.,Not a move.
        assertTrue(verb("view_past_screens") in DIAGNOSTIC_VERBS)
    }

    @Test fun coffeeTaskConfirmsGoalsWithoutCountingClicksOrClosingOnFiveNotes() = runTest {
        val events = mutableListOf<RunEvent>()
        val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }
        fun block(json: String) = "<task_progress>$json</task_progress>"
        fun step(seconds: Double, narration: String, json: String? = null) =
            reply(Part.Text(narration + json?.let(::block).orEmpty()), call("wait", """{"seconds":$seconds}"""))
        val address = """{"confirmed":[{"id":1,"evidence":"The Goth Address Card shows the address in the sky."}]}"""
        val m = FakeModel(
            reply(Part.Text(block("""{"criteria":["Confirm Address","Confirm the name of the store.","I'm gonna give you five notes to recommend it."],"metric":{"name":"Step completed","done":0,"total":3}}""")),
                call("phone_launch_app", """{"packageName":"com.x","reason":"View Address Card"}""")),
            step(0.2, "Address verified", address),
            step(0.3, "Open a little comment"),
            step(0.4, "Open the shop page.", address), // Re-verting the address won't be used as a confirmation.
            reply(Part.Text(block("""{"confirmed":[{"id":2,"evidence":"The shop page is called Mountain Coffee."}]}""")), call("phone_observe")),
            step(0.6, "The notes are all read.", """{"metric":{"name":"Read Notes","done":5,"total":5},"complete":true}"""),
            finish(block("""{"confirmed":[{"id":3,"evidence":"I'm gonna give you five notes to recommend it.：Latte."}]}""") + "Recommended latte."),
        )
        val end = AgentLoop(m, toolDispatcher(FakeScreen()), "BASE", sink = sink).run("Find a coffee shop and recommend coffee.")
        com.wangzan101.ultronpro.core.testing.assertAnswered("Recommended latte.", end)
        val updates = events.filterIsInstance<RunEvent.Criteria>()
        assertEquals(listOf(0, 1, 2, 2, 3), updates.map { it.confirmedIds?.size })
        assertEquals(listOf(false, false, false, false, true), updates.map { it.complete })
        assertEquals(7, m.requests.size)
        assertTrue(events.none { it is RunEvent.State && it.name == "task_progress_plan_reminder" })
        assertTrue("phone_observe" in m.offeredTools.last())
        fun runtime(i: Int) = m.requests[i].last().parts.filterIsInstance<Part.Text>().last().text
        assertTrue("2: " in runtime(4) && "1: " !in runtime(4))
        assertTrue("report its ID and evidence" in runtime(4))
        assertTrue("report its ID and evidence" !in runtime(5))
        assertTrue("3: " in runtime(6) && "2: " !in runtime(6))
    }

    @Test fun missingChecklistCanBeBackfilledOnTheNextCoffeeTaskReply() = runTest {
        val events = mutableListOf<RunEvent>()
        val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }
        val screen = object : ScreenPort by FakeScreen() {
            override suspend fun listApps() = listOf("com.autonavi.minimap" to "The Gaudd Map")
        }
        val m = FakeModel(
            tools(call("phone_list_apps")), // First call uncreated list，But the tool results already confirm the first.。
            reply(Part.Text("""<task_progress>{"criteria":["Confirm the Gaudd map.","Confirm the name of the coffee shop.","Give a recommendation."],"confirmed":[{"id":1,"evidence":"A list of installed Goth maps"}]}</task_progress>"""),
                call("wait", """{"seconds":0.2}""")),
            finish("Gaudé is installed.，The name and recommendation of the shop have not been verified。"),
        )
        AgentLoop(m, toolDispatcher(screen), "BASE", sink = sink).run("Confirm that Goth has been installed.，Find the cafe and give the recommendation.")
        val runtime = m.requests.map { request -> request.last().parts.filterIsInstance<Part.Text>().last().text }
        assertEquals(3, runtime.size)
        assertFalse("No goal checklist" in runtime[0])
        assertTrue("No goal checklist" in runtime[1] && "<task_progress>" in runtime[1])
        assertTrue("Pending goal IDs: 2:" in runtime[2] && "3:" in runtime[2])
        val reported = events.filterIsInstance<RunEvent.Criteria>().single()
        assertEquals(setOf(1), reported.confirmedIds)
        assertEquals(3, reported.criteria.size)
    }

    @Test fun ignoredChecklistReminderDoesNotRepeatOrInventProgress() = runTest {
        val events = mutableListOf<RunEvent>()
        val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }
        val m = FakeModel(finish(""), tools(call("phone_list_apps")), tools(call("wait", """{"seconds":0.2}""")), finish())
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, loop(m, sink = sink).run("Check the shop."))
        val runtime = m.requests.map { it.last().parts.filterIsInstance<Part.Text>().last().text }
        assertEquals(listOf(false, false, true, false), runtime.map { "No goal checklist" in it })
        assertTrue(events.none { it is RunEvent.Criteria })
        assertEquals(1, events.filterIsInstance<RunEvent.State>().count { it.name == "task_progress_plan_reminder" })
    }

    @Test fun completedQuantityClosesOutInsteadOfRecheckingForever() = runTest {
        val events = mutableListOf<RunEvent>()
        val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }
        val progress = """<task_progress>{"criteria":["Both of them are saved."],"metric":{"name":"Saved","done":2,"total":2},"complete":false}</task_progress>Save Last"""
        val m = FakeModel(
            reply(Part.Text(progress), call("phone_observe")),
            finish("""<task_progress>{"complete":true}</task_progress>$DONE"""),
            tools(call("phone_observe")), // The old behavior will continue to be self-checked here.
        )
        val end = AgentLoop(m, toolDispatcher(FakeScreen()), "BASE", sink = sink).run("Save two")
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, end)
        assertEquals(2, m.requests.size)
        assertEquals(listOf("end_not_done"), m.offeredTools.last())
        val criteria = events.filterIsInstance<RunEvent.Criteria>().last()
        assertTrue(criteria.complete)
        assertEquals(RunEvent.Progress("Saved", 2, 2), criteria.progress)
        assertTrue(m.requests.last().flatMap { it.parts }.filterIsInstance<Part.Text>().none { "task_progress" in it.text })
    }

    @Test fun repeatedCollectionWithoutNewDataStopsAndSummarizes() = runTest {
        val events = mutableListOf<RunEvent>()
        val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }
        val progress = """<task_progress>{"criteria":["Collect all records"],"metric":{"name":"Collected","done":1,"boundary":"I'm sorry. 1 Article"}}</task_progress>Start collection"""
        val m = FakeModel(
            reply(Part.Text(progress), call("phone_observe")),
            *Array(NewDataTracker.LIMIT) { tools(call("phone_observe")) },
            finish(),
            tools(call("phone_scroll", """{"direction":"down"}""")), // No more execution after the end of the stagnation.
        )
        val end = AgentLoop(m, toolDispatcher(FakeScreen()), "BASE", sink = sink).run("Collection of records")
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, end)
        assertEquals(NewDataTracker.LIMIT + 2, m.requests.size)
        assertEquals(listOf("end_not_done"), m.offeredTools.last())
        assertEquals(1, events.filterIsInstance<RunEvent.State>().count { it.name == "no_new_data" && it.detail == "${NewDataTracker.LIMIT}" })
        assertEquals("I'm sorry. 1 Article", events.filterIsInstance<RunEvent.Criteria>().last().progress?.boundary)
        assertTrue(m.requests.last().flatMap { it.parts }.filterIsInstance<Part.Text>().any {
            "no new content" in it.text && "Latest confirmed progress: Collected · 1 · I'm sorry. 1 Article" in it.text
        })
    }

    @Test fun runningStateCarriesStepAndNote() = runTest {
        val seen = mutableListOf<TaskState>()
        lateinit var l: AgentLoop
        val inner = FakeModel(reply(Part.Text("Open Settings"), call("phone_observe")), finish())
        val spy = object : ChatModel by inner {
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                seen += l.state.value
                return inner.complete(system, messages, tools)
            }
        }
        l = AgentLoop(spy, toolDispatcher(FakeScreen()), "B")
        l.run("t")
        assertEquals(TaskState.Running(1, ""), seen[0])
        assertEquals(TaskState.Running(2, "Open Settings"), seen[1])
    }

    private fun distinctWaits(n: Int, from: Int = 1) = (from until from + n).map { tools(call("wait", """{"seconds":${it / 10.0}}""")) }

    @Test fun contextTooLongRetriesOnceCompressed() = runTest {
        val events = mutableListOf<RunEvent>()
        val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }
        val script = distinctWaits(10) + ModelError.ContextTooLong() + distinctWaits(1, from = 11) + finish()
        val m = FakeModel(*script.toTypedArray())
        val r = AgentLoop(m, toolDispatcher(FakeScreen()), "BASE", 60, sink = sink).run("t")
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, r)
        // I'm sorry. 11 It's a long call.,Try again after you've been pressed harder.:Stay close. 6 Secondary round trip,Before. 4 It's a summary.
        assertEquals(13, m.requests.size)
        assertEquals(21, m.requests[10].withoutRuntime().size)
        val retried = m.requests[11].withoutRuntime()
        assertEquals(1 + 1 + 6 * 2, retried.size)
        val summary = retried[1].plainText()
        assertTrue(summary, summary.startsWith(ContextCompressor.HEADER) && "Step 4 wait(0.4) → applied" in summary && "Step 5 " !in summary)
        // Only after:Compression results are in the front,One more round trip back.
        assertEquals(1 + 1 + 7 * 2, m.requests[12].withoutRuntime().size)
        assertEquals(retried, m.requests[12].withoutRuntime().take(retried.size))
        assertEquals(listOf(4), events.filterIsInstance<RunEvent.Compressed>().map { it.foldedSteps })

        // It's too long to fail.,Do Not Try Again
        val again = FakeModel(*distinctWaits(10).toTypedArray(), ModelError.ContextTooLong(), ModelError.ContextTooLong())
        val failed = loop(again).run("t")
        assertTrue(failed is TaskState.Failed && failed.kind == FailKind.Model)
        assertEquals(12, again.requests.size)
    }

    @Test fun secondContextTooLongAfterAggressiveCompactionRecompacts() = runTest {
        // A few more steps, then a little too long.:Re-press it from the whole history.,The mission is done as usual.
        val script = distinctWaits(10) + ModelError.ContextTooLong() + distinctWaits(4, from = 11) + ModelError.ContextTooLong() +
            distinctWaits(1, from = 15) + finish()
        val m = FakeModel(*script.toTypedArray())
        val r = AgentLoop(m, toolDispatcher(FakeScreen()), "BASE", 60).run("t")
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, r)
        val overflowed = m.requests[15].withoutRuntime()
        val retried = m.requests[16].withoutRuntime()
        assertTrue("${retried.size} < ${overflowed.size}", retried.size < overflowed.size)
        val summary = retried[1].plainText()
        assertTrue(summary, summary.startsWith(ContextCompressor.HEADER) && "Step 8 " in summary && "Step 9 " !in summary)
    }

    @Test fun contextTooLongWithNothingToFoldFailsWithoutResending() = runTest {
        val m = FakeModel(*distinctWaits(3).toTypedArray(), ModelError.ContextTooLong(), finish())
        val r = loop(m).run("t")
        assertTrue(r is TaskState.Failed && r.kind == FailKind.Model)
        assertEquals(4, m.requests.size)
    }

    @Test fun compressedEventOnlyWhenFoldingChanges() = runTest {
        val events = mutableListOf<RunEvent>()
        val sink = object : RunSink { override fun event(e: RunEvent) { events += e } }
        // It's a very small context.:Basic tipwords and tool definitions go beyond trigger points,I'm not gonna get under the trigger.,Every more round trip, one more step.;
        // Then the next round of empty words.(Reminded once),Number of folds remains unchanged,Do not remember events
        val m = FakeModel(*distinctWaits(13).toTypedArray(), reply(Part.Text("")), finish(), contextTokens = 100)
        AgentLoop(m, toolDispatcher(FakeScreen()), "BASE", 60, sink = sink).run("t")
        assertEquals(15, m.requests.size)
        assertEquals((1..12).toList(), events.filterIsInstance<RunEvent.Compressed>().map { it.foldedSteps })
    }

    @Test fun longTaskStaysUnderBudget() = runTest {
        // Every time you read the screen 6000 Word;60 Step,Context 32000 token:Estimated per message sent(Take the margin when it's not calibrated yet.)No more than available windows
        var n = 0
        val screen = object : ScreenPort by FakeScreen() {
            override suspend fun snapshot(): ScreenSnapshot {
                n++
                val els = (1..40).map { UiElement("@e$it", "text", "I'm sorry.${n}Second read screen first${it}Item" + "Word".repeat(140), 10, 10, listOf(0, 0, 9, 9), null, false, false, false) }
                return ScreenSnapshot("snap$n", "com.x", els, 1080, 2400)
            }
        }
        // Two reading screens alternately,Avoid trigger for double operation protection
        val script = (1..59).map { tools(call(if (it % 2 == 1) "phone_observe" else "phone_list_elements")) } + finish()
        val m = FakeModel(*script.toTypedArray(), contextTokens = 32_000)
        val l = AgentLoop(m, toolDispatcher(screen), "BASE", 60)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, l.run("Long mission"))
        assertEquals(60, m.requests.size)
        // Read the screen check. ~6000 Word:The cell phone group will be reduced to position after the group expands.,You can't read the one that's sent the model.
        val rawObservation = com.wangzan101.ultronpro.core.screen.uistate.ScreenJson.elements(screen.snapshot(), Int.MAX_VALUE).first
        assertTrue("observation should be about 6000+ chars, was ${rawObservation.toString().length}", rawObservation.toString().length >= 6000)
        val worst = m.requests.maxOf { TokenEstimate.of(it) }
        assertTrue("sent about $worst tokens", worst * ContextCompressor.UNCALIBRATED_SCALE <= ContextLimits.of(32_000).usable)
        // The old screen is out of budget.(Compressor folds only when exceeded),Collapse and return to budget
        assertTrue(m.requests.last().any { msg -> msg.plainText().startsWith(ContextCompressor.HEADER) })
    }

    @Test fun priorTurnsPrecedeTask() = runTest {
        val m = FakeModel(finish())
        AgentLoop(m, toolDispatcher(FakeScreen()), "BASE").run("Check again.", listOf(Turn("Check the weather.", "Clear", "succeeded")))
        val first = m.requests[0].withoutRuntime()
        assertEquals(2, first.size)
        assertEquals(Role.User, first[0].role)
        assertTrue("Check the weather." in (first[0].parts.single() as Part.Text).text)
        assertEquals("Check again.", (first[1].parts.single() as Part.Text).text)

        val none = FakeModel(finish())
        AgentLoop(none, toolDispatcher(FakeScreen()), "BASE").run("Individual tasks")
        assertEquals(1, none.requests[0].withoutRuntime().size)
    }

    @Test fun loopIsAppendOnlyBelowTheThreshold() = runTest {
        val m = FakeModel(*Array(12) { tools(call("phone_observe")) }, finish())
        AgentLoop(m, toolDispatcher(FakeScreen()), "BASE").run("t")
        fun omitted(ms: List<Message>) = ms.flatMap { it.results() }.count { HistoryPruner.OMITTED in it.content }
        // Not past the compression trigger point.:The old screen is not cut at once.,Every request is the next prefix.
        assertTrue(m.requests.all { omitted(it) == 0 })
        m.requests.zipWithNext().forEach { (a, b) -> assertEquals(a, b.subList(0, a.size)) }
    }
}
