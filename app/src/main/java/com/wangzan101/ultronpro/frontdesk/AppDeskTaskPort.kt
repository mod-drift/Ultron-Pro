package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.ui.deskActionSteps
import com.wangzan101.ultronpro.core.agent.AttachmentLines
import com.wangzan101.ultronpro.core.agent.Conversation
import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.RunProgress
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.frontdesk.DeskStep
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPort
import com.wangzan101.ultronpro.core.frontdesk.DispatchOutcome
import com.wangzan101.ultronpro.core.frontdesk.deskLine
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.safety.gate.ConfirmationRequest
import com.wangzan101.ultronpro.settings.ui.StatusCopy
import com.wangzan101.ultronpro.task.ConfirmationCopy
import com.wangzan101.ultronpro.ui.ToolLabels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The foreground attachments brought into the subsession are listed below this line in the description. */
internal const val CARRIED_FILES = "The user has previously sent documents in the dialogue and has entered the working area:"

/** When dispatching an order based on the results of the previous one, the files (documents, etc.) handed over to the user last time are placed in the row of the new task workspace. */
internal const val CARRIED_RESULT_FILES = "The last task was given to the user, which was placed in the working area:"

/** The task sent out has not been registered in the task service for so long (the service has not been started or has been blocked), so it is regarded as not started. */
const val DESK_START_TIMEOUT_MS = 60_000L

/** After finishing, you can wait up to this long for the explanation to be written (writing the explanation requires adjusting the model once); if it has passed, it will be treated as if it has not happened. */
const val DESK_CLOSING_TIMEOUT_MS = 120_000L

/** A background task that is running or queued in the eyes of the port; [com.wangzan101.ultronpro.task.TaskRun] is included in the product. */
interface DeskRun {
    val conversationId: String
    /** The number of this run in the task service; several runs opened in the same sub-session are different. */
    val key: String
    val state: StateFlow<TaskState>
    val activities: Flow<List<RunEvent.Activity>> get() = emptyFlow()
    /** The round number ([Turn.runId]) recorded in the session during this run; it is null if not yet. */
    val runId: String? get() = null

    /** Add a sentence from the user; return true if the task is accepted. */
    fun steer(words: String): Boolean
    fun answer(words: String)
    fun cancel()
}

/**
 * (a) Task port for front desk: a new live sub-session (under front desk) is created for each item, with the user ' s original and front desk description separated from the task service;
 * The task number is the sub-session number. There must be no tasks in the new sub-session. After the service is received, press the new task to start or queue, indicating that it will not be discarded as an interruption.
 *
 * The task service registers tasks asynchronously, so the status of each activity is held here: first is Idle, then the task is registered and follows its status, and stops when it is finished;
 * If there is no registration within [startTimeoutMs], it will be recorded as not started. If the sub-session is picked up when the session is reopened, follow it if the task is still there; if the task is no longer in the sub-session, follow the last round of the sub-session.
 * The recorded endings are given to the final state, and those that are not even recorded (the process is lost in the middle) are directly recorded as interrupted ([interrupted]), without waiting for registration or taking up parallel positions.
 *
 * [runs]/[current] is the tasks that are running and queued in the task service at the moment (those queued in order), [start] is handed over to the task service, and [parallelLimit] is the number of tasks that can be run at the same time (the upper limit of the total number of tasks, not the number of mobile phone seats).
 */
class AppDeskTaskPort(
    private val conversations: ConversationStore,
    private val runs: Flow<List<DeskRun>>,
    private val current: () -> List<DeskRun>,
    private val start: (words: String, conversationId: String, brief: String?) -> Unit,
    private val parallelLimit: () -> Int,
    private val scope: CoroutineScope,
    private val notStarted: () -> String,
    private val interrupted: () -> String,
    private val startTimeoutMs: Long = DESK_START_TIMEOUT_MS,
    /** Copy the files sent by the user in the front-end session workspace into the sub-session and return the placed (sandbox path, number of bytes). */
    private val carryFiles: (parent: String, child: String) -> List<Pair<String, Long>> = { _, _ -> emptyList() },
    /** Copy the file assigned to the user by task resultOf into the subsession, and return the placed (sandbox path, number of bytes). */
    private val carryResult: (resultOf: String, child: String) -> List<Pair<String, Long>> = { _, _ -> emptyList() },
    /** The file that the task is handed over to the user (text document with full text). */
    private val documentsOf: (taskId: String) -> List<com.wangzan101.ultronpro.core.frontdesk.DeskDocument> = { emptyList() },
    /** The project to which the foreground session belongs (bound or selected in the draft); child sessions follow it into the same project and use the same shared workspace. */
    private val projectOf: (conversation: String) -> String? = conversations::projectId,
    /** The assigned session is still being rewritten after the end (see [com.wangzan101.ultronpro.task.TaskCenterState.closing]). */
    private val closing: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    private val closingTimeoutMs: Long = DESK_CLOSING_TIMEOUT_MS,
    private val appLabel: (String) -> String = { it },
) : DeskTaskPort {
    /** [adopted]: It is not sent here, it is received when the session is reopened; whether it is in the service only depends on the service, and is not regarded as a placeholder just sent. */
    private class Followed(val state: MutableStateFlow<TaskState>, val queuedAt: Int?, val adopted: Boolean = false) {
        /** Already seen it in the task service. */
        @Volatile var seen = false
        /** Which run is followed (available after registration in the task service); the run that is started later in the sub-session is not it. */
        @Volatile var runKey: String? = null
        /** The round number of that run is recorded in the sub-session, and recorded at the end; the transfer is made in this round. */
        @Volatile var runId: String? = null
    }

    private val followed = HashMap<String, Followed>()
    private val labels = ToolLabels()

    /** The name when dispatching the order is recorded as the title of the sub-session (model tag, user name change will still take priority); when reopening the conversation [DeskRegistry], click it to take it back. */
    override fun named(taskId: String, title: String) {
        conversations.setTitle(taskId, title)
    }

    /** The files previously sent by the user in the foreground session are put into the sub-session and listed after the description. The background task can be opened directly. */
    override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome {
        val child = openChild(parentConversation)
        val files = runCatching { carryFiles(parentConversation, child) }.getOrDefault(emptyList())
        val results = resultOf?.let { runCatching { carryResult(it, child) }.getOrDefault(emptyList()) }.orEmpty()
        return startIn(child, words, note, files, results)
    }

    override fun documents(taskId: String) = runCatching { documentsOf(taskId) }.getOrDefault(emptyList())

    /** The file does not occupy this lock while it is placed in the workspace of the sub-session (copying may take a while). Once it is placed, it will be started or queued according to the current parallel situation. */
    override suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome {
        val child = openChild(parentConversation)
        val words = try {
            prepare(child)
        } catch (e: CancellationException) {
            runCatching { conversations.delete(child) }
            throw e
        } catch (e: Exception) {
            runCatching { conversations.delete(child) }
            return DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "prepare_failed")
        }
        if (words.isNullOrBlank()) {
            runCatching { conversations.delete(child) }
            return DispatchOutcome.Failed("files_not_ready")
        }
        return startIn(child, words, "")
    }

    /**
     * Open a new child session and hang it under the foreground session [parentConversation]. When the front-end session is in the project, the sub-session is also bound to the project (same as the branch).
     * The task is run in the shared workspace of the project, and the parent session of the modified file can be directly seen; at this time, the source and target of the two paths for copying attachments are in the same workspace, and are only checked but not copied.
     */
    private fun openChild(parentConversation: String): String =
        conversations.newConversation().also { child ->
            conversations.setDeskParent(child, parentConversation)
            runCatching { projectOf(parentConversation) }.getOrNull()?.let { conversations.setProject(child, it) }
        }

    /** Start (or queue) this job in the child session [child]; delete the child session when it is not handed over to the task service. */
    @Synchronized
    private fun startIn(
        child: String, words: String, note: String,
        files: List<Pair<String, Long>> = emptyList(), results: List<Pair<String, Long>> = emptyList(),
    ): DispatchOutcome {
        val outcome = predict(child)
        val entry = Followed(MutableStateFlow(TaskState.Idle), (outcome as? DispatchOutcome.Queued)?.position)
        followed[child] = entry
        try {
            val carried = if (files.isEmpty()) "" else AttachmentLines.composeBytes(CARRIED_FILES, files)
            val fromResult = if (results.isEmpty()) "" else AttachmentLines.composeBytes(CARRIED_RESULT_FILES, results)
            start(words, child, listOf(note.trim(), carried, fromResult).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { null })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            followed.remove(child)
            runCatching { conversations.delete(child) }
            return DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "start_failed")
        }
        mirror(child, entry)
        return outcome
    }

    /** Pre-judgment according to the rules of the task service: if the running ones (including those who have just been dispatched here and have not registered yet) have not reached the upper limit, they will start, otherwise they will be queued behind the queued ones. */
    private fun predict(child: String): DispatchOutcome {
        val live = current()
        val unseen = followed.values.filter { !it.adopted && !it.seen && it.state.value !is TaskState.Terminal }
        val running = live.count { !it.queued() && it.state.value !is TaskState.Terminal } + unseen.count { it.queuedAt == null }
        val queued = live.count { it.queued() } + unseen.count { it.queuedAt != null }
        return if (running < parallelLimit().coerceAtLeast(1)) DispatchOutcome.Started(child)
        else DispatchOutcome.Queued(child, queued + 1)
    }

    @Synchronized
    override fun state(taskId: String): StateFlow<TaskState>? {
        followed[taskId]?.let { return it.state.asStateFlow() }
        // Not sent here: only recognize sub-sessions hanging under a certain foreground session (received when the session is reopened).
        if (conversations.deskParent(taskId) == null) return null
        val live = current().firstOrNull { it.conversationId == taskId }
        val initial = live?.state?.value ?: ended(taskId) ?: TaskState.Failed(interrupted(), FailKind.Interrupted)
        val entry = Followed(MutableStateFlow(initial), null, adopted = true)
        entry.runKey = live?.key
        followed[taskId] = entry
        if (initial !is TaskState.Terminal) mirror(taskId, entry, live)
        return entry.state.asStateFlow()
    }

    @Synchronized
    override fun followedTaskOf(runKey: String): String? = followed.entries.firstOrNull { it.value.runKey == runKey }?.key

    override fun actions(taskId: String): Flow<List<DeskStep>> = flow {
        // The card appears when the time is up. When mirror recognizes this operation, subscribes to all of its actions so far.
        state(taskId)?.first { it != TaskState.Idle }
        val run = live(taskId) ?: return@flow
        val apps = mutableMapOf<String, String>()
        run.activities.collect { activities ->
            emit(deskActionSteps(activities, labels::label) { pkg -> apps.getOrPut(pkg) { appLabel(pkg) } })
        }
    }

    override fun runningLine(state: TaskState.Running): String? {
        deskLine(state.mcpConnector)?.let { return StatusCopy.callingMcp(it) }
        val progress = state.progress
        if (progress != null && progress !is RunProgress.Task) return StatusCopy.progress(progress)
        return super.runningLine(state)
            ?: state.tool?.let { tool -> labels.label(tool).takeUnless { it == tool } }
    }

    override fun confirmationPrompt(request: ConfirmationRequest) = ConfirmationCopy.deskPrompt(request, appLabel)

    override fun queuePosition(taskId: String): Int? {
        val live = current()
        val run = live.firstOrNull { it.conversationId == taskId }
        if (run != null) {
            if (!run.queued()) return null
            return live.filter { it.queued() }.indexOfFirst { it.conversationId == taskId } + 1
        }
        val entry = synchronized(this) { followed[taskId] } ?: return null
        return entry.queuedAt?.takeIf { !entry.seen && entry.state.value !is TaskState.Terminal }
    }

    override fun steer(taskId: String, words: String): Boolean {
        val run = live(taskId) ?: return false
        if (run.state.value !is TaskState.Running) return false
        return run.steer(words)
    }

    override fun answer(taskId: String, words: String): Boolean {
        val run = live(taskId) ?: return false
        if (run.state.value !is TaskState.WaitingInput) return false
        run.answer(words)
        return true
    }

    override fun cancel(taskId: String): Boolean {
        val run = live(taskId) ?: return false
        if (run.state.value is TaskState.Terminal) return false
        run.cancel()
        return true
    }

    @Synchronized
    private fun live(taskId: String): DeskRun? {
        val entry = followed[taskId] ?: return null
        if (entry.state.value is TaskState.Terminal) return null
        val runKey = entry.runKey ?: return null
        return current().firstOrNull { it.conversationId == taskId && it.key == runKey }
    }

    /** Wait for the task to be registered in the service, and then follow its status, stopping at the end; if it has not been registered, the ending will be recorded as a sub-session. If not, it will be recorded as not starting. */
    private fun mirror(child: String, entry: Followed, adoptedRun: DeskRun? = null) {
        scope.launch {
            val run = adoptedRun ?: withTimeoutOrNull(startTimeoutMs) {
                runs.mapNotNull { list -> list.firstOrNull { it.conversationId == child } }.first()
            }
            if (run == null) {
                entry.state.value = ended(child) ?: TaskState.Failed(notStarted(), FailKind.Environment)
                return@launch
            }
            entry.runKey = run.key
            entry.seen = true
            run.state.transformWhile { emit(it); it !is TaskState.Terminal }.collect {
                // First write down the number of this round before sending the final state: the front desk will come to ask for explanation after receiving the final state.
                if (it is TaskState.Terminal) entry.runId = run.runId
                entry.state.value = it
            }
        }
    }

    /**
     * Instructions for additional writing after the end of the following run: wait until it is written (at most [closingTimeoutMs]), and then read it out from the sub-session.
     * If it is stopped, the previous explanation will be taken. If it is not completed, the progress of making up after the failure reason will be taken; if there is no explanation in this round, or there is no registration to write at all, it will be null.
     */
    override suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? {
        if (end !is TaskState.Cancelled && end !is TaskState.Failed) return null
        val runId = synchronized(this) { followed[taskId]?.runId } ?: return null
        withTimeoutOrNull(closingTimeoutMs) { closing.first { taskId !in it } }
        val turn = withContext(Dispatchers.IO) { conversations.turns(taskId).lastOrNull { it.runId == runId } } ?: return null
        return when (end) {
            TaskState.Cancelled -> Conversation.stopSummary(turn)
            is TaskState.Failed -> turn.outcome.trim().removePrefix(end.reason.trim()).trim().takeIf { it.isNotEmpty() && it != turn.outcome.trim() }
            else -> null
        }
    }

    /** The ending recorded in the last round of the subsession; null if no rounds have been recorded yet. There is no source of failure in the round, and all failures are recorded as the operating environment. */
    private fun ended(child: String): TaskState.Terminal? {
        val last: Turn = conversations.turns(child).lastOrNull { it.userText.isNotBlank() } ?: return null
        return when (last.status) {
            "succeeded" -> TaskState.Succeeded(last.outcome)
            "unverified" -> TaskState.Succeeded(last.outcome, verified = false, note = last.note)
            "cancelled" -> TaskState.Cancelled
            else -> TaskState.Failed(last.outcome, FailKind.Environment)
        }
    }

    private fun DeskRun.queued(): Boolean = (state.value as? TaskState.Held)?.reason?.queued == true
}
