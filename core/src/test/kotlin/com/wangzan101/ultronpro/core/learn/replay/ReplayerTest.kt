package com.wangzan101.ultronpro.core.learn.replay

import com.wangzan101.ultronpro.core.tool.execute
import com.wangzan101.ultronpro.core.safety.guard.OperationGuards
import com.wangzan101.ultronpro.core.action.ActionExecutor
import com.wangzan101.ultronpro.core.action.ActionRecorder
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate
import com.wangzan101.ultronpro.core.safety.gate.TargetAppRestoreFailed
import com.wangzan101.ultronpro.core.learn.knowledge.Link
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.screen.uistate.Verification
import com.wangzan101.ultronpro.core.tool.FakeScreen
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

internal fun ui(ref: String, role: String, name: String, b: List<Int>, rid: String? = null, clickable: Boolean = true, editable: Boolean = false) =
    UiElement(ref, role, name, (b[0] + b[2]) / 2, (b[1] + b[3]) / 2, b, rid, clickable, editable, false)

/** Page-by-page fake mobile phone: a set of elements per page, action is changed by " Current page + who has ordered " ; all words entered are recorded. */
internal class PagedScreen(pages: Map<String, List<UiElement>>, start: String = "launcher") : ScreenPort by FakeScreen() {
    val pages = pages.toMutableMap()
    var page = start
    var pkg: String? = null
    val typed = mutableListOf<String>()
    val taps = mutableListOf<String>()
    /** (page, clicked element name) → new page */
    val links = mutableMapOf<Pair<String, String>, String>()
    val log = mutableListOf<String>()
    var failReads = false
    var protectedPage: String? = null
    private var n = 0
    private fun snap() = ScreenSnapshot("s${++n}", pkg, pages[page].orEmpty(), 1000, 1000, protected = page == protectedPage)
    override suspend fun snapshot(): ScreenSnapshot { log += "read"; if (failReads) error("unreadable"); return snap() }
    override suspend fun peek() = ScreenSnapshot("peek", pkg, pages[page].orEmpty(), 1000, 1000)
    override suspend fun openApp(packageName: String, cold: Boolean): ActionResult { pkg = packageName; page = "home"; return ActionResult.Ok() }
    override suspend fun tapRef(ref: String, snapshotId: String): ActionResult {
        val e = pages[page].orEmpty().first { it.ref == ref }
        taps += e.name
        val to = links[page to e.name] ?: return ActionResult.Ok(changed = false)
        page = to
        return ActionResult.Ok(changed = true)
    }
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult {
        typed += text
        return ActionResult.Ok(verification = Verification.MATCH)
    }
}

internal class Events : RunSink {
    val all = mutableListOf<RunEvent>()
    override fun event(e: RunEvent) { all += e }
    override fun media(mediaId: Int, png: ByteArray) {}
}

internal object Notes {
    val home = listOf(
        ui("@e1", "text", "Memorandum", listOf(0, 0, 999, 60), clickable = false),
        ui("@e2", "button", "New", listOf(800, 900, 999, 999), rid = "n:id/new"),
        ui("@e3", "text", "All notes", listOf(0, 60, 999, 120), clickable = false),
    )
    val editor = listOf(
        ui("@e1", "text", "New Notes", listOf(0, 0, 700, 60), clickable = false),
        ui("@e2", "button", "Completed", listOf(800, 0, 999, 60)),
        ui("@e3", "edit", "", listOf(0, 100, 999, 900), rid = "n:id/body", editable = true),
    )
    val homeA = Anchors("com.notes", listOf("Memorandum", "All notes"))
    val editorA = Anchors("com.notes", listOf("New Notes", "Completed"))
    val steps = listOf(
        RouteStep("phone_launch_app", """{"package":"com.notes"}""", null, Anchors(null, emptyList()), homeA),
        RouteStep("phone_tap", "{}", Selector("button", "New", "n:id/new", listOf(800, 900, 999, 999), 0, true), homeA, editorA),
        RouteStep("phone_type_text", """{"text":"{1}"}""", Selector("edit", "", "n:id/body", listOf(0, 100, 999, 900), 0, true), editorA, Anchors("com.notes", emptyList())),
    )
    fun route(steps: List<RouteStep> = this.steps) = Route("r1", "It's in the memo", 1, listOf("com.notes"), emptyMap(), steps, lastUsedMs = 0)
    fun screen() = PagedScreen(mapOf("home" to home, "editor" to editor)).apply { links["home" to "New"] = "editor" }
}

/** The playback is the same as in the loop: the action passes through the execution entrance, the same guard, confirmation level and record. */
internal fun replayerOn(d: ToolDispatcher, sink: RunSink, gate: suspend () -> Unit = {}) =
    Replayer(d, ActionExecutor(d, OperationGuards(), ConfirmationGate(), gate, ActionRecorder(sink)), gate = gate, sink = sink)

class ReplayerTest {
    private fun replayer(s: ScreenPort, sink: RunSink = Events(), gate: suspend () -> Unit = {}) = toolDispatcher(s).also { it.captureTargets = true }.let { d ->
        replayerOn(d, sink, gate)
    }

    @Test fun completesWhenAllAnchorsMatch() = runTest {
        val s = Notes.screen(); val sink = Events()
        val out = replayer(s, sink).run(RouteChoice(Notes.route(), listOf("It's a nice day")))
        assertEquals(ReplayOutcome.Completed(3), out)
        assertEquals(listOf("It's a nice day"), s.typed)
        assertEquals(listOf("New"), s.taps)
        val replays = sink.all.filterIsInstance<RunEvent.Replay>()
        assertEquals(3, replays.size); assertTrue(replays.all { it.matched })
        // The playback action also leaves a record of the route and the tool results match the call with the id
        val targets = sink.all.filterIsInstance<RunEvent.ActionTarget>()
        assertEquals(3, targets.size)
        assertTrue(targets.all { t -> sink.all.filterIsInstance<RunEvent.ToolResult>().any { it.callId == t.callId && it.source == "replay" } })
    }

    @Test fun divergesOnMissingAnchor() = runTest {
        val s = Notes.screen()
        s.pages["home"] = listOf(Notes.home[1], ui("@e4", "text", "Login", listOf(0, 0, 999, 60), clickable = false))
        val out = replayer(s).run(RouteChoice(Notes.route(), listOf("x weather"))) as ReplayOutcome.Diverged
        assertEquals(1, out.done)
        assertFalse(out.executed)
        // Page and record mismatch: the problem with the route itself is not right once
        assertFalse(out.blocked)
        assertTrue(s.taps.isEmpty()); assertTrue(s.typed.isEmpty())
    }

    @Test fun stopsWhenTargetNotUnique() = runTest {
        // The anchor is all in place, but there are two "new" (like the button for another contact in the list): no point to be taken
        val s = Notes.screen()
        s.pages["home"] = Notes.home + ui("@e9", "button", "New", listOf(820, 880, 999, 980), rid = "n:id/new")
        val out = replayer(s).run(RouteChoice(Notes.route(), listOf("It's a nice day")))
        assertTrue(out is ReplayOutcome.Diverged); assertEquals(1, out.done)
        assertTrue(s.taps.isEmpty())
    }

    @Test fun stopsBeforeIrreversible() = runTest {
        val s = Notes.screen()
        s.pages["home"] = Notes.home + ui("@e5", "button", "Submission of orders", listOf(0, 900, 300, 999), rid = "n:id/send")
        val steps = Notes.steps.take(1) + RouteStep("phone_tap", "{}", Selector("button", "Submission of orders", "n:id/send", listOf(0, 900, 300, 999), 0, true), Notes.homeA, Notes.editorA)
        val out = replayer(s).run(RouteChoice(Notes.route(steps), listOf("x")))
        assertEquals(ReplayOutcome.StoppedForConfirmation(1), out)
        assertTrue(s.taps.isEmpty())
    }

    @Test fun typedTextOnlyFromRouteOrGoal() = runTest {
        val s = Notes.screen()
        val steps = Notes.steps + RouteStep("phone_type_text", """"text": "Standing word"""", Notes.steps[2].target, Anchors("com.notes", listOf("New Notes")), Anchors("com.notes", emptyList()))
        val out = replayer(s).run(RouteChoice(Notes.route(steps), listOf("We'll climb the mountain on weekends")))
        assertEquals(ReplayOutcome.Completed(4), out)
        // The words received by the port are from two sources: the slot value (from this original phrase) and the fixed text in the route
        assertEquals(listOf("We'll climb the mountain on weekends", "Fixed Word"), s.typed)
    }

    @Test fun slotNamedTargetResolvedFromNewGoal() = runTest {
        val s = Notes.screen()
        s.pages["home"] = Notes.home + ui("@e6", "button", "Shopping", listOf(0, 200, 999, 260), rid = "n:id/folder") +
            ui("@e7", "button", "Work", listOf(0, 260, 999, 320), rid = "n:id/folder")
        s.links["home" to "Work"] = "editor"
        val steps = Notes.steps.take(1) + RouteStep("phone_tap", "{}", Selector("button", "{1}", "n:id/folder", listOf(0, 200, 999, 260), 0, true), Notes.homeA, Notes.editorA)
        val route = Route("r2", "Open folders", 1, listOf("com.notes"), emptyMap(), steps, lastUsedMs = 0)
        assertEquals(ReplayOutcome.Completed(2), replayer(s).run(RouteChoice(route, listOf("Work"))))
        assertEquals(listOf("Work"), s.taps)
    }

    @Test fun divergesWhenActionHasNoEffect() = runTest {
        val s = Notes.screen()
        s.links.clear() // The new one didn't work, the anchor didn't show up
        val out = replayer(s).run(RouteChoice(Notes.route(), listOf("x")))
        assertTrue(out is ReplayOutcome.Diverged); assertEquals(1, out.done)
        // It's lit, but it's not seen the changes expected: it's a return that the model knows that this is already done
        assertTrue((out as ReplayOutcome.Diverged).executed)
        // The pages are parked, but there's no change in expectations: the route is not right
        assertFalse(out.blocked)
        assertEquals(listOf("New"), s.taps)
    }

    @Test fun placeholderInAnyStringArgIsFilledOrRefused() = runTest {
        val s = Notes.screen()
        val bad = listOf(RouteStep("phone_launch_app", """{"package":"{2}"}""", null, Anchors(null, emptyList()), Notes.homeA))
        val out = replayer(s).run(RouteChoice(Notes.route(bad), listOf("x")))
        assertTrue(out is ReplayOutcome.Diverged); assertEquals(null, s.pkg)
        val ok = listOf(RouteStep("phone_launch_app", """{"package":"{1}"}""", null, Anchors(null, emptyList()), Notes.homeA))
        assertEquals(ReplayOutcome.Completed(1), replayer(s).run(RouteChoice(Notes.route(ok), listOf("com.notes"))))
        assertEquals("com.notes", s.pkg)
        val nested = listOf(RouteStep("phone_swipe", """{"startX":{"v":"{1}"}}""", null, Anchors(null, emptyList()), Notes.homeA))
        assertTrue(replayer(s).run(RouteChoice(Notes.route(nested), listOf("1"))) is ReplayOutcome.Diverged)
    }

    @Test fun gateBeforeReadAndProtectedPageSeenHidden() = runTest {
        val s = Notes.screen()
        val out = replayer(s, gate = { s.log += "gate" }).run(RouteChoice(Notes.route(), listOf("It's a nice day")))
        assertEquals(ReplayOutcome.Completed(3), out)
        assertEquals("gate", s.log.first())
        // We'll pass the level and read the screen
        assertEquals(3, s.log.windowed(2).count { it == listOf("gate", "read") })

        val p = Notes.screen().apply { protectedPage = "home" }
        val hidden = replayer(p).run(RouteChoice(Notes.route(), listOf("x"))) as ReplayOutcome.Diverged
        assertEquals("a protected page", hidden.seen)
    }

    @Test fun stableRefsTranslatedToPortRefs() = runTest {
        // Stable number is on: the model number is returned (the desktop has a few first) by clicking on the port number to be translated back to this screen by the distributor
        val s = Notes.screen().apply {
            pages["launcher"] = listOf(ui("@e1", "text", "Desktop", listOf(0, 0, 999, 60), clickable = false), ui("@e2", "button", "Camera", listOf(0, 100, 200, 200)))
        }
        val sink = Events()
        val d = toolDispatcher(s, stableRefs = true).also { it.captureTargets = true }
        d.execute(com.wangzan101.ultronpro.core.model.Part.ToolCall("o", "phone_observe", "{}"))
        val out = replayerOn(d, sink)
            .run(RouteChoice(Notes.route(), listOf("The weather is good today")))
        assertEquals(ReplayOutcome.Completed(3), out)
        assertEquals(listOf("New"), s.taps)
        assertEquals(listOf("It's a nice day"), s.typed)
        // Both sets of numbers in the running log: model numbers are not port numbers
        val tap = sink.all.filterIsInstance<RunEvent.ToolResult>().single { it.tool == "phone_tap" && it.source == "replay" }
        assertTrue(tap.resultJson, "\"portRef\":\"@e2\"" in tap.resultJson)
    }

    private fun linkRoute() = Notes.route(listOf(
        RouteStep("phone_open_link", """{"uri":"notes://new","package":"com.notes"}""", null, Anchors(null, emptyList()), Notes.editorA),
    ))

    private class LinkScreen(val result: ActionResult) : ScreenPort by Notes.screen() {
        var opened = 0
        override suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult { opened++; return result }
    }

    // The link in the route is not in the reference at this time: no, it's not in the file
    @Test fun linkNoLongerAllowedStopsBeforeOpening() = runTest {
        val s = LinkScreen(ActionResult.Ok(changed = true))
        val d = toolDispatcher(s, deepLinks = true).also { it.captureTargets = true }
        val out = replayerOn(d, Events()).run(RouteChoice(linkRoute(), emptyList()))
        assertTrue(out is ReplayOutcome.Diverged)
        assertFalse((out as ReplayOutcome.Diverged).executed)
        assertEquals(0, s.opened)
    }

    // The lock-up cycle occurred during the waiting period: the route was no longer credible and the model was returned without implementation
    @Test fun lockCycleDuringWaitDivergesBeforeAnyStep() = runTest {
        val s = Notes.screen()
        val out = replayer(s, gate = { throw com.wangzan101.ultronpro.core.safety.gate.ScreenRecoveryRequired() })
            .run(RouteChoice(Notes.route(), listOf("x")))
        assertTrue(out is ReplayOutcome.Diverged)
        assertEquals(0, (out as ReplayOutcome.Diverged).done)
        assertFalse(out.executed)
        assertTrue(s.taps.isEmpty()); assertTrue(s.typed.isEmpty())
    }

    @Test fun targetRestoreFailureReturnsToModelBeforeAnyStep() = runTest {
        val s = Notes.screen()
        val message = "Could not reopen com.notes."
        val out = replayer(s, gate = { throw TargetAppRestoreFailed("com.notes", message) })
            .run(RouteChoice(Notes.route(), listOf("x"))) as ReplayOutcome.Diverged
        assertEquals(0, out.done)
        assertFalse(out.executed)
        assertEquals("target_app_restore_failed", out.error)
        assertEquals(message, out.seen)
        assertTrue(s.taps.isEmpty())
    }

    // It was denied before the execution (other task was App): executed was faked and the wrong code was given to the model
    @Test fun preExecutionRejectionIsNotExecuted() = runTest {
        val s = LinkScreen(ActionResult.Failed("app_in_use_by_other_task"))
        val d = toolDispatcher(s, deepLinks = true).also { it.captureTargets = true; it.allowLinks(listOf(Link("New Note", "notes://new", "com.notes"))) }
        val out = replayerOn(d, Events()).run(RouteChoice(linkRoute(), emptyList()))
        out as ReplayOutcome.Diverged
        assertFalse(out.executed)
        assertEquals("app_in_use_by_other_task", out.error)
        assertEquals(1, s.opened)
    }

    // (a) Refusal to execute prior to environmental reasons (the user is waiting for time with this App, other tasks are being used, pre-action users are being plugged): this step has not been done, without indicating that the route is not right;
    // If the App does not install this type of software, it will not be good for itself, and it will still not be considered suitable.
    @Test fun environmentalRejectionsAreBlockedNotMisses() = runTest {
        for ((code, blocked) in listOf("app_in_use_by_user" to true, "app_wait_timed_out" to true, "skipped_for_new_message" to true, "app_not_found" to false)) {
            val s = Notes.screen()
            val busy = object : ScreenPort by s {
                override suspend fun openApp(packageName: String, cold: Boolean): ActionResult = ActionResult.Failed(code)
            }
            val out = replayer(busy).run(RouteChoice(Notes.route(), listOf("It's a nice day"))) as ReplayOutcome.Diverged
            assertEquals(code, 0, out.done)
            assertFalse(code, out.executed)
            assertEquals(code, blocked, out.blocked)
            assertTrue(s.taps.isEmpty())
        }
    }

    // Users take over the moving screen halfway: enforce the entrance to refuse to return, release the return model (environmental reasons), and leave it out of the ordinary
    @Test fun manualTakeoverIsBlockedNotACrash() = kotlinx.coroutines.runBlocking {
        val s = Notes.screen().apply { page = "home"; pkg = "com.notes" }
        val control = com.wangzan101.ultronpro.core.run.ManualControl()
        var reads = 0
        val taken = object : ScreenPort by s {
            // When you replay the screen to check this step, the user requests to take over (take over after reading, return it)
            override suspend fun snapshot(): ScreenSnapshot = s.snapshot().also {
                if (++reads == 1) {
                    kotlin.concurrent.thread { kotlinx.coroutines.runBlocking { control.begin(); control.end() } }
                    while (control.state.value == com.wangzan101.ultronpro.core.run.ManualControl.State.Automatic) Thread.sleep(5)
                }
            }
        }
        val d = toolDispatcher(taken).also { it.captureTargets = true; it.manualControl = control }
        val out = replayerOn(d, Events()).run(RouteChoice(Notes.route(listOf(Notes.steps[1])), emptyList())) as ReplayOutcome.Diverged
        assertEquals(0, out.done)
        assertEquals(com.wangzan101.ultronpro.core.run.ManualControl.CHANGED, out.error)
        assertTrue(out.blocked)
        assertTrue(s.taps.isEmpty())
    }

    // The page was still changing and checking it out: when it stabilized and reread it, it went down as usual
    @Test fun changingPageIsReadAgainAfterSettling() = runTest {
        val s = Notes.screen()
        var stable = false
        val loading = object : ScreenPort by s {
            override suspend fun snapshot(): ScreenSnapshot = s.snapshot().let {
                if (!stable && s.page == "home") it.copy(elements = it.elements.take(1), changedDuringRead = true) else it
            }
            override suspend fun waitStable(timeoutMs: Long): Boolean { stable = true; return true }
        }
        val out = replayer(loading).run(RouteChoice(Notes.route(), listOf("It's a nice day")))
        assertEquals(ReplayOutcome.Completed(3), out)
        assertTrue(stable)
        assertEquals(listOf("New"), s.taps)
    }

    // The pages are still changing (animation, running lights, etc.) and not right: no judgment, depending on environmental reasons (too many times in a row, RouteReplay is disabled)
    @Test fun pageStillLoadingBeforeActionIsBlocked() = runTest {
        val s = Notes.screen()
        s.pages["home"] = listOf(Notes.home[1], ui("@e4", "text", "Login", listOf(0, 0, 999, 60), clickable = false))
        val loading = object : ScreenPort by s {
            override suspend fun snapshot() = s.snapshot().copy(changedDuringRead = true)
        }
        val out = replayer(loading).run(RouteChoice(Notes.route(), listOf("x weather"))) as ReplayOutcome.Diverged
        assertEquals(1, out.done)
        assertFalse(out.executed)
        assertTrue(out.blocked)
        assertTrue(s.taps.isEmpty()); assertTrue(s.typed.isEmpty())
    }
}
