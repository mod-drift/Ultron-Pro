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

/** Bring in the subsession's frontend attachment, listed below this line in the description. */
internal const val CARRIED_FILES = "Files previously sent by users in conversations have been placed in the workspace:"

/** When assigning the result of the previous task, the previous file (such as a document) is placed in the new task workspace. */
internal const val CARRIED_RESULT_FILES = "The file assigned to the user for the previous task has been placed in the workspace:"

/** Sent out tasks haven't been registered in the task service for so long (service hasn't started or been blocked), so it's considered as if it hasn't started. */
const val DESK_START_TIMEOUT_MS = 60_000L

/** After wrapping up, waiting for the instructions to be completed takes at most this time (writing the instructions requires adjusting the model once); Once it passes, don't wait and pretend it doesn't exist. */
const val DESK_CLOSING_TIMEOUT_MS = 120_000L

/** A running or queued backend task in the port eye; The product contains [com.wangzan101.ultronpro.task.TaskRun]. */
interface DeskRun {
    val conversationId: String
    /** The number running in the task service this time; The number of runs opened in the same subsession in sequence is different. */
    val key: String
    val state: StateFlow<TaskState>
    val activities: Flow<List<RunEvent.Activity>> get() = emptyFlow()
    /** This run records the session number ([Turn.runId]); Not yet null. */
    val runId: String? get() = null

    /** A quick note from the user: Task received returns true. */
    fun steer(words: String): Boolean
    fun answer(words: String)
    fun cancel()
}

/**
 * Frontend task port: Each item opens a new subsession (hanging under the frontend session), separating the user's original voice from the frontend description to the task service;
 * The task number is the subsession number. There will definitely be no tasks in the new subsession. After the service receives it, it will start as a new task or queue up, indicating it will not be discarded as a interruption.
 *
 * Task services asynchronously register tasks, so each work's status is kept separately here: first is Idle, which follows its status after task registration and stops immediately after finishing;
 * [startTimeoutMs] If you haven't registered yet, it will be recorded as not started. Sub-sessions picked up when restarting a session, with tasks still ongoing, follow it; The task is no longer in the last round of the subsession
 * The recorded ending is given to the final state; if the ending is not even recorded (it disappears mid-process), it is directly recorded as interrupt ([interrupted]), without waiting for registration or occupying parallel space.
 *
 * [runs]/[[current] are the tasks currently running and queuing in the task service (queued in order), [start] are handed over to the task service, [parallelLimit] are the maximum number of tasks you can run at the same time (total task limit, not phone seats).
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
    /** Copy files sent by users from the foreground session workspace into the subsession, then return the stored (sandbox path, byte count). */
    private val carryFiles: (parent: String, child: String) -> List<Pair<String, Long>> = { _, _ -> emptyList() },
    /** Copy the file of the task resultOf to the user into the subsession, returning the stored (sandbox path, byte count). */
    private val carryResult: (resultOf: String, child: String) -> List<Pair<String, Long>> = { _, _ -> emptyList() },
    /** Files assigned to users for tasks (text documents with full text). */
    private val documentsOf: (taskId: String) -> List<com.wangzan101.ultronpro.core.frontdesk.DeskDocument> = { emptyList() },
    /** The project to which the frontend session belongs (bound or selected in the draft); Subsessions follow it into the same project and use the same shared workspace. */
    private val projectOf: (conversation: String) -> String? = conversations::projectId,
    /** After wrapping up, they continued to write the explanation (see [com.wangzan101.ultronpro.task.TaskCenterState.closing]). */
    private val closing: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    private val closingTimeoutMs: Long = DESK_CLOSING_TIMEOUT_MS,
    private val appLabel: (String) -> String = { it },
) : DeskTaskPort {
    /** [adopted]: Not sent here, picked up when restarting the conversation; It only looks at the service portion in the service section, not as a newly assigned seat holder. */
    private class Followed(val state: MutableStateFlow<TaskState>, val queuedAt: Int?, val adopted: Boolean = false) {
        /** I've already seen it in the mission service. */
        @Volatile var seen = false
        /** Which runs follow (only after registration in the task service); Subsequent runs in subsessions are not it. */
        @Volatile var runKey: String? = null
        /** Record the number of that subsession in that run and record it at the end; The explanation was made up in this round. */
        @Volatile var runId: String? = null
    }

    private val followed = HashMap<String, Followed>()
    private val labels = ToolLabels()

    /** When assigning orders, the name is recorded as the title of the subsession (model tagging, user renaming still takes priority); Press [DeskRegistry] to resume the conversation. */
    override fun named(taskId: String, title: String) {
        conversations.setTitle(taskId, title)
    }

    /** Files previously sent by users in the frontend session are all placed in the subsession, listed after the instructions, and background tasks can be opened directly. */
    override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome {
        val child = openChild(parentConversation)
        val files = runCatching { carryFiles(parentConversation, child) }.getOrDefault(emptyList())
        val results = resultOf?.let { runCatching { carryResult(it, child) }.getOrDefault(emptyList()) }.orEmpty()
        return startIn(child, words, note, files, results)
    }

    override fun documents(taskId: String) = runCatching { documentsOf(taskId) }.getOrDefault(emptyList())

    /** Files are not locked during the subsession's workspace (copying may take a while); only after placing them does they start or queue in parallel mode at that moment. */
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
     * Start a new subsession hanging under the foreground session [parentConversation]. When the foreground session is in the project, the subsession is also bound to that project (just like a branch),
     * Tasks run in the project's shared workspace, and the parent session of the modified file can be seen directly; At this point, the two sources and targets for copying attachments are in the same workspace, so only verification is done, no copying is done.
     */
    private fun openChild(parentConversation: String): String =
        conversations.newConversation().also { child ->
            conversations.setDeskParent(child, parentConversation)
            runCatching { projectOf(parentConversation) }.getOrNull()?.let { conversations.setProject(child, it) }
        }

    /** Start (or queue) this task in the subsession [child]; Delete subsessions when not handed over to task services. */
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

    /** According to the task service rules, prediction: those who run (including those just dispatched and not yet registered) will start before the limit; otherwise, they will be queued behind those already in line. */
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
        // Not assigned here: only recognize sub-sessions hanging under a foreground session (pick up when restarting).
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
        // Cards appear when assigning orders. Once Mirror is confident in running this time, it will subscribe to all its actions so far.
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

    /** Register tasks in the service, then follow its status and stop when finished; If you haven't registered for a while, record the ending in the sub-session; if not, it's marked as 'never started.' */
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
                // First, note the number of this round before sending the final state: the front desk will come to report upon receiving the final state
                if (it is TaskState.Terminal) entry.runId = run.runId
                entry.state.value = it
            }
        }
    }

    /**
     * The explanation added at the end of the subsequent run: wait until it is finished (at most [closingTimeoutMs]), then read from the round in the subsession.
     * Explanations for stopped retrieval and compensation, reasons for failure for failed repairs, and subsequent progress for supplementation; If this round is not specified or not registered at all, it is null.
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

    /** The ending recorded in the last round of sub-sessions; Null when no round has been recorded. No failure sources are stored in the round; all failures are recorded as the runtime environment. */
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
