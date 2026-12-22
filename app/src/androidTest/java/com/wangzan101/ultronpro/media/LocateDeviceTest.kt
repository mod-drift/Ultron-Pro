package com.wangzan101.ultronpro.media

import com.wangzan101.ultronpro.runAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.SETTINGS
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.screen.vision.VisionService
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

/**
 * phone_find_visually read-only browse system settings on the Agent virtual screen (requires built-in assistant and accessibility services).
 * No real image model: the visual path is modelled in scripts, and the frame is calculated by the coordinates of the line "WLAN" in the control tree.
 */
@RunWith(AndroidJUnit4::class)
class LocateDeviceTest {
    private var agent: DeviceSupport.Agent? = null

    @After
    fun tearDown() {
        agent?.release()
    }

    /** A visual model that gives fixed answers in turn. */
    private class ScriptedVision(vararg answers: String, verified: Boolean = true) : ChatModel {
        override val capabilities = Capabilities(toolCalls = false, vision = true, contextTokens = 32_000, reasoning = false, groundingVerified = verified)
        private val answers = ArrayDeque(answers.toList())
        var asked = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            asked++
            return ModelReply(listOf(Part.Text(answers.removeFirst())), StopReason.EndTurn, null)
        }
    }

    private fun DeviceSupport.Agent.snapUntil(test: (ScreenSnapshot) -> Boolean): ScreenSnapshot = runBlocking {
        val end = System.currentTimeMillis() + 5_000
        var s = screen.snapshot()
        while (!test(s) && System.currentTimeMillis() < end) {
            Thread.sleep(200)
            s = screen.snapshot()
        }
        assertTrue("screen never matched: ${s.elements.map { it.name }}", test(s))
        s
    }

    private fun openSettingsHome(): Pair<DeviceSupport.Agent, ScreenSnapshot> {
        DeviceSupport.resetScreens()
        val a = DeviceSupport.newAgent().also { agent = it }
        val r = runBlocking { a.screen.openApp(SETTINGS) }
        assertTrue("openApp: $r", r is ActionResult.Ok)
        val home = a.snapUntil { s -> s.elements.any { it.name.trim() == "WLAN" } }
        // The transition animation is over, two screenshots are right
        Thread.sleep(1_000)
        return a to home
    }

    private fun ToolDispatcher.run(name: String, args: String): JsonObject =
        runBlocking { runAction(Part.ToolCall("d", name, args)).content }

    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    private fun tapAndExpectWlanPage(a: DeviceSupport.Agent, d: ToolDispatcher, r: JsonObject) {
        val tap = d.run("phone_tap", """{"ref":"${r.s("ref")}","snapshotId":"${r.s("snapshotId")}"}""")
        assertEquals(tap.toString(), "true", tap.s("ok"))
        a.snapUntil { s -> s.elements.any { it.role == "Switch" } }
    }

    @Test
    fun treePathFindsWlan() {
        val (a, _) = openSettingsHome()
        val model = ScriptedVision()
        val d = toolDispatcher(a.screen, vision = VisionService(model, BitmapImageOps))
        val r = d.run("phone_find_visually", """{"target":"WLAN","text":"WLAN"}""")
        assertEquals(r.toString(), "true", r.s("found"))
        assertEquals("elements", r.s("source"))
        assertEquals("Controls without asking for visual models in tree hits", 0, model.asked)
        tapAndExpectWlanPage(a, d, r)
    }

    @Test
    fun visionPathTapsWlan() {
        val (a, home) = openSettingsHome()
        val row = home.elements.first { it.name.trim() == "WLAN" }.bounds
        // 0-999 for screen-reading 0-1000 for modeling
        val box = row.map { (it * 1000 / 999.0).roundToInt() }
        val model = ScriptedVision("""{"bbox_2d": [${box.joinToString(", ")}], "seen": "WLAN"}""", "Yes")
        val d = toolDispatcher(a.screen, vision = VisionService(model, BitmapImageOps))
        // No text: no control tree
        val r = d.run("phone_find_visually", """"target": "WLAN line"""")
        assertEquals(r.toString(), "true", r.s("found"))
        assertEquals("vision", r.s("source"))
        assertEquals(2, model.asked)
        tapAndExpectWlanPage(a, d, r)
    }

    @Test
    fun unverifiedVisionNeedsSecondLook() {
        val (a, home) = openSettingsHome()
        val row = home.elements.first { it.name.trim() == "WLAN" }.bounds
        val box = """{"bbox_2d": [${row.map { (it * 1000 / 999.0).roundToInt() }.joinToString(", ")}], "seen": "WLAN"}"""
        // The positioning level was not verified: check it out once and twice
        val model = ScriptedVision(box, "Yes", box, "Yes", verified = false)
        val d = toolDispatcher(a.screen, vision = VisionService(model, BitmapImageOps))
        val r = d.run("phone_find_visually", """"target": "WLAN line"""")
        assertEquals(r.toString(), "true", r.s("found"))
        assertEquals(4, model.asked)
        tapAndExpectWlanPage(a, d, r)
    }
}
