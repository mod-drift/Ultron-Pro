package com.wangzan101.ultronpro.chat

import com.wangzan101.ultronpro.core.agent.Turn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationDeleterTest {
    @get:Rule val tmp = TemporaryFolder()

    private val active = MutableStateFlow<List<String>>(emptyList())
    private val calls = mutableListOf<String>()
    /** Scheduled task number → tied dialogue. */
    private val schedules = mutableMapOf("t1" to "a", "t2" to "a", "t3" to "b")
    private val workspaces = mutableSetOf("a", "b")

    private fun deleter(store: ConversationStore) = ConversationDeleter(
        store, active,
        cancelTasks = { calls += "cancel:$it" },
        schedulesOf = { id -> schedules.filterValues { it == id }.keys.sorted() },
        deleteWorkspace = { calls += "workspace:$it"; workspaces.remove(it) },
        stopWaitMs = 5_000,
        io = EmptyCoroutineContext,
    )

    private fun store(): ConversationStore = ConversationStore(tmp.newFolder()).also {
        it.append("a", Turn("Check the weather", "Clear", "succeeded"))
        it.setTitle("a", "Weather")
        it.append("b", Turn("Tickets", "Okay", "succeeded"))
    }

    @Test fun impactCountsRunningTaskAndSchedules() {
        val d = deleter(store())
        assertEquals(DeleteImpact(runningTask = false, schedules = 2), d.impact("a"))
        active.value = listOf("b")
        assertEquals(DeleteImpact(runningTask = true, schedules = 1), d.impact("b"))
        assertEquals(DeleteImpact(runningTask = false, schedules = 0), d.impact("c"))
    }

    /** The live conversation of the front-office interlocutors was kept (back in the list): the impact was measured, so the confirmation box was not "always deleted." */
    @Test fun impactCountsDeskChildrenThatAreKept() = runTest {
        val store = store()
        store.append("c1", Turn("I'll book the tickets for tomorrow morning", "It's set", "succeeded"))
        store.append("c2", Turn("Car number", "Got it", "succeeded"))
        store.setDeskParent("c1", "a")
        store.setDeskParent("c2", "a")
        store.setProject("a", "proj-shared")
        store.setProject("c1", "proj-shared")
        val d = deleter(store)
        assertEquals(DeleteImpact(runningTask = false, schedules = 2, keptChildren = 2), d.impact("a"))
        assertEquals(0, d.impact("b").keptChildren)
        d.delete("a")
        assertEquals(setOf("b", "c1", "c2"), store.list().map { it.id }.toSet())
        assertEquals("proj-shared", store.projectId("c1"))
    }

    /** There is no task running: delete its workspace and records, and keep the scheduled tasks; other conversations remain unchanged; do not stop the task. */
    @Test fun deletesRecordsAndWorkspaceButKeepsSchedules() = runTest {
        val store = store()
        store.setPinned("a", true, at = 1L)
        deleter(store).delete("a")
        assertEquals(listOf("workspace:a"), calls)
        assertEquals(mapOf("t1" to "a", "t2" to "a", "t3" to "b"), schedules)
        assertEquals(setOf("b"), workspaces)
        assertEquals(listOf("b"), store.list().map { it.id })
        assertEquals(null, store.title("a"))
        assertEquals(null, store.pinnedAt("a"))
    }

    /** If there is a task running: first stop the task and wait for it to finish (the round saved at the end will also be deleted), and then delete the file. */
    @Test fun stopsTheRunningTaskAndWaitsForItToEnd() = runTest {
        val store = store()
        active.value = listOf("a", "b")
        val job = launch { deleter(store).delete("a") }
        runCurrent()
        assertEquals(listOf("cancel:a"), calls)
        assertTrue("a" in workspaces)
        //Task end: save the stopped round, and then remove it from the ongoing round
        store.append("a", Turn("Check the weather", "Stopped", "cancelled"))
        active.value = listOf("b")
        job.join()
        assertEquals("workspace:a", calls.last())
        assertEquals(listOf("b"), store.list().map { it.id })
        assertFalse("a" in workspaces)
    }

    /** The task has not been completed for a long time: it will be deleted when the upper limit is reached. */
    @Test fun givesUpWaitingAfterTheLimit() = runTest {
        val store = store()
        active.value = listOf("a")
        val job = launch { deleter(store).delete("a") }
        advanceTimeBy(4_000)
        assertTrue("a" in workspaces)
        advanceTimeBy(2_000)
        job.join()
        assertEquals(emptyList<Turn>(), store.turns("a"))
        assertFalse("a" in workspaces)
    }

    /**
     * If the task is not completed after more than 15 seconds: delete it as usual. Then the old task writes its cancellation/ending turn (the generation noted when running the creation),
     * Deleted conversations will remain disappeared and will not be revived.
     */
    @Test fun taskThatOutlivesTheWaitCannotWriteItsEndingBack() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir).also {
            it.append("a", Turn("Check the weather", "Clear", "succeeded"))
            it.setProject("a", "proj-shared")
            it.append("b", Turn("Tickets", "Okay", "succeeded"))
        }
        val staleEpoch = store.epoch("a")
        active.value = listOf("a")
        // Use the default waiting on production (15 seconds), virtual time advance, not real
        val job = launch {
            ConversationDeleter(store, active,
                cancelTasks = { calls += "cancel:$it" },
                schedulesOf = { id -> schedules.filterValues { it == id }.keys.sorted() },
                deleteWorkspace = { calls += "workspace:$it"; workspaces.remove(it) },
                io = EmptyCoroutineContext,
            ).delete("a")
        }
        runCurrent()
        advanceTimeBy(15_001)
        job.join()
        assertEquals(emptyList<Turn>(), store.turns("a"))

        // The old job ends after the clock's running out. Write down the canceled round
        store.append("a", Turn("Check the weather", "Stopped", "cancelled", runId = "r-old"), runEpoch = staleEpoch)

        assertEquals(emptyList<Turn>(), store.turns("a"))
        assertEquals(listOf("b"), store.list().map { it.id })
        assertFalse(File(dir, "a.json").exists())
        assertFalse(File(dir, "a.project").exists())
    }

    /** When the retained plan is triggered in the future, only new results will be left under the original number, and the deleted history will not be revived. */
    @Test fun futureScheduledResultStartsAFreshConversation() = runTest {
        val store = store()
        val staleEpoch = store.epoch("a")
        deleter(store).delete("a")
        // The new trigger operation after the deletion is to add a new generation and write as it has been done
        val freshEpoch = store.epoch("a")
        store.append("a", Turn("Every day, check the weather", "Yesterday", "succeeded"), runEpoch = staleEpoch)
        assertTrue(store.turns("a").isEmpty())
        store.append("a", Turn("Every day, check the weather", "It's clear today", "succeeded"), runEpoch = freshEpoch)
        assertEquals(listOf("Every day, check the weather"), store.turns("a").map { it.userText })
        assertEquals(mapOf("t1" to "a", "t2" to "a", "t3" to "b"), schedules)
    }

    /** Even if the workspace cannot be deleted (the device does not support the operating environment, etc.), the record will still be deleted. */
    @Test fun recordsAreDeletedEvenIfTheWorkspaceFails() = runTest {
        val store = store()
        ConversationDeleter(store, active, {}, { emptyList() }, { error("no sandbox") }, io = EmptyCoroutineContext).delete("a")
        assertEquals(listOf("b"), store.list().map { it.id })
    }

    @Test fun failedHistoryDeletionLeavesTheWorkspaceForRetry() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        assertTrue(File(dir, "a.json.tmp").mkdir())

        assertTrue(runCatching { deleter(store).delete("a") }.exceptionOrNull() is IOException)
        assertTrue("a" in workspaces)
        assertTrue(calls.isEmpty())
    }

    @Test fun deletingProjectConversationDeletesHistoryButKeepsSharedWorkspace() = runTest {
        val store = store()
        store.setProject("a", "proj-shared")
        var removedImportFor: String? = null
        ConversationDeleter(
            store, active,
            cancelTasks = { calls += "cancel:$it" },
            schedulesOf = { emptyList() },
            deleteWorkspace = { calls += "workspace:$it"; workspaces.remove(it) },
            stopWaitMs = 5_000,
            io = EmptyCoroutineContext,
            onDeleted = { removedImportFor = it },
        ).delete("a")

        assertEquals(listOf("b"), store.list().map { it.id })
        assertNull(store.projectId("a"))
        assertTrue("Project members cannot delete shared workspaces while deleting conversations", "a" in workspaces)
        assertFalse(calls.any { it.startsWith("workspace:") })
        assertEquals("a", removedImportFor)
    }
}
