package com.wangzan101.ultronpro.voicecall

import com.wangzan101.ultronpro.chat.ConversationCall
import com.wangzan101.ultronpro.core.agent.Turn as ChatTurn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceCallTranscriptTest {

    private class Harness(conversationId: String? = "conv-9") {
        var now = 1_000L
        val appended = mutableListOf<Pair<String, ChatTurn>>()
        val recorded = mutableListOf<Pair<String, ConversationCall>>()
        val transcript = VoiceCallTranscript(
            conversationId = { conversationId },
            appendTurn = { id, turn -> appended += id to turn },
            nowMillis = { now },
            callId = "call-1",
            recordCall = { id, call -> recorded += id to call },
        )
    }

    @Test
    fun `Question, answer, time`() {
        val h = Harness()
        h.transcript.onUser("How's the weather tomorrow?")
        h.now = 2_000L
        h.transcript.onAssistant("Tomorrow's the sun")
        h.transcript.onAssistant("Maximum 25 degrees")
        assertEquals(
            listOf(VoiceCallTranscript.Turn("How's the weather tomorrow?", "\n peak 25 degrees tomorrow at the Sunset", 1_000L)),
            h.transcript.turns(),
        )
    }

    @Test
    fun `One new round of user lines closes the previous round`() {
        val h = Harness()
        h.transcript.onUser("First sentence")
        h.transcript.onAssistant("Answer one")
        h.now = 5_000L
        h.transcript.onUser("Second sentence")
        h.transcript.onAssistant("Answer two")
        assertEquals(
            listOf(
                VoiceCallTranscript.Turn("First sentence", "Answer one", 1_000L),
                VoiceCallTranscript.Turn("Second sentence", "Answer two", 5_000L),
            ),
            h.transcript.turns(),
        )
    }

    @Test
    fun `The words of the assistant before the user started talking to the empty question wheel.`() {
        val h = Harness()
        h.transcript.onAssistant("Hello, I'm listening")
        assertEquals(listOf(VoiceCallTranscript.Turn("", "Hello, I'm listening", 1_000L)), h.transcript.turns())
    }

    @Test
    fun `Empty text does not enter the door`() {
        val h = Harness()
        h.transcript.onUser("")
        h.transcript.onAssistant("   ")
        assertTrue(h.transcript.turns().isEmpty())
    }

    @Test
    fun `End writing back to launch session - same storage portal as chat`() = runTest {
        val h = Harness()
        h.transcript.onUser("Take the cat to the vaccine")
        h.transcript.onAssistant("Okay, I got it")
        h.now = 3_000L
        h.transcript.onUser("And get cat food")
        h.transcript.onAssistant("Accompanied")
        h.transcript.close()
        assertEquals(2, h.appended.size)
        val (id1, t1) = h.appended[0]
        assertEquals("conv-9", id1)
        assertEquals("Take the cat to the vaccine", t1.userText)
        assertEquals("Okay, I got it", t1.outcome)
        // The line is the front desk. The one that's written, the one that's not answering, the one that's not finished
        assertEquals(com.wangzan101.ultronpro.core.agent.DeskTurn.STATUS, t1.status)
        assertEquals(1_000L, t1.atMs)
        val (id2, t2) = h.appended[1]
        assertEquals("conv-9", id2)
        assertEquals("And get cat food", t2.userText)
        assertEquals(3_000L, t2.atMs)
    }

    @Test
    fun `The last round is empty. outcome`() = runTest {
        val h = Harness()
        h.transcript.onUser("Take the cat to the vaccine")
        h.transcript.onAssistant("Okay, I got it")
        h.now = 3_000L
        h.transcript.onUser("And get cat food") // I'm hanging up on the phone. I'm not waiting to answer that
        h.transcript.close()
        assertEquals(1, h.appended.size)
        val (id, turn) = h.appended[0]
        assertEquals("conv-9", id)
        assertEquals("Take the cat to the vaccine", turn.userText)
        assertEquals("Okay, I got it", turn.outcome)
    }

    @Test
    fun `I've been asked all along, and I've been unable to write a word.`() = runTest {
        val h = Harness()
        h.transcript.onUser("Hello? Can you hear me?")
        h.transcript.close()
        assertTrue(h.appended.isEmpty())
    }

    @Test
    fun `The air-challeng doesn't write back.`() = runTest {
        val h = Harness()
        h.transcript.onAssistant("Hello, I'm listening")
        h.transcript.close()
        assertTrue(h.appended.isEmpty())
    }

    @Test
    fun `Repeat End Do Not Repeat`() = runTest {
        val h = Harness()
        h.transcript.onUser("First sentence")
        h.transcript.onAssistant("Answer")
        h.transcript.close()
        h.transcript.close()
        assertEquals(1, h.appended.size)
    }

    @Test
    fun `Do not write without initiating a session`() = runTest {
        val h = Harness(conversationId = null)
        h.transcript.onUser("First sentence")
        h.transcript.onAssistant("Answer")
        h.transcript.close()
        assertTrue(h.appended.isEmpty())
    }

    @Test
    fun `Bulk completion of caller's Accomplication Process when cancelled`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val appended = mutableListOf<String>()
        val transcript = VoiceCallTranscript(
            conversationId = { "conv-9" },
            appendTurn = { _, turn ->
                appended += turn.userText
                if (appended.size == 1) scope.cancel() // Half the call area is being evacuated
                delay(1)
            },
            nowMillis = { 7L },
        )
        transcript.onUser("First sentence")
        transcript.onAssistant("Ace")
        transcript.onUser("Second sentence")
        transcript.onAssistant("B")
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { transcript.close() }
        advanceUntilIdle()
        job.join()
        assertEquals(listOf("First sentence", "Second sentence"), appended)
    }

    @Test
    fun `I sent the mission to take the task number back on the rotation.,I'll write it without waiting for an answer.`() = runTest {
        val h = Harness()
        h.transcript.onTask("t0") // Not yet round: Ignore
        h.transcript.onUser("Make me a reservation for tomorrow night")
        h.transcript.onTask("t1")
        h.transcript.onTask("t1")
        h.transcript.onUser("Check the weather again")
        h.transcript.onTask("t2") // I'll hang up if I send them
        h.transcript.close()
        assertEquals(listOf(listOf("t1"), listOf("t2")), h.appended.map { it.second.deskTasks })
        assertEquals(listOf("Make me a reservation for tomorrow night", "Check the weather again"), h.appended.map { it.second.userText })
    }

    @Test
    fun `I'll write it every time I finish.,Not until it's hung up.,Hang up only last round`() = runTest {
        val appended = mutableListOf<String>()
        val transcript = VoiceCallTranscript(
            conversationId = { "conv-9" },
            appendTurn = { _, turn -> appended += turn.userText + "=" + turn.outcome },
            nowMillis = { 7L },
            writeScope = this,
        )
        transcript.onUser("First sentence")
        transcript.onAssistant("Ace")
        advanceUntilIdle()
        assertTrue("You're still answering this round", appended.isEmpty())
        transcript.onUser("Second sentence") // The user says the next sentence: "As soon as the last round is finished."
        advanceUntilIdle()
        assertEquals(listOf("First sentence = A"), appended)
        transcript.onUser("Third sentence") // The second sentence is not waiting for answers and no task: not writing
        transcript.onAssistant("c")
        advanceUntilIdle()
        assertEquals(listOf("First sentence = A"), appended)
        transcript.close()
        assertEquals("Hang up last round, not rewrite", listOf("First sentence = A", "Third sentence = C"), appended)
        transcript.close()
        assertEquals(2, appended.size)
    }

    @Test
    fun `Every round of the session is marked with this.`() = runTest {
        val h = Harness()
        h.transcript.onUser("What time is it?")
        h.transcript.onAssistant("Nine o'clock")
        h.transcript.close()
        assertEquals(listOf("call-1"), h.appended.map { it.second.callId })
    }

    @Test
    fun `Get a call that's not over.,Hanging up the end, cause and no talking.`() = runTest {
        val recorded = mutableListOf<ConversationCall>()
        var now = 5_000L
        val transcript = VoiceCallTranscript(
            conversationId = { "conv-9" },
            appendTurn = { _, _ -> },
            nowMillis = { now },
            writeScope = this,
            callId = "call-1",
            recordCall = { _, call -> recorded += call },
        )
        transcript.onConnected(4_000L)
        transcript.onConnected(4_500L) // Reconnected and connected: no change in the connection, no more memory
        advanceUntilIdle()
        assertEquals(listOf(ConversationCall("call-1", 4_000L)), recorded)
        transcript.onUser("Tomorrow's weather")
        transcript.onAssistant("Clear")
        now = 9_000L
        transcript.close(ConversationCall.END_IDLE)
        assertEquals(ConversationCall("call-1", 4_000L, 9_000L, ConversationCall.END_IDLE, spoke = true), recorded.last())
        assertEquals(2, recorded.size)
    }

    @Test
    fun `I remember the phone calls without saying a word.,It's marked as silent.`() = runTest {
        val h = Harness()
        h.transcript.onConnected(500L)
        h.transcript.onUser("Hello?") // No, no, no, no, no
        h.transcript.close()
        val call = h.recorded.single().second
        assertFalse(call.spoke)
        assertEquals(500L, call.startMs)
        assertEquals(ConversationCall.END_HANGUP, call.endReason)
        assertTrue(h.appended.isEmpty())
    }

    @Test
    fun `I don't remember any calls that didn't get through.`() = runTest {
        val h = Harness()
        h.transcript.close()
        assertTrue(h.recorded.isEmpty())
    }
}
