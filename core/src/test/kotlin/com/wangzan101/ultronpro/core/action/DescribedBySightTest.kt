package com.wangzan101.ultronpro.core.action

import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate
import com.wangzan101.ultronpro.core.safety.guard.OperationGuards
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.prompt.Feedback
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.testing.field
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.screen.uistate.Verification
import com.wangzan101.ultronpro.core.screen.vision.JvmTestImageOps
import com.wangzan101.ultronpro.core.screen.vision.LocScreen
import com.wangzan101.ultronpro.core.screen.vision.VisionService
import com.wangzan101.ultronpro.core.screen.vision.uiEl
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Point to the input box according to the description, but the tree cannot read this screen: look at the picture to find this box, and then check it like uploading @vN, judge it irreversible, and paste it for verification. */
class DescribedBySightTest {
    private val sink = object : RunSink { override fun event(e: RunEvent) {} }

    /** One screen (there is nothing in the default tree, that is, the tree cannot be used); record the typing received by the port. */
    private class Blind(inner: LocScreen = LocScreen()) : ScreenPort by inner {
        val calls = mutableListOf<String>()
        override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult { calls += "type $ref $text"; return ActionResult.Ok(changed = true) }
        override suspend fun typeAt(x: Int, y: Int, text: String): ActionResult {
            calls += "typeAt $x,$y $text"; return ActionResult.Ok(changed = true, verification = Verification.MATCH)
        }
        override suspend fun pressKey(keyCode: Int): ActionResult { calls += "key $keyCode"; return ActionResult.Ok() }
    }

    private fun model(vararg replies: String) = FakeModel(
        *replies.map { ModelReply(listOf(Part.Text(it)), StopReason.EndTurn, null) }.toTypedArray(), groundingVerified = false)

    private fun executor(screen: ScreenPort, vision: FakeModel) = ActionExecutor(
        toolDispatcher(screen, vision = VisionService(vision, JvmTestImageOps)), OperationGuards(), ConfirmationGate(), gate = {},
        recorder = ActionRecorder(sink))

    private suspend fun type(e: ActionExecutor, args: String) = e.run(Part.ToolCall("c", "phone_type_text", args), Origin.Model(1))

    private fun content(o: ActionOutcome): JsonObject = (o as ActionOutcome.Ran).content
    private fun JsonObject.s(k: String) = (this[k] as JsonPrimitive).content

    @Test fun blindScreenFindsTheBoxBySightAndTypesThere() = runTest {
        val screen = Blind()
        val vision = model("""{"bbox_2d":[0,880,800,940], "seen": "Input Box"}""", "Yes")
        val c = content(type(executor(screen, vision), """"element": "Leave message input box," "text": "See you tomorrow""""))
        assertEquals(c.toString(), "true", c.s("ok"))
        // Change the center of the frame of 0-999 to pixels, click and paste
        assertEquals(listOf("typeAt 432,2183. See you tomorrow"), screen.calls)
        assertEquals("true", c.s("foundBySight"))
        assertEquals("Message input box at bottom", c.s("resolvedFrom"))
        assertEquals("Input Box", c.s("seen"))
        // Just look at the chart, no supporting evidence: just show it
        assertEquals("true", c.s("unverifiedPoint"))
        assertEquals(2, vision.requests.size)
    }

    @Test fun notSeenIsReportedAndNothingIsTyped() = runTest {
        val screen = Blind()
        val c = content(type(executor(screen, model("null", "null")), """"element": "Leave message input box," "text": "See you tomorrow""""))
        assertEquals("element_not_found", c.s("error"))
        assertTrue(c.s("message"), "not_found" in c.s("message") && Feedback["described.not_seen.retry"] in c.s("message"))
        assertTrue(screen.calls.isEmpty())
    }

    @Test fun boxFoundOnASendButtonAsksBeforeSending() = runTest {
        // Unreversible: sent; sent externally must be confirmed and cannot be written directly
        val screen = Blind()
        val vision = model("""♪ "bbox_2d": [800,880,999,940], "seen": "Send" ♪""", "Yes")
        val o = type(executor(screen, vision), """"element": "Box on the bottom right," "text": "See you tomorrow"""")
        assertTrue("$o", o is ActionOutcome.Refused)
        assertEquals("confirmation_required", (o as ActionOutcome.Refused).content["error"]?.let { (it as JsonPrimitive).content })
        assertTrue(screen.calls.isEmpty())
    }

    @Test fun readableTreeWithoutAMatchDoesNotLookBySight() = runTest {
        val inner = LocScreen(List(8) { i -> uiEl("@e$i", "Setup Item $i", listOf(0, i * 100, 999, i * 100 + 80)) } +
            field("@e9", "Search", y = 900))
        val screen = Blind(inner)
        val vision = model()
        val c = content(type(executor(screen, vision), """"element": "Box": "text": "See you tomorrow""""))
        assertEquals("element_not_found", c.s("error"))
        assertTrue(c.s("message"), "phone_observe" in c.s("message"))
        assertTrue(vision.requests.isEmpty())
        assertTrue(screen.calls.isEmpty())
    }

    @Test fun namedCustomEditorInReadableTreeUsesVisualConfirmation() = runTest {
        val inner = LocScreen(List(8) { i -> uiEl("@e$i", "Setup Item $i", listOf(0, i * 100, 999, i * 100 + 80)) } +
            uiEl("@e9", "Message Input Area", listOf(0, 880, 800, 940)).copy(role = "View", editable = false))
        val screen = Blind(inner)
        val box = """♪ "bbox_2d": [KK1KT], "seen": "Input area" ♪"""
        val vision = model(box, "Yes")
        val c = content(type(executor(screen, vision), """"element": "Info Section", "text": "See you tomorrow""""))
        assertEquals(c.toString(), "true", c.s("ok"))
        assertEquals(listOf("typeAt 432,2183. See you tomorrow"), screen.calls)
        // The box is on the node of the power in the tree, and it is proof: one box and one more look, no more questions
        assertEquals(2, vision.requests.size)
    }
}
