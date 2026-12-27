package com.wangzan101.ultronpro.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

/**
 * What will be associated with deleting a project: how many conversations there are, how many running or queued tasks, the number of scheduled tasks bound to these conversations (scheduled plans are retained),
 * and the number of sub-dialogues outside the project that are sent to life by these dialogues (retained, deleted and returned to the dialogue list).
 */
data class ProjectDeleteImpact(val conversations: Int, val runningTasks: Int, val schedules: Int, val keptChildren: Int = 0)

/**
 * Delete an item: stop all ongoing or queued tasks within the project and wait for them to finish, delete the dialogue history and project definitions within the project,
 * Then delete the project shared workspace (`p-<projectId>`) and clean up the corresponding import records. Scheduled reservations.
 */
class ProjectDeleter(
    private val projects: ProjectStore,
    private val conversations: ConversationStore,
    private val active: StateFlow<List<String>>,
    private val cancelTasks: (conversationId: String) -> Unit,
    private val schedulesOf: (conversationId: String) -> List<String>,
    private val deleteProjectWorkspace: suspend (projectId: String) -> Unit,
    private val stopWaitMs: Long = 15_000,
    private val io: CoroutineContext = Dispatchers.IO,
    private val forgetRemoteTasks: (String) -> Unit = {},
    private val onDeleted: suspend (projectId: String, conversationIds: List<String>) -> Unit = { _, _ -> },
) {
    fun impact(projectId: String): ProjectDeleteImpact {
        val memberIds = memberConversationIds(projectId)
        val memberSet = memberIds.toSet()
        val runningCount = active.value.count { it in memberSet }
        val scheduleCount = memberIds.sumOf { id -> runCatching { schedulesOf(id).size }.getOrDefault(0) }
        val kept = memberIds.flatMap { id -> runCatching { conversations.deskChildren(id) }.getOrDefault(emptyList()) }.toSet() - memberSet
        return ProjectDeleteImpact(memberIds.size, runningCount, scheduleCount, kept.size)
    }

    suspend fun delete(projectId: String) {
        val memberIds = withContext(io) { memberConversationIds(projectId) }
        val memberSet = memberIds.toSet()
        val activeMembers = active.value.filter { it in memberSet }
        if (activeMembers.isNotEmpty()) {
            activeMembers.forEach(cancelTasks)
            withTimeoutOrNull(stopWaitMs) { active.first { current -> current.none { it in memberSet } } }
        }
        val deletedIds = withContext(io) {
            // After stopping the task, collect the members again (there may be newly added side files during this period), and then delete the records and project definitions.
            val allMembers = (memberIds + memberConversationIds(projectId)).distinct()
            for (id in allMembers) {
                forgetRemoteTasks(id)
                conversations.delete(id)
            }
            projects.delete(projectId)
            allMembers
        }
        try { deleteProjectWorkspace(projectId) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        try { onDeleted(projectId, deletedIds) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }

    fun memberConversationIds(projectId: String): List<String> =
        conversations.projectConversationIds(projectId, active.value)
}
