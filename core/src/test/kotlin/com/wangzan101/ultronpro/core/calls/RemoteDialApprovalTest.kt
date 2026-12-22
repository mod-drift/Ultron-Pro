package com.wangzan101.ultronpro.core.calls

import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.core.run.Delivery
import com.wangzan101.ultronpro.core.run.DeliveryState
import com.wangzan101.ultronpro.core.run.Interaction
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunInbox
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationGate
import com.wangzan101.ultronpro.core.screen.vision.LocScreen
import com.wangzan101.ultronpro.core.testing.answerReply
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The main operator's mission, not next to the phone, is to ask for a dial number in the owner's channel (with "1" consenting); to ask for a time-bound mission without a call; to answer, to hang up and to ask. */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteDialApprovalTest {
    private class Calls : PhoneCallPort {
        val done = mutableListOf<String>()
        override suspend fun state() = JsonObject(emptyMap())
        override suspend fun dial(number: String, simId: String?, task: PhoneCallTask?, ownerConversationId: String?): JsonObject { done += "dial $number"; return JsonObject(emptyMap()) }
        override suspend fun answer(callId: String): JsonObject { done += "answer $callId"; return JsonObject(emptyMap()) }
        override suspend fun hangup(callId: String): JsonObject { done += "hangup $callId"; return JsonObject(emptyMap()) }
        override suspend fun takeover() = JsonObject(emptyMap())
    }

    /** The channel bound by the host: record the questions sent. */
    private class Chat : Interaction {
        val asks = mutableListOf<Delivery.Ask>()
        override val remote = true
        override suspend fun publish(ask: Delivery.Ask): DeliveryState { asks += ask; return DeliveryState.Delivered }
        override fun resolved(askId: String) = Unit
    }

    private var seq = 0
    private fun call(name: String, args: String) = ModelReply(listOf(Part.ToolCall("c${++seq}", name, args)), StopReason.ToolUse, null)
    private fun dial() = call("phone_call_dial", """{"number":"10086"}""")
    private fun FakeModel.result(i: Int): JsonObject =
        Json.parseToJsonElement(requests[i].last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().first().content).jsonObject

    private fun loop(m: FakeModel, calls: Calls, interaction: Interaction? = null) = if (interaction == null)
        AgentLoop(m, toolDispatcher(LocScreen(), phoneCalls = calls), "BASE", confirmations = ConfirmationGate())
    else AgentLoop(m, toolDispatcher(LocScreen(), phoneCalls = calls), "BASE", confirmations = ConfirmationGate(), interaction = interaction)

    private fun spec(origin: RunOrigin, attendance: Attendance) = RunSpec(RunId("r"), "Call", "th", provenance = RunProvenance(origin, attendance))

    @Test fun ownerChannelTaskAsksInTheChatAndDialsAfterOne() = runTest {
        val calls = Calls()
        val chat = Chat()
        val l = loop(FakeModel(dial(), call("phone_call_hangup", """{"call_id":"x"}"""), answerReply("Okay")), calls, chat)
        val run = async { l.run(spec(RunOrigin.Channel, Attendance.Reachable), RunInbox()) }
        runCurrent()
        assertTrue(l.state.value is TaskState.WaitingConfirmation)
        assertTrue(chat.asks.single().text, "10086" in chat.asks.single().text)
        l.answerConfirmation(true)
        runCurrent()
        // Hanging up is a call. We have to check it again
        assertTrue(l.state.value is TaskState.WaitingConfirmation)
        assertEquals(2, chat.asks.size)
        l.answerConfirmation(true)
        run.await()
        assertEquals(listOf("dial 10086", "hangup x"), calls.done)
    }

    @Test fun scheduledTaskAsksTheBoundChatOrHoldsTheCall() = runTest {
        // We tied it up: ask there, no call
        val chat = Chat()
        val asked = Calls()
        val l = loop(FakeModel(dial(), answerReply("Okay")), asked, chat)
        val run = async { l.run(spec(RunOrigin.Trigger, Attendance.Unattended), RunInbox()) }
        runCurrent()
        assertEquals(1, chat.asks.size)
        l.answerConfirmation(false)
        run.await()
        assertEquals(emptyList<String>(), asked.done)
        // There's no way to ask: don't do this. Tell the model is waiting for the pilot
        val held = Calls()
        val m = FakeModel(dial(), answerReply("Okay"))
        loop(m, held).run(spec(RunOrigin.Trigger, Attendance.Unattended), RunInbox())
        assertEquals(emptyList<String>(), held.done)
        assertEquals("approval_unavailable", m.result(1)["error"]!!.jsonPrimitive.content)
    }
}
