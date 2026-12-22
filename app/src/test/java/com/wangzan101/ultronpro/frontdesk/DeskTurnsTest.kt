package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.frontdesk.DeskBrain
import com.wangzan101.ultronpro.core.frontdesk.DeskLedger
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPort
import com.wangzan101.ultronpro.core.frontdesk.DeskToolExecutor
import com.wangzan101.ultronpro.core.frontdesk.DispatchOutcome
import com.wangzan101.ultronpro.core.frontdesk.ReplyContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Front desk round (the one shared by the chat page and the external entrance). */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskTurnsTest {
    @get:Rule val tmp = TemporaryFolder()

    private object NoPort : DeskTaskPort {
        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?) = DispatchOutcome.Failed("none")
        override fun state(taskId: String): StateFlow<TaskState>? = null
        override fun queuePosition(taskId: String): Int? = null
        override fun steer(taskId: String, words: String) = false
        override fun answer(taskId: String, words: String) = false
        override fun cancel(taskId: String) = false
    }

    private class SaysBrain(val words: String) : DeskBrain {
        val seeded = mutableListOf<List<Turn>>()
        override suspend fun reply(userText: String, ctx: ReplyContext) { ctx.say(words) }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) { seeded += prior }
    }

    private fun TestScope.turns(store: ConversationStore) = DeskTurns(
        store, { id, words -> DeskToolExecutor(NoPort, DeskLedger(), words, { 0L }, id) }, { _, _ -> },
        backgroundScope, StandardTestDispatcher(testScheduler),
    )

    @Test fun externalWriteFailureIsVisibleWithoutLosingLocalUiFallback() = runTest {
        // Replace the dialogue directory with a normal file, so that writing is determined to fail.
        val line = turns(ConversationStore(tmp.newFile())).line("c")
        val turn = Turn("question", "answer", DeskTurn.STATUS, via = "Claude")
        val failure = runCatching { line.persist(turn) }.exceptionOrNull()
        assertEquals(true, failure is java.io.IOException)
        line.persist(turn.copy(via = null))
    }

    @Test fun externalPersistOfDeletedConversationFailsWhileChatPersistStaysSilent() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("Old words", "Old answer", DeskTurn.STATUS))
        val turns = turns(store)
        runCurrent()
        val line = turns.line("c")
        store.delete("c")
        val external = Turn("question", "answer", DeskTurn.STATUS, via = "Claude")
        val failure = runCatching { line.persist(external) }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        line.persist(external.copy(via = null))
        assertTrue(store.turns("c").isEmpty())
    }

    @Test fun everyEntryGetsTheSameLineSoOneConversationHasOneQueue() = runTest {
        val turns = turns(ConversationStore(tmp.newFolder()))
        assertSame(turns.line("c"), turns.line("c"))
        assertSame(turns.line("c").queue, turns.line("c").queue)
    }

    @Test fun wordsFromAnotherAssistantAreStoredWithWhereTheyCameFrom() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("In ULTRON-PRO", "Okay", DeskTurn.STATUS))
        val line = turns(store).line("c")
        val brain = SaysBrain("Okay, I'll check.")
        val outcome = line.queue.withLock { line.reply(brain, "I want you to compare three of the sweepers", "desk-1", 5L, object : DeskTurnSink {}, via = "Claude") }
        assertEquals("Okay, I'll check.", outcome.spoken)
        // The time line is saved. This round is on the word of the user
        val saved = store.turns("c").single { it.runId == "desk-1" }
        assertEquals("Claude", saved.via)
        assertEquals("I want you to compare three of the sweepers", saved.userText)
        assertEquals("Okay, I'll check.", saved.outcome)
        // The advance to the front desk is the wheel that's stored
        assertEquals(listOf("In ULTRON-PRO"), brain.seeded.single().map { it.userText })
    }

    /** Step-by-step speaking front desk: Each item is what is said in one step (the empty string means that there is no opening in this step). */
    private class RoundsBrain(val rounds: List<String>) : DeskBrain {
        override suspend fun reply(userText: String, ctx: ReplyContext) {
            rounds.forEachIndexed { i, words -> if (i > 0) ctx.nextRound(); if (words.isNotEmpty()) ctx.say(words) }
        }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) {}
    }

    // One reply to the round: when you see the results of the tool, you start talking, and you change the first few steps; if you don't, you just answer
    @Test fun aTurnKeepsTheWordsOfTheLastRoundThatSpoke() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val line = turns(store).line("c")
        val live = mutableListOf<String>()
        val sink = object : DeskTurnSink { override suspend fun said(now: String) { live += now } }
        suspend fun turn(id: String, vararg rounds: String) =
            line.queue.withLock { line.reply(RoundsBrain(rounds.toList()), "Look at my page", id, 1L, sink) }.spoken
        assertEquals("It's already started: a little \"me\" on the home page, reading nicknames and data.", turn("d1", "I'll keep working.", "", "It's already started: a little \"me\" on the home page, reading nicknames and data."))
        assertEquals("Okay, I'll check.", turn("d2", "Okay, I'll check.", ""))
        assertEquals("It's already started: a little \"me\" on the home page, reading nicknames and data.", store.turns("c").single { it.runId == "d1" }.outcome)
        // The chat pages are also changed, not in the back
        assertEquals("It's already started: a little \"me\" on the home page, reading nicknames and data.", live[1])
    }

    // Late drop-out does not return the old entry; new entry is replaced when the numbering is deleted and the late drop-out notification does not throw away the new entry
    @Test fun deletingAConversationDropsLateRepliesAndStartsAFreshLineWhenTheIdIsReused() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("Old words", "Old answer", DeskTurn.STATUS))
        val turns = turns(store)
        runCurrent()
        val stale = turns.line("c")
        assertEquals(0L, stale.epoch)

        // Delete the message (no runCurrent): write back the old generation and not write back the conversation
        store.delete("c")
        val fresh = turns.line("c")
        assertNotSame(stale, fresh)
        assertTrue(fresh.epoch > stale.epoch)
        stale.persist(Turn("Late call", "Old", DeskTurn.STATUS))
        assertTrue(store.turns("c").isEmpty())

        // The deleted new trigger plan leaves the result under the original number; the new entry is written as usual and the old entry response is still discarded
        store.append("c", Turn("Time result", "Good morning", "succeeded"), runEpoch = store.epoch("c"))
        stale.persist(Turn("Late call", "Old", DeskTurn.STATUS))
        fresh.persist(Turn("New Word", "New Reply", DeskTurn.STATUS))
        assertEquals(listOf("Time result", "New Word"), store.turns("c").map { it.userText })
        // Late delete notifications only throw out the old entrance. The new entrance is still in
        assertSame(fresh, turns.line("c"))
    }
}
