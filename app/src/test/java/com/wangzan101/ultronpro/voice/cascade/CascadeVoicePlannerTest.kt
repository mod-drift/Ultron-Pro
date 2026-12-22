package com.wangzan101.ultronpro.voice.cascade

import com.wangzan101.ultronpro.calls.VolcRealtimeEvent
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.frontdesk.DeskBrain
import com.wangzan101.ultronpro.core.frontdesk.ReplyContext
import com.wangzan101.ultronpro.core.model.Pcm16
import com.wangzan101.ultronpro.voice.SpeechEvent
import com.wangzan101.ultronpro.voice.SpeechSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The outsider sets the phone: the planner sets the return of each sentence, and the model returns the "no" sign without saying the entire sentence. */
@OptIn(ExperimentalCoroutinesApi::class)
class CascadeVoicePlannerTest {
    private class Listen(vararg texts: String) : (FeedRecorder) -> SpeechSession {
        private val queue = ArrayDeque(texts.toList())
        override fun invoke(feed: FeedRecorder): SpeechSession {
            feed.start()
            val text = queue.removeFirstOrNull() ?: ""
            return object : SpeechSession {
                val out = Channel<SpeechEvent>(Channel.UNLIMITED)
                override val events: Flow<SpeechEvent> = out.receiveAsFlow()
                override val live = false
                override fun release() { feed.stop(); out.trySend(SpeechEvent.Final(text)); out.close() }
                override fun cancel() { feed.cancel(); out.close() }
            }
        }
    }

    private class Brain(val answer: String) : DeskBrain {
        val replied = mutableListOf<String>()
        val heard = mutableListOf<String>()
        val remembered = mutableListOf<String>()
        override suspend fun reply(userText: String, ctx: ReplyContext) { replied += userText; ctx.say(answer) }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) { remembered += assistantText }
        override fun heard(userText: String) { heard += userText }
        override fun seed(prior: List<Turn>) {}
    }

    private class Planner(val decision: PlannedTurn) : TurnPlanner {
        val said = mutableListOf<String>()
        val prepared = mutableListOf<String>()
        override fun bind(prepare: (String) -> Unit) { prepare("Ready, then."); prepared += "Ready, then." }
        override suspend fun turn(heard: String) = decision
        override fun said(text: String) { said += text }
        override fun close() {}
    }

    private val synthesized = mutableListOf<String>()

    private fun TestScope.session(brain: DeskBrain, listen: Listen, planner: TurnPlanner? = null, marks: List<String> = emptyList()):
        Pair<CascadeVoiceSession, MutableList<VolcRealtimeEvent>> {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val session = CascadeVoiceSession(
            brain = brain, listen = listen,
            speak = { synthesized += it; CascadeVoiceSession.PcmAudioOut(ByteArray(16_000), 16_000) },
            silenceMs = 500, bargeIn = true, dispatcher = dispatcher, clock = { testScheduler.currentTime },
            planner = planner, ignoreMarks = marks,
        )
        val events = mutableListOf<VolcRealtimeEvent>()
        launch(dispatcher) { session.events.collect { events += it } }
        return session to events
    }

    private fun CascadeVoiceSession.talk() {
        val pcm = Pcm16.toBytes(tone(400)) + ByteArray(16 * 2 * 700)
        pcm.toList().chunked(640).forEach { sendPcm16(it.toByteArray()) }
    }

    private fun List<VolcRealtimeEvent>.spoken() = filterIsInstance<VolcRealtimeEvent.AssistantTranscript>().joinToString("") { it.delta }

    @Test
    fun `a prepared line is spoken without asking the model and both sides are remembered`() = runTest {
        val brain = Brain("Model words.")
        val planner = Planner(PlannedTurn.Say("Ready, then."))
        val (session, events) = session(brain, Listen("There's a spot"), planner)
        advanceUntilIdle()
        assertTrue("Ready, then." in synthesized) // We'll get it on the line
        session.talk()
        advanceUntilIdle()
        assertEquals("Ready, then.", events.spoken())
        assertEquals(emptyList<String>(), brain.replied)
        assertEquals(listOf("There's a spot"), brain.heard)
        assertEquals(listOf("Ready, then."), brain.remembered)
        assertEquals(listOf("Ready, then."), planner.said)
        assertEquals(1, synthesized.count { it == "Ready, then." })
        session.close()
    }

    @Test
    fun `a quiet turn says nothing but keeps what was heard`() = runTest {
        val brain = Brain("Model words.")
        val (session, events) = session(brain, Listen("Yeah"), Planner(PlannedTurn.Quiet))
        session.talk()
        advanceUntilIdle()
        assertEquals("", events.spoken())
        assertEquals(listOf("Yeah"), brain.heard)
        assertEquals(emptyList<String>(), brain.replied)
        session.close()
    }

    @Test
    fun `a live turn speaks the filler then the model's reply`() = runTest {
        val brain = Brain("There's a place at 7:30.")
        val planner = Planner(PlannedTurn.Live("Well, let me see."))
        val (session, events) = session(brain, Listen("What time is it?"), planner)
        session.talk()
        advanceUntilIdle()
        assertEquals("Well, let me see. There's a spot at 7:30.", events.spoken())
        assertEquals(listOf("What time is it?"), brain.replied)
        assertEquals(listOf("Well, let me see. There's a spot at 7:30."), planner.said)
        session.close()
    }

    @Test
    fun `a reply that starts with the ignore mark is not spoken`() = runTest {
        val (session, events) = session(Brain("[Intentional]"), Listen("Mom, turn the TV down"), marks = listOf("[Intentional]", "[Intentional]"))
        session.talk()
        advanceUntilIdle()
        assertEquals("", events.spoken())
        session.close()
    }

    @Test
    fun `replies that only look like the mark at first are still spoken`() = runTest {
        val (session, events) = session(Brain("[ Stops ] Okay."), Listen("Hello"), marks = listOf("[Intentional]"))
        session.talk()
        advanceUntilIdle()
        assertEquals("[ Stops ] Okay.", events.spoken())
        session.close()
    }
}
