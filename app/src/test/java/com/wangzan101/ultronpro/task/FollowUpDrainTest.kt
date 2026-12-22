package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.run.RunPhase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowUpDrainTest {
    private data class Run(val conversationId: String, val goal: String) {
        val key = "$conversationId/$goal"
    }

    private var limit = ParallelLimit(1, null)
    private val queue = FollowUpQueue()
    private val registry = TaskCenter({ limit }, { it.conversationId }, { it.key }, followUps = queue) { c, g -> Run(c, g) }

    private fun item(id: String, conversation: String = "a", text: String = id) =
        QueuedFollowUp(id, conversation, text, 0L)

    @Test fun queuedFollowUpWaitsForItsOwnConversation() {
        val a = (registry.tryStart("a", "Now") as StartResult.Started).run
        registry.tryStart("b", "Don't talk")
        assertFalse(registry.deferOrStart("a", "Next", "id-a"))
        assertEquals(emptyList<QueuedFollowUp>(), registry.takeReady("a"))
        registry.onEnded(a)
        assertEquals(listOf("Next"), registry.takeReady("a").map { it.text })
    }

    @Test fun takeReadyTakesOnePerConversation() {
        val a = (registry.tryStart("a", "Now") as StartResult.Started).run
        registry.deferOrStart("a", "One", "id-1")
        registry.deferOrStart("a", "Two", "id-2")
        registry.onEnded(a)
        val first = registry.takeReady("a").single()
        assertEquals("One", first.text)
        // Service immediately registers the first one into a new one: the second one continues in line
        val next = (registry.tryStart("a", first.text) as StartResult.Started).run
        assertEquals(emptyList<QueuedFollowUp>(), registry.takeReady("a"))
        registry.onEnded(next)
        assertEquals(listOf("Two"), registry.takeReady("a").map { it.text })
    }

    @Test fun tryStartPutsTheFollowUpBackWhenTheConversationIsBusy() {
        val a = (registry.tryStart("a", "Now") as StartResult.Started).run
        val item = item("id-a", "a", "Next")
        val result = registry.tryStart("a", "Next", followUp = item)
        assertSame(StartResult.AlreadyRunningInConversation, result)
        assertTrue(registry.followUps.contains("a"))
        // This conversation is still running. It's not coming out
        assertEquals(emptyList<QueuedFollowUp>(), registry.takeReady("a"))
        registry.onEnded(a)
        assertEquals(listOf("id-a"), registry.takeReady("a").map { it.id })
    }

    @Test fun startingAFollowUpRemovesItOnlyWhenExecutionStarts() {
        val item = item("id-b", "b", "Next")
        registry.followUps.add(item)
        val started = registry.tryStart("b", "Next", followUp = item) as StartResult.Started
        assertTrue(registry.followUps.contains("b"))
        assertEquals("id-b", registry.store.all().single().followUpId)
        registry.markRunning(started.run)
        assertFalse(registry.followUps.contains("b"))
        assertEquals(emptyList<QueuedFollowUp>(), registry.takeReady("b"))
    }

    @Test fun recoveryDoesNotRunAnAlreadyRegisteredFollowUpTwice() {
        val item = item("id-r", "r", "I can't repeat it")
        registry.followUps.add(item)
        registry.tryStart("r", "I can't repeat it", followUp = item)

        // The process disappeared after registration and before its actual implementation: books and persistent queues were still in place, and only queues were restored and not claimed again.
        val recovered = TaskCenter({ limit }, { it.conversationId }, { it.key }, store = registry.store,
            followUps = registry.followUps) { c, g -> Run(c, g) }
        assertEquals(emptyList<QueuedFollowUp>(), recovered.takeReady("r"))
        assertFalse(recovered.followUps.contains("r"))
    }

    @Test fun capacityQueueKeepsDurableItemUntilRunOrCancellation() {
        limit = ParallelLimit(1, null)
        registry.tryStart("a", "Take the parallels")
        val item = item("id-capacity", "b", "Wait for the parallel")
        registry.followUps.add(item)
        val queued = (registry.tryStart("b", item.text, followUp = item) as StartResult.Queued).run
        assertTrue(registry.followUps.contains("b"))
        assertEquals(RunPhase.Queued, registry.store.all().single { it.followUpId == item.id }.phase)
        assertTrue(registry.cancelIfQueued(queued))
        assertFalse(registry.followUps.contains("b"))
        assertEquals(emptyList<QueuedFollowUp>(), registry.takeReady("b"))
    }

    @Test fun failedDeferredSaveIsNotReportedAsQueued() {
        val failing = FollowUpQueue(object : FollowUpQueueStore {
            override fun load(): List<QueuedFollowUp> = emptyList()
            override fun save(items: List<QueuedFollowUp>) = error("disk full")
        })
        val center = TaskCenter({ limit }, { it.conversationId }, { it.key }, followUps = failing) { c, g -> Run(c, g) }
        center.tryStart("a", "Current")
        // true causes the service to do protected retries of persistFollowUp/startFollowUp instead of claiming to be queued.
        assertTrue(center.deferOrStart("a", "Next", "id-failed"))
        assertFalse(center.followUps.contains("a"))
        assertEquals(emptyList<QueuedFollowUp>(), center.takeReady("a"))
    }

    @Test fun capacityCancelDoesNotDropTheNextFollowUp() {
        limit = ParallelLimit(1, null)
        val a = (registry.tryStart("a", "One") as StartResult.Started).run
        val b = (registry.tryStart("b", "Two") as StartResult.Queued).run
        registry.deferOrStart("b", "Next", "id-b")
        assertTrue(registry.cancelIfQueued(b))
        // When the power line is canceled, it's time for the next item of the conversation to be removed
        assertEquals(listOf("id-b"), registry.takeReady("b").map { it.id })
        registry.onEnded(a)
    }
}
