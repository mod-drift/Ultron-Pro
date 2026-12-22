package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunInbox
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.learn.replay.Events
import com.wangzan101.ultronpro.core.learn.replay.MemRoutes
import com.wangzan101.ultronpro.core.learn.replay.Notes
import com.wangzan101.ultronpro.core.learn.replay.PagedScreen
import com.wangzan101.ultronpro.core.learn.replay.ROUTE_DISABLED_STATE
import com.wangzan101.ultronpro.core.learn.replay.RouteMatcher
import com.wangzan101.ultronpro.core.learn.replay.ui
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.safety.verify.Verifier
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

class AgentLoopReplayTest {
    private var seq = 0
    private fun call(name: String, args: String = "{}") = ModelReply(listOf(Part.ToolCall("m${++seq}", name, args)), StopReason.ToolUse, null)
    private fun text(s: String) = ModelReply(listOf(Part.Text(s)), StopReason.EndTurn, null)
    private val finish = text("It's all set. There's new notes on the screen")
    private val pick = """♪ "route": "1": ["Today's Weather"]"""
    private val pass = """"checks": ["criterion": "t", "status": "met", "quote": "New Notes"], "verdict": "pass", "reason": "reason": "on screen""""
    private val goal = "It's a nice day in the memo"

    private class Run(val sink: Events, val main: FakeModel, val store: MemRoutes, val screen: ScreenPort)

    private fun run(
        screen: ScreenPort = Notes.screen(), store: MemRoutes = MemRoutes(Notes.route()), main: FakeModel = FakeModel(finish),
        matcher: ChatModel = FakeModel(text(pick)), flags: SpeedFlags = SpeedFlags(replay = true), verifier: Verifier? = null,
        task: String = goal, replay: Boolean = true,
        /** The outcome is determined after the answer is handed over (in the product, the result is determined after the result is handed over to the user); the route is only recorded as successful when completed. */
        outcome: RunOutcome = RunOutcome.Done,
    ): Run {
        val sink = Events()
        runBlocking {
            val agent = AgentLoop(main, toolDispatcher(screen), "BASE", sink = sink, flags = flags, verifier = verifier,
                routes = RouteMatcher(matcher, store, null))
            if (replay) agent.run(task) else agent.run(RunSpec(RunId("r${++seq}"), task, "t", replay = false), RunInbox())
            agent.noteOutcome(outcome)
        }
        return Run(sink, main, store, screen)
    }

    /** When returning, add all the text of the dialogue: description, and the result of the call to read the screen. */
    private fun firstPrompt(r: Run) = r.main.requests.first().drop(1).flatMap { it.parts }.joinToString("") {
        when (it) {
            is Part.Text -> it.text
            is Part.ToolResult -> it.content
            else -> ""
        }
    }

    /** When the operation was told not to playback (evaluation is a mandatory web page channel), it was handed over to the model from the beginning, and the route was not even matched; the goal was the same no matter what. */
    @Test fun runsThatTurnReplayOffAreNotReplayed() {
        for (task in listOf(goal, "Using Web page $goal", "use the browser: $goal")) {
            val matcher = FakeModel(text(pick))
            val r = run(matcher = matcher, task = task, replay = false)
            assertTrue(task, r.sink.all.filterIsInstance<RunEvent.Replay>().isEmpty())
            assertTrue(task, matcher.requests.isEmpty())
        }
    }

    /** The target's statement does not decide whether to return: the user in the product says "Webpage" to see if there are any routes that have been studied. */
    @Test fun goalWordingDoesNotTurnReplayOff() {
        val matcher = FakeModel(text(pick))
        run(matcher = matcher, task = "Using Web page $goal")
        assertTrue(matcher.requests.isNotEmpty())
    }

    @Test fun divergedHandsBackWithSummaryAndFullScreen() {
        val s = Notes.screen()
        s.pages["home"] = listOf(ui("@e4", "text", "Please log in first", listOf(0, 0, 999, 60), clickable = false))
        val r = run(screen = s)
        val msg = firstPrompt(r)
        assertTrue(msg, msg.contains("1 of 3 steps were run automatically, following a way that worked before"))
        assertTrue(msg, msg.contains("1. phone_launch_app com.notes"))
        assertTrue(msg, msg.contains("Step 2 expected"))
        assertTrue(msg, msg.contains("Please log in first"))
        // With a full read screen (number and snapshotId), the model can go on
        assertTrue(msg, msg.contains("\"snapshotId\"") && msg.contains("\"ref\":\"@e4\""))
        // Read screen is a pair of calls and results (the assistant is called before, the result is followed), and the matching requirements for the interfaces are met
        val h = r.main.requests.first().withoutRuntime()
        val callAt = h.indexOfFirst { m -> m.role == Role.Assistant && m.parts.any { it is Part.ToolCall && it.id == "replay_handback" && it.name == "phone_list_elements" } }
        assertTrue(callAt > 0)
        assertEquals("replay_handback", (h[callAt + 1].parts.single() as Part.ToolResult).callId)
        assertEquals(callAt + 2, h.size)
        assertEquals(listOf(true, false), r.sink.all.filterIsInstance<RunEvent.Replay>().map { it.matched })
        assertEquals(1, r.store.m["r1"]!!.consecutiveMisses)
        assertFalse(r.store.m["r1"]!!.disabled)
    }

    @Test fun executedButUnchangedStepToldToModel() {
        val s = Notes.screen().apply { links.clear() }
        val msg = firstPrompt(run(screen = s))
        assertTrue(msg, msg.contains("Step 2 was run, but the expected change did not show"))
    }

    @Test fun unreadableHandbackScreenStillContinues() {
        val s = Notes.screen().apply { failReads = true }
        val r = run(screen = s)
        val msg = firstPrompt(r)
        assertTrue(msg, msg.contains("The current screen could not be read"))
        assertEquals("succeeded", r.sink.all.filterIsInstance<RunEvent.TaskEnded>().single().outcome)
    }

    @Test fun completedStillRequiresAnAnswer() {
        // After the walk, model your own answer; answer a successful check to track: this answer quotes the "New Note" read
        val ok = run(main = FakeModel(text("It's done. It's in the \"New Note.\"")), verifier = Verifier(FakeModel(text(pass)), null))
        assertTrue(firstPrompt(ok).contains("All steps of the earlier way of doing this were run"))
        assertEquals(1, ok.main.requests.size)
        assertTrue(ok.sink.all.none { it is RunEvent.Verifier })
        assertEquals(1, ok.store.m["r1"]!!.successes)

        val gaveUp = run(main = FakeModel(call("end_not_done", """"message": "Not written."""")), verifier = Verifier(FakeModel(text(pass)), null))
        assertTrue(gaveUp.sink.all.none { it is RunEvent.Verifier })
        assertEquals(0, gaveUp.store.m["r1"]!!.successes)

        // There is no verifiable value in the answer, nor is verification requested: success in the accomplishment report (learning to see the end, not the verification)
        assertEquals(1, run().store.m["r1"]!!.successes)
        // Checked but not against the top (unidentified after return): unsuccessful
        val doubtful = run(main = FakeModel(text("It's done. It's in the old draft"), text("It's done. It's in the old draft")))
        assertEquals(0, doubtful.store.m["r1"]!!.successes)
    }

    @Test fun routeSuccessOnlyWhenJudgedDone() {
        // The answer was verified, but the sentence was partial, incomplete or unsuccessful: none of it was successful
        for (o in listOf(RunOutcome.Partial, RunOutcome.NotPossible, RunOutcome.Unknown)) {
            val r = run(main = FakeModel(text("It's done. It's in the \"New Note.\"")), verifier = Verifier(FakeModel(text(pass)), null), outcome = o)
            assertEquals(o.wire, 0, r.store.m["r1"]!!.successes)
        }
    }

    @Test fun twoMissesAtSameStepDisableRoute() {
        val store = MemRoutes(Notes.route())
        fun broken() = Notes.screen().apply { pages["home"] = listOf(ui("@e4", "text", "Please log in first", listOf(0, 0, 999, 60), clickable = false)) }
        run(screen = broken(), store = store)
        assertFalse(store.m["r1"]!!.disabled)
        run(screen = broken(), store = store)
        assertTrue(store.m["r1"]!!.disabled)
        // No longer a candidate after deactivation: matching model will not be called
        val m = FakeModel()
        run(store = store, matcher = m)
        assertTrue(m.requests.isEmpty())
    }

    // Users are using App on the route, but they do not do so: environmental reasons are not wrong, and sometimes the route is not used;
    // The same step was stuck to the maximum and was discontinued (the long-stuck route is no longer running for nothing) and this was written down
    @Test fun blockedStepsDisableOnlyAfterTheirOwnLimit() {
        val store = MemRoutes(Notes.route())
        fun busy() = Notes.screen().let { s -> object : ScreenPort by s {
            override suspend fun openApp(packageName: String, cold: Boolean) = ActionResult.Failed("app_in_use_by_user")
        } }
        val limit = RouteReplay.ROUTE_BLOCKED_TO_DISABLE
        assertTrue(limit > RouteReplay.ROUTE_MISSES_TO_DISABLE)
        val runs = List(limit - 1) { run(screen = busy(), store = store) }
        val r1 = store.m["r1"]!!
        assertFalse(r1.disabled)
        assertEquals(0, r1.consecutiveMisses)
        assertEquals(limit - 1, r1.consecutiveBlocked)
        assertTrue(runs.all { r -> r.sink.all.none { it is RunEvent.State && it.name == ROUTE_DISABLED_STATE } })
        val last = run(screen = busy(), store = store)
        assertTrue(store.m["r1"]!!.disabled)
        assertEquals(listOf("r1"), last.sink.all.filterIsInstance<RunEvent.State>().filter { it.name == ROUTE_DISABLED_STATE }.map { it.detail })
    }

    // One time between the jams, the numbers of the jams were recalculated
    @Test fun blockedCountResetsWhenReplayGetsPast() {
        val store = MemRoutes(Notes.route())
        fun busy() = Notes.screen().let { s -> object : ScreenPort by s {
            override suspend fun openApp(packageName: String, cold: Boolean) = ActionResult.Failed("app_in_use_by_user")
        } }
        repeat(RouteReplay.ROUTE_BLOCKED_TO_DISABLE - 1) { run(screen = busy(), store = store) }
        run(store = store)
        repeat(RouteReplay.ROUTE_BLOCKED_TO_DISABLE - 1) { run(screen = busy(), store = store) }
        assertFalse(store.m["r1"]!!.disabled)
    }

    // Pages and records are not matched twice: route is disabled, and this pen is recorded in the mission. (The result card is used to inform the user accordingly)
    @Test fun disablingRouteIsRecorded() {
        val store = MemRoutes(Notes.route())
        fun broken() = Notes.screen().apply { pages["home"] = listOf(ui("@e4", "text", "Please log in first", listOf(0, 0, 999, 60), clickable = false)) }
        val first = run(screen = broken(), store = store)
        assertTrue(first.sink.all.none { it is RunEvent.State && it.name == ROUTE_DISABLED_STATE })
        val second = run(screen = broken(), store = store)
        val noted = second.sink.all.filterIsInstance<RunEvent.State>().filter { it.name == ROUTE_DISABLED_STATE }
        assertEquals(listOf("r1"), noted.map { it.detail })
    }

    @Test fun replayOffNoMatcherCall() {
        val m = FakeModel()
        val s = Notes.screen()
        val r = run(screen = s, matcher = m, flags = SpeedFlags.OFF)
        assertTrue(m.requests.isEmpty())
        assertTrue(r.sink.all.none { it is RunEvent.Replay })
        assertTrue(s.typed.isEmpty())
    }

    @Test fun noModelCallsDuringReplay() {
        val s = Notes.screen()
        var typedWhenFirstAsked: List<String>? = null
        //As soon as the main model is called, record the input received by the port at that time: the main model will not be touched during the entire playback process
        val main = object : ChatModel by FakeModel() {
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                if (typedWhenFirstAsked == null) typedWhenFirstAsked = s.typed.toList()
                return finish
            }
        }
        val sink = Events()
        val matcher = FakeModel(text(pick))
        runBlocking {
            AgentLoop(main, toolDispatcher(s), "BASE", sink = sink, flags = SpeedFlags(replay = true),
                routes = RouteMatcher(matcher, MemRoutes(Notes.route()), null)).run(goal)
        }
        assertEquals(listOf("It's a nice day"), typedWhenFirstAsked)
        assertEquals(1, matcher.requests.size)
        val firstReply = sink.all.indexOfFirst { it is RunEvent.ModelReply }
        assertTrue(sink.all.withIndex().filter { it.value is RunEvent.Replay }.all { it.index < firstReply })
    }
}
