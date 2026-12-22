package com.wangzan101.ultronpro.core.safety.gate

import com.wangzan101.ultronpro.core.action.ApprovalSettings
import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.agent.SpeedFlags
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.safety.gate.IrrevAction
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.screen.uistate.ScreenPort
import com.wangzan101.ultronpro.core.screen.uistate.ScreenSnapshot
import com.wangzan101.ultronpro.core.screen.uistate.UiElement
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.screen.vision.FRAME_A
import com.wangzan101.ultronpro.core.screen.vision.JvmTestImageOps
import com.wangzan101.ultronpro.core.screen.vision.VisionService
import com.wangzan101.ultronpro.core.screen.vision.says
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

/**
 * And the chat page of Zhang San: Title, input box, right bottom button, with a payable "transfer ¥25": there are amounts due on screen, and "orders" here are paid, and you agree to ask.
 * The button is "+" when you don't type, and the typed button becomes "Current order" (many chats App like this).
 * [snapshot] register screen reading (numbered s1, s2...), [peek] do not register (numbered p1, p2...).
 */
private class ChatScreen(var app: String = "com.chat") : ScreenPort {
    val taps = mutableListOf<String>()
    var reads = 0
    var peeks = 0
    var typed = ""
    var png: ByteArray? = null
    /** After the first few peeks, the screen cannot be read. */
    var peekFailsAfter = Int.MAX_VALUE
    /** Self-drawn interface: There is no element for reading the screen. */
    var blank = false
    /** Replace the word on the third button (such as the payment button). */
    var button: String? = null
    private fun read(id: String) = ScreenSnapshot(id, app, if (blank) emptyList() else listOf(
        UiElement("@e1", "text", "Zhang San", 500, 100, listOf(0, 0, 999, 80), null, false, false, false),
        UiElement("@e2", "edit", typed.ifEmpty { "Send Message" }, 400, 2300, listOf(0, 900, 790, 999), null, true, true, false, hint = typed.isEmpty()),
        UiElement("@e3", "button", button ?: if (typed.isEmpty()) "+" else "Submission of orders", 950, 2300, listOf(800, 900, 990, 990), null, true, false, false),
        UiElement("@e4", "text", "Transfer ¥25", 500, 1000, listOf(0, 400, 600, 460), null, false, false, false),
    ), 1080, 2400)
    override suspend fun snapshot(): ScreenSnapshot = read("s${++reads}")
    override suspend fun peek(): ScreenSnapshot {
        if (peeks >= peekFailsAfter) throw IllegalStateException("screen unreadable")
        return read("p${++peeks}")
    }
    override suspend fun screenshotPng(): ByteArray? = png
    override suspend fun tapRef(ref: String, snapshotId: String): ActionResult { taps += ref; return ActionResult.Ok(changed = true) }
    override suspend fun tapXY(x: Int, y: Int): ActionResult { taps += "$x,$y"; return ActionResult.Ok(changed = true) }
    override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult { typed = text; return ActionResult.Ok(changed = true) }
    override suspend fun clearText(ref: String?, snapshotId: String?) = ActionResult.Ok()
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean) = ActionResult.Ok()
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = ActionResult.Ok()
    override suspend fun back() = ActionResult.Ok()
    override suspend fun pressKey(keyCode: Int) = ActionResult.Ok()
    override suspend fun openApp(packageName: String, cold: Boolean) = ActionResult.Ok()
    override suspend fun waitStable(timeoutMs: Long) = true
    override suspend fun listApps() = listOf("com.chat" to "Chat")
}

private class ListSink : RunSink {
    val events = mutableListOf<RunEvent>()
    override fun event(e: RunEvent) { events += e }
}

private var seq = 0
private fun call(name: String, args: String = "{}") = Part.ToolCall("g${++seq}", name, args)
private fun tools(vararg c: Part.ToolCall) = ModelReply(c.toList(), StopReason.ToolUse, null)
private const val DONE = "It's ready"
private val OBSERVE get() = tools(call("phone_observe"))
private val FINISH get() = com.wangzan101.ultronpro.core.testing.answerReply("It's ready")
private val TYPE get() = tools(call("phone_type_text", """"text": "See you tomorrow," "ref": "@e2", "snapshotId": "s1""""))
private fun tapSend(snapshot: String = "s1") = tools(call("phone_tap", """{"ref":"@e3","snapshotId":"$snapshot"}"""))
private fun ask(action: String = "order", target: String = " Zhang San ", content: String = "See you tomorrow") =
    tools(call("request_confirmation", """{"action":"$action","target":"$target","content":"$content","amount":"¥25","app":"com.chat"}"""))
private fun failure(msg: String) = tools(call("end_not_done", """{"message":"$msg"}"""))

/** The last tool result in the [i]th request. */
private fun FakeModel.result(i: Int): JsonObject =
    Json.parseToJsonElement(requests[i].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().first().content).jsonObject

private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

/** Each step calculates the response based on the conversation so far: the @vN snapshotId is random and needs to be taken from the previous tool result. */
private class StepModel(vararg steps: (List<Message>) -> ModelReply) : ChatModel {
    override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
    private val steps = steps.toMutableList()
    val results = mutableListOf<JsonObject>()
    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
        messages.lastOrNull { it.role == Role.Tool }?.parts?.filterIsInstance<Part.ToolResult>()?.firstOrNull()
            ?.let { results += Json.parseToJsonElement(it.content).jsonObject }
        return steps.removeAt(0)(messages)
    }
}

private fun step(r: ModelReply): (List<Message>) -> ModelReply = { r }
private fun locate(target: String, text: String) = step(tools(call("phone_find_visually", """{"target":"$target","text":"$text"}""")))
private fun StepModel.tapLocated(): (List<Message>) -> ModelReply = {
    val r = results.last()
    tools(call("phone_tap", """{"ref":"${r.s("ref")}","snapshotId":"${r.s("snapshotId")}"}"""))
}

@OptIn(ExperimentalCoroutinesApi::class)
class AgentLoopGateTest {
    private fun loop(m: FakeModel, s: ChatScreen, sink: RunSink = RunSink.NONE, gate: ConfirmationGate? = ConfirmationGate(), maxSteps: Int = 60) =
        AgentLoop(m, toolDispatcher(s), "BASE", maxSteps = maxSteps, sink = sink, confirmations = gate)

    @Test fun blockedWithoutConfirmation() = runTest {
        val s = ChatScreen(); val sink = ListSink()
        val m = FakeModel(OBSERVE, TYPE, tapSend(), tools(call("phone_type_text", """"text": "See you tomorrow," "pressEnter": "true"""")), failure("No, I didn't"))
        assertEquals(TaskState.Failed("No, I didn't", FailKind.GaveUp), loop(m, s, sink).run("I'll see you tomorrow"))
        assertTrue(s.taps.isEmpty())
        // The button on the model's read screen (s1) is still "+" and has become "Current order": as it stands,
        val r = m.result(3)
        assertEquals("false", r.s("ok")); assertEquals("confirmation_required", r.s("error"))
        assertEquals("order", r.s("action")); assertEquals("Submission of orders", r.s("matched"))
        assertTrue(r.s("message").startsWith("This step spends money (order), so it was not run. First call request_confirmation"))
        assertTrue(r.s("message"), "uses it up whether it succeeds or not" in r.s("message"))
        // Type and return are sent: external transmission must be confirmed and autonomous mode must not be bypassed
        val send = m.result(4)
        assertEquals("false", send.s("ok")); assertEquals("confirmation_required", send.s("error"))
        assertTrue("request_confirmation" in m.offeredTools[0])
        assertEquals(listOf("required", "required"), sink.events.filterIsInstance<RunEvent.Confirmation>().map { it.decision })
    }

    // The interface changed after the C1: read screen ( "+" changed to "Current order"), and the coordinates without target clicks are blocked
    @Test fun coordinateTapJudgedOnFreshScreen() = runTest {
        val s = ChatScreen()
        val m = FakeModel(OBSERVE, tools(call("phone_tap", """{"x":900,"y":950}""")), TYPE, tools(call("phone_tap", """{"x":900,"y":950}""")), failure("No, I didn't"))
        loop(m, s).run("t")
        assertEquals("\"+\" as usual", 1, s.taps.size)
        assertEquals("confirmation_required", m.result(4).s("error"))
        assertEquals(1, s.taps.size)
    }

    @Test fun allowedOnceAfterApproval() = runTest {
        val s = ChatScreen(); val sink = ListSink()
        val m = FakeModel(OBSERVE, TYPE, ask(), tapSend(), tapSend(), FINISH)
        val l = loop(m, s, sink)
        val run = async { l.run("I'll see you tomorrow") }
        advanceUntilIdle()
        assertEquals(TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.order, "Zhang San", "See you tomorrow", "¥25", "com.chat")), l.state.value)
        l.answerConfirmation(true)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, run.await())
        assertEquals("true", m.result(3).s("approved"))
        assertTrue("uses it up whether it succeeds or not" in m.result(3).s("message"))
        assertEquals(listOf("@e3"), s.taps)
        assertEquals("confirmation_required", m.result(5).s("error"))
        assertEquals(listOf(null, "approved", "required"), sink.events.filterIsInstance<RunEvent.Confirmation>().map { it.decision })
    }

    // C3: Agree to bind the declaration content. If you click elsewhere in the middle, it will be invalid.
    @Test fun approvalBoundToRequestAndNextAction() = runTest {
        val s = ChatScreen()
        val m = FakeModel(OBSERVE, TYPE, ask(target = "Li Siu"), tapSend(), ask(), tools(call("phone_tap", """{"x":500,"y":40}""")), tapSend(), failure("No, I didn't"))
        val l = loop(m, s)
        val run = async { l.run("t") }
        advanceUntilIdle(); l.answerConfirmation(true)
        advanceUntilIdle(); l.answerConfirmation(true)
        run.await()
        val r = m.result(4)
        assertEquals("confirmation_mismatch", r.s("error"))
        assertTrue(r.s("message"), "call request_confirmation again" in r.s("message"))
        // Second time, you click the title (leave to execute), you agree not to be invalidated, and then you send it as you wish
        assertEquals(null, m.result(7)["error"])
        assertEquals(2, s.taps.size)
    }

    @Test fun declinedReturnsErrorAndModelStops() = runTest {
        val s = ChatScreen()
        val m = FakeModel(OBSERVE, TYPE, ask(), tapSend(), ask(target = "Zhang San"), failure("The user didn't approve, no sending"))
        val l = loop(m, s)
        val run = async { l.run("I'll see you tomorrow") }
        advanceUntilIdle()
        l.answerConfirmation(false)
        assertEquals(TaskState.Failed("The user didn't approve, no sending", FailKind.GaveUp), run.await())
        assertEquals("confirmation_declined", m.result(3).s("error"))
        assertEquals("The user did not approve. Do not try this action again; report where things stand, then end.", m.result(3).s("message"))
        assertEquals("confirmation_required", m.result(4).s("error"))
        // M2: If you perform similar operations on the same App, you will not be asked any questions and will be rejected directly.
        assertEquals("confirmation_declined", m.result(5).s("error"))
        assertTrue(s.taps.isEmpty())
    }

    @Test fun blockDoesNotTripFailureCircuit() = runTest {
        val s = ChatScreen()
        val taps = listOf(800 to 900, 850 to 900, 900 to 900, 950 to 900, 800 to 950, 850 to 950)
            .map { (x, y) -> tools(call("phone_tap", """{"x":$x,"y":$y}""")) }
        val m = FakeModel(OBSERVE, TYPE, *taps.toTypedArray(), FINISH)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, loop(m, s).run("t"))
        assertTrue(s.taps.isEmpty())
        for (i in 3..8) {
            val res = m.result(i)
            assertEquals("confirmation_required", res.s("error"))
            assertFalse(res.toString(), "too_many_failures" in res.toString())
        }
    }

    @Test fun mismatchWhenDeclaredAppIsNotOnScreen() = runTest {
        val s = ChatScreen(app = "com.other")
        val m = FakeModel(OBSERVE, ask(), FINISH)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, loop(m, s).run("t"))
        assertEquals("confirmation_mismatch", m.result(2).s("error"))
        // M4: Use peek to check at the front desk, without registering the number
        assertEquals(1, s.reads)
    }

    // I1
    @Test fun paymentRequestIsRefused() = runTest {
        val s = ChatScreen()
        val m = FakeModel(OBSERVE, ask(action = "pay"), FINISH)
        val l = loop(m, s)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, l.run("t"))
        val r = m.result(2)
        assertEquals("payment_requires_takeover", r.s("error"))
        assertTrue(r.s("message"), "hand_to_user" in r.s("message"))
    }

    @Test fun payTapBlockedPointsToTakeoverOnly() = runTest {
        val s = ChatScreen().apply { button = "Immediate payment" }
        val m = FakeModel(OBSERVE, tapSend(), FINISH)
        loop(m, s).run("t")
        assertTrue(s.taps.isEmpty())
        val r = m.result(2)
        assertEquals("confirmation_required", r.s("error")); assertEquals("pay", r.s("action"))
        val msg = r.s("message")
        // There is a way to explain the payment order: don’t ask to apply for confirmation first and then make payment without using it.
        assertTrue(msg, "First call request_confirmation" !in msg)
        assertTrue(msg, "hand_to_user" in msg && "reason=payment" in msg)
        assertTrue(msg, "item" in msg && "amount" in msg && "address" in msg)
    }

    @Test fun cancelWhileWaitingConfirmation() = runTest {
        val m = FakeModel(OBSERVE, ask())
        val l = loop(m, ChatScreen())
        val run = async { l.run("t") }
        advanceUntilIdle()
        assertTrue(l.state.value is TaskState.WaitingConfirmation)
        l.cancel()
        assertEquals(TaskState.Cancelled, run.await())
        assertEquals(TaskState.Cancelled, l.state.value)
    }

    @Test fun waitingDoesNotUseSteps() = runTest {
        val s = ChatScreen()
        val l = loop(FakeModel(OBSERVE, TYPE, ask(), tapSend(), FINISH), s, maxSteps = 5)
        val run = async { l.run("t") }
        advanceUntilIdle()
        l.answerConfirmation(true)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, run.await())
        assertEquals(listOf("@e3"), s.taps)
    }

    @Test fun approvalDoesNotCarryToNextTask() = runTest {
        val s = ChatScreen()
        // I agreed to do it without sending it. I was reminded first, and I received it again
        val m = FakeModel(OBSERVE, TYPE, ask(), FINISH, FINISH, OBSERVE, tapSend("s2"), FINISH)
        val l = loop(m, s)
        val first = async { l.run("t1") }
        advanceUntilIdle()
        l.answerConfirmation(true)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, first.await())
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, l.run("t2"))
        assertTrue(s.taps.isEmpty())
        assertEquals("confirmation_required", m.result(7).s("error"))
    }

    @Test fun withoutGateNothingIsBlocked() = runTest {
        val s = ChatScreen()
        val m = FakeModel(OBSERVE, TYPE, tapSend(), ask(), FINISH)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, loop(m, s, gate = null).run("t"))
        assertEquals(listOf("@e3"), s.taps)
        assertFalse("request_confirmation" in m.offeredTools[0])
        // M5
        assertEquals("unknown_tool", m.result(4).s("error"))
    }

    // M3
    @Test fun unresolvedTapIsLoggedWithWhere() = runTest {
        val sink = ListSink()
        loop(FakeModel(OBSERVE, tools(call("phone_tap", """{"x":500,"y":500}""")), tools(call("phone_tap", """{"ref":"@e3","snapshotId":"gone"}""")), FINISH), ChatScreen(), sink).run("t")
        val logs = sink.events.filterIsInstance<RunEvent.State>().filter { it.name == "gate_unresolved" }.map { it.detail }
        assertEquals(2, logs.size)
        assertEquals("phone_tap x=500,y=500 freshRead=true", logs[0])
        assertEquals("phone_tap ref=@e3 snapshotId=gone age=unknown", logs[1])
    }

    private fun visionLoop(m: ChatModel, s: ChatScreen, vararg vision: Any, approvals: ApprovalSettings = ApprovalSettings.ASK) = AgentLoop(
        m, toolDispatcher(s, vision = VisionService(says(*vision), JvmTestImageOps)), "BASE", confirmations = ConfirmationGate(),
        approvals = approvals,
    )

    private fun lookFor(target: String) = step(tools(call("phone_find_visually", """{"target":"$target"}""")))

    // Point found in the self-drawing interface (reading screen without elements): visual model sees "send" and external transmission must be confirmed, not directly
    @Test fun locatedSendOnBlankScreenAsksBeforeSending() = runTest {
        val s = ChatScreen().apply { png = FRAME_A; blank = true }
        lateinit var m: StepModel
        m = StepModel(lookFor("Icon for the bottom right corner"), { m.tapLocated()(it) }, step(failure("Stop")))
        visionLoop(m, s, """♪ "bbox_2d": [800,900,990,990], "seen": "Send" ♪""", "Yes").run("t")
        assertEquals("vision", m.results[0].s("source"))
        assertEquals("confirmation_required", m.results[1].s("error"))
        assertTrue(s.taps.isEmpty())
    }

    // Read the screen without text, visual model, and no text: I can't see it cost anything
    @Test fun locatedTapWithNothingToJudgeRunsWithoutAsking() = runTest {
        val s = ChatScreen().apply { png = FRAME_A; blank = true }
        lateinit var m: StepModel
        m = StepModel(lookFor("Icon for the bottom right corner"), { m.tapLocated()(it) }, step(failure("Stop")))
        visionLoop(m, s, """{"bbox_2d":[800,900,990,990]}""", "Yes").run("t")
        assertEquals(1, s.taps.size)
    }

    // Find: Read the confirmed text from the drawing interface as the basis for the decision; release without irreversible words (striking)
    @Test fun locatedTapWithHarmlessSeenIsAllowed() = runTest {
        val s = ChatScreen().apply { png = FRAME_A; blank = true }
        val sink = ListSink()
        lateinit var m: StepModel
        m = StepModel(lookFor("Start button"), { m.tapLocated()(it) }, step(FINISH))
        val l = AgentLoop(m, toolDispatcher(s, vision = VisionService(says("""♪ "bbox_2d": [KK1KT], "seen": "Let's play" ♪""", "Yes"), JvmTestImageOps)),
            "BASE", sink = sink, confirmations = ConfirmationGate())
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, l.run("t"))
        assertEquals(1, s.taps.size)
        assertEquals(1, sink.events.filterIsInstance<RunEvent.State>().count { it.name == "gate_unresolved" })
    }

    // Review 2: Click on the point of the image after seeing phone_describe
    @Test fun coordinateTapAfterDescriptionIsVisionSourced() = runTest {
        val s = ChatScreen().apply { png = FRAME_A; blank = true }
        val desc = tools(call("phone_describe", """"task": "Done bottom right," "reason": "Left screen is empty""""))
        val m = FakeModel(desc, tools(call("phone_tap", """{"x":900,"y":950}""")), tools(call("phone_tap", """{x:900, KK2KT:950, target:The bottom right corner icon}""")), failure("Stop"))
        visionLoop(m, s, "[ Screen] Self-painting Page").run("t")
        val noTarget = m.result(2)
        assertEquals("invalid_arguments", noTarget.s("error")); assertTrue("target" in noTarget.s("message"))
        // I can't see how much money is needed: do it
        assertEquals(1, s.taps.size)
    }

    @Test fun coordinateTapAfterDescriptionOnNamedElementIsAllowed() = runTest {
        val s = ChatScreen().apply { png = FRAME_A }
        val desc = tools(call("phone_describe", """♪ "task": "Look at the chat object," "reason": "Certify" ♪"""))
        val m = FakeModel(OBSERVE, desc, tools(call("phone_tap", """♪ "x": "500", "y": "40", "target": "Title "Shang 3" ♪""")), FINISH)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, visionLoop(m, s, "[ Screen] Chat Page").run("t"))
        assertEquals(1, s.taps.size)
    }

    // M6: phone_find_visually found @vN is also judged according to the elements at that point
    @Test fun locatedTapIsGated() = runTest {
        val s = ChatScreen().apply { png = FRAME_A }
        lateinit var m: StepModel
        m = StepModel(step(OBSERVE), step(TYPE), locate("Submit Order Button", "Submission of orders"), { m.tapLocated()(it) }, step(failure("No, I didn't")))
        assertEquals(TaskState.Failed("No, I didn't", FailKind.GaveUp), visionLoop(m, s).run("I'll see you tomorrow"))
        assertEquals("@v1", m.results[2].s("ref"))
        assertEquals("confirmation_required", m.results[3].s("error"))
        assertEquals("order", m.results[3].s("action"))
        assertTrue(s.taps.isEmpty())
    }

    @Test fun harmlessLocatedTapIsAllowed() = runTest {
        val s = ChatScreen().apply { png = FRAME_A }
        lateinit var m: StepModel
        m = StepModel(step(OBSERVE), locate("Chat Title", "Zhang San"), { m.tapLocated()(it) }, step(FINISH))
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, visionLoop(m, s).run("t"))
        assertEquals(listOf("540,96"), s.taps)
    }

    // I can't read the screen at that point: I can't see how much money I'm paying
    @Test fun locatedTapRunsWhenScreenUnreadable() = runTest {
        val s = ChatScreen().apply { png = FRAME_A; peekFailsAfter = 1 }
        lateinit var m: StepModel
        m = StepModel(step(OBSERVE), locate("Chat Title", "Zhang San"), { m.tapLocated()(it) }, step(FINISH))
        visionLoop(m, s).run("t")
        assertEquals(1, s.taps.size)
    }

    // The declaration must be made in monetary terms (only with the consent of the money)
    @Test fun requestNeedsAmount() = runTest {
        val noAmount = tools(call("request_confirmation", """"action": "order", "target": "Hearphone", "content": "Buy a headset", "app": "com.chat""""))
        val m = FakeModel(OBSERVE, noAmount, FINISH)
        loop(m, ChatScreen()).run("t")
        val r = m.result(2)
        assertEquals("invalid_arguments", r.s("error"))
        assertTrue(r.s("message"), "amount" in r.s("message"))
    }

    // do_steps: will do the agreed step alone, and will not be used in the approval
    @Test fun approvalRejectsDoStepsUpFront() = runTest {
        val s = ChatScreen()
        val batch = tools(call("do_steps", """{"steps":[{"tool":"phone_tap","args":{"ref":"@e3","snapshotId":"s1"}},{"tool":"phone_back","args":{}}]}"""))
        val m = FakeModel(OBSERVE, TYPE, ask(), batch, tapSend(), FINISH)
        val l = AgentLoop(m, toolDispatcher(s), "BASE", confirmations = ConfirmationGate(), flags = SpeedFlags(batchSteps = true))
        val run = async { l.run("I'll see you tomorrow") }
        advanceUntilIdle()
        l.answerConfirmation(true)
        com.wangzan101.ultronpro.core.testing.assertAnswered(DONE, run.await())
        assertEquals("approved_step_first", m.result(4).s("error"))
        assertTrue(m.result(4).s("message").startsWith("Do the approved step on its own first"))
        assertEquals(listOf("@e3"), s.taps)
    }
}
