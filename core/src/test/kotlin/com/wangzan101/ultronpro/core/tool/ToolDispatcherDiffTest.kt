package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.agent.HistoryPruner
import com.wangzan101.ultronpro.core.agent.visibleReads
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.screen.vision.JvmTestImageOps
import com.wangzan101.ultronpro.core.screen.vision.VisionService
import com.wangzan101.ultronpro.core.screen.vision.says
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.testing.TOOLS
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

/** Each time the screen is read, change to the next element list (it will remain the same after reading the last one); the position of the element with the same name remains unchanged. */
private class ListScreen(private vararg val screens: List<String>) : ScreenPort by FakeScreen() {
    val calls = mutableListOf<String>()
    var protectedPage = false
    var changing = false
    var shots = 0
    override suspend fun screenshotPng(): ByteArray { shots++; return byteArrayOf(9, 9) }
    var reads = 0
    var result: ActionResult = ActionResult.Ok(changed = true)
    private fun build(i: Int) = ScreenSnapshot("p${i + 1}", "com.x", screens[minOf(i, screens.size - 1)].mapIndexed { n, name ->
        UiElement("@e${n + 1}", "button", name, 500, 100 + 150 * (name.hashCode().mod(12)), listOf(0, 0, 10, 10), null, true, true, false)
    }, 1080, 2400, protected = protectedPage, changedDuringRead = changing)
    override suspend fun snapshot(): ScreenSnapshot = build(reads++)
    override suspend fun peek(): ScreenSnapshot = build(maxOf(0, reads - 1))
    override suspend fun tapRef(ref: String, snapshotId: String): ActionResult { calls += "tapRef $ref $snapshotId"; return result }
    override suspend fun back(): ActionResult { calls += "back"; return result }
    override suspend fun waitStable(timeoutMs: Long): Boolean { calls += "waitStable $timeoutMs"; return true }
}

class ToolDispatcherDiffTest {
    private fun call(name: String, args: String = "{}") = Part.ToolCall("c1", name, args)
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private val ten = (1..10).map { "Item $it" }

    @Test fun phoneObserveDoesNotCutOffElementsAfterTwoHundred() = runTest {
        val s = ListScreen((1..240).map { "Project $it" })
        val o = toolDispatcher(s).execute(call("phone_observe")).content
        assertEquals(240, o["elements"]!!.jsonArray.size)
        assertFalse(o["truncated"]!!.jsonPrimitive.boolean)
    }

    @Test fun tapResultCarriesScreenDiff() = runTest {
        val s = ListScreen(ten, ten.filter { it != "Item 3" } + "New")
        val d = toolDispatcher(s, inlineScreen = true)
        val o = d.execute(call("phone_observe")).content
        assertEquals("p1", o.s("snapshotId"))
        val r = d.execute(call("phone_tap", """{"ref":"@e1","snapshotId":"p1"}""")).content
        assertEquals(listOf("tapRef @e1 p1", "waitStable 1500"), s.calls)
        val screen = r["screen"]!!.jsonObject
        assertFalse(screen["full"]!!.jsonPrimitive.boolean)
        assertEquals("p2", screen.s("snapshotId")); assertEquals("p1", screen.s("base"))
        assertEquals(listOf("New"), screen["added"]!!.jsonArray.map { it.jsonObject.s("name") })
        val removed = screen["removed"]!!.jsonArray.single().jsonObject
        assertEquals("@e3", removed.s("ref")); assertEquals("Item 3", removed.s("name")); assertEquals("button", removed.s("role"))
        //The number of the next action comes from this screen in screen
        d.execute(call("phone_tap", """{"ref":"@e11","snapshotId":"p2"}"""))
        assertEquals("tapRef @e10 p2", s.calls[2])
    }

    @Test fun failedActionHasNoScreen() = runTest {
        val s = ListScreen(ten).apply { result = ActionResult.Failed("no_app_open") }
        val d = toolDispatcher(s, inlineScreen = true)
        d.execute(call("phone_observe"))
        val r = d.execute(call("phone_back")).content
        assertEquals("no_app_open", r.s("error")); assertNull(r["screen"])
        assertEquals(1, s.reads)
        // Read screen tools without screen
        assertNull(d.execute(call("phone_list_elements")).content["screen"])
    }

    @Test fun sendsFullWhenBaseNotVisible() = runTest {
        val s = ListScreen(ten)
        val d = toolDispatcher(s, inlineScreen = true)
        d.execute(call("phone_observe"))
        val a = d.execute(call("phone_back")).content["screen"]!!.jsonObject
        assertFalse(a["full"]!!.jsonPrimitive.boolean)
        // The model sees no screen (s2): Full volume
        d.setVisibleObservations(setOf("p1"))
        val b = d.execute(call("phone_back")).content["screen"]!!.jsonObject
        assertTrue(b["full"]!!.jsonPrimitive.boolean)
        assertEquals(10, b["elements"]!!.jsonArray.size)
        // The previous screen (s3, full size) can be seen: another difference is issued
        d.setVisibleObservations(setOf("p3"))
        val c = d.execute(call("phone_back")).content["screen"]!!.jsonObject
        assertFalse(c["full"]!!.jsonPrimitive.boolean)
        assertEquals("p3", c.s("base"))
    }

    @Test fun sendsFullWhenLastFullScreenNotVisible() = runTest {
        // Differences are only understood by the last full-scale reading screen: when it is cut (or folded), even the last screen is full
        val s = ListScreen(ten)
        val d = toolDispatcher(s, inlineScreen = true)
        d.execute(call("phone_observe"))
        d.execute(call("phone_back"))
        d.setVisibleObservations(setOf("p2"))
        assertTrue(d.execute(call("phone_back")).content["screen"]!!.jsonObject["full"]!!.jsonPrimitive.boolean)
    }

    @Test fun flagOffHasNoScreen() = runTest {
        val s = ListScreen(ten)
        val d = toolDispatcher(s)
        d.execute(call("phone_observe"))
        assertNull(d.execute(call("phone_back")).content["screen"])
        // Port has waited for interfaces in action (resulting in unchanged): no more waiting for effects or acting
        assertEquals(listOf("back"), s.calls)
    }

    @Test fun inlineScreenIsRecallableAndRecorded() = runTest {
        val s = ListScreen(ten)
        val d = toolDispatcher(s, visionEnabled = true, recordFrames = true, inlineScreen = true)
        d.execute(call("phone_observe"))
        val r = d.execute(call("phone_back"))
        val id = r.content["screen"]!!.jsonObject.s("screenshotId")
        assertEquals("2", id)
        // Main model for visual graphics: this screen is sent with the results and looks back on the same one
        assertTrue(r.frame != null); assertTrue(r.image != null); assertEquals(listOf<Int?>(2), r.imageIds)
        assertEquals(10, r.screenElements!!.size)
        val back = d.execute(call("view_past_screens", """{"ids":[$id]}"""))
        assertEquals("true", back.content.s("ok")); assertEquals(1, back.images.size)
    }

    @Test fun inlineScreenFollowsProtectedAndPaymentRules() = runTest {
        val p = ListScreen(ten).apply { protectedPage = true }
        val d = toolDispatcher(p, visionEnabled = true, recordFrames = true, inlineScreen = true)
        val r = d.execute(call("phone_back"))
        assertNull(r.frame); assertEquals(0, p.shots)
        assertEquals("true", r.content["screen"]!!.jsonObject.s("protected"))
        //The payment page can be read and reviewed by the model
        val pay = ListScreen(listOf("Confirm payment", "¥89.00"))
        val v = toolDispatcher(pay, visionEnabled = true, recordFrames = true, inlineScreen = true)
        val b = v.execute(call("phone_back"))
        assertTrue(b.frame != null)
        assertTrue(v.keepsRecallImages())
    }

    @Test fun noFrameWithoutRecordingOrVision() = runTest {
        val s = ListScreen(ten)
        val r = toolDispatcher(s, inlineScreen = true).execute(call("phone_back"))
        assertNull(r.frame); assertEquals(0, s.shots)
        assertTrue(r.content["screen"]!!.jsonObject.containsKey("screenshotId"))
    }

    @Test fun sendsFullUnlessWholeChainVisible() = runTest {
        // Real shear: Difference before shearing line d1, d2 is cut, last full c1 is retained before line is cut, the chain is broken; the next must be fully distributed
        val s = ListScreen(ten)
        val d = toolDispatcher(s, inlineScreen = true)
        val h = mutableListOf(Message(Role.User, listOf(Part.Text("task")), Author.UltronPro))
        suspend fun step(id: String, name: String, args: String = "{}"): JsonObject {
            val c = Part.ToolCall(id, name, args)
            val r = d.execute(c).content
            h += Message(Role.Assistant, listOf(c), Author.UltronPro); h += Message(Role.Tool, listOf(Part.ToolResult(id, r.toString(), false)), Author.UltronPro)
            return r
        }
        step("c1", "phone_observe")
        (1..2).forEach { step("d$it", "phone_back") }
        // Round trip without screen pushes the cutting line past d2
        (1..4).forEach { step("w$it", "wait", """{"seconds":0.$it}""") }
        val visible = visibleReads(HistoryPruner.prune(h, TOOLS, HistoryPruner.Cut(2)))
        assertTrue("$visible", "p1" in visible && "p2" !in visible && "p3" !in visible)
        d.setVisibleObservations(visible)
        assertTrue(step("d3", "phone_back")["screen"]!!.jsonObject["full"]!!.jsonPrimitive.boolean)
        d.setVisibleObservations(visibleReads(HistoryPruner.prune(h, TOOLS, HistoryPruner.Cut(2))))
        assertFalse(step("d4", "phone_back")["screen"]!!.jsonObject["full"]!!.jsonPrimitive.boolean)
    }

    @Test fun dumpElementsIsDiffBase() = runTest {
        val s = ListScreen(ten)
        val d = toolDispatcher(s, inlineScreen = true)
        d.execute(call("phone_list_elements"))
        val screen = d.execute(call("phone_back")).content["screen"]!!.jsonObject
        assertFalse(screen["full"]!!.jsonPrimitive.boolean); assertEquals("p1", screen.s("base"))
    }

    @Test fun protectedScreenHidesElementsButPaymentScreenShowsThem() = runTest {
        val p = ListScreen(ten)
        val d = toolDispatcher(p, inlineScreen = true)
        d.execute(call("phone_observe"))
        p.protectedPage = true
        val a = d.execute(call("phone_back")).content["screen"]!!.jsonObject
        assertEquals("true", a.s("protected")); assertTrue("hand_to_user" in a.s("hint"))
        assertNull(a["elements"]); assertNull(a["added"])
        p.protectedPage = false
        // Then restart from the full amount
        assertTrue(d.execute(call("phone_back")).content["screen"]!!.jsonObject["full"]!!.jsonPrimitive.boolean)
        val pay = toolDispatcher(ListScreen(listOf("Confirm payment", "¥89.00")), inlineScreen = true)
        val b = pay.execute(call("phone_back")).content["screen"]!!.jsonObject
        assertEquals("true", b.s("full")); assertTrue(b["elements"]!!.jsonArray.isNotEmpty())
    }

    @Test fun changingScreenCarriesNote() = runTest {
        val s = ListScreen(ten).apply { changing = true }
        val screen = toolDispatcher(s, inlineScreen = true).execute(call("phone_back")).content["screen"]!!.jsonObject
        assertEquals("true", screen.s("screenChangedDuringRead")); assertTrue("Observe again" in screen.s("note"))
    }

    @Test fun evidenceSkipsRepeatedReads() = runTest {
        val s = ListScreen(ten)
        val d = toolDispatcher(s, vision = VisionService(says(), JvmTestImageOps), inlineScreen = true)
        d.execute(call("phone_observe"))
        repeat(5) { d.execute(call("phone_back")) }
        val reads = d.evidence().read(ObsKind.Read, ObsKind.Reply)
        // I read five times on the same screen
        assertEquals(1, reads.count { "Item 1" in it })
    }

    @Test fun fullScreenAfterFiveDiffs() = runTest {
        val d = toolDispatcher(ListScreen(ten), inlineScreen = true)
        d.execute(call("phone_observe"))
        fun full(r: ToolExecution) = r.content["screen"]!!.jsonObject["full"]!!.jsonPrimitive.boolean
        repeat(5) { assertFalse(full(d.execute(call("phone_back")))) }
        assertTrue(full(d.execute(call("phone_back"))))
        assertFalse(full(d.execute(call("phone_back"))))
    }
}
