package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.ui.ChatReduce
import com.wangzan101.ultronpro.chat.ui.ExchangeStatus
import com.wangzan101.ultronpro.chat.ui.directCardShown
import com.wangzan101.ultronpro.chat.ui.recordedRun
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.run.DeliveryState
import com.wangzan101.ultronpro.core.trigger.TriggerDefinition
import com.wangzan101.ultronpro.core.trigger.TriggerEngine
import com.wangzan101.ultronpro.core.trigger.TriggerWindowState
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunPhase
import com.wangzan101.ultronpro.core.run.StoredRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The dialogue was deleted during the time-task operation and then the re-written "out of the picture" was interrupted: the re-written tape was replaced by the dialogue at the time of the start-up
 * Deleted conversations will not be revived; conversations of the same generation (not deleted) will be written as usual.
 */
class TriggerRuntimeTest {
    @get:Rule val tmp = TemporaryFolder()

    @get:Rule val texts = ChineseTexts()

    @Test fun pendingAndUncertainReminderReceiptsNeverShowTaskCompletion() {
        val store = FileTriggerStore(tmp.newFolder().resolve("triggers.json"))
        val conversations = ConversationStore(tmp.newFolder())
        val plan = TriggerDefinition("p", thread, "Synchronising folder", 100L, reminderText = "Drink")
        store.upsert(plan)
        val window = store.claimDue(100L).single()
        for (result in listOf(DeliveryState.Pending, DeliveryState.Uncertain)) {
            recordReminder(store, conversations, plan, window.key, conversations.epoch(thread), result)
            val ex = ChatReduce.fromTurn(conversations.turns(thread).single())
            assertEquals("reminder:${window.key}", ex.runId)
            assertFalse(directCardShown(ex))
            assertNull(ex.recordedRun)
            val reply = ex.status as ExchangeStatus.Done
            assertFalse(reply.verified)
            assertNull(reply.unverifiedLine)
            assertEquals("Timed mission results are pending confirmation of \n water", reply.answer)
        }
        val task = ChatReduce.fromTurn(Turn("Check the weather", "Clear", "unverified", runId = "run-1"))
        assertTrue(directCardShown(task))
        assertEquals("run-1", task.recordedRun)
        assertTrue((task.status as ExchangeStatus.Done).unverifiedLine != null)
    }

    @Test fun onlyConfirmedDeliveryRetiresAOneShotReminder() {
        for (result in listOf(DeliveryState.Delivered, DeliveryState.Failed, DeliveryState.Uncertain)) {
            val file = tmp.newFolder().resolve("triggers.json")
            val store = FileTriggerStore(file)
            val conversations = ConversationStore(tmp.newFolder())
            val plan = TriggerDefinition("p", thread, "Synchronising folder", 100L, reminderText = "Drink")
            store.upsert(plan)
            // The channel arrives after dispatch.
            val engine = TriggerEngine(store, {}) { t, w ->
                recordReminder(store, conversations, t, w.key, conversations.epoch(thread), DeliveryState.Pending)
            }
            engine.fire(100L)
            assertEquals("unverified", conversations.turns(thread).single().status)
            val window = store.windows().single()
            assertEquals(TriggerWindowState.Dispatched, window.state)
            recordReminder(store, conversations, plan, window.key, conversations.epoch(thread), result)
            engine.fire(101L)
            val saved = FileTriggerStore(file)
            val turn = conversations.turns(thread).single()
            assertTrue("Drink" in turn.outcome)
            when (result) {
                DeliveryState.Delivered -> {
                    assertEquals("succeeded", turn.status)
                    assertNull(saved.get(plan.id))
                }
                DeliveryState.Failed -> {
                    assertEquals("failed", turn.status)
                    assertTrue("Reminder not delivered" in turn.outcome)
                    assertEquals(TriggerWindowState.Failed, saved.windows().single().state)
                    assertFalse(saved.get(plan.id)!!.enabled)
                }
                else -> {
                    assertEquals("unverified", turn.status)
                    assertEquals(TriggerWindowState.Unknown, saved.windows().single().state)
                    assertFalse(saved.get(plan.id)!!.enabled)
                }
            }
        }
    }

    @Test fun lateChannelReceiptKeepsTheNextReminderAndDoesNotReviveDeletedChat() {
        val store = FileTriggerStore(tmp.newFolder().resolve("triggers.json"))
        val conversations = ConversationStore(tmp.newFolder())
        val plan = TriggerDefinition("p", thread, "Synchronising folder", 100L, intervalMs = 60_000L, reminderText = "Drink")
        store.upsert(plan)
        val window = store.claimDue(100L).single()
        store.mark(window.key, TriggerWindowState.Dispatched)
        val epoch = conversations.epoch(thread)
        conversations.append(thread, Turn("before", "ok", "succeeded"))
        conversations.delete(thread)
        recordReminder(store, conversations, plan, window.key, epoch, DeliveryState.Delivered)
        assertFalse(conversations.exists(thread))
        assertEquals(60_100L, store.get(plan.id)!!.nextAtMs)
        assertEquals(TriggerWindowState.Delivered, store.windows().single().state)
    }

    private val key = "plan:2026-12-05T08:00"
    private val thread = "thread-plan"
    private val message = "The operation was interrupted and the results are unknown."
    private val runId = "schedule-uncertain:$key"

    private fun storedRun(threadId: String, epoch: Long) = StoredRun(
        RunId("run-$threadId"), threadId, "Look at the weather", RunPhase.Interrupted, triggerWindowKey = key, epoch = epoch,
    )

    @Test fun uncertainTurnCarriesTheRunEpochSoADeletedConversationStaysDeleted() {
        val dir = tmp.newFolder()
        val beforeRestart = ConversationStore(dir)
        beforeRestart.append(thread, Turn("Look at the weather", "Clear", "succeeded"))
        val epoch = beforeRestart.epoch(thread)
        beforeRestart.delete(thread)

        // (a) Recovery after resumption of the process: a newly opened ConversationStore, with no deleted tombstones in the process, only the next generation on the plate;
        // Run created before deletion. The account book contains the last of the deletions, and this time the supplement is cancelled
        val restarted = ConversationStore(dir)
        writeUncertainTurn(listOf(storedRun(thread, epoch)), restarted, thread, "Look at the weather", message, key)

        assertFalse(restarted.exists(thread))
        assertTrue(restarted.turns(thread).isEmpty())
        assertTrue(restarted.list().isEmpty())
        assertEquals(epoch + 1, restarted.epoch(thread))

        // Contrast: unexpunged, consistent and consistent
        val liveThread = "thread-live"
        beforeRestart.append(liveThread, Turn("Look at the weather", "Clear", "succeeded"))
        val liveEpoch = beforeRestart.epoch(liveThread)
        writeUncertainTurn(listOf(storedRun(liveThread, liveEpoch)), restarted, liveThread, "Look at the weather", message, key)

        val written = restarted.turns(liveThread).single { it.runId == runId }
        assertEquals("unverified", written.status)
        assertEquals(message, written.outcome)
        assertEquals("Look at the weather", written.userText)
    }

    // When the operation is restarted: the mission that was sent to this time was in line, never started at all, re-dispatch, not as the outcome
    @Test fun onlyARunStillQueuedBeforeItStartedIsRestarted() {
        val queued = StoredRun(RunId("run-queued"), thread, "Look at the weather", RunPhase.Queued, triggerWindowKey = key)
        assertEquals(queued.id, neverStartedScheduledRun(listOf(queued), key)?.id)

        // Runaways, after they have been interrupted, are not accounted for as they were; so are other plans, which are not recorded in the books
        assertNull(neverStartedScheduledRun(listOf(queued.copy(phase = RunPhase.Running)), key))
        assertNull(neverStartedScheduledRun(listOf(queued.copy(phase = RunPhase.Interrupted)), key))
        assertNull(neverStartedScheduledRun(listOf(queued.copy(triggerWindowKey = "plan:other")), key))
        assertNull(neverStartedScheduledRun(emptyList(), key))
    }

    // Processes sent to mission service registers were killed: handover records were on board and were re-assigned in line when restored (no results were confirmed);
    // The first dispatch, the action of the condition plan, the re-assignment are the same records, and the task service register is run on the same writing disk as it is run
    @Test fun handoffSurvivesAKillBeforeRegistrationAndIsReplacedWhenTheRunRegisters() {
        val file = tmp.newFolder().resolve("runs.json")
        FileRunStateStore(file).save(triggerHandoff(key, thread, "Look at the weather", epoch = 3))

        val afterKill = FileRunStateStore(file)
        val pending = neverStartedScheduledRun(afterKill.all(), key)
        assertEquals(RunId("trigger-handoff:$key"), pending?.id)
        assertEquals(3L, pending?.epoch)

        val center = TaskRegistry({ ParallelLimit(2, null) }, { it }, { "run:$it" }, store = afterKill) { c, _ -> c }
        center.tryStart(thread, "Look at the weather", queueInConversation = true, triggerWindowKey = key)

        val reopened = FileRunStateStore(file).all()
        assertEquals(listOf(RunId("run:$thread")), reopened.filter { it.triggerWindowKey == key }.map { it.id })
        assertNull(neverStartedScheduledRun(reopened, key))
    }
}
