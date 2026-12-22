package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.ChannelPeer
import com.wangzan101.ultronpro.core.run.RunPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class TaskRegistryTest {
    private data class Run(val conversationId: String, val goal: String) {
        val key = "$conversationId/$goal"
    }

    private var limit = ParallelLimit(2, null)
    private val registry = TaskRegistry({ limit }, { it.conversationId }, { it.key }) { c, g -> Run(c, g) }

    @Test fun secondConversationStartsWhenLimitTwo() {
        val a = registry.tryStart("a", "Set Version Number")
        val b = registry.tryStart("b", "New Alarm Bell")
        assertTrue(a is StartResult.Started)
        assertTrue(b is StartResult.Started)
        assertEquals(listOf("a", "b"), registry.running().map { it.conversationId })
        assertEquals(Run("b", "New Alarm Bell"), registry.byConversation("b"))
    }

    @Test fun sameConversationQueues() {
        registry.tryStart("a", "One")
        // The same conversation has been conducted: M1 rules are passed to the dialogue itself in line, and the registry is closed
        assertSame(StartResult.AlreadyRunningInConversation, registry.tryStart("a", "Two"))
        assertEquals(1, registry.runs().size)
    }

    @Test fun scheduledRunsQueueBehindSameConversationEvenWithFreeParallelSlot() {
        val first = (registry.tryStart("a", "Now, the mission") as StartResult.Started).run
        val scheduled = registry.tryStart("a", "Tasks to Point", queueInConversation = true,
            triggerWindowKey = "plan:1000", triggerCondition = "Weather") as StartResult.Queued
        val stored = registry.store.get(RunId(scheduled.run.key))!!
        assertEquals(RunPhase.Queued, stored.phase)
        assertEquals("plan:1000", stored.triggerWindowKey)
        assertEquals("Weather", stored.userText)
        assertEquals(listOf(first), registry.running())
        assertEquals(listOf(scheduled.run), registry.queued())
        assertEquals(listOf(scheduled.run), registry.onEnded(first))
    }

    /** The conversation generation recorded when running creation/queuing is saved with the ledger and will not be lost when changing stages. It can still be checked and written back after the process is restarted. */
    @Test fun storedRunKeepsTheConversationEpochCapturedAtEnqueue() {
        limit = ParallelLimit(1, null)
        val a = (registry.tryStart("a", "One", epoch = 3) as StartResult.Started).run
        val b = (registry.tryStart("b", "Two", epoch = 4) as StartResult.Queued).run
        assertEquals(3L, registry.store.get(RunId(a.key))?.epoch)
        assertEquals(4L, registry.store.get(RunId(b.key))?.epoch)
        registry.markRunning(a)
        assertEquals(3L, registry.store.get(RunId(a.key))?.epoch)
        registry.markResult(a, "Result", "result:${a.key}", successful = true)
        assertEquals(3L, registry.store.get(RunId(a.key))?.epoch)
        assertEquals(4L, registry.onEnded(a).single().let { registry.store.get(RunId(it.key))?.epoch })
    }

    @Test fun overLimitQueues() {
        limit = ParallelLimit(1, null)
        registry.tryStart("a", "One")
        val b = registry.tryStart("b", "Two")
        val c = registry.tryStart("c", "III")
        assertEquals(1, (b as StartResult.Queued).position)
        assertEquals(2, (c as StartResult.Queued).position)
        assertEquals(listOf("a"), registry.running().map { it.conversationId })
        assertEquals(listOf("b", "c"), registry.queued().map { it.conversationId })
        assertTrue(registry.isQueued(b.run))
        // I can't take another line of conversation
        assertSame(StartResult.AlreadyRunningInConversation, registry.tryStart("c", "Four"))
    }

    @Test fun endedRunStartsQueued() {
        limit = ParallelLimit(1, null)
        val a = (registry.tryStart("a", "One") as StartResult.Started).run
        val b = (registry.tryStart("b", "Two") as StartResult.Queued).run
        registry.tryStart("c", "III")
        assertEquals(listOf(b), registry.onEnded(a))
        assertEquals(listOf("b"), registry.running().map { it.conversationId })
        assertEquals(listOf("c"), registry.queued().map { it.conversationId })
        assertNull(registry.byConversation("a"))
        // Canceled in queue: no new releases, line forwards
        val c = registry.byConversation("c")!!
        assertEquals(emptyList<Run>(), registry.onEnded(c))
        assertEquals(emptyList<Run>(), registry.queued())
    }

    // You don't have a seat on a chat job: the lock doesn't have to wait for it
    @Test fun phoneUsersIgnoreChatOnlyRuns() = runTest {
        val a = (registry.tryStart("a", "One") as StartResult.Started).run
        (registry.tryStart("b", "Two") as StartResult.Started).run
        registry.seats.take(a.key) {}
        assertEquals(listOf(a), registry.phoneUsers())
        assertEquals(emptyList<Run>(), registry.phoneUsers(ignore = a))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun endingRunReleasesItsSeat() = runTest {
        val center = TaskRegistry({ limit }, { it.conversationId }, { it.key }, seatCount = { 1 }) { c, g -> Run(c, g) }
        val a = (center.tryStart("a", "One") as StartResult.Started).run
        val b = (center.tryStart("b", "Two") as StartResult.Started).run
        center.seats.take(a.key) {}
        launch { center.seats.take(b.key) {} }
        runCurrent()
        assertEquals(listOf(b.key), center.seats.waiting())
        // The waiting room is also a cell phone
        assertEquals(listOf(a, b), center.phoneUsers())
        center.onEnded(a)
        runCurrent()
        assertTrue(center.seats.holds(b.key))
        assertEquals(emptyList<String>(), center.seats.waiting())
    }

    //Two tasks using mobile phones end at the same time: each places a seat first and then determines the lock. The one determined later will not wait because the previous one has not finished onEnded.
    @Test fun runsEndingTogetherSeeNoPhoneUsersAfterReleasingSeats() = runTest {
        val registry = TaskRegistry({ limit }, { it.conversationId }, { it.key }, seatCount = { 2 }) { c, g -> Run(c, g) }
        val a = (registry.tryStart("a", "One") as StartResult.Started).run
        val b = (registry.tryStart("b", "Two") as StartResult.Started).run
        registry.seats.take(a.key) {}
        registry.seats.take(b.key) {}
        registry.seats.release(a.key)
        assertEquals(listOf(b), registry.phoneUsers(ignore = a))
        registry.seats.release(b.key)
        assertEquals(emptyList<Run>(), registry.phoneUsers(ignore = b))
        // onEnded, put it back in harmless again
        registry.onEnded(a)
        registry.onEnded(b)
        assertEquals(emptyList<String>(), registry.seats.holders())
    }

    // Two missions are going to be the same one that App: first took, and the other one got "other tasks are working."
    @Test fun sameAppReservedByFirstRun() {
        val a = (registry.tryStart("a", "One") as StartResult.Started).run
        val b = (registry.tryStart("b", "Two") as StartResult.Started).run
        assertTrue(registry.reserve("settings", a.key) { true })
        assertTrue(registry.reserve("settings", a.key) { true })
        assertFalse(registry.reserve("settings", b.key) { true })
        // The task that was taken over is no longer with it
        assertTrue(registry.reserve("settings", b.key) { false })
        assertFalse(registry.reserve("settings", a.key) { true })
        // When the task is over, the occupied packages will be released together.
        registry.onEnded(b)
        assertTrue(registry.reserve("settings", a.key) { true })
    }

    @Test fun centerUsesItsResourceSchedulerForMainScreenAndClipboard() {
        assertSame(registry.resources.takeoverQueue, registry.takeoverQueue)
        assertSame(registry.resources.clipboard, registry.clipLock)
    }

    @Test fun cancelIfQueuedOnlyTakesQueuedRuns() {
        limit = ParallelLimit(1, null)
        val a = (registry.tryStart("a", "One") as StartResult.Started).run
        val b = (registry.tryStart("b", "Two") as StartResult.Queued).run
        assertFalse(registry.cancelIfQueued(a))
        assertTrue(registry.cancelIfQueued(b))
        assertFalse(registry.cancelIfQueued(b))
        assertEquals(emptyList<Run>(), registry.onEnded(a))
        assertEquals(RunPhase.Ended, registry.store.get(RunId(b.key))?.phase)
    }

    @Test fun centerStoresTransitionsBeforeAndAfterDelivery() {
        limit = ParallelLimit(1, null)
        val a = (registry.tryStart("a", "One") as StartResult.Started).run
        val b = (registry.tryStart("b", "Two") as StartResult.Queued).run
        assertEquals(RunPhase.Preparing, registry.store.get(RunId(a.key))?.phase)
        assertEquals(RunPhase.Queued, registry.store.get(RunId(b.key))?.phase)
        registry.markRunning(a)
        assertEquals(true, registry.store.get(RunId(a.key))?.roundInProgress)
        registry.markResult(a, "Okay")
        assertEquals("Okay", registry.store.get(RunId(a.key))?.reply)
        registry.markDelivered(a)
        assertEquals(RunPhase.Ended, registry.store.get(RunId(a.key))?.phase)
        registry.onEnded(a)
        assertEquals(RunPhase.Preparing, registry.store.get(RunId(b.key))?.phase)
    }

    @Test fun channelMessageIsExecutedOnlyOnceAndKeepsItsReplyAddress() {
        val peer = ChannelPeer("slack", "owner", "thread", group = "group", replyReference = "123.1")
        val first = registry.tryStart("thread", "Tasks", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-1")
        val duplicate = registry.tryStart("thread", "Tasks", queueInConversation = true,
            channelPeer = peer.copy(replyReference = null), channelMessageId = "message-1")
        assertTrue(first is StartResult.Started)
        assertSame(StartResult.DuplicateChannelMessage, duplicate)
        val key = (first as StartResult.Started).run.key
        assertEquals(peer, registry.store.get(RunId(key))?.channelPeer)
        assertEquals("message-1", registry.store.get(RunId(key))?.channelMessageId)
        assertEquals(1, registry.runs().size)
    }

    @Test fun consecutiveChannelMessagesQueueInOrderWithoutMergingOrRepeatingRedeliveries() {
        val peer = ChannelPeer("wechat", "owner", "thread")
        val first = registry.tryStart("thread", "If it's the same thing", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-1")
        val second = registry.tryStart("thread", "If it's the same thing", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-2")
        val redelivered = registry.tryStart("thread", "If it's the same thing", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-2")

        assertTrue(first is StartResult.Started)
        assertTrue(second is StartResult.Queued)
        assertSame(StartResult.DuplicateChannelMessage, redelivered)
        assertEquals(listOf("If it's the same thing", "If it's the same thing"), registry.runs().map { it.goal })
    }

    @Test fun messagesAtFinishingBoundaryAreKeptInOrder() {
        val run = (registry.tryStart("thread", "Original") as StartResult.Started).run
        assertFalse(registry.deferOrStart("thread", "first", "id-1"))
        assertFalse(registry.deferOrStart("thread", "second", "id-2"))
        // Dialogue also has a mandate: not to hand over
        assertEquals(emptyList<QueuedFollowUp>(), registry.takeReady())
        registry.onEnded(run)
        // One at a time, one at a time; the second line until the first run
        assertEquals(listOf("first"), registry.takeReady().map { it.text })
        assertEquals(listOf("second"), registry.takeReady().map { it.text })
        assertEquals(emptyList<QueuedFollowUp>(), registry.takeReady())
    }

    // Finishing and leaving messages at the same time: either start on the spot or stay and hand them over at the end, without losing both
    @Test fun deferRacingWithEndNeverStrandsTheMessage() {
        repeat(200) { i ->
            val run = (registry.tryStart("t$i", "Original") as StartResult.Started).run
            var startedNow = false
            val t = Thread { startedNow = registry.deferOrStart("t$i", "Intersect", "id-$i") }
            t.start()
            registry.onEnded(run)
            t.join()
            val handedOut = registry.takeReady().any { it.conversationId == "t$i" }
            assertTrue("message $i lost or duplicated", startedNow != handedOut)
        }
    }

    // If you stay, you wait for your own conversation to be empty, and you don't wait for another conversation
    @Test fun deferredMessageStartsWhenItsConversationIsFree() {
        val a = (registry.tryStart("a", "One") as StartResult.Started).run
        registry.tryStart("b", "Don't talk")
        assertFalse(registry.deferOrStart("a", "Next", "id-a"))
        registry.onEnded(a)
        assertEquals(listOf("Next"), registry.takeReady().map { it.text })
        assertTrue(registry.deferOrStart("c", "Empty conversation", "id-c"))
    }

    @Test fun sameWorkspaceConversationsSerializeWhileOtherWorkspacesRunInParallel() {
        val workspaces = mapOf("p1-a" to "p:proj-1", "p1-b" to "p:proj-1", "p1-c" to "p:proj-1", "other" to "other")
        val shared = TaskRegistry<Run>(
            { ParallelLimit(2, null) },
            { it.conversationId },
            { it.key },
            workspaceOf = { workspaces[it.conversationId] ?: it.conversationId },
            resolveWorkspace = { workspaces[it] ?: it },
        ) { c, g -> Run(c, g) }

        val first = (shared.tryStart("p1-a", "Step 1") as StartResult.Started).run
        val second = (shared.tryStart("p1-b", "Step 2") as StartResult.Queued)
        val third = (shared.tryStart("p1-c", "Step 3") as StartResult.Queued)
        val other = (shared.tryStart("other", "Independent mission") as StartResult.Started).run

        assertEquals(1, second.position)
        assertEquals(2, third.position)
        assertEquals(listOf(first, other), shared.running())

        // p1-b/p1-c still has to wait for p1-a to complete, not run in p:proj-1
        assertEquals(emptyList<Run>(), shared.onEnded(other))
        assertEquals(listOf(first), shared.running())

        // Only FIFO will be used to close p1-a, release p1-b, p1-c and line up
        assertEquals(listOf(second.run), shared.onEnded(first))
        assertEquals(listOf(second.run), shared.running())
        assertEquals(listOf(third.run), shared.queued())

        assertEquals(listOf(third.run), shared.onEnded(second.run))
        assertEquals(listOf(third.run), shared.running())
    }
}
