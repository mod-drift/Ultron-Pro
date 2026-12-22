package com.wangzan101.ultronpro.core.learn.replay

import com.wangzan101.ultronpro.core.action.ActionExecutor
import com.wangzan101.ultronpro.core.action.ActionRecorder
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate
import com.wangzan101.ultronpro.core.safety.guard.OperationGuards
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.screen.map.ScreenGraph
import com.wangzan101.ultronpro.core.screen.map.ScreenNode
import com.wangzan101.ultronpro.core.screen.map.Transition
import com.wangzan101.ultronpro.core.screen.map.TransitionEffect
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayerScreenMapTest {
    private val graph = ScreenGraph("com.notes", mapOf(
        "home" to ScreenNode("home", "com.notes", anchors = mapOf("Memo" to 1, "All Notes" to 1)),
        "editor" to ScreenNode("editor", "com.notes", anchors = mapOf("New Notes" to 1, "Complete" to 1)),
        "settings" to ScreenNode("settings", "com.notes", anchors = mapOf("settings" to 1),
            transitions = mapOf("s-h" to Transition("tap", "Back", TransitionEffect.NAVIGATED, "home", 1))),
    ))

    private fun replayer(s: ScreenPort, sink: RunSink = Events(), gate: suspend () -> Unit = {}) =
        toolDispatcher(s).also { it.captureTargets = true }.let { d ->
            Replayer(d, ActionExecutor(d, OperationGuards(), ConfirmationGate(), gate, ActionRecorder(sink)), gate = gate, sink = sink, graph = graph)
        }

    @Test fun completesWhenLandingOnExpectedScreen() = runTest {
        val s = Notes.screen()
        val out = replayer(s).run(RouteChoice(Notes.route(), listOf("It's a nice day")))
        assertEquals(ReplayOutcome.Completed(3), out)
    }

    @Test fun divergesWhenLandingOnWrongScreenAfterRetry() = runTest {
        val s = Notes.screen()
        // "New" and "New" went to settings
        s.pages["settings"] = listOf(ui("@e1", "text", "Settings", listOf(0, 0, 999, 60), clickable = false))
        s.links["home" to "New"] = "settings"
        val out = replayer(s).run(RouteChoice(Notes.route(), listOf("x")))
        assertTrue(out is ReplayOutcome.Diverged)
        val d = out as ReplayOutcome.Diverged
        assertEquals(1, d.done) // 2 step (dot "New") is not right
        assertTrue(d.executed) // This step has been implemented
        assertNotNull(d.screenMap)
        assertTrue(d.screenMap!!.contains("Settings"))
        assertTrue(d.screenMap!!.contains("You can go through this screen")) // The return case contains "Where do you want to put it? + Go from here."
    }
}
