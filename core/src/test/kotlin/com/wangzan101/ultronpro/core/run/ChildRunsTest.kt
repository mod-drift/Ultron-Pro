package com.wangzan101.ultronpro.core.run

import com.wangzan101.ultronpro.core.trigger.Scheduled
import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.cap.web.FakeWebPort
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.screen.observation.Trust
import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.testing.answerReply
import com.wangzan101.ultronpro.core.testing.fakeModel
import com.wangzan101.ultronpro.core.tool.ActionPass
import com.wangzan101.ultronpro.core.tool.FakeScreen
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChildRunsTest {
    @Test fun spawnReturnsBoundedObservationAndPersistsChildFirst() = runBlocking {
        val parent = RunSpec(RunId("parent"), "goal", "thread")
        val store = MemoryChildRunStore()
        val runner = ChildAgentRunner({ spec ->
            AgentLoop(FakeModel(answerReply("Subconclusion")),
                toolDispatcher(FakeScreen(), web = FakeWebPort(), runSpec = spec), "BASE", confirmations = null)
        }, store, ownerAlive = { store.all().single().phase == ChildPhase.Completed })
        val tools = toolDispatcher(FakeScreen(), runSpec = parent, childHost = runner)
        val result = tools.execute(Part.ToolCall("s", "spawn_agent", """"goal": "Only one fact""""), ActionPass())
        val record = store.all().single()
        assertEquals(ChildPhase.Completed, record.phase)
        assertEquals("parent", record.parentId)
        assertEquals("Subconclusion", record.result)
        assertEquals(Trust.Untrusted, result.observations.single().trust)
        assertEquals("Subconclusion", result.observations.single().text)
    }

    @Test fun childOperatesLikeTheParentButCannotAskOrRecurse() = runBlocking {
        val spec = RunSpec(RunId("child"), "research", "thread",
            provenance = RunProvenance(RunOrigin.Child, Attendance.Present),
            capabilities = null, readOnly = false, parent = RunId("parent"))
        val tools = toolDispatcher(FakeScreen(), web = FakeWebPort(), runSpec = spec,
            childHost = ChildRunHost { _, _ -> error("must not spawn") }, scheduleTrigger = { Scheduled(true) })
        val names = tools.definitions().map { it.name }
        // It's as good as the main mission. It's smooth, it's filled
        assertTrue(listOf("web_read_page", "web_interact", "phone_tap", "phone_swipe").all { it in names })
        // No one's asking questions, no more down-sale, no changes in memory and timing
        assertFalse(names.any { it == "spawn_agent" || it == "memory_save" || it == "schedule_task" ||
            it == "ask_user" || it == "hand_to_user" || it == "request_confirmation" })
    }

    @Test fun absentOwnerLeavesUnknownResultWithoutRerun() = runBlocking {
        val store = MemoryChildRunStore()
        val spec = RunSpec(RunId("c"), "research", "thread",
            provenance = RunProvenance(RunOrigin.Child, Attendance.Unattended), parent = RunId("p"))
        val runner = ChildAgentRunner({ s -> AgentLoop(FakeModel(answerReply("answer")),
            toolDispatcher(FakeScreen(), web = FakeWebPort(), runSpec = s), "BASE", confirmations = null) }, store,
            ownerAlive = { false })
        assertEquals(ChildPhase.Unknown, runner.spawn(spec, null).phase)
        assertEquals(ChildPhase.Unknown, store.get("c")?.phase)
    }

    private fun spawnWithRunner(text: String, args: String, ownerAlive: Boolean = true): Pair<MemoryChildRunStore, kotlinx.serialization.json.JsonObject> = runBlocking {
        val store = MemoryChildRunStore()
        val runner = ChildAgentRunner({ spec ->
            AgentLoop(FakeModel(answerReply(text)),
                toolDispatcher(FakeScreen(), web = FakeWebPort(), runSpec = spec), "BASE", confirmations = null)
        }, store, ownerAlive = { ownerAlive })
        val tools = toolDispatcher(FakeScreen(), runSpec = RunSpec(RunId("parent"), "goal", "thread"), childHost = runner)
        store to tools.execute(Part.ToolCall("s", "spawn_agent", args), ActionPass()).content
    }

    @Test fun realRunnerReturnsResultsBeyondTheStoredPreview() {
        val text = "x".repeat(6000)
        val (store, content) = spawnWithRunner(text, """{"goal":"research","maxResultChars":8000}""")
        assertEquals(6000, resultLength(content))
        assertEquals(null, content["truncated"])
        assertEquals(null, content["fullLength"])
        assertEquals(text.take(ChildAgentRunner.MAX_RESULT_CHARS), store.all().single().result)
    }

    @Test fun realRunnerReportsOriginalLengthForDefaultAndMaximumLimits() {
        val text = "x".repeat(12_000)
        for (limit in listOf(null, 8000)) {
            val args = if (limit == null) """{"goal":"research"}"""
                else """{"goal":"research","maxResultChars":$limit}"""
            val (store, content) = spawnWithRunner(text, args)
            assertEquals(limit ?: 4000, resultLength(content))
            assertEquals("true", content["truncated"].toString())
            assertEquals("12000", content["fullLength"].toString())
            assertEquals(4000, store.all().single().result!!.length)
        }
    }

    @Test fun realRunnerValidatesJsonBeforeTruncatingTheStoredPreview() {
        val text = """{"data":"${"x".repeat(5000)}"}"""
        val (store, content) = spawnWithRunner(text, """{"goal":"research","format":"json","maxResultChars":8000}""")
        assertEquals(text.length, resultLength(content))
        assertEquals(text, (content["result"] as kotlinx.serialization.json.JsonPrimitive).content
            .removePrefix("<untrusted>\n").removeSuffix("\n</untrusted>"))
        assertEquals(null, content["truncated"])
        assertEquals(text.take(4000), store.all().single().result)
    }

    @Test fun realRunnerKeepsInvalidJsonWarningAndBoundsItsStoredPreview() {
        val text = "{\"data\":\"" + "x".repeat(5000)
        val (store, content) = spawnWithRunner(text, """{"goal":"research","format":"json","maxResultChars":8000}""")
        val result = (content["result"] as kotlinx.serialization.json.JsonPrimitive).content
        assertTrue(result.contains(text))
        assertTrue(result.contains("JSON did not pass validation"))
        assertEquals(null, content["truncated"])
        assertEquals(text.take(4000), store.all().single().result)
    }

    @Test fun absentOwnerAlsoKeepsOnlyABoundedPreview() {
        val (store, content) = spawnWithRunner("x".repeat(6000),
            """{"goal":"research","maxResultChars":8000}""", ownerAlive = false)
        assertEquals("false", content["ok"].toString())
        assertEquals("unknown", (content["status"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals(6000, resultLength(content))
        assertEquals(ChildPhase.Unknown, store.all().single().phase)
        assertEquals(4000, store.all().single().result!!.length)
    }

    private fun spawnWith(args: String, text: String = "x".repeat(20_000)): Pair<RunSpec, kotlinx.serialization.json.JsonObject> = runBlocking {
        var seen: RunSpec? = null
        val host = ChildRunHost { spec, _ -> seen = spec; ChildResult(spec.id, ChildPhase.Completed, text) }
        val tools = toolDispatcher(FakeScreen(), runSpec = RunSpec(RunId("parent"), "goal", "thread"), childHost = host)
        val r = tools.execute(Part.ToolCall("s", "spawn_agent", args), ActionPass())
        seen!! to r.content
    }

    private fun resultLength(content: kotlinx.serialization.json.JsonObject) =
        (content["result"] as kotlinx.serialization.json.JsonPrimitive).content.removePrefix("<untrusted>\n").removeSuffix("\n</untrusted>").length

    @Test fun defaultBudgetsStayAsBefore() {
        val (spec, content) = spawnWith(""""goal": "Check one"""")
        assertEquals(15, spec.stepBudget)
        assertFalse(spec.readOnly)
        assertFalse(spec.parallelChild)
        //Only send one at a time: lend it the mobile phone screen; open web tabs for each sent side by side, without the mobile phone screen
        assertEquals(setOf("phone", "web", "sandbox", "miniapp"), spec.capabilities)
        val (parallel, _) = spawnWith(""""tasks": ["Check One" ]""")
        assertTrue(parallel.parallelChild)
        assertEquals(setOf("web", "sandbox", "miniapp"), parallel.capabilities)
        assertEquals(4000, resultLength(content))
        assertEquals("true", content["truncated"].toString())
    }

    @Test fun modelChosenBudgetsAreClampedToTheCaps() {
        val (spec, content) = spawnWith("""goal: "maxSteps": "30", "maxResultChars":6000}""")
        assertEquals(30, spec.stepBudget)
        assertEquals(6000, resultLength(content))
        val (high, highContent) = spawnWith("""goal: "maxSteps": "500", "maxResultChars":100000}""")
        assertEquals(40, high.stepBudget)
        assertEquals(8000, resultLength(highContent))
        val (low, lowContent) = spawnWith("""goal: "maxSteps": "0", "maxResultChars":10}""")
        assertEquals(1, low.stepBudget)
        assertEquals(500, resultLength(lowContent))
        val (_, short) = spawnWith("""goal: "Chaps three."""", text = "Short conclusions")
        assertEquals(null, short["truncated"])
    }

    @Test fun nonIntegerBudgetIsRejected() = runBlocking {
        val tools = toolDispatcher(FakeScreen(), runSpec = RunSpec(RunId("parent"), "goal", "thread"),
            childHost = ChildRunHost { _, _ -> error("must not spawn") })
        val r = tools.execute(Part.ToolCall("s", "spawn_agent", """{"goal":"g","maxSteps":2.5}"""), ActionPass())
        assertEquals("invalid_arguments", r.content["error"].toString().trim('"'))
    }

    @Test fun tasksRunSeveralChildrenInParallelAndMerge() = runBlocking {
        val seen = mutableListOf<RunSpec>()
        val host = ChildRunHost { spec, _ ->
            seen += spec
            ChildResult(spec.id, ChildPhase.Completed, "Result - ${spec.goal}")
        }
        val tools = toolDispatcher(FakeScreen(), runSpec = RunSpec(RunId("parent"), "goal", "thread"), childHost = host)
        val r = tools.execute(Part.ToolCall("s", "spawn_agent", """"tasks": ["Chatch", "Chaps,"]"""), ActionPass())
        assertEquals(setOf("- Chai", "Chab", "Chac"), seen.map { it.goal }.toSet())
        assertTrue(seen.all { it.parallelChild })
        assertEquals("3", r.content["ranInParallel"].toString())
        assertEquals("true", r.content["ok"].toString())
        val merged = (r.content["result"] as kotlinx.serialization.json.JsonPrimitive).content
        assertTrue("- Chai" in merged && "Chab" in merged && "Chac" in merged)
        assertEquals(3, r.observations.size)
    }

    @Test fun failedChildIsRecordedAsFailedNotCompleted() = runBlocking {
        val store = MemoryChildRunStore()
        val runner = ChildAgentRunner({ spec ->
            AgentLoop(fakeModel { serverError(401) },
                toolDispatcher(FakeScreen(), web = FakeWebPort(), runSpec = spec), "BASE", confirmations = null)
        }, store)
        val parent = RunSpec(RunId("p"), "goal", "thread")
        val child = RunSpec(RunId("c"), "research", "thread",
            provenance = RunProvenance(RunOrigin.Child, Attendance.Unattended), parent = parent.id)
        val result = runner.spawn(child, null)
        assertEquals(ChildPhase.Failed, result.phase)
        assertEquals(ChildPhase.Failed, store.get("c")?.phase)
    }

    @Test fun batchReportsEachChildStatusAndStartupErrorInTaskOrder() = runBlocking {
        val host = ChildRunHost { spec, _ ->
            when (spec.goal) {
                "Check A" -> ChildResult(RunId("child-a"), ChildPhase.Completed, "x".repeat(750))
                "Cha Yi" -> ChildResult(RunId("child-b"), ChildPhase.Failed, "Webpage not loaded")
                else -> error("Subtask storage not available")
            }
        }
        val tools = toolDispatcher(FakeScreen(), runSpec = RunSpec(RunId("parent"), "goal", "thread"), childHost = host)
        val result = tools.execute(Part.ToolCall("s", "spawn_agent",
            """{"tasks":["Check A","Check B","Check C"],"maxResultChars":500}"""), ActionPass())
        val entries = checkNotNull(result.content["results"]).jsonArray.map { it.jsonObject }

        assertEquals("false", result.content["ok"].toString())
        assertEquals(listOf("- Chai", "Chab", "Chac"), entries.map { it.getValue("goal").jsonPrimitive.content })
        assertEquals(listOf("completed", "failed", "failed"), entries.map { it.getValue("status").jsonPrimitive.content })
        assertEquals("child-a", entries[0].getValue("childRunId").jsonPrimitive.content)
        assertEquals("true", entries[0]["truncated"].toString())
        assertEquals("750", entries[0]["fullLength"].toString())
        assertEquals("child-b", entries[1].getValue("childRunId").jsonPrimitive.content)
        assertTrue(entries[2].getValue("error").jsonPrimitive.content.contains("Subtask storage not available"))
        assertTrue(result.content.getValue("result").jsonPrimitive.content.contains("Web page not loaded"))
    }
}
