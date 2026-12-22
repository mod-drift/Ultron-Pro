package com.wangzan101.ultronpro.chat

import com.wangzan101.ultronpro.core.agent.Turn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.async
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
import kotlin.coroutines.EmptyCoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class ProjectDeleterTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun projectDeletionIncludesHiddenChildrenOnlyWhenTheyBelongToTheProject() = runTest {
        val projects = ProjectStore(tmp.newFolder("projects"))
        val dir = tmp.newFolder("chats")
        val p1 = projects.create("Scientific research").getOrThrow()
        val p2 = projects.create("Day").getOrThrow()
        ConversationStore(dir).apply {
            append("parent", Turn("Tasking", "Completed", "desk"))
            setProject("parent", p1.id)
            for (id in listOf("member", "archived", "legacy", "other")) {
                setDeskParent(id, "parent")
                append(id, Turn(id, "Completed", "succeeded"))
            }
            setProject("member", p1.id)
            setProject("archived", p1.id)
            setArchived("archived", true)
            // The dialogue sent out in the old version had no project side documents; it could also be clearly another project.
            setProject("other", p2.id)
        }
        val conversations = ConversationStore(dir)
        assertEquals(listOf("parent"), conversations.list(includeArchived = true).map { it.id })

        val active = MutableStateFlow<List<String>>(emptyList())
        val cleaned = mutableListOf<String>()
        val deleter = ProjectDeleter(
            projects, conversations, active,
            cancelTasks = {}, schedulesOf = { id -> if (id == "member") listOf("schedule") else emptyList() },
            deleteProjectWorkspace = {}, io = EmptyCoroutineContext,
            onDeleted = { _, ids -> cleaned += ids },
        )
        val impact = deleter.impact(p1.id)
        deleter.delete(p1.id)

        val reloaded = ConversationStore(dir)
        assertEquals(setOf("legacy", "other"), reloaded.list(includeArchived = true).map { it.id }.toSet())
        assertEquals(ProjectDeleteImpact(conversations = 3, runningTasks = 0, schedules = 1, keptChildren = 2), impact)
        assertEquals(setOf("parent", "member", "archived"), cleaned.toSet())
        assertTrue(reloaded.turns("member").isEmpty())
        assertTrue(reloaded.turns("archived").isEmpty())
        assertNull(reloaded.projectId("member"))
        assertNull(reloaded.projectId("archived"))
        assertNull(projects.get(p1.id))
        assertEquals(p2.id, reloaded.projectId("other"))
        assertEquals(p2, projects.get(p2.id))
    }

    @Test fun impactAndDeleteStopActiveMembersDeleteHistoryAndRemoveProjectWorkspace() = runTest {
        val projects = ProjectStore(tmp.newFolder("projects"))
        val conversations = ConversationStore(tmp.newFolder("chats"))
        val p1 = projects.create("Scientific research").getOrThrow()
        val p2 = projects.create("Day").getOrThrow()

        conversations.append("c1", Turn("q1", "a1", "succeeded"))
        conversations.setProject("c1", p1.id)
        conversations.append("c2", Turn("q2", "a2", "succeeded"))
        conversations.setProject("c2", p1.id)
        conversations.append("other", Turn("q3", "a3", "succeeded"))
        conversations.setProject("other", p2.id)

        val active = MutableStateFlow(listOf("c1", "other"))
        val cancelled = mutableListOf<String>()
        val deletedWorkspaces = mutableListOf<String>()
        var onDeletedArgs: Pair<String, List<String>>? = null
        val deleter = ProjectDeleter(
            projects, conversations, active,
            cancelTasks = { cancelled += it },
            schedulesOf = { id -> if (id == "c2") listOf("sched-1", "sched-2") else emptyList() },
            deleteProjectWorkspace = { deletedWorkspaces += it },
            stopWaitMs = 5_000,
            io = EmptyCoroutineContext,
            onDeleted = { pid, ids -> onDeletedArgs = pid to ids },
        )

        assertEquals(ProjectDeleteImpact(conversations = 2, runningTasks = 1, schedules = 2), deleter.impact(p1.id))

        val emittedDeletion = async { projects.deletions.take(1).let { flow ->
            var got: String? = null
            flow.collect { got = it }
            got
        } }
        runCurrent()

        val job = launch { deleter.delete(p1.id) }
        runCurrent()
        assertEquals(listOf("c1"), cancelled)
        assertTrue(deletedWorkspaces.isEmpty())

        active.value = listOf("other")
        job.join()

        assertEquals(p1.id, emittedDeletion.await())
        assertNull(projects.get(p1.id))
        assertEquals(listOf("other"), conversations.list().map { it.id })
        assertNull(conversations.projectId("c1"))
        assertNull(conversations.projectId("c2"))
        assertEquals(listOf(p1.id), deletedWorkspaces)
        assertEquals(p1.id, onDeletedArgs?.first)
        assertEquals(setOf("c1", "c2"), onDeletedArgs?.second?.toSet())
        assertFalse(projects.get(p2.id) == null)
    }

    /**
     * The tasks in the project have exceeded the waiting limit (15 seconds) and have not been completed: member conversations will still be deleted. Then the old task writes back its cancellation turn
     * (The generation before deletion is recorded when running the creation), it will not be resurrected into an orphan conversation without project ownership; conversations outside the project will not be affected.
     */
    @Test fun memberTaskThatOutlivesTheWaitCannotWriteBackAnOrphanConversation() = runTest {
        val projects = ProjectStore(tmp.newFolder("projects"))
        val conversations = ConversationStore(tmp.newFolder("chats"))
        val p = projects.create("Scientific research").getOrThrow()
        conversations.append("m1", Turn("q1", "a1", "succeeded"))
        conversations.setProject("m1", p.id)
        conversations.append("m2", Turn("q2", "a2", "succeeded"))
        conversations.setProject("m2", p.id)
        conversations.append("other", Turn("q3", "a3", "succeeded"))
        val staleEpoch = conversations.epoch("m1")
        val otherEpoch = conversations.epoch("other")

        val active = MutableStateFlow(listOf("m1"))
        val job = launch {
            ProjectDeleter(
                projects, conversations, active,
                cancelTasks = {}, schedulesOf = { emptyList() }, deleteProjectWorkspace = {},
                io = EmptyCoroutineContext,
            ).delete(p.id)
        }
        runCurrent()
        // Waiting limit reached (the default 15 seconds, virtual time here) and the mission confiscated the tail, deleted the item
        advanceTimeBy(15_001)
        job.join()
        assertNull(projects.get(p.id))
        assertEquals(listOf("other"), conversations.list(includeArchived = true).map { it.id })

        // The old members' mission is now over: this round is being rejected for generations and will not turn into an orphan dialogue without projects
        conversations.append("m1", Turn("q1", "", "cancelled", runId = "r-old"), runEpoch = staleEpoch)
        conversations.append("m2", Turn("q2", "", "cancelled", runId = "r-old-2"), runEpoch = staleEpoch)
        assertEquals(listOf("other"), conversations.list(includeArchived = true).map { it.id })
        assertNull(conversations.projectId("m1"))

        // The conversation outside the project, the one that was never deleted, is the same
        conversations.append("other", Turn("q4", "a4", "succeeded"), runEpoch = otherEpoch)
        assertEquals(listOf("q3", "q4"), conversations.turns("other").map { it.userText })
    }

    /** The first sentence of a new dialogue is sent and the task is still running: there is a `.project` side file. The first round is not written into the dialogue file until the task is completed. It is also a dialogue in the project. */
    @Test fun deleteAlsoStopsAndRemovesAMemberWhoseFirstTurnIsNotSavedYet() = runTest {
        val projects = ProjectStore(tmp.newFolder("projects"))
        val conversations = ConversationStore(tmp.newFolder("chats"))
        val p = projects.create("Scientific research").getOrThrow()
        val p2 = projects.create("Day").getOrThrow()
        // Like ChatViewModel.begin: Write by-laws before service is delivered
        conversations.setProject("fresh", p.id)
        // It's not like the first round of other projects is still on the table
        conversations.setProject("elsewhere", p2.id)
        conversations.append("other", Turn("q", "a", "succeeded"))

        val active = MutableStateFlow(listOf("fresh", "elsewhere", "other"))
        val cancelled = mutableListOf<String>()
        var onDeletedArgs: Pair<String, List<String>>? = null
        val deleter = ProjectDeleter(
            projects, conversations, active,
            cancelTasks = { cancelled += it },
            schedulesOf = { emptyList() },
            deleteProjectWorkspace = {},
            stopWaitMs = 5_000,
            io = EmptyCoroutineContext,
            onDeleted = { pid, ids -> onDeletedArgs = pid to ids },
        )

        assertEquals(listOf("fresh"), deleter.memberConversationIds(p.id))
        assertEquals(ProjectDeleteImpact(conversations = 1, runningTasks = 1, schedules = 0), deleter.impact(p.id))

        val job = launch { deleter.delete(p.id) }
        runCurrent()
        assertEquals(listOf("fresh"), cancelled)
        // When the task is stopped, rewrite this round as usual before exiting
        conversations.append("fresh", Turn("q", "", "cancelled"))
        active.value = listOf("elsewhere", "other")
        job.join()

        assertNull(projects.get(p.id))
        assertNull(conversations.projectId("fresh"))
        assertEquals(listOf("other"), conversations.list(includeArchived = true).map { it.id })
        assertEquals(listOf("fresh"), onDeletedArgs?.second)
        assertEquals(p2.id, conversations.projectId("elsewhere"))
    }
}
