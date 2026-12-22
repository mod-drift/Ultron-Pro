package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.chat.AndroidBranchWorkspace
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.RetryAttachmentStatus
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.frontdesk.DeskBackground
import com.wangzan101.ultronpro.core.frontdesk.DeskLedger
import com.wangzan101.ultronpro.core.frontdesk.DeskSink
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskEntry
import com.wangzan101.ultronpro.core.frontdesk.DeskTaskPort
import com.wangzan101.ultronpro.core.frontdesk.DeskToolExecutor
import com.wangzan101.ultronpro.core.frontdesk.DeskWords
import com.wangzan101.ultronpro.core.frontdesk.FrontDesk
import com.wangzan101.ultronpro.core.frontdesk.ReportPolicy
import com.wangzan101.ultronpro.core.frontdesk.deskBackground
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.miniapp.MiniApps
import com.wangzan101.ultronpro.task.ConfirmationNotifier
import com.wangzan101.ultronpro.task.SteerNote
import com.wangzan101.ultronpro.task.SteerState
import com.wangzan101.ultronpro.task.TaskRun
import com.wangzan101.ultronpro.task.TaskService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.CoroutineContext

/** Copy the files in the workspace inbox/ of the foreground session [parent] into the child session [child], and return the copied (sandbox path, number of bytes). */
internal suspend fun carryInboxFiles(workspace: AndroidBranchWorkspace, parent: String, child: String): List<Pair<String, Long>> =
    workspace.copyWholeInbox(parent, child)
        .filter { it.status == RetryAttachmentStatus.COPIED && it.sizeBytes != null }
        .map { it.path to it.sizeBytes!! }

/**
 * Each session has a permanent front desk, which is lazily built according to the session number: the `deskTasks` recorded in the session during creation are used to retrieve the previously assigned tasks.
 * Each entrance (chat page, voice call...) takes the same front desk, its tool executor, and the background before each model adjustment from here; after the session is deleted, its front desk is also removed.
 * Each front desk runs in its own [SupervisorJob] scope. An error in one front desk coroutine will not affect others.
 */
class DeskRegistry(
    private val conversations: ConversationStore,
    private val tasks: DeskTaskPort,
    private val sink: DeskSink,
    private val memory: suspend (String) -> String?,
    /** Small user application, name and usefulness of each line (in line by user); null when no, total switch is on. */
    private val miniApps: suspend (String) -> String? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
    context: CoroutineContext = Dispatchers.Default,
) {
    constructor(app: UltronProApp) : this(app, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    private constructor(app: UltronProApp, scope: CoroutineScope) : this(
        app.conversations,
        AppDeskTaskPort(
            app.conversations,
            app.taskState.runs.map { list -> list.map { TaskRunDesk(app, it) } },
            { app.taskState.runs.value.map { TaskRunDesk(app, it) } },
            { words, child, brief -> TaskService.start(app, words, child, brief = brief) },
            //The upper limit of the total number of tasks: Set according to the device when starting the process. The task service will still publish it every time it decides to start or queue. Both sides see the same number (mobile phone seats are not included).
            { app.taskState.parallelLimit.value.max },
            scope,
            { tr(R.string.desk_task_not_started) },
            { tr(R.string.task_interrupted) },
            carryFiles = { parent, child -> runBlocking { carryInboxFiles(AndroidBranchWorkspace(app), parent, child) } },
            carryResult = { source, child -> runBlocking { DeskResultFiles.carry(app, app.conversations, source, child) } },
            documentsOf = { id -> DeskResultFiles.documents(app, app.conversations, id) },
            projectOf = app.workspaceResolver::projectIdOf,
            closing = app.taskState.closing,
            appLabel = { ConfirmationNotifier.appLabel(app, it) },
        ),
        DeskNotifier(app.conversations) { DeskNotifier.post(app, it) },
        AppDeskMemory(
            { app.memory.store().let { it.reloadIfNeeded(); it.items.value } },
        )::recall,
        miniApps = { said -> withContext(Dispatchers.IO) { MiniApps.get(app).deskIndex(said) } },
    )

    private val root = SupervisorJob()
    private val scope = CoroutineScope(root + context)

    private class Desk(val desk: FrontDesk, val ledger: DeskLedger, val scope: CoroutineScope)

    private val desks = HashMap<String, Desk>()

    init {
        scope.launch { conversations.deletions.collect(::forget) }
    }

    /** The front desk of this session; it is created when it is requested for the first time, and takes back the tasks recorded in the session. */
    fun desk(conversationId: String): FrontDesk = entry(conversationId).desk

    /** The front desk of this session has already been built; if it has not been built yet, it is null (it will not be built for it when just looking at it). */
    fun existing(conversationId: String): FrontDesk? = synchronized(desks) { desks[conversationId]?.desk }

    /**
     * A front-end tool executor for the entrance: share the ledger with the front-end, and hand over the assigned tasks to the front-end for follow-up.
     * [words] are given by the entrance (check that this paragraph is indeed said by the user in this entrance, and hand over the entire sentence).
     */
    fun executor(conversationId: String, words: DeskWords): DeskToolExecutor {
        val entry = entry(conversationId)
        return DeskToolExecutor(tasks, entry.ledger, words, clock, conversationId) { entry.desk.track(it.taskId, it.title) }
    }

    /** Background for the front desk before each transfer: the taskboard for this session, the relevant memory of this sentence and the user ' s small application. */
    fun background(conversationId: String): DeskBackground =
        deskBackground({ desk(conversationId).active.value }, memory, miniApps)

    /**
     * When running [runKey] ends with [end], is there a front desk that is following this run at the moment and will tell the ending (say it in the chat when the page is open,
     * If you don’t send a circular in the meantime, then the front desk is the only voice, and the mission is no longer “mission accomplished”.
     * Not counted: another run opened directly in the sub-session (the port is not connected to it), the front-end session has been deleted (the front-end has been closed), the process has not been retrieved after restarting,
     * The cancellation was made by the user himself (the front desk will not tell you), or it has not yet been completed.
     */
    fun reportsEnding(runKey: String, end: TaskState): Boolean {
        if (end !is TaskState.Terminal || !ReportPolicy.saysEnding(end)) return false
        val taskId = tasks.followedTaskOf(runKey) ?: return false
        return synchronized(desks) { desks.values.any { it.desk.tracks(taskId) } }
    }

    /** The session is deleted: close its foreground (without touching background tasks). */
    fun forget(conversationId: String) {
        val removed = synchronized(desks) { desks.remove(conversationId) } ?: return
        removed.scope.cancel()
    }

    private fun entry(conversationId: String): Desk {
        synchronized(desks) { desks[conversationId]?.let { return it } }
        val restored = restoredEntries(conversationId)
        val entry = synchronized(desks) {
            // When two entrances come at the same time, only the one that was put in first will be kept.
            desks[conversationId]?.let { return it }
            val deskScope = CoroutineScope(scope.coroutineContext + SupervisorJob(root))
            val ledger = DeskLedger()
            Desk(FrontDesk(conversationId, deskScope, tasks, ledger, ReportPolicy(clock), sink, clock), ledger, deskScope)
                .also { desks[conversationId] = it }
        }
        // The lock is not taken from the session where the session is to be read; the return itself can be repeated without prejudice to the entrance to the front desk.
        entry.desk.restore(restored)
        return entry
    }

    /**
     * Tasks recorded in the session and assigned by the front desk (in order of first appearance). The title takes the title of the sub-session. If not, use the first sentence of the sub-session.
     * There is no need to use the words spoken by the user in the round of placing orders; the original words are taken from the first sentence of the conversation.
     */
    private fun restoredEntries(conversationId: String): List<DeskTaskEntry> {
        val firstSeen = LinkedHashMap<String, com.wangzan101.ultronpro.core.agent.Turn>()
        for (turn in conversations.turns(conversationId)) for (id in turn.deskTasks) firstSeen.putIfAbsent(id, turn)
        return firstSeen.map { (child, parentTurn) ->
            val first = conversations.turns(child).firstOrNull()
            val words = first?.userText.orEmpty()
            val title = conversations.title(child) ?: words.ifBlank { parentTurn.userText }
            DeskTaskEntry(child, title, words, first?.atMs ?: parentTurn.atMs ?: 0L)
        }
    }

}

/**
 * Add a sentence to the running task, and use the local machine to interrupt: accept it in the inbox (bring it with you in the next step) or convert it to the next thing after the task is completed, it will be accepted.
 * It is not considered confiscated unless the task has been stopped, this sentence is invalid, or it has not been recorded at all. Non-remote append: The required task has an MCP external number, but the subtask sent by the front desk does not.
 */
internal fun steerLocally(words: String, steer: (text: String, messageId: String) -> Unit, notes: () -> List<SteerNote>): Boolean {
    val id = UUID.randomUUID().toString()
    steer(words, id)
    return when (notes().firstOrNull { it.id == id }?.state) {
        null, SteerState.Cancelled, SteerState.Withdrawn -> false
        else -> true
    }
}

/** A task in the task service, used by the front desk port. */
private class TaskRunDesk(private val app: UltronProApp, private val run: TaskRun) : DeskRun {
    override val conversationId: String get() = run.conversationId
    override val key: String get() = run.key
    override val state: StateFlow<TaskState> get() = run.state
    override val activities get() = run.activities
    override val runId: String? get() = run.runId.value
    override fun steer(words: String): Boolean = steerLocally(words, run::steer) { run.steers.value }
    override fun answer(words: String) = TaskService.answer(app, words, run.key)
    override fun cancel() = TaskService.cancel(app, run.key)
}
