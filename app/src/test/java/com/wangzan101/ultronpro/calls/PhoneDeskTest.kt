package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.frontdesk.DeskToolSet
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneDeskTest {
    /** Write down what was asked and how many times it was withdrawn; [reply] The simulated host replied (in the notification or in the conversation). */
    private class FakeAsk(var reach: OwnerReach = OwnerReach.Notified) : OwnerAsk {
        val questions = mutableListOf<String>()
        var cancels = 0
        private var onReply: ((String) -> Unit)? = null

        override fun ask(question: String, onReply: (String) -> Unit): OwnerReach {
            if (reach == OwnerReach.Unreachable) return reach
            questions += question
            this.onReply = onReply
            return reach
        }

        override fun cancel() {
            cancels++
        }

        /** The late reply is sent in, whether or not you are withdrawing: ignores the PhoneDesk. */
        fun reply(text: String) = onReply!!.invoke(text)
    }

    /** Hint given to the model;[ended] is left to be decided by testing. */
    private class FakeCues(var accept: Boolean = true) {
        val sent = mutableListOf<String>()
        val ended = mutableListOf<(Boolean) -> Unit>()
        val context = mutableListOf<String>()
        fun cue(text: String, end: (Boolean) -> Unit): Boolean {
            if (!accept) return false
            sent += text
            ended += end
            return true
        }
        fun context(text: String): Boolean {
            if (!accept) return false
            context += text
            return true
        }
    }

    private fun args(question: String) = buildJsonObject { put("question", question) }
    private fun JsonObject.status() = getValue("status").jsonPrimitive.content
    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    @Test fun phoneHasOnlyAskOwner() = runBlocking {
        assertEquals(setOf(DeskTools.ASK_OWNER), DeskTools.specs(DeskToolSet.Phone).map { it.getValue("name").jsonPrimitive.content }.toSet())
        val ask = FakeAsk()
        val desk = PhoneDesk({ null }, ask)
        for (name in listOf(DeskTools.DISPATCH, DeskTools.ADD, DeskTools.ANSWER, DeskTools.CANCEL, "web_search", "check_tasks", "send_dtmf")) {
            assertEquals(name, "unsupported", desk.execute(name, buildJsonObject { put("words", "Get me a seat"); put("title", "x") }).status())
        }
        assertTrue(ask.questions.isEmpty())
    }

    @Test fun askOwnerReturnsImmediatelyAndRelaysReplyAsACueNotVerbatim() = runBlocking {
        val ask = FakeAsk()
        val cues = FakeCues()
        val desk = PhoneDesk({ null }, ask, cues::cue)
        val result = withTimeout(1_000) { desk.execute(DeskTools.ASK_OWNER, args("They asked if they could change it to Sunday")) }
        assertEquals("asked", result.status())
        assertTrue(result.text("next").startsWith("Tell the caller you are checking"))
        assertEquals(listOf("They asked if they could change it to Sunday"), ask.questions)
        assertTrue(cues.sent.isEmpty())
        ask.reply("Sunday, too. After 2:00 p.m")
        // The model was given with a hint: to take the master's words, to mark it not, not to read it, to be reproduced by the model
        val cue = cues.sent.single()
        assertTrue(cue.contains("Sunday, too. After 2:00 p.m"))
        assertTrue(cue.startsWith(PhoneDesk.CUE_MARK))
    }

    @Test fun secondAskWhilePendingIsBusy() = runBlocking {
        val ask = FakeAsk()
        val desk = PhoneDesk({ null }, ask, FakeCues()::cue)
        assertEquals("asked", desk.execute(DeskTools.ASK_OWNER, args("First question")).status())
        assertEquals("busy", desk.execute(DeskTools.ASK_OWNER, args("Second question")).status())
        assertEquals(listOf("First question"), ask.questions)
        ask.reply("Okay")
        // You can ask me when you get back
        assertEquals("asked", desk.execute(DeskTools.ASK_OWNER, args("Third question")).status())
    }

    @Test fun dtmfStillHandledByBridge() {
        assertEquals(CallToolRoute.Dtmf, callToolRoute(VolcRealtimeProtocol.DTMF_FUNCTION))
        assertEquals(CallToolRoute.Desk, callToolRoute(DeskTools.ASK_OWNER))
        // User's front-office tool, and the name is all in PhoneDesk, and it's back in unsupported, never go to the user-office implementer
        assertEquals(CallToolRoute.Desk, callToolRoute(DeskTools.DISPATCH))
        assertEquals(CallToolRoute.Desk, callToolRoute("dial_number"))
    }

    @Test fun callEndCancelsOwnerAsk() = runBlocking {
        val ask = FakeAsk()
        val cues = FakeCues()
        val unrelayed = mutableListOf<String>()
        val desk = PhoneDesk({ null }, ask, cues::cue) { unrelayed += it }
        desk.execute(DeskTools.ASK_OWNER, args("You want to add someone?"))
        desk.close()
        assertEquals(1, ask.cancels)
        ask.reply("Add")
        assertTrue(cues.sent.isEmpty())
        assertTrue(unrelayed.isEmpty())
        assertEquals("unavailable", desk.execute(DeskTools.ASK_OWNER, args("Hello?")).status())
        assertEquals(listOf("You want to add someone?"), ask.questions)
    }

    @Test fun askWithoutAReachableOwnerSaysSoAndFreesTheSlot() = runBlocking {
        val ask = FakeAsk(OwnerReach.Unreachable)
        val desk = PhoneDesk({ null }, ask)
        assertEquals("unavailable", desk.execute(DeskTools.ASK_OWNER, args("Can you pay the down payment?")).status())
        ask.reach = OwnerReach.Notified
        assertEquals("asked", desk.execute(DeskTools.ASK_OWNER, args("Can you pay the down payment?")).status())
        assertEquals("invalid_arguments", PhoneDesk({ null }, FakeAsk()).execute(DeskTools.ASK_OWNER, args("  ")).status())
    }

    @Test fun aQuestionThatOnlyReachedTheConversationTellsTheCallerToExpectAFollowUp() = runBlocking {
        // The question of whether to send a notice is not available
        val desk = PhoneDesk({ null }, FakeAsk(OwnerReach.InConversation))
        val result = desk.execute(DeskTools.ASK_OWNER, args("What time is it?"))
        assertEquals("asked", result.status())
        assertTrue(result.text("next").contains("get back to them"))
    }

    @Test fun cutReplyIsResentOnceThenHeldForTheNextAskAndLoggedIfNeverRelayed() = runBlocking {
        val ask = FakeAsk()
        val cues = FakeCues()
        val unrelayed = mutableListOf<String>()
        val desk = PhoneDesk({ null }, ask, cues::cue) { unrelayed += it }
        desk.execute(DeskTools.ASK_OWNER, args("What time is it?"))
        ask.reply("Seven o'clock")
        cues.ended.single().invoke(false)
        assertEquals(2, cues.sent.size)
        cues.ended[1].invoke(false)
        assertEquals(2, cues.sent.size)
        // I didn't say anything twice: keep it. The model is next time it's asked for information
        val held = desk.execute(DeskTools.ASK_OWNER, args("Has the master returned?"))
        assertEquals("owner_replied", held.status())
        assertEquals("Seven o'clock", held.text("reply"))
        assertEquals(listOf("What time is it?"), ask.questions)
        assertTrue(unrelayed.isEmpty())

        // You're not staying until you say it
        desk.execute(DeskTools.ASK_OWNER, args("How many?"))
        ask.reply("Four")
        cues.ended.last().invoke(true)
        desk.close()
        assertTrue(unrelayed.isEmpty())
    }

    @Test fun withoutACueInputTheReplyWaitsForTheNextAskOrGoesToTheTranscript() = runBlocking {
        // Protocol does not have text input (cue returns false) that allows the model to return to: do not try again, leave it to the next request; log the call record before it is taken off by the hangup
        val ask = FakeAsk()
        val cues = FakeCues(accept = false)
        val unrelayed = mutableListOf<String>()
        val desk = PhoneDesk({ null }, ask, cues::cue) { unrelayed += it }
        desk.execute(DeskTools.ASK_OWNER, args("You want a room?"))
        ask.reply("Don't")
        assertTrue(cues.sent.isEmpty())
        assertTrue(unrelayed.isEmpty())
        desk.close()
        assertEquals(listOf("Don't"), unrelayed)
    }

    @Test fun withoutCuesTheModelIsToldToCollectTheReplyAndReAskingCollectsIt() = runBlocking {
        // The protocol for which no hint is received: the response will not be made by itself. The results of the call and the hints will be asked to go back to the model again
        val ask = FakeAsk()
        val desk = PhoneDesk({ null }, ask, canCue = false)
        val asked = desk.execute(DeskTools.ASK_OWNER, args("Can we change it to Sunday?"))
        assertEquals("asked", asked.status())
        assertTrue(asked.text("next").contains("will NOT arrive by itself"))
        assertTrue(asked.text("next").contains("call ask_owner again"))
        // Not yet: not too busy to ask, but to tell it that it's waiting, and no more questions
        val waiting = desk.execute(DeskTools.ASK_OWNER, args("Can we change it to Sunday?"))
        assertEquals("still_waiting", waiting.status())
        assertEquals(listOf("Can we change it to Sunday?"), ask.questions)
        // Back: We'll get the originals and retransmit them from the model
        ask.reply("Sunday's fine")
        val replied = desk.execute(DeskTools.ASK_OWNER, args("Can we change it to Sunday?"))
        assertEquals("owner_replied", replied.status())
        assertEquals("Sunday's fine", replied.text("reply"))
        // Taking it away is a new question
        assertEquals("asked", desk.execute(DeskTools.ASK_OWNER, args("How many?")).status())
        assertEquals(listOf("Can we change it to Sunday?", "How many?"), ask.questions)
    }

    @Test fun withoutCuesAQuietQuestionAlsoSaysToCollectTheReply() = runBlocking {
        val next = PhoneDesk({ null }, FakeAsk(OwnerReach.InConversation), canCue = false)
            .execute(DeskTools.ASK_OWNER, args("What time will it arrive")).text("next")
        assertTrue(next.contains("get back to them"))
        assertTrue(next.contains("call ask_owner again"))
    }

    @Test fun cueCapableCallsKeepTheNoteWordingAndBusy() = runBlocking {
        val ask = FakeAsk()
        val desk = PhoneDesk({ null }, ask, FakeCues()::cue)
        val next = desk.execute(DeskTools.ASK_OWNER, args("What time is it?")).text("next")
        assertTrue(next.contains("will reach you as a note"))
        assertFalse(next.contains("call ask_owner again"))
        assertEquals("busy", desk.execute(DeskTools.ASK_OWNER, args("What time is it?")).status())
    }

    @Test fun thePromptsRelayRuleFollowsWhetherTheProtocolCanCue() {
        val cue = PhoneDesk.systemPrompt("Telephone rules", null, null, canCue = true)
        val noCue = PhoneDesk.systemPrompt("Telephone rules", null, null, canCue = false)
        assertTrue(cue.contains(PhoneDesk.RELAY_BY_CUE))
        assertFalse(cue.contains(PhoneDesk.RELAY_BY_ASKING))
        assertTrue(noCue.contains(PhoneDesk.RELAY_BY_ASKING))
        assertFalse(noCue.contains(PhoneDesk.RELAY_BY_CUE))
        // Which protocols are prompt: standard calls, real-time protocols with system text items; double-work dialogue protocols are only text-based, not allowed
        assertTrue(PhoneDesk.canCue(standard = true, protocol = CallVoiceProtocol.VOLC_DUPLEX))
        assertTrue(PhoneDesk.canCue(standard = false, protocol = CallVoiceProtocol.OPENAI_REALTIME))
        assertFalse(PhoneDesk.canCue(standard = false, protocol = CallVoiceProtocol.VOLC_DUPLEX))
    }

    @Test fun ownerTaskStateIsRenderedForTheDeskContext() = runBlocking {
        val state = MutableStateFlow<TaskState>(TaskState.Running(step = 3, note = "phone_call_dial"))
        val desk = PhoneDesk({ state }, FakeAsk())
        assertEquals(PhoneDesk.OWNER_TASK_PREFIX + "Ongoing", desk.ownerTaskLine())
        state.value = TaskState.WaitingInput("When?")
        assertEquals(PhoneDesk.OWNER_TASK_PREFIX + "Wait for the master to take care of it", desk.ownerTaskLine())
        // Please bring the results with you. The model will know when the protocol cannot be pushed
        assertEquals(PhoneDesk.OWNER_TASK_PREFIX + "Wait for the master to take care of it", desk.execute(DeskTools.ASK_OWNER, args("x")).text("owner_task"))
        state.value = TaskState.Cancelled
        assertEquals(PhoneDesk.OWNER_TASK_PREFIX + "Canceled", desk.ownerTaskLine())
        assertNull(PhoneDesk({ null }, FakeAsk()).ownerTaskLine())
    }

    @Test fun realtimePushesOnlyOwnerTaskChangesAsSilentContext() = runBlocking {
        val state = MutableStateFlow<TaskState>(TaskState.Running(step = 1, note = "a"))
        val cues = FakeCues()
        val desk = PhoneDesk({ state }, FakeAsk(), cues::cue, context = cues::context)
        val pushing = async { desk.pushOwnerTaskChanges() }
        yield()
        // The opening state is already in the hint; the steps in the same state are not altered
        state.value = TaskState.Running(step = 2, note = "b")
        yield()
        assertTrue(cues.context.isEmpty())
        state.value = TaskState.Succeeded("It's already been arranged")
        withTimeout(1_000) { while (cues.context.isEmpty()) yield() }
        val line = cues.context.single()
        assertTrue(line.startsWith(PhoneDesk.CUE_MARK))
        assertTrue(line.contains(PhoneDesk.OWNER_TASK_PREFIX + "Completed"))
        // Status is background, not trigger the model opening
        assertTrue(cues.sent.isEmpty())
        desk.close()
        withTimeout(1_000) { pushing.await() }
        assertFalse(pushing.isCancelled)
    }
}
